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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.prefs.AiProvider
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.ListeningMode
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
import kotlin.math.roundToInt

@Composable
fun SetupScreen(
    readiness: SystemReadiness,
    settings: JarvisSettings,
    cachedAppCount: Int,
    apiKeyStatus: Pair<Boolean, String>?,
    isVerifyingKey: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenWriteSettings: () -> Unit,
    onOpenDndSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSelectListeningMode: (ListeningMode) -> Unit,
    onSaveAndVerifyApiKey: (AiProvider, String, String, String) -> Unit,
    onClearApiKey: () -> Unit,
    onProviderChange: (AiProvider) -> Unit,
    onOfflineFirstChange: (Boolean) -> Unit,
    onOfflineOnlyChange: (Boolean) -> Unit,
    onWakeSensitivityChange: (Float) -> Unit,
    onPreferOfflineSpeechChange: (Boolean) -> Unit,
    onSpeakResponsesChange: (Boolean) -> Unit,
    onTtsRateChange: (Float) -> Unit,
    onMaxStepsChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedProvider by rememberSaveable { mutableStateOf(settings.aiProvider) }
    var apiKeyDraft by rememberSaveable { mutableStateOf(settings.customGeminiApiKey) }
    var modelDraft by rememberSaveable { mutableStateOf(settings.customModelId) }
    var baseUrlDraft by rememberSaveable { mutableStateOf(settings.customBaseUrl) }
    var showApiKey by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(settings.aiProvider) {
        selectedProvider = settings.aiProvider
    }
    LaunchedEffect(settings.customGeminiApiKey) {
        if (apiKeyDraft.isEmpty() && settings.customGeminiApiKey.isNotEmpty()) {
            apiKeyDraft = settings.customGeminiApiKey
        }
    }
    LaunchedEffect(settings.customModelId) {
        if (modelDraft.isEmpty() && settings.customModelId.isNotEmpty()) {
            modelDraft = settings.customModelId
        }
    }
    LaunchedEffect(settings.customBaseUrl) {
        if (baseUrlDraft.isEmpty() && settings.customBaseUrl.isNotEmpty()) {
            baseUrlDraft = settings.customBaseUrl
        }
    }

    val memStats = remember {
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        usedMb to maxMb
    }

    val modelPresets = remember(selectedProvider) {
        when (selectedProvider) {
            AiProvider.GEMINI -> listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro")
            AiProvider.OPENAI -> listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini")
            AiProvider.GROQ -> listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant")
            AiProvider.OPENROUTER -> listOf("google/gemini-2.5-flash", "openai/gpt-4o-mini", "meta-llama/llama-3.3-70b-instruct")
            AiProvider.ANTHROPIC -> listOf("claude-3-5-haiku-latest", "claude-3-7-sonnet-latest")
            AiProvider.CUSTOM -> listOf("gpt-4o-mini", "llama3.2", "qwen2.5:7b")
            AiProvider.AUTO -> listOf("auto", "gemini-2.5-flash", "gpt-4o-mini", "llama-3.3-70b-versatile")
        }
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
                text = "Tune wake-word listening modes, plug in any AI API key, or run the built-in Offline Engine.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            // Listening Modes Card (Eco / Balanced / Pro)
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Hearing,
                            contentDescription = null,
                            tint = ArcCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "WAKE LISTENING MODE",
                            style = MaterialTheme.typography.labelMedium,
                            color = ArcCyan
                        )
                    }

                    ListeningMode.entries.forEach { mode ->
                        val selected = settings.listeningMode == mode
                        val accent = when (mode) {
                            ListeningMode.ECO -> EmeraldActive
                            ListeningMode.BALANCED -> ArcCyan
                            ListeningMode.PRO -> AmberWarning
                        }
                        Card(
                            onClick = { onSelectListeningMode(mode) },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (selected) accent.copy(alpha = 0.14f) else PanelElevated
                            ),
                            border = BorderStroke(1.dp, if (selected) accent else GlassBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("setup_listening_mode_${mode.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = when (mode) {
                                        ListeningMode.ECO -> Icons.Rounded.BatterySaver
                                        ListeningMode.BALANCED -> Icons.Rounded.Hearing
                                        ListeningMode.PRO -> Icons.Rounded.Bolt
                                    },
                                    contentDescription = null,
                                    tint = if (selected) accent else TextSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${mode.title} Mode",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (selected) accent else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = mode.subtitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondary
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Universal AI API Key Injection Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = ArcCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "UNIVERSAL AI API KEY",
                            style = MaterialTheme.typography.labelMedium,
                            color = ArcCyan
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Paste any API key (Gemini, OpenAI, Groq, OpenRouter, Claude, or Custom OpenAI URL). Auto-Detect picks the provider from your key.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Provider Chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AiProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = selectedProvider == provider,
                                onClick = {
                                    selectedProvider = provider
                                    onProviderChange(provider)
                                    if (provider != AiProvider.AUTO && modelDraft.isBlank()) {
                                        modelDraft = provider.defaultModel
                                    }
                                    if (provider == AiProvider.CUSTOM && baseUrlDraft.isBlank()) {
                                        baseUrlDraft = provider.defaultBaseUrl
                                    }
                                },
                                label = { Text(provider.label, style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ArcCyan,
                                    selectedLabelColor = VoidObsidian,
                                    containerColor = PanelElevated,
                                    labelColor = TextSecondary
                                ),
                                modifier = Modifier
                                    .height(40.dp)
                                    .testTag("provider_chip_${provider.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it },
                        label = { Text("API Key (AIza..., sk-..., gsk_..., sk-or-..., sk-ant-...)") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showApiKey = !showApiKey },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                                    tint = TextSecondary
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ArcCyan,
                            unfocusedBorderColor = GlassBorder,
                            focusedContainerColor = PanelElevated,
                            unfocusedContainerColor = PanelElevated
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("universal_api_key_input")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = modelDraft,
                        onValueChange = { modelDraft = it },
                        label = { Text("Model ID (leave blank for ${selectedProvider.defaultModel})") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ArcCyan,
                            unfocusedBorderColor = GlassBorder,
                            focusedContainerColor = PanelElevated,
                            unfocusedContainerColor = PanelElevated
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("model_id_input")
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        modelPresets.forEach { preset ->
                            FilterChip(
                                selected = modelDraft.equals(preset, ignoreCase = true),
                                onClick = { modelDraft = preset },
                                label = { Text(preset, style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ArcCyan,
                                    selectedLabelColor = VoidObsidian,
                                    containerColor = PanelElevated,
                                    labelColor = TextSecondary
                                ),
                                modifier = Modifier.height(38.dp)
                            )
                        }
                    }

                    if (selectedProvider == AiProvider.CUSTOM || baseUrlDraft.isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = baseUrlDraft,
                            onValueChange = { baseUrlDraft = it },
                            label = { Text("Custom OpenAI-Compatible Base URL") },
                            placeholder = { Text("https://api.openai.com/v1") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ArcCyan,
                                unfocusedBorderColor = GlassBorder,
                                focusedContainerColor = PanelElevated,
                                unfocusedContainerColor = PanelElevated
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("custom_base_url_input")
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                onSaveAndVerifyApiKey(selectedProvider, apiKeyDraft, modelDraft, baseUrlDraft)
                            },
                            enabled = !isVerifyingKey,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ArcCyan,
                                contentColor = VoidObsidian
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_verify_api_key_button")
                        ) {
                            if (isVerifyingKey) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = VoidObsidian,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Testing...")
                            } else {
                                Text("Save & Verify Key")
                            }
                        }

                        if (settings.customGeminiApiKey.isNotBlank() || apiKeyDraft.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    apiKeyDraft = ""
                                    modelDraft = ""
                                    baseUrlDraft = ""
                                    selectedProvider = AiProvider.AUTO
                                    onClearApiKey()
                                },
                                border = BorderStroke(1.dp, CoralError.copy(alpha = 0.5f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralError),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("clear_api_key_button")
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear key", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    if (apiKeyStatus != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = apiKeyStatus.second,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (apiKeyStatus.first) EmeraldActive else CoralError
                        )
                    }
                }
            }

            // Offline Small Engine Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = EmeraldActive,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "OFFLINE SUPER ENGINE",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldActive
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    SettingToggleRow(
                        title = "Offline-First Fast Path",
                        subtitle = "Chained commands, 50+ app aliases, Calls, WhatsApp, SMS, Maps, Brightness, Ringer, Alarms & Notes locally",
                        checked = settings.offlineFirstMode,
                        tag = "offline_first_switch",
                        onCheckedChange = onOfflineFirstChange
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SettingToggleRow(
                        title = "100% Offline Mode",
                        subtitle = "Run purely on the built-in Offline Engine without cloud calls",
                        checked = settings.offlineOnlyMode,
                        tag = "offline_only_switch",
                        onCheckedChange = onOfflineOnlyChange
                    )
                }
            }

            // Full Phone Permissions Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "FULL PHONE PERMISSIONS",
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
                        title = "Phone Calls & Contacts",
                        subtitle = if (readiness.hasPhonePermissions) {
                            "Granted • Can call contacts directly by voice"
                        } else {
                            "Tap to grant CALL_PHONE & READ_CONTACTS"
                        },
                        icon = Icons.Rounded.Call,
                        completed = readiness.hasPhonePermissions,
                        tag = "setup_phone_permissions_row",
                        onClick = onRequestPermissions
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SetupActionRow(
                        title = "Jarvis Screen Control (Accessibility)",
                        subtitle = if (readiness.accessibilityEnabled) {
                            "Connected • Tap, type, scroll, lock, screenshot & read screen"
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
                        title = "Modify System Settings (Brightness)",
                        subtitle = if (readiness.canWriteSettings) {
                            "Granted • Voice brightness control unlocked"
                        } else {
                            "Tap to allow Jarvis to adjust screen brightness"
                        },
                        icon = Icons.Rounded.Brightness6,
                        completed = readiness.canWriteSettings,
                        tag = "setup_write_settings_row",
                        onClick = onOpenWriteSettings
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SetupActionRow(
                        title = "Do Not Disturb Access (Ringer Mode)",
                        subtitle = if (readiness.hasDndPolicyAccess) {
                            "Granted • Can toggle Silent, Vibrate & Ring modes"
                        } else {
                            "Tap to allow Jarvis to switch ringer & DND mode"
                        },
                        icon = Icons.Rounded.DoNotDisturbOn,
                        completed = readiness.hasDndPolicyAccess,
                        tag = "setup_dnd_settings_row",
                        onClick = onOpenDndSettings
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    SetupActionRow(
                        title = "Screen-Off Battery Exemption",
                        subtitle = "Set Jarvis to Unrestricted so Balanced/Pro wake works with screen off",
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
                        subtitle = "Auto-falls back to online speech if offline voice pack is missing",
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
                        valueRange = 1f..8f,
                        steps = 6,
                        colors = SliderDefaults.colors(
                            thumbColor = ArcCyan,
                            activeTrackColor = ArcCyan
                        ),
                        modifier = Modifier.testTag("max_steps_slider")
                    )
                }
            }

            // Device Optimization Card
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
                            text = "RUNTIME PROFILE",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldActive
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Heap Usage: ${memStats.first} MB / ${memStats.second} MB max\n" +
                            "Active Wake Engine: ${settings.listeningMode.title} Mode\n" +
                            "Node Tree Budget: 65 clickable nodes max • $cachedAppCount apps cached\n" +
                            "Screenshots: Used only when node tree is empty",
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
