package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.lifecycle.SavedStateHandle
import de.stretch.einkaufsliste.core.Choice
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.Recipe
import de.stretch.einkaufsliste.core.RecipeDraft
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.ShoppingList
import de.stretch.einkaufsliste.core.Sync
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Kalender eines Handys ohne Konto; was die App anlegt, taucht danach auf. */
class OwnCalendar : ReadProvider() {
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        created += uri to values!!
        return Uri.withAppendedPath(uri, "${created.size}")
    }
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor = MatrixCursor(columns).apply {
        if ("instances" in uri.path!!) return@apply
        addRow(arrayOf<Any>(50L, "Geburtstage", "ich", 1, "com.example"))
        created.forEachIndexed { i, (_, v) ->
            addRow(arrayOf<Any>(i + 1L, v.getAsString("calendar_displayName"), v.getAsString("account_name"), v.getAsInteger("sync_events"), v.getAsString("account_type")))
        }
    }

    companion object { val created = mutableListOf<Pair<Uri, ContentValues>>() }
}

/** Was eine App mit mitgelieferten Rezepten kann: von Anfang an eine volle Bibliothek und ein eigener Kalender. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BuiltinTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private fun Recipe.contents() = variants.ifEmpty { listOf(this) }.map { Triple(it.servings, it.ingredients, it.steps) }
    private fun model() = AppModel(app, SavedStateHandle()).also { m -> waitUntil { m.busy == 0 && m.recipes(Source.LIBRARY).isNotEmpty() } }

    @Test fun mitgelieferteRezepte() {
        val names = app.assets.list("rezepte")!!.toList()
        assertEquals(32, names.size)
        assertFalse(names.any { it.startsWith("bayrischkraut") || "oats" in it })
        val recipes = names.associateWith { name -> LocalRecipes(app).parse(name, app.assets.open("rezepte/$name").use { it.readBytes() }) }
        for ((name, recipe) in recipes) {
            val heading = app.assets.open("rezepte/$name").use { it.readBytes().decodeToString() }.lines().first()
            assertEquals(name, heading, "# ${recipe.title}")
            assertTrue("$name: Portionen", recipe.servings != null)
            assertTrue("$name: ${recipe.ingredients}", recipe.ingredients.size >= 3 && recipe.ingredients.count { it.amount != null } * 2 > recipe.ingredients.size)
            assertTrue("$name: ${recipe.steps}", recipe.steps.size >= 2)
            val variants = when (name) {
                "keto-teig.md" -> listOf("Focaccia", "Pizza")
                "avocadocreme.md" -> listOf("Mit Frischkäse", "Mit griechischem Joghurt")
                else -> emptyList()
            }
            assertEquals(name, variants, recipe.variants.map { it.title })
            assertTrue("$name: kein Rezept", RecipeParser.isRecipe(name, recipe))
            // Noch einmal sauber geschrieben bleibt es dasselbe Rezept.
            val again = RecipeParser.parse("", recipe.toCleanMarkdown())
            assertEquals(name, recipe.contents(), again.contents())
        }
        assertEquals(32, recipes.values.map { Sync.key(it.title) }.toSet().size)
        val model = model()
        assertEquals(32, model.recipes(Source.LIBRARY).size)
        val diets = model.recipes(Source.LIBRARY).groupBy({ it.diet }, { it.title })
        assertTrue(diets[Diet.VEGAN]!!.containsAll(listOf("Vegane Spaghetti Carbonara", "Veganes Mett")))
        assertTrue(diets[Diet.KETO]!!.containsAll(listOf("Keto-Gyros", "Keto-Teig für Pizza und Focaccia", "Alfredo mit Zucchini-Nudeln")))
        assertEquals(32, model.allRecipes().size)
    }

    @Test fun eigenesGehtVor() {
        val model = model()
        fun own() = model.recipes(Source.LIBRARY).filter { it.source == Source.LIBRARY }.map { it.title }
        assertEquals(Source.BUILTIN, model.allRecipes().first { it.title == "Avocadocreme" }.source)
        // Schon ohne eigene Dateien ist die Bibliothek gefüllt, der Kalender findet Gerichte darin.
        assertTrue(model.has(Source.LIBRARY, "Avocadocreme"))
        assertFalse(model.has(Source.LIBRARY, "Käsekuchen"))
        val own = RecipeDraft("Avocadocreme", Diet.KETO, "## Zutaten für 1 Portion\n\n- 2 Avocados")
        model.saveReview(own, setOf(Source.LIBRARY))
        waitUntil { model.busy == 0 && own().isNotEmpty() }
        assertEquals("Das eigene steht an der Stelle des mitgelieferten", 32, model.recipes(Source.LIBRARY).size)
        assertEquals(32, model.allRecipes().size)
        assertEquals("Auch ohne Zubereitung", Source.LIBRARY, model.allRecipes().first { it.title == "Avocadocreme" }.source)
        // Die mitgelieferten gehören nicht ins Backup, die eigenen schon.
        assertEquals(1, model.backupSizes()[de.stretch.einkaufsliste.core.Backup.Part.RECIPES])

        // Mitgeliefertes braucht als Favorit keine Kopie, lässt sich ausblenden und auf die Liste setzen.
        val chili = model.recipes(Source.LIBRARY).first { it.title == "Chili" }
        model.toggleFavorite(chili)
        model.addToList(chili)
        waitUntil { model.busy == 0 && model.items.isNotEmpty() }
        assertEquals(listOf("Avocadocreme"), own())
        assertTrue(model.isFavorite(chili))
        model.setHidden(chili, true)
        assertEquals(31, model.recipes(Source.LIBRARY).size)
        assertEquals(32, model.recipes(Source.LIBRARY, all = true).size)
        assertFalse(model.has(Source.LIBRARY, "Chili"))
        assertFalse("Bleibt nach einem Neustart ausgeblendet", model().recipes(Source.LIBRARY).any { it.title == "Chili" })
        model.setHidden(chili, false)

        // Ohne das eigene ist das mitgelieferte wieder da.
        model.deleteFromLibrary(model.recipes(Source.LIBRARY).first { it.title == "Avocadocreme" })
        assertEquals(32, model.recipes(Source.LIBRARY).size)
        assertEquals(emptyList<String>(), own())
    }

    /** Zu welchem Schritt ein Foto gehört, ist fest hinterlegt und muss zu den mitgelieferten Rezepten passen. */
    @Test fun fotosDerRezepte() {
        val model = model()
        val all = model.recipes(Source.LIBRARY).associateWith { model.gallery(it) }
        assertEquals(listOf("Brokkoli-Hähnchen aus dem Ofen", "Burger-Rolle", "Denglish Breakfast", "Eier-Hackpfanne", "Keto-Cheeseburger-Auflauf", "Keto-Philly-Cheesesteak-Pfanne", "Rote-Bete-Salat", "Thunfisch-Rahm", "Zucchini-Nudeln mit Lachs"),
            all.filterValues { it != null }.keys.map { it.title }.sorted())
        for ((ref, gallery) in all) if (gallery != null) {
            val pages = gallery.pages(recipe(ref.id).steps).mapValues { (_, photos) -> photos.map { it.file.removeSuffix(".webp") } }
            val last = recipe(ref.id).steps.indexOfLast { !RecipeParser.isTips(it) } + 1
            assertEquals(ref.title, when (ref.title) {
                "Burger-Rolle" -> mapOf(3 to listOf("01-teig-verstreichen"), 7 to listOf("02-fuellung"), 8 to listOf("03-aufrollen", "04-fertig-gerollt"))
                "Brokkoli-Hähnchen aus dem Ofen" -> mapOf(2 to listOf("01-form"), 4 to listOf("02-kaese-drauf"), 5 to listOf("03-fertig"))
                "Keto-Philly-Cheesesteak-Pfanne" -> mapOf(0 to listOf("01-zutaten"))
                else -> mapOf(last to listOf("01-fertig"))
            }, pages)
            assertEquals(ref.title, if ("Philly" in ref.title) "01-zutaten.webp" else gallery.pictures.last().file, gallery.cover!!.file)
        }
    }

    private fun recipe(name: String) = LocalRecipes(app).parse(name, app.assets.open("rezepte/$name").use { it.readBytes() })
    private fun text(name: String) = app.assets.open("rezepte/$name").use { it.readBytes().decodeToString() }

    /** Mengen, Gewürze, „oder“ und „optional“ in den mitgelieferten Dateien */
    @Test fun zutatenDerRezepte() {
        val chili = recipe("chili.md").ingredients.map { it.toString() }
        assertTrue("$chili", chili.containsAll(listOf("3 kleine Dosen Tomatenmark", "1 EL Kümmel", "1 Prise Salz", "1 Prise Pfeffer")))
        // Jede Zeile der Datei ist genau eine Zutat, in derselben Reihenfolge.
        val lines = app.assets.list("rezepte")!!.flatMap { name ->
            var list = false
            val written = text(name).lines().filter { line -> if (line.startsWith("#")) list = "Zutaten" in line || list && "Zubereitung" !in line; list && line.startsWith("- ") }
            val parsed = recipe(name).run { variants.ifEmpty { listOf(this) } }.flatMap { it.ingredients }
            assertEquals(name, written.size, parsed.size)
            written.zip(parsed)
        }
        val (or, plain) = lines.partition { (line, _) -> " oder " in line }
        assertTrue("${or.size}", or.size >= 15)
        for ((line, ingredient) in or) assertEquals(line, 2, ingredient.options.size)
        for ((line, ingredient) in plain) assertEquals(line, 0, ingredient.options.size)
        // Was optional ist, kauft die App nicht ungefragt.
        assertTrue(lines.count { it.second.optional } >= 8)
        for ((line, ingredient) in lines) assertEquals(line, "(optional)" in line, ingredient.optional)
        assertTrue(lines.filter { it.second.optional }.all { ShoppingList.isHome(it.second) })
        // Gewürze haben eine Menge, sonst stünde beim Kochen nur ihr Name da.
        val spices = setOf("Salz", "Pfeffer", "Muskatnuss", "Oregano", "Paprikapulver", "Pul Biber")
        for (name in app.assets.list("rezepte")!!) for (r in recipe(name).run { variants.ifEmpty { listOf(this) } })
            assertEquals(name, emptyList<String>(), r.ingredients.filter { it.name in spices && it.amount == null }.map { it.name })
    }

    /** Teig für Pizza und Focaccia und die zwei Avocadocremes: nie die Mengen der einen mit den Schritten der anderen */
    @Test fun fassungenGetrennt() {
        for (name in listOf("keto-teig.md", "avocadocreme.md")) assertEquals(name, 2 to 2, text(name).lines().run { count { it.startsWith("### Zutaten") } to count { it == "### Zubereitung" } })
        fun list(choice: Choice) = choice.result().ingredients.map { it.toString() }
        val dough = Choice(recipe("keto-teig.md"))
        assertTrue(dough.needsVariant)
        assertEquals(listOf("150 g Mandelmehl", "25 g Leinsamenmehl", "1 TL Xanthan", "2 TL Backpulver", "0,5 TL Salz", "2 Eier", "3 EL Olivenöl", "80 ml lauwarmes Wasser"), list(dough.choose(0)))
        assertEquals(listOf("130 g Mandelmehl", "20 g Leinsamenmehl", "1 TL Xanthan", "0,5 TL Backpulver", "0,25 TL Salz", "2 Eier", "2 EL Olivenöl", "3 EL lauwarmes Wasser"), list(dough.choose(1)))
        val cream = Choice(recipe("avocadocreme.md"))
        assertTrue(cream.needsVariant)
        assertEquals(listOf("Frischkäse natur" to false, "griechischer Joghurt 0 % Fett" to true), listOf("Frischkäse natur", "griechischer Joghurt 0 % Fett").map { n -> n to list(cream.choose(1)).any { n in it } })
        assertEquals(listOf("Frischkäse natur" to true, "griechischer Joghurt 0 % Fett" to false), listOf("Frischkäse natur", "griechischer Joghurt 0 % Fett").map { n -> n to list(cream.choose(0)).any { n in it } })
        fun stirs(choice: Choice) = listOf("Frischkäse unter die", "Joghurt unter die").filter { text -> choice.current.steps.any { text in it } }
        assertEquals(listOf(listOf("Frischkäse unter die"), listOf("Joghurt unter die")), listOf(stirs(cream.choose(0)), stirs(cream.choose(1))))
        for (choice in listOf(dough, cream).flatMap { c -> listOf(c.choose(0), c.choose(1)) }) assertTrue(choice.title, choice.current.steps.size >= 4)
        // Alle anderen Rezepte gibt es nur in einer Fassung, dort fragt die App nicht.
        assertEquals(30, app.assets.list("rezepte")!!.count { !Choice(recipe(it)).needsVariant })
    }

    /** Was im Kalender steht und was der Nutzer sucht, führt zum richtigen Rezept. */
    @Test fun zuordnungUndSuche() {
        WritableCalendar.rows.clear(); WritableCalendar.access = 700; WritableCalendar.left = Int.MAX_VALUE
        Robolectric.setupContentProvider(WritableCalendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val dough = "Keto-Teig für Pizza und Focaccia"
        val expected = listOf("Pizza" to "$dough (Pizza)", "Pizza-Teig" to "$dough (Pizza)", "Focaccia-Teig für 4 Personen" to "$dough (Focaccia)", "Keto-Teig" to dough, dough to dough,
            "Burger-Rolle" to "Burger-Rolle", "Burger Rolle" to "Burger-Rolle", "Mousse" to "Keto-Kaffee-Mousse", "Kaffee-Mousse" to "Keto-Kaffee-Mousse",
            "Avocadocreme" to "Avocadocreme", "Avocadocreme mit Joghurt" to "Avocadocreme (Mit griechischem Joghurt)", "Avocadocreme mit Frischkäse" to "Avocadocreme (Mit Frischkäse)",
            "Pizza-Omelett" to "Pizza-Omelett", "Omelett" to "Omelett", "Keto-Pizza mit Bayrischkraut" to "Keto-Pizza mit Bayrischkraut", "Burger" to "", "Kaffee" to "", "Lachs mit Frischkäse" to "")
        expected.forEachIndexed { i, (event, _) -> WritableCalendar.put(i + 1L, java.time.LocalDate.now().plusDays(1), event) }
        val model = model()
        model.chooseDays(3)
        model.loadCalendar()
        waitUntil { model.busy == 0 && model.meals.size == expected.size }
        assertEquals(expected, model.meals.sortedBy { it.event.id }.map { it.event.title to model.titleOf(it) })
        // Jedes Rezept findet sich unter seinem eigenen Namen, mit und ohne Bindestrich.
        for (ref in model.allRecipes()) for (query in listOf(ref.title, ref.title.replace('-', ' '), ref.title.uppercase())) assertTrue(query, ref in model.allRecipes().filter { it.matches(query) })
        fun find(query: String) = model.allRecipes().filter { it.matches(query) }.map { it.title }.toSet()
        for (query in listOf("Burger-Rolle", "Burger Rolle")) assertEquals(query, setOf("Burger-Rolle"), find(query))
        for (query in listOf("Mousse", "Kaffee Mousse")) assertEquals(query, setOf("Keto-Kaffee-Mousse"), find(query))
        for (query in listOf("Keto-Teig", "Keto Teig")) assertEquals(query, setOf(dough), find(query))
        for (query in listOf("Avocadocreme", "Avocado Creme")) assertEquals(query, setOf("Avocadocreme"), find(query))
        assertEquals(setOf(dough, "Pizza-Omelett", "Keto-Pizza mit Bayrischkraut"), find("Pizza"))
    }

    /** Von der Einkaufsliste zurück: Jedes Rezept findet sich unter dem Namen, mit dem es dort steht, und zwar gleich in dieser Fassung. */
    @Test fun rezeptZurUeberschrift() {
        val model = model()
        for (ref in model.allRecipes()) {
            model.open(ref)
            waitUntil { model.busy == 0 && model.opened?.ref == ref }
            val recipe = model.opened!!.recipe
            assertEquals(ref.title, recipe.variants.isNotEmpty(), model.opened!!.choice.needsVariant)
            for (i in recipe.variants.indices.toList().ifEmpty { listOf(0) }) {
                val title = Choice(recipe, i).title
                model.opened = null
                model.openDish(title)
                waitUntil { model.busy == 0 }
                assertEquals(title, ref, model.opened?.ref)
                assertEquals(title, model.opened!!.choice.run { assertFalse(needsVariant); this.title })
            }
        }
        assertEquals(emptyList<String>(), model.messages.toList())
    }

    /** „Woche planen“ allein mit den mitgelieferten Rezepten */
    @Test fun wochePlanen() {
        WritableCalendar.rows.clear(); WritableCalendar.access = 700; WritableCalendar.left = Int.MAX_VALUE
        Robolectric.setupContentProvider(WritableCalendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val model = model()
        model.loadCalendar()
        waitUntil { model.busy == 0 && model.calendar != null }
        model.openPlan()
        waitUntil { model.busy == 0 && model.plan != null }
        fun ask(text: String): List<String> { model.askPlan(text); waitUntil { model.busy == 0 && model.isPlanned }; return model.plan!!.days.mapNotNull { it.title } }

        // Mehr Tage als Gerichte: Dann kommt jedes Hauptgericht einmal und sonst nichts.
        val main = ask("40 Tage")
        assertEquals(main.size, main.toSet().size)
        assertEquals(setOf("Avocadocreme", "Rispentomaten-Soße", "Keto-Teig für Pizza und Focaccia", "Keto-Trauben-Walnuss-Focaccia mit Rosmarin und Speck", "Keto-Kaffee-Mousse", "Veganes Mett", "Denglish Breakfast"), model.allRecipes().map { it.title }.toSet() - main.toSet())
        assertTrue(model.plan!!.notes.any { "fehlt ein passendes Rezept" in it })
        // Das Omelett, nicht das Pizza-Omelett
        assertEquals("Omelett", ask("3 Tage keto für 2, heute Omelett").first())
        assertTrue(model.plan!!.days.all { it.dish!!.diet == Diet.KETO })

        model.savePlan(true)
        waitUntil { model.busy == 0 && model.choosing != null }
        assertEquals(3, WritableCalendar.rows.size)
        // Beim Omelett hat man die Wahl zwischen Scampi und Chorizo.
        model.decided(model.choosing!!, model.choosing!!.choices)
        waitUntil { model.busy == 0 && model.items.isNotEmpty() }
        assertTrue(model.items.any { it.name == "Scampi" })
    }

    @Test fun mitgelieferteBearbeiten() {
        FakeFolder.root = File(app.cacheDir, "eigene").apply { mkdirs() }
        File(FakeFolder.root, "Chili.md").writeText("Zutaten:\n- 1 Dose Bohnen\n\nZubereitung:\n1. Kochen.")
        Robolectric.setupContentProvider(FakeFolder::class.java, "test.ordner")
        val model = model()
        model.chooseFolder(android.provider.DocumentsContract.buildTreeDocumentUri("test.ordner", "wurzel"))
        waitUntil { model.busy == 0 && model.recipes(Source.LOCAL).size == 1 }
        fun open(title: String): OpenRecipe { model.open(model.recipes(Source.LIBRARY).first { it.title == title }); waitUntil { model.opened?.recipe?.title == title }; return model.opened!! }
        fun save(open: OpenRecipe, text: String) { model.saveRecipe(open, text); waitUntil { model.busy == 0 && model.opened == null } }

        val omelett = open("Omelett")
        assertTrue(omelett.editable)
        save(omelett, omelett.recipe.text.replace("## Zubereitung", "- 1 Trüffel\n\n## Zubereitung"))
        assertEquals(32, model.recipes(Source.LIBRARY).size)
        assertTrue("1 Trüffel" in open("Omelett").recipe.ingredients.map { it.toString() })
        // Noch einmal geändert bleibt es ein Rezept, auch ohne die Überschrift mit dem Namen.
        save(model.opened!!, "Zutaten:\n- 3 Eier\n\nZubereitung:\n1. Stocken lassen.")
        assertEquals(listOf("3 Eier"), open("Omelett").recipe.ingredients.map { it.toString() })
        assertEquals(32, model.recipes(Source.LIBRARY).size)

        // Umbenannt bleibt das alte nicht daneben stehen; die gleichnamige Datei im Ordner berührt das nicht.
        val chili = open("Chili")
        save(chili, chili.recipe.text.replace("# Chili", "# Scharfes Chili"))
        val titles = model.recipes(Source.LIBRARY).map { it.title }
        assertEquals(32, titles.size)
        assertTrue("Scharfes Chili" in titles && "Chili" !in titles)
        assertEquals(listOf("Chili"), model.recipes(Source.LOCAL).map { it.title })
        assertEquals(33, model.recipes(Source.LIBRARY, all = true).size)

        // Umbenannt überschreibt es kein anderes eigenes Rezept.
        val mett = open("Veganes Mett")
        save(mett, mett.recipe.text.replace("# Veganes Mett", "# Omelett"))
        assertEquals(2, model.recipes(Source.LIBRARY).count { it.title == "Omelett" })
    }

    @Test fun eigenerKalender() {
        OwnCalendar.created.clear()
        Robolectric.setupContentProvider(OwnCalendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val model = model()
        assertEquals(null, model.calendar)
        model.chooseCalendar(50L)
        model.createCalendar()
        waitUntil { model.busy == 0 && model.calendars.size == 2 }
        val (uri, values) = OwnCalendar.created.single()
        assertEquals("true", uri.getQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER))
        assertEquals("LOCAL" to "LOCAL", uri.getQueryParameter("account_type") to values.getAsString("account_type"))
        // Der neue Kalender wird gleich benutzt.
        assertEquals("Einkaufsliste", model.calendars.first { it.id == model.calendar }.run { assertTrue(local); name })
        assertEquals(model.calendar, Store(app).calendar)
    }
}
