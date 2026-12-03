package com.example.ai

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.example.accessibility.JarvisAccessibilityService
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

private const val TAG = "SmartScreenAnalyser"

data class ScreenAnalysisResult(
    val snapshot: ScreenSnapshot,
    val layerUsed: Int,
    val layerLabel: String,
    val visionFallbackBitmap: Bitmap? = null,
    val cacheHit: Boolean = false,
    val analysisDurationMs: Long = 0L
) {
    fun recycleBitmapIfUnused() {
        try {
            if (visionFallbackBitmap != null && !visionFallbackBitmap.isRecycled) {
                visionFallbackBitmap.recycle()
            }
        } catch (_: Exception) {
        }
    }
}

/**
 * 3-Layer Cheapest-First Screen Analyser:
 * - Layer 1: Accessibility node tree filtered to interactive/labeled elements (compact JSON, 0 cost).
 * - Layer 2: Word-level ML Kit OCR on a temporary 1024px-max screenshot when tree is empty or < 3 interactive nodes;
 *            immediately frees bitmap after OCR.
 * - Layer 3: Retains 1024px-max JPEG screenshot ONLY if Layers 1 & 2 both return zero usable elements.
 * - Tree-hash deduplication + per-app element cache + fuzzy target finder & telemetry builder.
 */
object SmartScreenAnalyser {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    @Volatile
    private var lastTreeHash: String = ""
    @Volatile
    private var lastCacheTimeMs: Long = 0L
    @Volatile
    private var lastCachedResult: ScreenAnalysisResult? = null

    private val perAppElementCache = ConcurrentHashMap<String, List<CompactUiNode>>()

    fun invalidateTreeDeduplication() {
        lastTreeHash = ""
        lastCachedResult = null
    }

    suspend fun analyseScreen(
        accessibility: JarvisAccessibilityService?,
        forceFresh: Boolean = false
    ): ScreenAnalysisResult {
        val started = System.currentTimeMillis()
        if (accessibility == null) {
            return ScreenAnalysisResult(
                snapshot = ScreenSnapshot(packageName = "accessibility_disabled", elements = emptyList()),
                layerUsed = 0,
                layerLabel = "Accessibility Disabled",
                analysisDurationMs = System.currentTimeMillis() - started
            )
        }

        // Layer 1: Compact Accessibility Node Tree
        val a11ySnapshot = accessibility.captureCompactScreen()
        if (a11ySnapshot.blockedByAppAccess) {
            return ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 1,
                layerLabel = "Blocked by App Access Manager",
                analysisDurationMs = System.currentTimeMillis() - started
            )
        }

        val interactiveCount = a11ySnapshot.elements.count { it.clickable || it.editable || it.scrollable }
        val now = System.currentTimeMillis()

        // Tree hash deduplication (skip duplicate OCR/analysis on unchanged screen)
        val cached = lastCachedResult
        if (!forceFresh &&
            a11ySnapshot.treeHash.isNotEmpty() &&
            a11ySnapshot.treeHash == lastTreeHash &&
            cached != null &&
            (now - lastCacheTimeMs) < 1500L
        ) {
            return cached.copy(
                cacheHit = true,
                analysisDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            )
        }

