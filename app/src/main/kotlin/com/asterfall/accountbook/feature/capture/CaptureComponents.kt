package com.asterfall.accountbook.feature.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony.Sms.Intents
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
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

internal class ListenerConnection<T : Any> {
    private val activeInstance = AtomicReference<T?>()
    val connected = MutableStateFlow(false)
    val current get() = activeInstance.get()

    @Synchronized
    fun connect(instance: T) {
        activeInstance.set(instance)
        connected.value = true
    }

    @Synchronized
    fun disconnect(instance: T): Boolean {
        val removed = activeInstance.compareAndSet(instance, null)
        if (removed) connected.value = false
        return removed
    }
}

class BillNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        if (!backgroundAllowed) return
        connection.connect(this)
        applicationContext.requestCatchUp()
    }

    override fun onListenerDisconnected() {
        if (connection.disconnect(this)) recoverListener()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        recoverListener()
    }

    private fun recoverListener() {
        if (!backgroundAllowed) return
        val context = applicationContext
        captureScope.launch { CaptureKeepAlive.recover(context) }
    }

    override fun onDestroy() {
        connection.disconnect(this)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!backgroundAllowed || connection.current !== this) return
        val context = applicationContext
        val channel = context.notificationChannel(sbn) ?: return
        captureScope.launch {
            val dependencies = context.captureDependencies()
            val config = dependencies.settings().currentConfig()
            if (!config.masterEnabled || !config.notificationListenerEnabled) return@launch
            val cursor = dependencies.repository().catchUpCursor() ?: return@launch
            val messages = runCatching { extractNotificationMessages(sbn, channel, cursor) }
            messages.getOrNull()?.recentMessages()?.forEach { context.ingest(it) }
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
