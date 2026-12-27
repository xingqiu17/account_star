package com.asterfall.accountbook.feature.capture

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.SelfTestOutcome
import com.asterfall.accountbook.domain.repository.CaptureDiagnosticsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal const val TEST_TAG = "accountbook_listener_self_test"
internal const val EXTRA_SELF_TEST_TOKEN = "accountbook.self_test_token"
internal const val TEST_CHANNEL = "capture_self_test"
private const val TEST_ID = 0x54455354
private const val TIMEOUT = 6_000L
private const val AUTO_REMOVE = 8_000L

internal fun selfTestBlock(
    permission: Boolean,
    notifications: Boolean,
    channel: Boolean,
    connected: Boolean
) = when {
    !permission || !notifications -> SelfTestOutcome.BLOCKED_PERMISSION
    !channel -> SelfTestOutcome.BLOCKED_CHANNEL
    !connected -> SelfTestOutcome.NOT_CONNECTED
    else -> null
}

private fun Context.postTest(token: String): SelfTestOutcome? {
    val manager = requireNotNull(getSystemService(NotificationManager::class.java))
    val permission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val title = getString(R.string.capture_test)
    manager.createNotificationChannel(
        NotificationChannel(TEST_CHANNEL, title, NotificationManager.IMPORTANCE_LOW)
    )
    val importance = manager.getNotificationChannel(TEST_CHANNEL)?.importance
    val block = selfTestBlock(
        permission,
        manager.areNotificationsEnabled(),
        importance != null && importance != NotificationManager.IMPORTANCE_NONE,
        CaptureStatusChecker.read(this).listener
    )
    if (block != null) return block
    val notification = Notification.Builder(this, TEST_CHANNEL)
        .setSmallIcon(R.drawable.ic_book_star_mono)
        .setContentTitle(title)
        .setContentText(getString(R.string.capture_test_body))
        .setTimeoutAfter(AUTO_REMOVE)
        .addExtras(Bundle().apply { putString(EXTRA_SELF_TEST_TOKEN, token) })
        .build()
    manager.notify(TEST_TAG, TEST_ID, notification)
    return null
}

@Singleton
internal class CaptureSelfTestCoordinator(
    private val scope: CoroutineScope,
    private val connection: ListenerConnection<*>,
    private val diagnostics: CaptureDiagnosticsRepository,
    private val post: (String) -> SelfTestOutcome?,
    private val cancel: () -> Unit
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        diagnostics: CaptureDiagnosticsRepository
    ) : this(
        captureScope,
        BillNotificationListenerService.connection,
        diagnostics,
        context::postTest,
        { context.getSystemService(NotificationManager::class.java)?.cancel(TEST_TAG, TEST_ID) }
    )

    private class ActiveTest(val id: Long, val token: String, val generation: Long, val epoch: Long)

    private var sequence = 0L
    private var activeTest: ActiveTest? = null
    private val busy = MutableStateFlow(false)
    val running = busy.asStateFlow()

    @Synchronized
    fun start() {
        if (busy.value) return
        val test = ActiveTest(
            ++sequence,
            UUID.randomUUID().toString(),
            connection.generation,
            diagnostics.clearEpoch
        )
        activeTest = test
        busy.value = true
        scope.launch {
            val blocked = try {
                post(test.token)
            } catch (_: SecurityException) {
                SelfTestOutcome.BLOCKED_PERMISSION
            } catch (_: IllegalStateException) {
                SelfTestOutcome.FAILED
            }
            if (blocked == null) delay(TIMEOUT)
            settle(test.id, blocked ?: SelfTestOutcome.TIMEOUT)
        }
    }

    @Synchronized
    fun intercept(ownPackage: Boolean, tag: String?, token: () -> String?): Boolean {
        if (!ownPackage || tag != TEST_TAG) return false
        val test = activeTest
        if (test != null && test.generation == connection.generation && test.token == token()) {
            settle(test.id, SelfTestOutcome.PASSED)
        }
        return true
    }

    @Synchronized
    private fun settle(id: Long, result: SelfTestOutcome) {
        val test = activeTest?.takeIf { it.id == id } ?: return
        activeTest = null
        // 固定通知 ID：移除完成前不接受下一轮，旧超时不能取消新通知。
        scope.launch {
            if (result == SelfTestOutcome.PASSED || result == SelfTestOutcome.TIMEOUT) {
                runCatching { cancel() }
            }
            diagnostics.recordAsync(result, test.epoch, scope = scope)
            busy.value = false
        }
    }
}
