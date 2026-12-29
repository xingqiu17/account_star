package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.model.BillSyncState
import com.asterfall.accountbook.domain.rule.BillPageStitcher
import com.asterfall.accountbook.domain.rule.BillSyncIncremental
import com.asterfall.accountbook.domain.rule.BillSyncPatrol
import com.asterfall.accountbook.domain.rule.BillSyncPatrol.Action
import com.asterfall.accountbook.domain.rule.WeChatBillParser
import com.asterfall.accountbook.domain.rule.sha256
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillSyncTest {
    private val now = Instant.parse("2026-05-01T04:00:00Z").toEpochMilli()
    private val provider = BillSyncProvider.WECHAT
    private val session = BillSyncSessionContext("id", provider, "epoch", 1, 0, false)
    private fun row(time: String, title: String = "合成店") = "$title,今天 $time,支出1.00元"
    private fun page(vararg rows: String) = WeChatBillParser.parse(rows.toList(), now)
    private val a = row("11:45")
    private val b = row("11:44")
    private val c = row("11:43")
    private val d = row("11:42")
    private val head = page(a, b, c, d)
    private val baseline = BillSyncState(provider, "epoch", 0, now - 1000, head.pageMarkers)

    @Test
    fun maximumOverlapAndOldestFirstSequenceSurviveDifferentScreenBreaks() {
        val other = row("11:44", "合成乙")
        val stitch = BillPageStitcher(provider)
        stitch.append(page(a, b, b, other))
        stitch.append(page(b, b, other, b, c))
        val result = stitch.finish(false)
        assertTrue(result.partial)
        assertEquals(5, result.signals.size)
        val keys = stitch.finish(true).signals.map { it.stableEventKey }
        assertEquals(6, keys.distinct().size)
        val minute = result.signals[1].timestampMillis
        assertEquals(sha256("bill|WECHAT|EXPENSE|false|$minute|100|合成店|0"), keys[1])
        assertEquals(sha256("bill|WECHAT|EXPENSE|false|$minute|100|合成店|2"), keys[4])
        val single = BillPageStitcher(provider)
        single.append(page(a, b, b, other, b, c))
        assertEquals(keys, single.finish(true).signals.map { it.stableEventKey })
        val later = BillPageStitcher(provider)
        later.append(page(a, b, b, b, other, b, c))
        val updated = later.finish(true).signals.map { it.stableEventKey }
        assertEquals(keys.dropLast(1), updated.dropLast(2))
    }

    @Test
    fun gapsReverseOrderAndAmbiguousEdgesNeverComplete() {
        val stitch = BillPageStitcher(provider)
        stitch.append(page(a, b, b))
        val cut = stitch.finish(false)
        assertTrue(cut.partial)
        assertEquals(1, cut.signals.size)
        assertEquals(3, stitch.finish(true).signals.size)
        stitch.append(page(c, d))
        assertTrue(stitch.finish(true).partial)
        val gap = BillSyncPatrol(session, null, now)
        assertEquals(Action.SCROLL, gap.observe(page(a, b), atTop = true))
        assertEquals(Action.PARTIAL, gap.observe(page(c, d), atBottom = true))
        assertNull(gap.stateToCommit(0, false))
        val reversed = BillSyncPatrol(session, null, now)
        assertEquals(Action.PARTIAL, reversed.observe(page(d, a), atBottom = true, atTop = true))
        assertNull(reversed.stateToCommit(0, false))
    }

    @Test
    fun shortcutNeedsFourConsecutiveOrderedAndUnchangedMarkers() {
        val incremental = BillSyncIncremental(session, baseline, now)
        val markers = head.pageMarkers
        assertFalse(incremental.canStop(markers))
        assertTrue(incremental.canStop(markers, atBottom = true))
        assertFalse(incremental.canStop(markers.reversed(), atBottom = true))
        assertFalse(incremental.canStop(markers.take(3)))
        assertFalse(incremental.canStop(markers.take(2) + "other" + markers.drop(2)))
        assertFalse(incremental.canStop(page(a, b, "$c,已全额退款", d).pageMarkers, atBottom = true))
        val restored = BillSyncIncremental(session.copy(expectedEpoch = "new"), baseline, now)
        assertFalse(restored.canStop(markers, atBottom = true))
        val changedStart = BillSyncIncremental(session.copy(historyStartAt = 1), baseline, now)
        assertFalse(changedStart.canStop(markers, atBottom = true))
    }

    @Test
    fun identicalHeadCannotHideFifthPayment() {
        val previous = baseline.copy(headMarkers = page(a, a, a, a).pageMarkers)
        val patrol = BillSyncPatrol(session, previous, now)
        val five = page(a, a, a, a, a)
        assertEquals(Action.SCROLL, patrol.observe(five, atTop = true))
        assertEquals(Action.COMPLETE, patrol.observe(page(a), atBottom = true))
        val minute = five.rows.first().minuteEpoch
        val keys = (0..4).map { sha256("bill|WECHAT|EXPENSE|false|$minute|100|合成店|$it") }
        assertEquals(keys, patrol.result().signals.map { it.stableEventKey })
        assertEquals(now, patrol.stateToCommit(0, false)?.lastCompleteAt)
    }

    @Test
    fun anchorAtScreenEdgeMustInspectNextScreenForContinuation() {
        val patrol = BillSyncPatrol(session, baseline, now)
        val e = row("11:41")
        assertEquals(Action.SCROLL, patrol.observe(head, atTop = true))
        assertNull(patrol.stateToCommit(0, false))
        assertEquals(Action.SCROLL, patrol.observe(page(c, d, d, e)))
        assertNull(patrol.stateToCommit(0, false))
        assertEquals(Action.COMPLETE, patrol.observe(page(e), atBottom = true))
        assertEquals(6, patrol.result().signals.size)
        assertEquals(now, patrol.stateToCommit(0, false)?.lastCompleteAt)
    }

    @Test
    fun ambiguousHomogeneousOverlapCannotCommitEvenAtBottom() {
        val patrol = BillSyncPatrol(session, null, now)
        assertEquals(Action.SCROLL, patrol.observe(page(a, a, a, a), atTop = true))
        assertEquals(Action.PARTIAL, patrol.observe(page(a, a, a, b), atBottom = true))
        assertTrue(patrol.result().partial)
        assertTrue(patrol.result().signals.isEmpty())
        assertNull(patrol.stateToCommit(0, false))
    }

    @Test
    fun repeatedHeadOrContinuationOfLastMarkerRequiresFullScan() {
        val incremental = BillSyncIncremental(session, baseline, now)
        assertFalse(incremental.canStop(head.pageMarkers + head.pageMarkers))
        assertFalse(incremental.canStop(page(a, b, c, d, d).pageMarkers))
    }

    @Test
    fun truncatedAnchorMinuteNeverReissuesOldRows() {
        val e = row("11:42", "合成乙")
        val first = BillSyncPatrol(session, null, now)
        assertEquals(
            Action.COMPLETE,
            first.observe(page(a, b, c, d, e), atBottom = true, atTop = true)
        )
        val fourth = first.result().signals[1]
        assertEquals(
            sha256("bill|WECHAT|EXPENSE|false|${fourth.timestampMillis}|100|合成店|0"),
            fourth.stableEventKey
        )
        val next = BillSyncPatrol(session, first.stateToCommit(0, false), now)
        assertEquals(Action.SCROLL, next.observe(page(row("11:46"), a, b, c, d), atTop = true))
        assertEquals(Action.COMPLETE, next.observe(page(d, e)))
        assertEquals(1, next.result().signals.size)
    }

    @Test
    fun shortcutWithOnlyOldAnchorsEmitsNothing() {
        val duplicated = page(a, b, c, c)
        val previous = baseline.copy(headMarkers = duplicated.pageMarkers)
        val patrol = BillSyncPatrol(session, previous, now)
        assertEquals(Action.COMPLETE, patrol.observe(duplicated, atTop = true, atBottom = true))
        assertFalse(patrol.result().partial)
        assertTrue(patrol.result().signals.isEmpty())
    }

    @Test
    fun shortcutAcrossScreensUpdatesHeadButNotFullScanClock() {
        val run = BillSyncPatrol(session, baseline, now)
        assertEquals(Action.SCROLL, run.observe(page(row("11:46"), a, b), atTop = true))
        assertEquals(Action.COMPLETE, run.observe(page(b, c, d, row("11:41"))))
        val next = requireNotNull(run.stateToCommit(0, false))
        assertEquals(baseline.lastCompleteAt, next.lastCompleteAt)
        assertNotEquals(baseline.headMarkers, next.headMarkers)
        assertEquals(4, next.headMarkers.size)
        assertNull(run.stateToCommit(1, false))
        assertNull(run.stateToCommit(0, true))
    }

    @Test
    fun deepAndDailyScanRefreshOnlyAtRealBoundary() {
        val expired = baseline.copy(lastCompleteAt = now - Duration.ofDays(1).toMillis())
        val daily = BillSyncPatrol(session, expired, now)
        val deep = BillSyncPatrol(session.copy(deepSync = true), baseline, now)
        for (run in listOf(daily, deep)) {
            assertEquals(Action.SCROLL, run.observe(head, atTop = true))
            assertNull(run.stateToCommit(0, false))
            assertEquals(Action.COMPLETE, run.observe(page(d), atBottom = true))
            assertEquals(now, run.stateToCommit(0, false)?.lastCompleteAt)
        }
    }

    @Test
    fun unconfirmedStartCannotCommitEvenAtBottom() {
        val patrol = BillSyncPatrol(session, baseline, now)
        assertEquals(Action.PARTIAL, patrol.observe(head, atBottom = true))
        assertTrue(patrol.result().signals.isEmpty())
        assertNull(patrol.stateToCommit(0, false))
    }

    @Test
    fun sameMinuteShortcutCountsOldRowsButOnlyEmitsNewPrefixAfterLeavingMinute() {
        val same = page(a, a, a, a)
        val old = baseline.copy(headMarkers = page(row("11:45", "合成乙"), a, a, a).pageMarkers)
        val run = BillSyncPatrol(session, old, now)
        val first = page(a, row("11:45", "合成乙"), a, a, a)
        assertEquals(Action.SCROLL, run.observe(first, atTop = true))
        assertTrue(run.result().signals.isEmpty())
        assertEquals(Action.COMPLETE, run.observe(page(row("11:45", "合成乙"), a, a, a, b)))
        val full = BillPageStitcher(provider).apply { append(same) }
        val expected = full.finish(true).signals.last().stableEventKey
        assertEquals(expected, run.result().signals.single().stableEventKey)
        assertEquals(old.lastCompleteAt, run.stateToCommit(0, false)?.lastCompleteAt)
    }

    @Test
    fun sharedMinuteAnchorIsRecheckedWhenNextPageExtendsTail() {
        val other = row("11:45", "合成乙")
        val old = baseline.copy(headMarkers = page(other, a, a, a).pageMarkers)
        val run = BillSyncPatrol(session, old, now)
        assertEquals(Action.SCROLL, run.observe(page(a, other, a, a, a), atTop = true))
        assertEquals(Action.SCROLL, run.observe(page(other, a, a, a, a, b)))
        assertEquals(Action.COMPLETE, run.observe(page(b), atBottom = true))
        assertEquals(7, run.result().signals.size)
        assertEquals(now, run.stateToCommit(0, false)?.lastCompleteAt)
    }

    @Test
    fun cutDuringSharedAnchorMinuteDoesNotReissueEvenOneOldTransaction() {
        val old = baseline.copy(headMarkers = page(a, a, a, a).pageMarkers)
        val run = BillSyncPatrol(session, old, now, maxPages = 1)
        val first = page(row("11:46"), row("11:45", "合成新"), a, a, a, a)
        assertEquals(Action.PARTIAL, run.observe(first, atTop = true))
        assertEquals(1, run.result().signals.size)
        assertNull(run.stateToCommit(0, false))
    }

    @Test
    fun changingPendingRowDoesNotRenumberAlreadyPostedPayment() {
        fun keys(status: String): List<String?> {
            val stitcher = BillPageStitcher(provider)
            stitcher.append(page(a, "$a,$status", row("11:45", "合成乙")))
            return stitcher.finish(true).signals.map { it.stableEventKey }
        }
        val pending = keys("处理中")
        val paid = keys("成功")
        assertEquals(2, pending.size)
        assertEquals(listOf(paid.first(), paid.last()), pending)
    }

    @Test
    fun waitTimeoutAndPageLimitAreTerminal() {
        val run = BillSyncPatrol(session, null, now, maxLoadingWaits = 1)
        assertEquals(Action.WAIT, run.observe(head, loading = true))
        assertEquals(Action.PARTIAL, run.observe(head, loading = true, atBottom = true))
        assertEquals(Action.PARTIAL, run.observe(head, atBottom = true))
        assertNull(run.stateToCommit(0, false))
        val limited = BillSyncPatrol(session, null, now, maxPages = 1)
        assertEquals(Action.WAIT, limited.observe(head, loading = true))
        assertEquals(Action.PARTIAL, limited.observe(head, atTop = true))
        assertTrue(limited.result().partial)
        assertNull(limited.stateToCommit(0, false))
    }

    @Test
    fun neverEmitsBeforeHardCutoffOrSelectedHistoryStart() {
        val old = page("合成甲,3月27日12点0分,收入1元", "合成乙,3月27日11点59分,收入1元")
        val run = BillSyncPatrol(session, null, now)
        assertEquals(Action.COMPLETE, run.observe(old, atTop = true))
        assertEquals(
            now - Duration.ofDays(35).toMillis(),
            run.result().signals.single().timestampMillis
        )
        val start = head.rows.first().minuteEpoch
        val recent = BillSyncPatrol(session.copy(historyStartAt = start), null, now)
        assertEquals(Action.COMPLETE, recent.observe(head, atTop = true))
        assertEquals(start, recent.result().signals.single().timestampMillis)
    }
}
