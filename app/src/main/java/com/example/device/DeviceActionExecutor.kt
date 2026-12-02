package com.example.device

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.example.ai.ActionExecutionResult
import com.example.ai.JarvisActionType
import com.example.ai.JarvisPlannedAction
import com.example.data.repo.AppPackageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

class DeviceActionExecutor(
    private val context: Context,
    private val appRepo: AppPackageRepository
) {
    @Volatile
    private var torchEnabled = false

    fun canHandleDirectly(type: JarvisActionType): Boolean = when (type) {
        JarvisActionType.OPEN_APP,
        JarvisActionType.CALL,
        JarvisActionType.SEND_SMS,
        JarvisActionType.SEARCH_WEB,
        JarvisActionType.FLASHLIGHT,
        JarvisActionType.VOLUME,
        JarvisActionType.MEDIA,
        JarvisActionType.SET_ALARM,
        JarvisActionType.SET_TIMER,
        JarvisActionType.OPEN_SETTINGS -> true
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
            JarvisActionType.SEARCH_WEB -> searchWebOrYouTube(action)
            JarvisActionType.FLASHLIGHT -> toggleFlashlight(action)
            JarvisActionType.VOLUME -> adjustVolume(action)
            JarvisActionType.MEDIA -> controlMedia(action)
            JarvisActionType.SET_ALARM -> setAlarm(action)
            JarvisActionType.SET_TIMER -> setTimer(action)
            JarvisActionType.OPEN_SETTINGS -> openSystemSettings(action)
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
                "Could not find a phone number for \"$rawTarget\""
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
        return try {
            when {
                mode.contains("up") || mode.contains("increase") || mode.contains("louder") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Increased media volume")
                }
                mode.contains("down") || mode.contains("decrease") || mode.contains("quieter") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Lowered media volume")
                }
                mode.contains("unmute") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Unmuted volume")
                }
                mode.contains("mute") || mode.contains("silent") -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Muted volume")
                }
                else -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
                    ActionExecutionResult(action, true, "Showed volume slider")
                }
            }
        } catch (e: Exception) {
            ActionExecutionResult(action, false, "Volume error: ${e.localizedMessage}")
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
