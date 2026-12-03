package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.LiveAnalysisTelemetry
import com.example.ai.PendingDisambiguationState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.EmeraldActive
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.PanelSurface
import com.example.ui.theme.SapphirePulse
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidObsidian
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AnalyserScreen(
    telemetry: LiveAnalysisTelemetry?,
    pendingDisambiguation: PendingDisambiguationState?,
    isRunningTest: Boolean,
    accessibilityConnected: Boolean,
    onRunTestOnCurrentScreen: (queryTarget: String) -> Unit,
    onSelectDisambiguationOption: (Int) -> Unit,
    onCancelDisambiguation: () -> Unit,
    onExportJson: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var queryTarget by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Smart Screen Analyser",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Cheapest-first 3-layer visual perception: Layer 1 A11y Tree → Layer 2 Word OCR → Layer 3 Vision 1024px.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )

            // Test Target & Trigger Card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = PanelSurface),
                border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = queryTarget,
                        onValueChange = { queryTarget = it },
                        label = { Text("Optional target text/ID to highlight (e.g. Search, #4)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ArcCyan,
                            unfocusedBorderColor = GlassBorder,
                            focusedContainerColor = PanelElevated,
                            unfocusedContainerColor = PanelElevated
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("analyser_target_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onRunTestOnCurrentScreen(queryTarget) },
                            enabled = !isRunningTest,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ArcCyan,
                                contentColor = VoidObsidian
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("test_current_screen_button")
                        ) {
                            if (isRunningTest) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = VoidObsidian,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Analysing...")
                            } else {
                                Icon(Icons.Rounded.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Test on current screen")
                            }
                        }
                    }

                    if (!accessibilityConnected) {
                        Text(
                            text = "Note: Accessibility Service is currently OFF — turn it ON to inspect other apps live.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AmberWarning
                        )
                    }
                }
            }

            // Active Voice/UI Disambiguation Card if waiting
            if (pendingDisambiguation != null) {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelSurface),
                    border = BorderStroke(1.dp, AmberWarning),
                    modifier = Modifier.fillMaxWidth().testTag("analyser_disambiguation_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "CHOOSE OPTION (${pendingDisambiguation.kind.name})",
                            style = MaterialTheme.typography.labelMedium,
                            color = AmberWarning
                        )
                        Text(
                            text = pendingDisambiguation.prompt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pendingDisambiguation.options.forEachIndexed { idx, opt ->
                                FilterChip(
                                    selected = false,
                                    onClick = { onSelectDisambiguationOption(idx) },
                                    label = { Text("${opt.index}. ${opt.label}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = PanelElevated,
                                        labelColor = ArcCyan
                                    )
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onCancelDisambiguation,
                            modifier = Modifier.height(40.dp)
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }

            if (telemetry != null) {
                // Telemetry Metrics Summary Card
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelSurface),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = telemetry.layerUsed.uppercase(Locale.US),
                                style = MaterialTheme.typography.labelMedium,
                                color = ArcCyan
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (telemetry.cacheHit) EmeraldActive.copy(alpha = 0.16f) else PanelElevated
                            ) {
                                Text(
                                    text = if (telemetry.cacheHit) "CACHE HIT • ${telemetry.analysisDurationMs}ms" else "${telemetry.analysisDurationMs}ms",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (telemetry.cacheHit) EmeraldActive else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Text(
                            text = "App: ${telemetry.packageName} • Boxes: ${telemetry.boxes.size} • Hash: ${telemetry.treeHash.ifBlank { "none" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Text(
                            text = "Key: ${telemetry.keyUsedLabel} • Model: ${telemetry.modelUsed}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ArcCyan
                        )

                        if (telemetry.chosenTargetLabel.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = EmeraldActive.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, EmeraldActive.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Chosen: \"${telemetry.chosenTargetLabel}\" @ (${telemetry.chosenX}, ${telemetry.chosenY}) • Confidence ${(telemetry.confidence * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = EmeraldActive,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }

                // Canvas Bounding-Box Preview
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelSurface),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(18.dp))
                                Text("SCREEN BOUNDING BOXES (TOP 1..5 RANKED)", style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                            }
                        }

                        val ratio = (telemetry.screenWidth.coerceAtLeast(360).toFloat() /
                            telemetry.screenHeight.coerceAtLeast(640).toFloat()).coerceIn(0.42f, 0.75f)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.78f)
                                .aspectRatio(ratio)
                                .align(Alignment.CenterHorizontally)
                                .background(VoidObsidian, RoundedCornerShape(14.dp))
                                .padding(4.dp)
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize().testTag("analyser_canvas_preview")) {
                                val sw = telemetry.screenWidth.coerceAtLeast(1).toFloat()
                                val sh = telemetry.screenHeight.coerceAtLeast(1).toFloat()
                                val sx = size.width / sw
                                val sy = size.height / sh

                                telemetry.boxes.forEach { box ->
                                    val l = box.left * sx
                                    val t = box.top * sy
                                    val w = ((box.right - box.left) * sx).coerceAtLeast(4f)
                                    val h = ((box.bottom - box.top) * sy).coerceAtLeast(4f)
                                    val strokeColor = when {
                                        box.isChosen -> EmeraldActive
                                        box.rank != null -> AmberWarning
                                        box.source == "ocr" -> SapphirePulse
                                        box.clickable -> ArcCyan.copy(alpha = 0.65f)
                                        else -> TextMuted.copy(alpha = 0.45f)
                                    }
                                    drawRect(
                                        color = strokeColor,
                                        topLeft = Offset(l, t),
                                        size = Size(w, h),
                                        style = Stroke(width = if (box.isChosen) 3.dp.toPx() else 1.2.dp.toPx())
                                    )
                                }

                                if (telemetry.chosenX > 0 && telemetry.chosenY > 0) {
                                    val cx = telemetry.chosenX * sx
                                    val cy = telemetry.chosenY * sy
                                    drawCircle(
                                        color = EmeraldActive,
                                        radius = 8.dp.toPx(),
                                        center = Offset(cx, cy),
                                        style = Stroke(width = 2.5.dp.toPx())
                                    )
                                    drawCircle(
                                        color = EmeraldActive,
                                        radius = 3.dp.toPx(),
                                        center = Offset(cx, cy)
                                    )
                                }
                            }
                        }

                        // Legend & Ranked Top Candidates
                        val ranked = telemetry.boxes.filter { it.rank != null }.sortedBy { it.rank }
                        if (ranked.isNotEmpty()) {
                            Text("Top Ranked Candidates:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            ranked.forEach { b ->
                                Text(
                                    text = "${b.rank}. [${b.source}] \"${b.label.take(48)}\" (${b.left},${b.top},${b.right},${b.bottom})${if (b.isChosen) " ★ CHOSEN" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (b.isChosen) EmeraldActive else AmberWarning
                                )
                            }
                        }
                    }
                }

                // Raw Analysis JSON + Copy / Export
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelSurface),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("ANALYSIS JSON PAYLOAD", style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                            Row {
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(telemetry.analysisJson)) },
                                    modifier = Modifier.size(40.dp).testTag("copy_analyser_json_button")
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy JSON", tint = ArcCyan, modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = { onExportJson(telemetry.analysisJson) },
                                    modifier = Modifier.size(40.dp).testTag("export_analyser_json_button")
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Export JSON", tint = ArcCyan, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        Text(
                            text = telemetry.analysisJson.take(2200),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = PanelSurface,
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tap \"Test on current screen\" or run a voice/text screen command to inspect detected A11y + OCR bounding boxes, confidence, and latency.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
