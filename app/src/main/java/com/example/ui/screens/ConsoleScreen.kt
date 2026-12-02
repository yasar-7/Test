package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.ListeningMode
import com.example.state.EnginePhase
import com.example.state.JarvisLiveState
import com.example.ui.SystemReadiness
import com.example.ui.components.JarvisOrb
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.CoralError
import com.example.ui.theme.EmeraldActive
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.PanelSurface
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidObsidian

@Composable
fun ConsoleScreen(
    liveState: JarvisLiveState,
    readiness: SystemReadiness,
    settings: JarvisSettings,
    cachedAppCount: Int,
    onToggleWakeService: () -> Unit,
    onTriggerVoiceCommand: () -> Unit,
    onSubmitTextCommand: (String) -> Unit,
    onSelectListeningMode: (ListeningMode) -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenEngineSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var quickCommand by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current

    val engineSubtitle = when {
        settings.offlineOnlyMode -> "${settings.listeningMode.title} Mode • Offline Engine • $cachedAppCount apps"
        settings.customGeminiApiKey.isNotBlank() -> {
            val providerName = settings.aiProvider.label
            val modelText = settings.customModelId.ifBlank { settings.aiProvider.defaultModel }
            "${settings.listeningMode.title} Mode • $providerName ($modelText)"
        }
        else -> "${settings.listeningMode.title} Mode • Offline + Firebase AI • $cachedAppCount apps"
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "JARVIS",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = engineSubtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                StatusBadge(
                    active = liveState.serviceRunning,
                    phase = liveState.phase
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Listening Mode Quick Selector (Eco / Balanced / Pro)
            ListeningModeSelectorRow(
                selectedMode = settings.listeningMode,
                onSelectMode = onSelectListeningMode
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Readiness Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReadinessChip(
                    label = if (readiness.hasMicPermission) "Mic Ready" else "Grant Mic",
                    ok = readiness.hasMicPermission,
                    icon = Icons.Rounded.Mic,
                    tag = "readiness_mic_chip",
                    onClick = onRequestPermissions
                )
                ReadinessChip(
                    label = if (readiness.hasPhonePermissions) "Calls Ready" else "Grant Calls",
                    ok = readiness.hasPhonePermissions,
                    icon = Icons.Rounded.Call,
                    tag = "readiness_calls_chip",
                    onClick = onRequestPermissions
                )
                ReadinessChip(
                    label = if (settings.customGeminiApiKey.isNotBlank()) "${settings.aiProvider.label} Key" else "Add API Key",
                    ok = settings.customGeminiApiKey.isNotBlank(),
                    icon = Icons.Rounded.Key,
                    tag = "readiness_apikey_chip",
                    onClick = onOpenEngineSettings
                )
                ReadinessChip(
                    label = if (readiness.accessibilityEnabled) "Screen Control On" else "Enable Accessibility",
                    ok = readiness.accessibilityEnabled,
                    icon = Icons.Rounded.AccessibilityNew,
                    tag = "readiness_accessibility_chip",
                    onClick = onOpenAccessibilitySettings
                )
                ReadinessChip(
                    label = if (readiness.hasNotificationPermission) "Alerts On" else "Grant Alerts",
                    ok = readiness.hasNotificationPermission,
                    icon = Icons.Rounded.NotificationsActive,
                    tag = "readiness_notification_chip",
                    onClick = onRequestPermissions
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Central Voice Core Orb
            JarvisOrb(
                phase = liveState.phase,
                audioLevel = liveState.micAudioLevel,
                serviceRunning = liveState.serviceRunning,
                onClick = {
                    if (!readiness.hasMicPermission) {
                        onRequestPermissions()
                    } else {
                        onTriggerVoiceCommand()
                    }
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = liveState.statusDetail,
                style = MaterialTheme.typography.titleMedium,
                color = if (liveState.phase == EnginePhase.ERROR) CoralError else ArcCyan,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Primary Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = {
                        if (!readiness.hasMicPermission) {
                            onRequestPermissions()
                        } else {
                            onToggleWakeService()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (liveState.serviceRunning) PanelElevated else ArcCyan,
                        contentColor = if (liveState.serviceRunning) CoralError else VoidObsidian
                    ),
                    border = if (liveState.serviceRunning) BorderStroke(1.dp, CoralError.copy(alpha = 0.5f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("toggle_wake_service_button")
                ) {
                    Icon(
                        imageVector = if (liveState.serviceRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (liveState.serviceRunning) "Stop Wake" else "Start Wake",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                FilledTonalButton(
                    onClick = {
                        if (!readiness.hasMicPermission) {
                            onRequestPermissions()
                        } else {
                            onTriggerVoiceCommand()
                        }
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = PanelElevated,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("speak_command_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = null,
                        tint = ArcCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Speak Now",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Quick Text Command Bar
            OutlinedTextField(
                value = quickCommand,
                onValueChange = { quickCommand = it },
                placeholder = {
                    Text(
                        text = "Try \"Open YouTube\", \"Call Mom\", \"Flashlight on\"",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = ArcCyan
                    )
                },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            if (quickCommand.isNotBlank()) {
                                onSubmitTextCommand(quickCommand)
                                quickCommand = ""
                                keyboard?.hide()
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("send_text_command_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Execute command",
                            tint = ArcCyan
                        )
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (quickCommand.isNotBlank()) {
                            onSubmitTextCommand(quickCommand)
                            quickCommand = ""
                            keyboard?.hide()
                        }
                    }
                ),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ArcCyan,
                    unfocusedBorderColor = GlassBorder,
                    focusedContainerColor = PanelSurface,
                    unfocusedContainerColor = PanelSurface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_command_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Quick Prompt Suggestions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "Open YouTube",
                    "Flashlight on",
                    "Battery level",
                    "Open Settings",
                    "Volume up",
                    "Scroll down",
                    "What is on my screen?"
                ).forEachIndexed { idx, prompt ->
                    AssistChip(
                        onClick = { onSubmitTextCommand(prompt) },
                        label = { Text(prompt, style = MaterialTheme.typography.bodyMedium) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = PanelSurface,
                            labelColor = TextSecondary
                        ),
                        border = BorderStroke(1.dp, GlassBorder),
                        modifier = Modifier.testTag("suggestion_chip_$idx")
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Live Execution Telemetry Card
            AnimatedVisibility(
                visible = liveState.lastCommand.isNotBlank() || liveState.lastError != null
            ) {
                ExecutionTelemetryCard(liveState = liveState)
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ListeningModeSelectorRow(
    selectedMode: ListeningMode,
    onSelectMode: (ListeningMode) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ListeningMode.entries.forEach { mode ->
            val selected = mode == selectedMode
            val accent = when (mode) {
                ListeningMode.ECO -> EmeraldActive
                ListeningMode.BALANCED -> ArcCyan
                ListeningMode.PRO -> AmberWarning
            }
            val icon = when (mode) {
                ListeningMode.ECO -> Icons.Rounded.BatterySaver
                ListeningMode.BALANCED -> Icons.Rounded.Hearing
                ListeningMode.PRO -> Icons.Rounded.Bolt
            }
            val caption = when (mode) {
                ListeningMode.ECO -> "Low-End"
                ListeningMode.BALANCED -> "Screen-Off"
                ListeningMode.PRO -> "Max Sharp"
            }

            Surface(
                onClick = { onSelectMode(mode) },
                shape = RoundedCornerShape(14.dp),
                color = if (selected) accent.copy(alpha = 0.16f) else PanelSurface,
                border = BorderStroke(1.dp, if (selected) accent else GlassBorder),
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .testTag("listening_mode_${mode.name.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = "${mode.title} listening mode",
                        tint = if (selected) accent else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = mode.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) accent.copy(alpha = 0.9f) else TextMuted,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(active: Boolean, phase: EnginePhase) {
    val badgeColor = when {
        phase == EnginePhase.ERROR -> CoralError
        active -> EmeraldActive
        else -> TextMuted
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = badgeColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.4f))
    ) {
        Text(
            text = if (active) "WAKE ON" else "STANDBY",
            style = MaterialTheme.typography.labelMedium,
            color = badgeColor,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ReadinessChip(
    label: String,
    ok: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    onClick: () -> Unit
) {
    val accent = if (ok) EmeraldActive else AmberWarning
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = PanelSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .height(48.dp)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ExecutionTelemetryCard(liveState: JarvisLiveState) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = PanelSurface),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = liveState.lastEngineUsed.ifBlank { "PIPELINE" }.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = ArcCyan
                )
                Text(
                    text = if (liveState.usedScreenshotFallback) "EMPTY-TREE SCREENSHOT" else "FAST EXECUTION",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (liveState.usedScreenshotFallback) AmberWarning else EmeraldActive
                )
            }

            if (liveState.lastCommand.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "\"${liveState.lastCommand}\"",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (liveState.lastSpokenReply.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = liveState.lastSpokenReply,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }

            if (liveState.lastError != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = CoralError,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = liveState.lastError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CoralError
                    )
                }
            }

            if (liveState.lastExecutions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                liveState.lastExecutions.forEach { res ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (res.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = if (res.success) EmeraldActive else CoralError,
                            modifier = Modifier.size(16.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = PanelElevated
                        ) {
                            Text(
                                text = res.action.action.wireName.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = ArcCyan,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = res.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
