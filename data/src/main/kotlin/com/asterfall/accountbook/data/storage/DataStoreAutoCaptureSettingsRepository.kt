package com.asterfall.accountbook.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.BankSmsSources
import com.asterfall.accountbook.domain.repository.PaymentAppSources
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val sms = booleanPreferencesKey("sms")
private val revision = longPreferencesKey("source_revision")

private val master = booleanPreferencesKey("master")
private val listener = booleanPreferencesKey("listener")
private val wechat = booleanPreferencesKey("wechat")
private val alipay = booleanPreferencesKey("alipay")
private val accessibility = booleanPreferencesKey("accessibility_enabled")
private val wechatPage = booleanPreferencesKey("wechat_a11y_page_enabled")
private val alipayPage = booleanPreferencesKey("alipay_a11y_page_enabled")
private val bankApp = booleanPreferencesKey("bank_app")
private val smsNotification = booleanPreferencesKey("bank_sms_notification")

private class Source(val channel: CaptureChannel, val key: Preferences.Key<Boolean>) {
    val since = longPreferencesKey("${key.name}_since")
    val generation = longPreferencesKey("${key.name}_toggle_gen")

    fun active(p: Preferences) = p[master] == true && p[key] == true &&
        when (channel.transport) {
            CaptureSourceTransport.NOTIFICATION -> p[listener] == true
            CaptureSourceTransport.ACCESSIBILITY -> p[accessibility] == true
            CaptureSourceTransport.DIRECT_SMS -> true
            CaptureSourceTransport.BILL_SYNC -> false
        }

    fun legacy(p: Preferences) = active(p) && (p[since] ?: 0) == 0L && (p[generation] ?: 0) == 0L
}

private val direct = Source(CaptureChannel.BANK_SMS, sms)
private val sources = listOf(
    direct,
    Source(CaptureChannel.WECHAT_NOTIFICATION, wechat),
    Source(CaptureChannel.ALIPAY_NOTIFICATION, alipay),
    Source(CaptureChannel.WECHAT_ACCESSIBILITY_PAGE, wechatPage),
    Source(CaptureChannel.ALIPAY_ACCESSIBILITY_V2, alipayPage),
    Source(CaptureChannel.BANK_APP_NOTIFICATION, bankApp),
    Source(CaptureChannel.BANK_SMS_NOTIFICATION, smsNotification)
)

private fun MutablePreferences.boundaries(before: Set<Source>) {
    val now = System.currentTimeMillis()
    for (source in sources) {
        val active = source.active(this)
        if (active != (source in before) || source.legacy(this)) {
            this[source.since] = if (active) now else 0L
            this[source.generation] = (this[source.generation] ?: 0) + 1
        }
    }
}

private fun Preferences.enabled() = sources.filterTo(mutableSetOf()) { it.active(this) }

private suspend fun DataStore<Preferences>.setSource(
    key: Preferences.Key<Boolean>,
    value: Boolean
) {
    edit {
        if ((it[key] == true) != value) {
            val before = it.enabled()
            it[key] = value
            it.boundaries(before)
            it[revision] = (it[revision] ?: 0) + 1
        }
    }
}

private val banks = stringSetPreferencesKey("banks")
private val smsSenders = stringSetPreferencesKey("senders")

private class SmsSources(private val store: DataStore<Preferences>) : BankSmsSources {
    override suspend fun setBankSmsEnabled(enabled: Boolean) = store.setSource(sms, enabled)

    override suspend fun setBankSmsNotificationEnabled(enabled: Boolean) {
        store.setSource(smsNotification, enabled)
    }

    override suspend fun setSelectedBankCodes(codes: Set<String>) {
        store.edit { it[banks] = codes }
    }

    override suspend fun setCustomSmsSenders(senders: Set<String>) {
        store.edit { it[smsSenders] = senders }
    }
}

private class PaymentSources(private val store: DataStore<Preferences>) : PaymentAppSources {
    override suspend fun setWechatNotificationEnabled(enabled: Boolean) =
        store.setSource(wechat, enabled)

    override suspend fun setAlipayNotificationEnabled(enabled: Boolean) =
        store.setSource(alipay, enabled)

    override suspend fun setAccessibilityEnabled(enabled: Boolean) =
        store.setSource(accessibility, enabled)

    override suspend fun setWechatAccessibilityEnabled(enabled: Boolean) =
        store.setSource(wechatPage, enabled)

    override suspend fun setAlipayAccessibilityEnabled(enabled: Boolean) =
        store.setSource(alipayPage, enabled)
}

class DataStoreAutoCaptureSettingsRepository internal constructor(
    private val store: DataStore<Preferences>
) : AutoCaptureSettingsRepository,
    PaymentAppSources by PaymentSources(store),
    BankSmsSources by SmsSources(store) {
    internal constructor(scope: CoroutineScope, file: () -> File) : this(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = file)
    )

    constructor(context: Context) : this(
        CoroutineScope(Dispatchers.IO + SupervisorJob()),
        { File(context.noBackupFilesDir, "auto_capture.preferences_pb") }
    )

    private val keepAlive = booleanPreferencesKey("keep_alive")
    private val alert = booleanPreferencesKey("alert")

    private val initialized = store.data.map { p ->
        if (sources.any { it.legacy(p) }) store.edit { it.boundaries(it.enabled()) } else p
    }

    override fun observeConfig() = initialized.catch {
        if (it !is IOException) throw it
        emit(emptyPreferences())
    }.map(::config)

    override suspend fun strictConfig(): AutoCaptureConfig {
        val p = initialized.first()
        return config(p).copy(
            sourceSince = p.enabled().associate { it.channel to requireNotNull(p[it.since]) },
            smsToggleGen = p[direct.generation] ?: 0
        )
    }

    private fun config(it: Preferences) = AutoCaptureConfig(
        sourceRevision = it[revision] ?: 0L,
        masterEnabled = it[master] == true,
        notificationListenerEnabled = it[listener] == true,
        keepAliveEnabled = it[keepAlive] == true,
        wechatNotificationEnabled = it[wechat] == true,
        alipayNotificationEnabled = it[alipay] == true,
        accessibilityEnabled = it[accessibility] == true,
        wechatAccessibilityEnabled = it[wechatPage] == true,
        alipayAccessibilityEnabled = it[alipayPage] == true,
        bankAppNotificationEnabled = it[bankApp] == true,
        bankSmsEnabled = it[sms] == true,
        bankSmsNotificationEnabled = it[smsNotification] == true,
        selectedBankCodes = it[banks].orEmpty(),
        customSmsSenders = it[smsSenders].orEmpty(),
        captureAlertEnabled = it[alert] == true
    )

    override suspend fun setMasterEnabled(enabled: Boolean) = store.setSource(master, enabled)
    override suspend fun setNotificationListenerEnabled(enabled: Boolean) =
        store.setSource(listener, enabled)

    override suspend fun setBankAppNotificationEnabled(enabled: Boolean) =
        store.setSource(bankApp, enabled)

    override suspend fun setKeepAliveEnabled(enabled: Boolean) {
        store.edit { it[keepAlive] = enabled }
    }

    override suspend fun setCaptureAlertEnabled(enabled: Boolean) {
        store.edit { it[alert] = enabled }
    }
}
