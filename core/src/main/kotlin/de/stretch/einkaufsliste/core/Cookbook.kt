package de.stretch.einkaufsliste.core

/** Trennt Sammlungen: Ein Kochbuch als Dokument enthält viele Rezepte in einer Datei. */
internal object Cookbook {
    private val ignore = RegexOption.IGNORE_CASE
    /** Beginn einer neuen Seite */
    const val PAGE = '\u000C'

    private class Line(val text: String, val page: Boolean)

    fun recipes(name: String, text: String): List<Recipe> = split(text).let { parts ->
        if (parts.size < 2) listOf(RecipeParser.parseFile(name, named(parts.firstOrNull() ?: text.replace(PAGE, '\n'))).pretty())
        else parts.map { RecipeParser.parse(name, it).pretty() }
    }

    /** Über dem Namen steht manchmal noch etwas Großes: "Unser Tipp:", "Omas Kochbuch". */
    private fun named(text: String): String {
        val lines = text.lines()
        val list = lines.indexOfFirst { RecipeParser.isStart(it) || RecipeParser.isListLine(IngredientParser.stripBullet(it.trim())) }.let { if (it < 0) lines.size else it }
        val title = (0 until list).firstOrNull { lines[it].trimStart().startsWith("#") && isTitle(lines[it]) && !collection.containsMatchIn(plain(lines[it])) } ?: return text
        val before = lines.subList(0, title).filter { it.isNotBlank() }
        if (before.isEmpty() && lines[title].startsWith("# ")) return text
        return "# " + plain(lines[title]) + "\n\n" + (before.map { plain(it) } + lines.drop(title + 1)).joinToString("\n")
    }

    /** "KÄSEKUCHEN" → "Käsekuchen" */
    private fun Recipe.pretty(): Recipe {
        if (title.count { it.isLetter() } < 5 || title.any { it.isLowerCase() }) return this
        return copy(title = title.lowercase().replace(rx("""(?<![\p{L}’'])\p{L}""")) { it.value.uppercase() }.replace(rx("""(?<=\s)(?:Und|Mit|Auf|In|Im|Aus|Für|Von|Vom|Zum|Zur|Der|Die|Das|Den|Dem|Oder|Nach|An|Am|Ohne)(?=\s)""")) { it.value.lowercase() })
    }

    private val moment = Regex("""\b\d{1,2}[./]\d{1,2}[./]\d{2,4},?\s+\d{1,2}:\d{2}(?::\d{2})?\b""")
    private val stamp = Regex("""https?://\S+|www\.\S+|\b\d{1,2}[./]\d{1,2}[./]\d{2,4}\b|\b\d{1,2}:\d{2}(?::\d{2})?\b|(?:\bseite\s*)?\b\d{1,4}(?:\s*(?:von|/)\s*\d+)?\b""", ignore)

