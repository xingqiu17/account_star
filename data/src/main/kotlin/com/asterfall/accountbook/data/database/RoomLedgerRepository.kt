package com.asterfall.accountbook.data.database

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.map
import com.asterfall.accountbook.data.database.dao.LedgerRow
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerAccess
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CategoryRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import com.asterfall.accountbook.domain.rule.NameRules
import java.time.LocalDate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

private class RoomHandle(val session: LedgerSession) : LedgerHandle {
    override val invalidation = session.guard.invalidation.filterNotNull().map { it.error() }
}

private val LedgerHandle.session get() = (this as RoomHandle).session

private class Rejected(val error: AppError) : RuntimeException()

// 所有仓储共享同一个会话入口。每次查询捕获原会话，重开后不能自动改读另一账本。
class RoomLedgerRepository(
    private val manager: LedgerSessionManager,
    private val calendar: LedgerCalendar
) : LedgerAccess,
    TransactionRepository,
    CategoryRepository,
    StatisticsRepository {
    override suspend fun open(): AppResult<LedgerHandle> = try {
        AppResult.Success(RoomHandle(manager.open()))
    } catch (fault: LedgerFault) {
        AppResult.Failure(fault.problem.error())
    }

    override suspend fun close() = manager.close()

    override suspend fun add(handle: LedgerHandle, entry: NewTransaction): AppResult<Long> = try {
        val session = handle.session
        val id = manager.write(session) {
            insert(session, entry)
        }
        AppResult.Success(id)
    } catch (rejected: Rejected) {
        AppResult.Failure(rejected.error)
    } catch (fault: LedgerFault) {
        AppResult.Failure(fault.problem.error())
    } catch (_: SQLiteConstraintException) {
        AppResult.Failure(AppError.WRITE_FAILED)
    } catch (failure: SQLiteException) {
        handle.session.guard.revoke(failure.problem())
        AppResult.Failure(failure.problem().error())
    }

    private fun insert(session: LedgerSession, entry: NewTransaction): Long {
        val db = session.database
        val category = db.categories().find(entry.categoryId)?.model()
        if (!CategoryRules.canSelect(
                category,
                entry.type
            )
        ) {
            throw Rejected(AppError.INVALID_CATEGORY)
        }
        val now = calendar.nowMillis()
        val row = TransactionEntity(
            id = 0,
            categoryId = entry.categoryId,
            name = entry.name,
            normalizedName = NameRules.normalize(entry.name),
            amountFen = entry.amount.fen,
            transactionDate = entry.date.toString(),
            createdAt = now,
            updatedAt = now
        )
        val id = db.transactions().insert(row)
        // 版本到顶必须抛出事务，不能提交没有对应版本变化的账目。
        if (db.metadata().advance(session.id) != 1) throw Rejected(AppError.REVISION_LIMIT)
        return id
    }

    override fun enabled(handle: LedgerHandle) =
        handle.session.database.categories().enabled().map { rows -> rows.map { it.model() } }

    override fun names(handle: LedgerHandle, categoryId: Long) =
        handle.session.database.transactions().names(categoryId).map { names ->
            names.map(NameRules::suggestion)
        }

    override fun pages(handle: LedgerHandle, range: MonthRange) = Pager(
        PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)
    ) {
        handle.session.database.transactions().pages(
            range.start.toString(),
            range.endExclusive.toString()
        )
    }.flow.map { page -> page.map { it.model() } }

    override fun monthly(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .monthly(range.start.toString(), range.endExclusive.toString())
            .map { LedgerTotals(it.income, it.expense) }

    override fun daily(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .daily(range.start.toString(), range.endExclusive.toString())
            .map { rows ->
                rows.associate { LocalDate.parse(it.day) to LedgerTotals(it.income, it.expense) }
            }

    private companion object {
        const val PAGE_SIZE = 30
    }
}

private fun CategoryEntity.model() = Category(id, type, name, iconKey, isPreset, isEnabled)

private fun LedgerRow.model() = Transaction(
    entry.id,
    category.model(),
    entry.name,
    Money(entry.amountFen),
    LocalDate.parse(entry.transactionDate),
    entry.createdAt,
    entry.updatedAt
)

private fun LedgerProblem.error(): AppError = when (this) {
    LedgerProblem.INCOMPLETE, LedgerProblem.INVALID_LOCATOR -> AppError.LEDGER_INCOMPLETE
    LedgerProblem.MISMATCH -> AppError.LEDGER_MISMATCH
    LedgerProblem.UNAVAILABLE -> AppError.LEDGER_UNAVAILABLE
    LedgerProblem.NO_SPACE -> AppError.NO_SPACE
    LedgerProblem.CORRUPT -> AppError.LEDGER_CORRUPT
    LedgerProblem.UNSUPPORTED_VERSION -> AppError.UNSUPPORTED_VERSION
    LedgerProblem.MIGRATION_FAILED -> AppError.MIGRATION_FAILED
    LedgerProblem.STALE_SESSION -> AppError.STALE_SESSION
}
