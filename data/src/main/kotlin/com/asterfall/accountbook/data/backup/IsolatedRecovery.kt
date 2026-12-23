package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.afterReplacement
import com.asterfall.accountbook.domain.repository.FaultRecovery
import com.asterfall.accountbook.domain.repository.RecoveryPreview
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class IsolatedRecovery(
    private val manager: LedgerSessionManager,
    private val files: BookFiles,
    private val coordinator: CopyCoordinator
) : FaultRecovery {
    private val pending = ConcurrentHashMap<String, Snapshot>()

    override suspend fun preview(uri: String) = withContext(Dispatchers.IO) {
        protectedResult {
            coordinator.paused {
                manager.faultExclusive { freeze(uri) }
            }
        }
    }

    private fun freeze(uri: String): RecoveryPreview {
        val file = files.temporary()
        val token = UUID.randomUUID().toString()
        try {
            val hash = files.documents.open(uri).use { it.freeze(file) }
            val info = readArchive(file, files.calendar.today())
            pending[token] = Snapshot(file, info, hash)
            return RecoveryPreview(token, info)
        } finally {
            if (token !in pending.keys) file.delete()
        }
    }

    override suspend fun discard(preview: RecoveryPreview) = withContext(Dispatchers.IO) {
        pending.remove(preview.token)?.file?.delete()
        Unit
    }

    override suspend fun recover(preview: RecoveryPreview) = withContext(Dispatchers.IO) {
        protectedResult {
            val fixed = requireNotNull(pending.remove(preview.token))
            try {
                coordinator.paused {
                    manager.faultExclusive { opener ->
                        require(fixed.info == preview.source && fixed.file.sha256() == fixed.hash)
                        val binary = files.temporary()
                        try {
                            val stage = ImportStage(binary, fixed.info)
                            stage.prepare(fixed.file, files.calendar.today())
                            opener.recover(stage)
                            manager.captureStore.afterReplacement()
                        } finally {
                            binary.delete()
                        }
                    }
                }
            } finally {
                fixed.file.delete()
            }
        }
    }
}
