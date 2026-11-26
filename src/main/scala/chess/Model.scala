package chess

enum Color:
  case White, Black

  def white: Boolean = this == White

  def unary_! : Color =
    if white then Black else White

object Color:
  val all: List[Color] = List(White, Black)

enum Role:
  case Pawn, Knight, Bishop, Rook, Queen, King

final case class Piece(color: Color, role: Role)

final case class Rank(value: Int)
final case class File(value: Int)

final case class Square private (index: Int):
  def rank: Rank = Rank(index / 8)
  def file: File = File(index % 8)
  def bb: Bitboard = Bitboard(1L << index)
  def xDist(other: Square): Int = math.abs(file.value - other.file.value)
  def yDist(other: Square): Int = math.abs(rank.value - other.rank.value)

  def kingAttacks: Bitboard =
    Square.offsets(this, List((-1, -1), (0, -1), (1, -1), (-1, 0), (1, 0), (-1, 1), (0, 1), (1, 1)))

  def knightAttacks: Bitboard =
    Square.offsets(
      this,
      List((-2, -1), (-2, 1), (-1, -2), (-1, 2), (1, -2), (1, 2), (2, -1), (2, 1))
    )

  def pawnAttacks(color: Color): Bitboard =
    val direction = if color.white then 1 else -1
    Square.offsets(this, List((-1, direction), (1, direction)))

  def bishopAttacks(occupied: Bitboard): Bitboard =
    Square.rays(this, occupied, List((-1, -1), (1, -1), (-1, 1), (1, 1)))

  def rookAttacks(occupied: Bitboard): Bitboard =
    Square.rays(this, occupied, List((-1, 0), (1, 0), (0, -1), (0, 1)))

  def queenAttacks(occupied: Bitboard): Bitboard = bishopAttacks(occupied) | rookAttacks(occupied)

object Square:
  def apply(file: Int, rank: Int): Option[Square] =
    if file >= 0 && file < 8 && rank >= 0 && rank < 8 then Some(new Square(rank * 8 + file))
    else None

  private[chess] def fromIndex(index: Int): Square = new Square(index)

  def fromUci(text: String): Option[Square] =
    if text.length != 2 then None
    else
      val file = text.charAt(0) - 'a'
      val rank = text.charAt(1) - '1'
      Square(file, rank)

  def toUci(square: Square): String =
    s"${('a' + square.file.value).toChar}${('1' + square.rank.value).toChar}"

  private def offsets(square: Square, offsets: List[(Int, Int)]): Bitboard =
    offsets.foldLeft(Bitboard.empty):
      case (attacks, (fileOffset, rankOffset)) =>
        Square(square.file.value + fileOffset, square.rank.value + rankOffset)
          .fold(attacks)(target => attacks | target.bb)

  private def rays(square: Square, occupied: Bitboard, directions: List[(Int, Int)]): Bitboard =
    directions.foldLeft(Bitboard.empty):
      case (attacks, (fileStep, rankStep)) =>
        def walk(file: Int, rank: Int, result: Bitboard): Bitboard =
          Square(file, rank) match
            case None => result
            case Some(target) =>
              val next = result | target.bb
              if (occupied & target.bb).nonEmpty then next
              else walk(file + fileStep, rank + rankStep, next)
        walk(square.file.value + fileStep, square.rank.value + rankStep, attacks)

final case class Bitboard private[chess] (bits: Long):
  def |(other: Bitboard): Bitboard = Bitboard(bits | other.bits)
  def &(other: Bitboard): Bitboard = Bitboard(bits & other.bits)
  def &(other: SquareSet): Bitboard =
    other.squares.foldLeft(Bitboard.empty)((result, square) => result | square.bb) & this
  def unary_~ : Bitboard = Bitboard(~bits)
  def <<(shift: Int): Bitboard = Bitboard(bits << shift)
  def >>>(shift: Int): Bitboard = Bitboard(bits >>> shift)
  def contains(square: Square): Boolean = (bits & (1L << square.index)) != 0L
  def nonEmpty: Boolean = bits != 0L
  def count: Int = java.lang.Long.bitCount(bits)

object Bitboard:
  val empty: Bitboard = Bitboard(0L)

final case class SquareSet(squares: List[Square]):
  def fold[A](ifEmpty: => A)(f: (A, Square) => A): A =
    squares.foldLeft(ifEmpty)(f)

  def count: Int = squares.size
  def moreThanOne: Boolean = squares.size > 1

final case class Board private (private val cells: Vector[Option[Piece]]):
  def pieceAt(square: Square): Option[Piece] = cells(square.index)

  def pieces: List[(Square, Piece)] =
    cells.iterator.zipWithIndex.collect:
      case (Some(piece), index) => (Square.fromIndex(index), piece)
    .toList

  def byPiece(color: Color, role: Role): SquareSet =
    SquareSet(pieces.collect { case (square, Piece(`color`, `role`)) => square })

  def byColor(color: Color): Bitboard =
    pieces.foldLeft(Bitboard.empty):
      case (result, (square, piece)) =>
        if piece.color == color then result | square.bb else result

  def occupied: Bitboard =
    pieces.foldLeft(Bitboard.empty) { case (result, (square, _)) => result | square.bb }

  def pawns: SquareSet = SquareSet(pieces.collect { case (square, Piece(_, Role.Pawn)) => square })

  def attackers(target: Square, by: Color): Bitboard =
    pieces.foldLeft(Bitboard.empty):
      case (result, (square, piece)) if piece.color == by =>
        if Position.attacksFrom(square, piece, occupied).contains(target) then result | square.bb
        else result
      case (result, _) => result

  private[chess] def place(square: Square, piece: Option[Piece]): Board =
    Board(cells.updated(square.index, piece))

object Board:
  val empty: Board = Board(Vector.fill(64)(None))

  def fromPieces(pieces: Iterable[(Square, Piece)]): Board =
    pieces.foldLeft(empty) { case (board, (square, piece)) => board.place(square, Some(piece)) }
