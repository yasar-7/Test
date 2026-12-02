package com.example

import android.app.Application
import com.example.ai.JarvisLlmPlanner
import com.example.ai.LocalLlmEngine
import com.example.ai.OfflineCommandEngine
import com.example.data.local.JarvisDatabase
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.JarvisPreferencesRepository
import com.example.data.repo.AppPackageRepository
import com.example.data.repo.CommandHistoryRepository
import com.example.data.repo.ContactRepository
import com.example.device.DeviceActionExecutor
import com.example.state.JarvisStateBus
import com.example.voice.CommandCoordinator
import com.example.voice.JarvisTtsManager
import com.example.voice.SpeechCommandListener

class JarvisApplication : Application() {
    val stateBus: JarvisStateBus by lazy { JarvisStateBus() }

    val database: JarvisDatabase by lazy { JarvisDatabase.getInstance(this) }

    val prefsRepo: JarvisPreferencesRepository by lazy { JarvisPreferencesRepository(this) }

    val apiKeyVault: ApiKeyVault by lazy { ApiKeyVault(this) }

    val appPackageRepo: AppPackageRepository by lazy {
        AppPackageRepository(this, database.appPackageDao())
    }

    val contactRepo: ContactRepository by lazy {
        ContactRepository(this, database.contactAliasDao())
    }

    val historyRepo: CommandHistoryRepository by lazy {
        CommandHistoryRepository(database.commandLogDao())
    }

    val ttsManager: JarvisTtsManager by lazy { JarvisTtsManager(this) }

    val localLlmEngine: LocalLlmEngine by lazy { LocalLlmEngine(this) }

    val deviceExecutor: DeviceActionExecutor by lazy {
        DeviceActionExecutor(this, appPackageRepo, contactRepo, database.memoryNoteDao())
    }

    val offlineEngine: OfflineCommandEngine by lazy {
        OfflineCommandEngine(appPackageRepo)
    }

    val llmPlanner: JarvisLlmPlanner by lazy { JarvisLlmPlanner() }

    val commandCoordinator: CommandCoordinator by lazy {
        CommandCoordinator(
            stateBus = stateBus,
            ttsManager = ttsManager,
            speechListener = SpeechCommandListener(this),
            offlineEngine = offlineEngine,
            localLlmEngine = localLlmEngine,
            llmPlanner = llmPlanner,
            deviceExecutor = deviceExecutor,
            appRepo = appPackageRepo,
            contactRepo = contactRepo,
            historyRepo = historyRepo,
            prefsRepo = prefsRepo,
            apiKeyVault = apiKeyVault
        )
    }

    override fun onTerminate() {
        ttsManager.shutdown()
        localLlmEngine.shutdown()
        super.onTerminate()
    }
}
