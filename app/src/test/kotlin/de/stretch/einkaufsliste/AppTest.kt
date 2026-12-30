package de.stretch.einkaufsliste

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import de.stretch.einkaufsliste.core.Office
import de.stretch.einkaufsliste.core.Ingredient
import de.stretch.einkaufsliste.core.Recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class AppTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) = ui.shot(name)

    @Test fun kalenderInEinstellungen() {
        val app: android.app.Application = org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        val model = ViewModelProvider(ui.activity)[AppModel::class.java]
        shadowOf(model.getApplication<android.app.Application>()).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        ui.runOnUiThread { model.loadCalendar() }
        ui.onNodeWithContentDescription("Einstellungen").performClick()
        ui.waitUntil(5_000) { ui.waitForIdle(); model.calendar == 9L }
        ui.onNodeWithText("Anderen Kalender wählen").performClick()
        ui.onNodeWithText("Essen").performClick()
        ui.waitUntil(5_000) { ui.waitForIdle(); model.calendar == 7L }
        ui.onNodeWithText("Essen (ich)").assertExists()
        shot("einstellungen-kalender")
    }

    @Test fun listeUndReiter() {
        val model = ViewModelProvider(ui.activity)[AppModel::class.java]
        ui.runOnUiThread { model.clear() }
        for (line in listOf("500 g Mehl", "2 Zwiebeln", "1 Zwiebel", "1 l Milch", "Salz und Pfeffer")) {
            ui.onNode(hasSetTextAction()).performTextInput(line)
            ui.onNodeWithContentDescription("Hinzufügen").performClick()
        }
        ui.onNodeWithText("3 Zwiebeln").assertExists()
        ui.onNodeWithText("500 g Mehl").performClick()
        ui.onNodeWithText("Erledigt (1)").assertExists()
        shot("liste")
        // Nach einem Neustart ist alles noch da.
        assertEquals(5, Store(model.getApplication()).loadItems().size)
        // Alles Erledigte geht auf einmal weg, der Rest bleibt.
        ui.onNodeWithText("1 l Milch").performClick()
        ui.onNodeWithText("Erledigt (2)").assertExists()
        ui.onNodeWithText("Leeren").performClick()
        ui.onNodeWithText("Erledigt", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Leeren").assertDoesNotExist()
        assertEquals(setOf("Zwiebeln", "Salz", "Pfeffer"), Store(model.getApplication()).loadItems().map { it.name }.toSet())

        ui.onNodeWithText("Kalender").performClick()
        ui.onNodeWithText("Kalender erlauben").assertExists()
        shot("kalender")
        ui.onNodeWithText("Rezepte").performClick()
        ui.onNodeWithText("Ordner").performClick()
        ui.onNodeWithText("Ordner wählen").assertExists()
        shot("rezepte")
        ui.onNodeWithContentDescription("Einstellungen").performClick()
        ui.onNodeWithText("Backup erstellen").assertExists()
        shot("einstellungen")
    }

    @Test fun agentTextInBibliothekUndZurueck() {
        // Die ViewModel-Fabrik ist statisch und behält die Application des ersten Tests, daher deren Speicher prüfen und leeren.
        val model = ViewModelProvider(ui.activity)[AppModel::class.java]
        val store = Store(model.getApplication())
        ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 }
        ui.runOnUiThread { model.clear(); model.recipes(Source.LIBRARY).forEach { model.setHidden(it, true) } }
        val text = File("../core/src/test/resources/geteilter-text.txt").readText()
        ui.runOnUiThread {
            InstrumentationRegistry.getInstrumentation()
                .callActivityOnNewIntent(ui.activity, Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text))
        }
        ui.onNodeWithText("Nudelsalat").assertExists()
        shot("erkannt")
        ui.onNodeWithText("Speichern und auf die Einkaufsliste").performClick()
        ui.waitForIdle()
        val names = store.loadItems().filter { !it.home }.map { it.name }
        assertEquals(13, names.size)
        assertTrue(store.loadItems().filter { it.home }.map { it.name }.containsAll(listOf("Zucker", "Tofu", "Salz", "Olivenöl")))
        assertTrue("Tofu" !in names && "Sole e Sapore Condimento Bianco di Modena" in names)
        assertEquals(listOf("Nudelsalat", "Rote-Bete-Salat"), store.loadLibrary().map { it.recipe.title })
        ui.onNodeWithText("Nudelsalat").assertExists()
        shot("nach-gericht")
        ui.onNodeWithText("Nach Regal").performClick()
        ui.onNodeWithText("Obst & Gemüse").assertExists()
        ui.onNodeWithText("Nach Gericht").performClick()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("1 EL Zucker"))
        shot("liste-agent")
        ui.onNodeWithText("1 EL Zucker").performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
        assertEquals(false, store.loadItems().first { it.name == "Zucker" }.home)
        val count = store.loadItems().size

        ui.onNodeWithText("Rezepte").performClick()
        ui.onNodeWithText("Bibliothek").performClick()
        shot("bibliothek")
        ui.onNodeWithContentDescription("Rote-Bete-Salat auf die Einkaufsliste").performClick()
        ui.waitForIdle()
        assertEquals(count, store.loadItems().size)
        ui.onNodeWithContentDescription("Nudelsalat auf die Einkaufsliste").performClick()
        ui.waitForIdle()
        assertEquals("600 g", store.loadItems().first { it.name == "Gabelspaghetti" }.amountText)
        ui.onNodeWithText("Nudelsalat").performClick()
        shot("rezept")
        ui.runOnUiThread { model.opened = null }
        ui.onNodeWithText("Kochen").performClick()
        ui.waitUntil(30_000) { ui.waitForIdle(); model.messages.isEmpty() }
        shot("kochen")
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Nudelsalat"))
        ui.onNodeWithText("Nudelsalat").performClick()
        ui.onNodeWithText("Los geht’s").performClick()
        ui.onNodeWithText("Weiter").assertExists()
        ui.runOnUiThread {
            model.cook(Recipe("Muffins", null, listOf(Ingredient("Eier", 2.0)), "Zutaten:\n- 2 Eier\n\nZubereitung:\n1. Die Eier 25 Minuten backen.\n2. Servieren."))
        }
        ui.onNodeWithText("Los geht’s").performClick()
        ui.onNodeWithText("Timer 25 Min.").performClick()
        assertEquals(1500, shadowOf(ui.activity).nextStartedActivity.getIntExtra("android.intent.extra.alarm.LENGTH", 0))
        shot("kochmodus")
        ui.onNodeWithText("Weiter").performClick()
        ui.onNodeWithText("Fertig").performClick()
        // Zurück an derselben Stelle der Liste
        ui.onNodeWithText("Nudelsalat").assertExists()
    }

    @Test fun word() {
        val xml = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
            <w:p><w:r><w:t>Zutaten</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr/></w:pPr><w:r><w:t>200 g </w:t></w:r><w:r><w:t>Reis</w:t></w:r></w:p></w:body></w:document>"""
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { it.putNextEntry(ZipEntry("word/document.xml")); it.write(xml.toByteArray()) }
        }
        val text = Office.read(zip.toByteArray())
        assertTrue(text, "Zutaten\n- 200 g Reis" in text)
    }
}
