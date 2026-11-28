//> using scala 3.10.1
//> using option -Wunused:imports

import java.io.*
import java.time.{Duration, Instant}
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import scala.collection.mutable
import scala.compiletime.uninitialized
import scala.util.Using

// ─── 設定 ───────────────────────────────────────────────────────────────
object Config:
  // 対局数（片側白番＋黒番のラウンド数。実対局数は roundCount * 2）
  val roundCount        = 5
  // Stockfish の Skill Level（0–20, 低いほど弱い。自作エンジンとバランスを取る）
  val stockfishSkill    = 20
  // Stockfish の Elo 制限（UCI_LimitStrength + UCI_Elo）
  val stockfishElo      = 1350
  // 持ち時間設定
  val initialTimeMs: Long = 60_000L
  val incrementMs: Long   = 1_000L
  // 最大手数（引き分け判定）
  val maxPly            = 200
  // エンジンパス
  val stockfishPath     = "/usr/games/stockfish"
  val jvmBinary         = "target/jvm-chess-engine"
  val nativeBinary      = "target/scala-native-chess-engine"
  // 出力ファイル
  val outputFile        = "rating-results.json"

// ─── UCI エンジンプロセスの管理 ──────────────────────────────────────────
class UciEngine(name: String, cmd: Seq[String], cwd: File):
  private var process: Process = uninitialized
  private var reader: BufferedReader = uninitialized
  private var writer: BufferedWriter = uninitialized

  def start(): Unit =
    val pb = new ProcessBuilder(cmd*)
    pb.directory(cwd)
    pb.redirectErrorStream(true)
    process = pb.start()
    reader  = BufferedReader(InputStreamReader(process.getInputStream))
    writer  = BufferedWriter(OutputStreamWriter(process.getOutputStream))

  def send(command: String): Unit =
    writer.write(command)
    writer.newLine()
    writer.flush()

  /** 指定した接頭辞で始まる行を読むまで待つ（タイムアウト付き） */
  def readUntil(prefix: String, timeoutMs: Long = 10_000): String =
    val deadline = System.currentTimeMillis() + timeoutMs
    var line = ""
    while
      if System.currentTimeMillis() > deadline then
        throw RuntimeException(s"[$name] timeout waiting for '$prefix'")
      line = reader.readLine()
      if line == null then
        throw RuntimeException(s"[$name] process ended unexpectedly")
      !line.startsWith(prefix)
    do ()
    line

  /** "bestmove xxxx" を待ち、手を返す */
  def readBestMove(timeoutMs: Long = 30_000): String =
    val line = readUntil("bestmove", timeoutMs)
    line.split("\\s+")(1)

  def initUci(): Unit =
    send("uci")
    readUntil("uciok")

  def setOption(name: String, value: String): Unit =
    send(s"setoption name $name value $value")

  def isReady(): Unit =
    send("isready")
    readUntil("readyok")

  def newGame(): Unit =
    send("ucinewgame")
    isReady()

  def quit(): Unit =
    try
      send("quit")
      process.waitFor(3, TimeUnit.SECONDS)
    catch case _: Exception => ()
    finally
      try process.destroyForcibly() catch case _: Exception => ()

  override def toString: String = name

// ─── 対局の結果 ────────────────────────────────────────────────────────
enum GameResult:
  case WhiteWin, BlackWin, Draw

case class GameRecord(
  round: Int,
  whiteEngine: String,
  blackEngine: String,
  result: GameResult,
  plyCount: Int,
  moves: List[String]
)

