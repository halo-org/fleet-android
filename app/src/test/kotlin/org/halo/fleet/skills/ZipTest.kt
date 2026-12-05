package org.halo.fleet.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Fleet Web's zip.test.mjs: small archives built here, read as the import reads them. */
class ZipTest {

    /** An entry of [zip]: its path and text, deflated or stored, with general purpose [flags]. */
    private class Entry(val path: String, val text: String, val deflate: Boolean = false, val flags: Int = 0)

    /** A zip archive of [entries], with each header written by hand. */
    private fun zip(vararg entries: Entry): ByteArray {
        val locals = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        for (entry in entries) {
            val name = entry.path.encodeToByteArray()
            val content = entry.text.encodeToByteArray()
            val data = if (entry.deflate) deflateRaw(content) else content
            val crc = CRC32().apply { update(content) }.value.toInt()
            val method = if (entry.deflate) 8 else 0
            val offset = locals.size()
            locals.write(
                header(30) {
                    putInt(0, 0x04034b50).putShort(6, entry.flags.toShort()).putShort(8, method.toShort())
                    putInt(18, data.size).putInt(22, content.size).putShort(26, name.size.toShort())
                },
            )
            locals.write(name)
            locals.write(data)
            central.write(
                header(46) {
                    putInt(0, 0x02014b50).putShort(8, entry.flags.toShort()).putShort(10, method.toShort())
                    putInt(16, crc).putInt(20, data.size).putInt(24, content.size).putShort(28, name.size.toShort()).putInt(42, offset)
                },
            )
            central.write(name)
        }
        val end = header(22) {
            putInt(0, 0x06054b50).putShort(8, entries.size.toShort()).putShort(10, entries.size.toShort())
            putInt(12, central.size()).putInt(16, locals.size())
        }
        return locals.toByteArray() + central.toByteArray() + end
    }

    private fun header(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    private fun deflateRaw(content: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(content)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    private fun ByteArray.writeShort(at: Int, value: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putShort(at, value.toShort())

    private fun ByteArray.writeInt(at: Int, value: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putInt(at, value)

    private fun ByteArray.lastIndexOf(text: String): Int {
        val bytes = text.encodeToByteArray()
        return (size - bytes.size downTo 0).first { at -> bytes.indices.all { this[at + it] == bytes[it] } }
    }

    private fun text(files: List<ArchiveEntry>) = files.map { it.path to it.read().decodeToString() }

    private fun refusal(block: () -> Unit) = assertThrows(ZipProblem::class.java, block).message

    @Test
    fun `reads stored and deflated files, skipping folders`() {
        val script = "print(\"hi\")\n".repeat(50)
        val archive = zip(Entry("pdf/", ""), Entry("pdf/SKILL.md", "---\nname: pdf\n---\n"), Entry("pdf/scripts/extract.py", script, deflate = true))

        assertEquals(listOf("pdf/SKILL.md" to "---\nname: pdf\n---\n", "pdf/scripts/extract.py" to script), text(readZip(archive)))
    }

    @Test
    fun `refuses encrypted, ZIP64 and non-UTF-8 archives before reading them`() {
        assertEquals("Encrypted zip archives can’t be imported.", refusal { readZip(zip(Entry("SKILL.md", "x", flags = 1))) })

        val large = zip(Entry("SKILL.md", "x"))
        large.writeShort(large.size - 12, 0xffff)
        assertEquals("ZIP64 archives can’t be imported.", refusal { readZip(large) })

        val latin = zip(Entry("cafe.md", "x"))
        latin[latin.lastIndexOf("cafe") + 3] = 0xe9.toByte()
        assertEquals("The archive has a file name that is not UTF-8.", refusal { readZip(latin) })

        assertEquals("This file is not a zip archive.", refusal { readZip("not a zip".encodeToByteArray()) })
    }

    @Test
    fun `refuses other compression methods`() {
        val archive = zip(Entry("SKILL.md", "x"))
        archive.writeShort(archive.size - 22 - 46 - "SKILL.md".length + 10, 12)
        assertEquals("SKILL.md is compressed in a way that can’t be read. Use deflate or none.", refusal { readZip(archive) })
    }

    @Test
    fun `finds the directory past a comment that looks like its end`() {
        val archive = zip(Entry("SKILL.md", "x"))
        val comment = archive.copyOfRange(archive.size - 22, archive.size)
        archive.writeShort(archive.size - 2, comment.size)
        val file = readZip(archive + comment).single()
        assertEquals("x", file.read().decodeToString())
    }

    @Test
    fun `refuses changed or overlong contents when they are read`() {
        val changed = zip(Entry("SKILL.md", "text"))
        changed[30 + "SKILL.md".length] = 'T'.code.toByte()
        assertEquals("This zip archive is damaged.", refusal { readZip(changed).single().read() })

        val longer = zip(Entry("SKILL.md", "text ".repeat(100), deflate = true))
        longer.writeInt(longer.size - 22 - 46 - "SKILL.md".length + 24, 10)
        assertEquals("This zip archive is damaged.", refusal { readZip(longer).single().read() })
    }

    @Test
    fun `an archive's skill is read whole before anything is written`() {
        val archive = zip(
            Entry("__MACOSX/pdf/._SKILL.md", "metadata"),
            Entry("pdf/scripts/extract.py", "print(1)\n", deflate = true),
            Entry("pdf/SKILL.md", "---\nname: pdf\ndescription: Reads PDFs.\n---\n"),
        )
        val skill = archiveSkill(readZip(archive))
        assertEquals("pdf", skill.name)
        assertEquals(listOf("SKILL.md", "scripts/extract.py"), skill.files.map { it.path })

        // A damaged file after SKILL.md stops the import before SKILL.md is written.
        val content = zip(Entry("SKILL.md", "---\nname: pdf\n---\n"), Entry("notes.md", "notes"))
        val at = 30 + "SKILL.md".length + "---\nname: pdf\n---\n".length + 30 + "notes.md".length
        content[at] = 'N'.code.toByte()
        assertEquals("This zip archive is damaged.", refusal { archiveSkill(readZip(content)) })
    }
}
