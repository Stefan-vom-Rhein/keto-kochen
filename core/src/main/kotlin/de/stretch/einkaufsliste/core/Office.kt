package de.stretch.einkaufsliste.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.IOException
import java.util.zip.ZipInputStream

/** Text aus Word (docx, doc) und LibreOffice (odt): ein Absatz pro Zeile, Aufzählungen beginnen mit "- ". */
object Office {
    /** Erkennt das Format am Inhalt, denn die Endung stimmt nicht immer. */
    fun read(bytes: ByteArray): String = when {
        bytes.startsWith(0x50, 0x4B) -> zip(bytes)
        bytes.startsWith(0xD0, 0xCF, 0x11, 0xE0) -> OldWord(Compound(bytes)).text()
        else -> throw IOException("Kein Textdokument")
    }

    private fun ByteArray.startsWith(vararg magic: Int) = size > magic.size && magic.indices.all { this[it] == magic[it].toByte() }

    private fun zip(bytes: ByteArray): String {
        val zip = ZipInputStream(bytes.inputStream())
        while (true) {
            val name = (zip.nextEntry ?: throw IOException("Kein Textdokument")).name
            if (name != "word/document.xml" && name != "content.xml") continue
            val root = xml(zip.readBytes())
            return if (name == "content.xml") open(root) else word(root)
        }
    }

    internal fun open(root: Element) = mutableListOf<String>().also { openDocument(root, false, it) }.joinToString("\n")

    private val headingStyle = rx("""^(?:title|titel|heading|(?:ü|ue)?berschrift)\s*(\d?)""", RegexOption.IGNORE_CASE)

    /** [headings]: Überschriften bekommen Rauten, auch wenn sie nur durch größere Schrift auffallen. */
    internal fun word(root: Element, headings: Boolean = false): String {
        val paragraphs = root.getElementsByTagNameNS("*", "p").let { list -> List(list.length) { list.item(it) as Element } }
        fun value(p: Element, name: String) = p.getElementsByTagNameNS("*", name).item(0)?.let { (it as Element).getAttributeNS(it.namespaceURI, "val") }?.ifEmpty { null }
        val sizes = if (headings) paragraphs.map { value(it, "sz")?.toIntOrNull() } else emptyList()
        val usual = sizes.filterNotNull().sorted().let { it.getOrNull(it.size / 2) } ?: 24
        return paragraphs.withIndex().joinToString("\n") { (i, p) ->
            val nodes = p.getElementsByTagNameNS("*", "*")
            val text = (0 until nodes.length).joinToString("") { j ->
                val n = nodes.item(j) as Element
                when (n.localName) {
                    "t" -> n.textContent
                    "br" -> if (headings && n.getAttributeNS(n.namespaceURI, "type") == "page") "\u000C" else "\n"
                    "tab" -> if (n.parentNode.localName == "r") " " else ""
                    else -> ""
                }
            }
            val style = if (headings) value(p, "pStyle")?.let { headingStyle.find(it) } else null
            when {
                text.isBlank() -> text
                style != null -> "#".repeat((style.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 6)) + " " + text.trim()
                p.getElementsByTagNameNS("*", "numPr").length > 0 -> "- $text"
                headings && text.length <= 80 && maxOf(sizes[i] ?: 0, 0) >= usual * 1.25 && '\n' !in text -> "# " + text.trim()
                else -> text
            }
        }
    }

    /** Folien als Seiten; ihr Titel wird die Überschrift. */
    internal fun slide(root: Element): String = root.all("sp", "tr").filter { it.tag == "tr" || it.first("txBody") != null }.joinToString("\n") { shape ->
        if (shape.tag == "tr") return@joinToString shape.elements.joinToString(" ") { it.all("t").joinToString("") { t -> t.textContent } }
        val title = shape.first("ph")?.getAttribute("type") in setOf("title", "ctrTitle")
        shape.all("p").joinToString("\n") { p ->
            val text = p.all("t", "br").joinToString("") { if (it.tag == "br") "\n" else it.textContent }.trim()
            when {
                text.isEmpty() -> ""
                title -> "# " + text.replace('\n', ' ')
                p.first("buChar") != null || p.first("buAutoNum") != null -> "- $text"
                else -> text
            }
        }
    }

    internal fun openSlides(root: Element): String = root.all("page").joinToString("\u000C") { page ->
        page.all("frame").joinToString("\n") { frame ->
            val text = open(frame).trim()
            if (frame.attributes.let { a -> (0 until a.length).any { a.item(it).nodeName.endsWith(":class") && a.item(it).nodeValue == "title" } }) "# " + text.replace("\n", " ") else text
        }
    }

    internal fun old(file: Compound): String = OldWord(file).text()

