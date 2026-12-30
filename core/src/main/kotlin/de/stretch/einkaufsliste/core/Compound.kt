package de.stretch.einkaufsliste.core

import java.io.ByteArrayOutputStream
import java.io.IOException

internal fun ByteArray.short(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
internal fun ByteArray.int(at: Int) = short(at) or (short(at + 2) shl 16)

/** Word, Excel und PowerPoint bis 2003 und Outlook: Die Datei ist ein kleines Dateisystem aus Sektoren. */
internal class Compound(private val file: ByteArray) {
    private class Entry(val name: String, val left: Int, val right: Int, val child: Int, val start: Int, val size: Int)

    private fun ByteArray.ints() = IntArray(size / 4) { int(it * 4) }

    private val sectorSize = 1 shl file.short(0x1E).also { if (it !in 7..16) throw IOException("Beschädigte Datei") }
    private val fat = fatSectors().fold(ByteArrayOutputStream()) { all, n -> all.also { it.sector(n) } }.toByteArray().ints()
    private val files = read(file.int(0x30), fat).let { dir ->
        List(dir.size / 128) { i ->
            val at = i * 128
            val name = dir.copyOfRange(at, at + (dir.short(at + 0x40) - 2).coerceIn(0, 62)).toString(Charsets.UTF_16LE)
            Entry(name, dir.int(at + 0x44), dir.int(at + 0x48), dir.int(at + 0x4C), dir.int(at + 0x74), dir.int(at + 0x78))
        }
    }

    /** Hängt einen Sektor an; am Dateiende darf er kürzer sein. */
    private fun ByteArrayOutputStream.sector(n: Int) {
        val at = (n + 1L) * sectorSize
        if (at in 0 until file.size) write(file, at.toInt(), minOf(sectorSize, file.size - at.toInt()))
    }

    private fun fatSectors(): List<Int> {
        val result = (0 until 109).map { file.int(0x4C + it * 4) }.toMutableList()
        // Große Dateien führen die Liste in weiteren Sektoren fort, deren letzter Eintrag auf den nächsten zeigt.
        var next = file.int(0x44)
        repeat(file.int(0x48).coerceIn(0, file.size / sectorSize)) {
            if (next < 0) return@repeat
            val more = ByteArrayOutputStream().also { it.sector(next) }.toByteArray().ints()
            result += more.dropLast(1)
            next = more.lastOrNull() ?: -1
        }
        return result.filter { it >= 0 }
    }

    private fun chain(start: Int, table: IntArray): List<Int> {
        val result = mutableListOf<Int>()
        var n = start
        while (n in table.indices && result.size < table.size) { result += n; n = table[n] }
        return result
    }

    private fun read(start: Int, table: IntArray) = ByteArrayOutputStream().also { out -> chain(start, table).forEach { out.sector(it) } }.toByteArray()

    /** Nur die oberste Ebene: Eingebettete Dokumente enthalten Dateien mit denselben Namen. */
    private val top: Map<String, Entry> = buildMap {
        val open = ArrayDeque(listOf(files[0].child))
        val seen = mutableSetOf<Int>()
        while (open.isNotEmpty()) {
            val id = open.removeFirst()
            val entry = files.getOrNull(id)?.takeIf { seen.add(id) } ?: continue
            put(entry.name, entry)
            open += entry.left
            open += entry.right
        }
    }

    fun has(name: String) = name in top

    fun stream(name: String): ByteArray {
        val entry = top[name] ?: throw IOException("Unbekanntes Format")
        if (entry.size >= file.int(0x38)) return read(entry.start, fat).let { if (it.size > entry.size) it.copyOf(entry.size) else it }
        // Kleine Dateien teilen sich einen gemeinsamen Bereich mit eigener, feinerer Einteilung.
        val small = read(files[0].start, fat)
        val size = 1 shl file.short(0x20)
        return ByteArrayOutputStream().also { out ->
            chain(entry.start, read(file.int(0x3C), fat).ints()).forEach { if ((it + 1) * size <= small.size) out.write(small, it * size, size) }
        }.toByteArray().let { if (it.size > entry.size) it.copyOf(entry.size) else it }
    }
}
