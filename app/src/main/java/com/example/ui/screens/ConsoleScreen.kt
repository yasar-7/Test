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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.LocalLlmStatus
import com.example.ai.PendingDisambiguationState
import com.example.ai.TaskStepEntry
import com.example.data.prefs.ApiKeyEntry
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
    activeKey: ApiKeyEntry?,
    localLlmStatus: LocalLlmStatus,
    cachedAppCount: Int,
    onToggleWakeService: () -> Unit,
    onTriggerVoiceCommand: () -> Unit,
    onStopCurrentTask: () -> Unit,
    onPauseTask: () -> Unit,
    onResumeTask: () -> Unit,
    onSelectDisambiguationOption: (Int) -> Unit,
    onCancelDisambiguation: () -> Unit,
    onInstallTtsData: () -> Unit,
    onSubmitTextCommand: (String) -> Unit,
    onSelectListeningMode: (ListeningMode) -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onDismissOnboarding: () -> Unit,
    onOpenApiCorner: () -> Unit,
    modifier: Modifier = Modifier
) {
    var quickCommand by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current

    val activeModelText = activeKey?.selectedModel?.ifBlank { activeKey.provider.defaultModel }
    val netTag = if (liveState.networkOnline) "" else " • OFFLINE"
    val engineSubtitle = when {
        settings.offlineOnlyMode -> "${settings.listeningMode.title} Mode • 100% Offline • $cachedAppCount apps"
        activeKey != null -> "${settings.listeningMode.title} Mode • ${activeKey.provider.label} ($activeModelText)$netTag"
        else -> "${settings.listeningMode.title} Mode • Offline / LiteRT-LM$netTag"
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
                        color = if (!liveState.networkOnline) AmberWarning else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                StatusBadge(
                    active = liveState.serviceRunning,
                    phase = liveState.phase
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Missing TTS language pack banner (Part 5)
            AnimatedVisibility(visible = liveState.missingTtsLocale != null) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = AmberWarning.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                            Text(
                                text = "${liveState.missingTtsLocale} voice pack not installed for TTS.",
                                style = MaterialTheme.typography.bodySmall,
                                color = AmberWarning
                            )
                        }
                        FilledTonalButton(
                            onClick = onInstallTtsData,
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = PanelElevated, contentColor = ArcCyan),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text("Install")
                        }
                    }
                }
            }

            // Permission Onboarding Card
            AnimatedVisibility(visible = !readiness.coreOnboardingComplete && !settings.onboardingDismissed) {
                Column {
                    OnboardingChecklistCard(
                        readiness = readiness,
                        onRequestPermissions = onRequestPermissions,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onOpenOverlaySettings = onOpenOverlaySettings,
                        onRequestBatteryExemption = onRequestBatteryExemption,
                        onDismiss = onDismissOnboarding
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }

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
                    label = if (readiness.hasMicPermission) "Mic On" else "Grant Mic",
                    ok = readiness.hasMicPermission,
                    icon = Icons.Rounded.Mic,
                    tag = "readiness_mic_chip",
                    onClick = onRequestPermissions
                )
                ReadinessChip(
                    label = if (readiness.accessibilityEnabled) "Screen Ctrl On" else "Accessibility",
                    ok = readiness.accessibilityEnabled,
                    icon = Icons.Rounded.AccessibilityNew,
                    tag = "readiness_accessibility_chip",
                    onClick = onOpenAccessibilitySettings
                )
                ReadinessChip(
                    label = if (readiness.hasOverlayPermission) "Overlay On" else "Grant Overlay",
                    ok = readiness.hasOverlayPermission,
                    icon = Icons.Rounded.Layers,
                    tag = "readiness_overlay_chip",
                    onClick = onOpenOverlaySettings
                )
                ReadinessChip(
                    label = if (readiness.isBatteryOptimizationIgnored) "Unrestricted" else "Battery Exempt",
                    ok = readiness.isBatteryOptimizationIgnored,
                    icon = Icons.Rounded.BatterySaver,
                    tag = "readiness_battery_chip",
                    onClick = onRequestBatteryExemption
                )
                ReadinessChip(
                    label = if (activeKey != null) "${activeKey.provider.label} Key" else "Add API Key",
                    ok = activeKey != null,
                    icon = Icons.Rounded.Key,
                    tag = "readiness_apikey_chip",
                    onClick = onOpenApiCorner
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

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

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (liveState.phase == EnginePhase.PLANNING || liveState.phase == EnginePhase.NORMALIZING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = ArcCyan,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = liveState.statusDetail,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (liveState.phase == EnginePhase.ERROR) CoralError else ArcCyan,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Normalized Tanglish Preview Pill
            AnimatedVisibility(
                visible = liveState.normalizedCommandPreview.isNotBlank() &&
                    !liveState.normalizedCommandPreview.equals(liveState.lastCommand, ignoreCase = true)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = PanelElevated,
                    border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.35f)),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Translate, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(15.dp))
                        Text(
                            text = "[${liveState.detectedLanguage.uppercase()}] → ${liveState.normalizedCommandPreview}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            // Numbered Voice / UI Disambiguation Card (1..5 options)
            AnimatedVisibility(visible = liveState.pendingDisambiguation != null) {
                liveState.pendingDisambiguation?.let { pending ->
                    Spacer(modifier = Modifier.height(12.dp))
                    DisambiguationChoiceCard(
                        state = pending,
                        onSelectOption = onSelectDisambiguationOption,
                        onCancel = onCancelDisambiguation
                    )
                }
            }

            // Visible Pause/Resume + Stop Button whenever a multi-step task or voice session is running
            AnimatedVisibility(visible = liveState.isTaskRunning) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = if (liveState.isPaused) onResumeTask else onPauseTask,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(52.dp).testTag("pause_resume_task_button")
                    ) {
                        Icon(
                            if (liveState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (liveState.isPaused) "Resume" else "Pause")
                    }

                    Button(
                        onClick = onStopCurrentTask,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CoralError,
                            contentColor = VoidObsidian
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("stop_task_button")
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("STOP (OR SAY \"STOP/NILLU\")", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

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

            Spacer(modifier = Modifier.height(14.dp))

            // Quick Text Command Bar (supports English, Tamil & Tanglish)
            OutlinedTextField(
                value = quickCommand,
                onValueChange = { quickCommand = it },
                placeholder = {
                    Text(
                        text = "English / தமிழ் / Tanglish (e.g. \"Instagram-la cricket search pannu\")",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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

            // Quick Prompt Suggestions (English & Tanglish universal tasks)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "Instagram-la cricket search pannu",
                    "Appa-ku call pannu",
                    "Photos open panni beach thedu",
                    "Open YouTube",
                    "Flashlight on",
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

            if (activeKey == null || settings.useLocalLlmFallback) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = when (localLlmStatus) {
                        is LocalLlmStatus.Ready -> "Local LLM (${localLlmStatus.modelName}) loaded • Unloads after 60s idle. Small model is less accurate than cloud API for complex screen tasks."
                        is LocalLlmStatus.Generating -> "Local LLM (${localLlmStatus.modelName}) generating..."
                        is LocalLlmStatus.Loading -> "Loading local LLM (${localLlmStatus.modelName})..."
                        else -> "Offline fallback ready. Small local model is less accurate than cloud APIs for complex multi-step UI tasks."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Readable Error Box with Copy Button
            if (liveState.lastError != null) {
                Spacer(modifier = Modifier.height(14.dp))
                ReadableErrorBox(
                    errorText = liveState.lastError,
                    onCopy = { clipboard.setText(AnnotatedString(liveState.lastError)) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Per-Task Step Log + Telemetry
            AnimatedVisibility(
                visible = liveState.lastCommand.isNotBlank() || liveState.taskSteps.isNotEmpty()
            ) {
                ExecutionTelemetryCard(liveState = liveState)
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DisambiguationChoiceCard(
    state: PendingDisambiguationState,
    onSelectOption: (Int) -> Unit,
    onCancel: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PanelSurface),
        border = BorderStroke(1.dp, AmberWarning),
        modifier = Modifier.fillMaxWidth().testTag("console_disambiguation_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "SELECT OPTION (${state.kind.name}) — SAY \"1..${state.options.size}\" OR TAP",
                style = MaterialTheme.typography.labelMedium,
                color = AmberWarning
            )
            Text(
                text = state.prompt,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.options.forEachIndexed { idx, option ->
                    FilterChip(
                        selected = false,
                        onClick = { onSelectOption(idx) },
                        label = {
                            val sub = if (option.detail.isNotBlank()) " (${option.detail})" else ""
                            Text("${option.index}. ${option.label}$sub", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = PanelElevated,
                            labelColor = ArcCyan
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("disambig_option_${option.index}")
                    )
                }
            }
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Cancel / Vendam")
            }
        }
    }
}

@Composable
private fun OnboardingChecklistCard(
    readiness: SystemReadiness,
    onRequestPermissions: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PanelSurface),
        border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "JARVIS PERMISSION ONBOARDING",
                    style = MaterialTheme.typography.labelMedium,
                    color = ArcCyan
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss onboarding", tint = TextMuted)
                }
            }
            OnboardingStepRow("Microphone & Calls & Notifications", readiness.hasMicPermission && readiness.hasNotificationPermission, "Grant", onRequestPermissions)
            OnboardingStepRow("Screen Control (Accessibility Service)", readiness.accessibilityEnabled, "Enable", onOpenAccessibilitySettings)
            OnboardingStepRow("Display Over Apps (Overlay)", readiness.hasOverlayPermission, "Allow", onOpenOverlaySettings)
            OnboardingStepRow("Unrestricted Battery (Screen-Off Wake)", readiness.isBatteryOptimizationIgnored, "Exempt", onRequestBatteryExemption)
        }
    }
}

@Composable
private fun OnboardingStepRow(
    label: String,
    done: Boolean,
    actionLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = if (done) EmeraldActive else AmberWarning,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (done) TextSecondary else MaterialTheme.colorScheme.onSurface
            )
        }
        if (!done) {
            FilledTonalButton(
                onClick = onClick,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = PanelElevated, contentColor = ArcCyan),
                modifier = Modifier.height(36.dp)
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ReadableErrorBox(
    errorText: String,
    onCopy: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CoralError.copy(alpha = 0.12f)),
        border = BorderStroke(1.dp, CoralError.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().testTag("home_error_box")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = CoralError, modifier = Modifier.size(18.dp))
                    Text("LAST ERROR", style = MaterialTheme.typography.labelMedium, color = CoralError)
                }
                IconButton(onClick = onCopy, modifier = Modifier.size(40.dp).testTag("copy_home_error_button")) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy error", tint = CoralError, modifier = Modifier.size(18.dp))
                }
            }
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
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
                val engineLabel = buildString {
                    append(liveState.lastEngineUsed.ifBlank { "TASK STEPS" })
                    if (liveState.lastModelUsed.isNotBlank()) append(" (${liveState.lastModelUsed})")
                }
                Text(
                    text = engineLabel.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = ArcCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = liveState.screenAnalysisLayer.ifBlank {
                        if (liveState.usedScreenshotFallback) "LAYER 3 (VISION)" else "${liveState.taskSteps.size} STEPS"
                    }.uppercase(),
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
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = liveState.lastSpokenReply,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }

            if (liveState.taskSteps.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                liveState.taskSteps.forEach { step: TaskStepEntry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (step.succeeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = if (step.succeeded) EmeraldActive else CoralError,
                            modifier = Modifier.size(16.dp).padding(top = 2.dp)
                        )
                        Text(
                            text = "S${step.stepNumber} [${step.engine}]: ${step.summary}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
