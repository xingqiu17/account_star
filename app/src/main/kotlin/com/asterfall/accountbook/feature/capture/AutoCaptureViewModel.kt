package com.asterfall.accountbook.feature.capture

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureDiagnostics
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.CaptureDiagnosticsRepository
import com.asterfall.accountbook.domain.rule.BankCatalog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class CapturePermissionRequest {
    NOTIFICATION_ACCESS,
    ACCESSIBILITY,
    RECEIVE_SMS,
    READ_SMS,
    POST_NOTIFICATIONS
}

internal class CapturePermissionQueue {
    private val pending = MutableStateFlow<List<CapturePermissionRequest>>(emptyList())
    private val active = MutableStateFlow<CapturePermissionRequest?>(null)
    val pendingPermissions = pending.asStateFlow()
    val activePermission = active.asStateFlow()

    @Synchronized
    fun enqueuePermission(option: CapturePermissionRequest) {
        pending.update { if (option in it) it else it + option }
    }

    @Synchronized
    fun consumePermission(option: CapturePermissionRequest) {
        pending.update { if (it.firstOrNull() == option) it.drop(1) else it - option }
    }

    @Synchronized
    fun beginPermissionLaunch(option: CapturePermissionRequest): Boolean =
        pending.value.firstOrNull() == option && active.compareAndSet(null, option)

    @Synchronized
    fun finishActivePermission() {
        val option = active.value ?: return
        // 先移除已完成的队首，再允许启动下一次系统授权。
        consumePermission(option)
        active.value = null
    }
}

private fun CapturePermissionQueue.smsPermissions(enabled: Boolean, status: CaptureStatus?) {
    val receive = CapturePermissionRequest.RECEIVE_SMS
    val read = CapturePermissionRequest.READ_SMS
    if (enabled && status?.sms != true) enqueuePermission(receive) else consumePermission(receive)
    if (enabled && status?.readSms != true) enqueuePermission(read) else consumePermission(read)
}

internal fun AutoCaptureViewModel.beginPermissionLaunch(option: CapturePermissionRequest): Boolean =
    permissions.beginPermissionLaunch(option)

internal fun AutoCaptureViewModel.finishActivePermission() = permissions.finishActivePermission()

internal fun AutoCaptureViewModel.consumePermission(option: CapturePermissionRequest) =
    permissions.consumePermission(option)

internal fun AutoCaptureViewModel.retryReconnect() = refreshStatus(reconnect = true, manual = true)

internal fun AutoCaptureViewModel.master(value: Boolean) = toggle(CaptureOption.MASTER, value)

internal fun AutoCaptureViewModel.requestAlertPermission() =
    permissions.enqueuePermission(CapturePermissionRequest.POST_NOTIFICATIONS)

