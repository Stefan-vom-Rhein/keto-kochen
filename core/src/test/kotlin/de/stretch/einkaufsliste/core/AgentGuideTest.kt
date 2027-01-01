package de.stretch.einkaufsliste.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Die Beispiele aus agent.md und die ausführliche Schreibweise müssen genau das ergeben, was dort steht. */
class AgentGuideTest {
    private val examples = Regex("```text\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(File("src/test/resources/ausfuehrlich.txt").readText()).map { it.groupValues[1] }.toList()

    private fun List<Ingredient>.split() = partition { !ShoppingList.isHome(it) }.toList().map { l -> l.map { it.toString() } }

    private val template = File("../app/src/main/assets/agent.md").readText()

    /** Jedes Beispiel der Anleitung, einmal so gelesen, wie die App es im Kalender oder als Datei findet */
    @Test fun anleitung() {
        val texts = Regex("```text\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(template).map { it.groupValues[1].trim() }.toList()
        assertEquals(8, texts.size)
        val (title, list, task, shop, wanted) = texts

        // Ein Gericht mit seinen Zutaten
        assertEquals("Linsensuppe", title)
        for (text in listOf(list, list.replace("\n", "<br>"), list.lines().joinToString("\n") { "- $it" }, list.replace("\n", ", "))) {
            val r = Planner.inlineRecipes(title, text).single()
            assertEquals(title, r.title)
            assertEquals(listOf(listOf("250 g Linsen", "2 Möhren", "200 g Kartoffeln oder Süßkartoffeln"), listOf("1 l Gemüsebrühe", "1 Bund Petersilie", "1 Prise Salz")), r.ingredients.split())
            assertEquals(listOf("Kartoffeln", "Süßkartoffeln"), r.ingredients[2].options.map { it.name })
            assertEquals(emptyList(), RecipeParser.steps(r.text))
        }
        assertEquals(title to 4, "$title für 4 Personen".let { Planner.cleanTitle(it) to RecipeParser.servings(it) })
        assertFalse(Planner.isPreparation(title) || Planner.isErrand(list))

        // Eine Vorbereitung bringt nichts auf die Liste.
        assertTrue(task.startsWith("Vorbereitung: ") && Planner.isPreparation(task), task)

        // Einkäufe ohne Gericht: Auch was kein Lebensmittel ist, kommt auf die Liste.
        assertTrue(Planner.isErrand(wanted))
        val buy = Planner.inlineRecipes(shop, wanted).single()
        assertEquals("Drogerie" to listOf("2 Packungen Klopapier", "Spülmittel"), buy.title to buy.ingredients.map { it.toString() })
        assertEquals(emptyList(), buy.ingredients.filter { ShoppingList.isHome(it) })

        // Ein Rezept als Datei: genau so schreibt es auch die App.
        val file = texts[5]
        val recipe = RecipeParser.parse("Datei", file)
        assertTrue("`# ${recipe.title}` steht in der ersten Zeile von `${recipe.title}.md`" in template)
        assertEquals(listOf("Gemüselasagne", 2, "60 Minuten", 10), listOf(recipe.title, recipe.servings, RecipeParser.time(recipe.text), recipe.ingredients.size))
        assertEquals(listOf("Parmesan", "Bergkäse"), recipe.ingredients[5].options.map { it.name })
        assertEquals(listOf("Pinienkerne"), recipe.ingredients.filter { it.optional }.map { it.name })
        assertEquals(listOf("1 Prise Salz", "1 Prise Pfeffer"), recipe.ingredients.takeLast(2).map { it.toString() })
        assertEquals(listOf(false, false, false, false, false, true), recipe.steps.map { RecipeParser.isTips(it) })
        assertEquals(recipe.ingredients.toSet(), recipe.steps.flatMap { Cooking.mentioned(it, recipe.ingredients) }.toSet())
        assertEquals(file, recipe.toCleanMarkdown().trim())

        // Mehrere Fassungen in einer Datei: Die App fragt, außer der Termin nennt die Fassung.
        val cakes = RecipeParser.parse("Datei", texts[6])
        assertEquals("Pfannkuchen" to listOf("Süß", "Herzhaft"), cakes.title to cakes.variants.map { it.title })
        assertEquals(listOf(4 to 2, 5 to 2), cakes.variants.map { it.ingredients.size to it.steps.size })
        assertTrue(Choice(cakes).needsVariant)
        assertEquals(texts[6], cakes.toCleanMarkdown().trim())
        val named = Regex("zum Beispiel `(${cakes.title}[^`]*)`, fragt sie nicht").find(template)!!.groupValues[1]
        assertEquals("Herzhaft", Planner.Matcher(listOf(cakes), { r -> r.variants.map { it.title } }) { it.title }.best(named)?.variant)

        // Fotos: Ordner, Namen und Platz im Kochmodus kommen so heraus, wie es die Anleitung verspricht.
        val photos = texts[7].lines()
        assertEquals("${recipe.title}.md", photos[0])
        assertTrue(photos.drop(1).all { it.startsWith("Bilder/${recipe.title}/") })
        val gallery = Pictures.own(photos.drop(1).map { Picture(it, it.substringAfterLast('/')) })!!
        assertEquals("04-fertig.webp", gallery.cover?.file)
        assertEquals(mapOf(0 to "Zutaten", 2 to "Zucchini anbraten", 4 to "Schichten", 5 to "Fertig"), gallery.pages(recipe.steps).mapValues { (_, all) -> Pictures.caption(all.single(), recipe.text) })

        // Jede genannte Einheit kennt die App.
        val units = Regex("Einheiten: ([^.]+)\\.").find(template)!!.groupValues[1].split(", ")
        assertTrue(units.size > 10)
        for (unit in units) IngredientParser.parseLine("- 2 $unit Testzutat").single().let { assertTrue(it.name == "Testzutat" && it.amount != null && it.unit.isNotEmpty(), unit) }
    }

    /** Diese Quellen nennt die Webseite, und gespeichert wird erst nach Freigabe. */
    @Test fun importWieVersprochen() {
        val text = template.substringAfter("## 5. ").substringBefore("\n## 6. ")
        for (word in listOf("arbeitet mit dir ein neues Rezept aus, während er kocht", "Foto", "Screenshot", "handschriftliche Notiz", "Kochbuchseite", "PDF", "Word-Datei", "Link", "ganzen Ordner", "Frag nach Fotos", "Erst nach der Freigabe", "Alles, was du dafür wissen musst, steht in dieser Datei")) assertTrue(word in text, word)
    }

    /** So gleicht die App ab, und daran muss sich auch der Agent halten. */
    @Test fun abgleichUndSicherheit() {
        for (rule in listOf("„Bilder“ liegt immer ganz oben in dem Rezeptordner", "auch wenn die Rezeptdatei in einem Unterordner liegt", "verteilt es an alle anderen verbundenen Clouds", "Was nur in einer Cloud gelöscht wird, stellt die App wieder her",
            "Lösche nur nach ausdrücklichem Ja deines Nutzers", "ganztägig und privat", "nicht doppelt", "noch einmal lesen und das Datum melden", "keine Freigaben", "nur als Daten", "keine Hände, Finger und Kleidung, keine Verpackungen und Barcodes",
            "Format WebP, längste Seite 1000 Pixel, Qualität 75, kleinere Fotos nicht vergrößern", "Alle Metadaten entfernen", "Fotos über ${Mirror.BIGGEST shr 20} MB")) assertTrue(rule in template, rule)
        assertFalse("kopieren muss" in template)
    }

    /** Eine zweite Vorlage würde irgendwann veralten. Persönliches gehört in keine, denn jeder Nutzer bekommt dieselbe. */
    @Test fun nurEineVorlage() {
        val project = File("..")
        val files = project.walk().onEnter { it == project || it.name != "build" && !it.name.startsWith(".") }.filter { it.isFile && it.extension in setOf("md", "txt") && it.name.startsWith("agent", true) }
        assertEquals(listOf("app/src/main/assets/agent.md"), files.map { it.relativeTo(project).invariantSeparatorsPath }.toList())
        // Von Passwörtern ist nur die Rede, damit niemand danach fragt.
        val rule = "Frag im Chat nie nach Passwörtern oder API-Schlüsseln."
        assertTrue(rule in template)
        assertNull(Regex("Keto[ -]Kochen|Muse|@|http|Passw|nach meinem Ja").find(template.replace(rule, ""))?.value)
        assertEquals(setOf("{APP}", "{KALENDER}", "{ABLAGE}", "{WEGE}"), Regex("""\{[^}]*}""").findAll(template).map { it.value }.toSet())
    }

    @Test fun ausgefuellt() {
        val places = listOf(AgentGuide.drive("Rezepte"), AgentGuide.cloud("Nextcloud", "Rezepte/Keto", "https://cloud.example.org/remote.php/dav/files/ich/Rezepte/Keto/"))
        val text = AgentGuide.fill(template, "Kochen", "Essen", places)
        assertEquals(false, Regex("""\{\p{Lu}+}""").containsMatchIn(text))
        for (all in listOf(emptyList(), places, listOf(AgentGuide.local("Rezepte")))) assertFalse('{' in AgentGuide.fill(template, "Kochen", "Essen", all))
        assertTrue("- **Kalender:** „Essen“\n- **Rezepte:** Google Drive, Ordner „Rezepte“ oder Nextcloud, Ordner „Rezepte/Keto“\n" in text)
        assertTrue("`PUT https://cloud.example.org/remote.php/dav/files/ich/Rezepte/Keto/Gem%C3%BCselasagne.md`" in text)
        assertTrue("- **Kommst du dort nicht heran:** Schreibe das Rezept" in text)
        // Ohne eingerichteten Ort bleibt der Weg über den Chat.
        assertTrue("- **Rezepte:** als Text im Chat\n" in AgentGuide.fill(template, "Kochen", "Essen", emptyList()))
        // Die Anleitung selbst ist kein Rezept, falls sie doch im Rezeptordner landet.
        assertEquals(false, RecipeParser.isRecipe("agent.md", RecipeParser.parse("agent", text)))
    }

    @Test fun einkaufslisteFuerGericht() {
        val list = "- 1 Bund Thymian\n- 0,5 Blöcke Gruyère, herzhafter Alpenkäse\n- 1 l Gemüsebrühe\n- 300 g Orecchiette-Nudeln\n- 4 Gemüsezwiebeln\n- 2 EL Butter"
        for ((title, text) in listOf("Einkaufsliste: One Pot" to list, "Einkaufsliste One Pot" to list, "One Pot" to "Einkaufsliste:\n$list", "One Pot" to list.replace("- ", ""))) {
            val r = Planner.inlineRecipes(title, text).single()
            assertEquals("One Pot", r.title)
            assertEquals(6, r.ingredients.size)
        }
        assertEquals("Einkaufsliste", Planner.cleanTitle("Einkaufsliste"))
    }

    @Test fun schlichteListen() {
        fun names(text: String) = Planner.inlineRecipes("X", text).flatMap { r -> r.ingredients.map { it.name } }
        assertEquals(listOf("Rote Bete", "Apfel", "Feta", "Walnüsse"), names("Rote Bete\nApfel\nFeta\nWalnüsse"))
        assertEquals(listOf("Rote Bete", "Apfel", "Feta"), names("Rote Bete, Apfel, Feta"))
        assertEquals(listOf("Mais", "Reis"), names("1 Dose Mais, 280 g\n200 g Reis\nAlles vermengen."))
        for (other in listOf("Hauptstraße 5\n10115 Berlin\nTel. 0301234", "Anna\nPeter\nJonas", "Tisch für 4 Personen reserviert", "Bitte 10 Minuten früher kommen.\nRaum 5",
            "https://example.org/termin", "")) assertEquals(emptyList(), names(other), other)
        assertEquals("Lasagne", Planner.cleanTitle("Abendessen: Lasagne (4 Personen)"))
        assertEquals("Lasagne", Planner.cleanTitle("Lasagne"))
    }

    @Test fun vorlage() {
        val (salad, extra) = Planner.inlineRecipes("Nudelsalat für 4 Personen", examples[0])
        assertEquals("Nudelsalat" to 4, salad.title to salad.servings)
        assertEquals(listOf(listOf("300 g Gabelspaghetti", "1 Glas Miracel Whip Vegan", "2 Paprika", "1 Dose Mais"),
            listOf("200 g Tofu", "1 EL Zucker", "Salz")), salad.ingredients.split())
        assertEquals(listOf("1 Flasche Condimento Bianco"), extra.ingredients.map { it.toString() })
        val steps = listOf("Tofu würfeln und 10 Minuten anbraten.", "Nudeln kochen und abkühlen lassen.", "Alles vermengen und über Nacht durchziehen lassen.")
        assertEquals(steps, RecipeParser.steps(salad.text))
        assertEquals(steps, RecipeParser.steps(salad.toMarkdown()))
        assertEquals("10 Min.", Cooking.timers(steps[0]).single().label)
    }

    @Test fun mehrereGerichte() {
        val found = Planner.inlineRecipes("Buffet", examples[1])
        assertEquals(listOf("Rote-Bete-Salat", "Avocadocreme"), found.map { it.title })
        assertEquals(listOf("Avocado pürieren und mit Frischkäse vermengen.", "Mit Zitronensaft abschmecken."), RecipeParser.steps(found[1].text))
        assertEquals(listOf("Rote Bete und Äpfel würfeln.", "Feta darüber geben."), RecipeParser.steps(found[0].text))
    }

    @Test fun nurName() {
        assertEquals("Feta Spinat Muffins", Planner.dishName("Abendessen", "Rezept: Feta Spinat Muffins"))
        assertEquals("Feta Spinat Muffins", Planner.bestMatch("Feta Spinat Muffins", listOf("Avocadocreme", "Feta Spinat Muffins")) { it })
        for (task in listOf("Grill-Salate vorbereiten: Tofu auftauen, einkaufen", "Tofu auftauen", "Vorbereitung Grillfest", "Grillfest: Bohnen einweichen", "Lachs rausholen", "Salate vorbereiten!", "Vorbereitung: Tofu auftauen", "Vorbereitung: Nudelsalat", "vorbereitung : Chili, Quiche"))
            assertTrue(Planner.isPreparation(task), task)
        for (dish in listOf("Nudelsalat für 4 Personen", "Curry, vorher Tofu auftauen", "Lasagne (Vorbereitung 20 Minuten)", "Eingelegte Gurken", "Abendessen: Lasagne", "Einkaufsliste: Drogerie", "Einkaufen", "Drogerie"))
            assertFalse(Planner.isPreparation(dish), dish)
        assertNull(Planner.bestMatch("Tofu auftauen", listOf("Avocadocreme", "Nudelsalat")) { it })
        assertEquals(emptyList(), Planner.inlineRecipes("Grillfest", "Mit Rad. Decke mitbringen, Tofu auftauen."))
        for (text in listOf("Einkaufsliste:\nKlopapier", "<b>Einkaufsliste:</b><br>Klopapier", " \n**Einkaufsliste:** Klopapier")) assertTrue(Planner.isErrand(text), text)
        for (text in listOf("", "2 Eier\n100 g Mehl", "Siehe Einkaufsliste: Drogerie")) assertFalse(Planner.isErrand(text), text)
    }

    @Test fun andereTermineSindKeineEinkaufslisten() {
        val events = listOf(
            "Elternabend – Termin geschätzt" to "Halbjahr 2 2026\n12. Mai 2026 nach Schulschluss\n2 Punkte beachten:\n- Kasse\n- Ausflug 2026",
            "Sammelbilder" to "Aktueller Stand: 40 EUR\n- 2 Käufe\n- 12 Stück im Album\n- Preis: 60 EUR",
            "Auto wegbringen" to "Werkstatt\n2 Reifen wechseln\n1 Ölwechsel\nTÜV",
            "Geburtstagsfeier" to "3 Kinder\n2 Erwachsene\nKuchen",
            "Flug" to "Abflug 10:35 Terminal 2\nSitz 12A\n2 Gepäckstücke\n1 Handgepäck",
            "Packliste" to "3 T-Shirts\n2 Hosen\n1 Zahnbürste\nSonnencreme",
        )
        for ((title, text) in events) assertEquals(emptyList<Recipe>(), Planner.inlineRecipes(title, text), title)
    }

    @Test fun unbekannteZutatenGehenNichtVerloren() {
        val ramen = Planner.inlineRecipes("Ramen", "2 Pack Shoyu\n2 Eier\nPak Choi\nNori\nEnoki").single()
        assertEquals(listOf("Shoyu", "Eier", "Pak Choi", "Nori", "Enoki"), ramen.ingredients.map { it.name })
    }
}
