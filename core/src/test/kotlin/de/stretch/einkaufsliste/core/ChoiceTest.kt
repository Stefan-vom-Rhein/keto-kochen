package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "oder" zwischen Zutaten, mehrere Fassungen in einer Datei, Art und Reihenfolge der Rezepte. */
class ChoiceTest {
    private fun options(line: String) = IngredientParser.parseLine(line).flatMap { it.options }.map { it.toString() }

    @Test fun oderBeiZutaten() {
        assertEquals(listOf("50 g Parmesan", "50 g Bergkäse"), options("50 g Parmesan oder Bergkäse"))
        assertEquals(listOf("2 EL Öl", "2 EL Butter"), options("2 EL Öl oder Butter"))
        assertEquals(listOf("1 EL Butter", "2 EL Öl"), options("1 EL Butter oder 2 EL Öl"))
        assertEquals(listOf("200 ml Rinderbrühe", "200 ml Gemüsebrühe"), options("200 ml Rinder- oder Gemüsebrühe"))
        assertEquals(listOf("400 g passierte Tomaten", "400 g gehackte Tomaten"), options("400 g passierte oder gehackte Tomaten"))
        assertEquals(listOf("200 ml Sahne", "200 ml Kokosmilch"), options("200 ml Sahne (alternativ Kokosmilch)"))
        for (line in listOf("1 Zwiebel, fein gehackt oder gerieben", "300 g Nudeln oder mehr", "2 Eier", "Petersilie (frisch oder TK)")) assertEquals(emptyList(), options(line), line)
    }

    @Test fun oderInDerZubereitungIstKeineAuswahl() {
        val r = RecipeParser.parse("Pasta", "Zutaten:\n- 200 g Nudeln\n- 50 g Parmesan\n\nZubereitung:\n1. Mit Käse oder Kräutern bestreuen.\n2. Heiß oder kalt servieren.")
        assertTrue(r.ingredients.all { it.options.isEmpty() })
        assertEquals(false, Choice(r).isOpen)
        assertEquals(2, r.steps.size)
    }

    @Test fun wahl() {
        val r = RecipeParser.parse("Pasta", "Zutaten für 2 Personen:\n- 200 g Nudeln\n- 50 g Parmesan oder Bergkäse")
        val c = Choice(r)
        assertTrue(c.isOpen)
        assertEquals(listOf("200 g Nudeln", "50 g Parmesan"), c.result().ingredients.map { it.toString() })
        assertEquals("100 g Bergkäse", c.choose(1, 1).result().ingredientsFor(4)[1].toString())
        assertEquals("Pasta", c.result().title)
    }

    private val two = "# Keto-Teig\n\n## Variante: Pizza\n\n### Zutaten für 2 Portionen\n- 100 g Mandelmehl\n- 1 Ei\n\n### Zubereitung\n1. Dünn ausrollen.\n\n" +
        "## Variante: Focaccia\n\n### Zutaten für 6 Portionen\n- 150 g Mandelmehl\n- 2 Eier\n- 3 EL Olivenöl oder Butter\n\n### Zubereitung\n1. Dick ausrollen."

    @Test fun fassungenWerdenNichtGemischt() {
        val c = Choice(RecipeParser.parse("x", two))
        assertEquals(listOf("Pizza", "Focaccia"), c.recipe.variants.map { it.title })
        assertEquals(listOf("100 g Mandelmehl", "1 Ei"), c.result().ingredients.map { it.toString() })
        val f = c.choose(1).choose(2, 1)
        assertEquals(listOf("150 g Mandelmehl", "2 Eier", "3 EL Butter"), f.result().ingredients.map { it.toString() })
        assertEquals(listOf("Dick ausrollen."), f.result().steps)
        assertEquals(6, f.result().servings)
        assertEquals("Keto-Teig (Focaccia)", f.result().title)
        // Bei einer anderen Fassung gelten die Zutaten von vorher nicht mehr.
        assertEquals(emptyMap(), f.choose(0).options)
    }

