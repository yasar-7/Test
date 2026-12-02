package com.example

import android.app.Application
import com.example.ai.JarvisLlmPlanner
import com.example.data.local.JarvisDatabase
import com.example.data.prefs.JarvisPreferencesRepository
import com.example.data.repo.AppPackageRepository
import com.example.data.repo.CommandHistoryRepository
import com.example.state.JarvisStateBus
import com.example.voice.CommandCoordinator
import com.example.voice.JarvisTtsManager
import com.example.voice.SpeechCommandListener

class JarvisApplication : Application() {
    val stateBus: JarvisStateBus by lazy { JarvisStateBus() }

    val database: JarvisDatabase by lazy { JarvisDatabase.getInstance(this) }

    val prefsRepo: JarvisPreferencesRepository by lazy { JarvisPreferencesRepository(this) }

    val appPackageRepo: AppPackageRepository by lazy {
        AppPackageRepository(this, database.appPackageDao())
    }

    val historyRepo: CommandHistoryRepository by lazy {
        CommandHistoryRepository(database.commandLogDao())
    }

    val ttsManager: JarvisTtsManager by lazy { JarvisTtsManager(this) }

    val llmPlanner: JarvisLlmPlanner by lazy { JarvisLlmPlanner() }

    val commandCoordinator: CommandCoordinator by lazy {
        CommandCoordinator(
            stateBus = stateBus,
            ttsManager = ttsManager,
            speechListener = SpeechCommandListener(this),
            llmPlanner = llmPlanner,
            appRepo = appPackageRepo,
            historyRepo = historyRepo,
            prefsRepo = prefsRepo
        )
    }

    override fun onTerminate() {
        ttsManager.shutdown()
        super.onTerminate()
    }
}
