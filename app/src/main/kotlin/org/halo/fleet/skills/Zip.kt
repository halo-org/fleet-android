package org.halo.fleet.skills

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** A zip archive that cannot be read, said in [message]. */
class ZipProblem(message: String) : Exception(message)

/** A file of a zip archive: its [path], the [size] it says it has, and [read] for its bytes. */
class ArchiveEntry(val path: String, val size: Long, private val reader: () -> ByteArray) {
    /**
     * The file's bytes, checked against its size and CRC-32.
     *
     * @throws ZipProblem when they do not match.
     */
    fun read(): ByteArray = reader()
}

/**
 * The files of a zip archive from its central directory. Entries may be
 * stored or deflated, and are checked as they are read. Encrypted and ZIP64
 * archives, and names that are not UTF-8, are refused.
 *
 * @throws ZipProblem when the archive cannot be read.
 */
fun readZip(bytes: ByteArray): List<ArchiveEntry> {
    val view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun u16(at: Int) = view.getShort(at).toInt() and 0xffff
    fun u32(at: Int) = view.getInt(at).toLong() and 0xffffffffL
    val end = findEnd(bytes.size, ::u16, ::u32)
    if (end < 0) throw ZipProblem("This file is not a zip archive.")
    val count = u16(end + 10)
    val directory = u32(end + 16)
    if (count == 0xffff || directory == MAX_U32 || (end >= 20 && u32(end - 20) == ZIP64_LOCATOR)) throw zip64()
    var offset = directory
    val files = ArrayList<ArchiveEntry>()
    repeat(count) {
        if (offset + 46 > bytes.size || u32(offset.toInt()) != ENTRY_SIGNATURE) throw damaged()
        val at = offset.toInt()
        val flags = u16(at + 8)
        val method = u16(at + 10)
        val crc = u32(at + 16)
        val compressed = u32(at + 20)
        val size = u32(at + 24)
        val nameLength = u16(at + 28)
        val local = u32(at + 42)
        val path = decodeName(bytes.slice(at + 46, at + 46 + nameLength))
        offset += 46L + nameLength + u16(at + 30) + u16(at + 32)
        if (path.endsWith('/')) return@repeat
        if (flags and 1 != 0) throw ZipProblem("Encrypted zip archives can’t be imported.")
        if (MAX_U32 in listOf(compressed, size, local)) throw zip64()
        if (method != STORED && method != DEFLATED) {
            throw ZipProblem("$path is compressed in a way that can’t be read. Use deflate or none.")
        }
        files += ArchiveEntry(path, size) {
            if (local + 30 > bytes.size || u32(local.toInt()) != LOCAL_SIGNATURE) throw damaged()
            val start = local + 30 + u16(local.toInt() + 26) + u16(local.toInt() + 28)
            if (start + compressed > bytes.size) throw damaged()
            val data = bytes.copyOfRange(start.toInt(), (start + compressed).toInt())
            val content = if (method == STORED) data else inflate(data, size)
            if (content.size.toLong() != size || crc32(content) != crc) throw damaged()
            content
        }
    }
    return files
}

/** Where the end of central directory record starts. Only its comment may follow it. */
private fun findEnd(length: Int, u16: (Int) -> Int, u32: (Int) -> Long): Int {
    val last = length - 22
    for (offset in last downTo maxOf(0, last - 0xffff)) {
        if (u32(offset) == END_SIGNATURE && offset + 22 + u16(offset + 20) == length) return offset
    }
    return -1
}

private fun ByteArray.slice(from: Int, to: Int): ByteArray = copyOfRange(minOf(from, size), minOf(to, size))

private fun decodeName(bytes: ByteArray): String = utf8(bytes) ?: throw ZipProblem("The archive has a file name that is not UTF-8.")

/** Inflates [data], stopping as soon as it holds more than the [size] it was said to have. */
private fun inflate(data: ByteArray, size: Long): ByteArray {
    val inflater = Inflater(true)
    try {
        // Raw deflate may need a byte past the end of its input to finish.
        inflater.setInput(data.copyOf(data.size + 1))
        val content = ByteArrayOutputStream()
        val chunk = ByteArray(CHUNK_BYTES)
        while (!inflater.finished()) {
            val read = inflater.inflate(chunk)
            if (read == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw damaged()
            if (content.size() + read > size) throw damaged()
            content.write(chunk, 0, read)
        }
        return content.toByteArray()
    } catch (_: DataFormatException) {
        throw damaged()
    } finally {
        inflater.end()
    }
}

private fun crc32(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

private fun zip64() = ZipProblem("ZIP64 archives can’t be imported.")

private fun damaged() = ZipProblem("This zip archive is damaged.")

private const val END_SIGNATURE = 0x06054b50L
private const val ZIP64_LOCATOR = 0x07064b50L
private const val ENTRY_SIGNATURE = 0x02014b50L
private const val LOCAL_SIGNATURE = 0x04034b50L
private const val MAX_U32 = 0xffffffffL
private const val STORED = 0
private const val DEFLATED = 8
private const val CHUNK_BYTES = 64 * 1024
