package de.stretch.einkaufsliste

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Alte Sammlungen übernehmen: ein Ordner voller Dateien aller Art, ein Kochbuch als PDF. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class CollectTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private lateinit var model: AppModel
    private val app get() = model.getApplication<Application>()
    private val dir get() = File(app.cacheDir, "alt")

    @Before fun leeren() {
        model = ViewModelProvider(ui.activity)[AppModel::class.java]
        settle()
        ui.runOnUiThread { model.recipes(Source.LIBRARY).forEach { if (it.source == Source.BUILTIN) model.setHidden(it, true) else model.deleteFromLibrary(it) } }
        settle()
    }
    @After fun loesen() { ui.runOnUiThread { model.dropCollected() }; Store(app).folder = null }

    private fun settle(condition: () -> Boolean = { true }) = ui.waitUntil(30_000) { ui.waitForIdle(); model.busy == 0 && condition() }
    private fun sample(name: String, to: String = name) = File(dir, to).apply { parentFile!!.mkdirs() }.writeBytes(CollectTest::class.java.getResourceAsStream("/import/$name")!!.readBytes())
    private fun titles() = model.collected.map { it.draft.title }

    /** Zwei Spalten: links die Zutaten, rechts die Schritte */
    private fun columns(file: File, vararg recipes: Triple<String, List<String>, List<String>>, password: String? = null) = PDDocument().use { pdf ->
        for ((title, left, right) in recipes) {
            val page = PDPage().also { pdf.addPage(it) }
            PDPageContentStream(pdf, page).use { out ->
                fun write(text: String, x: Float, y: Float, size: Float = 11f) { out.beginText(); out.setFont(PDType1Font.HELVETICA, size); out.newLineAtOffset(x, y); out.showText(text); out.endText() }
                write(title, 50f, 720f, 22f)
                write("Zutaten", 50f, 680f, 15f); write("Zubereitung", 300f, 680f, 15f)
                left.forEachIndexed { i, t -> write(t, 50f, 660f - 15 * i) }
                right.forEachIndexed { i, t -> write(t, 300f, 660f - 15 * i) }
            }
        }
        if (password != null) pdf.protect(StandardProtectionPolicy("x", password, AccessPermission()))
        pdf.save(file)
    }

    @Test fun ganzerOrdner() {
        val tree = fakeFolder(dir, "Rechnung.txt" to "Rechnung\n\n2 Stück Toner 59,90\n1 Stück Tastatur 24,90\n3 Stück Kabel 5,00", "Brief.txt" to "Lieber Kunde, vielen Dank für Ihre Nachricht.", "kaputt.docx" to "PK\u0003\u0004 nichts")
        sample("kochbuch.docx")
        sample("zutaten.xlsx", "Tabellen/zutaten.xlsx")
        File(dir, "Suppen/Mild").mkdirs()
        File(dir, "Suppen/Mild/Kürbissuppe.md").writeText("Zutaten:\n1 Hokkaido\n200 ml Kokosmilch\n\nZubereitung:\nKochen und pürieren.")
        columns(File(dir, "Spalten.pdf"), Triple("Griechischer Salat", listOf("1 Gurke", "200 g Feta", "2 EL Öl"), listOf("Die Gurke waschen und in", "Scheiben schneiden.", "Alles mischen.")),
            Triple("Tomatensuppe", listOf("1 kg Tomaten", "1 Zwiebel"), listOf("Tomaten kochen", "und pürieren.")))
        columns(File(dir, "geheim.pdf"), Triple("Geheim", listOf("1 Ei"), listOf("Kochen.")), password = "y")
        ui.runOnUiThread { model.readFolder(tree) }
        settle { model.collected.isNotEmpty() }
        assertEquals(listOf("Käsekuchen", "Linsensuppe mit Würstchen", "Gemüsepfanne", "Griechischer Salat", "Tomatensuppe", "Kürbissuppe", "Käsekuchen 2", "Rührei", "Pfannkuchen", "Rechnung"), titles())
        val salad = model.collected[3]
        assertEquals(3 to 2, salad.ingredients to salad.steps)
        assertTrue(salad.draft.body, "Die Gurke waschen und in Scheiben schneiden." in salad.draft.body)
        assertEquals("Spalten.pdf", salad.file)
        assertEquals(listOf("Rechnung"), model.collected.filter { !it.chosen }.map { it.draft.title })
        ui.waitUntil(20_000) { ui.waitForIdle(); model.messages.any { "ohne Rezept" in it } }
        assertEquals("1 Datei ohne Rezept übersprungen.", model.messages.last())
        ui.onNodeWithText("10 Rezepte gefunden").assertIsDisplayed()
        ui.shot("import-liste")

        // Antippen zum Berichtigen; "Fertig" führt zurück in die Liste.
        ui.onNodeWithText("Käsekuchen").performClick()
        ui.onNodeWithText("Rezept prüfen").assertIsDisplayed()
        ui.onNode(hasSetTextAction() and hasText("Magerquark", substring = true)).performTextReplacement("## Zutaten\n\n- 500 g Schmand\n\n## Zubereitung\n\n1. Backen.")
        ui.shot("import-pruefen")
        ui.onNodeWithText("Fertig").performClick()
        ui.onNodeWithText("9 Rezepte speichern").assertIsDisplayed()
        assertEquals(1 to 1, model.collected[0].let { it.ingredients to it.steps })
        ui.onNodeWithContentDescription("Linsensuppe mit Würstchen").assertIsOn().performClick().assertIsOff()

        // Die Liste übersteht es, wenn Android die App beendet.
        ui.waitUntil(5_000) { File(app.noBackupFilesDir, "import.json").let { it.exists() && "Schmand" in it.readText() } }
        settle { AppModel(app, SavedStateHandle()).collected.map { it.chosen } == model.collected.map { it.chosen } }

        ui.onNodeWithText("8 Rezepte speichern").performClick()
        settle { model.collected.isEmpty() }
        assertEquals(setOf("Käsekuchen", "Gemüsepfanne", "Griechischer Salat", "Tomatensuppe", "Kürbissuppe", "Käsekuchen 2", "Rührei", "Pfannkuchen"), model.recipes(Source.LIBRARY).map { it.title }.toSet())
        assertTrue(Store(app).loadLibrary().any { "Schmand" in it.text })
        ui.waitUntil(20_000) { ui.waitForIdle(); model.messages.none { "ohne Rezept" in it || "Nicht lesbar" in it } }

        // Beim zweiten Mal ist alles schon da und nichts mehr angehakt.
        ui.runOnUiThread { model.readFolder(tree) }
        settle { model.collected.isNotEmpty() }
        assertEquals(listOf("Linsensuppe mit Würstchen"), model.collected.filter { it.chosen }.map { it.draft.title })
        // Eine Meldung am unteren Rand verdeckt sonst die Häkchen.
        ui.waitUntil(20_000) { ui.waitForIdle(); model.messages.isEmpty() }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Rührei"))
        ui.onNodeWithContentDescription("Rührei").performClick()
        ui.onNodeWithText("Gibt es schon, wird ersetzt").assertExists()
        ui.onNodeWithContentDescription("Zurück").performClick()
        ui.onNodeWithText("Verwerfen").performClick()
        settle { model.collected.isEmpty() }
        ui.waitUntil(5_000) { !File(app.noBackupFilesDir, "import.json").exists() }
    }

    /** Aus LibreOffice, mit und ohne Überschriften; danach in den Rezeptordner. */
    @Test fun kochbuchAlsPdf() {
        for (name in listOf("kochbuch.pdf", "schlicht.pdf")) {
            val tree = fakeFolder(dir)
            sample(name)
            ui.runOnUiThread { model.readFolder(tree) }
            settle { model.collected.isNotEmpty() }
            assertEquals(name, listOf("Käsekuchen", "Linsensuppe mit Würstchen", "Gemüsepfanne"), titles())
            assertEquals(name, listOf(5, 5, 4), model.collected.map { it.ingredients })
            assertTrue(model.collected.toString(), "Bei 180 °C etwa 60 Minuten backen." in model.collected[0].draft.body)
            ui.runOnUiThread { model.dropCollected() }
        }
        ui.runOnUiThread { model.readFolder(fakeFolder(dir, "Suppe.txt" to "Zutaten:\n1 Zwiebel\n\nKochen.")) }
        // Ein einzelnes Rezept kommt gleich zum Prüfen.
        settle { model.reviews.size == 1 }
        assertEquals("Suppe", model.reviews.single().draft.title)
        ui.runOnUiThread { model.dropReview() }

        val old = fakeFolder(dir)
        sample("kochbuch.odt")
        ui.runOnUiThread { model.readFolder(old) }
        settle { model.collected.size == 3 }
        val target = fakeFolder(File(app.cacheDir, "neu"), "Gemüsepfanne.md" to "Zutaten:\n1 Zucchini")
        ui.runOnUiThread { model.chooseFolder(target) }
        settle { model.recipes(Source.LOCAL).size == 1 }
        ui.runOnUiThread { model.saveCollected(setOf(Source.LOCAL)) }
        settle { model.recipes(Source.LOCAL).size == 3 && model.collected.isEmpty() }
        assertEquals(setOf("Käsekuchen.md", "Linsensuppe mit Würstchen.md", "Gemüsepfanne.md"), FakeFolder.root.list()!!.toSet())
        assertTrue("Champignons" in File(FakeFolder.root, "Gemüsepfanne.md").readText())
    }
}
