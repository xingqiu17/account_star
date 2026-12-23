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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@HiltViewModel
internal class AutoCaptureViewModel(
    private val settings: AutoCaptureSettingsRepository,
    private val sync: (AutoCaptureConfig) -> Unit
) : ViewModel() {
    @Inject
    constructor(settings: AutoCaptureSettingsRepository, @ApplicationContext context: Context) :
        this(settings, { CaptureKeepAlive.sync(context, it) })

    val config = settings.observeConfig().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        AutoCaptureConfig()
    )
    val failed = MutableStateFlow(false)
    private val writes = Mutex()
    val pending = MutableStateFlow<CaptureOption?>(null)
    private val grants = Channel<CaptureOption>(Channel.BUFFERED)
    val permissions = grants.receiveAsFlow()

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

    fun master(value: Boolean) = update(syncKeepAlive = true) { setMasterEnabled(value) }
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
                CaptureOption.PAGES -> setAccessibilityEnabled(value)
                CaptureOption.SMS -> setBankSmsEnabled(value)
                else -> error("Not a capture source")
            }
            if (value) grants.send(option)
        }

    fun toggle(option: CaptureOption, value: Boolean) = update(option == CaptureOption.KEEP_ALIVE) {
        when (option) {
            CaptureOption.KEEP_ALIVE -> setKeepAliveEnabled(value)
            CaptureOption.WECHAT -> setWechatNotificationEnabled(value)
            CaptureOption.ALIPAY -> setAlipayNotificationEnabled(value)
            CaptureOption.BANK_APP -> setBankAppNotificationEnabled(value)
            CaptureOption.WECHAT_PAGE -> setWechatAccessibilityEnabled(value)
            CaptureOption.ALIPAY_PAGE -> setAlipayAccessibilityEnabled(value)
            CaptureOption.ALERT -> setCaptureAlertEnabled(value)
            else -> error("Not a capture option")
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
