package ucichess

import chess.{Move, Position}
import chess.format.Uci
import chess.opening.OpeningDb
import scala.collection.mutable
import scala.util.Random

/** オープニングブックの局面と候補手を構造化して返す。 */
object OpeningBook:
  private lazy val entries: Map[String, Vector[String]] =
    val candidatesByPosition = mutable.HashMap.empty[String, mutable.HashSet[String]]
    OpeningDb.all.iterator.map(_.uci.value).foreach: line =>
      val prefix = new StringBuilder
      line.split(" ").iterator.filter(_.nonEmpty).foreach: move =>
        val position = prefix.toString
        candidatesByPosition.getOrElseUpdate(position, mutable.HashSet.empty) += move
        if prefix.nonEmpty then prefix.append(' ')
        prefix.append(move)
    candidatesByPosition.iterator.map { case (position, moves) =>
      position -> moves.toVector
    }.toMap

  def candidates(history: List[String]): Vector[String] =
    entries.getOrElse(history.mkString(" "), Vector.empty)

  private[ucichess] def preload(): Unit =
    entries
    ()

  def pickMove(history: List[String], position: Position): Option[Move] =
    val bookMoves = candidates(history)
    if bookMoves.isEmpty then None
    else
      val start = Random.nextInt(bookMoves.size)
      bookMoves.indices.iterator
        .map(index => bookMoves((start + index) % bookMoves.size))
        .flatMap: candidate =>
          Uci.Move(candidate)
            .flatMap(_.apply(position).toOption)
            .flatMap(_.move)
            .filter: move =>
              move.after.kingPosOf(!position.color).isDefined &&
                !move.castle.exists(castle => castle.isStandard && move.dest == castle.rook)
        .nextOption()
