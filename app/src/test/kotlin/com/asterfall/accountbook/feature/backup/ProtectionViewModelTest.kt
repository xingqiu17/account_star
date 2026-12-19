package com.asterfall.accountbook.feature.backup

import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BackupRepository
import com.asterfall.accountbook.domain.repository.CopyRepository
import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.CopyStatus
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppResult
import java.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProtectionViewModelTest {
    @Test
    fun retryOnlyRequestsCopyAndKeepsLastSuccess() {
        var retries = 0
        val copies = object : CopyRepository {
            override val status = MutableStateFlow(
                CopyStatus(CopyState.RETRY, syncedRevision = 42, lastSuccessAtMillis = 1234)
            )
            override suspend fun activate(handle: LedgerHandle) = Unit
            override suspend fun configure(directory: String?) = AppResult.Success(Unit)
            override fun retry() {
                retries++
            }
        }
        val backups = object : BackupRepository {
            override suspend fun inspect(handle: LedgerHandle) = error("unexpected")
            override suspend fun export(handle: LedgerHandle, uri: String) = error("unexpected")
            override suspend fun preview(handle: LedgerHandle, uri: String?) = error("unexpected")
            override suspend fun discard(preview: BackupPreview) = error("unexpected")
            override suspend fun replace(handle: LedgerHandle, preview: BackupPreview) =
                error("unexpected")
        }
        Dispatchers.setMain(StandardTestDispatcher())
        try {
            val model = ProtectionViewModel(backups, copies, Clock.systemUTC())
            assertTrue(model.status.value.failed)
            model.retry()
            assertEquals(1, retries)
            assertEquals(42L, model.status.value.syncedRevision)
            assertEquals(1234L, model.status.value.lastSuccessAtMillis)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
