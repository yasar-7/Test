package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Radar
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
import com.example.ui.screens.ConsoleScreen
import com.example.ui.screens.InspectorScreen
import com.example.ui.screens.SetupScreen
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
    data object Console : JarvisNavDestination(
        route = "console",
        labelRes = R.string.nav_console,
        selectedIcon = Icons.Rounded.GraphicEq,
        unselectedIcon = Icons.Outlined.GraphicEq,
        testTag = "nav_console_tab"
    )

    data object Inspector : JarvisNavDestination(
        route = "inspector",
        labelRes = R.string.nav_activity,
        selectedIcon = Icons.Rounded.Radar,
        unselectedIcon = Icons.Outlined.Radar,
        testTag = "nav_inspector_tab"
    )

    data object Setup : JarvisNavDestination(
        route = "setup",
        labelRes = R.string.nav_setup,
        selectedIcon = Icons.Rounded.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_setup_tab"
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
    val currentRoute = backStackEntry?.destination?.route ?: JarvisNavDestination.Console.route

    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val readiness by viewModel.readiness.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val cachedApps by viewModel.cachedApps.collectAsStateWithLifecycle()
    val commandLogs by viewModel.commandLogs.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.indexBanner.collectAsStateWithLifecycle()
    val apiKeyStatus by viewModel.apiKeyStatus.collectAsStateWithLifecycle()
    val isVerifyingKey by viewModel.isVerifyingKey.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshReadiness()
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

    val openWriteSettings = {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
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

    val openBatterySettings = {
        context.startActivity(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshReadiness()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val destinations = listOf(
        JarvisNavDestination.Console,
        JarvisNavDestination.Inspector,
        JarvisNavDestination.Setup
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
                                label = { Text(stringResource(dest.labelRes)) },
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
                        startDestination = JarvisNavDestination.Console.route
                    ) {
                        composable(JarvisNavDestination.Console.route) {
                            ConsoleScreen(
                                liveState = liveState,
                                readiness = readiness,
                                settings = settings,
                                cachedAppCount = cachedApps.size,
                                onToggleWakeService = { viewModel.toggleWakeService() },
                                onTriggerVoiceCommand = { viewModel.triggerVoiceCommand() },
                                onSubmitTextCommand = { viewModel.submitTextCommand(it) },
                                onSelectListeningMode = { viewModel.updateListeningMode(it) },
                                onRequestPermissions = requestAllPermissions,
                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                onOpenEngineSettings = { navigateTo(JarvisNavDestination.Setup.route) }
                            )
                        }
                        composable(JarvisNavDestination.Inspector.route) {
                            InspectorScreen(
                                snapshot = liveState.latestSnapshot,
                                commandLogs = commandLogs,
                                cachedApps = cachedApps,
                                accessibilityEnabled = readiness.accessibilityEnabled,
                                bannerMessage = bannerMessage,
                                onCaptureScreenNow = { viewModel.captureScreenNow() },
                                onRefreshAppIndex = { viewModel.refreshAppIndex() },
                                onClearHistory = { viewModel.clearHistory() },
                                onDismissBanner = { viewModel.clearBanner() }
                            )
                        }
                        composable(JarvisNavDestination.Setup.route) {
                            SetupScreen(
                                readiness = readiness,
                                settings = settings,
                                cachedAppCount = cachedApps.size,
                                apiKeyStatus = apiKeyStatus,
                                isVerifyingKey = isVerifyingKey,
                                onRequestPermissions = requestAllPermissions,
                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                onOpenWriteSettings = openWriteSettings,
                                onOpenDndSettings = openDndSettings,
                                onOpenBatterySettings = openBatterySettings,
                                onSelectListeningMode = { viewModel.updateListeningMode(it) },
                                onSaveAndVerifyApiKey = { provider, key, model, baseUrl ->
                                    viewModel.saveAndVerifyApiKey(provider, key, model, baseUrl)
                                },
                                onClearApiKey = { viewModel.clearCustomApiKey() },
                                onProviderChange = { viewModel.updateAiProvider(it) },
                                onOfflineFirstChange = { viewModel.updateOfflineFirstMode(it) },
                                onOfflineOnlyChange = { viewModel.updateOfflineOnlyMode(it) },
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
