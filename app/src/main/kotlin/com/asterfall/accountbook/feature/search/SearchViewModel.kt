package com.asterfall.accountbook.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.cachedIn
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import com.asterfall.accountbook.domain.usecase.ledger.ExpenseSearch
import com.asterfall.accountbook.domain.usecase.ledger.SearchExpensesUseCase
import com.asterfall.accountbook.feature.ledger.Load
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch

private const val DEBOUNCE_MS = 300L

internal class SearchFeed(search: ExpenseSearch, scope: CoroutineScope) {
    val pages = search.pages.cachedIn(scope)
    private val summaryAttempts = MutableStateFlow(0)
    private val dailyAttempts = MutableStateFlow(0)
    val summary = search.summary.retryable(summaryAttempts, scope)
    val daily = search.daily.retryable(dailyAttempts, scope)

    fun retrySummary() {
        summaryAttempts.value++
    }

    fun retryDaily() {
        dailyAttempts.value++
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> Flow<T>.retryable(attempts: Flow<Int>, scope: CoroutineScope) =
        attempts.flatMapLatest {
            this@retryable.map<T, Load<T>> { Load.Data(it) }
                .onStart { emit(Load.Loading) }
                .catch { emit(Load.Failed) }
        }.stateIn(scope, SharingStarted.Eagerly, Load.Loading)
}

@HiltViewModel
internal class SearchViewModel @Inject constructor(
    private val search: SearchExpensesUseCase,
    private val categories: CategoryRepository
) : ViewModel() {
    val filter = MutableStateFlow(ExpenseFilter())
    val error = MutableStateFlow<AppError?>(null)
    val feed = MutableStateFlow<SearchFeed?>(null)
    val options = MutableStateFlow<Load<List<Category>>>(Load.Loading)
    private var handle: LedgerHandle? = null
    private var debounce: Job? = null
    private var query: Job? = null
    private var categoryJob: Job? = null

    fun attach(session: LedgerHandle, initial: ExpenseFilter) {
        if (handle != null) return
        handle = session
        apply(initial)
    }

    fun loadOptions() {
        categoryJob?.cancel()
        options.value = Load.Loading
        categoryJob = viewModelScope.launch {
            categories.observeAllWithCount(requireNotNull(handle)).take(1)
                .catch { options.value = Load.Failed }
                .collect { rows ->
                    val expenses = rows.filter { (category, count) ->
                        category.type == TransactionType.EXPENSE &&
                            (!SystemCategories.isSystemHidden(category) || count > 0)
                    }.map { it.category }
                    options.value = Load.Data(expenses)
                }
        }
    }

    fun keyword(raw: String) {
        debounce?.cancel()
        val input = filter.value.copy(keyword = raw)
        filter.value = input
        val valid = NameRules.searchKeyword(raw)
        error.value = (valid as? AppResult.Failure)?.error
        if (valid is AppResult.Success) {
            debounce = viewModelScope.launch {
                delay(DEBOUNCE_MS)
                launchQuery(input)
            }
        } else {
            query?.cancel()
            feed.value = null
        }
    }

    fun dates(start: LocalDate?, end: LocalDate?) =
        apply(filter.value.copy(startDate = start, endDate = end))

    fun select(ids: Set<Long>) = apply(filter.value.copy(categoryIds = ids.toSet()))

    fun reset() = apply(ExpenseFilter())

    private fun apply(input: ExpenseFilter) {
        debounce?.cancel()
        filter.value = input
        launchQuery(input)
    }

    private fun launchQuery(input: ExpenseFilter) {
        query?.cancel()
        feed.value = null
        error.value = null
        val session = requireNotNull(handle)
        query = viewModelScope.launch {
            when (val result = search(session, input)) {
                is AppResult.Failure -> error.value = result.error

                is AppResult.Success -> coroutineScope {
                    // 每代查询持有独立分页缓存和两份汇总，旧代不能写入新结果。
                    feed.value = SearchFeed(result.data, this)
                    awaitCancellation()
                }
            }
        }
    }
}
