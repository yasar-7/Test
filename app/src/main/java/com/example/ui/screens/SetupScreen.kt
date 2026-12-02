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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.prefs.JarvisSettings
import com.example.ui.SystemReadiness
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.EmeraldActive
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.PanelSurface
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidObsidian
import kotlin.math.roundToInt

@Composable
fun SetupScreen(
    readiness: SystemReadiness,
    settings: JarvisSettings,
    cachedAppCount: Int,
    onRequestPermissions: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onWakeSensitivityChange: (Float) -> Unit,
    onPreferOfflineSpeechChange: (Boolean) -> Unit,
    onSpeakResponsesChange: (Boolean) -> Unit,
    onTtsRateChange: (Float) -> Unit,
    onMaxStepsChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val memStats = remember {
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        usedMb to maxMb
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Engine & Setup",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Configure screen-off wake detection, Accessibility control, and 4GB RAM tuning",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            // Setup Checklist Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "SYSTEM PERMISSIONS",
                        style = MaterialTheme.typography.labelMedium,
                        color = ArcCyan
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    SetupActionRow(
                        title = "Microphone & Foreground Alerts",
                        subtitle = if (readiness.hasMicPermission && readiness.hasNotificationPermission) {
                            "Granted for Hey Jarvis wake engine"
                        } else {
                            "Tap to grant RECORD_AUDIO & notifications"
                        },
                        icon = Icons.Rounded.Mic,
                        completed = readiness.hasMicPermission && readiness.hasNotificationPermission,
                        tag = "setup_permissions_row",
                        onClick = onRequestPermissions
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SetupActionRow(
                        title = "Jarvis Screen Control (Accessibility)",
                        subtitle = if (readiness.accessibilityEnabled) {
                            "Connected • Reads node tree & performs gestures"
                        } else {
                            "Tap to open Android Accessibility Settings"
                        },
                        icon = Icons.Rounded.AccessibilityNew,
                        completed = readiness.accessibilityEnabled,
                        tag = "setup_accessibility_row",
                        onClick = onOpenAccessibilitySettings
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SetupActionRow(
                        title = "Screen-Off Battery Exemption",
                        subtitle = "Set Jarvis to Unrestricted so wake word survives Doze",
                        icon = Icons.Rounded.BatterySaver,
                        completed = false,
                        showStatusDot = false,
                        tag = "setup_battery_row",
                        onClick = onOpenBatterySettings
                    )
                }
            }

            // Voice & Engine Tuning Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = ArcCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "VOICE & PLANNER TUNING",
                            style = MaterialTheme.typography.labelMedium,
                            color = ArcCyan
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Wake VAD Sensitivity (${(settings.wakeSensitivity * 100).roundToInt()}%)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Slider(
                        value = settings.wakeSensitivity,
                        onValueChange = onWakeSensitivityChange,
                        valueRange = 0.1f..0.95f,
                        colors = SliderDefaults.colors(
                            thumbColor = ArcCyan,
                            activeTrackColor = ArcCyan
                        ),
                        modifier = Modifier.testTag("wake_sensitivity_slider")
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    SettingToggleRow(
                        title = "Spoken Replies & Greeting",
                        subtitle = "Play chime and speak \"I hear you, boss\"",
                        checked = settings.speakResponses,
                        tag = "speak_responses_switch",
                        onCheckedChange = onSpeakResponsesChange
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SettingToggleRow(
                        title = "Prefer On-Device SpeechRecognizer",
                        subtitle = "Use offline speech packs when installed",
                        checked = settings.preferOfflineSpeech,
                        tag = "prefer_offline_speech_switch",
                        onCheckedChange = onPreferOfflineSpeechChange
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "TTS Speech Rate (${String.format("%.2fx", settings.ttsRate)})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Slider(
                        value = settings.ttsRate,
                        onValueChange = onTtsRateChange,
                        valueRange = 0.75f..1.45f,
                        colors = SliderDefaults.colors(
                            thumbColor = ArcCyan,
                            activeTrackColor = ArcCyan
                        ),
                        modifier = Modifier.testTag("tts_rate_slider")
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "Max Multi-Step Actions (${settings.maxStepsPerCommand} steps)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Slider(
                        value = settings.maxStepsPerCommand.toFloat(),
                        onValueChange = { onMaxStepsChange(it.roundToInt()) },
                        valueRange = 1f..5f,
                        steps = 3,
                        colors = SliderDefaults.colors(
                            thumbColor = ArcCyan,
                            activeTrackColor = ArcCyan
                        ),
                        modifier = Modifier.testTag("max_steps_slider")
                    )
                }
            }

            // 4GB RAM Telemetry Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = EmeraldActive,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "4GB RAM OPTIMIZATION PROFILE",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldActive
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Heap Usage: ${memStats.first} MB / ${memStats.second} MB max\n" +
                            "Audio Buffer: 1 KB (16kHz mono 512-sample VAD)\n" +
                            "Node Tree Budget: 65 clickable nodes max • $cachedAppCount apps cached\n" +
                            "Screenshots: Disabled unless node tree is empty",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SetupActionRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    completed: Boolean,
    showStatusDot: Boolean = true,
    tag: String,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = PanelElevated),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (completed) EmeraldActive else ArcCyan,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
            if (showStatusDot) {
                Icon(
                    imageVector = if (completed) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                    contentDescription = if (completed) "Enabled" else "Action needed",
                    tint = if (completed) EmeraldActive else AmberWarning,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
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
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = VoidObsidian,
                checkedTrackColor = ArcCyan
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}
