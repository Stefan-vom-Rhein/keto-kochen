package de.stretch.einkaufsliste

import android.Manifest
import android.app.Application
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

class FullCalendar : ReadProvider() {
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val cursor = MatrixCursor(columns)
        if ("instances" !in uri.path!!) return cursor.apply { addRow(arrayOf<Any>(7L, "Einkaufsliste", "ich", 1, "LOCAL")) }
        val start = System.currentTimeMillis() + 3_600_000
        repeat(600) { i -> cursor.addRow(arrayOf<Any?>(i.toLong(), start + i * 12_000_000L, 0, "Besprechung Projekt $i", "Raum 5\nTagesordnung folgt\n".repeat(10), null, null)) }
        cursor.addRow(arrayOf<Any?>(900L, start, 0, "Gericht 3", "", null, null))
        return cursor
    }
}

/** Voller Kalender und viele Rezepte dürfen die Oberfläche nicht blockieren. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LoadTest {
    @Test fun vollerKalender() {
        val app: Application = RuntimeEnvironment.getApplication()
        FakeFolder.root = File(app.cacheDir, "viele").apply { mkdirs() }
        repeat(60) { i -> File(FakeFolder.root, "Gericht $i.md").writeText("Zutaten:\n" + "- 200 g Mehl\n".repeat(12) + "\nZubereitung:\n" + "1. Alles 10 Minuten kochen und dann servieren.\n".repeat(12)) }
        Robolectric.setupContentProvider(FullCalendar::class.java, "com.android.calendar")
        Robolectric.setupContentProvider(FakeFolder::class.java, "test.ordner")
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        Store(app).folder = DocumentsContract.buildTreeDocumentUri("test.ordner", "wurzel")
        Store(app).days = 90
        val model = AppModel(app, SavedStateHandle())
        var longest = 0L
        val end = System.currentTimeMillis() + 60_000
        while ((model.busy > 0 || model.meals.isEmpty()) && System.currentTimeMillis() < end) {
            val t = System.nanoTime(); ShadowLooper.idleMainLooper(); longest = maxOf(longest, (System.nanoTime() - t) / 1_000_000); Thread.sleep(5)
        }
        println("LOAD längste Blockade $longest ms, Gerichte ${model.meals.count { it.hasRecipe }}")
        assertEquals(1, model.meals.count { it.hasRecipe })
        assertTrue("Oberfläche $longest ms blockiert", longest < 500)
    }
}
