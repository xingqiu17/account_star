package com.asterfall.accountbook.feature.entry

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.ui.component.dateLabel
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun EntryScreen(
    route: EntryRoute,
    onFault: (AppError) -> Unit,
    onExit: (YearMonth?) -> Unit,
    manage: (TransactionType) -> Unit
) {
    val model: EntryViewModel = hiltViewModel()
    val live by model.state.collectAsStateWithLifecycle()
    val state = if (live.categories == null && route.initialCategories != null) {
        live.copy(categories = route.initialCategories)
    } else {
        live
    }
    LaunchedEffect(model) { model.attach(route.handle, route.mode, route.initialCategories) }
    LaunchedEffect(state.completed, state.deleted, state.fault) {
        if (state.deleted) onExit(null)
        state.completed?.let { onExit(it) }
        state.fault?.let(onFault)
    }
    if (state.mode != route.mode || state.waiting) {
        EntryLoading(state.error) { onExit(null) }
    } else {
        EntryForm(route, model, state, onExit, manage)
    }
}

private enum class EntryDialog { DATE, DELETE }

@Composable
private fun EntryForm(
    route: EntryRoute,
    model: EntryViewModel,
    state: EntryUiState,
    onExit: (YearMonth?) -> Unit,
    manage: (TransactionType) -> Unit
) {
    var dialog by rememberSaveable { mutableStateOf<EntryDialog?>(null) }
    val requester = remember { FocusRequester() }
    val input = rememberEntryInput(requester)
    val focus = LocalFocusManager.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.saving, state.panelOpen) {
        if (state.saving || !state.panelOpen) focus.clearFocus()
    }
    fun back() {
        when (state.backAction(input.naming)) {
            EntryBack.IGNORE -> Unit
            EntryBack.AMOUNT -> input.consumeBack()
            EntryBack.COLLAPSE -> model.collapse()
            EntryBack.EXIT -> onExit(null)
        }
    }
    BackHandler { back() }
    EntryLayout(
        state,
        model::collapse,
        header = {
            EntryBar(state, { onExit(null) }, { dialog = EntryDialog.DELETE }, model::type)
        },
        grid = {
            Box {
                EntryCategories(state, model::category, manage)
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
        }
    ) {
        input.InputPanel(state, model, route, requester) { dialog = EntryDialog.DATE }
        TrackEntryInput(input, !state.panelOpen || dialog != null || state.locked)
    }
    SavedNotice(state.notice, snackbar, model::dismissNotice)
    if (dialog == EntryDialog.DATE) {
        DateWheel(state.draft.date, route.today, { dialog = null }) {
            model.date(it)
            dialog = null
        }
    }
    DeleteConfirmation(dialog == EntryDialog.DELETE, state.original, { dialog = null }) {
        model.submit(SaveIntent.DELETE, route.browsing)
    }
}

