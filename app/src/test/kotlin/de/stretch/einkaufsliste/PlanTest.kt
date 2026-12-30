package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import de.stretch.einkaufsliste.core.Food
import de.stretch.einkaufsliste.core.MealPlan
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Kalender „Einkaufsliste“, in den die App schreiben darf. Merkt sich, was wirklich ankommt. */
class WritableCalendar : ReadProvider() {
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor = MatrixCursor(columns).apply {
        if ("instances" in uri.path!!) {
            val (from, to) = uri.pathSegments.takeLast(2).map { it.toLong() }
            rows.toList().sortedBy { it.second.getAsLong("dtstart") }.filter { it.second.getAsLong("dtstart") in from..to }.forEach { (id, v) ->
                addRow(columns!!.map { when (it) { "event_id" -> id; "begin" -> v.getAsLong("dtstart"); "allDay" -> v.getAsInteger("allDay"); "title" -> v.getAsString("title"); "description" -> v.getAsString("description"); else -> null } })
            }
        } else addRow(columns!!.map { when (it) { "_id" -> 3L; "calendar_displayName" -> "Einkaufsliste"; "account_name" -> "ich"; "sync_events" -> 1; "calendar_access_level" -> access; else -> "com.google" } })
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = if (left-- <= 0) null else (nextId++).let { rows[it] = values!!; ContentUris.withAppendedId(uri, it) }
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = rows[ContentUris.parseId(uri)]?.let { it.putAll(v); 1 } ?: 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = if (rows.remove(ContentUris.parseId(uri)) != null) 1 else 0

    companion object {
        val rows = LinkedHashMap<Long, ContentValues>()
        var nextId = 100L
        var access = 700
        /** So viele Termine nimmt der Kalender noch an. */
        var left = Int.MAX_VALUE
        fun put(id: Long, date: LocalDate, title: String, text: String = "") { rows[id] = ContentValues().apply { put("dtstart", date.toEpochDay() * 86_400_000); put("allDay", 1); put("title", title); put("description", text) } }
        fun titles() = rows.values.associate { LocalDate.ofEpochDay(it.getAsLong("dtstart") / 86_400_000) to it.getAsString("title") }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class PlanTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val model by lazy { ViewModelProvider(ui.activity)[AppModel::class.java] }
    private val app get() = model.getApplication<Application>()
    private val today = LocalDate.now()
    private fun d(plus: Int) = today.plusDays(plus.toLong())
    private fun settle(condition: () -> Boolean = { true }) = ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 && condition() }
    private fun act(block: () -> Unit) { ui.runOnUiThread(block); settle() }
    private fun day(date: LocalDate) = model.plan!!.days.first { it.date == date }

    private val recipes = listOf("Lachspfanne" to "400 g Lachsfilet", "Kürbissuppe" to "1 Hokkaido", "Lasagne" to "500 g Hackfleisch", "Gemüsecurry" to "2 Zucchini", "Linseneintopf" to "300 g Linsen",
        "Omelett" to "6 Eier", "Hähnchenspieße" to "600 g Hähnchenbrust", "Rinderrouladen" to "4 Rinderrouladen", "Spinatknödel" to "500 g Spinat")

    @Before fun kalenderUndRezepte() {
        WritableCalendar.rows.clear(); WritableCalendar.access = 700; WritableCalendar.left = Int.MAX_VALUE
        Robolectric.setupContentProvider(WritableCalendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val folder = fakeFolder(File(app.cacheDir, "plan"), *recipes.map { (name, item) -> "$name.md" to "# $name\n\nFür 2 Personen\n\n## Zutaten\n- $item\n- 1 Zwiebel\n\n## Zubereitung\n1. Kochen.\n" }.toTypedArray())
        ui.runOnUiThread { model.clear(); model.chooseFolder(folder) }
        settle { recipes.all { (name, _) -> model.allRecipes().any { it.title == name } } && (app.assets.list("rezepte").isNullOrEmpty() || model.recipes(Source.LIBRARY).isNotEmpty()) }
        // Mit den mitgelieferten wären die Vorschläge nicht vorherzusehen. Mit ihnen plant BuiltinTest.
        act { model.recipes(Source.LIBRARY).forEach { model.setHidden(it, true) } }
        assertEquals(recipes.map { it.first }.toSet(), model.allRecipes().map { it.title }.toSet())
    }

    @After fun loesen() {
        Store(app).apply { folder = null; calendar = null; agent = Agent.APP; ownEvents = emptyMap(); planPeople = null; planFood = Food.ALL; hidden = emptySet() }
        ui.runOnUiThread { model.clear() }
    }

    private fun open() { act { model.loadCalendar() }; act { model.openPlan() }; settle { model.plan != null } }
    private fun name(plus: Int) = MealPlan.name(d(plus))
    /** Drei feste Gerichte für die nächsten Tage, schon eingetragen */
    private fun enter(toList: Boolean = false): List<Long> {
        open()
        act { model.askPlan("3 Tage ab morgen, ${name(1)} Lasagne, ${name(2)} Omelett, ${name(3)} Kürbissuppe") }
        act { model.savePlan(toList) }
        settle { model.plan == null }
        return listOf("Lasagne", "Omelett", "Kürbissuppe").map { t -> WritableCalendar.rows.entries.first { it.value.getAsString("title") == t }.key }
    }

    @Test fun planenUndEintragen() {
        WritableCalendar.put(1, d(2), "Gulasch bei Oma")
        WritableCalendar.put(2, d(3), "Lasagne vorbereiten: Hackfleisch auftauen", "500 g Hackfleisch")
        act { model.loadCalendar() }
        ui.onNodeWithText("Kalender").performClick()
        ui.onNodeWithText("Woche planen").performClick()
        settle { model.plan != null }
        ui.onNodeWithText("Vorschlag machen").assertIsEnabled()
        ui.shot("planen-leer")
        // Ein Beispiel antippen setzt es ins Feld.
        ui.onNodeWithText("nächste Woche keto für 2").performClick()
        ui.onNode(hasSetTextAction() and hasText("nächste Woche keto für 2")).performTextClearance()
        ui.onNode(hasSetTextAction()).performTextInput("7 Tage für 3, ${name(1)} Lachs, ${name(4)} auswärts, ${name(5)} Drogerie: Klopapier, Katzenfutter")
        ui.onNodeWithText("Vorschlag machen").performClick()
        settle { model.isPlanned && model.plan!!.errands.isNotEmpty() }
        val plan = model.plan!!
        assertEquals("Lachspfanne", day(d(1)).title)
        assertEquals("Gulasch bei Oma", day(d(2)).taken)
        // Etwas vorzubereiten belegt den Tag nicht.
        assertTrue(day(d(3)).title != null)
        assertTrue(day(d(4)).free)
        assertEquals(5, plan.days.count { it.title != null })
        ui.shot("planen")
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Drogerie"))
        ui.shot("planen-unten")
        // Vor der Bestätigung steht nichts im Kalender.
        assertEquals(2, WritableCalendar.rows.size)
        ui.onNodeWithText("In den Kalender eintragen").performClick()
        ui.onNodeWithText("Neu: 5 Gerichte, 1 Einkauf", substring = true).assertExists()
        ui.shot("planen-bestaetigen")
        assertEquals(2, WritableCalendar.rows.size)
        ui.onNodeWithText("Eintragen").performClick()
        settle { model.plan == null && model.items.isNotEmpty() }

        assertEquals(8, WritableCalendar.rows.size)
        assertEquals("Lachspfanne für 3 Personen", WritableCalendar.titles()[d(1)])
        val event = WritableCalendar.rows.values.first { it.getAsString("title").startsWith("Lachs") }
        assertEquals(listOf(1, "UTC", "", 3L), listOf(event.getAsInteger("allDay"), event.getAsString("eventTimezone"), event.getAsString("description"), event.getAsLong("calendar_id")))
        assertEquals(event.getAsLong("dtstart") + 86_400_000, event.getAsLong("dtend"))
        assertEquals("Einkaufsliste:\nKlopapier\nKatzenfutter", WritableCalendar.rows.values.first { it.getAsString("title") == "Drogerie" }.getAsString("description"))
        // Mengen auf drei Personen umgerechnet, fremde Termine unberührt
        assertEquals("600 g", model.items.first { it.name == "Lachsfilet" }.amountText)
        assertTrue(model.items.any { it.name == "Klopapier" })
        assertFalse(model.items.any { it.name == "Hackfleisch" && it.sources.any { s -> "vorbereiten" in s } })
        assertEquals("Gulasch bei Oma", WritableCalendar.rows[1]!!.getAsString("title"))
        assertEquals(5, Store(app).ownEvents.size)
    }

    @Test fun nurEigeneTermineAendern() {
        val (lasagne, omelett, suppe) = enter(toList = true)
        settle { model.items.any { it.name == "Hackfleisch" } }
        val count = WritableCalendar.rows.size

        // Nichts geändert: Es gibt nichts einzutragen, und kein Gericht erscheint doppelt.
        open()
        act { model.askPlan("3 Tage ab morgen") }
        assertTrue(model.planChanges().isEmpty)
        assertEquals(listOf(lasagne, omelett, suppe), listOf(d(1), d(2), d(3)).map { day(it).event })

        // Die Suppe hat jemand umbenannt, dann gehört sie nicht mehr der App.
        WritableCalendar.rows[suppe]!!.put("title", "Suppe bei Eva")
        act { model.askPlan("tausche ${name(1)} gegen Fisch, streiche ${name(2)}, streiche ${name(3)}") }
        assertEquals(listOf(1, 2), model.planChanges().run { listOf(changed.size, deleted.size) })
        act { model.savePlan(false) }
        settle { model.plan == null }
        assertEquals("Lachspfanne", WritableCalendar.rows[lasagne]?.getAsString("title") ?: "fehlt")
        assertNull(WritableCalendar.rows[omelett])
        assertEquals("Suppe bei Eva", WritableCalendar.rows[suppe]!!.getAsString("title"))
        assertEquals(count - 1, WritableCalendar.rows.size)
        // Zutaten gestrichener Gerichte verschwinden, die anderen bleiben.
        assertFalse(model.items.any { it.name == "Hackfleisch" || it.name == "Eier" })
        assertTrue(model.items.any { it.name == "Hokkaido" })
        assertEquals("Lachspfanne" to d(1), Store(app).ownEvents[lasagne]!!.run { title to date })

        // Auch eine Notiz oder ein anderer Tag heißt: Das hat jemand bearbeitet. Verschoben bleibt der Termin der App, mit Notiz nicht.
        WritableCalendar.put(lasagne, d(1), "Lachspfanne", "Bringt Eva mit")
        open()
        assertEquals("Lachspfanne", day(d(1)).taken)
        act { model.askPlan("3 Tage ab morgen, tausche ${name(1)}") }
        assertTrue(model.plan!!.notes.any { "bleibt" in it })
        WritableCalendar.put(lasagne, d(2), "Lachspfanne")
        act { model.closePlan() }
        open()
        assertEquals(lasagne, day(d(2)).event)
    }

    /** Zwischen Vorschlag und Eintragen kann im Kalender etwas dazukommen. */
    @Test fun inzwischenGeaendert() {
        open()
        act { model.askPlan("3 Tage ab morgen") }
        WritableCalendar.put(7, d(2), "Pizza bei Eva")
        act { model.savePlan(false) }
        settle { model.plan == null }
        assertEquals("Pizza bei Eva", WritableCalendar.titles()[d(2)])
        assertEquals(3, WritableCalendar.rows.size)
        assertEquals(2, Store(app).ownEvents.size)
    }

    @Test fun fehlerBeimEintragen() {
        open()
        act { model.askPlan("3 Tage ab morgen") }
        // Geht gar nichts, bleibt der Plan für einen zweiten Versuch offen.
        WritableCalendar.left = 0
        act { model.savePlan(true) }
        assertTrue(model.isPlanned && WritableCalendar.rows.isEmpty())
        // Bricht es mittendrin ab, ist das Eingetragene bekannt und wird beim nächsten Mal nicht doppelt geplant.
        WritableCalendar.left = 1
        act { model.savePlan(true) }
        settle { model.plan == null }
        assertEquals(listOf(1, 1), listOf(WritableCalendar.rows.size, Store(app).ownEvents.size))
        WritableCalendar.left = Int.MAX_VALUE
        open()
        assertEquals(WritableCalendar.rows.keys.single(), day(d(1)).event)
    }

    @Test fun kuerzlichGegessenes() {
        // Sechs von neun Gerichten gab es letzte Woche, bleiben drei.
        val fresh = setOf("Lachspfanne", "Kürbissuppe", "Lasagne")
        recipes.map { it.first }.filter { it !in fresh }.forEachIndexed { i, title -> WritableCalendar.put(i + 1L, d(-i - 1), title) }
        open()
        act { model.askPlan("3 Tage") }
        assertEquals(fresh, model.plan!!.days.map { it.title }.toSet())
    }

    /** Nach einem Blick ins Rezept geht es weiter, wo man war. Zurück fragt nur nach, wenn etwas verloren ginge. */
    @Test fun zurueck() {
        val back = { act { ui.activity.onBackPressedDispatcher.onBackPressed() } }
        open()
        back()
        assertNull(model.plan)
        open()
        ui.onNode(hasSetTextAction()).performTextInput("2 Tage ab morgen, ${name(1)} Lasagne")
        ui.onNodeWithText("Vorschlag machen").performClick()
        settle { model.isPlanned }
        ui.onNode(hasSetTextAction()).performTextInput("ohne Pilze")
        ui.onNodeWithText("Zutaten auf die Einkaufsliste").performClick()
        ui.onNodeWithText("Lasagne").performClick()
        settle { model.opened != null }
        back()
        assertNull(model.opened)
        ui.onNode(hasSetTextAction() and hasText("ohne Pilze")).assertExists()
        ui.onNodeWithText("Zutaten auf die Einkaufsliste").assertIsOff()
        back()
        ui.onNodeWithText("Den Plan nicht eintragen?").assertExists()
        ui.onNodeWithText("Verwerfen").performClick()
        settle { model.plan == null }
        assertTrue(WritableCalendar.rows.isEmpty())
        open()
        ui.onNode(hasSetTextAction() and hasText("ohne Pilze")).assertDoesNotExist()
    }

    @Test fun vorgabenAntippen() {
        open()
        ui.onNodeWithText("3 Tage").performClick()
        settle { model.plan!!.days.size == 3 }
        ui.onNodeWithText("Vegetarisch").performClick()
        settle { model.plan!!.rules.food == Food.VEGGIE }
        assertFalse(model.isPlanned)
        ui.onNodeWithText("Vorschlag machen").performClick()
        settle { model.isPlanned }
        val veggie = setOf("Kürbissuppe", "Gemüsecurry", "Linseneintopf", "Omelett", "Spinatknödel")
        assertTrue(model.plan!!.days.all { it.title in veggie })
        act { model.askPlan("ohne Zwiebel") }
        // Jedes Rezept hier hat Zwiebeln; das Kreuz nimmt die Vorgabe zurück.
        assertTrue(model.plan!!.days.all { it.isOpen } && model.plan!!.notes.isNotEmpty())
        ui.onNodeWithText("ohne Zwiebel").performClick()
        settle { model.plan!!.rules.without.isEmpty() }
        assertTrue(model.plan!!.days.all { it.title in veggie })
        ui.onNodeWithContentDescription("${name(0)} tauschen").performClick()
        settle()
        act { model.pickDay(d(1), model.allRecipes().first { it.title == "Lasagne" }) }
        assertEquals("Lasagne", day(d(1)).title)
        act { model.planRules(model.plan!!.rules.copy(food = Food.VEGAN)) }
        assertEquals("Lasagne", day(d(1)).title)
        act { model.clearDay(d(1)) }
        assertTrue(day(d(1)).free)
        act { model.planPeople(4) }

        // Personen und Ernährung sind beim nächsten Mal voreingestellt und stehen im Backup.
        act { model.closePlan() }
        open()
        assertEquals(4 to Food.VEGAN, model.plan!!.run { people to rules.food })
        val store = Store(app)
        val saved = JSONObject(store.settings(null).toString())
        store.planPeople = null; store.planFood = Food.ALL
        store.restore(JSONObject())
        assertEquals(null to Food.ALL, store.planPeople to store.planFood)
        store.restore(saved)
        assertEquals(4 to Food.VEGAN, store.planPeople to store.planFood)
    }

    @Test fun verschiebenNimmtDieZutatenMit() {
        open()
        act { model.askPlan("3 Tage, ${name(1)} Lasagne, ${name(2)} auswärts") }
        act { model.savePlan(true) }
        settle { model.plan == null && model.items.any { it.name == "Hackfleisch" } }
        open()
        act { model.askPlan("verschiebe ${name(1)} auf ${name(2)}") }
        act { model.savePlan(false) }
        settle { model.plan == null }
        assertEquals("Lasagne", WritableCalendar.titles()[d(2)])
        assertNull(WritableCalendar.titles()[d(1)])
        assertEquals(1, model.items.count { it.name == "Hackfleisch" })
        assertTrue(model.items.first { it.name == "Hackfleisch" }.shares.single().event!!.endsWith("@${today(2)}"))
    }

    /** Lässt ein Rezept die Wahl, fragt die App vor dem Übernehmen in die Einkaufsliste. Im Kalender steht das Gericht dann schon. */
    @Test fun zutatenZurWahl() {
        val folder = fakeFolder(File(app.cacheDir, "wahl"), "Reispfanne.md" to "# Reispfanne\n\nFür 2 Personen\n\n## Zutaten\n- 250 g Reis\n- 200 g Scampi oder 100 g Chorizo\n\n## Zubereitung\n1. Braten.\n")
        act { model.chooseFolder(folder) }
        settle { model.allRecipes().map { it.title } == listOf("Reispfanne") }
        open()
        act { model.askPlan("morgen Reispfanne für 4") }
        act { model.savePlan(true) }
        settle { model.choosing != null }
        assertEquals("Reispfanne für 4 Personen", WritableCalendar.titles()[d(1)])
        assertTrue(model.items.isEmpty())
        ui.onNodeWithText("Was nimmst du?").assertExists()
        ui.onNodeWithText("Chorizo", substring = true).performClick()
        ui.onNodeWithText("Übernehmen").performClick()
        settle { model.items.isNotEmpty() }
        assertEquals(mapOf("Reis" to "500 g", "Chorizo" to "200 g"), model.items.associate { it.name to it.amountText })
    }

    @Test fun nurLesenUndFremderAgent() {
        WritableCalendar.access = 200
        act { model.loadCalendar() }
        act { model.openPlan() }
        // Umsonst planen soll niemand.
        assertNull(model.plan)
        ui.onNodeWithText("Kalender").performClick()
        ui.onNodeWithText("Woche planen").assertExists()
        act { model.chooseAgent(Agent.OTHER) }
        ui.onNodeWithText("Woche planen").assertDoesNotExist()
        act { model.chooseAgent(Agent.APP) }
        ui.onNodeWithContentDescription("Aktualisieren").assertExists()
    }
}
