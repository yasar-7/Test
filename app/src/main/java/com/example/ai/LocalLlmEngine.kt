package com.example.ai

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "LocalLlmEngine"

data class LocalModelPreset(
    val id: String,
    val name: String,
    val description: String,
    val fileName: String,
    val downloadUrl: String,
    val approxSizeMb: Int
)

sealed class LocalLlmStatus {
    data object Unloaded : LocalLlmStatus()
    data class Downloading(val presetName: String, val progressPct: Int, val downloadedMb: Int, val totalMb: Int) : LocalLlmStatus()
    data class Loading(val modelName: String) : LocalLlmStatus()
    data class Ready(val modelName: String) : LocalLlmStatus()
    data class Generating(val modelName: String) : LocalLlmStatus()
    data class Error(val message: String) : LocalLlmStatus()
}

/**
 * On-device LiteRT-LM inference engine (int4 .litertlm models such as Qwen3-0.6B or Gemma 3 1B/270M).
 * - Runs Engine & Conversation strictly on a single-thread background executor.
 * - Lazy-loads on demand and automatically unloads after 60 seconds idle to save RAM.
 */
class LocalLlmEngine(context: Context) {

    private val appContext = context.applicationContext
    private val modelsDir = File(appContext.filesDir, "models").apply { mkdirs() }

    private val executor = Executors.newSingleThreadExecutor()
    private val engineDispatcher = executor.asCoroutineDispatcher()
    private val engineScope = CoroutineScope(SupervisorJob() + engineDispatcher)
    private val mutex = Mutex()

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var loadedModelPath: String = ""
    private var idleUnloadJob: Job? = null

    private val _status = MutableStateFlow<LocalLlmStatus>(LocalLlmStatus.Unloaded)
    val status: StateFlow<LocalLlmStatus> = _status.asStateFlow()

    @Volatile
    private var isGeneratingNow = false

    private val downloadClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    private val compactSystemPrompt = """
        You are Jarvis offline assistant. Output ONLY valid JSON:
        {"actions":[{"action":"open_app|click|type|scroll|back|home|wait|call|send_sms|flashlight|volume","target":"...","text":"..."}],"reply":"short reply","done":true}
        Use open_app for opening apps, click with "#id" for screen taps, back/home/scroll for navigation.
    """.trimIndent()

    fun getPresets(): List<LocalModelPreset> = listOf(
        LocalModelPreset(
            id = "qwen3_0_6b",
            name = "Qwen3 0.6B (Int4 LiteRT-LM)",
            description = "Compact ~600MB local model for offline routing & basic screen actions",
            fileName = "Qwen3-0.6B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            approxSizeMb = 600
        ),
        LocalModelPreset(
            id = "gemma_3_1b",
            name = "Gemma 3 1B IT (Int4 LiteRT-LM)",
            description = "Higher-accuracy 1B local model (~650MB) for offline commands",
            fileName = "gemma-3-1b-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-3-1b-it-litert-lm/resolve/main/gemma-3-1b-it.litertlm",
            approxSizeMb = 650
        )
    )

