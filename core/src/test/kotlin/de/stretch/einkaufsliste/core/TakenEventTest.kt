package de.stretch.einkaufsliste.core

import org.json.JSONArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Was mit der Liste passiert, wenn sich ein schon übernommener Termin ändert. */
class TakenEventTest {
    private val pasta = "2 Zwiebeln\n0,5 Bund Petersilie\n50 ml Weißwein\n150 g Penne\n2 EL Olivenöl"
    private fun ingredients(text: String) = text.lines().flatMap { IngredientParser.parseLine(it) }
    /** Was ein Termin mit diesen Zutaten allein auf die Liste brächte */
    private fun items(text: String, dish: String = "Pasta", event: String = "1@5") = ShoppingList.addRecipe(emptyList(), ingredients(text), dish, event.substringAfter('@').toLong(), event)
    private fun take(list: List<ShoppingItem>, old: String?, new: String, event: String = "1@5") = ShoppingList.take(list, event, old?.let { items(it, event = event) }, items(new, event = event))
    private fun List<ShoppingItem>.text() = map { (if (it.checked) "x " else if (it.home) "h " else "") + Ingredient(it.name, it.amount, it.unit) }.sorted()
    private fun List<ShoppingItem>.check(vararg names: String) = map { if (it.name in names) it.copy(checked = true) else it }

    @Test fun nurDerUnterschied() {
        val list = take(emptyList(), null, pasta)
        assertEquals(items(pasta), list)
        assertEquals(listOf("0,5 Bund Petersilie", "150 g Penne", "2 Zwiebeln", "50 ml Weißwein", "h 2 EL Olivenöl"), list.text())
        val new = "3 Zwiebeln\n50 ml Weißwein\n100 g Penne\n1 Baguette\n3 EL Olivenöl"
        assertEquals(listOf("1 Baguette", "100 g Penne", "3 Zwiebeln", "50 ml Weißwein", "h 3 EL Olivenöl"), take(list, pasta, new).text())
        // Gekauftes bleibt abgehakt, dazu kommt nur, was fehlt.
        val bought = list.check("Zwiebeln", "Petersilie", "Penne")
        assertEquals(listOf("1 Baguette", "1 Zwiebel", "50 ml Weißwein", "h 3 EL Olivenöl", "x 0,5 Bund Petersilie", "x 150 g Penne", "x 2 Zwiebeln"), take(bought, pasta, new).text())
        // Auch nach dem Leeren von „Erledigt“
        assertEquals(listOf("1 Baguette", "1 Zwiebel", "50 ml Weißwein", "h 3 EL Olivenöl"), take(bought.filter { !it.checked }, pasta, new).text())
        // Und was der Nutzer gelöscht hat, kommt durch eine andere Änderung nicht wieder.
        assertEquals(listOf("1 Baguette"), take(emptyList(), pasta, "$pasta\n1 Baguette").text())
        // Gar keine Zutaten mehr
        assertEquals(emptyList(), take(list, pasta, "").text())
        assertEquals(listOf("x 0,5 Bund Petersilie", "x 150 g Penne", "x 2 Zwiebeln"), take(bought, pasta, "").text())
    }

    @Test fun nochEinmalUebernommen() {
        val list = take(emptyList(), null, pasta)
        assertEquals(list, take(list, pasta, pasta))
        // Ohne Änderung kommt nur zurück, was fehlt. Abgehaktes ist da, und mehr als nötig stört nicht.
        val touched = list.filter { it.name != "Petersilie" }.map { if (it.name == "Penne") it.copy(checked = true) else if (it.name == "Olivenöl") it.copy(home = false) else it }
        assertEquals(listOf("0,5 Bund Petersilie", "2 EL Olivenöl", "2 Zwiebeln", "50 ml Weißwein", "x 150 g Penne"), take(touched, pasta, pasta).text())
        val more = ShoppingList.change(list, list.first { it.name == "Zwiebeln" }.id, null) { ShoppingList.edit(it, Ingredient("Zwiebeln", 5.0), it.category) }
        assertEquals(more, take(more, pasta, pasta))
        assertEquals(list.text(), take(emptyList(), pasta, pasta).text())
        // Ist nicht bekannt, dass der Termin schon einmal dran war, verdoppelt sich trotzdem nichts.
        assertEquals(list, take(list, null, pasta))
    }

