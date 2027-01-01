package de.stretch.einkaufsliste

import android.app.Application
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import de.stretch.einkaufsliste.core.Backup
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.FakeDav
import de.stretch.einkaufsliste.core.Login
import de.stretch.einkaufsliste.core.Mirror
import de.stretch.einkaufsliste.core.RecipeDraft
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Der Hauptstand auf dem Handy, mit und ohne Rezeptordner, und seine Kopien in den Clouds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MasterTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = Store(app)
    private val servers = mutableListOf<FakeDav>()
    private fun fake() = FakeDav().folder("Rezepte").also { servers += it }
    private fun settle(model: AppModel) = waitUntil { model.busy == 0 && !model.isCopying }
    private fun model() = AppModel(app, SavedStateHandle()).also { settle(it) }
    private fun AppModel.sync() { refreshAll(); settle(this) }
    private fun AppModel.read() = messages.toList().also { messages.clear() }
    private fun recipe(title: String, amount: Int = 1) = "# $title\n\n## Zutaten\n- $amount Zwiebel\n\n## Zubereitung\n1. Kochen."
    private fun FakeDav.names() = entries.filterValues { it.bytes != null }.keys.map { it.removePrefix("Rezepte/") }.toSet()
    private fun FakeDav.text(name: String) = entries["Rezepte/$name"]?.bytes?.decodeToString()
    private fun names(dir: File) = dir.walk().filter { it.isFile }.map { it.relativeTo(dir).path }.toSet()
    private val own get() = store.ownFolder
    private fun connect(source: Source, server: FakeDav, sync: Boolean = true) {
        store.save(source, CloudAccount(null, "${server.url}/dav/", Login("ich", "geheim"), folder = "Rezepte", folderName = "Rezepte"))
        if (sync) store.syncing += source
    }
    private fun folder(vararg files: Pair<String, String>) { store.folder = fakeFolder(File(app.cacheDir, "ordner"), *files) }
    private fun here(name: String) = File(FakeFolder.root, name)
    private fun put(name: String, bytes: ByteArray) = here(name).run { parentFile!!.mkdirs(); writeBytes(bytes) }
    private fun photo(size: Int, seed: Int = 1) = ByteArray(size) { (it * seed).toByte() }
    private fun AppModel.find(source: Source, title: String) = recipes(source).first { it.title == title }
    private fun AppModel.show(ref: RecipeRef) { opened = null; open(ref); waitUntil { opened != null }; settle(this) }

    @After fun ende() { servers.forEach { it.stop() }; AppModel.testMetered = null }

    @Test fun ohneOrdner() {
        val server = fake().file("Rezepte/Gulasch.md", recipe("Gulasch")).folder("Rezepte/Bilder").folder("Rezepte/Bilder/Gulasch").file("Rezepte/Bilder/Gulasch/01-fertig.webp", photo(50))
        connect(Source.SERVER, server, sync = false)
        store.saveLibrary(listOf(LibraryRecipe("a", recipe("Mein Curry"))))
        val model = model()
        model.prepareSync(Source.SERVER)
        waitUntil { model.syncPlan != null }
        settle(model)
        val plan = model.syncPlan!!.second
        assertEquals(listOf("Gulasch.md", "01-fertig.webp"), plan.downloads.map { it.from.name })
        assertEquals(listOf("Mein Curry.md"), plan.uploads.map { it.from.name })
        // Vor dem Ja ist nichts geschehen.
        assertFalse(own.exists())
        model.startSync(Source.SERVER)
        settle(model)
        assertEquals(listOf("Abgeglichen: 1 aus 127.0.0.1 geholt, 1 nach 127.0.0.1 hochgeladen.", "Fotos abgeglichen: 1 aus 127.0.0.1 geholt."), model.read())
        assertEquals(setOf("Gulasch.md", "Mein Curry.md", "Bilder/Gulasch/01-fertig.webp"), names(own))
        assertEquals(names(own), server.names())
        // Eingebaute Rezepte und Fotos gehen in keine Cloud. Für den Nutzer steht alles in der Bibliothek.
        val mine = setOf("Gulasch", "Mein Curry")
        assertEquals(mine, model.recipes(Source.LIBRARY).map { it.title }.filter { it in mine }.toSet())
        assertEquals(1, model.recipes(Source.LIBRARY).count { it.title == "Mein Curry" })
        assertEquals("Bibliothek", model.label(Source.LOCAL))
        assertNotNull(model.gallery(model.find(Source.LIBRARY, "Gulasch"))!!.cover)

        // Neu in der App, ohne Ordner: kommt von selbst in die Cloud.
        assertEquals(setOf(Source.LIBRARY), model.usualTargets)
        model.saveReview(RecipeDraft("Salat", Diet.VEGAN, "## Zutaten\n- 1 Gurke\n\n## Zubereitung\n1. Schneiden."), setOf(Source.LIBRARY))
        waitUntil { server.text("Salat.md") != null }
        settle(model)
        assertEquals(File(own, "Salat.md").readText(), server.text("Salat.md"))

        // Umbenennen in der App nimmt Datei und Foto-Ordner mit, hier und dort.
        model.show(model.find(Source.LIBRARY, "Gulasch"))
        model.saveRecipe(model.opened!!, recipe("Scharfes Gulasch", 2))
        settle(model)
        assertEquals(setOf("Scharfes Gulasch.md", "Mein Curry.md", "Salat.md", "Bilder/Scharfes Gulasch/01-fertig.webp"), names(own))
        assertEquals(names(own), server.names())
        assertEquals(recipe("Scharfes Gulasch", 2), server.text("Scharfes Gulasch.md"))
        assertNotNull(model.gallery(model.find(Source.LIBRARY, "Scharfes Gulasch")))

        // Nur in der Cloud gelöscht: kommt zurück.
        server.entries.remove("Rezepte/Salat.md")
        server.entries.remove("Rezepte/Bilder/Scharfes Gulasch/01-fertig.webp")
        model.sync()
        assertEquals(names(own), server.names())
        assertEquals(4, server.names().size)

        // In der App gelöscht: überall weg, samt Fotos, auch wenn das Rezept aus dem Reiter der Cloud geöffnet war.
        val ref = model.find(Source.SERVER, "Scharfes Gulasch")
        assertEquals("„Scharfes Gulasch“ samt Fotos löschen? Es verschwindet aus der Bibliothek und beim Abgleich auch bei 127.0.0.1. Google Drive und Nextcloud heben es noch im Papierkorb auf, andere Server vielleicht nicht.", model.trashQuestion(ref))
        model.trash(ref)
        settle(model)
        assertEquals(setOf("Mein Curry.md", "Salat.md"), names(own))
        assertEquals(names(own), server.names())

        // Getrennt: Beide Seiten behalten alles, und ab jetzt bekommt die Cloud nichts mehr.
        model.disconnect(Source.SERVER)
        model.sync()
        assertEquals(setOf("Mein Curry.md", "Salat.md"), names(own))
        assertEquals(names(own), server.names())
        assertEquals(1, model.recipes(Source.LIBRARY).count { it.title == "Salat" })
        model.trash(model.find(Source.LIBRARY, "Salat"))
        settle(model)
        assertEquals(setOf("Mein Curry.md"), names(own))
        assertEquals(setOf("Mein Curry.md", "Salat.md"), server.names())
    }

    @Test fun ordnerSpaeterGewaehlt() {
        val server = fake()
        connect(Source.SERVER, server)
        own.mkdirs()
        File(own, "Curry.md").writeText(recipe("Curry", 1))
        File(own, "Suppe.md").writeText(recipe("Suppe"))
        File(own, "Bilder/Suppe").mkdirs()
        File(own, "Bilder/Suppe/01-fertig.png").writeBytes(photo(80))
        val model = model()
        assertEquals(names(own), server.names())
        val tree = fakeFolder(File(app.cacheDir, "neu"), "Curry.md" to recipe("Curry", 9), "Auflauf.md" to recipe("Auflauf"))
        model.chooseFolder(tree)
        settle(model)
        // Alles ist im Ordner, und die andere Fassung ging nicht verloren.
        assertFalse(own.exists())
        assertEquals(setOf("Curry.md", "Suppe.md", "Auflauf.md", "Bilder/Suppe/01-fertig.png"), names(FakeFolder.root))
        assertEquals(recipe("Curry", 9), here("Curry.md").readText())
        assertEquals("Curry", model.clashes.single().title)
        assertEquals(recipe("Curry", 1), store.loadLibrary().single().text)
        // Neue Verbindung, also fragt die App wieder und löscht nichts.
        assertNotNull(model.syncPlan)
        model.startSync(Source.SERVER)
        settle(model)
        assertEquals(setOf("Curry.md", "Suppe.md", "Auflauf.md", "Bilder/Suppe/01-fertig.png"), server.names())
        model.clashes.first { it.place == "Bibliothek" }.let { model.settle(it, Mirror.Choice.BOTH) }
        settle(model)
        assertEquals(recipe("Curry (Bibliothek)", 1), here("Curry (Bibliothek).md").readText())
        assertEquals(emptyList<LibraryRecipe>(), store.loadLibrary())
        assertEquals(here("Curry (Bibliothek).md").readText(), server.text("Curry (Bibliothek).md"))
    }

    @Test fun fotosInAlleClouds() {
        val (first, second) = fake() to fake()
        connect(Source.MAILBOX, first)
        connect(Source.NEXTCLOUD, second)
        folder("Curry.md" to recipe("Curry"))
        put("Keto/Auflauf.md", recipe("Auflauf").toByteArray())
        // „Bilder“ liegt ganz oben, auch wenn das Rezept in einem Unterordner steht.
        put("Bilder/Auflauf/01-fertig.jpg", photo(100))
        put("Bilder/Auflauf/notiz.txt", photo(10))
        put("Bilder/Auflauf/roh.heic", photo(10))
        put("Alte Versionen/Curry.md", recipe("Curry", 5).toByteArray())
        second.folder("Rezepte/Alte Versionen").file("Rezepte/Alte Versionen/Alt.md", recipe("Alt"))
        second.folder("Rezepte/Bilder").folder("Rezepte/Bilder/Curry").file("Rezepte/Bilder/Curry/01-zutaten.webp", photo(70))
        val model = model()
        val photos = setOf("Bilder/Auflauf/01-fertig.jpg", "Bilder/Curry/01-zutaten.webp")
        assertEquals(photos + setOf("Curry.md", "Keto/Auflauf.md"), first.names())
        assertEquals(first.names() + "Alte Versionen/Alt.md", second.names())
        assertEquals(photos, names(here("Bilder")).filter { it.endsWith("g") || it.endsWith("p") }.map { "Bilder/$it" }.toSet())
        assertNotNull(model.gallery(model.find(Source.LOCAL, "Auflauf"))!!.cover)

        // Unter demselben Namen ersetzt: Die neue Fassung geht über das Handy in die andere Cloud und wird neu gezeigt.
        val before = model.gallery(model.find(Source.LOCAL, "Curry"))!!.pictures.single()
        first.file("Rezepte/Bilder/Curry/01-zutaten.webp", photo(90, 3), 1_790_000_900)
        model.sync()
        assertTrue(photo(90, 3).contentEquals(second.entries.getValue("Rezepte/Bilder/Curry/01-zutaten.webp").bytes!!))
        assertFalse(before == model.gallery(model.find(Source.LOCAL, "Curry"))!!.pictures.single())

        // Im Ordner gelöscht und umbenannt
        here("Bilder/Curry").deleteRecursively()
        here("Keto/Auflauf.md").renameTo(here("Keto/Pizza.md"))
        model.sync()
        for (server in listOf(first, second)) assertEquals(setOf("Curry.md", "Keto/Pizza.md", "Bilder/Pizza/01-fertig.jpg"), server.names() - "Alte Versionen/Alt.md")
        assertTrue(here("Alte Versionen/Curry.md").exists())
    }

    @Test fun unterwegsNurKleineFotos() {
        val server = fake().file("Rezepte/Curry.md", recipe("Curry")).folder("Rezepte/Bilder").folder("Rezepte/Bilder/Curry").folder("Rezepte/Bilder/Suppe")
            .file("Rezepte/Bilder/Curry/01-zutaten.webp", photo(1000)).file("Rezepte/Bilder/Curry/02-fertig.jpg", photo(400_000)).file("Rezepte/Bilder/Suppe/01-fertig.jpg", photo(400_000))
            .file("Rezepte/Bilder/Suppe/riesig.jpg", ByteArray((Mirror.BIGGEST + 1).toInt()))
        connect(Source.SERVER, server)
        AppModel.testMetered = true
        val model = model()
        assertTrue(File(own, "Bilder/Curry/01-zutaten.webp").exists())
        assertFalse(File(own, "Bilder/Curry/02-fertig.jpg").exists())
        val state = model.syncState(Source.SERVER)!!
        assertEquals(2, state.waiting.size)
        assertEquals(listOf("Suppe/riesig.jpg"), state.big)
        assertTrue("Größer als 10 MB, nicht kopiert: Suppe/riesig.jpg" in model.read())
        assertFalse(server.requests.any { "fertig.jpg" in it && it.startsWith("GET") || "riesig" in it && it.startsWith("GET") })
        // Der Platz ist schon da, beim Öffnen kommt das Foto.
        assertEquals(2, model.gallery(model.find(Source.LIBRARY, "Curry"))!!.pictures.size)
        model.show(model.find(Source.LIBRARY, "Curry"))
        waitUntil { File(own, "Bilder/Curry/02-fertig.jpg").exists() && model.syncState(Source.SERVER)!!.waiting.size == 1 }
        assertEquals(emptyList<String>(), model.read())
        // Im WLAN kommt der Rest, das zu große bleibt, wo es ist.
        AppModel.testMetered = false
        model.sync()
        assertTrue(File(own, "Bilder/Suppe/01-fertig.jpg").exists())
        assertFalse(File(own, "Bilder/Suppe/riesig.jpg").exists())
        assertNotNull(server.entries["Rezepte/Bilder/Suppe/riesig.jpg"])
        assertEquals(0, model.syncState(Source.SERVER)!!.waiting.size)
    }

    @Test fun konflikt() {
        val (first, second) = fake() to fake()
        connect(Source.MAILBOX, first)
        connect(Source.NEXTCLOUD, second)
        folder("Curry.md" to recipe("Curry"), "Suppe.md" to recipe("Suppe"), "Torte.md" to recipe("Torte"))
        val model = model()
        model.read()
        // Zwei Clouds ändern dasselbe Rezept verschieden.
        for (name in listOf("Curry", "Suppe", "Torte")) {
            first.file("Rezepte/$name.md", recipe(name, 5), 1_790_001_000)
            second.file("Rezepte/$name.md", recipe(name, 6), 1_790_001_000)
        }
        model.sync()
        assertEquals(listOf("Curry", "Suppe", "Torte"), model.clashes.map { it.title }.sorted())
        assertEquals(recipe("Curry", 5), here("Curry.md").readText())
        assertEquals(recipe("Curry", 6), second.text("Curry.md"))
        assertEquals(1, model.read().count { it.startsWith("Unterschiedliche Fassungen") })
        // Bekanntes meldet die App nicht jedes Mal wieder, es bleibt aber stehen.
        model.sync()
        assertEquals(emptyList<String>(), model.read())
        fun choose(title: String, choice: Mirror.Choice) { model.settle(model.clashes.first { it.title == title }, choice); settle(model) }
        choose("Curry", Mirror.Choice.HERE)
        choose("Suppe", Mirror.Choice.THERE)
        choose("Torte", Mirror.Choice.BOTH)
        assertEquals(emptyList<AppModel.Clash>(), model.clashes)
        for (server in listOf(first, second)) {
            assertEquals(recipe("Curry", 5), server.text("Curry.md"))
            assertEquals(recipe("Suppe", 6), server.text("Suppe.md"))
            assertEquals(recipe("Torte", 5), server.text("Torte.md"))
            assertEquals(4, server.names().size)
        }
        assertEquals(here("Torte (Nextcloud).md").readText(), first.text("Torte (Nextcloud).md"))
    }

    @Test fun offlineNachholen() {
        val server = fake()
        connect(Source.SERVER, server)
        folder("Curry.md" to recipe("Curry"), "Suppe.md" to recipe("Suppe"), "Torte.md" to recipe("Torte"))
        put("Bilder/Curry/01-fertig.jpg", photo(50))
        val model = model()
        server.extra = { _, _, _ -> 503 to "" }
        model.show(model.find(Source.LOCAL, "Curry"))
        model.saveRecipe(model.opened!!, recipe("Curry", 4))
        settle(model)
        model.trash(model.find(Source.LOCAL, "Suppe"))
        settle(model)
        put("Bilder/Curry/02-teller.jpg", photo(60))
        assertEquals("Serverfehler 503.", model.syncState(Source.SERVER)!!.problem)
        assertNotNull(model.gallery(model.find(Source.LOCAL, "Curry")))
        // Ein Neustart ändert daran nichts.
        val again = model()
        assertEquals(recipe("Curry"), server.text("Curry.md"))
        server.extra = { _, _, _ -> null }
        again.sync()
        assertNull(again.syncState(Source.SERVER)!!.problem)
        assertEquals(recipe("Curry", 4), server.text("Curry.md"))
        assertEquals(setOf("Curry.md", "Torte.md", "Bilder/Curry/01-fertig.jpg", "Bilder/Curry/02-teller.jpg"), server.names())
    }

    /** Ist auf einmal fast alles weg, war es eher ein Versehen. */
    @Test fun vielesFehlt() {
        val server = fake()
        connect(Source.SERVER, server)
        folder(*Array(6) { "Rezept $it.md" to recipe("Rezept $it") })
        val model = model()
        fun clear() = (1..5).forEach { here("Rezept $it.md").delete() }
        clear()
        model.sync()
        assertEquals(5, model.missingHere)
        assertEquals(6, server.names().size)
        model.restoreMissing()
        settle(model)
        assertEquals(0, model.missingHere)
        assertEquals(6, names(FakeFolder.root).size)
        clear()
        model.sync()
        model.deleteMissing()
        settle(model)
        assertEquals(setOf("Rezept 0.md"), server.names())
        assertEquals(0, model.missingHere)
    }

    /** Wer von 1.15 kommt, hat noch den alten Stand: Was damals auf einer Seite gelöscht wurde, löscht jetzt nichts. */
    @Test fun nachDemUpdate() {
        val server = fake().file("Rezepte/Curry.md", recipe("Curry")).file("Rezepte/Alt.md", recipe("Alt"))
        connect(Source.SERVER, server)
        folder("Curry.md" to recipe("Curry"))
        val link = """["Rezepte/%s.md",1790000000000,"content://x",1,"x",""]"""
        app.getSharedPreferences("einstellungen", 0).edit().putString("abgleich_stand_server", """{"curry":${link.format("Curry")},"alt":${link.format("Alt")}}""").commit()
        val model = model()
        assertEquals(setOf("Curry.md", "Alt.md"), names(FakeFolder.root))
        assertEquals(setOf("Curry.md", "Alt.md"), server.names())
        here("Alt.md").delete()
        model.sync()
        assertEquals(setOf("Curry.md"), server.names())
    }

    @Test fun backupMitFotos() {
        val server = fake()
        connect(Source.SERVER, server)
        own.mkdirs()
        File(own, "Curry.md").writeText(recipe("Curry"))
        File(own, "Bilder/Curry").mkdirs()
        File(own, "Bilder/Curry/01-fertig.webp").writeBytes(photo(40))
        val model = model()
        val file = File(app.cacheDir, "sicherung.zip")
        model.createBackup(Uri.fromFile(file), setOf(Backup.Part.RECIPES))
        settle(model)
        model.disconnect(Source.SERVER)
        own.deleteRecursively()
        val again = model()
        again.openBackup(Uri.fromFile(file))
        waitUntil { again.restoring != null }
        settle(again)
        again.restore(setOf(Backup.Part.RECIPES), false)
        settle(again)
        assertNotNull(again.gallery(again.find(Source.LIBRARY, "Curry")))
        assertTrue(photo(40).contentEquals(File(own, "Bilder/Curry/01-fertig.webp").readBytes()))
    }
}
