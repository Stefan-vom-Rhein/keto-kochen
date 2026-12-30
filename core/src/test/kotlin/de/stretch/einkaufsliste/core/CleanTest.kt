package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Aus jeder Schreibweise wird eine einheitliche MD-Datei, die dasselbe Rezept ergibt. */
class CleanTest {
    private fun check(title: String, text: String): String {
        val r = RecipeParser.parse(title, text)
        val clean = r.toCleanMarkdown()
        val again = RecipeParser.parse("x", clean)
        assertEquals(r.title, again.title)
        assertEquals(r.servings, again.servings)
        assertEquals(r.ingredients.map { it.toString() }, again.ingredients.map { it.toString() }, clean)
        assertEquals(r.steps, again.steps, clean)
        assertEquals(r.variants.map { it.title }, again.variants.map { it.title })
        assertEquals(clean, again.toCleanMarkdown(), "noch einmal")
        return clean
    }

    @Test fun gliederung() = assertEquals("""
        # Keto-Pizza

        Kategorie: Keto · Zeit: 25 Minuten

        ## Zutaten für 2 Portionen

        ### Für den Teig

        - 200 g Mandelmehl
        - 2 Eier, Größe M

        ### Belag

        - 1 rote Zwiebel, in Ringen
        - Salz und Pfeffer

        ## Zubereitung

        1. Teig kneten und ausrollen.
        2. Belegen und 15 Minuten backen.

        ## Tipps

        - Schmeckt auch kalt.
        - Der Teig hält sich zwei Tage im Kühlschrank.
    """.trimIndent() + "\n", check("Keto-Pizza", """
        Für 2 Personen
        Zubereitungszeit: 25 Min.

        ZUTATEN:
        Für den Teig:
        • 200g Mandelmehl
        • 2 Eier, Größe M
        Belag:
        • 1 rote Zwiebel, in Ringen
        • Salz und Pfeffer

        Zubereitung:
        1) Teig kneten und
        ausrollen.
        2) Belegen und 15 Minuten backen.

        Tipps:
        Schmeckt auch kalt.
        Der Teig hält sich zwei Tage
        im Kühlschrank.
    """.trimIndent()))

    @Test fun tippInEinerZeile() {
        val clean = check("Reis", "Zutaten:\n- 200 g Reis\n- 1 Zwiebel\n\nZubereitung:\n1. Waschen.\n2. Kochen.\nTipp: Mit Brühe wird er\nwürziger.\n3. Servieren.\n**Tipp:** Schmeckt auch kalt.")
        assertTrue(clean.endsWith("1. Waschen.\n2. Kochen.\n3. Servieren.\n\n## Tipps\n\n- Mit Brühe wird er würziger.\n- Schmeckt auch kalt.\n"), clean)
        assertEquals(listOf(false, false, false, true), RecipeParser.parse("", clean).steps.map { RecipeParser.isTips(it) })
    }

    @Test fun ausNotizen() {
        val clean = check("Brokkoli", "350gr Brokkoli\n50g grünes Pesto (Genovese)\n1 Zwiebel\nSalz, Pfeffer\n\nBacken\n10min auf 150° Umluft\n10min auf 180° Umluftgrillen")
        assertTrue("## Zutaten\n\n- 350 g Brokkoli" in clean && "## Zubereitung\n\n1. Backen\n   10min auf 150° Umluft\n2. 10min" in clean, clean)
    }

    @Test fun varianten() {
        val clean = check("Pfannkuchen", "# Pfannkuchen\n\nKategorie: Vegetarisch\n\n## Variante: Süß\n\n### Zutaten für 2 Portionen\n\n- 2 Eier\n- 1 EL Zucker\n\n### Zubereitung\n\n1. Verrühren.\n2. Mit Zucker backen.\n\n" +
            "## Variante: Herzhaft\n\n### Zutaten für 2 Portionen\n\n- 2 Eier\n- 100 g Speck\n\n### Zubereitung\n\n1. Verrühren.\n2. Mit Speck backen.")
        assertTrue("## Variante: Herzhaft\n\n### Zutaten für 2 Portionen\n\n- 2 Eier\n- 100 g Speck\n\n### Zubereitung\n\n1. Verrühren." in clean, clean)
    }