    @Test fun andereGerichteBleiben() {
        var list = take(emptyList(), null, "2 Zwiebeln\n200 g Sahne")
        list = ShoppingList.take(list, "2@9", null, items("1 Zwiebel\n100 g Sahne", "Quiche", "2@9"))
        list = ShoppingList.add(list, ingredients("4 Zwiebeln"))
        assertEquals(listOf("300 g Sahne", "7 Zwiebeln"), list.text())
        assertEquals(listOf("100 g Sahne", "8 Zwiebeln"), take(list, "2 Zwiebeln\n200 g Sahne", "3 Zwiebeln").text())
        assertEquals(listOf("300 g Sahne", "6 Zwiebeln"), take(list, "2 Zwiebeln\n200 g Sahne", "1 Zwiebel\n200 g Sahne").text())
        assertEquals(listOf("100 g Sahne", "5 Zwiebeln"), take(list, "2 Zwiebeln\n200 g Sahne", "").text())
        val changed = take(list, "2 Zwiebeln\n200 g Sahne", "3 Zwiebeln\n200 g Sahne")
        assertEquals(mapOf("Pasta" to 3.0, "Quiche" to 1.0, "" to 4.0), changed.first { it.unit.isEmpty() }.shares.associate { it.dish to it.amount })
        // Dasselbe Gericht in einem zweiten Termin ist ein eigener Einkauf.
        val twice = take(list, null, "2 Zwiebeln", event = "7@12")
        assertEquals("9", twice.first { it.unit.isEmpty() }.amountText)
        assertEquals("8", take(twice, "2 Zwiebeln", "1 Zwiebel", event = "7@12").first { it.unit.isEmpty() }.amountText)
    }

    @Test fun schonDa() {
        val list = take(emptyList(), null, "2 Zwiebeln\n1 Petersilie\n1 Lauch (schon da)")
        assertEquals(listOf("1 Petersilie", "2 Zwiebeln", "h 1 Lauch"), list.text())
        val new = "2 Zwiebeln (schon da)\n1 Petersilie\n2 Lauch"
        assertEquals(listOf("1 Petersilie", "2 Lauch", "h 2 Zwiebeln"), take(list, "2 Zwiebeln\n1 Petersilie\n1 Lauch (schon da)", new).text())
        // Gekauftes und Weggetipptes braucht keinen Vorschlag mehr; was plötzlich fehlt, muss auf die Liste.
        val done = list.check("Zwiebeln").filter { !it.home }
        assertEquals(listOf("1 Petersilie", "2 Lauch", "x 2 Zwiebeln"), take(done, "2 Zwiebeln\n1 Petersilie\n1 Lauch (schon da)", new).text())
        assertEquals(listOf("1 Petersilie", "h 2 Zwiebeln", "x 1 Lauch"), take(list.check("Lauch").map { if (it.checked) it.copy(home = false) else it }, "2 Zwiebeln\n1 Petersilie\n1 Lauch (schon da)", new).text())
    }

    @Test fun andererNameAndereEinheit() {
        val list = take(emptyList(), null, "2 Zwiebeln\n200 g Sahne").check("Sahne")
        val renamed = ShoppingList.take(list, "1@5", items("2 Zwiebeln\n200 g Sahne"), items("3 Zwiebeln\n200 g Sahne", "Nudelpfanne"))
        assertEquals(listOf("3 Zwiebeln", "x 200 g Sahne"), renamed.text())
        assertEquals(listOf("Nudelpfanne"), renamed.flatMap { it.sources }.distinct())
        // Becher und Gramm lassen sich nicht verrechnen: lieber zu viel als zu wenig.
        assertEquals(listOf("1 Becher Sahne", "2 Zwiebeln", "x 200 g Sahne"), take(list, "2 Zwiebeln\n200 g Sahne", "2 Zwiebeln\n1 Becher Sahne").text())
        // Von Hand umbenannt gehört der Eintrag dem Nutzer.
        val own = ShoppingList.change(list, list.first { it.name == "Zwiebeln" }.id, null) { ShoppingList.edit(it, Ingredient("rote Zwiebeln", 2.0), it.category) }
        assertEquals(listOf("2 rote Zwiebeln", "x 200 g Sahne"), take(own, "2 Zwiebeln\n200 g Sahne", "200 g Sahne").text())
        // Aus Listen älterer Versionen ist die Aufteilung nicht bekannt.
        val unknown = listOf(ShoppingItem(1, "Zwiebeln", 5.0, shares = listOf(Share("Pasta", null, 5, "1@5"), Share("Quiche", null, 9, "2@9"))))
        assertEquals(listOf("5 Zwiebeln"), take(unknown, "2 Zwiebeln", "1 Zwiebel").text())
        assertEquals(listOf("6 Zwiebeln"), take(unknown, "2 Zwiebeln", "3 Zwiebeln").text())
        assertEquals(unknown, take(unknown, null, "2 Zwiebeln"))
    }

