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
 * Design «A · Klar» (Entscheid 28.11.2026, siehe Projekt-Doc ui-gestaltung.md).
 *
 * Grundsatz: Die drei Zustandsfarben sind fest und hängen NIE von dynamischen
 * Systemfarben (Material You) ab – das Sicherheitssignal darf sich nicht mit dem
 * Hintergrundbild ändern. Darum hier bewusst kein dynamicLightColorScheme().
 * Schrift: Systemschrift (keine eingebettete Schrift, Leitlinie «klein»).
 */

/** Farben für die Tunnelzustände OFF / BLOCK / ON. */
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

private val KlarStateColors = StateColors(
    offSurface = Color(0xFFE5E7EB),
    offOnSurface = Color(0xFF111827),
    offDot = Color(0xFF9CA3AF),
    block = Color(0xFFC2410C),      // weiss darauf ≈ 5,2:1
    onBlock = Color(0xFFFFFFFF),
    on = Color(0xFF1D4ED8),         // weiss darauf ≈ 6,7:1
    onOn = Color(0xFFFFFFFF),
    warnSurface = Color(0xFFFFF7ED),
    warnOnSurface = Color(0xFF7C2D12),
)

private val KlarColorScheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1D4ED8),
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE5E7EB),
    onSurfaceVariant = Color(0xFF4B5563),   // Nebentext, ≥ 4,5:1 auf Weiss
    outline = Color(0xFFD1D5DB),
    outlineVariant = Color(0xFFE5E7EB),
    error = Color(0xFFC2410C),
    onError = Color(0xFFFFFFFF),
)

private val KlarShapes = Shapes(
    small = RoundedCornerShape(14.dp),   // Buttons
    medium = RoundedCornerShape(20.dp),  // Karten
    large = RoundedCornerShape(28.dp),   // Zustandsblock
)

val LocalStateColors = staticCompositionLocalOf { KlarStateColors }

@Composable
fun WgasTheme(content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalStateColors provides KlarStateColors) {
        MaterialTheme(
            colorScheme = KlarColorScheme,
            shapes = KlarShapes,
            content = content,
        )
    }
}

/** Kurzzugriff in Composables: `WgasTheme.state.on` */
object WgasTheme {
    val state: StateColors
        @Composable get() = LocalStateColors.current
}
