package ucichess

import chess.{Move, Position}

object ChessRules:
  def legalMoves(position: Position): List[Move] =
    // FEN 読み込みでは局面の合法性までは検証しないため、敵キングを取る手を除外する。
    // また、scalachess は標準キャスリングをキングの移動先・ルークの位置の2形式で返すため、
    // UCI の通常表記だけを残す。
    position.legalMoves.filter: move =>
      move.after.kingPosOf(!position.color).isDefined &&
        !move.castle.exists(castle => castle.isStandard && move.dest == castle.rook)
