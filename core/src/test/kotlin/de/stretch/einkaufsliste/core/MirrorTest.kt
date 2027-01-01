package de.stretch.einkaufsliste.core

import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Der Hauptstand und eine oder zwei Clouds: was wohin kopiert, umbenannt und gelöscht wird. */
class MirrorTest {
    private val dir = createTempDirectory("haupt").toFile()
    private val servers = mutableListOf<FakeDav>()
    @AfterTest fun ende() { servers.forEach { it.stop() }; dir.deleteRecursively() }

    private inner class Folder : Master {
        fun entry(f: File) = f.relativeTo(dir).invariantSeparatorsPath.let { Sync.Entry(it, f.name, f.lastModified(), path = it.substringBeforeLast('/', ""), size = f.length()) }
        fun list() = dir.walk().filter { it.isFile }.map(::entry).toList()
        override fun read(file: Sync.Entry) = File(dir, file.id).readBytes()
        override fun create(path: String, name: String, bytes: ByteArray) = File(File(dir, path), name).let { f -> f.parentFile.mkdirs(); check(!f.exists()); f.writeBytes(bytes); entry(f) }
        override fun write(file: Sync.Entry, bytes: ByteArray) = File(dir, file.id).let { it.writeBytes(bytes); entry(it) }
        override fun rename(file: Sync.Entry, name: String) = File(dir, file.id).let { f -> val to = File(f.parentFile, name); check(!to.exists() && f.renameTo(to)); entry(to) }
        override fun renamePictures(folder: String, name: String) { check(File(dir, "Bilder").listFiles()!!.first { it.name.equals(folder, true) }.renameTo(File(dir, "Bilder/$name"))) }
        override fun pictures() = list().filter { it.isPicture }
    }

