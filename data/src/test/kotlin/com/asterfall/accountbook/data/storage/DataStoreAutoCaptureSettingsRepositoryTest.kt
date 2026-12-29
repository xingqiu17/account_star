package com.asterfall.accountbook.data.storage

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.asterfall.accountbook.data.database.MemoryLedger
import com.asterfall.accountbook.data.database.RoomAutoCaptureRepository
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.File
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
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
    fun strictReadsFailInsteadOfReportingDisabledSources() = runBlocking {
        temp.newFolder("auto_capture.preferences_pb")
        settings {
            assertEquals(AutoCaptureConfig(), currentConfig())
            val failure = runCatching { strictConfig() }.exceptionOrNull()
            assertEquals(true, failure is java.io.IOException)
        }
    }

    // Windows 的 File.renameTo 不能覆盖已有文件，连续更新使用支持原子替换的存储。
    private suspend fun persisted(
        block: suspend DataStoreAutoCaptureSettingsRepository.() -> Unit
    ) {
        val job = Job()
        try {
            val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                File(temp.root, "auto_capture.preferences_pb").toOkioPath()
            }
            val store = PreferenceDataStoreFactory.create(
                storage = storage,
                scope = CoroutineScope(job + Dispatchers.IO)
            )
            DataStoreAutoCaptureSettingsRepository(store).block()
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun interruptedDisableInvalidatesOldSmsAnchorAndAllNotificationWindows() = runBlocking {
        var cursor = CaptureCatchUpCursor("epoch")
        persisted {
            setBankSmsEnabled(true)
            setNotificationListenerEnabled(true)
            setWechatNotificationEnabled(true)
            setAlipayNotificationEnabled(true)
            setAccessibilityEnabled(true)
            setWechatAccessibilityEnabled(true)
            setBankAppNotificationEnabled(true)
            setBankSmsNotificationEnabled(true)
            setMasterEnabled(true)
            cursor = cursor.configured(strictConfig(), 1).copy(lastSmsId = 42)
            assertEquals(1L, cursor.smsToggleGen)
            setMasterEnabled(false)
            // 不同步 SQLite，直接关闭 DataStore 模拟进程退出。
        }
        persisted {
            assertEquals(2L, strictConfig().smsToggleGen)
            assertEquals(emptyMap<CaptureChannel, Long>(), strictConfig().sourceSince)
            val start = System.currentTimeMillis()
            setMasterEnabled(true)
            val next = cursor.configured(strictConfig(), Long.MAX_VALUE)
            assertEquals(3L, next.smsToggleGen)
            assertEquals(-1L, next.lastSmsId)
            assertEquals(strictConfig().sourceSince.keys, next.since.keys)
            assertEquals(6, next.since.size)
            assertEquals(true, next.since.values.all { it in start..System.currentTimeMillis() })
            setWechatNotificationEnabled(false)
            assertEquals(3L, strictConfig().smsToggleGen)
            assertEquals(null, strictConfig().sourceSince[CaptureChannel.WECHAT_NOTIFICATION])
        }
    }

    @Test
    fun legacyEnabledSourceIsInitializedOnlyOnce() = runBlocking {
        val job = Job()
        try {
            val store = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(job + Dispatchers.IO)
            ) {
                File(temp.root, "auto_capture.preferences_pb")
            }
            store.edit {
                it[booleanPreferencesKey("master")] = true
                it[booleanPreferencesKey("sms")] = true
            }
        } finally {
            job.cancelAndJoin()
        }
        var initial = AutoCaptureConfig()
        persisted {
            observeConfig().first()
            initial = strictConfig()
            assertEquals(1L, initial.smsToggleGen)
            assertEquals(true, initial.sourceSince.getValue(CaptureChannel.BANK_SMS) > 0)
        }
        settings { assertEquals(initial, strictConfig()) }
    }

    @Test
    fun observedSettingsAuthorizeRealBillSessionUntilNextSourceChange() = runBlocking {
        persisted {
            setMasterEnabled(true)
            setAccessibilityEnabled(true)
            val ledger = MemoryLedger()
            val repo =
                RoomAutoCaptureRepository(::strictConfig, LedgerCalendar(Clock.systemUTC())) {
                    ledger
                }
            val session = requireNotNull(repo.beginBillSync(BillSyncProvider.WECHAT))
            assertEquals(2L, session.expectedConfigRevision)
            assertEquals(true, observeConfig().first().authorized(session.expectedConfigRevision))
            setWechatAccessibilityEnabled(true)
            assertEquals(false, observeConfig().first().authorized(session.expectedConfigRevision))
            assertEquals(strictConfig().sourceRevision, observeConfig().first().sourceRevision)
        }
    }

    @Test
    fun revisionTracksSourceChangesEvenAcrossReopen() = runBlocking {
        settings {
            setBankSmsNotificationEnabled(true)
            setBankSmsNotificationEnabled(true)
        }
        settings { assertEquals(1L, strictConfig().sourceRevision) }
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
                it[booleanPreferencesKey("alipay_a11y_v2_enabled")] = true
            }
        } finally {
            job.cancelAndJoin()
        }
        settings {
            assertEquals(AutoCaptureConfig(masterEnabled = true), strictConfig())
        }
        persisted {
            setAccessibilityEnabled(true)
            assertEquals(false, strictConfig().wechatPageEnabled)
            assertEquals(false, strictConfig().alipayPageEnabled)
            val channel = CaptureChannel.ALIPAY_ACCESSIBILITY_V2
            val revision = strictConfig().sourceRevision
            val before = System.currentTimeMillis()
            setAlipayAccessibilityEnabled(true)
            assertEquals(true, strictConfig().sourceSince.getValue(channel) >= before)
            setAlipayAccessibilityEnabled(true)
            assertEquals(revision + 1, strictConfig().sourceRevision)
            setAccessibilityEnabled(false)
            assertEquals(true, strictConfig().sourceSince.isEmpty())
            setAccessibilityEnabled(true)
            assertEquals(setOf(channel), strictConfig().sourceSince.keys)
            setAlipayAccessibilityEnabled(false)
            assertEquals(true, strictConfig().sourceSince.isEmpty())
        }
    }

    @Test
    fun accessibilityHasItsOwnBoundaryAndSurvivesMasterPauseWithoutListener() = runBlocking {
        val channel = CaptureChannel.WECHAT_ACCESSIBILITY_PAGE
        persisted {
            setMasterEnabled(true)
            setWechatAccessibilityEnabled(true)
            assertEquals(true, strictConfig().sourceSince.isEmpty())
            assertEquals(2L, strictConfig().sourceRevision)
            setAccessibilityEnabled(true)
            val start = strictConfig()
            assertEquals(3L, start.sourceRevision)
            assertEquals(true, start.sourceSince.getValue(channel) > 0)
            assertEquals(setOf(channel), start.sourceSince.keys)
            setNotificationListenerEnabled(true)
            setNotificationListenerEnabled(false)
            assertEquals(start.sourceSince, strictConfig().sourceSince)
            setMasterEnabled(false)
            assertEquals(true, strictConfig().sourceSince.isEmpty())
        }
        persisted {
            assertEquals(true, currentConfig().wechatAccessibilityEnabled)
            setMasterEnabled(true)
            assertEquals(setOf(channel), strictConfig().sourceSince.keys)
            setAccessibilityEnabled(false)
            assertEquals(8L, strictConfig().sourceRevision)
            assertEquals(true, strictConfig().sourceSince.isEmpty())
            val before = System.currentTimeMillis()
            setAccessibilityEnabled(true)
            assertEquals(true, strictConfig().sourceSince.getValue(channel) >= before)
            setWechatAccessibilityEnabled(false)
            setWechatAccessibilityEnabled(false)
            assertEquals(10L, strictConfig().sourceRevision)
            assertEquals(true, strictConfig().sourceSince.isEmpty())
        }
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
            assertEquals(
                AutoCaptureConfig(bankSmsNotificationEnabled = true, sourceRevision = 1),
                currentConfig()
            )
            assertEquals(true, currentConfig().hasSmsSource)
            assertEquals(true, AutoCaptureConfig(bankSmsEnabled = true).hasSmsSource)
        }
    }

    @Test
    fun masterDoesNotImplicitlyEnableAnyChannel() = runBlocking {
        settings {
            setMasterEnabled(true)
            assertEquals(
                AutoCaptureConfig(masterEnabled = true, sourceRevision = 1),
                currentConfig()
            )
        }
    }

    @Test
    fun unreadablePreferencesFailClosed() = runBlocking {
        temp.newFile("auto_capture.preferences_pb").writeBytes(byteArrayOf(-1))
        settings { assertEquals(AutoCaptureConfig(), currentConfig()) }
    }
}