    /** Kopf- und Fußzeilen stehen auf jeder Seite gleich, bis auf die Seitenzahl; beim Drucken kommen Datum und Adresse dazu. */
    private fun lines(text: String): List<Line> {
        val pages = text.replace("\r\n", "\n").replace('\r', '\n').split(PAGE).map { it.lines() }
        fun key(line: String) = line.replace(moment, "").replace(rx("""\d+"""), "#").trim(' ', '#', '-', '–', '|')
        fun edges(page: List<String>) = page.filter { it.isNotBlank() }.let { it.take(2) + it.takeLast(2) }.filter { !it.startsWith("#") && !RecipeParser.isStart(it) && !RecipeParser.isPreparation(it) }.map(::key).toSet()
        val often = pages.flatMap { edges(it) }.filter { it.length > 2 }.groupingBy { it }.eachCount().filterValues { if (pages.size < 4) it > 1 && it == pages.size else it >= 3 && it >= pages.size * 0.4 }.keys
        val result = mutableListOf<Line>()
        for ((n, page) in pages.withIndex()) {
            val full = page.indices.filter { page[it].isNotBlank() }
            val edge = (full.take(2) + full.takeLast(2)).toSet()
            var fresh = n > 0
            for ((i, raw) in page.withIndex()) {
                val text = if (i in edge) raw.replace(moment, "").trim() else raw
                // Bei wenigen Seiten kann die Kopfzeile auf der ersten der Name des Gerichts sein.
                if (i in edge && (key(text) in often && !raw.startsWith("#") && (n > 0 || pages.size > 3) || (pages.size > 1 || text != raw) && text.replace(stamp, "").none { it.isLetterOrDigit() } && raw.isNotBlank())) continue
                // Auf Folien stehen auch "Zutaten:" und "Zubereitung:" als Aufzählungspunkte.
                val line = IngredientParser.stripBullet(text).takeIf { IngredientParser.hasBullet(text) && it.endsWith(":") && (RecipeParser.isStart(it) || RecipeParser.isPreparation(it)) } ?: text
                val last = result.lastOrNull()?.text
                // Große Überschriften laufen manchmal über zwei Zeilen.
                if (line.startsWith("# ") && last?.startsWith("# ") == true && (last.last() in ",-&" || rx("""\s(?:mit|und|in|auf|aus|von|vom|für|à|oder|im|zu)$""", ignore).containsMatchIn(last) || line[2].isLowerCase())) { result[result.lastIndex] = Line(last + " " + line.drop(2), result.last().page); continue }
                result += Line(line, fresh && line.isNotBlank())
                if (line.isNotBlank()) fresh = false
            }
        }
        return result
    }

    private val part = Regex("""^(?:für|zum|zur|dazu|außerdem|sonstiges|grund|basis|gemeinsam|nach bedarf|optional)\b|^(?:die\s+)?(?:\p{L}+(?:soße|sauce|creme|teig|füllung)|soße|sauce|dressing|marinade|topping|teig|vorteig|hauptteig|kochstück|brühstück|quellstück|sauerteig|füllung|belag|glasur|guss|streusel|boden|creme|beilage|garnitur|deko|dekoration|gewürze)n?\s*:?$""", ignore)
    private val variant = Regex("""^(?:\d{1,2}[.)]\s*)?(?:(?:die|eine)\s+)?(?:\p{L}+\s+)?(?:variante|version|fassung|alternative)\b""", ignore)
    private val goodbye = Regex("""guten appetit|lass(?:t)? (?:es )?(?:euch|dir) schmecken|viel (?:spaß|freude|erfolg)|^fertig\b|^ende\b|^(?:arbeits|gesamt|back|koch|ruhe|vorbereitungs|zubereitungs)?zeit\b|^(?:portionen|personen|schwierigkeit|kategorie|quelle|menge|ergibt|inhalt(?:sverzeichnis)?|nährwerte?|pro portion|kcal|kalorien)\b""", ignore)
    /** Titel des Buchs oder Kapitels, keines Gerichts */
    private val collection = Regex("""(?:rezepte|rezeptsammlung|kochbuch|backbuch|rezeptbuch|kochheft|vorwort|einleitung|register)$|^(?:\p{L}+[- ])*\p{L}*rezept$|^(?:kapitel|teil)\s+\w{1,4}\b""", ignore)
    private val sentence = Regex("""\p{L}{2}[^.!?]*\s[^.!?]*[.!]\s*$""")

    private fun plain(line: String) = line.trim().trim('#', '*', '_', ' ').replace(rx("""^\d{1,3}[.)]\s+"""), "")

    private fun isTitle(line: String): Boolean {
        val text = plain(line)
        return text.length in 3..80 && text.count { it.isLetter() } >= 3 && text.last() !in ".,;:" && text.split(' ').size <= 10 && !IngredientParser.hasBullet(line.trim().replace("**", "")) &&
            !(IngredientParser.startsWithAmount(text) && !rx("""^\d+-\p{L}""").containsMatchIn(text)) && !RecipeParser.isStart(line) && !RecipeParser.isPreparation(line) && !RecipeParser.isNote(line) && !part.containsMatchIn(text) &&
            !goodbye.containsMatchIn(text) && RecipeParser.servings(text) == null && !rx("""\.{4,}|…{2,}|\s\d{1,3}$""").containsMatchIn(text) && (line.trimStart().startsWith("#") || !Instructions.matches(line) && !text.first().isLowerCase())
    }

