package de.stretch.einkaufsliste

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertTrue
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.util.TimeZone
import kotlin.math.abs

abstract class ReadProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

class FakeCalendar : ReadProvider() {
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val cursor = MatrixCursor(columns)
        if ("instances" in uri.path!!) {
            // Morgen um zwölf nach der Uhr des Handys, nicht nach UTC
            val noon = today(1) + 43_200_000
            val wanted = s!!.substringAfterLast(" ").toLong()
            fun row(id: Long, begin: Long, title: String, text: String, calendar: Long = 7) = if (calendar != wanted) Unit else cursor.addRow(arrayOf<Any?>(id, moved[id] ?: begin, 0, title, text, if (id in series) "FREQ=WEEKLY" else null, null))
            if (preparation) row(11L, noon + 5, "Grill-Salate vorbereiten: Tofu auftauen, einkaufen", "Zutaten:\n- 400 g Tofu\n- 2 Gurken\n\nRezept: Curry")
            if (overdue) row(10L, noon - 2 * 86_400_000L, "Kürbissuppe", "Zutaten:\n- 1 Hokkaido\n- 200 ml Kokosmilch")
            row(1L, noon, "Abendessen: Lasagne für 2 Personen", "")
            row(2L, noon + 1, "Curry", "Zutaten:\n- 1 Zwiebel\n- 400 ml Kokosmilch")
            row(3L, noon + 2, "Zahnarzt", "")
            row(4L, noon + 3, "Gulasch", "")
            row(6L, noon + 40 * 86_400_000L, "Spätzle Spinat", "500 g Spätzle\n200 g Spinat")
            row(8L, noon, "Chili", "1 Dose Mais\n400 g Hackfleisch", 9)
            row(5L, noon + 4, "Curry mit Freunden", "Reis kochen!\n\nZutaten:\n- 1 Zwiebel\n- 400 ml Kokosmilch")
        } else { cursor.addRow(arrayOf<Any>(7L, "Essen", "ich", 1, "com.google")); cursor.addRow(arrayOf<Any>(9L, "einkaufsliste", "ich", 0, "com.google")) }
        return cursor
    }

    companion object {
        /** Termin → neue Zeit, als hätte ihn jemand verschoben */
        var moved = emptyMap<Long, Long>()
        /** Termine, die sich wiederholen */
        var series = emptySet<Long>()
        /** Dazu eine Suppe von gestern */
        var overdue = false
        /** Dazu eine Aufgabe, deren Beschreibung wie ein Rezept aussieht */
        var preparation = false
        fun reset() { moved = emptyMap(); series = emptySet(); overdue = false; preparation = false }
    }
}

/** Kalender „Einkaufsliste“, in den die App schreiben darf. Merkt sich, was wirklich ankommt. */
class WritableCalendar : ReadProvider() {
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor = MatrixCursor(columns).apply {
        if ("instances" in uri.path!!) {
            val (from, to) = uri.pathSegments.takeLast(2).map { it.toLong() }
            // Ein Termin mit Regel wiederholt sich jede Woche.
            rows.flatMap { (id, v) -> v.getAsLong("dtstart").let { first -> if (v.getAsString("rrule") == null) listOf(first) else List(20) { first + it * 7 * 86_400_000L } }.map { Triple(id, it, v) } }
                .filter { it.second in from..to }.sortedBy { it.second }.forEach { (id, begin, v) ->
                    addRow(columns!!.map { when (it) { "event_id" -> id; "begin" -> begin; "allDay" -> v.getAsInteger("allDay"); else -> v.getAsString(it) } })
                }
        } else addRow(columns!!.map { when (it) { "_id" -> 3L; "calendar_displayName" -> "Einkaufsliste"; "account_name" -> "ich"; "sync_events" -> 1; "calendar_access_level" -> access; else -> "com.google" } })
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = if (left-- <= 0) null else (nextId++).let { rows[it] = values!!; ContentUris.withAppendedId(uri, it) }
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = rows[ContentUris.parseId(uri)]?.let { it.putAll(v); 1 } ?: 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = if (rows.remove(ContentUris.parseId(uri)) != null) 1 else 0

    companion object {
        val rows = LinkedHashMap<Long, ContentValues>()
        var nextId = 100L
        var access = 700
        /** So viele Termine nimmt der Kalender noch an. */
        var left = Int.MAX_VALUE
        fun put(id: Long, date: LocalDate, title: String, text: String = "") { rows[id] = ContentValues().apply { put("dtstart", date.toEpochDay() * 86_400_000); put("allDay", 1); put("title", title); put("description", text) } }
        fun titles() = rows.values.associate { LocalDate.ofEpochDay(it.getAsLong("dtstart") / 86_400_000) to it.getAsString("title") }
    }
}

class FakeFolder : ReadProvider() {
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor = (columns ?: arrayOf("document_id", "_display_name", "last_modified", "_size")).let { all -> MatrixCursor(all).apply {
        val file = DocumentsContract.getDocumentId(uri).let { if (it == "wurzel") root else File(root, it) }
        (if (uri.lastPathSegment == "children") file.listFiles()!!.toList() else listOf(file)).forEach { f -> addRow(all.map { when (it) { "_size" -> f.length(); "document_id" -> f.relativeTo(root).path; "_display_name" -> f.name; "mime_type" -> if (f.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "x/y"; else -> f.lastModified() } }) }
    } }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(root, DocumentsContract.getDocumentId(uri)), ParcelFileDescriptor.parseMode(mode))

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        fun file(key: String) = DocumentsContract.getDocumentId(extras!!.getParcelable(key, Uri::class.java)!!).let { if (it == "wurzel") root else File(root, it) }
        val name = extras!!.getString("_display_name")
        // Wie Android: Verschieben und Umbenennen ersetzen nie eine vorhandene Datei.
        fun File.to(target: File) { check(!target.exists()); check(renameTo(target)) }
        val new = when (method) {
            "android:createDocument" -> File(file("uri"), name!!).also { if (extras.getString("mime_type") == DocumentsContract.Document.MIME_TYPE_DIR) it.mkdir() else it.createNewFile() }
            "android:renameDocument" -> file("uri").let { old -> File(old.parentFile!!, name!!).also { old.to(it) } }
            "android:moveDocument" -> { if (!canMove) throw UnsupportedOperationException(); file("uri").let { old -> File(file("android.content.extra.TARGET_URI"), old.name).also { old.to(it) } } }
            "android:deleteDocument" -> { check(file("uri").deleteRecursively()); return Bundle() }
            else -> return null
        }
        return Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(DocumentsContract.buildTreeDocumentUri("test.ordner", "wurzel"), new.relativeTo(root).path)) }
    }

    companion object {
        lateinit var root: File
        /** Nicht jeder Speicher kann verschieben. */
        var canMove = true
    }
}

