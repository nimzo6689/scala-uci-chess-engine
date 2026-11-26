package ucichess

import chess.{Color, Move}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}

final case class SearchResult(
    score: Int,
    bestMove: Option[Move],
    stopped: Boolean
)

final class SearchControl(deadlineNanos: Option[Long]):
  private val stopRequested = AtomicBoolean(false)
  private val nodeCounter = AtomicLong(0L)

  /** 検索スレッドに停止を要求する。 */
  def stop(): Unit = stopRequested.set(true)

  /** ユーザーによる停止要求または時間制限の到達を検出する。 */
  def shouldStop: Boolean =
    stopRequested.get() || deadlineNanos.exists(System.nanoTime() >= _)

  /** 探索したノード数をインクリメントする。 */
  def incrementNodes(): Unit =
    val _ = nodeCounter.incrementAndGet()

  /** これまでに探索したノード数を返す。 */
  def nodes: Long = nodeCounter.get()

object SearchControl:
  /** 探索予算（ミリ秒）から期限付きまたは無制限の SearchControl を生成する。 */
  def withTimeBudget(budgetMs: Option[Long]): SearchControl =
    SearchControl(budgetMs.map(ms => System.nanoTime() + ms * 1_000_000L))

final case class GoLimits(
    depth: Option[Int] = None,
    moveTimeMs: Option[Long] = None,
    whiteTimeMs: Option[Long] = None,
    blackTimeMs: Option[Long] = None,
    whiteIncrementMs: Option[Long] = None,
    blackIncrementMs: Option[Long] = None,
    movesToGo: Option[Int] = None,
    infinite: Boolean = false
):
  /** 時間制限から探索に割り当てるミリ秒数を計算する。 */
  def timeBudgetMs(color: Color): Option[Long] =
    if infinite || depth.isDefined then None
    else
      moveTimeMs.orElse:
        val (remaining, increment) =
          if color.white then (whiteTimeMs, whiteIncrementMs)
          else (blackTimeMs, blackIncrementMs)
        remaining.map: time =>
          val moves = movesToGo.getOrElse(20).max(1)
          val safeTime = (time - 30L).max(1L)
          math.min(safeTime, time / moves + increment.getOrElse(0L) * 3 / 4).max(1L)
