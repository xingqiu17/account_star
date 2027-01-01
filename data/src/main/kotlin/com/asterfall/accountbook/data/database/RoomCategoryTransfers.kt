package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryTransfers
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameTransfer
import com.asterfall.accountbook.domain.repository.acceptsTransferFrom
import com.asterfall.accountbook.domain.repository.removalError
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.LedgerCalendar

internal class RoomCategoryTransfers(
    private val manager: LedgerSessionManager,
    private val calendar: LedgerCalendar
) : CategoryTransfers {
    override fun nameGroups(handle: LedgerHandle, type: TransactionType) =
        handle.session.database.transfers().groups(type)

    override suspend fun transfer(handle: LedgerHandle, request: NameTransfer) =
        manager.change(handle) {
            val (source, target, key) = request
            database.requireSource(source)
            database.requireTarget(source, target)
            val dao = database.transfers()
            // 在同一写事务中按方向复查全部来源，避免确认后带入刚入账的同名记录。
            val groups = dao.matching(source.type, key).filter {
                request.allCategories || it.categoryId == source.id
            }
            if (groups != request.expected || groups.none { it.categoryId == source.id }) conflict()
            val now = calendar.nowMillis()
            for (group in groups) {
                if (group.categoryId == target) continue
                val moved = dao.moveName(group.categoryId, target, key, now)
                if (moved != group.count) conflict()
            }
            advance()
        }

    override suspend fun removeCategory(
        handle: LedgerHandle,
        source: Category,
        expectedCount: Int,
        targetId: Long?
    ) = manager.change(handle) {
        database.requireSource(source)
        val dao = database.transfers()
        val enabled = database.categories().enabledCount(source.type)
        source.removalError(enabled, dao.mapped(source.id))?.let { throw Rejected(it) }
        if (expectedCount > 0) {
            val target = database.requireTarget(source, targetId)
            val moved = dao.moveAll(source.id, target, calendar.nowMillis())
            if (moved != expectedCount) conflict()
        } else if (expectedCount != 0 || dao.hasEntries(source.id)) {
            conflict()
        }
        advance(dao.delete(source.id))
    }
}

private fun LedgerDatabase.requireSource(source: Category) {
    if (categories().find(source.id)?.model() != source) conflict()
}

private fun LedgerDatabase.requireTarget(source: Category, id: Long?): Long {
    if (id == null || categories().find(id)?.model()?.acceptsTransferFrom(source) != true) {
        throw Rejected(AppError.INVALID_CATEGORY)
    }
    return id
}

private fun conflict(): Nothing = throw Rejected(AppError.TRANSACTION_CONFLICT)
