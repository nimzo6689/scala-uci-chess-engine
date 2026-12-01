package ucichess

import chess.*
import chess.Bitboard.*
import chess.Color.*
import chess.Role.*

object Evaluation:
  private val TotalPhase = 24
  private val PhaseScale = 256
  private val PassedPawnBonus: Vector[Int] =
    Vector(0, 10, 20, 40, 70, 110, 160, 0)
  private val MobilityBonuses: Map[Role, Vector[Int]] = Map(
    Knight -> Vector(-20, -10, 0, 10, 15, 20, 25, 30, 35),
    Bishop -> Vector(-20, -10, 0, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60),
    Rook   -> Vector(-20, -10, 0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60),
    Queen  -> Vector(
      -40, -20, 0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55,
      60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125
    )
  )

  private final case class PhaseScore(mg: Int = 0, eg: Int = 0):
    def +(other: PhaseScore): PhaseScore =
      PhaseScore(mg + other.mg, eg + other.eg)

    def *(factor: Int): PhaseScore =
      PhaseScore(mg * factor, eg * factor)

    def interpolate(phase: Int): Int =
      val phaseScaled =
        ((TotalPhase - phase) * PhaseScale + TotalPhase / 2) / TotalPhase
      eg + ((mg - eg) * phaseScaled) / PhaseScale

  private object PhaseScore:
    val Zero: PhaseScore = PhaseScore(0, 0)
    def uniform(value: Int): PhaseScore = PhaseScore(value, value)

  extension (color: Color)
    private def sign: Int = if color.white then 1 else -1

    private def relativeRank(square: Square): Int =
      if color.white then square.rank.value else 7 - square.rank.value

    private def isAheadOf(target: Square, origin: Square): Boolean =
      if color.white then target.rank.value > origin.rank.value
      else target.rank.value < origin.rank.value

    private def isInOutpostRank(square: Square): Boolean =
      val rank = color.relativeRank(square)
      rank >= 3 && rank <= 5

    private def eighthRankValue: Int =
      if color.white then 7 else 0

  private def pieceSquareTable(rows: Vector[Int]*): Vector[Int] =
    rows.flatten.toVector

  private val MidgamePieceSquare: Map[Role, Vector[Int]] = Map(
    Pawn -> pieceSquareTable(
      Vector(0, 0, 0, 0, 0, 0, 0, 0),
      Vector(-5, 10, 10, -20, -20, 10, 10, -5),
      Vector(0, 0, -10, 5, 5, 0, 0, 0),
      Vector(0, -10, 10, 20, 20, 10, 5, 0),
      Vector(10, 10, 15, 25, 25, 15, 10, 10),
      Vector(15, 15, 20, 30, 30, 20, 15, 15),
      Vector(30, 30, 30, 40, 40, 30, 30, 30),
      Vector(0, 0, 0, 0, 0, 0, 0, 0)
    ),
    Knight -> pieceSquareTable(
      Vector(-30, -20, -10, -10, -10, -10, -20, -30),
      Vector(-20, -10, 5, 5, 5, 5, -10, -20),
      Vector(-20, 5, 15, 15, 15, 15, 5, -20),
      Vector(-10, 5, 15, 20, 20, 15, 5, -10),
      Vector(-10, 5, 15, 25, 25, 15, 5, -10),
      Vector(-20, 5, 10, 15, 15, 10, 5, -20),
      Vector(-20, 0, 0, 0, 0, 0, 0, -20),
      Vector(-30, -10, -10, -10, -10, -10, -20, -30)
    ),
    Bishop -> pieceSquareTable(
      Vector(-20, -10, -10, -10, -10, -10, -10, -20),
      Vector(-10, 10, 5, 5, 5, 5, 10, -10),
      Vector(-10, 5, 5, 15, 15, 5, 5, -10),
      Vector(-10, 5, 5, 15, 15, 5, 5, -10),
      Vector(-10, 5, 10, 20, 20, 10, 5, -10),
      Vector(-10, 10, 10, 15, 15, 10, 10, -10),
      Vector(-10, 10, 5, 5, 5, 5, 10, -10),
      Vector(-20, -10, -10, -10, -10, -10, -10, -20)
    ),
    Rook -> pieceSquareTable(
      Vector(0, 0, 5, 10, 10, 5, 0, 0),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(10, 15, 15, 20, 20, 15, 15, 10),
      Vector(0, 0, 0, 5, 5, 0, 0, 0)
    ),
    Queen -> pieceSquareTable(
      Vector(-20, -10, -10, -5, -5, -10, -10, -20),
      Vector(-10, 0, 0, 0, 0, 0, 0, -10),
      Vector(-10, 0, 5, 5, 5, 5, 0, -10),
      Vector(-5, 0, 5, 5, 5, 5, 0, -5),
      Vector(-5, 0, 5, 5, 5, 5, 0, -5),
      Vector(-10, 5, 5, 5, 5, 5, 5, -10),
      Vector(-10, 0, 5, 5, 5, 5, 0, -10),
      Vector(-20, -10, -10, -5, -5, -10, -10, -20)
    ),
    King -> pieceSquareTable(
      Vector(30, 20, 5, -10, -10, 5, 20, 30),
      Vector(10, 10, -15, -30, -30, -15, 10, 10),
      Vector(-20, -20, -20, -20, -20, -20, -20, -20),
      Vector(-20, -30, -30, -40, -40, -30, -30, -20),
      Vector(-30, -40, -40, -50, -50, -40, -40, -30),
      Vector(-30, -40, -40, -50, -50, -40, -40, -30),
      Vector(-30, -40, -40, -50, -50, -40, -40, -30),
      Vector(-30, -40, -40, -50, -50, -40, -40, -30)
    )
  )

  private val EndgamePieceSquare: Map[Role, Vector[Int]] = Map(
    Pawn -> pieceSquareTable(
      Vector(0, 0, 0, 0, 0, 0, 0, 0),
      Vector(0, 0, 0, 0, 0, 0, 0, 0),
      Vector(10, 10, 10, 10, 10, 10, 10, 10),
      Vector(20, 20, 20, 20, 20, 20, 20, 20),
      Vector(30, 30, 30, 30, 30, 30, 30, 30),
      Vector(40, 40, 40, 40, 40, 40, 40, 40),
      Vector(60, 60, 60, 60, 60, 60, 60, 60),
      Vector(0, 0, 0, 0, 0, 0, 0, 0)
    ),
    Knight -> pieceSquareTable(
      Vector(-20, -10, -5, -5, -5, -5, -10, -20),
      Vector(-10, 0, 0, 0, 0, 0, 0, -10),
      Vector(-10, 5, 5, 5, 5, 5, 5, -10),
      Vector(-5, 5, 5, 10, 10, 5, 5, -5),
      Vector(-5, 5, 5, 10, 10, 5, 5, -5),
      Vector(-10, 5, 5, 5, 5, 5, 5, -10),
      Vector(-10, 0, 0, 0, 0, 0, 0, -10),
      Vector(-20, -10, -5, -5, -5, -5, -10, -20)
    ),
    Bishop -> pieceSquareTable(
      Vector(-10, -5, -5, -5, -5, -5, -5, -10),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 5, 5, 5, 5, 0, -5),
      Vector(-5, 0, 5, 5, 5, 5, 0, -5),
      Vector(-5, 0, 5, 5, 5, 5, 0, -5),
      Vector(-5, 0, 5, 5, 5, 5, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-10, -5, -5, -5, -5, -5, -5, -10)
    ),
    Rook -> pieceSquareTable(
      Vector(0, 0, 0, 0, 0, 0, 0, 0),
      Vector(0, 0, 0, 0, 0, 0, 0, 0),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(-5, 0, 0, 0, 0, 0, 0, -5),
      Vector(15, 20, 20, 25, 25, 20, 20, 15),
      Vector(10, 10, 10, 10, 10, 10, 10, 10)
    ),
    King -> pieceSquareTable(
      Vector(-20, -10, -10, -10, -10, -10, -10, -20),
      Vector(-10, 0, 0, 0, 0, 0, 0, -10),
      Vector(-10, 0, 10, 20, 20, 10, 0, -10),
      Vector(-10, 0, 10, 30, 30, 10, 0, -10),
      Vector(-10, 0, 10, 30, 30, 10, 0, -10),
      Vector(-10, 0, 10, 20, 20, 10, 0, -10),
      Vector(-10, 0, 0, 0, 0, 0, 0, -10),
      Vector(-20, -10, -10, -10, -10, -10, -10, -20)
    )
  )

  private def pieceValue(role: Role): Int =
    role match
      case Pawn   => 100
      case Knight => 320
      case Bishop => 300
      case Rook   => 500
      case Queen  => 900
      case King   => 20000

  private def phaseWeight(role: Role): Int =
    role match
      case Knight | Bishop => 1
      case Rook            => 2
      case Queen           => 4
      case _               => 0

  /** 駒の色に応じて中盤・終盤の piece-square table を参照する。 */
  private def pieceSquareValue(
      table: Map[Role, Vector[Int]],
      role: Role,
      square: Square,
      color: Color
  ): Int =
    table.get(role).fold(0): values =>
      values(color.relativeRank(square) * 8 + square.file.value)

  /** 指定したポーンが敵ポーンから前方の通過を妨げられていないか判定する。 */
  private def isPassedPawn(
      square: Square,
      color: Color,
      enemyPawns: List[Square]
  ): Boolean =
    !enemyPawns.exists: enemy =>
      math.abs(enemy.file.value - square.file.value) <= 1 &&
        color.isAheadOf(enemy, square)

  /** ポーンの重ね、孤立、パスドポーンを中盤・終盤スコアに換算する。 */
  private def pawnStructure(position: Position): PhaseScore =
    val scores = for
      color <- Color.all
      pawns = position.board.byPiece(color, Pawn).squares
      enemyPawns = position.board.byPiece(!color, Pawn).squares
      square <- pawns
    yield
      val file = square.file.value
      val doubled = pawns.exists(p => p != square && p.file.value == file)
      val isolated = !pawns.exists(p => math.abs(p.file.value - file) == 1)
      val passed = isPassedPawn(square, color, enemyPawns)
      val progress = color.relativeRank(square)
      val penalty = (if doubled then 10 else 0) + (if isolated then 15 else 0)
      val passedEg = if passed then PassedPawnBonus(progress) else 0
      val passedMg = passedEg / 2
      PhaseScore(passedMg - penalty, passedEg - penalty) * color.sign

    scores.foldLeft(PhaseScore.Zero)(_ + _)

  /** 1マスからの基本的な攻撃マスを、駒種と占有状況に応じて返す。 */
  private def attacksFrom(
      role: Role,
      square: Square,
      occupied: Bitboard
  ): Bitboard =
    role match
      case Knight => square.knightAttacks
      case Bishop => square.bishopAttacks(occupied)
      case Rook   => square.rookAttacks(occupied)
      case Queen  => square.queenAttacks(occupied)
      case King   => square.kingAttacks
      case Pawn   => Bitboard.empty

  /** 指定陣営のポーンが支配するマスの集合を作る。 */
  private def pawnAttackMap(position: Position, color: Color): Bitboard =
    position.board
      .byPiece(color, Pawn)
      .fold(Bitboard.empty)((attacks, square) => attacks | square.pawnAttacks(color))

  /** ナイト、ビショップ、ルーク、クイーンの移動可能マス数をスコア化する。 */
  private def mobility(position: Position): PhaseScore =
    val occupied = position.board.occupied
    val pawnDangers = Map(
      White -> pawnAttackMap(position, Black),
      Black -> pawnAttackMap(position, White)
    )

    position.pieces.foldLeft(PhaseScore.Zero):
      case (total, (square, piece)) =>
        MobilityBonuses.get(piece.role).fold(total): bonuses =>
          val friendly = position.board.byColor(piece.color)
          val available =
            attacksFrom(piece.role, square, occupied) & ~friendly & ~pawnDangers(piece.color)
          val bonus = bonuses(available.count)
          total + PhaseScore.uniform(bonus) * piece.color.sign

  /** キング周辺と前方・後方の拡張領域を表すビットボードを作る。 */
  private def kingZone(square: Square): Bitboard =
    val adjacent = square.kingAttacks | square.bb
    adjacent |
      (if square.rank.value < 7 then adjacent << 8 else Bitboard.empty) |
      (if square.rank.value > 0 then adjacent >>> 8 else Bitboard.empty)

  /** キング付近のポーンによるシールドを数えてボーナスにする。 */
  private def pawnShield(position: Position, color: Color, king: Square): Int =
    val kingRank = color.relativeRank(king)
    if kingRank > 2 then 0
    else
      val shieldRanks = Set(kingRank + 1, kingRank + 2)
      val count = position.board.byPiece(color, Pawn).squares.count: pawn =>
        shieldRanks.contains(color.relativeRank(pawn)) &&
          math.abs(pawn.file.value - king.file.value) <= 1
      count * 10

  /** キングゾーンへの敵駒の攻撃量とポーンシールドを評価する。 */
  private def kingSafety(position: Position, color: Color): Int =
    position.kingPosOf(color).fold(0): king =>
      val zone = kingZone(king)
      val attackerWeights = position.pieces.iterator.collect:
        case (square, piece)
            if piece.color != color && piece.role != Pawn && piece.role != King &&
              (attacksFrom(piece.role, square, position.board.occupied) & zone).nonEmpty =>
          piece.role match
            case Knight | Bishop => 2
            case Rook            => 3
            case Queen           => 5
            case _               => 0
      .toList

      val danger =
        if attackerWeights.size > 1 then
          val units = attackerWeights.sum
          units * units
        else 0

      color.sign * (pawnShield(position, color, king) - danger)

  /** 敵キングの進行方向へ迫るポーンストームを評価する。 */
  private def pawnStorm(position: Position): Int =
    def stormBy(attacker: Color): Int =
      val defender = !attacker
      position.kingPosOf(defender).fold(0): king =>
        position.board.byPiece(attacker, Pawn).squares.collect:
          case pawn
              if math.abs(pawn.file.value - king.file.value) <= 1 &&
                defender.isAheadOf(pawn, king) =>
            val rankDistance = defender.relativeRank(pawn) - defender.relativeRank(king)
            5 * (6 - rankDistance)
        .sum

    stormBy(White) - stormBy(Black)

  /** 支持され、敵ポーンに妨害されないアウトポスト駒へボーナスを与える。 */
  private def outposts(position: Position): PhaseScore =
    val scores = for
      color <- Color.all
      enemyPawns = position.board.byPiece(!color, Pawn).squares
      friendlyPawns = position.board.byPiece(color, Pawn)
      role <- List(Knight, Bishop)
      square <- position.board.byPiece(color, role).squares
      if color.isInOutpostRank(square)
      if (position.board.attackers(square, color) & friendlyPawns).nonEmpty
      if !enemyPawns.exists: pawn =>
        math.abs(pawn.file.value - square.file.value) == 1 && color.isAheadOf(pawn, square)
    yield
      val bonus = if role == Bishop then 10 else 20
      PhaseScore(bonus, bonus / 2) * color.sign

    scores.foldLeft(PhaseScore.Zero)(_ + _)

  /** 両ビショップを保持している陣営へボーナスを与える。 */
  private def bishopPair(position: Position): Int =
    val bonus = 30 + (16 - position.board.pawns.count) * 2
    Color.all.collect:
      case color if position.board.byPiece(color, Bishop).moreThanOne => color.sign * bonus
    .sum

  /** 敵キングに近い白黒の駒の配置をトロピズムとして評価する。 */
  private def kingTropism(position: Position): Int =
    val attackingPieces = position.pieces.iterator.collect:
      case (square, piece) if piece.role != Pawn && piece.role != King =>
        (square, piece.color)
    .toList

    def tropismBy(attacker: Color): Int =
      position.kingPosOf(!attacker).fold(0): enemyKing =>
        attackingPieces.collect:
          case (square, color) if color == attacker =>
            2 * (14 - square.xDist(enemyKing) - square.yDist(enemyKing))
        .sum

    tropismBy(White) - tropismBy(Black)

  /** オープンファイル、半オープンファイル、7段目のルークを評価する。 */
  private def rooksOnFiles(position: Position): Int =
    val scores = for
      color <- Color.all
      ownPawns = position.board.byPiece(color, Pawn).squares
      enemyPawns = position.board.byPiece(!color, Pawn).squares
      enemyKingOnEighth = position.kingPosOf(!color).exists(_.rank.value == color.eighthRankValue)
      square <- position.board.byPiece(color, Rook).squares
    yield
      val fileBonus =
        if ownPawns.exists(_.file == square.file) then 0
        else if enemyPawns.exists(_.file == square.file) then 8
        else 20
      val seventhRankBonus =
        if color.relativeRank(square) == 6 && enemyKingOnEighth then 20 else 0
      color.sign * (fileBonus + seventhRankBonus)

    scores.sum

  private def materialAndPst(position: Position): (PhaseScore, Int) =
    position.pieces.foldLeft((PhaseScore.Zero, TotalPhase)):
      case ((score, currentPhase), (square, piece)) =>
        val value = pieceValue(piece.role)
        val mg = value + pieceSquareValue(MidgamePieceSquare, piece.role, square, piece.color)
        val eg = value + pieceSquareValue(EndgamePieceSquare, piece.role, square, piece.color)
        (score + PhaseScore(mg, eg) * piece.color.sign, currentPhase - phaseWeight(piece.role))

  /** 局面全体の駒得、盤上配置、構造、安全性を中盤・終盤スコアへ統合する。 */
  def evaluate(position: Position): Int =
    val (materialScore, phase) = materialAndPst(position)
    val shared = PhaseScore.uniform(bishopPair(position) + rooksOnFiles(position))
    val midgameOnly =
      kingSafety(position, White) +
        kingSafety(position, Black) +
        kingTropism(position) +
        pawnStorm(position) +
        position.color.sign * 20

    val base =
      materialScore +
        pawnStructure(position) +
        mobility(position) +
        outposts(position) +
        shared
    val total = base.copy(mg = base.mg + midgameOnly)

    val whiteScore = total.interpolate(phase)
    position.color.sign * whiteScore
