package com.patten.duolauncher

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

/**
 * Subtle slow-drifting aurora sheen backdrop for the compact Date & Time card.
 */
@Composable
fun ClockAuroraBackdrop(modifier: Modifier = Modifier) {
    var elapsedMillis by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var lastNanos = 0L
        var totalSec = 0.0
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000.0).coerceIn(0.0, 0.05)
                    totalSec += dt
                    elapsedMillis = (totalSec * 1000.0).toLong()
                }
                lastNanos = frameNanos
            }
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val t = elapsedMillis / 1000f

        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color(0xFF1A263D), Color(0xFF141D2F), Color(0xFF18243A))
            )
        )

        val orbX = w * (0.24f + sin(t * 0.28f) * 0.14f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x287DD3FC), Color.Transparent),
                center = Offset(orbX, h * 0.35f),
                radius = w * 0.42f
            ),
            center = Offset(orbX, h * 0.35f),
            radius = w * 0.42f
        )

        val orb2X = w * (0.80f - sin(t * 0.22f + 1.4f) * 0.12f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x20B39DDB), Color.Transparent),
                center = Offset(orb2X, h * 0.65f),
                radius = w * 0.38f
            ),
            center = Offset(orb2X, h * 0.65f),
            radius = w * 0.38f
        )
    }
}

/**
 * Glassmorphic status tile with animated liquid fill reflecting the live percentage (0f..1f).
 * Supports rising bubbles (e.g., when battery is charging).
 */
@Composable
fun LiquidMetricTile(
    label: String,
    value: String,
    sub: String,
    fillFraction: Float,
    liquidColor: Color,
    showBubbles: Boolean = false,
    phaseOffset: Float = 0f,
    modifier: Modifier = Modifier
) {
    val clampedTarget = fillFraction.coerceIn(0f, 1f)
    val animatedFill by animateFloatAsState(
        targetValue = clampedTarget,
        animationSpec = tween(durationMillis = 650),
        label = "liquidFill"
    )
    val animatedColor by animateColorAsState(
        targetValue = liquidColor,
        animationSpec = tween(durationMillis = 500),
        label = "liquidColor"
    )

    var elapsedMillis by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var lastNanos = 0L
        var totalSec = 0.0
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000.0).coerceIn(0.0, 0.05)
                    totalSec += dt
                    elapsedMillis = (totalSec * 1000.0).toLong()
                }
                lastNanos = frameNanos
            }
        }
    }

    val backWavePath = remember { Path() }
    val frontWavePath = remember { Path() }
    val crestPath = remember { Path() }
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(Color(0xFF111828))
            .border(1.dp, animatedColor.copy(alpha = 0.36f), shape)
    ) {
        // Liquid Canvas Layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val t = elapsedMillis / 1000f
            val fill = animatedFill

            if (fill > 0.01f) {
                val baseSurfaceY = h * (1f - fill)
                val edgeDamp = (sin(fill * PI.toFloat())).coerceIn(0.18f, 1f)
                val amp = (3.4f * density) * edgeDamp
                val steps = 28

                // Back translucent liquid wave
                backWavePath.reset()
                backWavePath.moveTo(0f, h)
                for (i in 0..steps) {
                    val xn = i.toFloat() / steps
                    val y = (baseSurfaceY + sin(xn * PI.toFloat() * 2f - t * 1.45f + phaseOffset + 1.9f) * amp * 0.9f)
                        .coerceIn(0f, h)
                    backWavePath.lineTo(xn * w, y)
                }
                backWavePath.lineTo(w, h)
                backWavePath.close()

                drawPath(
                    path = backWavePath,
                    color = animatedColor.copy(alpha = 0.24f)
                )

                // Front primary luminous liquid wave
                frontWavePath.reset()
                crestPath.reset()
                frontWavePath.moveTo(0f, h)
                for (i in 0..steps) {
                    val xn = i.toFloat() / steps
                    val y = (baseSurfaceY + sin(xn * PI.toFloat() * 2f + t * 1.85f + phaseOffset) * amp)
                        .coerceIn(0f, h)
                    val x = xn * w
                    frontWavePath.lineTo(x, y)
                    if (i == 0) crestPath.moveTo(x, y) else crestPath.lineTo(x, y)
                }
                frontWavePath.lineTo(w, h)
                frontWavePath.close()

                drawPath(
                    path = frontWavePath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            animatedColor.copy(alpha = 0.54f),
                            animatedColor.copy(alpha = 0.34f),
                            animatedColor.copy(alpha = 0.22f)
                        ),
                        startY = baseSurfaceY,
                        endY = h
                    )
                )

                // Luminous liquid meniscus highlight
                drawPath(
                    path = crestPath,
                    color = Color.White.copy(alpha = 0.45f),
                    style = Stroke(width = 1.2f * density, cap = StrokeCap.Round)
                )

                // Gentle rising bubbles when charging
                if (showBubbles && fill > 0.14f) {
                    val liquidHeight = h - baseSurfaceY
                    for (b in 0 until 5) {
                        val prog = (t * (0.36f + b * 0.08f) + b * 0.23f) % 1f
                        val by = h - prog * liquidHeight
                        val bx = w * (0.18f + b * 0.16f) + sin(t * 2.4f + b * 1.7f) * 3f * density
                        val br = (1.6f + (b % 3) * 0.7f) * density
                        val alpha = (1f - prog) * 0.55f
                        if (by > baseSurfaceY + 2f * density) {
                            drawCircle(
                                color = Color.White.copy(alpha = alpha),
                                radius = br,
                                center = Offset(bx, by)
                            )
                        }
                    }
                }
            }
        }

        // Subtle dark readability wash so white typography stays crisp over any liquid level
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x380A0F1A),
                            Color(0x280A0F1A),
                            Color(0x520A0F1A)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(animatedColor)
                )
                Text(
                    text = label,
                    color = Color.White.copy(alpha = 0.90f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = value,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = sub,
                color = Color.White.copy(alpha = 0.76f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
