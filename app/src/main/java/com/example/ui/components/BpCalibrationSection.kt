package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.hband.BpCalibrationUiState
import com.example.data.hband.WatchSettingConfirmation

/**
 * Calibração da pressão do relógio com uma medição de aparelho de braço.
 * O sensor óptico do relógio estima a PA; calibrado, usa o modo privado do firmware.
 */
@Composable
fun BpCalibrationSection(
    state: BpCalibrationUiState,
    enabled: Boolean,
    onCalibrate: (Pair<Int, Int>?) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var sys by rememberSaveable { mutableStateOf("") }
    var dia by rememberSaveable { mutableStateOf("") }
    val pending = state.confirmation == WatchSettingConfirmation.PENDING
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("bp_calibration_section")) {
        Text(
            text = "Pressão do relógio",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = if (state.calibrated) {
                "Calibrada com aparelho de braço (${state.referenceSystolic}/${state.referenceDiastolic} mmHg)."
            } else {
                "Sem calibração: o relógio estima a pressão pelo modelo geral. Para valores mais próximos do real, " +
                    "meça com um aparelho de braço e informe aqui."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("bp_calibration_status"),
        )
        if (state.message.isNotBlank()) {
            Text(
                text = state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.confirmation == WatchSettingConfirmation.CONFIRMED) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("bp_calibration_message"),
            )
        }
        if (editing) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = sys,
                    onValueChange = { sys = it.filter(Char::isDigit).take(3) },
                    label = { Text("Sistólica") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("bp_calibration_sys"),
                )
                OutlinedTextField(
                    value = dia,
                    onValueChange = { dia = it.filter(Char::isDigit).take(3) },
                    label = { Text("Diastólica") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("bp_calibration_dia"),
                )
            }
            val s = sys.toIntOrNull() ?: 0
            val d = dia.toIntOrNull() ?: 0
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onCalibrate(s to d); editing = false },
                    enabled = enabled && !pending && BpCalibrationUiState.isValidReference(s, d),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("bp_calibration_save"),
                ) { Text("Enviar ao relógio") }
                TextButton(onClick = { editing = false }) { Text("Cancelar") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { editing = true },
                    enabled = enabled && !pending,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("bp_calibration_start"),
                ) { Text(if (pending) "Enviando…" else if (state.calibrated) "Recalibrar" else "Calibrar pressão") }
                if (state.calibrated) {
                    TextButton(
                        onClick = { onCalibrate(null) },
                        enabled = enabled && !pending,
                        modifier = Modifier.testTag("bp_calibration_clear"),
                    ) { Text("Remover calibração") }
                }
            }
        }
    }
}
