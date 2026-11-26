# ucichess

Scala 3 で実装した sbt 構成の UCI 対応チェスエンジンです。  
JVM 版と Scala Native 版の両方をビルドできます。  

## 実行

```sh
sbt run
```

## 成果物の生成

JVM 版 JAR は次のコマンドで生成します。

```sh
sbt assembly
```

単独実行可能な JAR はリポジトリ直下の `target/jvm-chess-engine.jar` に出力されます。

```sh
java -jar target/jvm-chess-engine.jar
```

Scala Native 版は C ツールチェーンを用意したうえで、次のコマンドでリンクします。

```sh
sbt "native/nativeLink"
```

実行ファイルはリポジトリ直下の `target/scala-native-chess-engine` に出力されます。

## Bloop

Bloop のプロジェクト設定は sbt から生成します。

```sh
sbt bloopInstall
```

VS Code / Metals でビルドサーバーを再読み込みするときも、sbt プロジェクトをインポートしてください。
