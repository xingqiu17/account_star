package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.model.BillSyncState
import java.time.Duration

class BillSyncIncremental(
    private val session: BillSyncSessionContext,
    previous: BillSyncState?,
    private val now: Long
) {
    val cutoff = effectiveFloor(session, now)
    private val baseline = previous?.takeIf {
        !session.deepSync && it.provider == session.provider &&
            it.ledgerEpoch == session.expectedEpoch &&
            it.historyStartAt == session.historyStartAt && it.headMarkers.size == HEAD_COUNT &&
            it.headMarkers.distinct().size >= 2 &&
            now - it.lastCompleteAt in 0 until FULL_SCAN_MILLIS
    }

    fun canStop(markers: List<String>, atBottom: Boolean = false) =
        anchorStart(markers, atBottom) != null

    internal fun anchorStart(markers: List<String>, atBottom: Boolean): Int? {
        val head = baseline?.headMarkers ?: return null
        val start = (0..markers.size - HEAD_COUNT).singleOrNull { index ->
            markers.subList(index, index + HEAD_COUNT) == head
        }
        // 锚点贴屏尾时，未到底就还不能排除下一屏有同质延续。
        return start?.takeIf {
            val next = markers.getOrNull(it + head.size)
            if (next == null) atBottom else next != head.last()
        }
    }

    internal fun completed(markers: List<String>, shortcut: Boolean) = BillSyncState(
        session.provider,
        session.expectedEpoch,
        session.historyStartAt,
        if (shortcut) requireNotNull(baseline).lastCompleteAt else now,
        markers.take(HEAD_COUNT)
    )

    companion object {
        fun effectiveFloor(session: BillSyncSessionContext, now: Long) =
            maxOf(session.historyStartAt, now - MAX_HISTORY_MILLIS)

        const val HEAD_COUNT = 4
        private val FULL_SCAN_MILLIS = Duration.ofDays(1).toMillis()
        private val MAX_HISTORY_MILLIS = Duration.ofDays(35).toMillis()
    }
}
