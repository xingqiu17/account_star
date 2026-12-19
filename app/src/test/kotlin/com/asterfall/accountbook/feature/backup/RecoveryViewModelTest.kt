package com.asterfall.accountbook.feature.backup

import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.DiagnosticEvent
import com.asterfall.accountbook.domain.repository.DiagnosticModule
import com.asterfall.accountbook.domain.repository.Diagnostics
import com.asterfall.accountbook.domain.repository.FaultRecovery
import com.asterfall.accountbook.domain.repository.RecoveryPreview
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecoveryViewModelTest {
    @Test
    fun onlyExplicitConfirmationInstallsTheFixedPreviewOnce() {
        val dispatch = StandardTestDispatcher()
        Dispatchers.setMain(dispatch)
        val fake = RecoveryFixture()
        try {
            val model = RecoveryViewModel(fake, fake)
            model.preview("source")
            dispatch.scheduler.runCurrent()
            assertEquals(RecoveryState.Confirm(fake.fixed), model.state.value)
            model.dismiss()
            dispatch.scheduler.runCurrent()
            assertEquals(1, fake.discarded)
            assertEquals(0, fake.installs)
            model.preview("source")
            dispatch.scheduler.runCurrent()
            model.confirm()
            model.confirm()
            dispatch.scheduler.runCurrent()
            assertEquals(1, fake.installs)
            assertEquals(RecoveryState.Reopen, model.state.value)
        } finally {
            Dispatchers.resetMain()
        }
    }
}

private class RecoveryFixture :
    FaultRecovery,
    Diagnostics {
    val fixed = RecoveryPreview("token", BackupInfo(Instant.EPOCH, 0, BookCounts(1, 2, 3)))
    var discarded = 0
    var installs = 0
    override suspend fun preview(uri: String) = AppResult.Success(fixed)
    override suspend fun recover(preview: RecoveryPreview): AppResult<Unit> {
        assertEquals(fixed, preview)
        installs++
        return AppResult.Success(Unit)
    }

    override suspend fun discard(preview: RecoveryPreview) {
        discarded++
    }

    override fun report(module: DiagnosticModule, event: DiagnosticEvent, error: AppError) = Unit
    override suspend fun details() = ""
    override suspend fun export(uri: String) = AppResult.Success(Unit)
}
