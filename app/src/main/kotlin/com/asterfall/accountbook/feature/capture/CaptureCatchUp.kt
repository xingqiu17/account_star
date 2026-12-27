package com.asterfall.accountbook.feature.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy.MAX_CATCH_UP_SAVES_PER_SOURCE
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val SUCCESS_DELAY = 2_000L

internal class CatchUpCoordinator(private val elapsed: () -> Long) {
    private val mutex = Mutex()
    private var notificationsAt: Long? = null
    private var smsAt: Long? = null
    private var previous: Pair<String, Long>? = null

    suspend fun run(
        allowed: Boolean,
        anchorOnly: Boolean,
        snapshot: suspend () -> CaptureCatchUpCursor?,
        notifications: suspend (CaptureCatchUpCursor) -> Boolean,
        sms: suspend (CaptureCatchUpCursor) -> Boolean
    ) {
        if (!allowed) return
        mutex.withLock {
            val cursor = snapshot() ?: return@withLock
            val version = cursor.epoch to cursor.generation
            if (previous != version) {
                previous = version
                notificationsAt = null
                smsAt = null
            }
            if (!anchorOnly && cursor.hasNotificationSource() && due(notificationsAt)) {
                if (runCatching { notifications(cursor) }.getOrDefault(false)) {
                    notificationsAt = elapsed()
                }
            }
            val direct = cursor.since.keys.any { it.transport == CaptureSourceTransport.DIRECT_SMS }
            if (direct && (anchorOnly || due(smsAt))) {
                val success = runCatching { sms(cursor) }.getOrDefault(false)
                if (success && !anchorOnly) smsAt = elapsed()
            }
        }
    }

    private fun due(last: Long?) = last == null || elapsed() - last >= SUCCESS_DELAY
}

private val coordinator = CatchUpCoordinator(SystemClock::elapsedRealtime)

internal fun Context.requestCatchUp(generation: Long? = null) {
    if (!backgroundAllowed) return
    val context = applicationContext
    captureScope.launch { context.catchUp(generation = generation) }
}

internal suspend fun Context.catchUp(anchorOnly: Boolean = false, generation: Long? = null) {
    coordinator.run(
        backgroundAllowed,
        anchorOnly,
        {
            val dependencies = captureDependencies()
            val current = BillNotificationListenerService.connection.generation
            if (generation != null && generation != current) {
                null
            } else if (anchorOnly || dependencies.settings().currentConfig().masterEnabled) {
                dependencies.repository().catchUpCursor()
            } else {
                null
            }
        },
        ::catchUpNotifications,
        { catchUpSms(it, anchorOnly) }
    )
}

internal fun CaptureCatchUpCursor.hasNotificationSource() =
    since.keys.any { it.transport == CaptureSourceTransport.NOTIFICATION }

private suspend fun Context.catchUpNotifications(cursor: CaptureCatchUpCursor): Boolean {
    val connection = BillNotificationListenerService.connection
    val generation = connection.generation
    val active = connection.current?.activeNotifications ?: return false
    val signals = active.flatMap { sbn ->
        val channel = notificationChannel(sbn) ?: return@flatMap emptyList()
        extractNotificationMessages(sbn, channel, cursor)
    }.sortedBy { it.timestampMillis }
    // 常驻通知即使已超过补读窗口，仍刷新已消费的哈希，但不再入账。
    val hashes = signals.mapNotNullTo(mutableSetOf()) { it.stableEventKey }
    val repository = captureDependencies().repository()
    return generation == connection.generation &&
        repository.touchActiveNotifications(cursor, hashes) &&
        scanNotifications(signals.recentMessages()) {
            if (generation == connection.generation) {
                ingest(it, cursor.epoch)
            } else {
                AutoCaptureOutcome.Ignored
            }
        } && generation == connection.generation
}

internal suspend fun scanNotifications(
    signals: List<RawCaptureSignal>,
    ingest: suspend (RawCaptureSignal) -> AutoCaptureOutcome
): Boolean {
    var saved = 0
    for (signal in signals) {
        when (ingest(signal)) {
            is AutoCaptureOutcome.Failed -> return false
            is AutoCaptureOutcome.Saved -> saved++
            AutoCaptureOutcome.DuplicateSkipped, AutoCaptureOutcome.Ignored -> Unit
        }
        if (saved == MAX_CATCH_UP_SAVES_PER_SOURCE) break
    }
    return true
}

internal class CaptureUnlockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (context.backgroundAllowed && intent.action == Intent.ACTION_USER_PRESENT) {
            processAsync { context.applicationContext.catchUp() }
        }
    }
}
