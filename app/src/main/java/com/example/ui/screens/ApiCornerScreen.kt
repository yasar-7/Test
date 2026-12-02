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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.runtime.Composable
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
import com.example.ai.LocalLlmStatus
import com.example.ai.LocalModelPreset
import com.example.data.prefs.AiProvider
import com.example.data.prefs.ApiKeyEntry
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.JarvisSettings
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

@Composable
fun ApiCornerScreen(
    apiKeys: List<ApiKeyEntry>,
    activeKeyId: String?,
    settings: JarvisSettings,
    apiKeyStatus: Pair<Boolean, String>?,
    isVerifyingKey: Boolean,
    localLlmStatus: LocalLlmStatus,
    localModelPresets: List<LocalModelPreset>,
    installedLocalModels: List<File>,
    localLlmMessage: Pair<Boolean, String>?,
    onSaveAndTestKey: (existingId: String?, label: String, provider: AiProvider, key: String, baseUrl: String, preferredModel: String) -> Unit,
    onTestSavedKey: (ApiKeyEntry) -> Unit,
    onRefreshModelsForKey: (ApiKeyEntry) -> Unit,
    onSelectActiveKey: (String) -> Unit,
    onSelectModelForKey: (id: String, modelId: String) -> Unit,
    onToggleKeyEnabled: (id: String, enabled: Boolean) -> Unit,
    onDeleteKey: (id: String) -> Unit,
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
    var preferredModelDraft by rememberSaveable { mutableStateOf("") }
    var showAdvancedOptions by rememberSaveable { mutableStateOf(false) }
    var showRawKeyInput by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    val detectedPreview = if (keyDraft.isNotBlank()) {
        ApiKeyVault.detectProviderFromKey(keyDraft, selectedProvider, customBaseUrlDraft)
    } else {
        null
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
                text = "API Corner & Local LLM",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Paste any API key — provider & live working models load automatically. Keys stay encrypted on device & auto-fallback on errors.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            // Add / Edit Encrypted Key Card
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
                            text = if (editingId == null) "ADD API KEY (PASTE KEY ONLY)" else "EDIT SAVED API KEY",
                            style = MaterialTheme.typography.labelMedium,
                            color = ArcCyan
                        )
                    }

                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("Paste API Key (AIza..., sk-ant..., sk-or..., sk-..., gsk_...)") },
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

                    if (detectedPreview != null) {
                        Text(
                            text = "Detected provider: ${detectedPreview.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldActive
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showAdvancedOptions = !showAdvancedOptions },
                            modifier = Modifier.height(40.dp)
                        ) {
                            Text(if (showAdvancedOptions) "Hide Override & Custom URL" else "Manual Override / Custom URL")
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
                                },
                                modifier = Modifier.height(40.dp)
                            ) {
                                Text("Cancel Edit")
                            }
                        }
                    }

                    if (showAdvancedOptions) {
                        OutlinedTextField(
                            value = labelDraft,
                            onValueChange = { labelDraft = it },
                            label = { Text("Optional Key Nickname (e.g. Work Gemini)") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                        if (selectedProvider == AiProvider.CUSTOM || customBaseUrlDraft.isNotBlank()) {
                            OutlinedTextField(
                                value = customBaseUrlDraft,
                                onValueChange = { customBaseUrlDraft = it },
                                label = { Text("Custom Endpoint Base URL") },
                                placeholder = { Text("https://api.openai.com/v1") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().testTag("custom_endpoint_url_input")
                            )
                        }
                    }

                    Button(
                        onClick = {
                            onSaveAndTestKey(
                                editingId,
                                labelDraft,
                                selectedProvider,
                                keyDraft,
                                customBaseUrlDraft,
                                preferredModelDraft
                            )
                            editingId = null
                            keyDraft = ""
                            labelDraft = ""
                            customBaseUrlDraft = ""
                            preferredModelDraft = ""
                        },
                        enabled = !isVerifyingKey && keyDraft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = VoidObsidian),
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_fetch_models_button")
                    ) {
                        if (isVerifyingKey) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = VoidObsidian, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Thinking & fetching models (up to 120s)...")
                        } else {
                            Text(if (editingId == null) "Save Key & Fetch Working Models" else "Update Key & Re-Fetch Models")
                        }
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

            // Saved Multi-Key Vault
            if (apiKeys.isNotEmpty()) {
                Text(
                    text = "ENCRYPTED KEY VAULT (${apiKeys.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = ArcCyan
                )
                apiKeys.forEach { entry ->
                    SavedKeyCard(
                        entry = entry,
                        isActive = entry.id == activeKeyId,
                        isBusy = isVerifyingKey,
                        onSelectActive = { onSelectActiveKey(entry.id) },
                        onToggleEnabled = { onToggleKeyEnabled(entry.id, it) },
                        onSelectModel = { onSelectModelForKey(entry.id, it) },
                        onRefreshModels = { onRefreshModelsForKey(entry) },
                        onTestKey = { onTestSavedKey(entry) },
                        onEdit = {
                            editingId = entry.id
                            keyDraft = entry.apiKey
                            labelDraft = entry.label
                            selectedProvider = entry.provider
                            customBaseUrlDraft = entry.customBaseUrl
                            preferredModelDraft = entry.selectedModel
                            showAdvancedOptions = entry.provider == AiProvider.CUSTOM || entry.customBaseUrl.isNotBlank()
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
                        text = "Runs int4 .litertlm models offline on your phone. Lazy-loads on demand and auto-unloads after 60s idle. Note: small local models are less accurate than cloud APIs on hard multi-step screen tasks.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Fallback to local LLM if cloud fails",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SavedKeyCard(
    entry: ApiKeyEntry,
    isActive: Boolean,
    isBusy: Boolean,
    onSelectActive: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectModel: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onTestKey: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopyError: (String) -> Unit
) {
    var modelMenuOpen by rememberSaveable(entry.id) { mutableStateOf(false) }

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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(entry.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Surface(shape = RoundedCornerShape(6.dp), color = PanelElevated) {
                            Text(
                                text = entry.provider.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = ArcCyan,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = entry.maskedKey(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted
                    )
                }

                FilterChip(
                    selected = isActive,
                    onClick = onSelectActive,
                    label = { Text(if (isActive) "Primary" else "Use Key") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan,
                        selectedLabelColor = VoidObsidian,
                        containerColor = PanelElevated,
                        labelColor = TextSecondary
                    )
                )
            }

            // Dynamic Working-Models Dropdown populated from provider API
            ExposedDropdownMenuBox(
                expanded = modelMenuOpen,
                onExpandedChange = { modelMenuOpen = !modelMenuOpen }
            ) {
                OutlinedTextField(
                    value = entry.selectedModel.ifBlank { entry.availableModels.firstOrNull() ?: "Tap Refresh to load models" },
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
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = modelId,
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Switch(
                        checked = entry.enabled,
                        onCheckedChange = onToggleEnabled,
                        colors = SwitchDefaults.colors(checkedThumbColor = VoidObsidian, checkedTrackColor = EmeraldActive)
                    )
                    Text("Fallback", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onRefreshModels, enabled = !isBusy, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh models", tint = ArcCyan)
                    }
                    IconButton(onClick = onTestKey, enabled = !isBusy, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = "Test key", tint = EmeraldActive)
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit key", tint = TextSecondary)
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(44.dp)) {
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
