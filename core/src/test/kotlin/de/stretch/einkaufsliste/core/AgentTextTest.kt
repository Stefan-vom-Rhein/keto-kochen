package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentTextTest {
    /** So etwas schreibt ein Agent in den Chat, wenn er kein Format vorgegeben bekommt. */
    private val text = javaClass.getResource("/geteilter-text.txt")!!.readText()

    private fun check(found: List<Recipe>) {
        assertEquals(listOf("Nudelsalat", "Rote-Bete-Salat", "Einkaufsliste extra"), found.map { it.title })
        val (nudel, bete, extra) = found
        assertEquals(4, nudel.servings)
        assertEquals(
            listOf("300 g Gabelspaghetti", "1 Glas Miracel Whip Vegan", "1 Packung italienische Kräuter Salatsauce", "100 ml Hafer-Sahne",
                "1 EL Zucker", "2 Paprika", "1 Dose Mais", "2 Frühlingszwiebeln", "1 Bund Basilikum"),
            nudel.ingredients.filter { !it.optional }.map { it.toString() })
        assertEquals(listOf("Tofu"), nudel.ingredients.filter { it.optional }.map { it.name })
        assertTrue("In Erdnussöl anbraten" in nudel.text && "Wasser rauspressen" in nudel.text)
        assertEquals(listOf("Rote Bete", "Apfel", "Feta", "Walnüsse"), bete.ingredients.filter { !it.optional }.map { it.toString() })
        assertEquals(listOf("3 EL Olivenöl", "1,5 EL Condimento Bianco di Modena oder Kräuteressig", "Salz", "Pfeffer", "1 TL Senf"),
            bete.ingredients.filter { it.optional }.map { it.toString() })
        assertTrue("Alles verrühren" in bete.text && "Erdnussöl" !in bete.text)
        assertEquals(listOf("250 ml Sole e Sapore Condimento Bianco di Modena"), extra.ingredients.map { it.toString() })
    }

    @Test fun text() {
        val found = AgentText.read(text)
        check(found.map { it.recipe })
        assertEquals(listOf(false, false, true), found.map { it.extra })
    }

    @Test fun kalendertermin() {
        check(Planner.inlineRecipes("Grillfest", text))
        check(Planner.inlineRecipes("Grillfest", text.replace("\n", "<br>")))
    }

    @Test fun bibliothekBehaeltAlles() = AgentText.read(text).forEach { (recipe) ->
        val again = RecipeParser.parse("x", recipe.toMarkdown())
        assertEquals(recipe.title, again.title)
        assertEquals(recipe.servings, again.servings)
        assertEquals(recipe.ingredients, again.ingredients)
    }

    /** Gleicher Inhalt ohne benannte Listen: Schritte und Notizen dürfen nicht zu Zutaten werden. */
    @Test fun schritteSindKeineZutaten() {
        val loose = "Decke mitbringen\n- Tofu auftauen\n- Stuhl mitnehmen\n\nZutaten:\n- 2 Paprika\n- Salz\n\nTofu anbraten:\n" +
            "- In Erdnussöl anbraten, das verträgt Hitze gut.\n- Würzen mit Salz, Pfeffer, Paprika edelsüß.\n- Pfanne\n\nSoße:\n- Sahne\n- 10 Minuten ziehen lassen"
        assertEquals(listOf("Paprika", "Salz", "Sahne"), RecipeParser.parse("x", loose).ingredients.map { it.name })
        assertEquals(listOf("2 Eier"), RecipeParser.parse("x", "- 2 Eier\n- Decke mitbringen\n- Alles verrühren").ingredients.map { it.toString() })
        for (step in listOf("Würzen mit Salz, Pfeffer", "Am Ende 1 EL Sojasauce in die Pfanne", "Wasser rauspressen", "1. Backen bei 180 Grad", "20 Min. backen",
            "Olivenöl nicht zum Tofu-Braten nehmen", "Vegetarisch geht zur Not auch")) assertTrue(Instructions.matches(step), step)
        for (item in listOf("Öl zum Braten", "3 Eier", "Zucker, erst 1 EL, dann abschmecken", "Schweinebraten", "gehackte Mandeln", "Backpulver", "Nach Belieben Chili",
            "Tofu (TK, schon da)", "Reis", "1 Minze", "Braten", "2 Stangen Lauch", "Hafer-Sahne statt Milch, 80-100 ml, bei Bedarf etwas Wasser"))
            assertTrue(!Instructions.matches(item), item)
    }

    @Test fun nachGericht() {
        var list = ShoppingList.add(emptyList(), listOf(Ingredient("Klebeband")))
        list = ShoppingList.addRecipe(list, listOf(Ingredient("Reis"), Ingredient("Paprika", 2.0), Ingredient("Salz")), "Pfanne")
        list = ShoppingList.addRecipe(list, listOf(Ingredient("Feta"), Ingredient("Paprika", 1.0)), "Auflauf")
        fun shape(byDish: Boolean) = ShoppingList.groups(list, byDish).map { (t, g) -> t to g.map { it.name } }
        assertEquals(listOf("Pfanne" to listOf("Reis"), "Auflauf" to listOf("Feta"), ShoppingList.SHARED to listOf("Paprika"),
            ShoppingList.OWN to listOf("Klebeband")), shape(true))
        assertEquals(listOf("Obst & Gemüse", "Kühlregal", "Nudeln, Reis & Getreide", "Sonstiges"), shape(false).map { it.first })
        assertTrue("Für mehrere Gerichte\n- 3 Paprika" in ShoppingList.toText(list, true))
    }

    @Test fun vorraete() {
        for (n in listOf("Salz", "Pfeffer", "Paprika edelsüß", "Olivenöl", "Zucker", "Kraftbouillon Gemüse", "Kräuteressig")) assertTrue(Pantry.has(n), n)
        for (n in listOf("Paprika", "Zuckerschoten", "Salzstangen", "Wassermelone", "Feta", "Frühlingszwiebeln")) assertTrue(!Pantry.has(n), n)
        val list = ShoppingList.addRecipe(emptyList(), listOf(Ingredient("Salz"), Ingredient("Paprika", 2.0), Ingredient("Tofu", optional = true)), "A")
        assertEquals(mapOf("Paprika" to false, "Salz" to true, "Tofu" to true), list.associate { it.name to it.home })
        assertTrue("Salz" !in ShoppingList.toText(list))
        // Selbst eingetragen heißt: wird gebraucht.
        assertEquals(listOf(false), ShoppingList.add(list, listOf(Ingredient("Salz"))).filter { it.name == "Salz" }.map { it.home })
        assertEquals("Gewürze & Backen", Categories.of("Paprika edelsüß"))
        val old = org.json.JSONArray("""[{"id":1,"name":"Salz","sources":["A"]},{"id":2,"name":"Salz","sources":[]},{"id":3,"name":"Feta","sources":["A"]}]""")
        assertEquals(listOf(true, false, false), ShoppingList.fromJson(old).map { it.home })
    }

    @Test fun andereTexte() {
        assertEquals(listOf("Pfannkuchen"), AgentText.read("Pfannkuchen\n\nZutaten:\n- 250 g Mehl\n- 3 Eier\n\nAlles verrühren.").map { it.recipe.title })
        assertEquals(emptyList(), AgentText.read("Bitte an den Termin denken."))
        assertEquals(emptyList(), AgentText.read(""))
        assertEquals(emptyList(), AgentText.parse("Zutaten für 4 Personen:\n- 1 Ei"))
    }
}
