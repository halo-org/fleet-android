package org.halo.fleet.quietnav

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

/** A pair of little travel prints, each drawn on a 180 × 80 grid. */
@Composable
fun Landscape(harbor: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(80.dp)) {
        scale(size.width / 180f, size.height / 80f, Offset.Zero) {
            if (harbor) harbor() else peaks()
        }
    }
}

private fun DrawScope.sky(top: Color, horizon: Color) {
    drawRect(Brush.verticalGradient(listOf(top, horizon), endY = 61f), size = androidx.compose.ui.geometry.Size(180f, 80f))
}

private fun DrawScope.shape(color: Long, outline: Path.() -> Unit) {
    drawPath(Path().apply(outline), Color(color))
}

private fun DrawScope.harbor() {
    sky(Color(0xFFFFE2C4), Color(0xFFFFBE7D))
    drawCircle(Color(0xFFFFFAE0), 22f, Offset(126f, 30f))
    for ((x, y) in listOf(32f to 14f, 47f to 8f, 53f to 21f)) {
        drawPath(Path().apply {
            moveTo(x - 5, y - 1); quadraticTo(x - 2, y - 1, x, y + 2)
            quadraticTo(x + 1, y - 2, x + 5, y - 3)
        }, Color(0xFF793934), style = Stroke(1.2f, cap = StrokeCap.Round))
    }
    shape(0xFFEF9867) {
        moveTo(0f, 28f); cubicTo(36f, 27f, 51f, 54f, 104f, 45f)
        cubicTo(139f, 39f, 144f, 23f, 180f, 24f); lineTo(180f, 80f); lineTo(0f, 80f)
    }
    shape(0xFFCB5D46) {
        moveTo(0f, 36f); lineTo(17f, 38f); lineTo(31f, 46f); lineTo(79f, 53f)
        lineTo(132f, 50f); lineTo(159f, 36f); lineTo(180f, 31f); lineTo(180f, 80f); lineTo(0f, 80f)
    }
    shape(0xFFFC9970) { moveTo(0f, 49f); lineTo(180f, 49f); lineTo(180f, 80f); lineTo(0f, 80f) }
    for (i in 0..7) {
        val x = 110f + i * 7 % 13
        val y = 51f + i * 3f
        drawLine(Color(0xFFFFE6B2), Offset(x, y), Offset(x + 22 - i, y), 1.3f)
    }
    shape(0xFFAD4341) {
        moveTo(0f, 58f); cubicTo(37f, 49f, 81f, 85f, 180f, 53f)
        lineTo(180f, 80f); lineTo(0f, 80f)
    }
    shape(0xFF75303D) {
        moveTo(0f, 63f); cubicTo(74f, 86f, 115f, 56f, 180f, 69f)
        lineTo(180f, 80f); lineTo(0f, 80f)
    }
    shape(0xFFFFF8E3) { moveTo(82f, 19f); lineTo(82f, 53f); lineTo(60f, 53f) }
    shape(0xFF903139) { moveTo(85f, 28f); lineTo(102f, 53f); lineTo(85f, 53f) }
    shape(0xFF4C2730) { moveTo(57f, 56f); lineTo(106f, 56f); lineTo(97f, 62f); lineTo(65f, 62f) }
}

private fun DrawScope.peaks() {
    sky(Color(0xFFDEDCFF), Color(0xFFB3A7EB))
    shape(0xFFFFFBE6) {
        moveTo(51f, 6f); cubicTo(31f, 4f, 30f, 36f, 54f, 32f)
        quadraticTo(62f, 30f, 63f, 22f); cubicTo(53f, 30f, 40f, 17f, 51f, 6f)
    }
    for ((x, y) in listOf(21f to 19f, 81f to 26f, 102f to 11f, 154f to 20f)) {
        shape(0xFFFFFFFF) {
            moveTo(x, y - 5); quadraticTo(x, y, x + 3.5f, y); quadraticTo(x, y, x, y + 5)
            quadraticTo(x, y, x - 3.5f, y); quadraticTo(x, y, x, y - 5)
        }
    }
    shape(0xFF9585D2) {
        moveTo(0f, 47f); lineTo(26f, 32f); lineTo(55f, 47f); lineTo(74f, 36f)
        lineTo(98f, 48f); lineTo(146f, 28f); lineTo(180f, 47f); lineTo(180f, 80f); lineTo(0f, 80f)
    }
    shape(0xFF6359AE) {
        moveTo(0f, 64f); lineTo(75f, 51f); lineTo(99f, 29f); lineTo(105f, 31f)
        lineTo(123f, 13f); lineTo(164f, 54f); lineTo(180f, 50f); lineTo(180f, 80f); lineTo(0f, 80f)
    }
    shape(0xFFF2E9FF) {
        moveTo(110f, 26f); lineTo(123f, 13f); lineTo(144f, 34f); lineTo(126f, 24f)
        lineTo(127f, 30f); lineTo(120f, 23f); lineTo(117f, 28f); lineTo(117f, 24f)
    }
    shape(0xFF443B81) {
        moveTo(0f, 39f); quadraticTo(56f, 48f, 84f, 64f); lineTo(153f, 80f); lineTo(0f, 80f)
    }
    shape(0xFF282858) {
        moveTo(0f, 71f); cubicTo(69f, 70f, 101f, 69f, 180f, 42f); lineTo(180f, 80f); lineTo(0f, 80f)
    }
    for ((x, h) in listOf(12f to 37f, 25f to 23f, 43f to 16f, 132f to 18f, 153f to 32f, 170f to 46f)) {
        val base = if (x < 90) 73f else 57f
        for (level in 0..2) {
            val y = base - h + level * h * .23f
            val radius = h * (.12f + .04f * level)
            shape(0xFF282858) { moveTo(x, y); lineTo(x + radius, y + h * .55f); lineTo(x - radius, y + h * .55f) }
        }
    }
}

@Composable
fun Sail(modifier: Modifier) {
    val tint = colors.primary
    Canvas(modifier) {
        scale(size.width / 50f, size.height / 50f, Offset.Zero) {
            drawPath(Path().apply { moveTo(23f, 2f); lineTo(23f, 32f); lineTo(3f, 32f) }, tint)
            drawPath(Path().apply { moveTo(27f, 9f); lineTo(47f, 32f); lineTo(27f, 32f) }, tint.copy(alpha = .65f))
            drawPath(Path().apply {
                moveTo(0f, 36f); lineTo(50f, 36f); lineTo(41f, 44f); lineTo(9f, 44f)
            }, tint)
        }
    }
}
