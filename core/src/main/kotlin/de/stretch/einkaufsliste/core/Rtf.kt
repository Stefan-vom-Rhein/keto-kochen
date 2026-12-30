package de.stretch.einkaufsliste.core

/** Text aus RTF: Schreibprogramme wie WordPad, TextEdit oder ältere Kochbuchprogramme speichern so. */
internal object Rtf {
    private val token = Regex("""\\([a-zA-Z]+)(-?\d+)? ?|\\'([0-9a-fA-F]{2})|\\([^a-zA-Z])|([{}])|[\r\n]+|[^\\{}\r\n]+""")
    /** Gruppen, die nicht zum Text gehören */
    private val hidden = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf", "footnote", "listtable", "listoverridetable",
        "generator", "themedata", "datastore", "latentstyles", "rsidtbl", "xmlnstbl", "fldinst", "shpinst", "mmathPr", "filetbl", "revtbl", "bkmkstart", "bkmkend")
    private val signs = mapOf("tab" to " ", "emdash" to "—", "endash" to "–", "lquote" to "‘", "rquote" to "’", "ldblquote" to "“", "rdblquote" to "”", "bullet" to "•", "emspace" to " ", "enspace" to " ", "cell" to " ", "nestcell" to " ")

    private class Group(var skip: Boolean = false, var size: Int = 24, var uc: Int = 1, var bullet: Boolean = false)
    private class Line(val text: String, val size: Int, val page: Boolean)

    fun text(rtf: String): String {
        var charset = charset("windows-1252")
        val open = ArrayDeque(listOf(Group()))
        val lines = mutableListOf<Line>()
        val line = StringBuilder()
        val bytes = java.io.ByteArrayOutputStream()
        var size = 0
        var bullet = false
        var page = false
        var skipChars = 0
        var fresh = false
        fun flush() { if (bytes.size() > 0) { line.append(bytes.toByteArray().toString(charset)); bytes.reset() } }
        fun put(text: String) {
            flush()
            val group = open.last()
            if (group.skip) return
            // Nach \u steht noch ein Ersatzzeichen für Programme, die es nicht kennen.
            val rest = if (skipChars > 0) text.drop(skipChars).also { skipChars = (skipChars - text.length).coerceAtLeast(0) } else text
            if (group.bullet) { bullet = true; return }
            if (rest.isNotBlank()) size = maxOf(size, group.size)
            line.append(rest)
        }
        fun end() {
            flush()
            lines += Line((if (bullet && line.isNotBlank()) "- " else "") + line.toString().trim(), size, page)
            line.clear(); size = 0; bullet = false; page = false
        }
        for (m in token.findAll(rtf)) {
            val group = open.last()
            val word = m.groupValues[1]
            val number = m.groupValues[2].toIntOrNull()
            when {
                m.groupValues[5] == "{" -> { flush(); open.addLast(Group(group.skip, group.size, group.uc, group.bullet)); fresh = true; continue }
                m.groupValues[5] == "}" -> { flush(); if (open.size > 1) open.removeLast(); skipChars = 0 }
                m.groupValues[3].isNotEmpty() -> if (skipChars > 0) skipChars-- else if (!group.skip && !group.bullet) { size = maxOf(size, group.size); bytes.write(m.groupValues[3].toInt(16)) } else if (group.bullet) bullet = true
                m.groupValues[4].isNotEmpty() -> when (m.groupValues[4][0]) { '*' -> if (fresh) group.skip = true; '~' -> put(" "); '_' -> put("-"); '\\', '{', '}' -> put(m.groupValues[4]); '\n', '\r' -> if (!group.skip) end() }
                word.isEmpty() -> if (m.value[0] !in "\r\n") put(m.value)
                word in hidden -> group.skip = true
                group.skip -> Unit
                word == "par" || word == "line" || word == "row" || word == "sect" -> end()
                word == "page" -> { end(); page = true }
                word == "pntext" || word == "listtext" -> group.bullet = true
                word == "ansicpg" -> runCatching { charset("windows-$number") }.getOrNull()?.let { charset = it }
                word == "fs" -> { flush(); group.size = number ?: 24 }
                word == "plain" -> group.size = 24
                word == "uc" -> group.uc = number ?: 1
                word == "u" && number != null -> { put((number and 0xFFFF).toChar().toString()); skipChars = open.last().uc }
                word in signs -> put(signs.getValue(word))
            }
            fresh = false
        }
        end()
        val usual = lines.filter { it.text.isNotEmpty() }.map { it.size }.sorted().let { it.getOrNull(it.size / 2) } ?: 24
        return lines.joinToString("\n") { l -> (if (l.page) "\u000C" else "") + if (l.size >= usual * 1.25 && l.text.length <= 80 && l.text.isNotEmpty()) "# " + l.text else l.text }
    }
}
