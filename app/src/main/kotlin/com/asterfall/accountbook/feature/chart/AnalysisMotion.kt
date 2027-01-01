package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

// 只观察滚动的开始和结束，不订阅偏移量。明细覆盖总览时两者可短暂同时滑行。
internal class AnalysisMotion {
    val overview = MutableStateFlow(false)
    val evidence = MutableStateFlow(false)

    suspend fun awaitIdle() {
        if (overview.value || evidence.value) {
            combine(overview, evidence) { list, dialog -> !list && !dialog }.first { it }
        }
    }
}

@Composable
internal fun TrackAnalysisScroll(list: LazyListState, moving: MutableStateFlow<Boolean>) {
    LaunchedEffect(list, moving) {
        try {
            snapshotFlow { list.isScrollInProgress }.collect { moving.value = it }
        } finally {
            moving.value = false
        }
    }
}