        if (interactiveCount >= 3) {
            if (perAppElementCache.size > 15) perAppElementCache.clear()
            perAppElementCache[a11ySnapshot.packageName] = a11ySnapshot.elements
            val res = ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 1,
                layerLabel = "Layer 1 (A11y Tree)",
                analysisDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            )
            lastTreeHash = a11ySnapshot.treeHash
            lastCacheTimeMs = now
            lastCachedResult = res
            return res
        }

        // Layer 2: Accessibility tree empty or < 3 interactive nodes -> Screenshot (max 1024px) + Word-level ML Kit OCR
        val screenshot = accessibility.captureFallbackScreenshotWithMetrics(a11ySnapshot.packageName)
            ?: return ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 1,
                layerLabel = "Layer 1 (A11y Small)",
                analysisDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            )

        val ocrNodes = runWordLevelMlKitOcr(
            bitmap = screenshot.bitmap,
            scaleBackX = screenshot.scaleBackX,
            scaleBackY = screenshot.scaleBackY,
            startingId = (a11ySnapshot.elements.maxOfOrNull { it.id } ?: 0) + 1
        )

        if (ocrNodes.isNotEmpty()) {
            // Free bitmap immediately right after OCR!
            screenshot.bitmap.recycle()
            val merged = (a11ySnapshot.elements + ocrNodes).take(75)
            val enrichedSnapshot = a11ySnapshot.copy(
                elements = merged,
                ocrFallbackUsed = true
            )
            accessibility.publishSnapshot(enrichedSnapshot)
            if (perAppElementCache.size > 15) perAppElementCache.clear()
            perAppElementCache[enrichedSnapshot.packageName] = merged

            val res = ScreenAnalysisResult(
                snapshot = enrichedSnapshot,
                layerUsed = 2,
                layerLabel = "Layer 2 (ML Kit Word OCR: ${ocrNodes.size} boxes)",
                analysisDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            )
            lastTreeHash = enrichedSnapshot.treeHash
            lastCacheTimeMs = System.currentTimeMillis()
            lastCachedResult = res
            return res
        }

        // Layer 3: Both Layer 1 & Layer 2 returned 0 elements -> keep downscaled 1024px bitmap for vision LLM
        if (a11ySnapshot.elements.isEmpty()) {
            return ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 3,
                layerLabel = "Layer 3 (Vision Screenshot 1024px)",
                visionFallbackBitmap = screenshot.bitmap,
                analysisDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            )
        }

        screenshot.bitmap.recycle()
        return ScreenAnalysisResult(
            snapshot = a11ySnapshot,
            layerUsed = 1,
            layerLabel = "Layer 1 (A11y Fallback)",
            analysisDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
        )
    }

    /**
     * Fuzzy target finder scoring text, contentDescription, viewId, phonetic match, Levenshtein distance & clickability.
     * Returns {action, x, y, confidence, matchedNode, candidates[1..5]}.
     */
    fun findTarget(query: String, snapshot: ScreenSnapshot): TargetMatchResult? {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty() || snapshot.elements.isEmpty()) return null

        val numericId = cleanQuery.removePrefix("#").toIntOrNull()
        if (numericId != null) {
            val byId = snapshot.elements.firstOrNull { it.id == numericId }
            if (byId != null) {
                val cand = ScreenCandidate(
                    rank = 1,
                    label = byId.label,
                    x = byId.bounds.centerX(),
                    y = byId.bounds.centerY(),
                    bounds = byId.bounds,
                    confidence = 1.0f,
                    source = byId.source,
                    viewId = byId.viewId,
                    nodeId = byId.id
                )
                return TargetMatchResult(
                    action = if (byId.editable) "type" else "tap",
                    x = cand.x,
                    y = cand.y,
                    confidence = 1.0f,
                    matchedNode = byId,
                    candidates = listOf(cand),
                    layerUsed = if (snapshot.ocrFallbackUsed) "a11y+ocr" else "a11y_tree"
                )
            }
        }

        val normQuery = cleanQuery.lowercase(Locale.US)
        val phonQuery = TanglishNormalizer.phoneticKey(normQuery)

        val scored = snapshot.elements.mapNotNull { node ->
            val labelLower = node.label.lowercase(Locale.US)
            val viewLower = node.viewId?.lowercase(Locale.US).orEmpty()

            var score = when {
                labelLower == normQuery -> 0.98f
                viewLower == normQuery -> 0.94f
                labelLower.startsWith(normQuery) -> 0.88f
                labelLower.contains(normQuery) -> 0.82f
                viewLower.contains(normQuery) -> 0.78f
                normQuery.contains(labelLower) && labelLower.length >= 3 -> 0.72f
                else -> {
                    val phonLabel = TanglishNormalizer.phoneticKey(labelLower)
                    if (phonQuery.length >= 3 && (phonLabel == phonQuery || phonLabel.contains(phonQuery))) {
                        0.70f
                    } else {
                        val dist = TanglishNormalizer.levenshtein(normQuery, labelLower.take(normQuery.length + 3))
                        when {
                            dist <= 1 && normQuery.length >= 4 -> 0.68f
                            dist == 2 && normQuery.length >= 6 -> 0.52f
                            else -> 0f
                        }
                    }
                }
            }

            if (score <= 0f) return@mapNotNull null

            if (node.clickable) score += 0.04f
            if (node.source == "a11y") score += 0.02f
            val finalConf = score.coerceIn(0f, 1.0f)
            Pair(node, finalConf)
        }.sortedByDescending { it.second }

        if (scored.isEmpty()) return null

        val top5 = scored.take(5).mapIndexed { idx, (node, conf) ->
            ScreenCandidate(
                rank = idx + 1,
                label = node.label,
                x = node.bounds.centerX(),
                y = node.bounds.centerY(),
                bounds = node.bounds,
                confidence = conf,
                source = node.source,
                viewId = node.viewId,
                nodeId = node.id
            )
        }
        val best = scored.first()
        val bestCand = top5.first()
        return TargetMatchResult(
            action = if (best.first.editable) "type" else "tap",
            x = bestCand.x,
            y = bestCand.y,
            confidence = bestCand.confidence,
            matchedNode = best.first,
            candidates = top5,
            layerUsed = if (snapshot.ocrFallbackUsed) "ocr" else "a11y_tree"
        )
    }

    /**
     * Selects Nth visible content item ("1"/"first" .. "5"/"last"), filtering out tiny nav icons.
     */
    fun selectOrdinalCandidate(ordinalStr: String, snapshot: ScreenSnapshot): ScreenCandidate? {
        val topBarThresholdY = (snapshot.screenHeight * 0.14f).toInt()
        val bottomBarThresholdY = (snapshot.screenHeight * 0.90f).toInt()
        val items = snapshot.elements.filter { node ->
            node.clickable &&
                node.bounds.top in topBarThresholdY..bottomBarThresholdY &&
                node.bounds.width() > 60 &&
                node.bounds.height() > 40 &&
                node.label.isNotBlank()
        }.distinctBy { it.bounds.top / 35 }

        if (items.isEmpty()) return null
        val lower = ordinalStr.trim().lowercase(Locale.US)
        val index = when {
            lower.contains("last") || lower.contains("kadaisi") -> items.lastIndex
            lower.contains("first") || lower.contains("1") || lower.contains("mudhal") -> 0
            lower.contains("second") || lower.contains("2") || lower.contains("rendu") -> 1
            lower.contains("third") || lower.contains("3") || lower.contains("moonu") -> 2
            lower.contains("fourth") || lower.contains("4") || lower.contains("naalu") -> 3
            lower.contains("fifth") || lower.contains("5") || lower.contains("anju") -> 4
            else -> 0
        }.coerceIn(0, items.lastIndex)

        val chosen = items[index]
        return ScreenCandidate(
            rank = index + 1,
            label = chosen.label,
            x = chosen.bounds.centerX(),
            y = chosen.bounds.centerY(),
            bounds = chosen.bounds,
            confidence = 0.85f,
            source = chosen.source,
            viewId = chosen.viewId,
            nodeId = chosen.id
        )
    }

    fun buildLiveTelemetry(
        analysis: ScreenAnalysisResult,
        queryTarget: String = "",
        match: TargetMatchResult? = null,
        keyUsedLabel: String = "On-device",
        modelUsed: String = "Screen Matcher"
    ): LiveAnalysisTelemetry {
        val snap = analysis.snapshot
        val rankedIds = match?.candidates?.associateBy { it.nodeId } ?: emptyMap()
        val chosenNodeId = match?.matchedNode?.id
        val boxes = snap.elements.take(50).map { node ->
            val rankEntry = rankedIds[node.id]
            AnalyserBoxPreview(
                rank = rankEntry?.rank,
                label = node.label,
                left = node.bounds.left,
                top = node.bounds.top,
                right = node.bounds.right,
                bottom = node.bounds.bottom,
                source = node.source,
                isChosen = node.id == chosenNodeId,
                clickable = node.clickable,
                editable = node.editable
            )
        }
        return LiveAnalysisTelemetry(
            timestampMs = System.currentTimeMillis(),
            packageName = snap.packageName,
            queryTarget = queryTarget,
            layerUsed = analysis.layerLabel,
            chosenTargetLabel = match?.matchedNode?.label ?: "",
            chosenX = match?.x ?: 0,
            chosenY = match?.y ?: 0,
            confidence = match?.confidence ?: 0f,
            screenWidth = snap.screenWidth,
            screenHeight = snap.screenHeight,
            treeHash = snap.treeHash,
            cacheHit = analysis.cacheHit,
            keyUsedLabel = keyUsedLabel,
            modelUsed = modelUsed,
            analysisDurationMs = analysis.analysisDurationMs,
            analysisJson = snap.toCompactPrompt(),
            boxes = boxes
        )
    }

    private suspend fun runWordLevelMlKitOcr(
        bitmap: Bitmap,
        scaleBackX: Float,
        scaleBackY: Float,
        startingId: Int
    ): List<CompactUiNode> = suspendCancellableCoroutine { cont ->
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    var nextId = startingId
                    val nodes = mutableListOf<CompactUiNode>()
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val words = line.elements
                            if (words.isNotEmpty()) {
                                // Emit line entry if multi-word clickable phrase, plus word-level bounding boxes
                                val lineBox = line.boundingBox
                                val lineText = line.text.trim()
                                if (lineText.isNotEmpty() && lineBox != null && lineBox.width() > 6 && words.size > 1) {
                                    nodes.add(
                                        CompactUiNode(
                                            id = nextId++,
                                            classShort = "OCR_LINE",
                                            label = lineText.take(64),
                                            bounds = Rect(
                                                (lineBox.left * scaleBackX).toInt(),
                                                (lineBox.top * scaleBackY).toInt(),
                                                (lineBox.right * scaleBackX).toInt(),
                                                (lineBox.bottom * scaleBackY).toInt()
                                            ),
                                            clickable = true,
                                            editable = false,
                                            scrollable = false,
                                            source = "ocr"
                                        )
                                    )
                                }
                                for (word in words) {
                                    val wt = word.text.trim()
                                    val wBox = word.boundingBox
                                    if (wt.isNotEmpty() && wBox != null && wBox.width() > 4 && wBox.height() > 4) {
                                        nodes.add(
                                            CompactUiNode(
                                                id = nextId++,
                                                classShort = "OCR_WORD",
                                                label = wt.take(40),
                                                bounds = Rect(
                                                    (wBox.left * scaleBackX).toInt(),
                                                    (wBox.top * scaleBackY).toInt(),
                                                    (wBox.right * scaleBackX).toInt(),
                                                    (wBox.bottom * scaleBackY).toInt()
                                                ),
                                                clickable = true,
                                                editable = false,
                                                scrollable = false,
                                                source = "ocr"
                                            )
                                        )
                                    }
                                    if (nodes.size >= 55) break
                                }
                            } else {
                                val lineText = line.text.trim()
                                val box = line.boundingBox
                                if (lineText.isNotEmpty() && box != null && box.width() > 4 && box.height() > 4) {
                                    nodes.add(
                                        CompactUiNode(
                                            id = nextId++,
                                            classShort = "OCR",
                                            label = lineText.take(64),
                                            bounds = Rect(
                                                (box.left * scaleBackX).toInt(),
                                                (box.top * scaleBackY).toInt(),
                                                (box.right * scaleBackX).toInt(),
                                                (box.bottom * scaleBackY).toInt()
                                            ),
                                            clickable = true,
                                            editable = false,
                                            scrollable = false,
                                            source = "ocr"
                                        )
                                    )
                                }
                            }
                            if (nodes.size >= 55) break
                        }
                        if (nodes.size >= 55) break
                    }
                    if (cont.isActive) cont.resume(nodes)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "ML Kit OCR failed: ${e.localizedMessage}")
                    if (cont.isActive) cont.resume(emptyList())
                }
        } catch (e: Exception) {
            Log.e(TAG, "ML Kit OCR threw", e)
            if (cont.isActive) cont.resume(emptyList())
        }
    }
}
