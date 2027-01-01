package com.asterfall.accountbook.feature.capture

import android.view.accessibility.AccessibilityEvent
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.conflictsWith
import com.asterfall.accountbook.domain.rule.AlipayResultExtractor
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val DEBOUNCE = 240L

internal class AlipayRealtime(
    private val active: (Int) -> Boolean,
    private val snapshot: (Int) -> BillFrame,
    private val save: suspend (RawCaptureSignal) -> AutoCaptureOutcome,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(service: BillAccessibilityService) : this(
        { service.alipayAllowed && service.inWindow(ALIPAY_PACKAGE, it) },
        { service.frame(ALIPAY_PACKAGE, it) { service.alipayAllowed } },
        { service.applicationContext.ingest(it) }
    )

    private val calendar = LedgerCalendar(Clock.systemUTC())
    private var page: Page? = null
    private var windowClass: String? = null

    fun clear() {
        page?.scope?.cancel()
        page = null
        windowClass = null
    }

    fun event(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return
        val changed = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val name = event.className?.toString()
        if (changed && windowClass != null && name != windowClass) clear()
        refresh(event.windowId, event.text + listOfNotNull(event.contentDescription))
        if (changed) windowClass = name
    }

    fun refresh(window: Int, text: List<CharSequence> = emptyList()) {
        if (page?.window != window) clear()
        // 局部事件只做安全检查，不能据此判定用户已经离开结果页。
        if (window < 0 || !text.all(BillGuard::safe)) return clear()
        val current = page ?: Page(window).also { page = it }
        current.schedule(text)
    }

    private class Evidence {
        val key = UUID.randomUUID().toString()
        var consumed = false
        var named = false
        var refs = emptySet<TradeRefDigest>()

        fun covers(result: StructuredCapture) =
            (named || result.merchantName == null) && refs.containsAll(result.tradeRefs)
    }

    private inner class Page(val window: Int) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val events = mutableMapOf<String, Evidence>()
        private val scan = RealtimeScan(scope, DEBOUNCE)
        private val writes = Mutex()

        private suspend fun checkActive() {
            currentCoroutineContext().ensureActive()
            check(page === this && active(window))
        }

        init {
            // 服务只订阅两个支付包，切到其他应用时可能没有离页事件。
            scope.launch {
                while (isActive) {
                    delay(WATCH_MILLIS)
                    if (!active(window)) clear()
                }
            }
        }

        fun schedule(text: List<CharSequence>) {
            scan.request(text) { early ->
                runCatching {
                    writes.withLock { readResult(early) }
                }.onFailure { if (page === this@Page) clear() }
            }
        }

        private suspend fun readResult(early: Boolean) {
            checkActive()
            val lines = snapshot(window).lines
            check(lines.all(BillGuard::safe))
            val result = withContext(io) {
                AlipayResultExtractor.extract(lines, calendar.today())
            }
            if (result != null) {
                deliver(result)
            } else {
                // 成功事件可能先于金额节点，仍给最终帧一次常规读取机会。
                if (AlipayResultExtractor.isNonResultPage(lines)) events.clear()
                if (early && !scan.pending) schedule(emptyList())
                if (!scan.pending && events.isEmpty()) clear()
            }
        }

        private suspend fun deliver(result: StructuredCapture) {
            val id = "${result.type}|${result.amountFen}|${result.isRefund}"
            val previous = events[id]?.takeUnless { it.refs.conflictsWith(result.tradeRefs) }
            if (previous?.consumed == true && previous.covers(result)) return
            val evidence = previous ?: Evidence().also { events[id] = it }
            val signal = RawCaptureSignal(
                CaptureChannel.ALIPAY_ACCESSIBILITY_V2,
                ALIPAY_PACKAGE,
                "",
                "",
                System.currentTimeMillis(),
                evidence.key,
                structured = result
            )
            // 同页刷新只替换待解析帧，不中断已提交的写入；离页仍取消整个作用域。
            checkActive()
            val outcome = withContext(io) { save(signal) }
            checkActive()
            if (outcome is AutoCaptureOutcome.Saved ||
                outcome == AutoCaptureOutcome.DuplicateSkipped
            ) {
                evidence.consumed = true
                evidence.named = evidence.named || result.merchantName != null
                evidence.refs += result.tradeRefs
            }
        }
    }
}
