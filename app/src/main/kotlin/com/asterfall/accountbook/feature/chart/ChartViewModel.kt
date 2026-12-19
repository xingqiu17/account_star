package com.asterfall.accountbook.feature.chart

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseRing
import com.asterfall.accountbook.domain.model.ExpenseTrend
import com.asterfall.accountbook.domain.model.Sector
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.usecase.ledger.ObserveChartsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal data class ChartState(
    val month: YearMonth,
    val ring: ExpenseRing,
    val trend: ExpenseTrend,
    val sector: Sector? = null,
    val date: LocalDate? = trend.defaultDate
) {
    val selectedDay get() = date?.let { trend.days.getOrNull(it.dayOfMonth - 1) }
}

@HiltViewModel
internal class ChartViewModel @Inject constructor(private val observe: ObserveChartsUseCase) :
    ViewModel() {
    val state = MutableStateFlow<ChartState?>(null)
    val failed = MutableStateFlow(false)
    private var job: Job? = null
    private var session: LedgerHandle? = null
    private val cutoff = MutableStateFlow(LocalDate.MIN)

    fun show(handle: LedgerHandle, month: YearMonth, today: LocalDate) {
        cutoff.value = today
        if (handle === session && state.value?.month == month && !failed.value) return
        job?.cancel()
        session = handle
        state.value = null
        failed.value = false
        val streams = observe(handle, month)
        job = viewModelScope.launch {
            combine(streams.shares, streams.trend, cutoff) { shares, days, date ->
                ChartState(month, ExpenseRing(shares), ExpenseTrend(month, date, days))
            }.catch { failed.value = true }.collect { fresh ->
                state.value = fresh.retain(state.value)
            }
        }
    }

    fun sector(item: Sector?) {
        val current = state.value ?: return
        state.value = current.copy(sector = item?.takeUnless { it == current.sector })
    }

    fun day(index: Int) {
        val current = state.value ?: return
        val selected = current.trend.days.getOrNull(index) ?: return
        state.value = current.copy(date = selected.date)
    }

    fun move(offset: Int) {
        val date = state.value?.date ?: return
        day(date.dayOfMonth - 1 + offset)
    }
}

private fun ChartState.retain(old: ChartState?): ChartState {
    if (old == null) return this
    val selected = old.sector?.let { previous ->
        ring.sectors.find { it.category?.id == previous.category?.id }
    }
    val day = old.selectedDay?.let { previous ->
        trend.days.find { it.date == previous.date && it.stillValid(previous) }
    }
    return copy(sector = selected, date = day?.date ?: trend.defaultDate)
}

private fun DailyExpense.stillValid(previous: DailyExpense) =
    amountFen > 0 || previous.amountFen == 0L
