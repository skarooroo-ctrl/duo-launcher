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
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private enum class WeatherVisualMood {
    SUNNY,
    PARTLY_CLOUDY,
    CLOUDY_FOG,
    RAIN,
    SNOW,
    STORM,
    DEFAULT
}

private fun classifyWeatherMood(code: Int?): WeatherVisualMood = when (code) {
    null -> WeatherVisualMood.DEFAULT
    0 -> WeatherVisualMood.SUNNY
    1, 2 -> WeatherVisualMood.PARTLY_CLOUDY
    3, 45, 48 -> WeatherVisualMood.CLOUDY_FOG
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherVisualMood.RAIN
    71, 73, 75, 77, 85, 86 -> WeatherVisualMood.SNOW
    95, 96, 99 -> WeatherVisualMood.STORM
    else -> WeatherVisualMood.PARTLY_CLOUDY
}

private data class MiniWeatherParticle(
    val xSeed: Float,
    val ySeed: Float,
    val speed: Float,
    val size: Float,
    val phase: Float
)

/**
 * Dynamic ambient weather background for the bottom companion's Date/Time/Weather hero card.
 * Smoothly adapts palette and subtle motion to sunny, cloudy, foggy, rainy, snowy, or stormy weather.
 */
@Composable
fun WeatherDynamicBackdrop(
    weatherCode: Int?,
    modifier: Modifier = Modifier
) {
    val mood = classifyWeatherMood(weatherCode)

    val (targetTop, targetBottom, targetAccent) = when (mood) {
        WeatherVisualMood.SUNNY -> Triple(Color(0xFF3A2C1D), Color(0xFF1D2030), Color(0xFFFFC46B))
        WeatherVisualMood.PARTLY_CLOUDY -> Triple(Color(0xFF1E3352), Color(0xFF131E31), Color(0xFF8BC8FF))
        WeatherVisualMood.CLOUDY_FOG -> Triple(Color(0xFF232D3B), Color(0xFF141A25), Color(0xFFAABBD1))
        WeatherVisualMood.RAIN -> Triple(Color(0xFF122742), Color(0xFF0C1728), Color(0xFF60B2FF))
        WeatherVisualMood.SNOW -> Triple(Color(0xFF1C3352), Color(0xFF121E33), Color(0xFFD6EAFF))
        WeatherVisualMood.STORM -> Triple(Color(0xFF241B40), Color(0xFF101324), Color(0xFFB794FF))
        WeatherVisualMood.DEFAULT -> Triple(Color(0xFF1A253B), Color(0xFF131B2C), Color(0xFF7DD3FC))
    }

    val topColor by animateColorAsState(targetTop, animationSpec = tween(750), label = "weatherTop")
    val bottomColor by animateColorAsState(targetBottom, animationSpec = tween(750), label = "weatherBottom")
    val accentColor by animateColorAsState(targetAccent, animationSpec = tween(750), label = "weatherAccent")

    val particles = remember {
        val rng = Random(424242)
        List(20) {
            MiniWeatherParticle(
                xSeed = rng.nextFloat(),
                ySeed = rng.nextFloat(),
                speed = 0.22f + rng.nextFloat() * 0.42f,
                size = 0.65f + rng.nextFloat() * 0.85f,
                phase = rng.nextFloat() * (PI.toFloat() * 2f)
            )
        }
    }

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

        // Base vertical weather gradient
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(topColor, bottomColor)
            )
        )

        when (mood) {
            WeatherVisualMood.SUNNY -> {
                val pulse = sin(t * 0.7f) * 0.5f + 0.5f
                val orbCenter = Offset(
                    x = w * (0.82f + sin(t * 0.25f) * 0.03f),
                    y = h * (0.22f + sin(t * 0.35f + 1f) * 0.03f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentColor.copy(alpha = 0.30f + pulse * 0.12f),
                            accentColor.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        center = orbCenter,
                        radius = w * (0.48f + pulse * 0.05f)
                    ),
                    center = orbCenter,
                    radius = w * (0.48f + pulse * 0.05f)
                )
            }

            WeatherVisualMood.PARTLY_CLOUDY, WeatherVisualMood.CLOUDY_FOG -> {
                val count = if (mood == WeatherVisualMood.CLOUDY_FOG) 4 else 3
                val puffAlpha = if (mood == WeatherVisualMood.CLOUDY_FOG) 0.16f else 0.14f
                for (i in 0 until count) {
                    val speed = 0.025f + i * 0.011f
                    val cx = ((i * 0.34f + t * speed) % 1.35f - 0.18f) * w
                    val cy = h * (0.20f + (i % 2) * 0.22f + sin(t * 0.4f + i) * 0.03f)
                    val radius = w * (0.28f + (i % 2) * 0.08f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accentColor.copy(alpha = puffAlpha), Color.Transparent),
                            center = Offset(cx, cy),
                            radius = radius
                        ),
                        center = Offset(cx, cy),
                        radius = radius
                    )
                }
            }

            WeatherVisualMood.RAIN, WeatherVisualMood.STORM -> {
                // Soft ambient storm glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(w * 0.78f, h * 0.18f),
                        radius = w * 0.55f
                    ),
                    center = Offset(w * 0.78f, h * 0.18f),
                    radius = w * 0.55f
                )

                // Slanted gentle rain streaks
                val streakStroke = 1.2f * density
                for (p in particles) {
                    val progress = (p.ySeed + t * (p.speed * 1.45f)) % 1.2f
                    val y = progress * h - h * 0.1f
                    val x = ((p.xSeed - progress * 0.16f + 1.2f) % 1.0f) * w
                    val len = (10f + p.size * 10f) * density
                    drawLine(
                        color = accentColor.copy(alpha = 0.22f + p.size * 0.12f),
                        start = Offset(x, y),
                        end = Offset(x - len * 0.22f, y + len),
                        strokeWidth = streakStroke,
                        cap = StrokeCap.Round
                    )
                }

                // Subtle occasional distant lightning shimmer for thunderstorm
                if (mood == WeatherVisualMood.STORM) {
                    val wave = sin(t * 0.9f) * sin(t * 2.3f + 0.7f)
                    val flash = if (wave > 0.86f) ((wave - 0.86f) / 0.14f).pow(2) else 0f
                    if (flash > 0.01f) {
                        drawRect(color = Color(0xFFE5DAFF).copy(alpha = flash * 0.16f))
                    }
                }
            }

            WeatherVisualMood.SNOW -> {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(w * 0.5f, h * 0.1f),
                        radius = w * 0.65f
                    ),
                    center = Offset(w * 0.5f, h * 0.1f),
                    radius = w * 0.65f
                )
                for (p in particles) {
                    val yNorm = (p.ySeed + t * (p.speed * 0.35f)) % 1.08f
                    val xNorm = (p.xSeed + sin(t * 0.9f + p.phase) * 0.03f + 1f) % 1f
                    val r = (1.1f + p.size * 1.6f) * density
                    drawCircle(
                        color = Color.White.copy(alpha = 0.25f + p.size * 0.28f),
                        radius = r,
                        center = Offset(xNorm * w, yNorm * h)
                    )
                }
            }

            WeatherVisualMood.DEFAULT -> {
                val shift = sin(t * 0.35f) * 0.10f
                val center = Offset(w * (0.76f + shift), h * 0.25f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.12f), Color.Transparent),
                        center = center,
                        radius = w * 0.52f
                    ),
                    center = center,
                    radius = w * 0.52f
                )
            }
        }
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
                // Dampen wave amplitude smoothly near 0% and 100%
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
                .padding(horizontal = 11.dp, vertical = 10.dp),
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
                fontSize = 19.sp,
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