// ─── 1 局を対局する ────────────────────────────────────────────────────
def playGame(
  white: UciEngine,
  black: UciEngine,
  round: Int,
  whiteName: String,
  blackName: String
): GameRecord =
  white.newGame()
  black.newGame()

  val moves = mutable.ListBuffer.empty[String]
  var ply = 0
  var result: Option[GameResult] = None
  var whiteTimeMs = Config.initialTimeMs
  var blackTimeMs = Config.initialTimeMs

  while result.isEmpty && ply < Config.maxPly do
    val isWhiteTurn = ply % 2 == 0
    val current = if isWhiteTurn then white else black
    val currentRemaining = if isWhiteTurn then whiteTimeMs else blackTimeMs
    val movesStr = if moves.isEmpty then "" else s" moves ${moves.mkString(" ")}"
    current.send(s"position startpos$movesStr")

    val thinkStartNanos = System.nanoTime()
    current.send(
      s"go wtime $whiteTimeMs btime $blackTimeMs winc ${Config.incrementMs} binc ${Config.incrementMs}"
    )

    val bestMove = try
      current.readBestMove(timeoutMs = currentRemaining + 15_000L)
    catch
      case e: RuntimeException =>
        // エンジンがクラッシュまたはタイムアウト → 相手の勝ち
        result = Some(if isWhiteTurn then GameResult.BlackWin else GameResult.WhiteWin)
        ""

    val elapsedMs = (System.nanoTime() - thinkStartNanos) / 1_000_000L
    if result.isEmpty then
      val afterThinkMs = currentRemaining - elapsedMs
      if afterThinkMs <= 0L then
        // 時間切れ → 相手の勝ち
        result = Some(if isWhiteTurn then GameResult.BlackWin else GameResult.WhiteWin)
      else
        val updatedTimeMs = afterThinkMs + Config.incrementMs
        if isWhiteTurn then whiteTimeMs = updatedTimeMs else blackTimeMs = updatedTimeMs

        if bestMove == "0000" || bestMove == "(none)" then
          // 合法手なし → チェックメイトまたはステイルメイト
          // 手番側が指せない = 手番側の負け or 引き分け
          result = Some(if isWhiteTurn then GameResult.BlackWin else GameResult.WhiteWin)
        else
          moves += bestMove
          ply += 1

          // 相手側にも局面を同期して合法手チェック（bestmoveの妥当性は省略）
          // 手数が十分長ければ引き分けとみなす
          if ply >= Config.maxPly then
            result = Some(GameResult.Draw)

  GameRecord(round, whiteName, blackName, result.getOrElse(GameResult.Draw), ply, moves.toList)

// ─── Elo 計算 ──────────────────────────────────────────────────────────
case class EloResult(
  wins: Int,
  losses: Int,
  draws: Int,
  totalGames: Int,
  score: Double,
  eloDifference: Double,
  estimatedElo: Double,
  errorMargin95: Double
):
  def winRate: Double = if totalGames > 0 then score / totalGames else 0.5

def calculateElo(
  games: Seq[GameRecord],
  targetEngine: String,
  referenceElo: Double
): EloResult =
  var wins   = 0
  var losses = 0
  var draws  = 0

  for g <- games do
    val isWhite = g.whiteEngine == targetEngine
    g.result match
      case GameResult.WhiteWin => if isWhite then wins += 1 else losses += 1
      case GameResult.BlackWin => if isWhite then losses += 1 else wins += 1
      case GameResult.Draw     => draws += 1

  val total = wins + losses + draws
  val score = wins.toDouble + draws.toDouble * 0.5
  val winRate = if total > 0 then score / total else 0.5

  // Elo difference: Δ = -400 * log10(1/W - 1) where W is win rate
  val eloDiff =
    if winRate <= 0.0 then -800.0
    else if winRate >= 1.0 then 800.0
    else -400.0 * math.log10(1.0 / winRate - 1.0)

  // 95% 信頼区間の近似（二項分布の標準誤差ベース）
  val errorMargin =
    if total > 0 then
      val se = math.sqrt(winRate * (1.0 - winRate) / total)
      // Elo 感度 ≈ 400 / (ln(10) * W * (1-W))
      val sensitivity = 400.0 / (math.log(10) * math.max(winRate * (1.0 - winRate), 0.001))
      1.96 * se * sensitivity
    else 0.0

  EloResult(
    wins = wins,
    losses = losses,
    draws = draws,
    totalGames = total,
    score = score,
    eloDifference = eloDiff,
    estimatedElo = referenceElo + eloDiff,
    errorMargin95 = errorMargin
  )

// ─── JSON 出力 ──────────────────────────────────────────────────────────
def escapeJson(s: String): String =
  s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

