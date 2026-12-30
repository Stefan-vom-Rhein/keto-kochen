package de.stretch.einkaufsliste.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Viereck um eine Textzeile: Ecken ab links oben im Uhrzeigersinn. */
class TextBox(val x: FloatArray, val y: FloatArray, val score: Float) {
    val width get() = hypot(x[1] - x[0], y[1] - y[0])
    val height get() = hypot(x[3] - x[0], y[3] - y[0])
    val angle get() = (y[1] - y[0]) / max(1f, x[1] - x[0])
}

/** Gelesene Zeile mit ihrer Lage auf der Seite; [score] sagt, wie sicher sie gelesen wurde. */
data class ScanLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float, val score: Float = 1f) {
    val height get() = bottom - top
    fun sameRow(o: ScanLine) = min(bottom, o.bottom) - max(top, o.top) > 0.5f * min(height, o.height)
    fun join(o: ScanLine) = ScanLine("$text ${o.text}", min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom), min(score, o.score))
}

/** Macht aus der Texterkennung von Fotos und Screenshots einen Rezepttext. */
object Scan {
    private val ignore = RegexOption.IGNORE_CASE

    // ---- Textzeilen im Bild finden ----

    /** Umrahmt zusammenhängende Flächen der Karte [p], auf der jeder Punkt sagt, wie wahrscheinlich dort Text steht. */
    fun boxes(p: FloatArray, w: Int, h: Int, threshold: Float = 0.3f, minScore: Float = 0.5f, grow: Float = 1.6f): List<TextBox> {
        val seen = BooleanArray(w * h)
        val open = IntArray(w * h)
        val lo = IntArray(h) { Int.MAX_VALUE }
        val hi = IntArray(h) { -1 }
        val result = mutableListOf<TextBox>()
        for (start in 0 until w * h) {
            if (seen[start] || p[start] <= threshold) continue
            var size = 0
            var count = 0
            var sum = 0.0
            var y0 = h
            var y1 = -1
            open[size++] = start
            seen[start] = true
            while (size > 0) {
                val i = open[--size]
                val x = i % w
                val y = i / w
                count++
                sum += p[i]
                if (x < lo[y]) lo[y] = x
                if (x > hi[y]) hi[y] = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                    val n = ny * w + nx
                    if (!seen[n] && p[n] > threshold) { seen[n] = true; open[size++] = n }
                }
            }
            val points = (y0..y1).flatMap { y -> listOf(floatArrayOf(lo[y].toFloat(), y.toFloat()), floatArrayOf(hi[y].toFloat(), y.toFloat())) }
            for (y in y0..y1) { lo[y] = Int.MAX_VALUE; hi[y] = -1 }
            val score = (sum / count).toFloat()
            if (score >= minScore) rectangle(points, grow, score)?.let { result += it }
        }
        return result
    }

    /** Kleinstes gedrehtes Rechteck um die Punkte (nach y, dann x sortiert), um [grow] erweitert. */
    private fun rectangle(points: List<FloatArray>, grow: Float, score: Float): TextBox? {
        fun turn(a: FloatArray, b: FloatArray, c: FloatArray) = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
        fun half(list: List<FloatArray>) = mutableListOf<FloatArray>().also { r ->
            for (q in list) { while (r.size >= 2 && turn(r[r.size - 2], r.last(), q) <= 0) r.removeAt(r.size - 1); r += q }
        }
        val hull = half(points).dropLast(1) + half(points.asReversed()).dropLast(1)
        if (hull.size < 3) return null
        var best = Float.MAX_VALUE
        var box = FloatArray(6)
        for (i in hull.indices) {
            val a = hull[i]
            val b = hull[(i + 1) % hull.size]
            val length = hypot(b[0] - a[0], b[1] - a[1])
            if (length < 1e-3f) continue
            // Achse, die am ehesten nach rechts zeigt
            var ux = (b[0] - a[0]) / length
            var uy = (b[1] - a[1]) / length
            if (abs(uy) > abs(ux)) { val t = ux; ux = uy; uy = -t }
            if (ux < 0) { ux = -ux; uy = -uy }
            var u0 = Float.MAX_VALUE; var u1 = -Float.MAX_VALUE; var v0 = Float.MAX_VALUE; var v1 = -Float.MAX_VALUE
            for (q in hull) {
                val u = q[0] * ux + q[1] * uy
                val v = -q[0] * uy + q[1] * ux
                u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, v); v1 = max(v1, v)
            }
            val area = (u1 - u0) * (v1 - v0)
            if (area < best) { best = area; box = floatArrayOf(ux, uy, u0, u1, v0, v1) }
        }
        val (ux, uy) = box
        val bw = box[3] - box[2]
        val bh = box[5] - box[4]
        if (min(bw, bh) < 3) return null
        val d = bw * bh * grow / (2 * (bw + bh))
        val us = floatArrayOf(box[2] - d, box[3] + d, box[3] + d, box[2] - d)
        val vs = floatArrayOf(box[4] - d, box[4] - d, box[5] + d, box[5] + d)
        return TextBox(FloatArray(4) { us[it] * ux - vs[it] * uy }, FloatArray(4) { us[it] * uy + vs[it] * ux }, score)
    }

    // ---- Lesereihenfolge ----

    private fun median(values: List<Float>) = values.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }

    /** "200 g" oder "½" ohne Zutat */
    private fun isAmount(text: String) = text.length <= 14 && (IngredientParser.isOnlyAmount(text) || rx("""^[\d½¼¾⅓⅔⅛/.,\s–-]+$""").matches(text))

    /** In Tabellen steht die Menge in einer eigenen Spalte. */
    private fun joinAmounts(lines: List<ScanLine>): List<ScanLine> {
        val left = lines.toMutableList()
        for (a in lines.filter { isAmount(it.text) }) {
            if (a !in left) continue
            val row = left.filter { it !== a && it.sameRow(a) && !isAmount(it.text) }
            val next = row.filter { it.left >= a.right - a.height }.minByOrNull { it.left }?.takeIf { it.left - a.right < 14 * a.height }
                ?: row.filter { it.right <= a.left + a.height }.maxByOrNull { it.right }?.takeIf { a.left - it.right < 14 * a.height && !rx("""\d""").containsMatchIn(it.text) } ?: continue
            left -= a
            left[left.indexOf(next)] = a.join(next)
        }
        return left
    }

    /** Fügt Stücke derselben Zeile zusammen, die höchstens [gap] Zeilenhöhen auseinanderliegen. */
    private fun rows(lines: List<ScanLine>, gap: Float): List<ScanLine> {
        val result = mutableListOf<ScanLine>()
        for (l in lines.sortedBy { it.left }) {
            val i = result.indices.filter { result[it].sameRow(l) && l.left - result[it].right < gap * min(l.height, result[it].height) }.minByOrNull { abs(l.top - result[it].top) }
            if (i == null) result += l else result[i] = result[i].join(l)
        }
        return result.sortedBy { it.top + it.bottom }
    }

    /** Größte Lücke zwischen zwei Spalten, von denen jede mehrere Zeilen hat. */
    private fun columnGap(lines: List<ScanLine>, height: Float): Float? {
        val sorted = lines.sortedBy { it.left }
        var right = sorted.firstOrNull()?.right ?: return null
        var best: Pair<Float, Float>? = null
        for (l in sorted.drop(1)) {
            val gap = l.left - right
            if (gap > 0.8f * height && gap > (best?.first ?: 0f)) {
                val at = right + gap / 2
                val (a, b) = lines.partition { it.right < at }
                val overlap = min(a.maxOf { it.bottom }, b.maxOf { it.bottom }) - max(a.minOf { it.top }, b.minOf { it.top })
                if (a.size >= 2 && b.size >= 2 && overlap > 2 * height) best = gap to at
            }
            right = max(right, l.right)
        }
        return best?.second
    }

    /** Teilt die Seite in Blöcke, die nacheinander gelesen werden. */
    private fun blocks(lines: List<ScanLine>, height: Float, depth: Int = 0): List<List<ScanLine>> {
        if (lines.size < 4 || depth > 4) return listOf(lines)
        columnGap(lines, height)?.let { at ->
            val (a, b) = lines.partition { it.right < at }
            return blocks(a, height, depth + 1) + blocks(b, height, depth + 1)
        }
        // Überschrift oder Fußzeile über die ganze Breite verdeckt die Spalten dazwischen.
        val sorted = lines.sortedBy { it.top + it.bottom }
        val limit = min(sorted.size - 4, 12)
        for (skip in 1..limit) for (top in skip downTo 0) {
            val middle = sorted.subList(top, sorted.size - (skip - top))
            if (columnGap(middle, height) != null) return listOf(sorted.subList(0, top), middle, sorted.subList(sorted.size - (skip - top), sorted.size))
                .filter { it.isNotEmpty() }.flatMap { if (it === middle) blocks(it, height, depth + 1) else listOf(it) }
        }
        return listOf(lines)
    }

    private val clock = Regex("""^\D{0,2}\d{1,2}[:.]\d{2}\b(?!\s*(?:uhr|min|std)).{0,12}$""", ignore)
    private val address = Regex("""^\W{0,3}(?:https?://|www\.)?[\w-]+(?:\.[\w-]+)*\.(?:de|com|net|at|ch|org|app|info|eu)(?:/\S*)?\W{0,3}$""", ignore)
    /** Bedienelemente von Webseiten und Apps */
    private val button = Regex("""^\W*(?:(?:zum|ins?|ins mein) (?:kochbuch|sammlung)(?: hinzufügen| speichern)?|(?:in|auf) die einkaufsliste(?: setzen)?|speichern|gespeichert|merken|drucken|teilen|senden|pinnen|pdf|anzeige|werbung|anmelden|""" +
        """einloggen|registrieren|menü|suchen?|newsletter|jetzt kochen|kochmodus|koch-modus|video(?: ansehen)?|(?:rezept )?bewerten|\(?\d+\)? (?:bewertung(?:en)?|kommentare?)|kommentare?(?: \(?\d+\)?)?|fotos? (?:von|hochladen).*|""" +
        """zurück|weiter|weiterlesen|mehr (?:anzeigen|lesen|dazu)|alle ansehen|(?:cookies? )?akzeptieren|zum rezept|rezept (?:drucken|teilen|speichern)|(?:direkt )?zum inhalt.*|[-–+\s]*\d*[-–+\s]*portionen[-–+\s]*|""" +
        """neu|top|beliebt|folgen|abonnieren|schließen|übersetzen|bildschirm (?:anlassen|aktiv lassen).*)\W*$""", ignore)

    /** Statusleiste, Adresszeile und Knöpfe eines Bildschirmfotos */
    private fun content(lines: List<ScanLine>): List<ScanLine> {
        val bar = lines.minByOrNull { it.top + it.bottom }?.let { first -> lines.filter { it.sameRow(first) } }.orEmpty().takeIf { row -> row.any { clock.matches(it.text) } }.orEmpty()
        return lines.filter { l -> l !in bar && !address.matches(l.text.replace(" ", "")) && !(button.matches(l.text) && RecipeParser.servings(l.text) == null) && l.text.any { it.isLetterOrDigit() || it in "½¼¾" } }
    }

    private fun similar(a: String, b: String): Boolean {
        val (x, y) = listOf(a, b).map { t -> t.lowercase().filter { it.isLetterOrDigit() } }
        if (x == y) return x.isNotEmpty()
        if (min(x.length, y.length) < 6 || abs(x.length - y.length) > 0.2 * max(x.length, y.length)) return false
        var row = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            val next = IntArray(y.length + 1)
            next[0] = i
            for (j in 1..y.length) next[j] = min(min(row[j], next[j - 1]) + 1, row[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
            row = next
        }
        return row[y.length] <= 0.2 * max(x.length, y.length)
    }

    /** Eine Zeile des fertigen Texts; [gap]: davor ist Platz. */
    private class Row(val line: ScanLine, val gap: Boolean, val full: Boolean)

    private fun page(all: List<ScanLine>): List<Row> {
        return layout(content(all.map { it.copy(text = fix(it.text)) }.filter { it.text.isNotEmpty() }))
    }

    private fun layout(all: List<ScanLine>): List<Row> {
        val lines = joinAmounts(all)
        if (lines.isEmpty()) return emptyList()
        val height = median(lines.map { it.height })
        return blocks(rows(lines, 1.2f), height).flatMap { block ->
            val rows = rows(block, Float.MAX_VALUE)
            val pitch = median(rows.zipWithNext { a, b -> b.top - a.top })
            val left = rows.minOf { it.left }
            val right = rows.maxOf { it.right }
            rows.mapIndexed { i, r -> Row(r, i == 0 || r.top - rows[i - 1].top > 1.45f * pitch, r.right > right - 0.15f * (right - left)) }
        }
    }

    private val number = Regex("""^\W*\d{1,2}[.)]\s""")
    private val leading = Regex("""^(?:etwas|evtl|eventuell|ggf|optional|ein|eine|einige|wenig|n\.)\b""", ignore)
    private val about = Regex("""^(?:ca|circa|etwa|ungefähr|rund)\b\.?\s*\d""", ignore)
    private val headline = Regex("""^\W*(?:zutaten|zubereitung|anleitung|tipps?|nährwerte?|schritt|für\s+(?:ca\.?\s*)?\d|portion|personen)""", ignore)

    /** Fügt Seiten oder überlappende Bildschirmfotos zusammen; die größte Zeile wird die Überschrift. */
    fun text(pages: List<List<ScanLine>>): String {
        val read = pages.map { page(it) }.filter { it.isNotEmpty() }
        if (read.isEmpty()) return ""
        val rows = read[0].toMutableList()
        for (next in read.drop(1)) {
            val same = (min(rows.size, next.size) downTo 1).firstOrNull { k ->
                (0 until k).all { similar(rows[rows.size - k + it].line.text, next[it].line.text) } && (k > 1 || next[0].line.text.length > 12)
            } ?: 0
            rows += next.drop(same)
        }
        val title = title(read[0].map { it.line })
        val head = if (title.isEmpty()) "" else "# " + title.joinToString(" ") { it.text }.replace("- ", "-") + "\n"
        return write(head, rows) { if (it in title) "" else null }
    }

    /** Schreibt die Zeilen untereinander und fügt umgebrochene Sätze wieder zusammen; [instead] ersetzt eine Zeile, leer lässt sie weg. */
    private fun write(head: String, rows: List<Row>, instead: (ScanLine) -> String?): String {
        /** Mitten in einem Satz, der in der nächsten Zeile weitergeht */
        fun sentence(line: String) = line.split(' ').size >= 5 && line.last() !in ".!?:" && (number.containsMatchIn(line) || !IngredientParser.startsWithAmount(IngredientParser.stripBullet(line)))
        val out = StringBuilder(head)
        var last: Row? = null
        for (row in rows) {
            val other = instead(row.line)
            if (other != null) {
                if (other.isNotEmpty()) out.append(if (out.isEmpty()) "" else "\n\n").append(other).append("\n")
                last = null
                continue
            }
            val text = row.line.text
            val before = last
            val end = out.lastOrNull()
            // Mit einem Aufzählungszeichen oder einer Menge unter einer Menge ("ca. 2 EL Öl") beginnt etwas Neues.
            val fresh = before != null && (IngredientParser.hasBullet(text) || about.containsMatchIn(text) && IngredientParser.startsWithAmount(IngredientParser.stripBullet(out.substring(out.lastIndexOf("\n") + 1))))
            when {
                fresh && !row.gap -> out.append('\n').append(text)
                before == null || row.gap && !(end == ',' || out.endsWith(" oder") || out.endsWith(" und")) -> out.append(if (before == null || !out.endsWith("\n")) "\n" else "").append(if (before != null) "\n" else "").append(text)
                // Umgebrochene Zeile, auch mitten im Wort
                end == '-' && out[out.length - 2].isLowerCase() && text.first().isLowerCase() -> { out.setLength(out.length - 1); out.append(text) }
                text.first() == '(' || end == ',' || out.endsWith(" oder") || out.endsWith(" und") -> out.append(' ').append(text)
                before.full && !number.containsMatchIn(text) && ((text.first().isLowerCase() && !leading.containsMatchIn(text)) || sentence(out.substring(out.lastIndexOf("\n") + 1))) -> out.append(' ').append(text)
                else -> out.append('\n').append(text)
            }
            last = row
        }
        return out.toString().trim()
    }

    /** Symbolschriften legen ihre Aufzählungszeichen in einen Bereich, der überall anders aussieht. */
    private val symbol = Regex("[\uE000-\uF8FF]")

    /**
     * Text eines PDFs aus den Stücken seiner Zeilen: Spalten nacheinander, große Zeilen als Überschrift, zwischen den Seiten [Cookbook.PAGE].
     * Anders als bei Fotos ist jeder Buchstabe sicher.
     */
    fun document(pages: List<List<ScanLine>>): String {
        val height = median(pages.flatMap { p -> p.flatMap { l -> List(1 + l.text.length / 8) { l.height } } })
        fun big(l: ScanLine) = l.height > 1.25f * height && l.text.count { it.isLetter() } >= 3
        return pages.joinToString(Cookbook.PAGE.toString()) { parts ->
            val rows = mutableListOf<Row>()
            for (r in layout(rows(parts.map { it.copy(text = it.text.replace(symbol, "•")) }, 1.2f))) {
                val before = rows.lastOrNull()?.line
                // Eine Überschrift über zwei Zeilen
                val goesOn = before != null && big(before) && big(r.line) && min(before.height, r.line.height) > 0.85f * max(before.height, r.line.height) && r.line.top - before.bottom < 0.8f * r.line.height && !before.text.endsWith(":")
                if (!goesOn) rows += r else rows[rows.lastIndex] = Row(ScanLine(before!!.text.let { if (!it.endsWith("-")) "$it " else if (r.line.text.first().isLowerCase()) it.dropLast(1) else it } + r.line.text, before.left, before.top, r.line.right, r.line.bottom), rows.last().gap, r.full)
            }
            write("", rows) { l -> if (big(l)) "# " + l.text else null }
        }
    }

    /** Ein PDF als ein Rezept, das wie seine Datei heißt. */
    fun recipe(name: String, pages: List<List<ScanLine>>): Recipe =
        document(pages).let { text -> Cookbook.recipes(name, text).singleOrNull() ?: RecipeParser.parse(name, text.replace(Cookbook.PAGE, '\n')) }.copy(title = name)

    /** Ein eingescanntes Buch: Jede Seite kann ein neues Rezept beginnen. Ist es nur eines, liest es sich als Ganzes besser. */
    fun book(pages: List<List<ScanLine>>): String = pages.joinToString(Cookbook.PAGE.toString()) { text(listOf(it)) }.takeIf { Cookbook.split(it).size > 1 } ?: text(pages)

    private fun title(lines: List<ScanLine>): List<ScanLine> {
        fun fits(l: ScanLine) = l.text.count { it.isLetter() } >= 3 && !headline.containsMatchIn(l.text) && !IngredientParser.startsWithAmount(l.text)
        val height = median(lines.map { it.height })
        val largest = lines.filter(::fits).maxByOrNull { it.height } ?: return emptyList()
        if (largest.height < 1.3f * height) return lines.take(3).filter(::fits).take(1)
        val i = lines.indexOf(largest)
        fun part(l: ScanLine) = l.height > 0.75f * largest.height && fits(l)
        val from = (i downTo 0).takeWhile { part(lines[it]) }.last()
        val to = (i until lines.size).takeWhile { part(lines[it]) }.last()
        return lines.subList(from, to + 1).take(3)
    }

    /** Was unsicher gelesen wurde und ein Blick wert ist */
    fun unsure(pages: List<List<ScanLine>>): List<String> = pages.flatMap { page(it) }.map { it.line }.filter { it.score < 0.85f }.map { it.text }

    // ---- Typische Lesefehler ----

    private const val UNIT = """(?:TL|EL|kg|mg|g|ml|cl|dl|l|Prisen?|Dosen?|Pck|Pkg|Stk|Stück|Bund|Zehen?|Becher|Tassen?|Scheiben?)\b"""
    private val fixes = listOf(
        // "ITL Meersalz", "l EL Öl", "|TL", "l/2 TL"
        Regex("""^[Il|](?=\s*$UNIT)""") to "1", Regex("""(?<![\p{L}\d])[Il|]/(?=[2348]\b)""") to "1/",
        // "/½TL": Rest eines Aufzählungszeichens
        Regex("""^[/\\|'´`_.,:]+\s*(?=[\d½¼¾])""") to "", Regex("""^[Oo0□☐○●](?:\s+)(?=[1-9½¼¾])""") to "- ",
        // "½2 TL": Der Nenner wird manchmal doppelt gelesen.
        Regex("""(?<=½)2(?!\d)|(?<=[¼¾])4(?!\d)|(?<=[⅓⅔])3(?!\d)|(?<=⅛)8(?!\d)""") to "",
        // "2O0 g", "18O °C"
        Regex("""(?<=\d)[oO](?=[\doO]*\s*(?:g|kg|ml|l|°|Grad|Min|C)\b|[oO\d]*\s*°)""") to "0",
        Regex("""(?<=[\d½¼¾])(?=$UNIT)""") to " ", Regex("""(?<=\d)\s*[°º]\s*[Cc]\b""") to " °C",
        Regex("""\.\.(?!\.)""") to ".", Regex("""(?<=[\p{Ll}\d)][.,;:!?])(?=\p{Lu}\p{Ll})""") to " ", Regex("""\s+""") to " ",
    )

    fun fix(line: String): String = fixes.fold(line.trim()) { t, (from, to) -> t.replace(from, to) }.replace(rx("""\p{L}{3,}""")) { correct(it.value) }.trim()

    /** Ähnlich aussehende Zeichen, verlorene Umlautpunkte */
    private val confused = listOf("u" to "n", "n" to "u", "rn" to "m", "m" to "rn", "l" to "i", "i" to "l", "ii" to "ü", "a" to "ä", "o" to "ö", "u" to "ü", "vv" to "w", "c" to "e", "e" to "c", "b" to "ß", "f" to "t", "t" to "f")

    /** Berichtigt nur, was kein bekanntes Wort ist und durch eine einzige Verwechslung eines wird. */
    private fun correct(word: String): String {
        val lower = word.lowercase()
        if (lower in KitchenWords.all || word.all { it.isUpperCase() }) return word
        for ((from, to) in confused) {
            var at = lower.indexOf(from)
            while (at >= 0) {
                val new = lower.replaceRange(at, at + from.length, to)
                if (new in KitchenWords.all) return if (word[0].isUpperCase()) new.replaceFirstChar { it.uppercase() } else new
                at = lower.indexOf(from, at + 1)
            }
        }
        return word
    }
}