    private inner class Side(val dav: FakeDav) {
        var state = Mirror.State()
        private var lost = true
        /** Ein ganzer Abgleich, jedes Mal mit dem gespeicherten Stand von vorn wie nach einem Neustart */
        fun sync(small: Boolean = false, delete: Boolean = false, change: (Mirror) -> Unit = {}): Mirror.Result {
            val mirror = mirror()
            try {
                val result = mirror.recipes(delete)
                change(mirror)
                val conflicts = result.conflicts
                mirror.pictures(result, delete).forEach { mirror.run(it, result, small) }
                result.conflicts += conflicts
                lost = false
                return result
            } finally { if (mirror.state.links.isNotEmpty() && !lost) mirror.state = mirror.state.copy(time = 1); state = Mirror.State.fromJson(org.json.JSONObject(mirror.state.toJson().toString())) }
        }
        fun mirror() = Folder().let { m -> Dav(Net(Login("ich", "geheim")), dav.url + "/dav/").let { Mirror(m, it, "Rezepte", state, it.files("Rezepte"), m.list()) } }
        fun settle(choice: Mirror.Choice) = mirror().let { m -> val r = m.recipes(); val p = m.pictures(Mirror.Result().also { r.conflicts += it.conflicts }); m.settle(r.conflicts.single(), choice, "Server"); state = m.state; p }
        fun all() = dav.entries.filterKeys { it != "Rezepte" }.filterValues { it.bytes != null }.map { (k, e) -> k.removePrefix("Rezepte/") to e.bytes!!.decodeToString() }.toMap()
        fun put(path: String, text: String, changed: Long = 1_790_000_100) {
            path.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }.forEach { dav.folder("Rezepte/$it") }
            dav.file("Rezepte/$path", text, changed)
        }
    }

    private fun side() = Side(FakeDav().folder("Rezepte").also { servers += it })
    private fun here() = Folder().list().associate { it.id to File(dir, it.id).readText() }
    private fun put(path: String, text: String) = File(dir, path).run { parentFile.mkdirs(); writeText(text); setLastModified(lastModified() + 2000 * ++clock) }
    private var clock = 0
    private fun Mirror.Result.numbers() = listOf(down, up, renamed, trashed)
    private val nothing = listOf(0, 0, 0, 0)

    @Test fun hauptstandInDieCloud() {
        val s = side()
        put("Curry.md", "1")
        put("Keto/Gulasch.md", "2")
        put("Bilder/Curry/01-fertig.webp", "foto")
        put("Bilder/Curry/notiz.txt", "kein Foto")
        assertEquals(3, s.sync().up)
        assertEquals(mapOf("Curry.md" to "1", "Keto/Gulasch.md" to "2", "Bilder/Curry/01-fertig.webp" to "foto"), s.all())
        assertEquals(nothing, s.sync().numbers())
        put("Curry.md", "1b")
        put("Bilder/Curry/01-fertig.webp", "neues")
        put("Bilder/Curry/02-teller.jpg", "zwei")
        assertEquals(listOf(0, 3, 0, 0), s.sync().numbers())
        assertEquals("1b" to "neues", s.all().let { it["Curry.md"] to it["Bilder/Curry/01-fertig.webp"] })
        assertEquals("zwei", s.all()["Bilder/Curry/02-teller.jpg"])
    }

    /** Was in der einen Cloud neu oder geändert ist, kommt über den Hauptstand in die andere. */
    @Test fun vonEinerCloudInDieAndere() {
        val (a, b) = side() to side()
        put("Curry.md", "1")
        listOf(a, b).forEach { it.sync() }
        a.put("Suppe.md", "neu")
        a.put("Bilder/Suppe/01-fertig.webp", "foto")
        a.put("Curry.md", "2")
        assertEquals(listOf(3, 0, 0, 0), a.sync().numbers())
        assertEquals(mapOf("Curry.md" to "2", "Suppe.md" to "neu", "Bilder/Suppe/01-fertig.webp" to "foto"), here())
        assertEquals(listOf(0, 3, 0, 0), b.sync().numbers())
        assertEquals(here(), b.all())
        // Dasselbe Foto ersetzt, unter demselben Namen
        b.put("Bilder/Suppe/01-fertig.webp", "foto2", 1_790_000_500)
        b.sync()
        a.sync()
        assertEquals("foto2", here()["Bilder/Suppe/01-fertig.webp"])
        assertEquals(here(), a.all())
    }

    @Test fun umbenennen() {
        for (canMove in listOf(true, false)) {
            val (a, b) = side() to side()
            b.dav.canMove = canMove
            put("Curry.md", "Curry $canMove")
            put("Bilder/Curry/01-fertig.webp", "foto")
            put("Bilder/Curry/02-topf.jpg", "topf")
            listOf(a, b).forEach { it.sync() }
            check(File(dir, "Curry.md").renameTo(File(dir, "Thai-Curry.md")) && File(dir, "Bilder/Curry").renameTo(File(dir, "Bilder/Thai-Curry")))
            a.dav.requests.clear()
            assertEquals(listOf(0, 0, 2, 0), a.sync().numbers())
            assertEquals(0, a.dav.requests.count { it.startsWith("PUT") || it.startsWith("DELETE") })
            assertEquals(here(), a.all())
            // Kann ein Server nicht umbenennen, wird dort neu hochgeladen und das Alte gelöscht.
            repeat(2) { b.sync() }
            assertEquals(here(), b.all())
            assertEquals(nothing, a.sync().numbers())

            // In einer Cloud umbenannt: Der Inhalt ist derselbe, also gibt es das Rezept danach nicht doppelt.
            a.dav.entries.toMap().forEach { (k, e) -> if ("Thai-Curry" in k) { a.dav.entries.remove(k); a.dav.entries[k.replace("Thai-Curry", "Rotes Curry")] = e } }
            a.sync()
            assertEquals(mapOf("Rotes Curry.md" to "Curry $canMove", "Bilder/Rotes Curry/01-fertig.webp" to "foto", "Bilder/Rotes Curry/02-topf.jpg" to "topf"), here())
            repeat(2) { b.sync() }
            assertEquals(here(), b.all())
            dir.listFiles()!!.forEach { it.deleteRecursively() }
        }
    }

    /** "Feta_Muffins" und "Feta Muffins" sind dasselbe Rezept, trotzdem soll der neue Name ankommen. */
    @Test fun nurAndersGeschrieben() {
        val s = side()
        put("Feta_Muffins.md", "1")
        s.sync()
        File(dir, "Feta_Muffins.md").renameTo(File(dir, "Feta Muffins.md"))
        s.sync()
        assertEquals(mapOf("Feta Muffins.md" to "1"), s.all())
        assertEquals(nothing, s.sync().numbers())
    }

    @Test fun loeschen() {
        val (a, b) = side() to side()
        for (n in 1..9) put("Rezept $n.md", "$n")
        put("Bilder/Rezept 1/1.webp", "foto")
        listOf(a, b).forEach { it.sync() }
        // Nur in einer Cloud gelöscht: Es kommt zurück, und die andere merkt davon nichts.
        listOf("Rezept 1.md", "Bilder/Rezept 1/1.webp").forEach { a.dav.entries.remove("Rezepte/$it") }
        assertEquals(listOf(0, 2, 0, 0), a.sync().numbers())
        assertEquals(here(), a.all())
        assertEquals(nothing, b.sync().numbers())
        // Im Hauptstand gelöscht: überall weg, auch beim Foto.
        File(dir, "Rezept 1.md").delete()
        File(dir, "Bilder").deleteRecursively()
        assertEquals(listOf(0, 0, 0, 2), a.sync().numbers())
        // Inzwischen hat jemand die andere Cloud geändert: Das geht nicht still verloren.
        b.put("Rezept 1.md", "1 neu")
        val r = b.sync()
        assertEquals(1, r.trashed)
        assertEquals(listOf<Sync.Entry?>(null), r.conflicts.map { it.local })
        assertEquals("1 neu", b.all()["Rezept 1.md"])
        b.settle(Mirror.Choice.HERE)
        assertEquals(here(), b.all())
        repeat(2) { assertEquals(nothing, a.sync().numbers()) }

        // Ist auf einmal fast alles weg, fehlt eher der Speicher: Die App löscht nichts, bis der Nutzer zustimmt.
        dir.listFiles()!!.drop(1).forEach { it.delete() }
        val before = a.all()
        a.sync().let { assertEquals(7 to 0, it.held to it.trashed) }
        assertEquals(before, a.all())
        assertEquals(7, a.sync(delete = true).trashed)
        assertEquals(here(), a.all())
    }

    @Test fun konflikt() {
        fun start(): Side = side().also { s ->
            dir.listFiles()!!.forEach { it.deleteRecursively() }
            put("Curry.md", "alt"); s.sync()
            put("Curry.md", "Handy"); s.put("Curry.md", "Server", 1_790_000_900)
            repeat(2) { s.sync().let { assertEquals(nothing to listOf("Curry.md"), it.numbers() to it.conflicts.map { c -> c.cloud.name }) } }
            assertEquals("Handy" to "Server", here()["Curry.md"] to s.all()["Curry.md"])
        }
        start().let { s -> s.settle(Mirror.Choice.HERE); assertEquals(mapOf("Curry.md" to "Handy"), s.all()); assertEquals(s.all(), here()); assertEquals(nothing, s.sync().numbers()) }
        start().let { s -> s.settle(Mirror.Choice.THERE); assertEquals(mapOf("Curry.md" to "Server"), here()); assertEquals(s.all(), here()); assertEquals(nothing, s.sync().numbers()) }
        start().let { s -> s.settle(Mirror.Choice.BOTH); s.sync(); assertEquals(mapOf("Curry.md" to "Handy", "Curry (Server).md" to "Server"), here()); assertEquals(here(), s.all()); assertEquals(emptyList(), s.sync().conflicts) }
        // Auf beiden Seiten gleich geändert ist kein Konflikt.
        start().let { s -> put("Curry.md", "Server"); assertEquals(emptyList(), s.sync().conflicts) }
    }

    /** Zwei Clouds mit verschiedenen Änderungen: Jede behält ihre, und die App sagt es. */
    @Test fun konfliktZwischenZweiClouds() {
        val (a, b) = side() to side()
        put("Curry.md", "alt")
        put("Bilder/Curry/1.jpg", "alt")
        listOf(a, b).forEach { it.sync() }
        for ((s, text) in listOf(a to "A", b to "BB")) { s.put("Curry.md", text); s.put("Bilder/Curry/1.jpg", text) }
        a.sync()
        assertEquals(2, b.sync().conflicts.size)
        assertEquals(mapOf("Curry.md" to "A", "Bilder/Curry/1.jpg" to "A"), a.all())
        assertEquals(mapOf("Curry.md" to "BB", "Bilder/Curry/1.jpg" to "BB"), b.all())
    }

    /** Beim ersten Verbinden fehlt auf jeder Seite etwas: Es wird ergänzt, nicht gelöscht. */
    @Test fun erstesVerbinden() {
        val s = side()
        put("Curry.md", "1"); put("Salat.md", "Handy"); put("Gleich.md", "3"); put("Bilder/Curry/1.jpg", "a")
        s.put("Suppe.md", "2"); s.put("Salat.md", "Server"); s.put("Gleich.md", "3"); s.put("Bilder/Suppe/1.jpg", "b"); s.put("Alte Versionen/Curry.md", "ganz alt"); s.put(".versteckt.md", "x")
        val r = s.sync()
        assertEquals(listOf(2, 2, 0, 0), r.numbers())
        assertEquals(listOf("Salat.md"), r.conflicts.map { it.cloud.name })
        assertEquals(mapOf("Curry.md" to "1", "Salat.md" to "Handy", "Gleich.md" to "3", "Suppe.md" to "2", "Bilder/Curry/1.jpg" to "a", "Bilder/Suppe/1.jpg" to "b"), here())
        assertEquals(here() + mapOf("Salat.md" to "Server", "Alte Versionen/Curry.md" to "ganz alt", ".versteckt.md" to "x"), s.all())
    }

    /** Ohne Netz geändert, umbenannt und gelöscht: Der nächste Abgleich holt alles nach. */
    @Test fun offlineNachholen() {
        val s = side()
        for (n in 1..5) put("R$n.md", "$n")
        s.sync()
        put("R1.md", "1 neu"); File(dir, "R2.md").delete(); File(dir, "R3.md").renameTo(File(dir, "Drei.md")); put("Neu.md", "n")
        val dav = s.dav
        val answer = dav.extra
        dav.extra = { _, _, _ -> 503 to "" }
        assertFailsWith<IOException> { s.sync() }
        dav.extra = answer
        assertEquals(listOf(0, 2, 1, 1), s.sync().numbers())
        assertEquals(here(), s.all())
    }

    /** Mitten im Abgleich bricht die Verbindung ab: Was fertig ist, zählt, der Rest folgt, und nichts kommt doppelt. */
    @Test fun abbruch() {
        val s = side()
        for (n in 1..6) put("R$n.md", "$n")
        var left = 3
        s.dav.extra = { method, _, _ -> if (method == "PUT" && left-- <= 0) 507 to "" else null }
        assertEquals(507, assertFailsWith<HttpException> { s.sync() }.status)
        assertEquals(3, s.all().size)
        s.dav.extra = { _, _, _ -> null }
        assertEquals(listOf(0, 3, 0, 0), s.sync().numbers())
        assertEquals(here(), s.all())
    }

    @Test fun grosseFotos() {
        val s = side()
        put("Curry.md", "1")
        s.sync()
        val big = "x".repeat(Mirror.SMALL.toInt() + 1)
        s.put("Bilder/Curry/1.jpg", "klein"); s.put("Bilder/Curry/2.jpg", big)
        put("Bilder/Curry/3.jpg", big)
        put("Bilder/Curry/4.jpg", "y".repeat(Mirror.BIGGEST.toInt() + 1))
        // Über mobile Daten bleibt das Große ausstehend, das viel zu Große bleibt liegen und wird gemeldet.
        assertEquals(listOf(1, 0, 0, 0), s.sync(small = true).numbers())
        assertEquals(listOf(listOf("2.jpg"), 1, listOf("Curry/4.jpg")), s.state.let { listOf(it.waiting.map { f -> f.name }, it.outgoing, it.big) })
        assertTrue("Bilder/Curry/2.jpg" !in here() && "Bilder/Curry/4.jpg" in here())
        // Beim Öffnen des Rezepts kommt das eine sofort.
        s.mirror().let { m -> m.fetch(s.state.waiting.single()); s.state = m.state }
        assertEquals(big, here()["Bilder/Curry/2.jpg"])
        assertEquals(emptyList(), s.state.waiting)
        assertEquals(listOf(0, 1, 0, 0), s.sync().numbers())
        assertEquals(listOf("Curry/4.jpg"), s.state.big)
        assertTrue("Bilder/Curry/4.jpg" !in s.all())
    }

    /** Nur das Rezept heißt anders: Der Foto-Ordner zieht mit, im Hauptstand und in allen Clouds. */
    @Test fun fotosZiehenMit() {
        val (a, b) = side() to side()
        put("Curry.md", "1"); put("Salat.md", "2"); put("Bilder/Curry/1.jpg", "foto"); put("Bilder/Salat/1.jpg", "andere")
        listOf(a, b).forEach { it.sync() }
        File(dir, "Curry.md").renameTo(File(dir, "Thai-Curry.md"))
        listOf(a, b).forEach { it.sync() }
        assertEquals(setOf("Thai-Curry.md", "Salat.md", "Bilder/Thai-Curry/1.jpg", "Bilder/Salat/1.jpg"), here().keys)
        listOf(a, b).forEach { assertEquals(here(), it.all()) }
    }

    /** Version 1.15 hat Gelöschtes auf der anderen Seite stehen lassen. Der erste Abgleich danach löscht es nicht, sondern führt zusammen. */
    @Test fun standAusVersion115() {
        val s = side()
        put("Curry.md", "1"); put("Salat.md", "2"); put("Suppe.md", "3")
        s.sync()
        s.state = Mirror.State(Mirror.State.links(org.json.JSONObject().apply { s.state.links.forEach { (k, l) -> put(k, org.json.JSONArray().put(l.cloudId).put(l.cloudModified).put(l.localId).put(l.localModified).put(l.localHash).put(l.cloudVersion)) } }))
        File(dir, "Curry.md").delete()
        s.dav.entries.remove("Rezepte/Suppe.md")
        put("Salat.md", "2 neu")
        assertEquals(listOf(1, 2, 0, 0), s.sync().numbers())
        assertEquals(mapOf("Curry.md" to "1", "Salat.md" to "2 neu", "Suppe.md" to "3"), here())
        assertEquals(here(), s.all())
        // Ab jetzt gilt die neue Regel.
        File(dir, "Curry.md").delete()
        assertEquals(1, s.sync().trashed)
    }
}