    /** Jede Fassung hat eigene Mengen. Solange keine gewählt ist, darf die App nichts davon benutzen. */
    @Test fun erstDieFassung() {
        val c = Choice(RecipeParser.parse("x", two))
        assertTrue(c.needsVariant && c.isOpen)
        // Auch wer die erste nimmt, hat gewählt. Was bei den Zutaten schon feststand, bleibt.
        assertEquals(Choice(c.recipe, 0, isSure = true), c.choose(0))
        assertEquals(mapOf(2 to 1), c.choose(1).choose(2, 1).choose(1).options)
        for (n in 0..1) assertEquals(false, c.choose(n).needsVariant)
        // Pizza ist damit fertig, bei der Focaccia bleibt "Olivenöl oder Butter" offen.
        assertEquals(listOf(false, true), (0..1).map { c.choose(it).isOpen })
        assertEquals(false, Choice(RecipeParser.parse("Pasta", "Zutaten:\n- 200 g Nudeln\n- 2 Eier")).needsVariant)
    }

    /** Auf der Einkaufsliste steht, welche Fassung es ist, und von dort führt der Name zu ihr zurück. */
    @Test fun nameDerFassung() {
        assertEquals("Avocadocreme (Mit Frischkäse)", Choice.title("Avocadocreme", "Mit Frischkäse"))
        assertEquals("Keto-Teig für Pizza und Focaccia (Pizza)", Choice.title("Keto-Teig für Pizza und Focaccia", "Pizza"))
        assertEquals("Vegane Pfannkuchen", Choice.title("Pfannkuchen", "Vegane Pfannkuchen"))
        assertEquals("Pasta", Choice.title("Pizza oder Pasta", "Pasta", alone = true))
        val r = RecipeParser.parse("x", two)
        fun variant(vararg dishes: String) = Choice.variantOf(r, dishes.toList())
        assertEquals(listOf("Pizza", "Focaccia"), r.variants.indices.map { variant("Salat", Choice(r, it).title) })
        // So haben ältere Versionen es genannt.
        assertEquals("Focaccia", variant("Focaccia"))
        assertEquals(null, variant())
        assertEquals(null, variant("Keto-Teig", "Pizza-Omelett"))
    }

    @Test fun zweiGerichteImTermin() {
        val c = Choice(AgentText.either(listOf(RecipeParser.parse("Pizza", "- 1 Teig\n- 200 g Käse"), RecipeParser.parse("Pasta", "- 200 g Nudeln\n- 50 g Pesto"))))
        assertEquals("Pizza oder Pasta", c.recipe.title)
        assertEquals("Pasta", c.choose(1).result().title)
        // Gibt es eines der Gerichte in zwei Fassungen, steht jede einzeln zur Wahl.
        val three = Choice(AgentText.either(listOf(RecipeParser.parse("Pasta", "- 200 g Nudeln\n- 50 g Pesto"), RecipeParser.parse("x", two))))
        assertEquals("Pasta oder Keto-Teig" to listOf("Pasta", "Keto-Teig (Pizza)", "Keto-Teig (Focaccia)"), three.recipe.title to three.recipe.variants.map { it.title })
        assertEquals("Keto-Teig (Focaccia)" to "150 g Mandelmehl", three.choose(2).result().let { it.title to it.ingredients[0].toString() })
        assertTrue(three.needsVariant)
    }

    @Test fun art() {
        assertEquals(Diet.KETO, Diet.of("Keto Kuchen.pdf"))
        assertEquals(Diet.VEGAN, Diet.of("Bowl", RecipeParser.parse("Bowl", "# Bowl\n\nKategorie: Vegan\n\nZutaten:\n- 1 Avocado")))
        assertEquals(Diet.OTHER, Diet.of("Ketchup", RecipeParser.parse("Ketchup", "Zutaten:\n- 1 kg Tomaten")))
        assertEquals(Diet.OTHER, Diet.of("Lasagne", RecipeParser.parse("Lasagne", "Zutaten:\n- 500 g Hackfleisch\n\nGeht auch vegan.")))
        val names = listOf("Zimtschnecken", "Keto-Brot", "Veganes Mett", "Äpfel vegan", "Auflauf", "Vegane Bowl", "Keto Avocado")
        assertEquals(listOf("Keto Avocado", "Keto-Brot", "Äpfel vegan", "Vegane Bowl", "Veganes Mett", "Auflauf", "Zimtschnecken"), names.sortedWith(compareBy<String> { Diet.of(it) }.then(Diet.alphabetical)))
    }

