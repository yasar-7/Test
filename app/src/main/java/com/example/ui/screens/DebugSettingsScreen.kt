package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.ScreenSnapshot
import com.example.data.local.CommandLogEntity
import com.example.data.prefs.JarvisSettings
import com.example.ui.SystemReadiness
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DebugSettingsScreen(
    snapshot: ScreenSnapshot?,
    commandLogs: List<CommandLogEntity>,
    readiness: SystemReadiness,
    settings: JarvisSettings,
    cachedAppCount: Int,
    onCaptureScreenNow: () -> Unit,
    onClearHistory: () -> Unit,
    onCopyAllLogs: () -> Unit,
    onExportAllLogs: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenWriteSettings: () -> Unit,
    onOpenDndSettings: () -> Unit,
    onOfflineFirstChange: (Boolean) -> Unit,
    onOfflineOnlyChange: (Boolean) -> Unit,
    onConfirmSensitiveChange: (Boolean) -> Unit,
    onSkipConfirmTrustedChange: (Boolean) -> Unit,
    onWakeSensitivityChange: (Float) -> Unit,
    onPreferOfflineSpeechChange: (Boolean) -> Unit,
    onSpeakResponsesChange: (Boolean) -> Unit,
    onTtsRateChange: (Float) -> Unit,
    onMaxStepsChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Text(
                text = "Debug & Settings",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Inspect last 100 LLM prompts/trees/results, safety prompts, and onboarding permissions.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedSubTab == 0,
                    onClick = { selectedSubTab = 0 },
                    label = { Text("Debug Logs (${commandLogs.size})", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan,
                        selectedLabelColor = VoidObsidian,
                        selectedLeadingIconColor = VoidObsidian,
                        containerColor = PanelSurface,
                        labelColor = TextSecondary
                    ),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("debug_subtab_logs")
                )
                FilterChip(
                    selected = selectedSubTab == 1,
                    onClick = { selectedSubTab = 1 },
                    label = { Text("Settings & Perms", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan,
                        selectedLabelColor = VoidObsidian,
                        selectedLeadingIconColor = VoidObsidian,
                        containerColor = PanelSurface,
                        labelColor = TextSecondary
                    ),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("debug_subtab_settings")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (selectedSubTab == 0) {
                DebugLogsTab(
                    snapshot = snapshot,
                    commandLogs = commandLogs,
                    onCaptureScreenNow = onCaptureScreenNow,
                    onClearHistory = onClearHistory,
                    onCopyAllLogs = onCopyAllLogs,
                    onExportAllLogs = onExportAllLogs
                )
            } else {
                SettingsAndOnboardingTab(
                    readiness = readiness,
                    settings = settings,
                    cachedAppCount = cachedAppCount,
                    onRequestPermissions = onRequestPermissions,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onOpenOverlaySettings = onOpenOverlaySettings,
                    onRequestBatteryExemption = onRequestBatteryExemption,
                    onOpenWriteSettings = onOpenWriteSettings,
                    onOpenDndSettings = onOpenDndSettings,
                    onOfflineFirstChange = onOfflineFirstChange,
                    onOfflineOnlyChange = onOfflineOnlyChange,
                    onConfirmSensitiveChange = onConfirmSensitiveChange,
                    onSkipConfirmTrustedChange = onSkipConfirmTrustedChange,
                    onWakeSensitivityChange = onWakeSensitivityChange,
                    onPreferOfflineSpeechChange = onPreferOfflineSpeechChange,
                    onSpeakResponsesChange = onSpeakResponsesChange,
                    onTtsRateChange = onTtsRateChange,
                    onMaxStepsChange = onMaxStepsChange
                )
            }
        }
    }
}

@Composable
private fun DebugLogsTab(
    snapshot: ScreenSnapshot?,
    commandLogs: List<CommandLogEntity>,
    onCaptureScreenNow: () -> Unit,
    onClearHistory: () -> Unit,
    onCopyAllLogs: () -> Unit,
    onExportAllLogs: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onCopyAllLogs,
                colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = VoidObsidian),
                modifier = Modifier.weight(1f).height(48.dp).testTag("copy_all_logs_button")
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy All")
            }
            OutlinedButton(
                onClick = onExportAllLogs,
                modifier = Modifier.weight(1f).height(48.dp).testTag("export_logs_button")
            ) {
                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Export")
            }
            if (commandLogs.isNotEmpty()) {
                IconButton(
                    onClick = onClearHistory,
                    modifier = Modifier.size(48.dp).testTag("clear_logs_button")
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear logs", tint = CoralError)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Current Live Screen Filtered Node Tree Card
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LIVE NODE TREE (${snapshot?.elements?.size ?: 0} nodes)",
                        style = MaterialTheme.typography.labelMedium,
                        color = ArcCyan
                    )
                    Row {
                        if (snapshot != null) {
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(snapshot.toCompactPrompt())) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy node tree", tint = ArcCyan, modifier = Modifier.size(16.dp))
                            }
                        }
                        IconButton(
                            onClick = onCaptureScreenNow,
                            modifier = Modifier.size(36.dp).testTag("capture_live_nodes_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Capture screen nodes", tint = ArcCyan, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Text(
                    text = snapshot?.toCompactPrompt() ?: "No screen snapshot captured yet. Tap Refresh or run a command.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(commandLogs, key = { it.id }) { log ->
                var expanded by rememberSaveable(log.id) { mutableStateOf(false) }
                Card(
                    onClick = { expanded = !expanded },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelSurface),
                    border = BorderStroke(1.dp, if (log.succeeded) GlassBorder else CoralError.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    imageVector = if (log.succeeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (log.succeeded) EmeraldActive else CoralError,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "${fmt.format(Date(log.timestamp))} • ${log.durationMs}ms",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextMuted
                                )
                            }
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (expanded) "Collapse" else "Expand",
                                tint = TextSecondary
                            )
                        }

                        Text(log.commandText, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            text = "${log.engineUsed.ifBlank { "Engine" }} • ${log.activePackage}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ArcCyan
                        )

                        if (!log.errorMessage.isNullOrBlank()) {
                            Text(log.errorMessage, style = MaterialTheme.typography.bodySmall, color = CoralError)
                        }

                        if (expanded) {
                            DebugPayloadBlock("Filtered Node Tree", log.filteredNodeTree) {
                                clipboard.setText(AnnotatedString(log.filteredNodeTree))
                            }
                            DebugPayloadBlock("JSON Sent to LLM", log.sentPromptJson) {
                                clipboard.setText(AnnotatedString(log.sentPromptJson))
                            }
                            DebugPayloadBlock("Action JSON Received", log.actionsJson) {
                                clipboard.setText(AnnotatedString(log.actionsJson))
                            }
                            DebugPayloadBlock("Step Results", log.stepResultsText) {
                                clipboard.setText(AnnotatedString(log.stepResultsText))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DebugPayloadBlock(
    title: String,
    body: String,
    onCopy: () -> Unit
) {
    if (body.isBlank()) return
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = PanelElevated,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                IconButton(onClick = onCopy, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy $title", tint = ArcCyan, modifier = Modifier.size(15.dp))
                }
            }
            Text(
                text = body.take(1600),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun SettingsAndOnboardingTab(
    readiness: SystemReadiness,
    settings: JarvisSettings,
    cachedAppCount: Int,
    onRequestPermissions: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenWriteSettings: () -> Unit,
    onOpenDndSettings: () -> Unit,
    onOfflineFirstChange: (Boolean) -> Unit,
    onOfflineOnlyChange: (Boolean) -> Unit,
    onConfirmSensitiveChange: (Boolean) -> Unit,
    onSkipConfirmTrustedChange: (Boolean) -> Unit,
    onWakeSensitivityChange: (Float) -> Unit,
    onPreferOfflineSpeechChange: (Boolean) -> Unit,
    onSpeakResponsesChange: (Boolean) -> Unit,
    onTtsRateChange: (Float) -> Unit,
    onMaxStepsChange: (Int) -> Unit
) {
    val memStats = remember {
        val rt = Runtime.getRuntime()
        ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)) to (rt.maxMemory() / (1024 * 1024))
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Safety & Confirmations Card
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Security, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("SAFETY CONFIRMATIONS", style = MaterialTheme.typography.labelMedium, color = AmberWarning)
                }
                SettingsToggle(
                    title = "Confirm calls, messages, deletes & purchases",
                    subtitle = "Jarvis asks \"Should I send this?\" by voice before executing sensitive actions",
                    checked = settings.confirmSensitiveActions,
                    tag = "confirm_sensitive_switch",
                    onCheckedChange = onConfirmSensitiveChange
                )
                SettingsToggle(
                    title = "Skip prompt for Trusted contacts & apps",
                    subtitle = "Bypass voice confirmation when target contact alias or foreground app is marked Trusted",
                    checked = settings.skipConfirmForTrusted,
                    tag = "skip_trusted_switch",
                    onCheckedChange = onSkipConfirmTrustedChange
                )
                SettingsToggle(
                    title = "Offline-First Rule Engine",
                    subtitle = "Route simple commands (open app, calls, messages, flashlight, scroll) locally without internet",
                    checked = settings.offlineFirstMode,
                    tag = "offline_first_switch",
                    onCheckedChange = onOfflineFirstChange
                )
                SettingsToggle(
                    title = "100% Offline Mode",
                    subtitle = "Disable all cloud API calls and run strictly on Rules + Local LiteRT-LM",
                    checked = settings.offlineOnlyMode,
                    tag = "offline_only_switch",
                    onCheckedChange = onOfflineOnlyChange
                )
            }
        }

        // Voice & Multi-Step Tuning
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("VOICE & LOOP TUNING", style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                }
                Text("Wake Sensitivity (${(settings.wakeSensitivity * 100).roundToInt()}%)", style = MaterialTheme.typography.titleMedium)
                Slider(
                    value = settings.wakeSensitivity,
                    onValueChange = onWakeSensitivityChange,
                    valueRange = 0.1f..0.95f,
                    colors = SliderDefaults.colors(thumbColor = ArcCyan, activeTrackColor = ArcCyan)
                )
                Text("Max Screen Loop Steps (${settings.maxStepsPerCommand} / 15)", style = MaterialTheme.typography.titleMedium)
                Slider(
                    value = settings.maxStepsPerCommand.toFloat(),
                    onValueChange = { onMaxStepsChange(it.roundToInt()) },
                    valueRange = 1f..15f,
                    steps = 13,
                    colors = SliderDefaults.colors(thumbColor = ArcCyan, activeTrackColor = ArcCyan)
                )
                Text("TTS Speech Rate (${String.format("%.2fx", settings.ttsRate)})", style = MaterialTheme.typography.titleMedium)
                Slider(
                    value = settings.ttsRate,
                    onValueChange = onTtsRateChange,
                    valueRange = 0.75f..1.45f,
                    colors = SliderDefaults.colors(thumbColor = ArcCyan, activeTrackColor = ArcCyan)
                )
                SettingsToggle(
                    title = "Spoken Replies & Greeting",
                    subtitle = "Speak \"I hear you, boss\" on wake & \"Done boss\" or error details after tasks",
                    checked = settings.speakResponses,
                    tag = "speak_responses_switch",
                    onCheckedChange = onSpeakResponsesChange
                )
                SettingsToggle(
                    title = "Prefer On-Device Speech Recognition",
                    subtitle = "Falls back automatically if offline Android voice pack isn't installed",
                    checked = settings.preferOfflineSpeech,
                    tag = "prefer_offline_speech_switch",
                    onCheckedChange = onPreferOfflineSpeechChange
                )
            }
        }

        // Complete Onboarding Permissions Checklist
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("PERMISSIONS & RELIABILITY", style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                PermissionActionRow("Microphone & Notifications", "Required for Hey Jarvis & persistent alert", Icons.Rounded.Mic, readiness.hasMicPermission && readiness.hasNotificationPermission, onRequestPermissions)
                PermissionActionRow("Calls & Contacts", "Required for direct calling & Contact lookup", Icons.Rounded.Call, readiness.hasPhonePermissions, onRequestPermissions)
                PermissionActionRow("Accessibility Service", "Reads compact UI tree & performs taps/typing", Icons.Rounded.AccessibilityNew, readiness.accessibilityEnabled, onOpenAccessibilitySettings)
                PermissionActionRow("Display Over Other Apps", "Keeps overlay & screen actions responsive", Icons.Rounded.Layers, readiness.hasOverlayPermission, onOpenOverlaySettings)
                PermissionActionRow("Battery Optimization Exempt", "Keeps wake service alive when screen is off", Icons.Rounded.BatterySaver, readiness.isBatteryOptimizationIgnored, onRequestBatteryExemption)
                PermissionActionRow("Modify System Settings", "Voice brightness adjustment", Icons.Rounded.Brightness6, readiness.canWriteSettings, onOpenWriteSettings)
                PermissionActionRow("Do Not Disturb Access", "Silent / Vibrate / Normal ringer toggle", Icons.Rounded.DoNotDisturbOn, readiness.hasDndPolicyAccess, onOpenDndSettings)
            }
        }

        // Runtime Memory Telemetry
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = EmeraldActive, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("MEMORY & SERVICE PROFILE", style = MaterialTheme.typography.labelMedium, color = EmeraldActive)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Heap Used: ${memStats.first} MB / ${memStats.second} MB max\n" +
                        "Listening Mode: ${settings.listeningMode.title} • Apps Indexed: $cachedAppCount\n" +
                        "Max Loop Steps: ${settings.maxStepsPerCommand} • API Timeout: 120s\n" +
                        "TTS & Mic auto-release on idle; local LLM auto-unloads after 60s.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
private fun PermissionActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    granted: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = PanelElevated),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = if (granted) EmeraldActive else ArcCyan, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                contentDescription = if (granted) "Granted" else "Tap to grant",
                tint = if (granted) EmeraldActive else AmberWarning,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = VoidObsidian, checkedTrackColor = ArcCyan),
            modifier = Modifier.testTag(tag)
        )
    }
}
