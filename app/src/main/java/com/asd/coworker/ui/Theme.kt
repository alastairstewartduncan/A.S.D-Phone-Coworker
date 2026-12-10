package com.asd.coworker.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

/** A.S.D brand: deep navy, electric mint, violet and amber accents. */
object Brand {
    val Navy = Color(0xFF0F1B2D)
    val NavyLight = Color(0xFF1B2B44)
    val Mint = Color(0xFF3DDC97)
    val Violet = Color(0xFF7C5CFF)
    val Sky = Color(0xFF38BDF8)
    val Amber = Color(0xFFFFB547)
    val Coral = Color(0xFFFF6B6B)
    val Pink = Color(0xFFF472B6)

    val hero = Brush.linearGradient(listOf(Violet, Color(0xFF4F7BFF), Mint))
    val mintViolet = Brush.linearGradient(listOf(Mint, Violet))
    val warm = Brush.linearGradient(listOf(Amber, Coral))
    val cool = Brush.linearGradient(listOf(Sky, Violet))

    /** Gradients for tiles and template cards, picked by index. */
    val palette = listOf(
        Brush.linearGradient(listOf(Mint, Color(0xFF1FA2A6))),
        Brush.linearGradient(listOf(Violet, Color(0xFFB15CFF))),
        Brush.linearGradient(listOf(Amber, Coral)),
        Brush.linearGradient(listOf(Sky, Color(0xFF4F7BFF))),
        Brush.linearGradient(listOf(Pink, Violet)),
        Brush.linearGradient(listOf(Color(0xFF22C55E), Mint)),
        Brush.linearGradient(listOf(Coral, Pink)),
        Brush.linearGradient(listOf(Color(0xFF4F7BFF), Mint)),
    )

    fun gradient(i: Int) = palette[((i % palette.size) + palette.size) % palette.size]
    fun gradientFor(key: String) = gradient(key.hashCode())
}

private val DarkScheme = darkColorScheme(
    primary = Brand.Mint,
    onPrimary = Brand.Navy,
    primaryContainer = Color(0xFF15433A),
    onPrimaryContainer = Color(0xFFB8F5DA),
    secondary = Brand.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF2E2766),
    onSecondaryContainer = Color(0xFFE2DCFF),
    tertiary = Brand.Amber,
    background = Color(0xFF0B1424),
    onBackground = Color(0xFFE6EDF7),
    surface = Color(0xFF0B1424),
    onSurface = Color(0xFFE6EDF7),
    surfaceVariant = Brand.NavyLight,
    onSurfaceVariant = Color(0xFFA9B7CC),
    surfaceContainerLow = Color(0xFF111E33),
    surfaceContainer = Color(0xFF14233A),
    surfaceContainerHigh = Color(0xFF192A44),
    outline = Color(0xFF52627A),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0E9F6E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF7E6),
    onPrimaryContainer = Color(0xFF003A27),
    secondary = Brand.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE7E1FF),
    onSecondaryContainer = Color(0xFF241A5E),
    tertiary = Color(0xFFDB8A00),
    background = Color(0xFFF6F8FC),
    surface = Color(0xFFF6F8FC),
    surfaceVariant = Color(0xFFE6ECF5),
    onSurfaceVariant = Color(0xFF4A5A70),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F4FA),
    surfaceContainerHigh = Color(0xFFE9EEF6),
    outline = Color(0xFF8A99AE),
)

private val BrandShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun BrandTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkScheme else LightScheme,
        shapes = BrandShapes,
        content = content,
    )
}

/** A round icon on a gradient, used for tiles and avatars. */
@Composable
fun GradientIcon(icon: ImageVector, brush: Brush, size: Dp = 44.dp, iconSize: Dp = 22.dp) {
    Box(Modifier.size(size).background(brush, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

/** The assistant's avatar: a spark on the brand gradient. */
@Composable
fun AgentAvatar(size: Dp = 30.dp) = GradientIcon(Icons.Filled.AutoAwesome, Brand.mintViolet, size, size * 0.55f)

/** Three bouncing dots while the agent works. */
@Composable
fun TypingDots() {
    val t = rememberInfiniteTransition(label = "dots")
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        (0 until 3).forEach { i ->
            val a by t.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(600, delayMillis = i * 180, easing = LinearEasing), RepeatMode.Reverse),
                label = "dot$i",
            )
            Box(Modifier.size(8.dp).alpha(a).background(MaterialTheme.colorScheme.primary, CircleShape))
        }
    }
}