@HiltViewModel
internal class AutoCaptureViewModel(
    private val settings: AutoCaptureSettingsRepository,
    private val sync: suspend (AutoCaptureConfig) -> Unit,
    private val readStatus: suspend () -> CaptureStatus,
    private val reconnectListener: suspend (Boolean) -> Unit,
    private val syncSources: suspend () -> Unit = {},
    dependencies: CaptureDependencies? = null
) : ViewModel() {
    constructor(settings: AutoCaptureSettingsRepository, sync: (AutoCaptureConfig) -> Unit) :
        this(settings, sync, { error("Status reader required") }, {})

    @Inject
    constructor(settings: AutoCaptureSettingsRepository, @ApplicationContext context: Context) :
        this(
            settings,
            { withContext(Dispatchers.IO) { context.captureDependencies().keepAlive().sync() } },
            { withContext(Dispatchers.IO) { CaptureStatusChecker.read(context) } },
            { manual ->
                withContext(Dispatchers.IO) {
                    context.captureDependencies().keepAlive().reconnect(manual)
                }
            },
            { withContext(Dispatchers.IO) { context.catchUp(anchorOnly = true) } },
            context.captureDependencies()
        )

    private var refreshToken = 0L
    private val latest = MutableStateFlow<CaptureStatus?>(null)
    val status = latest.asStateFlow()
    val billSync = dependencies?.billSync()
    val phase = dependencies?.keepAlive()?.phase ?: MutableStateFlow(RebindPhase.IDLE)
    val testing = dependencies?.selfTest()?.running ?: MutableStateFlow(false)
    private val records: CaptureDiagnosticsRepository? = dependencies?.diagnostics()
    val diagnostics = records?.observe() ?: flowOf(CaptureDiagnostics())
    val clearFailed = MutableStateFlow(false)

    val testListener: () -> Unit = { dependencies?.selfTest()?.start() }

    fun clearDiagnostics() {
        viewModelScope.launch {
            clearFailed.value = try {
                records?.clear()
                false
            } catch (_: IOException) {
                true
            }
        }
    }

    fun permissionResult(granted: Boolean) {
        if (granted && activePermission.value == CapturePermissionRequest.READ_SMS) {
            viewModelScope.launch { syncSources() }
        }
        finishActivePermission()
        refreshStatus(reconnect = false)
    }

    fun refreshStatus(reconnect: Boolean, manual: Boolean = false) {
        val token = ++refreshToken
        viewModelScope.launch {
            if (reconnect) reconnectListener(manual)
            val result = readStatus()
            if (token == refreshToken) {
                val justGranted = result.readSms && latest.value?.readSms != true
                latest.value = result
                if (justGranted) syncSources()
            }
        }
    }

    val config = settings.observeConfig().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AutoCaptureConfig()
    )
    val failed = MutableStateFlow(false)
    private val writes = Mutex()
    val pending = MutableStateFlow<CaptureOption?>(null)
    val permissions = CapturePermissionQueue()
    val pendingPermissions = permissions.pendingPermissions
    val activePermission = permissions.activePermission

    private fun update(
        syncKeepAlive: Boolean = false,
        change: suspend AutoCaptureSettingsRepository.() -> Unit
    ) {
        viewModelScope.launch {
            writes.withLock {
                failed.value = try {
                    settings.change()
                    if (syncKeepAlive) sync(settings.currentConfig())
                    syncSources()
                    false
                } catch (_: IOException) {
                    true
                }
            }
        }
    }

    fun request(option: CaptureOption, value: Boolean) {
        if (value) {
            pending.value = option
        } else {
            pending.value = null
            source(option, false)
        }
    }

    fun accept() {
        val option = pending.value ?: return
        pending.value = null
        source(option, true)
    }

    private fun source(option: CaptureOption, value: Boolean) =
        update(syncKeepAlive = option == CaptureOption.LISTENER) {
            if (value && !strictConfig().masterEnabled) return@update
            when (option) {
                CaptureOption.LISTENER -> setNotificationListenerEnabled(value)
                CaptureOption.ACCESSIBILITY -> setAccessibilityEnabled(value)
                CaptureOption.SMS -> setBankSmsEnabled(value)
                else -> error("Not a capture source")
            }
            if (option == CaptureOption.SMS) {
                permissions.smsPermissions(value, latest.value)
            } else {
                val request = if (option == CaptureOption.ACCESSIBILITY) {
                    CapturePermissionRequest.ACCESSIBILITY
                } else {
                    CapturePermissionRequest.NOTIFICATION_ACCESS
                }
                if (value) permissions.enqueuePermission(request) else consumePermission(request)
            }
        }

    fun toggle(option: CaptureOption, value: Boolean) = update(
        syncKeepAlive = option in setOf(CaptureOption.KEEP_ALIVE, CaptureOption.MASTER)
    ) {
        when (option) {
            CaptureOption.MASTER -> setMasterEnabled(value)
            CaptureOption.KEEP_ALIVE -> setKeepAliveEnabled(value)
            CaptureOption.WECHAT -> setWechatNotificationEnabled(value)
            CaptureOption.WECHAT_PAGE -> setWechatAccessibilityEnabled(value)
            CaptureOption.ALIPAY_PAGE -> setAlipayAccessibilityEnabled(value)
            CaptureOption.ALIPAY -> setAlipayNotificationEnabled(value)
            CaptureOption.BANK_APP -> setBankAppNotificationEnabled(value)
            CaptureOption.BANK_SMS_NOTIFICATION -> setBankSmsNotificationEnabled(value)
            CaptureOption.ALERT -> setCaptureAlertEnabled(value)
            else -> error("Not a capture option")
        }
        if (!value) {
            if (option == CaptureOption.MASTER) {
                permissions.smsPermissions(false, null)
                consumePermission(CapturePermissionRequest.ACCESSIBILITY)
            }
            if (option == CaptureOption.ALERT) {
                consumePermission(CapturePermissionRequest.POST_NOTIFICATIONS)
            }
        }
    }

    fun bank(code: String, checked: Boolean) {
        if (BankCatalog.presets.any { it.code == code }) {
            update {
                val codes = currentConfig().selectedBankCodes
                setSelectedBankCodes(if (checked) codes + code else codes - code)
            }
        }
    }

    fun sender(number: String, add: Boolean) {
        if (BankCatalog.isValidCustomSender(number)) {
            update {
                val senders = currentConfig().customSmsSenders
                setCustomSmsSenders(if (add) senders + number else senders - number)
            }
        }
    }
}
