package com.asterfall.accountbook.data.storage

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
    fun accessibilityPersistsAfterReopen() = runBlocking {
        settings { setAccessibilityEnabled(true) }
        settings { assertEquals(AutoCaptureConfig(accessibilityEnabled = true), currentConfig()) }
    }

    @Test
    fun wechatPagePersistsIndependently() = runBlocking {
        settings { setWechatAccessibilityEnabled(true) }
        settings {
            assertEquals(AutoCaptureConfig(wechatAccessibilityEnabled = true), currentConfig())
        }
    }

    @Test
    fun alipayPagePersistsIndependently() = runBlocking {
        settings { setAlipayAccessibilityEnabled(true) }
        settings {
            assertEquals(AutoCaptureConfig(alipayAccessibilityEnabled = true), currentConfig())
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
