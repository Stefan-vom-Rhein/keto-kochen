package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import androidx.lifecycle.SavedStateHandle
import de.stretch.einkaufsliste.core.Backup
import de.stretch.einkaufsliste.core.Ingredient
import de.stretch.einkaufsliste.core.IngredientParser
import de.stretch.einkaufsliste.core.ShoppingList
import de.stretch.einkaufsliste.core.TakenEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** Was mit übernommenen Gerichten passiert, wenn sich der Kalender danach ändert. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TakenTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var model: AppModel

    @Before fun kalender() {
        WritableCalendar.rows.clear()
        Robolectric.setupContentProvider(WritableCalendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
    }

    private fun put(id: Long, plus: Int, title: String, vararg ingredients: String) =
        WritableCalendar.put(id, LocalDate.now().plusDays(plus.toLong()), title, if (ingredients.isEmpty()) "" else "Zutaten:\n" + ingredients.joinToString("\n") { "- $it" })
    private fun key(id: Long, plus: Int) = "$id@${today(plus)}"
    private fun settle(condition: () -> Boolean = { true }) = waitUntil { model.busy == 0 && condition() }

    /** [recipes]: Name → Zutat für zwei Personen, als Dateien im Ordner */
    private fun start(vararg recipes: Pair<String, String>) {
        if (recipes.isNotEmpty()) Store(app).folder = fakeFolder(File(app.cacheDir, "uebernommen"), *recipes.map { (name, item) -> "$name.md" to "# $name\n\nFür 2 Personen\n\n## Zutaten\n- $item\n\n## Zubereitung\n1. Kochen.\n" }.toTypedArray())
        model = AppModel(app, SavedStateHandle())
        settle { recipes.all { r -> model.allRecipes().any { it.title == r.first } } }
        model.recipes(Source.LIBRARY).forEach { model.setHidden(it, true) }
        model.chooseDays(30)
    }
    private fun reload() { model.loadCalendar(); settle() }
    private fun take() { model.importMeals(); settle() }
    private fun meal(title: String) = model.meals.first { it.event.title == title }
    private fun changes() = model.meals.mapNotNull { m -> m.change?.let { m.event.title to it } }.toMap()
    private fun chosen() = model.meals.filter { it.selected }.map { it.event.title }
    private fun items() = model.items.map { (if (it.checked) "x " else "") + Ingredient(it.name, it.amount, it.unit) }.sorted()

    /** Jeden Freitag Pizza heißt auch: jeden Freitag einkaufen. */
    @Test fun serie() {
        put(1, 1, "Pizza", "500 g Brokkoli", "2 Tomaten")
        WritableCalendar.rows[1]!!.put("rrule", "FREQ=WEEKLY")
        start()
        assertEquals(5, model.meals.count { it.selected })
        take()
        assertEquals(listOf("10 Tomaten", "2,5 kg Brokkoli"), items())
        assertEquals(5, model.meals.count { it.imported })
        // Ab nächster Woche mehr Tomaten: Das betrifft jeden Termin.
        put(1, 1, "Pizza", "500 g Brokkoli", "3 Tomaten")
        WritableCalendar.rows[1]!!.put("rrule", "FREQ=WEEKLY")
        reload()
        assertEquals(List(5) { "3 statt 2 Tomaten" }, model.meals.map { it.change })
        take()
        assertEquals(listOf("15 Tomaten", "2,5 kg Brokkoli"), items())
        assertTrue(model.meals.all { it.imported && it.change == null })
    }

    @Test fun personenUndAnderesGericht() {
        put(1, 2, "Lauchkuchen für 2 Personen")
        put(2, 3, "Linseneintopf")
        put(3, 4, "Reste")
        start("Lauchkuchen" to "200 g Lauch", "Linseneintopf" to "300 g Linsen", "Brokkolipfanne" to "250 g Brokkoli")
        assertEquals(listOf("Lauchkuchen für 2 Personen", "Linseneintopf"), chosen())
        take()
        assertEquals(listOf("200 g Lauch", "300 g Linsen"), items())

        put(1, 2, "Lauchkuchen für 4 Personen")
        put(2, 3, "Brokkolipfanne")
        reload()
        assertEquals(mapOf("Lauchkuchen für 4 Personen" to "jetzt für 4 Personen", "Brokkolipfanne" to "Brokkolipfanne statt Linseneintopf"), changes())
        assertEquals(2 to 2, model.changed to model.missing)
        // Die Hälfte ist schon gekauft.
        model.toggle(model.items.first { it.name == "Lauch" })
        take()
        assertEquals(listOf("200 g Lauch", "250 g Brokkoli", "x 200 g Lauch"), items())
        reload()
        assertEquals(emptyMap<String, String>(), changes())
        assertEquals(0, model.missing)

        // In der App ändert sich die Personenzahl, solange das Gericht nicht übernommen ist. Sie gilt weiter, wenn der Termin neu gelesen wird.
        model.release(meal("Brokkolipfanne"))
        assertEquals(listOf("200 g Lauch", "x 200 g Lauch"), items())
        assertEquals(emptyList<String>(), chosen())
        model.setServings(meal("Brokkolipfanne"), 6)
        model.toggleMeal(meal("Brokkolipfanne"))
        take()
        assertEquals(listOf("200 g Lauch", "750 g Brokkoli", "x 200 g Lauch"), items())
        reload()
        assertEquals(6, meal("Brokkolipfanne").servings)
        assertNull(meal("Brokkolipfanne").change)
        assertEquals(emptyList<String>(), chosen())
    }

    @Test fun keineZutatenMehr() {
        put(1, 2, "Zwiebelkuchen", "4 Zwiebeln", "200 g Speck")
        start()
        take()
        model.toggle(model.items.first { it.name == "Speck" })
        put(1, 2, "Bei Oma")
        reload()
        // Das nimmt etwas von der Liste, deshalb entscheidet der Nutzer.
        assertEquals(mapOf("Bei Oma" to "keine Zutaten mehr"), changes())
        assertEquals(emptyList<String>(), chosen())
        assertTrue(meal("Bei Oma").run { isDish && isOpen })
        assertEquals(listOf("4 Zwiebeln", "x 200 g Speck"), items())
        model.toggleMeal(meal("Bei Oma"))
        take()
        assertEquals(listOf("x 200 g Speck"), items())
        assertFalse(meal("Bei Oma").isDish)
        reload()
        assertFalse(meal("Bei Oma").run { imported || isDish })
    }

    /** Ein Rezept, das der Nutzer selbst zugeordnet hat, bleibt zugeordnet. */
    @Test fun zugeordnet() {
        put(1, 2, "Besuch von Oma")
        start("Lauchkuchen" to "200 g Lauch")
        model.assign(meal("Besuch von Oma"), model.allRecipes().single())
        take()
        assertEquals(listOf("200 g Lauch"), items())
        reload()
        assertTrue(meal("Besuch von Oma").run { imported && !selected && change == null && refTitle == "Lauchkuchen" })
        WritableCalendar.rows[1]!!.put("description", "Um 18 Uhr, Oma bringt Kuchen mit.")
        reload()
        assertTrue(meal("Besuch von Oma").run { imported && change == null && refTitle == "Lauchkuchen" })
    }

    /** Viele Kalender-Apps löschen beim Verschieben den alten Termin und legen einen neuen an. */
    @Test fun neuAngelegt() {
        put(1, 2, "Zwiebelkuchen", "4 Zwiebeln")
        put(2, 5, "Quiche", "1 Lauch")
        start()
        take()
        WritableCalendar.rows.remove(1)
        put(8, 4, "Zwiebelkuchen", "4 Zwiebeln", "200 g Speck")
        put(9, 4, "Suppe", "1 Kürbis")
        reload()
        assertEquals(listOf("Zwiebelkuchen", "Suppe"), chosen())
        assertEquals(mapOf("Zwiebelkuchen" to "neu 200 g Speck"), changes())
        assertEquals(mapOf("Zwiebelkuchen" to today(4), "Quiche" to today(5)), ShoppingList.due(model.items))
        take()
        assertEquals(listOf("1 Kürbis", "1 Lauch", "200 g Speck", "4 Zwiebeln"), items())
        // Gelöscht und nicht ersetzt: Die Liste bleibt, wie sie ist. Dasselbe Gericht Wochen später ist ein neues.
        WritableCalendar.rows.remove(8)
        put(10, 20, "Zwiebelkuchen", "4 Zwiebeln", "200 g Speck")
        reload()
        assertEquals(listOf("1 Kürbis", "1 Lauch", "200 g Speck", "4 Zwiebeln"), items())
        assertEquals(listOf("Zwiebelkuchen"), chosen())
    }

    /** Einkauf und Feier nennen oft dieselbe Liste. Zwei Wochen später wird neu eingekauft. */
    @Test fun gleicheListe() {
        put(1, 1, "Einkauf fürs Fest", "4 Zwiebeln", "1 Lauch")
        put(2, 3, "Fest", "1 Lauch", "4 Zwiebeln")
        put(3, 15, "Noch ein Fest", "4 Zwiebeln", "1 Lauch")
        start()
        assertEquals(listOf("Einkauf fürs Fest", "Noch ein Fest"), chosen())
        assertEquals("Einkauf fürs Fest", meal("Fest").duplicateOf)
        model.toggleMeal(meal("Noch ein Fest"))
        take()
        assertEquals(listOf("1 Lauch", "4 Zwiebeln"), items())
        reload()
        assertEquals(listOf(true, true, false), model.meals.map { it.imported })
        model.chooseListDays(30)
        assertEquals(1, model.missing)
        // Kommt die Feier erst später in den Kalender, zählt sie genauso.
        WritableCalendar.rows.remove(2)
        reload()
        put(4, 2, "Feier", "1 Lauch", "4 Zwiebeln")
        reload()
        assertTrue(meal("Feier").run { imported && !selected })
        model.toggleMeal(meal("Noch ein Fest"))
        take()
        assertEquals(listOf("2 Lauch", "8 Zwiebeln"), items())
    }

    /** Beim ersten Start nach dem Update weiß die App nur, welche Termine schon dran waren. */
    @Test fun ausAeltererVersion() {
        put(1, 1, "Einkauf fürs Fest", "4 Zwiebeln", "1 Lauch")
        put(2, 3, "Fest", "1 Lauch", "4 Zwiebeln")
        put(3, 15, "Noch ein Fest", "4 Zwiebeln", "1 Lauch")
        app.getSharedPreferences("einstellungen", Context.MODE_PRIVATE).edit().putStringSet("importiert", setOf(key(1, 1))).putStringSet("importierte_listen", setOf("1 lauch|4 zwiebeln")).commit()
        Store(app).saveItems(ShoppingList.add(emptyList(), listOf("4 Zwiebeln", "1 Lauch").flatMap { IngredientParser.parseLine(it) }, "Einkauf fürs Fest", day = today(1), event = key(1, 1)))
        start()
        assertEquals(listOf(true, true, false), model.meals.map { it.imported })
        assertEquals(emptyMap<String, String>(), changes())
        assertEquals(listOf("Noch ein Fest"), chosen())
        assertEquals(emptySet<String>(), Store(app).oldLists)
        // Von da an zählt, was im Kalender steht.
        put(1, 1, "Einkauf fürs Fest", "6 Zwiebeln", "1 Lauch")
        reload()
        assertEquals(mapOf("Einkauf fürs Fest" to "6 statt 4 Zwiebeln"), changes())
        model.toggleMeal(meal("Noch ein Fest"))
        take()
        assertEquals(listOf("1 Lauch", "6 Zwiebeln"), items())
        // Nach einem Neustart weiß sie es noch.
        start()
        assertEquals(listOf(true, true, false), model.meals.map { it.imported })
        assertEquals(emptyMap<String, String>(), changes())
    }

    /** Wie auf einem neuen Handy: keine Liste und nichts übernommen */
    private fun leer() {
        Store(app).apply { saveItems(emptyList()); saveTaken(emptyList()) }
        start()
    }

    /** Auf einem anderen Handy haben dieselben Termine andere Nummern. */
    @Test fun neuesHandy() {
        put(1, 1, "Zwiebelkuchen", "4 Zwiebeln")
        put(2, 5, "Quiche", "1 Lauch")
        start()
        take()
        model.toggle(model.items.first { it.name == "Zwiebeln" })
        val file = File(app.cacheDir, "backup.zip")
        fun restore() {
            model.openBackup(Uri.fromFile(file))
            settle { model.restoring != null }
            model.restore(setOf(Backup.Part.LIST), false)
            settle { model.meals.isNotEmpty() }
        }
        model.createBackup(Uri.fromFile(file), setOf(Backup.Part.LIST))
        settle { file.length() > 0 }

        WritableCalendar.rows.clear()
        put(1, 8, "Suppe", "1 Kürbis")
        put(21, 1, "Zwiebelkuchen", "4 Zwiebeln")
        put(22, 5, "Quiche", "2 Lauch")
        leer()
        assertEquals(3, chosen().size)
        restore()
        assertEquals(listOf("Quiche", "Suppe"), chosen())
        assertEquals(mapOf("Quiche" to "2 statt 1 Lauch"), changes())
        take()
        assertEquals(listOf("1 Kürbis", "2 Lauch", "x 4 Zwiebeln"), items())
        assertEquals(setOf(key(21, 1), key(22, 5), key(1, 8)), model.items.flatMap { it.shares }.map { it.event }.toSet())

        // Ein Backup aus einer älteren Version kennt nur die Listen und bei den Zutaten nur Gericht und Tag.
        val old = ShoppingList.add(emptyList(), IngredientParser.parseLine("4 Zwiebeln"), "Zwiebelkuchen", day = today(1))
        file.outputStream().use { Backup.write(it, Backup.Content(items = old, imported = setOf(key(77, 1), "4 zwiebeln"))) }
        leer()
        restore()
        assertEquals(mapOf("Zwiebelkuchen" to "auf der Liste", "Quiche" to null, "Suppe" to null), states())
        assertEquals(listOf(key(21, 1)), model.items.single().shares.map { it.event })
        put(21, 1, "Zwiebelkuchen", "5 Zwiebeln")
        reload()
        assertEquals("5 statt 4 Zwiebeln", meal("Zwiebelkuchen").change)
        model.meals.filter { it.selected && it.event.title != "Zwiebelkuchen" }.forEach { model.toggleMeal(it) }
        take()
        assertEquals(listOf("5 Zwiebeln"), items())
    }

    private fun states() = model.meals.filter { it.isDish }.associate { it.event.title to model.purchase(it)?.label }
    private fun check(vararg names: String) = names.forEach { name -> model.toggle(model.items.first { it.name == name && !it.checked }) }

    /** Rechts im Kalender steht, wie weit der Einkauf ist, auch nachdem „Erledigt“ geleert ist. */
    @Test fun kaufstand() {
        put(1, 0, "Krautsalat", "1 Weißkohl", "2 Möhren", "3 EL Öl")
        put(2, 0, "Reissalat", "300 g Basmatireis", "2 Möhren")
        put(3, 5, "Quiche", "1 Lauch", "200 g Sahne")
        start()
        assertEquals(mapOf("Krautsalat" to null, "Reissalat" to null, "Quiche" to null), states())
        take()
        assertEquals(mapOf("Krautsalat" to "auf der Liste", "Reissalat" to "auf der Liste", "Quiche" to "auf der Liste"), states())
        // Die Möhren sind für beide. Öl ist bestimmt zu Hause und zählt nicht.
        check("Möhren")
        assertEquals(mapOf("Krautsalat" to "teilweise gekauft", "Reissalat" to "teilweise gekauft", "Quiche" to "auf der Liste"), states())
        model.removeChecked()
        assertEquals(mapOf("Krautsalat" to "teilweise gekauft", "Reissalat" to "teilweise gekauft", "Quiche" to "auf der Liste"), states())
        check("Weißkohl", "Basmatireis")
        assertEquals(mapOf("Krautsalat" to "gekauft", "Reissalat" to "gekauft", "Quiche" to "auf der Liste"), states())
        // Ein Versehen beim Abhaken lässt sich zurücknehmen.
        model.toggle(model.items.first { it.name == "Weißkohl" })
        assertEquals("teilweise gekauft", states()["Krautsalat"])
        check("Weißkohl")
        model.removeChecked()
        val bought = mapOf("Krautsalat" to "gekauft", "Reissalat" to "gekauft", "Quiche" to "auf der Liste")
        assertEquals(bought, states())
        reload()
        assertEquals(bought, states())
        start()
        assertEquals(bought, states())

        // Noch einmal auswählen geht nicht.
        model.selectAll(true)
        model.meals.forEach { model.toggleMeal(it) }
        assertEquals(emptyList<String>(), chosen())
        assertEquals(0, model.missing)
        // Was der Nutzer doch zu Hause hat, muss er nicht mehr kaufen.
        model.items.filter { !it.home }.forEach { model.setHome(it, true) }
        assertEquals("gekauft", states()["Quiche"])
    }

    /** Abgehakt wird nur, was im gewählten Zeitraum liegt. */
    @Test fun kaufstandFuerSpaeter() {
        put(1, 1, "Krautsalat", "2 Möhren", "1 Weißkohl")
        put(2, 5, "Eintopf", "4 Möhren", "300 g Linsen")
        start()
        take()
        model.chooseListDays(3)
        model.toggle(model.shown.first { it.name == "Möhren" })
        assertEquals(mapOf("Krautsalat" to "teilweise gekauft", "Eintopf" to "auf der Liste"), states())
        assertEquals(listOf("1 Weißkohl", "300 g Linsen", "4 Möhren", "x 2 Möhren"), items())
    }

    /** „Liste leeren“ vergisst nur, was noch nicht gekauft ist. */
    @Test fun listeGeleert() {
        put(1, 1, "Zwiebelkuchen", "4 Zwiebeln", "200 g Speck")
        put(2, 1, "Krautsalat", "1 Weißkohl", "2 Möhren")
        put(3, 2, "Quiche", "1 Lauch")
        start()
        take()
        check("Weißkohl", "Möhren", "Speck")
        model.clear()
        assertEquals(emptyList<String>(), items())
        assertEquals(mapOf("Zwiebelkuchen" to null, "Krautsalat" to "gekauft", "Quiche" to null), states())
        assertEquals(listOf("Zwiebelkuchen", "Quiche"), chosen())
        take()
        assertEquals(listOf("1 Lauch", "200 g Speck", "4 Zwiebeln"), items())
        start()
        assertEquals(mapOf("Zwiebelkuchen" to "auf der Liste", "Krautsalat" to "gekauft", "Quiche" to "auf der Liste"), states())
    }

    /** Einzeln Gelöschtes ist nicht gekauft. */
    @Test fun vonDerListeGeloescht() {
        put(1, 1, "Zwiebelkuchen", "4 Zwiebeln", "200 g Speck", "2 EL Öl")
        put(2, 1, "Krautsalat", "1 Weißkohl", "2 Möhren")
        start()
        take()
        fun remove(name: String) = model.remove(model.items.first { it.name == name })
        remove("Zwiebeln")
        assertEquals("auf der Liste", states()["Zwiebelkuchen"])
        remove("Speck")
        assertEquals(null, states()["Zwiebelkuchen"])
        assertEquals(emptyList<String>(), chosen())
        assertEquals(listOf("1 Weißkohl", "2 Möhren"), items())
        // Ist ein Teil gekauft und der Rest gelöscht, fehlt nichts mehr.
        check("Weißkohl")
        remove("Weißkohl")
        assertEquals("teilweise gekauft", states()["Krautsalat"])
        remove("Möhren")
        assertEquals("gekauft", states()["Krautsalat"])
        model.toggleMeal(meal("Zwiebelkuchen"))
        take()
        assertEquals(listOf("2 EL Öl", "200 g Speck", "4 Zwiebeln"), items())
    }

    /** Wer die Zutaten ohne Umweg über den Kalender hat, sagt es der App. */
    @Test fun schonGekauft() {
        put(1, 0, "Krautsalat", "1 Weißkohl", "2 Möhren")
        put(2, 1, "Besuch von Oma")
        start("Lauchkuchen" to "200 g Lauch")
        model.assign(meal("Besuch von Oma"), model.allRecipes().single())
        listOf("Krautsalat", "Besuch von Oma").forEach { model.markBought(meal(it)) }
        assertEquals(mapOf("Krautsalat" to "gekauft", "Besuch von Oma" to "gekauft"), states())
        assertEquals(emptyList<String>(), items())
        assertEquals(0, model.missing)
        start()
        assertEquals(mapOf("Krautsalat" to "gekauft", "Besuch von Oma" to "gekauft"), states())
        assertEquals("Lauchkuchen", meal("Besuch von Oma").refTitle)

        // Kommt im Kalender etwas dazu, fehlt nur das.
        put(1, 0, "Krautsalat", "1 Weißkohl", "3 Möhren")
        reload()
        assertEquals(mapOf("Krautsalat" to "3 statt 2 Möhren"), changes())
        assertEquals("gekauft", states()["Krautsalat"])
        take()
        assertEquals(listOf("1 Möhre"), items())
        assertEquals("auf der Liste", states()["Krautsalat"])
        // Doch nicht: Das Rezept bleibt zugeordnet.
        model.release(meal("Besuch von Oma"))
        assertEquals(mapOf("Krautsalat" to "auf der Liste", "Besuch von Oma" to null), states())
        assertEquals(emptyList<String>(), chosen())
        assertEquals("Lauchkuchen", meal("Besuch von Oma").refTitle)
    }

    /** Aus dem Rezept auf die Liste gesetzt ist auch auf der Liste. */
    @Test fun direktAusDemRezept() {
        put(1, 2, "Abendessen: Lauchkuchen")
        put(2, 20, "Linseneintopf")
        put(3, 3, "Buffet")
        WritableCalendar.rows[3]!!.put("description", "Zutatenliste Krautsalat:\n- 1 Weißkohl\n\nZutatenliste Reissalat:\n- 300 g Basmatireis")
        start("Lauchkuchen" to "200 g Lauch", "Linseneintopf" to "300 g Linsen", "Krautsalat" to "1 Weißkohl")
        assertEquals(2, meal("Buffet").inline.size)
        model.allRecipes().forEach { model.addToList(it); settle() }
        // In drei Wochen gibt es ihn noch einmal, und zum Buffet fehlt der Reissalat.
        assertEquals(mapOf("Abendessen: Lauchkuchen" to "auf der Liste", "Buffet" to null, "Linseneintopf" to null), states())
        assertEquals(listOf("Buffet", "Linseneintopf"), chosen())
        // Was zu einem Gericht im Kalender gehört, richtet sich nach dessen Tag. Der Rest ist immer zu sehen.
        assertEquals(mapOf("Lauchkuchen" to today(2)), model.due)
        assertEquals(listOf("Lauchkuchen“ steht für ${dayText(today(2))} auf", "Linseneintopf“ steht auf", "Krautsalat“ steht auf").sorted(), model.messages.map { it.removePrefix("„").removeSuffix(" der Einkaufsliste.") }.sorted())
        fun shown(days: Int): Set<String> { model.chooseListDays(days); return model.shown.map { it.name }.toSet() }
        assertEquals(setOf("Lauch", "Linsen", "Weißkohl"), shown(3))
        put(1, 5, "Abendessen: Lauchkuchen")
        reload()
        assertEquals(setOf("Linsen", "Weißkohl"), shown(3))
        assertEquals(setOf("Lauch", "Linsen", "Weißkohl"), shown(7))
        assertEquals("auf der Liste", states()["Abendessen: Lauchkuchen"])
        check("Lauch")
        model.removeChecked()
        assertEquals("gekauft", states()["Abendessen: Lauchkuchen"])

        // Der Termin kommt erst danach in den Kalender.
        put(4, 4, "Linseneintopf")
        reload()
        assertEquals("auf der Liste", model.purchase(model.meals.first { it.event.id == 4L })?.label)
        assertEquals(null, model.purchase(model.meals.first { it.event.id == 2L }))
        assertEquals(setOf("Weißkohl"), shown(3))
        model.chooseListDays(7)
        check("Linsen")
        reload()
        assertEquals("gekauft", model.purchase(model.meals.first { it.event.id == 4L })?.label)
    }

    private fun ref(title: String) = model.allRecipes().first { it.title == title }
    private fun shown(days: Int): List<String> { model.chooseListDays(days); return model.shown.filter { !it.checked }.map { it.name }.sorted() }
    /** Wie „Auf die Einkaufsliste“ im geöffneten Rezept */
    private fun again() {
        settle { model.opened != null }
        model.opened!!.let { open -> model.addIngredients(open.choice.result().ingredientsFor(open.slot?.servings), open.choice.title, open.slot) }
        model.opened = null
    }

    /** Eingekauft und dann noch einmal auf die Liste gesetzt: Es ist wieder offen, und zwar für den Tag im Kalender. */
    @Test fun nochEinmalAufDieListe() {
        val pasta = "Nudelpfanne mit Zwiebeln"
        put(1, 5, "$pasta für 4 Personen")
        put(2, 1, "Krautsalat", "1 Weißkohl")
        put(3, 20, "Linseneintopf")
        start(pasta to "150 g Penne", "Linseneintopf" to "300 g Linsen")
        model.selectAll(true)
        take()
        model.chooseListDays(30)
        check("Penne", "Weißkohl", "Linsen")
        assertEquals(setOf("gekauft"), states().values.toSet())
        // Aus dem Kalender geöffnet, und das Gekaufte steht noch unter „Erledigt“
        model.openMeal(meal("$pasta für 4 Personen"))
        again()
        assertEquals("1 Zutat aus „$pasta“ für ${dayText(today(5))} hinzugefügt.", model.messages.last())
        fun open() {
            assertEquals(mapOf("$pasta für 4 Personen" to "auf der Liste", "Krautsalat" to "gekauft", "Linseneintopf" to "gekauft"), states())
            assertEquals(listOf(emptyList(), listOf("Penne")), listOf(3, 7).map(::shown))
            assertEquals(mapOf(pasta to today(5)), model.due)
        }
        open()
        assertEquals(listOf("300 g Penne", "x 1 Weißkohl", "x 300 g Linsen", "x 300 g Penne"), items())
        model.removeChecked()
        open()
        reload()
        open()
        start()
        open()
        check("Penne")
        model.removeChecked()
        assertEquals("gekauft", states()["$pasta für 4 Personen"])

        // Aus der Rezeptliste, mit „Auf die Einkaufsliste“ im Rezept oder mit dem Einkaufswagen
        model.open(ref(pasta))
        again()
        assertEquals("1 Zutat aus „$pasta“ für ${dayText(today(5))} hinzugefügt.", model.messages.last())
        assertEquals(mapOf(pasta to today(5)), model.due)
        // Für zwei statt vier Personen: Der Rest ist noch da.
        assertEquals("teilweise gekauft", states()["$pasta für 4 Personen"])
        model.addToList(ref(pasta))
        settle()
        assertEquals("„$pasta“ steht für ${dayText(today(5))} auf der Einkaufsliste.", model.messages.last())
        open()
        // Von der Überschrift der Liste geht es genauso zum Rezept.
        model.openDish(pasta)
        again()
        open()
        assertEquals(listOf("600 g Penne"), items())
        // Doch nicht: Dann ist auch das weg, was dazukam.
        model.release(meal("$pasta für 4 Personen"))
        assertEquals(emptyList<String>(), items())
        assertNull(states()["$pasta für 4 Personen"])

        // Was erst in drei Wochen dran ist, kann aus der Rezeptliste auch für morgen sein, aus dem Kalender nicht.
        model.addToList(ref("Linseneintopf"))
        settle()
        assertEquals("„Linseneintopf“ steht auf der Einkaufsliste.", model.messages.last())
        assertEquals("gekauft" to listOf("Linsen"), states()["Linseneintopf"] to shown(3))
        assertEquals(emptyMap<String, Long>(), model.due)
        model.remove(model.items.single())
        model.openMeal(meal("Linseneintopf"))
        again()
        assertEquals("auf der Liste" to emptyList<String>(), states()["Linseneintopf"] to shown(7))
        assertEquals(listOf("Linsen"), shown(30))
    }

    /** Version 1.15 (18) ließ bei Zutaten direkt aus dem Rezept den Termin oder den Tag weg. */
    @Test fun ohneTagAusVersion18() {
        put(1, 5, "Quiche", "1 Lauch", "200 g Sahne")
        put(2, 4, "Reissalat", "300 g Basmatireis")
        start()
        take()
        check("Lauch", "Sahne", "Basmatireis")
        model.removeChecked()
        fun loose(dish: String, vararg names: String) = ShoppingList.add(emptyList(), names.map { IngredientParser.parseLine(it).single() }, dish)
        val list = loose("Quiche", "1 Lauch", "200 g Sahne") + loose("Reissalat", "300 g Basmatireis").map { i -> i.copy(shares = i.shares.map { it.copy(event = key(2, 4)) }) }
        Store(app).saveItems(list.mapIndexed { i, item -> item.copy(id = i + 1L) })
        start()
        assertEquals(mapOf("Quiche" to "auf der Liste", "Reissalat" to "auf der Liste"), states())
        assertEquals(mapOf("Quiche" to today(5), "Reissalat" to today(4)), model.due)
        assertEquals(listOf(emptyList(), listOf("Basmatireis", "Lauch", "Sahne")), listOf(3, 7).map(::shown))
    }

    /** Eine ältere Version las „Salate vorbereiten“ wie ein Gericht. Was darüber gekauft ist, gehört zu den Salaten. */
    @Test fun ueberVorbereitungGekauft() {
        val title = "Fest-Salate vorbereiten: Tofu auftauen, einkaufen"
        put(1, 0, title, "Rote Bete", "2 Äpfel", "300 g Basmatireis", "2 Möhren", "400 g Tofu")
        put(2, 0, "Rote-Bete-Salat", "500 g Rote Bete", "1 Apfel", "3 EL Öl")
        put(3, 0, "Reissalat", "300 g Basmatireis", "2 Möhren")
        put(4, 1, "Obstsalat", "2 Äpfel", "1 Banane")
        put(5, 20, "Reissalat für Oma", "300 g Basmatireis", "2 Möhren")
        app.getSharedPreferences("einstellungen", Context.MODE_PRIVATE).edit().putStringSet("importiert", setOf(key(1, 0))).commit()
        val list = ShoppingList.add(emptyList(), listOf("Rote Bete", "2 Äpfel", "300 g Basmatireis", "2 Möhren", "400 g Tofu").flatMap { IngredientParser.parseLine(it) }, title, day = today(), event = key(1, 0))
        Store(app).saveItems(list.map { if (it.name == "Tofu" || it.name == "Möhren") it else it.copy(checked = true) })
        start()
        assertFalse(model.meals.first { it.event.title == title }.isDish)
        // Zum Obstsalat fehlt die Banane, und in drei Wochen wird neu eingekauft.
        assertEquals(mapOf("Rote-Bete-Salat" to "gekauft", "Reissalat" to "teilweise gekauft", "Obstsalat" to null, "Reissalat für Oma" to null), states())
        assertEquals(listOf("Obstsalat", "Reissalat für Oma"), chosen())
        check("Möhren")
        model.removeChecked()
        val bought = mapOf("Rote-Bete-Salat" to "gekauft", "Reissalat" to "gekauft", "Obstsalat" to null, "Reissalat für Oma" to null)
        assertEquals(bought, states())
        start()
        assertEquals(bought, states())
        assertEquals(listOf("400 g Tofu"), items())
    }

    /** Dasselbe, wenn „Erledigt“ schon geleert ist, bevor der Salat im Kalender steht. Sagt der Nutzer „Doch nicht gekauft“, bleibt es dabei. */
    @Test fun ueberGeloeschtenTerminGekauft() {
        put(1, 0, "Buffet", "1 Weißkohl", "2 Möhren", "1 Lauch")
        start()
        take()
        check("Weißkohl", "Möhren")
        model.removeChecked()
        WritableCalendar.rows.clear()
        put(2, 1, "Krautsalat", "1 Weißkohl", "2 Möhren")
        put(3, 2, "Quiche", "1 Lauch")
        reload()
        assertEquals(mapOf("Krautsalat" to "gekauft", "Quiche" to "auf der Liste"), states())
        listOf("Krautsalat", "Quiche").forEach { model.release(meal(it)) }
        assertEquals(emptyList<String>(), items())
        repeat(2) { round ->
            assertEquals(mapOf("Krautsalat" to null, "Quiche" to null), states())
            if (round == 0) start()
        }
        model.selectAll(true)
        take()
        assertEquals(listOf("1 Lauch", "1 Weißkohl", "2 Möhren"), items())
    }

    /** Vergangenes bleibt drei Tage stehen, falls erst später gekocht wird. */
    @Test fun historie() {
        put(1, -4, "Linsensuppe", "300 g Linsen")
        put(2, -3, "Quiche", "1 Lauch")
        put(3, -2, "Zahnarzt")
        put(4, -1, "Krautsalat", "1 Weißkohl")
        put(5, -1, "Zwiebelkuchen", "4 Zwiebeln")
        put(6, 0, "Reissalat", "300 g Basmatireis")
        start()
        assertEquals(listOf("Quiche", "Krautsalat", "Zwiebelkuchen", "Reissalat"), model.meals.map { it.event.title })
        assertEquals(listOf("Reissalat"), chosen())
        listOf("Krautsalat", "Zwiebelkuchen").forEach { model.toggleMeal(meal(it)) }
        take()
        check("Weißkohl", "Basmatireis")
        model.removeChecked()
        assertEquals(mapOf("Quiche" to null, "Krautsalat" to "gekauft", "Zwiebelkuchen" to "auf der Liste", "Reissalat" to "gekauft"), states())
        // Überfällig ist nur, wofür noch etwas fehlt.
        assertEquals(listOf("Quiche", "Zwiebelkuchen"), model.meals.filter { model.isOverdue(it) }.map { it.event.title })
        assertEquals(listOf("Quiche", "Krautsalat", "Zwiebelkuchen", "Reissalat"), model.toCook.map { it.dish })
        // Der Zeitraum betrifft nur, was kommt.
        model.chooseDays(3)
        assertEquals(4, model.meals.size)
        // Notizen am Tag danach ändern nichts mehr am Einkauf.
        put(4, -1, "Krautsalat", "1 Weißkohl", "2 Möhren")
        reload()
        assertEquals(emptyMap<String, String>(), changes())
    }

    /** Was die App sich zu Terminen merkt, räumt sie nach einem Monat weg, außer es steht noch etwas davon auf der Liste. */
    @Test fun langeHer() {
        fun taken(id: Long, plus: Int) = TakenEvent(key(id, plus), "Quiche", "1 Lauch", items = emptyList())
        Store(app).apply {
            saveTaken(listOf(taken(1, -31), taken(2, -29), taken(3, -40)))
            saveItems(ShoppingList.add(emptyList(), IngredientParser.parseLine("1 Lauch"), "Quiche", day = today(-40), event = key(3, -40)))
        }
        start()
        assertEquals(setOf(key(2, -29), key(3, -40)), Store(app).loadTaken().keys)
    }

    /** Ein anderes Gericht am selben Tag beginnt von vorn, auch wenn für das alte schon etwas gekauft ist. */
    @Test fun anderesGerichtNachDemEinkauf() {
        put(1, 1, "Zwiebelkuchen", "4 Zwiebeln", "200 g Speck")
        start()
        take()
        check("Speck")
        assertEquals("teilweise gekauft", states()["Zwiebelkuchen"])
        put(1, 1, "Krautsalat", "1 Weißkohl")
        reload()
        assertEquals(mapOf("Krautsalat" to "neu 1 Weißkohl, ohne Zwiebeln, ohne Speck"), changes())
        take()
        assertEquals(listOf("1 Weißkohl", "x 200 g Speck"), items())
        assertEquals(mapOf("Krautsalat" to "auf der Liste"), states())
        assertEquals(listOf("Zwiebelkuchen"), model.items.first { it.name == "Speck" }.sources)
        model.removeChecked()
        assertEquals(mapOf("Krautsalat" to "auf der Liste"), states())
    }

    /** Ändert der Nutzer nur seine Auswahl, bleibt sie beim nächsten Abgleich stehen. */
    @Test fun aenderungAbgewaehlt() {
        put(1, 1, "Zwiebelkuchen", "4 Zwiebeln")
        start()
        take()
        put(1, 1, "Zwiebelkuchen", "5 Zwiebeln")
        reload()
        assertEquals(listOf("Zwiebelkuchen"), chosen())
        model.toggleMeal(meal("Zwiebelkuchen"))
        reload()
        assertEquals(emptyList<String>(), chosen())
        assertEquals(1 to 1, model.changed to model.missing)
        // Nur Schreibweise oder Notizen: nichts zu melden
        put(1, 1, "Zwiebelkuchen", "4 Zwiebeln")
        WritableCalendar.rows[1]!!.put("description", "Schmeckt kalt am besten.\n\nZutaten:\n* 4 Zwiebeln")
        reload()
        assertEquals(emptyMap<String, String>(), changes())
        assertEquals(0, model.missing)
    }
}
