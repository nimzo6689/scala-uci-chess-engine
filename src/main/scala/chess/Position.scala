package chess

import Color.*
import Role.*

final case class Check(yes: Boolean)

final case class Move(
    from: Square,
    to: Square,
    promotion: Option[Role],
    captures: Boolean,
    promotes: Boolean,
    after: Position
):
  def uci: String =
    val suffix = promotion.fold("") {
      case Queen  => "q"
      case Rook   => "r"
      case Bishop => "b"
      case Knight => "n"
      case _      => ""
    }
    s"${Square.toUci(from)}${Square.toUci(to)}$suffix"

private final case class Candidate(from: Square, to: Square, promotion: Option[Role] = None)

final case class Position private[chess] (
    board: Board,
    color: Color,
    castlingRights: Set[Char],
    enPassant: Option[Square],
    halfmoveClock: Int,
    fullmoveNumber: Int,
    private val priorPositions: List[String]
):
  def pieces: List[(Square, Piece)] = board.pieces

  def kingPosOf(side: Color): Option[Square] = board.byPiece(side, King).squares.headOption

  def check: Check = Check(isInCheck(color))

  def checkMate: Boolean = check.yes && legalMoves.isEmpty

  def autoDraw: Boolean =
    halfmoveClock >= 100 || insufficientMaterial || isThreefoldRepetition ||
      (!check.yes && legalMoves.isEmpty)

  def legalMoves: List[Move] =
    pseudoMoves.flatMap: candidate =>
      val nextPosition = play(candidate)
      if nextPosition.isInCheck(color) then None
      else
        val captured = board.pieceAt(candidate.to).isDefined ||
          (board.pieceAt(candidate.from).exists(_.role == Pawn) && enPassant.contains(candidate.to))
        Some(
          Move(
            candidate.from,
            candidate.to,
            candidate.promotion,
            captured,
            candidate.promotion.isDefined,
            nextPosition
          )
        )

  private def isInCheck(side: Color): Boolean =
    kingPosOf(side).exists(square => board.attackers(square, !side).nonEmpty)

  private def pseudoMoves: List[Candidate] =
    pieces.collect { case (square, piece) if piece.color == color =>
      piece.role match
        case Pawn   => pawnMoves(square)
        case Knight => jumpMoves(square, square.knightAttacks)
        case Bishop => jumpMoves(square, square.bishopAttacks(board.occupied))
        case Rook   => jumpMoves(square, square.rookAttacks(board.occupied))
        case Queen  => jumpMoves(square, square.queenAttacks(board.occupied))
        case King   => kingMoves(square)
    }.flatten

  private def jumpMoves(square: Square, attacks: Bitboard): List[Candidate] =
    (0 until 64).iterator
      .map(Square.fromIndex)
      .filter: target =>
        attacks.contains(target) &&
          board.pieceAt(target).forall(piece => piece.color != color && piece.role != King)
      .map(target => Candidate(square, target))
      .toList

  private def pawnMoves(square: Square): List[Candidate] =
    val direction = if color.white then 1 else -1
    val startRank = if color.white then 1 else 6
    val promotionRank = if color.white then 7 else 0
    val file = square.file.value
    val rank = square.rank.value
    val forward = Square(file, rank + direction)
    val oneStep =
      forward.filter(target => board.pieceAt(target).isEmpty).toList.flatMap: target =>
        val moves = candidatesForPawn(square, target, promotionRank)
        if rank == startRank then
          Square(file, rank + direction * 2)
            .filter(board.pieceAt(_).isEmpty)
            .fold(moves)(doubleTarget => moves :+ Candidate(square, doubleTarget))
        else moves

    val captures =
      List(-1, 1).flatMap: fileOffset =>
        Square(file + fileOffset, rank + direction).toList.flatMap: target =>
          val occupiedByEnemy =
            board.pieceAt(target).exists(piece => piece.color != color && piece.role != King)
          if occupiedByEnemy || enPassant.contains(target) then
            candidatesForPawn(square, target, promotionRank)
          else Nil

    oneStep ++ captures

  private def candidatesForPawn(from: Square, to: Square, promotionRank: Int): List[Candidate] =
    if to.rank.value == promotionRank then
      List(Queen, Rook, Bishop, Knight).map(role => Candidate(from, to, Some(role)))
    else List(Candidate(from, to))

  private def kingMoves(square: Square): List[Candidate] =
    val normal = jumpMoves(square, square.kingAttacks)
    val homeRank = if color.white then 0 else 7
    if isInCheck(color) || square.file.value != 4 || square.rank.value != homeRank then normal
    else
      val rank = homeRank
      val kingSideRight = if color.white then 'K' else 'k'
      val queenSideRight = if color.white then 'Q' else 'q'
      val kingSide = for
        target <- Square(6, rank).toList
        rookSquare <- Square(7, rank).toList
        if castlingRights.contains(kingSideRight)
        if board.pieceAt(rookSquare).contains(Piece(color, Rook))
        if board.pieceAt(Square(5, rank).get).isEmpty && board.pieceAt(target).isEmpty
        if !isAttacked(Square(5, rank).get, !color) && !isAttacked(target, !color)
      yield Candidate(square, target)
      val queenSide = for
        target <- Square(2, rank).toList
        rookSquare <- Square(0, rank).toList
        if castlingRights.contains(queenSideRight)
        if board.pieceAt(rookSquare).contains(Piece(color, Rook))
        if board.pieceAt(Square(1, rank).get).isEmpty
        if board.pieceAt(Square(2, rank).get).isEmpty
        if board.pieceAt(Square(3, rank).get).isEmpty
        if !isAttacked(Square(3, rank).get, !color) && !isAttacked(target, !color)
      yield Candidate(square, target)
      normal ++ kingSide ++ queenSide

  private def isAttacked(square: Square, by: Color): Boolean =
    board.attackers(square, by).nonEmpty

  private def play(move: Candidate): Position =
    val movingPiece = board.pieceAt(move.from).get
    val isEnPassant = movingPiece.role == Pawn && enPassant.contains(move.to) &&
      board.pieceAt(move.to).isEmpty
    val capturedSquare =
      if isEnPassant then Square(move.to.file.value, move.to.rank.value + (if color.white then -1 else 1)).get
      else move.to
    val wasCapture = board.pieceAt(capturedSquare).isDefined
    val placedPiece = move.promotion.fold(movingPiece)(role => Piece(color, role))
    val afterMove = board
      .place(move.from, None)
      .place(capturedSquare, None)
      .place(move.to, Some(placedPiece))

    val castleRookMove =
      if movingPiece.role != King || move.from.file.value != 4 ||
        math.abs(move.to.file.value - move.from.file.value) != 2 then None
      else
        val rank = move.from.rank.value
        val (rookFrom, rookTo) =
          if move.to.file.value == 6 then (Square(7, rank).get, Square(5, rank).get)
          else (Square(0, rank).get, Square(3, rank).get)
        Some((rookFrom, rookTo))
    val castledBoard =
      castleRookMove.fold(afterMove) { case (rookFrom, rookTo) =>
        afterMove.place(rookFrom, None).place(rookTo, Some(Piece(color, Rook)))
      }

    val nextRights = updateCastlingRights(move, movingPiece, capturedSquare, wasCapture)
    val nextEnPassant =
      if movingPiece.role == Pawn && math.abs(move.to.rank.value - move.from.rank.value) == 2 then
        Square(move.from.file.value, (move.from.rank.value + move.to.rank.value) / 2)
      else None
    val nextHalfmove = if movingPiece.role == Pawn || wasCapture then 0 else halfmoveClock + 1
    Position(
      castledBoard,
      !color,
      nextRights,
      nextEnPassant,
      nextHalfmove,
      fullmoveNumber + (if color == Black then 1 else 0),
      positionKey :: priorPositions
    )

  private def updateCastlingRights(
      move: Candidate,
      movingPiece: Piece,
      capturedSquare: Square,
      wasCapture: Boolean
  ): Set[Char] =
    var rights = castlingRights
    if movingPiece.role == King then
      rights --= (if color.white then Set('K', 'Q') else Set('k', 'q'))
    if movingPiece.role == Rook then rights -= rookRight(move.from)
    if wasCapture then rights -= rookRight(capturedSquare)
    rights

  private def rookRight(square: Square): Char =
    (square.file.value, square.rank.value) match
      case (7, 0) => 'K'
      case (0, 0) => 'Q'
      case (7, 7) => 'k'
      case (0, 7) => 'q'
      case _      => '-'

  private def positionKey: String =
    val placement = pieces
      .sortBy(_._1.index)
      .map { case (square, piece) => s"${square.index}:${piece.color}:${piece.role}" }
      .mkString(",")
    s"$placement|$color|${castlingRights.mkString}|${enPassant.fold("-")(Square.toUci)}"

  private def isThreefoldRepetition: Boolean =
    val current = positionKey
    (current :: priorPositions).count(_ == current) >= 3

  private def insufficientMaterial: Boolean =
    val nonKings = pieces.collect { case (square, piece) if piece.role != King => (square, piece) }
    nonKings match
      case Nil => true
      case List((_, Piece(_, Knight | Bishop))) => true
      case bishops if bishops.forall(_._2.role == Bishop) =>
        bishops.map(_._1).map(square => (square.file.value + square.rank.value) % 2).distinct.size == 1
      case _ => false

object Position:
  private[chess] def attacksFrom(square: Square, piece: Piece, occupied: Bitboard): Bitboard =
    piece.role match
      case Pawn   => square.pawnAttacks(piece.color)
      case Knight => square.knightAttacks
      case Bishop => square.bishopAttacks(occupied)
      case Rook   => square.rookAttacks(occupied)
      case Queen  => square.queenAttacks(occupied)
      case King   => square.kingAttacks

  private[chess] def fromFen(
      board: Board,
      color: Color,
      castlingRights: Set[Char],
      enPassant: Option[Square],
      halfmoveClock: Int,
      fullmoveNumber: Int
  ): Position =
    Position(board, color, castlingRights, enPassant, halfmoveClock, fullmoveNumber, Nil)
