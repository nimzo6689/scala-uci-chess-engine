package ucichess

import Constants.*
import Evaluation.evaluate
import chess.{Move, Position}
import scala.annotation.tailrec

object Search:
  private def orderMoves(moves: List[Move]): List[Move] =
    moves.sortBy(move => (!move.captures, !move.promotes))

  private def terminalOrDraw(position: Position, moves: List[Move], ply: Int): Option[SearchResult] =
    if moves.isEmpty then
      val score = if position.checkMate then -MateScore + ply else 0
      Some(SearchResult(score, None, stopped = false))
    else if position.autoDraw then
      Some(SearchResult(0, None, stopped = false))
    else None

  @tailrec
  private def searchMoves(
      moves: List[Move],
      alpha: Int,
      beta: Int,
      bestScore: Int,
      bestMove: Option[Move],
      control: SearchControl
  )(evaluateChild: (Move, Int) => SearchResult): SearchResult =
    moves match
      case Nil =>
        SearchResult(bestScore, bestMove, control.shouldStop)
      case _ if control.shouldStop =>
        SearchResult(bestScore, bestMove, stopped = true)
      case move :: rest =>
        val child = evaluateChild(move, alpha)
        if child.stopped then
          SearchResult(bestScore, bestMove, stopped = true)
        else
          val score = -child.score
          val nextBestMove = if score > bestScore then Some(move) else bestMove
          val nextBestScore = math.max(bestScore, score)
          val nextAlpha = math.max(alpha, score)
          if nextAlpha >= beta then
            SearchResult(nextBestScore, nextBestMove, control.shouldStop)
          else
            searchMoves(rest, nextAlpha, beta, nextBestScore, nextBestMove, control)(evaluateChild)

  /** 静止探索でタクティカルな手だけを深掘りし、局面スコアを返す。 */
  def quiescence(
      position: Position,
      alpha: Int,
      beta: Int,
      ply: Int,
      control: SearchControl
  ): SearchResult =
    if control.shouldStop then SearchResult(0, None, stopped = true)
    else
      control.incrementNodes()
      val moves = ChessRules.legalMoves(position)
      terminalOrDraw(position, moves, ply).getOrElse:
        val inCheck = position.check.yes
        val standPat = if inCheck then -SearchInfinity else evaluate(position)
        if !inCheck && standPat >= beta then
          SearchResult(standPat, None, stopped = false)
        else
          val tacticalMoves =
            if inCheck then moves
            else moves.filter(move => move.captures || move.promotes)
          val initialAlpha = if inCheck then alpha else math.max(alpha, standPat)
          val initialScore = if inCheck then -SearchInfinity else standPat
          searchMoves(orderMoves(tacticalMoves), initialAlpha, beta, initialScore, None, control):
            (move, currentAlpha) =>
              quiescence(move.after, -beta, -currentAlpha, ply + 1, control)

  /** ネガマックス法で指定深さまで局面を探索する。 */
  def negamax(
      position: Position,
      depth: Int,
      alpha: Int,
      beta: Int,
      ply: Int,
      control: SearchControl
  ): SearchResult =
    if control.shouldStop then SearchResult(0, None, stopped = true)
    else if depth <= 0 then quiescence(position, alpha, beta, ply, control)
    else
      control.incrementNodes()
      val moves = ChessRules.legalMoves(position)
      terminalOrDraw(position, moves, ply).getOrElse:
        searchMoves(orderMoves(moves), alpha, beta, -SearchInfinity, None, control):
          (move, currentAlpha) =>
            negamax(move.after, depth - 1, -beta, -currentAlpha, ply + 1, control)
