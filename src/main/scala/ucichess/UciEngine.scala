package ucichess

import Constants.*
import Search.negamax
import chess.*
import chess.format.{Fen, Uci}
import chess.variant.Standard
import scala.annotation.tailrec
import scala.io.Source

object UciEngine:
  enum UciCommand:
    case UciInfo
    case IsReady
    case NewGame
    case SetPosition(position: Position, openingHistory: Option[List[String]])
    case Go(limits: GoLimits)
    case Stop
    case Quit
    case Error(kind: String, message: String)
    case Unknown

  final case class ActiveSearch(control: SearchControl, thread: Thread):
    /** 実行中の探索へ停止を通知し、スレッド終了まで待機する。 */
    def stop(): Unit =
      control.stop()
      thread.join()

  final case class EngineState(
      position: Position = Standard.initialPosition,
      openingHistory: Option[List[String]] = Some(Nil),
      activeSearch: Option[ActiveSearch] = None
  ):
    def stopActiveSearch(): EngineState =
      activeSearch.foreach(_.stop())
      copy(activeSearch = None)

  private val NumericGoOptions =
    Set("depth", "movetime", "wtime", "btime", "winc", "binc", "movestogo")

  private def applyNumericGoOption(
      limits: GoLimits,
      name: String,
      value: String
  ): Either[String, GoLimits] =
    value.toLongOption
      .toRight(s"invalid value for $name: $value")
      .flatMap: number =>
        name match
          case "depth" if number > 0 && number <= MaxSearchDepth =>
            Right(limits.copy(depth = Some(number.toInt)))
          case "depth" =>
            Left(s"depth must be between 1 and $MaxSearchDepth")
          case "movetime" if number >= 0 =>
            Right(limits.copy(moveTimeMs = Some(number)))
          case "wtime" if number >= 0 =>
            Right(limits.copy(whiteTimeMs = Some(number)))
          case "btime" if number >= 0 =>
            Right(limits.copy(blackTimeMs = Some(number)))
          case "winc" if number >= 0 =>
            Right(limits.copy(whiteIncrementMs = Some(number)))
          case "binc" if number >= 0 =>
            Right(limits.copy(blackIncrementMs = Some(number)))
          case "movestogo" if number > 0 && number <= Int.MaxValue =>
            Right(limits.copy(movesToGo = Some(number.toInt)))
          case "movestogo" =>
            Left("movestogo must be a positive integer")
          case _ =>
            Left(s"$name must be a non-negative number")

  /** UCI の go オプションを解析して探索時間・深さなどの制限に変換する。 */
  def parseGoOptions(args: List[String]): Either[String, GoLimits] =
    @tailrec
    def loop(rest: List[String], limits: GoLimits): Either[String, GoLimits] =
      rest match
        case Nil => Right(limits)
        case "infinite" :: tail =>
          loop(tail, limits.copy(infinite = true))
        case name :: value :: tail if NumericGoOptions.contains(name) =>
          applyNumericGoOption(limits, name, value) match
            case Right(next)     => loop(tail, next)
            case err @ Left(_)   => err
        case name :: Nil if NumericGoOptions.contains(name) =>
          Left(s"missing value for $name")
        case _ :: tail =>
          loop(tail, limits)

    loop(args, GoLimits())

  /** 時間制限から探索に割り当てるミリ秒数を計算する。 */
  def timeBudgetMs(position: Position, limits: GoLimits): Option[Long] =
    limits.timeBudgetMs(position.color)

  /** UCI の position コマンドから初期局面とその後の手を適用した局面を作る。 */
  def parsePosition(args: List[String]): Either[String, Position] =
    val (baseArgs, movesPart) = args.span(_ != "moves")
    val moves = movesPart.drop(1)

    val basePosition = baseArgs match
      case "startpos" :: Nil => Right(Standard.initialPosition)
      case "startpos" :: _   => Left("unexpected arguments after startpos")
      case "fen" :: fenParts if fenParts.length >= 4 =>
        val fen = Fen.Full(fenParts.mkString(" "))
        Fen
          .readWithMoveNumber(Standard, fen)
          .map(_.position)
          .toRight("invalid FEN")
      case "fen" :: _ => Left("FEN must contain at least four fields")
      case _          => Left("expected 'startpos' or 'fen <FEN>'")

    @tailrec
    def applyMoves(remaining: List[String], current: Position): Either[String, Position] =
      remaining match
        case Nil => Right(current)
        case moveText :: tail =>
          if moveText.length != 4 && moveText.length != 5 then
            Left(s"invalid UCI move: $moveText")
          else
            val next = Uci
              .Move(moveText.toLowerCase)
              .toRight(s"invalid UCI move: $moveText")
              .flatMap(_.apply(current).left.map(_.value))
              .flatMap: moveOrDrop =>
                moveOrDrop.move
                  .flatMap(move =>
                    ChessRules.legalMoves(current).find(candidate =>
                      candidate.orig == move.orig &&
                      candidate.dest == move.dest &&
                      candidate.promotion == move.promotion
                    )
                  )
                  .toRight(s"invalid UCI move: $moveText")
              .map(_.after)
            next match
              case Right(updated) => applyMoves(tail, updated)
              case err @ Left(_)  => err

    basePosition.flatMap(applyMoves(moves, _))

  /** 評価値を UCI の cp または mate 表記に変換する。 */
  def scoreText(score: Int): String =
    if math.abs(score) >= MateScore - 1000 then
      val mateIn = (MateScore - math.abs(score) + 1) / 2
      s"mate ${if score < 0 then -mateIn else mateIn}"
    else s"cp $score"

  /** 1行の UCI コマンド文字列を構造化コマンドへ変換する。 */
  def parseCommand(line: String): Option[UciCommand] =
    val parts = line.trim.split("\\s+").iterator.filter(_.nonEmpty).toList
    parts match
      case Nil               => None
      case "uci" :: _        => Some(UciCommand.UciInfo)
      case "isready" :: _    => Some(UciCommand.IsReady)
      case "ucinewgame" :: _ => Some(UciCommand.NewGame)
      case "position" :: args =>
        parsePosition(args) match
          case Right(nextPosition) =>
            val openingHistory = args match
              case "startpos" :: rest =>
                Some(rest.span(_ != "moves")._2.drop(1).map(_.toLowerCase))
              case "fen" :: rest =>
                // Also recognise `position fen <initial FEN> moves ...` as an
                // opening-book eligible line.  The initial FEN is the standard
                // starting position defined by Fen.Full.initial.
                val (fenParts, movesPart) = rest.span(_ != "moves")
                val fenStr = fenParts.mkString(" ")
                if fenStr == Standard.initialFen.value then
                  Some(movesPart.drop(1).map(_.toLowerCase))
                else None
              case _ => None
            Some(UciCommand.SetPosition(nextPosition, openingHistory))
          case Left(error) =>
            Some(UciCommand.Error("position", error))
      case "go" :: args =>
        parseGoOptions(args) match
          case Right(limits) => Some(UciCommand.Go(limits))
          case Left(error)   => Some(UciCommand.Error("go", error))
      case "stop" :: _ => Some(UciCommand.Stop)
      case "quit" :: _ => Some(UciCommand.Quit)
      case _           => Some(UciCommand.Unknown)

  private def startSearch(state: EngineState, limits: GoLimits): EngineState =
    val root = state.position
    val bookMove =
      state.openingHistory.flatMap(OpeningBook.pickMove(_, root))

    bookMove match
      case Some(move) =>
        println(s"bestmove ${Uci(move).uci}")
        state
      case None =>
        val control = SearchControl.withTimeBudget(limits.timeBudgetMs(root.color))
        val startedAt = System.nanoTime()
        val maxDepth = limits.depth.getOrElse(MaxSearchDepth)

        @tailrec
        def iterativeDeepening(depth: Int, bestMove: Option[Move]): Option[Move] =
          if depth > maxDepth || control.shouldStop then bestMove
          else
            val result = negamax(root, depth, -SearchInfinity, SearchInfinity, 0, control)
            if result.stopped then bestMove
            else
              val updatedBest = result.bestMove.orElse(bestMove)
              val elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).max(1L)
              val nodes = control.nodes
              val nps = nodes * 1000L / elapsedMs
              val pv = updatedBest.fold("")(move => s" pv ${Uci(move).uci}")
              println(
                s"info depth $depth score ${scoreText(result.score)} nodes $nodes time $elapsedMs nps $nps$pv"
              )
              if limits.depth.isEmpty && control.shouldStop then updatedBest
              else iterativeDeepening(depth + 1, updatedBest)

        val worker = new Thread(() =>
          val bestMove = ChessRules.legalMoves(root).headOption.flatMap: initialMove =>
            if control.shouldStop then Some(initialMove)
            else iterativeDeepening(1, Some(initialMove))
          println(s"bestmove ${bestMove.fold("0000")(move => Uci(move).uci)}")
        )
        worker.setName("uci-search")
        worker.setDaemon(true)
        worker.start()
        state.copy(activeSearch = Some(ActiveSearch(control, worker)))

  private def handleCommand(state: EngineState, command: UciCommand): (EngineState, Boolean) =
    command match
      case UciCommand.UciInfo =>
        println(s"id name ${Platform.engineName}")
        println("id author nimzo6689")
        println("uciok")
        (state, true)
      case UciCommand.IsReady =>
        OpeningBook.preload()
        println("readyok")
        (state, true)
      case UciCommand.NewGame =>
        (state.stopActiveSearch().copy(
          position = Standard.initialPosition,
          openingHistory = Some(Nil)
        ), true)
      case UciCommand.SetPosition(nextPosition, history) =>
        (state.stopActiveSearch().copy(
          position = nextPosition,
          openingHistory = history
        ), true)
      case UciCommand.Go(limits) =>
        (startSearch(state.stopActiveSearch(), limits), true)
      case UciCommand.Stop =>
        (state.stopActiveSearch(), true)
      case UciCommand.Quit =>
        (state.stopActiveSearch(), false)
      case UciCommand.Error(kind, message) =>
        println(s"info string $kind error: $message")
        (state, true)
      case UciCommand.Unknown =>
        (state, true)

  /** 標準入力の UCI コマンドを読み、検索スレッドと局面を管理するメインループ。 */
  def run(): Unit =
    @tailrec
    def loop(lines: Iterator[String], state: EngineState): Unit =
      if lines.hasNext then
        parseCommand(lines.next()) match
          case None => loop(lines, state)
          case Some(command) =>
            val (nextState, shouldContinue) = handleCommand(state, command)
            if shouldContinue then loop(lines, nextState)

    loop(Source.stdin.getLines(), EngineState())
