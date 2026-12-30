package de.stretch.einkaufsliste.core

import org.json.JSONTokener

data class Recipe(
    val title: String,
    val servings: Int?,
    val ingredients: List<Ingredient>,
    val text: String,
    /** Mehrere Fassungen in einer Datei, von denen eine gekocht wird; [ingredients] sind dann die der ersten. */
    val variants: List<Recipe> = emptyList(),
) {
    /** Die Zubereitung als einzelne Schritte für den Kochmodus. */
    val steps: List<String> by lazy { variants.firstOrNull()?.steps ?: RecipeParser.steps(text) }
    val hasSteps get() = steps.isNotEmpty() || variants.any { it.steps.isNotEmpty() }

    /** Zutaten für [target] Portionen; ohne bekannte Portionszahl unverändert. */
    fun ingredientsFor(target: Int?): List<Ingredient> =
        if (target == null || servings == null || servings <= 0) ingredients
        else ingredients.map { it.scaled(target.toDouble() / servings) }

    fun toMarkdown(): String {
        if (variants.size > 1 && text.isBlank()) return "# $title\n\n" + variants.joinToString("\n") { "## Variante: ${it.title}\n\n" + it.body("###") }
        // Nennt der Text die Zutaten schon selbst, bleibt er, wie er ist.
        val own = RecipeParser.parse(title, text)
        if (own.ingredients.isNotEmpty() && own.ingredients == ingredients && own.variants.size == variants.size)
            return "# $title\n" + if (text.startsWith("# ")) text.substringAfter('\n', "") else "\n$text"
        return "# $title\n\n" + body("##")
    }

    /**
     * Einheitlich gegliedert: Art und Zeit, Zutaten mit Zwischentiteln, nummerierte Schritte, Tipps.
     * Gibt das Rezept nicht dasselbe her wie vorher, bleibt es bei [toMarkdown].
     */
    fun toCleanMarkdown(diet: Diet = Diet.of(title, this)): String {
        val text = RecipeParser.clean(this, diet)
        fun Recipe.same(other: Recipe) = ingredients.map { it.toString() } == other.ingredients.map { it.toString() } && steps.size == other.steps.size && servings == other.servings
        val again = RecipeParser.parse(title, text)
        val whole = if (variants.size > 1) again.variants.size == variants.size && variants.indices.all { variants[it].same(again.variants[it]) } else same(again)
        return if (whole) text else toMarkdown()
    }

    private fun body(level: String) = buildString {
        append(level).append(" Zutaten")
        servings?.let { append(" für ").append(it).append(" Portionen") }
        append("\n\n")
        ingredients.forEach { append("- ").append(it).append(if (it.optional) " (schon da)" else "").append('\n') }
        val steps = RecipeParser.preparation(text, ingredients).trim()
        if (steps.isNotEmpty()) append('\n').append(level).append(" Zubereitung\n\n").append(steps).append('\n')
    }
}

/**
 * Was bei einem Rezept gewählt ist: die Fassung und bei "Parmesan oder Bergkäse" je Zutat die Möglichkeit.
 * [isSure]: Die Fassung steht fest. Sonst ist [variant] nur ein Platzhalter, etwa die vom letzten Mal.
 */
data class Choice(val recipe: Recipe, val variant: Int = 0, val options: Map<Int, Int> = emptyMap(), val isSure: Boolean = false) {
    val current get() = recipe.variants.getOrNull(variant) ?: recipe
    val title get() = if (current === recipe) recipe.title else title(recipe.title, current.title, recipe.text.isBlank())
    /** Erst ist eine Fassung zu wählen, denn jede hat andere Zutaten und Mengen. */
    val needsVariant get() = recipe.variants.size > 1 && !isSure
    /** Ist etwas zu entscheiden, das auf die Einkaufsliste kommt? "Senf oder Honig" aus dem Vorrat gehört nicht dazu. */
    val isOpen get() = needsVariant || current.ingredients.any { i -> i.options.any { !ShoppingList.isHome(it) } }

    fun choose(variant: Int) = if (variant == this.variant) copy(isSure = true) else Choice(recipe, variant, isSure = true)
    fun choose(ingredient: Int, option: Int) = copy(options = options + (ingredient to option))
    fun chosen(ingredient: Int): Ingredient = current.ingredients[ingredient].let { it.options.getOrNull(options[ingredient] ?: 0) ?: it }
    fun result(): Recipe = current.copy(title = title, variants = emptyList(), ingredients = current.ingredients.indices.map(::chosen))

    companion object {
        /**
         * "Keto-Teig (Pizza)"; nennt die Fassung das Gericht schon selbst ("Vegane Pfannkuchen"), genügt ihr Name.
         * [alone]: Jede Fassung ist ein eigenes Gericht.
         */
        fun title(recipe: String, variant: String, alone: Boolean = false): String {
            val (all, own) = Planner.tokens(recipe) to Planner.tokens(variant)
            return if (alone || own == all || own.any { it in all } && !all.containsAll(own)) variant else "$recipe ($variant)"
        }

        /** Die Fassung, die unter einem der Namen [dishes] auf der Einkaufsliste steht. Ältere Versionen haben dort nur "Pizza" geschrieben. */
        fun variantOf(recipe: String, variants: List<String>, dishes: Collection<String>, alone: Boolean = false): String? =
            variants.firstOrNull { title(recipe, it, alone) in dishes } ?: variants.firstOrNull { it in dishes }
        fun variantOf(recipe: Recipe, dishes: Collection<String>): String? = variantOf(recipe.title, recipe.variants.map { it.title }, dishes, recipe.text.isBlank())
    }
}

