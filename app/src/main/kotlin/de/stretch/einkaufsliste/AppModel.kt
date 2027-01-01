package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import de.stretch.einkaufsliste.core.AgentGuide
import de.stretch.einkaufsliste.core.AgentText
import de.stretch.einkaufsliste.core.Backup
import de.stretch.einkaufsliste.core.Choice
import de.stretch.einkaufsliste.core.CloudFile
import de.stretch.einkaufsliste.core.CloudServer
import de.stretch.einkaufsliste.core.Dav
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.Dish
import de.stretch.einkaufsliste.core.Duplicates
import de.stretch.einkaufsliste.core.Errand
import de.stretch.einkaufsliste.core.FoundRecipe
import de.stretch.einkaufsliste.core.Gallery
import de.stretch.einkaufsliste.core.GoogleDocs
import de.stretch.einkaufsliste.core.HttpException
import de.stretch.einkaufsliste.core.Ingredient
import de.stretch.einkaufsliste.core.IngredientParser
import de.stretch.einkaufsliste.core.Login
import de.stretch.einkaufsliste.core.LoginRefused
import de.stretch.einkaufsliste.core.MealPlan
import de.stretch.einkaufsliste.core.Mirror
import de.stretch.einkaufsliste.core.Net
import de.stretch.einkaufsliste.core.Nextcloud
import de.stretch.einkaufsliste.core.Picnic
import de.stretch.einkaufsliste.core.PicnicRecipe
import de.stretch.einkaufsliste.core.Picture
import de.stretch.einkaufsliste.core.Pictures
import de.stretch.einkaufsliste.core.PlanDay
import de.stretch.einkaufsliste.core.Planner
import de.stretch.einkaufsliste.core.Purchase
import de.stretch.einkaufsliste.core.Recipe
import de.stretch.einkaufsliste.core.RecipeDraft
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.Rules
import de.stretch.einkaufsliste.core.Share
import de.stretch.einkaufsliste.core.ShoppingItem
import de.stretch.einkaufsliste.core.ShoppingList
import de.stretch.einkaufsliste.core.Sync
import de.stretch.einkaufsliste.core.TakenEvent
import de.stretch.einkaufsliste.core.UnknownServer
import de.stretch.einkaufsliste.core.Web
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException

/** [BUILTIN]: was die App mitbringt; für den Nutzer ein Teil der Bibliothek. [SERVER]: jeder andere mit WebDAV */
enum class Source(val label: String, val isCloud: Boolean = false) {
    BUILTIN("Bibliothek"), LIBRARY("Bibliothek"), LOCAL("Ordner"),
    GOOGLE("Google Drive", true), MAILBOX("mailbox.org", true), NEXTCLOUD("Nextcloud", true), SERVER("Eigener Server", true),
    PICNIC("Picnic")
}

/** Was die App anbietet; Google Drive gäbe es nur mit der Bibliothek von Google. */
val sources: List<Source> = Source.entries.filter { it != Source.BUILTIN && (it != Source.GOOGLE || Edition.drive != null) }

/** Verweis auf ein Rezept; der Inhalt wird erst beim Öffnen geladen. */
data class RecipeRef(val source: Source, val id: String, val title: String, val info: String = "", val diet: Diet = Diet.OTHER, val variants: List<String> = emptyList()) {
    fun isSame(other: RecipeRef) = source == other.source && id == other.id
    fun matches(query: String) = query.isBlank() || Planner.finds(query, (variants + title).joinToString(" "))

    companion object {
        /** Erst Keto, dann Vegan, dann alles andere, jeweils alphabetisch */
        val order: Comparator<RecipeRef> = compareBy<RecipeRef> { it.diet }.thenBy(Diet.alphabetical) { it.title }
    }
}

/** Ein übernommener Termin, dessen Rezept offen ist: Was von dort auf die Liste kommt, ist für ihn. [event] wie in [Share.event] */
data class Slot(val event: String, val day: Long, val servings: Int?)

/** Ohne [ref] steht das Rezept nur in einem Termin und ist noch nirgends gespeichert. */
data class OpenRecipe(val ref: RecipeRef?, val recipe: Recipe, val editable: Boolean, val slot: Slot? = null, /** Stand der Datei in der Cloud beim Laden */ val file: CloudFile? = null) {
    /** Bleibt, auch wenn es zwischendurch zum Kochen geht oder das Handy gedreht wird. */
    var choice by mutableStateOf(Choice(recipe))
}

/** Das Rezept liegt inzwischen anders da als beim Laden. Ohne Bestätigung speichert die App [text] nicht; [now]: Stand in der Cloud, null, wenn es dort fehlt. */
class Overwriting(val open: OpenRecipe, val text: String, val question: String, val button: String, val now: CloudFile?)

/** [servings] null: so viele, wie im Rezept stehen */
data class CookingSession(val choice: Choice, val servings: Int?, val gallery: Gallery? = null) {
    val recipe get() = choice.recipe
    /** 0: Zutaten bereitstellen, danach ein Schritt pro Seite */
    var page by mutableIntStateOf(0)
    /** Zutaten, die schon bereitstehen */
    var ready by mutableStateOf(emptySet<Int>())
}

/** Die Fotos eines Rezepts groß, beginnend bei [start]; [text]: das Rezept, aus dem die Umlaute der Unterschriften kommen */
class Viewing(val title: String, val gallery: Gallery, val start: Picture, val text: String)

/** Vor dem Übernehmen ist noch zu wählen: eine Fassung oder bei "Parmesan oder Bergkäse" eine Zutat. */
class Choosing(val choices: List<Choice>, val servings: List<Int?>, val done: (List<Choice>) -> Unit)

/** Geöffnetes Backup, aus dem der Nutzer auswählt */
class Restore(val content: Backup.Content, val file: File)

/** Aus einem Text erkannte Rezepte vor dem Übernehmen. */
data class Found(val recipes: List<FoundRecipe>, val eventKey: String? = null)

/** Was über ein Rezept zu sagen ist, solange keine Fassung gewählt ist */
val Recipe.info get() = if (variants.size > 1) "${variants.size} Fassungen: ${variants.joinToString { it.title }}" else count(ingredients.size, "Zutat", "Zutaten")

/** Kennung einer Zutatenliste, unabhängig von Titel und Begleittext. */
private fun Recipe.signature() = (ingredients + variants.drop(1).flatMap { it.ingredients }).map { it.toString().lowercase() }.sorted().joinToString("|")

data class PlannedMeal(
    val event: CalendarEvent,
    val dish: String,
    val inline: List<Recipe>,
    /** Zugeordnete Rezepte; bei "Pizza oder Pasta" beide, gekocht wird eines davon. */
    val refs: List<RecipeRef>,
    val servings: Int?,
    val selected: Boolean = false,
    /** Termine, mit denen die Zutaten auf die Einkaufsliste kamen: er selbst oder einer mit derselben Liste. Leer, solange nichts übernommen ist. */
    val taken: Set<String> = emptySet(),
    /** Was sich im Kalender seither geändert hat, in Worten */
    val change: String? = null,
    /** Titel eines früheren Termins mit denselben Zutaten. */
    val duplicateOf: String? = null,
    /** Fassung des Rezepts, die der Termin nennt */
    val variant: String? = null,
    /** Etwas zu erledigen, zum Beispiel „Tofu auftauen“; zählt nur als Gericht, wenn der Nutzer ein Rezept zuordnet. */
    val preparation: Boolean = false,
) {
    val hasRecipe get() = inline.isNotEmpty() || refs.isNotEmpty()
    val imported get() = taken.isNotEmpty()
    /** Lässt sich übernehmen: steht noch nicht auf der Einkaufsliste oder nicht so, wie es jetzt im Kalender steht */
    val isOpen get() = if (imported) change != null else hasRecipe
    /** Hier wird gekocht, auch wenn die App das Rezept gerade nicht findet. */
    val isDish get() = hasRecipe || imported && !preparation
    val refTitle get() = refs.joinToString(" oder ") { it.title }
    /** Unter diesen Namen kann das Gericht auf der Einkaufsliste stehen. */
    val names get() = listOf(Planner.cleanTitle(dish)) + refs.flatMap { r -> r.variants.filter { variant == null || it == variant }.map { Choice.title(r.title, it) } + r.title } +
        inline.flatMap { r -> r.variants.indices.map { Choice(r, it).title } + r.title }
}

