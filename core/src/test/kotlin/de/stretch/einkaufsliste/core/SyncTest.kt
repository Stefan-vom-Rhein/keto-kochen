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
        assertEquals(listOf("Curry.pdf"), both.conflicts)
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

    @Test fun geloeschtesKommtNichtZurueck() {
        assertTrue(plan(listOf(e("Curry.pdf", id = "d")), emptyList(), link).isEmpty)
        assertTrue(plan(emptyList(), listOf(e("Curry.pdf", id = "l")), link).isEmpty)
    }
}
