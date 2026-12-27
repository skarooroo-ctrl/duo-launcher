package com.patten.duolauncher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private class SnowParticle(
    var xNorm: Float,
    var yNorm: Float,
    var depth: Float,            // 0.35f (far) .. 1.0f (near)
    var speedY: Float,           // normalized screen height per second
    var swayPhase: Float,
    var swaySpeed: Float,
    var swayAmp: Float,
    var landedTimer: Float,      // < 0 means falling; >= 0 means settling on moving wave
    var landedDepthOffset: Float // vertical offset inside the snowbank once landed
) {
    val landedDuration: Float = 0.95f + depth * 0.7f
}

private data class SnowGlint(
    val xNorm: Float,
    val yOffsetNorm: Float,
    val phase: Float,
    val speed: Float,
    val radiusDp: Float
)

/**
 * Wave A: Cool moonlit ice-blue wave flowing slowly rightward.
 */
private fun iceBlueWaveYNorm(xNorm: Float, tSec: Float): Float {
    val twoPi = (PI * 2.0).toFloat()
    val base = 0.836f
    val primary = sin(xNorm * twoPi * 1.05f - tSec * 0.42f) * 0.024f
    val secondary = sin(xNorm * twoPi * 1.85f - tSec * 0.25f + 1.3f) * 0.011f
    return base + primary + secondary
}

/**
 * Wave B: Luminous pure snow-white wave flowing slowly in a counter-drifting phase
 * so the two colors continuously weave, cross, and alternate smoothly.
 */
private fun pureWhiteWaveYNorm(xNorm: Float, tSec: Float): Float {
    val twoPi = (PI * 2.0).toFloat()
    val base = 0.848f
    val primary = sin(xNorm * twoPi * 0.92f + tSec * 0.34f + 0.8f) * 0.025f
    val secondary = cos(xNorm * twoPi * 1.62f - tSec * 0.38f) * 0.010f
    return base + primary + secondary
}

/**
 * Wave C: Subtle translucent ice-blue foreground wash drifting slowly across the lower snowbank
 * to enhance the alternating dual-tone fluid depth.
 */
private fun foregroundMistWaveYNorm(xNorm: Float, tSec: Float): Float {
    val twoPi = (PI * 2.0).toFloat()
    val base = 0.892f
    val primary = sin(xNorm * twoPi * 1.18f - tSec * 0.52f + 2.4f) * 0.018f
    val secondary = sin(xNorm * twoPi * 2.10f + tSec * 0.28f) * 0.007f
    return base + primary + secondary
}