    @Test fun faelligkeit() {
        fun ing(vararg names: String) = names.map { Ingredient(it, 1.0) }
        var items = ShoppingList.addRecipe(emptyList(), ing("Lauch", "Sahne"), "Quiche")
        items = ShoppingList.addRecipe(items, ing("Thunfisch", "Sahne"), "Pasta")
        items = ShoppingList.addRecipe(items, ing("Avocado"), "Bowl")
        items = ShoppingList.add(items, ing("Seife"))
        fun groups(due: Map<String, Long>) = ShoppingList.groups(items, true, due).map { (t, g) -> t to g.map { it.name } }
        assertEquals(listOf(ShoppingList.OWN to listOf("Seife"), "Quiche" to listOf("Lauch"), "Pasta" to listOf("Thunfisch"), "Bowl" to listOf("Avocado"), ShoppingList.SHARED to listOf("Sahne")), groups(emptyMap()))
        // Selbst Eingetragenes steht ganz oben, dann zuerst Fälliges, Gemeinsames beim früheren Gericht, Undatiertes dahinter.
        assertEquals(listOf(ShoppingList.OWN to listOf("Seife"), "Pasta" to listOf("Thunfisch", "Sahne"), "Quiche" to listOf("Lauch"), "Bowl" to listOf("Avocado")), groups(mapOf("Quiche" to 20L, "Pasta" to 10L)))
        assertTrue(ShoppingList.toText(items, true, mapOf("Pasta" to 10L)) { "Do" }.startsWith("Selbst eingetragen\n- 1 Seife\n\nPasta (Do)\n- 1 Thunfisch\n- 2 Sahne\n\n"))
        assertTrue("(" !in ShoppingList.toText(items, false, mapOf("Pasta" to 10L)) { "Do" })
    }

    /** Pasta war gestern (Tag 9), Quiche ist morgen (11), Bowl in einer Woche (17); heute ist Tag 10. */
    private val planned: List<ShoppingItem> = run {
        var items = ShoppingList.addRecipe(emptyList(), listOf(Ingredient("Zwiebel", 1.0), Ingredient("Sahne", 200.0, "g"), Ingredient("Öl", 1.0, "EL")), "Pasta", 9, "1@9")
        items = ShoppingList.addRecipe(items, listOf(Ingredient("Zwiebel", 1.0), Ingredient("Lauch", 1.0)), "Quiche", 11, "2@11")
        items = ShoppingList.addRecipe(items, listOf(Ingredient("Zwiebeln", 3.0), Ingredient("Sahne", 100.0, "g"), Ingredient("Öl", 2.0, "EL"), Ingredient("Avocado", 1.0), Ingredient("Reis")), "Bowl", 17, "3@17")
        ShoppingList.add(items, listOf(Ingredient("Seife")))
    }
    private fun List<ShoppingItem>.text() = sortedBy { it.name }.map { listOf(it.amountText, it.name).filter(String::isNotEmpty).joinToString(" ") }

    @Test fun zeitraum() {
        fun until(end: Long?) = planned.mapNotNull { it.before(end) }
        // Drei Tage: Überfälliges und selbst Eingetragenes gehört dazu, die Bowl hat noch Zeit.
        assertEquals(listOf("1 Lauch", "200 g Sahne", "Seife", "2 Zwiebeln", "1 EL Öl"), until(13).text())
        assertEquals(listOf("Pasta", "Quiche"), until(13).first { it.name == "Zwiebeln" }.sources)
        assertEquals(listOf("200 g Sahne", "Seife", "1 Zwiebel", "1 EL Öl"), until(11).text())
        assertEquals(planned, until(18))
        assertEquals(planned, until(null))
        assertEquals(listOf("3 Zwiebeln", "100 g Sahne", "2 EL Öl", "1 Avocado", "Reis"), planned.mapNotNull { it.after(13) }.map { listOf(it.amountText, it.name).filter(String::isNotEmpty).joinToString(" ") })
        assertEquals(mapOf("Pasta" to 9L, "Quiche" to 11L), ShoppingList.due(until(13)))
        assertEquals("Selbst eingetragen\n- Seife\n\nPasta (9)\n- 2 Zwiebeln\n- 200 g Sahne\n\nQuiche (11)\n- 1 Lauch", ShoppingList.toText(until(13), true, ShoppingList.due(until(13))) { "$it" })
    }

