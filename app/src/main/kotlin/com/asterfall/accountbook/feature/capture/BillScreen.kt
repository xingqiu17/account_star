package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.rule.AlipayBillPageParser
import com.asterfall.accountbook.domain.rule.BillPage
import com.asterfall.accountbook.domain.rule.BillSyncPatrol
import com.asterfall.accountbook.domain.rule.BillSyncPatrol.Action
import com.asterfall.accountbook.domain.rule.WeChatBillParser
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator
import com.asterfall.accountbook.domain.rule.WeChatTextNormalizer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal interface BillScreen {
    suspend fun open(session: BillSyncSessionContext)
    fun verify()
    fun read(): BillFrame
    suspend fun scroll(frame: BillFrame, towardTop: Boolean = false)
}

private const val SETTLE_MILLIS = 420L
private const val MAX_TOP_SCROLLS = 4
private const val STILL_FRAMES = 2
private val loadingLabels = setOf("加载中", "正在加载中", "正在加载", "加载更多", "正在获取")
private val emptyLabels = setOf("暂无账单", "暂无交易记录")
private val bottomLabels = emptyLabels + setOf("没有更多了", "没有更多账单", "已全部加载", "已加载全部")
private val allLabels = setOf("全部", "全部交易", "全部类型", "全部分类")
private val filtered = Regex(
    "筛选\\s*[(（]\\s*[1-9]\\d*\\s*[)）]|筛选\\s+[1-9]\\d*|已筛选|清空筛选|重置筛选|取消筛选|" +
        "仅看(?:支出|收入|转账|退款|红包)"
)

private fun isLoading(line: String) = line.trimEnd('.', '…', ' ') in loadingLabels
private val heading = Regex("本月|(?:\\d{4}年)?\\d{1,2}月(?:[ ，,].*)?|(?:本月)?(?:支出|收入)[: ¥￥0-9].*")

internal fun billPage(provider: BillSyncProvider, lines: List<String>): Boolean = when (provider) {
    BillSyncProvider.WECHAT ->
        WeChatNavNavigator().next(lines) == WeChatNavNavigator.Step.ARRIVED

    BillSyncProvider.ALIPAY -> AlipayBillPageParser.looksLikeBillPage(lines)
}

// 月份和汇总可能吸顶；反向试滑后首屏标记不变，才允许采集顶部锚点。
private class BillListScan(private val patrol: BillSyncPatrol) {
    private var topScrolls = 0
    private var previous: List<String>? = null
    private var still = 0
    var seekingTop = true
        private set

    fun observe(lines: List<String>, page: BillPage): Action {
        val markers = page.pageMarkers
        val empty = markers.isEmpty() && lines.any { it in emptyLabels }
        val loading = lines.any(::isLoading) || (markers.isEmpty() && !empty)
        if (loading) {
            still = 0
            return patrol.observe(page, loading = true)
        }
        val stationary = previous == markers
        previous = markers
        return when {
            lines.any(filtered::containsMatchIn) -> Action.PARTIAL
            seekingTop -> seek(lines, page, empty, stationary)
            else -> advance(page, lines.any { it in bottomLabels }, stationary)
        }
    }

    private fun seek(
        lines: List<String>,
        page: BillPage,
        empty: Boolean,
        stationary: Boolean
    ): Action = when {
        lines.none { WeChatTextNormalizer.control(it) in allLabels } -> Action.PARTIAL

        !empty && !stationary -> {
            if (++topScrolls <= MAX_TOP_SCROLLS) Action.SCROLL else Action.PARTIAL
        }

        else -> {
            seekingTop = false
            val confirmed = empty || lines.any(heading::matches)
            val bottom = lines.any { it in bottomLabels }
            patrol.observe(page, atBottom = bottom, atTop = confirmed)
        }
    }

    private fun advance(page: BillPage, bottom: Boolean, stationary: Boolean): Action {
        still = if (stationary) still + 1 else 0
        if (!bottom && still in 1 until STILL_FRAMES) return Action.WAIT
        return patrol.observe(page, atBottom = bottom || still >= STILL_FRAMES)
    }
}

internal suspend fun BillScreen.scan(
    provider: BillSyncProvider,
    patrol: BillSyncPatrol,
    io: CoroutineDispatcher,
    now: Long,
    progress: (Int) -> Unit
) {
    var pages = 0
    val scan = BillListScan(patrol)
    while (true) {
        val frame = read()
        val action = withContext(io) {
            val lines = frame.lines.map { WeChatTextNormalizer.normalize(it.trim()) }
            check(billPage(provider, lines))
            val page = when (provider) {
                BillSyncProvider.WECHAT -> WeChatBillParser.parse(lines, now, frame.rows)
                BillSyncProvider.ALIPAY -> AlipayBillPageParser.parse(lines, now)
            }
            scan.observe(lines, page)
        }
        if (!scan.seekingTop && action != Action.WAIT) progress(++pages)
        when (action) {
            Action.SCROLL -> scroll(frame, towardTop = scan.seekingTop)
            Action.WAIT -> Unit
            Action.COMPLETE, Action.PARTIAL -> return
        }
        delay(SETTLE_MILLIS)
    }
}
