package com.asterfall.accountbook.feature.capture

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.DialogAction

@Composable
internal fun BillStartDialog(sync: BillSyncCoordinator) {
    val progress by sync.progress.collectAsStateWithLifecycle()
    if (progress.stage != SyncStage.CHOOSE) return
    var month by rememberSaveable { mutableStateOf(false) }
    AccountBookDialog(
        dismiss = { sync.stop() },
        title = stringResource(R.string.bill_sync_choose),
        confirm = DialogAction(R.string.bill_sync_start, click = { sync.choose(month) })
    ) {
        Text(stringResource(R.string.bill_sync_risk))
        Column(Modifier.selectableGroup()) {
            listOf(false, true).forEach { value ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(month == value, role = Role.RadioButton) { month = value },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = month == value, onClick = null)
                    Column(Modifier.padding(8.dp)) {
                        val label =
                            if (value) R.string.bill_sync_month else R.string.bill_sync_today
                        Text(stringResource(label))
                        if (!value) {
                            Text(
                                stringResource(R.string.bill_sync_boundary),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BillSyncActions(sync: BillSyncCoordinator, ready: Boolean) {
    val progress by sync.progress.collectAsStateWithLifecycle()
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (progress.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(progress.message(LocalContext.current))
            Button(onClick = { sync.stop() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.bill_sync_stop))
            }
        } else {
            SyncButton(R.string.bill_sync_both, ready, primary = true) { sync.start(null, it) }
            SyncButton(R.string.bill_sync_wechat, ready) { sync.start(BillSyncProvider.WECHAT, it) }
            SyncButton(R.string.bill_sync_alipay, ready) { sync.start(BillSyncProvider.ALIPAY, it) }
            Text(
                stringResource(R.string.bill_sync_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (progress.stage != SyncStage.IDLE) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        progress.message(LocalContext.current),
                        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                            .padding(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncButton(
    label: Int,
    enabled: Boolean,
    primary: Boolean = false,
    start: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().clip(shape).combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onLongClickLabel = stringResource(R.string.bill_sync_deep),
            onLongClick = { start(true) },
            onClick = { start(false) }
        ),
        shape = shape,
        color = if (primary && enabled) colors.primary else colors.surfaceVariant,
        contentColor = when {
            !enabled -> colors.onSurface.copy(alpha = 0.55f)
            primary -> colors.onPrimary
            else -> colors.onSurfaceVariant
        }
    ) {
        Text(
            stringResource(label),
            Modifier.heightIn(min = 48.dp).padding(14.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge
        )
    }
}
