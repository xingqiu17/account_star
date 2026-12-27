package com.asterfall.accountbook.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.asterfall.accountbook.domain.model.CaptureDiagnosticEvent
import com.asterfall.accountbook.domain.model.CaptureDiagnostics
import com.asterfall.accountbook.domain.model.ReconnectOutcome
import com.asterfall.accountbook.domain.model.SelfTestOutcome
import com.asterfall.accountbook.domain.repository.CaptureDiagnosticsRepository
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

private const val DAY = 86_400_000L
private const val WEEK = 7 * DAY

// 十进制 Long 加分隔符不超过 21 字节；预留固定键和枚举的编码空间。
private const val MAX_DISCONNECTS = (2_000_000 - 4096) / 21
private val connected = longPreferencesKey("connected")
private val disconnected = longPreferencesKey("disconnected")
private val source = longPreferencesKey("valid_source")
private val reconnect = longPreferencesKey("reconnect")
private val reconnectResult = stringPreferencesKey("reconnect_result")
private val test = longPreferencesKey("self_test")
private val testResult = stringPreferencesKey("self_test_result")
private val history = stringPreferencesKey("disconnects")

class DataStoreCaptureDiagnosticsRepository internal constructor(
    private val store: DataStore<Preferences>,
    private val now: () -> Long = System::currentTimeMillis
) : CaptureDiagnosticsRepository {
    constructor(context: Context) : this(
        PreferenceDataStoreFactory.create {
            File(context.noBackupFilesDir, "capture_diagnostics.preferences_pb")
        }
    )

    // 单例进程内的代次，所有变更都在 DataStore 串行事务内完成。
    @Volatile
    override var clearEpoch = 0L
        private set

    override fun observe() = store.data.map { it.snapshot(now()) }
        .onStart { store.edit { it.trim(now()) } }
        .catch {
            if (it !is IOException) throw it
            emit(CaptureDiagnostics())
        }.flowOn(Dispatchers.IO)

    override suspend fun clear() {
        store.edit {
            clearEpoch++
            it.clear()
        }
    }

    override suspend fun record(event: CaptureDiagnosticEvent, atMillis: Long, epoch: Long) {
        store.edit { p ->
            if (epoch != clearEpoch) return@edit
            val time = now()
            val lost = atMillis.takeIf { event == CaptureDiagnosticEvent.Disconnected }
            p.trim(time, lost)
            if (atMillis !in time - WEEK..time) return@edit
            val key = when (event) {
                CaptureDiagnosticEvent.Connected -> connected
                CaptureDiagnosticEvent.Disconnected -> disconnected
                CaptureDiagnosticEvent.ValidSource -> source
                is ReconnectOutcome -> reconnect
                is SelfTestOutcome -> test
            }
            if (atMillis < (p[key] ?: 0L)) return@edit
            p[key] = atMillis
            if (event is ReconnectOutcome) p[reconnectResult] = event.name
            if (event is SelfTestOutcome) p[testResult] = event.name
        }
    }
}

private fun Preferences.disconnects(now: Long, extra: Long? = null): List<Long> {
    val stored = this[history].orEmpty().splitToSequence(',').mapNotNull(String::toLongOrNull)
    return (stored + listOfNotNull(extra)).filter { it in now - DAY..now }
        .sorted().toList().takeLast(MAX_DISCONNECTS)
}

private fun MutablePreferences.trim(now: Long, extra: Long? = null) {
    for (key in listOf(connected, disconnected, source, reconnect, test)) {
        if (this[key]?.let { it !in now - WEEK..now } == true) remove(key)
    }
    if (this[reconnect] == null) remove(reconnectResult)
    if (this[test] == null) remove(testResult)
    val times = disconnects(now, extra)
    if (times.isEmpty()) remove(history) else this[history] = times.joinToString(",")
}

private fun Preferences.snapshot(now: Long) = CaptureDiagnostics(
    this[connected],
    this[disconnected],
    this[source],
    this[reconnect],
    ReconnectOutcome.entries.find { it.name == this[reconnectResult] },
    this[test],
    SelfTestOutcome.entries.find { it.name == this[testResult] },
    disconnects(now)
)
