package org.halo.fleet.ui.destinations

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.R
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Still frames only. Unlike Fleet pins, these shortcuts survive settling. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel7)
class DestinationsScreenshotTest {
    @Test fun inbox() = capture("inbox", results)
    @Test fun zero() = capture("zero", emptyList())

    private fun capture(state: String, pending: List<Result>) {
        captureRoboImage("src/test/screenshots/destinations_$state.png") {
            FleetTheme(fleetColorScheme(dark = false)) { Home(pending) }
        }
    }
}

private data class Result(val agent: String, val title: String, val detail: String, val age: String)

private val results = listOf(
    Result("Scout", "Compare train routes", "3 options found", "2m"),
    Result("Pip", "Review the launch email", "Draft ready", "8m"),
    Result("Iris", "Check overnight builds", "2 failures traced", "24m"),
    Result("Reed", "Sort interview notes", "5 themes found", "1h"),
)

internal val Paper = Color(0xFFFFFAF0)
internal val Ink = Color(0xFF102F36)
private val Muted = Color(0xFF596B6A)
private val Rule = Color(0xFFDADDD2)
private val Mist = Color(0xFFBAD7CF)
private val Gold = Color(0xFFFFCC70)

@Composable
private fun Home(pending: List<Result>) {
    val mail = pending.any { it.agent == "Pip" }
    Column(Modifier.fillMaxSize().background(Paper)) {
        Column(Modifier.weight(1f).padding(horizontal = 24.dp)) {
            Masthead(pending.size)
            if (pending.isEmpty()) {
                AllClear()
            } else {
                pending.forEachIndexed { index, result ->
                    if (index > 0) HorizontalDivider(Modifier.padding(start = 56.dp), 0.65.dp, Rule)
                    Task(result)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(323.dp)) {
            Harbor(mail)
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)) {
                Shortcut("Pip", if (mail) "In inbox" else "Settled")
                Shortcut("Otto", "Working")
            }
        }
        Navigation()
    }
}

@Composable
private fun Masthead(count: Int) {
    Row(Modifier.fillMaxWidth().height(68.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(25.dp)) { art(24, 24) { sails(Ink) } }
        Spacer(Modifier.width(7.dp))
        Text("Fleet", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
        Spacer(Modifier.weight(1f))
        Icon(painterResource(R.drawable.ic_settings), "Settings", tint = Ink)
    }
    Row(Modifier.fillMaxWidth().height(87.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Inbox", color = Ink, fontFamily = FontFamily.Serif, fontSize = 47.sp, letterSpacing = (-2).sp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(28.dp).background(if (count > 0) Color(0xFFFFDECB) else Rule, CircleShape), contentAlignment = Alignment.Center) {
            Text(count.toString(), color = if (count > 0) Color(0xFFA0371E) else Muted, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.background(Ink, CircleShape).height(44.dp).padding(start = 14.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(21.dp), tint = Paper)
            Text("New agent", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
    HorizontalDivider(thickness = 1.dp, color = Ink)
}

@Composable
private fun Task(result: Result) {
    Row(Modifier.fillMaxWidth().height(84.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(40.dp)) { art(40, 40) { portrait(result.agent) } }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(result.title, Modifier.weight(1f), color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.35).sp)
                Text(result.age, color = Muted, fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (result.agent == "Pip") {
                    Pin(Muted)
                    Spacer(Modifier.width(4.dp))
                }
                Text("${result.agent}  ·  ${result.detail}", color = Muted, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun AllClear() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Canvas(Modifier.width(230.dp).height(108.dp)) { art(230, 108) { paperPlane() } }
        Text("All caught up", color = Ink, fontFamily = FontFamily.Serif, fontSize = 29.sp, letterSpacing = (-0.8).sp)
        Spacer(Modifier.height(6.dp))
        Text("Nothing waiting for you.", color = Muted, fontSize = 16.sp)
    }
}

@Composable
private fun Pin(color: Color) {
    Icon(painterResource(R.drawable.ic_push_pin_filled), "Pinned", Modifier.size(15.dp).rotate(32f), tint = color)
}

@Composable
private fun RowScope.Shortcut(name: String, status: String) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pin(Mist)
            Text(name, color = Paper, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.35).sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when (status) {
                "Working" -> Canvas(Modifier.size(14.dp)) { art(14, 14) { activity(Gold) } }
                "Settled" -> Icon(painterResource(R.drawable.ic_check), null, Modifier.size(15.dp), tint = Mist)
                else -> Box(Modifier.size(8.dp).background(Color(0xFFFF8962), CircleShape))
            }
            Text(status, color = if (status == "Working") Gold else Mist, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Navigation() {
    Column(Modifier.background(Ink)) {
        HorizontalDivider(Modifier.padding(horizontal = 20.dp), 0.65.dp, Mist.copy(alpha = 0.25f))
        Row(Modifier.fillMaxWidth().height(85.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Destination("Inbox", R.drawable.ic_inbox, selected = true)
            Destination("Working", R.drawable.ic_autorenew, count = 1)
            Destination("Snoozed", R.drawable.ic_snooze, count = 2)
            Destination("Settled", R.drawable.ic_archive)
        }
    }
}

@Composable
private fun RowScope.Destination(name: String, icon: Int, count: Int? = null, selected: Boolean = false) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.width(62.dp).height(32.dp).background(if (selected) Mist else Color.Transparent, CircleShape)) {
            Icon(painterResource(icon), null, Modifier.align(Alignment.Center), tint = if (selected) Ink else Mist)
            if (count != null) {
                Box(Modifier.align(Alignment.TopEnd).size(16.dp).background(if (name == "Working") Gold else Mist, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$count", fontSize = 11.sp, color = Ink, fontWeight = FontWeight.Bold, lineHeight = 12.sp)
                }
            }
        }
        Text(name, color = if (selected) Paper else Mist, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
