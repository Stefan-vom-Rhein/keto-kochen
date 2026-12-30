package de.stretch.einkaufsliste.core

import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

/** Ordnet Kalendereinträge den Rezepten zu. */
object Planner {
    private val stopWords = setOf(
        "abendessen", "mittagessen", "fruehstueck", "essen", "kochen", "rezept", "dinner", "lunch", "breakfast", "abends", "mittags",
        "mit", "und", "oder", "fuer", "der", "die", "das", "den", "dem", "zum", "zur", "aus", "von", "vom", "im", "in", "a", "la", "nach", "art",
        "personen", "person", "pers", "portionen", "portion", "heute", "montag", "dienstag", "mittwoch", "donnerstag", "freitag",
        "samstag", "sonntag", "zubereiten", "familie", "alle", "uns", "copy", "kopie",
    )

    private val accents = Regex("""\p{M}""")
    private val separators = Regex("""[^a-z0-9]+""")

    /** "Spätzle" und "Spaetzle" ergeben dasselbe Wort. */
    fun tokens(text: String): Set<String> = Normalizer.normalize(
        Normalizer.normalize(text, Normalizer.Form.NFC).lowercase().replace("ß", "ss").replace("ä", "ae").replace("ö", "oe").replace("ü", "ue"), Normalizer.Form.NFD)
        .replace(accents, "").split(separators)
        .filter { it.length > 1 && it !in stopWords && it.any(Char::isLetter) }.toSet()

    /** 0..1; ab [THRESHOLD] gilt ein Rezept als Treffer. */
    fun score(event: String, title: String): Double = score(tokens(event), tokens(title))

    private fun score(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        fun same(x: String, y: String) = x == y || (min(x.length, y.length) >= 5 && (x.startsWith(y) || y.startsWith(x)))
        val coverA = a.count { x -> b.any { same(x, it) } }.toDouble() / a.size
        val coverB = b.count { x -> a.any { same(x, it) } }.toDouble() / b.size
        return 0.7 * max(coverA, coverB) + 0.3 * min(coverA, coverB)
    }

    const val THRESHOLD = 0.6

    /** Derselbe Name bis auf Schreibweise und Endungen */
    fun isSame(a: String, b: String): Boolean = score(a, b) > 0.99

    /** Zerlegt die Rezeptnamen nur einmal, auch wenn viele Termine verglichen werden. */
    class Matcher<T>(candidates: List<T>, title: (T) -> String) {
        private val known = candidates.map { it to tokens(title(it)) }

        fun best(event: String): T? {
            val words = tokens(event)
            return known.map { it.first to score(words, it.second) }.filter { it.second >= THRESHOLD }.maxByOrNull { it.second }?.first
        }
    }

    fun <T> bestMatch(event: String, candidates: List<T>, title: (T) -> String): T? = Matcher(candidates, title).best(event)

