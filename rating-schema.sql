CREATE SEQUENCE IF NOT EXISTS seq_build_versions START 1;
CREATE SEQUENCE IF NOT EXISTS seq_metadata START 1;
CREATE SEQUENCE IF NOT EXISTS seq_results START 1;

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
CREATE TABLE IF NOT EXISTS metadata (
  id BIGINT PRIMARY KEY DEFAULT nextval('seq_metadata'),
  started_at TIMESTAMP NOT NULL,
  round_count INTEGER NOT NULL,
  games_per_matchup INTEGER NOT NULL,
  initial_time_ms BIGINT NOT NULL,
  increment_ms BIGINT NOT NULL,
  max_ply INTEGER NOT NULL,
  stockfish_skill_level INTEGER NOT NULL,
  stockfish_elo INTEGER NOT NULL,
  reference_elo INTEGER NOT NULL,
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

-- ビルドバージョンごとの勝敗集計、推定ELO、95%信頼区間を返すビュー
CREATE OR REPLACE VIEW rating_summary AS
-- 勝数、敗数、引き分け数、スコア、基準ELOを集計する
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
  GROUP BY b.engine_name, b.file_name, b.last_modified, m.reference_elo
),
-- 勝率から推定ELOと95%信頼区間を計算するための中間データ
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
