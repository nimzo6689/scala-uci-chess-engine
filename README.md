# ucichess

`ucichess` は Scala 3 と `scalachess` ライブラリで実装した sbt 構成の UCI 対応チェスエンジンです。

## 実行

```sh
sbt run
```

または、コンパイル後のメインクラスを指定して実行します。

```sh
sbt compile
sbt "runMain ucichess.ucichess"
```

## Bloop

Bloop のプロジェクト設定は sbt から生成します。

```sh
sbt bloopInstall
```

VS Code / Metals でビルドサーバーを再読み込みするときも、sbt プロジェクトをインポートしてください。

## ソース構成

| パス | 内容 |
| --- | --- |
| `src/main/scala/ucichess/Main.scala` | エントリーポイント。 |
| `src/main/scala/ucichess/Models.scala` | 探索結果・探索制御・`go` オプションの型。 |
| `src/main/scala/ucichess/Constants.scala` | 検索と評価で共有する定数。 |
| `src/main/scala/ucichess/Evaluation.scala` | 駒得、配置、ポーン構造、モビリティ、キング安全性などの評価。 |
| `src/main/scala/ucichess/Search.scala` | ネガマックス探索と静止探索。 |
| `src/main/scala/ucichess/UciEngine.scala` | UCI コマンドの解析、局面管理、検索スレッド。 |
| `src/main/scala/ucichess/OpeningBook.scala` | オープニングブックのインデックスと局面データ。 |

## 処理の流れ

1. `runUci` が標準入力から UCI コマンドを受け取る。
2. `position` コマンドで `parsePosition` が初期局面と指し手列を反映する。
3. `go` コマンドで `parseGoOptions` と `timeBudgetMs` が探索条件を決める。
4. 開始局面からの手順がオープニングブックにあれば、合法な次の手をランダムに選び、探索せず `bestmove` として出力する。
5. ブックに候補がない場合、`startSearch` が反復深化を開始し、各深さで `negamax` を呼ぶ。
6. 葉または浅い深さでは `quiescence` が静止探索を行う。
7. `evaluate` が局面を数値化し、各反復の最善手を `bestmove` として出力する。

## クラス・データ型

| 名前 | 内容 |
| --- | --- |
| `SearchResult` | 探索スコア、最善手、停止状態を保持する。 |
| `SearchControl` | 停止要求、探索ノード数、時間制限を管理する。 |
| `GoLimits` | `go` コマンドで指定された深さ・時間・インクリメント等を保持する。 |

## UCI と探索制御

| 関数 | 内容 | 主な呼び出し先 |
| --- | --- | --- |
| `runUci` | 標準入力のコマンドループ、局面・検索スレッド・UCI 応答を管理する。 | `stopSearch`, `startSearch`, `parsePosition`, `parseGoOptions` |
| `stopSearch` | 実行中の検索を停止し、終了を待って参照を破棄する。 | `SearchControl.stop`, `Thread.join` |
| `startSearch` | 時間制限を設定し、反復深化のワーカースレッドを開始する。 | `timeBudgetMs`, `negamax`, `scoreText` |
| `parseGoOptions` | `go` 引数を検証して `GoLimits` に変換する。入れ子の `loop` で再帰解析する。 | `loop` |
| `timeBudgetMs` | 固定時間または持ち時間とインクリメントからミリ秒予算を計算する。 | - |
| `parsePosition` | `startpos` または FEN を読み、続く UCI 手を順に適用する。 | `Fen.readWithMoveNumber`, `Uci.Move.apply` |
| `scoreText` | 探索スコアを UCI の `cp` または `mate` 表記に変換する。 | - |

## 探索アルゴリズム

| 関数 | 内容 | 主な呼び出し先 |
| --- | --- | --- |
| `negamax` | ネガマックス探索を行い、alpha-beta カットと手順の選択をする。 | `negamax`, `quiescence` |
| `quiescence` | チェック中または取り合い中を静止探索し、評価値の不安定さを抑える。 | `quiescence`, `evaluate` |
| `SearchControl.stop` | アトミックフラグで停止要求をセットする。 | - |
| `SearchControl.shouldStop` | 停止要求または探索期限を確認する。 | - |
| `OpeningBook` | オープニングの UCI 手順を局面履歴ごとに索引化する。 | `startSearch` |

## 局面評価

| 関数 | 内容 | 戻り値 |
| --- | --- | --- |
| `evaluate` | 駒得、配置、ポーン構造、モビリティ、安全性等を統合し、手番視点のスコアにする。 | `Int` |
| `pieceValue` | 駒種ごとの基本的な点数を返す。 | `Int` |
| `pieceSquares` | 指定陣営・駒種のマス一覧を返す。 | `List[Square]` |
| `signed` | 白は `1`、黒は `-1` を返し、色ごとのスコア符号を統一する。 | `Int` |
| `pieceSquareValue` | 駒種とマス位置を中盤・終盤テーブルで評価する。 | `Int` |
| `forwardFrom` | 駒の色に合わせた盤面上の前進ランクを返す。 | `Int` |
| `isPassedPawn` | 前方斜めに敵ポーンがなく、パスドポーンか判定する。 | `Boolean` |
| `pawnStructure` | 重ねポーン、孤立ポーン、パスドポーンを中盤・終盤スコアにする。 | `(Int, Int)` |
| `attacksFrom` | 1マスからの基本的な支配マスを返す。 | `Bitboard` |
| `pawnAttackMap` | 複数ポーンが支配するマスをビットボード化する。 | `Bitboard` |
| `mobility` | ナイト・ビショップ・ルーク・クイーンの移動範囲を中盤・終盤スコアにする。 | `(Int, Int)` |
| `kingZone` | キング周囲のマスと上下に拡張したゾーンを作る。 | `Bitboard` |
| `pawnShield` | キング前方にある味方ポーンのシールド数を数える。 | `Int` |
| `kingSafety` | キングゾーンへの敵駒の攻撃量とポーンシールドを評価する。 | `Int` |
| `pawnStorm` | 敵キングへ接近するポーンストームを評価する。 | `Int` |
| `outposts` | 支持され、敵ポーンに妨害されないナイト・ビショップへボーナスを与える。 | `(Int, Int)` |
| `bishopPair` | 両ビショップ所持のボーナスを計算する。 | `Int` |
| `kingTropism` | 敵キングへ近づいている駒の配置を評価する。 | `Int` |
| `rooksOnFiles` | オープンファイル、半オープンファイル、7段目のルークを評価する。 | `Int` |
