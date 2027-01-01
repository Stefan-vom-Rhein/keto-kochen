package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncTest {
    private fun e(name: String, modified: Long = 1, doc: Boolean = false, id: String = name) = Sync.Entry(id, name, modified, doc)
    private fun plan(drive: List<Sync.Entry>, local: List<Sync.Entry>, known: Map<String, Sync.Link> = emptyMap(), hash: String = "neu") =
        Sync.plan(drive, local, known) { hash }
    private val link = mapOf("curry" to Sync.Link("d", 1, "l", 1, "alt"))

    @Test fun ersterAbgleich() {
        val p = plan(
            listOf(e("Feta Spinat Muffins", 2, true), e("Feta Spinat Muffins.pdf", 1), e("Schinken Öl", doc = true), e("Pizza.docx")),
            listOf(e("Feta_Spinat_Muffins.pdf"), e("Avocadocreme.pdf"), e("Fremd.pdf").copy(share = false)))
        assertEquals(listOf("Schinken Öl", "Pizza.docx"), p.downloads.map { it.from.name })
        assertEquals(listOf("Avocadocreme.pdf"), p.uploads.map { it.from.name })
        assertEquals("Feta Spinat Muffins", p.links.values.single().first.id)
        assertEquals(emptyList(), p.conflicts)
    }

    @Test fun aenderungen() {
        val d = e("Curry.pdf", 1, id = "d")
        val l = e("Curry.pdf", 1, id = "l")
        assertTrue(plan(listOf(d), listOf(l), link).isEmpty)
        // Nur die Zeit hat sich geändert, nicht der Inhalt
        assertTrue(plan(listOf(d), listOf(l.copy(modified = 5)), link, "alt").isEmpty)
        assertEquals(l, plan(listOf(d.copy(modified = 2)), listOf(l), link).downloads.single().replace)
        assertEquals(d, plan(listOf(d), listOf(l.copy(modified = 2)), link).uploads.single().replace)
        val both = plan(listOf(d.copy(modified = 2)), listOf(l.copy(modified = 2)), link)
        assertTrue(both.isEmpty)
        assertEquals(listOf("Curry.pdf"), both.conflicts.map { it.cloud.name })
        // Ein Google-Dokument wird nie durch eine Datei ersetzt, ein anderes Format kommt daneben.
        assertEquals(null, plan(listOf(e("Curry", 1, true, "d")), listOf(l.copy(modified = 2)), link).uploads.single().replace)
        assertEquals(null, plan(listOf(d.copy(name = "Curry.md", modified = 2)), listOf(l), link).downloads.single().replace)
    }

    @Test fun neuereDateiGewinnt() {
        // Im Unterordner liegt eine neuere Fassung desselben Rezepts.
        val l = e("Curry.md", 1, id = "l")
        val p = plan(listOf(e("Curry.md", 1, id = "d"), e("Curry.md", 7, id = "neu")), listOf(l), link)
        assertEquals("neu", p.downloads.single().from.id)
        assertEquals(l, p.downloads.single().replace)
    }

    @Test fun gleicherName() {
        assertEquals(1, listOf("Käse-Spätzle.md", "Kaese Spaetzle.pdf", "Kopie von Käse Spätzle", "Käse_Spätzle (Rezept).docx".replace(" (Rezept)", " Rezept"), "Rezept Käsespätzle".replace("Käsespätzle", "Käse Spätzle")).map { Sync.key(it) }.distinct().size)
        assertEquals("rezept", Sync.key("Rezept.md"))
        assertEquals(Sync.key("Soße"), Sync.key(Sync.key("Soße")))
    }

    /** Gelöscht wird nur im Hauptstand. Fehlt etwas nur in der Cloud, kommt es dorthin zurück. */
    @Test fun loeschenNurImHauptstand() {
        val c = e("Curry.pdf", id = "d")
        val l = e("Curry.pdf", id = "l")
        assertEquals(listOf("curry" to c), plan(listOf(c), emptyList(), link).trash)
        assertEquals(listOf(l), plan(emptyList(), listOf(l), link, "alt").uploads.map { it.from })
        assertEquals(setOf("curry"), plan(emptyList(), emptyList(), link).gone)
        // In der Cloud seither geändert: erst fragen.
        val changed = plan(listOf(c.copy(modified = 2)), emptyList(), link)
        assertTrue(changed.isEmpty)
        assertEquals(listOf(Sync.Conflict("curry", c.copy(modified = 2), null)), changed.conflicts)
        // Beim ersten Verbinden ist nichts gelöscht, es war nur noch nie da.
        assertEquals(1 to 0, plan(listOf(c), emptyList()).let { it.downloads.size to it.trash.size })
    }

    @Test fun fotosUndOrdner() {
        fun photo(folder: String, name: String, size: Long = 10) = Sync.Entry("$folder/$name", name, 1, path = "Bilder/$folder", size = size)
        assertEquals("curry/01-fertig.webp", photo("Curry", "01-Fertig.webp").key)
        // Zusammengesetzte und einzelne Umlaute sind derselbe Name.
        assertEquals(photo("K\u00e4se", "1.jpg").key, photo("Ka\u0308se", "1.jpg").key)
        for ((path, name) in listOf("Bilder" to "1.jpg", "Bilder/Curry/tief" to "1.jpg", "Keto/Curry" to "1.jpg", "Bilder/Curry" to "1.heic", "Bilder/Curry" to ".1.jpg", "" to "1.jpg")) assertEquals(false, Sync.isPicture(path, name), "$path/$name")
        val known = mapOf("curry/1.jpg" to Sync.Link("c", 1, "l", 1, "h", localName = "1.jpg", size = 10), "curry/2.jpg" to Sync.Link("d", 1, "m", 1, "i", localName = "2.jpg", size = 20))
        assertEquals(listOf("curry" to "Thai-Curry"), Sync.renamedFolders(listOf(photo("Thai-Curry", "1.jpg"), photo("Thai-Curry", "2.jpg", 20)), known))
        assertEquals(emptyList(), Sync.renamedFolders(listOf(photo("Thai-Curry", "1.jpg", 11), photo("Thai-Curry", "2.jpg", 21)), known))
        assertEquals(emptyList(), Sync.renamedFolders(listOf(photo("Curry", "1.jpg"), photo("Thai-Curry", "1.jpg")), known))
    }
}
