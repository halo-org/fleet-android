package org.halo.fleet.skills

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import org.halo.fleet.providers.validName
import org.halo.fleet.roles.pathSegment
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** A skill as `GET /skills` lists it. */
@Immutable
@Serializable
data class SkillSummary(val name: String, val version: String, val description: String = "")

/** A skill as `GET /skills/{name}` gives it, with its files in order of path. */
@Immutable
@Serializable
data class Skill(val name: String, val version: String, val description: String = "", val files: List<SkillFile> = emptyList())

@Immutable
@Serializable
data class SkillFile(val path: String, val size: Long)

/** The file every skill has, which holds its frontmatter and instructions. */
const val SKILL_FILE = "SKILL.md"

/** Whether Fleet takes [name] as a skill's name. */
fun skillNamed(name: String): Boolean = validName(name) && name.length <= MAX_NAME_LENGTH

/** Something about a skill or its files that keeps it from being written, said in [message]. */
class SkillProblem(message: String) : Exception(message)

/**
 * An address in Fleet's API of percent-encoded segments. `.` and `..`
 * segments would resolve to another address, so they are refused rather
 * than sent.
 */
private fun apiPath(vararg segments: String): String {
    if (segments.any { it == "." || it == ".." }) throw SkillProblem("Names and paths can’t have . or .. between slashes.")
    return segments.joinToString("/", prefix = "/") { pathSegment(it) }
}

fun skillPath(name: String): String = apiPath("skills", name)

fun filePath(name: String, path: String): String = apiPath("skills", name, *path.split('/').toTypedArray())

private val FRONTMATTER = Regex("^---\\r?\\n((?:[^\\n]*\\n)*?)---\\r?(?:\\n|\\z)")
private val NAME_LINE = Regex("^name:[ \\t]*(.*?)(?:[ \\t]+#.*)?\\s*$", RegexOption.MULTILINE)
private val QUOTED = Regex("^(['\"])(.*)\\1$")

/** What `SKILL.md` says after its frontmatter. */
fun instructions(text: String): String = FRONTMATTER.replaceFirst(text, "")

/** The `name` in the frontmatter of `SKILL.md`, from its line alone. Fleet checks the rest. */
fun skillName(text: String): String {
    val yaml = FRONTMATTER.find(text)?.groupValues?.get(1) ?: return ""
    val name = NAME_LINE.find(yaml)?.groupValues?.get(1) ?: return ""
    return QUOTED.replace(name, "$2")
}

/** A new skill's `SKILL.md`, with frontmatter to fill in. */
fun skillTemplate(name: String): String = "---\nname: $name\ndescription: \n---\n\n"

/** What a file holds, as it can be shown. */
@Immutable
sealed interface FileContent {
    data class Text(val text: String) : FileContent

    /** An image of the media [type] it is. */
    data class Image(val type: String) : FileContent

    data object Other : FileContent
}

/**
 * A file as the type of image it is, or as text when it is UTF-8. A small
 * image can also be UTF-8, so images are recognised first. A byte order
 * mark stays in the text.
 */
fun fileContent(bytes: ByteArray): FileContent {
    imageType(bytes)?.let { return FileContent.Image(it) }
    return utf8(bytes)?.let { FileContent.Text(it) } ?: FileContent.Other
}

/** [bytes] as text when they are UTF-8, or null. */
fun utf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (_: CharacterCodingException) {
    null
}

private fun imageType(bytes: ByteArray): String? {
    fun startsWith(at: Int, vararg prefix: Int) = prefix.withIndex().all { (index, byte) -> bytes.getOrNull(at + index)?.toInt()?.and(0xff) == byte }
    fun ascii(text: String, at: Int = 0) = startsWith(at, *text.map { it.code }.toIntArray())
    return when {
        startsWith(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) -> "image/png"
        startsWith(0, 0xff, 0xd8, 0xff) -> "image/jpeg"
        ascii("GIF87a") || ascii("GIF89a") -> "image/gif"
        ascii("RIFF") && ascii("WEBP", 8) -> "image/webp"
        else -> null
    }
}

/** Fleet's limits on a skill's files. */
object SkillLimits {
    const val MAX_FILES = 256
    const val MAX_FILE_BYTES = 10L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 40L * 1024 * 1024
}

private const val MAX_NAME_LENGTH = 64
