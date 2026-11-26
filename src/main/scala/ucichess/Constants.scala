package ucichess

import chess.{Bishop, Knight, Queen, Role, Rook}

object Constants:
  val MateScore = 30000
  val SearchInfinity = 32000
  val MaxSearchDepth = 64
  val TotalPhase = 24
  val PhaseScale = 256

  val PassedPawnBonus: Vector[Int] = Vector(0, 10, 20, 40, 70, 110, 160, 0)

  val MobilityBonuses: Map[Role, Vector[Int]] = Map(
    Knight -> Vector(-20, -10, 0, 10, 15, 20, 25, 30, 35),
    Bishop -> Vector(-20, -10, 0, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60),
    Rook   -> Vector(-20, -10, 0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60),
    Queen  -> Vector(
      -40, -20, 0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55,
      60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125
    )
  )
