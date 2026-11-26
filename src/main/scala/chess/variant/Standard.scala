package chess.variant

import chess.*
import Color.*

object Standard:
  val initialPosition: Position =
    val backRank =
      List(Role.Rook, Role.Knight, Role.Bishop, Role.Queen, Role.King, Role.Bishop, Role.Knight, Role.Rook)
    val pieces =
      backRank.zipWithIndex.flatMap { case (role, file) =>
        List(
          Square(file, 0).get -> Piece(White, role),
          Square(file, 1).get -> Piece(White, Role.Pawn),
          Square(file, 6).get -> Piece(Black, Role.Pawn),
          Square(file, 7).get -> Piece(Black, role)
        )
      }
    Position.fromFen(
      Board.fromPieces(pieces),
      White,
      Set('K', 'Q', 'k', 'q'),
      None,
      0,
      1
    )
