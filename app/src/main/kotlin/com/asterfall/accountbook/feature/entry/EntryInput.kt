package com.asterfall.accountbook.feature.entry

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.flow.distinctUntilChanged

internal enum class EntryBack { IGNORE, AMOUNT, COLLAPSE, DISCARD, EXIT }

internal fun EntryUiState.backAction(naming: Boolean): EntryBack = when {
    locked -> EntryBack.IGNORE
    naming -> EntryBack.AMOUNT
    panelOpen -> EntryBack.COLLAPSE
    dirty -> EntryBack.DISCARD
    else -> EntryBack.EXIT
}

internal class EntryInput(private val focusAmount: () -> Unit) {
    var naming by mutableStateOf(false)
        private set
    var imeVisible by mutableStateOf(false)
        private set
    private var seenIme = false

    fun nameFocus(focused: Boolean) {
        if (!focused) seenIme = false
        naming = focused
    }

    fun observe(active: Boolean, visible: Boolean) {
        // 只认本次名称编辑期间的收起，不能把外接键盘或暂离页面当作完成。
        imeVisible = visible
        val dismissed = seenIme && !visible
        if (active && naming && dismissed) amount()
        seenIme = active && naming && visible
    }

    fun amount() {
        nameFocus(false)
        focusAmount()
    }

    fun consumeBack(): Boolean {
        if (!naming) return false
        amount()
        return true
    }
}

@Composable
internal fun rememberEntryInput(requester: FocusRequester): EntryInput {
    val keyboard = LocalSoftwareKeyboardController.current
    return remember(requester, keyboard) {
        EntryInput {
            keyboard?.hide()
            requester.requestFocus()
        }
    }
}

// 与金额框一起挂载，避免面板尚未组合时请求焦点。
@Composable
internal fun TrackEntryInput(input: EntryInput, blocked: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val stage by lifecycle.currentStateAsState()
    val active = !blocked && stage == Lifecycle.State.RESUMED
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(input, active, input.naming, ime, density) {
        snapshotFlow { ime.getBottom(density) > 0 }
            .distinctUntilChanged()
            .collect { input.observe(active, it) }
    }
    LaunchedEffect(input, active) {
        if (active && !input.naming) input.amount()
    }
}

internal class AmountKey(
    private val down: Boolean,
    private val character: Char,
    private val backspace: Boolean,
    private val paste: Boolean
) {
    fun consume(press: (String) -> Unit, onPaste: () -> Unit): Boolean {
        val printable = character in '0'..'9' || character == '.'
        val supported = paste || backspace || printable
        if (!down || !supported) return false
        when {
            paste -> onPaste()
            backspace -> press("")
            else -> press(character.toString())
        }
        return true
    }
}
