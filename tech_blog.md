# Scala でチェスエンジンを作って JVM vs Scala Native で強さを比べてみた

## はじめに

同じ Scala コードで実装したチェスエンジンを、JVM と Scala Native の両方でビルドして対局させたら、どちらが強くなるのでしょうか。
本記事では、この2つの実行環境で同一のエンジンを対局させた検証結果について解説します。

## チェスエンジンとは

前提として、チェスエンジンとは現在の局面から数手先を読み切り、「最善手」を算出するプログラムです。
今回検証に使用したエンジンは、チェスのルール処理や合法手の生成に [Lichess](https://lichess.org/) が公開している [scalachess](https://github.com/lichess-org/scalachess) を利用し、自作部分は局面探索と評価関数の実装に絞っています。

また、対局の進行には UCI（Universal Chess Interface）という共通プロトコルを使用しました。
UCI プロトコルによって、GUIソフトや対局サーバーが標準入出力を通じてエンジンに局面と思考を指示できます。
※ JVM 環境向けのデータベースドライバーを提供するときに JDBC API に沿って実装するのが当たり前なように、  
　 現代のチェスエンジンは UCI プロトコルに沿ってエンジンを実装するのが当たり前になってきました。

例えば、[En Croissant](https://encroissant.org/) などで、GUI で対戦ができます。

## 結果

JVM 版が強かったです。

| 指標 | JVM 版 | Scala Native 版 |
|---|---|---|
| 推定レーティング | 【後日追記予定】 | 【後日追記予定】 |
| Stockfish との勝率 | 【後日追記予定】 | 【後日追記予定】 |
| 自己対局の勝率 | 【後日追記予定】 | 【後日追記予定】 |

レーティングはプレイヤーの強さを示す数値です。数値が高いほど強く、差が 200 あると勝率は約 75% になります。  
強さの基準として広く使われるオープンソースエンジン Stockfish を、今回は ELO 1350 相当（中級者レベル）に制限して対戦させました。

## 実装の全体像

sbt のマルチプロジェクト構成で JVM 版と Scala Native 版を管理しています。
scalachess は Scala Native 向けのアーティファクトを公開していないため、`third_party/scalachess` と依存先の `third_party/scalalib` を Git submodule として取り込み、ソースからコンパイルしています。

ビルドした結果は、`measure-rating.scala` という Scala スクリプトにて、強さの計測をしました。

## JVM と Scala Native の 2 つのビルド

JVM 版はふつうに `sbt` でコンパイルして実行します。
Scala Native 版は LLVM をバックエンドに使って、JVM を介さないネイティブバイナリを生成します。

```bash
# JVM 版で実行
sbt run

# JVM 版のスタンドアロン JAR を生成（target/jvm-chess-engine に出力）
sbt assembly

# Scala Native 版のバイナリを生成（target/scala-native-chess-engine に出力）
sbt "native/nativeLink"
```

Scala Native 版のビルドには `clang` と `lld` が必要です。
`build.sbt` で `LTO.thin` を有効にしているため、`lld` がないとリンクに失敗します。

## ベンチマークの設計

「強さ」を計測する方法として、次の 2 通りを用意しました。

自己対局では JVM 版と Scala Native 版を直接対局させて勝率を記録します。
同じアルゴリズム同士なので、単位時間あたりに読めるノード数の差が勝敗に出やすいです。
ただ、オープニング（定跡）はランダムで選択するようにしているので、毎回同じ指し手にならないようにしています。

Stockfish との対戦では ELO 制限をかけた Stockfish を相手に対局し、推定レーティングを算出します。

:::note info
Stockfish は現在世界最強のチェスエンジンですが、そのエンジンに本気を出させて対戦しているのではなく、
レートによる強さ設定をして対戦しています。
:::

実際に実行するコマンドはこちらです。

```bash
# JVM 版と Native 版の両方を Stockfish と対戦させる
scala-cli run measure-rating.scala

# JVM 版のみ
scala-cli run measure-rating.scala -- --jvm

# Native 版のみ
scala-cli run measure-rating.scala -- --native

# JVM 版と Native 版を直接対戦させる
scala-cli run measure-rating.scala -- --jvm-vs-native
```

対局結果は DuckDB に保持するようにしていて、推定 ELO・95% 信頼区間・勝敗数をまとめた結果を `rating_summary` ビューで確認で切るようにしました。

```sql
-- Stockfish 戦の推定レーティング
SELECT * FROM rating_summary
ORDER BY last_modified DESC, engine_name;

-- JVM vs Native の直接対戦結果
SELECT * FROM head_to_head_summary;
```

## 考察

JVM 版が強いという結果になりましたが、JIT コンパイラが効いているのかなと思っています。
チェスの探索は同じコードパスを何百万回も繰り返すので、実行中にホットスポットを最適化できる JVM との相性が良かったのかもしれません。
Scala Native は速度こそ劣りましたが、起動時間が短く、省メモリでの運用ができるので、
JVM といい感じで使い分けできる選択肢なのかと思います。

ただ、JVM も Scala Native はまだ性能改善は今後どんどん入ってくるとは思うので、
あくまで現時点のスナップショットとして見てもらえると幸いです。
