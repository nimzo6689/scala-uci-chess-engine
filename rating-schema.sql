CREATE SEQUENCE IF NOT EXISTS seq_build_versions START 1;
CREATE SEQUENCE IF NOT EXISTS seq_metadata START 1;
CREATE SEQUENCE IF NOT EXISTS seq_results START 1;
CREATE SEQUENCE IF NOT EXISTS seq_search_nps START 1;

-- エンジンバイナリごとのバージョン情報
CREATE TABLE IF NOT EXISTS build_versions (
  id BIGINT PRIMARY KEY DEFAULT nextval('seq_build_versions'),
  engine_name VARCHAR NOT NULL,
  file_name VARCHAR NOT NULL,
  last_modified TIMESTAMP NOT NULL,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  UNIQUE (file_name, last_modified)
);

-- 測定実行時の設定や経過時間
-- matchup_type: 'vs_stockfish' | 'jvm_vs_native'
-- vs_stockfish の場合のみ stockfish_skill_level / stockfish_elo / reference_elo を設定する
CREATE TABLE IF NOT EXISTS metadata (
  id BIGINT PRIMARY KEY DEFAULT nextval('seq_metadata'),
  started_at TIMESTAMP NOT NULL,
  matchup_type VARCHAR NOT NULL DEFAULT 'vs_stockfish',
  round_count INTEGER NOT NULL,
  games_per_matchup INTEGER NOT NULL,
  initial_time_ms BIGINT NOT NULL,
  increment_ms BIGINT NOT NULL,
  max_ply INTEGER NOT NULL,
  stockfish_skill_level INTEGER,
  stockfish_elo INTEGER,
  reference_elo INTEGER,
  elapsed_seconds BIGINT
);

