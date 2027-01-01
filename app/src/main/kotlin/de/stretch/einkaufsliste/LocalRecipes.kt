package de.stretch.einkaufsliste

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import androidx.core.net.toFile
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.Master
import de.stretch.einkaufsliste.core.Mirror
import de.stretch.einkaufsliste.core.Office
import de.stretch.einkaufsliste.core.Picture
import de.stretch.einkaufsliste.core.Pictures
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

class LocalRecipe(val uri: Uri, fileName: String, modified: Long, recipe: Recipe) : RecipeFile(fileName, modified, recipe) {
    val editable get() = fileName.substringAfterLast('.').lowercase() in setOf("md", "txt")
}

/** Rezepte aus einem Ordner auf dem Gerät, den der Nutzer über die Systemauswahl freigibt. */
class LocalRecipes(private val context: Context) {
    private val resolver get() = context.contentResolver

    /** Eine Datei im Rezeptordner; [path] ab diesem Ordner, [parent] ist der Ordner, in dem sie liegt */
    class Entry(val uri: Uri, val path: String, val modified: Long, val parent: Uri, val size: Long = 0) {
        val name get() = path.substringAfterLast('/')
        val folder get() = path.substringBeforeLast('/', "").substringAfterLast('/')
        val dir get() = path.substringBeforeLast('/', "")
    }

    private fun isOwn(tree: Uri) = tree.scheme == ContentResolver.SCHEME_FILE

