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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.EndpointErrorReport
import com.example.ai.KeyQuotaSnapshot
import com.example.ai.KeyTestResult
import com.example.ai.LimitProofQuotaEngine
import com.example.ai.LimitProofScoreReport
import com.example.ai.LocalLlmStatus
import com.example.ai.LocalModelPreset
import com.example.ai.ProbeStatus
import com.example.ai.ProviderProbeResult
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.AuthStyle
import com.example.data.prefs.JarvisSettings
import com.example.data.prefs.KeyHealthStatus
import com.example.data.prefs.KeyTier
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ApiCornerScreen(
    apiKeys: List<ApiKeyEntry>,
    activeKeyId: String?,
    settings: JarvisSettings,
    apiKeyStatus: Pair<Boolean, String>?,
    isVerifyingKey: Boolean,
    probeProgress: List<ProviderProbeResult>,
    showUnknownPrefixNotice: Boolean,
    manualSetupReport: EndpointErrorReport?,
    localLlmStatus: LocalLlmStatus,
    localModelPresets: List<LocalModelPreset>,
    installedLocalModels: List<File>,
    localLlmMessage: Pair<Boolean, String>?,
    keyTestResults: List<KeyTestResult>,
    isTestingAllKeys: Boolean,
    isNetworkOnline: Boolean,
    quotaSnapshots: Map<String, KeyQuotaSnapshot>,
    limitProofScore: LimitProofScoreReport,
    onSubmitKeyForDetection: (
        existingId: String?,
        label: String,
        provider: AiProvider,
        key: String,
        baseUrl: String,
        authStyle: AuthStyle?,
        tier: KeyTier?,
        preferredModel: String
    ) -> Unit,
    onConfirmUnknownPrefixProbe: () -> Unit,
    onDismissUnknownPrefixNotice: () -> Unit,
    onTestManualEndpoint: (
        existingId: String?,
        label: String,
        key: String,
        baseUrl: String,
        authStyle: AuthStyle,
        tier: KeyTier,
        optionalModel: String
    ) -> Unit,
    onTestAllKeys: () -> Unit,
    onLimitProofModeChange: (Boolean) -> Unit,
    onDefaultFreeRpmChange: (Int) -> Unit,
    onDefaultFreeRpdChange: (Int) -> Unit,
    onTestSavedKey: (ApiKeyEntry) -> Unit,
    onRefreshModelsForKey: (ApiKeyEntry) -> Unit,
    onSelectActiveKey: (String) -> Unit,
    onSelectModelForKey: (id: String, modelId: String) -> Unit,
    onToggleKeyEnabled: (id: String, enabled: Boolean) -> Unit,
    onUpdateKeyTier: (id: String, tier: KeyTier) -> Unit,
    onMoveKeyPriority: (id: String, delta: Int) -> Unit,
    onClearKeyStatusFlags: (id: String) -> Unit,
    onDeleteKey: (id: String) -> Unit,
    onAllowPaidApisChange: (Boolean) -> Unit,
    onDailyCallCapChange: (Int) -> Unit,
    onDailyPaidCallCapChange: (Int) -> Unit,
    onDailyPaidSpendLimitChange: (Float) -> Unit,
    onDownloadPreset: (LocalModelPreset) -> Unit,
    onPickLocalModelFile: () -> Unit,
    onSelectLocalModelFile: (File) -> Unit,
    onUnloadLocalModel: () -> Unit,
    onUseLocalLlmFallbackChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var keyDraft by rememberSaveable { mutableStateOf("") }
    var labelDraft by rememberSaveable { mutableStateOf("") }
    var selectedProvider by rememberSaveable { mutableStateOf(AiProvider.AUTO) }
    var customBaseUrlDraft by rememberSaveable { mutableStateOf("") }
    var manualAuthStyle by rememberSaveable { mutableStateOf(AuthStyle.BEARER) }
    var manualTierOverride by rememberSaveable { mutableStateOf<KeyTier?>(null) }
    var preferredModelDraft by rememberSaveable { mutableStateOf("") }
    var showAdvancedOptions by rememberSaveable { mutableStateOf(false) }
    var showManualForm by rememberSaveable { mutableStateOf(false) }
    var showRawKeyInput by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(manualSetupReport) {
        if (manualSetupReport != null) {
            showManualForm = true
            if (customBaseUrlDraft.isBlank()) {
                customBaseUrlDraft = manualSetupReport.endpointUrl.removeSuffix("/models")
            }
            manualAuthStyle = if (manualSetupReport.authStyle == AuthStyle.X_GOOG_API_KEY) {
                AuthStyle.X_GOOG_API_KEY
            } else {
                AuthStyle.BEARER
            }
        }
    }

    val prefixMatch = if (keyDraft.isNotBlank()) ApiKeyVault.matchPrefixPreset(keyDraft) else null
    val today = ApiKeyEntry.currentDayStamp()
    val totalCallsToday = apiKeys.sumOf { it.usageForToday(today) }
    val paidCallsToday = apiKeys.filter { it.tier == KeyTier.PAID }.sumOf { it.usageForToday(today) }

    // Part 1 Rule 2b: One-time notice listing only the preset FREE providers before probing
    if (showUnknownPrefixNotice) {
        AlertDialog(
            onDismissRequest = onDismissUnknownPrefixNotice,
            containerColor = PanelSurface,
            title = { Text("Probe Free Providers?", color = MaterialTheme.colorScheme.onSurface) },
            text = {
                val names = AiProvider.freePresetProbeOrder().joinToString("\n• ", prefix = "• ") {
                    "${it.label} (${it.defaultBaseUrl})"
                }
                Text(
                    text = "This key does not match a known prefix. Jarvis will test GET /models one at a time against only these preset FREE providers (first HTTP 200 wins):\n\n$names\n\nThis notice is shown once.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmUnknownPrefixProbe,
                    colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = VoidObsidian)
                ) {
                    Text("Detect Provider")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissUnknownPrefixNotice) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "API Corner & Cost Guard",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Paste any key — known prefixes test only their provider; unknown prefixes probe FREE presets first. Keys stay AES-256 encrypted on device.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            // Supported Built-in Presets strip
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AiProvider.entries.filter { it != AiProvider.AUTO }.forEach { preset ->
                    val tierColor = when (preset.defaultTier) {
                        KeyTier.FREE -> EmeraldActive
                        KeyTier.PAID -> AmberWarning
                        KeyTier.UNKNOWN -> TextSecondary
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = PanelSurface,
                        border = BorderStroke(1.dp, GlassBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(preset.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text(preset.defaultTier.label, style = MaterialTheme.typography.labelSmall, color = tierColor)
                        }
                    }
                }
            }

            // Paste Key & Auto Provider Detection Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (editingId == null) "ADD API KEY (AUTO PROVIDER DETECTION)" else "EDIT SAVED API KEY",
                            style = MaterialTheme.typography.labelMedium,
                            color = ArcCyan
                        )
                    }

                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("Paste key (AIza, AQ., sk-or-, gsk_, csk-, nvapi-, hf_, ghp_, sk-ant-, sk-)") },
                        singleLine = true,
                        visualTransformation = if (showRawKeyInput) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showRawKeyInput = !showRawKeyInput }, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    imageVector = if (showRawKeyInput) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showRawKeyInput) "Hide key" else "Reveal key",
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
                        modifier = Modifier.fillMaxWidth().testTag("api_corner_key_input")
                    )

                    if (keyDraft.isNotBlank()) {
                        val hintText = when {
                            prefixMatch != null ->
                                "Prefix matched: ${prefixMatch.label} (${prefixMatch.defaultTier.label}) — only ${prefixMatch.label} will be tested."
                            selectedProvider != AiProvider.AUTO ->
                                "Override selected: ${selectedProvider.label}"
                            else ->
                                "Unknown key prefix — will probe FREE presets via GET /models (never defaults to OpenAI)."
                        }
                        val hintColor = if (prefixMatch?.defaultTier == KeyTier.PAID) AmberWarning else EmeraldActive
                        Text(hintText, style = MaterialTheme.typography.labelMedium, color = hintColor)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showAdvancedOptions = !showAdvancedOptions },
                            modifier = Modifier.weight(1f).height(42.dp)
                        ) {
                            Text(if (showAdvancedOptions) "Hide Override" else "Preset / Tier Override", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { showManualForm = !showManualForm },
                            modifier = Modifier.weight(1f).height(42.dp).testTag("toggle_manual_setup_button")
                        ) {
                            Text(if (showManualForm) "Hide Manual Setup" else "Manual Setup", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    if (editingId != null) {
                        OutlinedButton(
                            onClick = {
                                editingId = null
                                keyDraft = ""
                                labelDraft = ""
                                customBaseUrlDraft = ""
                                preferredModelDraft = ""
                                selectedProvider = AiProvider.AUTO
                                manualTierOverride = null
                            },
                            modifier = Modifier.fillMaxWidth().height(40.dp)
                        ) {
                            Text("Cancel Editing")
                        }
                    }

                    AnimatedVisibility(visible = showAdvancedOptions) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = labelDraft,
                                onValueChange = { labelDraft = it },
                                label = { Text("Optional Key Label (e.g. Groq Free #1)") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Provider Preset Override:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AiProvider.entries.forEach { p ->
                                    FilterChip(
                                        selected = selectedProvider == p,
                                        onClick = { selectedProvider = p },
                                        label = { Text(p.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ArcCyan,
                                            selectedLabelColor = VoidObsidian,
                                            containerColor = PanelElevated,
                                            labelColor = TextSecondary
                                        )
                                    )
                                }
                            }
                            Text("Tier Override:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                KeyTier.entries.forEach { tier ->
                                    FilterChip(
                                        selected = manualTierOverride == tier,
                                        onClick = {
                                            manualTierOverride = if (manualTierOverride == tier) null else tier
                                        },
                                        label = { Text(tier.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = if (tier == KeyTier.PAID) AmberWarning else EmeraldActive,
                                            selectedLabelColor = VoidObsidian,
                                            containerColor = PanelElevated,
                                            labelColor = TextSecondary
                                        )
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            onSubmitKeyForDetection(
                                editingId,
                                labelDraft,
                                selectedProvider,
                                keyDraft,
                                if (selectedProvider == AiProvider.CUSTOM) customBaseUrlDraft else "",
                                null,
                                manualTierOverride,
                                preferredModelDraft
                            )
                        },
                        enabled = !isVerifyingKey && keyDraft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = VoidObsidian),
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_fetch_models_button")
                    ) {
                        if (isVerifyingKey) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = VoidObsidian, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Detecting provider & models...")
                        } else {
                            Text(if (editingId == null) "Detect Provider & Save Key" else "Update & Re-Verify Key")
                        }
                    }

                    // Part 1 Rule 2b: Live "Detecting provider..." progress list per preset
                    if (probeProgress.isNotEmpty()) {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = PanelElevated),
                            border = BorderStroke(1.dp, GlassBorder),
                            modifier = Modifier.fillMaxWidth().testTag("probe_progress_card")
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (isVerifyingKey) "DETECTING PROVIDER..." else "PROVIDER PROBE RESULTS",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ArcCyan
                                )
                                probeProgress.forEach { item ->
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
                                            when (item.status) {
                                                ProbeStatus.PROBING -> CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    color = ArcCyan,
                                                    strokeWidth = 2.dp
                                                )
                                                ProbeStatus.SUCCESS -> Icon(
                                                    Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = EmeraldActive,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                ProbeStatus.FAILED -> Icon(
                                                    Icons.Rounded.ErrorOutline,
                                                    contentDescription = null,
                                                    tint = CoralError,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                ProbeStatus.PENDING -> Icon(
                                                    Icons.Rounded.Key,
                                                    contentDescription = null,
                                                    tint = TextMuted,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                            Text(
                                                text = item.provider.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        Text(
                                            text = item.detail.ifBlank { item.status.name.lowercase() },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when (item.status) {
                                                ProbeStatus.SUCCESS -> EmeraldActive
                                                ProbeStatus.FAILED -> CoralError
                                                ProbeStatus.PROBING -> ArcCyan
                                                ProbeStatus.PENDING -> TextMuted
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Part 1 Rule 3: Manual Setup Form + exact endpoint, HTTP status, masked error body + Copy + docs hint
                    AnimatedVisibility(visible = showManualForm || manualSetupReport != null) {
                        ManualSetupFormCard(
                            keyDraft = keyDraft,
                            labelDraft = labelDraft,
                            baseUrlDraft = customBaseUrlDraft,
                            onBaseUrlChange = { customBaseUrlDraft = it },
                            optionalModelDraft = preferredModelDraft,
                            onOptionalModelChange = { preferredModelDraft = it },
                            authStyle = manualAuthStyle,
                            onAuthStyleChange = { manualAuthStyle = it },
                            tier = manualTierOverride ?: KeyTier.UNKNOWN,
                            onTierChange = { manualTierOverride = it },
                            isVerifying = isVerifyingKey,
                            report = manualSetupReport,
                            onTestManual = {
                                onTestManualEndpoint(
                                    editingId,
                                    labelDraft,
                                    keyDraft,
                                    customBaseUrlDraft,
                                    manualAuthStyle,
                                    manualTierOverride ?: KeyTier.UNKNOWN,
                                    preferredModelDraft
                                )
                            },
                            onCopyReport = { txt -> clipboard.setText(AnnotatedString(txt)) }
                        )
                    }

                    if (apiKeyStatus != null) {
                        val (ok, msg) = apiKeyStatus
                        if (ok) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = EmeraldActive.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, EmeraldActive.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = EmeraldActive,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        } else {
                            ApiErrorBox(
                                message = msg,
                                onCopy = { clipboard.setText(AnnotatedString(msg)) }
                            )
                        }
                    }
                }
            }

            // Part 2: Free-First Routing & Cost Guard Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth().testTag("cost_guard_card")
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("FREE-FIRST ROUTING & COST GUARD", style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                    }

                    Text(
                        text = "Order: On-device Rules/Local Model → FREE keys (by priority) → UNKNOWN → PAID keys last.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Allow paid APIs", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                text = "Default OFF. When ON, PAID keys (e.g. OpenAI, Anthropic) can run if free keys fail or cool down.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Switch(
                            checked = settings.allowPaidApis,
                            onCheckedChange = onAllowPaidApisChange,
                            colors = SwitchDefaults.colors(checkedThumbColor = VoidObsidian, checkedTrackColor = AmberWarning),
                            modifier = Modifier.testTag("allow_paid_apis_switch")
                        )
                    }

                    if (settings.allowPaidApis || apiKeys.any { it.tier == KeyTier.PAID }) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AmberWarning.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Warning: This key may be billed by your provider. Today's usage: $totalCallsToday/${settings.dailyCallCap} total calls ($paidCallsToday/${settings.dailyPaidCallCap} paid).",
                                style = MaterialTheme.typography.bodySmall,
                                color = AmberWarning,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    } else {
                        Text(
                            text = "Today's usage: $totalCallsToday / ${settings.dailyCallCap} daily cap",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldActive
                        )
                    }

                    Text("Daily total call cap:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(50, 150, 300, 500).forEach { cap ->
                            FilterChip(
                                selected = settings.dailyCallCap == cap,
                                onClick = { onDailyCallCapChange(cap) },
                                label = { Text("$cap") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ArcCyan,
                                    selectedLabelColor = VoidObsidian,
                                    containerColor = PanelElevated,
                                    labelColor = TextSecondary
                                )
                            )
                        }
                    }

                    Text("Daily PAID cap & spend limit:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(10, 25, 50).forEach { cap ->
                            FilterChip(
                                selected = settings.dailyPaidCallCap == cap,
                                onClick = { onDailyPaidCallCapChange(cap) },
                                label = { Text("$cap paid calls") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AmberWarning,
                                    selectedLabelColor = VoidObsidian,
                                    containerColor = PanelElevated,
                                    labelColor = TextSecondary
                                )
                            )
                        }
                        listOf(0.5f, 1.0f, 5.0f).forEach { limit ->
                            FilterChip(
                                selected = kotlin.math.abs(settings.dailyPaidSpendLimitUsd - limit) < 0.05f,
                                onClick = { onDailyPaidSpendLimitChange(limit) },
                                label = { Text(String.format(Locale.US, "$%.2f/day", limit)) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AmberWarning,
                                    selectedLabelColor = VoidObsidian,
                                    containerColor = PanelElevated,
                                    labelColor = TextSecondary
                                )
                            )
                        }
                    }
                }
            }

            // Limit-Proof Quota Card: Score (0-100), warning when < 3 keys, Limit-Proof toggle, editable RPM/RPD caps, health checks
            LimitProofQuotaCard(
                apiKeys = apiKeys,
                settings = settings,
                quotaSnapshots = quotaSnapshots,
                limitProofScore = limitProofScore,
                isNetworkOnline = isNetworkOnline,
                isTestingAllKeys = isTestingAllKeys,
                keyTestResults = keyTestResults,
                onLimitProofModeChange = onLimitProofModeChange,
                onDefaultFreeRpmChange = onDefaultFreeRpmChange,
                onDefaultFreeRpdChange = onDefaultFreeRpdChange,
                onTestAllKeys = onTestAllKeys,
                onCopyResults = { txt -> clipboard.setText(AnnotatedString(txt)) }
            )

            // Saved Multi-Key Vault (each entry has own priority, tier, usage, capability flags)
            if (apiKeys.isNotEmpty()) {
                Text(
                    text = "ENCRYPTED KEY VAULT (${apiKeys.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = ArcCyan
                )
                apiKeys.forEach { entry ->
                    SavedKeyCard(
                        entry = entry,
                        quotaSnapshot = quotaSnapshots[entry.id],
                        isActive = entry.id == activeKeyId,
                        isBusy = isVerifyingKey,
                        onSelectActive = { onSelectActiveKey(entry.id) },
                        onToggleEnabled = { onToggleKeyEnabled(entry.id, it) },
                        onUpdateTier = { onUpdateKeyTier(entry.id, it) },
                        onMovePriority = { delta -> onMoveKeyPriority(entry.id, delta) },
                        onClearFlags = { onClearKeyStatusFlags(entry.id) },
                        onSelectModel = { onSelectModelForKey(entry.id, it) },
                        onRefreshModels = { onRefreshModelsForKey(entry) },
                        onTestKey = { onTestSavedKey(entry) },
                        onEdit = {
                            editingId = entry.id
                            keyDraft = entry.apiKey
                            labelDraft = entry.label
                            selectedProvider = entry.provider
                            customBaseUrlDraft = entry.customBaseUrl
                            manualAuthStyle = entry.authStyle
                            manualTierOverride = entry.tier
                            preferredModelDraft = entry.selectedModel
                            showAdvancedOptions = true
                        },
                        onDelete = { onDeleteKey(entry.id) },
                        onCopyError = { err -> clipboard.setText(AnnotatedString(err)) }
                    )
                }
            }

            // On-Device Mini LLM (LiteRT-LM) Section
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Memory, contentDescription = null, tint = EmeraldActive, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("ON-DEVICE MINI LLM (LITERT-LM)", style = MaterialTheme.typography.labelMedium, color = EmeraldActive)
                    }

                    Text(
                        text = "Runs int4 .litertlm models offline on your phone. Lazy-loads on demand and auto-unloads after 60s idle. Automatic fallback when all free API keys hit cooldown.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Fallback to local LLM if cloud fails/cooldown",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = settings.useLocalLlmFallback,
                            onCheckedChange = onUseLocalLlmFallbackChange,
                            colors = SwitchDefaults.colors(checkedThumbColor = VoidObsidian, checkedTrackColor = EmeraldActive)
                        )
                    }

                    if (localLlmStatus is LocalLlmStatus.Downloading) {
                        Text(
                            text = "Downloading ${localLlmStatus.presetName}: ${localLlmStatus.progressPct}% (${localLlmStatus.downloadedMb}/${localLlmStatus.totalMb} MB)",
                            style = MaterialTheme.typography.labelMedium,
                            color = ArcCyan
                        )
                        LinearProgressIndicator(
                            progress = { localLlmStatus.progressPct / 100f },
                            color = ArcCyan,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    localModelPresets.forEach { preset ->
                        val isInstalled = installedLocalModels.any { it.name == preset.fileName }
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = PanelElevated),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(preset.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                    Text(preset.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                }
                                Button(
                                    onClick = { onDownloadPreset(preset) },
                                    enabled = localLlmStatus !is LocalLlmStatus.Downloading,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isInstalled) EmeraldActive else ArcCyan,
                                        contentColor = VoidObsidian
                                    ),
                                    modifier = Modifier.height(44.dp)
                                ) {
                                    Icon(
                                        if (isInstalled) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (isInstalled) "Installed" else "Download")
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onPickLocalModelFile,
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Import .litertlm")
                        }
                        if (localLlmStatus is LocalLlmStatus.Ready) {
                            OutlinedButton(
                                onClick = onUnloadLocalModel,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Unload RAM")
                            }
                        }
                    }

                    if (installedLocalModels.isNotEmpty()) {
                        Text("Installed local files:", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                        installedLocalModels.forEach { file ->
                            val activeFile = settings.localLlmModelPath == file.absolutePath
                            FilterChip(
                                selected = activeFile,
                                onClick = { onSelectLocalModelFile(file) },
                                label = { Text("${file.name} (${file.length() / (1024 * 1024)} MB)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EmeraldActive,
                                    selectedLabelColor = VoidObsidian,
                                    containerColor = PanelElevated,
                                    labelColor = TextSecondary
                                )
                            )
                        }
                    }

                    if (localLlmMessage != null) {
                        val (ok, msg) = localLlmMessage
                        if (ok) {
                            Text(msg, style = MaterialTheme.typography.bodyMedium, color = EmeraldActive)
                        } else {
                            ApiErrorBox(message = msg, onCopy = { clipboard.setText(AnnotatedString(msg)) })
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ManualSetupFormCard(
    keyDraft: String,
    labelDraft: String,
    baseUrlDraft: String,
    onBaseUrlChange: (String) -> Unit,
    optionalModelDraft: String,
    onOptionalModelChange: (String) -> Unit,
    authStyle: AuthStyle,
    onAuthStyleChange: (AuthStyle) -> Unit,
    tier: KeyTier,
    onTierChange: (KeyTier) -> Unit,
    isVerifying: Boolean,
    report: EndpointErrorReport?,
    onTestManual: () -> Unit,
    onCopyReport: (String) -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PanelElevated),
        border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("manual_setup_form")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("MANUAL ENDPOINT SETUP", style = MaterialTheme.typography.labelMedium, color = AmberWarning)
            Text(
                text = "Check the base URL in your provider's docs (for example, https://api.groq.com/openai/v1).",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            if (report != null) {
                val reportSummary = buildString {
                    appendLine("Endpoint: ${report.endpointUrl}")
                    appendLine("HTTP Status: ${report.httpStatus ?: "No HTTP status (network/TLS)"}")
                    appendLine("Auth Header: ${report.authStyle.label}")
                    append("Error: ${report.maskedErrorBody}")
                }
                ApiErrorBox(
                    message = reportSummary,
                    onCopy = { onCopyReport(reportSummary) }
                )
            }

            OutlinedTextField(
                value = baseUrlDraft,
                onValueChange = onBaseUrlChange,
                label = { Text("Base URL") },
                placeholder = { Text("https://api.example.com/v1") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("manual_base_url_input")
            )

            OutlinedTextField(
                value = optionalModelDraft,
                onValueChange = onOptionalModelChange,
                label = { Text("Optional Model Name (leave blank to pick from /models)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Text("Auth Style:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AuthStyle.BEARER, AuthStyle.X_GOOG_API_KEY).forEach { style ->
                    FilterChip(
                        selected = authStyle == style,
                        onClick = { onAuthStyleChange(style) },
                        label = { Text(style.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ArcCyan,
                            selectedLabelColor = VoidObsidian,
                            containerColor = PanelSurface,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            Text("Key Tier:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyTier.entries.forEach { t ->
                    FilterChip(
                        selected = tier == t,
                        onClick = { onTierChange(t) },
                        label = { Text(t.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (t == KeyTier.PAID) AmberWarning else EmeraldActive,
                            selectedLabelColor = VoidObsidian,
                            containerColor = PanelSurface,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            Button(
                onClick = onTestManual,
                enabled = !isVerifying && keyDraft.isNotBlank() && baseUrlDraft.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AmberWarning, contentColor = VoidObsidian),
                modifier = Modifier.fillMaxWidth().height(46.dp).testTag("manual_test_button")
            ) {
                Text("Test & Save Manual Endpoint")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SavedKeyCard(
    entry: ApiKeyEntry,
    quotaSnapshot: KeyQuotaSnapshot?,
    isActive: Boolean,
    isBusy: Boolean,
    onSelectActive: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onUpdateTier: (KeyTier) -> Unit,
    onMovePriority: (Int) -> Unit,
    onClearFlags: () -> Unit,
    onSelectModel: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onTestKey: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopyError: (String) -> Unit
) {
    var modelMenuOpen by rememberSaveable(entry.id) { mutableStateOf(false) }
    val activeModel = entry.selectedModel.ifBlank { entry.availableModels.firstOrNull().orEmpty() }
    val caps = entry.modelCapabilities[activeModel]
    val isCooling = entry.isCoolingDown()
    val cooldownSec = ((entry.cooldownUntilMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(1L)

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PanelSurface),
        border = BorderStroke(1.dp, if (isActive) ArcCyan else GlassBorder),
        modifier = Modifier.fillMaxWidth().testTag("api_key_card_${entry.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(shape = RoundedCornerShape(6.dp), color = PanelElevated) {
                            Text(
                                text = "#${entry.priority}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ArcCyan,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = entry.label,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(shape = RoundedCornerShape(6.dp), color = PanelElevated) {
                            Text(
                                text = entry.provider.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = ArcCyan,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    val status = entry.healthStatus()
                    val statusColor = when (status) {
                        KeyHealthStatus.HEALTHY -> EmeraldActive
                        KeyHealthStatus.COOLING_DOWN -> AmberWarning
                        KeyHealthStatus.INVALID,
                        KeyHealthStatus.NEEDS_BILLING -> CoralError
                        KeyHealthStatus.DISABLED -> TextMuted
                    }
                    val lastOkLabel = if (entry.lastSuccessAtMs > 0L) {
                        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(entry.lastSuccessAtMs))
                    } else {
                        "never"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(shape = RoundedCornerShape(6.dp), color = statusColor.copy(alpha = 0.18f)) {
                            Text(
                                text = status.label.uppercase(Locale.US),
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "Health ${entry.healthScore()}% • Avg ${entry.avgLatencyMs}ms • Last OK: $lastOkLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "${entry.maskedKey()} • Today: ${entry.usageForToday()} calls • ${entry.resolvedBaseUrl()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilterChip(
                    selected = isActive,
                    onClick = onSelectActive,
                    label = { Text(if (isActive) "Primary" else "Use") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan,
                        selectedLabelColor = VoidObsidian,
                        containerColor = PanelElevated,
                        labelColor = TextSecondary
                    )
                )
            }

            // Tier selector + Capability Badges
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KeyTier.entries.forEach { t ->
                    FilterChip(
                        selected = entry.tier == t,
                        onClick = { onUpdateTier(t) },
                        label = { Text(t.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = when (t) {
                                KeyTier.FREE -> EmeraldActive
                                KeyTier.PAID -> AmberWarning
                                KeyTier.UNKNOWN -> ArcCyan
                            },
                            selectedLabelColor = VoidObsidian,
                            containerColor = PanelElevated,
                            labelColor = TextSecondary
                        )
                    )
                }
                if (caps != null) {
                    Surface(shape = RoundedCornerShape(8.dp), color = PanelElevated) {
                        Text(
                            text = if (caps.supportsVision) "Vision ✓" else "Vision ✗ (OCR)",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (caps.supportsVision) EmeraldActive else TextSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = PanelElevated) {
                        Text(
                            text = if (caps.supportsJsonMode) "JSON ✓" else "JSON Prompt",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (caps.supportsJsonMode) EmeraldActive else TextSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (entry.tier == KeyTier.PAID) {
                Text(
                    text = "This key may be billed by ${entry.provider.label}. Used only when \"Allow paid APIs\" is ON.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberWarning
                )
            }

            if (quotaSnapshot != null) {
                val isNoFreeQuota = quotaSnapshot.isNoFreeQuota()
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = PanelElevated,
                    border = BorderStroke(1.dp, if (isNoFreeQuota) CoralError.copy(alpha = 0.55f) else GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (isNoFreeQuota) {
                            Text(
                                text = "NO FREE QUOTA (24h LOCK) — limit: 0 / no free tier returned",
                                style = MaterialTheme.typography.labelSmall,
                                color = CoralError
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Min: ${quotaSnapshot.rpmUsed}/${quotaSnapshot.rpmLimit} RPM (80% cut @ ${quotaSnapshot.rpmCutoff})",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (quotaSnapshot.rpmUsed >= quotaSnapshot.rpmCutoff) AmberWarning else TextSecondary
                            )
                            Text(
                                text = "TPM ${quotaSnapshot.tpmUsed}/${quotaSnapshot.tpmLimit}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                        LinearProgressIndicator(
                            progress = { quotaSnapshot.minuteUtilization },
                            color = if (quotaSnapshot.rpmUsed >= quotaSnapshot.rpmCutoff) AmberWarning else ArcCyan,
                            trackColor = PanelSurface,
                            modifier = Modifier.fillMaxWidth().height(5.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Day: ${quotaSnapshot.rpdUsed}/${quotaSnapshot.rpdLimit} RPD (80% cut @ ${quotaSnapshot.rpdCutoff})",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (quotaSnapshot.rpdUsed >= quotaSnapshot.rpdCutoff) AmberWarning else TextSecondary
                            )
                            Text(
                                text = if (quotaSnapshot.isWithinBudget) "Ready" else (quotaSnapshot.blockReason ?: "Paused"),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (quotaSnapshot.isWithinBudget) EmeraldActive else AmberWarning
                            )
                        }
                        LinearProgressIndicator(
                            progress = { quotaSnapshot.dayUtilization },
                            color = if (quotaSnapshot.rpdUsed >= quotaSnapshot.rpdCutoff) AmberWarning else EmeraldActive,
                            trackColor = PanelSurface,
                            modifier = Modifier.fillMaxWidth().height(5.dp)
                        )
                        Text(
                            text = "Next reset in ${quotaSnapshot.nextResetCountdown} • ${quotaSnapshot.nextResetLocalIst}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ArcCyan
                        )
                    }
                }
            }

            if (entry.needsBilling || isCooling) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = AmberWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (entry.needsBilling) "Skipped: Needs billing / quota" else "Cooling down (${cooldownSec}s left)",
                            style = MaterialTheme.typography.labelMedium,
                            color = AmberWarning,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onClearFlags) {
                            Text("Reset", color = ArcCyan)
                        }
                    }
                }
            }

            // Dynamic Working-Models Dropdown populated from provider API
            ExposedDropdownMenuBox(
                expanded = modelMenuOpen,
                onExpandedChange = { modelMenuOpen = !modelMenuOpen }
            ) {
                OutlinedTextField(
                    value = activeModel.ifBlank { "Tap Refresh to load models" },
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Working Model (${entry.availableModels.size} listed)") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelMenuOpen) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .testTag("model_dropdown_${entry.id}")
                )
                ExposedDropdownMenu(
                    expanded = modelMenuOpen,
                    onDismissRequest = { modelMenuOpen = false }
                ) {
                    if (entry.availableModels.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text("No models cached — tap Refresh Models") },
                            onClick = {
                                modelMenuOpen = false
                                onRefreshModels()
                            }
                        )
                    } else {
                        entry.availableModels.forEach { modelId ->
                            val mc = entry.modelCapabilities[modelId]
                            val capBadge = buildString {
                                if (mc?.supportsVision == true) append(" [Vision]")
                                if (mc?.supportsJsonMode == true) append(" [JSON]")
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "$modelId$capBadge",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                onClick = {
                                    modelMenuOpen = false
                                    onSelectModel(modelId)
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Switch(
                        checked = entry.enabled,
                        onCheckedChange = onToggleEnabled,
                        colors = SwitchDefaults.colors(checkedThumbColor = VoidObsidian, checkedTrackColor = EmeraldActive)
                    )
                    IconButton(onClick = { onMovePriority(-1) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.ArrowUpward, contentDescription = "Higher priority", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { onMovePriority(1) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.ArrowDownward, contentDescription = "Lower priority", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = onRefreshModels, enabled = !isBusy, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh models", tint = ArcCyan)
                    }
                    IconButton(onClick = onTestKey, enabled = !isBusy, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = "Test key", tint = EmeraldActive)
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit key", tint = TextSecondary)
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete key", tint = CoralError)
                    }
                }
            }

            if (!entry.lastError.isNullOrBlank()) {
                ApiErrorBox(message = entry.lastError, onCopy = { onCopyError(entry.lastError) })
            }
        }
    }
}

@Composable
private fun ApiErrorBox(message: String, onCopy: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CoralError.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, CoralError.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = CoralError, modifier = Modifier.size(18.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy error", tint = CoralError, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun LimitProofQuotaCard(
    apiKeys: List<ApiKeyEntry>,
    settings: JarvisSettings,
    quotaSnapshots: Map<String, KeyQuotaSnapshot>,
    limitProofScore: LimitProofScoreReport,
    isNetworkOnline: Boolean,
    isTestingAllKeys: Boolean,
    keyTestResults: List<KeyTestResult>,
    onLimitProofModeChange: (Boolean) -> Unit,
    onDefaultFreeRpmChange: (Int) -> Unit,
    onDefaultFreeRpdChange: (Int) -> Unit,
    onTestAllKeys: () -> Unit,
    onCopyResults: (String) -> Unit
) {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    val rpmCutoffPreview = LimitProofQuotaEngine.computeCutoff(settings.defaultFreeRpmLimit, settings.quotaCutoffRatio)
    val rpdCutoffPreview = LimitProofQuotaEngine.computeCutoff(settings.defaultFreeRpdLimit, settings.quotaCutoffRatio)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = PanelSurface),
        border = BorderStroke(
            1.dp,
            if (limitProofScore.showLowKeysWarning) AmberWarning.copy(alpha = 0.55f) else ArcCyan.copy(alpha = 0.45f)
        ),
        modifier = Modifier.fillMaxWidth().testTag("limit_proof_quota_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("LIMIT-PROOF QUOTA & KEY POOL", style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isNetworkOnline) EmeraldActive.copy(alpha = 0.16f) else CoralError.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = if (isNetworkOnline) "ONLINE" else "OFFLINE",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isNetworkOnline) EmeraldActive else CoralError,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Limit-Proof Score (0..100) + tips
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = PanelElevated,
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Limit-Proof Score",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${limitProofScore.score} / 100",
                            style = MaterialTheme.typography.titleMedium,
                            color = when {
                                limitProofScore.score >= 80 -> EmeraldActive
                                limitProofScore.score >= 45 -> ArcCyan
                                else -> AmberWarning
                            }
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (limitProofScore.score / 100f).coerceIn(0f, 1f) },
                        color = when {
                            limitProofScore.score >= 80 -> EmeraldActive
                            limitProofScore.score >= 45 -> ArcCyan
                            else -> AmberWarning
                        },
                        trackColor = PanelSurface,
                        modifier = Modifier.fillMaxWidth().height(7.dp)
                    )
                    Text(
                        text = "${limitProofScore.healthyFreeKeyCount} healthy keys • ${limitProofScore.distinctHealthyProviderCount} provider(s) • Local LLM: ${if (limitProofScore.localModelInstalled) "Installed" else "Not installed"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    limitProofScore.tips.forEach { tip ->
                        Text("• $tip", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                }
            }

            if (limitProofScore.showLowKeysWarning) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = AmberWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth().testTag("low_keys_warning_banner")
                ) {
                    Text(
                        text = limitProofScore.warningMessage ?: "Add more free keys for a limit-proof setup.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberWarning,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("Limit-Proof Mode", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        text = "Round-robin rotation across healthy free keys, skips keys at 80% budget before 429, caches plans 10m, queues overflow automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = settings.limitProofModeEnabled,
                    onCheckedChange = onLimitProofModeChange,
                    colors = SwitchDefaults.colors(checkedThumbColor = VoidObsidian, checkedTrackColor = EmeraldActive),
                    modifier = Modifier.testTag("limit_proof_mode_switch")
                )
            }

            Text(
                text = "Per-key Minute Budget (RPM) — skips @ 80% ($rpmCutoffPreview/${settings.defaultFreeRpmLimit} calls/min):",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(3, 5, 10, 15).forEach { rpm ->
                    FilterChip(
                        selected = settings.defaultFreeRpmLimit == rpm,
                        onClick = { onDefaultFreeRpmChange(rpm) },
                        label = { Text("$rpm RPM") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ArcCyan,
                            selectedLabelColor = VoidObsidian,
                            containerColor = PanelElevated,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            Text(
                text = "Per-key Daily Budget (RPD) — skips @ 80% ($rpdCutoffPreview/${settings.defaultFreeRpdLimit} calls/day):",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(50, 100, 200, 300).forEach { rpd ->
                    FilterChip(
                        selected = settings.defaultFreeRpdLimit == rpd,
                        onClick = { onDefaultFreeRpdChange(rpd) },
                        label = { Text("$rpd RPD") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ArcCyan,
                            selectedLabelColor = VoidObsidian,
                            containerColor = PanelElevated,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            if (apiKeys.isNotEmpty()) {
                apiKeys.forEach { entry ->
                    val snap = quotaSnapshots[entry.id]
                    val status = entry.healthStatus()
                    val sColor = when {
                        snap?.isNoFreeQuota() == true -> CoralError
                        status == KeyHealthStatus.HEALTHY && snap?.isWithinBudget != false -> EmeraldActive
                        status == KeyHealthStatus.COOLING_DOWN || snap?.isWithinBudget == false -> AmberWarning
                        status == KeyHealthStatus.INVALID || status == KeyHealthStatus.NEEDS_BILLING -> CoralError
                        else -> TextMuted
                    }
                    val lastOk = if (entry.lastSuccessAtMs > 0L) fmt.format(Date(entry.lastSuccessAtMs)) else "—"
                    val quotaLabel = if (snap != null) {
                        "Min ${snap.rpmUsed}/${snap.rpmLimit} • Day ${snap.rpdUsed}/${snap.rpdLimit} • Reset ${snap.nextResetCountdown}"
                    } else {
                        "${status.label} • OK:$lastOk"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${entry.label} (${entry.provider.label})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = quotaLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = sColor
                        )
                    }
                }
            }

            Button(
                onClick = onTestAllKeys,
                enabled = !isTestingAllKeys && apiKeys.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = PanelElevated, contentColor = ArcCyan),
                border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("test_all_keys_button")
            ) {
                if (isTestingAllKeys) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = ArcCyan, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Checking /models across keys...")
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Check all keys via /models (${apiKeys.size})")
                }
            }

            if (keyTestResults.isNotEmpty()) {
                val summary = keyTestResults.joinToString("\n") { r ->
                    val mark = if (r.passed) "✓ PASS" else "✗ FAIL"
                    "$mark ${r.keyLabel} (${r.providerLabel} / ${r.selectedModel}): ${r.detail}"
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = PanelElevated,
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("KEY HEALTH CHECK (/models)", style = MaterialTheme.typography.labelSmall, color = ArcCyan)
                            IconButton(onClick = { onCopyResults(summary) }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy report", tint = ArcCyan, modifier = Modifier.size(16.dp))
                            }
                        }
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }
        }
    }
}

