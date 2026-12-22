package org.halo.fleet.homelab

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.min
import kotlin.random.Random

private val ink = Color(0xFF211935)
private val ivory = Color(0xFFFFF8DE)
private val mint = Color(0xFF65E7CB)
private val amber = Color(0xFFFFBD37)
private val coral = Color(0xFFFF7246)
private val lilac = Color(0xFFB496FF)

private fun DrawScope.shape(path: String, fill: Color, border: Float = 0f, line: Color = ink) {
    val outline = PathParser().parsePathString(path).toPath()
    if (fill != Color.Transparent) drawPath(outline, fill)
    if (border > 0) drawPath(outline, line, style = Stroke(border, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.line(path: String, width: Float = 3f, color: Color = ink) = shape(path, Color.Transparent, width, color)
private fun DrawScope.dot(x: Int, y: Int, r: Float, color: Color) = drawCircle(color, r, Offset(x.toFloat(), y.toFloat()))
private fun DrawScope.oval(x: Int, y: Int, width: Int, height: Int, color: Color) =
    drawOval(color, Offset(x.toFloat(), y.toFloat()), Size(width.toFloat(), height.toFloat()))
private fun DrawScope.glint(x: Int, y: Int, radius: Float, color: Color = ivory) {
    translate(x.toFloat(), y.toFloat()) {
        scale(radius / 10f, pivot = Offset.Zero) {
            shape("M0 -12 Q1 -2 9 0 Q1 2 0 12 Q-1 2 -9 0 Q-1 -2 0 -12Z", color)
        }
    }
}

private fun DrawScope.eye(x: Int, y: Int) {
    oval(x - 8, y - 13, 16, 26, ink)
    dot(x - 2, y - 7, 3.2f, Color.White)
    dot(x + 3, y + 6, 1.6f, Color(0xFF9970E7))
}

/** The same two portraits at pin, shortcut and landscape scale. Coordinates: 200 × 200. */
@Composable
fun Portrait(agent: Agent, modifier: Modifier, decorated: Boolean = false) {
    Canvas(modifier) {
        val unit = min(size.width, size.height) / 200f
        translate((size.width - unit * 200) / 2, (size.height - unit * 200) / 2) {
            scale(unit, pivot = Offset.Zero) {
                if (decorated) {
                    oval(35, 175, 132, 13, ink.copy(alpha = .12f))
                    glint(16, 66, 13f, if (agent == pip) coral else Color(0xFF684AD9))
                    glint(186, 42, 11f, ink)
                    glint(171, 24, 6f, Color.White)
                    dot(29, 38, 4f, ivory)
                    dot(183, 147, 4f, ivory)
                }
                if (agent == pip) rotate(-7f, Offset(100f, 100f)) { sun() }
                else rotate(7f, Offset(100f, 100f)) { squid() }
            }
        }
    }
}

private fun DrawScope.sun() {
    // Ribbon-tipped rays, golden face, padded headphones and a boom mic.
    repeat(12) { i ->
        rotate(15f + 30f * i, Offset(100f, 101f)) {
            shape("M80 49 L94 18 Q100 8 106 18 L121 50Z", coral, 4f)
            shape("M91 40 L100 22 L100 40Z", amber)
        }
    }
    dot(100, 101, 66f, ink)
    drawCircle(Brush.verticalGradient(listOf(Color(0xFFFFEB77), amber, Color(0xFFFF8E32)), 45f, 167f), 62f, Offset(100f, 101f))
    line("M56 73 Q76 39 118 50", 5f, ivory)
    line("M34 106 C23 -4 175 -7 166 103", 17f)
    line("M34 106 C23 -4 175 -7 166 103", 9f, Color(0xFF564978))
    line("M46 55 Q61 32 91 29", 3f, Color(0xFFBDB3F4))
    for (side in listOf(-1, 1)) {
        scale(side.toFloat(), 1f, Offset(100f, 100f)) {
            shape("M147 83 Q154 77 170 82 Q184 86 182 107 Q179 134 159 132 Q145 131 145 121Z", mint, 4.5f)
            shape("M146 80 C128 81 128 133 146 133 Q158 133 157 108 Q159 79 146 80Z", Color(0xFF453A68), 4f)
            line("M167 91 Q174 93 173 104", 4f, ivory)
        }
    }
    oval(60, 109, 19, 11, coral)
    oval(111, 109, 19, 11, coral)
    eye(78, 94); eye(114, 94)
    line("M71 73 Q75 69 82 71 M105 70 Q111 66 117 70", 3.5f)
    shape("M86 111 Q95 116 107 110 Q107 127 97 127 Q87 127 86 111Z", ink, 3f)
    shape("M90 121 Q95 117 103 121 Q98 130 90 121Z", Color(0xFFFF826D))
    line("M164 117 Q162 150 122 143", 5f)
    oval(102, 134, 28, 16, ink)
    line("M110 139 L117 139", 2.5f, Color(0xFF9286BF))
    glint(127, 62, 7f)
}

private fun DrawScope.squid() {
    shape("M42 116 C12 69 64 30 105 33 C170 34 173 97 153 122 Q157 141 173 132 C196 120 194 160 171 163 Q151 168 138 152 C170 191 112 191 106 161 C104 188 60 192 71 156 C49 188 10 161 22 144 Q26 136 35 143 Q54 150 42 116Z", lilac, 4.5f)
    shape("M47 113 Q90 144 150 118 Q148 125 155 132 Q149 140 134 134 Q102 151 72 137 Q62 145 47 141 Q51 131 47 113Z", Color(0xFF9471E5))
    oval(43, 106, 20, 10, Color(0xFFFF88A5)); oval(112, 106, 21, 10, Color(0xFFFF88A5))
    line("M52 96 L65 90 L54 85", 5f)
    eye(112, 91)
    line("M77 105 Q85 117 95 104", 4f)
    line("M100 72 Q111 65 119 71 M48 76 Q53 70 61 70", 3.5f)
    dot(134, 78, 5f, Color(0xFFDCD0FF)); dot(143, 88, 3f, ivory)
    // Mint beret and an oversized paintbrush tucked into a curl.
    rotate(13f, Offset(117f, 48f)) {
        line("M116 32 Q115 16 126 11", 8f)
        shape("M60 54 C52 41 67 23 111 23 C157 20 187 37 167 60 Q113 68 60 54Z", mint, 4f)
        shape("M68 48 Q115 40 161 54 L158 65 Q113 53 68 59Z", Color(0xFF27ABAC), 4f)
        line("M80 36 Q86 32 101 31", 4f, ivory)
    }
    rotate(24f, Offset(143f, 132f)) {
        shape("M136 98 L151 98 L147 163 Q144 173 140 163Z", amber, 3.5f)
        shape("M136 106 Q120 93 144 68 Q145 78 154 85 Q164 99 151 106Z", ink, 3f)
        shape("M134 91 Q135 83 143 75 Q148 84 154 90 Q154 96 149 92 Q146 90 144 96 Q138 97 134 91Z", coral)
        shape("M135 104 H152 V116 H135Z", ivory, 3f)
    }
    shape("M127 136 C146 118 163 130 154 143 Q146 153 133 150", lilac, 4f)
    line("M80 167 Q86 172 90 166 M48 154 L53 151", 4f, ivory)
}

/** A twilight valley drawn behind Pip, with a clear patch of sky to the left for the title. */
@Composable
fun Valley(modifier: Modifier) {
    Canvas(modifier) {
        scale(size.width / 410f, size.height / 340f, Offset.Zero) {
            drawRect(Brush.verticalGradient(0f to Color(0xFF10152C), .36f to Color(0xFF3D458F), .58f to Color(0xFF704988), .71f to Color(0xFFCC7797),
                .84f to Color(0xFFFFBC73), 1f to Color(0xFF10152C), endY = 340f), size = Size(410f, 340f))
            val random = Random(37)
            repeat(62) { dot(random.nextInt(410), random.nextInt(165), random.nextFloat() * 1.1f + .3f, ivory.copy(alpha = .68f)) }
            glint(188, 106, 6f); glint(381, 93, 5f); glint(352, 73, 2.5f); glint(153, 179, 4f)
            line("M207 71 l60 -28", .9f, ivory.copy(alpha = .55f)); dot(207, 71, 1.6f, ivory)
            line("M0 217 Q40 212 75 217 M132 240 Q184 233 260 240 M336 199 Q400 191 450 196", 2f, ivory.copy(alpha = .38f))
            shape("M0 227 L28 235 L63 257 L107 254 L153 275 L241 250 L300 262 L360 210 L410 198 V331 H0Z", Color(0xFF855482))
            shape("M0 242 L61 275 L130 287 L169 295 L233 276 L310 263 L410 222 V338 H0Z", Color(0xFF513E76))
            shape("M80 285 L330 285 L325 316 L146 330Z", Color(0xFFF69B86))
            repeat(28) { i ->
                val x = random.nextInt(137, 259).toFloat()
                drawLine(ivory.copy(alpha = .6f), Offset(x, 285f + i), Offset(x + random.nextInt(2, 18), 285f + i), .9f)
            }
            for (k in 0..1) {
                val color = if (k == 0) Color(0xFF302A55) else Color(0xFF10152C)
                val base = 302 + k * 31
                for (i in 0..102) {
                    val x = i * 4
                    val slope = kotlin.math.abs(180 - x) / 3
                    val y = base - slope + random.nextInt(12) - 14
                    translate(x.toFloat(), y.toFloat()) {
                        scale(1f, .5f + random.nextFloat(), Offset.Zero) {
                            shape("M0 -11 L4 1 H2 L6 8 H4 L9 16 H-9 L-4 8 H-6 L-2 1 H-4Z", color)
                        }
                        drawRect(color, Offset(-3f, 6f), Size(7f, (340 - y - 6).toFloat()))
                    }
                }
            }
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF10152C)), 308f, 340f), Offset(0f, 308f), Size(410f, 32f))
        }
    }
}
