package de.stretch.einkaufsliste.core

import java.io.IOException
import org.w3c.dom.Element

/** Ein Tabellenblatt; fehlende Zellen sind leer. */
internal class Sheet(val name: String, val rows: List<List<String>>)

/** Tabellen aus Excel (xlsx, xls), LibreOffice (ods) und CSV */
internal object Sheets {
    /** 200.0 → 200, 0.5 → 0,5 */
    private fun number(text: String) = text.toDoubleOrNull()?.let { if (it == Math.rint(it) && Math.abs(it) < 1e9) it.toLong().toString() else it.toBigDecimal().round(java.math.MathContext(6)).stripTrailingZeros().toPlainString().replace('.', ',') } ?: text

    /** [read] liefert eine Datei aus dem Archiv. */
    fun excel(read: (String) -> ByteArray?): List<Sheet> {
        val texts = read("xl/sharedStrings.xml")?.let { xml(it) }?.elements.orEmpty().map { si -> si.elements.filter { it.tag != "rPh" }.joinToString("") { e -> if (e.tag == "t") e.textContent else e.all("t").joinToString("") { it.textContent } } }.toList()
        val files = xml(read("xl/_rels/workbook.xml.rels") ?: throw IOException("Beschädigte Datei")).elements.associate { it.getAttribute("Id") to it.getAttribute("Target").removePrefix("/xl/") }
        return xml(read("xl/workbook.xml") ?: throw IOException("Beschädigte Datei")).all("sheet").mapNotNull { sheet ->
            val id = sheet.attributes.let { a -> (0 until a.length).map { a.item(it) }.firstOrNull { it.nodeName.endsWith(":id") } }?.nodeValue
            val root = xml(read("xl/" + (files[id] ?: return@mapNotNull null)) ?: return@mapNotNull null)
            Sheet(sheet.getAttribute("name"), root.all("row").map { row ->
                val cells = mutableListOf<String>()
                for (c in row.elements) {
                    val column = c.getAttribute("r").takeWhile { it.isLetter() }.fold(0) { n, l -> n * 26 + (l - 'A' + 1) }
                    while (cells.size < column - 1 && cells.size < 100) cells += ""
                    val v = c.first("v")?.textContent.orEmpty()
                    cells += when (c.getAttribute("t")) { "s" -> v.toIntOrNull()?.let { texts.getOrNull(it) }.orEmpty(); "inlineStr" -> c.all("t").joinToString("") { it.textContent }; "str", "b", "e" -> v; else -> number(v) }
                }
                cells
            })
        }
    }

    fun open(root: Element): List<Sheet> = root.all("table").map { table ->
        fun repeat(e: Element, name: String) = e.attributes.let { a -> (0 until a.length).map { a.item(it) }.firstOrNull { it.nodeName.endsWith(":$name") } }?.nodeValue
        Sheet(repeat(table, "name").orEmpty(), table.all("table-row").map { row ->
            row.elements.filter { it.tag == "table-cell" || it.tag == "covered-table-cell" }.flatMap { c ->
                val text = c.elements.filter { it.tag == "p" }.joinToString("\n") { it.textContent }
                List((repeat(c, "number-columns-repeated")?.toIntOrNull() ?: 1).coerceIn(1, 50)) { text }
            }.toList().dropLastWhile { it.isEmpty() }
        })
    }

    fun csv(text: String): Sheet? {
        val tables = listOf(';', '\t', ',', '|').map { split(text, it) }
        return tables.maxByOrNull { rows -> rows.groupingBy { it.size }.eachCount().filterKeys { it > 1 }.maxOfOrNull { it.value * 100 + it.key } ?: 0 }?.takeIf { rows -> rows.count { it.size > 1 } * 2 > rows.size }?.let { Sheet("", it) }
    }

    private fun split(text: String, by: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun next() { row += cell.toString().trim(); cell.clear() }
        fun end() { next(); if (row.any { it.isNotEmpty() }) rows += row; row = mutableListOf() }
        while (i < text.length) {
            val c = text[i++]
            when {
                quoted -> if (c != '"') cell.append(c) else if (text.getOrNull(i) == '"') { cell.append('"'); i++ } else quoted = false
                c == '"' && cell.isBlank() -> { cell.clear(); quoted = true }
                c == by -> next()
                c == '\n' -> end()
                else -> cell.append(c)
            }
        }
        end()
        return rows
    }

