package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.model.BillSyncState

class BillSyncPatrol(
    session: BillSyncSessionContext,
    previous: BillSyncState?,
    now: Long,
    private val maxPages: Int = DEFAULT_PAGE_LIMIT,
    private val maxLoadingWaits: Int = DEFAULT_WAIT_LIMIT
) {
    enum class Action { SCROLL, WAIT, COMPLETE, PARTIAL }

    private val incremental = BillSyncIncremental(session, previous, now)
    private val stitcher = BillPageStitcher(session.provider)
    private var pages = 0
    private var waits = 0
    private var anchor: Int? = null
    private var completeTail = false
    private var action = Action.SCROLL

    // 加载中只等待重读，不拼接过渡帧、不消耗翻页次数。只有明确到底才视为末分钟完整。
    fun observe(
        page: BillPage,
        loading: Boolean = false,
        atBottom: Boolean = false,
        atTop: Boolean = false
    ): Action {
        if (action == Action.COMPLETE || action == Action.PARTIAL) return action
        action = when {
            loading -> if (++waits > maxLoadingWaits) Action.PARTIAL else Action.WAIT
            pages == 0 && !atTop -> Action.PARTIAL
            else -> accept(page, atBottom)
        }
        return action
    }

    private fun accept(page: BillPage, atBottom: Boolean): Action {
        waits = 0
        pages++
        stitcher.append(page)
        completeTail = atBottom || stitcher.oldestMinute?.let { it < incremental.cutoff } == true
        // 跨屏补齐同一分钟后，原先唯一的锚点可能出现重复或同质尾行。
        anchor = incremental.anchorStart(stitcher.markers, atBottom)
        val shortcut = anchor?.let { !stitcher.hasOpenMinuteBefore(it) } == true
        return when {
            stitcher.partial -> Action.PARTIAL
            completeTail || shortcut -> Action.COMPLETE
            pages >= maxPages || page.pageMarkers.isEmpty() -> Action.PARTIAL
            else -> Action.SCROLL
        }
    }

    fun result(): BillPageStitcher.Result {
        val end = anchor ?: stitcher.markers.size
        val result = stitcher.finish(completeTail, end, incremental.cutoff)
        return result.copy(partial = result.partial || action != Action.COMPLETE)
    }

    // 在写入结束后调用，取消、异常和任何失败都不能推进基线。
    fun stateToCommit(writeFailed: Int, aborted: Boolean): BillSyncState? =
        if (!aborted && writeFailed == 0 && action == Action.COMPLETE) {
            incremental.completed(stitcher.markers, shortcut = anchor != null)
        } else {
            null
        }

    private companion object {
        const val DEFAULT_PAGE_LIMIT = 100
        const val DEFAULT_WAIT_LIMIT = 5
    }
}