/** Ein Rezept beim Prüfen vor dem Speichern: Titel und Art stehen in eigenen Feldern, [body] ist der übrige Text. */
data class RecipeDraft(val title: String, val diet: Diet, val body: String) {
    val markdown: String get() {
        // Keto und Vegan gehen einer anderen Kategorie vor, die noch im Text steht.
        val text = body.trim().let { if (diet == Diet.OTHER) it else it.replace(category, "").trimStart() }
        return "# ${title.trim().ifEmpty { "Rezept" }}\n\n" + (if (diet == Diet.OTHER) "" else "Kategorie: ${diet.label}" + if (info.containsMatchIn(text)) " · " else "\n\n") + text + "\n"
    }

    companion object {
        private val info = Regex("""^(?:Zeit|Ergibt):""")
        private val tag = Regex("""^Kategorie: (?:Keto|Vegan)\b[ ·]*""")
        private val category = Regex("""^Kategorie:[^·\n]*[ ·]*""")

        fun of(recipe: Recipe): RecipeDraft {
            val diet = Diet.of(recipe.title, recipe)
            // Ohne erkannte Zutaten bleibt der ganze Text stehen, damit beim Prüfen nichts fehlt.
            val text = if (recipe.ingredients.isEmpty()) recipe.text.replace(rx("""^# .*"""), "") else recipe.toCleanMarkdown(diet).substringAfter('\n', "")
            return RecipeDraft(recipe.title, diet, text.trim().replace(tag, "").trimStart())
        }

        val empty = RecipeDraft("", Diet.OTHER, "## Zutaten für 4 Portionen\n\n- \n\n## Zubereitung\n\n1. ")
    }
}

object RecipeParser {
    private val ignore = RegexOption.IGNORE_CASE
    private val startHeading = Regex("""^[#*_\s]*(zutaten(?:liste)?|ingredients|einkaufsliste|das brauchst du)\b[*_]*(.*)$""", ignore)
    private val startRest = Regex("""^\s*(?:$|[:(–&/-]|(?:für|for|und)\b|\d)""", ignore)
    /** "Für 200 g Aufstrich brauchst du folgende Zutaten:" */
    private val startSentence = Regex("""^[^.!?]*\b(?:zutaten|brauchst du|benötigst du)\s*:\s*$""", ignore)
    private val preparation = Regex(
        """^[#*_\s\d.]*(?:zubereitung|anleitung(?:en)?|anweisung(?:en)?|so geht|so wird|arbeitsschritte|schritte?|vorbereitung(?!\s*:?\s*(?:ca\.?\s*)?\d)|instructions|directions|method|preparation)\b.*$""", ignore)
    private val note = Regex("""^[#*_\s\d.]*(?:nährwerte?|tipps?|notizen?|hinweise?|(?:rezept-?)?anmerkung(?:en)?|variation(?:en)?|lagerung|aufbewahrung|haltbarkeit|quelle)\b.*$""", ignore)
    private val variations = Regex("""^\s*#.*\b(?:variationen|tipps)\b.*$""", ignore)
    /** Zweite Liste mit dem, was davon noch zu kaufen ist */
    private val missingHeading = Regex("""^[#*_\s]*(?:(?:das|was)\s+)?(?:fehlt|fehlen|noch\s+(?:zu\s+)?(?:kaufen|besorgen|einkaufen)|einkaufsliste|einkaufen|zu\s+kaufen)\b.*$""", ignore)
    /** Angaben von Rezeptseiten, die beim Kochen nicht helfen */
    private val meta = Regex("""^(?:(?:arbeits|gesamt|zubereitungs|vorbereitungs)?zeit|schwierigkeit(?:sgrad)?|brennwert|nährwerte?|kalorien|preis|besonderheiten|infos?|verfasser|freischaltung|bewertung|""" +
        """links?|quelle|ergibt|kategorien?|tags?)\b[^:]{0,25}:.*$|^(?:zurück|startseite|blockieren|drucken|teilen|merken)$|^(?:https?://|www\.)\S+(?:\s+\d+/\d+)?$|^\d+\s*(?:von|/)\s*\d+(?:\s+\d{1,2}\.\d{1,2}\.\d{2,4}.*)?$""", ignore)
    private val imprint = Regex("""^(?:impressum\b|©|copyright\b)""", ignore)
    private val servingsPattern = Regex(
        """(\d+)\s*(?:portion(?:\(?en\)?)?|personen|person|pers\b\.?|p\b|servings?|people)|""" +
            """(?:für|for|ergibt|portionen:?|personen:?)\s*(\d+)(?!\d|[.,:]\d)\s*(?=$|[\[():,;.|·–/<*_-]|(?:erwachsene|leute|esser|kinder|hungrige)\b)""", ignore)

    fun servings(text: String): Int? = servingsPattern.find(text)
        ?.let { m -> m.groupValues.drop(1).first { it.isNotEmpty() }.toIntOrNull() }?.takeIf { it in 1..100 }

    internal fun isStart(line: String) = startSentence.matches(line) || startHeading.find(line)?.let { m ->
        startRest.containsMatchIn(m.groupValues[2]) || line.trimStart().startsWith("#") || line.trimEnd(' ', '*', '_').endsWith(":") || m.groupValues[1].equals("einkaufsliste", true)
    } == true
    internal fun isPreparation(line: String) = preparation.matches(line)

    /** In einem Ordner voller Dateien stehen auch in Rechnungen Mengen untereinander. */
    fun isRecipe(recipe: Recipe): Boolean = recipe.ingredients.isNotEmpty() && (recipe.text.lineSequence().any(::isStart) || recipe.ingredients.count { KitchenWords.knows(it.name) } * 2 >= recipe.ingredients.size)

