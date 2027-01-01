package de.stretch.einkaufsliste

import android.app.Application
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import de.stretch.einkaufsliste.core.CloudServer
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.FakeDav
import de.stretch.einkaufsliste.core.Login
import de.stretch.einkaufsliste.core.RecipeDraft
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.File

/** Eigene Server: anmelden, Ordner wählen, abgleichen, auch mehrere gleichzeitig. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val servers = mutableListOf<FakeDav>()
    private fun fake(base: String = "/dav") = FakeDav(base).also { servers += it }
    private fun model(saved: SavedStateHandle = SavedStateHandle()) = AppModel(app, saved).also { settle(it) }
    private fun settle(model: AppModel) = waitUntil { model.busy == 0 }
    private fun FakeDav.text(path: String) = entries[path]?.bytes?.decodeToString()
    private fun here(name: String) = File(FakeFolder.root, name).takeIf { it.exists() }?.readText()
    private fun recipe(amount: Int, name: String) = "Zutaten:\n- $amount $name\n\nZubereitung:\n1. Kochen."
    private fun account(server: FakeDav, product: String? = null) = CloudAccount(product, "${server.url}/dav/", Login("ich", "geheim"), folder = "Rezepte", folderName = "Rezepte")
    /** Alles auf einmal, damit keine Meldung zwischen zwei Prüfungen verloren geht */
    private fun AppModel.read() = messages.toList().also { messages.clear() }

    @After fun ende() = servers.forEach { it.stop() }

    @Test fun eigenerServer() {
        val server = fake().folder("Bilder").folder("Rezepte").folder("Rezepte/Keto").file("Rezepte/Keto/Gulasch.md", recipe(2, "Zwiebeln")).file("Rezepte/Notiz.txt", "Nur Text")
        val store = Store(app)
        store.folder = fakeFolder(File(app.cacheDir, "server"), "Curry.md" to recipe(1, "Zwiebel"))
        val model = model()
        model.startLogin(Source.SERVER)
        model.findServer("${server.url}/dav")
        waitUntil { model.login?.server != null }
        settle(model)
        model.signIn("ich", "falsch")
        waitUntil { model.login?.problem != null }
        settle(model)
        assertEquals("Benutzername oder Passwort stimmt nicht.", model.login?.problem)
        assertFalse(model.isLinked(Source.SERVER))

        model.signIn(" ich ", "geheim")
        waitUntil { model.browsing != null }
        settle(model)
        assertNull(model.login)
        assertEquals("127.0.0.1", model.label(Source.SERVER))
        // Der Ordner, nach dem es am ehesten aussieht, steht oben.
        assertEquals(listOf("Rezepte", "Bilder"), model.browsing!!.folders.map { it.name })
        assertFalse(model.connected(Source.SERVER))
        model.browse(Source.SERVER, "Bilder")
        settle(model)
        model.createFolder("Süßes & mehr")
        waitUntil { model.browsing?.path == "Bilder/Süßes & mehr" }
        settle(model)
        model.takeFolder(Source.SERVER, "Rezepte", "Rezepte")
        // Ordner und Cloud sind da, also fragt die App von selbst nach dem Abgleich.
        waitUntil { model.syncPlan != null }
        settle(model)
        val (source, plan) = model.syncPlan!!
        assertEquals(Source.SERVER, source)
        assertEquals(listOf("Gulasch.md"), plan.downloads.map { it.from.name })
        assertEquals(listOf("Curry.md"), plan.uploads.map { it.from.name })
        model.startSync(source)
        waitUntil { model.syncPlan == null }
        settle(model)
        assertEquals(listOf("Abgeglichen: 1 aus 127.0.0.1 geholt, 1 nach 127.0.0.1 hochgeladen."), model.read())
        assertEquals(recipe(2, "Zwiebeln"), here("Keto/Gulasch.md"))
        assertEquals(recipe(1, "Zwiebel"), server.text("Rezepte/Curry.md"))

        // Nach einem Neustart geht es ohne Rückfrage weiter; gelesen wird nur, was sich geändert hat.
        server.requests.clear()
        server.file("Rezepte/Keto/Gulasch.md", recipe(3, "Zwiebeln"), 1_790_000_500)
        val again = model()
        assertEquals(listOf("Abgeglichen: 1 aus 127.0.0.1 geholt."), again.read())
        assertEquals(recipe(3, "Zwiebeln"), here("Keto/Gulasch.md"))
        assertEquals(setOf("GET /dav/Rezepte/Keto/Gulasch.md"), server.requests.filter { it.startsWith("GET") }.toSet())

        // Ein neues Rezept landet im Ordner und von dort auf dem Server.
        assertEquals(setOf(Source.LOCAL), again.usualTargets)
        again.saveReview(RecipeDraft("Salat", Diet.VEGAN, "## Zutaten\n- 1 Gurke\n\n## Zubereitung\n1. Schneiden."), again.usualTargets)
        waitUntil { server.text("Rezepte/Salat.md") != null }
        settle(again)
        assertEquals(here("Salat.md"), server.text("Rezepte/Salat.md"))
        assertEquals(3, again.recipes(Source.SERVER).size)

        // Die Cloud ist eine Kopie: Gelöscht wird im Ordner und von dort auch auf dem Server.
        val salad = again.recipes(Source.SERVER).first { it.title == "Salat" }
        assertTrue(again.trashQuestion(salad).startsWith("„Salat“ löschen? Es verschwindet aus dem Rezeptordner und beim Abgleich auch bei 127.0.0.1."))
        again.trash(salad)
        waitUntil { server.text("Rezepte/Salat.md") == null }
        settle(again)
        assertNull(here("Salat.md"))

        again.disconnect(Source.SERVER)
        settle(again)
        assertNull(Store(app).account(Source.SERVER))
        assertEquals(emptySet<Source>(), Store(app).syncing)
        assertEquals(emptyList<RecipeRef>(), again.recipes(Source.SERVER))
    }

    @Test fun mehrereCloudsGleichzeitig() {
        val first = fake().folder("Rezepte").file("Rezepte/Gulasch.md", recipe(2, "Zwiebeln"))
        val second = fake().folder("Rezepte").file("Rezepte/Lasagne.md", recipe(500, "Nudelplatten"))
        val store = Store(app)
        store.folder = fakeFolder(File(app.cacheDir, "mehrere"), "Curry.md" to recipe(1, "Zwiebel"))
        store.save(Source.MAILBOX, account(first, "mailbox.org"))
        store.save(Source.NEXTCLOUD, account(second, "Nextcloud"))
        store.syncing = setOf(Source.MAILBOX, Source.NEXTCLOUD)
        val model = model()
        val all = setOf("Curry.md", "Gulasch.md", "Lasagne.md")
        // Was aus der zweiten Cloud kommt, bekommt auch die erste.
        assertEquals(listOf("Abgeglichen: 1 aus mailbox.org geholt, 2 nach mailbox.org hochgeladen, 1 aus Nextcloud geholt, 2 nach Nextcloud hochgeladen."), model.read())
        assertEquals(all, FakeFolder.root.list()!!.toSet())
        for (server in listOf(first, second)) assertEquals(all, server.entries.keys.filter { "/" in it }.map { it.substringAfter('/') }.toSet())
        assertEquals(1, model.allRecipes().count { it.title == "Lasagne" })
        model.refreshAll()
        settle(model)
        assertEquals(emptyList<String>(), model.read())

        // Eine Änderung in einer Cloud geht über das Handy in die andere, auch wenn sie dort zuletzt an der Reihe ist.
        second.file("Rezepte/Gulasch.md", recipe(4, "Zwiebeln"), 1_790_000_900)
        model.refreshAll()
        settle(model)
        assertEquals(listOf("Abgeglichen: 1 nach mailbox.org hochgeladen, 1 aus Nextcloud geholt."), model.read())
        assertEquals(recipe(4, "Zwiebeln"), first.text("Rezepte/Gulasch.md"))
        assertEquals(recipe(4, "Zwiebeln"), here("Gulasch.md"))

        // In beiden verschieden geändert: Die zweite Fassung bleibt, wo sie ist, und die App sagt es.
        first.file("Rezepte/Curry.md", recipe(5, "Zwiebeln"), 1_790_001_000)
        second.file("Rezepte/Curry.md", recipe(6, "Zwiebeln"), 1_790_001_000)
        model.refreshAll()
        settle(model)
        assertEquals(listOf("Abgeglichen: 1 aus mailbox.org geholt.", "Unterschiedliche Fassungen, nichts überschrieben: Curry.md"), model.read())
        assertEquals(recipe(5, "Zwiebeln"), first.text("Rezepte/Curry.md"))
        assertEquals(recipe(6, "Zwiebeln"), second.text("Rezepte/Curry.md"))

        // Fällt eine aus, läuft die andere weiter.
        first.stop()
        second.file("Rezepte/Suppe.md", recipe(1, "Kürbis"), 1_790_002_000)
        model.refreshAll()
        settle(model)
        assertEquals(listOf("Abgeglichen: 1 aus Nextcloud geholt.", "mailbox.org: Keine Verbindung zum Internet oder zum Server."), model.read())
        assertEquals(recipe(1, "Kürbis"), here("Suppe.md"))
        assertTrue(model.recipes(Source.MAILBOX).isNotEmpty())
    }

    @Test fun ohneOrdnerAufDemHandy() {
        val server = fake().folder("Rezepte").file("Rezepte/Gulasch.md", recipe(2, "Zwiebeln"))
        Store(app).save(Source.SERVER, account(server))
        val model = model()
        assertEquals(listOf("Gulasch"), model.recipes(Source.SERVER).map { it.title })
        assertNull(model.syncPlan)
        model.open(model.recipes(Source.SERVER).single())
        waitUntil { model.opened != null }
        settle(model)
        // Jemand anderes hat inzwischen gespeichert, das wird nicht überschrieben.
        server.file("Rezepte/Gulasch.md", recipe(7, "Zwiebeln"), 1_790_000_700)
        model.saveRecipe(model.opened!!, recipe(3, "Zwiebeln"))
        settle(model)
        assertEquals(emptyList<String>(), model.read())
        assertEquals("„Gulasch“ wurde bei 127.0.0.1 geändert, seit du es hier geöffnet hast. Wenn du überschreibst, geht diese Änderung verloren.", model.overwriting?.question)
        assertEquals(recipe(7, "Zwiebeln"), server.text("Rezepte/Gulasch.md"))
        // Auch wenn die App die Dateiliste inzwischen neu geladen hat, zählt der Stand, aus dem der offene Text stammt.
        model.keepOther()
        model.refresh(Source.SERVER)
        settle(model)
        model.saveRecipe(model.opened!!, recipe(3, "Zwiebeln"))
        settle(model)
        val warning = model.overwriting!!
        // Ändert sich die Datei nach der Warnung noch einmal, gilt die Bestätigung dafür nicht.
        server.file("Rezepte/Gulasch.md", recipe(8, "Zwiebeln"), 1_790_000_800)
        model.saveRecipe(warning.open, warning.text, warning)
        settle(model)
        assertEquals(recipe(8, "Zwiebeln"), server.text("Rezepte/Gulasch.md"))
        model.saveRecipe(warning.open, warning.text, model.overwriting)
        settle(model)
        assertEquals(listOf("Gespeichert."), model.read())
        assertEquals(recipe(3, "Zwiebeln"), server.text("Rezepte/Gulasch.md"))
        // Dort gelöscht: Auch das Anlegen braucht eine Bestätigung.
        model.open(model.recipes(Source.SERVER).single())
        waitUntil { model.opened != null }
        settle(model)
        server.entries.remove("Rezepte/Gulasch.md")
        model.saveRecipe(model.opened!!, recipe(4, "Zwiebeln"))
        settle(model)
        assertNull(server.text("Rezepte/Gulasch.md"))
        assertEquals("Neu anlegen", model.overwriting?.button)
        model.overwriting!!.let { model.saveRecipe(it.open, it.text, it) }
        settle(model)
        assertEquals(listOf("Gespeichert."), model.read())
        assertEquals(recipe(4, "Zwiebeln"), server.text("Rezepte/Gulasch.md"))
        server.file("Rezepte/Gulasch.md", recipe(7, "Zwiebeln"), 1_790_000_900)
        model.refresh(Source.SERVER)
        settle(model)
        model.open(model.recipes(Source.SERVER).single())
        waitUntil { model.opened?.recipe?.ingredients?.first()?.amount == 7.0 }
        settle(model)
        model.saveRecipe(model.opened!!, recipe(3, "Zwiebeln"))
        waitUntil { model.opened == null }
        settle(model)
        assertEquals(listOf("Gespeichert."), model.read())
        assertEquals(recipe(3, "Zwiebeln"), server.text("Rezepte/Gulasch.md"))
        assertEquals("3 Zwiebeln", model.recipes(Source.SERVER).single().let { model.open(it); waitUntil { model.opened != null }; model.opened!!.recipe.ingredients.first().toString() })
    }

    /** Lehnt der Server die Anmeldung ab, bleibt die Verbindung trotzdem gespeichert, und niemand muss sich neu verbinden. */
    @Test fun anmeldungAbgelehnt() {
        val server = fake("/servlet/webdav.infostore").folder("Rezepte").file("Rezepte/Gulasch.md", recipe(2, "Zwiebeln"))
        for (n in 1..8) server.folder("Rezepte/$n").file("Rezepte/$n/Curry $n.md", recipe(n, "Zwiebeln"))
        server.oneRequestPerConnection = true
        val account = CloudAccount("mailbox.org", "${server.url}/servlet/webdav.infostore/", Login("ich", " ge\"heim ä€"), folder = "Rezepte", folderName = "Rezepte")
        server.password = account.login.password
        Store(app).save(Source.MAILBOX, account)
        assertEquals(account, Store(app).account(Source.MAILBOX))
        // Viele Dateien gleichzeitig, bei jedem Start von vorn
        repeat(5) {
            val model = model()
            assertEquals(emptyList<String>(), model.read())
            assertEquals(9, model.recipes(Source.MAILBOX).size)
            store().saveTexts(Source.MAILBOX, emptyMap())
        }
        // Eine kurze Störung fällt nicht auf.
        server.hiccups.set(1)
        assertEquals(emptyList<String>(), model().read())
        // Eine längere führt zu einer Meldung, danach geht es von selbst weiter.
        server.password = "anders"
        val model = model()
        val text = model.read().single()
        assertTrue(text, text.startsWith("mailbox.org: Der Server hat die Anmeldung gerade abgelehnt.") && "neu verbinden" !in text)
        assertEquals(account, Store(app).account(Source.MAILBOX))
        server.password = account.login.password
        model.refreshAll()
        settle(model)
        assertEquals(emptyList<String>(), model.read())
        assertEquals(9, model.recipes(Source.MAILBOX).size)
    }
    private fun store() = Store(app)

    /** Mit Abgleich kommt „Speichern“ im Ordner auch in der Cloud an. Also darf es dort ebenfalls nichts ohne Warnung ersetzen. */
    @Test fun speichernMitAbgleich() {
        val server = fake().folder("Rezepte").file("Rezepte/Curry.md", recipe(1, "Zwiebel"))
        val store = Store(app)
        store.folder = fakeFolder(File(app.cacheDir, "speichern"), "Curry.md" to recipe(1, "Zwiebel"))
        store.save(Source.SERVER, account(server))
        store.syncing = setOf(Source.SERVER)
        val model = model()
        model.read()
        fun open() { model.open(model.recipes(Source.LOCAL).single()); waitUntil { model.opened != null }; settle(model) }
        // Während das Rezept offen ist, holt der Abgleich eine neue Fassung in den Ordner.
        open()
        server.file("Rezepte/Curry.md", recipe(5, "Zwiebel"), 1_790_000_500)
        model.refreshAll()
        settle(model)
        assertEquals(recipe(5, "Zwiebel"), here("Curry.md"))
        model.saveRecipe(model.opened!!, recipe(2, "Zwiebel"))
        settle(model)
        assertTrue(model.overwriting!!.question.startsWith("„Curry“ wurde im Rezeptordner geändert"))
        assertEquals(recipe(5, "Zwiebel"), here("Curry.md"))
        assertEquals(recipe(5, "Zwiebel"), server.text("Rezepte/Curry.md"))
        model.keepOther()

        // Beide Seiten geändert: Der Abgleich lässt beide stehen, und das nächste Speichern fragt.
        open()
        server.file("Rezepte/Curry.md", recipe(6, "Zwiebel"), 1_790_000_600)
        model.read()
        model.saveRecipe(model.opened!!, recipe(2, "Zwiebel"))
        settle(model)
        assertTrue("Unterschiedliche Fassungen, nichts überschrieben: Curry.md" in model.read())
        assertEquals(recipe(6, "Zwiebel"), server.text("Rezepte/Curry.md"))
        open()
        model.saveRecipe(model.opened!!, recipe(3, "Zwiebel"))
        settle(model)
        assertTrue(model.overwriting!!.question.startsWith("Bei 127.0.0.1 liegt eine andere Fassung von „Curry“."))
        assertEquals(recipe(6, "Zwiebel"), server.text("Rezepte/Curry.md"))
        assertEquals(recipe(2, "Zwiebel"), here("Curry.md"))
        model.overwriting!!.let { model.saveRecipe(it.open, it.text, it) }
        settle(model)
        assertEquals(recipe(3, "Zwiebel"), here("Curry.md"))
        assertEquals(recipe(3, "Zwiebel"), server.text("Rezepte/Curry.md"))
    }

    @Test fun nextcloudImBrowser() {
        val server = fake("/remote.php/dav/files/ich").folder("Rezepte").file("Rezepte/Gulasch.md", recipe(2, "Zwiebeln"))
        var allowed = false
        var revoked = false
        server.extra = { method, path, _ ->
            when (path) {
                "/status.php" -> 200 to """{"installed":true,"maintenance":false,"productname":"Meine Cloud"}"""
                "/index.php/login/v2" -> 200 to """{"poll":{"token":"T","endpoint":"${server.url}/login/v2/poll"},"login":"${server.url}/login/v2/flow/abc"}"""
                "/login/v2/poll" -> if (allowed) 200 to """{"server":"${server.url}","loginName":"ich","appPassword":"geheim"}""" else 404 to "[]"
                "/ocs/v2.php/cloud/user" -> 200 to """{"ocs":{"data":{"id":"ich"}}}"""
                "/ocs/v2.php/core/apppassword" -> { revoked = method == "DELETE"; 200 to "{}" }
                else -> null
            }
        }
        val saved = SavedStateHandle()
        val model = model(saved)
        model.startLogin(Source.NEXTCLOUD)
        model.findServer(server.url)
        waitUntil { model.login?.pending != null }
        settle(model)
        runBlocking { model.checkLogin() }
        assertFalse(model.isLinked(Source.NEXTCLOUD))

        // Android hat die App beendet, während der Browser offen war.
        val again = model(saved)
        assertEquals("${server.url}/login/v2/flow/abc", again.login!!.pending!!.page)
        allowed = true
        val check = Thread { runBlocking { again.checkLogin() } }.apply { start() }
        waitUntil { !check.isAlive && again.browsing != null }
        settle(again)
        assertNull(again.login)
        assertEquals("Meine Cloud", again.label(Source.NEXTCLOUD))
        again.takeFolder(Source.NEXTCLOUD, "Rezepte", "Rezepte")
        waitUntil { again.recipes(Source.NEXTCLOUD).isNotEmpty() }
        settle(again)
        again.disconnect(Source.NEXTCLOUD)
        waitUntil { revoked }
        settle(again)
        assertFalse(again.isLinked(Source.NEXTCLOUD))
    }

    /** Ohne Namen im Konto heißt der persönliche Ordner bei mailbox.org ".. ..". Die Auswahl muss trotzdem dort beginnen, denn eine Ebene höher darf niemand etwas anlegen. */
    @Test fun mailboxOhneNamen() {
        val server = fake("/servlet/webdav.infostore").folder("Public infostore").folder("Userstore").folder("Userstore/.. ..").folder("Userstore/.. ../Fotos")
        Store(app).save(Source.MAILBOX, CloudAccount("mailbox.org", "${server.url}/servlet/webdav.infostore/", Login("ich", "geheim")))
        val model = model()
        model.browse(Source.MAILBOX)
        waitUntil { model.browsing != null }
        settle(model)
        assertEquals("Userstore/.. ..", model.browsing!!.path)
        assertEquals(listOf("Fotos"), model.browsing!!.folders.map { it.name })
        model.createFolder("Rezepte")
        waitUntil { model.browsing?.path == "Userstore/.. ../Rezepte" }
        settle(model)
        server.file("Userstore/.. ../Rezepte/Gulasch.md", recipe(2, "Zwiebeln"))
        model.takeFolder(Source.MAILBOX, model.browsing!!.path!!, "Rezepte")
        waitUntil { model.recipes(Source.MAILBOX).isNotEmpty() }
        settle(model)
        assertEquals(listOf("Gulasch"), model.recipes(Source.MAILBOX).map { it.title })
    }

    @Test fun mailboxOhneAdresse() {
        val model = model()
        model.startLogin(Source.MAILBOX)
        assertEquals(CloudServer.mailbox, model.login?.server)
        model.endLogin()
        // Wer die Adresse bei einem anderen Eintrag tippt, landet trotzdem richtig.
        model.startLogin(Source.NEXTCLOUD)
        model.findServer("office.mailbox.org")
        waitUntil { model.login?.server != null }
        settle(model)
        assertEquals(Source.MAILBOX, model.login?.source)
    }
}

