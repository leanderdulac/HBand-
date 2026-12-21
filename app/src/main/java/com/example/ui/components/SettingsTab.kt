package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.theme.AppThemeOption
import com.example.ui.theme.LocalStatusColors
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PillShape

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun SettingsTab(
    userProfile: com.example.data.local.UserProfileEntity? = null,
    profileReadFailed: Boolean = false,
    onRetryProfileRead: () -> Unit = {},
    onEditProfileClick: () -> Unit = {},
    autoReconnectBle: Boolean = true,
    onAutoReconnectChange: (Boolean) -> Unit = {},
    upperThreshold: Int,
    lowerThreshold: Int,
    alertsEnabled: Boolean,
    onUpperThresholdChange: (Int) -> Unit,
    onLowerThresholdChange: (Int) -> Unit,
    onAlertsEnabledChange: (Boolean) -> Unit,
    onTestApiSmoke: () -> Unit = {},
    onResetAllData: () -> Unit = {},
    capabilities: com.example.data.hband.DeviceCapabilities = com.example.data.hband.DeviceCapabilities(),
    autoMeasureState: com.example.data.hband.AutoMeasureUiState = com.example.data.hband.AutoMeasureUiState(),
    wearDetectState: com.example.data.hband.WearDetectUiState = com.example.data.hband.WearDetectUiState(),
    historySyncState: com.example.data.hband.HistorySyncUiState = com.example.data.hband.HistorySyncUiState(),
    hardwareConnected: Boolean = false,
    actionsEnabled: Boolean = hardwareConnected,
    onAutoMeasureChange: (Boolean) -> Unit = {},
    onSpo2AutoChange: (Boolean) -> Unit = {},
    onWearDetectChange: (Boolean) -> Unit = {},
    bpCalibrationState: com.example.data.hband.BpCalibrationUiState = com.example.data.hband.BpCalibrationUiState(),
    onBpCalibrate: (Pair<Int, Int>?) -> Unit = {},
    onSyncHistory: () -> Unit = {},
    watchClockState: com.example.data.hband.WatchClockUiState = com.example.data.hband.WatchClockUiState(),
    onSyncWatchTime: () -> Unit = {},
    watchAutoMeasureState: com.example.data.hband.WatchAutoMeasureState = com.example.data.hband.WatchAutoMeasureState(),
    alarmState: com.example.data.hband.AlarmUiState = com.example.data.hband.AlarmUiState(),
    heartWarningState: com.example.data.hband.HeartWarningUiState = com.example.data.hband.HeartWarningUiState(),
    longSeatState: com.example.data.hband.LongSeatUiState = com.example.data.hband.LongSeatUiState(),
    nightTurnState: com.example.data.hband.NightTurnUiState = com.example.data.hband.NightTurnUiState(),
    findDeviceState: com.example.data.hband.FindDeviceUiState = com.example.data.hband.FindDeviceUiState(),
    healthRemindState: com.example.data.hband.HealthRemindUiState = com.example.data.hband.HealthRemindUiState(),
    onAlarmChange: (Boolean) -> Unit = {},
    onHeartWarningChange: (Boolean) -> Unit = {},
    onLongSeatChange: (Boolean) -> Unit = {},
    onNightTurnChange: (Boolean) -> Unit = {},
    onFindDeviceChange: (Boolean) -> Unit = {},
    onStartFindByPhone: () -> Unit = {},
    onStopFindByPhone: () -> Unit = {},
    onHealthRemindChange: (Boolean) -> Unit = {},
    ingestDiagnostics: com.example.data.ingest.IngestDiagnostics = com.example.data.ingest.IngestDiagnostics(),
    themeOption: AppThemeOption = AppThemeOption.LIGHT,
    onThemeOptionChange: (AppThemeOption) -> Unit = {},
    aiInsightFeatureEnabled: Boolean = BuildConfig.AI_INSIGHT_ENABLED,
    aiInsightConsented: Boolean = false,
    onAiInsightConsentChange: (Boolean) -> Unit = {},
    clinicLinked: Boolean = false,
    clinicPending: Boolean = false,
    onClinicLinkClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var showDevelopment by rememberSaveable { mutableStateOf(false) }
    var showAiInsightConsentDialog by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Ajustes", style = MaterialTheme.typography.headlineMedium)
        Text(appVersionLabel(), style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag("settings_version_label"))
        Card(
            modifier = Modifier.fillMaxWidth().testTag("user_profile_settings_card"),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Meu perfil", style = MaterialTheme.typography.titleLarge)
                if (profileReadFailed) LocalReadNotice("seu perfil", onRetryProfileRead)
                Text(userProfile?.fullName ?: "Perfil indisponível no momento", style = MaterialTheme.typography.bodyLarge)
                Button(
                    onClick = onEditProfileClick,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("btn_edit_profile_settings"),
                ) { Text(if (userProfile != null) "Ver e editar meu perfil" else "Sobre meu perfil") }
            }
        }

        if (aiInsightFeatureEnabled) {
            AiInsightSettingsCard(
                consented = aiInsightConsented,
                onConsentChange = { enabled ->
                    if (enabled) showAiInsightConsentDialog = true
                    else onAiInsightConsentChange(false)
                },
            )
        }

        ClinicLinkCard(linked = clinicLinked, pending = clinicPending, onOpen = onClinicLinkClick)
        BatteryOptimizationSettingsCard()
        ExactAlarmSettingsCard()

        // BLE Auto-Reconnect Card — keep above the theme picker so the
        // reconnect control stays on-screen on a 320×740 settings viewport.
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .testTag("auto_reconnect_switch")
                    .toggleable(
                        value = autoReconnectBle,
                        role = Role.Switch,
                        onValueChange = onAutoReconnectChange,
                    )
                    .padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Reconectar relógio",
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Tentar conectar novamente quando o relógio perder a conexão.",
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = autoReconnectBle,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    ),
                )
            }
        }

        ThemeSelectorCard(themeOption = themeOption, onThemeOptionChange = onThemeOptionChange)

        PatientSection(title = "Relógio", forceExpanded = watchClockState.syncing) {
            WatchClockCard(state = watchClockState, enabled = actionsEnabled, onSyncTime = onSyncWatchTime)
            WatchFaceCard(autoMeasure = watchAutoMeasureState)
        }

        PatientSection(title = "Opções do relógio", forceExpanded = historySyncState.isRunning || findDeviceState.finding) {
            BandSdkSettingsCard(
                capabilities = capabilities,
                autoMeasure = autoMeasureState,
                wearDetect = wearDetectState,
                historySync = historySyncState,
                hardwareConnected = hardwareConnected,
                actionsEnabled = actionsEnabled,
                onAutoMeasureChange = onAutoMeasureChange,
                onSpo2AutoChange = onSpo2AutoChange,
                onWearDetectChange = onWearDetectChange,
                onSyncHistory = onSyncHistory,
                bpCalibration = bpCalibrationState,
                onBpCalibrate = onBpCalibrate,
                alarm = alarmState,
                heartWarning = heartWarningState,
                longSeat = longSeatState,
                nightTurn = nightTurnState,
                findDevice = findDeviceState,
                healthRemind = healthRemindState,
                onAlarmChange = onAlarmChange,
                onHeartWarningChange = onHeartWarningChange,
                onLongSeatChange = onLongSeatChange,
                onNightTurnChange = onNightTurnChange,
                onFindDeviceChange = onFindDeviceChange,
                onStartFindByPhone = onStartFindByPhone,
                onStopFindByPhone = onStopFindByPhone,
                onHealthRemindChange = onHealthRemindChange,
            )
        }

        PatientSection(title = "Avisos de batimentos", forceExpanded = false) {
            // Main Settings Header Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hr_threshold_settings_card"),
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    // Keep the named switch separate from the heading at large font scales.
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.errorContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Favorite,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Limites dos avisos",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Avisos de batimentos neste aparelho",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("hr_alerts_toggle_switch")
                                .toggleable(
                                    value = alertsEnabled,
                                    role = Role.Switch,
                                    onValueChange = onAlertsEnabledChange,
                                )
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Ativar avisos neste aparelho",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Switch(
                                checked = alertsEnabled,
                                onCheckedChange = null,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                    checkedTrackColor = MaterialTheme.colorScheme.error
                                ),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Local configuration does not establish delivery or a clinical safe range.
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = if (alertsEnabled) LocalStatusColors.current.normalContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, if (alertsEnabled) LocalStatusColors.current.normalForeground else MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = null,
                                tint = if (alertsEnabled) LocalStatusColors.current.normalForeground else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = if (alertsEnabled) "Limites de aviso: $lowerThreshold – $upperThreshold bpm" else "Avisos desativados no aplicativo",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (alertsEnabled) LocalStatusColors.current.normalForeground else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (alertsEnabled)
                                        "Os avisos dependem das leituras recebidas e da permissão de notificação deste aparelho."
                                    else
                                        "Use a opção acima para ativar os avisos neste aparelho.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (alertsEnabled) LocalStatusColors.current.normalForeground else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    if (alertsEnabled) {
                        PatientNotificationSettings()
                        Spacer(modifier = Modifier.height(20.dp))
                    }

                    // Upper Threshold Setting Section
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Avisar acima de",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer
                            ) {
                                Text(
                                    text = "$upperThreshold bpm",
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .testTag("upper_threshold_display")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Slider(
                            value = upperThreshold.toFloat(),
                            onValueChange = { onUpperThresholdChange(it.toInt()) },
                            valueRange = 80f..180f,
                            steps = 99,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.error,
                                activeTrackColor = MaterialTheme.colorScheme.error,
                                inactiveTrackColor = MaterialTheme.colorScheme.errorContainer
                            ),
                            enabled = alertsEnabled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("upper_threshold_slider")
                                .semantics { contentDescription = "Limite superior de batimentos por minuto" }
                        )

                        // Preset buttons for upper threshold
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(90, 100, 120, 140, 160).forEach { preset ->
                                OutlinedButton(
                                    onClick = { onUpperThresholdChange(preset) },
                                    enabled = alertsEnabled,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (upperThreshold == preset) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (upperThreshold == preset) MaterialTheme.colorScheme.errorContainer else Color.Transparent,
                                        contentColor = if (upperThreshold == preset) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 56.dp)
                                        .testTag("preset_upper_$preset")
                                        .semantics { selected = upperThreshold == preset }
                                ) {
                                    Text("$preset", style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Lower Threshold Setting Section
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Avisar abaixo de",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "$lowerThreshold bpm",
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .testTag("lower_threshold_display")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Slider(
                            value = lowerThreshold.toFloat(),
                            onValueChange = { onLowerThresholdChange(it.toInt()) },
                            valueRange = 35f..75f,
                            steps = 39,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            enabled = alertsEnabled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lower_threshold_slider")
                                .semantics { contentDescription = "Limite inferior de batimentos por minuto" }
                        )

                        // Preset buttons for lower threshold
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(40, 45, 50, 55, 60).forEach { preset ->
                                OutlinedButton(
                                    onClick = { onLowerThresholdChange(preset) },
                                    enabled = alertsEnabled,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (lowerThreshold == preset) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (lowerThreshold == preset) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                        contentColor = if (lowerThreshold == preset) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 56.dp)
                                        .testTag("preset_lower_$preset")
                                        .semantics { selected = lowerThreshold == preset }
                                ) {
                                    Text("$preset", style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (com.example.BuildConfig.DEBUG) {
            OutlinedButton(
                onClick = { showDevelopment = !showDevelopment },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(if (showDevelopment) "Fechar ferramentas de desenvolvimento" else "Ferramentas de desenvolvimento") }
        }

        if (com.example.BuildConfig.DEBUG && showDevelopment) {
            PatientSection(title = "Cópia dos dados para suporte", forceExpanded = false) {
                CloudBackupUnavailableCard()
            }
        }
        if (com.example.BuildConfig.DEBUG && showDevelopment) {
            PatientSection(title = "Teste do serviço", forceExpanded = false) {
                // API Credentials & Smoke Test Card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("api_credentials_smoke_test_card"),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Conexão com o serviço",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Verificação de disponibilidade, sem criar leituras.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        IngestDiagnosticsCard(ingestDiagnostics)

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = onTestApiSmoke,
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_smoke_heart_test_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Verificar conexão",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }
        }

        if (com.example.BuildConfig.DEBUG && showDevelopment) {
            PatientSection(title = "Limpeza para testes", forceExpanded = false) {
                // Factory Reset / Clear Data Card for New Installation
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("factory_reset_clean_data_card"),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.errorContainer),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.errorContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Apagar registros locais de teste",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = "Limpa histórico local, métricas, logs de fila e biometria",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Text(
                            text = "Esta limpeza é uma ferramenta de desenvolvimento. Ela não troca o paciente, não altera sua identificação e não confirma exclusão de dados enviados a outros serviços.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = { showResetConfirmDialog = true },
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reset_all_data_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Revisar limpeza dos registros",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAiInsightConsentDialog) {
        AiInsightConsentDialog(
            onAuthorize = {
                showAiInsightConsentDialog = false
                onAiInsightConsentChange(true)
            },
            onNotNow = { showAiInsightConsentDialog = false },
        )
    }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            title = {
                Text(
                    text = "Zerar todos os dados locais?",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.error
                )
            },
            text = {
                Text(
                    text = "Esta ação apaga as medições, a fila de envio, os registros de água e os exercícios de respiração deste celular. Registros que ainda não foram enviados também serão apagados.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirmDialog = false
                        onResetAllData()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Confirmar e Zerar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirmDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
internal fun AiInsightSettingsCard(
    consented: Boolean,
    onConsentChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().testTag("ai_insight_settings_card"),
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .testTag("ai_insight_settings_switch")
                .toggleable(
                    value = consented,
                    role = Role.Switch,
                    onValueChange = onConsentChange,
                )
                .padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = AiInsightConsentCopy.TITLE,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (consented) AiInsightConsentCopy.SETTINGS_ON_HINT else AiInsightConsentCopy.SETTINGS_OFF_HINT,
                    modifier = Modifier.fillMaxWidth().testTag("ai_insight_settings_hint"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = consented,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }
    }
}

@Preview(showBackground = true, name = "Ajustes — Resumo com IA desligado")
@Composable
private fun AiInsightSettingsCardOffPreview() {
    MyApplicationTheme {
        Column(Modifier.padding(16.dp)) {
            AiInsightSettingsCard(consented = false, onConsentChange = {})
        }
    }
}

@Preview(showBackground = true, name = "Ajustes — Resumo com IA autorizado")
@Composable
private fun AiInsightSettingsCardOnPreview() {
    MyApplicationTheme {
        Column(Modifier.padding(16.dp)) {
            AiInsightSettingsCard(consented = true, onConsentChange = {})
        }
    }
}

@Composable
internal fun ThemeSelectorCard(
    themeOption: AppThemeOption,
    onThemeOptionChange: (AppThemeOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth().testTag("theme_selector"),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Aparência", style = MaterialTheme.typography.titleLarge)
            Text(
                "O tema padrão é claro. Os temas escuros usam as paletas da proposta visual.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            AppThemeOption.entries.forEach { option ->
                val selected = themeOption == option
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(PillShape)
                        .testTag("theme_option_${option.storageKey}")
                        .toggleable(
                            value = selected,
                            role = Role.RadioButton,
                            onValueChange = { if (it) onThemeOptionChange(option) },
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (selected) colors.primary else colors.outlineVariant),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(option.label, style = MaterialTheme.typography.titleMedium)
                        Text(
                            themeOptionHint(option),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

internal fun themeOptionHint(option: AppThemeOption): String = when (option) {
    AppThemeOption.LIGHT -> "Branco com azul confiança. Padrão do aplicativo."
    AppThemeOption.DARK_BLUE -> "Fundo escuro com azul confiança."
    AppThemeOption.DARK_INDIGO -> "Fundo escuro com índigo."
    AppThemeOption.DARK_GRAPHITE -> "Fundo grafite com acento ciano."
    AppThemeOption.FOLLOW_SYSTEM -> "Claro ou escuro azul, conforme o celular."
}
