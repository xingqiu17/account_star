package com.asterfall.accountbook.data.database

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.repository.LedgerAccess
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.LedgerSessionEvent
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take

internal class RoomHandle(val session: LedgerSession) : LedgerHandle {
    override val isReplaced get() = session.replacement.value != null
    override val events = combine(session.replacement, session.guard.invalidation) { next, fault ->
        val replacement = session.replacement.value ?: next
        replacement?.let { LedgerSessionEvent.Replaced(it) }
            ?: fault?.let { LedgerSessionEvent.Fault(it.error()) }
    }.filterNotNull().take(1)
    override val invalidation = session.guard.invalidation.filterNotNull().map { it.error() }
}

internal val LedgerHandle.session get() = (this as RoomHandle).session

internal class Rejected(val error: AppError) : RuntimeException()

class RoomLedgerAccess(private val manager: LedgerSessionManager) : LedgerAccess {
    override suspend fun open(): AppResult<LedgerHandle> = try {
        AppResult.Success(RoomHandle(manager.open()))
    } catch (fault: LedgerFault) {
        AppResult.Failure(fault.problem.error())
    }

    override suspend fun close(handle: LedgerHandle) = manager.close(handle.session)
}

internal suspend fun <T> LedgerSession.result(block: suspend LedgerSession.() -> T) = try {
    guard.checkActive()
    AppResult.Success(block())
} catch (rejected: Rejected) {
    AppResult.Failure(rejected.error)
} catch (fault: LedgerFault) {
    AppResult.Failure(fault.problem.error())
} catch (_: SQLiteConstraintException) {
    AppResult.Failure(AppError.WRITE_FAILED)
} catch (failure: SQLiteException) {
    guard.revoke(failure.problem())
    AppResult.Failure(failure.problem().error())
}

internal suspend fun <T> LedgerSessionManager.change(
    handle: LedgerHandle,
    operation: LedgerSession.() -> T
) = handle.session.result { write(this) { operation() } }

// 命中数或版本不符必须抛出事务，不能留下部分变更。
internal fun LedgerSession.advance(affected: Int = 1) {
    if (affected != 1) throw Rejected(AppError.WRITE_FAILED)
    if (database.metadata().advance(id) != 1) throw Rejected(AppError.REVISION_LIMIT)
}

internal fun CategoryEntity.model() = Category(
    id, type, name, iconKey, isPreset, isEnabled, sortOrder,
    originalIconKey, iconDisplayMode, originalIconDisplayMode
)

internal fun LedgerProblem.error(): AppError = when (this) {
    LedgerProblem.INCOMPLETE, LedgerProblem.INVALID_LOCATOR -> AppError.LEDGER_INCOMPLETE
    LedgerProblem.MISMATCH -> AppError.LEDGER_MISMATCH
    LedgerProblem.UNAVAILABLE -> AppError.LEDGER_UNAVAILABLE
    LedgerProblem.NO_SPACE -> AppError.NO_SPACE
    LedgerProblem.CORRUPT -> AppError.LEDGER_CORRUPT
    LedgerProblem.UNSUPPORTED_VERSION -> AppError.UNSUPPORTED_VERSION
    LedgerProblem.MIGRATION_FAILED -> AppError.MIGRATION_FAILED
    LedgerProblem.STALE_SESSION -> AppError.STALE_SESSION
}
