package com.asterfall.accountbook.feature.capture

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.rule.BankCatalog
import com.asterfall.accountbook.feature.settings.SettingRow
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.DialogAction

@Composable
internal fun BankSources(config: AutoCaptureConfig, show: (CaptureOption) -> Unit) {
    SettingRow(
        R.string.capture_banks,
        stringResource(R.string.capture_bank_count, config.selectedBankCodes.size),
        config.masterEnabled && config.bankSmsEnabled
    ) { show(CaptureOption.BANKS) }
    SettingRow(
        R.string.capture_custom,
        stringResource(R.string.capture_custom_count, config.customSmsSenders.size),
        config.masterEnabled && config.hasSmsSource
    ) { show(CaptureOption.CUSTOM) }
}

@Composable
internal fun BankDialog(
    option: CaptureOption,
    config: AutoCaptureConfig,
    model: AutoCaptureViewModel,
    close: () -> Unit
) {
    if (!config.masterEnabled) return
    if (config.bankSmsEnabled && option == CaptureOption.BANKS) {
        AccountBookBottomSheet(close, stringResource(R.string.capture_banks)) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                BankCatalog.presets.forEach { bank ->
                    val selected = bank.code in config.selectedBankCodes
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(selected, role = Role.Checkbox) {
                                model.bank(bank.code, it)
                            }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(bank.displayName, Modifier.weight(1f))
                        Checkbox(selected, onCheckedChange = null)
                    }
                }
            }
        }
    }
    if (config.hasSmsSource && option == CaptureOption.CUSTOM) {
        SenderDialog(config.customSmsSenders, model, close)
    }
}

@Composable
private fun SenderDialog(numbers: Set<String>, model: AutoCaptureViewModel, close: () -> Unit) {
    var number by rememberSaveable { mutableStateOf("") }
    val normalized = BankCatalog.normalizeSender(number)
    val invalid = number.isNotEmpty() && !BankCatalog.isValidCustomSender(normalized)
    AccountBookDialog(
        dismiss = close,
        title = stringResource(R.string.capture_custom),
        confirm = DialogAction(R.string.confirm, click = close),
        cancelLabel = null
    ) {
        OutlinedTextField(
            number,
            { number = it },
            singleLine = true,
            isError = invalid,
            label = { Text(stringResource(R.string.capture_number)) },
            supportingText = { Text(stringResource(R.string.capture_digits)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
        TextButton(
            enabled = number.isNotEmpty() && !invalid && normalized !in numbers,
            onClick = {
                model.sender(normalized, true)
                number = ""
            }
        ) { Text(stringResource(R.string.capture_add)) }
        numbers.sorted().forEach { sender ->
            TextButton(onClick = { model.sender(sender, false) }) {
                Text(stringResource(R.string.capture_remove, sender))
            }
        }
    }
}