/** Dasselbe mit der Oberfläche */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class CloudScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun verbinden() {
        val server = FakeDav().folder("Rezepte").file("Rezepte/Gulasch.md", "Zutaten:\n- 2 Zwiebeln")
        try {
            val model = ViewModelProvider(ui.activity)[AppModel::class.java]
            ui.onNodeWithText("Rezepte").performClick()
            ui.onNodeWithText("Cloud").performClick()
            // Beim Laden sind die Knöpfe gesperrt.
            ui.waitUntil(10_000) { ui.waitForIdle(); model.busy == 0 }
            ui.shot("cloud")
            ui.onNodeWithContentDescription("mailbox.org verbinden").performClick()
            ui.onNodeWithText("Anwendungspasswort").assertExists()
            ui.onNodeWithText("„WebDAV-Client“", substring = true).assertExists()
            ui.onNodeWithText("Abbrechen").performClick()
            ui.onNodeWithContentDescription("Eigener Server verbinden").performScrollTo().performClick()
            ui.onNode(hasSetTextAction()).performTextInput("${server.url}/dav")
            ui.onNodeWithText("Weiter").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.login?.server != null }
            ui.onNode(hasSetTextAction() and hasText("Benutzername")).performTextInput("ich")
            ui.onNode(hasSetTextAction() and hasText("Passwort")).performTextInput("geheim")
            ui.onNodeWithText("Anmelden").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.browsing != null && model.busy == 0 }
            ui.onNode(hasText("Rezepte") and hasAnyAncestor(isDialog())).performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.browsing?.path == "Rezepte" && model.busy == 0 }
            ui.onNodeWithText("Diesen nehmen").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.recipes(Source.SERVER).isNotEmpty() && model.busy == 0 }
            // Auch ohne Rezeptordner auf dem Handy fragt die App nach dem Abgleich.
            ui.onNodeWithText("Mit der App abgleichen?").assertIsDisplayed()
            ui.shot("abgleich-frage")
            ui.onNodeWithText("Nein").performClick()
            // Der Reiter „Cloud“ ist jetzt der Server selbst.
            ui.onNodeWithText("Cloud").assertDoesNotExist()
            ui.onNodeWithText("127.0.0.1").assertIsDisplayed()
            ui.onNodeWithText("Gulasch").assertIsDisplayed()
            ui.shot("cloud-rezepte")
            // Hat jemand das Rezept auf dem Server geändert, während es hier offen ist, warnt die App vor dem Speichern.
            ui.onNodeWithText("Gulasch").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.opened != null && model.busy == 0 }
            ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Rezept bearbeiten"))
            ui.onNodeWithText("Rezept bearbeiten").performClick()
            ui.onNode(hasSetTextAction()).performTextReplacement("Zutaten:\n- 3 Zwiebeln")
            server.file("Rezepte/Gulasch.md", "Zutaten:\n- 7 Zwiebeln", 1_790_000_500)
            ui.onNodeWithText("Speichern").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.overwriting != null && model.busy == 0 }
            ui.onNodeWithText("Achtung: inzwischen geändert").assertIsDisplayed()
            ui.shot("speichern-warnung")
            // Abbrechen lässt beides, wie es ist: die Datei dort und den Text hier.
            ui.onNode(hasText("Abbrechen") and hasAnyAncestor(isDialog())).performClick()
            assertEquals("Zutaten:\n- 7 Zwiebeln", server.entries.getValue("Rezepte/Gulasch.md").bytes!!.decodeToString())
            ui.onNode(hasSetTextAction()).assert(hasText("Zutaten:\n- 3 Zwiebeln"))
            ui.onNodeWithText("Speichern").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.overwriting != null && model.busy == 0 }
            ui.onNodeWithText("Überschreiben").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.opened == null && model.busy == 0 }
            assertEquals("Zutaten:\n- 3 Zwiebeln", server.entries.getValue("Rezepte/Gulasch.md").bytes!!.decodeToString())
            // Die Meldung unten verdeckt sonst den Knopf zum Trennen.
            ui.waitUntil(10_000) { ui.waitForIdle(); model.messages.isEmpty() }
            ui.onNodeWithContentDescription("Einstellungen").performClick()
            ui.onNodeWithText("Ordner „Rezepte“, wird nicht abgeglichen").assertExists()
            ui.onNodeWithText("Abgleichen").performScrollTo().performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.syncPlan != null && model.busy == 0 }
            ui.onNode(hasText("Abgleichen") and hasAnyAncestor(isDialog())).performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); Source.SERVER in model.syncing && model.busy == 0 && !model.isCopying }
            ui.onNodeWithText("Zuletzt abgeglichen", substring = true).assertExists()
            // Hier und dort verschieden geändert: Der Hinweis führt zur Auswahl.
            val own = File(ui.activity.filesDir, "rezeptordner/Gulasch.md")
            own.writeText("Zutaten:\n- 1 Knoblauch")
            server.file("Rezepte/Gulasch.md", "Zutaten:\n- 9 Zwiebeln", 1_790_000_900)
            ui.waitUntil(10_000) { ui.waitForIdle(); model.messages.isEmpty() }
            ui.onNodeWithText("Jetzt abgleichen").performScrollTo().performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.clashes.size == 1 && model.busy == 0 && !model.isCopying }
            ui.onNodeWithText("Eine Datei gibt es in zwei verschiedenen Fassungen.").assertExists()
            ui.shot("abgleich-stand")
            ui.onNodeWithText("Ansehen").performScrollTo().performClick()
            ui.onNodeWithText("- 1 Knoblauch").assertExists()
            ui.onNodeWithText("- 9 Zwiebeln").assertExists()
            ui.shot("konflikt")
            ui.onNodeWithText("Fassung aus 127.0.0.1 nehmen").performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); model.clashes.isEmpty() && model.busy == 0 && !model.isCopying }
            assertEquals("Zutaten:\n- 9 Zwiebeln", own.readText())
            ui.waitUntil(10_000) { ui.waitForIdle(); model.messages.isEmpty() }
            ui.onNodeWithContentDescription("127.0.0.1 trennen").performScrollTo().performClick()
            ui.waitUntil(10_000) { ui.waitForIdle(); !model.isLinked(Source.SERVER) }
        } finally {
            server.stop()
        }
    }
}
