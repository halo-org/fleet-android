package org.halo.fleet.ui.trace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonElement
import org.halo.fleet.R
import java.text.NumberFormat

/** A JSON value as named values and lists, with more rows on request. */
@Composable
fun ValueView(value: JsonElement, modifier: Modifier = Modifier) {
    val reveals = remember(value) { mutableStateMapOf<String, Int>() }
    val shown = reveals.toMap()
    val node = remember(value, shown) { layoutValue(value, shown) }
    Column(modifier.fillMaxWidth()) {
        ValueNodeView(node) { path -> reveals[path] = (reveals[path] ?: 0) + 1 }
    }
}

@Composable
private fun ValueNodeView(node: ValueNode, onMore: (String) -> Unit) {
    when (node) {
        is ValueNode.Block -> ExcerptText(node.text, code = false, framed = true)
        is ValueNode.Json -> ExcerptText(node.text, code = true)
        is ValueNode.Plain -> Text(node.text, style = MaterialTheme.typography.bodyMedium)
        is ValueNode.Literal -> Literal(node.text)
        is ValueNode.Empty -> Text(
            stringResource(if (node.list) R.string.trace_outcome_empty_list else R.string.trace_outcome_empty),
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        is ValueNode.Items -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (item in node.values) {
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) { ValueNodeView(item, onMore) }
                }
            }
        }
        is ValueNode.Rows -> Rows(node, onMore)
    }
}

@Composable
private fun Rows(node: ValueNode.Rows, onMore: (String) -> Unit) {
    val rule = MaterialTheme.colorScheme.outlineVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in node.rows) {
            val name = row.name
            when {
                name != null && !row.block -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Name(name, Modifier.widthIn(max = 160.dp).padding(top = 1.dp))
                    Column(Modifier.weight(1f)) { ValueNodeView(row.value, onMore) }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (name != null) Name(name)
                    // Nested lists and records hang from a rule. Text has a frame of its own.
                    val nested = row.value is ValueNode.Rows
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (!nested) {
                                    Modifier
                                } else {
                                    Modifier
                                        .drawBehind {
                                            val width = 2.dp.toPx()
                                            drawLine(rule, Offset(width / 2, 0f), Offset(width / 2, size.height), width, StrokeCap.Round)
                                        }
                                        .padding(start = 12.dp)
                                },
                            ),
                    ) { ValueNodeView(row.value, onMore) }
                }
            }
        }
        if (node.left > 0) {
            TextButton(onClick = { onMore(node.path) }) {
                Text(stringResource(R.string.trace_show_more, NumberFormat.getIntegerInstance().format(node.left)))
            }
        }
    }
}

@Composable
private fun Name(name: String, modifier: Modifier = Modifier) {
    Text(name, modifier, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Literal(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium.monospace(), color = MaterialTheme.colorScheme.tertiary)
}

/**
 * Text as written, cut to an excerpt when it is long so that huge outputs
 * cost nothing until asked for. Copy controls give the whole text. [code]
 * sets it in a framed monospaced block, and [framed] frames prose too.
 */
@Composable
fun ExcerptText(text: String, code: Boolean, modifier: Modifier = Modifier, framed: Boolean = code) {
    var full by rememberSaveable(text.length) { mutableStateOf(false) }
    val shown = if (full || text.length <= EXCERPT_LENGTH) text else text.take(EXCERPT_LENGTH)
    val style = if (code) MaterialTheme.typography.bodySmall.monospace() else MaterialTheme.typography.bodyMedium
    Column(modifier.fillMaxWidth()) {
        if (framed) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                Text(shown, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = style)
            }
        } else {
            Text(shown, style = style)
        }
        if (shown.length < text.length) {
            TextButton(onClick = { full = true }) {
                Text(stringResource(R.string.trace_show_all_characters, NumberFormat.getIntegerInstance().format(text.length)))
            }
        }
    }
}

/** The style in the code face, without the letter spacing meant for proportional text. */
fun TextStyle.monospace(): TextStyle = copy(fontFamily = FontFamily.Monospace, letterSpacing = 0.sp)
