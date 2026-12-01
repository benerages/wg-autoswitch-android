package ch.wgautoswitch.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import ch.wgautoswitch.decide.Target

/**
 * The state as a shape, not only as a colour (colour blindness, grey-scale screens):
 *  - OFF / not running: empty outline
 *  - BLOCK: outline with a bar across – nothing passes
 *  - ON: filled shield with a check mark cut out in the card colour
 * Drawn on a 24-unit grid like the other icons; decorative, the title next to it says the state.
 */
@Composable
internal fun StateShield(target: Target?, fg: Color, bg: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        scale(unit, unit, pivot = Offset.Zero) {
            when (target) {
                Target.ON -> {
                    drawPath(SHIELD, fg)
                    drawPath(CHECK, bg, style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                Target.BLOCK -> {
                    drawPath(SHIELD, fg, style = OUTLINE)
                    drawPath(BAR, fg, style = Stroke(width = 2.4f, cap = StrokeCap.Round))
                }
                Target.OFF, null -> drawPath(SHIELD, fg, style = OUTLINE)
            }
        }
    }
}

private val OUTLINE = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun path(d: String): Path = PathParser().parsePathString(d).toPath()

private val SHIELD by lazy { path("M12,3 L19,6 L19,11 C19,15.5 16,19.5 12,21 C8,19.5 5,15.5 5,11 L5,6 Z") }
private val CHECK by lazy { path("M9,12 L11.2,14.2 L15.5,9.8") }
private val BAR by lazy { path("M8.5,12 L15.5,12") }
