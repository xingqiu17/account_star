package com.asterfall.accountbook.feature.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.rule.AlipayResultExtractor
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AlipayAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val queue = AlipayScanQueue(scope)
    private val tracker = AlipayPageTracker()
    private val calendar = LedgerCalendar(Clock.systemUTC())
    private var observer: Job? = null
    private val accessObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            queue.cancel()
        }
    }

    override fun onServiceConnected() {
        if (!backgroundAllowed) return
        disconnect()
        connection.connect(this)
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            accessObserver
        )
        observer = scope.launch {
            captureDependencies().settings().observeConfig().collect { config ->
                queue.configure(
                    if (config.pageEnabled) strictConfig() ?: AutoCaptureConfig() else config
                )
            }
        }
    }

    private suspend fun strictConfig() = try {
        captureDependencies().settings().strictConfig()
    } catch (_: IOException) {
        null
    }

    private fun permitted() = canScanAlipay(backgroundAllowed, connection.current === this) {
        alipayAccess()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!queue.enabled || connection.current !== this ||
            event.packageName != AlipayResultExtractor.PACKAGE
        ) {
            queue.cancel()
            return
        }
        val id = event.windowId
        val name = if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.className?.toString()
        } else {
            null
        }
        val page = tracker.window(id, name) ?: return queue.cancel()
        queue.schedule(::strictConfig) {
            withContext(Dispatchers.IO) {
                if (permitted()) scan(id, page)
            }
        }
    }

    private suspend fun scan(window: Int, page: String) {
        val at = calendar.nowMillis()
        val frame = AlipayFrame(window)
        val complete = try {
            rootInActiveWindow?.let { collect(it, frame) } == true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
        val lines = if (complete) frame.result() else emptyList()
        val result = AlipayResultExtractor.extract(lines, calendar.dateAt(at))
        currentCoroutineContext().ensureActive()
        if (result == null) {
            if (complete) tracker.onUnparsedFrame(page, lines)
            return
        }
        val key = tracker.eventKey(page, result) ?: return
        if (permitted()) {
            val outcome = applicationContext.ingest(
                RawCaptureSignal(
                    CaptureChannel.ALIPAY_ACCESSIBILITY_V2,
                    AlipayResultExtractor.PACKAGE,
                    "",
                    "",
                    at,
                    key,
                    structured = result
                )
            )
            if (outcome is AutoCaptureOutcome.Saved ||
                outcome == AutoCaptureOutcome.DuplicateSkipped
            ) {
                tracker.consumed(key, result)
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun collect(node: AccessibilityNodeInfo, frame: AlipayFrame): Boolean = try {
        currentCoroutineContext().ensureActive()
        frame.accept(node.windowId, node.packageName, node.isEditable, node.isPassword) &&
            frame.append(node.text, node.contentDescription, node.isVisibleToUser) &&
            (0 until node.childCount).all { index ->
                node.getChild(index)?.let { collect(it, frame) } == true
            }
    } finally {
        node.recycle()
    }

    override fun onInterrupt() = queue.cancel()

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        scope.cancel()
        super.onDestroy()
    }

    private fun disconnect() {
        queue.configure(AutoCaptureConfig())
        observer?.cancel()
        if (observer != null) contentResolver.unregisterContentObserver(accessObserver)
        observer = null
        connection.disconnect(this)
    }

    internal companion object {
        private val connection = ListenerConnection<AlipayAccessibilityService>()
        val connected get() = connection.connected
    }
}