class AppModel(private val app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val store = Store(app)
    private val local = LocalRecipes(app)
    private val calendarSource = CalendarSource(app)

    var items by mutableStateOf(store.loadItems()); private set
    var byDish by mutableStateOf(store.byDish); private set
    fun sortByDish(value: Boolean) { byDish = value; store.byDish = value }
    var busy by mutableStateOf(0); private set
    val messages = mutableStateListOf<String>()

    private fun work(block: suspend () -> Unit): Job = viewModelScope.launch {
        busy++
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            messages += describe(e)
        } finally {
            busy--
        }
    }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun describe(e: Exception): String = when (e) {
        is LoginRefused -> "Der Server hat die Anmeldung gerade abgelehnt. Deine Zugangsdaten bleiben gespeichert, die App versucht es später wieder. Kommt das öfter, prüf dort dein Passwort."
        is HttpException -> when (e.status) {
            401 -> "Anmeldung abgelaufen oder falsch. Bitte neu verbinden."
            403 -> "Zugriff verweigert (403). Sind Drive- und Docs-API im Google-Cloud-Projekt aktiviert?".takeIf { "google" in e.body } ?: "Zugriff verweigert (403)."
            404 -> "Nicht gefunden (404)."
            412 -> "Die Datei wurde dort inzwischen geändert, nichts überschrieben. Bitte aktualisieren."
            423 -> "Die Datei ist dort gerade gesperrt. Versuch es später noch einmal."
            507 -> "Dort ist kein Speicherplatz mehr frei."
            else -> "Serverfehler ${e.status}."
        }
        is LoginException -> e.message + if (e.code == 10 && Edition.OWN_PROJECT) " Der OAuth-Client für diese App fehlt im Google-Cloud-Projekt, siehe README." else ""
        is UnknownServer -> "${e.message} Bitte neu verbinden."
        is UnknownHostException, is SocketException, is SocketTimeoutException, is SSLException -> "Keine Verbindung zum Internet oder zum Server."
        is FileNotFoundException -> "Die Datei ist nicht mehr da oder nicht lesbar."
        is IOException -> e.message ?: "Lesen oder Schreiben hat nicht geklappt."
        is SecurityException -> "Kein Zugriff mehr auf diese Datei. Bitte neu auswählen."
        else -> "Fehler in der App: ${e.message ?: e.javaClass.simpleName}"
    }

    // ---- Einkaufsliste ----

    private fun update(new: List<ShoppingItem>) {
        items = new
        store.saveItems(new)
    }

    /** Heute früh. Als Zustand, denn die App bleibt oft über Mitternacht im Speicher. */
    private var today by mutableStateOf(today())

    fun onStart() {
        // Die App bleibt oft tagelang im Speicher, da zählt jedes Öffnen.
        if (syncing.isNotEmpty() && busy == 0 && System.currentTimeMillis() - lastSync > SYNC_AGAIN) refreshAll()
        if (today == today()) return
        today = today()
        planned = planned.map { if (it.event.begin < today) it.copy(selected = false) else it }
        // Ein Plan von gestern beginnt heute.
        plan = plan?.run { copy(days = days.filter { it.date >= LocalDate.now() }, errands = errands.filter { it.date >= LocalDate.now() }) }?.takeIf { it.days.isNotEmpty() }
        loadCalendar()
    }

    /** Zeitraum der Einkaufsliste */
    var listDays by mutableStateOf(store.listDays); private set
    fun chooseListDays(value: Int) { listDays = value; store.listDays = value }

    /** Bis hierhin reicht ein Zeitraum; der größte zeigt alles. */
    private fun end(days: Int) = if (days == LOOKAHEAD) null else today(days, today)

    /** Was im gewählten Zeitraum gebraucht wird, auch Überfälliges */
    val shown: List<ShoppingItem> by derivedStateOf { items.mapNotNull { it.before(end(listDays)) } }
    /** Einträge, von denen erst danach etwas gebraucht wird */
    val later: Int by derivedStateOf { items.count { it.after(end(listDays)) != null } }
    /** Gerichte im selben Zeitraum, deren Zutaten noch nicht auf der Liste stehen */
    val missing: Int by derivedStateOf { end(listDays).let { end -> planned.count { it.isOpen && it.duplicateOf == null && (end == null || it.event.begin < end) } } }

    /** Davon schon einmal übernommen, aber im Kalender seither geändert */
    val changed: Int by derivedStateOf { end(listDays).let { end -> planned.count { it.change != null && it.duplicateOf == null && (end == null || it.event.begin < end) } } }

    /** Gericht auf der Liste → Kochtag. Nach demselben Tag richtet sich, ob es im gewählten Zeitraum zu sehen ist. */
    val due: Map<String, Long> by derivedStateOf { ShoppingList.due(shown.filter { !it.checked }) }

    /** Die Liste zum Teilen und Speichern */
    fun listText() = ShoppingList.toText(shown, byDish, due) { dayText(it) }

    fun addText(text: String) = update(ShoppingList.add(items, text.lines().flatMap { IngredientParser.parseLine(it) }))
    /** Was erst nach dem gewählten Zeitraum gebraucht wird, bleibt beim Abhaken, Löschen und Bearbeiten unberührt. */
    private fun change(item: ShoppingItem, new: (ShoppingItem) -> ShoppingItem?) = update(ShoppingList.change(items, item.id, end(listDays), new = new))
    fun toggle(item: ShoppingItem) = update(if (item.checked) ShoppingList.uncheck(items, item.id) else ShoppingList.check(items, item.id, end(listDays)))
    fun remove(item: ShoppingItem) {
        change(item) { null }
        if (item.checked) return keepTaken(takenEvents.mapValues { it.value.buy(listOf(item)) })
        // War das die letzte Zutat und nichts gekauft, ist das Gericht nicht mehr auf der Liste. Im Kalender steht es wieder zur Auswahl.
        val gone = item.shares.mapNotNull { takenEvents[it.event] }.filter { e -> e.bought.isEmpty() && items.none { i -> !i.home && i.shares.any(e::has) } }.map { it.event }.toSet()
        if (gone.isEmpty()) return
        update(ShoppingList.withdraw(items) { it in gone })
        release(gone)
    }
    /** Räumt Erledigtes weg. Der Kalender weiß weiter, dass es gekauft ist. */
    fun removeChecked() {
        val (done, open) = items.partition { it.checked }
        update(open)
        keepTaken(takenEvents.mapValues { it.value.buy(done) })
    }
    /** Was fertig gekauft ist, bleibt es. Alles andere lässt sich danach noch einmal übernehmen. */
    fun clear() {
        val done = takenEvents.filterValues { TakenEvent.purchase(listOf(it), items) == Purchase.DONE }.mapValues { it.value.buy(items) }
        update(emptyList())
        keepTaken(done)
        store.oldLists = emptySet()
        planned = planAll(planned.map { it.event })
    }
    /** Doch einkaufen beziehungsweise doch vorhanden. */
    fun setHome(item: ShoppingItem, home: Boolean) = update(items.map { if (it.id == item.id) it.copy(home = home, checked = false) else it })
    fun removeHome() = update(shown.filter { it.home }.fold(items) { list, item -> ShoppingList.change(list, item.id, end(listDays)) { null } })
    fun edit(item: ShoppingItem, text: String, category: String) {
        val parsed = IngredientParser.parseLine(text).firstOrNull() ?: return remove(item)
        change(item) { ShoppingList.edit(it, parsed, category) }
    }

    /** [slot] wie bei [OpenRecipe] */
    fun addIngredients(ingredients: List<Ingredient>, source: String, slot: Slot? = null) {
        // Währenddessen kann der Termin verschoben oder zurückgenommen worden sein.
        val to = slot?.takeIf { it.event in takenEvents }
        update(ShoppingList.add(items, ingredients.map { it.copy(optional = false) }, source, day = to?.day, event = to?.event))
        if (to != null) keepTaken(takenEvents.mapValues { (key, taken) -> if (key == to.event) taken.again(source) else taken })
        val day = to?.day ?: claim()[source]
        messages += "${count(ingredients.size, "Zutat", "Zutaten")} aus „$source“${forDay(day)} hinzugefügt."
    }

    /** Für welchen Tag etwas auf die Liste kam: Im gewählten Zeitraum ist es vielleicht noch nicht zu sehen. */
    private fun forDay(day: Long?) = if (day == null || day < today) "" else " für ${dayText(day)}"

    // ---- Fassungen und "oder" ----

    var choosing by mutableStateOf<Choosing?>(null)
    /** Rezept → zuletzt Gewähltes: erst die Fassung, darunter die Zutaten */
    private var choices = store.choices

    /** Fragt nur nach, wenn es etwas zu wählen gibt. */
    private fun decide(choices: List<Choice>, servings: List<Int?>, done: (List<Choice>) -> Unit) {
        if (choices.none { it.isOpen }) done(choices) else choosing = Choosing(choices, servings, done)
    }

    fun decided(choosing: Choosing, choices: List<Choice>) {
        this.choosing = null
        choices.forEach { remember(it) }
        choosing.done(choices)
    }

    /** Zutaten sind vorbelegt mit dem, was zuletzt gewählt war. Eine Fassung steht nur fest, wenn [variant] sie nennt, sonst wird jedes Mal gefragt. */
    fun choiceOf(recipe: Recipe, variant: String? = null): Choice {
        val saved = choices[Sync.key(recipe.title)].orEmpty().lines()
        fun find(name: String?) = recipe.variants.indexOfFirst { it.title == name }.takeIf { it >= 0 }
        val named = find(variant)
        val choice = Choice(recipe, named ?: find(saved[0]) ?: 0, isSure = named != null)
        return choice.current.ingredients.withIndex().fold(choice) { c, (i, ingredient) ->
            val option = ingredient.options.indexOfFirst { it.name in saved.drop(1) }
            if (option > 0) c.choose(i, option) else c
        }
    }

    /** Die Fassung nennt der Termin selbst, oder das Gericht steht damit schon auf der Einkaufsliste: unter einem der Namen [dishes]. */
    private fun choiceOf(recipe: Recipe, meal: PlannedMeal, dishes: List<String> = dishesOf(meal)) = choiceOf(recipe, meal.variant ?: Choice.variantOf(recipe, dishes))

    /** Wie das Gericht auf der Einkaufsliste heißt; leer, solange es nicht übernommen ist */
    private fun dishesOf(meal: PlannedMeal) = meal.taken.flatMap { takenEvents[it]?.dishes.orEmpty() }

    /** Das Rezept eines Termins samt Fassung, sofern sie feststeht */
    fun titleOf(meal: PlannedMeal): String = meal.refs.singleOrNull()?.let { r -> (meal.variant ?: Choice.variantOf(r.title, r.variants, dishesOf(meal)))?.let { Choice.title(r.title, it) } } ?: meal.refTitle

    fun remember(choice: Choice) {
        if (choice.recipe.variants.isEmpty() && choice.options.isEmpty()) return
        val variant = choice.recipe.variants.getOrNull(choice.variant)?.title.orEmpty().takeIf { choice.variant > 0 }.orEmpty()
        val options = choice.options.filterValues { it > 0 }.keys.sorted().map { choice.chosen(it).name }
        val key = Sync.key(choice.recipe.title)
        choices = if (variant.isEmpty() && options.isEmpty()) choices - key else choices + (key to (listOf(variant) + options).joinToString("\n"))
        store.choices = choices
    }

    /** Setzt das Gewählte auf die Liste; Vorräte stehen dort zur Auswahl. Der Tag des Termins entscheidet, ab wann es zu sehen ist. */
    private fun put(list: List<ShoppingItem>, choice: Choice, servings: Int? = null, event: CalendarEvent? = null): List<ShoppingItem> {
        val ingredients = choice.result().ingredientsFor(servings)
        // Ausdrücklich gewünschte Posten sind nie "bestimmt zu Hause".
        return if (AgentText.isExtra(choice.recipe)) ShoppingList.add(list, ingredients.filter { !it.optional }, choice.title, day = event?.begin, event = event?.key)
        else ShoppingList.addRecipe(list, ingredients, choice.title, event?.begin, event?.key)
    }

    // ---- Rezepte ----

    var folder by mutableStateOf(store.folder); private set
    private var library by mutableStateOf(store.loadLibrary())
    var found by mutableStateOf<Found?>(null)
    private var builtin by mutableStateOf(emptyList<RecipeFile>())
    private var localRecipes by mutableStateOf(emptyList<LocalRecipe>())
    /** Alles, was im Hauptstand liegt, auch was kein Rezept ist oder sich nicht lesen lässt */
    private var masterFiles = emptyList<LocalRecipes.Entry>()
    /** Der Hauptstand: der Rezeptordner, sonst der Speicher der App. Alle abgeglichenen Clouds sind Kopien davon. */
    private val root: Uri get() = folder ?: Uri.fromFile(store.ownFolder)
    /** Ohne Rezeptordner gibt es ihn erst, wenn eine Cloud abgeglichen wird; bis dahin genügt die Bibliothek. */
    private val hasMaster get() = folder != null || syncing.isNotEmpty() || store.ownFolder.exists()
    /** Rezepte im Speicher der App gehören für den Nutzer zur Bibliothek. */
    private val inApp get() = folder == null && hasMaster
    /** Fotos aus dem Hauptstand, nach dem Ordner ihres Rezepts */
    private var pictures by mutableStateOf(emptyMap<String, List<Picture>>())
    private val clouds = Clouds(store, local) { withGoogle(false) { it } }
    private var hidden by mutableStateOf(store.hidden)
    private var picnicSaved by mutableStateOf(emptyList<PicnicRecipe>())
    private var picnicFound by mutableStateOf<List<PicnicRecipe>?>(null)
    var opened by mutableStateOf<OpenRecipe?>(null)

    private class Candidate(val ref: RecipeRef, val file: RecipeFile? = null)

    private fun candidate(source: Source, id: String, file: RecipeFile) = file.recipe.run {
        Candidate(RecipeRef(source, id, title, info, file.diet, variants.map { it.title }), file)
    }

    private fun isShown(file: RecipeFile) = file.key !in hidden && RecipeParser.isRecipe(file.fileName, file.recipe)

    /** [all] zeigt auch Dateien, die nicht als Rezept erkannt oder ausgeblendet wurden. */
    private fun candidates(source: Source, all: Boolean = false): List<Candidate> = when (source) {
        // Ein eigenes Rezept der Bibliothek steht an der Stelle des mitgelieferten mit demselben Namen.
        Source.BUILTIN -> (library.map { it.file.titleKey } + if (inApp || syncing.isNotEmpty()) localRecipes.map { it.titleKey } else emptyList()).toSet().let { own -> builtin.filter { it.titleKey !in own && (all || hideKey(source, it.fileName) !in hidden) } }
            .map { candidate(source, it.fileName, it) }
        Source.LIBRARY -> library.map { candidate(source, it.id, it.file) }
        Source.LOCAL -> localRecipes.filter { all || isShown(it) }.newest(all, { it.key }) { it.modified }.map { candidate(source, it.uri.toString(), it) }
        Source.PICNIC -> picnicSaved.map { Candidate(it.ref()) }
        // Was sich nicht lesen ließ, steht mit seinem Dateinamen da.
        else -> clouds.recipes(source).let { read ->
            clouds.files(source).filter { f -> all || read[f.id]?.let { isShown(it) } ?: (Sync.key(f.name) !in hidden) }.newest(all, { Sync.key(it.name) }) { it.modified }
                .map { f -> read[f.id]?.let { candidate(source, f.id, it) } ?: Candidate(RecipeRef(source, f.id, f.title(), diet = Diet.of(f.name))) }
        }
    }

    private fun PicnicRecipe.ref() = RecipeRef(Source.PICNIC, id, name, info, Diet.of(name))

    fun recipes(source: Source, all: Boolean = false): List<RecipeRef> =
        // Suchtreffer stehen in der Reihenfolge von Picnic.
        picnicFound?.takeIf { source == Source.PICNIC }?.map { it.ref() }
            ?: (if (source == Source.LIBRARY) listOfNotNull(source, Source.BUILTIN, Source.LOCAL.takeIf { inApp }) else listOf(source)).flatMap { candidates(it, all) }.map { it.ref }.sortedWith(RecipeRef.order)

    /** Liegt ein Rezept als Dokument und als PDF vor, zählt die neuere Datei. */
    private fun <T> List<T>.newest(all: Boolean, key: (T) -> String, modified: (T) -> Long): List<T> =
        if (all) this else groupBy(key).values.map { same -> same.maxBy(modified) }

    private fun file(ref: RecipeRef): RecipeFile? = when (ref.source) {
        Source.BUILTIN -> builtin.firstOrNull { it.fileName == ref.id }
        Source.LIBRARY -> library.firstOrNull { it.id == ref.id }?.file
        Source.LOCAL -> localRecipes.firstOrNull { it.uri.toString() == ref.id }
        else -> clouds.recipes(ref.source)[ref.id]
    }

    private fun fileName(ref: RecipeRef) = if (ref.source == Source.LIBRARY) null else file(ref)?.fileName ?: clouds.files(ref.source).firstOrNull { it.id == ref.id }?.name

    /**
     * Fotos zu einem Rezept. Was die App mitbringt, geht vor; der Ordner „Bilder“ ist für alle anderen Rezepte, auch für die in der Bibliothek.
     * Große Fotos, die erst in der Cloud liegen, stehen schon an ihrem Platz, als Vorschau oder mit dem Teller.
     * Der Name muss genau passen, sonst bekäme der Thunfisch-Auflauf die Fotos vom Thunfisch-Rahm.
     */
    fun gallery(ref: RecipeRef?, title: String = ref?.title.orEmpty()): Gallery? {
        if (ref?.source == Source.PICNIC) return null
        val name = photoFolder(ref, title)
        Pictures.builtin(listOf(name, title)) { Photos.ASSET + it }?.let { return it }
        fun Map<String, List<Picture>>.of() = this[name] ?: filterKeys { Sync.key(it) == Sync.key(name) }.values.singleOrNull().orEmpty()
        val here = pictures.of()
        return Pictures.own(here + waiting.of().filter { w -> here.none { it.file.equals(w.file, true) } })
    }

    private fun photoFolder(ref: RecipeRef?, title: String) = ref?.let(::fileName)?.let(::base) ?: title
    /** Der Dateiname ohne Endung; Google-Dokumente haben keine. */
    private fun base(file: String) = if (file.substringAfterLast('.', "").lowercase() in Sync.types) file.substringBeforeLast('.') else file

    var viewing by mutableStateOf<Viewing?>(null)

    /** Ein Google-Dokument verliert beim Speichern seine Formatierung, eine Textdatei nicht. */
    fun isDocument(ref: RecipeRef) = ref.source == Source.GOOGLE && clouds.file(ref).isDoc
    /** Mitgelieferte haben eigene Schlüssel, sonst verschwände mit ihnen auch eine gleichnamige Datei des Nutzers. */
    private fun hideKey(source: Source, fileName: String) = Sync.key(if (source == Source.BUILTIN) "$BUILTIN/$fileName" else fileName)
    private fun hideKey(ref: RecipeRef) = fileName(ref)?.let { hideKey(ref.source, it) }
    fun canHide(ref: RecipeRef) = hideKey(ref) != null
    fun isHidden(ref: RecipeRef) = hideKey(ref)?.let { it in hidden } == true
    fun setHidden(ref: RecipeRef, hide: Boolean) {
        val key = hideKey(ref) ?: return
        hidden = if (hide) hidden + key else hidden - key
        store.hidden = hidden
        opened = null
        replan(ref)
    }

    /** Alle Rezepte, die beim Kalenderabgleich infrage kommen. */
    fun allRecipes(): List<RecipeRef> = known.first

    /** Wird nur neu berechnet, wenn sich eine Rezeptquelle ändert. */
    private val known by derivedStateOf { collectRecipes().let { all -> all to Planner.Matcher(all, { it.variants }) { it.title } } }

    /** Jedes Rezept einmal, auch wenn es in mehreren Quellen liegt. Eigenes geht vor Mitgeliefertem. */
    private fun collectRecipes(): List<RecipeRef> {
        val result = mutableListOf<Candidate>()
        val places = HashMap<String, Int>()
        fun isFile(c: Candidate) = c.ref.source == Source.LOCAL || c.ref.source.isCloud
        fun better(new: Candidate, old: Candidate): Boolean {
            val (a, b) = (new.file ?: return false) to (old.file ?: return true)
            // Nur eine der Fassungen enthält die Zubereitung.
            if (a.hasSteps != b.hasSteps) return a.hasSteps
            return isFile(new) && isFile(old) && a.modified > b.modified && a.recipe.text != b.recipe.text
        }
        for (source in listOf(Source.LIBRARY, Source.LOCAL) + clouds.connected + listOf(Source.BUILTIN, Source.PICNIC)) for (new in candidates(source)) {
            val keys = setOfNotNull(new.file?.key, Sync.key(new.ref.title))
            val i = keys.firstNotNullOfOrNull { k -> places[k]?.takeIf { result[it].ref.source != source } }
            if (i == null) result += new else if (better(new, result[i])) result[i] = new
            keys.forEach { places.putIfAbsent(it, i ?: result.lastIndex) }
        }
        return result.map { it.ref }.sortedWith(RecipeRef.order)
    }

    fun connected(source: Source) = when (source) {
        Source.BUILTIN, Source.LIBRARY -> true
        Source.LOCAL -> folder != null
        Source.PICNIC -> picnic
        else -> source in clouds.connected
    }

    // ---- Favoriten ----

    var favorites by mutableStateOf(store.favorites); private set
    private fun keepFavorites(new: Set<String>) { favorites = new; store.favorites = new }
    fun isFavorite(ref: RecipeRef) = Sync.key(ref.title) in favorites

    /** Jeder Favorit hat eine sauber gegliederte MD-Datei; fehlt sie, wird sie angelegt. */
    fun toggleFavorite(ref: RecipeRef) {
        val key = Sync.key(ref.title)
        if (key in favorites) return keepFavorites(favorites - key)
        keepFavorites(favorites + key)
        if (ref.source == Source.BUILTIN || fileName(ref)?.endsWith(".md", true) == true) return
        work {
            val recipe = fetch(ref).recipe
            val target = targets.first()
            if (recipe.ingredients.isEmpty() || (ref.source != Source.LIBRARY || target != Source.LIBRARY) && markdownIn(target, recipe.title) != null) return@work
            save(recipe.title, recipe.toCleanMarkdown(), setOf(target))
        }
    }

    // ---- Rezepte laden ----

    fun chooseFolder(uri: Uri) {
        app.contentResolver.takePersistableUriPermission(uri, WRITE)
        syncing.forEach { stopSync(it) }
        work {
            syncLock.withLock {
                photoJob?.cancelAndJoin()
                val first = folder == null
                store.folder = uri
                folder = uri
                localRecipes = emptyList()
                masterFiles = emptyList()
                pictures = emptyMap()
                if (first) { moveIn(); adopt() }
            }
            reload(setOf(Source.LOCAL))
            offerSync(clouds.connected)
        }
    }

    /** Der erste Rezeptordner übernimmt den Hauptstand aus der App. Erst wenn eine Datei dort vollständig angekommen ist, geht sie hier weg. */
    private suspend fun moveIn() {
        val from = Uri.fromFile(store.ownFolder)
        load(Source.LOCAL)
        val failed = mutableListOf<String>()
        var moved = 0
        val left = mutableListOf<LibraryRecipe>()
        io {
            val there = masterFiles.associateBy { Sync.Entry(it.uri.toString(), it.name, it.modified, path = it.dir).key }
            for (f in if (store.ownFolder.exists()) local.files(from) else emptyList()) try {
                val bytes = local.bytes(f.uri)
                val entry = Sync.Entry(f.uri.toString(), f.name, f.modified, path = f.dir)
                val old = there[entry.key]
                when {
                    old != null && local.bytes(old.uri).contentEquals(bytes) -> Unit
                    // Im Ordner liegt eine andere Fassung: Beide bleiben, und der Nutzer entscheidet.
                    old != null && entry.extension == "md" -> left += LibraryRecipe(UUID.randomUUID().toString(), titled(bytes.decodeToString(), f.name.substringBeforeLast('.')))
                    else -> {
                        val name = if (old == null) f.name else "${f.name.substringBeforeLast('.')} (App).${f.name.substringAfterLast('.')}"
                        if (!local.bytes(local.createIn(root, f.dir, name, bytes)).contentEquals(bytes)) throw IOException("unvollständig")
                        moved++
                    }
                }
                if (left.isEmpty()) local.delete(f.uri)
            } catch (e: Exception) { failed += f.name }
        }
        if (left.isNotEmpty()) updateLibrary(library + left)
        // Was jetzt in der Bibliothek oder im Ordner steht, braucht der Speicher der App nicht mehr.
        if (failed.isEmpty()) io { store.ownFolder.deleteRecursively() } else messages += "Nicht in den Rezeptordner kopiert: ${failed.joinToString()}"
        load(Source.LOCAL)
        if (moved > 0) messages += "${count(moved, "Datei", "Dateien")} aus der App in den Rezeptordner kopiert."
    }

    /**
     * Eigene Rezepte der Bibliothek kommen als MD-Datei in den Hauptstand und von dort in alle Clouds; danach gibt es sie nur noch dort.
     * Heißt dort schon eines so und steht etwas anderes darin, bleibt es in der Bibliothek, bis der Nutzer entscheidet. Liefert, wie viele neu sind.
     */
    private suspend fun adopt(): Int {
        if (library.isEmpty()) { doubled = emptySet(); return 0 }
        val left = mutableListOf<LibraryRecipe>()
        val seen = mutableSetOf<String>()
        var new = 0
        for (r in library) {
            val same = localRecipes.filter { it.key == r.file.titleKey || it.titleKey == r.file.titleKey }
            when {
                same.any { it.recipe.text.trim() == r.recipe.text.trim() } -> Unit
                same.isNotEmpty() || !seen.add(r.file.titleKey) -> left += r
                else -> try { io { local.create(root, r.recipe.title, r.text) }; new++ } catch (e: IOException) { left += r; messages += "„${r.recipe.title}“ ließ sich nicht ablegen." }
            }
        }
        if (left.size < library.size) updateLibrary(left)
        doubled = left.map { it.id }.toSet()
        if (new > 0) load(Source.LOCAL)
        return new
    }

    fun refresh(source: Source) = work { load(source); rematch() }

    /** Zuletzt gemeldete Dateien; dieselben noch einmal zu nennen, hilft niemandem. */
    private var unreadable = emptyList<String>()

    private suspend fun load(source: Source) {
        if (if (source == Source.LOCAL) !hasMaster else !connected(source)) return
        when (source) {
            Source.BUILTIN, Source.LIBRARY -> if (builtin.isEmpty()) builtin = io {
                app.assets.list(BUILTIN).orEmpty().map { name -> RecipeFile(name, 0, local.parse(name, app.assets.open("$BUILTIN/$name").use { it.readBytes() })) }
            }
            Source.LOCAL -> {
                val failed = mutableListOf<String>()
                try {
                    val files = io { if (folder == null) store.ownFolder.mkdirs(); local.files(root, Sync::isArchive) }
                    localRecipes = io { local.load(files, localRecipes) { failed += it } }
                    masterFiles = files
                    pictures = local.pictures(files)
                } catch (e: SecurityException) {
                    throw IOException("Kein Zugriff auf den Rezeptordner mehr. Bitte neu auswählen.")
                }
                if (failed.isNotEmpty() && failed != unreadable) messages += "Nicht lesbar: ${failed.joinToString()}"
                unreadable = failed
            }
            Source.PICNIC -> {
                picnicFound = null
                picnicSaved = io { picnicClient().run { savedRecipes().ifEmpty { suggestedRecipes() } } }
            }
            else -> try { clouds.load(source) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw IOException("${place(source)}: ${describe(e)}") }
        }
    }

    /** Lädt alle verbundenen Quellen; ein Fehler in einer hält die anderen nicht auf. */
    fun refreshAll() {
        (sources - syncing - (if (syncing.isEmpty()) emptySet() else setOf(Source.LOCAL))).filter { connected(it) || it == Source.LOCAL && hasMaster }.forEach { refresh(it) }
        if (syncing.isNotEmpty()) work { syncAll() }
    }

    private suspend fun fetch(ref: RecipeRef): OpenRecipe = when {
        ref.source == Source.PICNIC -> OpenRecipe(ref, io { picnicClient().recipe(ref.id) }, false)
        ref.source.isCloud -> clouds.read(ref).let { (recipe, file) -> OpenRecipe(ref, recipe, file.isDoc || file.isText, file = file) }
        else -> file(ref)?.let { OpenRecipe(ref, it.recipe, (it as? LocalRecipe)?.editable != false) } ?: throw IOException("Das Rezept ist nicht mehr da.")
    }

    private fun updateLibrary(new: List<LibraryRecipe>) {
        library = new
        store.saveLibrary(new)
    }

    private fun addTexts(texts: List<String>) {
        val known = library.map { it.text }.toSet()
        updateLibrary(library + texts.filter { it !in known }.map { LibraryRecipe(UUID.randomUUID().toString(), it) })
        work { reload(setOf(Source.LIBRARY)) }
    }

    /** Sucht Rezepte in einem geteilten oder eingefügten Text. */
    fun readText(text: String) {
        val link = Web.link(text)
        if (link != null) { work { val page = io { reader.page(link) }; keep(reviews + page) }; return }
        val recipes = AgentText.read(text)
        if (recipes.isEmpty()) messages += "Keine Zutaten im Text erkannt." else { opened = null; found = Found(recipes) }
    }

    fun showMeal(meal: PlannedMeal) { found = Found(meal.inline.map { FoundRecipe(it, AgentText.isExtra(it)) }, meal.event.key) }

    /** Speichert die Rezepte in der Bibliothek und setzt auf Wunsch alles Fehlende auf die Einkaufsliste. */
    fun takeFound(chosen: List<FoundRecipe>, toList: Boolean) {
        fun save() { addTexts(chosen.filter { !it.extra }.map { it.recipe.toMarkdown() }) }
        if (!toList) {
            save()
            found = null
            messages += "In der Bibliothek gespeichert."
            return
        }
        val meal = found?.eventKey?.let { key -> planned.firstOrNull { it.event.key == key } }
        val left = found?.recipes.orEmpty() - chosen.toSet()
        work {
            val last = meal?.let { lastTaken(it.event) }
            fun choice(found: FoundRecipe) = if (meal == null) choiceOf(found.recipe) else choiceOf(found.recipe, meal)
            decide(chosen.map(::choice), chosen.map { null }) { choices ->
                save()
                if (meal == null) { update(choices.fold(items) { list, choice -> put(list, choice) }); claim() }
                else take(listOf(Taking(meal, null, choices, left.map(::choice), last)))
                found = null
                messages += "Gespeichert und auf die Einkaufsliste gesetzt."
            }
        }
    }

    /** Setzt ein Rezept ohne Umweg auf die Einkaufsliste; Vorräte stehen dort zur Auswahl. */
    fun addToList(ref: RecipeRef) = work {
        val recipe = fetch(ref).recipe
        if (recipe.ingredients.isEmpty()) messages += "Keine Zutaten gefunden."
        else decide(listOf(choiceOf(recipe)), listOf(null)) { (choice) ->
            update(put(items, choice))
            val day = claim()[choice.title]
            messages += "„${choice.title}“ steht${forDay(day)} auf der Einkaufsliste."
        }
    }

    /** Steht diese eigene Fassung an der Stelle eines mitgelieferten Rezepts, ist es nach dem Löschen wieder da. */
    fun replacesBuiltin(ref: RecipeRef) = (ref.source == Source.LIBRARY || ref.source == Source.LOCAL && inApp) && builtin.any { it.titleKey == Sync.key(ref.title) && hideKey(Source.BUILTIN, it.fileName) !in hidden }

    fun deleteFromLibrary(ref: RecipeRef) {
        updateLibrary(library.filter { it.id != ref.id })
        opened = null
        replan(ref)
    }

    fun open(ref: RecipeRef) = work { show(fetch(ref)) }

    /** Nennt [variant] keine Fassung, fragt die Rezeptseite zuerst danach. */
    private fun show(open: OpenRecipe, variant: String? = null) {
        opened = open.apply { choice = choiceOf(recipe, variant) }
        fetchPhotos(photoFolder(open.ref, open.recipe.title))
    }

    /** Das gespeicherte Rezept zu einem Gericht und die Fassung, die es nennt; [exact]: nur, wenn es genauso heißt */
    private fun recipeFor(dish: String, exact: Boolean = false): Planner.Match<RecipeRef>? {
        val key = Sync.key(dish)
        val all = allRecipes()
        all.firstOrNull { Sync.key(it.title) == key }?.let { return Planner.Match(it, null) }
        all.firstNotNullOfOrNull { r -> r.variants.firstOrNull { Sync.key(Choice.title(r.title, it)) == key }?.let { Planner.Match(r, it) } }?.let { return it }
        all.firstNotNullOfOrNull { r -> r.variants.firstOrNull { Sync.key(it) == key }?.let { Planner.Match(r, it) } }?.let { return it }
        return known.second.best(dish)?.takeIf { (r, _) -> if (exact) Planner.isSame(dish, r.title) else Planner.covers((r.variants + r.title).joinToString(" "), dish) }
    }

    /** Öffnet das Rezept zu einer Überschrift der Einkaufsliste. */
    fun openDish(dish: String) {
        val shares = shown.filter { !it.checked && !it.home }.flatMap { it.shares }.filter { it.dish == dish && it.event != null }.sortedBy { it.day ?: Long.MAX_VALUE }
        val meals = shares.mapNotNull { it.event }.distinct().mapNotNull { key -> planned.firstOrNull { it.event.key == key } ?: takenEvents[key]?.let { read(CalendarEvent(0, CalendarEvent.begin(key), false, it.title.orEmpty(), it.text)) } }
        openDish(dish, meals, shares.firstOrNull()?.let { s -> s.day?.let { Slot(s.event!!, it, takenEvents[s.event]?.servings) } })
    }

    /** Öffnet das Rezept zu einem Gericht im Kalender; bei mehreren in einem Termin eine Übersicht. */
    fun openMeal(meal: PlannedMeal) {
        if (meal.inline.size > 1) return showMeal(meal)
        val dishes = dishesOf(meal)
        openDish(meal.names.firstOrNull { it in dishes } ?: meal.inline.firstOrNull()?.title ?: meal.refs.firstOrNull()?.title ?: meal.dish, listOf(meal), meal.taken.firstOrNull()?.let { Slot(it, meal.event.begin, meal.servings) })
    }

    /** Ist kein Rezept gespeichert, zeigt die App, was im Termin steht. */
    private fun openDish(dish: String, meals: List<PlannedMeal>, slot: Slot?) = work {
        val own = meals.flatMap { it.inline }.firstOrNull { it.title == dish || Choice.variantOf(it, listOf(dish)) != null } ?: meals.firstOrNull()?.inline?.singleOrNull()
        val refs = meals.flatMap { it.refs }
        // Beschreibt der Termin das Gericht selbst bis zum letzten Schritt, zählt nur ein Rezept, das genauso heißt.
        val saved = recipeFor(dish, exact = own?.hasSteps == true)
        val ref = refs.firstOrNull { Planner.isSame(it.title, dish) } ?: saved?.item ?: refs.singleOrNull()
        val meal = meals.firstOrNull { m -> if (ref == null) own in m.inline else m.refs.any(ref::isSame) }
        fun variant(recipe: Recipe) = Choice.variantOf(recipe, listOf(dish)) ?: saved?.variant?.takeIf { saved.item == ref } ?: meal?.let { it.variant ?: Choice.variantOf(recipe, dishesOf(it)) }
        val open = if (ref != null) fetch(ref) else if (own != null) OpenRecipe(null, own, false) else { messages += "Zu „$dish“ ist kein Rezept gespeichert."; return@work }
        // Ist der Tag vorbei, kauft man für einen anderen ein.
        show(open.copy(slot = slot?.takeIf { it.day >= today }), variant(open.recipe))
    }

    var overwriting by mutableStateOf<Overwriting?>(null); private set
    fun keepOther() { overwriting = null }

    /** [confirmed]: Der Nutzer hat die Warnung gesehen. Überschrieben wird nur, was er dabei gesehen hat; ändert es sich noch einmal, fragt die App noch einmal. */
    fun saveRecipe(open: OpenRecipe, text: String, confirmed: Overwriting? = null) = work {
        overwriting = null
        // Mit Abgleich gilt der Hauptstand: Wer in einer Cloud-Kopie ändert, ändert dort dasselbe Rezept, und von da geht es an alle.
        val twin = open.ref?.takeIf { it.source in syncing }?.let { r -> fileName(r)?.let { f -> localRecipes.filter { it.key == Sync.key(f) }.maxByOrNull { it.modified } } }
            ?.takeIf { it.editable && it.recipe.text.trim() == open.recipe.text.trim() }
        if (twin != null) return@work saveHere(open.copy(ref = RecipeRef(Source.LOCAL, twin.uri.toString(), open.ref.title)), text, confirmed)
        val ref = open.ref ?: return@work
        if (ref.source == Source.LOCAL) return@work saveHere(open, text, confirmed)
        val id = ref.id
        when (ref.source) {
            Source.LIBRARY -> updateLibrary(library.map { if (it.id == id) it.copy(text = titled(text, ref.title)) else it })
            // Das Original steckt in der App, geändert wird eine eigene Fassung an seiner Stelle.
            Source.BUILTIN -> {
                val own = LibraryRecipe(UUID.randomUUID().toString(), titled(text, ref.title))
                updateLibrary(library + own)
                if (own.file.titleKey != Sync.key(ref.title)) setHidden(ref, true)
            }
            else -> {
                val loaded = open.file ?: clouds.file(ref)
                val mime = LocalRecipes.mime(loaded.name.substringAfterLast('.').lowercase())
                val lost = clouds.open(ref.source) { c ->
                    val now = c.current(loaded)
                    if (now == null && confirmed != null && confirmed.now == null) c.uploadNew(loaded.name + if (loaded.isDoc) ".md" else "", if (loaded.isDoc) LocalRecipes.mime("md") else mime, text.toByteArray(), clouds[ref.source]?.folder.orEmpty())
                    else {
                        val base = confirmed?.now ?: loaded
                        if (!base.isSame(now)) return@open Overwriting(open, text, changed(ref.title, place(ref.source), now == null), if (now == null) "Neu anlegen" else "Überschreiben", now)
                        if (c is GoogleDocs && loaded.isDoc) c.writeTo(base, text) else c.uploadTo(base, mime, text.toByteArray())
                    }
                    null
                }
                if (lost != null) { overwriting = lost; return@work }
            }
        }
        forget(id)
        opened = null
        messages += "Gespeichert."
        reload(setOf(if (ref.source == Source.BUILTIN) Source.LIBRARY else ref.source))
    }

    /** Speichert im Hauptstand. Heißt das Gericht jetzt anders, bekommen auch Datei und Foto-Ordner den neuen Namen. */
    private suspend fun saveHere(open: OpenRecipe, text: String, confirmed: Overwriting?) {
        if (confirmed == null) changedHere(open, text)?.let { overwriting = it; return }
        val ref = open.ref!!
        val uri = Uri.parse(ref.id)
        val file = localRecipes.firstOrNull { it.uri == uri }?.fileName
        syncLock.withLock {
            io { local.write(uri, text.toByteArray()) }
            val title = RecipeParser.parse("", text).title
            val name = LocalRecipes.fileName(title)
            if (file != null && title.isNotBlank() && Sync.key(base(file)) == Sync.key(open.recipe.title) && name != LocalRecipes.fileName(open.recipe.title) && (Sync.key(name) == Sync.key(file) || localRecipes.none { it.key == Sync.key(name) })) try {
                io { local.rename(uri, "$name.${file.substringAfterLast('.')}"); if (localRecipes.none { it.fileName != file && Sync.isSameName(base(it.fileName), base(file)) }) local.renamePictures(root, base(file), name) }
                if (isFavorite(ref)) keepFavorites(favorites - Sync.key(ref.title) + Sync.key(title))
            } catch (e: Exception) { messages += "Die Datei „$file“ ließ sich nicht umbenennen." }
        }
        forget(ref.id)
        opened = null
        messages += "Gespeichert."
        reload(setOf(Source.LOCAL), confirmed?.let { file?.let(Sync::key) })
    }

    private fun changed(title: String, place: String, gone: Boolean) =
        if (gone) "„$title“ gibt es bei $place nicht mehr, seit du es hier geöffnet hast. Soll es dort neu angelegt werden?"
        else "„$title“ wurde bei $place geändert, seit du es hier geöffnet hast. Wenn du überschreibst, geht diese Änderung verloren."

    /** Der Abgleich kann die Datei im Ordner ersetzt haben, während sie offen war. Und liegt in einer Cloud eine andere Fassung, ersetzt der nächste Abgleich sie durch die gespeicherte. */
    private suspend fun changedHere(open: OpenRecipe, text: String): Overwriting? {
        val ref = open.ref!!
        val file = localRecipes.firstOrNull { it.uri.toString() == ref.id }?.fileName ?: return null
        fun differs(other: Recipe) = other.text.trim() != open.recipe.text.trim()
        val now = io { local.parse(file, local.bytes(Uri.parse(ref.id))) }
        if (differs(now)) return Overwriting(open, text, "„${ref.title}“ wurde ${if (folder == null) "in der Bibliothek" else "im Rezeptordner"} geändert, seit du es hier geöffnet hast. Wenn du überschreibst, geht diese Änderung verloren.", "Überschreiben", null)
        val other = syncing.sorted().filter { s ->
            clouds.recipes(s).values.filter { it.key == Sync.key(file) }.maxByOrNull { it.modified }?.let { it.fileName.substringAfterLast('.').equals(file.substringAfterLast('.'), true) && differs(it.recipe) } == true
        }
        return if (other.isEmpty()) null else Overwriting(open, text,
            "Bei ${other.joinToString(" und ") { place(it) }} liegt eine andere Fassung von „${ref.title}“. Wenn du überschreibst, ersetzt der Abgleich sie durch deine.", "Überschreiben", null)
    }

    /** Ohne Überschrift behält ein Rezept der Bibliothek seinen Namen. */
    private fun titled(text: String, title: String) = if (RecipeParser.parse("", text).title.isEmpty()) "# $title\n\n${text.trim()}" else text

    /** Manche Dateisysteme melden die neue Änderungszeit verzögert, daher nicht aus dem Zwischenspeicher lesen. */
    private fun forget(id: String) {
        localRecipes = localRecipes.filter { it.uri.toString() != id }
        clouds.forget(id)
    }

    /** [force]: Dieses Rezept darf die Fassungen in den Clouds ersetzen, der Nutzer hat es bestätigt. */
    private suspend fun reload(changed: Set<Source>, force: String? = null) {
        val synced = syncing.isNotEmpty() && changed.any { it == Source.LOCAL || it == Source.LIBRARY || it in syncing }
        if (synced) syncAll(force = force)
        changed.filter { !synced || (it != Source.LOCAL && it !in syncing) }.forEach { load(it) }
        rematch()
    }

    /** Alle Dateien des Hauptstands, die dieses Rezept sind, etwa auch ein PDF daneben; leer, wenn es nur in einer Cloud ohne Abgleich liegt */
    private fun files(ref: RecipeRef): List<LocalRecipe> = when {
        ref.source == Source.LOCAL || ref.source in syncing -> fileName(ref)?.let { f -> localRecipes.filter { it.key == Sync.key(f) } }.orEmpty()
        else -> emptyList()
    }

    /** Google Drive und Nextcloud heben Gelöschtes auf, andere Server vielleicht nicht. */
    fun trashQuestion(ref: RecipeRef): String {
        val here = files(ref)
        if (here.isEmpty()) return when (ref.source) {
            Source.GOOGLE -> "„${ref.title}“ in den Drive-Papierkorb legen?"
            Source.NEXTCLOUD -> "„${ref.title}“ in Nextcloud löschen? Dort liegt es dann im Papierkorb."
            else -> "„${ref.title}“ bei ${place(ref.source)} löschen? Ob es dort einen Papierkorb gibt, hängt vom Server ab."
        }
        val photos = pictures.any { (folder, _) -> Sync.isSameName(folder, base(here.first().fileName)) }
        return "„${ref.title}“" + (if (photos) " samt Fotos" else "") + " löschen? " + (if (here.size > 1) "Dazu gehören ${here.size} Dateien: ${here.joinToString { it.fileName }}. " else "") +
            (if (folder == null) "Es verschwindet aus der Bibliothek" else "Es verschwindet aus dem Rezeptordner") +
            if (syncing.isEmpty()) "." else " und beim Abgleich auch bei ${syncing.sorted().joinToString(" und ") { place(it) }}. Google Drive und Nextcloud heben es noch im Papierkorb auf, andere Server vielleicht nicht."
    }

    /** Mit Abgleich wird immer im Hauptstand gelöscht, sonst käme das Rezept von dort zurück. */
    fun trash(ref: RecipeRef) = work {
        val here = files(ref)
        if (here.isNotEmpty()) {
            syncLock.withLock {
                io {
                    here.forEach { local.delete(it.uri) }
                    here.map { base(it.fileName) }.distinct().forEach { local.deletePictures(root, it) }
                }
            }
            opened = null
            messages += "„${ref.title}“ gelöscht."
            reload(setOf(Source.LOCAL))
            return@work
        }
        val file = clouds.file(ref)
        clouds.open(ref.source) { it.trash(file) }
        opened = null
        messages += "„${ref.title}“ bei ${place(ref.source)} gelöscht."
        clouds.remove(ref)
        rematch()
    }

    // ---- Doppelte Rezepte im Ordner ----

    /** Was die Suche fand; [entries] sind die Dateien dazu, [chosen] die Kennungen der angehakten. */
    class Tidy(val groups: List<Duplicates.Group>, val entries: Map<String, LocalRecipes.Entry>, val chosen: Set<String>)

    var tidy by mutableStateOf<Tidy?>(null); private set
    fun closeTidy() { tidy = null }

    private suspend fun search(): Tidy {
        load(Source.LOCAL)
        val entries = io { local.files(folder!!, Sync::isArchive) }.associateBy { it.uri.toString() }
        val groups = compute { Duplicates.find(localRecipes.mapNotNull { r -> r.uri.toString().let { id -> entries[id]?.let { Duplicates.File(id, it.path, r.fileName, r.modified, r.recipe) } } }) }
        return Tidy(groups, entries, groups.flatMap { it.old }.filter { it.sure }.map { it.file.id }.toSet())
    }

    fun findDuplicates() = work { if (folder != null) tidy = syncLock.withLock { search() } }

    fun chooseOld(id: String, on: Boolean) { tidy = tidy?.run { Tidy(groups, entries, if (on) chosen + id else chosen - id) } }

    /** Verschiebt nur, was angehakt ist und noch so daliegt, wie der Nutzer es gesehen hat. */
    fun moveOld() = work {
        val shown = tidy ?: return@work
        val tree = folder ?: return@work
        syncLock.withLock {
            val now = io { local.files(tree, Sync::isArchive) }.associateBy { it.uri.toString() }
            fun isSame(id: String) = now[id]?.modified == shown.entries.getValue(id).modified
            val wanted = shown.groups.flatMap { g -> g.old.filter { it.file.id in shown.chosen }.map { it.file to g.keep!! } }
            val (ready, changed) = wanted.partition { (old, keep) -> isSame(old.id) && isSame(keep.id) }
            val failed = if (ready.isEmpty()) emptyList() else io { local.archive(tree, ready.map { now.getValue(it.first.id) }) }
            val moved = ready.filter { (old, _) -> failed.none { it.uri.toString() == old.id } }
            // Favoriten hängen am Namen des Gerichts, sonst ginge das Herz mit dem alten Namen verloren.
            keepFavorites(favorites + moved.filter { (old, _) -> Sync.key(old.recipe.title) in favorites }.map { (_, keep) -> Sync.key(keep.recipe.title) })
            load(Source.LOCAL)
            relink(moved.map { it.first })
            if (moved.isNotEmpty()) messages += "${count(moved.size, "Datei", "Dateien")} nach „${LocalRecipes.ARCHIVE}“ verschoben."
            if (changed.isNotEmpty()) messages += "Inzwischen geändert, nicht verschoben: ${changed.joinToString { it.first.path }}"
            if (failed.isNotEmpty()) messages += "Ließ sich nicht verschieben: ${failed.joinToString { it.path }}"
        }
        reload(setOf(Source.LOCAL))
        tidy = syncLock.withLock { search() }.takeIf { it.groups.isNotEmpty() }
    }

    /** Hing der Stand des Abgleichs an einer verschobenen Datei, gilt er jetzt für die verbliebene. Sonst lüde der Abgleich sie neben die gleiche in der Cloud noch einmal hoch. */
    private suspend fun relink(moved: List<Duplicates.File>) = syncing.forEach { source ->
        val state = states[source] ?: return@forEach
        val new = moved.mapNotNull { old ->
            val key = Sync.key(old.name)
            val link = state.links[key]?.takeIf { it.localId == old.id } ?: return@mapNotNull null
            val left = localRecipes.filter { it.key == key }.maxByOrNull { it.modified } ?: return@mapNotNull null
            if (clouds.recipes(source).values.none { it.key == key && it.recipe.text.trim() == left.recipe.text.trim() }) return@mapNotNull null
            key to link.copy(localId = left.uri.toString(), localModified = left.modified, localHash = io { Mirror.hash(local.bytes(left.uri)) }, localName = left.fileName)
        }
        if (new.isNotEmpty()) keepState(source, state.copy(links = state.links + new))
    }

    // ---- Rezepte erfassen ----

    private val reader = RecipeReader(app, local)
    /** Gelesene Rezepte, die der Nutzer nacheinander prüft. Sie bleiben, auch wenn Android die App beendet, während die Kamera offen ist. */
    var reviews by mutableStateOf(Review.load(saved.get<ArrayList<String>>("entwuerfe").orEmpty())); private set
    private fun keep(new: List<Review>) { reviews = new; saved["entwuerfe"] = ArrayList(new.flatMap { it.save() }) }

    fun review(recipes: List<Recipe>) = keep(reviews + recipes.map { Review(RecipeDraft.of(it)) })
    fun writeRecipe() = keep(listOf(Review(RecipeDraft.empty)) + reviews)
    fun dropReview() = keep(reviews.drop(1))

    /** Was gerade gelesen oder gespeichert wird, etwa "3 von 80: Kochbuch.pdf" */
    var progress by mutableStateOf<String?>(null); private set
    @Volatile private var stopped = false
    /** Was schon fertig ist, bleibt. */
    fun stop() { stopped = true }
    private fun next(what: String): Boolean { progress = what; return !stopped }

    private fun withProgress(block: suspend () -> Unit) = work { stopped = false; try { block() } finally { progress = null } }

    /** Liest Fotos, Bildschirmfotos und Dateien jeder Art; Bilder ergeben zusammen ein Rezept. */
    fun read(uris: List<Uri>) = withProgress { take(io { withPhoto { reader.read(uris, ::next) } }) }

    /** Liest alle Dateien aus einem Ordner; er wird nur dieses eine Mal gebraucht. */
    fun readFolder(tree: Uri) = withProgress { take(io { reader.folder(tree, ::next) }) }

    /** Ein einzelnes Rezept kommt gleich zum Prüfen, mehrere erst in eine Liste. */
    private fun take(result: RecipeReader.Result) {
        val single = result.single
        if (single != null) keep(reviews + single) else if (result.all.isNotEmpty()) {
            val known = known(usualTargets)
            collect(collected + result.all.map { if (it.key in known) it.copy(chosen = false) else it })
        }
        val failed = result.failed
        if (failed.isNotEmpty()) messages += "Nicht lesbar: ${failed.take(3).joinToString()}" + if (failed.size > 3) " und ${count(failed.size - 3, "weitere Datei", "weitere Dateien")}." else "."
        if (result.all.isEmpty() && failed.isEmpty() && !stopped) messages += "Darin war kein Rezept zu erkennen."
        else if (result.skipped > 0) messages += "${count(result.skipped, "Datei", "Dateien")} ohne Rezept übersprungen."
    }

    // ---- Viele Rezepte auf einmal ----

    private val collectedFile = File(app.noBackupFilesDir, "import.json")
    /** Gelesene Rezepte, aus denen der Nutzer auswählt. Eine Datei, weil ein ganzes Kochbuch zu groß ist, um es mit der Oberfläche zu sichern. */
    var collected by mutableStateOf(runCatching { JSONArray(collectedFile.readText()).let { a -> List(a.length()) { Collected.fromJson(a.getJSONObject(it)) } } }.getOrDefault(emptyList())); private set
    /** Kennung des Rezepts, das der Nutzer gerade berichtigt */
    var editing by mutableStateOf<String?>(null); private set
    private var writing: Job? = null

    private fun collect(new: List<Collected>) {
        collected = new
        val last = writing
        writing = viewModelScope.launch(Dispatchers.IO) {
            last?.cancelAndJoin()
            // Beim Tippen nicht jeden Buchstaben sichern.
            delay(300)
            if (new.isEmpty()) collectedFile.delete() else collectedFile.writeText(JSONArray(new.map { it.toJson() }).toString())
        }
    }

    fun dropCollected() { editing = null; collect(emptyList()) }
    fun choose(id: String, on: Boolean) = collect(collected.map { if (it.id == id) it.copy(chosen = on) else it })
    fun chooseAll(on: Boolean) = collect(collected.map { it.copy(chosen = on) })
    fun edit(id: String) { editing = id }
    fun change(id: String, draft: RecipeDraft) { if (collected.any { it.id == id && it.draft != draft }) collect(collected.map { if (it.id == id) it.copy(draft = draft) else it }) }

    /** Zurück zur Liste; was angesehen und berichtigt wurde, soll auch gespeichert werden. */
    fun closeEdit() {
        val id = editing ?: return
        editing = null
        collect(collected.map { c -> if (c.id != id) c else c.counted().let { it.copy(doubtful = false, chosen = c.chosen || c.ingredients == 0 && it.ingredients > 0) } })
    }

    /** Namen der Rezepte, die es an diesen Orten schon gibt */
    fun known(to: Set<Source>): Set<String> = to.flatMap { s ->
        fun names(files: Collection<RecipeFile>) = files.filter { it.fileName.endsWith(".md", true) }.flatMap { listOf(it.key, it.titleKey) }
        when (s) {
            Source.LIBRARY -> library.map { it.file.titleKey } + candidates(Source.BUILTIN).mapNotNull { it.file?.titleKey } + if (inApp) names(localRecipes) else emptyList()
            Source.LOCAL -> names(localRecipes)
            else -> names(clouds.recipes(s).values)
        }
    }.toSet()

    fun saveCollected(to: Set<Source>) = withProgress {
        val chosen = collected.filter { it.chosen }
        val saved = mutableListOf<Collected>()
        try {
            for ((i, c) in chosen.withIndex()) {
                if (!next("Speichere ${i + 1} von ${chosen.size}: ${c.draft.title}")) break
                store(c.draft.title.trim(), c.draft.markdown, real(to) - Source.LIBRARY)
                saved += c
            }
        } finally {
            if (saved.isNotEmpty()) {
                if (Source.LIBRARY in real(to)) addToLibrary(saved.map { it.draft.title.trim() to it.draft.markdown })
                val left = if (saved.size == chosen.size) emptyList() else collected - saved.toSet()
                collect(left)
                messages += "${count(saved.size, "Rezept", "Rezepte")} gespeichert (${to.sorted().joinToString { label(it) }})."
                reload(real(to))
            }
        }
    }

    // ---- Ein Rezept prüfen und speichern ----

    /** Das Foto der Kamera wird nur zum Lesen gebraucht. */
    private fun <T> withPhoto(block: () -> T): T = try { block() } finally { File(app.cacheDir, PHOTO).delete() }

    /** Hängt weitere Fotos an; was der Nutzer schon berichtigt hat, bleibt stehen. */
    fun readMore(review: Review, draft: RecipeDraft, uris: List<Uri>) = work {
        val pages = io { withPhoto { reader.photos(uris) } }
        val whole = compute { reader.review(review.pages + pages) }
        val more = if (draft == review.draft && review.pages.isNotEmpty()) whole.draft
            else draft.copy(body = draft.body.trimEnd() + "\n\n" + compute { reader.review(pages) }.draft.body)
        keep(reviews.map { if (it.id == review.id) Review(more, whole.unsure, whole.pages) else it })
    }

    /** Wohin sich speichern lässt; ohne Ordner und Cloud bleibt die Bibliothek der App. In abgeglichene Clouds kommt alles von selbst. */
    val targets: List<Source> get() = listOf(Source.LOCAL).filter { connected(it) } + (clouds.connected - syncing) + listOf(Source.LIBRARY).filter { folder == null || syncing.isEmpty() }
    /** Liegt der Hauptstand in der App, ist er die Bibliothek. */
    private fun real(to: Set<Source>) = if (inApp && Source.LIBRARY in to) to - Source.LIBRARY + Source.LOCAL else to
    /** Vorauswahl: überall, wo die Rezepte liegen */
    val usualTargets: Set<Source> get() = targets.let { if (it.size > 1) it - Source.LIBRARY else it }.toSet()

    /** Kennung der MD-Datei, in der dieses Rezept dort schon liegt */
    fun markdownIn(source: Source, title: String): String? {
        val key = Sync.key(title)
        fun same(f: RecipeFile) = f.fileName.endsWith(".md", true) && (f.key == key || f.titleKey == key)
        return when (source) {
            Source.LIBRARY -> library.firstOrNull { it.file.titleKey == key }?.id ?: if (inApp) markdownIn(Source.LOCAL, title) else null
            Source.LOCAL -> localRecipes.filter(::same).maxByOrNull { it.modified }?.uri?.toString()
            else -> clouds.recipes(source).filterValues(::same).maxByOrNull { it.value.modified }?.key
        }
    }

    /** Steht dort schon ein Rezept dieses Namens, das beim Speichern ersetzt wird? */
    fun has(source: Source, title: String) = markdownIn(source, title) != null || source == Source.LIBRARY && candidates(Source.BUILTIN).any { it.file?.titleKey == Sync.key(title) }

    fun saveReview(draft: RecipeDraft, to: Set<Source>) = work {
        save(draft.title.trim(), draft.markdown, to)
        dropReview()
    }

    private suspend fun save(title: String, markdown: String, to: Set<Source>) {
        store(title, markdown, real(to))
        messages += "„$title“ gespeichert (${to.sorted().joinToString { label(it) }})."
        reload(real(to))
    }

    /** Ersetzt Rezepte gleichen Namens. */
    private fun addToLibrary(recipes: List<Pair<String, String>>) {
        val all = library.toMutableList()
        for ((title, markdown) in recipes) {
            val key = Sync.key(title)
            val old = all.indexOfFirst { it.file.titleKey == key }
            if (old < 0) all += LibraryRecipe(UUID.randomUUID().toString(), markdown) else all[old] = all[old].copy(text = markdown)
        }
        updateLibrary(all)
    }

    /** Schreibt eine MD-Datei an jeden gewählten Ort; liegt das Rezept dort schon als MD-Datei, wird sie ersetzt. */
    private suspend fun store(title: String, markdown: String, to: Set<Source>) {
        val bytes = markdown.toByteArray()
        if (Source.LOCAL in to) {
            val tree = root.takeIf { hasMaster } ?: throw IOException("Bitte zuerst einen Rezeptordner wählen.")
            val old = markdownIn(Source.LOCAL, title)
            io { if (old != null) local.write(Uri.parse(old), bytes) else local.create(tree, title, markdown) }
            old?.let { forget(it) }
        }
        // Mit Abgleich kommt die Datei von selbst aus dem Ordner in die Cloud.
        for (cloud in to.filter { it.isCloud && !(it in syncing && Source.LOCAL in to) }) {
            val old = markdownIn(cloud, title)?.let { id -> clouds.files(cloud).first { it.id == id } }
            val mime = LocalRecipes.mime("md")
            clouds.open(cloud) { c -> if (old != null) c.uploadTo(old, mime, bytes) else c.uploadNew("${LocalRecipes.fileName(title)}.md", mime, bytes, clouds[cloud]!!.folder!!) }
            old?.let { forget(it.id) }
        }
        if (Source.LIBRARY in to) addToLibrary(listOf(title to markdown))
    }

    // ---- Kalender ----

    var calendarAllowed by mutableStateOf(false); private set
    var calendars by mutableStateOf(emptyList<DeviceCalendar>()); private set
    /** Genau ein Kalender; ohne Auswahl wird nichts gelesen. */
    var calendar by mutableStateOf(store.calendar); private set
    /** Zeitraum im Kalender */
    var days by mutableStateOf(store.days); private set
    /** Alle Termine bis [LOOKAHEAD], dazu die der letzten [OVERDUE] Tage */
    private var planned by mutableStateOf(emptyList<PlannedMeal>())
    /** Termine im gewählten Zeitraum, dazu die Gerichte der letzten [OVERDUE] Tage */
    val meals: List<PlannedMeal> by derivedStateOf { end(days).let { end -> planned.filter { (end == null || it.event.begin < end) && (it.event.begin >= today || it.isDish) } } }
    /** Gerichte nach dem gewählten Zeitraum */
    val laterMeals: List<PlannedMeal> by derivedStateOf { end(days)?.let { end -> planned.filter { it.event.begin >= end && it.isDish } }.orEmpty() }
    fun isPast(meal: PlannedMeal) = meal.event.begin < today
    /** Der Tag ist vorbei, und es ist noch nicht alles gekauft. */
    fun isOverdue(meal: PlannedMeal) = isPast(meal) && purchase(meal) != Purchase.DONE
    /** Wie weit der Einkauf ist; null, solange das Gericht nicht übernommen ist */
    fun purchase(meal: PlannedMeal): Purchase? = if (meal.imported) TakenEvent.purchase(meal.taken.mapNotNull { takenEvents[it] }, items) else null
    /** Geplantes zum Kochen, auch einen Tag später */
    val toCook: List<PlannedMeal> by derivedStateOf { planned.filter { it.hasRecipe && it.duplicateOf == null } }

    private var calendarJob: Job? = null

    fun loadCalendar(): Job {
        calendarJob?.cancel()
        return work { readCalendar() }.also { calendarJob = it }
    }

    /** Kalender ohne Konto, der nur auf diesem Gerät liegt */
    fun createCalendar() = work {
        io { calendarSource.create(CALENDAR_NAME) }
        // Wer ihn anlegt, will ihn auch benutzen: Ohne Auswahl gilt der mit diesem Namen.
        calendar = null
        readCalendar()
    }

    private suspend fun readCalendar() {
        calendarAllowed = app.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        if (!calendarAllowed) return
        calendars = io { calendarSource.calendars() }
        if (calendars.none { it.id == calendar }) {
            calendar = calendars.firstOrNull { it.name.trim().equals(CALENDAR_NAME, true) }?.id
            store.calendar = calendar
        }
        observeCalendar()
        val chosen = calendar
        if (chosen == null) { planned = emptyList(); return }
        val events = io { calendarSource.events(chosen, today(-OVERDUE), today(LOOKAHEAD)) }
        followTaken(events)
        inlineCache.keys.retainAll((events.map { it.title to it.description } + takenEvents.values.map { it.title.orEmpty() to it.text }).toSet())
        val used = allRecipes()
        var taken: Map<String, TakenEvent>
        var new: List<PlannedMeal>
        // Hat der Nutzer währenddessen etwas übernommen, gilt das.
        do { taken = takenEvents; new = compute { planAll(events) } } while (taken !== takenEvents)
        // Häkchen und Zuordnungen überstehen das Neuladen, solange der Termin unverändert ist.
        val before = planned.filter { it.isOpen }.associateBy { it.event }
        planned = new.map { meal -> before[meal.event]?.takeIf { it.taken == meal.taken && it.change == meal.change } ?: meal }
        // Währenddessen können Rezepte fertig geladen worden sein.
        if (allRecipes() != used) rematch()
        claim()
    }

    // ---- Übernommene Termine ----

    /** Termin → wie er beim Übernehmen im Kalender stand. Als Zustand, denn davon hängt ab, was als gekauft gilt. */
    private var takenEvents by mutableStateOf(store.loadTaken())

    private fun keepTaken(new: Map<String, TakenEvent>) {
        // Längst Gekochtes zählt nur noch, solange davon etwas auf der Liste steht.
        val listed = items.flatMap { it.shares }.mapNotNull { it.event }.toSet()
        val kept = new.filterKeys { it in listed || CalendarEvent.begin(it) >= today(-30) }
        if (kept == takenEvents) return
        takenEvents = kept
        store.saveTaken(kept.values)
    }

    /** Diese Termine gelten nicht mehr als übernommen; auswählen muss der Nutzer sie selbst. */
    private fun release(events: Set<String>) {
        keepTaken(takenEvents - events)
        val new = planAll(planned.map { it.event }).associateBy { it.event }
        planned = planned.map { m -> if (m.taken.any { it in events }) new.getValue(m.event).let { it.copy(selected = false, servings = m.servings, refs = if (it.hasRecipe) it.refs else m.refs) } else m }
    }

    /** Doch nicht: Das Gericht kommt von der Einkaufsliste und steht wieder zur Auswahl. */
    fun release(meal: PlannedMeal) {
        update(ShoppingList.withdraw(items, all = true) { it in meal.taken })
        store.released = store.released.filter { CalendarEvent.begin(it) >= today(-OVERDUE) }.toSet() + meal.taken + meal.event.key
        release(meal.taken)
    }

    /** Ohne Umweg über die Einkaufsliste: Der Nutzer hat schon alles. */
    fun markBought(meal: PlannedMeal) {
        fun keep(bought: List<ShoppingItem>?) {
            keepTaken(takenEvents + (meal.event.key to TakenEvent(meal.event.key, meal.event.title, meal.event.description, meal.servings, bought)))
            replan(setOf(meal.event.key))
        }
        val choices = recipes(meal)?.map { choiceOf(it, meal) }
        // Erst muss feststehen, welche Fassung gekauft ist.
        if (choices?.any { it.needsVariant } == true) choosing = Choosing(choices, choices.map { meal.servings }) { keep(listed(it, meal.servings, meal.event)) }
        else keep(choices?.let { listed(it, meal.servings, meal.event) })
    }

    private fun replan(events: Set<String>) {
        planned = planned.map { if (it.event.key in events) plan(it.event) else if (it.imported) it else coveredBy(it).let { by -> if (by.isEmpty()) it else it.copy(selected = false, taken = by) } }
    }

    /**
     * Bringt mit den Gerichten dieser Woche zusammen, was ohne sie auf die Liste kam, sonst kauft man es zweimal: Zutaten direkt aus dem Rezept
     * und solche aus einem Termin, der weg ist oder gar kein Gericht war, etwa „Salate vorbereiten“.
     * Nennt zu jedem Gericht, dessen Zutaten direkt aus dem Rezept kamen, den Tag, zu dem sie jetzt gehören.
     */
    private fun claim(): Map<String, Long> {
        val here = planned.filter { it.isDish }.map { it.event.key }.toSet()
        fun isLost(event: String?) = event != null && event !in here && CalendarEvent.begin(event) >= today(-OVERDUE)
        val lost = takenEvents.values.filter { isLost(it.event) && it.bought.isNotEmpty() }
        val hasLost = lost.isNotEmpty() || items.any { i -> i.shares.any { isLost(it.event) } }
        if (!hasLost && items.none { i -> i.shares.any { it.isLoose } }) return emptyMap()
        var list = items
        val taken = LinkedHashMap<String, TakenEvent>()
        val days = HashMap<String, Long>()
        /** Gerichte dieses Termins, deren Zutaten direkt aus dem Rezept kamen */
        fun loose(meal: PlannedMeal): Set<String> {
            val names = meal.names.map { Sync.key(it) }
            return list.filter { !it.checked && !it.home }.flatMap { it.shares }.filter { it.isLoose && Sync.key(it.dish) in names }.map { it.dish }.toSet()
        }
        fun link(dishes: Set<String>, event: String, day: Long) = dishes.forEach { dish -> list = ShoppingList.claim(list, dish, event, day); days[dish] = day }
        for (meal in planned.filter { !it.imported && it.hasRecipe && it.duplicateOf == null && it.event.begin < today(7) }.sortedBy { isPast(it) }) {
            val event = meal.event
            val dishes = loose(meal)
            fun isNear(old: String) = event.isNear(CalendarEvent.begin(old))
            var bought = emptySet<String>()
            // Stehen im Termin mehrere Gerichte, fehlt vielleicht noch eines davon.
            val new = if (dishes.isNotEmpty() && meal.inline.size < 2) {
                link(dishes, event.key, event.begin)
                ShoppingList.of(list) { it.event == event.key }
            } else {
                if (!hasLost || event.key in store.released) continue
                val near = lost.filter { isNear(it.event) }
                // Welche Fassung es war, sagt der Name auf der Einkaufsliste.
                val names = near.flatMap { it.dishes } + list.flatMap { it.shares }.filter { isLost(it.event) && isNear(it.event!!) }.map { it.dish }
                val needs = shoppingFor(meal, names) ?: continue
                bought = near.flatMap { it.bought }.toSet()
                list = ShoppingList.adopt(list, needs, bought) { isLost(it.event) && isNear(it.event!!) } ?: continue
                needs
            }
            taken[event.key] = TakenEvent(event.key, event.title, event.description, meal.servings, new).with(bought)
        }
        // Schon übernommen, vielleicht auch gekauft, und danach noch einmal auf die Liste gesetzt: Dann ist es für denselben Tag wieder offen.
        val again = HashMap<String, TakenEvent>()
        for (meal in planned.filter { it.imported && it.isDish && !isPast(it) && it.event.begin < today(7) }) {
            val dishes = loose(meal).ifEmpty { continue }
            val old = takenEvents[meal.taken.first()] ?: continue
            link(dishes, old.event, meal.event.begin)
            again[old.event] = dishes.fold(again[old.event] ?: old, TakenEvent::again)
        }
        if (list == items && taken.isEmpty()) return emptyMap()
        update(list)
        keepTaken(takenEvents + again + taken)
        replan(taken.keys)
        return days
    }

    /** Was ein Gericht auf die Liste brächte; null, solange die App das Rezept nicht kennt oder die Fassung offen ist. [dishes]: So kann es dort schon heißen. */
    private fun shoppingFor(meal: PlannedMeal, dishes: List<String>) =
        recipes(meal)?.map { choiceOf(it, meal, dishes) }?.takeIf { all -> all.none { it.needsVariant } }?.let { listed(it, meal.servings, meal.event) }

    /** Findet übernommene Termine im Kalender wieder, auch verschobene und neu angelegte, und nimmt ihre Zutaten mit. */
    private suspend fun followTaken(events: List<CalendarEvent>) {
        val before = takenEvents
        val lists = store.oldLists
        val byKey = events.associateBy { it.key }
        fun now(e: CalendarEvent) = TakenEvent(e.key, e.title, e.description, servingsOf(e, inline(e.title, e.description)))
        val (moved, taken) = compute {
            val moved = CalendarEvent.moved(before.values, events, today(-OVERDUE) until today(LOOKAHEAD))
            val taken = before.values.map { old ->
                val event = moved[old.event] ?: byKey[old.event]
                // Eine ältere Version hat nur gemerkt, dass der Termin dran war: Ab jetzt zählt, was darin steht.
                if (event == null) old else if (old.title == null) now(event).copy(bought = old.bought) else old.copy(event = event.key)
            }.associateByTo(LinkedHashMap()) { it.event }
            // Sie führte die Zutatenlisten getrennt, damit Einkauf und Feier nicht doppelt zählen.
            if (lists.isNotEmpty()) for (e in events) if (e.key !in taken && !e.repeats && before.keys.any { e.isNear(CalendarEvent.begin(it)) } &&
                inline(e.title, e.description).let { r -> r.isNotEmpty() && r.all { it.signature() in lists } }) taken[e.key] = now(e)
            moved to taken
        }
        // Inzwischen hat der Nutzer etwas übernommen.
        if (before !== takenEvents) return followTaken(events)
        /** Anteile aus älteren Versionen oder von einem anderen Handy nennen nur Gericht und Tag. */
        fun eventOf(share: Share): CalendarEvent? {
            if (share.day == null || share.event in taken) return null
            val sameDay = taken.keys.mapNotNull { byKey[it] }.filter { it.begin == share.day }
            return sameDay.firstOrNull { e -> (inline(e.title, e.description).map { it.title } + Planner.cleanTitle(e.title)).any { Planner.isSame(it, share.dish) } } ?: sameDay.singleOrNull()
        }
        // Version 1.15 (18) hat bei Zutaten direkt aus dem Rezept nur den Termin gemerkt und nicht den Tag.
        val list = ShoppingList.follow(items) { s -> (moved[s.event] ?: eventOf(s))?.let { it.key to it.begin } ?: s.event?.takeIf { s.day == null }?.let { it to CalendarEvent.begin(it) } }
        if (list != items) update(list)
        keepTaken(taken)
        store.oldLists = emptySet()
    }

    /** Was der Termin beim letzten Übernehmen auf die Liste brachte; null, wenn er neu ist */
    private suspend fun lastTaken(event: CalendarEvent): List<ShoppingItem>? {
        val old = takenEvents[event.key] ?: return null
        return old.items ?: read(event.copy(title = old.title ?: event.title, description = old.text)).let { meal -> listed(recipesOf(meal).map { choiceOf(it, meal.variant) }, old.servings, event) }
    }

    private fun listed(choices: List<Choice>, servings: Int?, event: CalendarEvent) = choices.fold(emptyList<ShoppingItem>()) { list, choice -> put(list, choice, servings, event) }

    /** Ein Termin auf dem Weg zur Liste. [left] steht auch darin, kommt aber nicht noch einmal auf die Liste. [last] siehe [lastTaken] */
    private class Taking(val meal: PlannedMeal, val servings: Int?, val chosen: List<Choice>, val left: List<Choice>, val last: List<ShoppingItem>?)

    /** Setzt Termine auf die Liste und merkt sich, was darin stand. War einer schon übernommen, kommt nur der Unterschied dazu. */
    private fun take(all: List<Taking>) {
        var list = items
        val taken = LinkedHashMap(takenEvents)
        for (t in all) {
            val event = t.meal.event
            val new = listed(t.chosen, t.servings, event)
            val dishes = new.flatMap { it.sources }.toSet()
            list = ShoppingList.take(list, event.key, if (t.left.isEmpty()) t.last else t.last?.let { last -> ShoppingList.of(last) { it.dish in dishes } }, new)
            if (t.meal.hasRecipe) taken[event.key] = TakenEvent(event.key, event.title, event.description, t.servings, listed(t.chosen + t.left, t.servings, event), more = taken[event.key]?.more.orEmpty()).with(taken[event.key]?.bought) else taken -= event.key
        }
        update(list)
        keepTaken(taken)
        val events = all.map { it.meal.event }.toSet()
        // Hat der Nutzer das Rezept selbst zugeordnet, bleibt es dabei. Kam während der Auswahl eine Änderung aus dem Kalender, gilt die.
        planned = planned.map { if (it.event in events) it.copy(selected = false, taken = if (it.hasRecipe) setOf(it.event.key) else emptySet(), change = null) else it }
        replan(all.map { it.meal.event.key }.toSet() - planned.filter { it.event in events }.map { it.event.key }.toSet())
    }

    /** Übernommene Termine dieser Tage, in denen dieselben Zutaten stehen, etwa der Einkauf zu einer Feier */
    private fun coveredBy(meal: PlannedMeal): Set<String> {
        if (meal.event.repeats || meal.inline.isEmpty()) return emptySet()
        val lists = meal.inline.map { it.signature() }
        val near = takenEvents.values.filter { it.title != null && meal.event.isNear(CalendarEvent.begin(it.event)) }.associate { e -> e.event to inline(e.title!!, e.text).map { it.signature() } }
            .filterValues { known -> lists.any { it in known } }
        return if (near.values.flatten().containsAll(lists)) near.keys else emptySet()
    }

    /** Die Rezepte eines Termins, soweit die App sie schon geladen hat; sonst null. Wie [recipesOf], aber ohne Warten. */
    private fun recipes(meal: PlannedMeal): List<Recipe>? = meal.inline.ifEmpty { listOf(AgentText.either(meal.refs.map { file(it)?.recipe ?: return null }.ifEmpty { return null })) }

    /** Zutaten eines Termins, wie sie auf die Liste kämen */
    private fun needs(meal: PlannedMeal): List<Ingredient>? =
        recipes(meal)?.flatMap { r -> choiceOf(r, meal).result().ingredientsFor(meal.servings).filter { !it.optional || !AgentText.isExtra(r) } }

    /** Was sich an einem übernommenen Termin geändert hat, in Worten; null, wenn es für die Liste keinen Unterschied macht */
    private fun difference(old: PlannedMeal, now: PlannedMeal): String? {
        if (old.event == now.event || now.preparation) return null
        if (!now.hasRecipe) return "keine Zutaten mehr".takeIf { old.hasRecipe }
        val (before, after) = needs(old) to needs(now)
        val words = if (before != null && after != null) ShoppingList.changes(before, after) ?: return null else null
        fun recipe(meal: PlannedMeal) = listOf(meal.inline, meal.refs.map { it.source to it.id }, meal.variant)
        return when {
            recipe(old) == recipe(now) -> if (old.servings == now.servings) null else now.servings?.let { "jetzt für ${count(it, "Person", "Personen")}" } ?: "jetzt so viel wie im Rezept"
            old.refs.isNotEmpty() && now.refs.isNotEmpty() -> "${titleOf(now)} statt ${titleOf(old)}"
            else -> words ?: "andere Zutaten"
        }
    }

    /** Auswerten vieler Termine dauert und darf die Oberfläche nicht anhalten. */
    private suspend fun <T> compute(block: () -> T): T = withContext(Dispatchers.Default) { block() }

    private val inlineCache = ConcurrentHashMap<Pair<String, String>, List<Recipe>>()
    /** Rezepte, die im Text eines Termins stehen */
    private fun inline(title: String, text: String) = inlineCache.getOrPut(title to text) { Planner.inlineRecipes(title, text) }

    /** Holt neue Termine vom Server; treffen sie ein, lädt [observer] die Ansicht neu. */
    fun syncCalendar() {
        if (calendarAllowed) calendarSource.requestSync()
        loadCalendar()
    }

    private var observing = false
    private var reload: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            // Beim Abgleich kommen viele Meldungen kurz nacheinander.
            reload?.cancel()
            // Ohne Ladeanzeige, sonst flackern die Knöpfe.
            reload = viewModelScope.launch {
                delay(2000)
                calendarJob?.join()
                try { readCalendar() } catch (e: CancellationException) { throw e } catch (e: Exception) { messages += describe(e) }
            }
        }
    }

    private fun observeCalendar() {
        if (observing) return
        app.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        observing = true
    }

    override fun onCleared() { if (observing) app.contentResolver.unregisterContentObserver(observer) }

    /** Mehrere Termine enthalten manchmal dieselbe Zutatenliste, etwa Einkauf und Feier; nur der erste Termin zählt, ein überfälliger zuletzt. */
    private fun planAll(events: List<CalendarEvent>): List<PlannedMeal> {
        val seen = HashMap<String, CalendarEvent>()
        return events.sortedBy { it.begin < today }.map { event ->
            val meal = plan(event)
            if (meal.inline.isEmpty()) return@map meal
            val lists = meal.inline.map { it.signature() }
            val first = lists.map { seen[it] }.takeIf { l -> l.all { it != null && isOnePurchase(it, event) } }?.first()
            if (first != null) return@map meal.copy(selected = false, duplicateOf = first.title)
            lists.forEach { seen[it] = event }
            meal
        }.sortedBy { it.event.begin }
    }

    /** Steht dieselbe Liste in beiden Terminen, wird nur einmal eingekauft. */
    private fun isOnePurchase(a: CalendarEvent, b: CalendarEvent) = a.id != b.id && a.isNear(b.begin)

    /** Ein geändertes oder gelöschtes Rezept passt vielleicht nicht mehr zu seinem Termin. */
    private fun replan(ref: RecipeRef) { planned = planned.map { if (it.refs.any(ref::isSame)) plan(it.event) else it } }

    private fun plan(event: CalendarEvent): PlannedMeal {
        val now = read(event)
        val taken = takenEvents[event.key] ?: return coveredBy(now).let { by -> now.copy(selected = by.isEmpty() && now.hasRecipe && event.begin >= today, taken = by) }
        val old = read(event.copy(title = taken.title ?: event.title, description = if (taken.title == null) event.description else taken.text))
        // Personen und Rezept, die der Nutzer selbst gewählt hat, gelten weiter, solange der Termin nichts anderes sagt.
        val assigned = if (now.hasRecipe || old.hasRecipe) emptyList() else taken.dishes.mapNotNull { recipeFor(it)?.item }.distinct()
        val meal = now.copy(taken = setOf(event.key), refs = now.refs + assigned, servings = if (now.servings == old.servings) taken.servings else now.servings)
        // Ist der Tag vorbei und alles gekauft, wird für eine Änderung nicht noch einmal eingekauft.
        if (isPast(meal) && purchase(meal) == Purchase.DONE) return meal
        val change = difference(old.copy(refs = old.refs + assigned, servings = taken.servings, taken = meal.taken), meal)
        return meal.copy(change = change, selected = change != null && meal.hasRecipe && event.begin >= today)
    }

    /** Was in einem Termin steht, ob schon übernommen oder nicht */
    private fun read(event: CalendarEvent): PlannedMeal {
        // Was in der Beschreibung steht, sind dann Aufgaben oder Reste einer Liste, keine Zutaten.
        if (Planner.isPreparation(event.title)) return PlannedMeal(event, event.title, emptyList(), emptyList(), null, preparation = true)
        val dish = Planner.dishName(event.title, event.description)
        val docId = Planner.googleDocId(event.description).takeIf { isLinked(Source.GOOGLE) }
        val inline = if (docId == null) inline(event.title, event.description) else emptyList()
        val matches = when {
            docId != null -> listOf(Planner.Match(RecipeRef(Source.GOOGLE, docId, dish), null))
            inline.isNotEmpty() -> emptyList()
            else -> match(dish)
        }
        return PlannedMeal(event, dish, inline, matches.map { it.item }, servingsOf(event, inline), variant = matches.singleOrNull()?.variant)
    }

    private fun servingsOf(event: CalendarEvent, inline: List<Recipe>) = RecipeParser.servings(event.title) ?: RecipeParser.servings(event.description).takeIf { inline.isEmpty() }

    /** Passendes Rezept und dessen Fassung; "Pizza oder Pasta" findet beide Gerichte. */
    private fun match(dish: String): List<Planner.Match<RecipeRef>> {
        val matcher = known.second
        val whole = matcher.best(dish)
        val names = Planner.alternatives(dish)
        // "Keto-Teig für Pizza oder Focaccia" ist ein Rezept.
        if (names.size < 2 || whole != null && Planner.covers((whole.item.variants + whole.item.title).joinToString(" "), dish)) return listOfNotNull(whole)
        return names.mapNotNull { matcher.best(it) }.distinctBy { it.item.id }.takeIf { it.size > 1 } ?: listOfNotNull(whole)
    }

    /** Neue Rezepte können bisher offene Termine auflösen; eigene Zuordnungen bleiben. */
    private suspend fun rematch() {
        val used = allRecipes()
        val open = planned.filter { !it.hasRecipe }.map { it.event }
        val new = compute { open.associateWith { plan(it) } }
        // Inzwischen Angetipptes nicht überschreiben
        planned = planned.map { if (it.hasRecipe) it else new[it.event] ?: it }
        if (allRecipes() != used) rematch()
    }

    fun chooseDays(value: Int) {
        days = value
        store.days = value
    }

    fun chooseCalendar(id: Long) {
        calendar = id
        store.calendar = id
        planned = emptyList()
        loadCalendar()
    }

    // ---- Koch-Agent ----

    var agent by mutableStateOf(store.agent); private set
    private var agentChoice by mutableStateOf(store.agentPlaces)

    fun chooseAgent(value: Agent) { agent = value; store.agent = value }

    /** Wo ein fremder Agent Rezepte ablegen kann; an die Bibliothek der App kommt er nicht heran. */
    val agentTargets: List<Source> get() = listOf(Source.LOCAL).filter { connected(it) } + clouds.connected
    /** Voreinstellung sind alle Clouds, denn an den Ordner auf dem Handy kommen die wenigsten Agenten. */
    val agentPlaces: Set<Source> get() = agentTargets.filter { s -> agentChoice?.let { s in it } ?: s.isCloud }.toSet()

    fun setAgentPlace(source: Source, on: Boolean) {
        // Eine getrennte Cloud behält ihr Häkchen, falls sie wieder verbunden wird.
        val now = agentChoice ?: agentPlaces
        agentChoice = if (on) now + source else now - source
        store.agentPlaces = agentChoice
    }

    fun agentPlace(source: Source): AgentGuide.Place = when (source) {
        Source.LOCAL -> AgentGuide.local(folder?.lastPathSegment?.substringAfter(':')?.ifEmpty { null } ?: "Hauptordner")
        Source.GOOGLE -> AgentGuide.drive(folderName(source))
        else -> AgentGuide.cloud(label(source), clouds[source]?.folder.orEmpty().ifEmpty { "Hauptordner" }, clouds.url(source))
    }

    /** agent.md, ausgefüllt mit dem, was eingestellt ist. Zugangsdaten stehen nie darin. */
    fun agentGuide(): String = AgentGuide.fill(app.assets.open("agent.md").use { it.readBytes().decodeToString() }, app.getString(R.string.app_name),
        calendars.firstOrNull { it.id == calendar }?.name ?: CALENDAR_NAME, agentTargets.filter { it in agentPlaces }.map(::agentPlace))

    fun saveAgentGuide(target: Uri) = work {
        val text = agentGuide()
        io { (app.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Datei nicht beschreibbar")).use { it.write(text.toByteArray()) } }
        messages += "Anleitung gespeichert."
    }

    private fun change(meal: PlannedMeal, new: PlannedMeal) { planned = planned.map { if (it.event.key == meal.event.key) new else it } }
    /** Hakt alle offenen Gerichte an oder ab; doppelte Zutatenlisten bleiben außen vor. */
    fun selectAll(value: Boolean) {
        val keys = meals.filter { it.isOpen && it.duplicateOf == null }.map { it.event.key }.toSet()
        planned = planned.map { if (it.event.key in keys) it.copy(selected = value) else it }
    }
    fun toggleMeal(meal: PlannedMeal) { if (meal.isOpen) change(meal, meal.copy(selected = !meal.selected)) }
    fun assign(meal: PlannedMeal, ref: RecipeRef) = change(meal, meal.copy(refs = listOf(ref), variant = null, inline = emptyList(), selected = true))
    fun setServings(meal: PlannedMeal, servings: Int?) = change(meal, meal.copy(servings = servings))

    /** Die Rezepte eines Termins; aus "Pizza oder Pasta" wird eines mit zwei Fassungen. */
    private suspend fun recipesOf(meal: PlannedMeal): List<Recipe> = meal.inline.ifEmpty { if (meal.refs.isEmpty()) emptyList() else listOf(AgentText.either(meal.refs.map { fetch(it).recipe })) }

    fun importMeals() = work { import(meals.filter { it.selected && it.isOpen }) }

    private suspend fun import(chosen: List<PlannedMeal>) {
        // Erst alles laden, dann übernehmen: Bei einem Fehler bleibt die Liste unverändert.
        val loaded = chosen.map { it to recipesOf(it).filter { r -> r.ingredients.isNotEmpty() } }
        val last = chosen.associateWith { lastTaken(it.event) }
        // Gleiche Liste in mehreren Terminen nur einmal, außer der Nutzer hat das Duplikat selbst angehakt.
        val lists = HashMap<String, CalendarEvent>()
        fun isNew(meal: PlannedMeal, recipe: Recipe): Boolean {
            if (meal.inline.isEmpty() || meal.duplicateOf != null) return true
            val key = recipe.signature()
            if (lists[key]?.let { isOnePurchase(it, meal.event) } == true) return false
            lists[key] = meal.event
            return true
        }
        val wanted = loaded.flatMap { (meal, recipes) -> recipes.filter { isNew(meal, it) }.map { meal to it } }
        // Stehen im Termin keine Zutaten mehr, gehen sie auch von der Liste.
        val (done, empty) = loaded.partition { (meal, recipes) -> recipes.isNotEmpty() || !meal.hasRecipe }
        if (empty.isNotEmpty()) messages += "Keine Zutaten gefunden: ${empty.joinToString { it.first.dish }}"
        if (done.isNotEmpty()) decide(wanted.map { (meal, recipe) -> choiceOf(recipe, meal) }, wanted.map { it.first.servings }) { choices ->
            take(done.map { (meal, recipes) ->
                val mine = choices.filterIndexed { i, _ -> wanted[i].first === meal }
                Taking(meal, meal.servings, mine, recipes.filter { r -> mine.none { it.recipe === r } }.map { choiceOf(it, meal) }, last[meal])
            })
            messages += "Zutaten aus ${count(done.size, "Termin", "Terminen")} übernommen."
        }
    }

    // ---- Woche planen ----

    /** Offene Seite „Woche planen“ */
    var plan by mutableStateOf<MealPlan?>(null); private set
    /** Vor dem ersten Vorschlag zeigt die Seite nur die Vorgaben. */
    val isPlanned get() = plan?.isFilled == true
    /** Rezepte, deren Zutaten die App kennt; bei Picnic steht hier nur der Name. */
    val canPlan get() = allRecipes().any { file(it) != null }
    private var kitchen = MealPlan.Kitchen(emptyList())
    private var kitchenRecipes = emptyList<RecipeRef>()

    fun openPlan() = work {
        readCalendar()
        val chosen = calendar ?: return@work
        if (!io { calendarSource.canWrite(chosen) }) {
            messages += "Der Kalender „${calendars.firstOrNull { it.id == chosen }?.name}“ ist nur zum Lesen freigegeben. Bitte einen anderen wählen."
            return@work
        }
        kitchen = readKitchen()
        plan = MealPlan.start(daysFrom(LocalDate.now(), PLAN_DAYS[1]), kitchen, System.currentTimeMillis(), store.planPeople, Rules(store.planFood))
    }

    fun closePlan() { plan = null }

    private fun daysFrom(start: LocalDate, count: Int) = (0L until count).map { start.plusDays(it) }
    private fun dishId(ref: RecipeRef) = "${ref.source.name}/${ref.id}"
    fun recipeOf(dish: Dish): RecipeRef? = allRecipes().firstOrNull { dishId(it) == dish.id }

    /** Woraus geplant wird: alle Rezepte mit Zutaten, dazu, was schon im Kalender steht */
    private suspend fun readKitchen(): MealPlan.Kitchen {
        val chosen = calendar ?: return kitchen
        val events = io { calendarSource.events(chosen, today(-MealPlan.RECENT.toInt()), today(LOOKAHEAD)) }
        val all = allRecipes()
        val files = all.filterNot { Planner.isPreparation(it.title) }.mapNotNull { ref -> file(ref)?.takeIf { it.recipe.ingredients.isNotEmpty() || it.recipe.variants.isNotEmpty() }?.let { ref to it } }
        val own = store.ownEvents
        val assigned = planned.associateBy { it.event }
        // In einem Kalender nur für Gerichte ist auch ein Termin ohne Rezept eins, in einem gemischten vielleicht der Zahnarzt.
        val onlyMeals = calendars.any { it.id == chosen && it.name.trim().equals(CALENDAR_NAME, true) }
        kitchenRecipes = all
        return compute {
            val dishes = files.map { (ref, file) -> Dish.of(dishId(ref), ref.title, file.recipe, ref.diet, isFavorite(ref)) }
            val byId = dishes.associateBy { it.id }
            val recent = HashMap<String, MutableList<LocalDate>>()
            val taken = HashMap<LocalDate, PlanDay>()
            val today = LocalDate.now()
            for (event in events) {
                val meal = assigned[event] ?: plan(event)
                if (meal.preparation && !meal.hasRecipe || meal.refs.isEmpty() && Planner.isErrand(event.description)) continue
                val date = Instant.ofEpochMilli(event.begin).atZone(ZoneId.systemDefault()).toLocalDate()
                val title = Planner.cleanTitle(event.title)
                val dish = (meal.refs.firstOrNull() ?: known.second.best(title)?.item)?.let { byId[dishId(it)] }
                if (dish != null) recent.getOrPut(dish.id) { mutableListOf() } += date
                if (date < today) continue
                if (isOwn(event, own)) { if (taken[date]?.event == null) taken[date] = PlanDay(date, dish, title.takeIf { dish == null }, people = meal.servings, event = event.id) }
                else if (date !in taken && (meal.hasRecipe || onlyMeals || RecipeParser.servings(event.title) != null)) taken[date] = PlanDay(date, taken = title, known = dish)
            }
            MealPlan.Kitchen(dishes, recent, taken)
        }
    }

    /** Von der App eingetragen und seither von niemandem bearbeitet */
    private fun isOwn(event: CalendarEvent, own: Map<Long, OwnEvent>) = own[event.id]?.title == event.title && event.allDay && !event.repeats && event.description.isBlank()

    private fun replan(change: MealPlan.(MealPlan.Kitchen) -> MealPlan) = work {
        val old = plan ?: return@work
        // Inzwischen geladene oder geänderte Rezepte zählen mit. Der Kalender bleibt der, auf dem der Plan beruht.
        if (allRecipes() != kitchenRecipes) kitchen = readKitchen().let { MealPlan.Kitchen(it.dishes, it.recent, kitchen.taken) }
        val new = compute { old.change(kitchen) }
        // Währenddessen geschlossen
        if (plan === old) { plan = new; store.planFood = new.rules.food; store.planPeople = new.people }
    }

    /** Wunsch in Worten; leer gilt nur, was angetippt ist. */
    fun askPlan(text: String) = replan { k -> if (text.isBlank()) fill(k) else ask(text, LocalDate.now(), k) }

    fun planSpan(count: Int) = replan { k -> span(daysFrom(days.firstOrNull()?.date ?: LocalDate.now(), count), k).let { if (isFilled) it.fill(k) else it } }
    fun planRules(rules: Rules) = replan { k -> under(rules, k).let { if (isFilled) it.fill(k) else it } }
    fun planPeople(people: Int?) = replan { copy(people = people) }
    fun swapDay(date: LocalDate) = replan { k -> swap(date, k) }
    fun clearDay(date: LocalDate) = replan { remove(date) }
    fun dropErrand(errand: Errand) = replan { copy(errands = errands - errand) }
    fun pickDay(date: LocalDate, ref: RecipeRef) = replan { k -> pick(date, k.dishes.firstOrNull { it.id == dishId(ref) } ?: Dish(dishId(ref), ref.title, ref.diet)) }

    /** Eigene Termine behalten ihre Personenzahl, bis jemand für diesen Tag eine andere nennt. */
    fun peopleOf(day: PlanDay): Int? = day.people ?: plan?.people.takeIf { day.event == null }
    private fun titleOf(day: PlanDay): String = peopleOf(day)?.let { "${Planner.cleanTitle(day.title!!)} für $it ${if (it == 1) "Person" else "Personen"}" } ?: day.title!!

    /** Was „In den Kalender eintragen“ tut; [deleted] nennt die Tage, wie sie jetzt im Kalender stehen. */
    class PlanChanges(val new: List<PlanDay> = emptyList(), val changed: List<PlanDay> = emptyList(), val deleted: List<PlanDay> = emptyList(), val errands: List<Errand> = emptyList()) {
        val isEmpty get() = new.isEmpty() && changed.isEmpty() && deleted.isEmpty() && errands.isEmpty()
    }

    fun planChanges(): PlanChanges {
        val plan = plan?.takeIf { it.isFilled } ?: return PlanChanges()
        val old = kitchen.taken.values.filter { it.event != null }.associateBy { it.event }
        val own = plan.days.filter { it.event != null }
        return PlanChanges(plan.days.filter { it.event == null && it.title != null },
            own.filter { d -> d.title != null && old[d.event].let { it == null || it.date != d.date || it.title != d.title || it.people != d.people } },
            own.filter { it.title == null && it.free }.mapNotNull { old[it.event] }, plan.errands)
    }

    /** Trägt den Plan ein. Geändert und gelöscht werden nur eigene Termine, und nichts, was sich seit dem Vorschlag im Kalender geändert hat. */
    fun savePlan(toList: Boolean) = work {
        val chosen = calendar ?: return@work
        val changes = planChanges()
        val before = kitchen.taken
        val now = readKitchen().taken
        fun Map<LocalDate, PlanDay>.own(id: Long?) = values.firstOrNull { it.event == id }?.let { Triple(it.date, it.title, it.people) }
        fun isSame(day: PlanDay) = now.own(day.event).let { it != null && it == before.own(day.event) }
        fun isFree(day: PlanDay) = now[day.date]?.let { it.taken to it.event } == before[day.date]?.let { it.taken to it.event }
        val skipped = changes.run { (changed + deleted).filterNot(::isSame) + new.filterNot(::isFree) }

        val own = store.ownEvents.filterValues { it.date >= LocalDate.now() }.toMutableMap()
        val written = mutableSetOf<Long>()
        val replaced = mutableSetOf<String>()
        var deleted = 0
        try {
            io {
                for (day in changes.deleted - skipped) day.event!!.let { id -> calendarSource.delete(id); own -= id; replaced += id.toString(); deleted++ }
                for (day in changes.changed - skipped) day.event!!.let { id ->
                    val title = titleOf(day)
                    calendarSource.change(id, day.date, title)
                    // Nur verschoben: Dann wandern auch die Zutaten mit.
                    if (own[id]?.title != title) replaced += id.toString()
                    own[id] = OwnEvent(title, day.date)
                    written += id
                }
                for (day in changes.new - skipped) titleOf(day).let { title -> calendarSource.add(chosen, day.date, title).let { own[it] = OwnEvent(title, day.date); written += it } }
                for (e in changes.errands) written += calendarSource.add(chosen, e.date, e.title, "Einkaufsliste:\n" + e.items.joinToString("\n"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            messages += describe(e)
            // Noch nichts eingetragen: Der Plan bleibt für einen zweiten Versuch offen. Sonst stünde beim nächsten Mal etwas doppelt da.
            if (written.isEmpty() && deleted == 0) return@work
        } finally {
            store.ownEvents = own
        }
        plan = null
        if (replaced.isNotEmpty()) {
            update(ShoppingList.withdraw(items) { CalendarEvent.id(it) in replaced })
            keepTaken(takenEvents.filterKeys { CalendarEvent.id(it) !in replaced })
        }
        // Bisherige Zuordnungen geänderter Termine gelten nicht mehr.
        planned = planned.filter { it.event.id !in written }
        readCalendar()
        val done = listOfNotNull(written.size.takeIf { it > 0 }?.let { "${count(it, "Termin", "Termine")} eingetragen" }, deleted.takeIf { it > 0 }?.let { "$it gelöscht" })
        if (done.isNotEmpty()) messages += done.joinToString(", ") + "."
        if (skipped.isNotEmpty()) messages += "Nicht angetastet, weil sich der Kalender dort inzwischen geändert hat: ${skipped.map { it.date }.distinct().sorted().joinToString { MealPlan.name(it) }}."
        if (toList) import(planned.filter { it.event.id in written && it.isOpen && it.duplicateOf == null })
    }

    // ---- Kochen ----

    var cooking by mutableStateOf<CookingSession?>(null)

    fun cook(choice: Choice, servings: Int? = null, gallery: Gallery? = null) { cooking = CookingSession(choice, servings, gallery) }
    fun cook(recipe: Recipe, servings: Int? = null) = cook(choiceOf(recipe), servings)
    /** Enthält der Termin nur Zutaten, kommen die Schritte aus dem gespeicherten Rezept gleichen Namens. */
    fun cookPlanned(recipe: Recipe, meal: PlannedMeal) {
        val (saved, variant) = (if (recipe.hasSteps) null else known.second.best(recipe.title)) ?: return cook(choiceOf(recipe, meal), meal.servings, gallery(null, recipe.title))
        work {
            // Die Zutaten aus dem Termin gelten, nur die Zubereitung wird ergänzt, bei mehreren Fassungen für jede ihre eigene.
            val steps = fetch(saved).recipe
            cook(choiceOf(recipe.copy(text = steps.text, variants = steps.variants.map { recipe.copy(title = it.title, text = it.text) }), variant), meal.servings, gallery(saved))
        }
    }
    fun cook(meal: PlannedMeal) = work { cook(choiceOf(recipesOf(meal).first(), meal), meal.servings, meal.refs.singleOrNull()?.let { gallery(it) }) }
    fun cook(ref: RecipeRef) = work { cook(choiceOf(fetch(ref).recipe), gallery = gallery(ref)) }

    // ---- Clouds ----

    fun isLinked(source: Source) = clouds[source] != null
    fun label(source: Source) = if (source == Source.LOCAL && folder == null) Source.LIBRARY.label else clouds.label(source)
    fun place(source: Source) = clouds.place(source)
    fun folderName(source: Source) = clouds[source]?.folderName.orEmpty()

    /** Meldung zur gescheiterten Anmeldung; die App zeigt dazu die nötigen Einrichtungsschritte. */
    var googleProblem by mutableStateOf<String?>(null)
    /** Zustimmungsdialog von Google, den die Activity anzeigen muss. */
    var consent by mutableStateOf<PendingIntent?>(null)
    private var consentResult: CompletableDeferred<Intent?>? = null

    fun onConsent(data: Intent?) { consentResult?.complete(data) }

    private suspend fun <T> withGoogle(interactive: Boolean, block: (GoogleDocs) -> T): T {
        val google = testGoogle ?: Edition.drive!!.open(app, if (!interactive) null else { dialog ->
            val waiting = CompletableDeferred<Intent?>()
            consentResult = waiting
            consent = dialog
            waiting.await()
        })
        return io { block(google) }
    }

    private fun connectGoogle() = work {
        val folders = try {
            withGoogle(true) { it.folders() }
        } catch (e: LoginException) {
            googleProblem = if (e.code in LoginException.NO_SERVICES) NO_PLAY else "Fehlercode ${e.code}" + (e.reason?.let { ": $it" } ?: "")
            return@work
        } catch (e: HttpException) {
            if (e.status != 403) throw e
            googleProblem = "Zugriff verweigert (403)." + if (Edition.OWN_PROJECT) " Vermutlich fehlt Schritt 2." else ""
            return@work
        }
        clouds.keep(Source.GOOGLE, CloudAccount())
        browsing = Browsing(Source.GOOGLE, null, folders.recipesFirst())
    }

    /** Laufende Anmeldung bei einem eigenen Server. Jeder Schritt gilt als neu, auch wenn er denselben Inhalt hat. */
    var login by mutableStateOf(saved.get<ArrayList<String>>("anmeldung")?.let { CloudLogin.load(it) }, referentialEqualityPolicy()); private set
    private fun step(new: CloudLogin?) { login = new; saved["anmeldung"] = new?.save() }

    fun startLogin(source: Source) {
        if (source == Source.GOOGLE) connectGoogle() else step(CloudLogin(source, server = CloudServer.mailbox.takeIf { source == Source.MAILBOX }))
    }

    fun endLogin() = step(null)

    /** Ein Schritt der Anmeldung. Was schiefgeht, steht im Dialog; hat der Nutzer inzwischen abgebrochen, zählt das Ergebnis nicht mehr. */
    private fun next(now: CloudLogin, block: suspend () -> CloudLogin?) = work {
        step(now)
        val new = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownServer) {
            now.copy(unknown = e)
        } catch (e: Exception) {
            now.copy(problem = if (e is HttpException && e.status == 401) "Benutzername oder Passwort stimmt nicht." else describe(e))
        }
        if (login === now) step(new)
    }

    fun findServer(address: String) {
        val now = login?.copy(address = address.trim(), unknown = null, problem = null) ?: return
        next(now) {
            val server = io { CloudServer.find(now.address, now.trusted) }
            if (server.product == CloudServer.mailbox.product) return@next now.copy(source = Source.MAILBOX, server = server)
            // Bei Nextcloud stimmt der Nutzer im Browser zu. In der Liste der Geräte dort steht dieser Name.
            now.copy(server = server, pending = if (server.product == null) null else io { Nextcloud.start(Net(trusted = now.trusted), server.url, "${app.getString(R.string.app_name)} (Android)") })
        }
    }

    fun trustServer() {
        val now = login ?: return
        step(now.copy(trusted = now.unknown!!.fingerprint))
        findServer(now.address)
    }

    fun usePassword() = step(login?.copy(pending = null))

    /** Fragt nach, ob der Nutzer im Browser schon zugestimmt hat. */
    suspend fun checkLogin() {
        val now = login ?: return
        val pending = now.pending ?: return
        // Ohne Netz eben beim nächsten Mal
        val account = try {
            io {
                Nextcloud.poll(Net(trusted = now.trusted), pending)?.let { (server, own) ->
                    CloudAccount(now.server!!.product, Nextcloud.files(Net(own, now.trusted), server), own, now.trusted, server)
                }
            }
        } catch (e: IOException) { null } ?: return
        // Das Passwort gibt es nur einmal, also gilt es auch, wenn der Nutzer den Dialog gerade schließt.
        link(now.source, account)
    }

    fun signIn(user: String, password: String) {
        val now = login?.copy(problem = null) ?: return
        val own = Login(user.trim(), password)
        next(now) {
            val root = io { Dav.root(Net(own, now.trusted), now.server!!, own.user) }
            if (login === now) link(now.source, CloudAccount(now.server!!.product, root, own, now.trusted))
            null
        }
    }

    private fun link(source: Source, account: CloudAccount) {
        step(null)
        clouds.keep(source, account)
        browse(source)
    }

    fun disconnect(source: Source) {
        val account = clouds[source] ?: return
        stopSync(source)
        messages += "${label(source)} ist getrennt. Die Dateien dort und auf dem Handy bleiben." + if (source == Source.GOOGLE) " Den Zugriff ganz widerrufen: myaccount.google.com/connections" else ""
        clouds.keep(source, null)
        // Das Passwort der App braucht dort niemand mehr.
        account.server?.let { server -> viewModelScope.launch { runCatching { io { Nextcloud.revoke(Net(account.login, account.trusted), server) } } } }
    }

    // ---- Ordner in der Cloud ----

    var browsing by mutableStateOf<Browsing?>(null); private set
    fun endBrowsing() { browsing = null }

    private fun List<CloudFile>.recipesFirst() = sortedWith(compareBy<CloudFile> { "rezept" !in it.name.lowercase() }.thenBy(Diet.alphabetical) { it.name })

    fun browse(source: Source, path: String? = null) = work {
        browsing = if (source == Source.GOOGLE) Browsing(source, null, withGoogle(false) { it.folders() }.recipesFirst())
            else (path ?: clouds.home(source)).let { Browsing(source, it, clouds.folders(source, it).recipesFirst()) }
    }

    fun createFolder(name: String) = work {
        val (source, path) = browsing ?: return@work
        val new = listOf(path.orEmpty(), LocalRecipes.fileName(name)).filter { it.isNotEmpty() }.joinToString("/")
        clouds.createFolder(source, new)
        browse(source, new)
    }

    fun folderTitle(path: String) = path.substringAfterLast('/').ifEmpty { "Hauptordner" }

    fun takeFolder(source: Source, id: String, name: String) {
        browsing = null
        if (clouds[source]?.folder != id) stopSync(source)
        clouds.keep(source, clouds[source]?.copy(folder = id, folderName = name) ?: return)
        work { load(source); rematch(); offerSync(listOf(source)) }
    }

    // ---- Abgleich zwischen dem Hauptstand und den Clouds ----

    /** Clouds, die Kopien des Hauptstands sind; über ihn kommt alles auch von einer zur anderen. */
    var syncing by mutableStateOf(store.syncing.filter { connected(it) }.toSet()); private set
    private fun keepSyncing(new: Set<Source>) { syncing = new; store.syncing = new }
    private var states by mutableStateOf(syncing.associateWith { store.syncState(it) })
    /** Was beim letzten Abgleich mit dieser Cloud herauskam */
    fun syncState(source: Source): Mirror.State? = states[source]
    private suspend fun keepState(source: Source, state: Mirror.State) {
        if (source !in syncing) return
        states = states + (source to state)
        io { store.saveSyncState(source, state) }
    }

    /** Wartet vor dem ersten Abgleich auf Bestätigung; die Fotos stehen mit im Plan. */
    var syncPlan by mutableStateOf<Pair<Source, Sync.Plan>?>(null); private set
    private var offers = emptyList<Source>()
    private val offering = Mutex()
    private val syncLock = Mutex()
    private var lastSync = 0L

    /** Beendet nur den Abgleich. Was auf dem Handy und in der Cloud liegt, bleibt. */
    fun stopSync(source: Source) {
        keepSyncing(syncing - source)
        states = states - source
        conflicts = conflicts - source
        held = held.filterKeys { it.first != source }
        store.saveSyncState(source, null)
        if (syncPlan?.first == source) syncPlan = null
    }

    /** Fragt vor dem ersten Abgleich nach, eine Cloud nach der anderen. */
    fun prepareSync(source: Source) = work { offerSync(listOf(source)) }

    private suspend fun offerSync(new: List<Source>) = offering.withLock {
        offers = (offers + new).distinct()
        while (syncPlan == null) {
            val source = offers.firstOrNull() ?: break
            offers = offers - source
            if (!connected(source) || source in syncing) continue
            val plan = try {
                syncLock.withLock { load(Source.LOCAL); load(source); preview(source) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // Die übrigen kommen trotzdem an die Reihe.
                messages += describe(e)
                continue
            }
            if (plan.isEmpty) begin(source) else syncPlan = source to plan
        }
    }

    fun startSync(source: Source) = work { syncPlan = null; begin(source); offerSync(emptyList()) }
    fun refuseSync() = work { syncPlan = null; offerSync(emptyList()) }

    private suspend fun begin(source: Source) {
        keepSyncing(syncing + source)
        keepState(source, Mirror.State())
        if (!syncAll()) messages += "${if (folder == null) "Das Handy" else "Rezeptordner"} und ${place(source)} sind auf demselben Stand."
    }

    /** Der Knopf in den Einstellungen: alles, auch große Fotos über mobile Daten */
    fun syncNow() = work { if (!syncAll(full = true) && !isCopying) messages += "Alles auf demselben Stand." }

    /** Was im Hauptstand liegt und zum Abgleich gehört. Nicht lesbare Dateien zählen mit, sonst sähen sie wie gelöscht aus; neu verteilt werden sie nicht. */
    private fun entries(): List<Sync.Entry> {
        val read = localRecipes.associateBy { it.uri }
        return masterFiles.mapNotNull { f ->
            val name = Sync.fileName(f.name, f.folder)
            Sync.Entry(f.uri.toString(), name, f.modified, share = Sync.isPicture(f.dir, name) || read[f.uri]?.let { isShown(it) } == true, path = f.dir, size = f.size)
                .takeIf { !name.startsWith(".") && (it.isPicture || it.extension in Sync.types) }
        }
    }

    private suspend fun mirror(source: Source, state: Mirror.State): Mirror {
        val here = localRecipes.associateBy { it.uri.toString() }
        val there = clouds.recipes(source)
        return Mirror(LocalMaster(local, root), clouds.cloud(source), clouds[source]?.folder ?: throw IOException("Kein Ordner gewählt"), state, clouds.all(source), entries(),
            { f -> there[f.id]?.let { isShown(it) } == true },
            // Ob zwei PDFs gleich sind, sagt ihr Text nicht.
            { c, l -> here[l.id]?.takeIf { it.editable }?.let { l2 -> there[c.id]?.let { it.recipe.text.trim() == l2.recipe.text.trim() } } })
    }

    /** Was der erste Abgleich kopieren würde, samt den Rezepten, die nur in der Bibliothek stehen */
    private suspend fun preview(source: Source): Sync.Plan {
        val mirror = mirror(source, Mirror.State())
        val (recipes, photos) = io { mirror.preview() }
        val taken = (clouds.recipes(source).values + localRecipes).flatMap { listOf(it.key, it.titleKey) }.toSet()
        val own = library.filter { it.file.titleKey !in taken }.map { Sync.Copy(it.file.titleKey, Sync.Entry(it.id, "${LocalRecipes.fileName(it.recipe.title)}.md", 0), null) }
        return Sync.Plan(recipes.downloads + photos.downloads, recipes.uploads + own + photos.uploads)
    }

    /** Was bei einem Abgleich mit allen Clouds herauskam */
    private class Report {
        val down = LinkedHashMap<Source, Int>()
        val up = LinkedHashMap<Source, Int>()
        val renamed = LinkedHashMap<Source, Int>()
        val trashed = LinkedHashMap<Source, Int>()
        val conflicts = linkedSetOf<String>()
        val failed = linkedSetOf<String>()
        /** Meldung → Clouds, bei denen es daran lag */
        val broken = LinkedHashMap<String, MutableList<Source>>()

        fun add(source: Source, result: Mirror.Result) {
            for ((map, n) in listOf(down to result.down, up to result.up, renamed to result.renamed, trashed to result.trashed)) if (n > 0) map.merge(source, n, Int::plus)
            failed += result.failed
        }
    }

    private fun summary(report: Report) = syncing.sorted().flatMap { s ->
        listOfNotNull(report.down[s]?.let { "$it aus ${place(s)} geholt" }, report.up[s]?.let { "$it nach ${place(s)} hochgeladen" }, report.renamed[s]?.let { "$it bei ${place(s)} umbenannt" }, report.trashed[s]?.let { "$it bei ${place(s)} gelöscht" })
    }

    /**
     * Gleicht eine Cloud nach der anderen mit dem Hauptstand ab. Bringt eine etwas Neues mit, bekommen es die früheren in einer zweiten Runde.
     * Fällt eine aus, geht es mit den übrigen weiter. Die Fotos folgen danach im Hintergrund. Liefert, ob es etwas zu melden gab.
     * [full]: auch große Fotos über mobile Daten, [delete]: auch dann löschen, wenn auffällig viel fehlt, [force] wie in [reload]
     */
    private suspend fun syncAll(full: Boolean = false, delete: Boolean = false, force: String? = null): Boolean = syncLock.withLock {
        photoJob?.cancelAndJoin()
        val report = Report()
        suspend fun attempt(source: Source, block: suspend () -> Unit) = try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val problem = describe(e)
            report.broken.getOrPut(problem) { mutableListOf() } += source
            states[source]?.let { keepState(source, it.copy(problem = problem)) }
            false
        }
        val here = try {
            if (folder != null && store.ownFolder.exists()) moveIn() else load(Source.LOCAL)
            adopt()
            true
        } catch (e: IOException) { messages += describe(e); false }
        rematch()
        // Mehr, als der Nutzer beim Bestätigen gesehen hat, ersetzt er nicht.
        val seen = if (force == null) emptyMap() else syncing.associateWith { version(it, force) }
        val ready = syncing.sorted().filter { s -> attempt(s) { clouds.load(s); if (here) sync(s, report, delete, force?.takeIf { version(s, it) == seen[s] }) } }
        val last = ready.indexOfLast { it in report.down }
        ready.take(maxOf(last, 0)).forEach { attempt(it) { sync(it, report, delete, null) } }
        val copies = summary(report)
        if (copies.isNotEmpty()) messages += "Abgeglichen: ${copies.joinToString()}."
        report.conflicts += conflicts.filterKeys { it in syncing }.values.flatten().filter { !it.cloud.isPicture }.map { it.cloud.name } + library.filter { it.id in doubled }.map { it.recipe.title }
        // Was der Nutzer schon weiß, steht weiter in „Rezepte“.
        val news = report.conflicts - reported
        reported = report.conflicts
        if (news.isNotEmpty()) messages += "Unterschiedliche Fassungen, nichts überschrieben: ${news.joinToString()}"
        if (report.failed.isNotEmpty()) messages += "Nicht abgeglichen: ${report.failed.joinToString()}"
        report.broken.forEach { (problem, places) -> messages += "${places.joinToString { place(it) }}: $problem" }
        rematch()
        // Nach einem Ausfall bald wieder versuchen
        lastSync = System.currentTimeMillis() - if (report.broken.isEmpty()) 0 else SYNC_AGAIN - 60_000
        if (here && ready.isNotEmpty()) photoJob = viewModelScope.launch { photos(ready.filter { it in syncing }, full, delete) }
        !here || copies.isNotEmpty() || report.run { conflicts.isNotEmpty() || failed.isNotEmpty() || broken.isNotEmpty() }
    }

    private fun version(source: Source, key: String) = clouds.recipes(source).values.filter { it.key == key }.map { it.recipe.text.trim() }.toSet()

    private suspend fun sync(source: Source, report: Report, delete: Boolean, force: String?) {
        val before = states[source] ?: return
        val mirror = mirror(source, before.copy(problem = null))
        val result = Mirror.Result()
        try {
            io {
                mirror.recipes(delete, result)
                result.conflicts.filter { it.key == force }.forEach { mirror.settle(it, Mirror.Choice.HERE, ""); result.conflicts -= it; result.up++ }
            }
            mirror.state = mirror.state.copy(time = System.currentTimeMillis(), failed = result.failed.toList())
        } finally {
            // Was schon kopiert ist, muss gemerkt werden, auch wenn es danach abbricht.
            withContext(NonCancellable) {
                keepState(source, mirror.state)
                if (result.changed) {
                    // Manche Dateisysteme melden die neue Änderungszeit verzögert.
                    val written = mirror.state.links.filter { (key, link) -> before.links[key]?.localHash != link.localHash }.values.map { it.localId }.toSet()
                    localRecipes = localRecipes.filter { it.uri.toString() !in written }
                    try { load(Source.LOCAL) } catch (e: IOException) { messages += describe(e) }
                }
            }
        }
        if (source !in syncing) return
        conflicts = conflicts + (source to result.conflicts + conflicts[source].orEmpty().filter { it.cloud.isPicture })
        held = held + ((source to false) to result.held)
        report.add(source, result)
        if (result.run { up + renamed + trashed } > 0) clouds.load(source)
    }

    // ---- Fotos abgleichen ----

    private var photoJob: Job? = null
    val isCopying get() = photoJob?.isActive == true
    private var reportedPhotos = emptyList<String>()
    /** Das wievielte von wie vielen Fotos gerade an der Reihe ist */
    var copying by mutableStateOf<Pair<Int, Int>?>(null); private set

    @Suppress("DEPRECATION")
    private fun isMetered() = testMetered ?: (app.getSystemService(Application.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /** Läuft neben allem anderen her. Jedes Foto ist ein eigener Schritt, damit Speichern und Öffnen nicht warten müssen. */
    private suspend fun photos(sources: List<Source>, full: Boolean, delete: Boolean) {
        val small = !full && isMetered()
        val report = Report()
        try {
            sources.forEach { photos(it, report, small, delete) }
            val last = sources.indexOfLast { it in report.down }
            sources.take(maxOf(last, 0)).forEach { photos(it, report, small, delete) }
            val copies = summary(report)
            if (copies.isNotEmpty()) messages += "Fotos abgeglichen: ${copies.joinToString()}."
            val before = reportedPhotos
            reportedPhotos = conflicts.values.flatten().filter { it.cloud.isPicture }.map { "${it.cloud.folder}/${it.cloud.name}" }.distinct()
            (reportedPhotos - before.toSet()).let { if (it.isNotEmpty()) messages += "Verschiedene Fotos mit demselben Namen, nichts überschrieben: ${it.joinToString()}" }
            val big = sources.flatMap { states[it]?.big.orEmpty() }.distinct()
            if (big.isNotEmpty() && big.toSet() != store.bigPhotos) messages += "Größer als ${Mirror.BIGGEST shr 20} MB, nicht kopiert: ${big.joinToString()}"
            store.bigPhotos = big.toSet()
            sources.forEach { previews(it) }
            // Zum Vergleichen muss auch das andere Foto zu sehen sein.
            conflicts.forEach { (s, all) -> all.filter { it.cloud.isPicture && it.cloud.size <= Mirror.BIGGEST }.forEach { c -> clouds.all(s).firstOrNull { it.id == c.cloud.id }?.let { preview(s, it, true) } } }
        } finally { copying = null }
    }

    private suspend fun <T> locked(block: suspend () -> T): T = syncLock.withLock { withContext(NonCancellable) { block() } }

    private suspend fun photos(source: Source, report: Report, small: Boolean, delete: Boolean) {
        val result = Mirror.Result()
        val failed = states[source]?.failed.orEmpty()
        var problem: String? = null
        var mirror: Mirror? = null
        suspend fun <T> step(block: (Mirror) -> T): T? = locked {
            val m = (mirror ?: mirror(source, states[source] ?: return@locked null)).also { mirror = it }
            // Inzwischen kann ein Foto beim Öffnen eines Rezepts geholt worden sein.
            m.state = states[source] ?: return@locked null
            try { io { block(m) } } finally { keepState(source, m.state) }
        }
        try {
            val steps = step { it.pictures(result, delete) } ?: return
            steps.forEachIndexed { i, s ->
                copying = i + 1 to steps.size
                step { it.run(s, result, small) } ?: return
                if (i % 10 == 9 && result.changed) locked { load(Source.LOCAL) }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = describe(e) }
        locked {
            if (result.changed) try { load(Source.LOCAL) } catch (e: IOException) { problem = describe(e) }
            val m = mirror ?: return@locked
            states[source]?.let { keepState(source, it.copy(problem = problem, failed = (failed + result.failed).distinct())) }
            if (source !in syncing) return@locked
            clouds.keepPictures(source, m.files.filter { it.isPicture })
            conflicts = conflicts + (source to conflicts[source].orEmpty().filter { !it.cloud.isPicture } + result.conflicts)
            held = held + ((source to true) to result.held)
        }
        report.add(source, result)
    }

    /** Zählt hoch, wenn ein Vorschaubild angekommen ist. */
    private var previewed by mutableIntStateOf(0)
    private fun previewFile(source: Source, file: CloudFile) = File(Photos.folder(app), Mirror.hash("$source|${file.id}|${file.modified}|${file.version}".toByteArray()) + ".wolke")

    /** Fotos, die es erst in einer Cloud gibt. Ohne Vorschaubild steht an ihrer Stelle der Teller. */
    private val waiting: Map<String, List<Picture>> by derivedStateOf {
        previewed
        states.entries.sortedBy { it.key }.flatMap { (source, state) -> state.waiting.map { f -> f to previewFile(source, f) } }.distinctBy { (f, _) -> f.path.lowercase() to f.name.lowercase() }
            .groupBy({ (f, _) -> f.path.substringAfterLast('/') }, { (f, preview) -> Picture(Uri.fromFile(preview).toString(), f.name, if (preview.exists()) 1 else 0) })
    }

    private suspend fun previews(source: Source) {
        for (f in states[source]?.waiting.orEmpty()) if (!preview(source, f, false)) return
    }

    /** [whole]: notfalls das ganze Foto. False, wenn es gerade nicht geht. */
    private suspend fun preview(source: Source, file: CloudFile, whole: Boolean): Boolean {
        val target = previewFile(source, file)
        if (target.exists()) return true
        val bytes = try { clouds.open(source) { it.preview(file) ?: if (whole) it.download(file) else null } } catch (e: IOException) { return false } ?: return true
        io { target.parentFile!!.mkdirs(); target.writeBytes(bytes) }
        previewed++
        return true
    }

    /** Wer ein Rezept öffnet, will seine Fotos sehen, auch unterwegs. Klappt es nicht, bleibt der Teller. */
    private fun fetchPhotos(name: String) {
        val wanted = states.flatMap { (source, state) -> state.waiting.filter { Sync.isSameName(it.path.substringAfterLast('/'), name) }.map { source to it } }.distinctBy { (_, f) -> f.name.lowercase() }
        if (wanted.isNotEmpty()) viewModelScope.launch {
            for ((source, f) in wanted) try {
                locked {
                    val m = mirror(source, states[source] ?: return@locked)
                    try { io { m.fetch(f) } } finally { keepState(source, m.state) }
                    load(Source.LOCAL)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (e is IOException && Mirror.isLost(e)) return@launch }
        }
    }

    // ---- Wenn der Nutzer entscheiden muss ----

    private var reported = emptySet<String>()
    private var conflicts by mutableStateOf(emptyMap<Source, List<Sync.Conflict>>())
    /** Rezepte der Bibliothek, die es im Hauptstand mit anderem Inhalt gibt */
    private var doubled by mutableStateOf(emptySet<String>())
    /** Cloud und ob es Fotos sind → wie viele Dateien im Hauptstand fehlen und dort noch nicht gelöscht sind */
    private var held by mutableStateOf(emptyMap<Pair<Source, Boolean>, Int>())
    val missingHere: Int get() = held.entries.groupBy { it.key.second }.values.sumOf { all -> all.maxOf { it.value } }

    /** Zwei verschiedene Fassungen derselben Datei. [conflict] fehlt, wenn die andere in der Bibliothek steht. [here] und [there] sind die Texte, falls es welche gibt. */
    class Clash(val title: String, val place: String, val here: String?, val there: String?, val gone: Boolean, val picture: Pair<Picture, Picture>?, internal val source: Source, internal val conflict: Sync.Conflict?, internal val own: LibraryRecipe?)

    /** Ob der Nutzer gerade darüber entscheidet */
    var deciding by mutableStateOf(false)
    var restoringMissing by mutableStateOf(false)

    val clashes: List<Clash> by derivedStateOf {
        library.filter { it.id in doubled }.map { r -> Clash(r.recipe.title, Source.LIBRARY.label, localRecipes.firstOrNull { it.key == r.file.titleKey || it.titleKey == r.file.titleKey }?.recipe?.text, r.recipe.text, false, null, Source.LIBRARY, null, r) } +
            conflicts.entries.sortedBy { it.key }.flatMap { (s, all) -> all.map { c ->
                val photo = if (!c.cloud.isPicture || c.local == null) null else Picture(c.local!!.id, c.local!!.name, c.local!!.modified) to
                    Picture(Uri.fromFile(previewFile(s, CloudFile(c.cloud.id, c.cloud.name, modified = c.cloud.modified, version = c.cloud.version)).also { previewed }).toString(), c.cloud.name, previewed.toLong())
                Clash(if (c.cloud.isPicture) "${c.cloud.folder}: ${c.cloud.name}" else base(c.cloud.name), place(s), c.local?.let { l -> localRecipes.firstOrNull { it.uri.toString() == l.id } }?.recipe?.text, clouds.recipes(s)[c.cloud.id]?.recipe?.text, c.local == null, photo, s, c, null)
            } }
    }

    fun settle(clash: Clash, choice: Mirror.Choice) = work {
        locked {
            val own = clash.own
            if (own != null) {
                val old = localRecipes.firstOrNull { it.key == own.file.titleKey || it.titleKey == own.file.titleKey }
                val suffix = clash.place
                if (choice == Mirror.Choice.BOTH) io { local.create(root, "${own.recipe.title} ($suffix)", Mirror.named(own.text.toByteArray(), suffix).decodeToString()) }
                else if (choice == Mirror.Choice.THERE) {
                    // Ein PDF lässt sich nicht durch Text ersetzen, dann kommt die Fassung daneben.
                    if (old?.editable == true) io { local.write(old.uri, own.text.toByteArray()) }.also { forget(old.uri.toString()) } else io { local.create(root, own.recipe.title, own.text) }
                }
                updateLibrary(library.filter { it.id != own.id })
            } else {
                val conflict = clash.conflict!!
                val m = mirror(clash.source, states[clash.source] ?: return@locked)
                try { io { m.settle(conflict, choice, LocalRecipes.fileName(clash.place)) } } finally { keepState(clash.source, m.state) }
                conflicts = conflicts + (clash.source to conflicts[clash.source].orEmpty() - conflict)
                conflict.local?.let { forget(it.id) }
            }
        }
        reload(setOf(Source.LOCAL))
    }

    /** Im Hauptstand fehlt auffällig viel, und es war Absicht. */
    fun deleteMissing() = work { syncAll(delete = true) }

    /** Es war keine Absicht: Ohne den gemerkten Stand gelten die Dateien in der Cloud als neu und kommen zurück. */
    fun restoreMissing() = work {
        locked {
            load(Source.LOCAL)
            val here = entries().map { it.key }.toSet()
            syncing.forEach { s -> states[s]?.let { keepState(s, it.copy(links = it.links.filterKeys { k -> k in here }, pictures = it.pictures.filterKeys { k -> k in here })) } }
            held = emptyMap()
        }
        syncAll()
    }

    /** Kopiert in der Dateiauswahl gewählte Dateien in den Rezeptordner. */
    fun importFiles(uris: List<Uri>) = work {
        val tree = folder ?: throw IOException("Bitte zuerst einen Rezeptordner wählen.")
        load(Source.LOCAL)
        val failed = mutableListOf<String>()
        var copied = 0
        val have = localRecipes.associateBy { it.key }.toMutableMap()
        val seen = mutableSetOf<String>()
        io {
            for (uri in uris) try {
                val (name, modified, bytes) = local.picked(uri)
                val key = Sync.key(name)
                val old = have[key]
                val extension = name.substringAfterLast('.').lowercase()
                when {
                    // Dasselbe Rezept als Dokument und als PDF nur einmal übernehmen.
                    !seen.add(key) -> Unit
                    old == null -> { local.create(tree, name.substringBeforeLast('.'), extension, bytes); copied++ }
                    // Nur eine neuere Fassung ersetzt die vorhandene Datei.
                    modified > old.modified && old.modified > 0 && old.fileName.substringAfterLast('.').lowercase() == extension -> { local.write(old.uri, bytes); copied++ }
                }
            } catch (e: IOException) {
                failed += uri.lastPathSegment.orEmpty().take(30)
            } catch (e: SecurityException) {
                failed += uri.lastPathSegment.orEmpty().take(30)
            }
        }
        load(Source.LOCAL)
        rematch()
        messages += if (copied == 0 && failed.isEmpty()) "Alles schon vorhanden." else "${count(copied, "Rezept", "Rezepte")} übernommen."
        if (failed.isNotEmpty()) messages += if (failed.size == 1) "Eine Datei war nicht lesbar." else "${failed.size} Dateien waren nicht lesbar."
    }

    /** Schreibt die offene Liste in ein eigenes Dokument "Einkaufsliste" und überschreibt es beim nächsten Mal. */
    fun exportToGoogle() = work {
        val text = listText()
        withGoogle(false) { g ->
            val id = store.googleListId
            val known = id != null && try { g.write(id, text); true } catch (e: HttpException) { if (e.status == 404) false else throw e }
            if (!known) store.googleListId = g.create("Einkaufsliste", text, null).id
        }
        messages += "Liste in Google Docs gespeichert."
    }

    // ---- Picnic ----

    var picnic by mutableStateOf(store.picnicKey != null); private set
    var picnicCountry by mutableStateOf(store.picnicCountry); private set
    var picnicNeedsCode by mutableStateOf(false); private set
    private var pendingPicnic: Picnic? = null

    private fun picnicClient() = Picnic(store.picnicCountry, store.picnicKey) { store.picnicKey = it }

    fun chooseCountry(country: String) { picnicCountry = country; store.picnicCountry = country }

    fun loginPicnic(user: String, password: String) = work {
        val client = picnicClient()
        if (io { client.login(user.trim(), password) }) { pendingPicnic = client; picnicNeedsCode = true } else picnicReady()
    }

    fun verifyPicnic(code: String) = work {
        val client = pendingPicnic ?: return@work
        io { client.verify(code.trim()) }
        picnicReady()
    }

    private suspend fun picnicReady() {
        pendingPicnic = null
        picnicNeedsCode = false
        picnic = true
        messages += "Picnic verbunden."
        load(Source.PICNIC)
        rematch()
    }

    fun logoutPicnic() {
        store.picnicKey = null
        picnic = false
        picnicNeedsCode = false
        pendingPicnic = null
        picnicSaved = emptyList()
        picnicFound = null
    }

    fun searchPicnic(query: String) = work {
        picnicFound = if (query.isBlank()) null else io { picnicClient().search(query.trim()) }
    }

    // ---- Backup ----

    /** Eigene Rezepte mit Dateinamen, ohne die mitgelieferten; was im Ordner und in einer Cloud liegt, nur einmal. */
    private fun ownRecipes(): Map<String, () -> ByteArray> {
        val result = LinkedHashMap<String, () -> ByteArray>()
        val taken = mutableSetOf<String>()
        fun add(name: String, load: () -> ByteArray) {
            var free = name
            var n = 1
            while (!taken.add(free.lowercase())) free = "${name.substringBeforeLast('.')} (${++n}).${name.substringAfterLast('.')}"
            result[free] = load
        }
        localRecipes.forEach { add(it.fileName) { local.bytes(it.uri) } }
        val texts = localRecipes.map { it.recipe.text }.toSet()
        library.filter { it.recipe.text !in texts }.forEach { add(LocalRecipes.fileName(it.recipe.title) + ".md") { it.text.toByteArray() } }
        val keys = localRecipes.map { it.key }.toMutableSet()
        clouds.connected.flatMap { clouds.recipes(it).values }.filter { isShown(it) && keys.add(it.key) }.forEach { add(LocalRecipes.fileName(it.recipe.title) + ".md") { it.recipe.toMarkdown().toByteArray() } }
        return result
    }

    /** Wie viel jeder Punkt umfasst; null, wo Zählen nichts sagt */
    fun backupSizes(): Map<Backup.Part, Int?> = mapOf(Backup.Part.RECIPES to ownRecipes().size, Backup.Part.SETTINGS to null, Backup.Part.LIST to items.size, Backup.Part.FAVORITES to favorites.size)

    fun createBackup(target: Uri, parts: Set<Backup.Part>) = work {
        // Inzwischen gelöschte Dateien sollen das Backup nicht scheitern lassen.
        if (Backup.Part.RECIPES in parts) load(Source.LOCAL)
        fun <T> part(part: Backup.Part, value: () -> T) = if (part in parts) value() else null
        val content = Backup.Content(
            recipes = part(Backup.Part.RECIPES) { ownRecipes() },
            settings = part(Backup.Part.SETTINGS) { store.settings(calendars.firstOrNull { it.id == calendar }?.name) },
            items = part(Backup.Part.LIST) { items },
            imported = takenEvents.keys,
            favorites = part(Backup.Part.FAVORITES) { favorites },
            created = System.currentTimeMillis(),
            events = takenEvents.values.toList(),
            pictures = part(Backup.Part.RECIPES) { masterFiles.filter { Sync.isPicture(it.dir, it.name) }.associate { "${it.folder}/${it.name}" to { local.bytes(it.uri) } } }.orEmpty())
        io { (app.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Datei nicht beschreibbar")).use { Backup.write(it, content) } }
        messages += "Backup gespeichert: ${parts.sorted().joinToString { it.label }}."
    }

    var restoring by mutableStateOf<Restore?>(null); private set

    fun openBackup(source: Uri) = work {
        closeBackup()
        val file = File.createTempFile("backup", ".zip", app.cacheDir)
        try {
            restoring = io {
                (app.contentResolver.openInputStream(source) ?: throw IOException("Datei nicht lesbar")).use { i -> file.outputStream().use { i.copyTo(it) } }
                Restore(Backup.read(file), file)
            }
        } finally {
            if (restoring?.file != file) file.delete()
        }
    }

    fun closeBackup() { restoring?.file?.delete(); restoring = null }

    /** [replace] überschreibt Rezepte, die es schon gibt; sonst bleiben sie, wie sie sind. */
    fun restore(parts: Set<Backup.Part>, replace: Boolean) = work {
        val (content, file) = restoring?.let { it.content to it.file } ?: return@work
        restoring = null
        try {
            if (Backup.Part.SETTINGS in parts) content.settings?.let { settings ->
                store.restore(settings)
                byDish = store.byDish
                hidden = store.hidden
                choices = store.choices
                days = store.days
                listDays = store.listDays
                picnicCountry = store.picnicCountry
                agent = store.agent
                agentChoice = store.agentPlaces
                calendars.firstOrNull { it.name == settings.optString("kalender") }?.let { calendar = it.id; store.calendar = it.id }
            }
            if (Backup.Part.LIST in parts) content.items?.let { list ->
                update(list)
                val (keys, lists) = content.imported.partition { CalendarEvent.isKey(it) }
                keepTaken(keys.associateWith { TakenEvent(it) } + content.events.associateBy { it.event })
                store.oldLists = lists.toSet()
            }
            if (Backup.Part.FAVORITES in parts) content.favorites?.let { keepFavorites(favorites + it) }
            if (Backup.Part.RECIPES in parts) content.recipes?.let { restoreRecipes(it, content.pictures, replace) }
        } finally {
            file.delete()
        }
        planned = emptyList()
        loadCalendar()
        messages += "Wiederhergestellt: ${parts.sorted().joinToString { it.label }}."
    }

    private suspend fun restoreRecipes(files: Map<String, () -> ByteArray>, photos: Map<String, () -> ByteArray>, replace: Boolean) {
        val failed = mutableListOf<String>()
        var kept = 0
        val tree = root.takeIf { hasMaster }
        val here = localRecipes.associateBy { it.fileName.lowercase() }
        val own = library.toMutableList()
        io {
            for ((name, load) in files) try {
                val old = here[name.lowercase()]
                val bytes = load()
                if (tree != null) when {
                    old == null -> local.create(tree, name.substringBeforeLast('.'), name.substringAfterLast('.').lowercase(), bytes)
                    local.bytes(old.uri).contentEquals(bytes) -> Unit
                    replace -> local.write(old.uri, bytes)
                    else -> kept++
                } else {
                    val recipe = local.parse(name, bytes)
                    val text = if (name.endsWith(".md", true)) bytes.decodeToString() else recipe.toMarkdown()
                    val i = own.indexOfFirst { it.file.titleKey == Sync.key(recipe.title) }
                    when {
                        i < 0 -> own += LibraryRecipe(UUID.randomUUID().toString(), text)
                        own[i].text == text -> Unit
                        replace -> own[i] = own[i].copy(text = text)
                        else -> kept++
                    }
                }
            } catch (e: Exception) {
                failed += name
            }
        }
        if (tree == null) updateLibrary(own)
        if (photos.isNotEmpty()) syncLock.withLock { io {
            if (folder == null) store.ownFolder.mkdirs()
            val old = local.files(root, Sync::isArchive).associateBy { "${it.dir}/${it.name}".lowercase() }
            for ((name, load) in photos) try {
                val dir = "${Pictures.FOLDER}/${name.substringBefore('/')}"
                val there = old["$dir/${name.substringAfter('/')}".lowercase()]
                if (there == null) local.createIn(root, dir, name.substringAfter('/'), load())
                else if (!local.bytes(there.uri).contentEquals(load())) { if (replace) local.write(there.uri, load()) else kept++ }
            } catch (e: Exception) { failed += name }
        } }
        localRecipes = emptyList()
        reload(setOf(Source.LOCAL))
        if (kept > 0) messages += "Schon anders vorhanden und nicht überschrieben: ${count(kept, if (photos.isEmpty()) "Rezept" else "Datei", if (photos.isEmpty()) "Rezepte" else "Dateien")}."
        if (failed.isNotEmpty()) messages += "Nicht wiederhergestellt: ${failed.joinToString()}"
    }

    init {
        refreshAll()
        loadCalendar()
    }

    companion object {
        /** Zeiträume zur Auswahl, in Tagen */
        val PERIODS = listOf(3, 7, 30, 90)
        const val LOOKAHEAD = 90
        /** Kommt die App nach dieser Zeit wieder nach vorn, gleicht sie noch einmal ab. */
        private const val SYNC_AGAIN = 10 * 60_000L
        /** Zeiträume beim Planen */
        val PLAN_DAYS = listOf(3, 7, 14)
        /** So viele Tage bleiben vergangene Gerichte stehen: Wer für Dienstag plant, kauft oder kocht vielleicht erst am Donnerstag. */
        const val OVERDUE = 3
        const val CALENDAR_NAME = "Einkaufsliste"
        const val PHOTO = "fotos/foto.jpg"
        const val NO_PLAY = "Auf diesem Handy fehlen die Google-Play-Dienste. Ohne sie geht die Anmeldung nicht. Rezepte liest die App weiter aus deinem Ordner."
        private const val BUILTIN = "rezepte"
        private const val WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Ersetzt in Tests die Frage, ob das Netz Geld kostet. */
        @VisibleForTesting var testMetered: Boolean? = null
        /** Ersetzt Google in Tests. */
        @VisibleForTesting var testGoogle: GoogleDocs? = null
    }
}

fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

/** Mitternacht [days] Tage nach [from]; ohne Angabe heute früh. */
fun today(days: Int = 0, from: Long = System.currentTimeMillis()): Long = Calendar.getInstance().apply {
    timeInMillis = from
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, days)
}.timeInMillis

/** "heute", "morgen", "Do, 31. Dez." oder "überfällig seit Di, 29. Dez." */
fun dayText(time: Long): String = when (time) {
    in today() until today(1) -> "heute"
    in today(1) until today(2) -> "morgen"
    else -> (if (time < today()) "überfällig seit " else "") + SimpleDateFormat("EEE, d. MMM", Locale.GERMAN).format(Date(time))
}
