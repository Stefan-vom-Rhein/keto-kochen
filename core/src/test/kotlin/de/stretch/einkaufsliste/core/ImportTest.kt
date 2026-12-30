package de.stretch.einkaufsliste.core

import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Alte Rezeptsammlungen in allen möglichen Formaten */
class ImportTest {
    private val folder = Files.createTempDirectory("import").toFile().apply { deleteOnExit() }
    private val errors = mutableListOf<String>()
    private val importer = Importer(folder, { "# Aus dem PDF\n\nZutaten:\n200 g Mehl\n3 Eier" }, { "# Vom Foto\n\nZutaten:\n200 g Mehl\n3 Eier" }) { name, reason -> errors += "$name: $reason" }

    private fun read(name: String, bytes: ByteArray): List<Recipe> = File.createTempFile("test", null, folder).let { f -> f.writeBytes(bytes); try { importer.read(name, f) } finally { f.delete() } }
        .map { it.recipe }.also { assertEquals(0, folder.listFiles()!!.size, "Reste von Zwischendateien") }
    private fun read(name: String, text: String) = read(name, text.toByteArray())
    private fun sample(name: String) = read(name, javaClass.getResourceAsStream("/import/$name")!!.readBytes())
    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } } }.toByteArray()
    private fun gzip(text: String) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
    private fun Recipe.items() = ingredients.map { it.toString() }
    private fun List<Recipe>.titles() = map { it.title }

    private val three = listOf("Käsekuchen", "Linsensuppe mit Würstchen", "Gemüsepfanne")

    private fun check(all: List<Recipe>, servings: Boolean = true) {
        assertEquals(three, all.titles())
        assertEquals(listOf("200 g Mehl", "750 g Magerquark", "3 Eier", "150 g Zucker", "1 Packung Vanillepuddingpulver"), all[0].items())
        assertEquals(listOf("250 g Tellerlinsen", "2 Möhren", "1 Zwiebel", "4 Wiener Würstchen", "1 EL Essig"), all[1].items())
        assertEquals(listOf("1 Zucchini", "1 Paprika", "200 g Champignons", "2 EL Olivenöl"), all[2].items())
        if (servings) assertEquals(listOf<Int?>(12, 4, 2), all.map { it.servings })
        assertTrue(all.all { it.steps.size in 2..3 }, all.map { it.steps }.toString())
        assertContains(all[1].steps.last(), "Würstchen in Scheiben schneiden")
    }

    @Test fun kochbuchAlsDokument() {
        for (name in listOf("kochbuch.docx", "kochbuch.doc", "kochbuch.odt", "schlicht.docx", "schlicht.rtf", "buch.epub")) try { check(sample(name)) } catch (e: Throwable) { throw AssertionError("$name: ${e.message}", e) }
    }

    @Test fun tabellen() {
        for (name in listOf("rezepte.xlsx", "rezepte.xls")) try {
            check(sample(name))
            assertEquals(Diet.VEGAN, sample(name).last().let { Diet.of(it.title, it) })
        } catch (e: Throwable) { throw AssertionError("$name: ${e.message}", e) }
        for (name in listOf("zutaten.xlsx", "zutaten.xls", "zutaten.ods")) {
            val all = sample(name)
            assertEquals(listOf("Käsekuchen", "Rührei", "Pfannkuchen"), all.titles(), name)
            assertEquals(listOf("200 g Mehl", "750 g Magerquark", "3 Eier"), all[0].items(), name)
            assertEquals(listOf("4 Eier", "1,5 EL Butter"), all[1].items(), name)
            assertEquals(listOf("250 g Mehl", "500 ml Milch", "3 Eier"), all[2].items(), name)
            assertEquals(1, all[2].steps.size, name)
        }
        val csv = "Titel;Zutaten;Zubereitung;Portionen\nKäsekuchen;\"200 g Mehl\n750 g \"\"Mager\"\"quark\";Backen.;12\nRührei;4 Eier, 1 EL Butter;In der Pfanne stocken lassen.;2\n"
        read("rezepte.csv", csv.toByteArray(charset("windows-1252"))).let { assertEquals(listOf("Käsekuchen", "Rührei"), it.titles()); assertEquals(listOf("4 Eier", "1 EL Butter"), it[1].items()); assertEquals(12, it[0].servings) }
    }

    @Test fun folien() {
        for (name in listOf("folien.pptx", "folien.ppt.gz", "folien.odp")) sample(name).let { all ->
            assertEquals(three.take(2), all.titles(), name)
            assertEquals(5, all[0].ingredients.size, name + all[0].items())
            assertEquals(3, all[1].steps.size, name + all[1].steps)
        }
    }

    @Test fun json() {
        // Paprika: ein Archiv aus einzeln gepackten Rezepten
        val paprika = """{"name":"Käsekuchen","ingredients":"200 g Mehl\n3 Eier\nFür die Creme:\n750 g Magerquark","directions":"Teig kneten.\n\nBacken.","servings":"12 Stücke","total_time":"1 Std 20 Min","notes":"Schmeckt am nächsten Tag besser.","categories":["Kuchen"],"source_url":"https://example.org/kuchen","photo_data":"AAAA"}"""
        read("Alles.paprikarecipes", zip("Käsekuchen.paprikarecipe" to gzip(paprika), "Zwei.paprikarecipe" to gzip(paprika.replace("Käsekuchen", "Quarkkuchen")))).let { all ->
            assertEquals(listOf("Käsekuchen", "Quarkkuchen"), all.titles())
            assertEquals(listOf("200 g Mehl", "3 Eier", "750 g Magerquark"), all[0].items())
            assertEquals(12, all[0].servings)
            assertEquals("80 Minuten", RecipeParser.time(all[0].text))
            assertEquals(3, all[0].steps.size, all[0].steps.toString())
            assertContains(all[0].toCleanMarkdown(), "### Für die Creme")
            assertContains(all[0].toCleanMarkdown(), "Quelle: https://example.org/kuchen")
        }
        // Tandoor: Archive im Archiv, Zutaten hängen an den Schritten
        val tandoor = """{"name":"Linsensuppe","description":"Omas","keywords":[{"name":"vegan"}],"servings":4,"working_time":15,"waiting_time":30,"steps":[{"name":"","instruction":"Zwiebel anbraten.","ingredients":[{"food":{"name":"Zwiebel"},"unit":null,"amount":1.0,"note":"gewürfelt","is_header":false}]},{"name":"","instruction":"Linsen kochen.","ingredients":[{"food":{"name":"Linsen"},"unit":{"name":"g"},"amount":250.0,"note":"","is_header":false}]}]}"""
        read("export.zip", zip("1.zip" to zip("recipe.json" to tandoor.toByteArray(), "image.jpg" to byteArrayOf(-1, -40, -1)))).single().let { r ->
            assertEquals("Linsensuppe", r.title)
            assertEquals(listOf("1 Zwiebel", "250 g Linsen"), r.items())
            assertEquals(listOf("Zwiebel anbraten.", "Linsen kochen."), r.steps)
            assertEquals("45 Minuten", RecipeParser.time(r.text))
            assertEquals(Diet.VEGAN, Diet.of(r.title, r))
        }
        // Mealie
        read("m.json", """{"name":"Rührei","recipeYield":"2 Portionen","recipeIngredient":[{"title":"Eimasse","note":"","unit":null,"food":{"name":"Eier"},"quantity":4.0,"display":"4 Eier"},{"title":"","note":"zum Braten","unit":{"name":"EL"},"food":{"name":"Butter"},"quantity":1.0}],"recipeInstructions":[{"title":"","text":"Verquirlen."},{"text":"Stocken lassen."}],"notes":[{"title":"Tipp","text":"Schnittlauch dazu"}]}""").single().let { r ->
            assertEquals(listOf("4 Eier", "1 EL Butter"), r.items())
            assertEquals(2, r.servings)
            assertEquals(3, r.steps.size, r.steps.toString())
        }
        // Nextcloud-Kochbuch: Der Ordner trägt den Namen; Fotos daneben sind keine Rezepte.
        val cookbook = """{"@type":"Recipe","name":"Pfannkuchen","recipeYield":4,"recipeIngredient":["250 g Mehl","500 ml Milch"],"recipeInstructions":["Verrühren.","Ausbacken."],"totalTime":"PT0H25M0S"}"""
        assertEquals(listOf("Pfannkuchen"), read("Recipes.zip", zip("Recipes/Pfannkuchen/recipe.json" to cookbook.toByteArray(), "Recipes/Pfannkuchen/full.jpg" to byteArrayOf(-1, -40, -1, 0), "__MACOSX/x" to byteArrayOf(1))).titles())
        // Mehrere in einer Datei, Google Notizen
        assertEquals(listOf("Pfannkuchen", "Waffeln"), read("alle.json", "[$cookbook,${cookbook.replace("Pfannkuchen", "Waffeln")}]").titles())
        assertEquals(listOf("4 Eier", "1 EL Butter"), read("n.json", """{"title":"Rührei","textContent":"Zutaten:\n4 Eier\n1 EL Butter\n\nIn der Pfanne stocken lassen.","isTrashed":false}""").single().also { assertEquals("Rührei", it.title) }.items())
        assertEquals(emptyList(), errors)
    }

    @Test fun xml() {
        val cookml = """<?xml version="1.0" encoding="UTF-8"?><cookml version="1.0"><recipe lang="de" rid="1"><head title="Apfelkuchen" servingqty="8" servingtype="Stück"><cat>Kuchen</cat><hint>Mit Sahne servieren.</hint></head><part title="Teig"><ingredient qty="200" unit="g" item="Mehl"/><ingredient qty="100.0" unit="g" item="Butter"><inote>kalt</inote></ingredient></part><part title="Belag"><ingredient qty="4" unit="" item="Äpfel"/></part><preparation><step>Teig kneten.</step><step>Belegen und backen.</step></preparation></recipe><recipe><head title="Tee" servingqty="1"/><part><ingredient qty="1" unit="Beutel" item="Tee"/><ingredient qty="200" unit="ml" item="Wasser"/></part><preparation><text>Ziehen lassen.</text></preparation></recipe></cookml>"""
        read("k.cml", cookml).let { all ->
            assertEquals(listOf("Apfelkuchen", "Tee"), all.titles())
            assertEquals(listOf("200 g Mehl", "100 g Butter", "4 Äpfel"), all[0].items())
            assertEquals(8, all[0].servings)
            assertEquals(3, all[0].steps.size, all[0].steps.toString())
            assertContains(all[0].toCleanMarkdown(), "### Belag")
        }
        val mycookbook = """<?xml version="1.0" encoding="UTF-8"?><cookbook version="0"><recipe><title>Hefezopf</title><preptime>20 min</preptime><totaltime>3 Std</totaltime><description><li>Osterzopf</li></description><ingredient><li>500 g Mehl</li><li>1 Würfel Hefe</li></ingredient><recipetext><li>Kneten.</li><li>Flechten.</li></recipetext><quantity>12</quantity><url>https://example.org/zopf</url></recipe></cookbook>"""
        read("export.mcb", zip("export_mycookbook.xml" to mycookbook.toByteArray(), "images/1.jpg" to byteArrayOf(-1, -40, -1))).single().let { r ->
            assertEquals("Hefezopf", r.title); assertEquals(listOf("500 g Mehl", "1 Würfel Hefe"), r.items()); assertEquals(12, r.servings); assertEquals(listOf("Kneten.", "Flechten."), r.steps)
            assertEquals("3 Stunden", RecipeParser.time(r.text))
        }
        val gourmet = """<?xml version="1.0"?><!DOCTYPE gourmetDoc><gourmetDoc><recipe id="1"><title>Gulasch</title><yields>4 servings</yields><ingredient-list><ingredient><amount>500</amount><unit>g</unit><item>Rindfleisch</item><key>rindfleisch</key></ingredient><inggroup><groupname>Beilage</groupname><ingredient><amount>300</amount><unit>g</unit><item>Nudeln</item></ingredient></inggroup></ingredient-list><instructions>Fleisch anbraten.

Zwei Stunden schmoren.</instructions></recipe></gourmetDoc>"""
        read("g.grmt", gourmet).single().let { r -> assertEquals("Gulasch", r.title); assertEquals(listOf("500 g Rindfleisch", "300 g Nudeln"), r.items()); assertEquals(2, r.steps.size, r.steps.toString()) }
        val recipeml = """<recipeml version="0.5"><recipe><head><title>Bread</title><yield>2</yield></head><ingredients><ing><amt><qty>500</qty><unit>g</unit></amt><item>flour</item></ing><ing><amt><qty>2</qty><unit>TL</unit></amt><item>Salz</item></ing></ingredients><directions><step>Mix.</step><step>Bake.</step></directions></recipe></recipeml>"""
        assertEquals(listOf("500 g flour", "2 TL Salz"), read("b.xml", recipeml).single().items())
        val mastercook = """<?xml version="1.0"?><mx2 source="MasterCook"><Summ><Nam>Pie</Nam></Summ><RcpE name="Pie"><Serv qty="6"/><IngR name="Mehl" unit="g" qty="300"><INtI>gesiebt</INtI></IngR><IngR name="Äpfel" unit="" qty="3"/><DirS><DirT>Kneten.</DirT><DirT>Backen.</DirT></DirS></RcpE></mx2>"""
        read("p.mx2", mastercook).single().let { r -> assertEquals(listOf("300 g Mehl", "3 Äpfel"), r.items()); assertEquals(6, r.servings); assertEquals(2, r.steps.size) }
        val krecipes = """<krecipes version="1"><krecipes-recipe><krecipes-description><title>Salat</title><yield><amount>2</amount><type>Personen</type></yield></krecipes-description><krecipes-ingredients><ingredient><name>Gurke</name><amount>1</amount><unit></unit></ingredient><krecipes-ingredient-group name="Dressing"><ingredient><name>Öl</name><amount>2</amount><unit>EL</unit></ingredient></krecipes-ingredient-group></krecipes-ingredients><krecipes-directions>Schneiden und mischen.</krecipes-directions></krecipes-recipe></krecipes>"""
        read("s.kreml", krecipes).single().let { r -> assertEquals(listOf("1 Gurke", "2 EL Öl"), r.items()); assertEquals(2, r.servings) }
        // Evernote
        val note = { title: String -> """<note><title>$title</title><content><![CDATA[<?xml version="1.0"?><!DOCTYPE en-note SYSTEM "x"><en-note><h2>Zutaten</h2><div>4 Eier</div><div>1&nbsp;EL Butter</div><h2>Zubereitung</h2><ol><li>Verquirlen.</li><li>Stocken lassen.</li></ol></en-note>]]></content></note>""" }
        read("n.enex", """<?xml version="1.0"?><!DOCTYPE en-export SYSTEM "y"><en-export>${note("Rührei")}${note("Omelett")}</en-export>""").let { all -> assertEquals(listOf("Rührei", "Omelett"), all.titles()); assertEquals(listOf("4 Eier", "1 EL Butter"), all[1].items()); assertEquals(2, all[1].steps.size) }
        assertEquals(emptyList(), errors)
    }

    @Test fun alteKochbuchprogramme() {
        val mealmaster = """MMMMM----- Recipe via Meal-Master (tm) v8.05
 
      Title: Kartoffelsuppe
 Categories: Suppen, Kartoffeln
      Yield: 4 Servings
 
    500 g  Kartoffeln; mehlig
      1    Zwiebel
           -- gehackt
      1 tb Öl
MMMMM---------------------------EINLAGE-------------------------------
      4    Würstchen
      1 bn Petersilie
 
  Kartoffeln schälen und würfeln.
  Alles 20 Minuten kochen.
  
  Mit Petersilie bestreuen.
 
MMMMM

MMMMM----- Recipe via Meal-Master (tm) v8.05
 
      Title: Rührei
 Categories: Eier
      Yield: 2 Servings
 
      4    Eier                                1 tb Butter
      1 pn Salz
 
  Stocken lassen.
 
MMMMM
"""
        read("sammlung.mm", mealmaster.toByteArray(charset("IBM850"))).let { all ->
            assertEquals(listOf("Kartoffelsuppe", "Rührei"), all.titles())
            assertEquals(listOf("500 g Kartoffeln", "1 Zwiebel", "1 EL Öl", "4 Würstchen", "1 Bund Petersilie"), all[0].items())
            assertEquals(4, all[0].servings)
            assertEquals(listOf("4 Eier", "1 Prise Salz", "1 EL Butter"), all[1].items())
            assertContains(all[0].toCleanMarkdown(), "### Einlage")
        }
        val rezkonv = """========== REZKONV-Rezept - RezkonvSuite v0.96f
 
     Titel: Gewürzkuchen
Kategorien: Kuchen, Backen
     Menge: 12 Stücke
 
    250    Gramm  Mehl
      2 TL        Zimt
      4           Eier
============================== GUSS ==============================
    100    Gramm  Schokolade
                  -- gehackt
============================ QUELLE ============================
                  Omas Kochbuch
                  -- Erfasst *RK* 01.01.2001 von
                  -- jemand
 
Alles verrühren und 45 Minuten backen.
 
Schokolade schmelzen, den Kuchen überziehen.
 
:Stichworte     : Gewürz
=====
"""
        read("r.rk", rezkonv.toByteArray(charset("windows-1252"))).single().let { r ->
            assertEquals("Gewürzkuchen", r.title)
            assertEquals(listOf("250 g Mehl", "2 TL Zimt", "4 Eier", "100 g Schokolade"), r.items())
            assertEquals(12, r.servings)
            assertEquals(2, r.steps.size, r.steps.toString())
            assertContains(r.toCleanMarkdown(), "Quelle: Omas Kochbuch")
        }
        read("Pfannkuchen.cook", "---\nservings: 4\n---\n\nCrack the @Eier{3} into a #Schüssel{} and add @Mehl{250%g} and @Salz.\n\n-- Kommentar\nFry for ~{10%Minuten}.").single().let { r ->
            assertEquals("Pfannkuchen", r.title); assertEquals(listOf("3 Eier", "250 g Mehl", "Salz"), r.items()); assertEquals(4, r.servings)
            assertEquals(listOf("Crack the Eier into a Schüssel and add Mehl and Salz.", "Fry for 10 Minuten."), r.steps)
        }
    }

    @Test fun postUndInternetseiten() {
        val body = "<html><body><h1>K=C3=A4sekuchen</h1><h2>Zutaten</h2><ul><li>200 g Mehl</li><li>3 Eier</li></ul><h2>Zubereitung</h2><p>Kneten und =\r\nbacken.</p></body></html>"
        val mail = "From: a@example.org\r\nTo: b@example.org\r\nSubject: =?UTF-8?Q?WG:_K=C3=A4sekuchen?=\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed;\r\n boundary=\"xx\"\r\n\r\n--xx\r\nContent-Type: multipart/alternative; boundary=yy\r\n\r\n--yy\r\nContent-Type: text/plain; charset=utf-8\r\n\r\nSiehe HTML\r\n--yy\r\nContent-Type: text/html; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n$body\r\n--yy--\r\n--xx\r\nContent-Type: text/plain; name=\"suppe.txt\"\r\nContent-Disposition: attachment; filename=\"suppe.txt\"\r\nContent-Transfer-Encoding: base64\r\n\r\n" +
            java.util.Base64.getMimeEncoder().encodeToString("Linsensuppe\n\nZutaten:\n250 g Linsen\n1 Zwiebel\n\nZubereitung:\nKochen.".toByteArray()) + "\r\n--xx--\r\n"
        read("mail.eml", mail).let { all ->
            assertEquals(listOf("Käsekuchen", "Linsensuppe"), all.titles())
            assertEquals(listOf("200 g Mehl", "3 Eier"), all[0].items())
            assertEquals(listOf("Kneten und backen."), all[0].steps)
        }
        val page = """<!DOCTYPE html><html><head><title>Kuchen &amp; Co</title><script type="application/ld+json">{"@graph":[{"@type":"WebPage"},{"@type":"Recipe","name":"K&auml;sekuchen","recipeIngredient":["200 g Mehl"],"recipeInstructions":"Backen."}]}</script></head><body>…</body></html>"""
        assertEquals("Käsekuchen", read("seite.html", page).single().title)
        val list = "<html><head><title>Sammlung</title></head><body>" + three.joinToString("") { "<h2>$it</h2><h3>Zutaten</h3><table><tr><td>200 g</td><td>Mehl</td></tr><tr><td>3</td><td>Eier</td></tr></table><h3>Zubereitung</h3><p>Alles verrühren und backen.</p>" } + "</body></html>"
        read("sammlung.htm", list).let { all -> assertEquals(three, all.titles()); assertEquals(listOf("200 g Mehl", "3 Eier"), all[2].items()) }
    }

    @Test fun sammlungOhneUeberschriften() {
        val text = """OMAS REZEPTE

KARTOFFELSUPPE

500 g Kartoffeln
1 Zwiebel
1 EL Öl

Kartoffeln schälen und würfeln. Alles 20 Minuten kochen.
Guten Appetit!

Rührei mit Speck
für 2 Personen

4 Eier
50 g Speck
1 Prise Salz

Speck anbraten. Eier dazugeben und stocken lassen.

Hefezopf
Ein Klassiker zu Ostern.

Für den Teig:
500 g Mehl
1 Würfel Hefe
250 ml Milch
Für den Guss:
100 g Puderzucker
1 EL Zitronensaft

Den Teig kneten und gehen lassen. Flechten und 35 Minuten backen. Mit dem Guss bestreichen."""
        for (bytes in listOf(text.toByteArray(), text.toByteArray(Charsets.UTF_16), text.toByteArray(Charsets.UTF_16LE), text.toByteArray(charset("IBM850")), text.toByteArray(charset("windows-1252")))) {
            val all = read("alles.txt", bytes)
            assertEquals(listOf("Kartoffelsuppe", "Rührei mit Speck", "Hefezopf"), all.titles())
            assertEquals(listOf("500 g Kartoffeln", "1 Zwiebel", "1 EL Öl"), all[0].items())
            assertEquals(2, all[1].servings)
            assertEquals(5, all[2].ingredients.size, all[2].items().toString())
        }
        // Ein einzelnes Rezept mit mehreren Listen bleibt eines, ebenso eines mit Varianten.
        assertEquals(listOf("Hefezopf"), read("Hefezopf.txt", text.substring(text.indexOf("Für den Teig"))).titles())
        assertEquals(1, read("teig.md", "# Keto-Teig\n\n## Variante: Pizza\n\n### Zutaten\n\n- 200 g Mandelmehl\n- 3 Eier\n\n### Zubereitung\n\n1. Kneten.\n\n## Variante: Focaccia\n\n### Zutaten\n\n- 300 g Mandelmehl\n- 4 Eier\n\n### Zubereitung\n\n1. Kneten.").size)
        val parts = "# Torte\n\nZutaten für den Boden:\n200 g Mehl\n3 Eier\n\nZutaten für die Creme:\n500 g Quark\n200 ml Sahne\n\nZubereitung:\nBoden backen.\nCreme schlagen."
        assertEquals(4, read("torte.md", parts).single().ingredients.size)
    }

    @Test fun andereDateien() {
        assertEquals("Vom Foto", read("scan.jpg", byteArrayOf(-1, -40, -1, -32, 0, 1)).single().title)
        assertEquals("Aus dem PDF", read("ohne Endung", "%PDF-1.4 …").single().title)
        assertEquals(listOf("Vom Foto", "Vom Foto"), read("fotos.zip", zip("a.jpg" to byteArrayOf(-1, -40, -1, -32), "b.JPG" to byteArrayOf(-1, -40, -1, -32))).titles())
        assertEquals("Aus dem PDF", read("Kuchen.pages", zip("Index/Document.iwa" to byteArrayOf(1), "QuickLook/Preview.pdf" to "%PDF-1.4".toByteArray())).single().title)
        // Joplin packt seine Notizen in ein TAR-Archiv.
        val note = "Rührei\n\nZutaten:\n4 Eier\n1 EL Butter\n\nStocken lassen.".toByteArray()
        val head = ByteArray(512).also { h -> "notiz.md".toByteArray().copyInto(h); "%011o".format(note.size).toByteArray().copyInto(h, 124); h[156] = '0'.code.toByte(); "ustar".toByteArray().copyInto(h, 257) }
        assertEquals("Rührei", read("alles.jex", head + note + ByteArray(512 - note.size) + ByteArray(1024)).single().title)
        assertEquals(emptyList(), errors)

        // Kaputtes und Unbekanntes stört den Rest nicht.
        val all = read("gemischt.zip", zip("a.txt" to note, "b.docx" to zip("word/document.xml" to "<kaputt".toByteArray()), "c.rar" to byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 7), "d.bin" to ByteArray(3000) { (it * 7).toByte() }, "e.xls" to byteArrayOf(-48, -49, 17, -32, 1, 2, 3)))
        assertEquals(listOf("Rührei"), all.titles())
        assertEquals(listOf("b.docx", "c.rar", "d.bin", "e.xls"), errors.map { it.substringBefore(':') })
        assertContains(errors[1], "entpacken")
        errors.clear()
        assertEquals(emptyList(), read("leer.txt", ""))
        assertEquals(emptyList(), read("kaputt.zip", byteArrayOf(0x50, 0x4B, 3, 4, 9, 9, 9)))
        assertEquals(2, errors.size, errors.toString())
        // Archive, die sich beim Entpacken endlos aufblähen
        val zeros = zip("0.txt" to ByteArray(1 shl 20))
        val file = File(folder, "bombe").also { it.writeBytes(zip(*(1..80).map { "$it.zip" to zeros }.toTypedArray())) }
        var reason = ""
        Importer(folder, { "" }, { "" }, 1L shl 22) { _, r -> reason = r }.read("bombe.zip", file)
        assertContains(reason, "zu groß")
        // Abbrechen: Was schon gelesen ist, bleibt.
        val seen = mutableListOf<String>()
        val many = (1..9).map { "$it/Rührei $it.md" to { note.inputStream() } }
        val part = Importer(folder, { "" }, { "" }, next = { i, n, name -> seen += "$i von $n: $name"; i < 4 }) { _, _ -> }.read(many)
        assertEquals(listOf("Rührei 1.md", "Rührei 2.md", "Rührei 3.md"), part.map { it.file })
        assertEquals("4 von 9: Rührei 4.md", seen.last())
    }

    /** Zutaten links, Zubereitung rechts, eine Tabelle mit eigener Spalte für die Menge */
    @Test fun spaltenImPdf() {
        fun line(text: String, x: Int, y: Int, size: Int = 10) = ScanLine(text, x.toFloat(), y - 0.8f * size, x + text.length * size * 0.5f, y + 0.2f * size)
        fun words(text: String, x: Int, y: Int, size: Int = 10): List<ScanLine> { var at = x; return text.split(' ').map { w -> line(w, at, y, size).also { at += (w.length + 1) * size / 2 } } }
        val first = words("Käsekuchen", 50, 60, 20) + words("Für 4 Personen", 50, 90) + words("Zutaten", 50, 120, 14) + words("Zubereitung", 300, 120, 14) +
            listOf("200 g" to "Mehl", "750 g" to "Magerquark", "3" to "Eier", "150 g" to "Zucker").flatMapIndexed { i, (a, b) -> words(a, 50, 140 + 14 * i) + words(b, 100, 140 + 14 * i) } +
            listOf("Mehl und Zucker mit den Eiern", "verkneten und den Quark", "unterheben.", "", "Bei 180 °C etwa 60 Minuten", "backen und auskühlen lassen.").flatMapIndexed { i, t -> if (t.isEmpty()) emptyList() else words(t, 300, 140 + 14 * i) }
        val second = words("Rührei", 50, 60, 20) + words("Zutaten", 50, 120, 14) + listOf("4 Eier", "1 EL Butter").flatMapIndexed { i, t -> words(t, 50, 140 + 14 * i) } + words("Zubereitung", 50, 200, 14) + words("Eier in der Butter stocken lassen.", 50, 220)
        val text = Scan.document(listOf(first, second))
        val all = Cookbook.recipes("buch", text)
        assertEquals(listOf("Käsekuchen", "Rührei"), all.titles(), text)
        assertEquals(listOf("200 g Mehl", "750 g Magerquark", "3 Eier", "150 g Zucker"), all[0].items())
        assertEquals(4, all[0].servings)
        assertEquals(listOf("Mehl und Zucker mit den Eiern verkneten und den Quark unterheben.", "Bei 180 °C etwa 60 Minuten backen und auskühlen lassen."), all[0].steps)
        assertEquals(listOf("4 Eier", "1 EL Butter"), all[1].items())
    }

    @Test fun rechnungIstKeinRezept() {
        fun check(text: String) = RecipeParser.isRecipe(read("x.txt", text).single())
        assertEquals(false, check("Rechnung Nr. 4711\n\n2 Stück Toner schwarz 59,90\n1 Stück Tastatur 24,90\n3 Stück USB-Kabel 5,00\n\nBitte überweisen Sie den Betrag bis zum 1. März."))
        assertEquals(true, check("Omas Bester\n\n200 g Mehl\n3 Eier\n1 Prise Salz\n\nVerrühren und backen."))
        assertEquals(true, check("Pancakes\n\nIngredients:\n200 g flour\n3 eggs\n\nInstructions:\nMix and bake."))
        assertEquals(emptyList(), read("leer.md", "\n  \n…\n"))
    }

    /** Ausdruck einer Internetseite: Kopf- und Fußzeile mit Datum und Adresse, zweizeiliger Name, umgebrochene Zeilen */
    @Test fun ausdruckAlsPdf() {
        fun line(text: String, y: Int, size: Int = 10, x: Int = 50) = ScanLine(text, x.toFloat(), y - 0.8f * size, x + text.length * size * 0.5f, y + 0.2f * size)
        val head = { page: Int -> listOf(line("17.02.2011, 19:10 Suppen - example.org", 20, 8), line("https://example.org/suppe?id=1 $page/2", 800, 8)) }
        val first = head(1) + line("Unser Tipp:", 60, 20) + line("Bunte Bohnen-", 90, 20) + line("suppe", 112, 20) + line("Zutaten für 4 Portionen", 150) +
            listOf("\uF0B7 1 große Dose weiße Bohnen (ohne Zusätze)", "\uF0B7 Salz und Pfeffer", "200 ml passierte Tomaten aus dem Garten", "ca 2 EL Öl").mapIndexed { i, t -> line(t, 170 + 14 * i) }
        val second = head(2) + line("Zubereitung", 60) + line("Bohnen abspülen, mit den Tomaten und dem Öl etwa", 80) + line("20 Minuten kochen.", 94)
        val r = Cookbook.recipes("Druck", Scan.document(listOf(first, second))).single()
        assertEquals("Bunte Bohnensuppe", r.title)
        assertEquals(listOf("1 große Dose weiße Bohnen", "Salz", "Pfeffer", "200 ml passierte Tomaten", "2 EL Öl"), r.items())
        assertEquals(listOf("Bohnen abspülen, mit den Tomaten und dem Öl etwa 20 Minuten kochen."), r.steps)
        assertEquals(4, r.servings)
    }
}
