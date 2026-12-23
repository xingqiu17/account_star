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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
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
    val listener: (Boolean) -> Unit = { value ->
        update(syncKeepAlive = true) { setNotificationListenerEnabled(value) }
    }

    fun keepAlive(value: Boolean) = update(syncKeepAlive = true) { setKeepAliveEnabled(value) }
    fun wechat(value: Boolean) = update { setWechatNotificationEnabled(value) }
    fun alipay(value: Boolean) = update { setAlipayNotificationEnabled(value) }
    fun bankApp(value: Boolean) = update { setBankAppNotificationEnabled(value) }
    fun sms(value: Boolean) = update { setBankSmsEnabled(value) }
    fun alert(value: Boolean) = update { setCaptureAlertEnabled(value) }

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
