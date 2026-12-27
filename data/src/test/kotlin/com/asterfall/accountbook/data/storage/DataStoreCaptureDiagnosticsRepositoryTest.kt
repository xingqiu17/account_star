package com.asterfall.accountbook.data.storage

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.asterfall.accountbook.domain.model.CaptureDiagnosticEvent
import com.asterfall.accountbook.domain.model.CaptureDiagnostics
import com.asterfall.accountbook.domain.model.ReconnectOutcome
import com.asterfall.accountbook.domain.model.SelfTestOutcome
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreCaptureDiagnosticsRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val day = 86_400_000L
    private var now = 10 * day

    private suspend fun stored(
        history: String? = null,
        block: suspend DataStoreCaptureDiagnosticsRepository.() -> Unit
    ) {
        val job = Job()
        try {
            val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                File(temp.root, "capture_diagnostics.preferences_pb").toOkioPath()
            }
            val store = PreferenceDataStoreFactory.create(
                storage = storage,
                scope = CoroutineScope(job + Dispatchers.IO)
            )
            if (history != null) store.edit { it[stringPreferencesKey("disconnects")] = history }
            DataStoreCaptureDiagnosticsRepository(store) { now }.block()
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun persistedSummaryExpiresAndDoesNotRegressOnLateEvents() = runBlocking {
        stored {
            record(CaptureDiagnosticEvent.Connected, now, clearEpoch)
            record(CaptureDiagnosticEvent.Disconnected, now, clearEpoch)
            record(CaptureDiagnosticEvent.ValidSource, now, clearEpoch)
            record(ReconnectOutcome.CONNECTED, now, clearEpoch)
            record(SelfTestOutcome.PASSED, now, clearEpoch)
            record(SelfTestOutcome.TIMEOUT, now - 1, clearEpoch)
        }
        stored {
            val expected = CaptureDiagnostics(
                now,
                now,
                now,
                now,
                ReconnectOutcome.CONNECTED,
                now,
                SelfTestOutcome.PASSED,
                listOf(now)
            )
            assertEquals(expected, observe().first())
            now += 7 * day + 1
            assertEquals(CaptureDiagnostics(), observe().first())
        }
    }

    @Test
    fun windowIncludesBoundaryAndSameMillisecondDisconnects() = runBlocking {
        stored {
            for (time in listOf(now, now - day - 1, now - day, now)) {
                record(CaptureDiagnosticEvent.Disconnected, time, clearEpoch)
            }
            record(CaptureDiagnosticEvent.Connected, now, clearEpoch)
            val value = observe().first()
            assertEquals(listOf(now - day, now, now), value.disconnectTimestamps24h)
            assertEquals(now, value.lastDisconnectedAtMillis)
        }
    }

    @Test
    fun oversizedHistoryRetainsNewestWithinTwoMegabytes() = runBlocking {
        now = Long.MAX_VALUE
        stored("${now - 1},".repeat(100_000)) {
            record(CaptureDiagnosticEvent.Disconnected, now, clearEpoch)
            val history = observe().first().disconnectTimestamps24h
            assertEquals(now, history.last())
            assertTrue(history.size < 100_000)
        }
        val file = File(temp.root, "capture_diagnostics.preferences_pb")
        assertTrue(file.length() in 1L..2_000_000L)
    }

    @Test
    fun clearingRejectsPreviouslyLaunchedWriters() = runBlocking {
        stored {
            val before = clearEpoch
            record(SelfTestOutcome.PASSED, now, before)
            clear()
            record(CaptureDiagnosticEvent.Disconnected, now, before)
            assertEquals(CaptureDiagnostics(), observe().first())
            record(SelfTestOutcome.TIMEOUT, now, clearEpoch)
            assertEquals(SelfTestOutcome.TIMEOUT, observe().first().lastSelfTestResult)
        }
    }
}
