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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AppPackageEntity
import com.example.data.local.ContactAliasEntity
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
fun AppsScreen(
    cachedApps: List<AppPackageEntity>,
    contactAliases: List<ContactAliasEntity>,
    bannerMessage: String?,
    onRefreshAppIndex: () -> Unit,
    onSetAppAllowed: (String, Boolean) -> Unit,
    onSetAppTrusted: (String, Boolean) -> Unit,
    onUpsertAlias: (alias: String, displayName: String, phoneNumber: String, isTrusted: Boolean, existingId: Long) -> Unit,
    onSetAliasTrusted: (Long, Boolean) -> Unit,
    onDeleteAlias: (Long) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Text(
                text = "Apps & Contacts",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Control accessibility privacy per app & map aliases like Dad, Amma, or Boss.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            if (bannerMessage != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    onClick = onDismissBanner,
                    shape = RoundedCornerShape(12.dp),
                    color = ArcCyan.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bannerMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ArcCyan,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedSubTab == 0,
                    onClick = { selectedSubTab = 0 },
                    label = { Text("App Access (${cachedApps.size})", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan,
                        selectedLabelColor = VoidObsidian,
                        selectedLeadingIconColor = VoidObsidian,
                        containerColor = PanelSurface,
                        labelColor = TextSecondary
                    ),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("apps_subtab_access")
                )
                FilterChip(
                    selected = selectedSubTab == 1,
                    onClick = { selectedSubTab = 1 },
                    label = { Text("Aliases (${contactAliases.size})", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.Contacts, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan,
                        selectedLabelColor = VoidObsidian,
                        selectedLeadingIconColor = VoidObsidian,
                        containerColor = PanelSurface,
                        labelColor = TextSecondary
                    ),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("apps_subtab_aliases")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (selectedSubTab == 0) {
                AppAccessManagerTab(
                    apps = cachedApps,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    onRefreshAppIndex = onRefreshAppIndex,
                    onSetAppAllowed = onSetAppAllowed,
                    onSetAppTrusted = onSetAppTrusted
                )
            } else {
                ContactAliasesTab(
                    aliases = contactAliases,
                    onUpsertAlias = onUpsertAlias,
                    onSetAliasTrusted = onSetAliasTrusted,
                    onDeleteAlias = onDeleteAlias
                )
            }
        }
    }
}

@Composable
private fun AppAccessManagerTab(
    apps: List<AppPackageEntity>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onRefreshAppIndex: () -> Unit,
    onSetAppAllowed: (String, Boolean) -> Unit,
    onSetAppTrusted: (String, Boolean) -> Unit
) {
    val filtered = if (searchQuery.isBlank()) {
        apps
    } else {
        apps.filter {
            it.appLabel.contains(searchQuery, ignoreCase = true) ||
                it.packageName.contains(searchQuery, ignoreCase = true)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search installed apps...", color = TextMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = ArcCyan) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ArcCyan,
                    unfocusedBorderColor = GlassBorder,
                    focusedContainerColor = PanelSurface,
                    unfocusedContainerColor = PanelSurface
                ),
                modifier = Modifier.weight(1f).testTag("app_access_search_input")
            )
            IconButton(
                onClick = onRefreshAppIndex,
                modifier = Modifier.size(48.dp).testTag("refresh_app_index_button")
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh installed apps", tint = ArcCyan)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "OFF apps are blocked inside AccessibilityService so no screen nodes or screenshots ever leave your device. Password, OTP & card fields are always ignored.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted
        )
        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(filtered, key = { it.packageName }) { app ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelSurface),
                    border = BorderStroke(
                        1.dp,
                        if (!app.isAllowed && app.isSensitiveCategory) AmberWarning.copy(alpha = 0.45f) else GlassBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = app.appLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (app.isSensitiveCategory) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = AmberWarning.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = "BANK / UPI",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = AmberWarning,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Switch(
                                checked = app.isAllowed,
                                onCheckedChange = { onSetAppAllowed(app.packageName, it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = VoidObsidian,
                                    checkedTrackColor = EmeraldActive
                                ),
                                modifier = Modifier.testTag("app_allow_switch_${app.packageName}")
                            )
                        }

                        if (app.isAllowed) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(
                                        Icons.Rounded.VerifiedUser,
                                        contentDescription = null,
                                        tint = if (app.isTrusted) ArcCyan else TextMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Trusted app (skip voice confirmation)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextSecondary
                                    )
                                }
                                FilterChip(
                                    selected = app.isTrusted,
                                    onClick = { onSetAppTrusted(app.packageName, !app.isTrusted) },
                                    label = { Text(if (app.isTrusted) "Trusted" else "Standard") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ArcCyan,
                                        selectedLabelColor = VoidObsidian,
                                        containerColor = PanelElevated,
                                        labelColor = TextSecondary
                                    )
                                )
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 4.dp)
                            ) {
                                Icon(Icons.Rounded.Shield, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(15.dp))
                                Text(
                                    text = "Accessibility & LLM telemetry strictly blocked",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberWarning
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactAliasesTab(
    aliases: List<ContactAliasEntity>,
    onUpsertAlias: (alias: String, displayName: String, phoneNumber: String, isTrusted: Boolean, existingId: Long) -> Unit,
    onSetAliasTrusted: (Long, Boolean) -> Unit,
    onDeleteAlias: (Long) -> Unit
) {
    var editingId by rememberSaveable { mutableStateOf(0L) }
    var aliasDraft by rememberSaveable { mutableStateOf("") }
    var displayNameDraft by rememberSaveable { mutableStateOf("") }
    var phoneDraft by rememberSaveable { mutableStateOf("") }
    var trustedDraft by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
            border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (editingId == 0L) "ADD CONTACT ALIAS" else "EDIT CONTACT ALIAS",
                    style = MaterialTheme.typography.labelMedium,
                    color = ArcCyan
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = aliasDraft,
                        onValueChange = { aliasDraft = it },
                        label = { Text("Alias (Dad, Amma, Boss)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).testTag("alias_name_input")
                    )
                    OutlinedTextField(
                        value = displayNameDraft,
                        onValueChange = { displayNameDraft = it },
                        label = { Text("Full Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).testTag("alias_fullname_input")
                    )
                }
                OutlinedTextField(
                    value = phoneDraft,
                    onValueChange = { phoneDraft = it },
                    label = { Text("Phone Number (+91..., +1...)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("alias_phone_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Trusted contact (skip voice confirm)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Switch(
                        checked = trustedDraft,
                        onCheckedChange = { trustedDraft = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = VoidObsidian, checkedTrackColor = ArcCyan)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (aliasDraft.isNotBlank() && phoneDraft.isNotBlank()) {
                                onUpsertAlias(aliasDraft, displayNameDraft, phoneDraft, trustedDraft, editingId)
                                editingId = 0L
                                aliasDraft = ""
                                displayNameDraft = ""
                                phoneDraft = ""
                                trustedDraft = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = VoidObsidian),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("save_alias_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (editingId == 0L) "Save Alias" else "Update Alias")
                    }
                    if (editingId != 0L) {
                        OutlinedButton(
                            onClick = {
                                editingId = 0L
                                aliasDraft = ""
                                displayNameDraft = ""
                                phoneDraft = ""
                                trustedDraft = false
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(aliases, key = { it.id }) { item ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelSurface),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "\"${item.alias}\" → ${item.displayName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = item.phoneNumber,
                                style = MaterialTheme.typography.bodyMedium,
                                color = ArcCyan
                            )
                        }
                        FilterChip(
                            selected = item.isTrusted,
                            onClick = { onSetAliasTrusted(item.id, !item.isTrusted) },
                            label = { Text(if (item.isTrusted) "Trusted" else "Confirm") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = EmeraldActive,
                                selectedLabelColor = VoidObsidian,
                                containerColor = PanelElevated,
                                labelColor = TextSecondary
                            )
                        )
                        IconButton(
                            onClick = {
                                editingId = item.id
                                aliasDraft = item.alias
                                displayNameDraft = item.displayName
                                phoneDraft = item.phoneNumber
                                trustedDraft = item.isTrusted
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit alias", tint = ArcCyan)
                        }
                        IconButton(
                            onClick = { onDeleteAlias(item.id) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete alias", tint = CoralError)
                        }
                    }
                }
            }
        }
    }
}
