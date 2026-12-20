package com.asterfall.accountbook.feature.entry

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.AmountRules
import java.time.YearMonth

@Composable
internal fun SavedNotice(notice: YearMonth?, snackbar: SnackbarHostState, dismiss: () -> Unit) {
    if (notice == null) return
    val month = stringResource(R.string.month_label, notice.year, notice.monthValue)
    val message = stringResource(R.string.saved_month, month)
    LaunchedEffect(notice) {
        snackbar.showSnackbar(message)
        dismiss()
    }
}

@Composable
internal fun EntryLoading(error: AppError?, back: () -> Unit) {
    val message = when (error) {
        null -> R.string.loading
        AppError.TRANSACTION_NOT_FOUND -> R.string.entry_missing
        else -> R.string.read_error
    }
    Column(Modifier.safeDrawingPadding()) {
        TextButton(onClick = back) { Text(stringResource(R.string.back)) }
        Text(stringResource(message))
    }
}

@Composable
internal fun DeleteMenu(enabled: Boolean, remove: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }, enabled = enabled) {
        Icon(painterResource(R.drawable.ic_action_more), stringResource(R.string.more_actions))
    }
    DropdownMenu(expanded, { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.delete_entry)) },
            onClick = {
                expanded = false
                remove()
            }
        )
    }
}

@Composable
internal fun DiscardDialog(keep: () -> Unit, discard: () -> Unit) {
    AlertDialog(
        onDismissRequest = keep,
        title = { Text(stringResource(R.string.discard_title)) },
        text = { Text(stringResource(R.string.discard_message)) },
        confirmButton = { Button(onClick = keep) { Text(stringResource(R.string.keep)) } },
        dismissButton = {
            TextButton(onClick = discard) {
                Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error)
            }
        }
    )
}

@Composable
internal fun DeleteConfirmation(
    shown: Boolean,
    row: Transaction?,
    cancel: () -> Unit,
    confirm: () -> Unit
) {
    if (!shown || row == null) return
    val amount = AmountRules.detail(row.amount, row.category.type)
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(R.string.delete_title)) },
        text = { Text(stringResource(R.string.delete_message, row.name, amount)) },
        confirmButton = {
            TextButton(onClick = {
                cancel()
                confirm()
            }) {
                Text(stringResource(R.string.delete_entry), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) } }
    )
}
