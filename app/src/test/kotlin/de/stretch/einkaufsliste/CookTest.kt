package de.stretch.einkaufsliste

import android.app.Application
import android.content.Intent
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import de.stretch.einkaufsliste.core.RecipeParser
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Der Reiter "Kochen" ist schon offen, wenn die Rezepte fertig geladen sind. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class CookTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun leereAufzaehlungImRezept() {
        val app: Application = RuntimeEnvironment.getApplication()
        FakeFolder.root = File(app.cacheDir, "kochen").apply { mkdirs() }
        File(FakeFolder.root, "Chili.md").writeText("Zutaten:\n- 400 g Bohnen\n- \n\nZubereitung:\n-\n- Bohnen kochen.\n•\n1.\n- Abschmecken.")
        Robolectric.setupContentProvider(FakeFolder::class.java, "test.ordner")
        ui.onNodeWithText("Kochen").performClick()
        val model = ViewModelProvider(ui.activity)[AppModel::class.java]
        ui.runOnUiThread { model.chooseFolder(DocumentsContract.buildTreeDocumentUri("test.ordner", "wurzel")) }
        ui.waitUntil(10_000) { ui.waitForIdle(); model.allRecipes().any { it.title == "Chili" } }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Chili"))
        ui.onNodeWithText("Chili").performClick()
        ui.waitUntil(5_000) { model.cooking != null }
        ui.onNodeWithText("400 g Bohnen").assertIsDisplayed()
        ui.onNodeWithText("Los geht’s").performClick()
        ui.onNodeWithText("Bohnen kochen.").assertIsDisplayed()
        ui.onNodeWithText("Weiter").performClick()
        ui.onNodeWithText("Schritt 2 von 2").assertIsDisplayed()
        ui.onNodeWithText("Fertig").performClick()
        ui.onNodeWithText("Chili").assertIsDisplayed()
    }

    @Test fun geteiltesRezeptBeimKochen() {
        val model = ViewModelProvider(ui.activity)[AppModel::class.java]
        ui.runOnUiThread {
            model.cook(RecipeParser.parse("Chili", "Zutaten:\n- 1 Zwiebel\n- 400 g Bohnen oder Linsen\n- Chili\n\nZubereitung:\n1. Schneiden.\n2. Kochen.\n3. Abschmecken."))
        }
        ui.onNodeWithText("1 Zwiebel").performClick()
        ui.onNodeWithText("400 g Bohnen").performClick()
        ui.onNodeWithText("Linsen").performClick()
        ui.onNodeWithText("400 g Linsen").assertIsDisplayed()
        assertEquals("Nur die getauschte Zutat steht noch nicht bereit", setOf(0), model.cooking!!.ready)
        ui.onNodeWithText("Los geht’s").performClick()
        ui.onNodeWithText("Weiter").performClick()
        ui.runOnUiThread {
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity,
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Gurkensalat\n\nZutaten:\n- 1 Gurke\n- Dill\n\nZubereitung:\n1. Mischen."))
        }
        ui.waitUntil(5_000) { ui.waitForIdle(); model.found != null }
        ui.onNodeWithText("Erkannte Rezepte").assertIsDisplayed()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("Schritt 2 von 3").assertIsDisplayed()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(null, model.cooking)
    }
}
