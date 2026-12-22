package org.halo.fleet.homelab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily.Companion.Monospace
import androidx.compose.ui.text.font.FontFamily.Companion.Serif
import androidx.compose.ui.text.font.FontWeight.Companion.Black
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.font.FontWeight.Companion.Medium
import androidx.compose.ui.text.font.FontWeight.Companion.Normal
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Masthead(home: Home, title: String) {
    val d = LocalDesign.current
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, top = 12.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, fontSize = if (d == Design.C) 24.sp else 31.sp,
            lineHeight = 38.sp, letterSpacing = (-1).sp, fontWeight = Bold, color = d.ink)
        IconButton(home.settings) { Glyph(R.drawable.ic_settings, "Settings", d.ink, 23) }
        Box(Modifier.size(48.dp).clip(CircleShape).background(d.accent).clickable(onClick = home.create), contentAlignment = Alignment.Center) {
            Glyph(R.drawable.ic_add, "New agent", d.paper, 26)
        }
    }
}

@Composable
private fun Kicker(text: String, tint: Color = LocalDesign.current.accent) {
    Text(text.uppercase(), Modifier.semantics { heading() }, fontWeight = Bold, letterSpacing = 1.7.sp, color = tint, fontSize = 12.sp, lineHeight = 17.sp)
}

@Composable
private fun Status(agent: Agent, color: Color, showTime: Boolean = true) {
    val busy = agent == pip
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                for (h in listOf(7, 13, 9)) Spacer(Modifier.width(2.5.dp).height(h.dp).background(color, CircleShape))
            }
        } else {
            Spacer(Modifier.size(8.dp).background(color, CircleShape))
        }
        Spacer(Modifier.width(7.dp))
        Text((if (busy) "Working" else "Ready") + if (showTime) " · ${agent.time}" else "", color = color, fontWeight = Medium, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun Arrow(color: Color) {
    Box(Modifier.rotate(45f)) { Glyph(R.drawable.ic_arrow_upward, tint = color, size = 22) }
}

@Composable
fun AgentLine(agent: Agent, open: (Agent) -> Unit) {
    val d = LocalDesign.current
    val editorial = d == Design.A
    Row(Modifier.fillMaxWidth().clickable { open(agent) }.padding(horizontal = 24.dp, vertical = if (editorial) 17.dp else 15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (d == Design.B && agent in tasks) {
            val (id, color) = when (agent) {
                tasks[0] -> R.drawable.ic_code to Color(0xFFDBE7FF)
                tasks[1] -> R.drawable.ic_photo_library to Color(0xFFFFE1DE)
                else -> R.drawable.ic_edit to Color(0xFFDBF5DE)
            }
            Box(Modifier.size(46.dp).background(color, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) { Glyph(id) }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(agent.name, fontFamily = if (editorial) Serif else null, color = d.ink,
                fontSize = if (editorial) 22.sp else 18.sp, lineHeight = 26.sp,
                letterSpacing = (-.4).sp, fontWeight = if (editorial) Normal else Medium)
            Text(agent.role, color = d.muted, fontSize = 14.sp, lineHeight = 19.sp)
        }
        Text(agent.time, Modifier.padding(start = 8.dp), color = d.muted, fontSize = 14.sp)
        if (d == Design.C) Glyph(R.drawable.ic_chevron_right, tint = d.muted, size = 18)
    }
}

@Composable
private fun Queue(home: Home) {
    val d = LocalDesign.current
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (d == Design.A) {
            Kicker("Ready queue")
            Spacer(Modifier.weight(1f))
            Kicker("0${home.queue.size}")
        } else {
            Text("Ready queue", Modifier.semantics { heading() }, color = d.ink, fontWeight = Bold, fontSize = 23.sp, letterSpacing = (-.6).sp)
            Spacer(Modifier.width(10.dp))
            Text("${home.queue.size}", Modifier.background(d.panel, CircleShape).padding(horizontal = 9.dp, vertical = 2.dp),
                color = d.accent, fontWeight = Bold, fontSize = 14.sp)
        }
    }
    if (home.queue.isEmpty()) Cleared(home) else home.queue.forEachIndexed { i, agent ->
        if (i > 0 || d == Design.A) HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = d.muted.copy(alpha = .22f))
        AgentLine(agent, home.open)
    }
}

@Composable
private fun Cleared(home: Home) {
    val d = LocalDesign.current
    Column(Modifier.fillMaxWidth().clickable { home.open(inky) }.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Unpinned queue clear", color = d.ink, fontSize = 21.sp, lineHeight = 28.sp, fontFamily = if (d == Design.A) Serif else null)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Inky is still ready", fontWeight = Medium, color = d.accent)
            Spacer(Modifier.width(6.dp)); Arrow(d.accent)
        }
    }
}