-- 1局ごとの対局結果と棋譜
CREATE TABLE IF NOT EXISTS results (
  id BIGINT PRIMARY KEY DEFAULT nextval('seq_results'),
  metadata_id BIGINT NOT NULL REFERENCES metadata(id),
  build_version_id BIGINT NOT NULL REFERENCES build_versions(id),
  round INTEGER NOT NULL,
  game_index INTEGER NOT NULL,
  engine_name VARCHAR NOT NULL,
  engine_color VARCHAR NOT NULL,
  white_engine VARCHAR NOT NULL,
  black_engine VARCHAR NOT NULL,
  result VARCHAR NOT NULL,
  engine_outcome VARCHAR NOT NULL,
  ply_count INTEGER NOT NULL,
  -- PGN形式の対局棋譜。タグヘッダー、SAN形式の棋譜、対局結果を含む
  moves VARCHAR NOT NULL,
  played_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- UCI info 行から取得した各手の探索性能（その手で最後に報告された深度）
CREATE TABLE IF NOT EXISTS search_nps (
  id BIGINT PRIMARY KEY DEFAULT nextval('seq_search_nps'),
  metadata_id BIGINT NOT NULL REFERENCES metadata(id),
  build_version_id BIGINT NOT NULL REFERENCES build_versions(id),
  round INTEGER NOT NULL,
  game_index INTEGER NOT NULL,
  ply INTEGER NOT NULL,
  engine_name VARCHAR NOT NULL,
  engine_color VARCHAR NOT NULL,
  depth INTEGER NOT NULL,
  nodes BIGINT NOT NULL,
  time_ms BIGINT NOT NULL,
  nps BIGINT NOT NULL,
  recorded_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- JVM vs Native のラウンドごとの平均 NPS と差（白番・黒番の両ゲームを集計）
CREATE OR REPLACE VIEW head_to_head_nps_summary AS
WITH engine_nps AS (
  SELECT
    s.metadata_id,
    s.round,
    s.engine_name,
    AVG(s.nps) AS avg_nps,
    COUNT(*) AS search_count
  FROM search_nps s
  JOIN metadata m ON m.id = s.metadata_id
  WHERE m.matchup_type = 'jvm_vs_native'
    AND s.engine_name IN ('jvm', 'native')
  GROUP BY s.metadata_id, s.round, s.engine_name
)
SELECT
  m.started_at,
  j.metadata_id,
  j.round,
  ROUND(j.avg_nps, 0) AS jvm_avg_nps,
  ROUND(n.avg_nps, 0) AS native_avg_nps,
  ROUND(j.avg_nps - n.avg_nps, 0) AS nps_difference,
  ROUND((j.avg_nps - n.avg_nps) * 100.0 / NULLIF(n.avg_nps, 0), 1)
    AS nps_difference_pct,
  j.search_count AS jvm_searches,
  n.search_count AS native_searches
FROM engine_nps j
JOIN engine_nps n
  ON n.metadata_id = j.metadata_id
  AND n.round = j.round
JOIN metadata m ON m.id = j.metadata_id
WHERE j.engine_name = 'jvm'
  AND n.engine_name = 'native';

-- Stockfish 戦ごとのビルドバージョン別勝敗集計、推定ELO、95%信頼区間
CREATE OR REPLACE VIEW rating_summary AS
WITH stats AS (
  SELECT
    b.engine_name,
    b.file_name,
    b.last_modified,
    m.reference_elo,
    COUNT(*) AS total_games,
    SUM(CASE WHEN r.engine_outcome = 'win'  THEN 1 ELSE 0 END) AS wins,
    SUM(CASE WHEN r.engine_outcome = 'loss' THEN 1 ELSE 0 END) AS losses,
    SUM(CASE WHEN r.engine_outcome = 'draw' THEN 1 ELSE 0 END) AS draws,
    SUM(CASE
      WHEN r.engine_outcome = 'win'  THEN 1.0
      WHEN r.engine_outcome = 'draw' THEN 0.5
      ELSE 0.0
    END) AS score
  FROM results r
  JOIN build_versions b ON r.build_version_id = b.id
  JOIN metadata m       ON r.metadata_id = m.id
  WHERE m.matchup_type = 'vs_stockfish'
  GROUP BY b.engine_name, b.file_name, b.last_modified, m.reference_elo
),
elo AS (
  SELECT
    *,
    CASE WHEN total_games > 0 THEN score / total_games ELSE 0.5 END AS win_rate
  FROM stats
)
SELECT
  engine_name,
  file_name,
  last_modified,
  ROUND(
    reference_elo + CASE
      WHEN win_rate <= 0.0 THEN -800.0
      WHEN win_rate >= 1.0 THEN  800.0
      ELSE -400.0 * LOG10(1.0 / win_rate - 1.0)
    END,
    0
  ) AS estimated_elo,
  ROUND(
    CASE
      WHEN total_games > 0 THEN
        1.96 * SQRT(win_rate * (1.0 - win_rate) / total_games)
        * (400.0 / (LN(10) * GREATEST(win_rate * (1.0 - win_rate), 0.001)))
      ELSE 0.0
    END,
    0
  ) AS error_margin_95,
  wins,
  losses,
  draws,
  total_games,
  ROUND(win_rate * 100.0, 1) AS win_rate_pct
FROM elo;

-- JVM vs Native の直接対戦結果集計（各エンジン視点で勝敗を集計）
CREATE OR REPLACE VIEW head_to_head_summary AS
WITH stats AS (
  SELECT
    b.engine_name,
    b.file_name,
    b.last_modified,
    COUNT(*) AS total_games,
    SUM(CASE WHEN r.engine_outcome = 'win'  THEN 1 ELSE 0 END) AS wins,
    SUM(CASE WHEN r.engine_outcome = 'loss' THEN 1 ELSE 0 END) AS losses,
    SUM(CASE WHEN r.engine_outcome = 'draw' THEN 1 ELSE 0 END) AS draws,
    SUM(CASE
      WHEN r.engine_outcome = 'win'  THEN 1.0
      WHEN r.engine_outcome = 'draw' THEN 0.5
      ELSE 0.0
    END) AS score
  FROM results r
  JOIN build_versions b ON r.build_version_id = b.id
  JOIN metadata m       ON r.metadata_id = m.id
  WHERE m.matchup_type = 'jvm_vs_native'
  GROUP BY b.engine_name, b.file_name, b.last_modified
)
SELECT
  engine_name,
  file_name,
  last_modified,
  wins,
  losses,
  draws,
  total_games,
  ROUND(CASE WHEN total_games > 0 THEN score / total_games * 100.0 ELSE 0.0 END, 1) AS score_pct
FROM stats
ORDER BY last_modified DESC, engine_name;
