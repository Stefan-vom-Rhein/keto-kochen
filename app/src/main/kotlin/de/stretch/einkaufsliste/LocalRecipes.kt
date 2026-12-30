package de.stretch.einkaufsliste

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.Office
import de.stretch.einkaufsliste.core.Recipe
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.Scan
import de.stretch.einkaufsliste.core.ScanLine
import de.stretch.einkaufsliste.core.Sync
import de.stretch.einkaufsliste.core.TextFile
import de.stretch.einkaufsliste.core.Unreadable
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Ein gelesenes Rezept aus einer Datei. Alles wird gleich beim Laden bestimmt: Dort läuft es im Hintergrund, und ein Fehler betrifft nur diese eine Datei. */
open class RecipeFile(val fileName: String, val modified: Long, val recipe: Recipe, val version: String = "") {
    val hasSteps = recipe.hasSteps
    val diet = Diet.of(fileName, recipe)
    val key = Sync.key(fileName)
    val titleKey = Sync.key(recipe.title)
}

class LocalRecipe(val uri: Uri, fileName: String, modified: Long, recipe: Recipe, val inRoot: Boolean) : RecipeFile(fileName, modified, recipe) {
    val editable get() = fileName.substringAfterLast('.').lowercase() in setOf("md", "txt")
}

/** Rezepte aus einem Ordner auf dem Gerät, den der Nutzer über die Systemauswahl freigibt. */
class LocalRecipes(private val context: Context) {
    private val resolver get() = context.contentResolver

    /** Eine Datei in einem freigegebenen Ordner; [path] ab diesem Ordner */
    class Entry(val uri: Uri, val path: String, val modified: Long) {
        val name get() = path.substringAfterLast('/')
        val folder get() = path.substringBeforeLast('/', "").substringAfterLast('/')
        val inRoot get() = '/' !in path
    }

