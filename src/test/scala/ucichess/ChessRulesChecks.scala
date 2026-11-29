package ucichess

import chess.*
import chess.format.{Fen, Uci}
import chess.variant.Standard

class ChessRulesChecks extends munit.FunSuite:
  test("initial position perft"):
    assertEquals(perft(Standard.initialPosition, 1), 20L)
    assertEquals(perft(Standard.initialPosition, 2), 400L)
    assertEquals(perft(Standard.initialPosition, 3), 8902L)

  test("castling, en passant, and promotions are legal"):
    val castlingPosition = readFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
    val castlingMoves = ChessRules.legalMoves(castlingPosition).map(_.toUci.uci).toSet
    assert(castlingMoves.contains("e1g1"))
    assert(castlingMoves.contains("e1c1"))

    val enPassantPosition = readFen("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1")
    assert(ChessRules.legalMoves(enPassantPosition).exists(_.toUci.uci == "e5d6"))

    val promotionPosition = readFen("4k3/P7/8/8/8/8/8/4K3 w - - 0 1")
    assert(
      List("a7a8q", "a7a8r", "a7a8b", "a7a8n").forall(move =>
        ChessRules.legalMoves(promotionPosition).exists(_.toUci.uci == move)
      )
    )

  test("Kiwipete perft"):
    val kiwipete = readFen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1")
    assertEquals(perft(kiwipete, 1), 48L)
    assertEquals(perft(kiwipete, 2), 2039L)
    assertEquals(perft(kiwipete, 3), 97862L)

  test("pinned pieces and discovered checks"):
    val position = readFen("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1")
    assertEquals(perft(position, 1), 14L)
    assertEquals(perft(position, 2), 191L)
    assertEquals(perft(position, 3), 2812L)

  test("promotion and check evasion perft"):
    val position = readFen("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1")
    assertEquals(perft(position, 1), 6L)
    assertEquals(perft(position, 2), 264L)

  test("UCI move validation"):
    assert(Uci.Move("e2e4").exists(_.apply(Standard.initialPosition).isRight))
    assert(Uci.Move("e2e5").exists(_.apply(Standard.initialPosition).isLeft))
    val kingCapture = readFen("4k3/4Q3/8/8/8/8/8/4K3 w - - 0 1")
    assert(!ChessRules.legalMoves(kingCapture).exists(_.toUci.uci == "e7e8"))
    assert(
      UciEngine.parsePosition(
        List("fen", "4k3/4Q3/8/8/8/8/8/4K3", "w", "-", "-", "0", "1", "moves", "e7e8")
      ).isLeft
    )
    assert(Fen.readWithMoveNumber(Standard, Fen.Full("invalid")).isEmpty)

  test("opening book selects a legal continuation"):
    val initialMoves = ChessRules.legalMoves(Standard.initialPosition)
    val firstMove = OpeningBook.pickMove(Nil, Standard.initialPosition)
    assert(firstMove.exists(initialMoves.contains))
    val afterE4 = initialMoves.find(_.toUci.uci == "e2e4").get.after
    val replies = ChessRules.legalMoves(afterE4)
    assert(OpeningBook.pickMove(List("e2e4"), afterE4).exists(replies.contains))
    assert(OpeningBook.pickMove(Nil, afterE4).isEmpty)

  private def readFen(value: String): Position =
    Fen.readWithMoveNumber(Standard, Fen.Full(value)).get.position

  private def perft(position: Position, depth: Int): Long =
    if depth == 0 then 1L
    else ChessRules.legalMoves(position).map(move => perft(move.after, depth - 1)).sum