    /** Alle Dateien samt Unterordnern, außer denen, die [skip] auslässt. Lässt sich ein Ordner nicht lesen, endet es mit einem Fehler: Sonst sähe es aus, als wären seine Dateien gelöscht. */
    fun files(tree: Uri, skip: (String) -> Boolean = { false }): List<Entry> {
        if (isOwn(tree)) return tree.toFile().let { root ->
            root.walk().onEnter { it == root || !skip(it.name) }.filter { it.isFile && it.extension != PART }
                .map { Entry(Uri.fromFile(it), it.relativeTo(root).invariantSeparatorsPath, it.lastModified(), Uri.fromFile(it.parentFile), it.length()) }.toList()
        }
        val result = mutableListOf<Entry>()
        // Kennung und Pfad
        val folders = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
        while (folders.isNotEmpty()) {
            val (folder, path) = folders.removeFirst()
            resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null).let { it ?: throw IOException("Der Rezeptordner lässt sich gerade nicht lesen.") }.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    if (c.getString(2) == Document.MIME_TYPE_DIR) { if (!skip(name)) folders += id to "$path$name/" } else result += Entry(DocumentsContract.buildDocumentUriUsingTree(tree, id), path + name, c.getLong(3), DocumentsContract.buildDocumentUriUsingTree(tree, folder), c.getLong(4))
                }
            }
        }
        return result
    }

    /** Die Fotos im Unterordner „Bilder“, nach dem Ordner ihres Rezepts. Gelesen wird ein Foto erst, wenn es zu sehen ist. */
    fun pictures(files: List<Entry>): Map<String, List<Picture>> = files.filter { f ->
        f.path.count { it == '/' } == 2 && f.path.substringBefore('/').equals(Pictures.FOLDER, true) && !f.name.startsWith(".") && f.name.substringAfterLast('.', "").lowercase() in Pictures.types
    }.groupBy({ it.folder }, { Picture(it.uri.toString(), it.name, it.modified) })

    /** Liest alle Rezepte aus [files]; unveränderte Dateien kommen aus [known]. */
    fun load(files: List<Entry>, known: List<LocalRecipe>, onError: (String) -> Unit): List<LocalRecipe> {
        val cache = known.associateBy { it.uri }
        return files.mapNotNull { f ->
            // Rezepte, die in einem eigenen Ordner alle gleich heißen, tragen dessen Namen.
            val name = Sync.fileName(f.name, f.folder)
            if (name.startsWith(".") || name.substringAfterLast('.', "").lowercase() !in Sync.types) return@mapNotNull null
            val cached = cache[f.uri]?.takeIf { it.modified == f.modified && f.modified > 0 }
            try {
                cached ?: LocalRecipe(f.uri, name, f.modified, parse(name, bytes(f.uri)))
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
        if (isOwn(uri)) return uri.toFile().let { it.name to it.lastModified() }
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

    /** Im Speicher der App erst daneben schreiben: Bricht es ab, bleibt die alte Fassung ganz. */
    fun write(uri: Uri, bytes: ByteArray) {
        if (isOwn(uri)) {
            val file = uri.toFile()
            val part = File(file.parentFile, "${file.name}.$PART")
            part.writeBytes(bytes)
            if (!part.renameTo(file)) throw IOException("Datei nicht beschreibbar")
        } else (resolver.openOutputStream(uri, "wt") ?: throw IOException("Datei nicht beschreibbar")).use { it.write(bytes) }
    }

    fun create(tree: Uri, title: String, text: String): Uri = create(tree, title, "md", text.toByteArray())

    fun create(tree: Uri, title: String, extension: String, bytes: ByteArray): Uri = createIn(tree, "", "${fileName(title)}.$extension", bytes)

    /** Legt eine Datei im Unterordner [path] an. Namen aus einer Cloud dürfen nirgendwo anders hinführen. */
    fun createIn(tree: Uri, path: String, name: String, bytes: ByteArray): Uri {
        val parts = path.split('/').filter { it.isNotEmpty() }
        val safe = "${fileName(name.substringBeforeLast('.'))}.${name.substringAfterLast('.')}"
        if ((parts + name).any { it.startsWith(".") } || parts.any { it != fileName(it) } || '/' in safe) throw IOException("Name nicht möglich")
        if (isOwn(tree)) {
            val folder = parts.fold(tree.toFile()) { dir, part -> dir.listFiles()?.firstOrNull { it.isDirectory && Sync.isSameName(it.name, part) } ?: File(dir, part) }
            val file = File(folder, safe)
            if (file.exists() || !folder.isDirectory && !folder.mkdirs()) throw IOException("Datei konnte nicht angelegt werden")
            return Uri.fromFile(file).also { write(it, bytes) }
        }
        val parent = parts.fold(root(tree)) { dir, part -> folder(tree, dir, part) ?: DocumentsContract.createDocument(resolver, dir, Document.MIME_TYPE_DIR, part) ?: throw IOException("Ordner konnte nicht angelegt werden") }
        val uri = DocumentsContract.createDocument(resolver, parent, mime(safe.substringAfterLast('.').lowercase()), safe) ?: throw IOException("Datei konnte nicht angelegt werden")
        write(uri, bytes)
        return uri
    }

    private fun root(tree: Uri) = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    private fun folder(tree: Uri, parent: Uri, name: String): Uri? = children(tree, parent).firstOrNull { (_, n, isFolder) -> isFolder && Sync.isSameName(n, name) }?.first

    /** Ersetzt nie eine vorhandene Datei. */
    fun rename(uri: Uri, name: String): Uri {
        if (!isOwn(uri)) return DocumentsContract.renameDocument(resolver, uri, name) ?: uri
        val old = uri.toFile()
        val new = File(old.parentFile, name)
        // Nur Groß- und Kleinschreibung: Manche Dateisysteme halten beide für dieselbe Datei.
        if (new.exists() && !new.name.equals(old.name, true) || !old.renameTo(new)) throw IOException("Umbenennen nicht möglich")
        return Uri.fromFile(new)
    }

    /** Der Ordner mit den Fotos eines Rezepts */
    private fun photos(tree: Uri, recipe: String): Uri? =
        if (isOwn(tree)) tree.toFile().listFiles()?.firstOrNull { it.isDirectory && it.name.equals(Pictures.FOLDER, true) }?.listFiles()?.firstOrNull { it.isDirectory && Sync.isSameName(it.name, recipe) }?.let(Uri::fromFile)
        else folder(tree, root(tree), Pictures.FOLDER)?.let { folder(tree, it, recipe) }

    /** False, wenn es keine Fotos gibt oder der neue Name schon vergeben ist */
    fun renamePictures(tree: Uri, recipe: String, name: String): Boolean {
        val old = photos(tree, recipe) ?: return false
        if (!Sync.isSameName(recipe, name) && photos(tree, name) != null) return false
        rename(old, name)
        return true
    }

    fun delete(uri: Uri) {
        if (if (isOwn(uri)) !uri.toFile().deleteRecursively() else !DocumentsContract.deleteDocument(resolver, uri)) throw IOException("Löschen nicht möglich")
    }

    fun deletePictures(tree: Uri, recipe: String) { photos(tree, recipe)?.let(::delete) }

    /** Kennungen und Namen direkt im Ordner [parent] */
    private fun children(tree: Uri, parent: Uri): List<Triple<Uri, String, Boolean>> = buildList {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent)), columns, null, null, null)?.use { c ->
            while (c.moveToNext()) add(Triple(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), c.getString(1).orEmpty(), c.getString(2) == Document.MIME_TYPE_DIR))
        }
    }

    /**
     * Verschiebt Dateien nach [ARCHIVE], ohne dort etwas zu ersetzen: Gibt es den Namen schon, bekommt die neue eine Nummer. Liefert, was nicht ging.
     * Kann ein Ordner nicht verschieben, bleibt die Datei liegen. Kopieren und löschen kommt nicht infrage.
     */
    fun archive(tree: Uri, files: List<Entry>): List<Entry> {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val target = children(tree, root).firstOrNull { (_, name, isFolder) -> isFolder && name.equals(ARCHIVE, true) }?.first
            ?: DocumentsContract.createDocument(resolver, root, Document.MIME_TYPE_DIR, ARCHIVE) ?: throw IOException("Der Ordner „$ARCHIVE“ ließ sich nicht anlegen.")
        val taken = children(tree, target).map { it.second.lowercase() }.toMutableSet()
        return files.filterNot { f ->
            val (base, extension) = f.name.substringBeforeLast('.') to f.name.substringAfterLast('.')
            val siblings by lazy { children(tree, f.parent).map { it.second.lowercase() } }
            val name = if (f.name.lowercase() !in taken) f.name else (2..999).map { "$base ($it).$extension" }.first { it.lowercase() !in taken && it.lowercase() !in siblings }
            var uri = f.uri
            try {
                if (name != f.name) uri = DocumentsContract.renameDocument(resolver, uri, name) ?: uri
                DocumentsContract.moveDocument(resolver, uri, f.parent, target) ?: throw IOException("Verschieben nicht möglich")
                taken += name.lowercase()
                true
            } catch (e: Exception) {
                if (uri != f.uri) runCatching { DocumentsContract.renameDocument(resolver, uri, f.name) }
                false
            }
        }
    }

    companion object {
        const val ARCHIVE = "Alte Versionen"
        private const val PART = "teil"
        private const val PDF = "application/pdf"
        private val exports = listOf("wordprocessingml.document", "spreadsheetml.sheet", "presentationml.presentation").map { "application/vnd.openxmlformats-officedocument.$it" } + PDF

        fun fileName(title: String) = title.replace(Regex("""[\\/:*?"<>|\n]"""), " ").replace(Regex(" +"), " ").trim().ifEmpty { "Rezept" }

        fun mime(extension: String) = Mirror.mime(extension)
    }
}

