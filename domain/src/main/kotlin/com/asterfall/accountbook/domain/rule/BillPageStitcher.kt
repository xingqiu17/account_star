package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.RawCaptureSignal

class BillPageStitcher(private val provider: BillSyncProvider) {
    data class Result(val signals: List<RawCaptureSignal>, val partial: Boolean)

    private val stream = mutableListOf<BillRow>()
    private var previous = emptyList<String>()
    var partial = false
        private set
    val oldestMinute get() = stream.lastOrNull()?.minuteEpoch
    val markers get() = stream.map { it.marker }

    // 调用方只按坐标去镜像。内容相同但位置不同的行必须保留。
    fun append(page: BillPage) {
        if (partial) return
        val overlap = uniqueOverlap(previous, page.pageMarkers)
        val unordered = page.entries.zipWithNext().any { (a, b) -> a.minuteEpoch < b.minuteEpoch }
        if (page.provider != provider || unordered || overlap == null) {
            partial = true
            return
        }
        stream.addAll(page.entries.drop(overlap))
        previous = page.pageMarkers
    }

    internal fun hasOpenMinuteBefore(end: Int) =
        end > 0 && stream[end - 1].minuteEpoch == oldestMinute

    fun finish(atBottom: Boolean, end: Int = stream.size, floor: Long = Long.MIN_VALUE): Result {
        val openTail = !atBottom || partial
        val counts = mutableMapOf<String, Int>()
        val signals = mutableListOf<RawCaptureSignal>()
        // 旧锚点只参与同分钟从旧到新的编号，绝不重新发出。
        for (index in stream.indices.reversed()) {
            val row = stream[index]
            if (row.minuteEpoch < floor || (openTail && row.minuteEpoch == oldestMinute)) continue
            val seq = counts[row.sequenceGroup] ?: 0
            counts[row.sequenceGroup] = seq + 1
            if (index < end && row.capture != null) signals += signal(row, seq)
        }
        // 保持从旧到新的消费顺序，避免新付款抢先认领相邻旧付款的撤销凭据。
        return Result(signals, partial || (openTail && hasOpenMinuteBefore(end)))
    }

    private fun signal(row: BillRow, seq: Int): RawCaptureSignal {
        val key = sha256("bill|$provider|${row.sequenceGroup}|$seq")
        return RawCaptureSignal(
            provider.channel,
            provider.name,
            "",
            "",
            row.minuteEpoch,
            key,
            structured = row.capture
        )
    }

    // 无重叠或多种重叠都无法证明跨屏笔数，不能提交完整基线。
    private fun uniqueOverlap(tail: List<String>, head: List<String>): Int? {
        if (tail.isEmpty()) return 0
        return (1..minOf(tail.size, head.size)).singleOrNull { size ->
            tail.subList(tail.size - size, tail.size) == head.subList(0, size)
        }
    }
}
