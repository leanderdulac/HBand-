package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.data.hband.ExactAlarmAccess
import com.example.data.hband.ExactAlarmPolicy
import com.example.ui.theme.LocalStatusColors

@Composable
internal fun rememberCanScheduleExactAlarms(): Boolean {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ExactAlarmAccess.canScheduleExact(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = ExactAlarmAccess.canScheduleExact(context)
    }
    return allowed
}

/** Non-blocking invitation to allow exact alarms after a watch is paired. */
@Composable
fun ExactAlarmPrompt(hasPairedWatch: Boolean) {
    val context = LocalContext.current
    val allowed = rememberCanScheduleExactAlarms()
    var dismissed by rememberSaveable { mutableStateOf(ExactAlarmAccess.wasDismissed(context)) }
    val needsGrant = ExactAlarmPolicy.needsUserGrant(
        android.os.Build.VERSION.SDK_INT,
        allowed,
    )
    if (!ExactAlarmPolicy.shouldPrompt(needsGrant, dismissed, hasPairedWatch)) return
    val dismiss = { ExactAlarmAccess.markDismissed(context); dismissed = true }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Permitir alarmes do relógio?") },
        text = {
            Text(
                "Para o relógio reconectar no horário, permita alarmes e lembretes nas " +
                    "configurações do celular. O app continua funcionando se você não permitir agora.",
            )
        },
        confirmButton = {
            Button(
                onClick = { dismiss(); ExactAlarmAccess.openSettings(context) },
                modifier = Modifier.heightIn(min = 56.dp).testTag("btn_exact_alarm_allow"),
            ) { Text("Permitir alarmes") }
        },
        dismissButton = {
            TextButton(
                onClick = dismiss,
                modifier = Modifier.heightIn(min = 56.dp).testTag("btn_exact_alarm_later"),
            ) { Text("Agora não") }
        },
    )
}

/** Shown in Settings only while exact alarms are denied, so testers can grant the permission. */
@Composable
fun ExactAlarmSettingsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val allowed = rememberCanScheduleExactAlarms()
    if (!ExactAlarmPolicy.needsUserGrant(android.os.Build.VERSION.SDK_INT, allowed)) return
    val status = LocalStatusColors.current
    Card(
        modifier = modifier.fillMaxWidth().testTag("exact_alarm_card"),
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = status.attentionContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Alarmes do relógio", style = MaterialTheme.typography.titleLarge)
            Text(
                ExactAlarmPolicy.statusText(allowed = false),
                style = MaterialTheme.typography.bodyLarge,
                color = status.attentionForeground,
                modifier = Modifier.testTag("exact_alarm_status"),
            )
            Button(
                onClick = { ExactAlarmAccess.openSettings(context) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("btn_exact_alarm_settings"),
            ) { Text("Permitir alarmes e lembretes") }
        }
    }
}
