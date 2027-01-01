package com.asterfall.accountbook.feature.ledger

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

internal class LedgerRowActions(
    val edit: (Long) -> Unit,
    val remove: (Long) -> Unit,
    val pager: LedgerMonthPager? = null
)

@Composable
internal fun DeletionNotice(model: LedgerViewModel) {
    val deletion by model.deletion.collectAsStateWithLifecycle()
    val context = LocalContext.current
    deletion?.let { result ->
        val message = when (result) {
            is AppResult.Success -> R.string.deleted

            is AppResult.Failure -> when (result.error) {
                AppError.NO_SPACE -> R.string.no_space
                AppError.TRANSACTION_NOT_FOUND -> R.string.entry_missing
                else -> R.string.delete_failed
            }
        }
        LaunchedEffect(result) {
            model.deletion.value = null
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}

private class RowPress {
    var coordinates: LayoutCoordinates? = null
    var touch: IntOffset? = null
    var openedAt = 0

    val observer = Modifier.onPlaced { coordinates = it }.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            touch = coordinates?.takeIf { it.isAttached }?.localToWindow(down.position)?.round()
            try {
                val slop = viewConfiguration.touchSlop
                do {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                        ?: break
                    val distance = (change.position - down.position).getDistance()
                } while (change.pressed && !change.isConsumed && distance <= slop)
            } finally {
                touch = null
            }
        }
    }
}

@Composable
internal fun InteractiveRow(
    id: Long,
    spoken: String,
    edit: (Long) -> Unit,
    anchor: DeleteAnchor?,
    content: @Composable () -> Unit
) {
    val press = remember(id, anchor) { RowPress() }
    var popup by remember(press) { mutableStateOf<PopupPositionProvider?>(null) }
    fun dismiss() {
        press.touch = null
        popup = null
    }
    val action = if (anchor == null) {
        Modifier.clickable { edit(id) }
    } else {
        press.observer.combinedClickable(
            onClick = { if (!anchor.rowBlocked) edit(id) },
            onLongClickLabel = stringResource(R.string.delete_entry),
            onLongClick = {
                if (!anchor.rowBlocked) {
                    press.openedAt = anchor.dismissToken
                    popup = anchor.provider(press.touch)
                }
                press.touch = null
            },
            hapticFeedbackEnabled = false
        )
    }
    val highlight = if (popup != null) {
        Modifier.background(
            LocalAccountBookColors.current.highlight
        )
    } else {
        Modifier
    }
    Box(
        Modifier.fillMaxWidth().then(highlight).then(action)
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        content()
        val position = popup
        if (position != null && anchor != null) {
            // 只有已打开浮窗的行订阅关闭通知，避免横滑起手重组所有明细。
            LaunchedEffect(anchor.dismissToken) {
                if (press.openedAt != anchor.dismissToken) dismiss()
            }
            Popup(position, ::dismiss, PopupProperties(focusable = true)) {
                Surface(shape = RoundedCornerShape(16.dp), shadowElevation = 5.dp) {
                    TextButton(onClick = {
                        dismiss()
                        anchor.remove(id)
                    }) {
                        Text(
                            stringResource(R.string.delete_entry),
                            Modifier.padding(horizontal = 12.dp),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
