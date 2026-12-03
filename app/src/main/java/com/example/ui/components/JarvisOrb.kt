package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.state.EnginePhase
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.CoralError
import com.example.ui.theme.EmeraldActive
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.SapphirePulse
import com.example.ui.theme.TextMuted
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun JarvisOrb(
    phase: EnginePhase,
    audioLevel: Float,
    serviceRunning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val targetColor = when (phase) {
        EnginePhase.STANDBY -> TextMuted
        EnginePhase.IDLE_WAKEWORD -> ArcCyan
        EnginePhase.WAKE_DETECTED,
        EnginePhase.SPEAKING_ACK,
        EnginePhase.SPEAKING_RESULT -> EmeraldActive
        EnginePhase.LISTENING,
        EnginePhase.LISTENING_CHOICE,
        EnginePhase.CONTINUOUS_LISTEN -> SapphirePulse
        EnginePhase.NORMALIZING,
        EnginePhase.PLANNING,
        EnginePhase.ASKING_CHOICE -> AmberWarning
        EnginePhase.EXECUTING -> EmeraldActive
        EnginePhase.ERROR -> CoralError
    }
    val coreColor by animateColorAsState(targetColor, animationSpec = tween(350), label = "orbColor")
    val smoothAudio by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.7f),
        label = "audioPulse"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "jarvisOrbSpin")
    val outerAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outerAngle"
    )
    val innerAngle by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "innerAngle"
    )
    val breathe by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    val centerIcon = when (phase) {
        EnginePhase.NORMALIZING,
        EnginePhase.PLANNING -> Icons.Rounded.Psychology
        EnginePhase.EXECUTING -> Icons.Rounded.TouchApp
        EnginePhase.ASKING_CHOICE,
        EnginePhase.LISTENING_CHOICE -> Icons.Rounded.QuestionAnswer
        EnginePhase.WAKE_DETECTED,
        EnginePhase.SPEAKING_ACK,
        EnginePhase.LISTENING,
        EnginePhase.SPEAKING_RESULT,
        EnginePhase.CONTINUOUS_LISTEN -> Icons.Rounded.GraphicEq
        else -> if (serviceRunning) Icons.Rounded.Mic else Icons.Rounded.MicOff
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(216.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = coreColor),
                onClick = onClick
            )
            .semantics {
                contentDescription = "Jarvis Voice Core: ${phase.label}. Tap to speak."
            }
            .testTag("jarvis_orb_trigger")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f
            val pulseScale = if (serviceRunning || phase != EnginePhase.STANDBY) {
                breathe + (smoothAudio * 0.14f)
            } else {
                1f
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreColor.copy(alpha = 0.24f),
                        coreColor.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxRadius * pulseScale
                ),
                radius = maxRadius,
                center = center
            )

            val outerR = maxRadius * 0.86f
            val arcTopLeft = Offset(center.x - outerR, center.y - outerR)
            val arcSize = Size(outerR * 2f, outerR * 2f)
            for (i in 0 until 3) {
                drawArc(
                    color = coreColor.copy(alpha = 0.45f),
                    startAngle = outerAngle + (i * 120f),
                    sweepAngle = 74f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            val innerR = maxRadius * 0.68f
            val innerTopLeft = Offset(center.x - innerR, center.y - innerR)
            val innerSize = Size(innerR * 2f, innerR * 2f)
            for (i in 0 until 4) {
                drawArc(
                    color = coreColor.copy(alpha = 0.72f),
                    startAngle = innerAngle + (i * 90f),
                    sweepAngle = 52f,
                    useCenter = false,
                    topLeft = innerTopLeft,
                    size = innerSize,
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            val tickCount = 24
            val baseTickR = maxRadius * 0.54f
            for (i in 0 until tickCount) {
                val theta = (i.toDouble() / tickCount.toDouble()) * 2.0 * PI
                val wave = 0.3f + 0.7f * sin(theta * 3.0 + outerAngle * 0.05).toFloat().let { kotlin.math.abs(it) }
                val barLen = (4.dp.toPx() + (smoothAudio * 18.dp.toPx() * wave))
                val sx = center.x + cos(theta).toFloat() * baseTickR
                val sy = center.y + sin(theta).toFloat() * baseTickR
                val ex = center.x + cos(theta).toFloat() * (baseTickR + barLen)
                val ey = center.y + sin(theta).toFloat() * (baseTickR + barLen)
                drawLine(
                    color = coreColor.copy(alpha = 0.55f),
                    start = Offset(sx, sy),
                    end = Offset(ex, ey),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = PanelElevated.copy(alpha = 0.92f),
            tonalElevation = 6.dp,
            modifier = Modifier.size(92.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = centerIcon,
                        contentDescription = null,
                        tint = coreColor,
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (phase == EnginePhase.STANDBY) "TAP" else "ACTIVE",
                        style = MaterialTheme.typography.labelSmall,
                        color = coreColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
