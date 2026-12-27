package com.asterfall.accountbook.feature.capture

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.asterfall.accountbook.data.backup.CopyWorkHost
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.CaptureDiagnosticsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val PERIODIC = "CaptureKeepAlivePeriodic"
private const val DELAYED = "CaptureKeepAliveDelayed"
private const val INTERVAL_MINUTES = 15L
private const val DELAY_SECONDS = 5L
private const val PROCESS = "process"
private const val GENERATION = "generation"
private val processId = UUID.randomUUID().toString()

internal val Context.backgroundAllowed
    get() = (applicationContext as? CopyWorkHost)?.backgroundCopies == true

internal enum class WorkAction { CANCEL, PERIODIC, DELAYED, NONE }

internal fun AutoCaptureConfig.workAction(sync: Boolean, delayed: Boolean) = when {
    !shouldKeepAlive -> WorkAction.CANCEL
    sync -> WorkAction.PERIODIC
    delayed -> WorkAction.DELAYED
    else -> WorkAction.NONE
}

class CaptureRebindWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!context.backgroundAllowed) return Result.success()
        val generation = if (inputData.getString(PROCESS) == processId) {
            inputData.getLong(GENERATION, -1L)
        } else {
            BillNotificationListenerService.connection.generation
        }
        context.captureDependencies().keepAlive().inspect(generation)
        return Result.success()
    }
}

@Singleton
internal class CaptureKeepAlive @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: AutoCaptureSettingsRepository,
    private val diagnostics: CaptureDiagnosticsRepository
) {
    private val connection = BillNotificationListenerService.connection
    private val service = ComponentName(context, BillNotificationListenerService::class.java)
    private val workLock = Mutex()
    private val controller = ListenerRebindController(
        captureScope,
        connection,
        ::gate,
        // 禁用 setComponentEnabledSetting 组件重启，等待 Android 17 ADB 隔离验证。
        { NotificationListenerService.requestRebind(service) },
        SystemClock::elapsedRealtime,
        { result, epoch -> diagnostics.recordAsync(result, epoch) }
    )
    val phase = controller.phase

    fun connected(generation: Long) {
        controller.connected(generation)
        captureScope.launch {
            workLock.withLock {
                if (connection.generation == generation) {
                    WorkManager.getInstance(context).cancelUniqueWork(DELAYED)
                }
            }
        }
    }

    suspend fun sync(fromBoot: Boolean = false) {
        if (!context.backgroundAllowed) return
        val generation = connection.generation
        val config = updateWork(sync = true)
        when {
            !config.masterEnabled || !config.notificationListenerEnabled -> controller.stop()
            fromBoot -> recover(generation)
            else -> reconnect(generation = generation)
        }
    }

    suspend fun reconnect(manual: Boolean = false, generation: Long = connection.generation) {
        if (!context.backgroundAllowed) return
        if (manual) updateWork(sync = true)
        val mode = if (manual) RebindMode.MANUAL else RebindMode.INITIAL
        val epoch = diagnostics.clearEpoch
        if (gate(mode) == RebindGate.ALLOWED) controller.start(mode, generation, epoch)
    }

    suspend fun recover(generation: Long, epoch: Long = diagnostics.clearEpoch) {
        if (gate(RebindMode.RECOVERY) == RebindGate.ALLOWED) {
            controller.start(RebindMode.RECOVERY, generation, epoch)
            updateWork(delayed = generation)
        }
    }

    suspend fun inspect(generation: Long) {
        val epoch = diagnostics.clearEpoch
        if (!updateWork().shouldKeepAlive || connection.generation != generation) return
        val task = if (gate(RebindMode.RECOVERY) == RebindGate.ALLOWED) {
            controller.start(RebindMode.RECOVERY, generation, epoch)
        } else {
            null
        }
        context.catchUp()
        task?.join()
    }

    private suspend fun gate(mode: RebindMode): RebindGate {
        val config = settings.currentConfig()
        val enabled = config.masterEnabled && config.notificationListenerEnabled
        val background = mode == RebindMode.RECOVERY
        if (!enabled || (background && !config.shouldKeepAlive)) return RebindGate.DISABLED
        val manager = context.getSystemService(NotificationManager::class.java)
        return if (manager?.isNotificationListenerAccessGranted(service) == true) {
            RebindGate.ALLOWED
        } else {
            RebindGate.NO_ACCESS
        }
    }

    private suspend fun updateWork(sync: Boolean = false, delayed: Long? = null) =
        workLock.withLock {
            val config = settings.currentConfig()
            val work = WorkManager.getInstance(context)
            when (config.workAction(sync, delayed != null && delayed == connection.generation)) {
                WorkAction.CANCEL -> {
                    work.cancelUniqueWork(PERIODIC)
                    work.cancelUniqueWork(DELAYED)
                }

                WorkAction.PERIODIC -> work.enqueueUniquePeriodicWork(
                    PERIODIC,
                    ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<CaptureRebindWorker>(
                        INTERVAL_MINUTES,
                        TimeUnit.MINUTES
                    )
                        .build()
                )

                WorkAction.DELAYED -> work.enqueueUniqueWork(
                    DELAYED,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<CaptureRebindWorker>()
                        .setInputData(workDataOf(PROCESS to processId, GENERATION to delayed))
                        .setInitialDelay(DELAY_SECONDS, TimeUnit.SECONDS).build()
                )

                WorkAction.NONE -> Unit
            }
            config
        }
}

class CaptureBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val actions = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        if (intent.action !in actions || !context.backgroundAllowed) return
        processAsync { context.captureDependencies().keepAlive().sync(fromBoot = true) }
    }
}
