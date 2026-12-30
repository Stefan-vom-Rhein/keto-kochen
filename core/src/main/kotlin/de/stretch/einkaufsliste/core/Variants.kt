package de.stretch.einkaufsliste.core

/** Findet mehrere Fassungen eines Gerichts in einer Datei: jede mit eigener Überschrift und eigenen Zutaten. */
internal object Variants {
    /** [explicit]: heißt ausdrücklich "Variante …" oder folgt auf ein "oder". */
    class Variant(val title: String, val lines: List<String>, val explicit: Boolean)

    private class Heading(val text: String, val level: Int, val line: Int, val explicit: Boolean)

    private val ignore = RegexOption.IGNORE_CASE
    private val markdown = Regex("""^\s*(#{1,6})\s+(.+?)[\s#]*$""")
    private val bold = Regex("""^\s*(?:\*\*|__)([^*_]+)(?:\*\*|__)\s*:?\s*$""")
    private val keyword = Regex("""\b(?:variante|version|fassung|alternative)\b""", ignore)
    private val explicit = Regex("""^(?:\d{1,2}[.)]\s*)?(?:(?:die|eine)\s+)?(?:\p{L}+\s+)?(?:variante|version|fassung|alternative)\b.{0,50}$""", ignore)
    private val or = Regex("""^[\s*_#–—-]*oder[\s*_:–—-]*$""", ignore)
    private val part = Regex("""^(?:für|zum|zur|dazu|außerdem|sonstiges|grund|basis|gemeinsam)\b|(?:soße|sauce|dressing|marinade|topping|teig|füllung|belag|glasur|guss|streusel|boden|creme|beilage|garnitur|deko|gewürze)n?\b""", ignore)
    private val shared = Regex("""^(?:für\s+(?:beide|alle)|außerdem|dazu|gemeinsam|basis|grund)""", ignore)

    fun isOr(line: String) = or.matches(line)

    private fun headings(lines: List<String>): List<Heading> {
        val marked = lines.count { markdown.matches(it) } >= 2
        fun afterOr(i: Int) = lines.subList(0, i).lastOrNull { it.isNotBlank() }?.let { isOr(it) } == true
        return lines.mapIndexedNotNull { i, line ->
            val plain = line.trim()
            if (plain.isEmpty() || isOr(plain)) return@mapIndexedNotNull null
            val md = markdown.find(line)
            val text = (md?.groupValues?.get(2) ?: bold.find(line)?.groupValues?.get(1) ?: plain).trim(' ', '*', '_').trimEnd(':').replace(rx("""^\d{1,2}[.)]\s+"""), "")
            val named = !IngredientParser.hasBullet(line) && explicit.matches(text) && !text.endsWith(".")
            val isHeading = md != null || (bold.matches(line) && !marked) || named || (!marked && isTitle(lines, i))
            if (isHeading && text.isNotEmpty()) Heading(text, md?.groupValues?.get(1)?.length ?: 7, i, named || (md != null && keyword.containsMatchIn(text)) || afterOr(i)) else null
        }
    }

    /** Eine kurze Zeile nach einer Leerzeile, unter der es direkt weitergeht, ist auch ohne Markierung eine Überschrift. */
    private fun isTitle(lines: List<String>, i: Int): Boolean {
        val line = lines[i].trim()
        if (i > 0 && lines[i - 1].isNotBlank() && !isOr(lines[i - 1])) return false
        if (lines.getOrNull(i + 1).isNullOrBlank()) return false
        return line.length <= 60 && line.first().isUpperCase() && line.last() !in ".,;!?" && line.split(' ').size <= 8 && !IngredientParser.hasBullet(line) &&
            !Instructions.matches(line) && IngredientParser.pantryList(line) == null
    }

    private fun stem(word: String) = if (word.length > 4) word.replace(rx("""(?:en|er|n|e|s)$"""), "") else word
    private fun stems(text: String) = Planner.tokens(text).map(::stem).filter { it.length > 2 }