    /** Alle Dateien samt Unterordnern, außer denen, die [skip] auslässt. */
    fun files(tree: Uri, skip: (String) -> Boolean = { false }): List<Entry> {
        val result = mutableListOf<Entry>()
        // Kennung und Pfad
        val folders = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED)
        while (folders.isNotEmpty()) {
            val (folder, path) = folders.removeFirst()
            resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    if (c.getString(2) == Document.MIME_TYPE_DIR) { if (!skip(name)) folders += id to "$path$name/" } else result += Entry(DocumentsContract.buildDocumentUriUsingTree(tree, id), path + name, c.getLong(3))
                }
            }
        }
        return result
    }

    /** Liest alle Rezepte samt Unterordnern; unveränderte Dateien kommen aus [known]. */
    fun load(tree: Uri, known: List<LocalRecipe>, onError: (String) -> Unit): List<LocalRecipe> {
        val cache = known.associateBy { it.uri }
        return files(tree, Sync::isArchive).mapNotNull { f ->
            // Rezepte, die in einem eigenen Ordner alle gleich heißen, tragen dessen Namen.
            val name = Sync.fileName(f.name, f.folder)
            if (name.startsWith(".") || name.substringAfterLast('.', "").lowercase() !in Sync.types) return@mapNotNull null
            val cached = cache[f.uri]?.takeIf { it.modified == f.modified && f.modified > 0 }
            try {
                cached ?: LocalRecipe(f.uri, name, f.modified, parse(name, bytes(f.uri)), f.inRoot)
            } catch (e: Throwable) {
                // PDFBox bricht bei kaputten Dateien auch mit einem StackOverflowError ab.
                onError(name)
                null
            }
        }
    }

    /** Das Rezept einer Datei; leer bei einem PDF, das nur aus Bildern besteht. */
    fun parse(name: String, bytes: ByteArray): Recipe {
        val title = name.substringBeforeLast('.').replace('_', ' ')
        return when (name.substringAfterLast('.').lowercase()) {
            "docx", "doc", "odt" -> RecipeParser.parse(title, Office.read(bytes))
            "pdf" -> { PDFBoxResourceLoader.init(context); Scan.recipe(title, PDDocument.load(bytes).use(::layout)) }
            else -> RecipeParser.parse(title, TextFile.decode(bytes))
        }
    }

    fun bytes(uri: Uri): ByteArray = (resolver.openInputStream(uri) ?: throw IOException("Datei nicht lesbar")).use { it.readBytes() }

    /** Eine in der Dateiauswahl gewählte Datei; Google-Dokumente haben keinen eigenen Inhalt und kommen als PDF. */
    fun picked(uri: Uri): Triple<String, Long, ByteArray> {
        val (name, modified) = info(uri)
        if (name.substringAfterLast('.', "").lowercase() in Sync.types) return Triple(name, modified, bytes(uri))
        // Geteilte Dateien heißen manchmal nur wie ihr Titel, die Art steht dann daneben.
        extension(uri)?.let { return Triple("$name.$it", modified, bytes(uri)) }
        if (resolver.getStreamTypes(uri, PDF)?.contains(PDF) != true) throw IOException("Format nicht unterstützt")
        val file = resolver.openTypedAssetFileDescriptor(uri, PDF, null) ?: throw IOException("Datei nicht lesbar")
        return Triple("$name.pdf", modified, file.use { f -> f.createInputStream().use { it.readBytes() } })
    }

    /** Inhalt einer Datei beliebiger Art; Google-Dokumente gibt es als Word-Datei, wenn die Drive-App das anbietet, sonst als PDF. */
    fun open(uri: Uri): InputStream {
        val type = if (resolver.getType(uri)?.startsWith("application/vnd.google-apps") == true) resolver.getStreamTypes(uri, "*/*")?.toList().orEmpty().let { all -> exports.firstOrNull { it in all } } else null
        return if (type == null) resolver.openInputStream(uri) ?: throw IOException("Datei nicht lesbar")
            else (resolver.openTypedAssetFileDescriptor(uri, type, null) ?: throw IOException("Datei nicht lesbar")).createInputStream()
    }

    fun info(uri: Uri): Pair<String, Long> {
        var name = "Rezept"
        var modified = 0L
        // Nicht jede App kennt die Spalte mit der Änderungszeit.
        resolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getColumnIndex(Document.COLUMN_DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) } ?: name
                modified = c.getColumnIndex(Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 }?.let { c.getLong(it) } ?: 0L
            }
        }
        return name to modified
    }

    private fun extension(uri: Uri): String? = resolver.getType(uri)?.let { type ->
        (Sync.docFormats.entries.firstOrNull { it.value == type }?.key ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(type))?.takeIf { it in Sync.types }
    }

    fun isImage(uri: Uri): Boolean = resolver.getType(uri)?.startsWith("image/") == true

    /** Die Seiten eines PDFs; ein ganzes Kochbuch passt nicht immer in den Arbeitsspeicher. */
    fun pages(file: File): List<List<ScanLine>> {
        PDFBoxResourceLoader.init(context)
        val document = try {
            PDDocument.load(file, MemoryUsageSetting.setupMixed(16L shl 20).setTempDir(context.cacheDir))
        } catch (e: InvalidPasswordException) {
            throw Unreadable("mit Passwort geschützt")
        }
        return document.use(::layout)
    }

    /** Die Stücke aller Zeilen jeder Seite mit ihrer Lage */
    private fun layout(pdf: PDDocument): List<List<ScanLine>> {
        val pages = List(pdf.numberOfPages) { mutableListOf<ScanLine>() }
        object : PDFTextStripper() {
            override fun writeString(text: String, positions: List<TextPosition>) {
                val letters = positions.filter { it.unicode.isNotBlank() }
                if (letters.isEmpty()) return
                // Die Schriftgröße allein sagt nichts, manche Programme vergrößern stattdessen die Seite.
                val size = letters.maxOf { if (it.yScale > 0) it.yScale else it.heightDir }
                val base = letters.maxOf { it.yDirAdj }
                pages[currentPageNo - 1] += ScanLine(text.trim(), letters.minOf { it.xDirAdj }, base - 0.8f * size, letters.maxOf { it.xDirAdj + it.widthDirAdj }, base + 0.2f * size)
            }
        }.apply { sortByPosition = true }.getText(pdf)
        return pages
    }

    fun write(uri: Uri, bytes: ByteArray) {
        (resolver.openOutputStream(uri, "wt") ?: throw IOException("Datei nicht beschreibbar")).use { it.write(bytes) }
    }

    fun create(tree: Uri, title: String, text: String): Uri = create(tree, title, "md", text.toByteArray())

    fun create(tree: Uri, title: String, extension: String, bytes: ByteArray): Uri {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val uri = DocumentsContract.createDocument(resolver, parent, mime(extension), "${fileName(title)}.$extension") ?: throw IOException("Datei konnte nicht angelegt werden")
        write(uri, bytes)
        return uri
    }

    companion object {
        private const val PDF = "application/pdf"
        private val exports = listOf("wordprocessingml.document", "spreadsheetml.sheet", "presentationml.presentation").map { "application/vnd.openxmlformats-officedocument.$it" } + PDF

        fun fileName(title: String) = title.replace(Regex("""[\\/:*?"<>|\n]"""), " ").replace(Regex(" +"), " ").trim().ifEmpty { "Rezept" }

        fun mime(extension: String) = Sync.docFormats[extension] ?: when (extension) {
            "doc" -> "application/msword"
            "json" -> "application/json"
            else -> "text/html"
        }
    }
}
