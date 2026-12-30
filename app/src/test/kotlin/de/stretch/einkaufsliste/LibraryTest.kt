package de.stretch.einkaufsliste

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import de.stretch.einkaufsliste.core.Recipe
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Die mitgelieferten Rezepte stehen von Anfang an in der Bibliothek. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class LibraryTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val model get() = ViewModelProvider(ui.activity)[AppModel::class.java]
    private fun scrollTo(text: String) = ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))

    @After fun einblenden() = ui.runOnUiThread { model.recipes(Source.LIBRARY, all = true).forEach { model.setHidden(it, false) } }

    @Test fun bibliothekMitMitgeliefertem() {
        ui.runOnUiThread { model.recipes(Source.LIBRARY, all = true).forEach { if (it.source == Source.BUILTIN) model.setHidden(it, false) else model.deleteFromLibrary(it) } }
        ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 && model.recipes(Source.LIBRARY).size == 32 }
        ui.onNodeWithText("Rezepte").performClick()
        ui.onNodeWithText("Bibliothek").assertIsSelected()
        ui.onNodeWithText("Mitgeliefert").assertDoesNotExist()
        ui.onNodeWithText("Alfredo mit Zucchini-Nudeln").assertIsDisplayed()

        ui.onNodeWithText("Avocadocreme").performClick()
        ui.waitUntil(5_000) { ui.waitForIdle(); model.opened != null }
        scrollTo("Rezept bearbeiten")
        ui.onNodeWithText("Rezept bearbeiten").assertIsDisplayed()
        ui.onNodeWithContentDescription("Menü").performClick()
        ui.onNodeWithText("Löschen").assertDoesNotExist()
        ui.onNodeWithText("Ausblenden").performClick()
        ui.onNodeWithText("Bauernfrühstück").assertIsDisplayed()
        ui.onNodeWithText("Avocadocreme").assertDoesNotExist()

        scrollTo("1 ausgeblendetes Rezept anzeigen")
        ui.onNodeWithText("1 ausgeblendetes Rezept anzeigen").performClick()
        scrollTo("Avocadocreme")
        ui.onNodeWithText("Avocadocreme").performClick()
        ui.waitUntil(5_000) { ui.waitForIdle(); model.opened != null }
        ui.onNodeWithContentDescription("Menü").performClick()
        ui.onNodeWithText("Wieder einblenden").performClick()
        ui.onNodeWithText("Avocadocreme").assertIsDisplayed()

        // Eine eigene Fassung lässt sich löschen, dann ist das ursprüngliche Rezept wieder da.
        val original = model.recipes(Source.LIBRARY).first { it.title == "Avocadocreme" }
        ui.runOnUiThread { model.saveRecipe(OpenRecipe(original, Recipe("Avocadocreme", null, emptyList(), ""), true), "Kategorie: Keto\n\nZutaten:\n- 2 Avocados") }
        ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 && model.messages.isEmpty() }
        ui.onNodeWithText("Avocadocreme").performClick()
        ui.waitUntil(5_000) { ui.waitForIdle(); model.opened != null }
        ui.onNodeWithContentDescription("Menü").performClick()
        ui.onNodeWithText("Löschen").performClick()
        ui.onNodeWithText("Deine Fassung von „Avocadocreme“ löschen?", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Löschen").performClick()
        ui.waitForIdle()
        assertEquals(original, model.recipes(Source.LIBRARY).first { it.title == "Avocadocreme" })

        ui.onNodeWithText("Kochen").performClick()
        ui.onNodeWithText("Mitgeliefert").assertDoesNotExist()
    }
}
