package org.halo.fleet.ui.trace

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.ToolOutput
import org.halo.fleet.ui.conversation.GalleryItem
import org.halo.fleet.ui.conversation.audioFiles
import org.halo.fleet.ui.conversation.galleryItems
import org.halo.fleet.ui.conversation.isMedia

/** What a section of a row's details is about. */
enum class SectionKind {
    Arguments, ArgumentsGenerating, Detached, DetachedError, DetachedStructuredOutput, Result, Error, StructuredOutput, Content,
}

/** Fixed wording in place of content. */
enum class SectionNote {
    ArgumentsNotLoaded, WaitingForArguments, NoOutput, Running, Stopping, ResultUnavailable,
    ProviderRunning, ProviderNoContent,
}

/** A section's content: named values, text as written, prose, or a note. */
@Immutable
sealed interface SectionBody {
    data class Value(val value: JsonElement) : SectionBody

    data class Code(val text: String) : SectionBody

    data class Prose(val text: String) : SectionBody

    data class Note(val note: SectionNote) : SectionBody

    /** The row's own note, such as “Turn completed”. */
    data class RowSummary(val row: TraceRow) : SectionBody

    data object None : SectionBody
}

/**
 * A section of a row's details. [copy] is the full content to copy, made only
 * when it is copied, or null when there is nothing to copy.
 */
@Immutable
class DetailSection(
    val kind: SectionKind,
    val body: SectionBody,
    copy: (() -> String)? = null,
    val gallery: List<GalleryItem> = emptyList(),
    val audio: List<ContentBlock.Attachment> = emptyList(),
) {
    val copy: Lazy<String>? = copy?.let(::lazy)
}

/** The sections of a row's details, as Fleet Web's trace-render.js builds them. */
fun detailSections(row: TraceRow): List<DetailSection> {
    val call = row.call
    if (row.kind == TraceKind.Tool && call != null) {
        val sections = ArrayList<DetailSection>()
        val kind = if (row.status == TraceStatus.Generating) SectionKind.ArgumentsGenerating else SectionKind.Arguments
        sections += when (val input = call.input) {
            CallInput.NotLoaded -> DetailSection(kind, SectionBody.Note(SectionNote.ArgumentsNotLoaded))
            is CallInput.Streaming ->
                if (input.text.isEmpty()) {
                    DetailSection(kind, SectionBody.Note(SectionNote.WaitingForArguments))
                } else {
                    DetailSection(kind, SectionBody.Code(input.text), copy = { input.text })
                }
            is CallInput.Arguments -> DetailSection(kind, SectionBody.Value(input.value), copy = { prettyJson(input.value) })
        }
        (row.detach?.payload as? EventPayload.ToolCallDetached)?.output?.let { detached ->
            val kind = if (detached.isError) SectionKind.DetachedError else SectionKind.Detached
            sections += outputSections(detached, kind, SectionKind.DetachedStructuredOutput)
        }
        val output = (row.result?.payload as? EventPayload.ToolResult)?.output
        if (output != null) {
            sections += outputSections(output, if (output.isError) SectionKind.Error else SectionKind.Result, SectionKind.StructuredOutput)
        } else if (row.status != TraceStatus.Generating) {
            val note = when (row.status) {
                TraceStatus.Pending -> SectionNote.Running
                TraceStatus.Stopping -> SectionNote.Stopping
                else -> SectionNote.ResultUnavailable
            }
            sections += DetailSection(SectionKind.Result, SectionBody.Note(note))
        }
        return sections
    }
    val section = when (row.kind) {
        TraceKind.Input -> {
            val content = (row.event?.payload as? EventPayload.Input)?.content.orEmpty()
            val text = contentText(content.filterNot { it.isMedia })
            DetailSection(SectionKind.Content, if (text.isEmpty()) SectionBody.None else SectionBody.Prose(text), text.ifEmpty { null }?.let { found -> { found } }, galleryItems(content), audioFiles(content))
        }
        TraceKind.ProviderTool -> when {
            row.text.isNotEmpty() -> DetailSection(SectionKind.Content, SectionBody.Code(row.text), copy = { row.text })
            else -> DetailSection(SectionKind.Content, SectionBody.Note(if (row.streaming) SectionNote.ProviderRunning else SectionNote.ProviderNoContent))
        }
        TraceKind.Text, TraceKind.Reasoning ->
            if (row.text.isNotEmpty()) {
                DetailSection(SectionKind.Content, SectionBody.Prose(row.text), copy = { row.text })
            } else {
                DetailSection(SectionKind.Content, SectionBody.RowSummary(row))
            }
        TraceKind.Unknown -> DetailSection(SectionKind.Content, SectionBody.Code(row.text), copy = { row.text })
        TraceKind.Compaction, TraceKind.TurnEnd, TraceKind.Tool -> DetailSection(SectionKind.Content, SectionBody.RowSummary(row))
    }
    return listOf(section)
}

/** A tool's output as text and attachments, then any structured output. */
private fun outputSections(output: ToolOutput, kind: SectionKind, structuredKind: SectionKind): List<DetailSection> {
    val sections = ArrayList<DetailSection>()
    val gallery = galleryItems(output.content)
    val audio = audioFiles(output.content)
    val text = contentText(output.content.filterNot { it.isMedia })
    val structured = output.structuredContent?.takeUnless { it is JsonNull }
    if (text.isNotEmpty() || gallery.isNotEmpty() || audio.isNotEmpty() || structured == null) {
        val body = when {
            text.isNotEmpty() -> SectionBody.Code(text)
            gallery.isNotEmpty() || audio.isNotEmpty() -> SectionBody.None
            else -> SectionBody.Note(SectionNote.NoOutput)
        }
        sections += DetailSection(kind, body, copy = text.ifEmpty { null }?.let { found -> { found } }, gallery = gallery, audio = audio)
    }
    if (structured != null) {
        sections += DetailSection(structuredKind, SectionBody.Value(structured), copy = { prettyJson(structured) })
    }
    return sections
}

/** The events a row stands for, as received. */
fun TraceRow.rawEvents(): List<Event> = listOfNotNull(event, detach, result)

/** Raw events as pretty JSON: the event itself, or a list of them. */
fun rawEventsJson(events: List<Event>): String =
    prettyJson(events.singleOrNull()?.raw ?: JsonArray(events.map { it.raw }))

private fun prettyJson(value: JsonElement): String = PrettyJson.encodeToString(JsonElement.serializer(), value)