/** Wie Drive: eine normale Datei und ein Google-Dokument, das es nur als PDF-Ausgabe gibt. */
class FakeDrive : ReadProvider() {
    private fun isDoc(uri: Uri) = uri.lastPathSegment == "doc"
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = (columns ?: arrayOf("_display_name", "last_modified")).let { c ->
        MatrixCursor(c).apply { addRow(c.map { when (it) { "_display_name" -> if (isDoc(uri)) "Schinkenbrot" else "Curry.md"; "last_modified" -> 1L; else -> getType(uri) } }) }
    }
    override fun getType(uri: Uri) = if (isDoc(uri)) "application/vnd.google-apps.document" else "text/markdown"
    override fun getStreamTypes(uri: Uri, filter: String) = if (isDoc(uri)) arrayOf("application/pdf") else null
    override fun openTypedAssetFile(uri: Uri, type: String, opts: Bundle?) =
        AssetFileDescriptor(if (isDoc(uri) && type == "application/pdf") open("doc.pdf") else openFile(uri, "r"), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        if (isDoc(uri)) throw FileNotFoundException("virtuell") else ParcelFileDescriptor.open(File(root, "Curry.md"), ParcelFileDescriptor.parseMode(mode))
    private fun open(name: String) = ParcelFileDescriptor.open(File(root, name), ParcelFileDescriptor.MODE_READ_ONLY)

    companion object { lateinit var root: File }
}

/** Für Tests, deren Name auf „NachMitternacht“ endet, ist es auf dem Handy kurz nach 0 Uhr und nach UTC noch der Tag davor, egal wann sie laufen. */
class Clock : TestWatcher() {
    private val zone = TimeZone.getDefault()
    override fun starting(test: Description) {
        if (!test.methodName.endsWith("NachMitternacht")) return
        val minutes = (System.currentTimeMillis() / 60_000 % 1440).toInt()
        // Weiter als 18 Stunden geht keine Zeitzone; dann liegt der Tag nach UTC eben gleich.
        val offset = (1470 - minutes).let { if (it > 1080) it - 1440 else it }
        TimeZone.setDefault(TimeZone.getTimeZone("GMT%s%02d:%02d".format(if (offset < 0) "-" else "+", abs(offset) / 60, abs(offset) % 60)))
    }
    override fun finished(test: Description) = TimeZone.setDefault(zone)
}

fun waitUntil(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 15_000
    while (!condition() && System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
    assertTrue("Zeitüberschreitung", condition())
}

fun writePdf(file: File, vararg lines: String) = PDDocument().use { pdf ->
    val page = PDPage().also { pdf.addPage(it) }
    PDPageContentStream(pdf, page).use {
        it.beginText(); it.setFont(PDType1Font.HELVETICA, 12f); it.newLineAtOffset(50f, 700f); it.setLeading(16f)
        for (line in lines) { it.showText(line); it.newLine() }
        it.endText()
    }
    pdf.save(file)
}

/** Ersatz für die Ordnerauswahl; [files] liegen schon darin. */
fun fakeFolder(dir: File, vararg files: Pair<String, String>): Uri {
    FakeFolder.root = dir.apply { deleteRecursively(); mkdirs() }
    files.forEach { (name, text) -> File(dir, name).writeText(text) }
    Robolectric.setupContentProvider(FakeFolder::class.java, "test.ordner")
    return DocumentsContract.buildTreeDocumentUri("test.ordner", "wurzel")
}

/** Bild der Oberfläche unter build/screenshots, zum Ansehen. Von einem offenen Fenster ist nur dieses drauf. */
fun AndroidComposeTestRule<*, MainActivity>.shot(name: String) {
    val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
    waitForIdle()
    runOnUiThread {
        val view = (ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window ?: activity.window).decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
