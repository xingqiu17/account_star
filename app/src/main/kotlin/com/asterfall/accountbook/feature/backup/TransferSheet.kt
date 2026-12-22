package com.asterfall.accountbook.feature.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

internal enum class TransferDirection { EXPORT, IMPORT }

internal enum class TransferFormat { BACKUP, TABLE }

@Composable
internal fun TransferSheet(
    direction: TransferDirection,
    dismiss: () -> Unit,
    choose: (TransferFormat) -> Unit
) {
    val importing = direction == TransferDirection.IMPORT
    val title = if (importing) R.string.data_import else R.string.data_export
    AccountBookBottomSheet(dismiss, stringResource(title)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TransferOption(
                R.string.backup_format,
                if (importing) R.string.backup_import_hint else R.string.backup_export_hint,
                warning = importing
            ) { choose(TransferFormat.BACKUP) }
            TransferOption(
                if (importing) R.string.spreadsheet_format else R.string.excel_format,
                if (importing) R.string.spreadsheet_import_hint else R.string.excel_export_hint
            ) { choose(TransferFormat.TABLE) }
        }
    }
}

@Composable
private fun TransferOption(title: Int, hint: Int, warning: Boolean = false, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = click,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        color = LocalAccountBookColors.current.mutedSurface,
        contentColor = colors.onSurface
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodyMedium,
                color = if (warning) colors.error else colors.onSurfaceVariant
            )
        }
    }
}
