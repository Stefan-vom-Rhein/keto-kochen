package de.stretch.einkaufsliste.core

import de.stretch.einkaufsliste.core.TextFile.starts
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Ein Rezept aus der Datei [file] */
class Imported(val recipe: Recipe, val file: String)

/** Warum sich eine Datei nicht lesen lässt, so gesagt, dass der Nutzer etwas damit anfangen kann */
class Unreadable(message: String) : IOException(message)

/**
 * Liest Rezepte aus Dateien jeder Art. Welches Format eine Datei hat, verrät ihr Inhalt, nicht ihre Endung.
 * PDF und Bilder liest die App: [pdf] liefert den Text mit "# " vor großen Zeilen und \u000C zwischen den Seiten, [image] den erkannten Text.
 * [limit]: so viele Bytes darf ein Archiv entpackt höchstens haben. [next] erfährt vor jeder Datei, die wievielte von wie vielen sie ist, und beendet das Lesen mit false.
 */
class Importer(
    private val temp: File, private val pdf: (File) -> String, private val image: (File) -> String, private val limit: Long = 1L shl 30,
    private val next: (Int, Int, String) -> Boolean = { _, _, _ -> true }, private val onError: (String, String) -> Unit,
) {
    private var budget = limit
    private var stopped = false

    /** Einzeln gewählte Dateien oder ein ganzer Ordner: Pfad und Inhalt */
    fun read(files: List<Pair<String, () -> InputStream>>): List<Imported> = each(files, 0)

    fun read(name: String, file: File): List<Imported> = read(listOf(name to { file.inputStream() }))

    private fun each(files: List<Pair<String, () -> InputStream>>, depth: Int): List<Imported> {
        val all = usable(files)
        val result = mutableListOf<Imported>()
        for ((i, f) in all.withIndex()) {
            val (path, open) = f
            val name = Sync.fileName(path.substringAfterLast('/'), folder(path))
            if (depth == 0) budget = limit
            stopped = stopped || !next(i + 1, all.size, name)
            if (stopped) break
            result += attempt(name) { stored(open().buffered()) { read(name, it, depth) } }
            if (depth > 0 && budget < 0) throw Unreadable("Archiv zu groß")
        }
        return result
    }

    private fun attempt(name: String, block: () -> List<Imported>): List<Imported> = try {
        block()
    } catch (e: OutOfMemoryError) {
        failed(name, "zu groß")
    } catch (e: StackOverflowError) {
        failed(name, "beschädigt")
    } catch (e: Exception) {
        // Was in einer kaputten Datei steht, ist unberechenbar; ein Fehler betrifft nur sie.
        failed(name, (e as? Unreadable)?.message ?: "nicht lesbar")
    }

    private fun failed(name: String, reason: String): List<Imported> { onError(name, reason); return emptyList() }

    private fun File.head(size: Int) = inputStream().use { i -> ByteArray(size).let { b -> var n = 0; while (n < size) { val r = i.read(b, n, size - n); if (r < 0) break; n += r }; b.copyOf(n) } }
    private fun File.all() = if (length() > MAX) throw Unreadable("Datei zu groß") else readBytes()
    private fun title(name: String) = name.substringAfterLast('/').replace(rx("""\.(?=\w*\p{L})\w{1,14}$"""), "").replace('_', ' ').trim()
    private fun texts(name: String, text: String) = when {
        text.length > MAX / 8 -> throw Unreadable("Text zu lang")
        // Das Foto eines Gerichts ist noch kein Rezept.
        text.count { it.isLetter() } < 10 -> emptyList()
        else -> Cookbook.recipes(title(name), text).map { Imported(it, name) }
    }

    /** Legt [input] kurz als Datei ab. */
    private fun <T> stored(input: InputStream, block: (File) -> T): T {
        val file = File.createTempFile("import", null, temp)
        try {
            file.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    budget -= n
                    if (budget < 0) throw Unreadable("Archiv zu groß")
                    out.write(buffer, 0, n)
                }
            }
            return block(file)
        } finally {
            file.delete()
        }
    }

    private fun read(name: String, file: File, depth: Int): List<Imported> {
        val head = file.head(1024)
        return when {
            head.isEmpty() -> throw Unreadable("Leere Datei")
            String(head, Charsets.ISO_8859_1).contains("%PDF-") -> texts(name, pdf(file))
            head.starts(0x50, 0x4B, 0x03, 0x04) -> zip(name, file, depth)
            head.starts(0x1F, 0x8B) -> stored(GZIPInputStream(file.inputStream().buffered())) { read(name.removeSuffix(".gz"), it, deeper(depth)) }
            head.starts(0xD0, 0xCF, 0x11, 0xE0) -> old(name, Compound(file.all()))
            isImage(head) -> texts(name, image(file))
            head.starts(0x52, 0x61, 0x72, 0x21) || head.starts(0x37, 0x7A, 0xBC, 0xAF) -> throw Unreadable("RAR und 7z bitte vorher entpacken")
            head.size > 262 && String(head, 257, 5, Charsets.ISO_8859_1) == "ustar" -> tar(file, depth)
            else -> text(name, file.all())
        }
    }

    private fun deeper(depth: Int) = if (depth < 4) depth + 1 else throw Unreadable("Zu tief verschachtelt")

    private fun old(name: String, file: Compound): List<Imported> = when {
        file.has("WordDocument") -> texts(name, Office.old(file))
        file.has("Workbook") || file.has("Book") -> TableRecipes.all(title(name), Sheets.oldExcel(file)).map { Imported(it, name) }
        file.has("PowerPoint Document") -> texts(name, Office.oldSlides(file))
        file.has(MESSAGE) -> texts((if (file.has(SUBJECT)) String(file.stream(SUBJECT), Charsets.UTF_16LE) else title(name)), String(file.stream(MESSAGE), Charsets.UTF_16LE))
        file.has("EncryptedPackage") -> throw Unreadable("mit Passwort geschützt")
        else -> throw Unreadable("Unbekanntes Format")
    }

    private fun open(file: File) = try {
        ZipFile(file).also { z -> z.entries().asSequence().count() }
    } catch (e: Exception) {
        // Ältere Programme schreiben Umlaute in Dateinamen nicht als UTF-8.
        if (e is ZipException || e is IllegalArgumentException) ZipFile(file, runCatching { charset("IBM850") }.getOrDefault(Charsets.ISO_8859_1)) else throw e
    }

    private fun zip(name: String, file: File, depth: Int): List<Imported> = open(file).use { zip ->
        fun bytes(entry: String): ByteArray? = zip.getEntry(entry)?.let { e -> if (e.size > MAX) throw Unreadable("Datei zu groß") else zip.getInputStream(e).use { it.readBytes() } }
        val names = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
        fun preview() = names.firstOrNull { it.equals("QuickLook/Preview.pdf", true) } ?: names.firstOrNull { rx("""(?:^|/)preview\.jpe?g$""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        val kind = if ("mimetype" in names) bytes("mimetype")?.toString(Charsets.US_ASCII)?.trim().orEmpty() else ""
        when {
            "word/document.xml" in names -> texts(name, Office.word(xml(bytes("word/document.xml")!!), true))
            "xl/workbook.xml" in names -> TableRecipes.all(title(name), Sheets.excel(::bytes)).map { Imported(it, name) }
            "ppt/presentation.xml" in names -> texts(name, names.mapNotNull { n -> rx("""^ppt/slides/slide(\d+)\.xml$""").find(n)?.let { it.groupValues[1].toInt() to n } }.sortedBy { it.first }.joinToString("\u000C") { Office.slide(xml(bytes(it.second)!!)) })
            "META-INF/container.xml" in names -> texts(name, book(::bytes))
            "content.xml" in names -> xml(bytes("content.xml")!!).let { root ->
                if ("spreadsheet" in kind) TableRecipes.all(title(name), Sheets.open(root)).map { Imported(it, name) } else texts(name, if ("presentation" in kind) Office.openSlides(root) else Office.open(root))
            }
            // Pages, Numbers und Keynote haben ein eigenes Format, legen aber eine Vorschau bei.
            names.any { it.endsWith(".iwa") || it == "Index.zip" } -> stored(zip.getInputStream(zip.getEntry(preview() ?: throw Unreadable("Bitte als PDF speichern")))) { read(name, it, deeper(depth)) }
            else -> archive(names.map { n -> n to { zip.getInputStream(zip.getEntry(n)) } }, depth)
        }
    }

    private fun folder(path: String) = path.substringBeforeLast('/', "").substringAfterLast('/')

    /** Bilder neben Rezepten sind Fotos des Gerichts; nur ein Ordner aus lauter Bildern enthält abfotografierte Rezepte. */
    private fun usable(files: List<Pair<String, () -> InputStream>>): List<Pair<String, () -> InputStream>> {
        val left = files.filter { (n) -> !n.startsWith("__MACOSX") && !n.substringAfterLast('/').startsWith(".") && n.substringAfterLast('.').lowercase() !in useless }
        fun isPicture(path: String) = path.substringAfterLast('.').lowercase() in pictures
        val mixed = left.filterNot { isPicture(it.first) }.map { it.first.substringBeforeLast('/', "") }.toSet()
        fun hasRecipe(path: String): Boolean = path.substringBeforeLast('/', "").let { it in mixed || (it.isNotEmpty() && hasRecipe(it)) }
        return left.filterNot { isPicture(it.first) && hasRecipe(it.first) }.sortedBy { it.first.lowercase() }
    }

    private fun archive(files: List<Pair<String, () -> InputStream>>, depth: Int): List<Imported> = each(files, deeper(depth))

    private fun tar(file: File, depth: Int): List<Imported> {
        val files = mutableListOf<Pair<String, () -> InputStream>>()
        java.io.RandomAccessFile(file, "r").use { f ->
            val head = ByteArray(512)
            var at = 0L
            while (at + 512 <= f.length()) {
                f.seek(at); f.readFully(head)
                fun field(from: Int, size: Int) = String(head, from, size, Charsets.UTF_8).substringBefore('\u0000').trim()
                val name = field(0, 100).ifEmpty { break }
                val size = field(124, 12).toLongOrNull(8) ?: break
                val from = at + 512
                if (head[156].toInt() == 0 || head[156].toInt() == '0'.code) files += (field(345, 155) + "/" + name).trimStart('/') to { file.inputStream().also { it.skip(from) }.let { i -> limited(i, size) } }
                at = from + (size + 511) / 512 * 512
            }
        }
        return archive(files, depth)
    }

    private fun limited(input: InputStream, size: Long) = object : InputStream() {
        var left = size
        override fun read(): Int = if (left <= 0) -1 else { left--; input.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = if (left <= 0) -1 else input.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        override fun close() = input.close()
    }

    /** EPUB: Kapitel in Lesereihenfolge */
    private fun book(read: (String) -> ByteArray?): String {
        val opf = xml(read("META-INF/container.xml")!!).first("rootfile")?.getAttribute("full-path") ?: throw Unreadable("Beschädigtes Buch")
        val root = xml(read(opf) ?: throw Unreadable("Beschädigtes Buch"))
        val files = root.all("item").associate { it.getAttribute("id") to it.getAttribute("href") }
        val folder = opf.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        return root.all("itemref").mapNotNull { files[it.getAttribute("idref")] }.mapNotNull { href -> read(java.net.URLDecoder.decode((folder + href).replace("+", "%2B"), "UTF-8")) }.joinToString("\u000C") { RecipeParser.htmlToText(TextFile.decode(it), true) }
    }

    private fun text(name: String, bytes: ByteArray): List<Imported> {
        if (bytes.starts(0x7B, 0x5C, 0x72, 0x74)) return texts(name, Rtf.text(String(bytes, Charsets.ISO_8859_1)))
        val text = TextFile.decode(bytes).replace("\r\n", "\n").replace('\r', '\n').replace("\u001A", "")
        if (TextFile.isBinary(text)) return if (bytes.size > MAX / 8) throw Unreadable("Unbekanntes Format") else texts(name, TextFile.strings(bytes)).filter { it.recipe.ingredients.isNotEmpty() }.ifEmpty { throw Unreadable("Unbekanntes Format") }
        val start = text.trimStart()
        fun List<Recipe>.found() = map { Imported(it, name) }
        return when {
            start.startsWith("{") || start.startsWith("[") -> {
                val root = runCatching { JSONTokener(start).nextValue() }.getOrNull()
                JsonRecipes.note(root)?.let { (title, body) -> texts(title.ifEmpty { title(name) }, body) } ?: JsonRecipes.all(title(name), root).found().ifEmpty { texts(name, text) }
            }
            start.startsWith("<") -> markup(name, start, bytes)
            Mail.matches(start) -> Mail.parts(bytes).let { parts ->
                val subject = Mail.subject(bytes)
                // Text und HTML enthalten dasselbe; Anhänge sind eigene Dateien.
                val body = parts.filter { it.name == null && it.type.startsWith("text/") }.let { t -> t.firstOrNull { it.type == "text/html" } ?: t.firstOrNull() }?.let { part ->
                    if (part.type == "text/html") markup(subject ?: name, part.text, part.text.toByteArray()) else texts(subject ?: name, part.text)
                }.orEmpty()
                val files = parts.filter { it.name != null && !it.type.startsWith("image/") }.flatMap { p -> stored(p.bytes.inputStream()) { read(p.name!!, it, 1) } }
                (body + files).let { all -> all.filter { it.recipe.ingredients.isNotEmpty() }.ifEmpty { all.take(1) } }
            }
            MealMaster.matches(text) -> MealMaster.all(text).found()
            Cooklang.matches(text) -> listOf(Cooklang.read(title(name), text)).found()
            name.substringAfterLast('.').lowercase() in setOf("csv", "tsv") -> (Sheets.csv(text)?.let { TableRecipes.all(title(name), listOf(it)) } ?: Cookbook.recipes(title(name), text)).found()
            else -> texts(name, text)
        }
    }

    private fun markup(name: String, text: String, bytes: ByteArray): List<Imported> {
        fun List<Recipe>.found() = map { Imported(it, name) }
        if (!rx("<html|<body|<!doctype html", RegexOption.IGNORE_CASE).containsMatchIn(text.take(3000))) {
            val root = runCatching { xml(bytes) }.getOrNull()
            if (root?.tag == "en-export") return XmlRecipes.notes(root).flatMap { (title, body) -> Cookbook.recipes(title.ifEmpty { title(name) }, body).found() }
            if (root != null) XmlRecipes.all(title(name), root).found().let { if (it.isNotEmpty()) return it }
        }
        return RecipeParser.scripts(text).flatMap { JsonRecipes.all(title(name), it) }.distinctBy { it.title }.found().ifEmpty {
            val title = Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.let { RecipeParser.htmlToText(it) }?.ifBlank { null }
            Cookbook.recipes(title ?: title(name), RecipeParser.htmlToText(text, true)).found()
        }
    }

    companion object {
        private const val MAX = 64L shl 20
        private const val MESSAGE = "__substg1.0_1000001F"
        private const val SUBJECT = "__substg1.0_0037001F"
        private val pictures = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "avif")
        private val useless = setOf("css", "js", "ttf", "otf", "woff", "woff2", "svg", "ico", "db", "ini", "mp4", "mov", "mp3", "exe", "dll", "class", "so", "log", "lock")

        internal fun isImage(head: ByteArray) = head.starts(0xFF, 0xD8, 0xFF) || head.starts(0x89, 0x50, 0x4E, 0x47) || head.starts(0x47, 0x49, 0x46, 0x38) || head.starts(0x42, 0x4D) && head.size > 14 && head.int(6) == 0 ||
            head.starts(0x52, 0x49, 0x46, 0x46) && head.size > 12 && String(head, 8, 4, Charsets.ISO_8859_1) == "WEBP" || head.size > 12 && String(head, 4, 8, Charsets.ISO_8859_1).let { it.startsWith("ftyp") && it.substring(4) in setOf("heic", "heix", "heif", "mif1", "msf1", "avif") }
    }
}

/** E-Mails und als eine Datei gespeicherte Internetseiten */
internal object Mail {
    class Part(val type: String, val name: String?, val bytes: ByteArray, private val charset: String?) {
        val text: String get() = charset?.let { c -> runCatching { String(bytes, charset(c)) }.getOrNull() } ?: TextFile.decode(bytes)
    }

    private val head = Regex("""^(?:from|to|subject|date|received|return-path|mime-version|message-id|content-type|delivered-to|x-[\w-]+)\s*:""", RegexOption.IGNORE_CASE)

    fun matches(text: String) = text.lineSequence().take(30).takeWhile { it.isNotBlank() }.count { head.containsMatchIn(it) } >= 2

    private fun headers(text: String) = text.replace(rx("""\r?\n[ \t]+"""), " ").lines().filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
    private fun split(raw: String): Pair<Map<String, String>, String> = rx("""\r?\n\r?\n""").find(raw)?.let { headers(raw.substring(0, it.range.first)) to raw.substring(it.range.last + 1) } ?: (headers(raw) to "")
    private fun value(header: String?, name: String) = header?.let { rx("""(?:^|;)\s*$name\*?\s*=\s*(?:"([^"]*)"|([^;\s]+))""", RegexOption.IGNORE_CASE).find(it) }?.let { m -> (m.groupValues[1] + m.groupValues[2]).ifEmpty { null } }

    /** "=?UTF-8?Q?K=C3=A4sekuchen?=" */
    private fun word(text: String) = text.replace(rx("""\?=\s+=\?"""), "?==?").replace(rx("""=\?([^?]+)\?([bq])\?([^?]*)\?=""", RegexOption.IGNORE_CASE)) { m ->
        val bytes = if (m.groupValues[2].equals("b", true)) base64(m.groupValues[3]) else quoted(m.groupValues[3].replace('_', ' '))
        runCatching { String(bytes, charset(m.groupValues[1])) }.getOrDefault(TextFile.decode(bytes))
    }

    fun subject(bytes: ByteArray): String? = split(String(bytes, Charsets.ISO_8859_1)).first["subject"]?.let { word(it) }?.replace(rx("""^(?:(?:re|aw|fwd?|wg)\s*:\s*)+""", RegexOption.IGNORE_CASE), "")?.trim()?.ifEmpty { null }

    fun parts(bytes: ByteArray): List<Part> = parts(String(bytes, Charsets.ISO_8859_1), 0)

    private fun parts(raw: String, depth: Int): List<Part> {
        val (heads, body) = split(raw)
        val type = heads["content-type"]
        val boundary = value(type, "boundary")
        if (boundary != null && depth < 8) return body.split("--$boundary").drop(1).takeWhile { !it.startsWith("--") }.flatMap { parts(it.trimStart('\r', '\n').let { p -> if (rx("""^[\w-]+\s*:""").containsMatchIn(p)) p else "\n\n$p" }, depth + 1) }
        val data = when (heads["content-transfer-encoding"]?.lowercase()) { "base64" -> base64(body); "quoted-printable" -> quoted(body); else -> body.toByteArray(Charsets.ISO_8859_1) }
        val file = (value(heads["content-disposition"], "filename") ?: value(type, "name"))?.let { word(it) }
        return listOf(Part(type?.substringBefore(';')?.trim()?.lowercase() ?: "text/plain", file, data, value(type, "charset")))
    }

    private fun quoted(text: String): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        val t = text.replace(rx("""=[ \t]*\r?\n"""), "")
        var i = 0
        while (i < t.length) {
            val code = if (t[i] == '=' && i + 2 < t.length) t.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) { out.write(code); i += 3 } else out.write(t[i++].code)
        }
    }.toByteArray()

    /** java.util.Base64 gibt es ab Android 8. */
    private fun base64(text: String): ByteArray = java.util.Base64.getMimeDecoder().decode(text.trim())
}
