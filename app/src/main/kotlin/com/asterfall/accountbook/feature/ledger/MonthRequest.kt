package com.asterfall.accountbook.feature.ledger

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.feature.chart.ChangeViewModel
import com.asterfall.accountbook.feature.chart.ResetAnalysisDialog
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun rememberMonthRequest(
    changes: ChangeViewModel,
    handle: LedgerHandle,
    month: YearMonth,
    today: LocalDate,
    jump: (YearMonth) -> Unit
): (YearMonth) -> Unit {
    LaunchedEffect(handle, month, today) { changes.bind(handle, month, today) }
    var pending by remember(month, handle) { mutableStateOf<YearMonth?>(null) }
    pending?.let { requested ->
        ResetAnalysisDialog({ pending = null }) {
            pending = null
            jump(requested)
        }
    }
    return { requested ->
        if (changes.adjusted && requested != month) pending = requested else jump(requested)
    }
}

@Composable
internal fun SavedMonthNotice(
    model: LedgerViewModel,
    snackbar: SnackbarHostState,
    show: (YearMonth) -> Unit
) {
    val notice by model.notice.collectAsStateWithLifecycle()
    val currentShow by rememberUpdatedState(show)
    notice?.let { month ->
        val label = stringResource(R.string.month_label, month.year, month.monthValue)
        val message = stringResource(R.string.saved_month, label)
        val action = stringResource(R.string.view_month)
        LaunchedEffect(month) {
            if (snackbar.showSnackbar(message, action) == SnackbarResult.ActionPerformed) {
                currentShow(month)
            }
            model.notice.value = null
        }
    }
}
