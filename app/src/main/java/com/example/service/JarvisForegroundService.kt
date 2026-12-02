package com.example.service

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
import androidx.core.app.NotificationCompat
import com.example.JarvisApplication
import com.example.MainActivity
import com.example.R
import com.example.voice.SpeechCommandListener
import com.example.voice.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeEngine: WakeWordEngine? = null
    private var currentSensitivity = 0.55f

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopWakeEngine()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TRIGGER_COMMAND -> {
                ensureForegroundStarted()
                serviceScope.launch {
                    withTimedWakeLock {
                        (application as JarvisApplication).commandCoordinator.handleManualVoiceCommand()
                    }
                }
                return START_STICKY
            }

            else -> {
                ensureForegroundStarted()
                startWakeEngine()
                return START_STICKY
            }
        }
    }

    private fun ensureForegroundStarted() {
        val notification = buildNotification("Listening for \"Hey Jarvis\"")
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

        serviceScope.launch {
            app.prefsRepo.settings.collect { settings ->
                currentSensitivity = settings.wakeSensitivity
            }
        }

        if (wakeEngine == null) {
            val listener = SpeechCommandListener(applicationContext)
            wakeEngine = WakeWordEngine(
                context = applicationContext,
                stateBus = app.stateBus,
                speechListener = listener,
                sensitivityProvider = { currentSensitivity },
                onWakeDetected = {
                    withTimedWakeLock {
                        app.commandCoordinator.handleWakeAndListen()
                    }
                }
            )
            app.commandCoordinator.attachWakeEngine(wakeEngine)
            wakeEngine?.start(serviceScope)
        }
    }

    private fun stopWakeEngine() {
        val app = application as? JarvisApplication
        wakeEngine?.stop()
        wakeEngine = null
        app?.commandCoordinator?.attachWakeEngine(null)
        app?.stateBus?.setServiceRunning(false)
    }

    private suspend fun withTimedWakeLock(block: suspend () -> Unit) {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = pm?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Jarvis::WakeCommandLock"
        )
        try {
            wakeLock?.acquire(30_000L)
            block()
        } finally {
            if (wakeLock?.isHeld == true) {
                wakeLock.release()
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
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
