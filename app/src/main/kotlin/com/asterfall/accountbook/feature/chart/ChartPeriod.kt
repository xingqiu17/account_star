package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.ui.component.ThreeWaySwitch
import com.asterfall.accountbook.ui.component.rememberMotionDisabled
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

internal data class ChartPeriod(
    val handle: LedgerHandle,
    val month: YearMonth,
    val today: LocalDate
)

internal const val CHANGE_PAGE = 2

internal fun chartPageEmpty(page: Int, ringTotal: Long, trendTotal: Long): Boolean = when (page) {
    0 -> ringTotal == 0L
    1 -> trendTotal == 0L
    else -> false
}

internal fun analysisReady(settled: Int, moving: Boolean) = settled == CHANGE_PAGE && !moving

@Composable
internal fun ChartTabs(pager: PagerState) {
    val scope = rememberCoroutineScope()
    val motionDisabled = rememberMotionDisabled()
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        ThreeWaySwitch(
            listOf(R.string.category_share, R.string.daily_trend, R.string.expense_change),
            pager.targetPage
        ) { page ->
            scope.launch {
                if (motionDisabled) pager.scrollToPage(page) else pager.animateScrollToPage(page)
            }
        }
    }
}
