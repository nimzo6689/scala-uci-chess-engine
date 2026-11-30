package ucichess

import chess.{Move, Position}
import chess.format.Uci
import chess.opening.OpeningDb
import scala.collection.mutable
import scala.util.Random

/** オープニングブックの局面と候補手を構造化して返す。 */
object OpeningBook:
  // 各局面キーに対して、次の一手の UCI 文字列をエントリ順に格納する。
  // 同じ手が複数のライン（例: 3. e4 Nf6 と 3. e4 b5）に登場する場合、
  // その手は出現回数ぶん重複して格納される。これが確率の重みとなる。
  private lazy val entries: Map[String, Vector[String]] =
    val candidatesByPosition = mutable.HashMap.empty[String, mutable.ArrayBuffer[String]]
    OpeningDb.all.iterator.map(_.uci.value).foreach: line =>
      val prefix = new StringBuilder
      line.split(" ").iterator.filter(_.nonEmpty).foreach: move =>
        val position = prefix.toString
        candidatesByPosition.getOrElseUpdate(position, mutable.ArrayBuffer.empty) += move
        if prefix.nonEmpty then prefix.append(' ')
        prefix.append(move)
    candidatesByPosition.iterator.map { case (position, moves) =>
      position -> moves.toVector
    }.toMap

  /**
   * 指定局面の次の一手候補を返す。同じ手が複数ラインに現れる場合は重複して含まれる。
   * 呼び出し元はこの重みを用いて確率的に手を選択できる。
   */
  def candidates(history: List[String]): Vector[String] =
    entries.getOrElse(history.mkString(" "), Vector.empty)

  private[ucichess] def preload(): Unit =
    entries
    ()

  /**
   * オープニングブックから次の一手を選択する。
   *
   * 候補手リスト（重複あり）の要素数を N とするとき、0〜N-1 はブックの手を選ぶ、
   * N は探索を使う（None を返す）という (N+1) 択の乱択を行う。
   * これにより各ブック手は出現回数に比例した確率で選ばれ、
   * 探索が選ばれる確率は 1/(N+1) となる。
   *
   * 例: 候補が [Qa4+, e4, e4]（N=3）の場合
   *   Qa4+: 1/4、e4: 2/4、探索: 1/4
   */
  def pickMove(history: List[String], position: Position): Option[Move] =
    val bookMoves = candidates(history)
    if bookMoves.isEmpty then None
    else
      // N+1 択で探索スロット（index N）を含めて選ぶ
      val roll = Random.nextInt(bookMoves.size + 1)
      if roll == bookMoves.size then
        None // 探索を使うよう呼び出し元へ委ねる
      else
        // roll 番目から順に有効な手を探す（無効な UCI 文字列をスキップするため）
        bookMoves.indices.iterator
          .map(offset => bookMoves((roll + offset) % bookMoves.size))
          .flatMap: candidate =>
            Uci.Move(candidate)
              .flatMap(_.apply(position).toOption)
              .flatMap(_.move)
              .filter: move =>
                move.after.kingPosOf(!position.color).isDefined &&
                  !move.castle.exists(castle => castle.isStandard && move.dest == castle.rook)
          .nextOption()
