package com.asterfall.accountbook.feature.capture

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

// 系统中断只停止当前工作，连接和配置订阅必须留给下一次事件。
internal class BillServiceBinding(
    private val halt: () -> Unit,
    private val unregister: () -> Unit
) {
    var observer: Job? = null

    fun onInterrupt() = halt()

    fun disconnect() {
        halt()
        observer?.cancel() ?: return
        observer = null
        unregister()
    }
}

internal inline fun AutoCaptureConfig.routeRealtime(
    pkg: String?,
    notification: Boolean,
    wechat: (Boolean) -> Unit,
    alipay: (Boolean) -> Unit
) {
    // 后台通知不代表前台切包；仅微信 Toast 需要交给实时监听器。
    if (notification) {
        if (pkg == WECHAT_PACKAGE && wechatPageEnabled) wechat(true)
        return
    }
    wechat(pkg == WECHAT_PACKAGE && wechatPageEnabled)
    alipay(pkg == ALIPAY_PACKAGE && alipayPageEnabled)
}

class BillAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val automation = BillAutomation(this)
    private val wechatRealtime = WeChatRealtime(this)
    private val alipayRealtime = AlipayRealtime(this)
    private var generation = connection.generation
    private val binding = BillServiceBinding(::halt, ::unregister)
    private var config = AutoCaptureConfig()
    private val access = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (!accessibilityAccess()) binding.disconnect()
        }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = halt()
    }

    override fun onServiceConnected() {
        if (!backgroundAllowed || !connection.acceptsConnection(generation)) return
        if (connection.current === this) return
        connection.current?.halt()
        generation = connection.connect(this)
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            access
        )
        ContextCompat.registerReceiver(
            this,
            screen,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        binding.observer = scope.launch {
            captureDependencies().settings().observeConfig().flowOn(Dispatchers.IO)
                .catch { emit(AutoCaptureConfig()) }.collect { next ->
                    if (config.sourceRevision != next.sourceRevision ||
                        !next.billSyncEnabled
                    ) {
                        halt()
                    }
                    if (!next.wechatPageEnabled) wechatRealtime.clear()
                    if (!next.alipayPageEnabled) alipayRealtime.clear()
                    config = next
                }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (connection.current !== this) return
        runCatching {
            when {
                automation.running -> automation.onEvent(event)

                event.isPassword || !authorized() -> pauseRealtime()

                else -> config.routeRealtime(
                    event.packageName?.toString(),
                    event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED,
                    { if (it) wechatRealtime.event(event) else wechatRealtime.clear() },
                    { if (it) alipayRealtime.event(event) else alipayRealtime.clear() }
                )
            }
        }.onFailure { halt() }
    }

    internal fun authorized(revision: Long? = null): Boolean {
        val live = connection.current === this && generation == connection.generation &&
            config.authorized(revision)
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false ||
            getSystemService(PowerManager::class.java)?.isInteractive != true
        return BillGuard.allowed(live, accessibilityAccess(), locked)
    }

    internal fun realtimeAllowed() = !automation.running && config.wechatPageEnabled && authorized()

    internal val alipayAllowed
        get() = !automation.running && config.alipayPageEnabled && authorized()

    internal fun pauseRealtime() {
        wechatRealtime.clear()
        alipayRealtime.clear()
    }

    private fun halt() {
        pauseRealtime()
        automation.abort()
    }

    override fun onInterrupt() = binding.onInterrupt()

    override fun onUnbind(intent: Intent?): Boolean {
        binding.disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        binding.disconnect()
        scope.cancel()
        super.onDestroy()
    }

    private fun unregister() {
        connection.disconnect(this)
        config = AutoCaptureConfig()
        contentResolver.unregisterContentObserver(access)
        unregisterReceiver(screen)
    }

    internal companion object {
        private val connection = ListenerConnection<BillAccessibilityService>()
        val connected get() = connection.connected
        val batch: BillBatch?
            get() {
                val instance = connection.current ?: return null
                val token = connection.generation
                return BillBatch { block ->
                    check(connection.generation == token)
                    instance.automation.run(block)
                }
            }
    }
}

internal fun BillAccessibilityService.frame(
    pkg: String,
    pinned: Int?,
    allowed: () -> Boolean
): BillFrame {
    check(Looper.myLooper() == Looper.getMainLooper() && allowed())
    val root = checkNotNull(rootInActiveWindow)
    val id = root.windowId
    check(BillGuard.matches(pkg, root.packageName?.toString(), id, pinned))
    val window = checkNotNull(root.window)
    check(window.isActive && window.isFocused)
    check(window.type == AccessibilityWindowInfo.TYPE_APPLICATION)
    val frame = AccessibilityNodes(pkg, id) { allowed() && inWindow(pkg, id) }.collect(root)
    check(allowed() && inWindow(pkg, id))
    return frame
}

internal fun BillAccessibilityService.inWindow(pkg: String, window: Int) = runCatching {
    val root = checkNotNull(rootInActiveWindow)
    BillGuard.matches(pkg, root.packageName?.toString(), root.windowId, window)
}.getOrDefault(false)
