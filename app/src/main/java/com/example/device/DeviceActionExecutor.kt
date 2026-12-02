package com.example.device

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.example.ai.ActionExecutionResult
import com.example.ai.JarvisActionType
import com.example.ai.JarvisPlannedAction
import com.example.data.local.MemoryNoteDao
import com.example.data.local.MemoryNoteEntity
import com.example.data.repo.AppPackageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DeviceActionExecutor(
    private val context: Context,
    private val appRepo: AppPackageRepository,
    private val memoryDao: MemoryNoteDao
) {
    @Volatile
    private var torchEnabled = false

    fun canHandleDirectly(type: JarvisActionType): Boolean = when (type) {
        JarvisActionType.OPEN_APP,
        JarvisActionType.CALL,
        JarvisActionType.SEND_SMS,
        JarvisActionType.SEND_WHATSAPP,
        JarvisActionType.SEARCH_WEB,
        JarvisActionType.NAVIGATE_MAPS,
        JarvisActionType.OPEN_CAMERA,
        JarvisActionType.FLASHLIGHT,
        JarvisActionType.VOLUME,
        JarvisActionType.BRIGHTNESS,
        JarvisActionType.RINGER_MODE,
        JarvisActionType.MEDIA,
        JarvisActionType.SET_ALARM,
        JarvisActionType.SET_TIMER,
        JarvisActionType.OPEN_SETTINGS,
        JarvisActionType.REMEMBER_NOTE,
        JarvisActionType.RECALL_NOTES,
        JarvisActionType.DEVICE_STATUS -> true
        else -> false
    }

    suspend fun execute(action: JarvisPlannedAction): ActionExecutionResult {
        return when (action.action) {
            JarvisActionType.OPEN_APP -> {
                val query = action.target.ifBlank { action.text }
                val (ok, msg) = appRepo.launchApp(query)
                ActionExecutionResult(action, ok, msg)
            }

            JarvisActionType.CALL -> placeCall(action)
            JarvisActionType.SEND_SMS -> sendSms(action)
            JarvisActionType.SEND_WHATSAPP -> sendWhatsApp(action)
            JarvisActionType.SEARCH_WEB -> searchWebOrYouTube(action)
            JarvisActionType.NAVIGATE_MAPS -> navigateMaps(action)
            JarvisActionType.OPEN_CAMERA -> openCamera(action)
            JarvisActionType.FLASHLIGHT -> toggleFlashlight(action)
            JarvisActionType.VOLUME -> adjustVolume(action)
            JarvisActionType.BRIGHTNESS -> adjustBrightness(action)
            JarvisActionType.RINGER_MODE -> setRingerMode(action)
            JarvisActionType.MEDIA -> controlMedia(action)
            JarvisActionType.SET_ALARM -> setAlarm(action)
            JarvisActionType.SET_TIMER -> setTimer(action)
            JarvisActionType.OPEN_SETTINGS -> openSystemSettings(action)
            JarvisActionType.REMEMBER_NOTE -> rememberNote(action)
            JarvisActionType.RECALL_NOTES -> recallNotes(action)
            JarvisActionType.DEVICE_STATUS -> getDeviceStatus(action)
            else -> ActionExecutionResult(action, false, "Unsupported direct device action")
        }
    }

    private suspend fun placeCall(action: JarvisPlannedAction): ActionExecutionResult {
        val rawTarget = action.target.ifBlank { action.text }.trim()
        if (rawTarget.isBlank()) {
            return ActionExecutionResult(action, false, "No contact or number specified")
        }

        val resolved = resolvePhoneNumber(rawTarget)
        val phoneNumber = resolved.first
        val displayName = resolved.second

        if (phoneNumber.isBlank()) {
            return ActionExecutionResult(
                action,
                false,
                "Could not find a phone number for \"$rawTarget\". Grant Contacts permission or speak the digits."
            )
        }

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val intent = Intent(
            if (hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            Uri.parse("tel:${Uri.encode(phoneNumber)}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            context.startActivity(intent)
            val mode = if (hasCallPermission) "Calling" else "Dialing"
            ActionExecutionResult(action, true, "$mode $displayName ($phoneNumber)")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Call failed: ${e.localizedMessage}")
        }
    }

    private suspend fun sendSms(action: JarvisPlannedAction): ActionExecutionResult {
        val rawTarget = action.target.trim()
        val messageBody = action.text.trim()
        val resolved = if (rawTarget.isNotBlank()) resolvePhoneNumber(rawTarget) else ("" to "")
        val number = resolved.first

        val uri = if (number.isNotBlank()) {
            Uri.parse("smsto:${Uri.encode(number)}")
        } else {
            Uri.parse("smsto:")
        }
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            putExtra("sms_body", messageBody)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val who = resolved.second.ifBlank { rawTarget.ifBlank { "recipient" } }
            ActionExecutionResult(action, true, "Opened SMS draft for $who")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Could not open SMS app: ${e.localizedMessage}")
        }
    }

    private suspend fun sendWhatsApp(action: JarvisPlannedAction): ActionExecutionResult {
        val rawTarget = action.target.trim()
        val msg = action.text.trim()
        val resolved = if (rawTarget.isNotBlank()) resolvePhoneNumber(rawTarget) else ("" to "")
        val digits = resolved.first.filter { it.isDigit() || it == '+' }.removePrefix("+")

        val url = if (digits.isNotBlank()) {
            "https://wa.me/$digits?text=${URLEncoder.encode(msg, "UTF-8")}"
        } else {
            "https://wa.me/?text=${URLEncoder.encode(msg, "UTF-8")}"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val who = resolved.second.ifBlank { rawTarget.ifBlank { "WhatsApp" } }
            ActionExecutionResult(action, true, "Opened WhatsApp message for $who")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "WhatsApp failed: ${e.localizedMessage}")
        }
    }

    private fun searchWebOrYouTube(action: JarvisPlannedAction): ActionExecutionResult {
        val engine = action.target.trim().lowercase()
        val query = action.text.ifBlank { action.target }.trim()
        if (query.isBlank()) {
            return ActionExecutionResult(action, false, "No search query provided")
        }

        val url = when {
            query.startsWith("http://") || query.startsWith("https://") -> query
            engine.contains("youtube") ->
                "https://www.youtube.com/results?search_query=${URLEncoder.encode(query, "UTF-8")}"
            else ->
                "https://www.google.com/search?q=${URLEncoder.encode(query, "UTF-8")}"
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionExecutionResult(action, true, "Opened search for \"$query\"")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Search failed: ${e.localizedMessage}")
        }
    }

    private fun navigateMaps(action: JarvisPlannedAction): ActionExecutionResult {
        val dest = action.target.ifBlank { action.text }.trim()
        if (dest.isBlank()) return ActionExecutionResult(action, false, "No destination provided")
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(dest)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionExecutionResult(action, true, "Opening maps for \"$dest\"")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Maps unavailable: ${e.localizedMessage}")
        }
    }

    private fun openCamera(action: JarvisPlannedAction): ActionExecutionResult {
        val mode = action.target.ifBlank { action.text }.lowercase()
        val intentAction = if (mode.contains("video") || mode.contains("record")) {
            MediaStore.INTENT_ACTION_VIDEO_CAMERA
        } else {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }
        val intent = Intent(intentAction).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionExecutionResult(action, true, "Opened camera")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Camera error: ${e.localizedMessage}")
        }
    }

    private fun toggleFlashlight(action: JarvisPlannedAction): ActionExecutionResult {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return ActionExecutionResult(action, false, "CameraManager unavailable")
        return try {
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ActionExecutionResult(action, false, "No flashlight found on device")

            val mode = action.target.ifBlank { action.text }.lowercase()
            val nextState = when {
                mode.contains("on") || mode == "true" -> true
                mode.contains("off") || mode == "false" -> false
                else -> !torchEnabled
            }
            cm.setTorchMode(cameraId, nextState)
            torchEnabled = nextState
            ActionExecutionResult(
                action,
                true,
                if (nextState) "Flashlight turned on" else "Flashlight turned off"
            )
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Flashlight error: ${e.localizedMessage}")
        }
    }

    private fun adjustVolume(action: JarvisPlannedAction): ActionExecutionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionExecutionResult(action, false, "AudioManager unavailable")
        val mode = action.target.ifBlank { action.text }.lowercase()
        val stream = when {
            mode.contains("ring") -> AudioManager.STREAM_RING
            mode.contains("alarm") -> AudioManager.STREAM_ALARM
            else -> AudioManager.STREAM_MUSIC
        }
        return try {
            when {
                mode.contains("max") || mode.contains("full") -> {
                    val max = am.getStreamMaxVolume(stream)
                    am.setStreamVolume(stream, max, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Set volume to maximum")
                }
                mode.contains("up") || mode.contains("increase") || mode.contains("louder") -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Increased volume")
                }
                mode.contains("down") || mode.contains("decrease") || mode.contains("lower") -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Lowered volume")
                }
                mode.contains("unmute") -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Unmuted volume")
                }
                mode.contains("mute") || mode.contains("silent") -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Muted volume")
                }
                else -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Showed volume slider")
                }
            }
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Volume error: ${e.localizedMessage}")
        }
    }

    private fun adjustBrightness(action: JarvisPlannedAction): ActionExecutionResult {
        if (!Settings.System.canWrite(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
            return ActionExecutionResult(
                action,
                false,
                "Grant Modify System Settings permission for Jarvis to change brightness"
            )
        }
        val mode = action.target.ifBlank { action.text }.lowercase()
        return try {
            val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val pct = Regex("(\\d{1,3})").find(mode)?.groupValues?.get(1)?.toIntOrNull()
            val next = when {
                pct != null -> ((pct.coerceIn(5, 100) / 100f) * 255).toInt()
                mode.contains("max") || mode.contains("full") -> 255
                mode.contains("min") || mode.contains("low") -> 20
                mode.contains("up") || mode.contains("increase") || mode.contains("brighter") ->
                    (current + 55).coerceAtMost(255)
                mode.contains("down") || mode.contains("decrease") || mode.contains("dim") ->
                    (current - 55).coerceAtLeast(15)
                else -> 150
            }
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
            val levelPct = ((next / 255f) * 100).toInt()
            ActionExecutionResult(action, true, "Set brightness to $levelPct%")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Brightness error: ${e.localizedMessage}")
        }
    }

    private fun setRingerMode(action: JarvisPlannedAction): ActionExecutionResult {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionExecutionResult(action, false, "AudioManager unavailable")
        if (nm != null && !nm.isNotificationPolicyAccessGranted) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return ActionExecutionResult(
                action,
                false,
                "Grant Do Not Disturb access to Jarvis to change ringer mode"
            )
        }
        val mode = action.target.ifBlank { action.text }.lowercase()
        return try {
            when {
                mode.contains("silent") || mode.contains("dnd") -> {
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                    ActionExecutionResult(action, true, "Phone set to silent")
                }
                mode.contains("vibrate") -> {
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    ActionExecutionResult(action, true, "Phone set to vibrate")
                }
                else -> {
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    ActionExecutionResult(action, true, "Phone ringer set to normal")
                }
            }
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Ringer error: ${e.localizedMessage}")
        }
    }

    private fun controlMedia(action: JarvisPlannedAction): ActionExecutionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionExecutionResult(action, false, "AudioManager unavailable")
        val cmd = action.target.ifBlank { action.text }.lowercase()
        val keyCode = when {
            cmd.contains("next") || cmd.contains("skip") -> KeyEvent.KEYCODE_MEDIA_NEXT
            cmd.contains("prev") || cmd.contains("back") -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            cmd.contains("pause") -> KeyEvent.KEYCODE_MEDIA_PAUSE
            cmd.contains("stop") -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        return try {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            ActionExecutionResult(action, true, "Sent media command ($cmd)")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Media error: ${e.localizedMessage}")
        }
    }

    private fun setAlarm(action: JarvisPlannedAction): ActionExecutionResult {
        val parts = action.target.split(":")
        val hour = parts.getOrNull(0)?.trim()?.toIntOrNull()?.coerceIn(0, 23) ?: 7
        val minute = parts.getOrNull(1)?.trim()?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, action.text.ifBlank { "Jarvis Alarm" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionExecutionResult(action, true, String.format("Set alarm for %02d:%02d", hour, minute))
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Alarm failed: ${e.localizedMessage}")
        }
    }

    private fun setTimer(action: JarvisPlannedAction): ActionExecutionResult {
        val seconds = action.target.toIntOrNull()?.coerceIn(1, 86400) ?: 60
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, action.text.ifBlank { "Jarvis Timer" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionExecutionResult(action, true, "Started ${seconds}s timer")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Timer failed: ${e.localizedMessage}")
        }
    }

    private fun openSystemSettings(action: JarvisPlannedAction): ActionExecutionResult {
        val section = action.target.ifBlank { action.text }.lowercase()
        val settingsAction = when {
            section.contains("wifi") || section.contains("wi-fi") -> Settings.ACTION_WIFI_SETTINGS
            section.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
            section.contains("display") || section.contains("brightness") -> Settings.ACTION_DISPLAY_SETTINGS
            section.contains("sound") || section.contains("audio") -> Settings.ACTION_SOUND_SETTINGS
            section.contains("app") -> Settings.ACTION_APPLICATION_SETTINGS
            section.contains("battery") -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            section.contains("location") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            section.contains("mobile") || section.contains("data") || section.contains("network") ->
                Settings.ACTION_WIRELESS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(settingsAction).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionExecutionResult(action, true, "Opened ${section.ifBlank { "system" }} settings")
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Could not open settings: ${e.localizedMessage}")
        }
    }

    private suspend fun rememberNote(action: JarvisPlannedAction): ActionExecutionResult =
        withContext(Dispatchers.IO) {
            val content = action.text.ifBlank { action.target }.trim()
            if (content.isBlank()) {
                return@withContext ActionExecutionResult(action, false, "Nothing to remember")
            }
            memoryDao.insert(MemoryNoteEntity(content = content))
            ActionExecutionResult(action, true, "Remembered: \"$content\"")
        }

    private suspend fun recallNotes(action: JarvisPlannedAction): ActionExecutionResult =
        withContext(Dispatchers.IO) {
            val notes = memoryDao.getRecentOnce()
            if (notes.isEmpty()) {
                ActionExecutionResult(action, true, "You haven't saved any notes yet, boss.")
            } else {
                val summary = notes.take(3).joinToString("; ") { it.content }
                ActionExecutionResult(action, true, "Here is what you saved: $summary")
            }
        }

    private fun getDeviceStatus(action: JarvisPlannedAction): ActionExecutionResult {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        val dateStr = SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date())
        val query = action.target.ifBlank { action.text }.lowercase()
        val msg = when {
            query.contains("battery") && batteryPct >= 0 -> "Battery is at $batteryPct%"
            query.contains("date") || query.contains("day") -> "Today is $dateStr"
            query.contains("time") -> "It is $timeStr"
            batteryPct >= 0 -> "It is $timeStr on $dateStr, and battery is at $batteryPct%"
            else -> "It is $timeStr on $dateStr"
        }
        return ActionExecutionResult(action, true, msg)
    }

    private suspend fun resolvePhoneNumber(query: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val digitsOnly = query.filter { it.isDigit() || it == '+' }
            if (digitsOnly.length >= 3 && query.count { it.isLetter() } <= 1) {
                return@withContext digitsOnly to digitsOnly
            }

            val hasContacts = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasContacts) {
                return@withContext "" to query
            }

            val normQuery = query.lowercase().trim()
            var bestMatch: Pair<String, String>? = null
            try {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameIdx)?.trim().orEmpty()
                        val number = cursor.getString(numIdx)?.trim().orEmpty()
                        if (name.isEmpty() || number.isEmpty()) continue
                        val lower = name.lowercase()
                        if (lower == normQuery) {
                            return@withContext number to name
                        }
                        if (bestMatch == null && (lower.contains(normQuery) || normQuery.contains(lower))) {
                            bestMatch = number to name
                        }
                    }
                }
            } catch (_: Exception) {
            }
            bestMatch ?: ("" to query)
        }
}
