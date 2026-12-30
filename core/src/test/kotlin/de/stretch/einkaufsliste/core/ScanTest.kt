package de.stretch.einkaufsliste.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScanTest {
    /** links,oben,rechts,unten,Text */
    private fun page(text: String) = text.trimIndent().lines().map { l -> l.split(",", limit = 5).let { (a, b, c, d, t) -> ScanLine(t, a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat()) } }

    private val parmesan = page("""
        40,60,150,90,6:35
        900,60,1000,90,85 %
        394,1263,807,1292,Konsistenz entsteht.. Anschließend in
        396,1187,997,1223,1. Alle Zutaten in eine Küchenmaschine (oder Mühle)
        177,939,864,1113,Vegauer Parmesan
        31,1190,112,1225,5 Min.
        30,1222,150,1267,Für 200 g
        396,1227,991,1256,geben und so lange mixen, bis eine parmesanähnliche
        394,1299,961,1328,ein sauberes, verschließbares Glas füllen und bis zu
        37,1300,257,1333,150g Cashewnüsse
        393,1332,803,1368,3–4 Wochen im Kühlschrank lagern.
        35,1336,229,1369,4EL Hefeflocken
        37,1372,191,1405,ITL Meersalz
        35,1410,285,1443,/½TL Knoblauchpulver""")

    @Test fun bildschirmfotoMitZweiSpalten() {
        val r = RecipeParser.parse("Rezept", Scan.text(listOf(parmesan)))
        assertEquals("Veganer Parmesan", r.title)
        assertEquals(listOf("150 g Cashewnüsse", "4 EL Hefeflocken", "1 TL Meersalz", "0,5 TL Knoblauchpulver"), r.ingredients.map { it.toString() })
        assertEquals(listOf("Alle Zutaten in eine Küchenmaschine (oder Mühle) geben und so lange mixen, bis eine parmesanähnliche Konsistenz entsteht.",
            "Anschließend in ein sauberes, verschließbares Glas füllen und bis zu 3–4 Wochen im Kühlschrank lagern."), r.steps)
        assertEquals("""
            # Veganer Parmesan

            Kategorie: Vegan · Zeit: 5 Minuten · Ergibt: 200 g

            ## Zutaten

            - 150 g Cashewnüsse
            - 4 EL Hefeflocken
            - 1 TL Meersalz
            - 0,5 TL Knoblauchpulver

            ## Zubereitung

            1. Alle Zutaten in eine Küchenmaschine (oder Mühle) geben und so lange mixen, bis eine parmesanähnliche Konsistenz entsteht.
            2. Anschließend in ein sauberes, verschließbares Glas füllen und bis zu 3–4 Wochen im Kühlschrank lagern.
        """.trimIndent() + "\n", r.toCleanMarkdown())
    }

    @Test fun kochbuchseite() {
        // Mengen in eigener Spalte, umgebrochene Zeilen, Silbentrennung
        val text = Scan.text(listOf(page("""
            100,80,900,170,Kartoffelsuppe mit Speck
            100,200,420,235,Für 4 Personen
            100,260,250,295,Zutaten
            100,320,200,350,800 g
            230,320,480,350,Kartoffeln
            100,360,150,390,2
            230,360,420,390,Möhren
            100,400,170,430,1 l
            230,400,560,430,Gemüsebrühe
            100,440,180,470,1 EL
            230,440,620,470,Butter oder
            230,480,480,510,Schmalz
            800,260,1050,295,Zubereitung
            800,320,1500,350,1. Kartoffeln und Möhren schälen und würfeln.
            800,360,1500,390,2. In der Butter andünsten, mit der Brühe ab-
            800,400,1500,430,löschen und 20 Minuten kochen.
            800,440,1300,470,3. Pürieren und servieren."""))
        )
        val r = RecipeParser.parse("X", text)
        assertEquals("Kartoffelsuppe mit Speck", r.title)
        assertEquals(4, r.servings)
        assertEquals(listOf("800 g Kartoffeln", "2 Möhren", "1 l Gemüsebrühe", "1 EL Butter oder Schmalz"), r.ingredients.map { it.toString() })
        assertEquals(listOf("Kartoffeln und Möhren schälen und würfeln.", "In der Butter andünsten, mit der Brühe ablöschen und 20 Minuten kochen.", "Pürieren und servieren."), r.steps)
    }

    @Test fun ueberlappendeBildschirmfotos() {
        val first = page("""
            40,60,150,90,9:41
            40,120,600,160,www.beispiel.de/rezepte
            40,200,700,280,Nudelauflauf
            40,300,400,340,Zum Kochbuch hinzufügen
            40,360,300,400,Zutaten
            40,420,400,460,500 g Nudeln
            40,480,400,520,200 g Käse
            40,540,400,580,3 Eier""")
        val second = page("""
            40,60,150,90,9:42
            40,120,600,160,www.beispiel.de/rezepte
            40,200,400,240,200 g Käse
            40,260,400,300,3 Eier
            40,360,400,400,In die Einkaufsliste
            40,420,400,460,Zubereitung
            40,480,900,520,Nudeln kochen und mit den Eiern mischen.
            40,560,900,600,Mit Käse bestreuen und 30 Minuten backen.""")
        val r = RecipeParser.parse("X", Scan.text(listOf(first, second)))
        assertEquals("Nudelauflauf", r.title)
        assertEquals(listOf("500 g Nudeln", "200 g Käse", "3 Eier"), r.ingredients.map { it.toString() })
        assertEquals(listOf("Nudeln kochen und mit den Eiern mischen.", "Mit Käse bestreuen und 30 Minuten backen."), r.steps)
        // Zweimal dasselbe Bild ändert nichts.
        assertEquals(Scan.text(listOf(first)), Scan.text(listOf(first, first)))
    }

    @Test fun lesefehler() {
        val pairs = listOf("ITL Salz" to "1 TL Salz", "|EL Olivenol" to "1 EL Olivenöl", "l/2 Zwiebelu" to "1/2 Zwiebeln", "2O0 g Kase" to "200 g Käse", "bei 18O°C backen" to "bei 180 °C backen",
            "l l Gemusebruhe" to "1 l Gemusebruhe", "Kuchen im Kuhlschrank" to "Kuchen im Kühlschrank", "O 2 Mohren" to "- 2 Möhren", "Il Milch" to "1 l Milch", "250 ml Milch" to "250 ml Milch", "Orangen" to "Orangen")
        assertEquals(pairs.map { it.second }, pairs.map { Scan.fix(it.first) })
        assertEquals("", Scan.text(emptyList()))
        assertEquals("", Scan.text(listOf(emptyList())))
    }

    @Test fun zeilenImBild() {
        // Eine gerade und eine um 10 Grad gedrehte Fläche
        val w = 200
        val map = FloatArray(w * 120) { i ->
            val (x, y) = i % w to i / w
            if (x in 20..79 && y in 10..19) 0.9f
            else if (abs(-(x - 130) * 0.1736f + (y - 80) * 0.9848f) < 6 && abs((x - 130) * 0.9848f + (y - 80) * 0.1736f) < 50) 0.8f
            else if (x == 5 && y == 100) 1f else 0f
        }
        val (a, b) = Scan.boxes(map, w, 120).also { assertEquals(2, it.size) }
        assertEquals(0f, a.angle, 0.01f)
        assertTrue(a.x[0] < 20 && a.x[1] > 79 && a.y[0] < 10 && a.y[3] > 19)
        assertEquals(0.176f, b.angle, 0.03f)
        assertTrue(b.width in 100f..125f && b.height in 11f..30f, "${b.width} ${b.height}")
        assertEquals(0.8f, b.score, 0.01f)
    }
}
