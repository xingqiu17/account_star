package com.asterfall.accountbook.feature.ledger

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.cachedIn
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerAccess
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.LedgerSessionEvent
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.usecase.ledger.DeleteTransactionUseCase
import com.asterfall.accountbook.domain.usecase.ledger.MonthlyLedger
import com.asterfall.accountbook.domain.usecase.ledger.ObserveMonthlyLedgerUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Failed : Load<Nothing>
    data class Data<T>(val value: T) : Load<T>
}

internal fun <T> Flow<T>.load(scope: CoroutineScope) = map<T, Load<T>> { Load.Data(it) }
    .catch { emit(Load.Failed) }
    .stateIn(scope, SharingStarted.Eagerly, Load.Loading)

// 每次切月都有独立作用域，A→B→A 时旧的 A 无法发布到新的列表或汇总。
internal class MonthFeed(val month: YearMonth, ledger: MonthlyLedger, scope: CoroutineScope) {
    val pages = ledger.pages.cachedIn(scope)
    val monthly = ledger.monthly.load(scope)
    val daily = ledger.daily.load(scope)
}

internal sealed interface Startup {
    data object Loading : Startup
    data class Ready(val handle: LedgerHandle, val sessionEpoch: Long) : Startup
    data class Fault(val error: AppError) : Startup
}

@HiltViewModel
internal class LedgerViewModel @Inject constructor(
    private val categories: CategoryRepository,
    private val access: LedgerAccess,
    private val observe: ObserveMonthlyLedgerUseCase,
    private val calendar: LedgerCalendar,
    private val delete: DeleteTransactionUseCase
) : ViewModel() {
    val startup = MutableStateFlow<Startup>(Startup.Loading)
    val today = MutableStateFlow(calendar.today())
    val feed = MutableStateFlow<MonthFeed?>(null)
    val notice = MutableStateFlow<YearMonth?>(null)
    private val cachedCategories = MutableStateFlow<List<Category>?>(null)
    val enabledCategories = cachedCategories.asStateFlow()
    private var categoryJob: Job? = null
    private var selected = YearMonth.from(today.value)
    private var sessionEpoch = 0L
    private var monthJob: Job? = null
    private var sessionJob: Job? = null
    private var deleting: Job? = null
    val deletion = MutableStateFlow<AppResult<Unit>?>(null)

    init {
        open()
    }

    suspend fun followDate() {
        while (true) {
            today.value = calendar.today()
            delay(calendar.untilTomorrowMillis().coerceAtLeast(1L))
        }
    }

    fun open() {
        sessionJob?.cancel()
        clearCategories()
        deletion.value = null
        startup.value = Startup.Loading
        sessionJob = viewModelScope.launch {
            when (val result = access.open()) {
                is AppResult.Failure -> startup.value = Startup.Fault(result.error)
                is AppResult.Success -> followSession(result.data)
            }
        }
    }

    private fun clearCategories() {
        categoryJob?.cancel()
        cachedCategories.value = null
    }

    private fun warmCategories(handle: LedgerHandle) {
        clearCategories()
        categoryJob = viewModelScope.launch {
            // 预热失败仅丢弃缓存，录入页仍独立订阅并处理读取错误。
            categories.enabled(handle)
                .catch { cachedCategories.value = null }
                .collect { cachedCategories.value = it }
        }
    }

    private suspend fun followSession(initial: LedgerHandle) {
        var handle = initial
        while (true) {
            warmCategories(handle)
            startup.value = Startup.Ready(handle, sessionEpoch)
            select(selected)
            when (val event = handle.events.firstOrNull()) {
                is LedgerSessionEvent.Replaced -> {
                    monthJob?.cancel()
                    feed.value = null
                    notice.value = null
                    deletion.value = null
                    selected = YearMonth.from(calendar.today())
                    sessionEpoch++
                    handle = event.newHandle
                }

                is LedgerSessionEvent.Fault -> {
                    fault(handle, event.error)
                    return
                }

                null -> return
            }
        }
    }

    fun fault(handle: LedgerHandle, error: AppError) {
        val ready = startup.value as? Startup.Ready ?: return
        if (handle !== ready.handle || handle.isReplaced) return
        clearCategories()
        monthJob?.cancel()
        feed.value = null
        startup.value = Startup.Loading
        viewModelScope.launch {
            access.close(handle)
            if (!handle.isReplaced) startup.value = Startup.Fault(error)
        }
    }

    fun select(month: YearMonth) {
        val handle = (startup.value as? Startup.Ready)?.handle ?: return
        if (!calendar.canBrowse(month)) return
        selected = month
        monthJob?.cancel()
        monthJob = viewModelScope.launch {
            coroutineScope {
                feed.value = MonthFeed(month, observe(handle, month), this)
                awaitCancellation()
            }
        }
    }

    fun remove(handle: LedgerHandle, id: Long) {
        val ready = startup.value as? Startup.Ready ?: return
        if (ready.handle !== handle || handle.isReplaced || deleting?.isActive == true) return
        deleting = viewModelScope.launch {
            val result = delete(handle, id)
            if (startup.value === ready && !handle.isReplaced) deletion.value = result
        }
    }

    fun saved(month: YearMonth) {
        notice.value = month.takeIf { it != selected }
    }
}
