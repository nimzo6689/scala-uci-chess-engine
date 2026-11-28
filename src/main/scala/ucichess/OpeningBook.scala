package ucichess

import chess.Move
import chess.format.Uci
import chess.opening.OpeningDb
import scala.util.Random

/** オープニングブックの局面と候補手を構造化して返す。 */
object OpeningBook:
  private lazy val entries: Map[String, Vector[String]] =
    OpeningDb.all.iterator.map(_.uci.value).foldLeft(Map.empty[String, Vector[String]]):
      (book, line) =>
        val moves = line.split(" ").iterator.filter(_.nonEmpty).toVector
        moves
          .scanLeft("")((prefix, move) => if prefix.isEmpty then move else s"$prefix $move")
          .zip(moves)
          .foldLeft(book):
            case (acc, (prefix, move)) =>
              val candidates = acc.getOrElse(prefix, Vector.empty)
              if candidates.contains(move) then acc
              else acc.updated(prefix, candidates :+ move)

  def candidates(history: List[String]): Vector[String] =
    entries.getOrElse(history.mkString(" "), Vector.empty)

  def pickMove(history: List[String], legalMoves: List[Move]): Option[Move] =
    val candidateSet = candidates(history).toSet
    if candidateSet.isEmpty then None
    else
      val bookMoves = legalMoves.filter(move => candidateSet.contains(Uci(move).uci))
      if bookMoves.isEmpty then None
      else Some(bookMoves(Random.nextInt(bookMoves.size)))