@Composable
fun ColumnScope.Editorial(home: Home) {
    val d = Design.A
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 23.dp, bottom = 23.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Agents", Modifier.weight(1f).semantics { heading() }, fontFamily = Serif, letterSpacing = (-2).sp,
            color = d.ink, fontSize = 49.sp, lineHeight = 59.sp)
        IconButton(home.settings) { Glyph(R.drawable.ic_settings, "Settings", d.muted) }
    }
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)).background(d.panel).padding(vertical = 7.dp)) {
        Row(Modifier.padding(start = 17.dp, top = 10.dp, bottom = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.rotate(34f)) { Glyph(R.drawable.ic_push_pin_filled, tint = d.accent, size = 18) }
            Spacer(Modifier.width(7.dp)); Kicker("Pinned")
        }
        for (agent in listOf(pip, inky)) {
            if (agent == inky) HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = d.accent.copy(alpha = .19f))
            Row(Modifier.fillMaxWidth().clickable { home.open(agent) }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(agent.name, fontFamily = Serif, fontSize = 25.sp, lineHeight = 32.sp, color = d.ink)
                    Text(agent.role, color = d.muted, fontSize = 14.sp, lineHeight = 21.sp)
                }
                Status(agent, if (agent == pip) d.accent else Color(0xFF93411C))
            }
        }
    }
    Spacer(Modifier.height(10.dp)); Queue(home)
    Spacer(Modifier.weight(1f))
    Button(home.create, Modifier.align(Alignment.End).padding(20.dp).heightIn(min = 54.dp), shape = RoundedCornerShape(18.dp)) {
        Glyph(R.drawable.ic_edit, tint = d.paper, size = 20)
        Spacer(Modifier.width(10.dp)); Text("New agent", fontSize = 16.sp)
    }
}

