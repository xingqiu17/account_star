package com.asterfall.accountbook.feature.capture

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.asterfall.accountbook.data.backup.CopyWorkHost
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import java.util.concurrent.TimeUnit

private const val PERIODIC = "CaptureKeepAlivePeriodic"
private const val DELAYED = "CaptureKeepAliveDelayed"
private const val INTERVAL_MINUTES = 15L
private const val DELAY_SECONDS = 5L

internal val Context.backgroundAllowed
    get() = (applicationContext as? CopyWorkHost)?.backgroundCopies == true

private fun rebindIfGranted(context: Context): Boolean {
    val service = ComponentName(context, BillNotificationListenerService::class.java)
    val manager = context.getSystemService(NotificationManager::class.java)
    if (manager?.isNotificationListenerAccessGranted(service) != true) return false
    return try {
        NotificationListenerService.requestRebind(service)
        true
    } catch (_: SecurityException) {
        // 检查后可能刚好撤权。
        false
    }
}

class CaptureRebindWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!context.backgroundAllowed) return Result.success()
        val config = context.captureDependencies().settings().currentConfig()
        if (!config.shouldKeepAlive) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        } else {
            if (!BillNotificationListenerService.connected.value) rebindIfGranted(context)
            context.catchUp()
        }
        return Result.success()
    }
}

internal object CaptureKeepAlive {
    suspend fun reconnect(context: Context, onEnable: Boolean = false) {
        if (!context.backgroundAllowed) return
        val config = context.captureDependencies().settings().currentConfig()
        // 开启监听时，保活分支由 sync 负责重绑。
        if (onEnable && config.shouldKeepAlive) return
        if (config.masterEnabled && config.notificationListenerEnabled) rebindIfGranted(context)
    }

    fun sync(context: Context, config: AutoCaptureConfig, fromBoot: Boolean = false) {
        if (!context.backgroundAllowed) return
        val work = WorkManager.getInstance(context)
        if (!config.shouldKeepAlive) {
            work.cancelUniqueWork(PERIODIC)
            work.cancelUniqueWork(DELAYED)
            return
        }
        work.enqueueUniquePeriodicWork(
            PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CaptureRebindWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
                .build()
        )
        if (!BillNotificationListenerService.connected.value) {
            val requested = rebindIfGranted(context)
            if (fromBoot && requested) scheduleDelayedRebind(context)
        }
    }

    suspend fun recover(context: Context) {
        if (!context.backgroundAllowed) return
        val config = context.captureDependencies().settings().currentConfig()
        if (config.shouldKeepAlive && rebindIfGranted(context)) scheduleDelayedRebind(context)
    }

    private fun scheduleDelayedRebind(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            DELAYED,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<CaptureRebindWorker>()
                .setInitialDelay(DELAY_SECONDS, TimeUnit.SECONDS).build()
        )
    }
}

class CaptureBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val actions = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        if (intent.action !in actions) return
        if (!context.backgroundAllowed) return
        processAsync {
            val config = context.captureDependencies().settings().currentConfig()
            if (config.shouldKeepAlive) CaptureKeepAlive.sync(context, config, fromBoot = true)
        }
    }
}
