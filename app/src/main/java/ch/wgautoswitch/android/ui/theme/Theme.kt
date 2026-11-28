package ch.wgautoswitch.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/*
 * Design "A · Clear" (decided 2026-11-28).
 *
 * Principle: the three state colours are fixed and NEVER depend on dynamic system
 * colours (Material You) – the security signal must not change with the wallpaper.
 * That is why there is deliberately no dynamicLightColorScheme() here.
 * Font: system font (no bundled font, guideline "small").
 */

/** Colours for the tunnel states OFF / BLOCK / ON. */
@Immutable
data class StateColors(
    val offSurface: Color,
    val offOnSurface: Color,
    val offDot: Color,
    val block: Color,
    val onBlock: Color,
    val on: Color,
    val onOn: Color,
    val warnSurface: Color,
    val warnOnSurface: Color,
)

private val ClearStateColors = StateColors(
    offSurface = Color(0xFFE5E7EB),
    offOnSurface = Color(0xFF111827),
    offDot = Color(0xFF9CA3AF),
    block = Color(0xFFC2410C),      // white on it ≈ 5.2:1
    onBlock = Color(0xFFFFFFFF),
    on = Color(0xFF1D4ED8),         // white on it ≈ 6.7:1
    onOn = Color(0xFFFFFFFF),
    warnSurface = Color(0xFFFFF7ED),
    warnOnSurface = Color(0xFF7C2D12),
)

private val ClearColorScheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1D4ED8),
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE5E7EB),
    onSurfaceVariant = Color(0xFF4B5563),   // secondary text, ≥ 4.5:1 on white
    outline = Color(0xFFD1D5DB),
    outlineVariant = Color(0xFFE5E7EB),
    error = Color(0xFFC2410C),
    onError = Color(0xFFFFFFFF),
)

private val ClearShapes = Shapes(
    small = RoundedCornerShape(14.dp),   // Buttons
    medium = RoundedCornerShape(20.dp),  // cards
    large = RoundedCornerShape(28.dp),   // state block
)

val LocalStateColors = staticCompositionLocalOf { ClearStateColors }

@Composable
fun WgasTheme(content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalStateColors provides ClearStateColors) {
        MaterialTheme(
            colorScheme = ClearColorScheme,
            shapes = ClearShapes,
            content = content,
        )
    }
}

/** Shortcut in composables: `WgasTheme.state.on` */
object WgasTheme {
    val state: StateColors
        @Composable get() = LocalStateColors.current
}