@Composable
private fun EntryBar(
    state: EntryUiState,
    back: () -> Unit,
    remove: () -> Unit,
    select: (TransactionType) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val track = LocalAccountBookColors.current.mutedSurface
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = back, enabled = !state.locked) {
            Icon(painterResource(R.drawable.ic_action_back), stringResource(R.string.back))
        }
        Row(Modifier.background(track, shape).padding(3.dp)) {
            TransactionType.entries.forEach { type ->
                val active = state.draft.type == type
                val expense = type == TransactionType.EXPENSE
                val label = if (expense) R.string.expense else R.string.income
                Surface(
                    onClick = { select(type) },
                    enabled = !state.locked,
                    modifier = Modifier.semantics { selected = active },
                    shape = shape,
                    color = if (active) colors.primary else track
                ) {
                    Text(
                        stringResource(label),
                        Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                        color = if (active) colors.onPrimary else colors.onSurface,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
        Box(Modifier.size(48.dp)) {
            if (state.original != null) DeleteMenu(!state.locked, remove)
        }
    }
}

@Composable
private fun AmountField(
    state: EntryUiState,
    requester: FocusRequester,
    focus: () -> Unit,
    press: (String) -> Unit,
    change: (String) -> Unit
) {
    val context = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val warm = LocalAccountBookColors.current
    val shape = RoundedCornerShape(16.dp)
    val active = focused && !state.locked
    val stroke =
        if (active) BorderStroke(1.5.dp, colors.primary) else BorderStroke(1.dp, warm.divider)
    fun paste() {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
        clip?.getItemAt(0)?.text?.takeIf { it.isNotEmpty() }?.let { change(it.toString()) }
    }
    val label = stringResource(R.string.amount)
    Row(
        Modifier.padding(horizontal = 12.dp).fillMaxWidth().heightIn(min = 42.dp)
            .background(warm.card, shape).semantics { contentDescription = label }
            .border(stroke, shape)
            .focusRequester(requester).onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                AmountKey(
                    !state.locked && event.type == KeyEventType.KeyDown,
                    event.utf16CodePoint.toChar(),
                    event.key == Key.Backspace,
                    event.isCtrlPressed && event.key == Key.V
                ).consume(press, ::paste)
            }.focusable(enabled = !state.locked)
            .combinedClickable(
                enabled = !state.locked,
                onClick = focus,
                onLongClickLabel = stringResource(R.string.paste),
                onLongClick = ::paste
            ).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(R.string.currency_yuan), fontSize = 20.sp)
        Box(Modifier.weight(1f)) { AmountText(state.draft.amount, active) }
        if (state.draft.amount.isNotEmpty()) {
            IconButton(
                onClick = { change("") },
                modifier = Modifier.size(34.dp),
                enabled = !state.locked
            ) {
                Icon(
                    painterResource(R.drawable.ic_action_clear_circle),
                    stringResource(R.string.clear_amount),
                    Modifier.size(20.dp)
                )
            }
        }
    }
    FieldError(
        state.error,
        AppError.INVALID_AMOUNT to R.string.amount_invalid,
        AppError.NO_SPACE to R.string.no_space
    )
    FieldError(
        state.error,
        AppError.TRANSACTION_CONFLICT to R.string.entry_conflict,
        AppError.TRANSACTION_NOT_FOUND to R.string.entry_missing
    )
    if (state.retry != null) Text(stringResource(R.string.write_error), color = colors.error)
}

@Composable
private fun AmountText(amount: String, focused: Boolean) {
    val colors = MaterialTheme.colorScheme
    val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
    val blink = remember { mutableStateOf(true) }
    LaunchedEffect(focused, amount) {
        blink.value = true
        while (focused && isActive) {
            delay(500)
            blink.value = !blink.value
        }
    }
    BasicText(
        amount.ifEmpty { stringResource(R.string.amount_hint) },
        modifier = Modifier.padding(horizontal = 6.dp).drawWithContent {
            drawContent()
            if (focused && blink.value) {
                val result = layout.value ?: return@drawWithContent
                val index = if (amount.isEmpty()) 0 else result.layoutInput.text.length
                val end = result.getCursorRect(index)
                drawLine(colors.secondary, end.topLeft, Offset(end.left, end.bottom), 2.dp.toPx())
            }
        },
        onTextLayout = { layout.value = it },
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 26.sp),
        style = MaterialTheme.typography.headlineLarge.tabularNumbers().copy(
            fontSize = 26.sp,
            lineHeight = 32.sp,
            fontWeight = FontWeight.Bold,
            color = if (amount.isEmpty()) colors.onSurfaceVariant else colors.onSurface
        )
    )
}

