package com.asterfall.accountbook.feature.chart

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.change.AnalysisRequest
import com.asterfall.accountbook.domain.change.AnalyzeExpenses
import com.asterfall.accountbook.domain.change.Baseline
import com.asterfall.accountbook.domain.change.ChangeReport
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.Evidence
import com.asterfall.accountbook.domain.change.EvidenceFilter
import com.asterfall.accountbook.domain.change.SelectedExpense
import com.asterfall.accountbook.domain.change.emptyExpense
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 草稿只驻留在页面 ViewModel。逐笔切换只改一个 ID 和一侧合计。
internal class ChangeDraft(
    private val month: YearMonth,
    initial: Map<Long, SelectedExpense>,
    val focus: Long? = null
) {
    private val rows = mutableStateMapOf<Long, SelectedExpense>().also { it.putAll(initial) }
    val ids get() = rows.toMap().keys
    var current by mutableStateOf(summary(true))
        private set
    var previous by mutableStateOf(summary(false))
        private set

    private fun summary(now: Boolean): ExpenseSummary {
        val side = rows.values.filter { (YearMonth.from(it.date) == month) == now }
        return ExpenseSummary(side.size.toLong(), side.sumOf { it.fen })
    }

    fun toggle(row: Transaction) {
        val old = rows.remove(row.id)
        if (old == null) rows[row.id] = SelectedExpense(row.date, row.amount.fen)
        fun adjust(total: ExpenseSummary) = if (old == null) {
            ExpenseSummary(total.count + 1, total.totalFen + row.amount.fen)
        } else {
            ExpenseSummary(total.count - 1, total.totalFen - old.fen)
        }
        if (YearMonth.from(row.date) == month) {
            current = adjust(current)
        } else {
            previous = adjust(previous)
        }
    }

    fun clear() {
        rows.clear()
        current = emptyExpense
        previous = emptyExpense
    }
}

private class PendingSelection(val revision: Long, val ids: Set<Long>)

@HiltViewModel
internal class ChangeViewModel internal constructor(
    private val analyze: AnalyzeExpenses,
    private val worker: CoroutineDispatcher
) : ViewModel() {
    @Inject constructor(analyze: AnalyzeExpenses) : this(analyze, Dispatchers.Default)

    private var handle: LedgerHandle? = null
    private var job: Job? = null
    private var opening: Job? = null
    val motion = AnalysisMotion()
    private var active = false
    private var pending: PendingSelection? = null
    var window by mutableStateOf<ChangeWindow?>(null)
        private set
    var report by mutableStateOf<ChangeReport?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var draft by mutableStateOf<ChangeDraft?>(null)
        private set
    var detail by mutableStateOf<Evidence?>(null)
    var refreshed by mutableStateOf(false)
        private set
    val adjusted get() = report?.excluded?.isNotEmpty() == true
    val ready get() = !loading && !failed

    fun bind(session: LedgerHandle, month: YearMonth, date: LocalDate, mode: Baseline? = null) {
        // 系统时间向前校正时，日期流可能先于已夹紧的选月到达。
        if (month > YearMonth.from(date)) return
        val same = handle === session
        val baseline = mode ?: window?.mode?.takeIf { same } ?: Baseline.PREVIOUS
        val next = ChangeWindow.at(month, baseline, date)
        if (same && next == window) return
        val keep = same && next.spans == window?.spans && next.mode == window?.mode
        handle = session
        window = next
        if (!keep) {
            report = null
            draft = null
            detail = null
            pending = null
            refreshed = false
        }
        restart()
    }

    fun matches(session: LedgerHandle, month: YearMonth, date: LocalDate) =
        handle === session && !session.isReplaced && window?.month == month &&
            window?.today == date.takeIf { YearMonth.from(it) == month }

    fun visible(ready: Boolean) {
        if (active == ready) return
        active = ready
        opening?.cancel()
        if (ready) restart() else job?.cancel()
    }

    fun adjust(focus: Long? = null) {
        val result = report ?: return
        if (loading || failed) return
        val source = detail
        opening?.cancel()
        opening = viewModelScope.launch {
            val next = if (result.excluded.isEmpty()) {
                ChangeDraft(result.window.month, emptyMap(), focus)
            } else {
                withContext(worker) { ChangeDraft(result.window.month, result.excluded, focus) }
            }
            if (report === result && detail == source && ready) {
                draft = next
                refreshed = false
            }
        }
    }

    fun discard() {
        draft = null
        if (pending != null) {
            pending = null
            restart()
        }
    }

    fun applySelection(restore: Boolean = false) {
        val result = report ?: return
        val ids = draft?.ids
        if (!ready || (!restore && ids == null)) return
        val selected = if (restore) emptySet() else ids.orEmpty()
        pending = PendingSelection(result.snapshot.revision, selected)
        restart()
    }

    fun pages(filter: EvidenceFilter) = analyze.pages(requireNotNull(handle), filter)

    fun retry() = restart()

    private fun restart() {
        opening?.cancel()
        job?.cancel()
        failed = false
        if (!active || handle == null) return
        val session = requireNotNull(handle)
        val period = requireNotNull(window)
        loading = true
        job = viewModelScope.launch {
            try {
                analyze.revisions(session).collectLatest { revision ->
                    val last = report
                    if (last?.snapshot?.revision != revision || last.window != period ||
                        pending != null
                    ) {
                        motion.awaitIdle()
                        loading = true
                        refresh(session, period, revision)
                    }
                    loading = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                failed = true
                loading = false
            }
        }
    }

    private suspend fun refresh(session: LedgerHandle, period: ChangeWindow, revision: Long) {
        val last = report
        val applied = last?.excluded?.keys.orEmpty()
        val edit = draft
        val selection = pending?.takeIf { it.revision == revision }
        val request =
            AnalysisRequest(period, selection?.ids ?: applied, edit?.ids.orEmpty())
        val (result, renewed) = withContext(worker) {
            val fresh = analyze(session, request)
            val next = if (selection != null && fresh.snapshot.revision != revision) {
                analyze(session, request.copy(excluded = applied))
            } else {
                fresh
            }
            val renewed = edit?.let {
                val valid = next.snapshot.selected.filterKeys { id -> id in request.draft }
                ChangeDraft(period.month, valid, it.focus)
            }
            next to renewed
        }
        motion.awaitIdle()
        currentCoroutineContext().ensureActive()
        if (session !== handle || session.isReplaced || period != window) return
        val appliedNow = selection != null && result.snapshot.revision == revision
        if (draft === edit) {
            draft = if (appliedNow) null else renewed
            refreshed = edit != null && !appliedNow
        }
        if (appliedNow) detail = null
        pending = null
        report = result
    }
}