    /** Auch was ein Gericht ebenfalls braucht, steht oben, sobald es selbst eingetragen ist. */
    @Test fun selbstEingetragen() {
        val items = ShoppingList.add(planned, listOf(Ingredient("Zwiebeln", 2.0), Ingredient("Öl", 1.0, "EL")))
        fun groups(end: Long?) = items.mapNotNull { it.before(end) }.let { ShoppingList.groups(it, true, ShoppingList.due(it)) }.map { (t, g) -> t to g.map { "${it.amountText} ${it.name}".trim() } }
        assertEquals(listOf(ShoppingList.OWN to listOf("7 Zwiebeln", "4 EL Öl", "Seife"), "Pasta" to listOf("300 g Sahne"), "Quiche" to listOf("1 Lauch"), "Bowl" to listOf("1 Avocado", "Reis")), groups(null))
        // Haben die Gerichte noch Zeit, bleibt nur der eigene Anteil.
        assertEquals(listOf(ShoppingList.OWN to listOf("2 Zwiebeln", "1 EL Öl", "Seife")), groups(9))
        assertEquals(listOf("Pasta", "Quiche", "Bowl"), items.first { it.name == "Zwiebeln" }.sources)
        // Nach Regal ändert sich nichts.
        assertEquals(listOf("Obst & Gemüse", "Kühlregal", "Nudeln, Reis & Getreide", "Gewürze & Backen", "Haushalt"), ShoppingList.groups(items, false).map { it.first })
    }

    @Test fun abhakenImZeitraum() {
        fun id(items: List<ShoppingItem>, name: String) = items.first { it.name == name && !it.checked }.id
        val onion = id(planned, "Zwiebeln")
        // Abgehakt ist nur, was jetzt gebraucht wird; der Rest bleibt für später offen.
        val bought = ShoppingList.check(planned, onion, 13)
        assertEquals(listOf("2 Zwiebeln", "3 Zwiebeln"), bought.filter { it.name == "Zwiebeln" }.sortedBy { !it.checked }.map { "${it.amountText} ${it.name}" })
        assertEquals(bought.size, bought.map { it.id }.toSet().size)
        assertEquals(listOf("2"), bought.mapNotNull { it.before(13) }.filter { it.name == "Zwiebeln" }.map { it.amountText })
        // Den Haken zurück: wieder ein Posten mit allen Anteilen
        val back = ShoppingList.uncheck(bought, onion)
        assertEquals(planned.size, back.size)
        assertEquals("5", back.first { it.name == "Zwiebeln" }.amountText)
        assertEquals(planned.first { it.name == "Zwiebeln" }.shares.toSet(), back.first { it.name == "Zwiebeln" }.shares.toSet())
        // Ohne späteren Bedarf bleibt es bei einem Posten.
        assertEquals(planned.size, ShoppingList.check(planned, onion, null).size)
        assertEquals(planned.map { it.copy(checked = it.name == "Lauch") }, ShoppingList.check(planned, id(planned, "Lauch"), 13))
        // Neues geht nicht auf Abgehaktes.
        assertEquals(listOf("2", "4"), ShoppingList.add(bought, listOf(Ingredient("Zwiebel", 1.0))).filter { it.name == "Zwiebeln" }.map { it.amountText }.sorted())

        // Fehlendes Öl gekauft: Für die Bowl steht es wieder unter "bestimmt zu Hause".
        val oil = planned.map { if (it.name == "Öl") it.copy(home = false) else it }
        assertEquals(listOf(Triple("1 EL", true, false), Triple("2 EL", false, true)), ShoppingList.check(oil, id(oil, "Öl"), 13).filter { it.name == "Öl" }.map { Triple(it.amountText, it.checked, it.home) })

        // Löschen trifft nur den sichtbaren Teil, Unsichtbares gar nicht.
        assertEquals(listOf("3 Zwiebeln"), ShoppingList.change(planned, onion, 13) { null }.filter { it.name == "Zwiebeln" }.text())
        assertEquals(planned, ShoppingList.change(planned, id(planned, "Avocado"), 13) { null })
    }

