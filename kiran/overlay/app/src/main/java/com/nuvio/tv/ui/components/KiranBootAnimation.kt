package com.nuvio.tv.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val KiranBootBackground = Color(0xFF090807)
private val KiranBootSaffron = Color(0xFFFF9F1C)
private val KiranBootMarigold = Color(0xFFE07B00)

private val KiranEaseOutCubic = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)
private val KiranEaseOutBack = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

private const val KiranBootDurationMs = 1700
private const val KiranRayCount = 16

private fun kiranSegment(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

/**
 * KiranChorati's own start-up animation: a sunrise ("kiran" = ray of light).
 * Warm light rises, rays fan out, the K tile pops in with a light sweep, then the wordmark settles in.
 * Only cheap drawing (gradients, lines, transforms) is used so it stays smooth on a Fire TV Stick;
 * after the intro the glow just breathes until the splash is dismissed.
 */
@Composable
fun KiranBootAnimation(modifier: Modifier = Modifier) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMillis = KiranBootDurationMs, easing = LinearEasing))
    }
    val breathe by rememberInfiniteTransition(label = "kiranBootBreathe").animateFloat(
        initialValue = 0.80f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
        label = "kiranBootBreatheValue"
    )

    Box(modifier = modifier.fillMaxSize().background(KiranBootBackground)) {
        // Light and rays behind the mark.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = progress.value
            val glowIn = KiranEaseOutCubic.transform(kiranSegment(t, 0f, 0.45f))
            val center = Offset(size.width / 2f, size.height * 0.46f)
            val reach = size.minDimension

            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        KiranBootSaffron.copy(alpha = 0.34f * glowIn * breathe),
                        KiranBootMarigold.copy(alpha = 0.12f * glowIn * breathe),
                        Color.Transparent
                    ),
                    center = center,
                    radius = reach * 0.9f
                )
            )

            val rayIn = KiranEaseOutCubic.transform(kiranSegment(t, 0.05f, 0.6f))
            if (rayIn > 0f) {
                val spin = t * 16f
                val startRadius = reach * 0.20f
                val endRadius = startRadius + reach * 0.52f * rayIn
                for (i in 0 until KiranRayCount) {
                    val angle = (i * (360f / KiranRayCount) + spin) * (PI.toFloat() / 180f)
                    val dx = cos(angle)
                    val dy = sin(angle)
                    val from = Offset(center.x + dx * startRadius, center.y + dy * startRadius)
                    val to = Offset(center.x + dx * endRadius, center.y + dy * endRadius)
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(KiranBootSaffron.copy(alpha = 0.22f * rayIn * breathe), Color.Transparent),
                            start = from,
                            end = to
                        ),
                        start = from,
                        end = to,
                        strokeWidth = 3f
                    )
                }
            }
        }

        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // The K tile: scales in with a little overshoot, then a light sweep crosses it.
            Box(
                modifier = Modifier
                    .size(148.dp)
                    .graphicsLayer {
                        val t = progress.value
                        val scale = 0.62f + 0.38f * KiranEaseOutBack.transform(kiranSegment(t, 0.10f, 0.55f))
                        scaleX = scale
                        scaleY = scale
                        alpha = kiranSegment(t, 0.10f, 0.30f)
                    }
                    .clip(RoundedCornerShape(percent = 22))
                    .drawWithContent {
                        drawContent()
                        val sweep = kiranSegment(progress.value, 0.45f, 0.85f)
                        if (sweep > 0f && sweep < 1f) {
                            val centerX = -size.width * 0.3f + size.width * 1.6f * sweep
                            val band = size.width * 0.25f
                            val peak = 0.38f * sin(PI.toFloat() * sweep)
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = peak),
                                        Color.Transparent
                                    ),
                                    start = Offset(centerX - band, 0f),
                                    end = Offset(centerX + band, size.height)
                                )
                            )
                        }
                    }
            ) {
                Image(
                    painter = painterResource(R.drawable.app_logo_mark),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            // The wordmark rises into place.
            Image(
                painter = painterResource(R.drawable.app_logo_wordmark),
                contentDescription = null,
                modifier = Modifier
                    .size(width = 340.dp, height = 108.dp)
                    .graphicsLayer {
                        val a = kiranSegment(progress.value, 0.50f, 0.82f)
                        alpha = a
                        translationY = (1f - KiranEaseOutCubic.transform(a)) * 26f
                    }
            )
        }
    }
}