/** Der Hauptstand für den Abgleich: [tree] ist der Rezeptordner oder der Speicher der App. */
class LocalMaster(private val local: LocalRecipes, private val tree: Uri) : Master {
    private fun entry(f: LocalRecipes.Entry) = Sync.Entry(f.uri.toString(), Sync.fileName(f.name, f.folder), f.modified, path = f.dir, size = f.size)
    /** So, wie die Datei jetzt daliegt; manche Speicher ändern den Namen beim Anlegen. */
    private fun now(uri: Uri, path: String, size: Int) = local.info(uri).let { (name, modified) -> Sync.Entry(uri.toString(), name, modified, path = path, size = size.toLong()) }

    override fun read(file: Sync.Entry) = local.bytes(Uri.parse(file.id))
    override fun create(path: String, name: String, bytes: ByteArray) = now(local.createIn(tree, path, name, bytes), path, bytes.size)
    override fun write(file: Sync.Entry, bytes: ByteArray): Sync.Entry = Uri.parse(file.id).let { local.write(it, bytes); file.copy(modified = local.info(it).second, size = bytes.size.toLong()) }
    override fun rename(file: Sync.Entry, name: String): Sync.Entry = local.rename(Uri.parse(file.id), name).let { file.copy(id = it.toString(), name = name, modified = local.info(it).second) }
    override fun renamePictures(folder: String, name: String) { if (!local.renamePictures(tree, folder, name)) throw IOException("Umbenennen nicht möglich") }
    override fun pictures() = local.files(tree, Sync::isArchive).map(::entry).filter { it.isPicture }
}