    internal fun isNote(line: String) = note.matches(line) || variations.matches(line)
    /** "Tipp: Dazu passt Reis." in einer Zeile */
    private val tip = Regex("""^(?:[-–*•#_\s]|\d{1,2}[.)]\s)*tipps?\s*:[*_\s]*(\S.*)$""", ignore)
    /** Nur die Überschrift, ohne den Tipp selbst dahinter */
    private fun isBareHeading(line: String) = line.trim(' ', '#', '*', '_').let { it.length <= 45 && it.substringAfter(':', "").isBlank() && !it.endsWith(".") }

    fun parse(name: String, content: String): Recipe {
        val text = cleanText(content).replace("\r\n", "\n").replace('\r', '\n').replace('\u000B', '\n')
        val trimmed = text.trimStart()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            runCatching { JsonRecipes.all(name, JSONTokener(trimmed).nextValue()).firstOrNull() }.getOrNull()?.let { return it }
        }
        if (trimmed.startsWith("<") || rx("<html|<body|<li>", ignore).containsMatchIn(trimmed.take(5000))) {
            return parseHtml(name, text)
        }
        return parseText(name, text)
    }

    /** Dateinamen, die nichts über das Gericht sagen: "Dokument (2)", "scan_0012", "msf:31" */
    private val anyName = Regex("""^(?:(?:unbenannt\p{L}*|untitled|neue[rs]?|dokumente?|document|datei|file|text|notiz\p{L}*|rezepte?|recipe|scan\p{L}*|download|img|image|bild|foto|msf|seite|page|kopie|copy|von)(?!\p{L})|\P{L})*$""", ignore)

    /** Eine Datei zum Importieren: Sagt ihre erste Zeile mehr als der Dateiname, ist sie der Titel. */
    fun parseFile(name: String, content: String): Recipe {
        val recipe = parse(name, content)
        if (recipe.title != name) return recipe
        val lines = recipe.text.lines()
        val first = lines.firstOrNull { it.isNotBlank() } ?: return recipe
        val title = clean(first).trimEnd(':', ' ')
        val words = Planner.tokens(title)
        val fits = title.length in 3..70 && words.isNotEmpty() && title.last() !in ".,;" && !isStart(first) && !isPreparation(first) && !isNote(first) && !meta.matches(title) &&
            !IngredientParser.hasBullet(first.replace("**", "")) && !IngredientParser.startsWithAmount(title) && split(lines).items.none { it.text == first } &&
            (anyName.matches(name) || Planner.tokens(name).all { n -> words.any { it == n || n.length >= 4 && n in it } })
        return if (fits) recipe.copy(title = title) else recipe
    }

    private fun parseText(name: String, text: String, single: Boolean = false): Recipe {
        val lines = joinOr(text.lines())
        val title = lines.firstOrNull { it.isNotBlank() }?.takeIf { it.startsWith("# ") }?.drop(2)?.trim()?.ifEmpty { null } ?: name
        val servings = lines.firstNotNullOfOrNull { line ->
            line.takeIf { it.length < 80 && !preparation.matches(it) && !note.matches(it) }?.let { servings(it) }
        }
        val variants = if (single) emptyList() else Variants.find(title, lines, ::isStart, ::isPreparation, ::isNote) { split(it).ingredients }
            .map { v -> parseText(v.title, "# ${v.title}\n\n" + v.lines.joinToString("\n").trim(), true).let { it.copy(servings = it.servings ?: servings) } }
            .filter { it.ingredients.isNotEmpty() }
        if (variants.size > 1) return Recipe(title, variants[0].servings, variants[0].ingredients, text.trim(), variants)
        return Recipe(title, servings, split(lines).ingredients, text.trim())
    }

    private val orLine = Regex("""^\s*(?:[-–*•·●▪]\s*)?\(?(?:oder|alternativ|ersatzweise|wahlweise)\b\s*:?\s*(.*?)\)?\s*$""", ignore)

    /** "oder" in einer eigenen Zeile oder am Zeilenanfang gehört zur Zutat davor. */
    internal fun joinOr(lines: List<String>): List<String> {
        if (lines.none { orLine.matches(it) }) return lines
        fun isItem(line: String) = (IngredientParser.hasBullet(line) || IngredientParser.startsWithAmount(line)) && line.length <= 80 && !Instructions.matches(line)
        val result = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i++]
            val last = result.indexOfLast { it.isNotBlank() }
            val other = orLine.find(line)?.groupValues?.get(1)
            if (other == null || last < 0 || !isItem(result[last])) { result += line; continue }
            val next = (i until lines.size).firstOrNull { lines[it].isNotBlank() }
            when {
                other.isNotEmpty() && !Instructions.matches(other) -> result[last] = result[last].trimEnd() + " oder " + other
                other.isEmpty() && next != null && isItem(lines[next]) -> { result[last] = result[last].trimEnd() + " oder " + IngredientParser.stripBullet(lines[next]); i = next + 1 }
                else -> result += line
            }
        }
        return result
    }

    private val stepNumber = Regex("""^\s*(?:schritt\s*)?\d{1,2}[.):]?\s*$""", ignore)
    private val stepStart = Regex("""^\s*\d{1,2}[.)]\s""")
    /** Notizen wie "3. -Zwiebeln(4 kleine), hinzugeben": Zutaten und Schritte in einem */
    private val numberedBullet = Regex("""^\s*\d{1,2}[.)]\s*[-–•*]""")
    private val partNames = setOf("soße", "sauce", "dressing", "teig", "belag", "füllung", "topping", "marinade", "glasur", "guss", "streusel", "boden", "beilage", "spiegeleier", "spiegelei", "rührei",
        "außerdem", "sonstiges", "garnitur", "deko")
    private val forPart = Regex("""^(?:für|zum|zur)\s[^.:\d]{2,40}$""", ignore)

    /** "Soße" oder "Für den Teig" ohne Doppelpunkt */
    private fun isPartName(plain: String) = plain.lowercase() in partNames || (forPart.matches(plain) && !Instructions.matches(plain) && ',' !in plain)

    /** Zeile der Zutatenliste im Wortlaut oder ein Zwischentitel wie "Für den Teig" */
    private class Item(val text: String, val heading: Boolean = false)

    /** [notes]: Tipps und Anmerkungen, die nach den Schritten kommen */
    private class Parts(val ingredients: List<Ingredient>, val steps: List<String>, val notes: List<String>, val items: List<Item> = emptyList())

    /** Trennt Zutaten von den Zeilen der Zubereitung, auch wenn eine Überschrift dafür fehlt. */
    private fun split(raw: List<String>, again: Boolean = false): Parts {
        val lines = joinOr(raw).let { all -> all.indexOfFirst { imprint.containsMatchIn(it.trim()) }.let { if (it > all.size / 3) all.subList(0, it) else all } }
        // Stehen beide in der Datei, ist die Einkaufsliste nur ein Auszug aus den Zutaten.
        val start = lines.indexOfFirst { isStart(it) && !missingHeading.matches(it) }.takeIf { it >= 0 } ?: lines.indexOfFirst { isStart(it) }
        val end = lines.indices.firstOrNull { it > start && (isPreparation(lines[it]) || isNote(lines[it])) } ?: lines.size
        val steps = mutableListOf<String>()
        val notes = mutableListOf<String>()
        val items = mutableListOf<Item>()
        val ingredients = if (start >= 0) underHeading(lines, start, end, steps, items) else inNotes(lines.subList(0, end), steps)
        var prepared = false
        var inNote = false
        var inTip = false
        for (line in lines.subList(end, lines.size)) when {
            // Umgebrochene Zeile eines Tipps
            inTip && line.trim().firstOrNull()?.isLowerCase() == true -> notes += line
            !inNote && tip.matches(line) -> {
                inTip = true
                if (notes.none { isNote(it) && isBareHeading(it) }) notes += "Tipps"
                notes += tip.find(line)!!.groupValues[1]
            }
            // Mit eigener Überschrift zählt nur, was darunter steht.
            !prepared && isPreparation(line) -> {
                prepared = true
                inNote = false
                steps.clear()
                line.substringAfter(':', "").trim(' ', '*').takeIf { it.isNotEmpty() }?.let { steps += it }
            }
            isNote(line) && isBareHeading(line) -> { inNote = true; notes += line }
            inNote && line.trimStart().startsWith("#") -> { inNote = false; steps += line }
            inNote -> notes += line
            else -> { inTip = false; steps += line }
        }
        fun useful(line: String) = !meta.matches(line.trim())
        val found = Parts(ingredients, steps.filter(::useful), notes.filter(::useful), items)
        if (again || ingredients.isEmpty()) return found
        // Ältere Versionen haben beim Speichern in der Bibliothek den ganzen Text noch einmal unter "Zubereitung" gesetzt.
        val inner = if (prepared) split(found.steps, true) else return found
        return if (inner.ingredients.map { it.name } == ingredients.map { it.name }) Parts(ingredients, inner.steps, inner.notes + found.notes, items) else found
    }

    private val timePattern = Regex("""(?:^|[\s·|])(?:(?:arbeits|gesamt|zubereitungs|koch|back)?zeit|dauer|fertig in)\s*:?\s*(?:ca\.?\s*|etwa\s*)?(\d[^·|\n:]{0,25}?(?:minuten|min|stunden?|std|h)\b\.?(?:\s*(?:und\s+)?\d{1,2}\s*(?:minuten|min)\b)?)""", ignore)
    private val onlyTime = Regex("""^\W*(?:ca\.?\s*)?(\d{1,3}(?:\s*[-–]\s*\d{1,3})?\s*(?:minuten|min|stunden?|std|h))\.?$""", ignore)

    /** Zubereitungszeit, falls angegeben: "25 Minuten" */
    fun time(text: String): String? = text.lines().firstNotNullOfOrNull { line -> (timePattern.find(line) ?: onlyTime.find(line.trim()))?.groupValues?.get(1) }
        ?.replace(rx("""\s*\b(?:min|minuten)\b\.?""", ignore), " Minuten")?.replace(rx("""\s*\b(?:std|h)\b\.?""", ignore), " Stunden")?.replace(rx("""\b1 Stunden"""), "1 Stunde")?.replace(rx("""\s+"""), " ")?.trim()

    private val sourceLine = Regex("""^\W*quelle\s*:\s*(\S.*)$""", ignore)
    /** "Pasta" oder "Herzhaft"; Keto und Vegan erkennt [Diet]. */
    private val category = Regex("""^\W*kategorien?\s*:[\s*_]*(\p{L}[^·|]*)""", ignore)

    /** "Für 200 g": Menge statt Portionen */
    private val yields = Regex("""^(?:für|ergibt)\s*:?\s*(?:ca\.?\s*)?(\d+\s*(?:g|kg|ml|l|stück|gläser|glas|flaschen?))\b\W*$""", ignore)

    private fun tidy(line: String) = IngredientParser.stripBullet(line).replace("**", "").replace("__", "")
        .replace(rx("""(?<=[\d½¼¾⅓⅔⅛])(?=(?:kg|g|mg|ml|cl|l|EL|TL)\b)"""), " ").replace(rx("""\s+"""), " ").trim().trimEnd(',', ';')

    internal fun clean(recipe: Recipe, diet: Diet): String = buildString {
        append("# ").append(recipe.title).append("\n\n")
        val kind = if (diet == Diet.OTHER) recipe.text.lines().firstNotNullOfOrNull { category.find(it) }?.groupValues?.get(1)?.trim(' ', '*', '_') else diet.label
        val info = listOfNotNull(kind?.let { "Kategorie: $it" }, time(recipe.text)?.let { "Zeit: $it" },
            recipe.text.lines().firstNotNullOfOrNull { l -> l.split('·').firstNotNullOfOrNull { yields.find(it.trim()) } }?.let { "Ergibt: ${it.groupValues[1]}" })
        if (info.isNotEmpty()) append(info.joinToString(" · ")).append("\n\n")
        if (recipe.variants.size > 1) {
            // Tipps, die für alle Fassungen gelten, stehen einmal am Ende.
            val shared = recipe.variants.map { split(it.text.lines()).notes }.reduce { a, b -> a.takeLast(a.asReversed().zip(b.asReversed()).takeWhile { (x, y) -> x == y }.size) }.dropWhile { !isNote(it) || !isBareHeading(it) }
            recipe.variants.forEach { append("## Variante: ").append(it.title).append("\n\n").append(cleanBody(it, "###", shared.size)).append('\n') }
            if (shared.isNotEmpty()) append(cleanNotes(shared, "##").trimStart())
        } else append(cleanBody(recipe, "##"))
        recipe.text.lines().firstNotNullOfOrNull { sourceLine.find(it) }?.let { setLength(trimEnd().length); append("\n\nQuelle: ").append(it.groupValues[1]) }
    }.trimEnd() + "\n"

    /** [shared]: So viele Zeilen der Tipps am Ende gehören nicht nur zu diesem Rezept. */
    private fun cleanBody(recipe: Recipe, level: String, shared: Int = 0) = buildString {
        val parts = split(recipe.text.lines())
        val own = parts.ingredients == recipe.ingredients
        // Ganze Zeilen sagen mehr als Name und Menge: "2 Zwiebeln, fein gewürfelt".
        val lines = parts.items.map { if (it.heading) it.text else tidy(it.text) }
        val whole = own && lines.indices.all { parts.items[it].heading || '\n' !in lines[it] } &&
            distinct(lines.filterIndexed { i, _ -> !parts.items[i].heading }.flatMap { IngredientParser.parseLine(it) }) == recipe.ingredients
        append(level).append(" Zutaten")
        recipe.servings?.let { append(" für ").append(it).append(if (it == 1) " Portion" else " Portionen") }
        append("\n")
        if (whole) lines.forEachIndexed { i, line ->
            val heading = parts.items[i].heading
            if (heading && parts.items.getOrNull(i + 1)?.heading != false) return@forEachIndexed
            if (heading || i == 0 || parts.items[i - 1].heading) append('\n')
            append(if (heading) "$level# " else "- ").append(line).append('\n')
        } else {
            append('\n')
            recipe.ingredients.forEach { append("- ").append(it).append(if (it.optional) " (schon da)" else "").append('\n') }
        }
        val steps = steps(if (own) parts.steps else recipe.text.lines())
        if (steps.isNotEmpty()) append('\n').append(level).append(" Zubereitung\n\n")
        steps.forEachIndexed { i, s -> append(i + 1).append(". ").append(s.replace("\n", "\n   ")).append('\n') }
        if (own) append(cleanNotes(parts.notes.dropLast(shared), level))
    }

    private fun cleanNotes(notes: List<String>, level: String) = buildString {
        var first = true
        for (note in notes) {
            val line = clean(note)
            if (line.isEmpty()) continue
            if (isNote(note) && isBareHeading(note)) { append('\n').append(level).append(' ').append(line.trimEnd(':')).append("\n"); first = true; continue }
            if (first) append('\n')
            // Im PDF umbrochene Zeile
            if (!first && line.first().isLowerCase()) { setLength(length - 1); append(' ') } else append("- ")
            append(line).append('\n')
            first = false
        }
    }

    /** Der Text ohne die Zutaten, falls er sie noch einmal aufzählt. */
    internal fun preparation(text: String, ingredients: List<Ingredient>): String {
        if (ingredients.isEmpty()) return text
        val own = split(text.lines())
        return if (own.ingredients.map { it.name } == ingredients.map { it.name }) (own.steps + own.notes).joinToString("\n") else text
    }

    private fun underHeading(lines: List<String>, start: Int, end: Int, rest: MutableList<String>, items: MutableList<Item>): List<Ingredient> {
        val ingredients = mutableListOf<Ingredient>()
        val missing = mutableListOf<Ingredient>()
        val inline = startHeading.find(lines[start])?.groupValues?.get(2).orEmpty()
        if (':' in inline) inline.substringAfter(':').trim(' ', '*').takeIf { it.isNotEmpty() && servings(it) == null }
            ?.split(rx("""[,;]\s+"""))?.forEach { items += Item(it); ingredients += IngredientParser.parseLine(it) }
        var target = ingredients
        var bulleted = false
        var emptyBullet = false
        var steps = false
        var heading: String? = null
        val body = lines.subList(start + 1, end)
        for ((i, line) in body.withIndex()) {
            val plain = line.trim().trim('*', '_', ' ')
            // Im PDF steht das Aufzählungszeichen manchmal allein in der Zeile davor.
            val bullet = IngredientParser.hasBullet(line) || (emptyBullet && plain.isNotEmpty())
            if (plain.isNotEmpty()) emptyBullet = IngredientParser.hasBullet(line) && IngredientParser.stripBullet(line).isEmpty()
            if (emptyBullet) continue
            fun amountFollows() = (i + 1 until body.size).firstOrNull { body[it].isNotBlank() }?.let { IngredientParser.startsWithAmount(IngredientParser.stripBullet(body[it])) } == true
            val marked = line.trimStart().startsWith("#")
            val isHeading = !bullet && (plain.endsWith(":") || marked || isPartName(plain))
            val isStep = Instructions.matches(line)
            fun step() { heading?.let { rest += it }; heading = null; rest += line }
            when {
                plain.isEmpty() -> rest += ""
                // Zwischentitel ohne Doppelpunkt direkt vor der ersten Menge
                !bullet && ingredients.isEmpty() && isDishName(plain) && amountFollows() -> Unit
                isHeading && missingHeading.matches(line) && ingredients.isNotEmpty() -> { target = missing; steps = false }
                // Unter "Tofu anbraten:" stehen Schritte, unter "Soße:" weitere Zutaten.
                isHeading -> {
                    target = ingredients
                    steps = isStep || (steps && marked && !isPartName(plain.trim('#', ' ')) && !amountFollows())
                    if (steps) rest += line.trim() else { heading = plain; items += Item(plain.trim('#', ' ').trimEnd(':'), true) }
                }
                // Ohne Überschrift beginnt die Zubereitung mit dem ersten ganzen Satz oder einer einzelnen Schrittnummer.
                !bullet && ingredients.isNotEmpty() && ((isStep && plain.endsWith(".")) || stepNumber.matches(line)) -> { steps = true; step() }
                steps || isStep -> step()
                // In einer Aufzählung ist eine Zeile ohne Punkt Fließtext, keine Zutat, außer sie sieht genau so aus.
                bulleted && !bullet && !isListLine(plain) -> step()
                meta.matches(plain) || (!bullet && isLeftover(plain)) -> Unit
                !bullet && servings(plain) != null && rx("portion|person|serving|ergibt|^für", ignore).containsMatchIn(plain) -> Unit
                else -> { bulleted = bulleted || bullet; heading = null; items += Item(line); target += IngredientParser.parseLine(line) }
            }
        }
        if (missing.isEmpty()) return distinct(ingredients)
        // Was in der zweiten Liste fehlt, ist schon da.
        fun same(a: Ingredient, b: Ingredient) = Planner.tokens(a.name).let { x -> Planner.tokens(b.name).let { y -> x.isNotEmpty() && y.isNotEmpty() && (x.containsAll(y) || y.containsAll(x)) } }
        return distinct(ingredients.map { i -> if (missing.any { same(it, i) }) i else i.copy(optional = true) } + missing.filter { m -> ingredients.none { same(it, m) } })
    }

    /** "Salz" braucht nur einmal dazustehen. */
    private fun distinct(list: List<Ingredient>) = list.filterIndexed { i, x -> x.amount != null || list.indexOfFirst { it == x } == i }

    /** Rest einer umgebrochenen Zeile wie "gerieben" */
    private fun isLeftover(plain: String) = !IngredientParser.startsWithAmount(plain) && plain.none { it.isUpperCase() } && !isFood(plain)

    private fun isFood(line: String) = Categories.of(line).let { it != Categories.OTHER && it != "Haushalt" } || Pantry.has(line)

    /** Notizen ohne Überschrift: Zutaten vor oder zwischen den Schritten. */
    private fun inNotes(lines: List<String>, rest: MutableList<String>): List<Ingredient> {
        val ingredients = mutableListOf<Ingredient>()
        val title = lines.indexOfFirst { it.isNotBlank() }
        val numbered = lines.count { numberedBullet.containsMatchIn(it) } >= 2
        fun isList(line: String) = IngredientParser.hasBullet(line) || numberedBullet.containsMatchIn(line)
        fun isStep(line: String) = Instructions.matches(line) || (stepStart.containsMatchIn(line) && !isList(line))
        /** "Pilze" oder "Olivenöl zum Anbraten" zwischen anderen Zutaten */
        fun isShortFood(line: String) = line.length <= 50 && line.split(' ').size <= 5 && line.last() !in ".!?:" && !isPartName(line) && (line[0].isUpperCase() || line.startsWith("optional")) && isFood(line)
        fun isItem(line: String) = isList(line) || (amountLine.matches(line) && !stepStart.containsMatchIn(line)) || IngredientParser.pantryList(line) != null
        val first = lines.indices.firstOrNull { it > title && lines[it].isNotBlank() && isStep(lines[it]) } ?: lines.size
        // Stehen die Zutaten nicht vorweg, stecken sie in den Schritten.
        val scattered = lines.subList(0, first).count { it.isNotBlank() && isItem(it) } < 3
        val actions = mutableListOf<String>()
        var begun = numbered
        for ((i, line) in lines.withIndex()) {
            val plain = line.trim().trim('*', '_', ' ')
            when {
                plain.isEmpty() -> rest += ""
                i == title && !isItem(line) -> if (line.length > 80) rest += line
                // "5 Min." und "Für 200 g" über den Zutaten
                ingredients.isEmpty() && !begun && (onlyTime.matches(plain) || yields.matches(plain)) -> Unit
                isStep(line) -> {
                    begun = true
                    rest += line
                    if (scattered) { actions += line; ingredients += IngredientParser.findInText(line) }
                }
                !isList(line) && (plain.startsWith("#") || plain.endsWith(":") || isPartName(plain)) -> rest += line
                line.length <= 80 && servings(line) == null && (isItem(line) || (!begun && isShortFood(plain))) -> {
                    val found = IngredientParser.parseLine(line).let { list -> if (list.size > 1) list else IngredientParser.findInText(line).takeIf { it.size > 1 && !IngredientParser.startsWithAmount(IngredientParser.stripBullet(line)) } ?: list }
                    if (!begun || found.any { it.amount != null || isFood(it.name) }) ingredients += found
                    if (begun) rest += line
                }
                servings(line) == null || line.length > 80 -> rest += line
            }
        }
        // "Tomatenmark andünsten": Ohne eigene Liste zählt, was die Schritte nennen.
        val foods = if (scattered) actions.flatMap { foods(it) } else emptyList()
        if (ingredients.size >= 2 || (actions.size >= 2 && foods.map { it.name }.distinct().size >= 3)) for (food in foods) {
            if (Cooking.mentioned(food.name, ingredients).isEmpty()) ingredients += food
        }
        return distinct(ingredients)
    }

    private val amountLine = Regex("""^\s*(?:ca\.?\s*|~\s*)?(?:\d|[½¼¾⅓⅔⅛]).*\p{L}{2}.*$""")
    private val foodWord = Regex("""(?:\b(passiert|gehackt|stückig|geschält|getrocknet|gefroren|geräuchert)e[nrsm]?\s+)?(\p{Lu}[\p{L}-]{2,})""")
    /** Küchengeräte und Sammelbegriffe, die keine Einkäufe sind */
    private val notBought = Regex("""(?:stampfer|presse|reibe|topf|pfanne|schüssel|schale|messer|papier|form|blech|mühle|schäler|sieb|löffel|wasser|brett|zange|gabel|glas|teller|deckel|ofen|herd|hitze)n?$|""" +
        """^(?:soßen?|saucen?|teig|belag|füllung|gemüse|fleisch|masse|mischung|salat|suppe|nudelwasser|eis)$""", ignore)

    private fun foods(line: String): List<Ingredient> = foodWord.findAll(IngredientParser.stripBullet(line).replace(rx("""\([^)]*\)"""), " "))
        .filter { m -> !notBought.containsMatchIn(m.groupValues[2]) && isFood(m.groupValues[2]) }
        .map { m -> Ingredient(m.groupValues[1].let { if (it.isEmpty()) "" else it + "e " } + m.groupValues[2]) }.toList()

    private val noteName = Regex("""\b(?:einkaufslisten?|anleitung|readme|agents?|übergabe|uebergabe|muse)\b""")

    /** Notizen und Anleitungen im Rezeptordner sind keine Rezepte, auch wenn sie Beispielzutaten enthalten. */
    fun isRecipe(fileName: String, recipe: Recipe) = recipe.ingredients.isNotEmpty() && !noteName.containsMatchIn(Sync.key(fileName))

    private fun isDishName(line: String) = !IngredientParser.startsWithAmount(line) && ' ' !in line && !Pantry.has(line) && Categories.of(line) == Categories.OTHER

    private val notAStep = Regex("""^(?:\d+\s*(?:personen|person|portionen|portion)|zubereitung\b[^:]*:)$""", ignore)
    private val sentenceEnd = Regex("""(?<=[.!?])(?<!\b(?:ca|min|Min|Std|evtl|ggf|bzw|Nr|z\. ?B|\d)\.)\s+(?=[A-ZÄÖÜ])""")

    /** Die Zubereitung als einzelne Schritte für den Kochmodus; Tipps stehen zusammen am Ende. */
    fun steps(text: String): List<String> {
        val parts = split(text.lines())
        val steps = steps(parts.steps)
        val notes = parts.notes.map { clean(it).let { n -> if (isNote(it) && isBareHeading(it)) n.trimEnd(':') else n } }.filter { it.isNotEmpty() }
        // Nur eine Überschrift ohne Inhalt ist kein Tipp.
        return if (notes.size < 2) steps else steps + notes.reduce { a, b -> if (b.first().isLowerCase()) "$a $b" else "$a\n$b" }
    }

    /** Die Tipps am Ende von [steps] */
    fun isTips(step: String) = step.substringBefore('\n').let { isNote(it) && isBareHeading(it) }

    private fun clean(raw: String) = IngredientParser.stripBullet(raw.replace("**", "").replace("__", "").replace(rx("""\s+"""), " ").trim()).replace(rx("""^#+\s*"""), "")

    /** Zeile einer Zutatenliste, keine umgebrochene Zeile eines Satzes */
    internal fun isListLine(line: String) = line.length <= 60 && !line.endsWith(".") && !Instructions.matches(line) &&
        (IngredientParser.pantryList(line) != null || (IngredientParser.startsWithAmount(line) && IngredientParser.parseLine(line).any { it.unit.isNotEmpty() || isFood(it.name) }))

    /** "10min auf 150° Umluft", darunter "10min auf 180°" */
    private val minutes = Regex("""^\d{1,3}\s*min""", ignore)

    private fun steps(lines: List<String>): List<String> {
        val steps = mutableListOf<StringBuilder>()
        // "3. -Zwiebeln hinzugeben" und darunter weitere Punkte: Nur die Zahl beginnt einen neuen Schritt.
        val byNumber = lines.count { numberedBullet.containsMatchIn(it) } >= 2
        var fresh = true
        var next = 1
        var titled = false
        var before = ""
        var beforeBullet = false
        for (raw in lines) {
            val line = raw.replace("**", "").replace("__", "").replace(rx("""\s+"""), " ").trim()
            if (line.isEmpty() || stepNumber.matches(line) || notAStep.matches(line)) { fresh = true; continue }
            val bullet = IngredientParser.hasBullet(line)
            val marked = line.startsWith("#")
            // "2 Anbraten" zählt nur als Schrittnummer, wenn die Zahl an der Reihe ist; "2 Eier" im Fließtext nicht.
            val counted = Regex("""^$next\s+(?=\p{Lu})""").containsMatchIn(line)
            val plain = IngredientParser.stripBullet(line)
            val numbered = counted || numberedBullet.containsMatchIn(line) || rx("""^(?:\d{1,2}[.)]|schritt \d{1,2}\s*[:.)–-])\s+""", ignore).containsMatchIn(plain)
            val clean = plain.replace(rx("""^#+\s*"""), "").replace(rx("""^(?:\d{1,2}[.)]|schritt \d{1,2}\s*[:.)–-])\s+""", ignore), "")
                .let { if (counted) it.substringAfter(' ').trim() else it }
            // Nur ein Aufzählungszeichen oder eine Raute: Der Text folgt in der nächsten Zeile.
            if (clean.isEmpty()) { fresh = true; continue }
            val last = steps.lastOrNull()
            when {
                last == null -> steps += StringBuilder(clean)
                byNumber -> if (numberedBullet.containsMatchIn(line)) steps += StringBuilder(clean) else last.append('\n').append(clean)
                marked -> steps += StringBuilder(clean)
                // "Pasta kochen" und darunter die Beschreibung
                titled && !numbered && !fresh && !clean.first().isLowerCase() -> last.append('\n').append(clean)
                last.last() == ')' && clean.first().isDigit() && !isListLine(clean) -> steps += StringBuilder(clean)
                // Zwischenüberschriften und Mengenlisten gehören zum selben Schritt.
                last.endsWith(":") || (bullet && !Instructions.matches(line)) || (!numbered && !fresh && isListLine(clean) && before.length <= 60) -> last.append('\n').append(clean)
                fresh || bullet || numbered || last.last() in ".!?" || beforeBullet || isListLine(before) || (minutes.containsMatchIn(clean) && minutes.containsMatchIn(before)) -> steps += StringBuilder(clean)
                // Im PDF umbrochene Zeile
                else -> last.append(' ').append(clean)
            }
            fresh = false
            before = clean
            beforeBullet = bullet
            if (numbered) next++
            titled = (marked || (clean.length <= 40 && clean.last() !in ".!?:" && (numbered || ' ' !in clean || isPartName(clean)))) && steps.last().endsWith(clean)
        }
        // Ein einziger Absatz ist zum Kochen zu lang.
        return steps.map { it.toString() }.let { if (it.size == 1) it[0].split(sentenceEnd) else it }
    }

    /** Angaben für Suchmaschinen in einer Internetseite */
    internal fun scripts(html: String): List<Any> = Regex("""<script[^>]*application/ld\+json[^>]*>(.*?)</script>""", setOf(ignore, RegexOption.DOT_MATCHES_ALL)).findAll(html)
        .mapNotNull { m -> runCatching { JSONTokener(m.groupValues[1].trim()).nextValue() }.getOrNull() }.toList()

    private fun parseHtml(name: String, html: String): Recipe {
        scripts(html).firstNotNullOfOrNull { JsonRecipes.all(name, it).firstOrNull() }?.let { return it }
        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(ignore, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { htmlToText(it) }?.ifBlank { null }
        return parseText(title ?: name, htmlToText(html))
    }

    private val entities = mapOf("nbsp" to " ", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "amp" to "&", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "szlig" to "ß", "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü",
        "frac12" to "½", "frac14" to "¼", "frac34" to "¾", "frac13" to "⅓", "frac23" to "⅔", "deg" to "°", "ndash" to "–", "mdash" to "—", "hellip" to "…", "bull" to "•", "middot" to "·", "times" to "×", "eacute" to "é", "egrave" to "è",
        "ecirc" to "ê", "agrave" to "à", "acirc" to "â", "ccedil" to "ç", "icirc" to "î", "ocirc" to "ô", "ucirc" to "û", "ntilde" to "ñ", "bdquo" to "„", "ldquo" to "“", "rdquo" to "”", "sbquo" to "‚", "lsquo" to "‘", "rsquo" to "’",
        "laquo" to "«", "raquo" to "»", "euro" to "€", "copy" to "©", "reg" to "®", "shy" to "", "ensp" to " ", "emsp" to " ", "thinsp" to " ")

    /** [headings]: Überschriften bekommen Rauten. */
    fun htmlToText(html: String, headings: Boolean = false): String = html
        .replace(Regex("""<(script|style|head)\b.*?</\1>|<!--.*?-->""", setOf(ignore, RegexOption.DOT_MATCHES_ALL)), "")
        .replace(rx("""\s*\n\s*"""), " ")
        .let { if (headings) it.replace(rx("""<h([1-6])\b[^>]*>""", ignore)) { m -> "\n" + "#".repeat(m.groupValues[1].toInt()) + " " } else it }
        .replace(rx("""<li\b[^>]*>""", ignore), "\n- ")
        .replace(rx("""<(br|/p|/div|/li|/h\d|/tr|/ul|/ol|p|div|h\d|ul|ol)\b[^>]*>""", ignore), "\n")
        .replace(rx("""</t[dh]>""", ignore), " ")
        .replace(rx("""<[^>]+>"""), "")
        .replace(rx("""&(?:#(\d{1,6})|#[xX]([0-9a-fA-F]{1,6})|([a-zA-Z]+\d{0,2}));""")) { m ->
            val (decimal, hex, name) = m.destructured
            if (name.isNotEmpty()) entities[name] ?: m.value
            else (decimal.toIntOrNull() ?: hex.toIntOrNull(16))?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: ""
        }
        .lines().joinToString("\n") { it.trim() }.replace(rx("""\n{3,}"""), "\n\n").trim()
}
