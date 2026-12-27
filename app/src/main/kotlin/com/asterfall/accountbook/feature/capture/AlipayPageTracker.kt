package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.conflictsWith
import com.asterfall.accountbook.domain.rule.AlipayResultExtractor
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MAX_NODES = 160
private const val MAX_TEXT = 160
private const val MAX_LINES = 80
private val sensitive = Regex("密码|口令|验证码|校验码|动态码|键盘|安全码|PIN码|OTP", RegexOption.IGNORE_CASE)

internal class AlipayFrame(private val window: Int) {
    private var nodes = 0
    private val lines = mutableListOf<String>()
    private var rejected = false
    private var totalLines = 0

    fun accept(id: Int, pkg: CharSequence?, editable: Boolean, password: Boolean): Boolean {
        val invalid = id != window || pkg != AlipayResultExtractor.PACKAGE
        val input = editable || password
        if (++nodes > MAX_NODES || invalid || input) rejected = true
        return !rejected
    }

    fun append(text: CharSequence?, description: CharSequence?, visible: Boolean): Boolean {
        val extra = description.takeUnless { it == text }
        if ((text?.length ?: 0) + (extra?.length ?: 0) > MAX_TEXT) rejected = true
        if (rejected) return false
        for (value in listOfNotNull(text, extra)) {
            if (sensitive.containsMatchIn(value)) rejected = true
            for (line in value.lineSequence()) {
                if (++totalLines > MAX_LINES) rejected = true
                if (visible && line.isNotBlank()) lines += line.trim()
            }
        }
        return !rejected
    }

    fun result(): List<String> {
        val unsafe = rejected || sensitive.containsMatchIn(lines.joinToString(""))
        return if (unsafe) emptyList() else lines
    }
}

private val processNonce = UUID.randomUUID().toString()
private val transient = Regex("Dialog|Popup|Toast|BottomSheet", RegexOption.IGNORE_CASE)

internal class AlipayPageTracker(private val sessionNonce: String = processNonce) {
    private var lastWindow = -1
    private var activity = ""
    private var page = 0L
    private var popup: Int? = null

    private val currentWindow get() = "$sessionNonce|$lastWindow|$activity|$page"
    private val events = mutableMapOf<String, PageEvent>()
    private var sequence = 0L

    private class PageEvent(val key: String) {
        var consumed = false
        var named = false
        var refs = emptySet<TradeRefDigest>()
    }

    // 内容变化事件的 className 常是 TextView，不可当作新页面。
    @Synchronized
    fun window(id: Int, className: String?): String? {
        if (className != null) popup = id.takeIf { transient.containsMatchIn(className) }
        if (id < 0 || id == popup) return null
        val next = className ?: if (lastWindow == id) activity else ""
        if (lastWindow != id || next != activity) advance()
        lastWindow = id
        activity = next
        return currentWindow
    }

    private fun advance() {
        events.clear()
        page++
    }

    fun onUnparsedFrame(window: String, lines: List<String>) {
        if (AlipayResultExtractor.isNonResultPage(lines)) onNonResultPage(window)
    }

    @Synchronized
    private fun onNonResultPage(window: String) {
        if (window == currentWindow && events.isNotEmpty()) advance()
    }

    private fun StructuredCapture.identity() = "$type|$amountFen|$isRefund"

    @Synchronized
    fun consumed(key: String, result: StructuredCapture) {
        val event = events[result.identity()]?.takeIf { it.key == key } ?: return
        event.consumed = true
        event.named = event.named || result.merchantName != null
        event.refs = event.refs + result.tradeRefs
    }

    @Synchronized
    fun eventKey(window: String, result: StructuredCapture): String? {
        if (window != currentWindow) return null
        val id = result.identity()
        val previous = events[id]
        return if (previous == null || previous.refs.conflictsWith(result.tradeRefs)) {
            val identity = "$window|$id|${++sequence}"
            val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            PageEvent(digest.toHexString()).also { events[id] = it }.key
        } else {
            val enrichment = (!previous.named && result.merchantName != null) ||
                !previous.refs.containsAll(result.tradeRefs)
            previous.key.takeIf { !previous.consumed || enrichment }
        }
    }
}

internal val AutoCaptureConfig.pageEnabled get() = masterEnabled && alipayAccessibilityEnabled

internal fun canScanAlipay(background: Boolean, connected: Boolean, access: () -> Boolean) =
    background && connected && access()

internal class AlipayScanQueue(private val scope: CoroutineScope) {
    private var pending: Job? = null
    private var revision: Long? = null
    val enabled get() = revision != null

    fun configure(config: AutoCaptureConfig) {
        val next = config.sourceRevision.takeIf { config.pageEnabled }
        if (next != revision) cancel()
        revision = next
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    fun schedule(latest: suspend () -> AutoCaptureConfig?, scan: suspend () -> Unit) {
        cancel()
        val expected = revision ?: return
        pending = scope.launch {
            delay(DEBOUNCE_MS)
            val current = latest() ?: return@launch
            if (current.pageEnabled && current.sourceRevision == expected) scan()
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 240L
    }
}
