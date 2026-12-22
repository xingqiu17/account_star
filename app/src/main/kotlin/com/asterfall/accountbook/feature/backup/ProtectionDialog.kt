package com.asterfall.accountbook.feature.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.asterfall.accountbook.R

@Composable
internal fun ProtectionDialog(dismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) { content() }
        }
    }
}

@Composable
internal fun ExportDialog(
    title: Int,
    cancel: () -> Unit,
    choose: () -> Unit,
    body: @Composable () -> Unit
) {
    ProtectionDialog(cancel) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
        body()
        Text(stringResource(R.string.backup_risk), color = MaterialTheme.colorScheme.error)
        Button(onClick = choose, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.backup_choose))
        }
        TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
    }
}
