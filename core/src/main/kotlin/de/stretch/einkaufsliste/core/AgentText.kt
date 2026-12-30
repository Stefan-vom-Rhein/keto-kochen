package de.stretch.einkaufsliste.core

/** [extra]: reine Einkaufsposten ohne Rezept, z. B. unter "Einkaufsliste extra:". */
data class FoundRecipe(val recipe: Recipe, val extra: Boolean = false)

/**
 * Liest Notizen, wie sie ein Agent schreibt: Fließtext mit mehreren Listen "Zutatenliste <Gericht> (4 Personen):",
 * dazugehörigen Abschnitten wie "Dressing <Gericht>:" und "Einkaufsliste extra:".
 */
object AgentText {
    private val listHeading = Regex(
        """^[#*_\s]*(zutatenliste|zutaten|einkaufsliste)\b[ \t]*(?:für\s+|:\s*(?=\p{L}))?([^:(]*?)\s*(?:\(([^)]*)\))?\s*(:?)[*_\s]*$""", RegexOption.IGNORE_CASE)
    private const val EXTRA = "Einkaufsliste extra"
    fun isExtra(recipe: Recipe) = recipe.title == EXTRA

    private val partHeading = Regex("""^[#*_\s]*(?:dressing|soße|sauce|marinade|topping|teig|füllung|belag|glasur)\b""", RegexOption.IGNORE_CASE)

    private class Block(val heading: String?, val lines: MutableList<String> = mutableListOf()) {
        val text get() = (listOfNotNull(heading) + lines).joinToString("\n")
    }

    private class Draft(val title: String, val servings: Int?, val extra: Boolean) {
        val ingredients = mutableListOf<Ingredient>()
        val notes = mutableListOf<String>()
    }

    private fun named(heading: String): MatchResult? = listHeading.find(heading)?.takeIf { m ->
        val clear = m.groupValues[4].isNotEmpty() || heading.trimStart().startsWith("#") || !m.groupValues[1].equals("zutaten", true)
        clear && (m.groupValues[1].equals("einkaufsliste", true) ||
            (m.groupValues[2].any(Char::isLetter) && RecipeParser.servings(m.groupValues[2]) == null))
    }

    private fun blocks(text: String): List<Block> {
        val result = mutableListOf<Block>()
        var gap = true
        for (raw in RecipeParser.joinOr(text.lines())) {
            val line = raw.trim()
            val bullet = IngredientParser.hasBullet(line)
            val heading = !bullet && line.isNotEmpty() && (line.trimEnd('*', '_').endsWith(":") || line.startsWith("#") || named(line) != null)
            when {
                line.isEmpty() -> gap = true
                heading -> { result += Block(line); gap = false }
                // Eine Leerzeile vor einem Aufzählungspunkt trennt die Liste nicht von ihrer Überschrift.
                result.isEmpty() || (gap && !bullet) -> { result += Block(null, mutableListOf(line)); gap = false }
                else -> { result.last().lines += line; gap = false }
            }
        }
        return result
    }

    /** Leer, wenn der Text keine benannten Zutatenlisten enthält. */
    fun parse(text: String): List<FoundRecipe> {
        val blocks = blocks(cleanText(text))
        val lists = LinkedHashMap<Block, Draft>()
        for (block in blocks) {
            val m = block.heading?.let { named(it) } ?: continue
            val extra = m.groupValues[1].equals("einkaufsliste", true)
            val title = if (extra) EXTRA else m.groupValues[2].trim(' ', '*', '_')
            val draft = Draft(title, RecipeParser.servings(m.groupValues[3]), extra)
            val (steps, items) = block.lines.filterNot { Variants.isOr(it) }.partition { Instructions.matches(it) }
            draft.ingredients += items.flatMap { IngredientParser.parseLine(it) }
            if (m.groupValues[3].isNotBlank()) draft.notes += m.groupValues[3].trim()
            if (steps.isNotEmpty()) draft.notes += steps.joinToString("\n")
            lists[block] = draft
        }
        val dishes = lists.values.filter { !it.extra }
        var previous = dishes.firstOrNull()
        for (block in blocks) {
            val own = lists[block]
            if (own != null) {
                if (!own.extra) previous = own
                continue
            }
            val last = previous ?: continue
            val byTitle = dishes.filter { (block.heading ?: block.text).contains(it.title, ignoreCase = true) }
            val words = block.heading?.let { Planner.tokens(it) }.orEmpty()
            val byIngredient = dishes.filter { d -> d.ingredients.any { i -> Planner.tokens(i.name).any { it in words } } }.take(1)
            val targets = byTitle.ifEmpty { byIngredient }.ifEmpty { listOf(last) }
            targets.forEach { it.notes += block.text }
            if (block.heading != null && partHeading.containsMatchIn(block.heading)) {
                val atHome = IngredientParser.isAtHome(block.heading)
                targets.first().ingredients += block.lines.filter { IngredientParser.hasBullet(it) && !Instructions.matches(it) }
                    .flatMap { IngredientParser.parseLine(it) }.map { if (atHome) it.copy(optional = true) else it }
            }
        }
        // Steht zwischen zwei Listen nur "oder", wird eines der beiden Gerichte gekocht.
        val groups = mutableListOf<MutableList<Draft>>()
        var or = false
        for (block in blocks) {
            val draft = lists[block]?.takeIf { it.ingredients.isNotEmpty() }
            if (draft != null) { if (or && groups.isNotEmpty() && !draft.extra && !groups.last()[0].extra) groups.last() += draft else groups += mutableListOf(draft) }
            or = Variants.isOr(block.lines.lastOrNull() ?: block.heading.orEmpty())
        }
        return groups.map { group ->
            val recipes = group.map { Recipe(it.title, it.servings, it.ingredients, it.notes.filterNot { n -> Variants.isOr(n) }.joinToString("\n\n")) }
            FoundRecipe(either(recipes), group[0].extra)
        }
    }

    /** Ein Eintrag für mehrere Gerichte, von denen eines gewählt wird. Gibt es eines davon in mehreren Fassungen, steht jede zur Wahl. */
    fun either(recipes: List<Recipe>): Recipe = recipes.singleOrNull() ?: recipes.flatMap { r -> r.variants.indices.map { i -> Choice(r, i).run { current.copy(title = title) } }.ifEmpty { listOf(r) } }
        .let { all -> all[0].copy(title = recipes.joinToString(" oder ") { it.title }, text = "", variants = all) }

    /** Wie [parse], erkennt aber auch ein einzelnes Rezept ohne benannte Listen. */
    fun read(text: String): List<FoundRecipe> = parse(text).ifEmpty {
        val name = cleanText(text).lines().firstOrNull { it.isNotBlank() }?.trim(' ', '#', '*', ':')?.take(60) ?: return emptyList()
        val recipe = RecipeParser.parse(name, text)
        if (recipe.ingredients.isEmpty()) emptyList() else listOf(FoundRecipe(recipe))
    }
}