    @Test fun nurAnteileEinesTermins() {
        val list = ShoppingList.take(take(emptyList(), null, "2 Zwiebeln\n1 Lauch"), "2@9", null, items("1 Zwiebel", "Quiche", "2@9"))
        assertEquals(listOf("1 Lauch", "2 Zwiebeln"), ShoppingList.of(list) { it.event == "1@5" }.text())
        assertEquals(listOf("1 Zwiebel"), ShoppingList.of(list) { it.dish == "Quiche" }.text())
        // Einträge ganz ohne Herkunft gehören keinem Termin.
        assertEquals(emptyList(), ShoppingList.of(listOf(ShoppingItem(1, "Seife"))) { it.event == "1@5" })
    }

    @Test fun kaufstand() {
        val event = TakenEvent("1@5", "Pasta", items = items(pasta))
        fun state(list: List<ShoppingItem>, e: TakenEvent = event) = TakenEvent.purchase(listOf(e), list).label
        val list = ShoppingList.take(take(emptyList(), null, pasta), "2@9", null, items("2 Zwiebeln\n200 g Sahne", "Quiche", "2@9"))
        assertEquals("auf der Liste", state(list))
        val some = list.check("Penne")
        assertEquals("teilweise gekauft", state(some))
        assertEquals("auf der Liste", state(some, TakenEvent("2@9", "Quiche")))
        val all = some.check("Zwiebeln", "Petersilie", "Weißwein")
        // Öl steht nur zur Auswahl, falls es fehlt.
        assertEquals("gekauft", state(all))
        assertEquals("teilweise gekauft", state(all, TakenEvent("2@9", "Quiche")))
        assertEquals("gekauft", state(emptyList()))

        // Nach dem Aufräumen weiß es der Termin selbst.
        val left = some.filter { !it.checked }
        assertEquals("auf der Liste", state(left))
        val known = event.buy(some)
        assertEquals(setOf("penne"), known.bought)
        assertEquals("teilweise gekauft", state(left, known))
        assertEquals(event, event.buy(left))
        assertEquals(event, event.buy(items("1 Lauch", "Quiche", "2@9").check("Lauch")))
        // Braucht das Gericht die Zutat nicht mehr, sagt sie nichts über den Einkauf.
        assertEquals(setOf("penne"), event.with(known.bought).bought)
        assertEquals(emptySet(), TakenEvent("1@5", items = items("1 Lauch")).with(known.bought).bought)
        assertEquals(emptySet(), event.with(null).bought)
    }

    /** Gekauft ist es für das Gericht, das vorher im Termin stand. */
    @Test fun gekauftesBleibtBeimAltenGericht() {
        val list = take(emptyList(), null, "2 Zwiebeln\n200 g Sahne").check("Sahne", "Zwiebeln")
        val new = ShoppingList.take(list, "1@5", items("2 Zwiebeln\n200 g Sahne"), items("2 Zwiebeln\n1 Lauch", "Quiche"))
        assertEquals(listOf("1 Lauch", "x 2 Zwiebeln", "x 200 g Sahne"), new.text())
        assertEquals(mapOf("Lauch" to listOf("Quiche"), "Zwiebeln" to listOf("Quiche"), "Sahne" to listOf("Pasta")), new.associate { it.name to it.sources })
        val event = TakenEvent("1@5", "Quiche", items = items("2 Zwiebeln\n1 Lauch", "Quiche"))
        assertEquals(Purchase.PARTLY, TakenEvent.purchase(listOf(event), new))
        assertEquals(setOf("zwiebel"), event.buy(new).bought)
    }

