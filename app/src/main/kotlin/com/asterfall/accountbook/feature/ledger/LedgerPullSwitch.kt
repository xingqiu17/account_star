package com.asterfall.accountbook.feature.ledger

import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.YearMonth
import kotlin.math.abs

private const val PULL_TIMEOUT_MS = 1000L

internal data class PullEdges(
    val atTop: Boolean,
    val atBottom: Boolean,
    val refreshReady: Boolean,
    val appendReady: Boolean,
    val endReached: Boolean,
    val empty: Boolean
)

internal class MonthTouch(private val pull: LedgerPullSwitch) {
    private enum class Axis { IDLE, PENDING, HORIZONTAL, VERTICAL }

    private var axis = Axis.IDLE
    private var stopFling = false
    val distance get() = pull.distance
    val vertical get() = axis == Axis.VERTICAL

    fun begin() {
        stopFling = false
        axis = Axis.PENDING
    }

    fun move(dx: Float, dy: Float, slop: Float): Boolean {
        if (axis == Axis.PENDING && dx * dx + dy * dy > slop * slop) {
            axis = if (horizontalSwipeDirection(dx, dy, 0f) != 0) Axis.HORIZONTAL else Axis.VERTICAL
        }
        return axis == Axis.HORIZONTAL
    }

    fun drag(delta: Float, edges: PullEdges, now: Long): Float =
        if (vertical) pull.pull(delta, edges, now) else 0f

    fun retract(delta: Float): Float = if (vertical) pull.retract(delta) else 0f

    fun end(edges: PullEdges, now: Long): YearMonth? {
        if (!vertical) return null
        axis = Axis.IDLE
        stopFling = distance != 0f
        return pull.release(edges, now)
    }

    fun cancel() {
        axis = Axis.IDLE
        pull.reset()
    }

    // 只在抬手结算；随后到达的 fling 仅拦截本次过拉的剩余速度。
    fun consumeFling(): Boolean = stopFling.also { stopFling = false }
}

internal class LedgerPullSwitch(
    private val month: YearMonth,
    private val current: YearMonth,
    private val thresholdPx: Float
) {
    var distance = 0f
        private set
    private var startElapsedMs = 0L

    private fun target(delta: Float, edges: PullEdges): YearMonth? = when {
        delta > 0 && edges.atTop && month < current -> month.plusMonths(1)

        delta < 0 && edges.atBottom && edges.refreshReady && edges.appendReady &&
            (edges.endReached || edges.empty) -> month.minusMonths(1)

        else -> null
    }?.takeIf { it in YearMonth.from(LedgerCalendar.FIRST_DATE)..current }

    // 反向先还原过拉，剩余位移交还列表，不能跨过零点沿用旧计时。
    fun retract(delta: Float): Float {
        if (delta * distance >= 0f) return 0f
        val consumed = if (abs(delta) >= abs(distance)) -distance else delta
        distance += consumed
        return consumed
    }

    fun pull(delta: Float, edges: PullEdges, now: Long): Float {
        if (target(delta, edges) == null) return 0f
        if (distance == 0f) startElapsedMs = now
        distance += delta
        return delta
    }

    fun reset() {
        distance = 0f
        startElapsedMs = 0L
    }

    fun release(edges: PullEdges, now: Long): YearMonth? {
        val raw = distance
        val elapsed = now - startElapsedMs
        reset()
        return if (abs(raw) >= thresholdPx && elapsed <= PULL_TIMEOUT_MS) {
            target(raw, edges)
        } else {
            null
        }
    }
}
