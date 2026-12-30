package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.provider.CalendarContract
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import de.stretch.einkaufsliste.core.Ingredient
import de.stretch.einkaufsliste.core.ShoppingList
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

/** Übernommene Gerichte bleiben im Kalender stehen, und von der Liste geht es zurück zum Rezept. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class CalendarTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val model by lazy { ViewModelProvider(ui.activity)[AppModel::class.java] }
    private val app get() = model.getApplication<Application>()
    private fun settle(condition: () -> Boolean = { true }) = ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 && condition() }
    private fun act(block: () -> Unit) { ui.runOnUiThread(block); settle() }
    private fun put(id: Long, plus: Int, title: String, vararg ingredients: String) =
        WritableCalendar.put(id, LocalDate.now().plusDays(plus.toLong()), title, if (ingredients.isEmpty()) "" else "Zutaten:\n" + ingredients.joinToString("\n") { "- $it" })
    private fun rows() = model.meals.filter { it.isDish }.map { it.event.title }
    private fun scrollTo(text: String) = ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
    private fun tap(text: String) { ui.onNodeWithText(text).performClick(); settle() }
    private fun box(title: String) = ui.onNode(isToggleable() and hasAnyAncestor(hasText(title)))
    /** Was im Kalender rechts neben dem Gericht steht */
    private fun row(title: String, state: String) = ui.onNode(hasText(state) and hasAnyAncestor(hasText(title)))
    private fun plate(title: String) = ui.onNode(hasTestTag("Teller") and hasAnySibling(hasText(title)), useUnmergedTree = true)

    private val pasta = "Nudelpfanne mit Zwiebeln"

    @Before fun kalender() {
        WritableCalendar.rows.clear()
        Robolectric.setupContentProvider(WritableCalendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        settle()
        act { model.clear(); model.recipes(Source.LIBRARY).forEach { if (it.source == Source.BUILTIN) model.setHidden(it, true) else model.deleteFromLibrary(it) } }
    }

    @After fun loesen() {
        ui.runOnUiThread { model.clear(); model.chooseDays(7); model.chooseListDays(7) }
        Store(app).apply { folder = null; calendar = null; hidden = emptySet(); byDish = true; released = emptySet(); saveTaken(emptyList()) }
    }

    /** Acht Gerichte: zwei heute, eins in fünf Tagen, fünf später. Das in fünf Tagen steht schon auf der Liste. */
    private fun acht() {
        put(1, 0, "Krautsalat", "1 Weißkohl")
        put(2, 0, "Reissalat", "300 g Basmatireis", "3 Gewürzgurken")
        put(3, 5, pasta, "2 Zwiebeln", "0,5 Bund Petersilie", "150 g Penne")
        put(4, 12, "Kartoffelsuppe", "500 g Kartoffeln")
        put(5, 15, "Käsespätzle", "400 g Spätzle")
        put(6, 22, "Chili", "400 g Hackfleisch")
        put(7, 40, "Linsensuppe", "300 g Linsen")
        put(8, 70, "Nudelauflauf", "1 kg Makkaroni")
        act { model.loadCalendar() }
        act { model.chooseDays(7); model.selectAll(false); model.toggleMeal(model.meals.first { it.dish == pasta }) }
        act { model.importMeals() }
        settle { model.items.isNotEmpty() && model.messages.isEmpty() }
    }

    @Test fun zeitraum() {
        acht()
        ui.onNodeWithText("Kalender").performClick()
        // Bei sieben Tagen steht das übernommene Gericht mit da, bei dreien noch nicht. Zusammen sind es immer acht.
        tap("7 Tage")
        assertEquals(listOf("Krautsalat", "Reissalat", pasta), rows())
        ui.onNodeWithText("3 Gerichte, 1 übernommen").assertIsDisplayed()
        ui.onNodeWithText(pasta).assertIsDisplayed()
        ui.onAllNodesWithText("auf der Liste").assertCountEquals(1)
        ui.onAllNodesWithText("wie Rezept").assertCountEquals(2)
        ui.onNodeWithText("5 Gerichte später anzeigen").assertIsDisplayed()
        ui.shot("kalender-uebernommen")
        tap("3 Tage")
        assertEquals(listOf("Krautsalat", "Reissalat"), rows())
        ui.onNodeWithText("2 Gerichte").assertIsDisplayed()
        ui.onNodeWithText(pasta).assertDoesNotExist()
        ui.onNodeWithText("6 Gerichte später anzeigen").assertIsDisplayed()
        tap("30 Tage")
        assertEquals(6, rows().size)
        ui.onNodeWithText("6 Gerichte, 1 übernommen").assertIsDisplayed()
        scrollTo("2 Gerichte später anzeigen")
        tap("2 Gerichte später anzeigen")
        assertEquals(90 to 8, model.days to rows().size)
        scrollTo("8 Gerichte, 1 übernommen")

        // Übernommen werden nur die offenen. Danach stehen alle noch da.
        tap("Alle auswählen")
        tap("Zutaten übernehmen (7)")
        settle { model.items.size == 11 && model.messages.isEmpty() }
        ui.onNodeWithText("8 Gerichte, 8 übernommen").assertExists()
        ui.onNodeWithText("Alles übernommen").assertIsNotEnabled()
        for ((days, count) in listOf(3 to 2, 7 to 3, 30 to 6, 90 to 8)) { act { model.chooseDays(days) }; assertEquals(count, rows().size) }

        // Auf der Liste genauso: mehr Tage, mehr Zutaten.
        ui.onNodeWithText("Liste").performClick()
        tap("3 Tage")
        assertEquals(setOf("Weißkohl", "Basmatireis", "Gewürzgurken"), model.shown.map { it.name }.toSet())
        ui.onNodeWithText("$pasta · ", substring = true).assertDoesNotExist()
        tap("7 Tage")
        assertEquals(6, model.shown.size)
        ui.onNodeWithText("$pasta · ${dayText(today(5))}").assertExists()
        for ((days, count) in listOf(30 to 9, 90 to 11)) { act { model.chooseListDays(days) }; assertEquals(count, model.shown.size) }
        ui.shot("liste-gerichte")
    }

    /** Kommt mit einem längeren Zeitraum etwas davor, beginnt die Liste damit. */
    @Test fun zeitraumBeginntOben() {
        put(1, 1, "Dressing", "2 EL Öl", "1 Prise Salz")
        put(2, 5, pasta, "2 Zwiebeln", "150 g Penne", "200 g Sahne", "1 Lauch", "3 Möhren", "1 Paprika", "1 Zucchini", "250 g Champignons", "1 Brokkoli", "200 g Spinat", "1 Fenchel", "1 Aubergine")
        act { model.loadCalendar() }
        act { model.importMeals() }
        settle { model.items.size == 14 && model.messages.isEmpty() }
        tap("3 Tage")
        ui.onNodeWithText("Bestimmt zu Hause").assertIsDisplayed()
        tap("7 Tage")
        ui.onNodeWithText("$pasta · ${dayText(today(5))}").assertIsDisplayed()
        ui.shot("liste-zeitraum")
        // Nach „Für später anzeigen“ am Ende bleibt stehen, was gerade zu sehen ist.
        tap("3 Tage")
        tap("12 Einträge für später anzeigen")
        ui.onNodeWithText("Bestimmt zu Hause").assertIsDisplayed()
        tap("Nach Regal")
        ui.onNodeWithText("Obst & Gemüse").assertIsDisplayed()
    }

    /** Vorbereitungen stehen im Kalender, bringen aber nichts auf die Liste, auch wenn ihre Beschreibung nach Zutaten aussieht. */
    @Test fun vorbereitungIstKeinGericht() {
        val old = "Grill-Salate vorbereiten: Tofu auftauen, einkaufen"
        WritableCalendar.put(1, LocalDate.now(), old, "Den gefrorenen Tofu am Morgen aus dem Eisfach nehmen. Später: abtropfen lassen, würfeln, marinieren ...")
        put(2, 1, "Krautsalat", "1 Weißkohl")
        put(3, 1, "Vorbereitung: Krautsalat", "1 Weißkohl", "2 Möhren")
        WritableCalendar.put(4, LocalDate.now().plusDays(2), "Vorbereitung: Bohnen einweichen", "300 g weiße Bohnen über Nacht in 1 l Wasser")
        put(5, 2, "Zahnarzt")
        act { model.loadCalendar() }
        ui.onNodeWithText("Kalender").performClick()
        settle()
        ui.onNodeWithText("1 Gericht").assertIsDisplayed()
        for (title in listOf(old, "Vorbereitung: Krautsalat", "Vorbereitung: Bohnen einweichen")) {
            ui.onNodeWithText(title).assertIsDisplayed()
            box(title).assertDoesNotExist()
            plate(title).assertIsDisplayed()
        }
        // Ein Gericht hat das Kästchen, eine Vorbereitung an derselben Stelle den Teller.
        plate("Krautsalat").assertDoesNotExist()
        fun middle(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().run { (left + right).value / 2 }
        assertEquals(middle(box("Krautsalat")), middle(plate("Vorbereitung: Krautsalat")), 0.5f)
        ui.onAllNodesWithText("Vorbereitung, kein Gericht").assertCountEquals(3)
        ui.onNodeWithText("Zahnarzt").assertDoesNotExist()
        ui.shot("kalender-vorbereitung")
        scrollTo("1 weiteren Termin anzeigen")
        tap("1 weiteren Termin anzeigen")
        scrollTo("Zahnarzt")
        plate("Zahnarzt").assertDoesNotExist()
        act { model.selectAll(true) }
        tap("Zutaten übernehmen (1)")
        settle { model.items.isNotEmpty() && model.messages.isEmpty() }
        assertEquals(listOf("1 Weißkohl"), model.items.map { "${it.amountText} ${it.name}" })
        assertEquals(listOf("Krautsalat"), model.items.flatMap { it.sources })
        row("Krautsalat", "auf der Liste").assertIsDisplayed()
        ui.onNodeWithText("Kochen").performClick()
        ui.onNodeWithText("Krautsalat").assertIsDisplayed()
        ui.onNodeWithText("Vorbereitung", substring = true).assertDoesNotExist()

        // Wird aus einem übernommenen Gericht eine Vorbereitung, hat es im Kalender keinen Einkauf mehr.
        put(2, 1, "Vorbereitung: Kraut schneiden", "1 Weißkohl")
        act { model.loadCalendar() }
        ui.onNodeWithText("Kalender").performClick()
        ui.onAllNodesWithText("Vorbereitung, kein Gericht").assertCountEquals(4)
        for (gone in listOf("auf der Liste", "1 Gericht", "Übernehmen")) ui.onNodeWithText(gone).assertDoesNotExist()
        ui.onNodeWithText("Kein Gericht ausgewählt").assertIsNotEnabled()
    }

    /** Nennt der Termin die Fassung, fragt die App nirgends nach. Sonst erst vor dem Übernehmen, und danach weiß sie Bescheid. */
    @Test fun fassungen() {
        fun variant(name: String, flour: Int) = "## Variante: $name\n\n### Zutaten\n\n- $flour g Mandelmehl\n- 2 Eier\n\n### Zubereitung\n\n1. $name backen.\n\n"
        act { model.chooseFolder(fakeFolder(File(app.cacheDir, "fassungen"), "Keto-Teig.md" to "# Keto-Teig\n\n" + variant("Focaccia", 150) + variant("Pizza", 130))) }
        put(1, 1, "Keto-Teig Pizza")
        put(2, 2, "Keto-Teig")
        put(3, 3, "Keto-Teig für 4 Personen")
        act { model.loadCalendar() }
        settle { model.meals.count { it.hasRecipe } == 3 }
        ui.onNodeWithText("Kalender").performClick()
        ui.onNodeWithText("Keto-Teig (Pizza) · ", substring = true).assertIsDisplayed()
        act { model.selectAll(false); model.toggleMeal(model.meals.first { it.event.id == 1L }); model.importMeals() }
        settle { model.items.isNotEmpty() && model.messages.isEmpty() }
        assertNull(model.choosing)
        fun items() = model.items.map { "${it.amountText} ${it.name}" }.toSet()
        assertEquals(setOf("130 g Mandelmehl", "2 Eier"), items())

        // Hier nennt der Termin keine Fassung.
        act { model.toggleMeal(model.meals.first { it.event.id == 2L }) }
        tap("Zutaten übernehmen (1)")
        settle { model.choosing != null }
        ui.onNodeWithText("Übernehmen").assertIsNotEnabled()
        ui.shot("fassung-kalender")
        assertEquals(setOf("130 g Mandelmehl", "2 Eier"), items())
        ui.onNodeWithText("Focaccia").performClick()
        ui.onNodeWithText("Übernehmen").performClick()
        settle { model.items.any { it.sources.size == 2 } && model.messages.isEmpty() }
        assertEquals(setOf("280 g Mandelmehl", "4 Eier"), items())
        assertEquals(setOf("Keto-Teig (Pizza)", "Keto-Teig (Focaccia)"), model.items.flatMap { it.sources }.toSet())

        // „Schon gekauft“ braucht die Fassung auch.
        ui.onNodeWithText("4 Pers.").performClick()
        tap("Schon gekauft")
        settle { model.choosing != null }
        ui.onNodeWithText("Pizza").performClick()
        ui.onNodeWithText("Übernehmen").performClick()
        settle()
        row("Keto-Teig für 4 Personen", "gekauft").assertIsDisplayed()
        assertEquals(setOf("280 g Mandelmehl", "4 Eier"), items())
        act { model.loadCalendar() }
        assertEquals(listOf(null, null, null), model.meals.map { it.change })
        ui.onNodeWithText("Keto-Teig (Focaccia) · ", substring = true).assertIsDisplayed()
        ui.shot("kalender-fassungen")

        // Kalender, Liste und Kochen öffnen das Rezept in der richtigen Fassung.
        fun opened() = model.opened!!.choice.run { assertFalse(needsVariant); title }
        for ((event, title) in listOf("Keto-Teig Pizza" to "Keto-Teig (Pizza)", "Keto-Teig" to "Keto-Teig (Focaccia)", "Keto-Teig für 4 Personen" to "Keto-Teig (Pizza)")) {
            tap(event)
            settle { model.opened != null }
            assertEquals(event, title, opened())
            ui.onNodeWithText("Welche Fassung?").assertDoesNotExist()
            act { model.opened = null }
        }
        ui.onNodeWithText("Liste").performClick()
        for ((heading, flour) in listOf("Keto-Teig (Pizza) · ${dayText(today(1))}" to "130 g Mandelmehl", "Keto-Teig (Focaccia)" to "150 g Mandelmehl")) {
            // Was beide brauchen, steht beim früheren Gericht. Das spätere hat hier keine eigene Überschrift.
            if ("·" in heading) tap(heading) else act { model.openDish(heading) }
            settle { model.opened != null }
            ui.onNodeWithText(flour).assertIsDisplayed()
            act { model.opened = null }
        }
        ui.onNodeWithText("Kochen").performClick()
        ui.onNodeWithText("Keto-Teig (Focaccia)").performClick()
        settle { model.cooking != null }
        ui.onNodeWithText("150 g Mandelmehl").assertIsDisplayed()
        ui.onNodeWithText("Los geht’s").performClick()
        ui.onNodeWithText("Focaccia backen.").assertIsDisplayed()
        act { model.cooking = null }
    }

    @Test fun geaendert() {
        acht()
        ui.onNodeWithText("2 Gerichte aus dem Kalender noch übernehmen").assertIsDisplayed()
        act { model.selectAll(true); model.importMeals() }
        settle { model.missing == 0 && model.messages.isEmpty() }
        tap("2 Zwiebeln")
        ui.onNodeWithText("Erledigt (1)").assertExists()

        // Im Kalender braucht das Gericht jetzt mehr Zwiebeln und Speck, aber keine Petersilie.
        put(3, 5, pasta, "3 Zwiebeln", "100 g Speck", "150 g Penne")
        act { model.loadCalendar() }
        tap("1 Gericht im Kalender geändert")
        ui.onNodeWithText("3 Gerichte, 2 übernommen").assertIsDisplayed()
        ui.onNodeWithText("Geändert: 3 statt 2 Zwiebeln, neu 100 g Speck, ohne Petersilie").assertIsDisplayed()
        // Auswählen lässt sich nur, was sich geändert hat.
        box(pasta).assertIsOn()
        box("Reissalat").assertDoesNotExist()
        ui.shot("kalender-geaendert")
        tap("Zutaten übernehmen (1)")
        settle { model.items.any { it.name == "Speck" } && model.messages.isEmpty() }
        ui.onNodeWithText("Alles übernommen").assertIsNotEnabled()
        // Zwei Zwiebeln sind gekauft, eine fehlt noch.
        val now = model.items.filter { i -> i.shares.any { it.dish == pasta } }.map { listOf(it.amountText, it.name, it.checked) }.toSet()
        assertEquals(setOf(listOf("2", "Zwiebeln", true), listOf("1", "Zwiebel", false), listOf("150 g", "Penne", false), listOf("100 g", "Speck", false)), now)
        act { model.loadCalendar() }
        assertEquals(0, model.missing)
    }

    /** Alles Erledigte geht auf einmal weg, und der Kalender weiß trotzdem, was gekauft ist. */
    @Test fun erledigteLeeren() {
        acht()
        tap("2 Zwiebeln")
        tap("150 g Penne")
        ui.onNodeWithText("Erledigt (2)").assertIsDisplayed()
        ui.shot("liste-erledigt")
        tap("Leeren")
        ui.onNodeWithText("Erledigt", substring = true).assertDoesNotExist()
        assertEquals(listOf("Petersilie"), Store(app).loadItems().map { it.name })
        ui.onNodeWithText("Kalender").performClick()
        row(pasta, "teilweise gekauft").assertIsDisplayed()
        ui.shot("kalender-teilweise")
        ui.onNodeWithText("Liste").performClick()
        tap("0,5 Bund Petersilie")
        tap("Leeren")
        assertEquals(emptyList<String>(), Store(app).loadItems().map { it.name })
        ui.onNodeWithText("Kalender").performClick()
        row(pasta, "gekauft").assertIsDisplayed()
        // Auch nach dem Abgleich bleibt es dabei, und noch einmal übernehmen geht nicht.
        act { model.loadCalendar() }
        row(pasta, "gekauft").assertIsDisplayed()
        box(pasta).assertDoesNotExist()
        tap("Alle auswählen")
        ui.onNodeWithText("Zutaten übernehmen (2)").assertIsDisplayed()
    }

    /** Gekauft, weggeräumt und im Kalender noch einmal angetippt: Die Zutaten sind wieder offen, für denselben Tag und dieselben Personen. */
    @Test fun nochEinmalAufDieListe() {
        act { model.chooseFolder(fakeFolder(File(app.cacheDir, "nochmal"), "$pasta.md" to "# $pasta\n\nFür 2 Personen\n\n## Zutaten\n\n- 2 Zwiebeln\n- 150 g Penne\n\n## Zubereitung\n\n1. Kochen.\n")) }
        put(1, 0, "Krautsalat", "1 Weißkohl")
        put(2, 5, "$pasta für 4 Personen")
        put(3, 5, "Vorbereitung: Zwiebeln schälen")
        act { model.loadCalendar() }
        settle { model.meals.count { it.hasRecipe } == 2 }
        act { model.selectAll(true); model.importMeals() }
        settle { model.items.size == 3 && model.messages.isEmpty() }
        listOf("4 Zwiebeln", "300 g Penne").forEach(::tap)
        tap("Leeren")
        ui.onNodeWithText("Kalender").performClick()
        val title = "$pasta für 4 Personen"
        row(title, "gekauft").assertIsDisplayed()
        tap(title)
        settle { model.opened != null }
        ui.onNodeWithText("4 Pers.").assertIsDisplayed()
        ui.onNodeWithText("300 g Penne").assertIsDisplayed()
        ui.onNodeWithText("Auf die Einkaufsliste").performClick()
        ui.onNodeWithText("2 Zutaten aus „$pasta“ für ${dayText(today(5))} hinzugefügt.").assertIsDisplayed()
        row(title, "auf der Liste").assertIsDisplayed()
        ui.shot("kalender-noch-einmal")
        ui.onNodeWithText("Liste").performClick()
        tap("3 Tage")
        ui.onNodeWithText("Krautsalat · heute").assertIsDisplayed()
        ui.onNodeWithText("$pasta · ", substring = true).assertDoesNotExist()
        ui.onNodeWithText("4 Zwiebeln").assertDoesNotExist()
        tap("7 Tage")
        ui.onNodeWithText("$pasta · ${dayText(today(5))}").assertIsDisplayed()
        ui.onNodeWithText("4 Zwiebeln").assertIsDisplayed()
    }

    /** Rechts steht, wie weit der Einkauf ist, statt „wie Rezept“. */
    @Test fun kaufstand() {
        put(1, 0, "Rote-Bete-Salat", "500 g Rote Bete", "1 Apfel")
        put(2, 0, "Nudelsalat mit Curry", "300 g Gabelspaghetti", "1 Dose Mais")
        put(3, 0, "Obstsalat", "2 Bananen")
        put(4, 1, "Quiche", "1 Lauch")
        act { model.loadCalendar() }
        act { model.toggleMeal(model.meals.first { it.event.title == "Quiche" }); model.toggleMeal(model.meals.first { it.event.title == "Obstsalat" }); model.importMeals() }
        settle { model.items.size == 4 && model.messages.isEmpty() }
        listOf("500 g Rote Bete", "1 Apfel", "1 Dose Mais").forEach(::tap)
        tap("Leeren")
        ui.onNodeWithText("Kalender").performClick()
        ui.onNodeWithText("4 Gerichte, 2 übernommen").assertIsDisplayed()
        row("Rote-Bete-Salat", "gekauft").assertIsDisplayed()
        row("Nudelsalat mit Curry", "teilweise gekauft").assertIsDisplayed()
        listOf("Obstsalat", "Quiche").forEach { row(it, "wie Rezept").assertIsDisplayed(); box(it).assertIsOff() }
        listOf("Rote-Bete-Salat", "Nudelsalat mit Curry").forEach { box(it).assertDoesNotExist() }
        ui.shot("kalender-kaufstand")

        // Schon alles da, ohne dass es je auf der Liste stand
        row("Obstsalat", "wie Rezept").performClick()
        ui.shot("kalender-schon-gekauft")
        tap("Schon gekauft")
        row("Obstsalat", "gekauft").assertIsDisplayed()
        box("Obstsalat").assertDoesNotExist()
        // Ein Versehen
        row("Obstsalat", "gekauft").performClick()
        tap("Doch nicht gekauft")
        box("Obstsalat").assertIsOff()
        row("Nudelsalat mit Curry", "teilweise gekauft").performClick()
        tap("Von der Liste nehmen")
        box("Nudelsalat mit Curry").assertIsOff()
        assertEquals(emptyList<String>(), model.items.map { it.name })

        // Antippen öffnet das Rezept, bei offenen Gerichten die Zuordnung.
        tap("Rote-Bete-Salat")
        settle { model.opened != null }
        assertEquals(listOf("Rote Bete", "Apfel"), model.opened!!.recipe.ingredients.map { it.name })
    }

    /** Drei Tage bleibt Vergangenes stehen, falls erst später gekocht wird. */
    @Test fun historie() {
        put(1, -4, "Linsensuppe", "300 g Linsen")
        put(2, -3, "Chili", "400 g Hackfleisch")
        put(3, -1, "Reissalat", "300 g Basmatireis")
        put(4, 1, "Quiche", "1 Lauch")
        act { model.loadCalendar() }
        act { model.toggleMeal(model.meals.first { it.event.title == "Chili" }); model.importMeals() }
        settle { model.items.size == 2 && model.messages.isEmpty() }
        tap("400 g Hackfleisch")
        tap("Leeren")
        ui.onNodeWithText("Kalender").performClick()
        ui.onNodeWithText("Linsensuppe").assertDoesNotExist()
        ui.onNodeWithText("Vergangen · ", substring = true).assertIsDisplayed()
        row("Chili", "gekauft").assertIsDisplayed()
        // Hier fehlt noch etwas. Wer es nicht mehr braucht, lässt es stehen, bis es verschwindet.
        ui.onNodeWithText("Überfällig · ", substring = true).assertIsDisplayed()
        box("Reissalat").assertIsOff()
        row("Quiche", "auf der Liste").assertIsDisplayed()
        ui.shot("kalender-historie")
        tap("Chili")
        settle { model.opened != null }
        assertEquals(listOf("Hackfleisch"), model.opened!!.recipe.ingredients.map { it.name })
        act { model.opened = null }
        ui.onNodeWithText("Kochen").performClick()
        ui.onNodeWithText("Chili").assertIsDisplayed()
        ui.shot("kochen-historie")
    }

    /** Ein Tipp auf „Gericht · Tag“ öffnet das Rezept. */
    @Test fun rezeptVonDerListe() {
        val folder = fakeFolder(File(app.cacheDir, "liste"), "$pasta.md" to "# $pasta\n\n## Zutaten\n\n- 2 Zwiebeln\n\n## Zubereitung\n\n1. Zwiebeln langsam schmoren.\n",
            "Curry.md" to "# Curry\n\n## Zutaten\n\n- 1 Zwiebel\n\n## Zubereitung\n\n1. Kochen.\n")
        act { model.chooseFolder(folder) }
        put(3, 5, pasta, "2 Zwiebeln", "150 g Penne", "200 g Sahne")
        put(4, 6, "Reissalat mit Curry", "300 g Basmatireis", "200 g Sahne")
        put(5, 6, "Drogerie")
        WritableCalendar.rows[5]!!.put("description", "Einkaufsliste:\nKlopapier")
        act { model.loadCalendar() }
        act { model.importMeals() }
        settle { model.items.size == 5 && model.messages.isEmpty() }
        act { model.addText("Batterien") }
        val heading = "$pasta · ${dayText(today(5))}"
        ui.onNodeWithText(heading).assertHasClickAction()
        ui.shot("liste-rezept")
        tap(heading)
        settle { model.opened != null }
        assertEquals(Source.LOCAL to pasta, model.opened!!.run { ref!!.source to recipe.title })
        scrollTo("Zwiebeln langsam schmoren.")
        ui.shot("rezept-von-der-liste")
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText(heading).assertIsDisplayed()

        // Für dieses Gericht ist nichts gespeichert, und „Curry“ ist etwas anderes: Es zählt, was im Termin steht.
        tap("Reissalat mit Curry · ${dayText(today(6))}")
        settle { model.opened != null }
        assertNull(model.opened!!.ref)
        ui.onNodeWithText("300 g Basmatireis").assertIsDisplayed()
        ui.onNodeWithContentDescription("Reissalat mit Curry zu den Favoriten").assertDoesNotExist()
        ui.onNodeWithText("Rezept bearbeiten").assertDoesNotExist()
        ui.onNodeWithContentDescription("Menü").performClick()
        ui.onNodeWithText("Löschen").assertDoesNotExist()
        ui.onNodeWithText("Als MD-Datei speichern").performClick()
        settle { model.reviews.isNotEmpty() }
        act { model.dropReview() }
        act { model.opened = null }

        // Ist der Termin gelöscht, hilft, was die App sich beim Übernehmen gemerkt hat.
        WritableCalendar.rows.remove(4)
        act { model.loadCalendar() }
        tap("Reissalat mit Curry · ${dayText(today(6))}")
        settle { model.opened != null }
        assertEquals(listOf("Basmatireis", "Sahne"), model.opened!!.recipe.ingredients.map { it.name })
        act { model.opened = null }

        // Was nicht zu einem Gericht gehört, öffnet nichts.
        scrollTo(ShoppingList.OWN)
        ui.onNodeWithText(ShoppingList.OWN).assertHasNoClickAction()
        tap("Nach Regal")
        ui.onNodeWithText("Nudeln, Reis & Getreide").assertHasNoClickAction()
        ui.onNodeWithText(heading).assertDoesNotExist()
        assertNull(model.opened)
    }

    /** Was über Textfeld und + kommt, steht über den Gerichten und ist gleich zu sehen. */
    @Test fun selbstEingetragen() {
        put(1, 1, "Quiche", "1 Lauch", "200 g Sahne", "3 Eier")
        put(2, 2, "Curry", "300 g Basmatireis", "2 Zwiebeln", "1 Aubergine")
        put(3, 3, "Auflauf", "500 g Kartoffeln", "150 g Gouda", "1 Brokkoli")
        act { model.loadCalendar() }
        act { model.importMeals() }
        settle { model.items.size == 9 && model.messages.isEmpty() }
        fun enter(text: String) { ui.onNode(hasSetTextAction()).performTextInput(text); ui.onNodeWithContentDescription("Hinzufügen").performClick(); settle() }
        fun top(text: String) = ui.onNodeWithText(text).getUnclippedBoundsInRoot().top
        val first = "Quiche · ${dayText(today(1))}"
        ui.onNodeWithText(first).assertIsDisplayed()
        enter("Batterien")
        ui.onNodeWithText(ShoppingList.OWN).assertIsDisplayed()
        assertTrue(top(ShoppingList.OWN) < top("Batterien") && top("Batterien") < top(first))

        // Auch von weiter unten, und wenn ein Gericht dasselbe braucht.
        scrollTo("500 g Kartoffeln")
        ui.onNodeWithText(ShoppingList.OWN).assertIsNotDisplayed()
        enter("100 g Sahne")
        assertTrue(top(ShoppingList.OWN) < top("300 g Sahne") && top("300 g Sahne") < top(first))
        ui.onNodeWithText("auch für Quiche").assertIsDisplayed()
        ui.shot("liste-selbst-eingetragen")
        assertEquals("Selbst eingetragen\n- 300 g Sahne\n- Batterien\n\nQuiche (${dayText(today(1))})", model.listText().substringBefore("\n- 1 Lauch"))

        // Nach Regal gibt es den Abschnitt nicht.
        tap("Nach Regal")
        ui.onNodeWithText(ShoppingList.OWN).assertDoesNotExist()
    }

    @Test fun ohneRezept() {
        // Aus dem Rezept auf die Liste gesetzt und das Rezept danach gelöscht
        act { model.addIngredients(listOf(Ingredient("Lauch", 1.0)), "Quiche") }
        settle { model.messages.isEmpty() }
        tap("Quiche")
        settle { model.messages.isNotEmpty() }
        assertEquals("Zu „Quiche“ ist kein Rezept gespeichert.", model.messages.last())
        assertNull(model.opened)
    }
}
