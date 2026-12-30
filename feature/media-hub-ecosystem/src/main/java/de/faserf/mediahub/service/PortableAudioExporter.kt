// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin helpers for portable offline music export:
 * - Atomic `.lrc` sidecar + ID3v2.3 `USLT` / FLAC `LYRICS` Vorbis comment embedding.
 * - Minimal DASH-ISOBMFF `mdat` payload concatenation into a standalone `.flac` container.
 */
object PortableAudioExporter {
    private val FLAC_MAGIC = byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte())

    /** Writes a synchronized `.lrc` sidecar atomically alongside an exported audio file. */
    fun writeLrcSidecar(audioFile: File, lines: List<Pair<Long, String>>): File {
        val target = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
        val tmp = File(audioFile.parentFile, "${target.name}.tmp")
        val content = buildLrcText(lines)
        tmp.writeText(content, Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return target
    }

    fun buildLrcText(lines: List<Pair<Long, String>>): String =
        lines.sortedBy { it.first }.joinToString("\n") { (ms, text) ->
            val safe = ms.coerceAtLeast(0L)
            val min = safe / 60_000L
            val sec = (safe % 60_000L) / 1_000L
            val cs = (safe % 1_000L) / 10L
            "[%02d:%02d.%02d]%s".format(min, sec, cs, text.trim())
        }

    /** Encodes a FLAC Vorbis comment metadata block (type 4) carrying `LYRICS=...`. */
    fun buildFlacLyricsBlock(lyricsText: String, vendor: String = "Cevlon"): ByteArray {
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        val entryBytes = "LYRICS=$lyricsText".toByteArray(Charsets.UTF_8)
        val body = ByteArrayOutputStream()
        body.write(intLeBytes(vendorBytes.size))
        body.write(vendorBytes)
        body.write(intLeBytes(1)) // 1 comment
        body.write(intLeBytes(entryBytes.size))
        body.write(entryBytes)
        val payload = body.toByteArray()
        val header = ByteArray(4)
        header[0] = 0x84.toByte() // isLast=1, type=4 (VORBIS_COMMENT)
        header[1] = ((payload.size ushr 16) and 0xFF).toByte()
        header[2] = ((payload.size ushr 8) and 0xFF).toByte()
        header[3] = (payload.size and 0xFF).toByte()
        return header + payload
    }

    /** Minimal DASH `dfLa`/`mdat` -> `.flac` remuxer for lossless offline export. */
    fun remuxDashFlacToFlac(streamInfoBlock34: ByteArray, rawFlacFrames: List<ByteArray>): ByteArray {
        require(streamInfoBlock34.size == 34) { "FLAC STREAMINFO must be 34 bytes" }
        val out = ByteArrayOutputStream()
        out.write(FLAC_MAGIC)
        // Last metadata block flag (0x80) | STREAMINFO (0x00), length 34
        out.write(byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x22))
        out.write(streamInfoBlock34)
        rawFlacFrames.forEach { out.write(it) }
        return out.toByteArray()
    }

    /** Builds a clean ID3v2.3 syncsafe tag header wrapping a `USLT` UTF-8 lyrics frame. */
    fun buildId3LyricsTag(lyricsText: String, langIso3: String = "eng"): ByteArray {
        val textBytes = lyricsText.toByteArray(Charsets.UTF_8)
        val frameBody = ByteArrayOutputStream()
        frameBody.write(0x03) // UTF-8 encoding
        frameBody.write(langIso3.take(3).padEnd(3, 'x').toByteArray(Charsets.US_ASCII))
        frameBody.write(0x00) // empty description terminator
        frameBody.write(textBytes)
        val body = frameBody.toByteArray()
        val frameHeader = "USLT".toByteArray(Charsets.US_ASCII) +
            ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(body.size).array() +
            byteArrayOf(0, 0)
        val frame = frameHeader + body
        val sz = frame.size
        val syncsafe = byteArrayOf(
            ((sz ushr 21) and 0x7F).toByte(),
            ((sz ushr 14) and 0x7F).toByte(),
            ((sz ushr 7) and 0x7F).toByte(),
            (sz and 0x7F).toByte(),
        )
        return "ID3".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x03, 0x00, 0x00) + syncsafe + frame
    }

    private fun intLeBytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
}
