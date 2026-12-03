package com.example.ui.screens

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
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import com.example.ai.CloudCallLogEntry
import com.example.ai.KeyTestResult
import com.example.ai.QueuedCloudCommand
import com.example.ai.ScreenSnapshot
import com.example.ai.SecondOpenReport
import com.example.ai.TanglishTestOutcome
import com.example.data.local.CommandLogEntity
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.VoiceLanguageMode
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
    missingTtsLocale: String?,
    keyTestResults: List<KeyTestResult>,
    isTestingAllKeys: Boolean,
    secondOpenReport: SecondOpenReport?,
    isSimulatingSecondOpen: Boolean,
    tanglishTestOutcomes: List<TanglishTestOutcome>,
    cloudCallLedger: List<CloudCallLogEntry>,
    queuedRetryCommands: List<QueuedCloudCommand>,
    onResetQuotaCounters: () -> Unit,
    onTestAllKeys: () -> Unit,
    onSimulateSecondOpen: () -> Unit,
    onRunTanglishTests: () -> Unit,
    onInstallTtsData: () -> Unit,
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
    onSkipAskStrongMatchChange: (Boolean) -> Unit,
    onVoiceLanguageModeChange: (VoiceLanguageMode) -> Unit,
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
                text = "Diagnostics (Second-Open, All-Key Test, 7 Tanglish Tests), last 100 command logs, voice & safety controls.",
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
                    keyTestResults = keyTestResults,
                    isTestingAllKeys = isTestingAllKeys,
                    secondOpenReport = secondOpenReport,
                    isSimulatingSecondOpen = isSimulatingSecondOpen,
                    tanglishTestOutcomes = tanglishTestOutcomes,
                    cloudCallLedger = cloudCallLedger,
                    queuedRetryCommands = queuedRetryCommands,
                    onResetQuotaCounters = onResetQuotaCounters,
                    onTestAllKeys = onTestAllKeys,
                    onSimulateSecondOpen = onSimulateSecondOpen,
                    onRunTanglishTests = onRunTanglishTests,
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
                    missingTtsLocale = missingTtsLocale,
                    onInstallTtsData = onInstallTtsData,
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
                    onSkipAskStrongMatchChange = onSkipAskStrongMatchChange,
                    onVoiceLanguageModeChange = onVoiceLanguageModeChange,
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
    keyTestResults: List<KeyTestResult>,
    isTestingAllKeys: Boolean,
    secondOpenReport: SecondOpenReport?,
    isSimulatingSecondOpen: Boolean,
    tanglishTestOutcomes: List<TanglishTestOutcome>,
    cloudCallLedger: List<CloudCallLogEntry>,
    queuedRetryCommands: List<QueuedCloudCommand>,
    onResetQuotaCounters: () -> Unit,
    onTestAllKeys: () -> Unit,
    onSimulateSecondOpen: () -> Unit,
    onRunTanglishTests: () -> Unit,
    onCaptureScreenNow: () -> Unit,
    onClearHistory: () -> Unit,
    onCopyAllLogs: () -> Unit,
    onExportAllLogs: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Diagnostics Suite Card (Part 7: Test all keys, Simulate second open, 7 Tanglish Tests)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SELF-TEST & SECOND-OPEN DIAGNOSTICS", style = MaterialTheme.typography.labelMedium, color = ArcCyan)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onTestAllKeys,
                            enabled = !isTestingAllKeys,
                            colors = ButtonDefaults.buttonColors(containerColor = PanelElevated, contentColor = ArcCyan),
                            border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.4f)),
                            modifier = Modifier.weight(1f).height(44.dp).testTag("debug_test_all_keys_button")
                        ) {
                            if (isTestingAllKeys) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), color = ArcCyan, strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test all keys", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        Button(
                            onClick = onSimulateSecondOpen,
                            enabled = !isSimulatingSecondOpen,
                            colors = ButtonDefaults.buttonColors(containerColor = PanelElevated, contentColor = EmeraldActive),
                            border = BorderStroke(1.dp, EmeraldActive.copy(alpha = 0.4f)),
                            modifier = Modifier.weight(1f).height(44.dp).testTag("debug_simulate_second_open_button")
                        ) {
                            if (isSimulatingSecondOpen) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), color = EmeraldActive, strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Simulate 2nd open", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    OutlinedButton(
                        onClick = onRunTanglishTests,
                        modifier = Modifier.fillMaxWidth().height(44.dp).testTag("run_tanglish_tests_button")
                    ) {
                        Icon(Icons.Rounded.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Run 7 Tanglish Built-In Tests")
                    }

                    if (keyTestResults.isNotEmpty()) {
                        Surface(shape = RoundedCornerShape(10.dp), color = PanelElevated, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Key Health Check:", style = MaterialTheme.typography.labelSmall, color = ArcCyan)
                                keyTestResults.forEach { res ->
                                    Text(
                                        text = "${if (res.passed) "✓" else "✗"} ${res.keyLabel} (${res.providerLabel}): ${res.detail}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (res.passed) EmeraldActive else CoralError
                                    )
                                }
                            }
                        }
                    }

                    if (secondOpenReport != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = PanelElevated,
                            border = BorderStroke(1.dp, if (secondOpenReport.succeeded) EmeraldActive.copy(alpha = 0.5f) else CoralError.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (secondOpenReport.succeeded) "SECOND-OPEN SIMULATION PASSED (${secondOpenReport.latencyMs}ms)" else "SECOND-OPEN SIMULATION FAILED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (secondOpenReport.succeeded) EmeraldActive else CoralError
                                )
                                secondOpenReport.steps.forEach { st ->
                                    Text(st, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                }
                                if (secondOpenReport.detail.isNotBlank()) {
                                    Text(
                                        text = secondOpenReport.detail.take(360),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMuted
                                    )
                                }
                            }
                        }
                    }

                    if (tanglishTestOutcomes.isNotEmpty()) {
                        val passedCount = tanglishTestOutcomes.count { it.passed }
                        Surface(shape = RoundedCornerShape(10.dp), color = PanelElevated, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "TANGLISH SUITE: $passedCount / ${tanglishTestOutcomes.size} PASSED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (passedCount == tanglishTestOutcomes.size) EmeraldActive else AmberWarning
                                )
                                tanglishTestOutcomes.forEach { out ->
                                    Text(
                                        text = "${if (out.passed) "✓" else "✗"} \"${out.input}\" ${out.detail}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (out.passed) EmeraldActive else CoralError
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Cloud Call Ledger & Queued Auto-Retries + Reset counters
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth().testTag("cloud_call_ledger_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CLOUD CALL LEDGER (${cloudCallLedger.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = ArcCyan
                        )
                        OutlinedButton(
                            onClick = onResetQuotaCounters,
                            modifier = Modifier.height(40.dp).testTag("reset_quota_counters_button")
                        ) {
                            Text("Reset counters")
                        }
                    }

                    if (queuedRetryCommands.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AmberWarning.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "QUEUED AUTO-RETRIES (${queuedRetryCommands.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberWarning
                                )
                                val now = System.currentTimeMillis()
                                queuedRetryCommands.forEach { q ->
                                    val waitSec = ((q.nextRetryAtMs - now) / 1000L).coerceAtLeast(1L)
                                    Text(
                                        text = "• \"${q.commandText}\" (auto-retry in ${waitSec}s)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    if (cloudCallLedger.isEmpty()) {
                        Text(
                            text = "No cloud calls recorded yet — Tier 0 Rules & Tier 1 Templates handled commands locally.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    } else {
                        cloudCallLedger.take(20).forEach { entry ->
                            val statusColor = when {
                                entry.status == "OK" -> EmeraldActive
                                entry.status.contains("429") || entry.status.contains("Limit") -> AmberWarning
                                else -> CoralError
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = PanelElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${entry.keyLabel} • ${entry.modelId}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = entry.status,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColor
                                        )
                                    }
                                    Text(
                                        text = "${fmt.format(Date(entry.timestampMs))} • ${entry.totalTokens} tok (${entry.tokensIn}in/${entry.tokensOut}out) • ${entry.latencyMs}ms • Rem: ${entry.remainingRpm} RPM / ${entry.remainingRpd} RPD",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Export / Copy All / Clear
        item {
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
        }

        // Current Live Screen Filtered Node Tree Card
        item {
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
        }

        // Last 100 Command Logs with Raw ASR + Lang, Normalized Text, Plan JSON, Key/Model, Candidates & Step Timeline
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
                                text = "${fmt.format(Date(log.timestamp))} • ${log.durationMs}ms • [${log.detectedLanguage}]",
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
                        text = buildString {
                            append(log.engineUsed.ifBlank { "Engine" })
                            if (log.keyUsedLabel.isNotBlank()) append(" • Key: ${log.keyUsedLabel}")
                            if (log.modelUsed.isNotBlank()) append(" (${log.modelUsed})")
                            append(" • ${log.activePackage}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = ArcCyan
                    )

                    if (!log.errorMessage.isNullOrBlank()) {
                        Text(log.errorMessage, style = MaterialTheme.typography.bodySmall, color = CoralError)
                    }

                    if (expanded) {
                        if (log.rawRecognizedText.isNotBlank() || log.normalizedText.isNotBlank()) {
                            DebugPayloadBlock(
                                title = "ASR & Tanglish Normalization (${log.detectedLanguage})",
                                body = "Raw: ${log.rawRecognizedText}\nNormalized: ${log.normalizedText}"
                            ) {
                                clipboard.setText(AnnotatedString("${log.rawRecognizedText} -> ${log.normalizedText}"))
                            }
                        }
                        DebugPayloadBlock("Candidates & User Choice", "${log.candidatesSummary}\nChoice: ${log.userChoice}".trim()) {
                            clipboard.setText(AnnotatedString("${log.candidatesSummary}\n${log.userChoice}"))
                        }
                        DebugPayloadBlock("Step Timeline", log.stepTimelineText.ifBlank { log.stepResultsText }) {
                            clipboard.setText(AnnotatedString(log.stepTimelineText.ifBlank { log.stepResultsText }))
                        }
                        DebugPayloadBlock("Plan JSON", log.planJson.ifBlank { log.actionsJson }) {
                            clipboard.setText(AnnotatedString(log.planJson.ifBlank { log.actionsJson }))
                        }
                        DebugPayloadBlock("Filtered Node Tree", log.filteredNodeTree) {
                            clipboard.setText(AnnotatedString(log.filteredNodeTree))
                        }
                        DebugPayloadBlock("Prompt JSON Sent", log.sentPromptJson) {
                            clipboard.setText(AnnotatedString(log.sentPromptJson))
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
    if (body.isBlank() || body == "Choice:") return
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
    missingTtsLocale: String?,
    onInstallTtsData: () -> Unit,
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
    onSkipAskStrongMatchChange: (Boolean) -> Unit,
    onVoiceLanguageModeChange: (VoiceLanguageMode) -> Unit,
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
                    Text("SAFETY & DISAMBIGUATION", style = MaterialTheme.typography.labelMedium, color = AmberWarning)
                }
                SettingsToggle(
                    title = "Confirm calls, messages, deletes & purchases",
                    subtitle = "Asks \"Should I send this?\" / \"Anuppattuma boss?\" before executing sensitive actions",
                    checked = settings.confirmSensitiveActions,
                    tag = "confirm_sensitive_switch",
                    onCheckedChange = onConfirmSensitiveChange
                )
                SettingsToggle(
                    title = "Skip prompt for Trusted contacts & apps",
                    subtitle = "Bypass confirmation when target contact or app is marked Trusted",
                    checked = settings.skipConfirmForTrusted,
                    tag = "skip_trusted_switch",
                    onCheckedChange = onSkipConfirmTrustedChange
                )
                SettingsToggle(
                    title = "Skip asking when 1 strong match (>0.85)",
                    subtitle = "Automatically act without numbered disambiguation when a single match has high confidence",
                    checked = settings.skipAskStrongMatch,
                    tag = "skip_ask_strong_match_switch",
                    onCheckedChange = onSkipAskStrongMatchChange
                )
                SettingsToggle(
                    title = "Offline-First Simple Rules",
                    subtitle = "Run simple single actions (open app, flashlight, call/SMS, volume) locally without cloud latency",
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

        // Language & Voice Tuning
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
                    Text("VOICE, LANGUAGE & LOOP TUNING", style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                }

                Text("Voice Recognition Language Mode:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VoiceLanguageMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.voiceLanguageMode == mode,
                            onClick = { onVoiceLanguageModeChange(mode) },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ArcCyan,
                                selectedLabelColor = VoidObsidian,
                                containerColor = PanelElevated,
                                labelColor = TextSecondary
                            )
                        )
                    }
                }

                if (missingTtsLocale != null) {
                    OutlinedButton(
                        onClick = onInstallTtsData,
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Download Missing $missingTtsLocale TTS Voice Pack")
                    }
                } else {
                    OutlinedButton(
                        onClick = onInstallTtsData,
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    ) {
                        Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Manage System TTS Voice Packs")
                    }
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
                    title = "Spoken Replies & Continuous Follow-up",
                    subtitle = "Speak \"I hear you boss\" on wake & listen 8s for \"Next boss?\" after finishing",
                    checked = settings.speakResponses,
                    tag = "speak_responses_switch",
                    onCheckedChange = onSpeakResponsesChange
                )
                SettingsToggle(
                    title = "Prefer On-Device Speech Recognition",
                    subtitle = "Falls back automatically to online ASR if offline pack isn't available",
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
                        "Language Mode: ${settings.voiceLanguageMode.label} • Max Steps: ${settings.maxStepsPerCommand}\n" +
                        "OkHttp shared pool (10s/15s planning/60s default/120s vision); local LLM unloads after 60s.",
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
