package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParserTest {
    private fun one(line: String) = IngredientParser.parseLine(line).single()

    @Test fun mengen() {
        assertEquals(Ingredient("Mehl", 200.0, "g"), one("- 200 g Mehl"))
        assertEquals(Ingredient("Mehl", 200.0, "g"), one("* ca. 200g Mehl"))
        assertEquals(Ingredient("Kartoffeln", 1500.0, "g"), one("1,5 kg Kartoffeln (festkochend)"))
        assertEquals(Ingredient("Olivenöl", 1.5, "EL"), one("1 1/2 EL Olivenöl"))
        assertEquals(Ingredient("Salz", 0.5, "TL"), one("½ TL Salz"))
        assertEquals(Ingredient("Wasser", 1500.0, "ml"), one("1½ l Wasser"))
        assertEquals(Ingredient("Zwiebeln", 3.0, ""), one("[ ] 2-3 Zwiebeln, gewürfelt"))
        assertEquals(Ingredient("gehackte Tomaten", 1.0, "Dose"), one("1 Dose gehackte Tomaten (400 g)"))
        assertEquals(Ingredient("Eier", 10.0), one("10 Eier"))
        assertEquals(Ingredient("Zitrone", 1.0), one("eine Zitrone"))
        assertEquals(Ingredient("Salz", 1.0, "Prise"), one("Prise Salz"))
        assertEquals(listOf("Salz", "Pfeffer"), IngredientParser.parseLine("Salz und Pfeffer").map { it.name })
        assertEquals("Zwiebeln", one("Zwiebeln, gewürfelt").name)
        assertEquals("1,5 kg", formatAmount(1500.0, "g"))
        assertEquals("0,33 l", formatAmount(330.0, "ml").let { if (it == "330 ml") "0,33 l" else it })
    }

    @Test fun textrezept() {
        val r = RecipeParser.parse("datei", """
            # Spaghetti Bolognese
            Für 4 Personen

            ## Zutaten
            - 500 g Spaghetti
            - 400 g Hackfleisch
            ### Soße
            - 2 Zwiebeln
            - Salz, Pfeffer

            ## Zubereitung
            1. 10 Minuten kochen
        """.trimIndent())
        assertEquals("Spaghetti Bolognese", r.title)
        assertEquals(4, r.servings)
        assertEquals(listOf("Spaghetti", "Hackfleisch", "Zwiebeln", "Salz", "Pfeffer"), r.ingredients.map { it.name })
        assertEquals(250.0, r.ingredientsFor(2)[0].amount)
        assertEquals(r.ingredients, RecipeParser.parse("x", r.copy(text = "Kochen.").toMarkdown()).ingredients)
    }

    @Test fun ohneUeberschrift() {
        val r = RecipeParser.parse("Pfannkuchen", "Pfannkuchen\n250 g Mehl\n500 ml Milch\n3 Eier\n\nZubereitung\n1. Alles 5 min rühren")
        assertEquals(listOf("Mehl", "Milch", "Eier"), r.ingredients.map { it.name })
    }

    @Test fun jsonUndHtml() {
        val json = """{"@graph":[{"@type":"WebPage"},{"@type":"Recipe","name":"Linsensuppe","recipeYield":["4","4 Portionen"],
            "recipeIngredient":["300 g Linsen","2 Karotten"],"recipeInstructions":[{"@type":"HowToStep","text":"Kochen."}]}]}"""
        for (content in listOf(json, """<html><head><script type="application/ld+json">$json</script></head></html>""")) {
            val r = RecipeParser.parse("x", content)
            assertEquals("Linsensuppe", r.title)
            assertEquals(4, r.servings)
            assertEquals(listOf(Ingredient("Linsen", 300.0, "g"), Ingredient("Karotten", 2.0)), r.ingredients)
            assertTrue("Kochen." in r.text)
        }
        val html = RecipeParser.parse("Suppe", "<html><body><h2>Zutaten</h2><ul><li>1 l Br&uuml;he</li><li>Salz</li></ul><h2>Zubereitung</h2><p>Los</p></body></html>")
        assertEquals(listOf("Brühe", "Salz"), html.ingredients.map { it.name })
    }

    @Test fun kalender() {
        val recipes = listOf("Spaghetti Bolognese", "Lasagne", "Linsensuppe mit Würstchen", "Brot")
        fun match(e: String) = Planner.bestMatch(e, recipes) { it }
        assertEquals("Spaghetti Bolognese", match("Abendessen: Spaghetti Bolognese für 4 Personen"))
        assertEquals("Linsensuppe mit Würstchen", match("🍲 Linsensuppe"))
        assertEquals("Lasagne", match("Lasagne kochen"))
        assertNull(match("Zahnarzt"))
        assertNull(match("Elternabend Schule"))
        assertEquals(4, RecipeParser.servings("Spaghetti für 4 Personen"))
        assertNull(RecipeParser.servings("Lasagne um 18:30"))
        assertEquals("Lasagne", Planner.dishName("Abendessen", "Rezept: Lasagne\nGuten Appetit"))
        val inline = assertNotNull(Planner.inlineRecipe("Curry", "Zutaten:<br>- 400 ml Kokosmilch<br>- 300 g Reis"))
        assertEquals(listOf("Kokosmilch", "Reis"), inline.ingredients.map { it.name })
        assertNull(Planner.inlineRecipe("Meeting", "Bitte 10 Minuten früher kommen.\nRaum 5"))
        assertEquals("1AbCdEfGhIjKlMnOpQrStUvWxYz", Planner.googleDocId("siehe https://docs.google.com/document/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/edit"))
    }

    /** Von der Einkaufsliste zurück zum Rezept: Ähnlich genügt nicht, das Rezept muss das ganze Gericht nennen. */
    @Test fun rezeptZumGericht() {
        assertTrue(Planner.covers("Chili con Carne", "Chili"))
        assertTrue(Planner.covers("One-Pot-Pasta mit Zwiebelsoße", "One Pot Pasta mit Zwiebelsoßen"))
        assertTrue(Planner.covers("Pizza Focaccia Keto-Teig für Pizza und Focaccia", "Keto-Teig für Pizza und Focaccia (Pizza)"))
        assertFalse(Planner.covers("Curry", "Reissalat mit Curry"))
        assertFalse(Planner.covers("One-Pot-Pasta mit Pilzen", "One-Pot-Pasta mit Zwiebelsoße"))
        assertFalse(Planner.covers("Curry", "für 2 Personen"))
    }

    private class Known(val title: String, vararg val variants: String)
    private val dough = "Keto-Teig für Pizza und Focaccia"
    private val known = listOf(Known("Pizza-Omelett"), Known("Omelett"), Known("Keto-Pizza mit Bayrischkraut"), Known(dough, "Focaccia", "Pizza"), Known("Avocadocreme", "Mit Frischkäse", "Mit griechischem Joghurt"),
        Known("Keto-Cheeseburger-Auflauf"), Known("Burger-Rolle"), Known("Keto-Kaffee-Mousse"), Known("Zucchini-Nudeln mit Lachs"), Known("Brokkoli-Hähnchen aus dem Ofen"))

    /** Welches Rezept ein Termin meint und, wenn es mehrere Fassungen hat, welche davon */
    @Test fun rezeptUndFassung() {
        val matcher = Planner.Matcher(known, { it.variants.toList() }) { it.title }
        fun check(title: String?, variant: String?, vararg events: String) = events.forEach { e -> assertEquals(title to variant, matcher.best(e).let { it?.item?.title to it?.variant }, e) }
        check(dough, "Pizza", "Pizza", "Abendessen: Pizza für 2 Personen", "Pizza-Teig", "Pizzateig", "Keto-Teig Pizza", "Keto-Teig für Pizza")
        check(dough, "Focaccia", "Focaccia", "Focaccia-Teig", "Keto-Teig Focaccia", "Keto-Teig (Focaccia)")
        // Nennt der Termin keine Fassung oder beide, muss die App fragen.
        check(dough, null, "Keto-Teig", "Keto Teig", dough, "Keto-Teig für Pizza oder Focaccia")
        check("Avocadocreme", null, "Avocadocreme", "Avocado-Creme", "Avocadocreme mit Frischkäse oder Joghurt")
        check("Avocadocreme", "Mit Frischkäse", "Avocadocreme mit Frischkäse")
        check("Avocadocreme", "Mit griechischem Joghurt", "Avocadocreme mit Joghurt", "Avocadocreme (Mit griechischem Joghurt)")
        check("Burger-Rolle", null, "Burger-Rolle", "Burger Rolle für 4 Personen", "Burgerrolle")
        check("Keto-Kaffee-Mousse", null, "Mousse", "Kaffee-Mousse", "Kaffeemousse", "Keto Kaffee Mousse")
        check("Pizza-Omelett", null, "Pizza-Omelett", "Pizza Omelett")
        check("Omelett", null, "Omelett")
        check("Keto-Pizza mit Bayrischkraut", null, "Pizza mit Bayrischkraut")
        check("Brokkoli-Hähnchen aus dem Ofen", null, "Hähnchen")
        // Ein Wort vom Rand sagt zu wenig, und eine Beilage ist nicht das Gericht.
        check(null, null, "Burger", "Kaffee", "Keto", "Pizzabrötchen", "Pizzasuppe", "Frischkäse", "Griechischer Joghurt", "Brot mit Frischkäse", "Lachs mit Frischkäse", "Teigwaren", "für 2 Personen")
    }

    @Test fun suche() {
        fun find(query: String) = known.filter { Planner.finds(query, (it.variants.toList() + it.title).joinToString(" ")) }.map { it.title }
        assertEquals(listOf("Pizza-Omelett", "Keto-Pizza mit Bayrischkraut", dough), find("pizza"))
        for (query in listOf("Burger-Rolle", "Burger Rolle", "burgerrolle", " burger  rol")) assertEquals(listOf("Burger-Rolle"), find(query), query)
        for (query in listOf("Mousse", "Kaffee Mousse", "Mousse Kaffee", "keto-kaffee")) assertEquals(listOf("Keto-Kaffee-Mousse"), find(query), query)
        for (query in listOf("Keto-Teig", "Keto Teig", "ketoteig", "Pizza Teig", "Focaccia")) assertEquals(listOf(dough), find(query), query)
        for (query in listOf("Avocadocreme", "Avocado Creme", "avocado-creme", "Avocadocreme Joghurt", "Joghurt")) assertEquals(listOf("Avocadocreme"), find(query), query)
        assertEquals(listOf("Brokkoli-Hähnchen aus dem Ofen"), find("HÄHNCHEN brokkoli"))
        assertEquals(listOf("Brokkoli-Hähnchen aus dem Ofen"), find("haehnchen"))
        assertEquals(emptyList(), listOf("Pizza Lachs", "Mousses", "Burger-Auflauf-Rolle").flatMap(::find))
    }

    @Test fun liste() {
        var list = ShoppingList.add(emptyList(), listOf(Ingredient("Zwiebeln", 2.0), Ingredient("Mehl", 800.0, "g"), Ingredient("Salz")), "A")
        list = ShoppingList.add(list, listOf(Ingredient("Zwiebel", 1.0), Ingredient("Mehl", 200.0, "g"), Ingredient("Mehl", 2.0, "EL"), Ingredient("Salz")), "B")
        assertEquals(listOf("3", "1 kg", "", "2 EL"), list.map { it.amountText })
        assertEquals(listOf("A", "B"), list[0].sources)
        assertEquals(list, ShoppingList.fromJson(ShoppingList.toJson(list)))
        val checked = list.map { it.copy(checked = true) }
        assertEquals(5, ShoppingList.add(checked, listOf(Ingredient("Mehl", 1.0, "g"))).size)
    }

    @Test fun kategorien() {
        mapOf("Tomatenmark" to "Konserven & Soßen", "Tomaten" to "Obst & Gemüse", "Eier" to "Kühlregal", "Reis" to "Nudeln, Reis & Getreide",
            "Olivenöl" to "Gewürze & Backen", "Hackfleisch" to "Fleisch & Fisch", "Eisbergsalat" to "Obst & Gemüse", "Klebeband" to "Sonstiges",
            "Schweinefilet" to "Fleisch & Fisch", "Paprikapulver" to "Gewürze & Backen", "Toilettenpapier" to "Haushalt", "Kokosmilch" to "Konserven & Soßen")
            .forEach { (name, category) -> assertEquals(category, Categories.of(name), name) }
    }
}
