package chess.format

import chess.*
import Color.*

final case class FenFull(value: String)

final case class PositionWithMoveNumber(position: Position)

object Fen:
  type Full = FenFull
  val Full: FenFull.type = FenFull

  def readWithMoveNumber(
      variant: chess.variant.Standard.type,
      fen: FenFull
  ): Option[PositionWithMoveNumber] =
    val fields = fen.value.trim.split("\\s+").toList
    fields match
      case placement :: activeColor :: castling :: enPassant :: halfmove :: fullmove :: Nil =>
        for
          board <- readBoard(placement)
          color <- activeColor match
            case "w" => Some(White)
            case "b" => Some(Black)
            case _   => None
          halfmoveClock <- halfmove.toIntOption.filter(_ >= 0)
          fullmoveNumber <- fullmove.toIntOption.filter(_ > 0)
          epSquare <- if enPassant == "-" then Some(None) else Square.fromUci(enPassant).map(Some(_))
          rights <- readCastling(castling)
          if board.byPiece(White, Role.King).count == 1
          if board.byPiece(Black, Role.King).count == 1
          if !board.pawns.squares.exists(square => square.rank.value == 0 || square.rank.value == 7)
        yield PositionWithMoveNumber(
          Position.fromFen(board, color, rights, epSquare, halfmoveClock, fullmoveNumber)
        )
      case _ => None

  private def readBoard(placement: String): Option[Board] =
    val rows = placement.split("/", -1).toList
    if rows.size != 8 then None
    else
      rows.zipWithIndex.foldLeft(Option(Board.empty)):
        case (Some(board), (row, rowIndex)) =>
          val rank = 7 - rowIndex
          val parsedRow = row.foldLeft(Option((board, 0))):
            case (Some((current, file)), symbol) if symbol >= '1' && symbol <= '8' =>
              Some((current, file + symbol - '0'))
            case (Some((current, file)), symbol) =>
              val role = roleOf(symbol.toLower)
              val color = if symbol.isUpper then White else Black
              (role, Square(file, rank)) match
                case (Some(pieceRole), Some(square)) =>
                  Some((current.place(square, Some(Piece(color, pieceRole))), file + 1))
                case _ => None
            case (None, _) => None
          parsedRow.filter(_._2 == 8).map(_._1)
        case (None, _) => None

  private def roleOf(symbol: Char): Option[Role] =
    symbol match
      case 'p' => Some(Role.Pawn)
      case 'n' => Some(Role.Knight)
      case 'b' => Some(Role.Bishop)
      case 'r' => Some(Role.Rook)
      case 'q' => Some(Role.Queen)
      case 'k' => Some(Role.King)
      case _   => None

  private def readCastling(value: String): Option[Set[Char]] =
    if value == "-" then Some(Set.empty)
    else if value.nonEmpty && value.forall("KQkq".contains(_)) && value.distinct.length == value.length then
      Some(value.toSet)
    else None

final case class Uci(uci: String)

object Uci:
  def apply(move: Move): Uci = Uci(move.uci)

  final case class MoveText(from: Square, to: Square, promotion: Option[Role]):
    def apply(position: Position): Either[String, Move] =
      position.legalMoves
        .find(move => move.from == from && move.to == to && move.promotion == promotion)
        .toRight(s"illegal UCI move: ${Square.toUci(from)}${Square.toUci(to)}")

  object Move:
    def apply(text: String): Option[MoveText] =
      if text.length != 4 && text.length != 5 then None
      else
        val from = Square.fromUci(text.substring(0, 2))
        val to = Square.fromUci(text.substring(2, 4))
        val promotion =
          if text.length == 4 then Some(None)
          else
            text.charAt(4).toLower match
              case 'q' => Some(Some(Role.Queen))
              case 'r' => Some(Some(Role.Rook))
              case 'b' => Some(Some(Role.Bishop))
              case 'n' => Some(Some(Role.Knight))
              case _   => None
        for
          origin <- from
          destination <- to
          role <- promotion
        yield MoveText(origin, destination, role)