    /** Tipps auf der Höhe der Fassungen gelten für alle, stehen aber nur einmal in der Datei. */
    @Test fun tippsFuerAlleFassungen() {
        fun variant(name: String, item: String, tip: String = "") = "## Variante: $name\n\n### Zutaten für 2 Portionen\n\n- 2 Eier\n- $item\n\n### Zubereitung\n\n1. Verrühren.\n2. Backen.\n$tip\n"
        val head = "# Pfannkuchen\n\n"
        val shared = "## Tipps\n\n- Schmeckt auch kalt.\n- Reste einfrieren.\n"
        val own = "\n### Tipps\n\n- Mit Honig statt Zucker.\n"
        val text = head + variant("Süß", "1 EL Zucker", own) + variant("Herzhaft", "100 g Speck") + shared
        assertEquals(text, check("x", text))
        fun tips(content: String) = RecipeParser.parse("x", content).variants.map { v -> listOf("Mit Honig", "Schmeckt auch kalt", "Reste").filter { it in v.steps.last() } }
        assertEquals(listOf(listOf("Mit Honig", "Schmeckt auch kalt", "Reste"), listOf("Schmeckt auch kalt", "Reste")), tips(text))
        // Eine Ebene tiefer gehören sie nur zur letzten Fassung.
        val last = (head + variant("Süß", "1 EL Zucker") + variant("Herzhaft", "100 g Speck", own)).trimEnd() + "\n"
        assertEquals(last, check("x", last))
        assertEquals(listOf(emptyList(), listOf("Mit Honig")), tips(last))
    }

    @Test fun oderBleibtErhalten() {
        val clean = check("Pasta", "Zutaten:\n- 50 g Parmesan oder Bergkäse\n- 2 EL Öl oder Butter\n\nZubereitung:\n- Mit Käse oder Kräutern bestreuen.")
        assertTrue("- 50 g Parmesan oder Bergkäse" in clean, clean)
    }

    @Test fun pruefenVorDemSpeichern() {
        val r = RecipeParser.parse("Keto-Pizza", "Zeit: 25 Min.\n\nZutaten für 2 Personen:\n- 200 g Mandelmehl\n- 2 Eier\n\nZubereitung:\n1. Backen.\n2. Essen.")
        val d = RecipeDraft.of(r)
        assertEquals(Diet.KETO, d.diet)
        assertTrue(d.body.startsWith("Zeit: 25 Minuten\n\n## Zutaten für 2 Portionen\n\n- 200 g Mandelmehl"), d.body)
        // Unverändert gespeichert ist es die saubere MD-Datei.
        assertEquals(r.toCleanMarkdown(), d.markdown)
        assertTrue(d.copy(title = "Pizza", diet = Diet.VEGAN).markdown.startsWith("# Pizza\n\nKategorie: Vegan · Zeit: 25 Minuten\n\n## Zutaten"))
        assertTrue(d.copy(diet = Diet.OTHER, body = "## Zutaten\n- 1 Ei").markdown == "# Keto-Pizza\n\n## Zutaten\n- 1 Ei\n")
        assertEquals("# Rezept\n\nKategorie: Keto\n\n## Zutaten\n- 1 Ei\n", RecipeDraft(" ", Diet.KETO, "## Zutaten\n- 1 Ei").markdown)
    }

    /** Auch was weder Keto noch Vegan ist, behält seine Kategorie. */
    @Test fun kategorie() {
        fun info(line: String) = check("Nudeln", "# Nudeln\n\n$line\n\n## Zutaten\n\n- 200 g Nudeln\n- 2 Eier\n\n## Zubereitung\n\n1. Kochen.").lines()[2]
        for (line in listOf("Kategorie: Pasta · Zeit: 25 Minuten", "Kategorie: Herzhaft", "Kategorie: Keto · Zeit: 25 Minuten", "Zeit: 25 Minuten")) assertEquals(line, info(line))
        assertEquals("Kategorie: Pasta, schnell · Zeit: 25 Minuten", info("**Kategorien:** Pasta, schnell | Zeit: 25 Min."))
        assertEquals("## Zutaten", info(""))
        // Beim Prüfen steht sie im Text. Wer dort „Vegan“ wählt, hat keine zwei.
        val draft = RecipeDraft.of(RecipeParser.parse("Nudeln", "Kategorie: Pasta · Zeit: 25 Minuten\n\nZutaten:\n- 200 g Nudeln\n- 2 Möhren"))
        assertEquals(Diet.OTHER to "Kategorie: Pasta · Zeit: 25 Minuten", draft.diet to draft.body.lines()[0])
        assertEquals("Kategorie: Pasta · Zeit: 25 Minuten", draft.markdown.lines()[2])
        assertEquals("Kategorie: Vegan · Zeit: 25 Minuten", draft.copy(diet = Diet.VEGAN).markdown.lines()[2])
        assertEquals("# Nudeln\n\nKategorie: Vegan\n\n## Zutaten\n", RecipeDraft("Nudeln", Diet.VEGAN, "Kategorie: Pasta\n\n## Zutaten").markdown)
    }

