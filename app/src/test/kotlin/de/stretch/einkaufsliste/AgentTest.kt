package de.stretch.einkaufsliste

import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import de.stretch.einkaufsliste.core.FakeDav
import de.stretch.einkaufsliste.core.Login
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Die Vorlage, von Hand ausgefüllt. [place] null: Es ist kein Ort angehakt. */
private fun filled(app: Application, calendar: String, place: String?): String {
    val chat = "Schreibe das Rezept vollständig als Text in den Chat, genau im Format oben und ohne Einleitung. Dein Nutzer teilt den Text auf dem Handy mit der App, sie prüft und speichert ihn."
    val local = "Läufst du auf dem Handy oder auf einem Gerät, das diesen Ordner abgleicht, speichere die Datei direkt im Ordner „wurzel“. Fehlt dir der Zugriff, bitte deinen Nutzer, " +
        "dir genau diesen Ordner freizugeben, unter GrapheneOS über „Storage Scopes“ in den App-Einstellungen."
    return File("src/main/assets/agent.md").readText().replace("{APP}", app.getString(R.string.app_name)).replace("{KALENDER}", "„$calendar“").replace("{ABLAGE}", place ?: "als Text im Chat")
        .replace("{WEGE}", if (place == null) "- **Als Text im Chat:** $chat" else "- **$place:** $local\n- **Kommst du dort nicht heran:** $chat")
}

/** Wer in den Kalender einträgt, wohin ein fremder Agent Rezepte legt und was in seiner Anleitung steht. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val server = FakeDav("/dav").folder("Rezepte").folder("Rezepte/Süßes & mehr")
    private fun model() = AppModel(app, SavedStateHandle()).also { m -> waitUntil { m.busy == 0 } }
    private fun line(guide: String) = guide.lines().single { it.startsWith("- **Rezepte:**") }

    @After fun ende() = server.stop()

    @Test fun orteUndAnleitung() {
        val store = Store(app)
        var model = model()
        assertEquals(Agent.APP, model.agent)
        assertEquals(emptyList<Source>(), model.agentTargets)
        assertEquals("- **Rezepte:** als Text im Chat", line(model.agentGuide()))
        assertTrue("- **Kalender:** „Einkaufsliste“" in model.agentGuide())

        store.folder = fakeFolder(File(app.cacheDir, "agent"))
        // Zugangsdaten in der Adresse dürfen genauso wenig in die Anleitung wie die gespeicherten.
        val root = server.url.replace("://", "://nutzer:adresspasswort@") + "/dav/"
        store.save(Source.SERVER, CloudAccount(null, root, Login("ich", "streng-geheim"), folder = "Rezepte/Süßes & mehr", folderName = "Süßes & mehr"))
        model = model()
        model.chooseAgent(Agent.OTHER)
        assertEquals(listOf(Source.LOCAL, Source.SERVER), model.agentTargets)
        assertEquals(setOf(Source.SERVER), model.agentPlaces)
        val guide = model.agentGuide()
        assertEquals("- **Rezepte:** 127.0.0.1, Ordner „Rezepte/Süßes & mehr“", line(guide))
        assertTrue(guide, "`PUT ${server.url}/dav/Rezepte/S%C3%BC%C3%9Fes%20&%20mehr/Gem%C3%BCselasagne.md`" in guide)
        assertTrue("„${app.getString(R.string.app_name)}“" in guide)
        assertFalse(Regex("""\{\p{Lu}+}""").containsMatchIn(guide))
        for (secret in listOf("streng-geheim", "adresspasswort", "nutzer:")) assertFalse(secret, secret in guide)

        // Mehrere Orte, einer, keiner; alles übersteht einen Neustart.
        model.setAgentPlace(Source.LOCAL, true)
        assertEquals("- **Rezepte:** Handy, Ordner „wurzel“ oder 127.0.0.1, Ordner „Rezepte/Süßes & mehr“", line(model.agentGuide()))
        model = model()
        assertEquals(Agent.OTHER, model.agent)
        assertEquals(setOf(Source.LOCAL, Source.SERVER), model.agentPlaces)
        model.disconnect(Source.SERVER)
        waitUntil { !model.isLinked(Source.SERVER) && model.busy == 0 }
        assertEquals("- **Rezepte:** Handy, Ordner „wurzel“", line(model.agentGuide()))
        model.setAgentPlace(Source.LOCAL, false)
        assertEquals("- **Rezepte:** als Text im Chat", line(model.agentGuide()))
    }

    /** Was der Agent bekommt, ist Wort für Wort die eine Vorlage, mit den Namen dieses Nutzers darin. */
    @Test fun genauDieseVorlage() {
        assertEquals(listOf("agent.md"), app.assets.list("")!!.filter { "agent" in it.lowercase() })
        Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        Store(app).apply { calendar = 7L; folder = fakeFolder(File(app.cacheDir, "vorlage")); agent = Agent.OTHER; agentPlaces = setOf(Source.LOCAL) }
        val model = model()
        waitUntil { model.calendars.isNotEmpty() && model.busy == 0 }
        assertEquals(filled(app, "Essen", "Handy, Ordner „wurzel“"), model.agentGuide())
        // Ein anderer Kalender und kein Ordner mehr: Die Anleitung geht mit.
        model.chooseCalendar(9L)
        model.setAgentPlace(Source.LOCAL, false)
        waitUntil { model.busy == 0 }
        assertEquals(filled(app, "einkaufsliste", null), model.agentGuide())
        FakeCalendar.reset()
    }

    @Test fun imBackup() {
        val store = Store(app)
        store.agent = Agent.OTHER
        store.agentPlaces = setOf(Source.LOCAL, Source.NEXTCLOUD)
        fun copy() = JSONObject(store.settings(null).toString())
        val chosen = copy()
        store.agentPlaces = emptySet()
        val none = copy()
        store.agent = Agent.APP
        store.agentPlaces = null
        val default = copy()

        store.restore(chosen)
        assertEquals(Agent.OTHER to setOf(Source.LOCAL, Source.NEXTCLOUD), store.agent to store.agentPlaces)
        // Ein Backup von früher und eines mit unbekannten Werten ändern daran nichts.
        store.restore(JSONObject().put("tage", 7))
        store.restore(JSONObject().put("agent", "gibtsnicht"))
        assertEquals(Agent.OTHER to setOf(Source.LOCAL, Source.NEXTCLOUD), store.agent to store.agentPlaces)
        store.restore(none)
        assertEquals(Agent.OTHER to emptySet<Source>(), store.agent to store.agentPlaces)
        store.restore(default)
        assertEquals(Agent.APP, store.agent)
        assertNull(store.agentPlaces)
    }
}

