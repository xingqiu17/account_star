package com.asterfall.accountbook.data.database

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.map
import com.asterfall.accountbook.data.backup.MAX_ARCHIVE_ID
import com.asterfall.accountbook.data.database.dao.ExpenseFilterQuery
import com.asterfall.accountbook.data.database.dao.LedgerRow
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.repository.UpdateTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.CategoryRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import com.asterfall.accountbook.domain.rule.NameRules
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class RoomTransactionRepository(
    private val manager: LedgerSessionManager,
    private val calendar: LedgerCalendar
) : TransactionRepository {
    override suspend fun getById(handle: LedgerHandle, id: Long) = withContext(Dispatchers.IO) {
        handle.session.result { database.requireRow(id) }
    }

    override suspend fun add(handle: LedgerHandle, entry: NewTransaction) = manager.change(handle) {
        val category = database.categories().find(entry.categoryId)?.model()
        if (!CategoryRules.canSelect(category, entry.type)) {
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
        database.transactions().insert(row).also {
            if (it > MAX_ARCHIVE_ID) throw Rejected(AppError.WRITE_FAILED)
            advance()
        }
    }

    override suspend fun update(handle: LedgerHandle, command: UpdateTransaction) =
        manager.change(handle) {
            val original = database.requireRow(command.id)
            if (original.updatedAt != command.expectedUpdatedAt) {
                throw Rejected(AppError.TRANSACTION_CONFLICT)
            }
            if (!command.unchanged(original)) {
                database.checkTarget(command, original)
                val count = database.transactions().update(
                    database.openHelper.writableDatabase,
                    command,
                    maxOf(calendar.nowMillis(), original.updatedAt + 1)
                )
                advance(count)
            }
            command.id
        }

    override suspend fun delete(handle: LedgerHandle, id: Long) = manager.change(handle) {
        val count = database.transactions().delete(id)
        if (count == 0) throw Rejected(AppError.TRANSACTION_NOT_FOUND)
        advance(count)
    }

    override fun names(handle: LedgerHandle, categoryId: Long) =
        handle.session.database.transactions().names(categoryId).map { names ->
            names.map(NameRules::suggestion)
        }

    override fun searchExpenses(handle: LedgerHandle, filter: ExpenseFilter) = Pager(
        PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)
    ) {
        handle.session.database.transactions().search(ExpenseFilterQuery(filter).rows())
    }.flow.map { page -> page.map { it.model() } }

    override fun pages(handle: LedgerHandle, range: MonthRange) = Pager(
        PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)
    ) {
        handle.session.database.transactions().pages(
            range.start.toString(),
            range.endExclusive.toString()
        )
    }.flow.map { page -> page.map { it.model() } }

    private companion object {
        const val PAGE_SIZE = 30
    }
}

private fun LedgerDatabase.requireRow(id: Long) = transactions().find(id)?.model()
    ?: throw Rejected(AppError.TRANSACTION_NOT_FOUND)

private fun LedgerDatabase.checkTarget(command: UpdateTransaction, original: Transaction) {
    val category = original.category
    if (command.categoryId == category.id && command.type == category.type) return
    val target = categories().find(command.categoryId)?.model()
    if (!CategoryRules.canSelect(target, command.type)) throw Rejected(AppError.INVALID_CATEGORY)
}

private fun LedgerRow.model() = Transaction(
    entry.id,
    category.model(),
    entry.name,
    Money(entry.amountFen),
    LocalDate.parse(entry.transactionDate),
    entry.createdAt,
    entry.updatedAt
)
