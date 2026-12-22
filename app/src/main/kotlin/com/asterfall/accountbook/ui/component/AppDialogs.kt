package com.asterfall.accountbook.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.asterfall.accountbook.R
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

@Composable
internal fun AccountBookDialog(
    dismiss: () -> Unit,
    confirm: DialogAction,
    title: String? = null,
    cancelLabel: Int? = R.string.cancel,
    content: @Composable () -> Unit
) {
    val warm = LocalAccountBookColors.current
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = dismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = warm.card,
            contentColor = colors.onSurfaceVariant,
            border = BorderStroke(1.dp, warm.divider)
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                title?.let { DialogTitle(it) }
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
                }
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val cell = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                    cancelLabel?.let {
                        val cancel = DialogAction(it, click = dismiss)
                        DialogButton(cell, cancel, warm.mutedSurface, colors.onSurface)
                    }
                    if (confirm.dangerous) {
                        DialogButton(cell, confirm, colors.error, dangerInk(colors.error))
                    } else {
                        DialogButton(cell, confirm, colors.primary, colors.onPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun DialogButton(modifier: Modifier, action: DialogAction, fill: Color, ink: Color) {
    Button(
        onClick = action.click,
        modifier = modifier,
        enabled = action.enabled,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = ink),
        contentPadding = PaddingValues(8.dp)
    ) { Text(stringResource(action.label), textAlign = TextAlign.Center) }
}

@Composable
internal fun DialogInfoCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = LocalAccountBookColors.current.mutedSurface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
internal fun AccountBookLoadingDialog(message: String) {
    val warm = LocalAccountBookColors.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = warm.card,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, warm.divider)
        ) {
            Row(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.primary
                )
                Text(message)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountBookBottomSheet(
    onDismissRequest: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LocalAccountBookColors.current.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            title?.let { DialogTitle(it, Modifier.padding(horizontal = 16.dp)) }
            content()
        }
    }
}
