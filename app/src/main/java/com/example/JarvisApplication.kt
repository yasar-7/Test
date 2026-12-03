package com.example

import android.app.Application
import com.example.ai.JarvisLlmPlanner
import com.example.ai.LlmLayerManager
import com.example.ai.LocalLlmEngine
import com.example.ai.OfflineCommandEngine
import com.example.ai.TemplateCommandPlanner
import com.example.data.local.JarvisDatabase
import com.example.data.prefs.ApiKeyVault
import com.example.data.prefs.JarvisPreferencesRepository
import com.example.data.repo.AppPackageRepository
import com.example.data.repo.AppUiKnowledgeRepository
import com.example.data.repo.ChoiceMemoryRepository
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

    val llmLayerManager: LlmLayerManager by lazy { LlmLayerManager.getInstance(this) }

    val prefsRepo: JarvisPreferencesRepository by lazy { llmLayerManager.prefsRepo }

    val apiKeyVault: ApiKeyVault by lazy { llmLayerManager.keyVault }

    val llmPlanner: JarvisLlmPlanner by lazy { llmLayerManager.planner }

    val appPackageRepo: AppPackageRepository by lazy {
        AppPackageRepository(this, database.appPackageDao())
    }

    val appUiKnowledgeRepo: AppUiKnowledgeRepository by lazy {
        AppUiKnowledgeRepository(database.appUiKnowledgeDao())
    }

    val contactRepo: ContactRepository by lazy {
        ContactRepository(this, database.contactAliasDao())
    }

    val choiceMemoryRepo: ChoiceMemoryRepository by lazy {
        ChoiceMemoryRepository(database.choiceMemoryDao())
    }

    val historyRepo: CommandHistoryRepository by lazy {
        CommandHistoryRepository(database.commandLogDao())
    }

    val ttsManager: JarvisTtsManager by lazy {
        JarvisTtsManager(this) { missingLocale ->
            stateBus.setMissingTtsLocale(missingLocale)
        }
    }

    val localLlmEngine: LocalLlmEngine by lazy { LocalLlmEngine(this) }

    val deviceExecutor: DeviceActionExecutor by lazy {
        DeviceActionExecutor(this, appPackageRepo, contactRepo, database.memoryNoteDao())
    }

    val offlineEngine: OfflineCommandEngine by lazy {
        OfflineCommandEngine(appPackageRepo)
    }

    val templatePlanner: TemplateCommandPlanner by lazy {
        TemplateCommandPlanner(appUiKnowledgeRepo)
    }

    val commandCoordinator: CommandCoordinator by lazy {
        CommandCoordinator(
            stateBus = stateBus,
            ttsManager = ttsManager,
            speechListener = SpeechCommandListener(this),
            offlineEngine = offlineEngine,
            templatePlanner = templatePlanner,
            localLlmEngine = localLlmEngine,
            llmLayerManager = llmLayerManager,
            llmPlanner = llmPlanner,
            deviceExecutor = deviceExecutor,
            appRepo = appPackageRepo,
            appUiKnowledgeRepo = appUiKnowledgeRepo,
            contactRepo = contactRepo,
            choiceMemoryRepo = choiceMemoryRepo,
            historyRepo = historyRepo,
            prefsRepo = prefsRepo,
            apiKeyVault = apiKeyVault
        )
    }

    override fun onCreate() {
        super.onCreate()
        llmLayerManager.cloudQueue.attachRetryExecutor { queuedCmd ->
            commandCoordinator.handleQueuedRetryCommand(queuedCmd)
        }
    }

    override fun onTerminate() {
        ttsManager.shutdown()
        localLlmEngine.shutdown()
        super.onTerminate()
    }
}
