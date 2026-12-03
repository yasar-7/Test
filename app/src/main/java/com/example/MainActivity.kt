package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.configureAppCheck
import com.example.ui.JarvisViewModel
import com.example.ui.screens.AnalyserScreen
import com.example.ui.screens.ApiCornerScreen
import com.example.ui.screens.AppsScreen
import com.example.ui.screens.ConsoleScreen
import com.example.ui.screens.DebugSettingsScreen
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.DeepSlate
import com.example.ui.theme.JarvisTheme
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.VoidObsidian

private sealed class JarvisNavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    data object Home : JarvisNavDestination(
        route = "home",
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_home_tab"
    )

    data object Analyser : JarvisNavDestination(
        route = "analyser",
        labelRes = R.string.nav_analyser,
        selectedIcon = Icons.Rounded.DocumentScanner,
        unselectedIcon = Icons.Outlined.DocumentScanner,
        testTag = "nav_analyser_tab"
    )

    data object Apps : JarvisNavDestination(
        route = "apps",
        labelRes = R.string.nav_apps,
        selectedIcon = Icons.Rounded.Apps,
        unselectedIcon = Icons.Outlined.Apps,
        testTag = "nav_apps_tab"
    )

    data object ApiCorner : JarvisNavDestination(
        route = "api_corner",
        labelRes = R.string.nav_api_corner,
        selectedIcon = Icons.Rounded.Key,
        unselectedIcon = Icons.Outlined.Key,
        testTag = "nav_api_corner_tab"
    )

    data object DebugSettings : JarvisNavDestination(
        route = "debug_settings",
        labelRes = R.string.nav_debug_settings,
        selectedIcon = Icons.Rounded.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_debug_tab"
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Mandatory: Configure App Check with launch intent before UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            JarvisTheme {
                JarvisAppRoot()
            }
        }
    }
}

