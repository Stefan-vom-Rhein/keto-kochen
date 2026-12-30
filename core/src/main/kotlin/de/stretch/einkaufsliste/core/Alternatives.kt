package de.stretch.einkaufsliste.core

/** "Parmesan oder Bergkäse": Von mehreren genannten Zutaten wird nur eine gebraucht. */
internal object Alternatives {
    private val ignore = RegexOption.IGNORE_CASE
    private const val OR = """(?:oder|alternativ|ersatzweise|wahlweise|beziehungsweise|bzw\.?)"""
    private val inParens = Regex("""\s*\(\s*$OR\s*:?\s+([^()]+)\)""", ignore)
    private val listInParens = Regex("""\s*\((?:z\.\s?B\.\s*)?(\p{Lu}[^()\d]*\soder\s+\p{Lu}[^()\d]*)\)""")
    private val word = Regex("""[,;]?\s+$OR\s*:?\s+""", ignore)
    /** "Sahne/Milch", aber nicht "Zehe/n" */
    private val slash = Regex("""(?<=\p{Ll})\s*/\s*(?=\p{Lu}\p{Ll})""")
    private val filler = Regex("""^(?:entweder|auch|evtl\.?|eventuell|lieber|gerne?|notfalls|einfach|nur|z\.\s?B\.|zum Beispiel|etwa|wie)\s+""", ignore)
    /** Keine echte Wahl: "oder andere Nudeln", "oder mehr", "oder so" */
    private val vague = Regex("""^(?:ander|ähnlich|vergleichbar|sonstig|beliebig|mehr|weniger|etwas|was|so\b|nach|je|irgend|eigene|kein|nichts|ohne|weglassen|gar\b|ganz\b|dergleichen)""", ignore)
    private val preposition = Regex("""^(?:aus|in|im|vom|von|mit|zum|zur|für|auf|als)\s""", ignore)
    private val kind = Regex("""^(?:rot|gelb|grün|weiß|braun|schwarz|hell|dunkel|süß|scharf|mild|orange)$""", ignore)
    /** Ohne \b, das vor Umlauten nicht überall greift ("Öl") */
    private val noun = Regex("""(?<![\p{L}\p{N}])\p{Lu}[\p{L}-]+.*$""")
    private val notProduct = setOf("TK", "Dose", "Glas", "Größe")

    /** Oberbegriffe, hinter denen steht, welche Sorte gemeint ist: "Käse, Cheddar oder Gouda" */
    private val general = setOf("käse", "reibekäse", "pilze", "nudeln", "pasta", "gemüse", "kräuter", "nüsse", "beeren", "obst", "früchte", "fisch", "brot", "kohl", "bohnen", "salat",
        "kerne", "samen", "gewürze", "schnaps", "likör", "topping", "toppings", "garnitur", "deko", "beilage", "belag", "getreide", "süßungsmittel")
    /** Hier ist die Sorte allein kein Name: "Hack, Rind oder Schwein" */
    private val incomplete = setOf("hack", "hackfleisch", "fleisch", "öl", "brühe", "fond", "milch", "mehl", "essig", "filet", "wurst", "gulasch", "sahne", "joghurt", "reis", "zucker", "wein", "tomaten")
    /** "Rinder- oder Gemüsebrühe": gemeinsamer zweiter Wortteil */
    private val endings = listOf("brühe", "fond", "hackfleisch", "hack", "fleisch", "filet", "öl", "essig", "käse", "milch", "sahne", "soße", "sauce", "brot", "brötchen", "mehl", "saft", "zwiebeln",
        "zwiebel", "tomaten", "bohnen", "joghurt", "schinken", "wurst", "würstchen", "pilze", "nüsse", "kerne", "salat", "kohl", "nudeln", "reis", "zucker", "butter", "creme", "pulver", "kartoffeln",
        "schokolade", "nusskerne", "linsen", "wein", "essenz", "sirup", "eis", "teig", "gewürz", "paprika", "beeren")

    /** Vereinheitlicht die Schreibweisen zu "A oder B". */
    fun normalize(text: String): String = text
        .replace(inParens, " oder $1").replace(listInParens, ", $1").replace(word, " oder ")
        .let { t -> if ('/' in t && !t.split(slash).all { Pantry.has(it) }) t.replace(slash, " oder ") else t }

    /**
     * Name mit allen Möglichkeiten, "A oder B" beziehungsweise "Käse, A oder B".
     * Null, wenn das "oder" keine Wahl zwischen Zutaten beschreibt ("fein gehackt oder gerieben").
     */
    fun name(text: String, shorten: (String) -> String): String? {
        if (" oder " !in text) return null
        val pieces = text.split(rx("""[,;](?!\d)\s*""")).map { it.trim() }
        val at = pieces.indexOfFirst { " oder " in it }
        if (at < 0) return null
        val before = pieces.take(at).map(shorten)
        val all = pieces[at].split(" oder ").map { it.trim().replace(filler, "").trim() }.map { shorten(it) + if (it.endsWith("-")) "-" else "" }.filter { it.isNotEmpty() }
        val choices = all.filterNot { vague.containsMatchIn(it) }
        if (choices.isEmpty()) return null
        if (expand(choices) == null) return choices[0].takeIf { at == 0 && noun.containsMatchIn(it) }
        if (before.isEmpty()) return choices.joinToString(" oder ")
        if (choices.size < 2) return null
        return when {
            at == 1 && base(before[0]).let { it in general || it in incomplete } -> before[0] + ", " + choices.joinToString(" oder ")
            before.all { noun.containsMatchIn(it) } -> (before + choices).joinToString(" oder ")
            else -> null
        }
    }

    private fun base(name: String) = name.substringAfterLast(' ').lowercase()

    fun of(ingredient: Ingredient): List<Ingredient> {
        if (" oder " !in ingredient.name) return emptyList()
        val before = ingredient.name.substringBeforeLast(", ", "")
        val names = expand(ingredient.name.substringAfterLast(", ").split(" oder ").map { it.trim() }.filter { it.isNotEmpty() }).orEmpty().distinct()
        if (names.size < 2) return emptyList()
        return names.map { n ->
            val own = if (IngredientParser.startsWithAmount(n)) IngredientParser.parseLine(n).firstOrNull() else null
            (own ?: Ingredient(if (base(before) in incomplete) "$before $n" else n, ingredient.amount, ingredient.unit)).copy(optional = ingredient.optional)
        }
    }

    /** Ergänzt verkürzte Angaben: "passierte oder gehackte Tomaten", "Rinder- oder Gemüsebrühe", "Paprika rot oder gelb". */
    private fun expand(choices: List<String>): List<String>? {
        val result = choices.mapIndexed { i, c ->
            val next = choices.drop(i + 1).firstNotNullOfOrNull { noun.find(it)?.value }
            when {
                c in notProduct || preposition.containsMatchIn(c) -> return null
                c.endsWith("-") && next != null -> endings.firstOrNull { next.substringBefore(' ').lowercase().endsWith(it) }?.let { c.dropLast(1) + it } ?: return null
                noun.containsMatchIn(c) -> c
                // Ein Eigenschaftswort vor dem gemeinsamen Hauptwort
                next != null && rx("""^[\p{Ll} -]+e[rsnm]?$""").matches(c) -> "$c ${next.removePrefix("TK-")}"
                i > 0 && kind.matches(c) -> noun.find(choices[0])!!.value.substringBefore(' ') + " " + c
                else -> return null
            }
        }
        return result.takeIf { all -> all.all { it.split(' ').size <= 7 } }
    }
}
