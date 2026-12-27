package com.asterfall.accountbook.feature.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.PillSwitch
import com.asterfall.accountbook.ui.icon.IconCrop
import com.asterfall.accountbook.ui.icon.IconNormalizer
import com.asterfall.accountbook.ui.theme.AccountBookTheme
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun IconCropDialog(
    source: Bitmap,
    dismiss: () -> Unit,
    save: (ByteArray, IconDisplayMode, IconDisplayMode) -> Unit
) {
    val scope = rememberCoroutineScope()
    val crop = remember(source) { mutableStateOf(IconCrop()) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var automatic by remember { mutableStateOf<IconDisplayMode?>(null) }
    var choice by remember { mutableStateOf<IconDisplayMode?>(null) }
    LaunchedEffect(source) {
        snapshotFlow { crop.value }.collectLatest {
            if (automatic != null) delay(120L)
            automatic = IconNormalizer.detect(source, it)
        }
    }
    val mode = choice ?: automatic ?: IconDisplayMode.ORIGINAL_COLOR
    AccountBookDialog(
        dismiss = { if (!saving) dismiss() },
        title = stringResource(R.string.icon_crop),
        confirm = DialogAction(R.string.confirm, enabled = !saving && automatic != null) {
            saving = true
            failed = false
            val frame = crop.value
            val selected = choice
            scope.launch {
                try {
                    val (bytes, default) = IconNormalizer.normalize(source, frame)
                    save(bytes, default, selected ?: default)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    saving = false
                    failed = true
                }
            }
        }
    ) {
        CropFrame(source, crop, !saving)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.icon_crop_help), Modifier.weight(1f))
            TextButton(onClick = { crop.value = IconCrop() }, enabled = !saving) {
                Text(stringResource(R.string.icon_reset))
            }
        }
        IconPreviews { type -> CropPreview(source, crop, mode, type) }
        ModeSwitch(mode) { if (!saving) choice = it }
        if (failed) {
            val message = stringResource(R.string.icon_normalize_failed)
            Text(message, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun CropPreview(
    source: Bitmap,
    crop: MutableState<IconCrop>,
    mode: IconDisplayMode,
    type: TransactionType
) {
    val colors = LocalAccountBookColors.current
    val background = if (type == TransactionType.EXPENSE) {
        colors.expenseBackground
    } else {
        colors.incomeBackground
    }
    Box(
        Modifier.size(40.dp).background(background, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        CropImage(source, crop, mode, Modifier.size(26.dp))
    }
}

@Composable
private fun CropFrame(source: Bitmap, crop: MutableState<IconCrop>, enabled: Boolean) {
    val modifier = Modifier.fillMaxWidth().aspectRatio(1f)
        .background(LocalAccountBookColors.current.mutedSurface)
        .pointerInput(source, enabled) {
            if (enabled) {
                detectTransformGestures { center, pan, zoom, _ ->
                    val side = size.width.toFloat()
                    crop.value = crop.value.move(
                        pan.x / side,
                        pan.y / side,
                        zoom,
                        center.x / side - 0.5f,
                        center.y / side - 0.5f
                    )
                }
            }
        }
    CropImage(source, crop, IconDisplayMode.ORIGINAL_COLOR, modifier)
}

@Composable
private fun CropImage(
    source: Bitmap,
    crop: MutableState<IconCrop>,
    mode: IconDisplayMode,
    modifier: Modifier
) {
    val image = remember(source) { source.asImageBitmap() }
    val filter = if (mode == IconDisplayMode.FOLLOW_THEME) {
        ColorFilter.tint(LocalAccountBookColors.current.categoryInk)
    } else {
        null
    }
    Canvas(modifier) {
        val frame = crop.value
        val side = size.width
        val scale = frame.scale(side, image.width, image.height)
        clipRect {
            withTransform({
                translate(
                    frame.left(side, image.width * scale),
                    frame.top(side, image.height * scale)
                )
                scale(scale, scale, androidx.compose.ui.geometry.Offset.Zero)
            }) { drawImage(image, colorFilter = filter) }
        }
    }
}

@Composable
internal fun ModeSwitch(mode: IconDisplayMode, change: (IconDisplayMode) -> Unit) {
    PillSwitch(
        R.string.icon_theme,
        R.string.icon_original,
        mode == IconDisplayMode.ORIGINAL_COLOR
    ) {
        change(if (it) IconDisplayMode.ORIGINAL_COLOR else IconDisplayMode.FOLLOW_THEME)
    }
}

@Composable
internal fun IconPreviews(icon: @Composable (TransactionType) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf(false, true).forEach { dark ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(if (dark) R.string.icon_dark else R.string.icon_light))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TransactionType.entries.forEach { type ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AccountBookTheme(dark) { icon(type) }
                            val label = if (type == TransactionType.EXPENSE) {
                                R.string.expense
                            } else {
                                R.string.income
                            }
                            Text(stringResource(label))
                        }
                    }
                }
            }
        }
    }
}
