# ucichess

Scala 3 で実装した sbt 構成の UCI 対応チェスエンジンです。  
局面生成とルールは [scalachess](https://github.com/lichess-org/scalachess) を使い、JVM 版と Scala Native 版の両方をビルドできます。

scalachess は Scala Native 向けアーティファクトを公開していないため、`third_party/scalachess` と、その依存である `third_party/scalalib` を Git submodule として取り込み、このリポジトリの sbt からソースをコンパイルします。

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
sudo apt-get install -y build-essential clang lld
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

```sh
./target/jvm-chess-engine
```

Scala Native 版は C ツールチェーンを用意したうえで、次のコマンドでリンクします。

```sh
sbt "native/nativeLink"
```

実行ファイルはリポジトリ直下の `target/scala-native-chess-engine` に出力されます。

## レーティング計測方法

2+1(Blitz) にて Stockfish と対戦し、想定されるレーティングを計測できます。

```sh
# JVM 版と Native 版の両方を計測
scala-cli run measure-rating.scala

# JVM 版のみ計測
scala-cli run measure-rating.scala -- --jvm

# Native 版のみ計測
scala-cli run measure-rating.scala -- --native
```

## Bloop

Bloop のプロジェクト設定は sbt から生成します。

```sh
sbt bloopInstall
```

VS Code / Metals でビルドサーバーを再読み込みするときも、sbt プロジェクトをインポートしてください。
