package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals

class DuplicatesTest {
    private fun file(path: String, title: String?, vararg items: String, modified: Long = 1) = Duplicates.File(path, path, path.substringAfterLast('/'), modified,
        RecipeParser.parse(path.substringAfterLast('/').substringBeforeLast('.').replace('_', ' '), (title?.let { "# $it\n\n" } ?: "") + if (items.isEmpty()) "" else "## Zutaten\n\n" + items.joinToString("\n") { "- $it" } + "\n\n## Zubereitung\n\n1. Backen."))
    private val bread = arrayOf("500 g Mehl", "300 ml Wasser", "1 Würfel Hefe", "10 g Salz")
    private fun show(vararg files: Duplicates.File) = Duplicates.find(files.toList()).map { g -> listOf(g.keep?.path) + g.old.map { (if (it.sure) "+" else "?") + it.file.path } + g.open.map { "=" + it.path } }

    @Test fun mdBleibt() {
        // Auch ein neueres PDF und eines, das nur aus Bildern besteht, gehen nach der MD-Datei.
        assertEquals(listOf(listOf("Brot.md", "+Alt/Brot.docx", "+Brot.pdf", "+Brot.txt")),
            show(file("Brot.pdf", null, modified = 9), file("Brot.md", "Brot", *bread), file("Alt/Brot.docx", null, *bread), file("Brot.txt", null, *bread)))
        // Derselbe Name, aber ein anderes Gericht: erst vergleichen.
        assertEquals(listOf(listOf("Brot.md", "?Brot.pdf")), show(file("Brot.md", "Brot", *bread), file("Brot.pdf", null, "2 Eier", "1 Tomate", "3 Gurken")))
    }

    @Test fun kopien() {
        assertEquals(setOf("brot"), listOf("Brot.md", "Brot (1).md", "Brot - Kopie.md", "Brot - Kopie (2).md", "Kopie von Brot.md", "Brot_alt.pdf", "Brot (alt).pdf", "Brot v2.docx").map(Duplicates::dish).toSet())
        assertEquals(listOf("kopie", "brot 2", "salat"), listOf("Kopie.md", "Brot 2.md", "Salat").map(Duplicates::dish))
        val same = file("Brot (1).md", "Brot", *bread, modified = 5)
        assertEquals(listOf(listOf("Brot.md", "+Brot (1).md")), show(same, file("Brot.md", "Brot", *bread)))
        // Zwei MD-Dateien mit verschiedenem Inhalt entscheidet der Nutzer.
        assertEquals(listOf(listOf("Brot.md", "?Brot (1).md")), show(same, file("Brot.md", "Brot", "600 g Mehl", "300 ml Wasser", "1 Würfel Hefe")))
    }

    @Test fun alteNamen() {
        val muffins = arrayOf("200 g Feta", "100 g Spinat", "4 Eier", "50 g Mandelmehl", "1 Zwiebel")
        val now = file("Feta-Spinat-Muffins.md", "Feta-Spinat-Muffins", *muffins)
        assertEquals(listOf(listOf("Feta-Spinat-Muffins.md", "+Muffins neu.pdf", "+Muffins.md")),
            show(now, file("Muffins.md", "Feta-Spinat-Muffins", *muffins, modified = 9), file("Muffins neu.pdf", "Feta-Spinat-Muffins", *muffins)))
        // Anderer Name, fast dieselben Zutaten: nur ein Verdacht.
        assertEquals(listOf(listOf("Feta-Spinat-Muffins.md", "?Eiermuffins.pdf")), show(now, file("Eiermuffins.pdf", null, *muffins)))
    }

    @Test fun ohneMd() {
        assertEquals(listOf(listOf(null, "=Brot.docx", "=Brot.pdf")), show(file("Brot.pdf", null, *bread), file("Brot.docx", null, *bread)))
        assertEquals(listOf(listOf("Brot.pdf", "+Brot (1).pdf")), show(file("Brot (1).pdf", "Brot", *bread), file("Brot.pdf", "Brot", *bread)))
    }

    @Test fun nichtsDoppelt() {
        assertEquals(emptyList(), show(file("Brot.md", "Brot", *bread), file("Salat.md", "Salat", "1 Gurke", "2 Tomaten", "1 Zwiebel"), file("Suppe.pdf", null, "1 Hokkaido", "200 ml Kokosmilch", "1 Zwiebel"),
            // Gleich benannt, weil der Titel nichts sagt
            file("Quiche.md", "Rezept", "1 Lauch", "3 Eier", "200 g Sahne"), file("Curry.pdf", "Rezept", "1 Kokosmilch", "2 Paprika", "400 g Huhn")))
        // Notizen sind keine Rezepte.
        assertEquals(emptyList(), show(file("Einkaufsliste.md", null, *bread), file("Einkaufsliste.pdf", null, *bread)))
    }
}
