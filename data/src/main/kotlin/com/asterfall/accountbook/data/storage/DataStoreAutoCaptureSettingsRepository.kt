package com.asterfall.accountbook.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.BankSmsSources
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val smsNotification = booleanPreferencesKey("bank_sms_notification")
private val banks = stringSetPreferencesKey("banks")
private val smsSenders = stringSetPreferencesKey("senders")

private class SmsSources(private val store: DataStore<Preferences>) : BankSmsSources {
    override suspend fun setBankSmsNotificationEnabled(enabled: Boolean) {
        store.edit { it[smsNotification] = enabled }
    }

    override suspend fun setSelectedBankCodes(codes: Set<String>) {
        store.edit { it[banks] = codes }
    }

    override suspend fun setCustomSmsSenders(senders: Set<String>) {
        store.edit { it[smsSenders] = senders }
    }
}

class DataStoreAutoCaptureSettingsRepository private constructor(
    private val store: DataStore<Preferences>
) : AutoCaptureSettingsRepository,
    BankSmsSources by SmsSources(store) {
    internal constructor(scope: CoroutineScope, file: () -> File) : this(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = file)
    )

    constructor(context: Context) : this(
        CoroutineScope(Dispatchers.IO + SupervisorJob()),
        { File(context.noBackupFilesDir, "auto_capture.preferences_pb") }
    )

    private val master = booleanPreferencesKey("master")
    private val listener = booleanPreferencesKey("listener")
    private val keepAlive = booleanPreferencesKey("keep_alive")
    private val wechat = booleanPreferencesKey("wechat")
    private val alipay = booleanPreferencesKey("alipay")
    private val bankApp = booleanPreferencesKey("bank_app")
    private val sms = booleanPreferencesKey("sms")
    private val alert = booleanPreferencesKey("alert")

    override fun observeConfig() = store.data.catch {
        if (it !is IOException) throw it
        emit(emptyPreferences())
    }.map {
        AutoCaptureConfig(
            masterEnabled = it[master] == true,
            notificationListenerEnabled = it[listener] == true,
            keepAliveEnabled = it[keepAlive] == true,
            wechatNotificationEnabled = it[wechat] == true,
            alipayNotificationEnabled = it[alipay] == true,
            bankAppNotificationEnabled = it[bankApp] == true,
            bankSmsEnabled = it[sms] == true,
            bankSmsNotificationEnabled = it[smsNotification] == true,
            selectedBankCodes = it[banks].orEmpty(),
            customSmsSenders = it[smsSenders].orEmpty(),
            captureAlertEnabled = it[alert] == true
        )
    }

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    override suspend fun setMasterEnabled(enabled: Boolean) = set(master, enabled)
    override suspend fun setNotificationListenerEnabled(enabled: Boolean) = set(listener, enabled)
    override suspend fun setKeepAliveEnabled(enabled: Boolean) = set(keepAlive, enabled)
    override suspend fun setWechatNotificationEnabled(enabled: Boolean) = set(wechat, enabled)
    override suspend fun setAlipayNotificationEnabled(enabled: Boolean) = set(alipay, enabled)
    override suspend fun setBankAppNotificationEnabled(enabled: Boolean) = set(bankApp, enabled)
    override suspend fun setBankSmsEnabled(enabled: Boolean) = set(sms, enabled)
    override suspend fun setCaptureAlertEnabled(enabled: Boolean) = set(alert, enabled)
}