    /** PowerPoint bis 2003: ineinander verschachtelte Datensätze; vor jedem Text steht, ob er ein Titel ist. */
    internal fun oldSlides(file: Compound): String {
        val data = file.stream("PowerPoint Document")
        val texts = LinkedHashSet<String>()
        var kind = -1
        fun read(from: Int, to: Int) {
            var at = from
            while (at + 8 <= to) {
                val type = data.short(at + 2)
                val end = (at + 8L + data.int(at + 4).toLong().and(0xFFFFFFFFL)).coerceAtMost(to.toLong()).toInt()
                when {
                    data.short(at) and 0xF == 0xF -> read(at + 8, end)
                    type == 0x0F9F && end - at >= 12 -> kind = data.int(at + 8)
                    type == 0x0FA0 || type == 0x0FA8 -> {
                        val text = String(data, at + 8, end - at - 8, if (type == 0x0FA0) Charsets.UTF_16LE else Charsets.ISO_8859_1).replace('\r', '\n').replace('\u000B', '\n').trim()
                        if (text.isNotEmpty() && text != "*") texts += if (kind == 0 || kind == 6) "\u000C# " + text.replace('\n', ' ') else text
                    }
                }
                at = end
            }
        }
        read(0, data.size)
        return texts.joinToString("\n")
    }

    /** Absätze unter [node]; [item] kennzeichnet einen Aufzählungspunkt, dessen erster Absatz den Strich bekommt. */
    private fun openDocument(node: Node, item: Boolean, out: MutableList<String>) {
        var mark = item
        for (n in node.children) when (n.localName) {
            "p", "h" -> {
                val text = inline(n).trim()
                out += if (text.isEmpty()) "" else if (mark) "- $text" else if (n.localName == "h") "## $text" else text
                mark = false
            }
            "list-item" -> openDocument(n, true, out)
            // Gelöschtes aus der Änderungsverfolgung
            "tracked-changes" -> Unit
            else -> openDocument(n, false, out)
        }
    }

    private fun inline(node: Node): String = node.children.joinToString("") { n ->
        when {
            n.nodeType == Node.TEXT_NODE || n.nodeType == Node.CDATA_SECTION_NODE -> n.nodeValue.replace(rx("""\s+"""), " ")
            n.localName == "s" || n.localName == "tab" -> " "
            n.localName == "line-break" -> "\n"
            // Fußnoten, Kommentare und Bildbeschreibungen
            n.localName in setOf("note", "annotation", "title", "desc") -> ""
            n.localName == "p" -> inline(n) + "\n"
            else -> inline(n)
        }
    }
}

/** Word 97 bis 2003: der Text ("WordDocument") und eine Tabelle, in welchen Stücken und welcher Kodierung er gespeichert ist ("0Table" oder "1Table"). */
private class OldWord(private val file: Compound) {
    fun text(): String {
        val main = file.stream("WordDocument")
        val flags = main.short(0x0A)
        if (main.short(0) != 0xA5EC || main.short(2) < 106) throw Unreadable("Zu altes Word-Format")
        if (flags and 0x100 != 0) throw Unreadable("mit Passwort geschützt")
        val table = file.stream(if (flags and 0x200 != 0) "1Table" else "0Table")
        val length = main.int(0x4C)
        var at = main.int(0x1A2)
        // Vor der Liste der Textstücke können Formatierungen stehen.
        while (table[at].toInt() == 1) at += 3 + table.short(at + 1)
        val count = (table.int(at + 1) - 4) / 12
        val places = at + 5
        val pieces = places + (count + 1) * 4
        return clean((0 until count).joinToString("") { i ->
            val from = table.int(places + i * 4)
            val chars = minOf(table.int(places + i * 4 + 4), length) - from
            val place = table.int(pieces + i * 8 + 2)
            val start = place and 0x3FFFFFFF
            when {
                chars <= 0 -> ""
                place and 0x40000000 != 0 -> String(main, start / 2, chars, charset("windows-1252"))
                else -> String(main, start, chars * 2, Charsets.UTF_16LE)
            }
        })
    }

    private fun clean(text: String) = buildString {
        // Felder wie Links: erst die Anweisung, nach \u0014 der sichtbare Text, \u0015 beendet das Feld.
        val fields = mutableListOf<Boolean>()
        for (c in text) when (c) {
            '\u0013' -> fields += true
            '\u0014' -> if (fields.isNotEmpty()) fields[fields.lastIndex] = false
            '\u0015' -> if (fields.isNotEmpty()) fields.removeAt(fields.lastIndex)
            else -> if (fields.none { it }) when (c) {
                // Absatz, Tabellenzelle, Zeilen-, Seiten- und Spaltenumbruch
                '\r', '\u0007', '\u000B', '\u000C', '\u000E' -> append('\n')
                '\t', '\u00A0' -> append(' ')
                '\u001E' -> append('-')
                else -> if (c >= ' ') append(c)
            }
        }
    }
}
