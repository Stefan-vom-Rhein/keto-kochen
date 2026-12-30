package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.SavedStateHandle
import de.stretch.einkaufsliste.core.Ingredient
import de.stretch.einkaufsliste.core.Recipe
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.ShoppingList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportTest {
    @Test fun genauEinKalender() {
        val app: Application = RuntimeEnvironment.getApplication()
        Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        // "Einkaufsliste" wird ohne Zutun gewählt.
        val model = AppModel(app, SavedStateHandle())
        waitUntil { model.busy == 0 }
        assertEquals(9L, model.calendar)
        assertEquals(listOf("Chili"), model.meals.map { it.event.title })
        assertEquals(listOf(true, false), model.calendars.map { it.synced })

        model.chooseCalendar(7L)
        waitUntil { model.busy == 0 }
        assertEquals(5, model.meals.size)
        model.selectAll(false)
        // Die Auswahl bleibt beim Neuladen erhalten.
        model.loadCalendar()
        waitUntil { model.busy == 0 }
        assertEquals(0, model.meals.count { it.selected })
        model.selectAll(true)
        assertEquals(listOf("Curry"), model.meals.filter { it.selected }.map { it.event.title })
    }

    @Test fun dateienAusDrive() {
        val app: Application = RuntimeEnvironment.getApplication()
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(app)
        FakeFolder.root = File(app.cacheDir, "ziel").apply { mkdirs() }
        FakeDrive.root = File(app.cacheDir, "drive").apply { mkdirs() }
        File(FakeDrive.root, "Curry.md").writeText("Zutaten:\n- 1 Zwiebel")
        writePdf(File(FakeDrive.root, "doc.pdf"), "Zutaten", "200 g Schinken")
        Robolectric.setupContentProvider(FakeFolder::class.java, "test.ordner")
        Robolectric.setupContentProvider(FakeDrive::class.java, "test.drive")
        Store(app).folder = DocumentsContract.buildTreeDocumentUri("test.ordner", "wurzel")
        val model = AppModel(app, SavedStateHandle())
        waitUntil { model.busy == 0 }

        val files = listOf("doc", "datei").map { Uri.parse("content://test.drive/$it") }
        model.importFiles(files)
        waitUntil { model.busy == 0 && model.recipes(Source.LOCAL).size == 2 }
        assertEquals(listOf("Curry", "Schinkenbrot"), model.recipes(Source.LOCAL).map { it.title })
        assertEquals(setOf("Curry.md", "Schinkenbrot.pdf"), FakeFolder.root.list()!!.toSet())
        assertEquals(listOf("2 Rezepte übernommen."), model.messages.toList())

        model.importFiles(files)
        waitUntil { model.messages.size == 2 }
        assertEquals("Alles schon vorhanden.", model.messages.last())
    }

    @Test fun kalenderUndOrdnerErgebenListe() {
        val app: Application = RuntimeEnvironment.getApplication()
        FakeFolder.root = File(app.cacheDir, "rezepte").apply { mkdirs() }
        File(FakeFolder.root, "Lasagne.md").writeText("Für 4 Personen\n\n## Zutaten\n- 500 g Hackfleisch\n- 2 Zwiebeln\n\n## Zubereitung\n1. Backen")
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(app)
        writePdf(File(FakeFolder.root, "Gulasch.pdf"), "Zutaten", "1 kg Rindfleisch", "Zubereitung", "Schmoren")
        Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        Robolectric.setupContentProvider(FakeFolder::class.java, "test.ordner")
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        Store(app).calendar = 7L
        Store(app).folder = DocumentsContract.buildTreeDocumentUri("test.ordner", "wurzel")

        val model = AppModel(app, SavedStateHandle())
        waitUntil { model.busy == 0 && model.meals.size == 5 && model.recipes(Source.LOCAL).size == 2 }
        assertEquals(emptyList<String>(), model.messages.toList())
        assertEquals(listOf(true, true, false, true, false), model.meals.map { it.selected })
        assertEquals(listOf("Spätzle Spinat"), model.laterMeals.map { it.event.title })

        model.importMeals()
        waitUntil { model.busy == 0 && model.items.isNotEmpty() }
        val expected = mapOf("Hackfleisch" to "250 g", "Zwiebeln" to "2", "Kokosmilch" to "400 ml", "Rindfleisch" to "1 kg")
        assertEquals(expected, model.items.associate { it.name to it.amountText })

        assertEquals("Curry", model.meals.last().duplicateOf)

        // Der Termin nennt nur Zutaten, die Schritte kommen aus dem gespeicherten Rezept.
        model.cookPlanned(Recipe("Lasagne", 4, listOf(Ingredient("Feta")), "Zutaten:\n- Feta"), PlannedMeal(CalendarEvent(1, 0, true, "Lasagne", ""), "Lasagne", emptyList(), emptyList(), null))
        waitUntil { model.cooking != null }
        assertEquals(listOf("Backen"), RecipeParser.steps(model.cooking!!.recipe.text))
        assertEquals(listOf("Feta"), model.cooking!!.recipe.ingredients.map { it.name })

        // Erneutes Laden wählt schon übernommene Termine nicht noch einmal aus.
        model.loadCalendar()
        waitUntil { model.busy == 0 }
        assertTrue(model.meals.none { it.selected })
        assertTrue(model.meals.last().imported)

        model.clear()
        assertEquals(listOf(true, true, false, true, false), model.meals.map { it.selected })
    }

    private fun calendarModel(): AppModel {
        val app: Application = RuntimeEnvironment.getApplication()
        Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        Store(app).calendar = 7L
        return AppModel(app, SavedStateHandle()).also { m -> waitUntil { m.busy == 0 && m.meals.isNotEmpty() } }
    }

    @Test fun verschobenerTermin() {
        val model = calendarModel()
        fun reload(block: () -> Unit) { block(); model.loadCalendar(); waitUntil { model.busy == 0 } }
        fun meal(title: String) = model.meals.first { it.event.title == title }
        model.importMeals()
        waitUntil { model.items.isNotEmpty() }
        val before = meal("Curry").event
        assertEquals(listOf(before.key), model.items.flatMap { it.shares }.map { it.event }.distinct())
        assertEquals(before.begin, model.due["Curry"])

        // In fünf Tagen statt morgen: Der Termin gilt weiter als übernommen, die Zutaten rücken mit.
        val day = 86_400_000L
        reload { FakeCalendar.moved = mapOf(2L to before.begin + 5 * day) }
        assertTrue(meal("Curry").imported)
        assertEquals(before.begin + 5 * day, model.due["Curry"])
        model.chooseListDays(3)
        assertEquals(emptyList<String>(), model.shown.map { it.name })
        assertEquals(2, model.later)
        assertEquals("", model.listText())

        // Bei einem Termin, der sich jede Woche wiederholt, ist der nächste ein neuer.
        model.chooseDays(30)
        reload { FakeCalendar.series = setOf(2L); FakeCalendar.moved = mapOf(2L to before.begin + 12 * day) }
        assertEquals(before.begin + 5 * day, ShoppingList.due(model.items)["Curry"])
        assertFalse(meal("Curry").imported)
    }

    @Test fun vorbereitungIstKeinGericht() {
        FakeCalendar.preparation = true
        val model = calendarModel()
        val task = model.meals.single { it.preparation }
        assertTrue(task.event.title.startsWith("Grill-Salate"))
        assertFalse(task.hasRecipe || task.selected || task.isOpen)
        assertFalse(task in model.toCook)
        assertEquals(1, model.missing)
        model.selectAll(true)
        model.importMeals()
        waitUntil { model.busy == 0 && model.items.isNotEmpty() }
        assertEquals(setOf("Zwiebel", "Kokosmilch"), model.items.map { it.name }.toSet())
        assertEquals(setOf("Curry"), model.due.keys)
    }

    @Test fun ueberfaelligerTermin() {
        FakeCalendar.overdue = true
        val model = calendarModel()
        val soup = model.meals.first()
        // Von gestern und noch nicht übernommen: steht zur Auswahl, ist aber nicht vorausgewählt.
        assertEquals("Kürbissuppe", soup.event.title)
        assertTrue(model.isOverdue(soup))
        assertEquals(listOf("Curry"), model.meals.filter { it.selected }.map { it.event.title })
        model.chooseListDays(3)
        assertEquals(2, model.missing)
        assertTrue(soup in model.toCook)
        model.toggleMeal(soup)
        model.importMeals()
        waitUntil { model.items.isNotEmpty() }
        assertEquals(0, model.missing)
        // Eingekauft wird erst heute, also wird auch noch gekocht.
        assertEquals("Kürbissuppe", model.meals.single { model.isOverdue(it) }.event.title)
        assertEquals("Kürbissuppe", model.toCook.first().event.title)
        assertEquals("600 ml", model.shown.first { it.name == "Kokosmilch" }.amountText)
        assertTrue(model.listText(), model.listText().startsWith("Kürbissuppe (überfällig seit "))
        // Mit dem neuen Tag wird das Curry überfällig und bleibt auf der Liste.
        model.chooseDays(3)
        assertTrue("Curry" in model.listText())
    }

    @After fun zuruecksetzen() = FakeCalendar.reset()
}