    @Test fun aendernImZeitraum() {
        val onion = planned.first { it.name == "Zwiebeln" }
        val edited = ShoppingList.change(planned, onion.id, 13) { ShoppingList.edit(it, Ingredient("rote Zwiebeln", 4.0), it.category) }
        val now = edited.first { it.name == "rote Zwiebeln" }
        assertEquals(listOf(2.0, 2.0), now.shares.map { it.amount })
        assertEquals("3", edited.first { it.name == "Zwiebeln" }.amountText)
        assertEquals("2", now.before(11)!!.amountText)
        // Eine Menge, die es vorher nicht gab, lässt sich nicht aufteilen.
        val rice = planned.first { it.name == "Reis" }
        assertEquals(listOf(null), ShoppingList.edit(rice, Ingredient("Reis", 500.0, "g"), rice.category).shares.map { it.amount })

        // Ein verschobener Termin nimmt seine Zutaten mit.
        val moved = ShoppingList.follow(planned) { if (it.event == "3@17") "3@12" to 12L else null }
        assertEquals("5", moved.first { it.name == "Zwiebeln" }.before(13)!!.amountText)
        assertEquals(12L, ShoppingList.due(moved)["Bowl"])
        assertEquals(planned, ShoppingList.fromJson(ShoppingList.toJson(planned)))

        // Fällt die Bowl weg, gehen ihre Mengen mit. Abgehaktes und selbst Eingetragenes bleibt.
        fun withdraw(items: List<ShoppingItem>, vararg events: String) = ShoppingList.withdraw(items) { it in events }
        assertEquals(listOf("1 Lauch", "200 g Sahne", "Seife", "2 Zwiebeln", "1 EL Öl"), withdraw(planned, "3@17").text())
        assertEquals(listOf("Seife"), withdraw(planned, "1@9", "2@11", "3@17").text())
        val bought = planned.map { it.copy(checked = it.name == "Avocado") }
        assertEquals(listOf("1 Avocado", "Seife"), withdraw(bought, "1@9", "2@11", "3@17").text())
        // Nimmt der Nutzer das Gericht selbst zurück, geht auch Abgehaktes.
        assertEquals(listOf("Seife"), ShoppingList.withdraw(bought, all = true) { true }.text())
        assertEquals(planned, withdraw(planned, "9@9"))
        // Ohne bekannte Teilmengen bleibt lieber zu viel stehen als zu wenig.
        val unknown = listOf(planned.first { it.name == "Zwiebeln" }.let { i -> i.copy(shares = i.shares.map { it.copy(amount = null) }) })
        assertEquals(listOf("5 Zwiebeln"), withdraw(unknown, "3@17").text())
    }

    @Test fun dasselbeGerichtZweimal() {
        fun week(items: List<ShoppingItem>, day: Long) = ShoppingList.addRecipe(items, listOf(Ingredient("Lauch", 2.0)), "Quiche", day, "$day@$day")
        val twice = week(week(emptyList(), 5), 9).single()
        assertEquals(listOf("4", "2"), listOf(null, 6L).map { twice.before(it)!!.amountText })
        assertEquals(listOf("Quiche"), twice.sources)
        // Zweimal für denselben Tag ist ein Anteil.
        assertEquals(listOf(4.0), week(week(emptyList(), 5), 5).single().shares.map { it.amount })
    }

    @Test fun getraenkekasten() {
        val list = ShoppingList.addRecipe(emptyList(), IngredientParser.parseLine("1 Kasten Wasser") + IngredientParser.parseLine("200 ml Wasser") + IngredientParser.parseLine("2 Flaschen Öl"), "Einkauf")
        assertEquals(listOf("1 Kasten" to false, "2 Flaschen" to false, "200 ml" to true), list.map { it.amountText to it.home })
        assertEquals("2 Kästen", formatAmount(2.0, "Kasten"))
    }

    @Test fun officeDateien() {
        fun text(name: String) = Office.read(javaClass.getResourceAsStream("/$name")!!.readBytes())
        for (name in listOf("probe.doc", "probe.odt")) assertTrue(RecipeParser.parse("Probe", text(name)).ingredients.size >= 2, text(name))
    }
}
