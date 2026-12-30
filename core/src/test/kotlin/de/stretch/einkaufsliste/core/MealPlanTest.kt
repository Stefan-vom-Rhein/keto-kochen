package de.stretch.einkaufsliste.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MealPlanTest {
    /** Dienstag */
    private val today = LocalDate.of(2026, 12, 29)
    private fun d(plus: Int) = today.plusDays(plus.toLong())
    private val wed = d(1); private val thu = d(2); private val fri = d(3); private val sat = d(4); private val sun = d(5); private val mon = d(6)
    private fun dates(from: LocalDate, to: LocalDate) = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.toList()
    private fun read(text: String, current: List<LocalDate> = emptyList()) = PlanRequest.read(text, today, current)
    private fun PlanRequest.fixedText() = fixed.mapValues { it.value.wish?.text }

    private val dishes = listOf(
        dish("Lachs mit Spinat", Diet.KETO, "Lachsfilet", "Spinat", "Sahne", minutes = 25),
        dish("Fischstäbchen mit Püree", Diet.OTHER, "Fischstäbchen", "Kartoffeln", "Milch"),
        dish("Lasagne", Diet.OTHER, "Lasagneplatten", "Hackfleisch", "Käse", minutes = 90),
        dish("Gemüselasagne", Diet.OTHER, "Lasagneplatten", "Zucchini", "Käse", minutes = 80),
        dish("Hähnchencurry", Diet.KETO, "Hähnchenbrust", "Kokosmilch", "Paprika", minutes = 30),
        dish("Pilzrahm-Schnitzel", Diet.KETO, "Schweineschnitzel", "Champignons", "Sahne"),
        dish("Linsen-Dal", Diet.VEGAN, "Rote Linsen", "Kokosmilch", "Tomaten", minutes = 35),
        dish("Kürbissuppe", Diet.VEGAN, "Hokkaido", "Kokosmilch", "Zwiebel", minutes = 40),
        dish("Tofupfanne", Diet.VEGAN, "Tofu", "Brokkoli", "Sojasoße", minutes = 20),
        dish("Omelett mit Käse", Diet.KETO, "Eier", "Käse", "Butter", minutes = 10),
        dish("Rinderrouladen", Diet.KETO, "Rinderrouladen", "Speck", "Gurken"),
        dish("Spaghetti mit Tomatensoße", Diet.VEGAN, "Spaghetti", "Tomaten", "Knoblauch", minutes = 20),
        dish("Tomatensoße", Diet.VEGAN, "Tomaten", "Knoblauch"),
        dish("Schokomousse", Diet.OTHER, "Schokolade", "Sahne", "Zucker"),
        dish("Pizzateig", Diet.OTHER, "Mehl", "Hefe"),
    )
    private fun dish(title: String, diet: Diet, vararg ingredients: String, minutes: Int? = null) = Dish(title, title, diet, ingredients.toList(), minutes)
    private val kitchen = MealPlan.Kitchen(dishes)
    private fun plan(text: String, kitchen: MealPlan.Kitchen = this.kitchen, seed: Long = 1) = MealPlan.start(dates(today, d(6)), kitchen, seed).ask(text, today, kitchen)
    private fun MealPlan.on(date: LocalDate) = days.first { it.date == date }
    private fun MealPlan.next(text: String, kitchen: MealPlan.Kitchen = this@MealPlanTest.kitchen) = ask(text, today, kitchen)

    @Test fun zeitraum() {
        val week = dates(today, d(6))
        for ((text, days) in mapOf(
            "7 Tage" to week, "Plan für die nächsten 3 Tage" to dates(today, d(2)), "drei Tage keto" to dates(today, d(2)), "eine Woche" to week, "2 Wochen" to dates(today, d(13)),
            "Wochenplan für 2" to week, "3-Tage-Plan" to dates(today, d(2)), "diese Woche" to dates(today, sun), "nächste Woche" to dates(mon, d(12)), "Plane bitte die kommende Woche" to dates(mon, d(12)),
            "bis Sonntag" to dates(today, sun), "von Montag bis Freitag" to dates(mon, d(10)), "Mittwoch bis Freitag" to dates(wed, fri), "Mo-Fr" to dates(mon, d(10)), "Mi. bis Fr. keto" to dates(wed, fri),
            "am Wochenende" to dates(sat, sun), "fürs Wochenende vegan" to dates(sat, sun), "nächste Woche von Montag bis Mittwoch" to dates(mon, d(8)),
            "ab Donnerstag" to dates(thu, d(8)), "3 Tage ab morgen" to dates(wed, fri), "vom 31.12. bis 2.1." to dates(thu, sat), "bis zum 3. Januar" to dates(today, sun), "2027-01-01 bis 2027-01-03" to dates(fri, sun),
        )) assertEquals(text, days, read(text).days)
        for ((text, days) in mapOf("morgen" to listOf(wed), "heute für 2" to listOf(today), "am 1.1." to listOf(fri), "Montag, Mittwoch und Freitag" to listOf(wed, fri, mon), "morgen was Schnelles" to listOf(wed))) {
            assertNull(text, read(text).days)
            assertEquals(text, days, read(text).only)
        }
        for (text in listOf("Mittwoch Fisch", "Donnerstag auswärts", "Am Wochenende auswärts", "einen Tag Fisch", "keto", "unter 30 Minuten")) assertNull(text, read(text).run { days ?: only })
        assertEquals(setOf(sat, sun), read("Am Wochenende auswärts").free)
        assertEquals(setOf(mon, d(7), d(8)), read("14 Tage, Montag bis Mittwoch frei").free)
        // Am Sonntag selbst bleibt vom Wochenende nur noch dieser Tag.
        assertEquals(listOf(sun), PlanRequest.read("am Wochenende", sun).days ?: PlanRequest.read("am Wochenende", sun).only)
    }

    @Test fun personenErnaehrungUndDauer() {
        for ((text, n) in mapOf("7 Tage für 2" to 2, "für 2 Personen" to 2, "zu zweit" to 2, "für mich" to 1, "für mich alleine" to 1, "wir sind zu viert" to 4, "3 Leute, 5 Tage" to 3, "für vier Personen keto" to 4, "wir sind 5" to 5)) assertEquals(text, n, read(text).people)
        for (text in listOf("für 3 Tage", "für 2 Wochen", "in 30 Minuten")) assertNull(text, read(text).people)
        for ((text, food) in mapOf("keto" to Food.KETO, "7 Tage vegan für 2" to Food.VEGAN, "vegetarische Gerichte" to Food.VEGGIE, "low-carb bitte" to Food.KETO, "nicht mehr vegan" to Food.ALL)) assertEquals(text, food, read(text).food)
        for ((text, minutes) in mapOf("schnell" to 30, "schnelle Gerichte" to 30, "unter 30 Minuten" to 30, "höchstens eine Stunde" to 60, "max. 45 min" to 45, "in unter zwanzig Minuten" to 20, "maximal eine halbe Stunde" to 30)) assertEquals(text, minutes, read(text).minutes)
        assertEquals(true, read("nur Favoriten").favorites)
        assertEquals(listOf("Pilze"), read("ohne Pilze").without.map { it.text.removePrefix("ohne ") })
        assertTrue(read("nur Favoriten").run { some.isEmpty() && every.isEmpty() })
        assertTrue(read("7 Tage keto für 2 Personen, schnell, ohne Pilze").some.isEmpty())
    }

    @Test fun tageUndWuensche() {
        assertEquals(mapOf(wed to "Fisch", fri to "Lasagne"), read("Mittwoch Fisch, Freitag Lasagne").fixedText())
        assertEquals(mapOf(wed to "Fisch", fri to "Lasagne"), read("Mittwoch Fisch und Freitag Lasagne").fixedText())
        assertEquals(mapOf(wed to "Fisch", fri to "Lasagne"), read("Mittwoch Fisch Freitag Lasagne").fixedText())
        assertEquals(mapOf(wed to "Fisch", fri to "Lasagne"), read("Fisch am Mittwoch, Lasagne am Freitag.").fixedText())
        assertEquals(mapOf(wed to "Fisch", fri to "Lasagne"), read("Mittwoch: Fisch\nFreitag: Lasagne").fixedText())
        assertEquals(mapOf(sat to "Hähnchen"), read("am Samstag was mit Hähnchen").fixedText())
        assertEquals(mapOf(mon to "Fisch", wed to "Fisch"), read("Montag und Mittwoch Fisch").fixedText())
        assertEquals(setOf(thu), read("7 Tage, Donnerstag auswärts").free)
        assertEquals(setOf(sat), read("Samstag frei").free)
        assertEquals(setOf(thu, fri), read("Donnerstag und Freitag sind wir nicht da").free)
        assertEquals(PlanRequest.Fixed(read("Samstag Lasagne").fixed[sat]!!.wish, 6), read("Samstag Lasagne für 6").fixed[sat])
        assertEquals(6, read("Samstag für 6 Personen").fixed[sat]!!.people)
        assertEquals(listOf("Fisch"), read("einmal Fisch").some.map { it.text })
        assertEquals(listOf("Fisch", "Fisch", "Suppe"), read("7 Tage, zweimal Fisch und einmal Suppe").some.map { it.text })
        assertEquals(listOf("Suppe"), read("jeden Tag Suppe").every.map { it.text })
        assertEquals(listOf(wed, d(8)), read("14 Tage, jeden Mittwoch Fisch").fixed.keys.toList())
        assertEquals(2, read("ohne Pilze, Zwiebeln und Nüsse").without.size)
        assertEquals(mapOf(thu to "Raclette"), read("Silvester Raclette").fixedText())
        assertEquals(Triple(Food.KETO, 1, 5), read("keine Eier, keto, 5 Tage").run { Triple(food, without.size, days!!.size) })
        assertEquals(30 to listOf("ohne Fisch"), read("7 Tage aber kein Fisch und nicht zu lange").run { minutes to without.map { it.text } })
        assertTrue(read("").isEmpty)
        assertTrue(read("bitte").isEmpty)
    }

    @Test fun nachbessern() {
        val now = dates(today, d(6))
        fun changes(text: String) = read(text, now).changes
        assertEquals(listOf(PlanRequest.Change.Swap(fri, null)), changes("tausche Freitag"))
        assertEquals(listOf(PlanRequest.Change.Swap(fri, null)), changes("Tausch bitte den Freitag aus"))
        assertEquals(listOf(PlanRequest.Change.Swap(fri, null)), changes("Freitag was anderes"))
        assertEquals(listOf(PlanRequest.Change.Swap(fri, null)), changes("Freitag bitte etwas anderes"))
        assertEquals("Fisch", (changes("tausche Freitag gegen Fisch").single() as PlanRequest.Change.Swap).wish!!.text)
        assertEquals(listOf(PlanRequest.Change.Move(fri, sat)), changes("verschiebe Freitag auf Samstag"))
        assertEquals(listOf(PlanRequest.Change.Move(fri, sat)), changes("Verschiebe das Gericht vom Freitag auf den Samstag."))
        assertEquals(listOf(PlanRequest.Change.Move(fri, sat)), changes("vertausche Freitag und Samstag"))
        assertEquals(listOf(PlanRequest.Change.Remove(fri)), changes("streiche Freitag"))
        assertEquals(listOf(PlanRequest.Change.Remove(thu), PlanRequest.Change.Remove(fri)), changes("streiche Donnerstag und Freitag"))
        assertEquals(3, changes("streiche Mittwoch, Donnerstag und Freitag").size)
        val both = read("tausche Freitag, Mittwoch Fisch", now)
        assertEquals(1 to mapOf(wed to "Fisch"), both.changes.size to both.fixedText())
        assertTrue(read("alles neu", now).again)
        assertNull(read("tausche morgen", now).run { days ?: only })
    }

    @Test fun einkaufOhneGericht() {
        val r = read("7 Tage keto, Samstag Drogerie: Klopapier, Katzenfutter, Freitag Lasagne")
        assertEquals(listOf(Errand(sat, "Drogerie", listOf("Klopapier", "Katzenfutter"))), r.errands)
        assertEquals(mapOf(fri to "Lasagne"), r.fixedText())
        assertEquals(Food.KETO to 7, r.food to r.days!!.size)
        assertEquals(listOf(Errand(today, "Einkauf", listOf("2 l Milch", "Brot"))), read("Einkauf: 2 l Milch und Brot").errands)
        assertTrue(read("Mittwoch: Fisch, Salat").errands.isEmpty())
        assertTrue(read("Mittwoch Abendessen: Lasagne").errands.isEmpty())
    }

    /** Kurzform dessen, was die App aus einem Satz liest */
    private fun short(text: String, isNew: Boolean) = PlanRequest.read(text, today, dates(today, mon), isNew).run {
        fun day(d: LocalDate) = MealPlan.name(d).take(2) + d.dayOfMonth
        fun span(l: List<LocalDate>) = if (l.size > 2) "${day(l.first())}-${day(l.last())}" else l.joinToString("+", transform = ::day)
        listOfNotNull(days?.let(::span), only?.let { "nur ${span(it)}" }, people?.let { "P$it" }, food?.name, minutes?.let { "≤$it" }, "Favoriten".takeIf { favorites == true }) +
            without.map { "$it" } + every.map { "immer $it" } + some.map { "mal $it" } + fixed.map { (d, f) -> "${day(d)}=${f.wish ?: ""}${f.people?.let { "/$it" } ?: ""}" } + free.map { "${day(it)} frei" } +
            changes.map { c -> when (c) {
                is PlanRequest.Change.Swap -> "${day(c.date)} tauschen" + (c.wish?.let { " gegen $it" } ?: "")
                is PlanRequest.Change.Move -> "${day(c.from)}>${day(c.to)}"
                is PlanRequest.Change.Remove -> "${day(c.date)} weg"
            } } + errands.map { "${day(it.date)} ${it.title}: ${it.items.joinToString("+")}" } + listOfNotNull("neu".takeIf { again }) + notes.map { "?" }
    }.joinToString(", ")

    /** So, wie man es eben hintippt: ohne Satzzeichen, klein, mit Tippfehlern oder als ganzer Satz */
    @Test fun freieSaetze() {
        for ((text, expected) in listOf(
            "plan mir die woche" to "Di29-Mo4",
            "mach ma plan für nächste woche keto für 2 und freitag fisch bitte" to "Mo4-So10, P2, KETO, Fr8=fisch",
            "naechste woche fuer 2, mitwoch fisch und freitga lasagne" to "Mo4-So10, P2, Mi6=fisch, Fr8=lasagne",
            "nächste woche mo fisch, di suppe, mi frei" to "Mo4-So10, Mo4=fisch, Di5=suppe, Mi6 frei",
            "Hallo, kannst du mir bitte einen Wochenplan für 2 Personen erstellen? Donnerstags sind wir nicht da. Danke!" to "Di29-Mo4, P2, Do31 frei",
            "Bitte plane für 4 Leute die nächsten 5 Tage, nur vegetarische Gerichte, höchstens 40 Minuten, ohne Pilze und ohne Zwiebeln." to "Di29-Sa2, P4, VEGGIE, ≤40, ohne Pilze, ohne Zwiebeln",
            "Mach mir einen Essensplan von Montag bis Freitag, wir sind zu dritt" to "Mo4-Fr8, P3",
            "wochenplan keto aber ohne pilze und mittwoch sind wir weg" to "Di29-Mo4, KETO, ohne pilze, Mi30 frei",
            "Montag Suppe, Dienstag Reste, Mittwoch Pizza, Donnerstag Curry" to "Mo4=Suppe, Mi30=Pizza, Do31=Curry, Di29 frei",
            "Am Freitag hätte ich gerne Lasagne und am Samstag eine Suppe" to "Fr1=Lasagne, Sa2=Suppe",
            "Mittwoch Fisch und Salat" to "Mi30=Fisch und Salat", "Mittwoch Fisch Freitag Lasagne" to "Mi30=Fisch, Fr1=Lasagne",
            "Freitag Frutti di Mare" to "Fr1=Frutti di Mare", "Freitag Lasagne und so" to "Fr1=Lasagne", "kein fleisch am freitag" to "Fr1=kein fleisch",
            "mo-fr keto" to "Mo4-Fr8, KETO", "Mo, Mi, Fr nudeln" to "Mo4=nudeln, Mi30=nudeln, Fr1=nudeln", "sa und so auswärts" to "Sa2 frei, So3 frei",
            "Dienstags Fisch, donnerstags Nudeln, 2 Wochen" to "Di29-Mo11, Di29=Fisch, Di5=Fisch, Do31=Nudeln, Do7=Nudeln",
            "unter der Woche schnell" to "Mo4=schnell, Di29=schnell, Mi30=schnell, Do31=schnell, Fr1=schnell",
            "am Wochenende Lasagne" to "Sa2=Lasagne", "am Wochenende vegan, Montag Fisch" to "Sa2=vegan, So3=vegan, Mo4=Fisch",
            "Freitag um 19 Uhr Lasagne für 4" to "Fr1=Lasagne/4", "31.12. Raclette für 8" to "Do31=Raclette/8",
            "Freitag und Samstag kommen Gäste, da brauchen wir was für 6" to "Fr1=/6, Sa2=/6", "samstag kommt besuch, da was veganes" to "Sa2=veganes",
            "Donnerstag gehen wir essen" to "Do31 frei", "Donnerstag sind wir bei Oma" to "Do31 frei", "heute Fisch, morgen Suppe, übermorgen frei" to "Di29=Fisch, Mi30=Suppe, Do31 frei",
            "5 Gerichte für nächste Woche" to "Mo4-Fr8", "zwei Gerichte mit Fisch" to "mal Fisch, mal Fisch", "3 vegetarische Tage und 2 mit Fisch" to "mal vegetarische, mal vegetarische, mal vegetarische, mal Fisch, mal Fisch",
            "zweimal die Woche Fisch, sonst vegetarisch" to "VEGGIE, mal Fisch, mal Fisch", "7 Tage, davon 2 vegan" to "Di29-Mo4, mal vegan, mal vegan", "keto, aber einmal Nudeln" to "KETO, mal Nudeln",
            "ich habe noch Brokkoli und Sahne" to "mal Brokkoli und Sahne", "Kartoffeln verbrauchen" to "mal Kartoffeln",
            "für 2 Erwachsene und 2 Kinder, 5 Tage" to "Di29-Sa2, P4", "hab keine lust auf fisch" to "ohne fisch", "alles außer Fisch" to "ohne Fisch", "wochenplan ohne kohlenhydrate" to "Di29-Mo4, KETO",
            "meine Lieblingsgerichte, 3 Tage" to "Di29-Do31, Favoriten", "Mittwoch muss es schnell gehen" to "Mi30=schnell", "unter 1,5 Stunden" to "≤90", "überrasch mich" to "",
            "Samstag Drogerie: 2x Klopapier, 1,5 l Seife und Shampoo. Freitag Fisch" to "Fr1=Fisch, Sa2 Drogerie: 2x Klopapier+1,5 l Seife+Shampoo", "Mach es so: Montag Fisch" to "Mo4=Fisch",
            // Was sie nicht versteht oder nicht prüfen kann, sagt sie.
            "nicht so viel Fleisch" to "?", "höchstens zweimal Fleisch" to "?", "Montag bis Mittwoch vegan, danach keto" to "Mo4-Mi6, VEGAN, ?", "glutenfrei für 7 Tage" to "Di29-Mo4, ?", "Eva hat eine Nussallergie" to "?",
        )) assertEquals(text, expected, short(text, true))
        for ((text, expected) in listOf(
            "tausch den freitag bitte" to "Fr1 tauschen", "tausche Freitag gegen Fisch und Samstag gegen Suppe" to "Fr1 tauschen gegen Fisch, Sa2 tauschen gegen Suppe", "tausche Freitag und Mittwoch Fisch" to "Mi30=Fisch, Fr1 tauschen",
            "Freitag bitte was anderes mit Fisch" to "Fr1 tauschen gegen Fisch", "Freitag und Samstag was anderes" to "Fr1 tauschen, Sa2 tauschen", "am Wochenende was anderes" to "Sa2 tauschen, So3 tauschen", "Sonntag gegen Fisch" to "So3 tauschen gegen Fisch",
            "Freitag und Samstag tauschen" to "Fr1>Sa2", "Freitag auf Samstag verschieben" to "Fr1>Sa2", "Freitag fällt aus" to "Fr1 weg", "streiche das Wochenende" to "Sa2 weg, So3 weg",
            "diese Woche kein Fleisch" to "ohne Fleisch", "2 Tage Fisch" to "mal Fisch, mal Fisch", "3 Tage" to "Di29-Do31", "ab Samstag vegan" to "Sa2=vegan, So3=vegan, Mo4=vegan", "Samstag für 6" to "Sa2=/6", "schneller" to "≤30",
            "neue Gerichte bitte" to "neu", "was anderes" to "neu", "passt so" to "", "zu viel Fleisch" to "?",
        )) assertEquals(text, expected, short(text, false))
    }

    @Test fun waehltNurHauptgerichteUndNichtsDoppelt() {
        for (seed in 0L..30L) {
            val plan = plan("7 Tage", seed = seed)
            val titles = plan.days.map { it.title!! }
            assertEquals(titles.size, titles.toSet().size)
            assertTrue("$titles", titles.none { it in setOf("Tomatensoße", "Schokomousse", "Pizzateig") })
            assertTrue(plan.notes.isEmpty())
        }
        assertEquals(plan("7 Tage").days, plan("7 Tage").days)
        assertTrue((0L..10L).map { plan("7 Tage", seed = it).days.map { d -> d.title } }.toSet().size > 5)
        val few = plan("7 Tage vegan ohne Tofu")
        assertEquals(3, few.days.count { it.dish != null })
        assertEquals(listOf("Für 4 Tage fehlt ein passendes Rezept. Kein Gericht kommt doppelt vor."), few.notes)
    }

    @Test fun haeltSichAnDieVorgaben() {
        for (seed in 0L..20L) {
            assertTrue(plan("4 Tage keto", seed = seed).days.all { it.dish!!.diet == Diet.KETO })
            assertTrue(plan("4 Tage vegetarisch", seed = seed).days.none { d -> d.dish!!.ingredients.any { Diet.isMeat(it) } })
            assertTrue(plan("4 Tage unter 30 Minuten", seed = seed).days.all { it.dish!!.minutes!! <= 30 })
            assertFalse(plan("7 Tage ohne Pilze und Fisch", seed = seed).days.any { it.title in setOf("Pilzrahm-Schnitzel", "Lachs mit Spinat", "Fischstäbchen mit Püree") })
            val wishes = plan("7 Tage, Mittwoch Fisch, Freitag Lasagne, Donnerstag auswärts, einmal Suppe", seed = seed)
            assertTrue(wishes.on(wed).title in setOf("Lachs mit Spinat", "Fischstäbchen mit Püree"))
            assertEquals("Lasagne", wishes.on(fri).title)
            assertTrue(wishes.on(thu).free && wishes.on(thu).title == null)
            assertEquals(1, wishes.days.count { it.title == "Kürbissuppe" })
            // Ein Wunsch darf der Ernährungsweise widersprechen, aber nur, wenn er es selbst tut.
            val fish = plan("7 Tage vegetarisch, einmal Fisch", seed = seed)
            assertEquals(1, fish.days.count { d -> d.dish?.ingredients.orEmpty().any { Diet.isMeat(it) } })
            assertEquals("Kürbissuppe", plan("keto, Freitag Suppe", seed = seed).let { it.on(fri).title ?: "Kürbissuppe" })
            assertNull(plan("keto, Freitag Suppe", seed = seed).on(fri).title)
        }
        val favorites = MealPlan.Kitchen(dishes.map { it.copy(favorite = it.title in setOf("Lasagne", "Linsen-Dal")) })
        assertEquals(setOf("Lasagne", "Linsen-Dal"), plan("2 Tage nur Favoriten", favorites).days.map { it.title }.toSet())
        // Ein Gericht ohne Rezept kommt mit seinem Namen in den Kalender.
        val unknown = plan("Freitag Königsberger Klopse")
        assertEquals("Königsberger Klopse", unknown.on(fri).title)
        assertNull(unknown.on(fri).dish)
        assertEquals("Tomatensoße", plan("Freitag Tomatensoße", MealPlan.Kitchen(dishes.filter { !it.title.startsWith("Spag") })).on(fri).title)
    }

    @Test fun sorgtFuerAbwechslung() {
        // Kein Fisch neben Fisch, wenn es anders geht
        var together = 0
        for (seed in 0L..40L) plan("7 Tage", seed = seed).days.zipWithNext().forEach { (a, b) -> if ("FISH" in a.dish!!.theme.map { it.name } && "FISH" in b.dish!!.theme.map { it.name }) together++ }
        assertEquals(0, together)
        val recent = MealPlan.Kitchen(dishes, mapOf("Lasagne" to listOf(d(-2)), "Linsen-Dal" to listOf(d(9))))
        val often = (0L..60L).count { s -> plan("3 Tage", kitchen, s).days.any { it.title == "Lasagne" } }
        val rare = (0L..60L).count { s -> plan("3 Tage", recent, s).days.any { it.title == "Lasagne" } }
        assertTrue("$rare von $often", rare == 0 && often > 5)
    }

    @Test fun bestehendesBleibt() {
        val taken = MealPlan.Kitchen(dishes, taken = mapOf(wed to PlanDay(wed, taken = "Kürbissuppe", known = dishes.first { it.title == "Kürbissuppe" }), thu to PlanDay(thu, dish = dishes[4], event = 12)))
        val plan = plan("7 Tage keto, Mittwoch Lasagne", taken)
        assertEquals("Kürbissuppe", plan.on(wed).taken)
        assertNull(plan.on(wed).title)
        assertTrue(plan.notes.any { "Mittwoch" in it && "bleibt" in it })
        assertEquals(12L to "Hähnchencurry", plan.on(thu).event to plan.on(thu).title)
        assertEquals(1, plan.days.count { it.title == "Hähnchencurry" })
        // Eigenes ändert sich nur auf ausdrücklichen Wunsch.
        assertEquals("Hähnchencurry", plan.next("vegan", taken).on(thu).title)
        val swapped = plan("7 Tage", taken).next("tausche Donnerstag", taken).on(thu)
        assertEquals(12L, swapped.event)
        assertNotEquals("Hähnchencurry", swapped.title)
        // Alle ketogenen stehen schon im Plan.
        assertEquals(listOf("Donnerstag: Etwas anderes Passendes gibt es nicht."), plan.next("tausche Donnerstag", taken).notes.filter { "Donnerstag" in it })
        assertEquals(12L, plan.next("verschiebe Donnerstag auf Samstag", taken).on(sat).event)
    }

    @Test fun nachbessernAmPlan() {
        val plan = plan("7 Tage für 2")
        assertEquals(2, plan.people)
        val swapped = plan.next("tausche Freitag")
        assertNotEquals(plan.on(fri).title, swapped.on(fri).title)
        assertEquals(plan.days.filter { it.date != fri }.map { it.title }, swapped.days.filter { it.date != fri }.map { it.title })
        // Mehrmals getauscht kommt immer etwas Neues, bis alles einmal da war.
        val seen = generateSequence(plan) { it.swap(fri, kitchen) }.take(5).map { it.on(fri).title }.toList()
        assertEquals(5, seen.toSet().size)
        val moved = plan.next("vertausche Freitag und Samstag")
        assertEquals(plan.on(fri).title to plan.on(sat).title, moved.on(sat).title to moved.on(fri).title)
        assertTrue(plan.next("streiche Freitag").on(fri).free)
        assertEquals(plan.on(fri).title, plan.next("streiche Samstag").next("verschiebe Freitag auf Samstag").on(sat).title)
        val without = plan.next("ohne Käse").next("keto").next("Mittwoch Fisch")
        assertEquals("Lachs mit Spinat", without.on(wed).title)
        assertTrue(without.days.mapNotNull { it.dish }.all { it.diet == Diet.KETO && !it.has("Käse") })
        assertEquals(3, plan.next("3 Tage").days.size)
        assertEquals(plan.days.take(3).map { it.title }, plan.next("3 Tage").days.map { it.title })
        assertEquals("Rinderrouladen", plan.pick(fri, dishes[10]).next("vegan").on(fri).title)
        assertNotEquals(plan.days.map { it.title }, plan.next("alles neu").days.map { it.title })
        assertEquals(plan.days, plan.next("hm").days)
        // Findet sich nichts, bleibt das bisherige Gericht.
        val none = plan.next("tausche Freitag gegen Suppe ohne Kokosmilch")
        assertEquals(plan.on(fri).title, none.on(fri).title)
        assertTrue(none.notes.isNotEmpty())
        assertTrue(plan.next("bitte").notes.single().startsWith("Das habe ich nicht verstanden"))
    }

    /** Beim Nachbessern darf statt des Tages auch das Gericht genannt sein. */
    @Test fun nachbessernMitNamen() {
        val plan = plan("7 Tage, Mittwoch Lasagne, Freitag Fisch, Sonntag Königsberger Klopse, Samstag auswärts")
        assertEquals("Kürbissuppe", plan.next("tausche die Lasagne gegen Suppe").on(wed).title)
        assertEquals("Kürbissuppe", plan.next("statt Lasagne lieber Suppe").on(wed).title)
        assertEquals("Lasagne", plan.next("verschiebe die Lasagne auf Samstag").on(sat).title)
        assertEquals("Lasagne", plan.next("tausche Lasagne mit Freitag").on(fri).title)
        assertTrue(plan.next("die Königsberger Klopse streichen").on(sun).free)
        assertTrue(plan.next("lass die Lasagne weg").on(wed).free)
        val fish = plan.next("tausche den Fisch").on(fri)
        assertTrue(fish.title != plan.on(fri).title && fish.wish!!.fits(fish.dish!!))
        // Eine Zutat wegzulassen streicht keinen Tag.
        val without = plan.next("Käse weglassen")
        assertEquals(listOf("ohne Käse"), without.rules.without.map { it.text })
        assertTrue(without.days.none { it.free && it.date != sat } && without.days.mapNotNull { it.dish }.none { it.has("Käse") })
    }

    /** Heißt ein Rezept genau so, ist dieses gemeint und kein ähnliches. */
    @Test fun genauerName() {
        val more = MealPlan.Kitchen(dishes + dish("Omelett", Diet.KETO, "Eier", "Butter", minutes = 10) + dish("Pizza-Omelett", Diet.KETO, "Eier", "Salami", minutes = 20) + dish("Curry-Omelett", Diet.KETO, "Eier", "Curry"))
        for (seed in 0L..30L) {
            for (text in listOf("7 Tage, Freitag Omelett", "Freitag omelett", "7 Tage, am Freitag ein schnelles Omelett", "7 Tage, Freitag Königsberger Klopse oder Omelett")) assertEquals("$text $seed", "Omelett", plan(text, more, seed).on(fri).title)
            assertEquals("$seed", 1, plan("7 Tage, einmal Omelett", more, seed).days.count { it.title == "Omelett" })
            // Auch wenn das Rezept schon an einem anderen Tag steht oder am Freitag ein ähnliches
            val plan = plan("7 Tage", more, seed).next("Freitag Omelett", more)
            assertEquals("$seed", "Omelett", plan.on(fri).title)
            assertEquals("$seed", 7, plan.days.mapNotNull { it.title }.toSet().size)
            assertTrue("$seed", plan.next("einmal Pizza-Omelett", more).days.let { l -> l.any { it.title == "Pizza-Omelett" } && l.any { it.title == "Omelett" } })
            // Abgelehnt kommt es nicht gleich wieder, dann ist ein ähnliches recht.
            assertTrue("$seed", plan.next("tausche Freitag", more).on(fri).title!!.let { it != "Omelett" && "Omelett" in it })
            // Zweimal genannt gibt es einmal genau dieses und einmal ein ähnliches.
            val twice = plan("7 Tage, Freitag Omelett, Samstag Omelett", more, seed)
            assertTrue("$seed", twice.on(fri).title != twice.on(sat).title && setOf(twice.on(fri).title, twice.on(sat).title).run { "Omelett" in this && all { "Omelett" in it!! } })
        }
    }

    @Test fun wuenscheBeimNachbessern() {
        // Fällt der Tag mit dem Wunsch weg, zieht der Wunsch um; ein fest genannter Tag nicht.
        for (seed in 0L..20L) {
            val short = plan("7 Tage, zweimal Fisch", seed = seed).next("3 Tage")
            assertEquals("$seed", 2, short.days.count { d -> d.title in setOf("Lachs mit Spinat", "Fischstäbchen mit Püree") })
        }
        assertEquals(0, plan("7 Tage keto ohne Fisch, Sonntag Suppe").next("3 Tage").days.count { it.wish != null })
        // Eine spätere Vorgabe geht vor, eine im selben Satz nicht.
        val plan = plan("7 Tage, einmal Fisch, Freitag Rouladen")
        assertTrue(plan.next("vegetarisch").days.none { d -> d.dish?.ingredients.orEmpty().any { Diet.isMeat(it) } })
        assertTrue(plan.next("ohne Fisch").days.none { it.title in setOf("Lachs mit Spinat", "Fischstäbchen mit Püree") })
        assertEquals("Rinderrouladen", plan.next("ohne Fisch").on(fri).title)
        // Beim Namen Genanntes kommt trotz anderer Vorgabe, aber mit Hinweis.
        val named = plan("7 Tage keto, unter 30 Minuten, Freitag Lasagne")
        assertEquals("Lasagne" to listOf("Freitag: „Lasagne“ ist nicht keto."), named.on(fri).title to named.notes.filter { "Freitag" in it })
        assertEquals(listOf("Freitag: „Rinderrouladen“ nennt keine Zeit."), plan("3 Tage keto, unter 30 Minuten, Freitag Rouladen").notes.filter { "Freitag" in it })
        assertEquals("Freitag: „Lasagne“ braucht 90 Minuten.", plan("4 Tage unter einer Stunde, Freitag Lasagne").notes.single())
        // Ausgeschlossenes kommt nie.
        assertNull(plan("7 Tage ohne Käse, Freitag Lasagne").on(fri).dish)
        // Lieber ein Fischgericht als eines, in dem auch Fisch sein kann
        val maybe = MealPlan.Kitchen(dishes + dish("Reispfanne", Diet.OTHER, "Reis", "Scampi oder Chorizo"))
        for (seed in 0L..20L) assertNotEquals("Reispfanne", plan("7 Tage, Freitag Fisch", maybe, seed).on(fri).title)
        assertEquals(listOf(MealPlan.name(today)), plan("heute Fisch").days.map { MealPlan.name(it.date) })
        val late = plan("7 Tage").next("1.6.2027 Fisch")
        assertEquals(7 to 1, late.days.size to late.notes.size)
    }

    @Test fun ernaehrungNachZutaten() {
        for (name in listOf("Hackfleisch", "Lachs", "Hühnerbrühe", "Speckwürfel", "Entenbrust", "Muscheln")) assertTrue(name, Diet.isMeat(name))
        for (name in listOf("Rote Linsen", "gehackte Tomaten", "Geschnetzeltes vom Soja", "Muschelnudeln", "vegane Wurst", "Hühnereier", "Fleischtomaten")) assertFalse(name, Diet.isMeat(name))
        for (name in listOf("Sahne", "Eier", "Honig", "Feta")) assertTrue(name, Diet.isAnimal(name))
        for (name in listOf("Kokosmilch", "Hafersahne", "Erdnussbutter", "Reisnudeln", "Eisbergsalat")) assertFalse(name, Diet.isAnimal(name))
    }
}
