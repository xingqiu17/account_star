package com.asterfall.accountbook.data.backup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.CopyStatus
import com.asterfall.accountbook.domain.result.AppError
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

internal data class CopyRecord(
    val status: CopyStatus = CopyStatus(),
    val target: String = UUID.randomUUID().toString(),
    val latest: DocumentRef? = null,
    val previous: DocumentRef? = null,
    val retryAt: Long = 0
) {
    fun published(
        document: DocumentRef,
        version: BookVersion,
        time: Long,
        wanted: Long
    ): CopyRecord {
        val next = if (version.revision < wanted) CopyState.PENDING else CopyState.CURRENT
        val result = status.copy(
            state = next,
            ledgerId = version.id,
            syncedRevision = version.revision,
            lastSuccessAtMillis = time,
            latestFileName = document.name,
            previousFileName = latest?.name,
            lastError = null,
            retryCount = 0
        )
        return copy(status = result, latest = document, previous = latest, retryAt = 0)
    }
}

internal interface CopyRecords {
    suspend fun read(): CopyRecord
    suspend fun save(record: CopyRecord)
}

internal class PreferenceCopyRecords(scope: CoroutineScope, file: () -> File) : CopyRecords {
    private val store = PreferenceDataStoreFactory.create(scope = scope, produceFile = file)

    override suspend fun read(): CopyRecord {
        val data = store.data.first()
        val directory = data[stringPreferencesKey("tree")] ?: return CopyRecord()
        val latest = data.document("latest")
        val previous = data.document("previous")
        val status = CopyStatus(
            state = data[stringPreferencesKey("state")]?.let(CopyState::valueOf)
                ?: CopyState.PENDING,
            directoryUri = directory,
            directoryName = data[stringPreferencesKey("name")],
            ledgerId = data[stringPreferencesKey("ledger")],
            syncedRevision = data[longPreferencesKey("revision")],
            lastSuccessAtMillis = data[longPreferencesKey("success")],
            latestFileName = latest?.name,
            previousFileName = previous?.name,
            lastError = data[stringPreferencesKey("error")]?.let(AppError::valueOf),
            retryCount = data[intPreferencesKey("attempt")] ?: 0
        )
        return CopyRecord(
            status,
            target = data[stringPreferencesKey("target")] ?: UUID.randomUUID().toString(),
            latest = latest,
            previous = previous,
            retryAt = data[longPreferencesKey("due")] ?: 0
        )
    }

    override suspend fun save(record: CopyRecord) {
        store.edit { data ->
            data.clear()
            val status = record.status
            val directory = status.directoryUri ?: return@edit
            data[stringPreferencesKey("tree")] = directory
            data[stringPreferencesKey("state")] = status.state.name
            data[stringPreferencesKey("target")] = record.target
            data[longPreferencesKey("due")] = record.retryAt
            data[stringPreferencesKey("name")] = status.directoryName.orEmpty()
            status.ledgerId?.let { data[stringPreferencesKey("ledger")] = it }
            status.syncedRevision?.let { data[longPreferencesKey("revision")] = it }
            status.lastSuccessAtMillis?.let { data[longPreferencesKey("success")] = it }
            status.lastError?.let { data[stringPreferencesKey("error")] = it.name }
            data[intPreferencesKey("attempt")] = status.retryCount
            for ((prefix, doc) in listOf(
                "latest" to record.latest,
                "previous" to record.previous
            )) {
                if (doc != null) {
                    data[stringPreferencesKey("$prefix.uri")] = doc.uri
                    data[stringPreferencesKey("$prefix.name")] = doc.name
                    data[stringPreferencesKey("$prefix.hash")] = doc.hash
                }
            }
        }
    }
}

private fun Preferences.document(prefix: String): DocumentRef? {
    val uri = this[stringPreferencesKey("$prefix.uri")]
    val name = this[stringPreferencesKey("$prefix.name")]
    val hash = this[stringPreferencesKey("$prefix.hash")]
    return if (uri != null && name != null && hash != null) DocumentRef(uri, name, hash) else null
}
