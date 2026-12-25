package com.proshottimer.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.proshottimer.data.repo.ScopeParam
import com.proshottimer.domain.model.IssfEvent
import com.proshottimer.domain.model.SeriesKind
import com.proshottimer.domain.model.StageType
import com.proshottimer.domain.model.TrainingScope

private val Card = Color(0xFFF6F5EF)
private val Black = Color(0xFF101211)

/** Which of the two 25 m targets a drill is fired at. */
enum class TargetFace { RAPID_FIRE, PRECISION }

fun targetFor(param: ScopeParam): TargetFace {
    val rapid = when (val s = param.scope) {
        is TrainingScope.IsolatedSeries ->
            s.kind in setOf(SeriesKind.RFPM_8, SeriesKind.RFPM_6, SeriesKind.RFPM_4, SeriesKind.DUEL)
        is TrainingScope.SingleStage -> s.stage == StageType.RFPM_STAGE || s.stage == StageType.DUEL_STAGE
        else -> param.event == IssfEvent.RFPM || param.event == IssfEvent.DRY_FIRE
    }
    return if (rapid) TargetFace.RAPID_FIRE else TargetFace.PRECISION
}

/** The ISSF target on its 550 mm card, drawn in millimetres. Ring numbers are left out: too small to read. */
@Composable
fun Target(face: TargetFace, size: Dp, description: String, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).semantics { contentDescription = description }) {
        drawRect(Card)
        val hairline = 1.dp.toPx()
        when (face) {
            // Rule 6.3.4.4: rings 5 to 10, all black, 80 mm apart; inner ten 50 mm; aiming lines 125 x 5 mm.
            TargetFace.RAPID_FIRE -> {
                disc(500f)
                for (d in listOf(420f, 340f, 260f, 180f, 100f, 50f)) ring(d, Card, hairline)
                for (x in listOf(25f, 400f)) {
                    drawLine(Card, mm(x, 275f), mm(x + 125f, 275f), maxOf(5f * scale, 1.5f * hairline))
                }
            }
            // Rule 6.3.4.5: rings 1 to 10, 50 mm apart; black from 7 (200 mm); inner ten 25 mm.
            TargetFace.PRECISION -> {
                for (d in 250..500 step 50) ring(d.toFloat(), Black, hairline)
                disc(200f)
                for (d in listOf(150f, 100f, 50f, 25f)) ring(d, Card, hairline)
            }
        }
    }
}

private val DrawScope.scale get() = size.width / 550f
private fun DrawScope.mm(x: Float, y: Float) = Offset(x * scale, y * scale)
private fun DrawScope.disc(diameter: Float) = drawCircle(Black, diameter / 2 * scale)
private fun DrawScope.ring(diameter: Float, color: Color, width: Float) =
    drawCircle(color, diameter / 2 * scale, style = Stroke(width))
