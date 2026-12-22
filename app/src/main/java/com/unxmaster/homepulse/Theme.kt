package com.unxmaster.homepulse

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class Scene(
    val sky: Color,
    val haze: Color,
    val horizon: Color,
    val sun: Color,
    val ridge: Color,
    val shore: Color,
    val night: Color,
    val accent: Color,
)

private val twilight = Scene(
    Color(0xFF0B1731), Color(0xFF646194), Color(0xFFFC967D), Color(0xFFFFE3AD),
    Color(0xFF6C537A), Color(0xFF293455), Color(0xFF0A1326), Color(0xFFFFBE91),
)
private val lagoon = Scene(
    Color(0xFF062433), Color(0xFF267385), Color(0xFF83D7C3), Color(0xFFFFF3C8),
    Color(0xFF337C82), Color(0xFF123E50), Color(0xFF061D2B), Color(0xFF8DE3D2),
)
private val ember = Scene(
    Color(0xFF291C33), Color(0xFFA04C5A), Color(0xFFFFAB56), Color(0xFFFFEDB9),
    Color(0xFF944A52), Color(0xFF4C2940), Color(0xFF21152A), Color(0xFFFFCE77),
)

val Palette.scene: Scene
    get() = when (this) {
        Palette.Twilight -> twilight
        Palette.Lagoon -> lagoon
        Palette.Ember -> ember
    }

object BoardSize {
    val hairline = 1.dp
    val tiny = 4.dp
    val small = 8.dp
    val gap = 12.dp
    val regular = 16.dp
    val large = 24.dp
    val generous = 32.dp
    val touch = 48.dp
    val icon = 20.dp
    val brand = 36.dp
    val photoThumbnail = 84.dp
    val musicInlineWidth = 360.dp
    val weatherToMusic = 20.dp
    val panel = 500.dp
    val agendaTitle = 20.sp
    val agendaTime = 18.sp
    val forecastHeight = 252.dp
    val compactWidth = 600.dp
    val shortHeight = 420.dp
    val clockMin = 24.sp
    val dateMin = 12.sp
    val dateMax = 32.sp
    val clockStep = 2.sp
}

internal val Typography.detailBody get() = titleLarge.copy(fontSize = 20.sp)

@Composable
internal fun boardTextShadow() = Shadow(
    Color.Black.copy(alpha = 0.32f), blurRadius = with(LocalDensity.current) { BoardSize.large.toPx() },
)

@Composable
fun HomePulseTheme(palette: Palette = Palette.Twilight, content: @Composable () -> Unit) {
    val scene = palette.scene
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = scene.accent,
            onPrimary = scene.night,
            surface = scene.night,
            background = scene.night,
            onSurface = Color.White,
            onSurfaceVariant = Color.White.copy(alpha = 0.76f),
            surfaceVariant = Color.White.copy(alpha = 0.09f),
            outline = Color.White.copy(alpha = 0.23f),
        ),
        content = content,
    )
}
