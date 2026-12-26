package com.asterfall.accountbook.data.storage

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreAutoCaptureSettingsRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private suspend fun settings(block: suspend DataStoreAutoCaptureSettingsRepository.() -> Unit) {
        val job = Job()
        try {
            val repository =
                DataStoreAutoCaptureSettingsRepository(CoroutineScope(job + Dispatchers.IO)) {
                    File(temp.root, "auto_capture.preferences_pb")
                }
            repository.block()
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun defaultsOffAndSourcesPersistWhileDisabled() = runBlocking {
        val expected = AutoCaptureConfig(selectedBankCodes = setOf("CMB"))
        settings {
            assertEquals(AutoCaptureConfig(), currentConfig())
            setSelectedBankCodes(setOf("CMB"))
            assertEquals(expected, observeConfig().first())
        }
        settings { assertEquals(expected, currentConfig()) }
    }

    @Test
    fun legacyKeysAreIgnoredAfterReopeningExistingPreferences() = runBlocking {
        val job = Job()
        try {
            val scope = CoroutineScope(job + Dispatchers.IO)
            val store = PreferenceDataStoreFactory.create(scope = scope) {
                File(temp.root, "auto_capture.preferences_pb")
            }
            store.edit {
                it[booleanPreferencesKey("master")] = true
                it[booleanPreferencesKey("accessibility")] = true
                it[booleanPreferencesKey("wechat_accessibility")] = true
                it[booleanPreferencesKey("alipay_accessibility")] = true
            }
        } finally {
            job.cancelAndJoin()
        }
        settings { assertEquals(AutoCaptureConfig(masterEnabled = true), currentConfig()) }
    }

    @Test
    fun keepAliveDefaultsOffAndPersistsAfterReopen() = runBlocking {
        settings {
            assertEquals(false, currentConfig().keepAliveEnabled)
            setKeepAliveEnabled(true)
        }
        settings {
            assertEquals(AutoCaptureConfig(keepAliveEnabled = true), currentConfig())
        }
    }

    @Test
    fun smsNotificationPersistsIndependentlyOfDirectSms() = runBlocking {
        settings {
            assertEquals(false, currentConfig().hasSmsSource)
            setBankSmsNotificationEnabled(true)
        }
        settings {
            assertEquals(AutoCaptureConfig(bankSmsNotificationEnabled = true), currentConfig())
            assertEquals(true, currentConfig().hasSmsSource)
            assertEquals(true, AutoCaptureConfig(bankSmsEnabled = true).hasSmsSource)
        }
    }

    @Test
    fun masterDoesNotImplicitlyEnableAnyChannel() = runBlocking {
        settings {
            setMasterEnabled(true)
            assertEquals(AutoCaptureConfig(masterEnabled = true), currentConfig())
        }
    }

    @Test
    fun unreadablePreferencesFailClosed() = runBlocking {
        temp.newFile("auto_capture.preferences_pb").writeBytes(byteArrayOf(-1))
        settings { assertEquals(AutoCaptureConfig(), currentConfig()) }
    }
}
