package de.stretch.einkaufsliste.core

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/** Kein Text, egal wie kaputt, darf die App zum Absturz bringen. */
class RobustTest {
    private fun everything(title: String, text: String) {
        val recipe = RecipeParser.parse(title, text)
        val steps = RecipeParser.steps(text)
        RecipeParser.steps(recipe.text)
        steps.forEach { Cooking.timers(it); Cooking.mentioned(it, recipe.ingredients) }
        RecipeParser.isRecipe(title, recipe)
        recipe.ingredientsFor(3).forEach { it.toString(); ShoppingList.isHome(it) }
        RecipeParser.steps(RecipeParser.parse("x", recipe.toMarkdown()).text)
        Planner.inlineRecipes(title, text).forEach { RecipeParser.steps(it.text); it.toMarkdown() }
        Planner.dishName(title, text)
        Planner.bestMatch(title, listOf(text, "", "Chili")) { it }
        AgentText.read(text)
        // Beim Prüfen vor dem Speichern: Die saubere Fassung muss selbst wieder lesbar sein.
        val draft = RecipeDraft.of(recipe)
        RecipeDraft.of(RecipeParser.parse("", draft.markdown)).markdown
        Diet.of(title, recipe)
        Choice(recipe).let { c -> c.isOpen; c.result(); recipe.variants.indices.forEach { c.choose(it).title }; c.current.ingredients.forEachIndexed { i, x -> x.options.indices.forEach { o -> c.choose(i, o).result() } } }
        text.lines().forEach { Scan.fix(it) }
        Web.link(text)
        ShoppingList.toText(ShoppingList.addRecipe(emptyList(), recipe.ingredients, title), true)
        text.lines().forEach { IngredientParser.parseLine(it); IngredientParser.parseAmount(it); Instructions.matches(it) }
    }

    @Test fun leereAufzaehlungszeichen() {
        val text = "Zutaten:\n- 200 g Nudeln\n\nZubereitung:\n-\n- Nudeln kochen.\n•\n1.\n- \nAbgießen."
        assertEquals(listOf("Nudeln kochen.", "Abgießen."), RecipeParser.steps(text))
        everything("Nudeln", text)
    }

    @Test fun zufaelligeTexte() {
        val parts = listOf("-", "•", "*", "- ", "[ ]", "[x]", "#", "##", "# ", "**", "__", "1.", "2)", "3", "1", "½", "/", "1/2", "1 /", "0/0", ",", ", ", ";", ":", "(", ")", "()", ".", "...", "!", "–",
            "oder", " oder ", "ODER", "oder:", "alternativ", "Variante 1:", "Variante 2:", "## Variante: Pizza", "## Pizza", "## Focaccia", "Tipp:", "Tipps", "½2 TL", "l00 g", "Zutaten", "Zutaten:", "Zutaten für 4 Personen:", "Zubereitung", "Zubereitung:", "Einkaufsliste:", "Einkaufsliste", "Zutatenliste Chili (4 Personen):", "Rezept:", "Dressing:",
            "200 g", "g", "ml", "EL", "1 EL Öl", "Salz und Pfeffer", "Salz", "und", "&", "ca.", "bis", "10-", "10 Minuten", "eine halbe Stunde", "99999999999999999999", "1,5.5", "Butter(20gr)", "Kochen", "anbraten",
            "Alles verrühren.", "Zwiebel", "zwiebel", "optional", "(schon da)", "zu Hause", "zum", "zum Garnieren", "statt", " ", "\t", "\u00a0", "\u000B", "\r", "\r\n", "\n", "\n", "\n", "\n\n", "\uFEFF", "😀", "ß", "<br>", "<li>", "<p>", "&nbsp;", "&#0;", "&#999999;", "{", "}", "[", "]", "\"zutaten\":", "[\"a\"]", "null", "https://x.de/a")
        val random = Random(42)
        val problems = linkedMapOf<String, String>()
        repeat(60_000) {
            val text = buildString { repeat(random.nextInt(1, 14)) { append(parts.random(random)); if (random.nextInt(3) == 0) append(' ') } }
            val title = buildString { repeat(random.nextInt(0, 3)) { append(parts.random(random)) } }
            try { everything(title, text) } catch (e: Throwable) {
                val at = e.stackTrace.firstOrNull { "einkaufsliste" in it.className }
                problems.getOrPut("$e bei $at") { (title + " | " + text).replace("\n", "\\n") }
            }
        }
        if (problems.isNotEmpty()) fail(problems.entries.joinToString("\n", "\n") { (k, v) -> "$k\n    Text: $v" })
    }
}
