package de.stretch.einkaufsliste.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PicturesTest {
    private fun own(vararg files: String) = Pictures.own(files.map { Picture("x/$it", it) })!!
    private fun Gallery.places(vararg steps: String) = pages(steps.toList()).mapValues { (_, all) -> all.map { it.file } }

    /** Genau diese 15 Fotos liegen in der App, jedes als WebP ohne Metadaten und höchstens 1000 Pixel lang. */
    @Test fun eingebauteFotos() {
        val assets = File("../app/src/main/assets/bilder")
        val files = assets.walk().filter { it.isFile }.map { it.relativeTo(assets).invariantSeparatorsPath }.toSet()
        assertEquals(15, files.size)
        assertEquals(10, Pictures.builtin.size)
        assertEquals(Pictures.builtin.flatMap { (folder, all) -> all.keys.map { "$folder/$it" } }.toSet(), files)
        for (name in files) {
            val bytes = File(assets, name).readBytes()
            fun text(at: Int) = String(bytes, at, 4, Charsets.ISO_8859_1)
            fun number(at: Int) = (bytes[at].toInt() and 255) or (bytes[at + 1].toInt() and 255 shl 8)
            // Einfaches WebP: Nur ein Bildblock. Mit Metadaten hieße der erste Block „VP8X“.
            assertEquals(listOf("RIFF", "WEBP", "VP8 "), listOf(text(0), text(8), text(12)), name)
            val block = number(16) + (number(18) shl 16)
            assertEquals(bytes.size, 20 + block + block % 2, name)
            assertTrue(maxOf(number(26) and 0x3FFF, number(28) and 0x3FFF) <= 1000, name)
        }
    }

    @Test fun nurGenauDiesesRezept() {
        fun cover(vararg names: String) = Pictures.builtin(names.toList()) { it }?.cover?.uri
        assertEquals("Thunfisch-Rahm/01-fertig.webp", cover("thunfisch-rahm", "Thunfisch-Rahm"))
        for (other in listOf("Thunfisch Auflauf", "Thunfisch-Frikadellen", "Keto-Lauch-Rahm", "Alfredo mit Zucchini-Nudeln", "Brokkoli-Frittata mit grünem Harissa", "Burger", "Nudelsalat", "")) assertNull(cover(other), other)
        // In Drive, in der App und im Ordner heißen sie leicht verschieden.
        for (name in listOf("Keto Cheeseburger Auflauf", "Keto-Cheeseburger-Auflauf")) assertEquals("Keto Cheeseburger Auflauf/01-fertig.webp", cover(name))
        for (name in listOf("Brokkoli Hähnchen", "Brokkoli-Hähnchen aus dem Ofen")) assertEquals("Brokkoli Haehnchen/03-fertig.webp", cover(name))
        assertEquals("Keto Philly Cheesesteak-Pfanne/01-zutaten.webp", cover("philly-cheesesteak-pfanne", "Keto-Philly-Cheesesteak-Pfanne"))
        assertEquals("Burger-Rolle/04-fertig-gerollt.webp", cover("Burger-Rolle"))
    }

    @Test fun reihenfolgeUndUebersicht() {
        val g = own("10-fertig.jpg", "2-braten.png", "01-zutaten.webp", "anrichten.jpeg")
        assertEquals(listOf("01-zutaten.webp", "2-braten.png", "10-fertig.jpg", "anrichten.jpeg"), g.pictures.map { it.file })
        assertEquals("10-fertig.jpg", g.cover?.file)
        // Ein Zwischenschritt ist kein fertiges Gericht, auch nicht als letztes Foto.
        assertNull(own("01-zutaten.jpg", "02-braten.jpg").cover)
        assertNull(own("01-halbfertig.jpg").cover)
        assertNull(Pictures.own(emptyList()))
        assertNull(Picture("", "20260105_1234.jpg").number)
    }

    @Test fun unterschriften() {
        val text = "## Für die Füllung\n- 100 g Käse\n1. Den Teig dünn verstreichen und heiß backen."
        fun caption(file: String) = Pictures.caption(Picture("", file), text)
        assertEquals(listOf("Teig verstreichen", "Füllung", "Käse drauf", "Fertig gerollt", "Foto 3", "Neue Soße"),
            listOf("01-teig-verstreichen.webp", "02-fuellung.webp", "02-kaese-drauf.webp", "04-fertig-gerollt.webp", "03.jpg", "5_neue_Soße.png").map(::caption))
    }

    private val rolle = arrayOf("Backofen vorheizen.", "Quark und Eier verrühren und auf dem Backpapier verstreichen.", "Den Teig 15 Minuten backen.",
        "Den Teig füllen und Tomaten darauf verteilen.", "Fest aufrollen.", "In Scheiben schneiden und servieren.", "Tipps\nSchmeckt auch kalt.")

    /** Fotos des Nutzers: nach dem Namen, sonst nach der Lage zwischen den Nachbarn, sonst gar nicht */
    @Test fun eigeneFotosZuSchritten() {
        assertEquals(mapOf(0 to listOf("01-zutaten.webp"), 2 to listOf("02-teig-verstreichen.webp"), 4 to listOf("03-fuellung.webp"), 5 to listOf("04-aufgerollt.webp"), 6 to listOf("05-fertig.webp")),
            own("01-zutaten.webp", "02-teig-verstreichen.webp", "03-fuellung.webp", "04-aufgerollt.webp", "05-fertig.webp").places(*rolle))
        // „Teig“ steht in zwei Schritten, zwischen Verstreichen und Füllung bleibt nur einer.
        assertEquals(listOf("02-teig.jpg"), own("01-verstreichen.jpg", "02-teig.jpg", "03-fuellung.jpg").places(*rolle)[3])
        assertEquals(emptyMap(), own("01-teig.jpg").places(*rolle))
        // Unbekanntes und Widersprüchliches steht nur in der Galerie.
        assertEquals(emptyMap(), own("01-urlaub.jpg", "IMG_2044.jpg").places(*rolle))
        assertEquals(emptyMap(), own("01-aufrollen.jpg", "02-vorheizen.jpg").places(*rolle))
        assertEquals(mapOf(3 to listOf("01-schritt-3.jpg")), own("01-schritt-3.jpg", "02-schritt-9.jpg").places(*rolle))
        assertEquals(mapOf(2 to listOf("form.jpg")), own("form.jpg").places("Käse reiben.", "Alles in eine Auflaufform geben."))
        assertEquals(mapOf(2 to listOf("lauch.jpg")), own("lauch.jpg").places("Knoblauch hacken.", "Lauch schneiden."))
        // Ohne Schritte
        assertEquals(mapOf(0 to listOf("01-zutaten.jpg")), own("01-zutaten.jpg", "02-fertig.jpg").places())
    }

    /** Steht der Satz nicht mehr oder mehrfach im Rezept, rät die App auch bei eingebauten Fotos nicht. */
    @Test fun geaendertesRezept() {
        val g = Pictures.builtin(listOf("Burger-Rolle")) { it }!!
        assertEquals(mapOf(1 to listOf("01-teig-verstreichen.webp"), 2 to listOf("04-fertig-gerollt.webp")), g.places("Teig verstreichen.", "Backen."))
    }
}
