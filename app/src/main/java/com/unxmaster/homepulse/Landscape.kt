package com.unxmaster.homepulse

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun Landscape(scene: Scene, modifier: Modifier = Modifier, mirror: Boolean = false) {
    Canvas(modifier.graphicsLayer()) {
        scale(if (mirror) -1f else 1f, 1f) {
            val random = Random(42)
            val w = size.width
            val h = size.height
            val portrait = h > w
            val sun = Offset(w * if (portrait) 0.68f else 0.754f, h * if (portrait) 0.52f else 0.437f)
            val radius = size.minDimension * if (portrait) 0.116f else 0.094f
            val horizon = h * 0.64f
            drawRect(
                Brush.verticalGradient(
                    0f to scene.sky, 0.54f to scene.haze, 0.94f to scene.horizon, 1f to scene.sun,
                    endY = horizon,
                ),
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(scene.horizon, scene.horizon.copy(alpha = 0f)), sun, radius * 4.8f,
                ),
                radius * 4.8f, sun,
            )
            repeat(80) {
                val at = Offset(random.nextFloat() * w, random.nextFloat() * h * 0.34f)
                drawCircle(Color.White.copy(alpha = random.nextFloat() * 0.6f), size.minDimension * 0.0013f, at)
            }
            drawCircle(
                Brush.verticalGradient(
                    listOf(scene.sun, scene.horizon), sun.y - radius, sun.y + radius * 1.4f,
                ),
                radius, sun,
            )
            repeat(17) {
                val y = h * (0.37f + random.nextFloat() * 0.19f)
                val x = random.nextFloat() * w
                drawOval(
                    scene.sun.copy(alpha = 0.1f), Offset(x, y),
                    Size(random.nextFloat() * w * 0.23f, random.nextFloat() * h * 0.005f),
                )
            }

            val lift = if (portrait) 0.055f else 0f
            ridge(lerp(scene.horizon, scene.ridge, 0.48f), lift, random,
                0.41f, 0.38f, 0.46f, 0.37f, 0.47f, 0.43f, 0.50f, 0.46f, 0.53f, 0.49f, 0.41f, 0.45f, 0.39f)
            ridge(scene.ridge, lift, random,
                0.40f, 0.47f, 0.42f, 0.53f, 0.50f, 0.55f, 0.48f, 0.52f, 0.57f, 0.55f, 0.49f, 0.46f)
            ridge(lerp(scene.ridge, scene.shore, 0.6f), lift / 2, random,
                0.45f, 0.49f, 0.55f, 0.52f, 0.58f, 0.60f, 0.57f, 0.62f, 0.59f, 0.55f, 0.50f)
            drawRect(
                Brush.verticalGradient(
                    listOf(lerp(scene.haze, scene.horizon, 0.62f), scene.shore, scene.night),
                    horizon, h,
                ),
                topLeft = Offset(0f, horizon),
            )
            repeat(340) {
                val depth = random.nextFloat()
                val x = random.nextFloat() * w
                val y = horizon + depth * (h - horizon)
                drawLine(
                    scene.night.copy(alpha = 0.14f), Offset(x, y),
                    Offset(x + random.nextFloat() * w * 0.1f, y), h * 0.002f,
                )
            }
            repeat(115) {
                val depth = random.nextFloat()
                val x = sun.x + (random.nextFloat() - 0.5f) * radius * (1.2f + depth * 2)
                val y = horizon + depth * (h - horizon)
                val half = radius * random.nextFloat() * 0.56f
                drawLine(
                    scene.sun.copy(alpha = (1f - depth) * 0.66f), Offset(x - half, y),
                    Offset(x + half, y), h * 0.0027f, StrokeCap.Round,
                )
            }
            headland(scene.shore, 0.56f, 0.67f, 0.15f, random)
            scale(-1f, 1f) { headland(scene.shore, 0.21f, 0.69f, 0.11f, random) }
            headland(scene.night, 0.44f, 0.86f, 0.24f, random)
            scale(-1f, 1f) { headland(scene.night, 0.28f, 0.94f, 0.22f, random) }
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, scene.night), h * 0.71f, h))
        }
    }
}

private fun DrawScope.ridge(color: Color, lift: Float, random: Random, vararg peaks: Float) {
    val path = Path().apply {
        moveTo(0f, size.height)
        for (i in 0..480) {
            val x = i / 480f
            val index = x * peaks.lastIndex
            val left = index.toInt().coerceAtMost(peaks.lastIndex - 1)
            val y = peaks[left] + (peaks[left + 1] - peaks[left]) * (index - left)
            val detail = sin(i * 0.25f) * 0.005f + sin(i * 0.11f) * 0.008f + random.nextFloat() * 0.004f
            lineTo(x * size.width, (y + detail + lift) * size.height)
        }
        lineTo(size.width, size.height)
        close()
    }
    drawPath(path, color)
}

private fun DrawScope.headland(color: Color, length: Float, waterline: Float, rise: Float, random: Random) {
    val base = size.height * waterline
    val path = Path().apply {
        moveTo(0f, base)
        for (i in 0..180) {
            val t = i / 180f
            val x = t * size.width * length
            val elevation = rise * (1 - t) * (0.86f + 0.1f * sin(t * 14))
            val y = base - elevation * size.height
            lineTo(x, y)
            val tree = (0.04f + random.nextFloat().let { it * it } * 0.6f) * elevation * size.height
            for (j in -3..3) {
                val width = tree * (0.035f * j)
                lineTo(x + width, y - tree * (1f - abs(j) / 3f))
                lineTo(x + width * 0.5f, y - tree * (1f - abs(j) / 3f))
            }
            lineTo(x, y)
        }
        close()
    }
    drawPath(path, color)
}
