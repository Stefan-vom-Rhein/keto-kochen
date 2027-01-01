package de.stretch.einkaufsliste

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.core.content.edit
import de.stretch.einkaufsliste.core.Food
import de.stretch.einkaufsliste.core.Mirror
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.ShoppingItem
import de.stretch.einkaufsliste.core.ShoppingList
import de.stretch.einkaufsliste.core.Sync
import de.stretch.einkaufsliste.core.TakenEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** Rezept der App-eigenen Bibliothek; der Name steht als Überschrift im Text. */
data class LibraryRecipe(val id: String, val text: String) {
    val file by lazy { RecipeParser.parse("Rezept", text).let { RecipeFile(it.title, 0, it) } }
    val recipe get() = file.recipe
}

/** Zuletzt gelesener Inhalt einer Datei in der Cloud */
data class CloudText(val modified: Long, val text: String, val version: String)

/** Wer Gerichte in den Kalender einträgt. Genau einer, sonst stünde alles doppelt da. */
enum class Agent(val key: String) { APP("app"), OTHER("fremd") }

/** Gericht, das „Woche planen“ eingetragen hat, wie es im Kalender heißt */
data class OwnEvent(val title: String, val date: LocalDate)

/** Alles, was die App dauerhaft speichert – nur im privaten App-Speicher. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)
    private val file = AtomicFile(File(context.filesDir, "liste.json"))

    fun loadItems(): List<ShoppingItem> =
        if (!file.baseFile.exists()) emptyList() else runCatching { ShoppingList.fromJson(JSONArray(file.readFully().decodeToString()), due) }.getOrDefault(emptyList())

    fun saveItems(items: List<ShoppingItem>) = write(file, ShoppingList.toJson(items).toString())

    private fun write(file: AtomicFile, text: String) {
        val out = file.startWrite()
        try {
            out.write(text.toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    private val files = context.filesDir
    /** Google Drive gab es schon vor den anderen Clouds, seine Schlüssel und Dateien heißen noch wie damals. */
    private fun textFile(source: Source) = AtomicFile(File(files, if (source == Source.GOOGLE) "drive.json" else "${source.name.lowercase()}.json"))
    private fun key(name: String, source: Source) = if (source == Source.GOOGLE) name else "${name}_${source.name.lowercase()}"

    /** Zuletzt gelesene Rezepte einer Cloud nach Datei-ID. Spart das erneute Laden. */
    fun loadTexts(source: Source): Map<String, CloudText> = textFile(source).let { file -> if (!file.baseFile.exists()) emptyMap() else runCatching {
        val json = JSONObject(file.readFully().decodeToString())
        json.keys().asSequence().associateWith { id -> json.getJSONArray(id).run { CloudText(getLong(0), getString(1), optString(2)) } }
    }.getOrDefault(emptyMap()) }

    fun saveTexts(source: Source, texts: Map<String, CloudText>) = textFile(source).let { file ->
        if (texts.isEmpty()) file.delete()
        else write(file, JSONObject().apply { texts.forEach { (id, t) -> put(id, JSONArray().put(t.modified).put(t.text).put(t.version)) } }.toString())
    }

    private fun set(key: String): Set<String> = prefs.getStringSet(key, emptySet())!!.toSet()
    private fun put(key: String, value: Set<String>) = prefs.edit { putStringSet(key, value) }

    /** Von Hand ausgeblendete Dateien (Sync-Schlüssel, in älteren Versionen noch ohne Umschrift der Umlaute). */
    var hidden: Set<String>
        get() = set("ausgeblendet").map { Sync.key(it) }.toSet()
        set(v) = put("ausgeblendet", v)

    /** Favoriten, als Sync-Schlüssel des Rezeptnamens: So gelten sie für jede Quelle und überstehen ein Backup. */
    var favorites: Set<String>
        get() = set("favoriten")
        set(v) = put("favoriten", v)

    private val libraryFile = AtomicFile(File(context.filesDir, "bibliothek.json"))

    fun loadLibrary(): List<LibraryRecipe> {
        if (!libraryFile.baseFile.exists()) return emptyList()
        val json = JSONArray(libraryFile.readFully().decodeToString())
        return (0 until json.length()).map { json.getJSONObject(it) }.map { LibraryRecipe(it.getString("id"), it.getString("text")) }
    }

    fun saveLibrary(recipes: List<LibraryRecipe>) = write(libraryFile,
        JSONArray().apply { recipes.forEach { put(JSONObject().put("id", it.id).put("text", it.text)) } }.toString())

    private fun string(key: String) = prefs.getString(key, null)
    private fun put(key: String, value: String?) = prefs.edit { putString(key, value) }

    var folder: Uri?
        get() = string("ordner")?.let(Uri::parse)
        set(v) = put("ordner", v?.toString())
    /** Der eine Kalender mit den Einkaufslisten */
    var calendar: Long?
        get() = prefs.getLong("einkaufskalender", -1).takeIf { it >= 0 }
        set(v) = prefs.edit { putLong("einkaufskalender", v ?: -1) }
    private val takenFile = AtomicFile(File(files, "termine.json"))

    /** Übernommene Termine nach ihrem Schlüssel; mehr als den merkten sich ältere Versionen nicht. */
    fun loadTaken(): Map<String, TakenEvent> {
        val events = if (!takenFile.baseFile.exists()) emptyList() else runCatching { TakenEvent.fromJson(JSONArray(takenFile.readFully().decodeToString())) }.getOrDefault(emptyList())
        return (set("importiert").map { TakenEvent(it) } + events).associateBy { it.event }
    }

    fun saveTaken(events: Collection<TakenEvent>) {
        write(takenFile, TakenEvent.toJson(events).toString())
        prefs.edit { remove("importiert") }
    }

    /** Termine, die der Nutzer selbst von der Liste genommen hat: Die App ordnet ihnen nicht noch einmal von sich aus Zutaten zu. */
    var released: Set<String>
        get() = set("zurueckgenommen")
        set(v) = put("zurueckgenommen", v)

    /** Zutatenlisten, die ältere Versionen neben den Terminen führten; nach dem ersten Lesen des Kalenders leer */
    var oldLists: Set<String>
        get() = set("importierte_listen")
        set(v) = put("importierte_listen", v)

    private fun json(key: String) = runCatching { JSONObject(string(key) ?: "{}") }.getOrDefault(JSONObject())

    /** Gericht → Kochtag; seit Version 1.15 steht er bei den Posten */
    private val due get() = json("kochtage").let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }
    /** Zuletzt Gewähltes, nur wo es vom Rezept abweicht: Rezept → Fassung und darunter zeilenweise die Zutaten */
    var choices: Map<String, String>
        get() = json("wahl").let { o -> o.keys().asSequence().associateWith { o.optString(it) } }
        set(v) = put("wahl", JSONObject(v).toString())
    private fun period(key: String) = prefs.getInt(key, 7).let { days -> AppModel.PERIODS.firstOrNull { it >= days } ?: AppModel.LOOKAHEAD }
    /** Zeitraum im Kalender */
    var days: Int
        get() = period("tage")
        set(v) = prefs.edit { putInt("tage", v) }
    /** Zeitraum der Einkaufsliste */
    var listDays: Int
        get() = period("tage_liste")
        set(v) = prefs.edit { putInt("tage_liste", v) }
    var byDish: Boolean
        get() = prefs.getBoolean("nach_gericht", true)
        set(v) = prefs.edit { putBoolean("nach_gericht", v) }

    /** Von der App eingetragene Gerichte nach Kennung des Termins. Nur diese darf sie ändern, und nur, solange sie niemand bearbeitet hat. */
    var ownEvents: Map<Long, OwnEvent>
        get() = runCatching { json("eigene_termine").let { o -> o.keys().asSequence().associate { k -> k.toLong() to o.getJSONArray(k).run { OwnEvent(getString(1), LocalDate.ofEpochDay(getLong(0))) } } } }.getOrDefault(emptyMap())
        set(v) = put("eigene_termine", JSONObject().apply { v.forEach { (id, e) -> put(id.toString(), JSONArray().put(e.date.toEpochDay()).put(e.title)) } }.toString())
    /** Zuletzt beim Planen gewählt */
    var planPeople: Int?
        get() = prefs.getInt("plan_personen", 0).takeIf { it > 0 }
        set(v) = prefs.edit { putInt("plan_personen", v ?: 0) }
    var planFood: Food
        get() = Food.entries.firstOrNull { it.name == string("plan_ernaehrung") } ?: Food.ALL
        set(v) = put("plan_ernaehrung", v.name)

    var agent: Agent
        get() = Agent.entries.firstOrNull { it.key == string("agent") } ?: Agent.APP
        set(v) = put("agent", v.key)
    /** Wohin ein fremder Agent neue Rezepte legt; null: Voreinstellung, also alle verbundenen Clouds */
    var agentPlaces: Set<Source>?
        get() = prefs.getStringSet("agent_orte", null)?.let { names -> Source.entries.filter { it.name in names }.toSet() }
        set(v) = prefs.edit { putStringSet("agent_orte", v?.map { it.name }?.toSet()) }

    /** Zugang zu einer Cloud; bei Google merkt sich die App nur, dass sie verbunden ist, und den Ordner. */
    fun account(source: Source): CloudAccount? = if (source != Source.GOOGLE) runCatching { CloudAccount.fromJson(JSONObject(string(key("cloud", source))!!)) }.getOrNull()
        else CloudAccount(folder = string("google_ordner"), folderName = string("google_ordner_name")).takeIf { prefs.getBoolean("google", false) }

    fun save(source: Source, account: CloudAccount?) = if (source != Source.GOOGLE) put(key("cloud", source), account?.toJson()?.toString())
        else prefs.edit { putBoolean("google", account != null); putString("google_ordner", account?.folder); putString("google_ordner_name", account?.folderName) }

    /** Nach der ersten Bestätigung gleicht die App diese Clouds bei jedem Start selbst ab. */
    var syncing: Set<Source>
        get() = Source.entries.filter { it.isCloud && prefs.getBoolean(key("abgleich", it), false) }.toSet()
        set(v) = prefs.edit { Source.entries.filter { it.isCloud }.forEach { putBoolean(key("abgleich", it), it in v) } }

    /** Schon als zu groß gemeldete Fotos */
    var bigPhotos: Set<String>
        get() = set("grosse_fotos")
        set(value) = put("grosse_fotos", value)

    /** Rezepte und Fotos des Nutzers, solange er keinen Rezeptordner gewählt hat. Liegt nicht im Zwischenspeicher: Den räumt Android bei wenig Platz von selbst. */
    val ownFolder = File(files, "rezeptordner")

    private fun stateFile(source: Source) = AtomicFile(File(files, "abgleich_${source.name.lowercase()}.json"))

    /** Was beim letzten Abgleich mit dieser Cloud galt. Ist das nicht lesbar, wird wie beim ersten Mal nur zusammengeführt. */
    fun syncState(source: Source): Mirror.State = stateFile(source).let { file ->
        if (file.baseFile.exists()) runCatching { Mirror.State.fromJson(JSONObject(file.readFully().decodeToString())) }.getOrDefault(Mirror.State())
        // Bis Version 1.15 stand er bei den Einstellungen.
        else Mirror.State(runCatching { Mirror.State.links(json(key("abgleich_stand", source))).mapKeys { Sync.key(it.key) } }.getOrDefault(emptyMap()))
    }

    fun saveSyncState(source: Source, state: Mirror.State?) {
        if (state == null) stateFile(source).delete() else write(stateFile(source), state.toJson().toString())
        if (key("abgleich_stand", source) in prefs) put(key("abgleich_stand", source), null as String?)
    }
    var googleListId: String?
        get() = string("google_liste")
        set(v) = put("google_liste", v)
    var picnicKey: String?
        get() = string("picnic")
        set(v) = put("picnic", v)
    var picnicCountry: String
        get() = string("picnic_land") ?: "DE"
        set(v) = put("picnic_land", v)

    /** Einstellungen fürs Backup: keine Zugangsdaten und keine Freigaben, denn die gelten nur auf diesem Gerät. */
    fun settings(calendarName: String?): JSONObject = JSONObject().put("tage", days).put("tage_liste", listDays).put("nach_gericht", byDish).put("ausgeblendet", JSONArray(hidden))
        .put("wahl", JSONObject(choices)).put("picnic_land", picnicCountry).put("kalender", calendarName)
        .put("agent", agent.key).put("agent_orte", agentPlaces?.let { p -> JSONArray(p.map { it.name }) } ?: JSONObject.NULL)
        .put("plan_personen", planPeople ?: 0).put("plan_ernaehrung", planFood.name)

    fun restore(settings: JSONObject) {
        days = settings.optInt("tage", days)
        listDays = settings.optInt("tage_liste", listDays)
        byDish = settings.optBoolean("nach_gericht", byDish)
        settings.optJSONArray("ausgeblendet")?.let { a -> hidden = (0 until a.length()).map { a.optString(it) }.toSet() }
        settings.optJSONObject("wahl")?.let { o -> choices = o.keys().asSequence().associateWith { o.optString(it) } }
        // Ältere Backups kennen den Agenten noch nicht, dann bleibt alles wie eingestellt.
        Agent.entries.firstOrNull { it.key == settings.optString("agent") }?.let { agent = it }
        if (settings.has("agent_orte")) agentPlaces = settings.optJSONArray("agent_orte")?.let { a -> (0 until a.length()).map { a.optString(it) }.let { names -> Source.entries.filter { it.name in names }.toSet() } }
        if (settings.has("plan_personen")) planPeople = settings.optInt("plan_personen").takeIf { it > 0 }
        Food.entries.firstOrNull { it.name == settings.optString("plan_ernaehrung") }?.let { planFood = it }
        settings.optString("picnic_land").takeIf { it.length == 2 }?.let { picnicCountry = it }
    }
}