@Composable
fun Cast(home: Home) {
    val d = Design.B
    Masthead(home, "Agents")
    Row(Modifier.padding(start = 22.dp, top = 12.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(R.drawable.ic_push_pin_filled, tint = d.accent, size = 19)
        Spacer(Modifier.width(6.dp)); Kicker("Pinned")
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (agent in listOf(pip, inky)) {
            val lead = agent == pip
            val color = if (lead) Color(0xFFFFE6A5) else Color(0xFFE1DAFF)
            Column(Modifier.weight(1f).clip(RoundedCornerShape(30.dp)).background(color).clickable { home.open(agent) }
                .padding(top = 6.dp, bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Portrait(agent, Modifier.fillMaxWidth().aspectRatio(1.14f), decorated = true)
                Text(agent.name, color = d.ink, fontWeight = Black, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-.6).sp)
                Text(agent.role, color = d.ink, fontSize = 14.sp, lineHeight = 21.sp)
                Spacer(Modifier.height(12.dp))
                Box(Modifier.background(if (lead) Color.White.copy(alpha = .65f) else d.accent, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Status(agent, if (lead) d.ink else Color.White)
                }
            }
        }
    }
    Queue(home)
}

@Composable
fun Coordinator(home: Home) {
    val d = Design.C
    Box(Modifier.fillMaxWidth()) {
        Valley(Modifier.matchParentSize())
        val stack = LocalDensity.current.fontScale > 1.15f
        if (!stack) Portrait(pip, Modifier.align(Alignment.CenterEnd).padding(top = 36.dp).fillMaxWidth(.56f).aspectRatio(1f))
        Column {
            Masthead(home, "Agents")
            Column(Modifier.fillMaxWidth().clickable { home.open(pip) }.padding(start = 24.dp, top = 28.dp, bottom = 62.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(R.drawable.ic_push_pin_filled, "Pinned", Color.White, 15)
                    Spacer(Modifier.width(5.dp)); Kicker("Coordinator", Color.White)
                }
                Text("Pip", fontFamily = Serif, fontSize = 58.sp, lineHeight = 67.sp, letterSpacing = (-2).sp, color = d.ink)
                Status(pip, Color.White)
                if (stack) Portrait(pip, Modifier.size(160.dp))
                Spacer(Modifier.height(23.dp))
                Row(Modifier.background(d.ink, CircleShape).padding(horizontal = 18.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(R.drawable.ic_chat, tint = d.paper, size = 19)
                    Spacer(Modifier.width(9.dp)); Text("Open chat", fontWeight = Bold, fontSize = 15.sp, color = d.paper)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)).background(d.panel)
        .clickable { home.open(inky) }.padding(start = 10.dp, top = 12.dp, end = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Portrait(inky, Modifier.size(64.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(inky.name, color = d.ink, fontWeight = Bold, fontSize = 19.sp)
                Spacer(Modifier.width(6.dp)); Glyph(R.drawable.ic_push_pin_filled, "Pinned", d.muted, 15)
            }
            Text(inky.role, color = d.muted, fontSize = 14.sp)
        }
        Status(inky, d.accent)
    }
    Queue(home)

}
@Composable
fun ColumnScope.Triage(home: Home) {
    val d = Design.D
    Masthead(home, "Ready queue")
    val next = home.queue.firstOrNull()
    Column(Modifier.padding(horizontal = 22.dp, vertical = 14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(tasks.size) { i ->
                Spacer(Modifier.weight(1f).height(5.dp).background(when {
                    i == 0 && next != null -> d.accent
                    i < home.queue.size -> d.muted
                    else -> d.panel
                }, CircleShape))
            }
        }
        Row(Modifier.padding(top = 18.dp, bottom = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Kicker(when (home.queue.size) { 0 -> "Unpinned queue clear"; 1 -> "Last in queue"; else -> "Up next" }, d.muted)
            Text("${home.queue.size} left", fontFamily = Monospace, color = d.muted, fontSize = 13.sp)
        }
    }
    home.queue.drop(1).forEachIndexed { i, task ->
        Row(Modifier.fillMaxWidth().clickable { home.open(task) }.padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("0${i + 2}", fontFamily = Monospace, fontSize = 13.sp, color = d.muted)
            Spacer(Modifier.width(18.dp))
            Text(task.name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = Medium, color = d.ink)
            Text(task.time, color = d.muted, fontSize = 14.sp)
        }
    }
    Spacer(Modifier.weight(1f))
    if (next != null) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(32.dp))
            .background(d.accent).clickable { home.open(next) }.padding(22.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Kicker("01   /   Ready", d.paper)
                Spacer(Modifier.weight(1f))
                Canvas(Modifier.size(48.dp)) {
                    repeat(12) { i ->
                        rotate(i * 15f) {
                            drawLine(d.paper, Offset(center.x, 0f), Offset(center.x, size.height), 2.4.dp.toPx())
                        }
                    }
                }
            }
            Text(next.name, Modifier.fillMaxWidth(.87f), fontSize = 42.sp, lineHeight = 44.sp, letterSpacing = (-1.8).sp,
                fontWeight = Black, color = d.paper)
            Text("${next.role}  ·  ${next.time}", Modifier.padding(top = 10.dp), color = d.paper, fontWeight = Medium)
            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Open chat", color = d.paper, fontWeight = Bold)
                Spacer(Modifier.width(4.dp)); Arrow(d.paper)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (snooze in listOf(true, false)) {
                    val tint = if (snooze) d.paper else d.accent
                    val fill = if (snooze) d.paper.copy(alpha = .11f) else d.paper
                    Row(Modifier.weight(1f).clip(CircleShape).background(fill).clickable { home.move(next, snooze) }
                        .heightIn(min = 56.dp).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        Glyph(if (snooze) R.drawable.ic_snooze else R.drawable.ic_check, tint = tint, size = 21)
                        Spacer(Modifier.width(7.dp))
                        Text(if (snooze) "Snooze 1h" else "Settle", color = tint, fontWeight = Bold, fontSize = 16.sp)
                    }
                }
            }
        }
    } else {
        Column(Modifier.padding(14.dp).fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(d.accent)
            .clickable { home.open(inky) }.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(R.drawable.ic_push_pin_filled, tint = d.paper, size = 18)
                Spacer(Modifier.width(6.dp)); Kicker("Still ready", d.paper)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(inky.name, color = d.paper, fontSize = 42.sp, fontWeight = Black, lineHeight = 50.sp)
                    Text("${inky.role}  ·  ${inky.time}", color = d.paper)
                }
                Portrait(inky, Modifier.fillMaxWidth(.42f).aspectRatio(1f), decorated = true)
            }
            Row(Modifier.background(d.paper, CircleShape).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Open chat", color = d.accent, fontWeight = Bold)
                Spacer(Modifier.width(6.dp)); Arrow(d.accent)
            }
        }
    }
    Row(Modifier.padding(start = 22.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(R.drawable.ic_push_pin_filled, tint = d.muted, size = 16)
        Spacer(Modifier.width(6.dp)); Kicker("Pinned", d.muted)
    }
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (agent in listOf(pip, inky)) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(d.panel).clickable { home.open(agent) }
                .padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Portrait(agent, Modifier.size(42.dp))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(agent.name, fontWeight = Bold, color = d.ink, fontSize = 18.sp)
                    Status(agent, if (agent == pip) d.muted else d.accent, showTime = false)
                }
            }
        }
    }
}
