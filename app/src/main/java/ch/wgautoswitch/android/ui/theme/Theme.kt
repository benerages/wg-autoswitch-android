package ch.wgautoswitch.android.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/*
 * Two looks, one logic:
 *  - "A · Clear" (light, decided 2026-11-28)
 *  - "B · Night" (dark, true black – black pixels cost no power on OLED screens);
 *    ON stays blue as in Clear, so BLOCK (amber) and ON differ in lightness too
 *
 * Principle: the three state colours are fixed per look and NEVER depend on dynamic
 * system colours (Material You) – the security signal must not change with the
 * wallpaper. In both looks OFF / BLOCK / ON also differ in lightness, not only in hue.
 * The BLOCK hue (orange / amber) is used for BLOCK only; warnings and errors are rose,
 * so "blocked – you are protected" never looks like "something is wrong".
 * Font: system font (no bundled font, guideline "small").
 */

/** Light, dark or follow the system setting. Stored by [ThemePreference]. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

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

// ------------------------------------------------------------ A · Clear (light)

private val ClearStateColors = StateColors(
    offSurface = Color(0xFFE5E7EB),
    offOnSurface = Color(0xFF111827),
    offDot = Color(0xFF9CA3AF),
    block = Color(0xFFC2410C),      // white on it ≈ 5.2:1
    onBlock = Color(0xFFFFFFFF),
    on = Color(0xFF1D4ED8),         // white on it ≈ 6.7:1
    onOn = Color(0xFFFFFFFF),
    warnSurface = Color(0xFFFFF1F2),    // rose, not orange: orange means BLOCK
    warnOnSurface = Color(0xFF9F1239),  // ≈ 7.3:1 on warnSurface
)

private val ClearColorScheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1D4ED8),
    secondaryContainer = Color(0xFFDBEAFE),     // selected tab: blue, not Material's default lilac
    onSecondaryContainer = Color(0xFF1D4ED8),
    background = Color(0xFFF1F3F6),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE5E7EB),
    onSurfaceVariant = Color(0xFF4B5563),   // secondary text, ≥ 4.5:1 on white
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE5E7EB),  // track of a switch that is off
    outline = Color(0xFF6B7280),            // switch thumb and border when off
    outlineVariant = Color(0xFFD9DDE3),     // borders of cards and outlined buttons, dividers
    error = Color(0xFFBE123C),              // rose ≈ 6.3:1 on white; distinct from BLOCK orange
    onError = Color(0xFFFFFFFF),
)

// ------------------------------------------------------------ B · Night (dark, true black)

private val NightStateColors = StateColors(
    offSurface = Color(0xFF2A2E35),
    offOnSurface = Color(0xFFF2F4F7),   // ≈ 12:1
    offDot = Color(0xFF8A919C),
    block = Color(0xFFFFB020),          // black on it ≈ 11:1, clearly lighter than OFF
    onBlock = Color(0xFF000000),
    on = Color(0xFF4C8DFF),             // black on it ≈ 6.6:1; darker than BLOCK (1.75:1) – same blue idea as Clear
    onOn = Color(0xFF000000),
    warnSurface = Color(0xFF2A0F17),    // rose, not amber: amber means BLOCK
    warnOnSurface = Color(0xFFFFB3C1),  // ≈ 10.6:1
)

private val NightColorScheme = darkColorScheme(
    primary = Color(0xFF4C8DFF),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF10203F),
    onPrimaryContainer = Color(0xFF4C8DFF),
    secondaryContainer = Color(0xFF10203F),     // selected tab: blue, not Material's default lilac
    onSecondaryContainer = Color(0xFF4C8DFF),
    background = Color(0xFF000000),         // true black stays: black pixels cost nothing on OLED
    onBackground = Color(0xFFF2F4F7),
    // Cards clearly lighter than the black background (the old #0C0D0F was ≈ 1.06:1 – invisible)
    surface = Color(0xFF16181C),
    onSurface = Color(0xFFF2F4F7),
    surfaceVariant = Color(0xFF22252B),
    onSurfaceVariant = Color(0xFFA3AAB5),   // secondary text, ≈ 7.5:1 on surface
    surfaceContainer = Color(0xFF1C1F24),   // menus, dialogs
    surfaceContainerHigh = Color(0xFF1C1F24),
    surfaceContainerHighest = Color(0xFF22252B),  // track of a switch that is off
    outline = Color(0xFF8A919C),            // switch thumb and border when off
    outlineVariant = Color(0xFF363A42),     // borders of cards and outlined buttons, dividers
    error = Color(0xFFFF8FA3),              // rose ≈ 8.2:1 on surface; distinct from BLOCK amber
    onError = Color(0xFF000000),
)

private val WgasShapes = Shapes(
    small = RoundedCornerShape(14.dp),   // buttons
    medium = RoundedCornerShape(20.dp),  // cards
    large = RoundedCornerShape(28.dp),   // state block
)

val LocalStateColors = staticCompositionLocalOf { ClearStateColors }

/** @param dark resolved by the caller from [ThemeMode] and the system setting */
@Composable
fun WgasTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStateColors provides if (dark) NightStateColors else ClearStateColors) {
        MaterialTheme(
            colorScheme = if (dark) NightColorScheme else ClearColorScheme,
            shapes = WgasShapes,
            content = content,
        )
    }
}

/** Shortcut in composables: `WgasTheme.state.on` */
object WgasTheme {
    val state: StateColors
        @Composable get() = LocalStateColors.current
}
