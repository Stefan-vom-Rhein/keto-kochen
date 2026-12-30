package de.stretch.einkaufsliste

import android.app.Application
import android.net.Uri
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.Importer
import de.stretch.einkaufsliste.core.Recipe
import de.stretch.einkaufsliste.core.RecipeDraft
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.Scan
import de.stretch.einkaufsliste.core.ScanLine
import de.stretch.einkaufsliste.core.Sync
import de.stretch.einkaufsliste.core.Web
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Ein gelesenes Rezept, das der Nutzer vor dem Speichern prüft. */
class Review(
    val draft: RecipeDraft,
    /** Zeilen, die schlecht zu lesen waren */
    val unsure: List<String> = emptyList(),
    /** Gelesene Fotos; mit einem weiteren zusammen lassen sie sich besser ordnen. */
    val pages: List<List<ScanLine>> = emptyList(),
    val scanned: Boolean = pages.isNotEmpty(),
    val id: String = UUID.randomUUID().toString(),
) {
    fun save() = listOf(id, draft.title, draft.diet.name, draft.body, scanned.toString())

    companion object {
        /** Ohne die Fotos: Die sind zu groß, um sie mit der Oberfläche zu sichern. */
        fun load(saved: List<String>) = saved.chunked(5).map { (id, title, diet, body, scanned) -> Review(RecipeDraft(title, Diet.valueOf(diet), body), scanned = scanned.toBoolean(), id = id) }
    }
}

/** Eines von vielen Rezepten aus einem Import; gespeichert wird, was angehakt ist. [file]: woher es stammt, [doubtful]: vielleicht gar kein Rezept */
data class Collected(
    val draft: RecipeDraft, val file: String, val ingredients: Int, val steps: Int, val doubtful: Boolean, val chosen: Boolean, val id: String = UUID.randomUUID().toString(),
) {
    val key = Sync.key(draft.title)

    fun toJson(): JSONObject = JSONObject().put("id", id).put("titel", draft.title).put("art", draft.diet.name).put("text", draft.body).put("datei", file)
        .put("zutaten", ingredients).put("schritte", steps).put("fraglich", doubtful).put("an", chosen)

    /** Zählt, was die App in dem gespeicherten Text versteht. */
    fun counted(): Collected = RecipeParser.parse(draft.title, draft.markdown).let { r -> copy(ingredients = r.ingredients.size, steps = r.steps.count { !RecipeParser.isTips(it) }) }

    companion object {
        fun of(recipe: Recipe, file: String): Collected = RecipeParser.isRecipe(recipe).let { Collected(RecipeDraft.of(recipe), file, 0, 0, !it, it).counted() }

        fun fromJson(o: JSONObject) = Collected(RecipeDraft(o.getString("titel"), Diet.valueOf(o.getString("art")), o.getString("text")), o.getString("datei"),
            o.getInt("zutaten"), o.getInt("schritte"), o.getBoolean("fraglich"), o.getBoolean("an"), o.getString("id"))
    }
}

/** Macht aus Fotos, Bildschirmfotos, Dateien und Internetseiten Rezepte zum Prüfen. */
class RecipeReader(private val app: Application, private val local: LocalRecipes) {
    private fun <T> ocr(block: (Ocr) -> T): T = try {
        Ocr(app).use(block)
    } catch (e: OutOfMemoryError) {
        throw IOException("Das Bild ist zu groß für den Arbeitsspeicher.")
    }

    /** Was in den Dateien stand: [single], wenn es genau ein Rezept ist; [failed] nennt Datei und Grund, [skipped] zählt Dateien ohne Rezept. */
    class Result(val all: List<Collected>, val single: Review?, val failed: List<String>, val skipped: Int = 0)

    /**
     * Bilder ergeben zusammen ein Rezept, aus anderen Dateien kommen beliebig viele.
     * [next] erfährt, was gerade gelesen wird, und beendet das Lesen mit false.
     */
    fun read(uris: List<Uri>, next: (String) -> Boolean): Result {
        val (images, files) = uris.partition { local.isImage(it) }
        val failed = mutableListOf<String>()
        val photos = if (images.isEmpty()) null else try {
            review(photos(images))
        } catch (e: IOException) {
            if (files.isEmpty()) throw e
            failed += "Bilder (${e.message})"
            null
        }
        val result = documents(files.map { uri -> local.info(uri).first to { local.open(uri) } }, next)
        val all = listOfNotNull(photos?.let { p -> Collected(p.draft, "Foto", 0, 0, false, true).counted() }) + result.all
        return Result(all, if (all.size > 1) null else photos ?: result.single, failed + result.failed)
    }

