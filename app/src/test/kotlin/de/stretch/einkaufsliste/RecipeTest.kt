package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import de.stretch.einkaufsliste.core.Backup
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.RecipeDraft
import de.stretch.einkaufsliste.core.RecipeParser
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Fassungen, Alternativen, Fälligkeit, Favoriten, Erfassen und Backup in der Oberfläche. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class RecipeTest {
    // Vor der App, denn die merkt sich beim Start, welcher Tag heute ist.
    @get:Rule(order = 0) val clock = Clock()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    private lateinit var model: AppModel
    // Die ViewModel-Fabrik ist statisch und behält die Application des ersten Tests.
    private val app get() = model.getApplication<Application>()

    @Before fun leeren() {
        model = ViewModelProvider(ui.activity)[AppModel::class.java]
        settle()
        ui.runOnUiThread {
            model.clear()
            // Mit leerer Bibliothek beginnen, auch wenn die App Rezepte mitbringt.
            model.recipes(Source.LIBRARY).forEach { if (it.source == Source.BUILTIN) model.setHidden(it, true) else model.deleteFromLibrary(it) }
            assertEquals(emptyList<RecipeRef>(), model.recipes(Source.LIBRARY))
        }
        settle()
    }

    @After fun loesen() {
        FakeCalendar.reset()
        Store(app).apply { folder = null; favorites = emptySet(); choices = emptyMap(); calendar = null; byDish = true; days = 7; listDays = 7 }
    }

    private fun settle(condition: () -> Boolean = { true }) = ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 && condition() }
    /** Meldungen am unteren Rand verdecken sonst Knöpfe. */
    private fun quiet() = settle { model.messages.isEmpty() }
    private fun library(vararg recipes: String) {
        ui.runOnUiThread { recipes.forEach { r -> model.saveReview(RecipeDraft.of(RecipeParser.parse("Rezept", r)), setOf(Source.LIBRARY)) } }
        settle { model.recipes(Source.LIBRARY).size >= recipes.size }
        quiet()
    }
    private fun openLibrary() {
        ui.onNodeWithText("Rezepte").performClick()
        ui.onNodeWithText("Bibliothek").performClick()
    }
    private fun names() = Store(app).loadItems().map { it.name }

    private val dough = "# Keto-Teig\n\n## Variante: Pizza\n\n### Zutaten für 2 Portionen\n\n- 200 g Mandelmehl\n- 60 g Parmesan oder Bergkäse\n- Salz\n\n### Zubereitung\n\n1. Teig kneten.\n2. 12 Minuten backen.\n\n" +
        "## Variante: Focaccia\n\n### Zutaten für 4 Portionen\n\n- 300 g Mandelmehl\n- 100 g Walnüsse\n\n### Zubereitung\n\n1. Teig kneten.\n2. Belegen.\n3. 20 Minuten backen."

    private fun back() { ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }; settle() }
    private fun gone(vararg texts: String) = texts.forEach { ui.onNodeWithText(it).assertDoesNotExist() }

    /** Zwei Fassungen sind zwei Rezepte: Erst wird gewählt, dann gibt es Zutaten, Einkaufsliste und Schritte. */
    @Test fun fassungUndOder() {
        library(dough)
        openLibrary()
        ui.onNodeWithContentDescription("Keto-Teig auf die Einkaufsliste").performClick()
        settle { model.choosing != null }
        ui.onNodeWithText("Welche Fassung?").assertIsDisplayed()
        ui.onNodeWithText("Übernehmen").assertIsNotEnabled()
        gone("Bergkäse")
        ui.shot("fassung-einkaufsliste")
        ui.onNodeWithText("Pizza").performClick()
        ui.onNodeWithText("Pizza").assertIsSelected()
        gone("Welche Fassung?")
        ui.onNodeWithText("Bergkäse").performClick()
        assertEquals(emptyList<String>(), names())
        ui.onNodeWithText("Übernehmen").performClick()
        settle { model.items.isNotEmpty() }
        assertEquals(setOf("200 g Mandelmehl", "60 g Bergkäse", "Salz"), model.items.map { "${it.amountText} ${it.name}".trim() }.toSet())
        assertEquals(listOf("Keto-Teig (Pizza)"), model.items.flatMap { it.sources }.distinct())
        quiet()

        // Im Rezept genauso: Ohne Wahl gibt es weder Zutaten noch die Knöpfe dazu.
        ui.onNodeWithText("Keto-Teig").performClick()
        settle { model.opened != null }
        ui.onNodeWithText("Welche Fassung?").assertIsDisplayed()
        ui.onNodeWithText("Rezept bearbeiten").assertIsDisplayed()
        gone("200 g Mandelmehl", "300 g Mandelmehl", "Auf die Einkaufsliste", "Kochen")
        ui.shot("fassung-rezept")
        // Der Bergkäse vom letzten Mal ist gemerkt.
        ui.onNodeWithText("Pizza").performClick()
        ui.onNodeWithText("60 g Bergkäse").assertExists()
        ui.onNodeWithText("Focaccia").performClick()
        ui.onNodeWithText("100 g Walnüsse").assertExists()
        ui.onNodeWithText("4 Pers.").assertExists()
        gone("60 g Bergkäse", "200 g Mandelmehl")
        ui.shot("fassung-gewaehlt")
        // Die Wahl gilt auch nach dem Drehen und beim Kochen, danach zurück im Rezept immer noch.
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Focaccia").assertIsSelected()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Kochen"))
        ui.onNodeWithText("Kochen").performClick()
        ui.onNodeWithText("Keto-Teig (Focaccia)").assertIsDisplayed()
        ui.onNodeWithText("Focaccia").assertIsSelected()
        ui.onNodeWithText("Los geht’s").performClick()
        ui.onNodeWithText("Schritt 1 von 3").assertIsDisplayed()
        back()
        ui.onNodeWithText("Focaccia").assertIsSelected()
        ui.onNodeWithText("100 g Walnüsse").assertExists()
        back()

        // Beim nächsten Mal fragt die App wieder.
        ui.onNodeWithContentDescription("Keto-Teig auf die Einkaufsliste").performClick()
        settle { model.choosing != null }
        ui.onNodeWithText("Welche Fassung?").assertIsDisplayed()
        ui.onNodeWithText("Übernehmen").assertIsNotEnabled()
        ui.onNodeWithText("Abbrechen").performClick()
        assertEquals(3, names().size)
    }

    @Test fun fassungBeimKochen() {
        library(dough)
        ui.onNodeWithText("Kochen").performClick()
        ui.onNodeWithText("Keto-Teig").performClick()
        settle { model.cooking != null }
        ui.onNodeWithText("Keto-Teig").assertIsDisplayed()
        ui.onNodeWithText("Welche Fassung?").assertIsDisplayed()
        ui.onNodeWithText("Los geht’s").assertIsNotEnabled()
        gone("200 g Mandelmehl", "300 g Mandelmehl")
        ui.shot("fassung-kochen")
        ui.onNodeWithText("Pizza").performClick()
        ui.onNodeWithText("Keto-Teig (Pizza)").assertIsDisplayed()
        ui.onNodeWithText("200 g Mandelmehl").assertIsDisplayed()
        gone("100 g Walnüsse")
        ui.onNodeWithText("Los geht’s").performClick()
        ui.onNodeWithText("Schritt 1 von 2").assertIsDisplayed()
        ui.onNodeWithText("Weiter").performClick()
        ui.onNodeWithText("12 Minuten backen.").assertIsDisplayed()
        ui.onNodeWithText("Fertig").performClick()
        ui.onNodeWithText("Keto-Teig").assertIsDisplayed()
    }

    @Test fun faelligkeit() {
        Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        library("# Gulasch\n\n## Zutaten\n\n- 1 kg Rindfleisch\n- 2 Zwiebeln\n\n## Zubereitung\n\n1. Schmoren.", "# Brot\n\n## Zutaten\n\n- 200 g Sonnenblumenkerne\n- 1 Zwiebel\n\n## Zubereitung\n\n1. Backen.")
        ui.runOnUiThread { model.chooseCalendar(7L) }
        settle { model.meals.count { it.selected } == 2 }
        ui.runOnUiThread { model.addToList(model.recipes(Source.LIBRARY).first { it.title == "Brot" }) }
        settle { model.items.isNotEmpty() }
        ui.runOnUiThread { model.importMeals() }
        settle { model.items.size > 3 }
        // Das zuerst Hinzugefügte hat keinen Kochtag und steht deshalb unten.
        ui.onNodeWithText("Curry · morgen").assertIsDisplayed()
        ui.onNodeWithText("Gulasch · morgen").assertExists()
        assertEquals(listOf("Curry", "Gulasch", "Brot"), de.stretch.einkaufsliste.core.ShoppingList.groups(model.shown, true, model.due).map { it.first })
        // Die Zwiebeln braucht zuerst das Curry.
        ui.onNodeWithText("auch für Brot, Gulasch").assertExists()
        assertTrue(model.listText(), model.listText().startsWith("Curry (morgen)\n- 4 Zwiebeln"))
        // Der Kochtag bleibt, wenn der Termin verschwindet, und geht mit dem Gericht.
        assertEquals(setOf("Curry", "Gulasch"), de.stretch.einkaufsliste.core.ShoppingList.due(Store(app).loadItems()).keys)
        ui.runOnUiThread { model.clear() }
        assertEquals(emptyList<String>(), names())
    }

    /** Zwischen 0 und 2 Uhr hat nach UTC der neue Tag noch nicht begonnen. */
    @Test fun faelligkeitNachMitternacht() {
        assertEquals(0, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
        faelligkeit()
    }

    @Test fun zeitraumDerListe() {
        Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        library("# Gulasch\n\n## Zutaten\n\n- 1 kg Rindfleisch\n- 2 Zwiebeln\n\n## Zubereitung\n\n1. Schmoren.")
        val day = 86_400_000L
        FakeCalendar.overdue = true
        FakeCalendar.moved = mapOf(4L to today() + 5 * day)
        ui.runOnUiThread { model.chooseDays(30); model.chooseListDays(3); model.chooseCalendar(7L) }
        settle { model.meals.count { it.selected } == 2 }
        // Die Liste sagt, dass im Kalender noch etwas wartet: das Curry von morgen und die Suppe von gestern.
        ui.onNodeWithText("2 Gerichte aus dem Kalender noch übernehmen").performClick()
        assertEquals(3, model.days)
        ui.onNodeWithText("Überfällig", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Alle auswählen").performClick()
        ui.onNodeWithText("30 Tage").performClick()
        ui.onNodeWithText("Zutaten übernehmen (3)").performClick()
        settle { model.items.isNotEmpty() }
        quiet()

        ui.onNodeWithText("Liste").performClick()
        ui.onNodeWithText("3 Tage").assertIsSelected()
        ui.onNodeWithText("Kürbissuppe · überfällig seit", substring = true).assertIsDisplayed()
        ui.onNodeWithText("600 ml Kokosmilch").assertIsDisplayed()
        ui.onNodeWithText("1 Zwiebel").performClick()
        ui.onNodeWithText("1 kg Rindfleisch").assertDoesNotExist()
        ui.shot("zeitraum-3")
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("2 Einträge für später anzeigen"))
        ui.onNodeWithText("2 Einträge für später anzeigen").performClick()
        ui.onNodeWithText("90 Tage").assertIsSelected()
        ui.onNodeWithText("1 kg Rindfleisch").assertExists()
        // Die Zwiebel fürs Curry ist abgehakt, die zwei fürs Gulasch sind noch offen.
        ui.onNodeWithText("2 Zwiebeln").assertExists()
        ui.onNodeWithText("1 Zwiebel").assertExists()
        ui.shot("zeitraum-90")
        assertEquals(90, Store(app).listDays)

        ui.onNodeWithText("7 Tage").performClick()
        ui.runOnUiThread { model.items.filter { !it.checked }.forEach { model.toggle(it) } }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Nichts mehr offen."))
    }

    @Test fun ketoVorVegan() {
        library("# Zebrakuchen\n\n## Zutaten\n\n- 500 g Mehl", "# Veganer Salat\n\n## Zutaten\n\n- 1 Gurke", "# Äpfel im Schlafrock\n\n## Zutaten\n\n- 4 Äpfel", "# Keto-Brot\n\n## Zutaten\n\n- 200 g Leinsamen", "# Birnenkuchen\n\n## Zutaten\n\n- 3 Birnen")
        assertEquals(listOf("Keto-Brot", "Veganer Salat", "Äpfel im Schlafrock", "Birnenkuchen", "Zebrakuchen"), model.recipes(Source.LIBRARY).map { it.title })
        openLibrary()
        val tops = listOf("Keto", "Keto-Brot", "Vegan", "Veganer Salat", "Weitere Rezepte", "Äpfel im Schlafrock").map { ui.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
    }

    @Test fun favoritMitSaubererDatei() {
        val folder = fakeFolder(File(app.cacheDir, "favoriten"), "Curry.txt" to "CURRY\nzutaten: \n* 1 Zwiebel\n*400ml Kokosmilch\nZubereitung:\nZwiebel anbraten.\nKokosmilch dazugeben und 10 min kochen.")
        ui.runOnUiThread { model.chooseFolder(folder) }
        settle { model.recipes(Source.LOCAL).size == 1 }
        val ref = model.recipes(Source.LOCAL).single()
        ui.runOnUiThread { model.toggleFavorite(ref) }
        settle { FakeFolder.root.list()!!.size == 2 }
        val file = File(FakeFolder.root, "${ref.title}.md").readText()
        assertTrue(file, "## Zutaten\n\n- 1 Zwiebel\n- 400 ml Kokosmilch\n" in file && "1. Zwiebel anbraten.\n2. Kokosmilch dazugeben und 10 min kochen." in file)
        assertEquals(1, model.allRecipes().count { it.title.equals("curry", true) })
        ui.onNodeWithText("Rezepte").performClick()
        ui.onNodeWithText("Favoriten").performClick()
        ui.onNodeWithText(ref.title).assertIsDisplayed()
        ui.onNodeWithContentDescription("${ref.title} ist Favorit").performClick()
        ui.onNodeWithText(ref.title).assertDoesNotExist()
        assertEquals(emptySet<String>(), Store(app).favorites)
    }

    @Test fun geteilteDateiPruefen() {
        FakeDrive.root = File(app.cacheDir, "geteilt").apply { mkdirs() }
        File(FakeDrive.root, "Curry.md").writeText("Zutaten:\n- 1 Zwibel\n- 400 ml Kokosmilch\n\nZubereitung:\n1. Kochen.")
        Robolectric.setupContentProvider(FakeDrive::class.java, "test.drive")
        fun share() {
            ui.runOnUiThread {
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity,
                    Intent(Intent.ACTION_SEND).setType("text/markdown").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://test.drive/datei")))
            }
            settle { model.reviews.size == 1 }
        }
        share()
        ui.onNodeWithText("Rezept prüfen").assertIsDisplayed()
        ui.onNodeWithText("Curry").assertIsDisplayed()
        val body = ui.onNode(hasSetTextAction() and hasText("Zwibel", substring = true))
        body.performTextReplacement("## Zutaten für 2 Portionen\n\n- 1 Zwiebel\n- 400 ml Kokosmilch\n\n## Zubereitung\n\n1. Kochen.")
        ui.onNodeWithText("Vegan").performClick()
        ui.waitUntil(5_000) { ui.waitForIdle(); runCatching { ui.onNodeWithText("Erkannt: 2 Zutaten, 1 Schritt").assertExists() }.isSuccess }
        ui.onNodeWithText("Speichern").performClick()
        settle { model.recipes(Source.LIBRARY).size == 1 && model.reviews.isEmpty() }
        val ref = model.recipes(Source.LIBRARY).single()
        assertEquals(Diet.VEGAN, ref.diet)
        assertEquals("# Curry\n\nKategorie: Vegan\n\n## Zutaten für 2 Portionen\n\n- 1 Zwiebel\n- 400 ml Kokosmilch\n\n## Zubereitung\n\n1. Kochen.\n", Store(app).loadLibrary().single().text)

        // Dasselbe Rezept noch einmal ersetzt das vorhandene, aber nur nach Ansage.
        share()
        ui.onNodeWithText("Ersetzen").performClick()
        settle { model.reviews.isEmpty() }
        assertEquals(1, Store(app).loadLibrary().size)
        assertTrue("Zwibel" in Store(app).loadLibrary().single().text)

        share()
        ui.onNodeWithContentDescription("Zurück").performClick()
        ui.onNodeWithText("Verwerfen").performClick()
        settle { model.reviews.isEmpty() }
    }

    /** Ohne die Apps „Dateien“ und Kamera bleibt es bei einem Hinweis. */
    @Test fun fehlendeAppsStuerzenNichtAb() {
        shadowOf(ui.activity.application).checkActivities(true)
        fun tap(label: String, missing: String?) {
            ui.onNodeWithText(label).performClick()
            if (missing != null) ui.runOnIdle { assertEquals("$label: ${model.messages.toList()}", 1, model.messages.count { missing in it }) }
            quiet()
        }
        ui.onNodeWithContentDescription("Einstellungen").performClick()
        for (button in listOf("Ordner wählen", "Wiederherstellen")) { ui.onNodeWithText(button).performScrollTo(); tap(button, "„Dateien“") }
        ui.onNodeWithText("Backup erstellen").performScrollTo().performClick()
        tap("Speichern", "„Dateien“")
        tap("Rezepte", null)
        for ((entry, app) in listOf("Dateien importieren" to "„Dateien“", "Ganzen Ordner importieren" to "„Dateien“", "Foto machen" to "Kamera-App", "Screenshot oder Bild wählen" to "„Dateien“")) {
            ui.onNodeWithContentDescription("Neues Rezept").performClick()
            tap(entry, app)
        }
    }

    @Test fun backupMitVierPunkten() {
        library("# Curry\n\n## Zutaten\n\n- 1 Zwiebel\n- 400 ml Kokosmilch\n\n## Zubereitung\n\n1. Kochen.")
        ui.runOnUiThread { model.addText("2 Brote"); model.toggleFavorite(model.recipes(Source.LIBRARY).single()); model.sortByDish(false) }
        quiet()
        ui.onNodeWithContentDescription("Einstellungen").performClick()
        ui.onNodeWithText("Backup erstellen").performScrollTo().performClick()
        for (label in listOf("Eigene Rezepte (1)", "Einstellungen", "Einkaufsliste (1)", "Favoriten (1)")) ui.onNode(hasText(label) and androidx.compose.ui.test.isToggleable()).assertIsOn()
        ui.onNodeWithText("Einkaufsliste (1)").performClick()
        ui.onNodeWithText("Abbrechen").performClick()

        val folder = fakeFolder(File(app.cacheDir, "backup"))
        fun file(name: String) = DocumentsContract.buildDocumentUriUsingTree(folder, name).also { File(FakeFolder.root, name).createNewFile() }
        val (all, some) = file("alles.zip") to file("teil.zip")
        ui.runOnUiThread { model.createBackup(all, Backup.Part.entries.toSet()); model.createBackup(some, setOf(Backup.Part.LIST)) }
        settle { File(FakeFolder.root, "teil.zip").length() > 0 }

        // Alles weg wie auf einem neuen Handy
        ui.runOnUiThread {
            model.toggleFavorite(model.recipes(Source.LIBRARY).single()); model.deleteFromLibrary(model.recipes(Source.LIBRARY).single()); model.clear(); model.addText("1 Birne"); model.sortByDish(true)
            model.openBackup(some)
        }
        settle { model.restoring != null }
        ui.onNode(hasText("Favoriten") and androidx.compose.ui.test.isToggleable()).assertIsNotEnabled().assertIsOff()
        ui.onNodeWithText("Einkaufsliste (1)").assertIsOn()
        ui.onNodeWithText("Die jetzige Einkaufsliste wird ersetzt.").assertExists()
        ui.onNodeWithText("Abbrechen").performClick()
        ui.runOnUiThread { model.openBackup(all) }
        settle { model.restoring != null }
        ui.onNode(hasText("Wiederherstellen") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
        settle { model.recipes(Source.LIBRARY).size == 1 }
        assertEquals(listOf("Brote"), names())
        assertTrue(model.isFavorite(model.recipes(Source.LIBRARY).single()))
        assertEquals(false, model.byDish)
        assertEquals("Wiederhergestellt: Eigene Rezepte, Einstellungen, Einkaufsliste, Favoriten.", model.messages.last())

        // Mit Ordner landen die Rezepte dort, ein geändertes bleibt ohne Haken unangetastet.
        ui.runOnUiThread { model.deleteFromLibrary(model.recipes(Source.LIBRARY).single()); model.chooseFolder(folder) }
        settle()
        for ((replace, expected) in listOf(false to "1 Zwiebel", false to "3 Zwiebeln", true to "1 Zwiebel")) {
            if (expected == "3 Zwiebeln") File(FakeFolder.root, "Curry.md").run { writeText(readText().replace("1 Zwiebel", "3 Zwiebeln")) }
            ui.runOnUiThread { model.openBackup(all) }
            settle { model.restoring != null }
            ui.runOnUiThread { model.restore(setOf(Backup.Part.RECIPES), replace) }
            settle { model.restoring == null }
            assertTrue(expected in File(FakeFolder.root, "Curry.md").readText())
        }
    }
}