    /** Kommt in allen Überschriften derselbe Name vor ("Helle Soße", "Rote Soße")? */
    private fun commonName(titles: List<String>): String? {
        val words = titles.map { stems(it) }
        return words[0].firstOrNull { w -> words.all { other -> other.any { it.endsWith(w) || (w.length > 4 && it.startsWith(w)) } } }
    }

    private fun mainNames(list: List<Ingredient>) = list.filterNot { Pantry.has(it.name) }.map { i -> rx("""\p{Lu}[\p{L}-]+""").findAll(i.name).flatMap { stems(it.value) }.toSet() }.filter { it.isNotEmpty() }

    /** Gleiche Hauptzutaten sprechen dafür, dass nicht beides zusammen gekocht wird. */
    private fun overlap(a: List<Ingredient>, b: List<Ingredient>): Pair<Int, Int> {
        val (x, y) = mainNames(a) to mainNames(b)
        return x.count { i -> y.any { j -> i.any { it in j } } } to minOf(x.size, y.size)
    }

    fun find(title: String, lines: List<String>, isStart: (String) -> Boolean, isPreparation: (String) -> Boolean, isNote: (String) -> Boolean, ingredients: (List<String>) -> List<Ingredient>): List<Variant> {
        val headings = headings(lines)
        if (headings.size < 2) return emptyList()
        val starts = lines.indices.filter { isStart(lines[it]) }
        fun isDish(h: Heading) = lines[h.line].let { !isStart(it) && !isPreparation(it) && !isNote(it) } && !rx("""\b(?:fehlt|einkauf\p{L}*|vorrat|zu hause|inhalt)\b""", ignore).containsMatchIn(h.text)
        val dishes = headings.filter(::isDish)

        // Mehrere vollständige Rezepte: Vor jeder Zutatenliste steht ein eigener Name.
        if (starts.size >= 2) {
            val owners = starts.mapIndexed { n, s -> dishes.lastOrNull { it.line < s && it.line > (starts.getOrNull(n - 1) ?: -1) && !isPart(it, title) } }
            if (owners.all { it != null } && owners.distinct().size == owners.size) {
                val all = owners.filterNotNull()
                // "## Tipps" auf der Höhe von "## Variante: …" gilt für alle, nicht nur für die letzte.
                val last = all.last()
                val isFlat = last.level == 7 || headings.any { it.line == starts.last() && it.level <= last.level }
                val shared = headings.firstOrNull { !isFlat && it.line > last.line && it.level <= last.level && isNote(lines[it.line]) }?.line ?: lines.size
                return all.mapIndexed { n, h -> variant(h, lines.subList(h.line + 1, all.getOrNull(n + 1)?.line ?: shared) + lines.subList(shared, lines.size)) }
            }
            return emptyList()
        }

        val start = starts.firstOrNull() ?: -1
        val level = dishes.filter { it.level > 1 && !isPart(it, title) }.minOfOrNull { it.level }
        // Eine Überschrift reicht bis zur nächsten auf gleicher Höhe; Abschnitte wie "Soße" gehören dazu.
        fun end(h: Heading) = headings.firstOrNull { it.line > h.line && (it.level <= h.level || it.explicit) && !(isDish(it) && isPart(it, title) && !shared.containsMatchIn(it.text)) }?.line ?: lines.size
        val sections = dishes.filter { !isPart(it, title) || it.explicit }.map { it to lines.subList(it.line + 1, end(it)) }
            .filter { (h, body) -> (h.explicit || h.level == level || h.level == 7) && ingredients(listOf("# " + h.text) + body).size >= (if (h.explicit) 1 else 2) }
        val end = lines.indices.firstOrNull { it > maxOf(start, sections.lastOrNull()?.first?.line ?: start) && isPreparation(lines[it]) } ?: lines.size
        val base = if (start >= 0) lines.subList(0, lines.indices.firstOrNull { it > start && isPreparation(lines[it]) } ?: lines.size) else emptyList()
        val list = sections.map { (h, body) -> ingredients(listOf("# " + h.text) + body) }
        val named = sections.any { it.first.explicit }

        // "Vegetarische Variante" hinter dem fertigen Rezept nennt meist nur, was anders ist.
        if (start >= 0 && sections.isNotEmpty() && sections.all { it.first.explicit && it.first.line >= base.size }) {
            val first = sections[0].first.line
            return listOf(Variant(title, lines.subList(0, first), false)) + sections.map { (h, body) -> complete(variant(h, body), lines.subList(0, first), ingredients) }
        }
        if (start >= 0 && !named) {
            // Unter einer gemeinsamen Überschrift "Zutaten" sind Abschnitte sonst Teile eines Gerichts.
            if (sections.size < 2 || sections.any { it.first.line < start } || !similar(list, 3, 0.5)) return emptyList()
        } else if (sections.size < 2) return emptyList()
        else if (!named) {
            val name = commonName(sections.map { it.first.text })
            val common = end < lines.size
            if (!(name != null && (!common || similar(list, 2, 0.3))) && !similar(list, 3, 0.5)) return emptyList()
        }
        // Was nicht zu einer Fassung gehört, gilt für alle: gemeinsame Zutaten, Zubereitung und Tipps.
        val own = sections.flatMap { (h, body) -> h.line..(h.line + body.size) }.toSet()
        val before = lines.indices.filter { it !in own && it < sections[0].first.line && it >= maxOf(start, 0) && !isTitleLine(it, headings) }.map { lines[it] }
        val after = lines.indices.filter { it !in own && it > sections[0].first.line && !isOr(lines[it]) }.map { lines[it] }
        return sections.map { (h, body) -> variant(h, (if (start >= 0) before else emptyList()) + body.dropLastWhile { it.isBlank() || isOr(it) } + "" + after) }
            .let { all -> if (all.size > 1 && !all[0].explicit) all.take(1) + all.drop(1).map { complete(it, all[0].lines, ingredients) } else all }
    }

