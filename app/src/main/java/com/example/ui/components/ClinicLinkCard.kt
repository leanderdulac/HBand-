package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.link.ClinicLinkCodes
import com.example.data.link.ClinicLinkMessages

@Composable
fun ClinicLinkCard(
    linked: Boolean,
    pending: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().testTag("clinic_link_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Vínculo com a clínica", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(
                when {
                    linked -> ClinicLinkMessages.LINKED_STATUS
                    pending -> ClinicLinkMessages.PENDING_STATUS
                    else -> ClinicLinkMessages.UNLINKED_STATUS
                },
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag("clinic_link_status"),
            )
            Text(
                "Use o código curto da equipe ou o QR Code. A câmera do celular abre o aplicativo sem pedir permissão extra.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Button(
                onClick = onOpen,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("clinic_link_open_button"),
            ) { Text("Vincular à clínica (código)") }
        }
    }
}

@Composable
fun ClinicLinkDialog(
    code: String,
    inFlight: Boolean,
    message: String?,
    isError: Boolean,
    onCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    PatientInsetDialogFrame(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth().testTag("clinic_link_dialog"),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Vincular à clínica (código)", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Digite o código de 8 caracteres, com ou sem hífen. Letras maiúsculas ou minúsculas valem igual.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { onCodeChange(ClinicLinkCodes.display(it)) },
                    label = { Text("Código da clínica") },
                    placeholder = { Text("XXXX-XXXX") },
                    singleLine = true,
                    enabled = !inFlight,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    }),
                    modifier = Modifier.fillMaxWidth().testTag("clinic_link_code_input"),
                )
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("clinic_link_feedback").semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Button(
                    onClick = onSubmit,
                    enabled = !inFlight && ClinicLinkCodes.isComplete(code),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("clinic_link_submit_button"),
                ) { Text(if (inFlight) "Vinculando…" else "Vincular relógio") }
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !inFlight,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("clinic_link_dismiss_button"),
                ) { Text("Fechar") }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text("Você também pode ler o QR Code com a câmera do celular.")
                }
            }
        }
    }
}