    /** Aus dem Rezept auf die Liste gesetzt, im Kalender steht es auch. */
    @Test fun direktAusDemRezept() {
        val list = ShoppingList.addRecipe(ShoppingList.add(emptyList(), ingredients("1 Zwiebel")), ingredients("2 Zwiebeln\n1 Lauch"), "Quiche").check("Lauch")
        val claimed = ShoppingList.claim(list, "Quiche", "2@9", 9)
        assertEquals(listOf(Share("", 1.0), Share("Quiche", 2.0, 9, "2@9")), claimed.first { it.name == "Zwiebeln" }.shares)
        assertEquals(listOf(Share("Quiche", 1.0)), claimed.first { it.name == "Lauch" }.shares)
        assertEquals(list, ShoppingList.claim(list, "Pasta", "2@9", 9))
        // Fällig ist, was zu keinem Termin gehört, und das andere zum Termin, auch wenn er verschoben wird.
        fun due(list: List<ShoppingItem>, end: Long) = list.filter { !it.checked }.mapNotNull { it.before(end) }.text()
        val moved = ShoppingList.follow(claimed) { if (it.event == "2@9") "2@20" to 20L else null }
        assertEquals(listOf("3 Zwiebeln"), due(list, 1))
        assertEquals(listOf(listOf("1 Zwiebel"), listOf("3 Zwiebeln")), listOf(9L, 10L).map { due(claimed, it) })
        assertEquals(listOf(listOf("1 Zwiebel"), listOf("3 Zwiebeln")), listOf(20L, 21L).map { due(moved, it) })
        // Zweimal für denselben Termin ist ein Anteil.
        assertEquals(listOf(Share("", 1.0), Share("Quiche", 4.0, 9, "2@9")), ShoppingList.claim(ShoppingList.add(claimed, ingredients("2 Zwiebeln"), "Quiche"), "Quiche", "2@9", 9).first { it.name == "Zwiebeln" }.shares)
    }

    /** Schon gekauft und danach noch einmal auf die Liste gesetzt ist wieder offen. */
    @Test fun nochEinmalAufDieListe() {
        val event = TakenEvent("1@5", "Pasta", items = items(pasta))
        fun state(list: List<ShoppingItem>, e: TakenEvent) = TakenEvent.purchase(listOf(e), list).label
        val bought = items(pasta).check("Zwiebeln", "Petersilie", "Weißwein", "Penne")
        // Das Gekaufte steht noch unter „Erledigt“ oder ist schon weggeräumt.
        for ((list, e) in listOf(bought to event, bought.filter { !it.checked } to event.buy(bought))) {
            fun again(text: String, dish: String = "Pasta") = ShoppingList.add(list, ingredients(text), dish, day = 5, event = "1@5")
            assertEquals("gekauft", state(list, e))
            assertEquals("auf der Liste", state(again(pasta), e))
            assertEquals("auf der Liste", state(again(pasta.replace("2 Zwiebeln", "4 Zwiebeln")), e))
            // Fehlt nur ein Teil, ist der Rest noch da.
            assertEquals("teilweise gekauft", state(again("2 Zwiebeln"), e))
            assertEquals("teilweise gekauft", state(again(pasta.replace("150 g", "50 g")), e))
            assertEquals("teilweise gekauft", state(again(pasta).map { if (it.name == "Penne") it.copy(checked = true) else it }, e))
            assertEquals("gekauft", state(again(pasta).map { it.copy(checked = !it.home) }, e))
            // Eine andere Fassung heißt anders und ist trotzdem für diesen Termin.
            assertEquals("gekauft", state(again("200 g Sahne", "Pasta (Sahne)"), e))
            assertEquals("teilweise gekauft", state(again("200 g Sahne", "Pasta (Sahne)"), e.again("Pasta (Sahne)")))
            assertEquals(e, e.again("Pasta"))
        }
        // Teilweise gekauft, und dann alles noch einmal
        val some = items(pasta).check("Penne")
        assertEquals("teilweise gekauft", state(some, event))
        assertEquals("auf der Liste", state(ShoppingList.add(some, ingredients(pasta), "Pasta", day = 5, event = "1@5"), event))
    }

