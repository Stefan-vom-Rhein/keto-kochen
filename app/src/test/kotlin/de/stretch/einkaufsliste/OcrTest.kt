package de.stretch.einkaufsliste

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import androidx.lifecycle.SavedStateHandle
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.RecipeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

class FakeImages : ReadProvider() {
    override fun getType(uri: Uri) = "image/png"
    override fun query(uri: Uri, columns: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(File(root, uri.lastPathSegment!!), ParcelFileDescriptor.MODE_READ_ONLY)

    companion object { lateinit var root: File }
}

/** Liest gemalte Rezepte mit denselben Modellen wie die App, nur rechnet hier die PC-Fassung der Bibliothek. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OcrTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun page(vararg lines: String, size: Float = 40f): Bitmap = createBitmap(1080, ((lines.size + 2) * size * 2).toInt()).also { image ->
        image.eraseColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size }
        lines.forEachIndexed { i, line -> Canvas(image).drawText(line, 60f, (i + 1.5f) * size * 2, paint) }
    }

    private val curry = arrayOf("Grünes Gemüsecurry", "Für 4 Portionen", "Zutaten", "400 ml Kokosmilch", "2 große Möhren", "½ TL Kümmel", "Salz",
        "Zubereitung", "1. Möhren schälen und in Stücke schneiden.", "2. Mit Kokosmilch 20 Minuten kochen.")

    private fun check(text: String) = RecipeParser.parse("", text).run {
        assertEquals(text, "Grünes Gemüsecurry", title)
        assertEquals(4, servings)
        assertEquals(listOf("400 ml Kokosmilch", "2 große Möhren", "0,5 TL Kümmel", "Salz"), ingredients.map { it.toString() })
        assertEquals(listOf("Möhren schälen und in Stücke schneiden.", "Mit Kokosmilch 20 Minuten kochen."), steps)
    }

    /** Mit Android 8.1, weil Robolectric Bilder nur auf dem alten Weg öffnen kann. */
    @Config(sdk = [27])
    @Test fun bildWirdRezept() {
        FakeImages.root = File(app.cacheDir, "bilder").apply { mkdirs() }
        fun save(name: String, image: Bitmap) = File(FakeImages.root, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        save("1.png", page(*curry))
        save("2.png", page("3. Vegan servieren.", "Tipp: Dazu passt Reis."))
        save("leer.png", page())
        Robolectric.setupContentProvider(FakeImages::class.java, "test.bilder")
        val model = AppModel(app, SavedStateHandle())
        model.read(listOf(Uri.parse("content://test.bilder/1.png")))
        waitUntil { model.busy == 0 }
        assertEquals(emptyList<String>(), model.messages.toList())
        val first = model.reviews.single()
        check(first.draft.markdown)
        assertEquals(emptyList<String>(), first.unsure)

        // Die nächste Seite kommt dazu, die Schritte laufen weiter.
        model.readMore(first, first.draft, listOf(Uri.parse("content://test.bilder/2.png")))
        waitUntil { model.busy == 0 }
        val both = model.reviews.single().draft
        assertTrue(both.markdown, both.markdown.endsWith("3. Vegan servieren.\n\n## Tipps\n\n- Dazu passt Reis.\n"))
        // Schon Berichtigtes bleibt stehen.
        val edited = first.draft.copy(title = "Mein Curry", diet = Diet.VEGAN)
        model.readMore(model.reviews.single(), edited, listOf(Uri.parse("content://test.bilder/2.png")))
        waitUntil { model.busy == 0 }
        assertEquals("Mein Curry" to Diet.VEGAN, model.reviews.single().draft.run { title to diet })
        assertEquals(1, Regex("Kokosmilch 20").findAll(model.reviews.single().draft.body).count())

        model.dropReview()
        model.read(listOf(Uri.parse("content://test.bilder/leer.png")))
        waitUntil { model.busy == 0 }
        assertEquals(listOf("Auf dem Bild ist kein Text zu erkennen."), model.messages.toList())
        assertEquals(emptyList<Review>(), model.reviews)
    }

    @Test fun gedrehtUndDurchgescrollt() = Ocr(app).use { ocr ->
        val reader = RecipeReader(app, LocalRecipes(app))
        for (angle in listOf(90f, 180f, 270f)) {
            val image = page(*curry)
            val turned = Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postRotate(angle) }, true)
            check(reader.review(listOf(ocr.lines(turned))).draft.markdown)
        }
        // Ein sehr langes Bildschirmfoto wird in Stücken gelesen, ohne Zeilen zu verdoppeln oder zu verlieren.
        val many = listOf("Eintopf", "Zutaten") + listOf("Möhren", "Lauch", "Sellerie", "Kartoffeln", "Bohnen", "Erbsen", "Zwiebeln", "Tomaten", "Paprika", "Zucchini", "Kohlrabi", "Brokkoli",
            "Spinat", "Mangold", "Fenchel", "Kürbis", "Pilze", "Linsen", "Nudeln", "Reis", "Speck", "Würstchen", "Petersilie", "Schnittlauch", "Majoran", "Liebstöckel", "Knoblauch", "Ingwer",
            "Sahne", "Parmesan", "Butter", "Mehl", "Eier", "Milch", "Quark", "Gouda", "Feta").mapIndexed { i, name -> "${(i + 1) * 10} g $name" }
        val long = page(*many.toTypedArray())
        assertTrue(long.height > 2.5f * long.width)
        assertEquals(many, ocr.lines(long).sortedBy { it.top }.map { it.text })
    }
}
