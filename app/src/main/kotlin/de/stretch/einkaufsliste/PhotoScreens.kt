package de.stretch.einkaufsliste

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import de.stretch.einkaufsliste.core.Gallery
import de.stretch.einkaufsliste.core.Mirror
import de.stretch.einkaufsliste.core.Picture
import de.stretch.einkaufsliste.core.Pictures
import de.stretch.einkaufsliste.core.Recipe
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Liest Rezeptfotos aus der App oder aus dem Rezeptordner. Kopiert und gelöscht werden sie nur beim Abgleich und mit ihrem Rezept. In keinem Protokoll stehen sie. */
object Photos {
    /** Davor steht der Ordner eines Rezepts unter assets/bilder. */
    const val ASSET = "asset:bilder/"
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    private fun key(picture: Picture, size: Int) = "${picture.uri}|${picture.modified}|$size"
    fun cached(picture: Picture, size: Int): Bitmap? = cache.get(key(picture, size))

    /** Das Foto mit einer kürzeren Seite von mindestens [size] Pixeln, falls es so groß ist; null, wenn es sich nicht lesen lässt. */
    fun load(context: Context, picture: Picture, size: Int): Bitmap? = cached(picture, size) ?: try {
        val small = if (size == SMALL && !picture.uri.startsWith("asset:") && picture.modified > 0) File(folder(context), Mirror.hash(key(picture, size).toByteArray()) + ".jpg") else null
        if (small?.exists() == true) BitmapFactory.decodeFile(small.path)?.also { cache.put(key(picture, size), it) } ?: read(context, picture, size)
        else read(context, picture, size)?.also { b -> if (small != null) runCatching { small.parentFile!!.mkdirs(); small.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) } }.onFailure { small.delete() } }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /** Kleine Bilder für die Übersicht, damit die App dafür nicht jedes Mal große Fotos öffnet. Android räumt sie bei Platzmangel weg, sie entstehen dann neu. */
    fun folder(context: Context) = File(context.cacheDir, "vorschau")
    const val SMALL = 200

    private fun read(context: Context, picture: Picture, size: Int): Bitmap? {
        fun open(): InputStream? = if (picture.uri.startsWith("asset:")) context.assets.open(picture.uri.removePrefix("asset:")) else context.contentResolver.openInputStream(Uri.parse(picture.uri))
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, options) }
        var sample = 1
        while (minOf(options.outWidth, options.outHeight) / (sample * 2) >= size || maxOf(options.outWidth, options.outHeight) / sample > 4096) sample *= 2
        return open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?.let { upright(it, if (picture.uri.startsWith("asset:")) null else open()?.use { s -> ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }) }
            ?.also { cache.put(key(picture, size), it) }
    }

    /** Handys speichern Fotos oft quer und vermerken nur, wie sie zu drehen sind. */
    private fun upright(bitmap: Bitmap, orientation: Int?): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.setScale(-1f, 1f)
            3 -> matrix.setRotate(180f)
            4 -> matrix.setScale(1f, -1f)
            5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.setRotate(90f)
            7 -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            8 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}

/** Ein Foto, das im Hintergrund geladen wird; ohne Foto oder wenn es sich nicht lesen lässt, der Teller. */
@Composable
private fun Photo(picture: Picture?, size: Int, description: String?, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current
    var failed by remember(picture) { mutableStateOf(picture == null) }
    val bitmap by produceState(picture?.let { Photos.cached(it, size) }, picture, size) {
        if (picture == null) { value = null; return@produceState }
        value = Photos.cached(picture, size) ?: withContext(Dispatchers.IO) { Photos.load(context, picture, size) }
        failed = value == null
    }
    Box(if (description == null) modifier else modifier.semantics { contentDescription = description }, Alignment.Center) {
        val b = bitmap
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = scale)
        else if (failed) Icon(Plate, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Kleines Quadrat links in der Rezeptzeile. Der Name steht daneben, deshalb hat es keine eigene Beschreibung. */
@Composable
fun Thumbnail(picture: Picture?) = Photo(picture, Photos.SMALL, null, Modifier.size(56.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant))

/** Ein Foto zum Vergleichen */
@Composable
fun ClashPhoto(picture: Picture) = Photo(picture, 400, picture.file, Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant))

/** Über dem Rezept nur das fertige Gericht. Gibt es davon kein Foto, führt ein Knopf zu den übrigen. */
@Composable
fun RecipePhoto(gallery: Gallery, recipe: Recipe, onOpen: (Picture) -> Unit) {
    val cover = gallery.cover ?: return TextButton({ onOpen(gallery.pictures.first()) }, Modifier.padding(horizontal = 4.dp)) { Text(count(gallery.pictures.size, "Foto", "Fotos") + " ansehen") }
    Photo(cover, 800, "${recipe.title}, Foto", Modifier.fillMaxWidth().heightIn(max = 320.dp).aspectRatio(4 / 3f).clickable(onClickLabel = "Fotos ansehen") { onOpen(cover) })
}

/** Fotos zu einem Schritt, über dem Text; mehrere stehen nebeneinander. */
@Composable
fun StepPhotos(pictures: List<Picture>, recipe: Recipe, onOpen: (Picture) -> Unit) = Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
    pictures.forEach { p ->
        Photo(p, 800, Pictures.caption(p, recipe.text), Modifier.weight(1f, fill = false).heightIn(max = 260.dp).aspectRatio(if (pictures.size == 1) 4 / 3f else 1f)
            .clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "Groß ansehen") { onOpen(p) })
    }
}

/** Alle Fotos eines Rezepts groß, zum Wischen. Liegt über allem, darunter bleibt alles an seiner Stelle. */
@Composable
fun PhotoGallery(viewing: Viewing, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    // Auch hinter Statusleiste und Navigation der Hintergrund der App, mit lesbaren Symbolen
    val view = LocalView.current
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light }
    }
    val pictures = viewing.gallery.pictures
    val pager = rememberPagerState(pictures.indexOf(viewing.start).coerceAtLeast(0)) { pictures.size }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.navigationBarsPadding()) {
            Bar(viewing.title, onClose)
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i -> Photo(pictures[i], 1000, Pictures.caption(pictures[i], viewing.text), Modifier.fillMaxSize(), ContentScale.Fit) }
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Pictures.caption(pictures[pager.currentPage], viewing.text), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                if (pictures.size > 1) Text("${pager.currentPage + 1} von ${pictures.size}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