    /** Zutaten für zwei Salate kamen über „Salate vorbereiten“ auf die Liste. */
    @Test fun ausEinemAnderenTermin() {
        val list = ShoppingList.take(emptyList(), "1@4", null, items("3 Paprika\n1 Weißkohl\n300 g Reis\n1 Dose Mais\nFeta\n2 EL Öl", "Salate vorbereiten", "1@4")).check("Paprika", "Weißkohl", "Mais", "Feta")
        fun isFree(share: Share) = share.event == "1@4"
        fun adopt(list: List<ShoppingItem>, text: String, dish: String, event: String, bought: Set<String> = emptySet()) = ShoppingList.adopt(list, items(text, dish, event), bought, ::isFree)
        val first = adopt(list, "2 Paprika\n300 g Reis\n1 EL Senf", "Reissalat", "5@6")!!
        assertEquals(list.map { it.amountText }, first.map { it.amountText })
        assertEquals(listOf(Share("Reissalat", 2.0, 6, "5@6"), Share("Salate vorbereiten", 1.0, 4, "1@4")), first.first { it.name == "Paprika" }.shares)
        assertEquals(Purchase.PARTLY, TakenEvent.purchase(listOf(TakenEvent("5@6")), first))
        // „Feta“ ohne Menge genügt für 150 g, denn dafür war er gedacht.
        val second = adopt(first, "1 Weißkohl\n1 Paprika\n150 g Feta", "Krautsalat", "6@6")!!
        assertEquals(Purchase.DONE, TakenEvent.purchase(listOf(TakenEvent("6@6")), second))
        assertEquals(setOf("Reissalat", "Krautsalat"), second.first { it.name == "Paprika" }.sources.toSet())
        // Reicht die Menge nicht oder fehlt etwas, ist es nicht für dieses Gericht gekauft.
        assertNull(adopt(second, "1 Paprika", "Letscho", "7@6"))
        assertNull(adopt(list, "4 Paprika", "Letscho", "7@6"))
        assertNull(adopt(list, "1 Paprika\n1 Lauch", "Letscho", "7@6"))
        assertNull(adopt(list, "1 Paprika\n2 Dosen Mais", "Letscho", "7@6"))
        // Der Lauch ist schon gekauft und von der Liste geräumt.
        assertEquals(1.0, adopt(list, "1 Paprika\n1 Lauch", "Letscho", "7@6", setOf("lauch"))!!.first { it.name == "Paprika" }.shares.first { it.dish == "Letscho" }.amount)
        assertEquals(list, adopt(list, "1 Lauch", "Letscho", "7@6", setOf("lauch")))
        // Nur Vorräte: Das sagt nichts.
        assertNull(adopt(list, "2 EL Öl", "Dressing", "7@6"))
    }

    @Test fun aenderungInWorten() {
        fun changes(old: String, new: String) = ShoppingList.changes(ingredients(old), ingredients(new))
        assertNull(changes(pasta, pasta))
        assertNull(changes(pasta, pasta.lines().reversed().joinToString("\n")))
        assertEquals("3 statt 2 Zwiebeln, neu 1 Baguette, ohne Petersilie", changes(pasta, "3 Zwiebeln\n50 ml Weißwein\n150 g Penne\n1 Baguette\n2 EL Olivenöl"))
        assertEquals("1 kg statt 800 g Hackfleisch", changes("800 g Hackfleisch", "1 kg Hackfleisch"))
        assertEquals("1 Becher statt 200 g Sahne, neu Dill", changes("200 g Sahne", "1 Becher Sahne\nDill"))
        assertEquals("jetzt 3 Zwiebeln", changes("Zwiebeln", "3 Zwiebeln"))
        assertEquals("Zwiebeln ohne Menge", changes("3 Zwiebeln", "Zwiebeln"))
        assertEquals("3 statt 1 Zwiebel", changes("1 Zwiebel", "3 Zwiebeln"))
        assertEquals("neu 1 Lauch, neu 1 Gurke, neu 1 Paprika und 2 weitere", changes("", "1 Lauch\n1 Gurke\n1 Paprika\n1 Brokkoli\n1 Zucchini"))
        // Ob etwas da ist, zählt nur, wo es einen Unterschied macht: Öl steht immer zur Auswahl.
        assertEquals("Lauch schon da", changes("1 Lauch\n2 EL Öl", "1 Lauch (schon da)\n2 EL Öl (schon da)"))
        assertEquals("Lauch nicht mehr da", changes("1 Lauch (schon da)", "1 Lauch"))
        // Zwei Gerichte in einem Termin
        assertNull(changes("1 Zwiebel\n1 Zwiebel", "2 Zwiebeln"))
    }

    @Test fun hinUndZurueck() {
        val all = listOf(TakenEvent("1@5", "Nudelpfanne", "Zutaten:\n- 2 Zwiebeln\n", 2, items(pasta), setOf("zwiebel", "penne"), setOf("Pasta (Sahne)")), TakenEvent("2@9", "", " mit Rand "), TakenEvent("3@-9"))
        assertEquals(all, TakenEvent.fromJson(JSONArray(TakenEvent.toJson(all).toString())))
        assertEquals(listOf("Pasta"), all[0].dishes)
        assertTrue(all[2].dishes.isEmpty())
    }
}
