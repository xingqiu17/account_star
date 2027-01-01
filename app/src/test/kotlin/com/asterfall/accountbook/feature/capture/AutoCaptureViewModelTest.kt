package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.rule.BankCatalog
import kotlinx.coroutines.CompletableDeferred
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
    private val access = CapturePermissionRequest.NOTIFICATION_ACCESS
    private val receive = CapturePermissionRequest.RECEIVE_SMS
    private val readSms = CapturePermissionRequest.READ_SMS
    private val post = CapturePermissionRequest.POST_NOTIFICATIONS
    private val denied = CaptureStatus(false, false, false, false, false)

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        model = AutoCaptureViewModel(Settings()) { scheduled.add(it.shouldKeepAlive) }
    }

    @After
    fun teardown() = Dispatchers.resetMain()

    private fun enable(option: CaptureOption) {
        model.request(option, true)
        model.accept()
    }

    @Test
    fun permissionSurvivesUntilMatchingConsumption() {
        model.master(true)
        enable(CaptureOption.LISTENER)
        enable(CaptureOption.SMS)
        model.consumePermission(post)
        assertEquals(listOf(access, receive, readSms), model.pendingPermissions.value)
        model.consumePermission(access)
        model.toggle(CaptureOption.ALERT, true)
        model.requestAlertPermission()
        model.master(false)
        assertEquals(listOf(post), model.pendingPermissions.value)
        model.toggle(CaptureOption.ALERT, false)
        assertTrue(model.pendingPermissions.value.isEmpty())
    }

    @Test
    fun runtimePermissionsWaitForCallbackAcrossRecreation() {
        model.master(true)
        enable(CaptureOption.SMS)
        model.requestAlertPermission()
        assertFalse(model.beginPermissionLaunch(post))
        for (permission in listOf(receive, readSms, post)) {
            assertTrue(model.beginPermissionLaunch(permission))
            assertEquals(permission, model.activePermission.value)
            assertFalse(model.beginPermissionLaunch(permission))
            assertFalse(model.beginPermissionLaunch(post))
            model.finishActivePermission()
            assertEquals(null, model.activePermission.value)
        }
        assertTrue(model.pendingPermissions.value.isEmpty())
        assertEquals(null, model.activePermission.value)
    }

    @Test
    fun queuedPermissionsAreUniqueAndConsumedInOrder() {
        model.master(true)
        enable(CaptureOption.SMS)
        model.requestAlertPermission()
        model.requestAlertPermission()
        val queue = model.pendingPermissions
        assertEquals(listOf(receive, readSms, post), queue.value)
        model.consumePermission(queue.value.first())
        assertEquals(listOf(readSms, post), queue.value)
        model.consumePermission(queue.value.first())
        assertEquals(listOf(post), queue.value)
        model.consumePermission(queue.value.first())
        assertTrue(queue.value.isEmpty())
    }

    @Test
    fun disablingAnOptionRemovesOnlyItsOwnRequest() {
        model.master(true)
        enable(CaptureOption.LISTENER)
        enable(CaptureOption.SMS)
        model.toggle(CaptureOption.ALERT, true)
        model.requestAlertPermission()
        model.request(CaptureOption.SMS, false)
        val queue = model.pendingPermissions
        assertEquals(listOf(access, post), queue.value)
        model.toggle(CaptureOption.ALERT, false)
        assertEquals(listOf(access), queue.value)
    }

    @Test
    fun onlyMissingSmsPermissionsAreRequested() {
        for (sms in listOf(false, true)) {
            for (read in listOf(false, true)) {
                val status = denied.copy(sms = sms, readSms = read)
                model = AutoCaptureViewModel(Settings(), {}, { status }, {})
                model.refreshStatus(false)
                model.master(true)
                enable(CaptureOption.SMS)
                model.bank(bank, true)
                val expected =
                    listOfNotNull(receive.takeUnless { sms }, readSms.takeUnless { read })
                assertEquals(expected, model.pendingPermissions.value)
                assertEquals(sms, status.realtimeReady(config))
            }
        }
    }

    @Test
    fun checkingIsNeutralUntilStatusArrives() {
        assertEquals(R.string.capture_paused, model.status.value.summary(config))
        val enabled = config.copy(masterEnabled = true, notificationListenerEnabled = true)
        val status = model.status.value
        assertEquals(R.string.capture_checking_status, status.summary(enabled))
        assertEquals(null, status.listenerWarning(enabled))
        assertEquals(R.string.capture_no_access, denied.listenerWarning(enabled))
    }

    @Test
    fun refreshKeepsCachedStatusAndOnlyReconnectsOnRequest() {
        var next = CompletableDeferred<CaptureStatus>()
        val calls = mutableListOf<Boolean>()
        model = AutoCaptureViewModel(Settings(), {}, { next.await() }, { calls.add(it) })
        model.refreshStatus(reconnect = true)
        assertEquals(null, model.status.value)
        next.complete(denied)
        next = CompletableDeferred()
        model.refreshStatus(reconnect = false)
        assertEquals(denied, model.status.value)
        val granted = denied.copy(post = true)
        next.complete(granted)
        assertEquals(granted, model.status.value)
        assertEquals(listOf(false), calls)
        model.retryReconnect()
        assertEquals(listOf(false, true), calls)
    }

    @Test
    fun lateReadCannotOverwriteNewGrant() {
        val old = CompletableDeferred<CaptureStatus>()
        val granted = denied.copy(access = true)
        var reads = 0
        model =
            AutoCaptureViewModel(Settings(), {}, { if (reads++ == 0) old.await() else granted }, {})
        model.refreshStatus(reconnect = true)
        model.refreshStatus(reconnect = false)
        assertEquals(granted, model.status.value)
        old.complete(denied)
        assertEquals(granted, model.status.value)
    }

    @Test
    fun accessibilityConsentAndReadinessAreIndependentOfOtherSources() {
        val page = CaptureOption.ACCESSIBILITY
        val request = CapturePermissionRequest.ACCESSIBILITY
        val allowed = denied.copy(accessibilityAccess = true)
        val connected = allowed.copy(accessibilityConnected = true)
        enable(page)
        assertFalse(config.accessibilityEnabled)
        model.master(true)
        enable(page)
        assertEquals(listOf(request), model.pendingPermissions.value)
        assertFalse(allowed.billSyncReady(config))
        assertTrue(connected.billSyncReady(config))
        assertFalse(connected.realtimeReady(config))
        assertFalse(SHOW_BILL_SYNC)
        assertEquals(R.string.capture_not_ready, connected.summary(config))
        model.toggle(CaptureOption.ALIPAY_PAGE, true)
        assertTrue(config.alipayPageEnabled)
        assertTrue(connected.realtimeReady(config))
        assertFalse(config.wechatPageEnabled)
        model.toggle(CaptureOption.ALIPAY_PAGE, false)
        assertFalse(config.alipayAccessibilityEnabled)
        assertFalse(connected.realtimeReady(config))
        model.toggle(CaptureOption.WECHAT_PAGE, true)
        assertTrue(connected.realtimeReady(config))
        assertFalse(config.notificationListenerEnabled)
        enable(CaptureOption.LISTENER)
        model.toggle(CaptureOption.ALIPAY, true)
        assertTrue(connected.realtimeReady(config))
        assertTrue(denied.copy(access = true, connected = true).realtimeReady(config))
        model.master(false)
        assertTrue(config.accessibilityEnabled)
        assertFalse(connected.realtimeReady(config))
        assertFalse(connected.billSyncReady(config))
        assertFalse(request in model.pendingPermissions.value)
        model.master(true)
        assertTrue(connected.realtimeReady(config))
        model.request(page, false)
        assertFalse(connected.realtimeReady(config))
        assertFalse(connected.billSyncReady(config))
    }

    @Test
    fun privacyOptionsOfferDetails() {
        val expected = listOf(
            CaptureOption.MASTER,
            CaptureOption.LISTENER,
            CaptureOption.BANK_SMS_NOTIFICATION,
            CaptureOption.KEEP_ALIVE,
            CaptureOption.ACCESSIBILITY,
            CaptureOption.SMS,
            CaptureOption.ALERT
        )
        assertEquals(expected, CaptureOption.entries.filter { it.benefit != null })
        assertEquals(expected, CaptureOption.entries.filter { it.risk != null })
    }

    @Test
    fun riskSourcesRequireConfirmationAndCancelDoesNotPersist() {
        model.master(true)
        listOf(
            CaptureOption.LISTENER,
            CaptureOption.SMS,
            CaptureOption.ACCESSIBILITY
        ).forEach {
            val before = config
            model.request(it, true)
            assertEquals(it, model.pending.value)
            assertEquals(before, config)
            model.pending.value = null
            model.accept()
            assertEquals(before, config)
            enable(it)
            assertFalse(before == config)
            model.request(it, false)
            assertEquals(before, config)
        }
    }

    @Test
    fun disablingAnySwitchCancelsKeepAliveImmediately() {
        model.master(true)
        enable(CaptureOption.LISTENER)
        model.toggle(CaptureOption.KEEP_ALIVE, true)
        assertTrue(config.keepAliveEnabled)
        model.master(false)
        model.master(true)
        model.request(CaptureOption.LISTENER, false)
        enable(CaptureOption.LISTENER)
        model.toggle(CaptureOption.KEEP_ALIVE, false)
        assertFalse(config.keepAliveEnabled)
        assertEquals(listOf(false, false, true, false, true, false, true, false), scheduled)
    }

    @Test
    fun masterPreservesAllSourcesAndAlerts() {
        assertEquals(AutoCaptureConfig(), config)
        model.master(true)
        enable(CaptureOption.LISTENER)
        model.toggle(CaptureOption.WECHAT, true)
        model.toggle(CaptureOption.ALIPAY, true)
        model.toggle(CaptureOption.BANK_APP, true)
        enable(CaptureOption.SMS)
        model.toggle(CaptureOption.ALERT, true)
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
        enable(CaptureOption.SMS)
        listOf("12", "123456789012345678901", "1a3", " 123").forEach { model.sender(it, true) }
        model.bank("unknown", true)
        assertTrue(config.missingBanks)
        assertFalse(granted.realtimeReady(config))
        model.bank(bank, true)
        assertFalse(config.missingBanks)
        assertFalse(denied.realtimeReady(config))
        assertTrue(granted.realtimeReady(config))
        model.bank(bank, false)
        val number = "12345678901234567890"
        model.sender(number, true)
        assertTrue(granted.realtimeReady(config))
        model.sender(number, false)
        assertTrue(config.missingBanks)
    }

    @Test
    fun smsNotificationNeedsOnlyListenerAccessAndConnection() {
        model.master(true)
        enable(CaptureOption.LISTENER)
        val granted = denied.copy(access = true, connected = true)
        assertFalse(config.hasSmsSource)
        assertFalse(granted.realtimeReady(config))
        model.toggle(CaptureOption.BANK_SMS_NOTIFICATION, true)
        assertTrue(config.hasSmsSource)
        assertTrue(granted.realtimeReady(config))
        assertFalse(config.bankSmsEnabled)
        val waiting = granted.copy(connected = false, phase = RebindPhase.RECONNECTING)
        assertEquals(R.string.capture_reconnecting, waiting.summary(config))
        assertEquals(
            R.string.capture_not_ready,
            waiting.copy(phase = RebindPhase.FAILED).summary(config)
        )
        assertEquals(R.string.capture_ready, granted.summary(config))
        model.request(CaptureOption.LISTENER, false)
        assertFalse(granted.realtimeReady(config))
        model.toggle(CaptureOption.BANK_SMS_NOTIFICATION, false)
        assertFalse(config.hasSmsSource)
        enable(CaptureOption.SMS)
        assertTrue(config.hasSmsSource)
    }

    @Test
    fun defaultAndKnownSmsPackagesOnly() {
        assertTrue(isSmsPackage("test.sms", "test.sms"))
        assertTrue(isSmsPackage("com.android.mms", null))
        assertTrue(isSmsPackage("com.google.android.apps.messaging", "other"))
        assertFalse(isSmsPackage("com.android.mms.fake", null))
    }

    @Test
    fun messageTimeSeparatesEqualPaymentsAndRejectsHistoryWithoutFallback() {
        val last = PostedMessage("测试", 100_000)
        val messages = listOf(last.copy(time = 1), last, PostedMessage(" ", 100_001))
        fun read(time: Long) = messagesSince(messages.reversed(), time) { error("摘要") }
        assertEquals(listOf(last.copy(time = 1), last), read(1))
        assertEquals(listOf(last), read(100_000))
        assertTrue(read(100_001).isEmpty())
    }

    @Test
    fun standalonePaymentTitleKeepsEmptyBodyButSmsHistoryCannotFallBack() {
        val title = "支付成功12.00元"
        val payment = postedMessage(100_000, listOf(null, ""), null, title)
        assertEquals(PostedMessage("", 100_000), payment)
        val history = listOf(PostedMessage("历史", 1))
        assertTrue(messagesSince(history, 100_000) { payment }.isEmpty())
    }

    @Test
    fun bodyFallsBackInOrderSkippingEmptyLines() {
        fun read(big: String?, text: String?) =
            postedMessage(123, listOf(big, text), arrayOf("一", "二", " "))
        assertEquals("长", read("长", "短")?.body)
        assertEquals("短", read(" ", "短")?.body)
        assertEquals(PostedMessage("二", 123), read(null, null))
        assertEquals(null, postedMessage(123, listOf(null, ""), null))
    }

    @Test
    fun accessConnectionAndNotificationPermissionAreIndependent() {
        model.master(true)
        enable(CaptureOption.LISTENER)
        model.toggle(CaptureOption.WECHAT, true)
        val allowed = denied.copy(access = true)
        assertFalse(allowed.realtimeReady(config))
        assertTrue(allowed.copy(connected = true).realtimeReady(config))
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

    override suspend fun setAccessibilityEnabled(enabled: Boolean) {
        state.value = state.value.copy(accessibilityEnabled = enabled)
    }

    override suspend fun setAlipayAccessibilityEnabled(enabled: Boolean) {
        state.value = state.value.copy(alipayAccessibilityEnabled = enabled)
    }

    override suspend fun setWechatAccessibilityEnabled(enabled: Boolean) {
        state.value = state.value.copy(wechatAccessibilityEnabled = enabled)
    }

    override suspend fun setBankAppNotificationEnabled(enabled: Boolean) {
        state.value = state.value.copy(bankAppNotificationEnabled = enabled)
    }

    override suspend fun setBankSmsNotificationEnabled(enabled: Boolean) {
        state.value = state.value.copy(bankSmsNotificationEnabled = enabled)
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