    /** Ein Text je Rezept, der mit "# Name" beginnt. Höchstens einer, wenn der Text nur ein Rezept enthält. */
    fun split(text: String): List<String> {
        val lines = lines(cleanText(text))
        val texts = lines.map { it.text }
        // Wo eine Zutatenliste beginnt: an der Überschrift, sonst an der ersten von mindestens drei Mengen.
        val marked = texts.indices.filter { RecipeParser.isStart(texts[it]) }
        fun isItem(i: Int) = RecipeParser.isListLine(IngredientParser.stripBullet(texts[i].trim()))
        val lists = if (marked.size >= 2) marked else texts.indices.filter { i ->
            isItem(i) && (i - 1 downTo 0).firstOrNull { texts[it].isNotBlank() }?.let { isItem(it) } != true && (i until texts.size).asSequence().filter { texts[it].isNotBlank() }.take(4).count(::isItem) >= 3
        }
        if (lists.size < 2) return listOf(texts.joinToString("\n"))
        fun score(i: Int, list: Int): Double {
            val line = texts[i].trim()
            var points = if (line.startsWith("#")) 5.0 else 0.0
            if (lines[i].page) points += 4
            if (texts.getOrNull(i - 1).isNullOrBlank()) points += if (texts.getOrNull(i - 2).isNullOrBlank()) 3 else 2
            if (texts.getOrNull(i + 1).isNullOrBlank()) points += 1
            if (line.startsWith("**") || line.startsWith("__")) points += 2
            if (line.any { it.isLetter() } && line.none { it.isLowerCase() }) points += 1
            return points - 0.2 * (i..list).count { texts[it].isNotBlank() }.coerceAtMost(15)
        }
        // Ein neues Rezept beginnt erst, wenn das vorige gekocht ist.
        val places = lists.mapIndexed { n, list ->
            val before = lists.getOrNull(n - 1) ?: -1
            val from = if (n == 0) 0 else (before + 1 until list).firstOrNull { i -> RecipeParser.isPreparation(texts[i]) || !isItem(i) && (Instructions.matches(texts[i]) || sentence.containsMatchIn(texts[i])) } ?: list
            (from until list).filter { isTitle(texts[it]) }.let { all -> all.filterNot { collection.containsMatchIn(plain(texts[it])) }.ifEmpty { all } }
        }
        // Auf welcher Höhe die Namen stehen: Kapitel und Buchtitel kommen seltener vor als Rezepte.
        fun level(i: Int) = texts[i].trimStart().takeWhile { it == '#' }.length
        val usual = places.flatMap { p -> p.map(::level).filter { it > 0 }.distinct() }.groupingBy { it }.eachCount().entries.maxWithOrNull(compareBy({ it.value }, { it.key }))?.key
        val titles = mutableListOf<Int>()
        lists.forEachIndexed { n, list ->
            val title = places[n].lastOrNull { level(it) == usual } ?: places[n].maxByOrNull { score(it, list) } ?: return@forEachIndexed
            val previous = (title - 1 downTo 0).firstOrNull { texts[it].isNotBlank() }?.let { texts[it] }
            if (n > 0 && (variant.containsMatchIn(plain(texts[title])) || previous != null && Variants.isOr(previous))) return@forEachIndexed
            titles += title
        }
        if (titles.size < 2) return listOf(texts.joinToString("\n"))
        return titles.mapIndexed { n, start ->
            var end = titles.getOrNull(n + 1) ?: texts.size
            // "Kapitel 2: Suppen" gehört nicht mehr zum Rezept davor.
            while (end > start + 1 && n < titles.lastIndex && (texts[end - 1].isBlank() || texts[end - 1].trimStart().startsWith("#") && isTitle(texts[end - 1]) || lines[end - 1].page && isTitle(texts[end - 1]))) end--
            "# " + plain(texts[start]) + "\n\n" + texts.subList(start + 1, end).joinToString("\n").trim()
        }
    }
}
