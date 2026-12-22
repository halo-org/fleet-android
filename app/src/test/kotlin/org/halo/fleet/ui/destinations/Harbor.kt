package org.halo.fleet.ui.destinations

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.random.Random

internal fun DrawScope.art(w: Int, h: Int, block: DrawScope.() -> Unit) =
    scale(size.width / w, size.height / h, Offset.Zero, block)

private fun DrawScope.cut(color: Color, path: String) =
    drawPath(PathParser().parsePathString(path).toPath(), color)

private fun DrawScope.line(color: Color, width: Float, path: String, effect: PathEffect? = null) =
    drawPath(PathParser().parsePathString(path).toPath(), color, style = Stroke(width, cap = StrokeCap.Round, pathEffect = effect))

private fun DrawScope.dot(color: Color, x: Int, y: Int, r: Float) =
    drawCircle(color, r, Offset(x.toFloat(), y.toFloat()))

private val Berry = Color(0xFFE84825)
private val Honey = Color(0xFFFFB635)
private val Cream = Color(0xFFFFF2CD)
private val Blue = Color(0xFF23496A)
private val Midnight = Color(0xFF142B43)
private val Pine = Color(0xFF20575A)
private val Foam = Color(0xFFFFF3CC)

internal fun DrawScope.sails(color: Color) {
    cut(color, "M1 17 L11 1 V17 Z M13 6 L23 17 H13 Z M0 19 H24 L21 22 H4 Z")
}

internal fun DrawScope.activity(color: Color) {
    line(color, 2.3f, "M2 5V9 M7 2V12 M12 4V10")
}

internal fun DrawScope.portrait(agent: String) {
    when (agent) {
        "Scout" -> repeat(4) {
            rotate(it * 90f, Offset(20f, 20f)) {
                cut(if (it % 2 == 0) Pine else Color(0xFF269384), "M20 20 H1 L20 1Z")
            }
        }
        "Pip" -> translate(-3f, 7f) { scale(0.48f, Offset.Zero) { pipHead(true) } }
        "Iris" -> repeat(6) {
            rotate(30f * it, Offset(20f, 20f)) {
                line(Color(0xFF7865A1), 5.6f, "M20 4V36")
            }
        }
        "Reed" -> repeat(3) {
            translate(0f, 8f * it) {
                cut(Color(0xFFD89219), "M2 13 L20 3 L38 13 V20 L20 10 L2 20Z")
            }
        }
    }
}

internal fun DrawScope.paperPlane() {
    line(Pine, 1.6f, "M10 81 C53 95 103 39 75 40 C49 41 75 109 135 55", PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
    cut(Berry, "M114 42 L205 10 L173 78 L150 57 L138 72 L136 51Z")
    cut(Color(0xFFFF865A), "M114 42 L205 10 L136 51Z")
    cut(Color(0xFFB13A2B), "M136 51 L205 10 L146 55 L138 72Z")
    cut(Paper, "M136 51 L205 10 L146 55Z")
    cut(Honey, "M71 2 Q72 14 81 14 Q72 15 71 26 Q70 15 61 14 Q70 14 71 2 M206 64 Q207 73 214 73 Q207 74 206 83 Q205 74 198 73 Q205 73 206 64")
}

@Composable
internal fun Harbor(mail: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        art(412, 323) {
            headlands()
            water()
            shore()
            translate(58f, 141f) { pip(mail) }
            translate(259f, 135f) { otto() }
            // A little tooth in the ink, fading back to the page and the navigation bar.
            val noise = Random(72)
            for (color in listOf(Midnight, Color.White)) {
                val grain = List(55000) { Offset(noise.nextFloat() * 412, noise.nextFloat() * 270) }
                val wash = Brush.verticalGradient(
                    0f to Color.Transparent, 0.29f to color, 0.8f to color, 1f to Color.Transparent,
                    endY = 270f,
                )
                drawPoints(grain, PointMode.Points, wash, strokeWidth = 0.55f, alpha = 0.08f)
            }
        }
    }
}