    /** Name des Gerichts: eine Zeile "Rezept: …" in der Beschreibung hat Vorrang vor dem Titel. */
    fun dishName(title: String, description: String): String =
        Regex("""^\s*[-*]?\s*(?:rezept|gericht|recipe)\s*:\s*(.+)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
            .find(description)?.groupValues?.get(1)?.trim()?.takeUnless { it.startsWith("http") } ?: title

    fun googleDocId(text: String): String? =
        rx("""docs\.google\.com/document/(?:u/\d+/)?d/([A-Za-z0-9_-]{20,})""").find(text)?.groupValues?.get(1)

    /** Rezept direkt aus der Terminbeschreibung, wenn dort Zutaten stehen. */
    fun inlineRecipes(title: String, description: String): List<Recipe> {
        val text = cleanText(if ('<' in description) RecipeParser.htmlToText(description.replace("\n", "<br>")) else description)
        val lists = AgentText.parse(text).map { it.recipe }
        // "Lauch-Rahm oder Auflauf" mit einer Liste für jedes der beiden Gerichte
        val (extra, dishes) = lists.partition { AgentText.isExtra(it) }
        if (dishes.size > 1 && alternatives(cleanTitle(title)).size == dishes.size) return listOf(AgentText.either(dishes)) + extra
        // Steht im Termin nur "Einkaufsliste:", gehört sie zum Gericht im Titel.
        return (lists.singleOrNull()?.takeIf { AgentText.isExtra(it) }?.let { listOf(it.copy(title = cleanTitle(title))) } ?: lists).ifEmpty {
            val parsed = RecipeParser.parse(cleanTitle(title), text)
            if (parsed.variants.size > 1 && isFood(parsed.ingredients)) listOf(parsed.copy(title = cleanTitle(title)))
            else listOfNotNull(plainList(title, text) ?: inlineRecipe(cleanTitle(title), description))
        }
    }

    private val preparing = Regex("""(?<!\p{L})(?:vor(?:zu)?bereite[nt]|vorbereitung(?:en)?)(?!\p{L})""", RegexOption.IGNORE_CASE)
    private val task = Regex("""(?<!\p{L})(?:auftauen|abtauen|einweichen|marinieren|einlegen|vorkochen|vorbacken|vorschneiden|schnippeln|ansetzen|kalt\s?stellen|(?:he)?raus(?:nehmen|holen|legen|stellen))$""", RegexOption.IGNORE_CASE)

    /** "Grill-Salate vorbereiten: Tofu auftauen, einkaufen" ist eine Aufgabe, "Curry, vorher Tofu auftauen" bleibt ein Gericht. */
    fun isPreparation(title: String): Boolean {
        // In Klammern steht nur Beiwerk: "Lasagne (Vorbereitung 20 Minuten)"
        val text = title.replace(rx("""\([^)]*\)"""), " ")
        return preparing.containsMatchIn(text) || text.split(':').any { task.containsMatchIn(it.split(',', ';').first().trim(' ', '.', '!')) }
    }

    /** Einkauf ohne Gericht: Die Beschreibung beginnt mit „Einkaufsliste:“. */
    fun isErrand(description: String) = (if ('<' in description) RecipeParser.htmlToText(description) else description).trimStart(' ', '\n', '\r', '\t', '*', '#').startsWith("Einkaufsliste:", true)

    /** "Pizza oder Pasta" → beide Gerichte */
    fun alternatives(dish: String): List<String> = dish.split(rx("""\s+oder\s+""", RegexOption.IGNORE_CASE)).map { it.trim(' ', ',') }.filter { it.isNotEmpty() }

    /** "Abendessen: Nudelsalat für 4 Personen" → "Nudelsalat" */
    fun cleanTitle(title: String): String = title
        .replace(rx("""^\s*(?:(?:abendessen|mittagessen|frühstück|essen|kochen|rezept|gericht|einkaufsliste|einkauf|einkaufen|zutaten)\s*[:–-]\s*|(?:einkaufsliste|einkauf|zutaten)\s+(?:für\s+(?!\d))?)""", RegexOption.IGNORE_CASE), "")
        .replace(rx("""[\s,(–-]*(?:für\s+)?\d+\s*(?:personen|person|pers\.?|portionen|portion)\s*\)?\s*$""", RegexOption.IGNORE_CASE), "")
        .trim().ifEmpty { title }

    /** Schlichte Zutatenliste ohne Überschrift, eine Zutat pro Zeile oder mit Kommas getrennt. */
    private fun plainList(title: String, text: String): Recipe? {
        if (rx("""\b(?:zutaten|zutatenliste|ingredients|zubereitung|anleitung)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
        val lines = RecipeParser.joinOr(text.lines()).map { it.trim() }.filter { it.isNotEmpty() }.flatMap { line ->
            val parts = line.split(rx(""",\s+"""))
            val isList = parts.count { p -> p.firstOrNull()?.isDigit() == true } >= 2 || (parts.size >= 3 && parts.count { Categories.of(it) != Categories.OTHER } * 2 >= parts.size)
            if (isList && !Instructions.matches(line) && parts.none { IngredientParser.isOnlyAmount(it) }) parts else listOf(line)
        }
        val (items, rest) = lines.partition { line ->
            val name = IngredientParser.stripBullet(line)
            name.isNotEmpty() && RecipeParser.servings(line) == null && !Instructions.matches(line) && "://" !in line && !line.endsWith(":") &&
                (name.first().isDigit() || name.first().isUpperCase() || IngredientParser.hasBullet(line)) &&
                name.replace(rx("""\([^)]*\)"""), "").substringBefore(",").trim().split(" ").size <= 6 && (!line.endsWith(".") || name.first().isDigit())
        }
        val ingredients = items.flatMap { IngredientParser.parseLine(it) }
        if (ingredients.isEmpty() || !isFood(ingredients) || (ingredients.size == 1 && ingredients[0].amount == null)) return null
        val body = rest.filter { RecipeParser.servings(it) == null }.joinToString("\n")
        val list = "Zutaten:\n" + ingredients.joinToString("\n") { "- $it" }
        return Recipe(cleanTitle(title), RecipeParser.servings(text), ingredients, if (body.isEmpty()) list else "$list\n\nZubereitung:\n$body")
    }

    /**
     * Mindestens die Hälfte muss ein bekanntes Lebensmittel sein, sonst sind es Adressen, Namen oder Kennzahlen.
     * Ist alles mit einer Menge essbar, zählt auch Unbekanntes ohne Menge ("2 Eier, Nori, Enoki").
     */
    private fun isFood(list: List<Ingredient>): Boolean {
        fun known(i: Ingredient) = Categories.of(i.name) != Categories.OTHER || Pantry.has(i.name) || (i.amount != null && i.unit.isNotEmpty())
        val measured = list.filter { it.amount != null }
        return list.count(::known) * 2 >= list.size || (measured.size >= 2 && measured.all(::known))
    }

    internal fun inlineRecipe(title: String, description: String): Recipe? {
        val text = if (rx("<(br|li|p|ul|div)\\b", RegexOption.IGNORE_CASE).containsMatchIn(description))
            RecipeParser.htmlToText(description) else description
        val recipe = RecipeParser.parse(title, text)
        val hasHeading = Regex("""\b(zutaten|ingredients|einkaufsliste)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val needed = if (hasHeading) 1 else 2
        return recipe.copy(title = title).takeIf { r ->
            r.ingredients.size >= needed && (hasHeading || (r.ingredients.any { it.amount != null } && isFood(r.ingredients)))
        }
    }
}
