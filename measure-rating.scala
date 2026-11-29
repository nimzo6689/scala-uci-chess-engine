//> using scala 3.10.1
//> using option -Wunused:imports
//> using dep "org.duckdb:duckdb_jdbc:2.0.1.0"
//> using dep "com.github.lichess-org.scalachess::scalachess:18.1.0"
//> using repository "https://jitpack.io"

import java.io.*
import java.sql.{Connection, DriverManager, Timestamp}
import java.time.{Duration, Instant}
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import chess.{Game, Move as ChessMove, Ply, Tree}
import chess.format.Uci
import chess.format.pgn.{InitialComments, Move as PgnMove, Pgn, Tag, Tags}
import chess.variant.Standard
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
  val duckdbFile        = "rating-results.duckdb"
  val ddlFile           = "rating-schema.sql"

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

private def pgnResult(result: GameResult): String = result match
  case GameResult.WhiteWin => "1-0"
  case GameResult.BlackWin => "0-1"
  case GameResult.Draw     => "1/2-1/2"

private def toPgn(game: GameRecord): String =
  var chessGame = Game(Standard.initialPosition)
  val chessMoves = mutable.ListBuffer.empty[ChessMove]

  for uci <- game.moves do
    Uci(uci) match
      case Some(move: Uci.Move) =>
        chessGame.apply(move) match
          case Right((nextGame, chessMove)) =>
            chessGame = nextGame
            chessMoves += chessMove
          case Left(error) =>
            throw RuntimeException(s"PGN変換に失敗しました: $uci: $error")
      case _ =>
        throw RuntimeException(s"PGN変換に失敗しました: 無効なUCI手 $uci")

  val result = pgnResult(game.result)
  val date = DateTimeFormatter.ofPattern("yyyy.MM.dd").format(LocalDate.now())
  val tags = Tags(List(
    Tag(_.Event, "Scala UCI Chess Engine Match"),
    Tag(_.Site, "?"),
    Tag(_.Date, date),
    Tag(_.Round, game.round),
    Tag(_.White, game.whiteEngine),
    Tag(_.Black, game.blackEngine),
    Tag(_.Result, result)
  ))
  val pgnMoves = chessMoves.toList.map(move => PgnMove(move.toSanStr))
  Pgn(tags, InitialComments.empty, Tree.build(pgnMoves), Ply.initial.next).render.value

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

def gameResultStr(r: GameResult): String = r match
  case GameResult.WhiteWin => "1-0"
  case GameResult.BlackWin => "0-1"
  case GameResult.Draw     => "1/2-1/2"

// ─── DuckDB 永続化 ───────────────────────────────────────────────────────
case class BuildVersionInfo(
  engineName: String,
  fileName: String,
  lastModified: Instant
)

def getBuildVersionInfo(engineName: String, binaryPath: String): BuildVersionInfo =
  val file = File(binaryPath)
  val lastMod =
    if file.exists() then Instant.ofEpochMilli(file.lastModified())
    else Instant.EPOCH
  BuildVersionInfo(engineName, file.getName, lastMod)