@Composable
fun SnowfallNightBackground(
    accentGlow: Color,
    modifier: Modifier = Modifier
) {
    val particles = remember {
        val rng = Random(20261227)
        List(76) {
            val depth = 0.35f + rng.nextFloat() * 0.65f
            SnowParticle(
                xNorm = rng.nextFloat(),
                yNorm = rng.nextFloat() * 0.86f,
                depth = depth,
                speedY = 0.046f + depth * 0.072f,
                swayPhase = rng.nextFloat() * (PI.toFloat() * 2f),
                swaySpeed = 0.7f + rng.nextFloat() * 1.1f,
                swayAmp = 0.006f + (1.1f - depth) * 0.010f,
                landedTimer = -1f,
                landedDepthOffset = (depth - 0.35f) * 0.048f
            )
        }
    }

    val glints = remember {
        val rng = Random(918273)
        List(18) {
            SnowGlint(
                xNorm = 0.04f + rng.nextFloat() * 0.92f,
                yOffsetNorm = 0.016f + rng.nextFloat() * 0.088f,
                phase = rng.nextFloat() * (PI.toFloat() * 2f),
                speed = 0.85f + rng.nextFloat() * 1.3f,
                radiusDp = 1.0f + rng.nextFloat() * 1.35f
            )
        }
    }

    var frameTick by remember { mutableLongStateOf(0L) }
    var elapsedMillis by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        val rng = Random(System.nanoTime())
        var lastNanos = 0L
        var totalTime = 0.0
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000.0)
                        .toFloat()
                        .coerceIn(0f, 0.05f)
                    totalTime += dt
                    val tSec = totalTime.toFloat()

                    for (p in particles) {
                        val liveSurface = min(
                            iceBlueWaveYNorm(p.xNorm, tSec),
                            pureWhiteWaveYNorm(p.xNorm, tSec)
                        ) + p.landedDepthOffset

                        if (p.landedTimer >= 0f) {
                            p.landedTimer += dt
                            // Ride smoothly along the moving wave crest while melting
                            p.yNorm = liveSurface
                            if (p.landedTimer >= p.landedDuration) {
                                p.xNorm = rng.nextFloat()
                                p.yNorm = -0.02f - rng.nextFloat() * 0.12f
                                p.swayPhase = rng.nextFloat() * (PI.toFloat() * 2f)
                                p.landedTimer = -1f
                            }
                        } else {
                            p.swayPhase += dt * p.swaySpeed
                            p.yNorm += p.speedY * dt
                            val drift = sin(p.swayPhase) * p.swayAmp * dt * 2.4f
                            p.xNorm = (p.xNorm + drift + 1f) % 1f

                            if (p.yNorm >= liveSurface) {
                                p.yNorm = liveSurface
                                p.landedTimer = 0f
                            }
                        }
                    }
                }
                lastNanos = frameNanos
                elapsedMillis = (totalTime * 1000.0).toLong()
                frameTick = frameNanos
            }
        }
    }

    val waveAPath = remember { Path() }
    val waveACrestPath = remember { Path() }
    val waveBPath = remember { Path() }
    val waveBCrestPath = remember { Path() }
    val waveCPath = remember { Path() }

    Canvas(modifier = modifier.fillMaxSize()) {
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val tSec = elapsedMillis / 1000f

        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // 1. Soft dark slate / twilight night sky
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFF0D121C),
                    0.42f to Color(0xFF151E2E),
                    0.74f to Color(0xFF1E2B40),
                    0.88f to Color(0xFF283A56),
                    1.00f to Color(0xFFE6EFFA)
                )
            )
        )

        // 2. Subtle ambient glow behind the focused card
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentGlow.copy(alpha = 0.13f),
                    Color.Transparent
                ),
                center = Offset(w * 0.5f, h * 0.44f),
                radius = w.coerceAtLeast(h) * 0.46f
            ),
            center = Offset(w * 0.5f, h * 0.44f),
            radius = w.coerceAtLeast(h) * 0.46f
        )

        // 3. Soft horizon mist glow reflected upward from the flowing snow waves
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0x26CFE2FA),
                    Color(0x52EEF6FF)
                ),
                startY = h * 0.69f,
                endY = h * 0.89f
            ),
            topLeft = Offset(0f, h * 0.69f),
            size = Size(w, h * 0.20f)
        )

        val steps = 56
        val colorBreath = sin(tSec * 0.45f) * 0.5f + 0.5f

        // 4. Wave A: Flowing moonlit ice-blue wave (drifting slowly rightward)
        waveAPath.reset()
        waveACrestPath.reset()
        val yA0 = iceBlueWaveYNorm(0f, tSec) * h
        waveAPath.moveTo(0f, h)
        waveAPath.lineTo(0f, yA0)
        waveACrestPath.moveTo(0f, yA0)
        for (i in 1..steps) {
            val xn = i.toFloat() / steps
            val x = xn * w
            val y = iceBlueWaveYNorm(xn, tSec) * h
            waveAPath.lineTo(x, y)
            waveACrestPath.lineTo(x, y)
        }
        waveAPath.lineTo(w, h)
        waveAPath.close()

        val iceTop = Color(
            red = 0.72f + colorBreath * 0.08f,
            green = 0.84f + colorBreath * 0.06f,
            blue = 0.98f,
            alpha = 0.86f
        )
        val iceBottom = Color(0xCC8BB0DD)
        drawPath(
            path = waveAPath,
            brush = Brush.verticalGradient(
                colors = listOf(iceTop, iceBottom),
                startY = h * 0.79f,
                endY = h
            )
        )
        drawPath(
            path = waveACrestPath,
            color = Color(0x88E3F0FF),
            style = Stroke(width = 1.4f * density, cap = StrokeCap.Round)
        )

        // 5. Wave B: Flowing luminous pure snow-white wave (counter-drifting so colors alternate)
        waveBPath.reset()
        waveBCrestPath.reset()
        val yB0 = pureWhiteWaveYNorm(0f, tSec) * h
        waveBPath.moveTo(0f, h)
        waveBPath.lineTo(0f, yB0)
        waveBCrestPath.moveTo(0f, yB0)
        for (i in 1..steps) {
            val xn = i.toFloat() / steps
            val x = xn * w
            val y = pureWhiteWaveYNorm(xn, tSec) * h
            waveBPath.lineTo(x, y)
            waveBCrestPath.lineTo(x, y)
        }
        waveBPath.lineTo(w, h)
        waveBPath.close()

        drawPath(
            path = waveBPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFCFFFFFF),
                    Color(0xF5F1F6FC),
                    Color(0xF2DDE9F8)
                ),
                startY = h * 0.81f,
                endY = h
            )
        )
        drawPath(
            path = waveBCrestPath,
            color = Color(0xCCFFFFFF),
            style = Stroke(width = 1.6f * density, cap = StrokeCap.Round)
        )

        // 6. Wave C: Gentle translucent ice-blue foreground ribbon weaving across the lower snowbank
        waveCPath.reset()
        waveCPath.moveTo(0f, h)
        waveCPath.lineTo(0f, foregroundMistWaveYNorm(0f, tSec) * h)
        for (i in 1..steps) {
            val xn = i.toFloat() / steps
            waveCPath.lineTo(xn * w, foregroundMistWaveYNorm(xn, tSec) * h)
        }
        waveCPath.lineTo(w, h)
        waveCPath.close()
        drawPath(
            path = waveCPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0x4CB3D2F6),
                    Color(0x6692B9E6)
                ),
                startY = h * 0.87f,
                endY = h
            )
        )

        // 7. Subtle frost glints riding gently along the flowing snow waves
        for (g in glints) {
            val cx = g.xNorm * w
            val cy = (pureWhiteWaveYNorm(g.xNorm, tSec) + g.yOffsetNorm) * h
            if (cy < h) {
                val pulse = sin(tSec * g.speed + g.phase) * 0.5f + 0.5f
                drawCircle(
                    color = Color.White.copy(alpha = 0.26f + pulse * 0.54f),
                    radius = g.radiusDp * density,
                    center = Offset(cx, cy)
                )
            }
        }

        // 8. Falling and landing white snow dots
        for (p in particles) {
            val cx = p.xNorm * w
            val cy = p.yNorm * h
            val baseRadius = (1.15f + p.depth * 2.15f) * density

            if (p.landedTimer < 0f) {
                val coreAlpha = (0.48f + p.depth * 0.48f).coerceIn(0f, 1f)
                drawCircle(
                    color = Color.White.copy(alpha = coreAlpha * 0.22f),
                    radius = baseRadius * 2.2f,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = Color.White.copy(alpha = coreAlpha),
                    radius = baseRadius,
                    center = Offset(cx, cy)
                )
            } else {
                val progress = (p.landedTimer / p.landedDuration).coerceIn(0f, 1f)
                val fade = 1f - progress
                val haloRadius = baseRadius * (1.2f + progress * 2.2f)
                drawCircle(
                    color = Color(0xFFBBD3F2).copy(alpha = fade * 0.36f),
                    radius = haloRadius,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = Color.White.copy(alpha = fade * 0.95f),
                    radius = baseRadius * (1f - progress * 0.25f),
                    center = Offset(cx, cy)
                )
            }
        }
    }
}