    @Test fun zeiten() = assertEquals(listOf("25 Minuten", "1 Stunde 20 Minuten", "20-30 Minuten", null, "5 Minuten", null), listOf("Zubereitungszeit: ca. 25 Min.", "Gesamtzeit 1 Std. 20 Min", "Kategorie: Keto · Zeit: 20-30 Minuten",
        "Alles 10 Minuten kochen.", "Für 2 Personen\n5 Min.", "Ruhezeit unbekannt").map { RecipeParser.time(it) })

    @Test fun webseite() {
        val html = """<html><head><script type="application/ld+json">{"@type":"Recipe","name":"Linsen-Dal","recipeYield":"4 Portionen","totalTime":"P0DT1H5M","recipeIngredient":["200 g Linsen, rote","1 Dose Kokosmilch"],
            "recipeInstructions":[{"@type":"HowToStep","text":"Linsen waschen."},{"@type":"HowToStep","text":"Alles 20 Minuten kochen."}]}</script></head><body>Werbung</body></html>"""
        var asked = ""
        val r = Web.recipe("http://beispiel.de/rezepte/1/dal.html") { asked = it; HttpResponse(html.toByteArray(), emptyMap()) }
        assertEquals("https://beispiel.de/rezepte/1/dal.html", asked)
        assertEquals("Linsen-Dal", r.title)
        assertEquals(listOf("200 g Linsen", "1 Dose Kokosmilch"), r.ingredients.map { it.toString() })
        assertEquals(listOf("Linsen waschen.", "Alles 20 Minuten kochen."), r.steps)
        assertEquals("65 Minuten", RecipeParser.time(r.text))
        assertEquals("https://beispiel.de/x", Web.link("Linsen-Dal - https://beispiel.de/x"))
        assertEquals(null, Web.link("Zutaten:\n- 2 Eier\n- 100 g Mehl\nhttps://beispiel.de/x"))
        assertEquals(null, Web.link("Nur Text"))
    }

    @Test fun titelAusDerDatei() {
        val rest = "Zutaten für 2 Portionen\n2 Zanderfilets\n40 g Butter\n\nZubereitung\nAlles 15 Minuten backen."
        fun title(name: String, text: String) = RecipeDraft.of(RecipeParser.parseFile(name, text)).title
        assertEquals("Zanderfilet mit Kräuterbutter", title("Zanderfilet", "Zanderfilet mit Kräuterbutter\n\n$rest"))
        assertEquals("Zanderfilet mit Kräuterbutter", title("Zander", "\n**Zanderfilet mit Kräuterbutter:**\n$rest"))
        assertEquals("Feta-Spinat-Muffins", title("feta spinat muffins", "Feta-Spinat-Muffins\n$rest"))
        for (name in listOf("Dokument", "Unbenanntes Dokument (2)", "scan 0012", "msf:31", "20261229 081500", "Rezept", "IMG 2041", "Kopie von Rezept"))
            assertEquals("Omas Zander", title(name, "Omas Zander\n\n$rest"), name)
        // Ohne Überschrift "Zutaten"
        assertEquals("Omas Zander", title("Scan", "Omas Zander\n\n2 Zanderfilets\n40 g Butter\n\nOfen vorheizen.\nAlles 15 Minuten backen."))
        // Der Dateiname nennt das Gericht, die erste Zeile nicht.
        assertEquals("Zander", title("Zander", "Mein Lieblingsessen am Freitag\n\n$rest"))
        assertEquals("Zander", title("Zander", rest))
        assertEquals("Dokument", title("Dokument", rest))
        assertEquals("Dokument", title("Dokument", "2 Zanderfilets\n40 g Butter\nDill\n\nAlles 15 Minuten backen."))
        assertEquals("Zander", title("Dokument", "# Zander\n\n$rest"))
        assertEquals(listOf("Zanderfilets", "Butter"), RecipeParser.parseFile("Zanderfilet", "Zanderfilet mit Kräuterbutter\n\n$rest").ingredients.map { it.name })
        // Die Überschrift ist kein Kochschritt.
        assertEquals("## Zutaten für 2 Portionen\n\n- 2 Zanderfilets\n- 40 g Butter\n\n## Zubereitung\n\n1. Alles 15 Minuten backen.",
            RecipeDraft.of(RecipeParser.parseFile("Zanderfilet", "Zanderfilet mit Kräuterbutter\n\n$rest")).body)
        assertEquals("## Zutaten\n\n- 2 Zanderfilets\n- 40 g Butter\n\n## Zubereitung\n\n1. Ofen vorheizen.\n2. Alles 15 Minuten backen.",
            RecipeDraft.of(RecipeParser.parseFile("Scan", "Omas Zander\n\n2 Zanderfilets\n40 g Butter\n\nOfen vorheizen.\nAlles 15 Minuten backen.")).body)
    }
}
