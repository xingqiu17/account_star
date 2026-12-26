package com.asterfall.accountbook.feature.capture

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.rule.BankCatalog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class CapturePermissionQueue {
    private val pending = MutableStateFlow<List<CaptureOption>>(emptyList())
    private val active = MutableStateFlow<CaptureOption?>(null)
    val pendingPermissions = pending.asStateFlow()
    val activePermission = active.asStateFlow()

    @Synchronized
    fun enqueuePermission(option: CaptureOption) {
        pending.update { if (option in it) it else it + option }
    }

    @Synchronized
    fun consumePermission(option: CaptureOption) {
        pending.update { if (it.firstOrNull() == option) it.drop(1) else it - option }
    }

    @Synchronized
    fun beginPermissionLaunch(option: CaptureOption): Boolean =
        pending.value.firstOrNull() == option && active.compareAndSet(null, option)

    @Synchronized
    fun finishActivePermission() {
        val option = active.value ?: return
        // 先移除已完成的队首，再允许启动下一次系统授权。
        consumePermission(option)
        active.value = null
    }
}

internal fun AutoCaptureViewModel.beginPermissionLaunch(option: CaptureOption): Boolean =
    permissions.beginPermissionLaunch(option)

internal fun AutoCaptureViewModel.finishActivePermission() = permissions.finishActivePermission()

internal fun AutoCaptureViewModel.retryReconnect() = refreshStatus(reconnect = true)

internal fun AutoCaptureViewModel.master(value: Boolean) = toggle(CaptureOption.MASTER, value)

@HiltViewModel
internal class AutoCaptureViewModel(
    private val settings: AutoCaptureSettingsRepository,
    private val sync: (AutoCaptureConfig) -> Unit,
    private val readStatus: suspend () -> CaptureStatus,
    private val reconnectListener: suspend () -> Unit
) : ViewModel() {
    constructor(settings: AutoCaptureSettingsRepository, sync: (AutoCaptureConfig) -> Unit) :
        this(settings, sync, { error("Status reader required") }, {})

    @Inject
    constructor(settings: AutoCaptureSettingsRepository, @ApplicationContext context: Context) :
        this(
            settings,
            { CaptureKeepAlive.sync(context, it) },
            { withContext(Dispatchers.IO) { CaptureStatusChecker.read(context) } },
            { withContext(Dispatchers.IO) { CaptureKeepAlive.reconnect(context) } }
        )

    private var refreshToken = 0L
    private val latest = MutableStateFlow<CaptureStatus?>(null)
    private val attempts = MutableStateFlow(0)
    val status = latest.asStateFlow()
    val attempt = attempts.asStateFlow()

    fun refreshStatus(reconnect: Boolean) {
        val token = ++refreshToken
        if (reconnect) {
            attempts.value++
            viewModelScope.launch { reconnectListener() }
        }
        viewModelScope.launch {
            val result = readStatus()
            if (token == refreshToken) latest.value = result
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

    fun requestAlertPermission() {
        permissions.enqueuePermission(CaptureOption.ALERT)
    }

    fun consumePermission(option: CaptureOption) {
        permissions.consumePermission(option)
    }

    private fun update(
        syncKeepAlive: Boolean = false,
        change: suspend AutoCaptureSettingsRepository.() -> Unit
    ) {
        viewModelScope.launch {
            writes.withLock {
                failed.value = try {
                    settings.change()
                    if (syncKeepAlive) sync(settings.currentConfig())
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
            if (value && !currentConfig().masterEnabled) return@update
            when (option) {
                CaptureOption.LISTENER -> setNotificationListenerEnabled(value)
                CaptureOption.SMS -> setBankSmsEnabled(value)
                else -> error("Not a capture source")
            }
            if (value) permissions.enqueuePermission(option) else consumePermission(option)
        }

    fun toggle(option: CaptureOption, value: Boolean) = update(
        syncKeepAlive = option == CaptureOption.KEEP_ALIVE || option == CaptureOption.MASTER
    ) {
        when (option) {
            CaptureOption.MASTER -> setMasterEnabled(value)
            CaptureOption.KEEP_ALIVE -> setKeepAliveEnabled(value)
            CaptureOption.WECHAT -> setWechatNotificationEnabled(value)
            CaptureOption.ALIPAY -> setAlipayNotificationEnabled(value)
            CaptureOption.BANK_APP -> setBankAppNotificationEnabled(value)
            CaptureOption.BANK_SMS_NOTIFICATION -> setBankSmsNotificationEnabled(value)
            CaptureOption.ALERT -> setCaptureAlertEnabled(value)
            else -> error("Not a capture option")
        }
        if (option == CaptureOption.ALERT && !value) consumePermission(option)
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