@Composable
private fun EntryInput.InputPanel(
    state: EntryUiState,
    model: EntryViewModel,
    route: EntryRoute,
    requester: FocusRequester,
    pick: () -> Unit
) {
    FieldError(state.error, AppError.INVALID_CATEGORY to R.string.category_invalid)
    AmountField(state, requester, ::amount, model::press, model::amount)
    Column(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(40.dp)) {
            val dateWidth = maxWidth / 2
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) { NameField(state, this@InputPanel, model::name) }
                DateChip(state, route.today, pick, Modifier.widthIn(max = dateWidth))
            }
        }
        FieldError(
            state.error,
            AppError.EMPTY_NAME to R.string.name_empty,
            AppError.NAME_TOO_LONG to R.string.name_long,
            AppError.INVALID_NAME_CHARACTER to R.string.name_invalid,
            AppError.INVALID_DATE to R.string.date_invalid
        )
        Suggestions(state, model::name)
        // Compose 动画跟随系统时长缩放；退出不保留键盘，避免与输入法叠加。
        AnimatedVisibility(
            visible = !naming && !imeVisible,
            enter = fadeIn(tween(120)),
            exit = ExitTransition.None
        ) {
            AmountKeyboard(state.locked, model::press)
        }
    }
    SaveBar(state) { model.submit(it, route.browsing) }
}

@Composable
private fun NameField(state: EntryUiState, input: EntryInput, change: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val outline = if (input.naming) Modifier.border(1.5.dp, colors.primary, shape) else Modifier
    val label = stringResource(R.string.name)
    BasicTextField(
        value = state.draft.name,
        onValueChange = change,
        modifier = Modifier.fillMaxWidth()
            .background(LocalAccountBookColors.current.mutedSurface, shape)
            .then(outline).onFocusChanged { input.nameFocus(it.isFocused) }
            .semantics { contentDescription = label },
        enabled = !state.locked,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.secondary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { input.amount() }),
        decorationBox = { field ->
            Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_action_note),
                    null,
                    Modifier.padding(horizontal = 12.dp).size(20.dp),
                    tint = colors.onSurfaceVariant
                )
                Box(Modifier.weight(1f)) {
                    if (state.draft.name.isEmpty()) {
                        Text(
                            stringResource(R.string.name_hint),
                            color = colors.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    field()
                }
                if (state.draft.name.isNotEmpty()) {
                    IconButton(onClick = { change("") }, enabled = !state.locked) {
                        Icon(
                            painterResource(R.drawable.ic_action_clear_circle),
                            stringResource(R.string.clear_name),
                            Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun DateChip(state: EntryUiState, today: LocalDate, pick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = pick,
        modifier = modifier,
        enabled = !state.locked,
        color = LocalAccountBookColors.current.mutedSurface,
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(R.drawable.ic_action_calendar), null, Modifier.size(18.dp))
            BasicText(
                dateLabel(state.draft.date, today),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = with(LocalDensity.current) { 9.dp.toSp() },
                    maxFontSize = 14.sp
                ),
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 1.2.em
                )
            )
        }
    }
}

@Composable
private fun FieldError(error: AppError?, vararg options: Pair<AppError, Int>) {
    val message = options.firstOrNull { it.first == error }?.second ?: return
    Text(
        stringResource(message),
        Modifier.padding(horizontal = 12.dp),
        color = MaterialTheme.colorScheme.error
    )
}

@Composable
private fun SaveBar(state: EntryUiState, submit: (SaveIntent) -> Unit) {
    val label = when {
        state.saving -> R.string.saving
        state.retry != null -> R.string.retry_save
        state.original != null -> R.string.save_changes
        else -> R.string.save
    }
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().background(LocalAccountBookColors.current.card)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val button = Modifier.weight(1f).height(44.dp)
        if (state.original == null) {
            OutlinedButton(
                onClick = { submit(SaveIntent.NEXT) },
                enabled = !state.locked && state.retry == null,
                modifier = button,
                shape = shape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(6.dp)
            ) {
                Text(stringResource(R.string.another), color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Button(
            onClick = { submit(SaveIntent.RETURN) },
            enabled = !state.locked,
            modifier = button,
            shape = shape,
            contentPadding = PaddingValues(6.dp)
        ) { Text(stringResource(label), textAlign = TextAlign.Center) }
    }
}