    /** Alles aus einem Ordner samt Unterordnern; was kein Rezept ist, fällt weg. */
    fun folder(tree: Uri, next: (String) -> Boolean): Result {
        val result = documents(local.files(tree).map { f -> f.path to { local.open(f.uri) } }, next)
        val (all, others) = result.all.partition { it.ingredients > 0 }
        return Result(all, result.single?.takeIf { others.isEmpty() } ?: all.singleOrNull()?.let { Review(it.draft) }, result.failed, others.size)
    }

    private fun documents(files: List<Pair<String, () -> InputStream>>, next: (String) -> Boolean): Result {
        val failed = mutableListOf<String>()
        var eyes: Ocr? = null
        fun eyes() = eyes ?: Ocr(app).also { eyes = it }
        // Ein einzelnes eingescanntes Rezept lässt sich danach noch um Fotos ergänzen.
        var scanned = emptyList<List<ScanLine>>()
        var now = ""
        val importer = Importer(app.cacheDir,
            pdf = { file ->
                val pages = local.pages(file)
                fun letters(lines: List<ScanLine>) = lines.sumOf { l -> l.text.count { it.isLetter() } }
                // Eingescannte PDFs bestehen nur aus Bildern; manche App schreibt ihren Namen dazu.
                val empty = pages.indices.filter { letters(pages[it]) < 40 }
                val read = if (empty.size * 2 <= pages.size) emptyMap() else try {
                    eyes().readPdf(file, empty) { n -> next("$now, Seite ${n + 1} von ${pages.size}") }.filter { (n, lines) -> letters(lines) > letters(pages[n]) }
                } catch (e: IOException) {
                    if (pages.sumOf(::letters) == 0) throw e
                    emptyMap()
                }
                scanned = read.toSortedMap().values.toList()
                if (read.size == pages.size) Scan.book(scanned) else Scan.document(pages.mapIndexed { n, lines -> read[n] ?: lines })
            },
            image = { file -> eyes().read(Uri.fromFile(file)).let { scanned = listOf(it); Scan.text(scanned) } },
            next = { i, n, name -> now = if (n == 1) "Lese $name" else "Lese $i von $n: $name"; next(now) },
        ) { name, reason -> failed += "$name ($reason)" }
        val found = try { importer.read(files) } finally { eyes?.close() }
        val all = distinct(found.map { Collected.of(it.recipe, it.file) })
        return Result(all, all.singleOrNull()?.let { if (scanned.isEmpty()) Review(it.draft) else review(scanned) }, failed)
    }

    /** Dasselbe Rezept als Dokument und als PDF kommt nur einmal, verschiedene mit gleichem Namen bekommen eine Nummer. Fragliches steht am Ende. */
    private fun distinct(all: List<Collected>): List<Collected> {
        val bodies = mutableMapOf<String, MutableSet<String>>()
        return all.mapNotNull { c ->
            val same = bodies.getOrPut(c.key) { mutableSetOf() }
            when {
                !same.add(c.draft.body.lowercase().filter { it.isLetterOrDigit() }) -> null
                same.size > 1 -> c.copy(draft = c.draft.copy(title = "${c.draft.title} ${same.size}"))
                else -> c
            }
        }.sortedBy { it.doubtful }
    }

    fun photos(uris: List<Uri>): List<List<ScanLine>> = ocr { o -> uris.map { o.read(it) } }

    fun review(pages: List<List<ScanLine>>): Review {
        val text = Scan.text(pages).ifEmpty { throw IOException("Auf dem Bild ist kein Text zu erkennen.") }
        return Review(RecipeDraft.of(RecipeParser.parse("", text)), Scan.unsure(pages), pages)
    }

    fun page(link: String) = Review(RecipeDraft.of(Web.recipe(link)))
}