@Composable
private fun JarvisAppRoot(
    viewModel: JarvisViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: JarvisNavDestination.Home.route

    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val readiness by viewModel.readiness.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val cachedApps by viewModel.cachedApps.collectAsStateWithLifecycle()
    val commandLogs by viewModel.commandLogs.collectAsStateWithLifecycle()
    val contactAliases by viewModel.contactAliases.collectAsStateWithLifecycle()
    val apiKeys by viewModel.apiKeys.collectAsStateWithLifecycle()
    val activeKeyId by viewModel.activeKeyId.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.indexBanner.collectAsStateWithLifecycle()
    val apiKeyStatus by viewModel.apiKeyStatus.collectAsStateWithLifecycle()
    val isVerifyingKey by viewModel.isVerifyingKey.collectAsStateWithLifecycle()
    val probeProgress by viewModel.probeProgress.collectAsStateWithLifecycle()
    val showUnknownPrefixNotice by viewModel.showUnknownPrefixNotice.collectAsStateWithLifecycle()
    val manualSetupReport by viewModel.manualSetupReport.collectAsStateWithLifecycle()
    val localLlmStatus by viewModel.localLlmStatus.collectAsStateWithLifecycle()
    val installedLocalModels by viewModel.installedLocalModels.collectAsStateWithLifecycle()
    val localLlmMessage by viewModel.localLlmMessage.collectAsStateWithLifecycle()
    val keyTestResults by viewModel.keyTestResults.collectAsStateWithLifecycle()
    val isTestingAllKeys by viewModel.isTestingAllKeys.collectAsStateWithLifecycle()
    val secondOpenReport by viewModel.secondOpenReport.collectAsStateWithLifecycle()
    val isSimulatingSecondOpen by viewModel.isSimulatingSecondOpen.collectAsStateWithLifecycle()
    val tanglishTestOutcomes by viewModel.tanglishTestOutcomes.collectAsStateWithLifecycle()
    val isRunningScreenTest by viewModel.isRunningScreenTest.collectAsStateWithLifecycle()
    val isNetworkOnline by viewModel.isNetworkOnline.collectAsStateWithLifecycle()
    val quotaSnapshots by viewModel.quotaSnapshots.collectAsStateWithLifecycle()
    val limitProofScore by viewModel.limitProofScore.collectAsStateWithLifecycle()
    val cloudCallLedger by viewModel.cloudCallLedger.collectAsStateWithLifecycle()
    val queuedRetryCommands by viewModel.queuedRetryCommands.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshReadiness()
    }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalModelUri(uri)
        }
    }

    val requestAllPermissions = {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    val openAccessibilitySettings = {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    val openOverlaySettings = {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    val openWriteSettings = {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    val openDndSettings = {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    val installTtsData = {
        try {
            context.startActivity(viewModel.buildInstallTtsDataIntent())
        } catch (_: Exception) {
            Toast.makeText(context, "Unable to open system TTS voice installer", Toast.LENGTH_SHORT).show()
        }
    }

    val requestBatteryExemption = {
        try {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (_: Exception) {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    val copyAllLogs = {
        val report = viewModel.buildExportLogsText()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Jarvis Logs", report))
        Toast.makeText(context, "Copied debug logs to clipboard", Toast.LENGTH_SHORT).show()
    }

    val exportAllLogs = {
        val report = viewModel.buildExportLogsText()
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Jarvis Debug Report")
            putExtra(Intent.EXTRA_TEXT, report)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Export Jarvis Logs"))
    }

    val exportAnalyserJson: (String) -> Unit = { payload ->
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, "Jarvis Screen Analysis JSON")
            putExtra(Intent.EXTRA_TEXT, payload)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Export Screen Analysis"))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val destinations = listOf(
        JarvisNavDestination.Home,
        JarvisNavDestination.Analyser,
        JarvisNavDestination.Apps,
        JarvisNavDestination.ApiCorner,
        JarvisNavDestination.DebugSettings
    )

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val activeKey = apiKeys.firstOrNull { it.id == activeKeyId && it.enabled }
        ?: apiKeys.firstOrNull { it.enabled }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = VoidObsidian,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = DeepSlate) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ArcCyan,
                                    selectedTextColor = ArcCyan,
                                    indicatorColor = PanelElevated,
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = DeepSlate) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = ArcCyan,
                                    selectedTextColor = ArcCyan,
                                    indicatorColor = PanelElevated,
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = JarvisNavDestination.Home.route
                    ) {
                        composable(JarvisNavDestination.Home.route) {
                            ConsoleScreen(
                                liveState = liveState,
                                readiness = readiness,
                                settings = settings,
                                activeKey = activeKey,
                                localLlmStatus = localLlmStatus,
                                cachedAppCount = cachedApps.size,
                                onToggleWakeService = { viewModel.toggleWakeService() },
                                onTriggerVoiceCommand = { viewModel.triggerVoiceCommand() },
                                onStopCurrentTask = { viewModel.stopCurrentTask() },
                                onPauseTask = { viewModel.pauseTask() },
                                onResumeTask = { viewModel.resumeTask() },
                                onSelectDisambiguationOption = { viewModel.selectDisambiguationChoice(it) },
                                onCancelDisambiguation = { viewModel.cancelDisambiguation() },
                                onInstallTtsData = installTtsData,
                                onSubmitTextCommand = { viewModel.submitTextCommand(it) },
                                onSelectListeningMode = { viewModel.updateListeningMode(it) },
                                onRequestPermissions = requestAllPermissions,
                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                onOpenOverlaySettings = openOverlaySettings,
                                onRequestBatteryExemption = requestBatteryExemption,
                                onDismissOnboarding = { viewModel.dismissOnboarding() },
                                onOpenApiCorner = { navigateTo(JarvisNavDestination.ApiCorner.route) }
                            )
                        }
                        composable(JarvisNavDestination.Analyser.route) {
                            AnalyserScreen(
                                telemetry = liveState.liveAnalysis,
                                pendingDisambiguation = liveState.pendingDisambiguation,
                                isRunningTest = isRunningScreenTest,
                                accessibilityConnected = readiness.accessibilityEnabled,
                                onRunTestOnCurrentScreen = { target -> viewModel.testScreenAnalyserNow(target) },
                                onSelectDisambiguationOption = { viewModel.selectDisambiguationChoice(it) },
                                onCancelDisambiguation = { viewModel.cancelDisambiguation() },
                                onExportJson = exportAnalyserJson
                            )
                        }
                        composable(JarvisNavDestination.Apps.route) {
                            AppsScreen(
                                cachedApps = cachedApps,
                                contactAliases = contactAliases,
                                bannerMessage = bannerMessage,
                                onRefreshAppIndex = { viewModel.refreshAppIndex() },
                                onSetAppAllowed = { pkg, allow -> viewModel.setAppAllowed(pkg, allow) },
                                onSetAppTrusted = { pkg, trust -> viewModel.setAppTrusted(pkg, trust) },
                                onUpsertAlias = { alias, name, phone, trusted, existingId ->
                                    viewModel.upsertContactAlias(alias, name, phone, trusted, existingId)
                                },
                                onSetAliasTrusted = { id, trust -> viewModel.setContactAliasTrusted(id, trust) },
                                onDeleteAlias = { id -> viewModel.deleteContactAlias(id) },
                                onDismissBanner = { viewModel.clearBanner() }
                            )
                        }
                        composable(JarvisNavDestination.ApiCorner.route) {
                            ApiCornerScreen(
                                apiKeys = apiKeys,
                                activeKeyId = activeKeyId,
                                settings = settings,
                                apiKeyStatus = apiKeyStatus,
                                isVerifyingKey = isVerifyingKey,
                                probeProgress = probeProgress,
                                showUnknownPrefixNotice = showUnknownPrefixNotice,
                                manualSetupReport = manualSetupReport,
                                localLlmStatus = localLlmStatus,
                                localModelPresets = viewModel.localModelPresets,
                                installedLocalModels = installedLocalModels,
                                localLlmMessage = localLlmMessage,
                                keyTestResults = keyTestResults,
                                isTestingAllKeys = isTestingAllKeys,
                                isNetworkOnline = isNetworkOnline,
                                quotaSnapshots = quotaSnapshots,
                                limitProofScore = limitProofScore,
                                onSubmitKeyForDetection = { id, label, prov, key, url, auth, tier, prefModel ->
                                    viewModel.submitPastedKeyForDetection(id, label, prov, key, url, auth, tier, prefModel)
                                },
                                onConfirmUnknownPrefixProbe = { viewModel.confirmUnknownPrefixProbe() },
                                onDismissUnknownPrefixNotice = { viewModel.dismissUnknownPrefixNotice() },
                                onTestManualEndpoint = { id, label, key, url, auth, tier, model ->
                                    viewModel.testManualEndpoint(id, label, key, url, auth, tier, model)
                                },
                                onTestAllKeys = { viewModel.testAllKeys() },
                                onLimitProofModeChange = { viewModel.updateLimitProofModeEnabled(it) },
                                onDefaultFreeRpmChange = { viewModel.updateDefaultFreeRpmLimit(it) },
                                onDefaultFreeRpdChange = { viewModel.updateDefaultFreeRpdLimit(it) },
                                onTestSavedKey = { viewModel.testSavedKey(it) },
                                onRefreshModelsForKey = { viewModel.refreshModelsForKey(it) },
                                onSelectActiveKey = { viewModel.selectActiveApiKey(it) },
                                onSelectModelForKey = { id, m -> viewModel.selectModelForKey(id, m) },
                                onToggleKeyEnabled = { id, enabled -> viewModel.toggleKeyEnabled(id, enabled) },
                                onUpdateKeyTier = { id, tier -> viewModel.updateKeyTier(id, tier) },
                                onMoveKeyPriority = { id, delta -> viewModel.moveKeyPriority(id, delta) },
                                onClearKeyStatusFlags = { viewModel.clearKeyStatusFlags(it) },
                                onDeleteKey = { viewModel.deleteApiKey(it) },
                                onAllowPaidApisChange = { viewModel.updateAllowPaidApis(it) },
                                onDailyCallCapChange = { viewModel.updateDailyCallCap(it) },
                                onDailyPaidCallCapChange = { viewModel.updateDailyPaidCallCap(it) },
                                onDailyPaidSpendLimitChange = { viewModel.updateDailyPaidSpendLimitUsd(it) },
                                onDownloadPreset = { viewModel.downloadLocalModelPreset(it) },
                                onPickLocalModelFile = {
                                    modelPickerLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                                },
                                onSelectLocalModelFile = { viewModel.selectLocalModelFile(it) },
                                onUnloadLocalModel = { viewModel.unloadLocalModelNow() },
                                onUseLocalLlmFallbackChange = { viewModel.updateUseLocalLlmFallback(it) }
                            )
                        }
                        composable(JarvisNavDestination.DebugSettings.route) {
                            DebugSettingsScreen(
                                snapshot = liveState.latestSnapshot,
                                commandLogs = commandLogs,
                                readiness = readiness,
                                settings = settings,
                                cachedAppCount = cachedApps.size,
                                missingTtsLocale = liveState.missingTtsLocale,
                                keyTestResults = keyTestResults,
                                isTestingAllKeys = isTestingAllKeys,
                                secondOpenReport = secondOpenReport,
                                isSimulatingSecondOpen = isSimulatingSecondOpen,
                                tanglishTestOutcomes = tanglishTestOutcomes,
                                cloudCallLedger = cloudCallLedger,
                                queuedRetryCommands = queuedRetryCommands,
                                onResetQuotaCounters = { viewModel.resetQuotaCounters() },
                                onTestAllKeys = { viewModel.testAllKeys() },
                                onSimulateSecondOpen = { viewModel.simulateSecondOpen() },
                                onRunTanglishTests = { viewModel.runTanglishTests() },
                                onInstallTtsData = installTtsData,
                                onCaptureScreenNow = { viewModel.captureScreenNow() },
                                onClearHistory = { viewModel.clearHistory() },
                                onCopyAllLogs = copyAllLogs,
                                onExportAllLogs = exportAllLogs,
                                onRequestPermissions = requestAllPermissions,
                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                onOpenOverlaySettings = openOverlaySettings,
                                onRequestBatteryExemption = requestBatteryExemption,
                                onOpenWriteSettings = openWriteSettings,
                                onOpenDndSettings = openDndSettings,
                                onOfflineFirstChange = { viewModel.updateOfflineFirstMode(it) },
                                onOfflineOnlyChange = { viewModel.updateOfflineOnlyMode(it) },
                                onConfirmSensitiveChange = { viewModel.updateConfirmSensitiveActions(it) },
                                onSkipConfirmTrustedChange = { viewModel.updateSkipConfirmForTrusted(it) },
                                onSkipAskStrongMatchChange = { viewModel.updateSkipAskStrongMatch(it) },
                                onVoiceLanguageModeChange = { viewModel.updateVoiceLanguageMode(it) },
                                onWakeSensitivityChange = { viewModel.updateWakeSensitivity(it) },
                                onPreferOfflineSpeechChange = { viewModel.updatePreferOfflineSpeech(it) },
                                onSpeakResponsesChange = { viewModel.updateSpeakResponses(it) },
                                onTtsRateChange = { viewModel.updateTtsRate(it) },
                                onMaxStepsChange = { viewModel.updateMaxSteps(it) }
                            )
                        }
                    }
                }
            }
        }
    }
}