    private fun isTitleLine(i: Int, headings: List<Heading>) = headings.any { it.line == i && it.level == 1 }
    /** "Soßen" als Titel ist eine Sammlung, "Soße" innerhalb eines Gerichts nur ein Teil davon. */
    private fun isPart(h: Heading, title: String): Boolean {
        val m = part.find(h.text) ?: return false
        val words = stems(title)
        return !(words.size == 1 && stems(m.value).any { it.endsWith(words[0]) })
    }

    private fun similar(lists: List<List<Ingredient>>, count: Int, share: Double) = lists.zipWithNext().all { (a, b) -> overlap(a, b).let { (same, size) -> same >= count && same >= size * share } }

    private fun variant(h: Heading, lines: List<String>): Variant {
        val title = h.text.replace(rx("""^(?:variante|version|fassung|alternative)\s*[:–-]\s*""", ignore), "").trim()
        return Variant(title.replaceFirstChar { it.uppercase() }, lines, h.explicit)
    }

    private val instead = Regex("""\b(?:statt|anstatt|anstelle(?:\s+(?:von|der|des))?|ersetzt)\s+(?:de[smnr]\s+)?(\p{Lu}[\p{L}-]+)""")

    /** Nennt eine Variante nur die Unterschiede ("200 g Tofu statt Hack"), kommt der Rest aus dem Grundrezept. */
    private fun complete(variant: Variant, base: List<String>, ingredients: (List<String>) -> List<Ingredient>): Variant {
        if (!variant.explicit) return variant
        val all = ingredients(listOf("# X") + base)
        val own = ingredients(listOf("# X") + variant.lines)
        if (own.size * 2 > all.size) return variant
        val replaced = variant.lines.flatMap { l -> instead.findAll(l).flatMap { stems(it.groupValues[1]) } }
        val kept = all.filterNot { i -> stems(i.name).any { s -> replaced.any { s == it || s.startsWith(it) || s.endsWith(it) } } }
        return Variant(variant.title, listOf("Zutaten:") + (kept + own).map { "- $it" + if (it.optional) " (schon da)" else "" } + "" + base.dropWhile { !RecipeParser.isPreparation(it) }, true)
    }
}