class DuckDbStore(dbPath: String) extends AutoCloseable:
  private val conn: Connection = DriverManager.getConnection(s"jdbc:duckdb:$dbPath")
  initSchema()

  private def initSchema(): Unit =
    val ddl = Files.readString(Path.of(Config.ddlFile), StandardCharsets.UTF_8)
    Using.resource(conn.createStatement()): stmt =>
      ddl.split(';')
        .iterator
        .map(_.trim)
        .filter(_.nonEmpty)
        .foreach(stmt.execute)

  def getOrCreateBuildVersion(info: BuildVersionInfo): Long =
    val ts = Timestamp.from(info.lastModified)
    Using.resource(conn.prepareStatement(
      "SELECT id FROM build_versions WHERE file_name = ? AND last_modified = ?"
    )): ps =>
      ps.setString(1, info.fileName)
      ps.setTimestamp(2, ts)
      Using.resource(ps.executeQuery()): rs =>
        if rs.next() then rs.getLong(1)
        else
          Using.resource(conn.prepareStatement(
            """INSERT INTO build_versions (engine_name, file_name, last_modified)
              |VALUES (?, ?, ?)
              |RETURNING id""".stripMargin
          )): ins =>
            ins.setString(1, info.engineName)
            ins.setString(2, info.fileName)
            ins.setTimestamp(3, ts)
            Using.resource(ins.executeQuery()): insRs =>
              insRs.next()
              insRs.getLong(1)

  def insertMetadata(startedAt: Instant): Long =
    Using.resource(conn.prepareStatement(
      """INSERT INTO metadata (
        |  started_at, round_count, games_per_matchup, initial_time_ms,
        |  increment_ms, max_ply, stockfish_skill_level, stockfish_elo, reference_elo
        |) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        |RETURNING id""".stripMargin
    )): ps =>
      ps.setTimestamp(1, Timestamp.from(startedAt))
      ps.setInt(2, Config.roundCount)
      ps.setInt(3, Config.roundCount * 2)
      ps.setLong(4, Config.initialTimeMs)
      ps.setLong(5, Config.incrementMs)
      ps.setInt(6, Config.maxPly)
      ps.setInt(7, Config.stockfishSkill)
      ps.setInt(8, Config.stockfishElo)
      ps.setInt(9, Config.stockfishElo)
      Using.resource(ps.executeQuery()): rs =>
        rs.next()
        rs.getLong(1)

  def updateMetadataElapsed(metadataId: Long, elapsedSeconds: Long): Unit =
    Using.resource(conn.prepareStatement(
      "UPDATE metadata SET elapsed_seconds = ? WHERE id = ?"
    )): ps =>
      ps.setLong(1, elapsedSeconds)
      ps.setLong(2, metadataId)
      ps.executeUpdate()

  def insertResult(
    metadataId: Long,
    buildVersionId: Long,
    gameIndex: Int,
    engineName: String,
    engineIsWhite: Boolean,
    game: GameRecord
  ): Unit =
    val outcome = (engineIsWhite, game.result) match
      case (true, GameResult.WhiteWin) | (false, GameResult.BlackWin) => "win"
      case (true, GameResult.BlackWin) | (false, GameResult.WhiteWin) => "loss"
      case (_, GameResult.Draw)                                       => "draw"

    Using.resource(conn.prepareStatement(
      """INSERT INTO results (
        |  metadata_id, build_version_id, round, game_index,
        |  engine_name, engine_color, white_engine, black_engine,
        |  result, engine_outcome, ply_count, moves
        |) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".stripMargin
    )): ps =>
      ps.setLong(1, metadataId)
      ps.setLong(2, buildVersionId)
      ps.setInt(3, game.round)
      ps.setInt(4, gameIndex)
      ps.setString(5, engineName)
      ps.setString(6, if engineIsWhite then "white" else "black")
      ps.setString(7, game.whiteEngine)
      ps.setString(8, game.blackEngine)
      ps.setString(9, gameResultStr(game.result))
      ps.setString(10, outcome)
      ps.setInt(11, game.plyCount)
      ps.setString(12, toPgn(game))
      ps.executeUpdate()

  override def close(): Unit =
    conn.close()

def runMatchup(
  displayName: String,
  engineName: String,
  engineShortLabel: String,
  engineCmd: Seq[String],
  cwd: File,
  onGameFinished: (Int, Boolean, GameRecord) => Unit
): Unit =
  println(s"▶ $displayName vs Stockfish 開始")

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

        val gameIdx    = (round - 1) * 2 + gameNum + 1
        onGameFinished(gameIdx, engineIsWhite, game)

        val totalGames = Config.roundCount * 2
        val resultStr  = gameResultStr(game.result)
        val side       = if engineIsWhite then "W" else "B"
        println(s"  [$gameIdx/$totalGames] R$round $engineShortLabel($side): $resultStr (${game.plyCount} ply)")
      finally
        try engine.quit() catch case _: Exception => ()
        try stockfish.quit() catch case _: Exception => ()

  println()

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

  val elapsedSec = Using.resource(DuckDbStore(Config.duckdbFile)): db =>
    val metadataId = db.insertMetadata(startTime)

    if opts.runJvm then
      val buildVersionId = db.getOrCreateBuildVersion(getBuildVersionInfo("jvm", Config.jvmBinary))
      runMatchup(
        displayName = "JVM版",
        engineName = "jvm",
        engineShortLabel = "JVM",
        engineCmd = Seq(s"./${Config.jvmBinary}"),
        cwd = cwd,
        onGameFinished = (gameIdx, engineIsWhite, game) =>
          db.insertResult(metadataId, buildVersionId, gameIdx, "jvm", engineIsWhite, game)
      )

    if opts.runNative then
      val buildVersionId = db.getOrCreateBuildVersion(getBuildVersionInfo("native", Config.nativeBinary))
      runMatchup(
        displayName = "Native版",
        engineName = "native",
        engineShortLabel = "Native",
        engineCmd = Seq(s"./${Config.nativeBinary}"),
        cwd = cwd,
        onGameFinished = (gameIdx, engineIsWhite, game) =>
          db.insertResult(metadataId, buildVersionId, gameIdx, "native", engineIsWhite, game)
      )

    val elapsed = Duration.between(startTime, Instant.now()).getSeconds
    db.updateMetadataElapsed(metadataId, elapsed)
    elapsed

  println("=" * 60)
  println("  測定完了")
  println(s"  所要時間: ${elapsedSec}秒")
  println(s"  DuckDB: ${File(Config.duckdbFile).getAbsolutePath}")
  println("=" * 60)
