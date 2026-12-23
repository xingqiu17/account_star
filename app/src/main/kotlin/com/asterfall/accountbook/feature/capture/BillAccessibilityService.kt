package com.asterfall.accountbook.feature.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val NODE_LIMIT = 160
private const val TEXT_LIMIT = 160
private const val SETTLE_MS = 240L

class BillAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val tracker = AccessibilityPageTracker()
    private var scan: Job? = null
    private var pendingPackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        bound.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString().orEmpty()
        if (!AccessibilityBillExtractor.supports(pkg)) return
        val windowChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (windowChanged) {
            tracker.onWindowStateChanged(pkg, event.windowId, event.className?.toString())
        }
        if (!windowChanged && pkg == pendingPackage && scan?.isActive == true) return
        scan?.cancel()
        pendingPackage = pkg
        scan = scope.launch {
            delay(SETTLE_MS)
            inspect(pkg)
        }
    }

    private suspend fun inspect(pkg: String) {
        val config = captureDependencies().settings().currentConfig()
        if (!AccessibilityBillExtractor.enabled(pkg, config)) return
        val snapshot = try {
            rootInActiveWindow?.let { root -> root.windowId to root.visibleLabels(pkg) }
        } catch (_: SecurityException) {
            null
        }
        currentCoroutineContext().ensureActive()
        val windowId = snapshot?.first ?: -1
        val lines = snapshot?.second.orEmpty()
        val extracted = AccessibilityBillExtractor.extract(pkg, lines, System.currentTimeMillis())
        val signal = tracker.accept(pkg, windowId, extracted) ?: return
        applicationContext.ingest(signal)
    }

    override fun onInterrupt() {
        scan?.cancel()
        tracker.reset()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        bound.value = false
        scan?.cancel()
        tracker.reset()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        bound.value = false
        tracker.reset()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private val bound = MutableStateFlow(false)
        val connected = bound.asStateFlow()
    }
}

// 只遍历当前支付应用的可见节点，输入框、密码框所在页面整体排除。
@Suppress("DEPRECATION")
private fun AccessibilityNodeInfo.visibleLabels(pkg: String): List<String> {
    val labels = mutableListOf<String>()
    var remaining = NODE_LIMIT
    var editable = false
    fun visit(node: AccessibilityNodeInfo) {
        try {
            if (node.packageName?.toString() != pkg || !node.isVisibleToUser) return
            editable = editable || node.isEditable || node.isPassword
            val value = node.text ?: node.contentDescription
            if (!editable && value != null &&
                value.length <= TEXT_LIMIT
            ) {
                labels.add(value.toString())
            }
            var index = 0
            while (!editable && remaining > 0 && index < node.childCount) {
                remaining--
                node.getChild(index++)?.let(::visit)
            }
        } finally {
            node.recycle()
        }
    }
    visit(this)
    return if (editable) emptyList() else labels
}
