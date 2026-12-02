package com.example.ai

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.example.accessibility.JarvisAccessibilityService
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private const val TAG = "SmartScreenAnalyser"

data class ScreenAnalysisResult(
    val snapshot: ScreenSnapshot,
    val layerUsed: Int,
    val layerLabel: String,
    val visionFallbackBitmap: Bitmap? = null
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
 * - Layer 1: Accessibility node tree filtered to useful interactive/text elements (compact JSON, 0 cost).
 * - Layer 2: On-device ML Kit OCR on a temporary screenshot when tree is empty or < 3 elements, returning
 *            exact display-space bounding boxes so Jarvis can tap game/canvas buttons without vision APIs.
 * - Layer 3: Keeps a single downscaled screenshot ONLY if Layers 1 & 2 both produce zero usable elements,
 *            and ONLY sends it if the selected LLM supports vision.
 */
object SmartScreenAnalyser {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun analyseScreen(
        accessibility: JarvisAccessibilityService?
    ): ScreenAnalysisResult {
        if (accessibility == null) {
            return ScreenAnalysisResult(
                snapshot = ScreenSnapshot(packageName = "accessibility_disabled", elements = emptyList()),
                layerUsed = 0,
                layerLabel = "Accessibility Disabled"
            )
        }

        // Layer 1: Compact Accessibility Node Tree
        val a11ySnapshot = accessibility.captureCompactScreen()
        if (a11ySnapshot.blockedByAppAccess) {
            return ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 1,
                layerLabel = "Blocked by App Access Manager"
            )
        }

        if (a11ySnapshot.elements.size >= 3) {
            return ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 1,
                layerLabel = "Layer 1 (A11y Tree)"
            )
        }

        // Layer 2: Accessibility tree was empty or too small (<3 nodes) -> Screenshot + On-device ML Kit OCR
        val screenshot = accessibility.captureFallbackScreenshotWithMetrics(a11ySnapshot.packageName)
            ?: return ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 1,
                layerLabel = "Layer 1 (A11y Small)"
            )

        val ocrNodes = runMlKitOcr(
            bitmap = screenshot.bitmap,
            scaleBackX = screenshot.scaleBackX,
            scaleBackY = screenshot.scaleBackY,
            startingId = (a11ySnapshot.elements.maxOfOrNull { it.id } ?: 0) + 1
        )

        if (ocrNodes.isNotEmpty()) {
            // Layer 2 succeeded! Merge elements and recycle bitmap immediately to keep RAM low.
            screenshot.bitmap.recycle()
            val merged = (a11ySnapshot.elements + ocrNodes).take(65)
            val enrichedSnapshot = a11ySnapshot.copy(
                elements = merged,
                ocrFallbackUsed = true
            )
            accessibility.publishSnapshot(enrichedSnapshot)
            return ScreenAnalysisResult(
                snapshot = enrichedSnapshot,
                layerUsed = 2,
                layerLabel = "Layer 2 (ML Kit OCR: ${ocrNodes.size} boxes)"
            )
        }

        // Layer 3: Both Layer 1 (if empty) & Layer 2 returned no text elements -> retain downscaled bitmap
        // ONLY if tree is truly empty, for vision-capable models.
        if (a11ySnapshot.elements.isEmpty()) {
            return ScreenAnalysisResult(
                snapshot = a11ySnapshot,
                layerUsed = 3,
                layerLabel = "Layer 3 (Vision Screenshot)",
                visionFallbackBitmap = screenshot.bitmap
            )
        }

        screenshot.bitmap.recycle()
        return ScreenAnalysisResult(
            snapshot = a11ySnapshot,
            layerUsed = 1,
            layerLabel = "Layer 1 (A11y Fallback)"
        )
    }

    private suspend fun runMlKitOcr(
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
                            val lineText = line.text.trim()
                            val box = line.boundingBox
                            if (lineText.isNotEmpty() && box != null && box.width() > 4 && box.height() > 4) {
                                val scaledRect = Rect(
                                    (box.left * scaleBackX).toInt(),
                                    (box.top * scaleBackY).toInt(),
                                    (box.right * scaleBackX).toInt(),
                                    (box.bottom * scaleBackY).toInt()
                                )
                                nodes.add(
                                    CompactUiNode(
                                        id = nextId++,
                                        classShort = "OCR",
                                        label = lineText.take(64),
                                        bounds = scaledRect,
                                        clickable = true,
                                        editable = false,
                                        scrollable = false,
                                        source = "ocr"
                                    )
                                )
                            }
                            if (nodes.size >= 45) break
                        }
                        if (nodes.size >= 45) break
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
