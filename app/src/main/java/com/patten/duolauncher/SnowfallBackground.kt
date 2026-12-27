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
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private class SnowParticle(
    var xNorm: Float,
    var yNorm: Float,
    var depth: Float,      // 0.35f (far) .. 1.0f (near)
    var speedY: Float,     // normalized screen height per second
    var swayPhase: Float,
    var swaySpeed: Float,
    var swayAmp: Float,
    var landedTimer: Float // < 0 means falling; 0..landedDuration means resting on snow
) {
    val landedDuration: Float = 0.9f + depth * 0.7f
}

private data class SnowGlint(
    val xNorm: Float,
    val yOffsetNorm: Float,
    val phase: Float,
    val speed: Float,
    val radiusDp: Float
)

/**
 * Computes the foreground white snow ground Y position (normalized 0..1) for a given X (0..1).
 */
private fun foregroundSnowYNorm(xNorm: Float): Float {
    val base = 0.855f
    val wave1 = sin(xNorm * PI.toFloat() * 1.35f + 0.4f) * 0.022f
    val wave2 = sin(xNorm * PI.toFloat() * 2.9f - 0.8f) * 0.008f
    return base + wave1 + wave2
}

/**
 * Computes the softer background snow hill Y position (normalized 0..1) for a given X (0..1).
 */
private fun backgroundSnowYNorm(xNorm: Float): Float {
    val base = 0.822f
    val wave1 = sin(xNorm * PI.toFloat() * 1.15f + 2.1f) * 0.024f
    val wave2 = sin(xNorm * PI.toFloat() * 2.4f + 0.3f) * 0.009f
    return base + wave1 + wave2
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
                yNorm = rng.nextFloat() * 0.90f,
                depth = depth,
                speedY = 0.048f + depth * 0.075f,
                swayPhase = rng.nextFloat() * (PI.toFloat() * 2f),
                swaySpeed = 0.7f + rng.nextFloat() * 1.1f,
                swayAmp = 0.006f + (1.1f - depth) * 0.010f,
                landedTimer = -1f
            )
        }
    }

    val glints = remember {
        val rng = Random(918273)
        List(18) {
            SnowGlint(
                xNorm = 0.04f + rng.nextFloat() * 0.92f,
                yOffsetNorm = 0.012f + rng.nextFloat() * 0.095f,
                phase = rng.nextFloat() * (PI.toFloat() * 2f),
                speed = 0.9f + rng.nextFloat() * 1.4f,
                radiusDp = 1.0f + rng.nextFloat() * 1.4f
            )
        }
    }

    var frameTick by remember { mutableLongStateOf(0L) }
    var elapsedSec by remember { mutableLongStateOf(0L) }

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
                    for (p in particles) {
                        if (p.landedTimer >= 0f) {
                            p.landedTimer += dt
                            if (p.landedTimer >= p.landedDuration) {
                                // Respawn gently above the top edge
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

                            // Settle onto the white snow ground (far particles settle higher on the snowbank)
                            val surfaceY = foregroundSnowYNorm(p.xNorm) + (p.depth - 0.35f) * 0.055f
                            if (p.yNorm >= surfaceY) {
                                p.yNorm = surfaceY
                                p.landedTimer = 0f
                            }
                        }
                    }
                }
                lastNanos = frameNanos
                elapsedSec = (totalTime * 1000.0).toLong()
                frameTick = frameNanos
            }
        }
    }

    val bgHillPath = remember { Path() }
    val fgGroundPath = remember { Path() }

    Canvas(modifier = modifier.fillMaxSize()) {
        // Read tick to trigger redraw on every animation frame
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val tSec = elapsedSec / 1000f

        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // 1. Soft dark slate / twilight night sky
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color(0xFF0D121C),
                    0.42f to Color(0xFF151E2E),
                    0.76f to Color(0xFF1E2B40),
                    0.88f to Color(0xFF283852),
                    1.00f to Color(0xFFEAF1FA)
                )
            )
        )

        // 2. Restrained ambient aura behind the focused card
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentGlow.copy(alpha = 0.13f),
                    Color.Transparent
                ),
                center = Offset(w * 0.5f, h * 0.45f),
                radius = w.coerceAtLeast(h) * 0.46f
            ),
            center = Offset(w * 0.5f, h * 0.45f),
            radius = w.coerceAtLeast(h) * 0.46f
        )

        // 3. Soft horizon mist reflected upward from the snow
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0x22DCE8F8),
                    Color(0x48EEF5FF)
                ),
                startY = h * 0.70f,
                endY = h * 0.89f
            ),
            topLeft = Offset(0f, h * 0.70f),
            size = Size(w, h * 0.19f)
        )

        val steps = 36

        // 4. Distant soft white-blue snow ridge
        bgHillPath.reset()
        bgHillPath.moveTo(0f, h)
        bgHillPath.lineTo(0f, backgroundSnowYNorm(0f) * h)
        for (i in 1..steps) {
            val xn = i.toFloat() / steps
            bgHillPath.lineTo(xn * w, backgroundSnowYNorm(xn) * h)
        }
        bgHillPath.lineTo(w, h)
        bgHillPath.close()
        drawPath(
            path = bgHillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0x66D9E6F7),
                    Color(0x33AFC3DE)
                ),
                startY = h * 0.79f,
                endY = h
            )
        )

        // 5. Foreground crisp white snow ground
        fgGroundPath.reset()
        fgGroundPath.moveTo(0f, h)
        fgGroundPath.lineTo(0f, foregroundSnowYNorm(0f) * h)
        for (i in 1..steps) {
            val xn = i.toFloat() / steps
            fgGroundPath.lineTo(xn * w, foregroundSnowYNorm(xn) * h)
        }
        fgGroundPath.lineTo(w, h)
        fgGroundPath.close()
        drawPath(
            path = fgGroundPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFFFFFFF),
                    Color(0xFFF2F6FC),
                    Color(0xFFE1EAF5)
                ),
                startY = h * 0.83f,
                endY = h
            )
        )

        // 6. Subtle frost glints resting on the white ground
        for (g in glints) {
            val cx = g.xNorm * w
            val cy = (foregroundSnowYNorm(g.xNorm) + g.yOffsetNorm) * h
            if (cy < h) {
                val pulse = (sin(tSec * g.speed + g.phase) * 0.5f + 0.5f)
                drawCircle(
                    color = Color.White.copy(alpha = 0.25f + pulse * 0.55f),
                    radius = g.radiusDp * density,
                    center = Offset(cx, cy)
                )
            }
        }

        // 7. Falling and landing white snow dots
        for (p in particles) {
            val cx = p.xNorm * w
            val cy = p.yNorm * h
            val baseRadius = (1.15f + p.depth * 2.15f) * density

            if (p.landedTimer < 0f) {
                // Falling snow dot with soft glow halo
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
                // Settled on the white snow ground: soft ripple + gentle fade into snow
                val progress = (p.landedTimer / p.landedDuration).coerceIn(0f, 1f)
                val fade = 1f - progress
                val haloRadius = baseRadius * (1.2f + progress * 2.2f)
                drawCircle(
                    color = Color(0xFFBBD3F2).copy(alpha = fade * 0.35f),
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