private fun DrawScope.headlands() {
    drawRect(Brush.verticalGradient(listOf(Paper, Color(0xFFFFE7BD), Color(0xFFFFC590)), 12f, 140f), size = Size(412f, 143f))
    dot(Color(0xFFFF7549), 204, 104, 36f)
    cut(Paper, "M0 59 Q14 57 26 59 C30 37 68 33 75 58 Q97 50 107 67 H0 Z M263 88 Q278 81 291 82 Q305 60 325 78 Q354 50 376 80 Q390 71 412 77 V88Z")
    line(Paper, 2f, "M92 75H139 M157 108H185 M146 108H151 M225 96H273 M278 96H298 M365 97H410")
    // Gulls over the channel.
    line(Ink, 1.9f, "M245 48 Q253 47 257 53 Q259 46 267 44 M274 29 Q279 27 283 31 Q284 26 290 24 M282 59 Q287 57 290 61 Q292 56 296 56")
    cut(Color(0xFFDF9876), "M0 83 Q63 86 102 108 L131 113 L176 135 L246 140 L275 124 L297 119 Q355 87 412 90 V143 H0Z")
    cut(Color(0xFF73968D), "M0 93 L29 99 L55 96 L93 113 L121 119 L139 130 L180 141 L248 142 L278 131 L302 113 L330 111 L379 93 L412 96 V145 H0Z")
    // The striped light at the mouth of the harbor.
    cut(Cream, "M47 72 H59 L63 116 H43 Z")
    cut(Berry, "M45 71 L53 65 L61 71 Z M46 87 H60 L61 97 H45 Z")
    line(Ink, 1.5f, "M53 65 V62 M48 71 V78 H58 V71 M45 78 H61 M53 92V95 M53 103V108")
    dot(Honey, 53, 75, 2f)
    cut(Color(0xFF417979), "M0 110 L24 113 L39 107 L60 109 L74 118 L82 117 L107 133 L143 140 L159 148 H0Z M276 145 L304 134 L341 129 L369 115 L412 102 V149Z")
    for (x in listOf(9, 16, 23, 29, 376, 383, 392, 401, 411)) {
        val y = if (x < 40) 116f else 116f - (x - 376) * 0.3f
        translate(x.toFloat(), y) { scale(1f, 0.6f + (x % 5) * 0.14f, Offset.Zero) { cut(Color(0xFF417979), "M-6 0 L0 -24 L6 0Z") } }
    }
}

private fun DrawScope.water() {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF88CCC0), Color(0xFF308587), Pine), 140f, 254f), Offset(0f, 140f), Size(412f, 142f))
    cut(Color(0xFF417979), "M0 133 L117 135 L164 143 L113 145 L101 150 H0 Z M412 134 H312 L251 142 L282 144 L279 147 H412Z")
    val random = Random(14)
    repeat(72) {
        val x = random.nextInt(412).toFloat()
        val y = 145f + random.nextInt(80)
        drawLine(Foam.copy(alpha = 0.45f), Offset(x, y), Offset(x + random.nextInt(4, 32), y), 0.5f + random.nextFloat())
    }
    repeat(32) {
        val x = 177f + random.nextInt(36)
        val y = 141f + it * 2.4f
        drawLine(Foam.copy(alpha = 1f - it * 0.024f), Offset(x, y), Offset(x + random.nextInt(6, 35), y), 1.8f)
    }
    translate(211f, 155f) {
        scale(1.18f, Offset.Zero) {
            sails(Foam)
            cut(Berry, "M13 6 L23 17 H13Z")
            cut(Midnight, "M0 19 H24 L21 22 H4Z")
        }
    }
    line(Foam, 1.4f, "M220 183 H255 M223 187 H234 M152 159 H174 M41 183H70 M342 167H362")
    cut(Pine, "M0 153 L23 157 L30 166 L60 176 L67 185 L0 183 Z M412 159 L377 178 L353 183 L412 185Z")
}

private fun DrawScope.shore() {
    cut(Pine, "M0 187 Q31 201 68 201 Q154 203 181 241 L232 243 Q249 210 333 204 Q372 201 412 183 V300 H0Z")
    cut(Ink, "M0 207 C58 222 116 201 159 226 Q206 259 251 226 C291 204 347 216 412 202 V323 H0Z")
    for (right in listOf(false, true)) {
        translate(if (right) 412f else 0f, if (right) -7f else 0f) {
            scale(if (right) -1f else 1f, 1f, Offset.Zero) {
                cut(Ink, "M0 173 Q15 181 18 204 Q17 177 31 169 Q35 188 23 204 Q30 191 49 186 Q45 201 32 208 L0 212Z")
                cut(Color(0xFF439586), "M0 219 L0 189 Q9 191 11 203 Q16 187 20 188 L16 210 Q27 193 41 196 Q39 201 25 211 Q42 206 48 211 L18 222Z")
                line(Color(0xFF85B59A), 1.5f, "M22 225 Q27 205 37 184 M32 227 L41 202 M19 221 L7 179")
                dot(Honey, 37, 184, 4f)
                dot(Berry, 41, 202, 3.5f)
                dot(Honey, 7, 179, 3.5f)
                cut(Ink, "M0 206 Q11 206 22 219 Q37 212 59 222 H0Z")
                line(Pine, 2.4f, "M12 239 l6 2 M20 233 l4 3 M36 244 l9 -2 M55 231 l4 -1 M159 249 l5 3 M171 258 l5 1")
            }
        }
    }
}

