package com.onelastcut.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcColors

internal fun toneColor(tone: VerdictTone): Color = when (tone) {
    VerdictTone.FITS -> OlcColors.Positive
    VerdictTone.FITS_JOIN -> OlcColors.Sky
    VerdictTone.TIGHT -> OlcColors.Warning
    VerdictTone.NO_FIT -> OlcColors.Negative
    VerdictTone.NOT_DECIDED -> OlcColors.Quiet
}

/** A verdict's shape, so it never rests on colour alone. The word beside it is what a screen reader says. */
@Composable
internal fun VerdictShape(tone: VerdictTone, sizeDp: Int) {
    val color = toneColor(tone)
    Canvas(Modifier.size(sizeDp.dp)) {
        val s = size.minDimension
        val stroke = Stroke(width = s * 0.12f)
        when (tone) {
            VerdictTone.FITS -> {
                drawCircle(color)
                tick(Color.White, s)
            }
            VerdictTone.FITS_JOIN -> {
                drawCircle(color, style = stroke)
                tick(color, s)
                drawLine(
                    color, Offset(0f, s * 0.5f), Offset(s, s * 0.5f), s * 0.08f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * 0.12f, s * 0.08f)),
                )
            }
            VerdictTone.TIGHT -> {
                val p = Path().apply {
                    moveTo(s / 2, s * 0.06f)
                    lineTo(s * 0.96f, s * 0.92f)
                    lineTo(s * 0.04f, s * 0.92f)
                    close()
                }
                drawPath(p, color, style = stroke)
                drawLine(color, Offset(s / 2, s * 0.38f), Offset(s / 2, s * 0.64f), s * 0.1f)
                drawCircle(color, s * 0.05f, Offset(s / 2, s * 0.78f))
            }
            VerdictTone.NO_FIT -> {
                drawRect(color)
                drawLine(Color.White, Offset(s * 0.28f, s * 0.28f), Offset(s * 0.72f, s * 0.72f), s * 0.12f)
                drawLine(Color.White, Offset(s * 0.72f, s * 0.28f), Offset(s * 0.28f, s * 0.72f), s * 0.12f)
            }
            VerdictTone.NOT_DECIDED -> drawCircle(
                color,
                style = Stroke(s * 0.1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * 0.18f, s * 0.12f))),
            )
        }
    }
}

private fun DrawScope.tick(color: Color, s: Float) {
    val p = Path().apply {
        moveTo(s * 0.27f, s * 0.52f)
        lineTo(s * 0.44f, s * 0.68f)
        lineTo(s * 0.74f, s * 0.34f)
    }
    drawPath(p, color, style = Stroke(s * 0.12f))
}
