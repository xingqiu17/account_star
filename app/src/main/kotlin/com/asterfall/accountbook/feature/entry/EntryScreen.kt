package com.asterfall.accountbook.feature.entry

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.ui.component.dateLabel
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
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(route) { model.attach(route.handle, route.mode) }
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

@Composable
private fun EntryForm(
    route: EntryRoute,
    model: EntryViewModel,
    state: EntryUiState,
    onExit: (YearMonth?) -> Unit,
    manage: (TransactionType) -> Unit
) {
    val today = route.today
    val browsing = route.browsing
    var picking by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    val modal = picking || discard || deleting
    val input = rememberEntryInput(requester, modal || state.locked)
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.saving) {
        if (state.saving) {
            focus.clearFocus()
            expanded = false
        }
    }
    fun back() {
        when {
            state.locked -> Unit
            input.consumeBack() -> Unit
            expanded -> expanded = false
            state.dirty -> discard = true
            else -> onExit(null)
        }
    }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        EntryBar(state, { back() }, { deleting = true }) {
            expanded = false
            model.type(it)
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp)) {
            AmountField(state, requester, input::amount, model::press, model::amount)
            CategoryGrid(state, expanded, { expanded = !expanded }, model::category, manage)
            FieldError(state.error, AppError.INVALID_CATEGORY to R.string.category_invalid)
            NameField(state, input, model::name)
            Suggestions(state, model::name)
            DateRow(state, today, { picking = true }, { model.amount("") })
            if (!input.naming) AmountKeyboard(state.locked, model::press)
        }
        SnackbarHost(snackbar)
        SaveBar(state) { model.submit(it, browsing) }
    }
    SavedNotice(state.notice, snackbar, model::dismissNotice)
    if (picking) {
        DateWheel(state.draft.date, today, { picking = false }) {
            model.date(it)
            picking = false
        }
    }
    if (discard) DiscardDialog({ discard = false }) { onExit(null) }
    DeleteConfirmation(deleting, state.original, { deleting = false }) {
        model.submit(SaveIntent.DELETE, browsing)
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
    val description = stringResource(R.string.back)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = back,
            modifier = Modifier.semantics {
                contentDescription = description
            }
        ) {
            Text(stringResource(R.string.symbol_back), fontSize = 32.sp)
        }
        TransactionType.entries.forEach { type ->
            val active = state.draft.type == type
            val label = if (type == TransactionType.EXPENSE) R.string.expense else R.string.income
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .background(
                        if (active) colors.primary else colors.background,
                        RoundedCornerShape(16.dp)
                    )
                    .clickable(enabled = !state.locked) { select(type) }
                    .semantics { selected = active },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(label),
                    color = if (active) colors.onPrimary else colors.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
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
    val amount = state.draft.amount
    val colors = MaterialTheme.colorScheme
    fun paste() {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
        clip?.getItemAt(0)?.text?.let { change(it.toString()) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).focusRequester(requester).onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    AmountKey(
                        !state.locked && event.type == KeyEventType.KeyDown,
                        event.utf16CodePoint.toChar(),
                        event.key == Key.Backspace,
                        event.isCtrlPressed && event.key == Key.V
                    ).consume(press, ::paste)
                }.focusable().clickable(enabled = !state.locked, onClick = focus)
                .padding(vertical = 8.dp)
        ) {
            Text(stringResource(R.string.amount), color = colors.onSurfaceVariant, fontSize = 13.sp)
            AmountText(amount, focused && !state.locked)
        }
        TextButton(onClick = { paste() }, enabled = !state.locked) {
            Text(stringResource(R.string.paste), color = colors.onSurfaceVariant)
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
    Text(
        amount.ifEmpty { stringResource(R.string.amount_hint) },
        modifier = Modifier.drawWithContent {
            drawContent()
            if (focused && blink.value) {
                val result = layout.value ?: return@drawWithContent
                val index = if (amount.isEmpty()) 0 else result.layoutInput.text.length
                val end = result.getCursorRect(index)
                drawLine(colors.onSurface, end.topLeft, Offset(end.left, end.bottom), 2.dp.toPx())
            }
        },
        onTextLayout = { layout.value = it },
        fontSize = 34.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (amount.isEmpty()) colors.onSurfaceVariant else colors.onSurface
    )
}

@Composable
private fun NameField(state: EntryUiState, input: EntryInput, change: (String) -> Unit) {
    val clear = stringResource(R.string.clear_name)
    OutlinedTextField(
        state.draft.name, change,
        modifier = Modifier.fillMaxWidth().onFocusChanged { input.nameFocus(it.isFocused) },
        enabled = !state.locked,
        singleLine = true,
        label = { Text(stringResource(R.string.name)) },
        placeholder = { Text(stringResource(R.string.name_hint)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { input.amount() }),
        trailingIcon = {
            if (state.draft.name.isNotEmpty()) {
                IconButton(
                    onClick = { change("") },
                    modifier = Modifier.semantics {
                        contentDescription =
                            clear
                    }
                ) {
                    Text(stringResource(R.string.symbol_clear), fontSize = 20.sp)
                }
            }
        }
    )
    FieldError(
        state.error,
        AppError.EMPTY_NAME to R.string.name_empty,
        AppError.NAME_TOO_LONG to R.string.name_long,
        AppError.INVALID_NAME_CHARACTER to R.string.name_invalid
    )
}

@Composable
private fun DateRow(state: EntryUiState, today: LocalDate, pick: () -> Unit, clear: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = pick, enabled = !state.locked) {
            Text(dateLabel(state.draft.date, today), color = ink)
        }
        TextButton(onClick = clear, enabled = !state.locked) {
            Text(stringResource(R.string.clear_amount), color = ink)
        }
    }
    FieldError(state.error, AppError.INVALID_DATE to R.string.date_invalid)
}

@Composable
private fun FieldError(error: AppError?, vararg options: Pair<AppError, Int>) {
    val message = options.firstOrNull { it.first == error }?.second ?: return
    val target = remember { BringIntoViewRequester() }
    Text(
        stringResource(message),
        Modifier.bringIntoViewRequester(target),
        color = MaterialTheme.colorScheme.error
    )
    LaunchedEffect(message) { target.bringIntoView() }
}

@Composable
private fun SaveBar(state: EntryUiState, submit: (SaveIntent) -> Unit) {
    val label = when {
        state.saving -> R.string.saving
        state.retry != null -> R.string.retry_save
        state.original != null -> R.string.save_changes
        else -> R.string.save
    }
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.original == null) {
            OutlinedButton(
                onClick = { submit(SaveIntent.NEXT) },
                enabled = !state.locked && state.retry == null,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.another), color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Button(
            onClick = { submit(SaveIntent.RETURN) },
            enabled = !state.locked,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
        ) { Text(stringResource(label), textAlign = TextAlign.Center) }
    }
}

@Composable
private fun DiscardDialog(keep: () -> Unit, discard: () -> Unit) {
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