private fun DrawScope.pipHead(awake: Boolean) {
    dot(Berry, 43, 29, 32f)
    cut(Honey, "M70 23 L89 32 L69 38Z")
    cut(Color(0xFFBD3922), "M70 32 H89 L69 38Z")
    if (awake) {
        dot(Midnight, 57, 25, 4.6f)
        dot(Paper, 58, 23, 1.4f)
    } else {
        line(Midnight, 3f, "M51 26 Q56 32 62 26")
    }
    drawOval(Color(0xFFFF8664), Offset(37f, 32f), Size(13f, 7f))
    // Letter carrier's cap, tipped forward.
    rotate(-12f, Offset(36f, 6f)) {
        cut(Blue, "M13 7 Q-2 -9 21 -13 Q41 -17 55 -9 L53 6Z")
        cut(Midnight, "M12 2 H60 Q81 5 62 10 H13Z")
        line(Honey, 1.6f, "M14 3 H53")
        dot(Honey, 43, -4, 4.4f)
    }
}

private fun DrawScope.pip(mail: Boolean) {
    line(Honey, 4.5f, "M33 61 V77 H41 M57 59 V77 H65")
    cut(Color(0xFFB53324), "M20 46 L-9 33 L-7 50 L3 55 L-7 59 Q6 68 25 63Z")
    translate(0f, if (mail) 0f else 4f) {
        cut(Berry, "M11 22 Q10 49 3 55 Q13 75 53 70 C75 68 81 52 74 27Z")
        pipHead(mail)
        cut(Cream, "M73 38 Q44 37 39 70 Q85 75 73 38Z")
        if (mail) {
            rotate(-9f, Offset(66f, 56f)) {
                cut(Paper, "M42 43 H90 V73 H42Z")
                cut(Color(0xFFE9D8B3), "M42 73 L66 52 L90 73Z")
                line(Blue, 1.6f, "M42 43 L66 60 L90 43")
                dot(Berry, 66, 60, 4f)
            }
            cut(Color(0xFFB53324), "M16 44 Q24 35 43 49 Q64 63 41 65 Q9 65 16 44Z")
            line(Berry, 2f, "M29 56 L38 60")
        } else {
            cut(Color(0xFFB53324), "M8 53 Q40 25 44 50 Q43 67 8 53Z")
            line(Berry, 2f, "M18 52 L28 54 M29 49 L36 49")
        }
    }
}

private fun DrawScope.otto() {
    // Tail and body.
    line(Blue, 11f, "M73 82 Q104 88 100 59 Q99 51 95 53")
    line(Midnight, 6f, "M93 75 L101 79 M95 65 L105 66")
    cut(Midnight, "M29 48 Q59 34 75 47 L89 85 H20Z")
    cut(Blue, "M23 26 L22 1 L41 13 Q52 8 64 13 L82 2 L81 25 Q93 64 53 64 Q10 65 23 26Z")
    cut(Color(0xFFFF9378), "M26 10 L35 17 L27 21Z M70 17 L79 10 L78 21Z")
    // Watch cap.
    rotate(9f, Offset(52f, 12f)) {
        dot(Honey, 54, -6, 6f)
        cut(Honey, "M33 14 Q34 -3 53 -3 Q71 -3 72 15Z")
        line(Color(0xFFD97923), 1.5f, "M42 4 L41 10 M49 2 V10 M57 2 V10 M64 4 L65 10")
        line(Color(0xFFEF8623), 9f, "M33 15 H72")
        line(Cream, 3f, "M61 12 V18")
    }
    // Round spectacles, whiskers and nose.
    line(Midnight, 1.6f, "M10 40 L26 44 M12 51 L26 49 M73 44 L93 38 M75 49 L88 52")
    for (x in listOf(34, 62)) {
        dot(Midnight, x, 37, 10.2f)
        drawCircle(Cream, 10f, Offset(x.toFloat(), 37f), style = Stroke(2f))
        drawOval(Honey, Offset(x - 4f, 34f), Size(5f, 8f))
    }
    line(Cream, 2f, "M44 36 Q48 34 52 36 M72 36 L81 32")
    cut(Color(0xFFFFA388), "M44 43 H52 L48 47Z")
    line(Cream, 1.4f, "M42 49 Q45 52 48 47 Q51 52 54 49")
    // A paw at the keyboard.
    cut(Blue, "M69 60 Q86 60 81 81 H57 Q53 74 67 71Z")
    line(Midnight, 1.5f, "M66 80 L67 76 M72 80 L73 76")
    cut(Color(0xFF97D4D1), "M-4 55 H44 L53 83 H5Z")
    line(Color(0xFFD1ECE0), 4f, "M6 84 H75")
    translate(16f, 61f) { scale(0.58f, Offset.Zero) { sails(Blue) } }
}