def gameResultStr(r: GameResult): String = r match
  case GameResult.WhiteWin => "1-0"
  case GameResult.BlackWin => "0-1"
  case GameResult.Draw     => "1/2-1/2"

def toJson(
  jvmResult: Option[(EloResult, Seq[GameRecord])],
  nativeResult: Option[(EloResult, Seq[GameRecord])],
  elapsedSeconds: Long
): String =
  def eloBlock(label: String, e: EloResult): String =
    s"""|    "$label": {
        |      "wins": ${e.wins},
        |      "losses": ${e.losses},
        |      "draws": ${e.draws},
        |      "totalGames": ${e.totalGames},
        |      "score": ${e.score},
        |      "winRate": ${f"${e.winRate}%.4f"},
        |      "eloDifference": ${f"${e.eloDifference}%.1f"},
        |      "estimatedElo": ${f"${e.estimatedElo}%.1f"},
        |      "errorMargin95pct": ${f"${e.errorMargin95}%.1f"}
        |    }""".stripMargin

  def gamesBlock(label: String, games: Seq[GameRecord]): String =
    val entries = games.map: g =>
      s"""|      {
          |        "round": ${g.round},
          |        "white": "${escapeJson(g.whiteEngine)}",
          |        "black": "${escapeJson(g.blackEngine)}",
          |        "result": "${gameResultStr(g.result)}",
          |        "plyCount": ${g.plyCount}
          |      }""".stripMargin
    .mkString(",\n")
    s"""|    "$label": [
        |$entries
        |    ]""".stripMargin

  val ratingBlocks = Seq(
    jvmResult.map((e, _) => eloBlock("jvm", e)),
    nativeResult.map((e, _) => eloBlock("native", e))
  ).flatten.mkString(",\n")

  val gameBlocks = Seq(
    jvmResult.map((_, gs) => gamesBlock("jvmVsStockfish", gs)),
    nativeResult.map((_, gs) => gamesBlock("nativeVsStockfish", gs))
  ).flatten.mkString(",\n")

  val now = DateTimeFormatter.ISO_INSTANT.format(Instant.now())

  s"""|{
      |  "metadata": {
      |    "timestamp": "$now",
      |    "roundCount": ${Config.roundCount},
      |    "gamesPerMatchup": ${Config.roundCount * 2},
      |    "initialTimeMs": ${Config.initialTimeMs},
      |    "incrementMs": ${Config.incrementMs},
      |    "maxPly": ${Config.maxPly},
      |    "stockfishSkillLevel": ${Config.stockfishSkill},
      |    "stockfishElo": ${Config.stockfishElo},
      |    "referenceElo": ${Config.stockfishElo},
      |    "elapsedSeconds": $elapsedSeconds
      |  },
      |  "ratings": {
      |$ratingBlocks
      |  },
      |  "games": {
      |$gameBlocks
      |  }
      |}""".stripMargin

def runMatchup(
  displayName: String,
  engineName: String,
  engineShortLabel: String,
  engineCmd: Seq[String],
  cwd: File
): (EloResult, Seq[GameRecord]) =
  println(s"▶ $displayName vs Stockfish 開始")
  val games = mutable.ListBuffer.empty[GameRecord]

  for round <- 1 to Config.roundCount do
    for (engineIsWhite, gameNum) <- Seq(true, false).zipWithIndex do
      val stockfish = UciEngine("stockfish", Seq(Config.stockfishPath), cwd)
      val engine    = UciEngine(engineName, engineCmd, cwd)

      try
        stockfish.start()
        engine.start()
        stockfish.initUci()
        engine.initUci()

        // Stockfish を弱くする
        stockfish.setOption("Skill Level", Config.stockfishSkill.toString)
        stockfish.setOption("UCI_LimitStrength", "true")
        stockfish.setOption("UCI_Elo", Config.stockfishElo.toString)
        stockfish.isReady()
        engine.isReady()

        val (white, black, wName, bName) =
          if engineIsWhite then (engine, stockfish, engineName, "stockfish")
          else (stockfish, engine, "stockfish", engineName)

        val game = playGame(white, black, round, wName, bName)
        games += game

        val gameIdx    = (round - 1) * 2 + gameNum + 1
        val totalGames = Config.roundCount * 2
        val resultStr  = gameResultStr(game.result)
        val side       = if engineIsWhite then "W" else "B"
        println(s"  [$gameIdx/$totalGames] R$round $engineShortLabel($side): $resultStr (${game.plyCount} ply)")
      finally
        try engine.quit() catch case _: Exception => ()
        try stockfish.quit() catch case _: Exception => ()

  println()
  val seq = games.toSeq
  val elo = calculateElo(seq, engineName, Config.stockfishElo.toDouble)
  (elo, seq)