/** Dasselbe mit der Oberfläche */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class AgentScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val model by lazy { ViewModelProvider(ui.activity)[AppModel::class.java] }
    private fun settle(condition: () -> Boolean = { true }) = ui.waitUntil(15_000) { ui.waitForIdle(); model.busy == 0 && condition() }

    @After fun loesen() {
        FakeCalendar.reset()
        // Die ViewModel-Fabrik behält die Application des ersten Tests.
        Store(model.getApplication()).apply { folder = null; calendar = null; agent = Agent.APP; agentPlaces = null }
    }

    @Test fun waehlenUndWeitergeben() {
        val app = model.getApplication<Application>()
        Robolectric.setupContentProvider(FakeCalendar::class.java, "com.android.calendar")
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        val folder = fakeFolder(File(app.cacheDir, "agent-bild"))
        ui.runOnUiThread { model.chooseFolder(folder); model.loadCalendar() }
        settle { model.calendars.isNotEmpty() }
        ui.runOnUiThread { model.chooseCalendar(7) }
        settle { model.messages.isEmpty() }

        ui.onNodeWithContentDescription("Einstellungen").performClick()
        ui.onNodeWithText("Die App selbst").performScrollTo().assertIsSelected()
        ui.onNodeWithText("Anleitung teilen").assertDoesNotExist()
        ui.onNodeWithText("Ein anderer Agent, zum Beispiel Muse").performScrollTo().performClick()
        ui.onNodeWithText("Ein anderer Agent, zum Beispiel Muse").assertIsSelected()
        ui.onNodeWithText("Handy, Ordner „wurzel“").performScrollTo().assertIsOff()
        ui.onNodeWithText("Neue Rezepte schickt der Agent als Text im Chat.", substring = true).assertExists()
        ui.onNodeWithText("Handy, Ordner „wurzel“").performClick()
        ui.onNodeWithText("Handy, Ordner „wurzel“").assertIsOn()
        ui.onNodeWithText("Als Datei speichern").performScrollTo()
        ui.shot("einstellungen-agent")

        ui.onNodeWithText("Anleitung teilen").performClick()
        ui.waitForIdle()
        val shared = shadowOf(ui.activity).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        val text = shared.getStringExtra(Intent.EXTRA_TEXT)!!
        assertEquals(Intent.ACTION_SEND, shared.action)
        assertTrue("- **Kalender:** „Essen“\n- **Rezepte:** Handy, Ordner „wurzel“\n" in text)
        assertEquals(filled(app, "Essen", "Handy, Ordner „wurzel“"), text)

        ui.onNodeWithText("Kopieren").performClick()
        ui.waitForIdle()
        assertEquals(text, ui.activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())

        val file = File(FakeFolder.root, "agent.md").apply { writeText("x".repeat(50_000)) }
        ui.runOnUiThread { model.saveAgentGuide(DocumentsContract.buildDocumentUriUsingTree(folder, "agent.md")) }
        settle { file.length() < 50_000 && "Anleitung gespeichert." in model.messages }
        assertEquals(text, file.readText())

        ui.onNodeWithText("Die App selbst").performScrollTo().performClick()
        ui.onNodeWithText("Anleitung teilen").assertDoesNotExist()
        assertEquals(Agent.APP, Store(app).agent)
    }
}
