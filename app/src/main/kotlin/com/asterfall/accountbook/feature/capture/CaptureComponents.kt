package com.asterfall.accountbook.feature.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony.Sms.Intents
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureDiagnosticEvent
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.CaptureDiagnosticsRepository
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CaptureDependencies {
    fun repository(): AutoCaptureRepository
    fun settings(): AutoCaptureSettingsRepository
    fun diagnostics(): CaptureDiagnosticsRepository
    fun keepAlive(): CaptureKeepAlive
    fun selfTest(): CaptureSelfTestCoordinator
}

internal fun Context.captureDependencies() = EntryPointAccessors.fromApplication(
    applicationContext,
    CaptureDependencies::class.java
)

internal val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal fun BroadcastReceiver.processAsync(block: suspend () -> Unit) {
    val pending = goAsync()
    captureScope.launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}

internal suspend fun Context.ingest(
    signal: RawCaptureSignal,
    expectedEpoch: String? = null
): AutoCaptureOutcome {
    val dependencies = captureDependencies()
    val repository = dependencies.repository()
    val outcome = if (expectedEpoch == null) {
        repository.ingest(signal)
    } else {
        repository.ingestCatchUp(signal, expectedEpoch)
    }
    if (outcome is AutoCaptureOutcome.Saved) {
        runCatching {
            if (dependencies.settings().currentConfig().captureAlertEnabled) {
                CaptureAlertNotifier.show(this, outcome)
            }
        }
    }
    return outcome
}

internal fun CaptureDiagnosticsRepository.recordAsync(
    event: CaptureDiagnosticEvent,
    epoch: Long = clearEpoch,
    at: Long = System.currentTimeMillis(),
    scope: CoroutineScope = captureScope
) {
    scope.launch {
        try {
            record(event, at, epoch)
        } catch (_: IOException) {
            // 诊断不可写不能影响正常入账。
        }
    }
}

internal class ListenerConnection<T : Any> {
    private class Session<T>(val instance: T?, val generation: Long)
    private val active = AtomicReference(Session<T>(null, 0L))
    val connected = MutableStateFlow(false)
    val current get() = active.get().instance
    val generation get() = active.get().generation

    // 允许同一服务在断开后重新连接，但不允许更早实例的迟到回调覆盖新实例。
    fun acceptsConnection(observed: Long): Boolean {
        val latest = active.get()
        return observed == latest.generation ||
            (latest.instance == null && observed + 1 == latest.generation)
    }

    @Synchronized
    fun connect(instance: T): Long {
        val next = generation + 1
        active.set(Session(instance, next))
        connected.value = true
        return next
    }

    @Synchronized
    fun disconnect(instance: T): Boolean {
        val previous = active.get()
        val removed = previous.instance === instance &&
            active.compareAndSet(previous, Session(null, previous.generation + 1))
        if (removed) connected.value = false
        return removed
    }
}

internal fun AutoCaptureConfig.validSource(channel: CaptureChannel, postedAt: Long): Boolean {
    val since = sourceSince[channel]?.takeIf {
        channel.transport == CaptureSourceTransport.NOTIFICATION
    } ?: return false
    val enabled = when (channel) {
        CaptureChannel.WECHAT_NOTIFICATION -> wechatNotificationEnabled
        CaptureChannel.ALIPAY_NOTIFICATION -> alipayNotificationEnabled
        CaptureChannel.BANK_APP_NOTIFICATION -> bankAppNotificationEnabled
        CaptureChannel.BANK_SMS_NOTIFICATION -> bankSmsNotificationEnabled
        CaptureChannel.BANK_SMS, CaptureChannel.ALIPAY_ACCESSIBILITY_V2 -> false
    }
    return masterEnabled && notificationListenerEnabled && enabled && postedAt >= since
}

class BillNotificationListenerService : NotificationListenerService() {
    private var observed = connection.generation

    override fun onListenerConnected() {
        if (!backgroundAllowed || !connection.acceptsConnection(observed)) return
        val generation = connection.connect(this)
        observed = generation
        val dependencies = captureDependencies()
        dependencies.keepAlive().connected(generation)
        dependencies.diagnostics().recordAsync(CaptureDiagnosticEvent.Connected)
        applicationContext.requestCatchUp(generation)
    }

    override fun onListenerDisconnected() = disconnectListener()

    private fun disconnectListener() {
        if (!connection.disconnect(this)) return
        captureDependencies().diagnostics().recordAsync(CaptureDiagnosticEvent.Disconnected)
        recoverListener()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (connection.current === this) recoverListener()
    }

    private fun recoverListener() {
        if (!backgroundAllowed) return
        val dependencies = captureDependencies()
        val generation = connection.generation
        val epoch = dependencies.diagnostics().clearEpoch
        captureScope.launch { dependencies.keepAlive().recover(generation, epoch) }
    }

    override fun onDestroy() {
        disconnectListener()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!backgroundAllowed || connection.current !== this) return
        val generation = connection.generation
        val context = applicationContext
        val dependencies = context.captureDependencies()
        val intercepted = dependencies.selfTest().intercept(
            sbn.packageName == packageName,
            sbn.tag
        ) {
            sbn.notification.extras.getString(EXTRA_SELF_TEST_TOKEN)
        }
        if (intercepted) return
        context.notificationChannel(sbn)?.let { receiveSource(sbn, it, generation, dependencies) }
    }

    private fun receiveSource(
        sbn: StatusBarNotification,
        channel: CaptureChannel,
        generation: Long,
        dependencies: CaptureDependencies
    ) {
        val context = applicationContext
        val diagnostics = dependencies.diagnostics()
        val epoch = diagnostics.clearEpoch
        val received = System.currentTimeMillis()
        captureScope.launch {
            val config = try {
                dependencies.settings().strictConfig()
            } catch (_: IOException) {
                return@launch
            }
            if (!config.validSource(channel, sbn.postTime) || generation != connection.generation) {
                return@launch
            }
            diagnostics.recordAsync(CaptureDiagnosticEvent.ValidSource, epoch, received)
            val cursor = dependencies.repository().catchUpCursor() ?: return@launch
            val messages = runCatching { extractNotificationMessages(sbn, channel, cursor) }
            messages.getOrNull()?.recentMessages()?.forEach {
                if (generation != connection.generation) return@launch
                context.ingest(it)
            }
        }
    }

    internal companion object {
        val connection = ListenerConnection<BillNotificationListenerService>()
        val connected = connection.connected
    }
}

class BankSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!context.backgroundAllowed || intent.action != Intents.SMS_RECEIVED_ACTION) return
        val receivedAt = System.currentTimeMillis()
        processAsync {
            val groups = Intents.getMessagesFromIntent(intent).orEmpty().filterNotNull()
                .groupBy { it.originatingAddress }
            for ((sender, parts) in groups) {
                if (sender.isNullOrBlank()) continue
                val time = parts.first().timestampMillis
                val body = parts.joinToString("") { it.messageBody.orEmpty() }
                val key = CaptureCatchUpPolicy.smsEventKey(sender, time, body)
                context.ingest(
                    RawCaptureSignal(
                        CaptureChannel.BANK_SMS,
                        sender,
                        "",
                        body,
                        time,
                        key,
                        receivedAtMillis = receivedAt
                    )
                )
            }
        }
    }
}
