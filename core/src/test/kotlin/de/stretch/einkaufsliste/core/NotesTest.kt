package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals

/** Schreibweisen aus einem echten Rezeptordner. */
class NotesTest {
    private fun parse(text: String) = RecipeParser.parse("X", text).let { r -> r.ingredients.map { it.toString() } to RecipeParser.steps(r.text) }

    @Test fun ohneUeberschrift() {
        val (list, steps) = parse("350gr Brokkoli\n50g grünes Pesto (Genovese)\n1 Zwiebel\nSalz, Pfeffer, Olivenöl (Backofen nicht höher als 180°)\n\nBacken\n" +
            "10min auf 150° Umluft (Gemüse, Öl)\n10min auf 180° Umluftgrillen (Käse als Topping)")
        assertEquals(listOf("350 g Brokkoli", "50 g grünes Pesto", "1 Zwiebel", "Salz", "Pfeffer", "Olivenöl"), list)
        assertEquals(listOf("Backen\n10min auf 150° Umluft (Gemüse, Öl)", "10min auf 180° Umluftgrillen (Käse als Topping)"), steps)
    }

    @Test fun weitereSchreibweisen() {
        val (list, steps) = parse("Zutaten\n▪ Mirin-Ersatz: 4 EL Reisessig & 1 TL flüssiger Honig\n▪ 2–4 EL Sojasoße\n▪\n1 Knoblauchzehe\n• • Optional eine reife Banane(Zuckerersatz)\n\n" +
            "Anweisungen\n1. Alles verrühren.\n\n2. Servieren.")
        assertEquals(listOf("4 EL Reisessig", "1 TL flüssiger Honig", "4 EL Sojasoße", "1 Knoblauchzehe", "1 reife Banane"), list)
        assertEquals(listOf("Alles verrühren.", "Servieren."), steps)
    }

    @Test fun notizenSindKeineRezepte() {
        val note = RecipeParser.parse("X", "Beispiel:\n\n- 1 Bund Thymian\n- 2 EL Butter")
        assertEquals(listOf(false, false, false, true), listOf("EINKAUFSLISTE-FORMAT.md", "uebergabe-app.pdf", "MUSE.md", "Keto-Kaffee-Mousse").map { RecipeParser.isRecipe(it, note) })
        assertEquals(false, RecipeParser.isRecipe("Unbenanntes Dokument", RecipeParser.parse("X", "")))
    }

    @Test fun mengenImText() {
        val (list, steps) = parse("Krautpizza (1 Pizza)\n-Kartoffel 100gr kochen ca 25 Minuten\n-Zerstampfen Butter(20gr) und Milch(gekocht 50ml) unterrühren.\n" +
            "-Speck anbraten (50gr)\n-Sauerkraut(50-100gr) Speck und Gouda(½ bis 1 Scheibe) unterrühren.\n- Süßer Senf\n- zum abschmecken, frischer Muskat, Salz und Pfeffer\n" +
            "-Pizzakäse 100gr als Topping\n\nFür Soße\n100ml Passierte Tomaten\n1/2 Dose Tomatenmark\nOregano, ital. Kräuter, Salz und Pfeffer")
        assertEquals(listOf("100 g Kartoffel", "20 g Butter", "50 ml Milch", "50 g Speck", "100 g Sauerkraut", "1 Scheibe Gouda", "Süßer Senf", "frischer Muskat",
            "Salz", "Pfeffer", "100 g Pizzakäse", "100 ml Passierte Tomaten", "0,5 Dose Tomatenmark", "Oregano", "ital. Kräuter"), list)
        assertEquals(listOf("Kartoffel 100gr kochen ca 25 Minuten", "Zerstampfen Butter(20gr) und Milch(gekocht 50ml) unterrühren.", "Speck anbraten (50gr)"), steps.take(3))
    }

    @Test fun nummernOhnePunkt() {
        val (list, steps) = parse("ZUTATEN\nBauernfrühstück\n250 g Spaghetti\nZUBEREITUNG\n1 Pasta kochen\nSpaghetti in reichlich Salzwasser kochen. Kochwasser aufheben.\n" +
            "2 Anbraten\nPilze würfeln, alles in einer großen Pfanne ca. 5 Minuten kräftig\nanbraten.\n3 Die Hähnchenbrust längs halbieren und scharf\nanbraten, dann\n2 Eier dazu.")
        assertEquals(listOf("250 g Spaghetti"), list)
        assertEquals(listOf("Pasta kochen\nSpaghetti in reichlich Salzwasser kochen. Kochwasser aufheben.",
            "Anbraten\nPilze würfeln, alles in einer großen Pfanne ca. 5 Minuten kräftig anbraten.",
            "Die Hähnchenbrust längs halbieren und scharf anbraten, dann 2 Eier dazu."), steps)
    }
}