    fun listInstalledModelFiles(): List<File> {
        return modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".litertlm", ignoreCase = true) && f.length() > 1_000_000L }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun resolveBestInstalledModelPath(preferredPath: String): String? {
        if (preferredPath.isNotBlank()) {
            val f = File(preferredPath)
            if (f.exists() && f.length() > 1_000_000L) return f.absolutePath
        }
        return listInstalledModelFiles().firstOrNull()?.absolutePath
    }

    suspend fun importModelFromUri(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        try {
            val outFile = File(modelsDir, "custom_local_${System.currentTimeMillis()}.litertlm")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected file."))

            if (outFile.length() < 1_000_000L) {
                outFile.delete()
                return@withContext Result.failure(IllegalStateException("Selected file is too small to be a valid .litertlm model."))
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Log.e(TAG, "Import .litertlm failed", e)
            Result.failure(IllegalStateException("Import failed: ${e.localizedMessage}"))
        }
    }

    suspend fun downloadPreset(preset: LocalModelPreset): Result<File> = withContext(Dispatchers.IO) {
        val targetFile = File(modelsDir, preset.fileName)
        val tempFile = File(modelsDir, "${preset.fileName}.part")
        try {
            _status.value = LocalLlmStatus.Downloading(preset.name, 0, 0, preset.approxSizeMb)
            val request = Request.Builder().url(preset.downloadUrl).build()
            downloadClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = "Download failed (HTTP ${resp.code}): ${resp.message}"
                    _status.value = LocalLlmStatus.Error(msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val body = resp.body ?: return@withContext Result.failure(IllegalStateException("Empty download body"))
                val totalBytes = body.contentLength()
                val totalMb = if (totalBytes > 0) (totalBytes / (1024 * 1024)).toInt() else preset.approxSizeMb

                var downloadedBytes = 0L
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloadedBytes += read
                            val pct = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
                            val dlMb = (downloadedBytes / (1024 * 1024)).toInt()
                            _status.value = LocalLlmStatus.Downloading(preset.name, pct, dlMb, totalMb)
                        }
                    }
                }
            }

            if (tempFile.length() < 10_000_000L) {
                tempFile.delete()
                val msg = "Downloaded file looks incomplete (${tempFile.length()} bytes)."
                _status.value = LocalLlmStatus.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            _status.value = LocalLlmStatus.Unloaded
            Result.success(targetFile)
        } catch (e: CancellationException) {
            tempFile.delete()
            _status.value = LocalLlmStatus.Unloaded
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            val msg = e.localizedMessage ?: "Model download failed"
            _status.value = LocalLlmStatus.Error(msg)
            Result.failure(IllegalStateException(msg))
        }
    }

    suspend fun planCommand(
        modelPath: String,
        command: String,
        screenPrompt: String,
        installedAppsHint: String
    ): Result<JarvisLlmPlan> = withContext(engineDispatcher) {
        mutex.withLock {
            val file = File(modelPath)
            if (!file.exists() || file.length() < 1_000_000L) {
                return@withContext Result.failure(
                    IllegalStateException("No local .litertlm model file found. Download or import one in API Corner.")
                )
            }

            try {
                if (engine == null || loadedModelPath != file.absolutePath) {
                    releaseLocked()
                    _status.value = LocalLlmStatus.Loading(file.name)
                    val loaded = initializeWithFallbackBackend(file.absolutePath)
                    if (!loaded) {
                        val errMsg = "Failed to initialize LiteRT-LM model ${file.name}"
                        _status.value = LocalLlmStatus.Error(errMsg)
                        return@withContext Result.failure(IllegalStateException(errMsg))
                    }
                    loadedModelPath = file.absolutePath
                }

                // Fresh conversation per planning call to avoid context bloat on 4GB RAM phones
                try {
                    conversation?.close()
                } catch (_: Exception) {
                }
                conversation = checkNotNull(engine).createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(compactSystemPrompt),
                        samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2)
                    )
                )

                _status.value = LocalLlmStatus.Generating(file.name)
                isGeneratingNow = true

                val prompt = buildString {
                    appendLine("Command: $command")
                    if (installedAppsHint.isNotBlank()) {
                        appendLine("Apps: ${installedAppsHint.take(260)}")
                    }
                    appendLine(screenPrompt.take(1100))
                }

                val sb = StringBuilder()
                val flow = checkNotNull(conversation).sendMessageAsync(prompt)
                flow.collect { chunk ->
                    sb.append(chunk.toString())
                }

                val raw = sb.toString().trim()
                val plan = parseLocalJson(raw)
                scheduleIdleUnload()
                _status.value = LocalLlmStatus.Ready(file.name)
                Result.success(plan)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Local LLM inference failed", e)
                releaseLocked()
                val msg = "Local LLM error: ${e.localizedMessage ?: e.javaClass.simpleName}"
                _status.value = LocalLlmStatus.Error(msg)
                Result.failure(IllegalStateException(msg))
            } finally {
                isGeneratingNow = false
            }
        }
    }

    private fun initializeWithFallbackBackend(modelPath: String): Boolean {
        val backends = listOf(Backend.CPU(), Backend.GPU())
        for (backend in backends) {
            var candidate: Engine? = null
            try {
                val cfg = EngineConfig(
                    modelPath = modelPath,
                    backend = backend,
                    cacheDir = appContext.cacheDir.absolutePath
                )
                candidate = Engine(cfg).also { it.initialize() }
                engine = candidate
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Backend $backend init failed: ${e.message}")
                // Never call close() if initialize() threw, per LiteRT-LM guidelines
                candidate = null
            }
        }
        return false
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = engineScope.launch {
            delay(IDLE_UNLOAD_MS)
            mutex.withLock {
                if (!isGeneratingNow) {
                    releaseLocked()
                }
            }
        }
    }

    suspend fun unloadNow() = withContext(engineDispatcher) {
        mutex.withLock {
            releaseLocked()
        }
    }

    private suspend fun releaseLocked() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        if (isGeneratingNow) {
            try {
                conversation?.cancelProcess()
            } catch (_: Exception) {
            }
            var waitCount = 0
            while (isGeneratingNow && waitCount < 20) {
                delay(50L)
                waitCount++
            }
        }
        try {
            conversation?.close()
        } catch (_: Exception) {
        } finally {
            conversation = null
        }
        try {
            engine?.close()
        } catch (_: Exception) {
        } finally {
            engine = null
            loadedModelPath = ""
            if (_status.value !is LocalLlmStatus.Downloading) {
                _status.value = LocalLlmStatus.Unloaded
            }
        }
    }

    private fun parseLocalJson(rawText: String): JarvisLlmPlan {
        val start = rawText.indexOf('{')
        val end = rawText.lastIndexOf('}')
        val jsonClean = if (start >= 0 && end > start) rawText.substring(start, end + 1) else rawText
        val root = JSONObject(jsonClean)
        val arr = root.optJSONArray("actions") ?: JSONArray()
        val actions = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val wire = obj.optString("action", "")
                if (!JarvisActionType.isKnownWire(wire)) continue
                add(
                    JarvisPlannedAction(
                        action = JarvisActionType.fromWire(wire),
                        target = obj.optString("target", ""),
                        text = obj.optString("text", "")
                    )
                )
            }
        }
        val reply = root.optString("reply", "").ifBlank { "Done boss." }
        val done = root.optBoolean("done", true)
        return JarvisLlmPlan(
            actions = actions,
            spokenReply = reply,
            done = done,
            rawJson = jsonClean,
            sourceEngine = "Local LiteRT-LM"
        )
    }

    fun shutdown() {
        engineScope.launch {
            mutex.withLock { releaseLocked() }
            executor.shutdown()
        }
    }

    companion object {
        private const val IDLE_UNLOAD_MS = 60_000L
    }
}
