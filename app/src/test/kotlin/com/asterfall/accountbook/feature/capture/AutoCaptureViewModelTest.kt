package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.rule.BankCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoCaptureViewModelTest {
    private lateinit var model: AutoCaptureViewModel
    private val scheduled = mutableListOf<Boolean>()
    private val config get() = model.config.value
    private val bank = BankCatalog.presets.first().code
    private val denied = CaptureStatus(false, false, false, false, false)

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        model = AutoCaptureViewModel(Settings()) { scheduled.add(it.shouldKeepAlive) }
    }

    @After
    fun teardown() = Dispatchers.resetMain()

    @Test
    fun disablingAnySwitchCancelsKeepAliveImmediately() {
        model.master(true)
        model.listener(true)
        model.keepAlive(true)
        assertTrue(config.keepAliveEnabled)
        model.master(false)
        model.master(true)
        model.listener(false)
        model.listener(true)
        model.keepAlive(false)
        assertFalse(config.keepAliveEnabled)
        assertEquals(listOf(false, false, true, false, true, false, true, false), scheduled)
    }

    @Test
    fun masterPreservesAllSourcesAndAlerts() {
        assertEquals(AutoCaptureConfig(), config)
        model.master(true)
        model.listener(true)
        model.wechat(true)
        model.alipay(true)
        model.bankApp(true)
        model.sms(true)
        model.alert(true)
        model.bank(bank, true)
        model.sender("123", true)
        val all =
            AutoCaptureConfig(true, true, true, true, true, true, setOf(bank), setOf("123"), true)
        assertEquals(all, config)
        model.master(false)
        assertEquals(all.copy(masterEnabled = false), config)
        model.master(true)
        assertEquals(all, config)
    }

    @Test
    fun smsRequiresPermissionAndSelectedSource() {
        val granted = denied.copy(sms = true)
        model.master(true)
        model.sms(true)
        listOf("12", "123456789012345678901", "1a3", " 123").forEach { model.sender(it, true) }
        model.bank("unknown", true)
        assertTrue(config.missingBanks)
        assertFalse(granted.ready(config))
        model.bank(bank, true)
        assertFalse(config.missingBanks)
        assertFalse(denied.ready(config))
        assertTrue(granted.ready(config))
        model.bank(bank, false)
        val number = "12345678901234567890"
        model.sender(number, true)
        assertTrue(granted.ready(config))
        model.sender(number, false)
        assertTrue(config.missingBanks)
    }

    @Test
    fun accessConnectionAndNotificationPermissionAreIndependent() {
        model.master(true)
        model.listener(true)
        model.wechat(true)
        val allowed = denied.copy(access = true)
        assertFalse(allowed.ready(config))
        assertTrue(allowed.copy(connected = true).ready(config))
        assertFalse(denied.copy(post = true).alerts)
        assertFalse(denied.copy(notifications = true).alerts)
        assertTrue(denied.copy(post = true, notifications = true).alerts)
    }
}

private class Settings : AutoCaptureSettingsRepository {
    private val state = MutableStateFlow(AutoCaptureConfig())
    override fun observeConfig() = state
    override suspend fun currentConfig() = state.value
    override suspend fun setMasterEnabled(enabled: Boolean) {
        state.value = state.value.copy(masterEnabled = enabled)
    }

    override suspend fun setNotificationListenerEnabled(enabled: Boolean) {
        state.value = state.value.copy(notificationListenerEnabled = enabled)
    }

    override suspend fun setKeepAliveEnabled(enabled: Boolean) {
        state.value = state.value.copy(keepAliveEnabled = enabled)
    }

    override suspend fun setWechatNotificationEnabled(enabled: Boolean) {
        state.value = state.value.copy(wechatNotificationEnabled = enabled)
    }

    override suspend fun setAlipayNotificationEnabled(enabled: Boolean) {
        state.value = state.value.copy(alipayNotificationEnabled = enabled)
    }

    override suspend fun setBankAppNotificationEnabled(enabled: Boolean) {
        state.value = state.value.copy(bankAppNotificationEnabled = enabled)
    }

    override suspend fun setBankSmsEnabled(enabled: Boolean) {
        state.value = state.value.copy(bankSmsEnabled = enabled)
    }

    override suspend fun setCaptureAlertEnabled(enabled: Boolean) {
        state.value = state.value.copy(captureAlertEnabled = enabled)
    }

    override suspend fun setSelectedBankCodes(codes: Set<String>) {
        state.value = state.value.copy(selectedBankCodes = codes)
    }

    override suspend fun setCustomSmsSenders(senders: Set<String>) {
        state.value = state.value.copy(customSmsSenders = senders)
    }
}
