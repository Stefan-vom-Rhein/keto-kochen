package de.stretch.einkaufsliste

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import de.stretch.einkaufsliste.core.Scan
import de.stretch.einkaufsliste.core.ScanLine
import de.stretch.einkaufsliste.core.TextBox
import de.stretch.einkaufsliste.core.Unreadable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Liest Text aus Bildern, komplett auf dem Gerät: Ein Modell findet die Zeilen, ein zweites liest sie (PP-OCRv6 von PaddleOCR). */
class Ocr(private val context: Context) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        // Ohne diese beiden Zwischenspeicher braucht es etwas länger, aber nur halb so viel Speicher.
        setCPUArenaAllocator(false)
        setMemoryPatternOptimization(false)
        setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors()))
        // Wer gerade nichts zu tun hat, schläft, statt den Akku mit Warteschleifen zu leeren.
        addConfigEntry("session.intra_op.allow_spinning", "0")
    }
    private val finder = session("zeilen.onnx")
    private val reader = session("zeichen.onnx")
    private val letters = asset("zeichen.txt").decodeToString()

    private fun asset(name: String) = context.assets.open("ocr/$name").use { it.readBytes() }
    private fun session(name: String) = environment.createSession(asset(name), options)

    override fun close() {
        finder.close()
        reader.close()
        options.close()
    }

    fun read(uri: Uri): List<ScanLine> = lines(try {
        load(uri)
    } catch (e: FileNotFoundException) {
        throw e
    } catch (e: IOException) {
        throw IOException("Das Bild lässt sich nicht öffnen.", e)
    })

    /** Eingescanntes PDF: Die [pages] werden zu Bildern. [next] erfährt vorher, welche an der Reihe ist, und beendet das Lesen mit false. */
    fun readPdf(file: File, pages: List<Int>, next: (Int) -> Boolean): Map<Int, List<ScanLine>> = try {
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            pages.asSequence().filter { it < pdf.pageCount }.takeWhile(next).associateWith { n ->
                val image = pdf.openPage(n).use { page ->
                    val scale = 2200f / max(page.width, page.height)
                    createBitmap(max(1, (page.width * scale).toInt()), max(1, (page.height * scale).toInt())).also {
                        it.eraseColor(Color.WHITE)
                        page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    }
                }
                lines(image).also { image.recycle() }
            }
        }
    } catch (e: SecurityException) {
        throw Unreadable("mit Passwort geschützt")
    }

    fun lines(image: Bitmap): List<ScanLine> {
        // Durchgescrollte Bildschirmfotos sind viel höher als breit und werden in überlappenden Stücken gelesen.
        if (image.height <= 2.5f * image.width) return upright(image).let { (turned, boxes) -> boxes.mapNotNull { line(turned, it, 0) } }
        val size = (1.5f * image.width).toInt()
        val step = (0.9f * size).toInt()
        val lines = mutableListOf<ScanLine>()
        for (top in 0 until image.height step step) {
            val part = Bitmap.createBitmap(image, 0, top, image.width, min(size, image.height - top))
            for (box in find(part)) {
                val new = line(part, box, top) ?: continue
                // Was am Rand liegt, steht im Nachbarstück vollständig.
                val old = lines.firstOrNull { it.sameRow(new) && min(it.right, new.right) - max(it.left, new.left) > 0.5f * min(it.right - it.left, new.right - new.left) }
                if (old == null) lines += new else if (new.height > 1.1f * old.height || (new.score > old.score && new.height > 0.9f * old.height)) { lines -= old; lines += new }
            }
            if (top + size >= image.height) break
        }
        return lines
    }

    private fun line(image: Bitmap, box: TextBox, top: Int): ScanLine? {
        val (text, score) = text(image, box)
        if (text.isBlank() || score < 0.3f) return null
        return ScanLine(text.trim(), box.x.min(), box.y.min() + top, box.x.max(), box.y.max() + top, score)
    }

    /** Ein Foto kann auf der Seite oder auf dem Kopf stehen: Dann zählt die Lage, in der sich die längsten Zeilen am sichersten lesen lassen. */
    private fun upright(image: Bitmap): Pair<Bitmap, List<TextBox>> {
        val boxes = find(image)
        if (boxes.isEmpty()) return image to boxes
        fun trust(page: Pair<Bitmap, List<TextBox>>) = page.second.sortedByDescending { max(it.width, it.height) }.take(6).map { text(page.first, it).second }.ifEmpty { listOf(0f) }.average()
        val sideways = boxes.count { it.height > 1.5f * it.width } * 2 > boxes.size
        val page = image to boxes
        if (!sideways && trust(page) > 0.75) return page
        val turned = (if (sideways) listOf(90f, 270f) else listOf(180f)).map { angle ->
            Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postRotate(angle) }, true).let { it to find(it) }
        }
        return (turned + if (sideways) emptyList() else listOf(page)).maxBy { trust(it) }
    }

    private fun buffer(size: Int): FloatBuffer = ByteBuffer.allocateDirect(4 * size).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun <T> run(session: OrtSession, input: FloatBuffer, height: Int, width: Int, use: (OnnxTensor) -> T): T =
        OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, height.toLong(), width.toLong())).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { use(it[0] as OnnxTensor) }
        }

    /** Umrahmt die Textzeilen. */
    private fun find(image: Bitmap): List<TextBox> {
        val longest = max(image.width, image.height)
        val scale = min(2f, (if (longest > 2600) 1600f else 1280f) / longest)
        fun side(length: Int) = max(32, (length * scale / 32).roundToInt() * 32)
        val w = side(image.width)
        val h = side(image.height)
        val n = w * h
        val pixels = IntArray(n).also { image.scale(w, h).getPixels(it, 0, w, 0, 0, w, h) }
        val input = buffer(3 * n)
        // Das Modell erwartet die Farben in der Reihenfolge Blau, Grün, Rot.
        for (i in 0 until n) {
            val c = pixels[i]
            input.put(i, ((c and 255) / 255f - 0.485f) / 0.229f)
            input.put(n + i, ((c shr 8 and 255) / 255f - 0.456f) / 0.224f)
            input.put(2 * n + i, ((c shr 16 and 255) / 255f - 0.406f) / 0.225f)
        }
        val map = run(finder, input, h, w) { out -> FloatArray(n).also { out.floatBuffer.get(it) } }
        val fx = image.width.toFloat() / w
        val fy = image.height.toFloat() / h
        return Scan.boxes(map, w, h).map { b -> TextBox(FloatArray(4) { b.x[it] * fx }, FloatArray(4) { b.y[it] * fy }, b.score) }
    }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Liest eine Zeile: Text und wie sicher er ist. */
    private fun text(image: Bitmap, box: TextBox): Pair<String, Float> {
        // Hochkant stehende Zeilen gegen den Uhrzeigersinn aufrichten
        val first = if (box.height >= 1.5f * box.width) 1 else 0
        val (long, short) = if (first == 1) box.height to box.width else box.width to box.height
        val width = ceil(LINE * long / max(1f, short)).toInt().coerceIn(16, 3200)
        val from = FloatArray(8) { i -> (if (i % 2 == 0) box.x else box.y)[(i / 2 + first) % 4] }
        val w = width.toFloat()
        val h = LINE.toFloat()
        val line = createBitmap(width, LINE)
        line.eraseColor(Color.WHITE)
        Canvas(line).drawBitmap(image, Matrix().apply { setPolyToPoly(from, 0, floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, 4) }, paint)
        val pixels = IntArray(width * LINE).also { line.getPixels(it, 0, width, 0, 0, width, LINE) }
        val full = max(320, width)
        val n = full * LINE
        val input = buffer(3 * n)
        for (y in 0 until LINE) for (x in 0 until width) {
            val c = pixels[y * width + x]
            val i = y * full + x
            input.put(i, (c and 255) / 127.5f - 1)
            input.put(n + i, (c shr 8 and 255) / 127.5f - 1)
            input.put(2 * n + i, (c shr 16 and 255) / 127.5f - 1)
        }
        return run(reader, input, LINE, full) { out ->
            val (_, steps, classes) = out.info.shape.map { it.toInt() }
            val scores = FloatArray(steps * classes).also { out.floatBuffer.get(it) }
            val result = StringBuilder()
            var sum = 0f
            var last = 0
            for (t in 0 until steps) {
                var best = 0
                for (c in 1 until classes) if (scores[t * classes + c] > scores[t * classes + best]) best = c
                // Klasse 0 trennt Zeichen; dieselbe Klasse mehrmals hintereinander ist ein Zeichen.
                if (best != 0 && best != last) { result.append(letters[best - 1]); sum += scores[t * classes + best] }
                last = best
            }
            result.toString() to if (result.isEmpty()) 0f else sum / result.length
        }
    }

    /** Lädt ein Bild aufrecht und nicht größer als nötig. */
    private fun load(uri: Uri): Bitmap {
        fun scale(w: Int, h: Int) = min(1f, if (h > 2.5f * w) 1440f / w else 3000f / max(w, h))
        val image = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = scale(info.size.width, info.size.height)
            if (s < 1) decoder.setTargetSize(max(1, (info.size.width * s).toInt()), max(1, (info.size.height * s).toInt()))
        } else {
            fun open() = context.contentResolver.openInputStream(uri) ?: throw IOException("Bild nicht lesbar")
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { o -> open().use { BitmapFactory.decodeStream(it, null, o) } }
            val raw = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = (1 / scale(max(1, size.outWidth), max(1, size.outHeight))).roundToInt() }) }
                ?: throw IOException("Bild nicht lesbar")
            val angle = when (open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (angle == 0f) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(angle) }, true)
        }
        // Durchsichtiges wäre sonst schwarz.
        return if (!image.hasAlpha()) image else createBitmap(image.width, image.height).also { it.eraseColor(Color.WHITE); Canvas(it).drawBitmap(image, 0f, 0f, null) }
    }

    private companion object {
        /** Zeilenhöhe, mit der das Modell trainiert ist */
        const val LINE = 48
    }
}
