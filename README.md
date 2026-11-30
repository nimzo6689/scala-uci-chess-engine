# Scala UCI Chess Engine

Scala 3 で実装した sbt 構成の UCI 対応チェスエンジンです。  
局面生成とルールは [scalachess](https://github.com/lichess-org/scalachess) を使い、JVM 版と Scala Native 版の両方をビルドできます。

scalachess は Scala Native 向けアーティファクトを公開していないため、`third_party/scalachess` と、その依存である `third_party/scalalib` を Git submodule として取り込み、このリポジトリの sbt からソースをコンパイルしています。

## セットアップ

### 1. Submodule の取得

```sh
git submodule update --init
```

### 2. Java / Scala / sbt / scala-cli

`mise.toml` に Java（Temurin 21）、sbt、Scala が定義されています。`mise` を使っている場合は以下でまとめて導入できます。

```sh
mise install
```

レーティング計測スクリプト（`measure-rating.scala`）の実行には `scala-cli` も必要です。

### 3. Scala Native ビルド用の C/LLVM ツールチェーン（Ubuntu / Debian）

Scala Native 版のビルドでは `clang` と `lld`（[build.sbt](build.sbt) で `LTO.thin` を有効にしているため）および標準のビルドツールが必要です。

```sh
sudo apt-get update
sudo apt-get install -y build-essential clang libgc-dev lld
```

### 4. レーティング計測用の Stockfish（Ubuntu / Debian）

`measure-rating.scala` は `/usr/games/stockfish` を参照して対局を行います。

```sh
sudo apt-get install -y stockfish
```

## 実行

```sh
sbt run
```

## 成果物の生成

JVM 版 JAR は次のコマンドで生成します。

```sh
sbt assembly
```

単独実行可能なファイルはリポジトリ直下の `target/jvm-chess-engine` に出力されます。

Scala Native 版は C ツールチェーンを用意したうえで、次のコマンドでリンクします。

```sh
sbt "native/nativeLink"
```

実行ファイルはリポジトリ直下の `target/scala-native-chess-engine` に出力されます。

## レーティング計測方法

Stockfish と対戦し、想定されるレーティングを計測できます。

```sh
# JVM 版と Native 版の両方を計測
scala-cli run measure-rating.scala

# JVM 版のみ計測
scala-cli run measure-rating.scala -- --jvm

# Native 版のみ計測
scala-cli run measure-rating.scala -- --native

# JVM 版と Native 版同士を対戦させる
scala-cli run measure-rating.scala -- --jvm-vs-native 
```

### DuckDB での結果保存と集計 SQL

計測実行時、カレントディレクトリに `rating-results.duckdb` が存在しない場合は新規作成し、既存の `results` テーブル等がある場合はそのまま追記します。1 試合終了ごとに `results` テーブルへ結果が出力されます。

#### テーブル構成

- `build_versions`: エンジンのビルドバージョン情報（`file_name`, `last_modified`）
- `metadata`: 実行ごとの設定・計測メタデータ（`started_at`, `round_count`, `initial_time_ms`, `stockfish_elo`, `reference_elo`, `elapsed_seconds` など）
- `results`: 1 試合ごとの対局結果（`metadata_id`, `build_version_id`, `round`, `game_index`, `engine_name`, `engine_color`, `result`, `engine_outcome`, `ply_count`, `moves` など）

#### 集計ビュー

計測スクリプトを実行すると、推定 ELO・95% 信頼区間・勝敗数・勝率をまとめた `rating_summary` ビューが作成されます。ビルドバージョンごとの集計は次の SQL で確認できます。

```sh
duckdb rating-results.duckdb
```

```sql
-- Stockfish 戦のレーティング
SELECT * FROM rating_summary
ORDER BY last_modified DESC, engine_name;

-- JVM vs Native の直接対戦結果
SELECT * FROM head_to_head_summary;
```
