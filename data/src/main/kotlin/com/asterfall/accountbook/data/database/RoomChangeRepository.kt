package com.asterfall.accountbook.data.database

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.map
import com.asterfall.accountbook.data.database.dao.ChangeQuery
import com.asterfall.accountbook.data.database.dao.NameRow
import com.asterfall.accountbook.data.database.dao.PeriodRow
import com.asterfall.accountbook.domain.change.AnalysisRequest
import com.asterfall.accountbook.domain.change.CategoryChange
import com.asterfall.accountbook.domain.change.ChangePolicy
import com.asterfall.accountbook.domain.change.ChangeRepository
import com.asterfall.accountbook.domain.change.ChangeSnapshot
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.EvidenceFilter
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.change.NameChange
import com.asterfall.accountbook.domain.change.SelectedExpense
import com.asterfall.accountbook.domain.change.emptyExpense
import com.asterfall.accountbook.domain.change.nameOrder
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.repository.LedgerHandle
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class RoomChangeRepository : ChangeRepository {
    override fun revisions(handle: LedgerHandle) =
        handle.session.database.metadata().revisions().distinctUntilChanged()

    override suspend fun read(handle: LedgerHandle, request: AnalysisRequest) =
        withContext(Dispatchers.IO) {
            val session = handle.session
            val metadata = session.database.metadata()
            // 读前读后核对递增版本，不用长事务占用写锁。并发修改则丢弃整批结果。
            var result: ChangeSnapshot
            do {
                currentCoroutineContext().ensureActive()
                session.guard.checkActive()
                result = session.database.snapshot(request, metadata.revision())
                session.guard.checkActive()
            } while (result.revision != metadata.revision())
            result
        }

    override fun pages(handle: LedgerHandle, filter: EvidenceFilter) = Pager(
        // Room 的总行数和跳页支持让返回深处明细时能直接恢复原位置。
        PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = true, jumpThreshold = PAGE_SIZE)
    ) {
        val query = ChangeQuery(filter.spans, filter.excluded).rows(filter)
        handle.session.database.transactions().search(query.query())
    }.flow.map { page -> page.map { it.model() } }.flowOn(Dispatchers.IO)

    private companion object {
        const val PAGE_SIZE = 30
    }
}

private suspend fun LedgerDatabase.snapshot(
    request: AnalysisRequest,
    revision: Long
): ChangeSnapshot {
    val window = request.window
    val dao = statistics()
    val ids = request.excluded + request.draft
    val selected = if (ids.isEmpty()) {
        emptyMap()
    } else {
        dao.selected(ChangeQuery(window.spans).selected(ids).query()).associate {
            it.id to SelectedExpense(LocalDate.parse(it.day), it.fen)
        }
    }
    val excluded = selected.keys.intersect(request.excluded)
    val query = ChangeQuery(window.spans, excluded)
    val periods = dao.periods(query.categories().query())
    val current = periods.filter { it.period == window.month.toString() }.sumOf { it.fen }
    val minimum = ChangePolicy().largeMinimum(current)
    val large = if (current < minimum) {
        emptyList()
    } else {
        val thisMonth = ChangeQuery(listOf(window.current), excluded)
        dao.large(thisMonth.large(minimum).query()).map { it.model() }
    }
    val names = dao.names(query.names().query())
    currentCoroutineContext().ensureActive()
    return ChangeSnapshot(revision, window.groups(periods, names), large, selected)
}

internal fun ChangeWindow.groups(
    periods: List<PeriodRow>,
    names: List<NameRow>
): List<CategoryChange> {
    val months = spans.map { it.month.toString() }
    fun comparison(sums: Map<String, ExpenseSummary>) =
        ExpenseComparison(months.map { sums[it] ?: emptyExpense })
    val byCategory = names.groupBy { it.categoryId }
    return periods.groupBy { it.category.id }.map { (id, rows) ->
        val ranking = byCategory[id].orEmpty().groupBy { it.normalized }.values.map { group ->
            val stats =
                comparison(group.associate { it.period to ExpenseSummary(it.entries, it.fen) })
            NameChange(group.first().original, stats)
        }.sortedWith(nameOrder)
        val stats = comparison(rows.associate { it.period to ExpenseSummary(it.entries, it.fen) })
        CategoryChange(rows.first().category.model(), stats, ranking)
    }
}
