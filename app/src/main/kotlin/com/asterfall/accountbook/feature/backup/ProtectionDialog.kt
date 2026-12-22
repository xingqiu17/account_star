package com.asterfall.accountbook.feature.backup

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asterfall.accountbook.R
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.DialogInfoCard

@Composable
internal fun ExportDialog(
    title: Int,
    cancel: () -> Unit,
    choose: () -> Unit,
    body: @Composable () -> Unit
) {
    AccountBookDialog(
        dismiss = cancel,
        title = stringResource(title),
        confirm = DialogAction(R.string.backup_choose, click = choose)
    ) {
        DialogInfoCard(body)
        Text(stringResource(R.string.backup_risk), color = MaterialTheme.colorScheme.error)
    }
}