case class CliOptions(runJvm: Boolean, runNative: Boolean)

def parseArgs(args: Seq[String]): CliOptions =
  def printUsage(): Unit =
    println(
      """使い方: scala-cli run measure-rating.scala -- [オプション]
        |
        |オプション:
        |  --jvm       JVM 版のみ測定する
        |  --native    Native 版のみ測定する
        |  -h, --help  このヘルプを表示する
        |
        |オプション未指定時は JVM 版と Native 版の両方を測定します。""".stripMargin
    )

  var jvm    = false
  var native = false

  for arg <- args do
    arg match
      case "--jvm"         => jvm = true
      case "--native"      => native = true
      case "-h" | "--help" => printUsage(); sys.exit(0)
      case other =>
        System.err.println(s"不明なオプション: $other")
        printUsage()
        sys.exit(1)

  if !jvm && !native then CliOptions(runJvm = true, runNative = true)
  else CliOptions(runJvm = jvm, runNative = native)

// ─── メイン ─────────────────────────────────────────────────────────────
@main def main(args: String*): Unit =
  val opts      = parseArgs(args)
  val cwd       = File(".")
  val startTime = Instant.now()

  val targets = Seq(
    Option.when(opts.runJvm)("JVM"),
    Option.when(opts.runNative)("Native")
  ).flatten.mkString(" / ")

  println("=" * 60)
  println("  チェスエンジン レーティング測定")
  println(s"  測定対象: $targets")
  println(s"  ラウンド数: ${Config.roundCount}（各マッチアップ ${Config.roundCount * 2} 局）")
  println(s"  持ち時間設定: 初期 ${Config.initialTimeMs / 1000}秒 + 1手 ${Config.incrementMs / 1000}秒")
  println(s"  Stockfish Skill Level: ${Config.stockfishSkill}, ELO制限: ${Config.stockfishElo}")
  println("=" * 60)
  println()

  val jvmResult = Option.when(opts.runJvm):
    runMatchup(
      displayName = "JVM版",
      engineName = "jvm",
      engineShortLabel = "JVM",
      engineCmd = Seq(s"./${Config.jvmBinary}"),
      cwd = cwd
    )

  val nativeResult = Option.when(opts.runNative):
    runMatchup(
      displayName = "Native版",
      engineName = "native",
      engineShortLabel = "Native",
      engineCmd = Seq(s"./${Config.nativeBinary}"),
      cwd = cwd
    )

  // --- 結果集計 ---
  val elapsedSec = Duration.between(startTime, Instant.now()).getSeconds
  val json       = toJson(jvmResult, nativeResult, elapsedSec)

  val outFile = File(Config.outputFile)
  Using(BufferedWriter(FileWriter(outFile))): w =>
    w.write(json)
    w.newLine()

  def printSummary(label: String, e: EloResult): Unit =
    println(f"  $label%-9s ${e.estimatedElo}%.0f ELO (±${e.errorMargin95}%.0f)")
    println(f"            勝${e.wins} 負${e.losses} 分${e.draws} / ${e.totalGames}局 (勝率 ${e.winRate * 100}%.1f%%)")

  println("=" * 60)
  println("  測定結果サマリー")
  println("=" * 60)
  jvmResult.foreach((e, _) => printSummary("JVM版:", e))
  nativeResult.foreach((e, _) => printSummary("Native版:", e))
  println(s"  所要時間: ${elapsedSec}秒")
  println(s"  結果ファイル: ${outFile.getAbsolutePath}")
  println("=" * 60)
