package de.stretch.einkaufsliste.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** Findet heraus, in welcher Kodierung ein Text gespeichert ist. */
object TextFile {
    /** Umlaute, ß, Grad und é in den Kodierungen von Windows, DOS und altem Mac; sie zählen nur mitten im Wort oder nach einer Zahl. */
    private val old = listOf(
        "windows-1252" to intArrayOf(0xE4, 0xF6, 0xFC, 0xC4, 0xD6, 0xDC, 0xDF, 0xB0, 0xE9, 0xE8, 0xBD),
        "IBM850" to intArrayOf(0x84, 0x94, 0x81, 0x8E, 0x99, 0x9A, 0xE1, 0xF8, 0x82, 0x8A, 0xAB),
        "x-MacRoman" to intArrayOf(0x8A, 0x9A, 0x9F, 0x80, 0x85, 0x86, 0xA7, 0xA1, 0x8E, 0x8F),
    )

    fun decode(bytes: ByteArray): String = when {
        bytes.starts(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        bytes.starts(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        bytes.starts(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> wide(bytes) ?: utf8(bytes) ?: String(bytes, guess(bytes))
    }

    internal fun ByteArray.starts(vararg magic: Int) = size >= magic.size && magic.indices.all { this[it] == magic[it].toByte() }

    private fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        null
    }

    /** UTF-16 ohne Kennung: Jedes zweite Byte ist fast immer 0. */
    private fun wide(bytes: ByteArray): String? {
        val sample = minOf(bytes.size, 2000) / 2
        if (sample < 4) return null
        val even = (0 until sample).count { bytes[it * 2].toInt() == 0 }
        val odd = (0 until sample).count { bytes[it * 2 + 1].toInt() == 0 }
        return if (odd > sample * 0.7 && even < sample * 0.1) String(bytes, Charsets.UTF_16LE) else if (even > sample * 0.7 && odd < sample * 0.1) String(bytes, Charsets.UTF_16BE) else null
    }

    private fun guess(bytes: ByteArray): Charset {
        fun letter(i: Int) = bytes.getOrNull(i)?.toInt()?.let { it in 0x41..0x5A || it in 0x61..0x7A || it in 0x30..0x39 } == true
        fun count(signs: IntArray) = bytes.indices.count { i -> bytes[i] < 0 && (bytes[i].toInt() and 0xFF) in signs && (letter(i - 1) || letter(i + 1)) && !(bytes[i].toInt() and 0xFF in 0x82..0x94 && !letter(i - 1)) }
        val best = old.map { it.first to count(it.second) }.let { all -> all.maxByOrNull { it.second }!!.takeIf { it.second > all[0].second } ?: all[0] }.first
        return runCatching { charset(best) }.getOrDefault(charset("windows-1252"))
    }

    /** Lesbare Stücke aus einem unbekannten Format, der letzte Versuch */
    fun strings(bytes: ByteArray): String {
        fun runs(text: String) = Regex("""[\p{L}\p{N}\p{P}\p{Sm} \t½¼¾°]{4,}""").findAll(text).map { it.value.trim() }.filter { r -> r.length > 3 && r.count { it in 'a'..'z' || it in 'A'..'Z' || it in "äöüÄÖÜß " || it.isDigit() } >= r.length * 0.9 && r.count { it.isLetter() } * 2 > r.length }.joinToString("\n")
        return listOf(String(bytes, charset("windows-1252")), String(bytes, Charsets.UTF_16LE)).map(::runs).maxByOrNull { it.length }.orEmpty()
    }

    /** Binärdaten enthalten Steuerzeichen, die in Texten nicht vorkommen. */
    fun isBinary(text: String) = text.take(4000).let { t -> t.count { it < ' ' && it !in "\n\r\t\u000B\u000C\u0007\u001A" || it == '\uFFFD' } > t.length / 50 }
}