    /** Excel 97 bis 2003 (und 95): eine Folge von Datensätzen aus Art, Länge und Inhalt */
    fun oldExcel(file: Compound): List<Sheet> {
        val new = file.has("Workbook")
        val book = file.stream(if (new) "Workbook" else "Book")
        val names = mutableListOf<Pair<Int, String>>()
        var texts = emptyList<String>()
        val sheets = mutableListOf<Sheet>()
        var cells = sortedMapOf<Int, MutableMap<Int, String>>()
        var from = 0
        var at = 0
        /** Formel mit einem Text als Ergebnis: Er steht im nächsten Datensatz. */
        var pending: Pair<Int, Int>? = null
        fun put(row: Int, column: Int, text: String) { if (column < 100) cells.getOrPut(row) { mutableMapOf() }[column] = text }
        fun rk(value: Int): String {
            val n = if (value and 2 != 0) (value shr 2).toDouble() else java.lang.Double.longBitsToDouble((value.toLong() and 0xFFFFFFFCL) shl 32)
            return number((if (value and 1 != 0) n / 100 else n).toString())
        }
        fun double(p: Int) = number(java.lang.Double.longBitsToDouble((book.int(p).toLong() and 0xFFFFFFFFL) or (book.int(p + 4).toLong() shl 32)).toString())
        fun string(p: Int, end: Int) = if (new) Strings(listOf(book.copyOfRange(p, end))).text() else String(book, p + 2, minOf(book.short(p), end - p - 2), charset("windows-1252"))
        while (at + 4 <= book.size) {
            val type = book.short(at)
            val p = at + 4
            val end = minOf(p + book.short(at + 2), book.size)
            val row = if (end - p >= 6) book.short(p) else 0
            val column = if (end - p >= 6) book.short(p + 2) else 0
            when (type) {
                0x0809 -> { from = at; cells = sortedMapOf() }
                0x002F -> throw Unreadable("mit Passwort geschützt")
                0x0085 -> names += book.int(p) to if (new) Strings(listOf(byteArrayOf(book[p + 6], 0) + book.copyOfRange(p + 7, end))).text() else String(book, p + 7, end - p - 7, charset("windows-1252"))
                0x00FC -> {
                    val parts = mutableListOf(book.copyOfRange(p, end))
                    var next = end
                    while (next + 4 <= book.size && book.short(next) == 0x003C) { parts += book.copyOfRange(next + 4, minOf(next + 4 + book.short(next + 2), book.size)); next += 4 + book.short(next + 2) }
                    texts = Strings(parts).run { int(); val count = int(); List(count.coerceIn(0, 1_000_000)) { runCatching { text() }.getOrDefault("") } }
                }
                0x00FD -> put(row, column, texts.getOrNull(book.int(p + 6)).orEmpty())
                0x0204 -> put(row, column, string(p + 6, end))
                0x0203 -> put(row, column, double(p + 6))
                0x027E -> put(row, column, rk(book.int(p + 6)))
                0x00BD -> for (i in 0 until (end - p - 6) / 6) put(row, column + i, rk(book.int(p + 6 + i * 6)))
                0x0006 -> if (book.short(p + 12) == 0xFFFF) pending = (row to column).takeIf { book[p + 6].toInt() == 0 } else put(row, column, double(p + 6))
                0x0207 -> pending?.let { (r, c) -> put(r, c, string(p, end)); pending = null }
                0x000A -> names.firstOrNull { it.first == from }?.let { (_, name) -> sheets += Sheet(name, cells.values.map { line -> List((line.keys.maxOrNull() ?: -1) + 1) { line[it].orEmpty() } }) }
            }
            at = p + book.short(at + 2)
        }
        return sheets
    }

    /** Liest die Texttabelle, deren Einträge über mehrere Datensätze laufen können. */
    private class Strings(val parts: List<ByteArray>) {
        var part = 0
        var at = 0
        private fun byte(): Int { while (at >= parts[part].size) { part++; at = 0 }; return parts[part][at++].toInt() and 0xFF }
        fun short() = byte() or (byte() shl 8)
        fun int() = short() or (short() shl 16)
        fun text(): String {
            val length = short()
            val flags = byte()
            val runs = if (flags and 8 != 0) short() else 0
            val more = if (flags and 4 != 0) int() else 0
            var wide = flags and 1 != 0
            val text = StringBuilder()
            repeat(length) {
                // Am Anfang einer Fortsetzung steht erneut, wie breit die Zeichen sind.
                if (at >= parts[part].size && part < parts.lastIndex) { part++; at = 0; wide = byte() and 1 != 0 }
                text.append(if (wide) short().toChar() else byte().toChar())
            }
            repeat(runs * 4 + more) { byte() }
            return text.toString()
        }
    }
}
