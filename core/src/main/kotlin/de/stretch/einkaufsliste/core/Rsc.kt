package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Liest "React Server Components"-Antworten (text/x-component), in denen Picnic einen Teil seiner Seiten ausliefert.
 * Format nach picnic-api von MRVDH (MIT), https://github.com/MRVDH/picnic-api
 */
internal class RscPage(payload: String) {
    private val rows = HashMap<String, Any>()
    private val texts = HashMap<String, String>()
    private val modules = HashMap<String, JSONArray>()

    init {
        val textRow = Regex("""([0-9a-f]+):T([0-9a-f]+),""")
        val row = Regex("""^([0-9a-f]+):(I?)(.*)$""", RegexOption.DOT_MATCHES_ALL)
        var pos = 0
        while (pos < payload.length) {
            val t = textRow.find(payload, pos)?.takeIf { it.range.first == pos }
            if (t != null) {
                val start = t.range.last + 1
                val end = skipBytes(payload, start, t.groupValues[2].toInt(16))
                texts[t.groupValues[1]] = payload.substring(start, end)
                pos = end
                continue
            }
            val lineEnd = payload.indexOf('\n', pos).let { if (it < 0) payload.length else it }
            val m = row.find(payload.substring(pos, lineEnd))
            pos = lineEnd + 1
            val value = m?.groupValues?.get(3) ?: continue
            if (value.firstOrNull() !in listOf('[', '{', '"')) continue
            val parsed = runCatching { JSONTokener(value).nextValue() }.getOrNull() ?: continue
            if (m.groupValues[2].isEmpty()) rows[m.groupValues[1]] = parsed
            else if (parsed is JSONArray) modules[m.groupValues[1]] = parsed
        }
    }

    private fun skipBytes(text: String, start: Int, bytes: Int): Int {
        var index = start
        var left = bytes
        while (left > 0 && index < text.length) {
            val cp = text.codePointAt(index)
            left -= when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            index += Character.charCount(cp)
        }
        return index
    }

    /** Der Komponentenbaum ab Zeile 0 mit aufgelösten Verweisen; mehrfach genutzte Werte werden geteilt. */
    fun root(): Any? = decode(rows["0"], HashMap(), HashSet())

    private val rowRef = Regex("""^\$[L@]?([0-9a-f]+)$""")
    private val pathRef = Regex("""^\$([0-9a-f]+):(.+)$""")

    private fun decode(value: Any?, done: HashMap<String, Any?>, open: HashSet<String>): Any? = when (value) {
        is String -> decodeString(value, done, open)
        is JSONArray -> JSONArray().also { out -> for (i in 0 until value.length()) out.put(decode(value.opt(i), done, open) ?: JSONObject.NULL) }
        is JSONObject -> JSONObject().also { out ->
            for (key in value.keys()) decode(value.opt(key), done, open)?.let { out.put(key, it) }
        }
        else -> value
    }

    private fun decodeString(s: String, done: HashMap<String, Any?>, open: HashSet<String>): Any? {
        if (!s.startsWith("$")) return s
        if (s == "\$undefined") return null
        if (s.startsWith("$$")) return s.drop(1)
        fun resolve(raw: () -> Any?): Any? {
            if (s in done) return done[s]
            if (!open.add(s)) return null
            return decode(raw(), done, open).also { open.remove(s); done[s] = it }
        }
        rowRef.find(s)?.groupValues?.get(1)?.let { id ->
            texts[id]?.let { return it }
            if (id in rows) return resolve { rows[id] }
        }
        pathRef.find(s)?.let { m ->
            if (m.groupValues[1] in rows) return resolve { path(m.groupValues[1], m.groupValues[2]) }
        }
        return s
    }

    private fun path(rowId: String, path: String): Any? {
        var current = rows[rowId]
        for (segment in path.split(":")) {
            (current as? String)?.let { ref -> rowRef.find(ref)?.let { current = rows[it.groupValues[1]] } }
            val c = current
            current = when (c) {
                is JSONArray -> if (segment == "props" && c.opt(0) == "$") c.opt(3) else segment.toIntOrNull()?.let { c.opt(it) }
                is JSONObject -> c.opt(segment)
                else -> null
            }
        }
        return current
    }

    /** Dateien (Chunks) der Client-Komponente, deren Pfad auf [modulePath] endet. */
    fun chunks(modulePath: String): List<String> = modules.values
        .firstOrNull { it.optString(0).endsWith(modulePath) }
        ?.optJSONArray(1).items().filterIsInstance<String>().distinct()
}
