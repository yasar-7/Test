package com.example.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.JarvisApplication
import com.example.MainActivity
import com.example.R
import com.example.data.prefs.ListeningMode
import com.example.voice.SpeechCommandListener
import com.example.voice.WakeWordEngine
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "JarvisForegroundService"

class JarvisForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "jarvis_wake_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.jarvis.ACTION_START"
        const val ACTION_STOP = "com.example.jarvis.ACTION_STOP"
        const val ACTION_TRIGGER_COMMAND = "com.example.jarvis.ACTION_TRIGGER_COMMAND"

        fun start(context: Context) {
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Unhandled coroutine exception in JarvisForegroundService", throwable)
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private var wakeEngine: WakeWordEngine? = null
    private var settingsCollectorJob: Job? = null

    @Volatile
    private var userRequestedStop = false

    @Volatile
    private var currentMode = ListeningMode.BALANCED

    @Volatile
    private var currentSensitivity = 0.65f

    @Volatile
    private var currentPreferOffline = false

    private var persistentWakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return try {
            when (intent?.action) {
                ACTION_STOP -> {
                    userRequestedStop = true
                    stopWakeEngine()
                    releasePersistentWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    START_NOT_STICKY
                }

                ACTION_TRIGGER_COMMAND -> {
                    userRequestedStop = false
                    ensureForegroundStarted()
                    serviceScope.launch {
                        try {
                            withTimedWakeLock {
                                (application as JarvisApplication).commandCoordinator.handleManualVoiceCommand()
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Manual voice trigger failed", e)
                        }
                    }
                    START_STICKY
                }

                else -> {
                    userRequestedStop = false
                    ensureForegroundStarted()
                    startWakeEngine()
                    START_STICKY
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "onStartCommand error", e)
            START_STICKY
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!userRequestedStop) {
            scheduleRestartOnTaskRemoved()
        }
    }

    private fun scheduleRestartOnTaskRemoved() {
        try {
            val restartIntent = Intent(applicationContext, JarvisForegroundService::class.java).apply {
                action = ACTION_START
            }
            val pending = PendingIntent.getForegroundService(
                applicationContext,
                99,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1200L, pending)
        } catch (e: Exception) {
            Log.w(TAG, "Could not schedule service restart", e)
        }
    }

    private fun ensureForegroundStarted() {
        val notification = buildNotification("${currentMode.title} Mode • Listening for \"Hey Jarvis\"")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startWakeEngine() {
        val app = application as JarvisApplication
        app.stateBus.setServiceRunning(true)
        app.llmLayerManager.startBackgroundHealthLoop(serviceScope)

        if (settingsCollectorJob?.isActive != true) {
            settingsCollectorJob = serviceScope.launch {
                try {
                    app.prefsRepo.settings.collect { settings ->
                        currentMode = settings.listeningMode
                        currentSensitivity = settings.wakeSensitivity
                        currentPreferOffline = settings.preferOfflineSpeech

                        if (settings.listeningMode == ListeningMode.BALANCED ||
                            settings.listeningMode == ListeningMode.PRO
                        ) {
                            acquirePersistentWakeLock()
                        } else {
                            releasePersistentWakeLock()
                        }

                        val nm = getSystemService(NotificationManager::class.java)
                        nm?.notify(
                            NOTIFICATION_ID,
                            buildNotification("${settings.listeningMode.title} Mode • Listening for \"Hey Jarvis\"")
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Settings collector failed", e)
                }
            }
        }

        if (wakeEngine == null) {
            val listener = SpeechCommandListener(applicationContext)
            wakeEngine = WakeWordEngine(
                context = applicationContext,
                stateBus = app.stateBus,
                speechListener = listener,
                modeProvider = { currentMode },
                sensitivityProvider = { currentSensitivity },
                preferOfflineProvider = { currentPreferOffline },
                onWakeDetected = { trailingCmd ->
                    try {
                        withTimedWakeLock {
                            app.commandCoordinator.handleWakeAndListen(trailingCmd)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "onWakeDetected execution failed", e)
                    }
                }
            )
            app.commandCoordinator.attachWakeEngine(wakeEngine)
            wakeEngine?.start(serviceScope)
        }
    }

    private fun stopWakeEngine() {
        val app = application as? JarvisApplication
        app?.llmLayerManager?.stopBackgroundHealthLoop()
        settingsCollectorJob?.cancel()
        settingsCollectorJob = null
        wakeEngine?.stop()
        wakeEngine = null
        app?.commandCoordinator?.attachWakeEngine(null)
        app?.ttsManager?.shutdown()
        app?.stateBus?.setServiceRunning(false)
    }

    private fun acquirePersistentWakeLock() {
        try {
            if (persistentWakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            persistentWakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Jarvis::ScreenOffListeningLock"
            ).apply {
                setReferenceCounted(false)
                acquire(8 * 60 * 60 * 1000L)
            }
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock acquire failed", e)
        }
    }

    private fun releasePersistentWakeLock() {
        try {
            if (persistentWakeLock?.isHeld == true) {
                persistentWakeLock?.release()
            }
        } catch (_: Exception) {
        } finally {
            persistentWakeLock = null
        }
    }

    private suspend fun withTimedWakeLock(block: suspend () -> Unit) {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = pm?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Jarvis::WakeCommandLock"
        )
        try {
            wakeLock?.acquire(120_000L)
            block()
        } finally {
            try {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val speakIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, JarvisForegroundService::class.java).apply {
                action = ACTION_TRIGGER_COMMAND
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, JarvisForegroundService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle("Jarvis Active")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_btn_speak_now, "Speak Now", speakIntent)
            .addAction(android.R.drawable.ic_media_pause, "Pause", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        stopWakeEngine()
        releasePersistentWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
