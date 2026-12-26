package com.asterfall.accountbook.feature.ledger

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import java.time.YearMonth
import kotlin.math.abs

internal val PULL_THRESHOLD = 136.dp

internal data class PullEdges(
    val atTop: Boolean,
    val atBottom: Boolean,
    val refreshReady: Boolean,
    val appendReady: Boolean,
    val endReached: Boolean,
    val empty: Boolean
)

internal class LedgerPullSwitch(
    private val month: YearMonth,
    private val current: YearMonth,
    private val thresholdPx: Float
) {
    var distance by mutableFloatStateOf(0f)
        private set

    private fun target(delta: Float, edges: PullEdges): YearMonth? = when {
        delta > 0 && edges.atTop && month < current -> month.plusMonths(1)

        delta < 0 && month > FIRST_LEDGER_MONTH && edges.atBottom && edges.refreshReady &&
            edges.appendReady && (edges.endReached || edges.empty) -> month.minusMonths(1)

        else -> null
    }

    // 反向先还原过拉，剩余位移交还列表。
    fun retract(delta: Float): Float {
        if (delta * distance >= 0f) return 0f
        val consumed = if (abs(delta) >= abs(distance)) -distance else delta
        distance += consumed
        return consumed
    }

    fun pull(delta: Float, edges: PullEdges): Float {
        if (target(delta, edges) == null) return 0f
        distance += delta
        return delta
    }

    fun reset() {
        distance = 0f
    }

    fun release(edges: PullEdges): YearMonth? {
        val raw = distance
        reset()
        return if (abs(raw) >= thresholdPx) target(raw, edges) else null
    }
}
