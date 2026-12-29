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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

internal sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Failed : Load<Nothing>
    data class Data<T>(val value: T) : Load<T>
}

internal suspend fun LedgerViewModel.followDate() {
    refreshDate()
    refreshTick.collectLatest {
        delay(calendar.untilTomorrowMillis().coerceAtLeast(1L))
        refreshDate()
    }
}

internal fun <T> Flow<T>.load(scope: CoroutineScope) = map<T, Load<T>> { Load.Data(it) }
    .catch { emit(Load.Failed) }
    .stateIn(scope, SharingStarted.Eagerly, Load.Loading)

// 同一窗口内复用订阅，移出窗口或重试时整月取消，旧发射无法写入新实例。
internal class MonthFeed(val month: YearMonth, ledger: MonthlyLedger, parent: CoroutineScope) {
    private val scope = parent + Job(parent.coroutineContext[Job])
    val pages = ledger.pages.cachedIn(scope)
    val monthly = ledger.monthly.load(scope)
    val daily = ledger.daily.load(scope)

    fun cancel() = scope.cancel()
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
    val calendar: LedgerCalendar,
    private val delete: DeleteTransactionUseCase
) : ViewModel() {
    val startup = MutableStateFlow<Startup>(Startup.Loading)
    val today = MutableStateFlow(calendar.today())
    private val ticks = MutableStateFlow(0L)
    val refreshTick = ticks.asStateFlow()
    val feed = MutableStateFlow<MonthFeed?>(null)
    private val window = MonthWindow()
    val feeds = window.snapshot.asStateFlow()
    val notice = MutableStateFlow<YearMonth?>(null)
    private val cachedCategories = MutableStateFlow<List<Category>?>(null)
    val enabledCategories = cachedCategories.asStateFlow()
    private var categoryJob: Job? = null
    var selected = YearMonth.from(today.value)
        private set
    private var sessionEpoch = 0L
    private var sessionJob: Job? = null
    private var deleting: Job? = null
    val deletion = MutableStateFlow<AppResult<Unit>?>(null)

    init {
        open()
    }

    fun refreshDate() {
        val latest = calendar.today()
        val previous = YearMonth.from(today.value)
        val current = YearMonth.from(latest)
        today.value = latest
        if (current != previous) {
            when {
                selected == previous || selected > current -> {
                    selected = current
                    select(selected)
                }

                current == selected.plusMonths(1) -> select(selected)
            }
        }
        // 同一天内改时也要取消旧倒计时，按新的北京时间重新安排零点。
        ticks.value++
    }

    fun open() {
        sessionJob?.cancel()
        window.clear()
        warmCategories(null)
        deletion.value = null
        startup.value = Startup.Loading
        sessionJob = viewModelScope.launch {
            when (val result = access.open()) {
                is AppResult.Failure -> startup.value = Startup.Fault(result.error)
                is AppResult.Success -> followSession(result.data)
            }
        }
    }

    private fun warmCategories(handle: LedgerHandle?) {
        categoryJob?.cancel()
        cachedCategories.value = null
        if (handle == null) return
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
            refreshDate()
            selected = selected.coerceAtMost(YearMonth.from(today.value))
                .coerceAtLeast(FIRST_LEDGER_MONTH)
            startup.value = Startup.Ready(handle, sessionEpoch)
            select(selected)
            when (val event = handle.events.firstOrNull()) {
                is LedgerSessionEvent.Replaced -> {
                    window.clear()
                    notice.value = null
                    deletion.value = null
                    today.value = calendar.today()
                    selected = YearMonth.from(today.value)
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
        warmCategories(null)
        window.clear()
        startup.value = Startup.Loading
        viewModelScope.launch {
            access.close(handle)
            if (!handle.isReplaced) startup.value = Startup.Fault(error)
        }
    }

    fun select(month: YearMonth) = window.move(month, select = true)

    fun preload(month: YearMonth) = window.move(month, select = false)

    fun retry(month: YearMonth) = window.retry(month)

    private inner class MonthWindow {
        val snapshot = MutableStateFlow<Map<YearMonth, MonthFeed>>(emptyMap())

        fun move(month: YearMonth, select: Boolean) {
            val handle = (startup.value as? Startup.Ready)?.handle ?: return
            if (!calendar.canBrowse(month)) return
            if (select) selected = month
            val months = listOf(month.minusMonths(1), month, month.plusMonths(1))
                .filter(calendar::canBrowse)
            val old = snapshot.value
            old.forEach { (key, value) -> if (key !in months) value.cancel() }
            val next = buildMap {
                for (key in months) {
                    put(key, old[key] ?: MonthFeed(key, observe(handle, key), viewModelScope))
                }
            }
            publish(next, month)
        }

        fun retry(month: YearMonth) {
            val handle = (startup.value as? Startup.Ready)?.handle ?: return
            val old = snapshot.value
            old[month]?.cancel() ?: return
            val replacement = MonthFeed(month, observe(handle, month), viewModelScope)
            val next = buildMap {
                putAll(old)
                put(month, replacement)
            }
            publish(next, feed.value?.month ?: month)
        }

        fun clear() {
            snapshot.value.values.forEach(MonthFeed::cancel)
            publish(emptyMap(), selected)
        }

        // 主线程内同步发布同一份快照，不在两次赋值之间挂起。
        private fun publish(next: Map<YearMonth, MonthFeed>, month: YearMonth) {
            snapshot.value = next
            // 远月预热期间选中月可能已出窗，临时展示目标月，不改写 selected。
            feed.value = next[selected] ?: next[month]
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
