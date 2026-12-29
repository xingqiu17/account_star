package com.asterfall.accountbook.feature.capture

import android.view.accessibility.AccessibilityEvent
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.rule.WeChatPageParser
import com.asterfall.accountbook.domain.rule.WeChatTextNormalizer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val DEBOUNCE = 120L
private const val CHECKOUT_LIFETIME = 15_000L
private val clearAnchor = Regex("[塞放][钱錢][进進][红紅]包|添加[转轉][账賬帳][说說]明|失[败敗]|取消|未成功|已[关關][闭閉]")

// 切窗立即丢弃整代解析器和队列；旧 IO 即便迟到也不能向下一窗口交付结果。
internal class WeChatRealtime(
    private val active: (Int) -> Boolean,
    private val snapshot: (Int) -> BillFrame,
    private val save: suspend (RawCaptureSignal) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(service: BillAccessibilityService) : this(
        { service.realtimeAllowed() && service.inWindow(WECHAT_PACKAGE, it) },
        { service.frame(WECHAT_PACKAGE, it, service::realtimeAllowed) },
        { service.applicationContext.ingest(it) }
    )

    private var session: PageSession? = null
    private var windowClass: String? = null

    fun clear() {
        session?.scope?.cancel()
        session = null
        windowClass = null
    }

    fun event(event: AccessibilityEvent) {
        val toast = event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        when {
            event.packageName?.toString() != WECHAT_PACKAGE || event.isPassword -> clear()

            toast && !isToast(event.className?.toString()) -> Unit

            toast -> event.text.singleOrNull()?.let { successToast(it.toString()) }

            else -> {
                val changed = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                val name = event.className?.toString()
                if (changed && windowClass != null && name != windowClass) clear()
                refresh(event.windowId, event.text + listOfNotNull(event.contentDescription))
                if (changed) windowClass = name
            }
        }
    }

    fun refresh(window: Int, text: List<CharSequence>) {
        if (session?.window != window) clear()
        if (window < 0 || text.any(::cancelled)) return clear()
        val page = session ?: PageSession(window).also { session = it }
        page.schedule()
    }

    fun successToast(text: String) {
        if (cancelled(text)) clear() else session?.enqueue(text)
    }

    private fun cancelled(text: CharSequence) =
        !BillGuard.safe(text) || clearAnchor.containsMatchIn(text)

    private fun PageSession.valid() = session === this && active(window)

    private fun PageSession.read(): BillFrame {
        check(valid())
        return snapshot(window)
    }

    private inner class PageSession(val window: Int) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val queue = Mutex()
        private val parser = WeChatPageParser()
        private var debounce: Job? = null
        private var expiry: Job? = null

        init {
            scope.launch {
                while (true) {
                    delay(WATCH_MILLIS)
                    if (!valid()) clear()
                }
            }
        }

        fun schedule() {
            // 已有收银台时先做撤销检查，防止瞬时编辑/取消帧被后继刷新覆盖。
            if ((expiry != null || queue.isLocked) &&
                read().lines.any(clearAnchor::containsMatchIn)
            ) {
                return clear()
            }
            debounce?.cancel()
            debounce = scope.launch {
                delay(DEBOUNCE)
                enqueue(null)
            }
        }

        fun enqueue(toast: String?) {
            val now = System.currentTimeMillis()
            scope.launch {
                runCatching {
                    queue.withLock {
                        val frame = read()
                        val signal = withContext(io) { parse(frame, toast, now) }
                        updateExpiry()
                        if (signal != null && valid()) {
                            withContext(io) { save(signal) }
                        }
                    }
                }.onFailure { if (session === this@PageSession) clear() }
            }
        }

        private fun parse(frame: BillFrame, toast: String?, now: Long): RawCaptureSignal? {
            if (parser.cancelIfNeeded(frame.lines)) return null
            return if (toast == null) {
                parser.onPage(frame.lines, now)
            } else {
                parser.onToast(toast, now, frame.chatTitle())
            }
        }

        private fun updateExpiry() {
            expiry?.cancel()
            expiry = parser.pending?.let { pending ->
                scope.launch {
                    delay(pending.createdAt + CHECKOUT_LIFETIME - System.currentTimeMillis() + 1)
                    queue.withLock { if (parser.pending === pending) clear() }
                }
            }
        }
    }
}

internal fun isToast(name: String?) =
    name == "android.widget.Toast" || name == "android.widget.Toast\$TN"

private fun BillFrame.chatTitle(): String? {
    val toolbar = unique {
        WeChatTextNormalizer.normalize(it) in setOf("聊天信息", "聊天详情", "聊天讯息", "聊天消息")
    } ?: return null
    return onToolbar(toolbar)?.text?.takeIf { it.length <= TITLE_LIMIT }
}

private const val TITLE_LIMIT = 32
