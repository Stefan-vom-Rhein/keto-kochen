package de.stretch.einkaufsliste

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Fotos in der Übersicht, über dem Rezept, in der Galerie und im Kochmodus */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class PhotoTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val model get() = ViewModelProvider(ui.activity)[AppModel::class.java]
    private val dir = File(app.cacheDir, "fotos-test")

    private fun photo(path: String, color: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG) = File(dir, path).run {
        parentFile!!.mkdirs()
        outputStream().use { Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(format, 90, it) }
    }

    private fun recipe(vararg steps: String) = "Zutaten:\n- 2 Eier\n\nZubereitung:\n" + steps.withIndex().joinToString("\n") { (i, s) -> "${i + 1}. $s" }

    private fun choose(vararg files: Pair<String, String>, photos: () -> Unit = {}) {
        val uri = fakeFolder(dir, *files)
        photos()
        ui.runOnUiThread { model.chooseFolder(uri) }
        ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 && model.recipes(Source.LOCAL).size >= files.size }
    }

    private fun ref(title: String) = model.recipes(Source.LOCAL).first { it.title == title }
    private fun stamp() = dir.walk().filter { it.isFile }.associate { it.path to (it.lastModified() to it.length()) }

    @Test fun eingebauteFotosZurDateiAusDemOrdner() {
        choose("Burger-Rolle.md" to recipe("Teig verrühren und verstreichen.", "Backen.", "Tomaten darauf verteilen.", "Von der langen Seite aufrollen."),
            "Thunfisch-Rahm.md" to recipe("Kochen."), "Thunfisch Auflauf.md" to recipe("Backen."), "Nudelsalat mit Curry.md" to recipe("Mischen."),
            "Keto Philly Cheesesteak-Pfanne.md" to recipe("Braten."))
        ui.onNodeWithText("Rezepte").performClick()
        ui.onNodeWithText("Ordner").performClick()
        ui.waitForIdle()
        assertEquals("04-fertig-gerollt.webp", model.gallery(ref("Burger-Rolle"))!!.cover!!.file)
        assertEquals("01-zutaten.webp", model.gallery(ref("Keto Philly Cheesesteak-Pfanne"))!!.cover!!.file)
        assertNull(model.gallery(ref("Thunfisch Auflauf")))
        assertNotNull(model.gallery(ref("Nudelsalat mit Curry")))
        loaded()
        ui.shot("fotos-uebersicht")

        ui.onNodeWithText("Burger-Rolle").performClick()
        ui.waitUntil(5_000) { ui.waitForIdle(); model.opened != null }
        ui.onNodeWithContentDescription("Burger-Rolle, Foto", useUnmergedTree = true).assertExists()
        loaded()
        ui.shot("fotos-rezept")
        ui.onNodeWithContentDescription("Burger-Rolle, Foto", useUnmergedTree = true).performClick()
        ui.onNodeWithText("Fertig gerollt").assertIsDisplayed()
        ui.onNodeWithText("4 von 4").assertIsDisplayed()
        loaded()
        ui.shot("fotos-galerie")
        for ((i, name) in listOf("Aufrollen", "Fuellung", "Teig verstreichen").withIndex()) {
            ui.onNode(hasScrollToIndexAction() and hasAnyAncestor(isDialog())).performTouchInput { swipeRight() }
            ui.onNodeWithText(name).assertIsDisplayed()
            ui.onNodeWithText("${3 - i} von 4").assertIsDisplayed()
        }
        ui.runOnUiThread { model.viewing = null }

        ui.runOnUiThread { model.cook(model.opened!!.choice, gallery = model.gallery(model.opened!!.ref)) }
        fun next() = ui.onNode(hasText("Los geht’s") or hasText("Weiter")).performClick()
        fun there(vararg names: String) = listOf("Teig verstreichen", "Fuellung", "Aufrollen", "Fertig gerollt").forEach { n ->
            ui.onAllNodesWithContentDescription(n, useUnmergedTree = true).assertCountEquals(if (n in names) 1 else 0)
        }
        there()
        next(); there("Teig verstreichen")
        loaded()
        ui.shot("fotos-kochen")
        ui.onNodeWithContentDescription("Teig verstreichen", useUnmergedTree = true).performClick()
        ui.onNodeWithText("1 von 4").assertIsDisplayed()
        ui.runOnUiThread { model.viewing = null }
        ui.onNodeWithText("Schritt 1 von 4").assertIsDisplayed()
        next(); there()
        next(); there("Fuellung")
        next(); there("Aufrollen", "Fertig gerollt")
        loaded()
        ui.shot("fotos-kochen-ende")
    }

    /** Die Fotos laden im Hintergrund. */
    private fun loaded() { repeat(10) { Thread.sleep(50); ui.waitForIdle() } }

    @Test fun eigeneFotosAusDemOrdner() {
        choose("Ofenbrot.md" to recipe("Den Teig kneten.", "Im Ofen backen."), "Brot.md" to recipe("Kneten."), "Suppe.md" to recipe("Kochen.")) {
            photo("Bilder/Ofenbrot/01-zutaten.png", Color.RED)
            photo("Bilder/Ofenbrot/02-teig-kneten.jpg", Color.GREEN, Bitmap.CompressFormat.JPEG)
            photo("Bilder/Ofenbrot/03-urlaub.jpeg", Color.BLUE, Bitmap.CompressFormat.JPEG)
            photo("Bilder/Ofenbrot/04-fertig.webp", Color.YELLOW, Bitmap.CompressFormat.WEBP_LOSSY)
            File(dir, "Bilder/Ofenbrot/notiz.txt").writeText("kein Foto")
            File(dir, "Bilder/Suppe").mkdirs()
            File(dir, "Bilder/Suppe/01-fertig.jpg").writeText("kaputt")
            // Gehört zu keinem Rezept oder liegt falsch
            photo("Bilder/01-fertig.png", Color.RED)
            photo("Bilder/Brot/tief/01-fertig.png", Color.RED)
        }
        val before = stamp()
        val g = model.gallery(ref("Ofenbrot"))!!
        assertEquals(listOf("01-zutaten.png", "02-teig-kneten.jpg", "03-urlaub.jpeg", "04-fertig.webp"), g.pictures.map { it.file })
        for (p in g.pictures) assertNotNull(p.file, Photos.load(app, p, 200))
        assertEquals(mapOf(0 to listOf("01-zutaten.png"), 1 to listOf("02-teig-kneten.jpg"), 2 to listOf("04-fertig.webp")), g.pages(listOf("Den Teig kneten.", "Im Ofen backen.")).mapValues { (_, all) -> all.map { it.file } })
        assertNull("Ofenbrot ist nicht Brot", model.gallery(ref("Brot")))
        assertNull("Ein kaputtes Foto stürzt nicht ab", Photos.load(app, model.gallery(ref("Suppe"))!!.cover!!, 200))

        ui.runOnUiThread { model.cook(ref("Ofenbrot")) }
        ui.waitUntil(5_000) { ui.waitForIdle(); model.cooking != null }
        ui.onNodeWithContentDescription("Zutaten", useUnmergedTree = true).performClick()
        ui.onNodeWithText("1 von 4").assertIsDisplayed()
        ui.runOnUiThread { model.viewing = null; model.cooking = null }
        ui.onNodeWithText("Rezepte").performClick()
        ui.onNodeWithText("Ordner").performClick()
        ui.onNodeWithText("Suppe").assertIsDisplayed()
        loaded()
        ui.shot("fotos-eigene")
        assertEquals("Die App ändert und löscht nichts", before, stamp())
    }

    /** Fehlt der Ordner „Bilder“ oder der eines Rezepts, ist alles wie vorher. */
    @Test fun ohneFotos() {
        choose("Suppe.md" to recipe("Kochen."))
        assertNull(model.gallery(ref("Suppe")))
        assertTrue(model.messages.isEmpty())
        ui.runOnUiThread { model.open(ref("Suppe")) }
        ui.waitUntil(5_000) { ui.waitForIdle(); model.opened != null }
        ui.onNodeWithText("Zutaten").assertIsDisplayed()
        ui.onAllNodes(hasText("ansehen", substring = true)).assertCountEquals(0)
    }

    @Test fun nurZwischenschritte() {
        choose("Suppe.md" to recipe("Kochen.")) { photo("Bilder/Suppe/01-zutaten.png", Color.RED); photo("Bilder/Suppe/02-topf.png", Color.RED) }
        assertNull("In der Übersicht steht der Teller", model.gallery(ref("Suppe"))!!.cover)
        ui.runOnUiThread { model.open(ref("Suppe")) }
        ui.waitUntil(5_000) { ui.waitForIdle(); model.opened != null }
        ui.onNodeWithText("2 Fotos ansehen").performClick()
        ui.onNodeWithText("1 von 2").assertIsDisplayed()
    }
}
