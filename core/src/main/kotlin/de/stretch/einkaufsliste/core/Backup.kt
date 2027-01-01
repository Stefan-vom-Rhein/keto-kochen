package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Sicherung in einer ZIP-Datei: Rezepte als einzelne Dateien, alles andere als JSON. */
object Backup {
    enum class Part(val label: String) { RECIPES("Eigene Rezepte"), SETTINGS("Einstellungen"), LIST("Einkaufsliste"), FAVORITES("Favoriten") }

    /** Was fehlt, war beim Sichern nicht angehakt. */
    class Content(
        /** Dateiname → Inhalt; wird erst gelesen, wenn er an der Reihe ist */
        val recipes: Map<String, () -> ByteArray>? = null,
        val settings: JSONObject? = null,
        val items: List<ShoppingItem>? = null,
        /** Schlüssel der übernommenen Termine; vor Version 1.15 standen hier auch die Zutatenlisten daraus. */
        val imported: Set<String> = emptySet(),
        val favorites: Set<String>? = null,
        val created: Long = 0,
        /** Die übernommenen Termine, wie sie dabei aussahen; leer in Backups aus älteren Versionen */
        val events: List<TakenEvent> = emptyList(),
        /** Eigene Fotos zu den Rezepten: Rezeptname/Datei → Inhalt */
        val pictures: Map<String, () -> ByteArray> = emptyMap(),
    ) {
        val parts get() = Part.entries.filter { when (it) { Part.RECIPES -> recipes; Part.SETTINGS -> settings; Part.LIST -> items; Part.FAVORITES -> favorites } != null }.toSet()
    }

    private const val HEAD = "backup.json"
    private const val FOLDER = "rezepte/"
    private const val PICTURES = "fotos/"
    private const val LIMIT = 50 shl 20

    fun write(output: OutputStream, content: Content) = ZipOutputStream(output).use { zip ->
        fun entry(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        entry(HEAD, JSONObject().put("art", "einkaufsliste").put("version", 1).put("erstellt", content.created).toString().toByteArray())
        content.recipes?.let { all -> entry("rezepte.json", JSONArray(all.keys).toString().toByteArray()); all.forEach { (name, bytes) -> entry(FOLDER + name, bytes()) } }
        content.pictures.forEach { (name, bytes) -> entry(PICTURES + name, bytes()) }
        content.settings?.let { entry("einstellungen.json", it.toString().toByteArray()) }
        content.items?.let { entry("einkaufsliste.json", JSONObject().put("posten", ShoppingList.toJson(it)).put("kochtage", JSONObject(ShoppingList.due(it))).put("termine", JSONArray(content.imported)).put("uebernommen", TakenEvent.toJson(content.events)).toString().toByteArray()) }
        content.favorites?.let { entry("favoriten.json", JSONArray(it).toString().toByteArray()) }
    }

    private fun bytes(file: File, name: String): ByteArray? = ZipFile(file).use { zip ->
        val input = zip.getInputStream(zip.getEntry(name) ?: return null)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            // Ein präpariertes Zip kann winzig sein und beim Entpacken den Speicher füllen.
            if (out.size() + n > LIMIT) throw IOException("Datei im Backup ist zu groß")
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }

    /** Die Rezepte werden erst beim Zugriff gelesen; [file] muss so lange liegen bleiben. */
    fun read(file: File): Content {
        val names = try { ZipFile(file).use { zip -> zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList() } } catch (e: ZipException) { emptyList() }
        fun json(name: String) = if (name in names) bytes(file, name)?.decodeToString() else null
        val head = json(HEAD)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (head?.text("art") != "einkaufsliste") throw IOException("Das ist kein Backup dieser App")
        return try {
            val list = json("einkaufsliste.json")?.let { JSONObject(it) }
            Content(
                // Nur der Dateiname zählt, nie ein Pfad aus der Datei.
                recipes = json("rezepte.json")?.let { names.filter { it.startsWith(FOLDER) }.associateBy { it.substringAfterLast('/').substringAfterLast('\\') }.filterKeys { it.isNotBlank() && !it.startsWith(".") }
                    .mapValues { (_, name) -> { bytes(file, name) ?: throw IOException("Backup ist beschädigt") } } },
                settings = json("einstellungen.json")?.let { JSONObject(it) },
                items = list?.optJSONArray("posten")?.let { l -> ShoppingList.fromJson(l, list.obj("kochtage").let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }) },
                imported = list?.optJSONArray("termine").items().map { it.toString() }.toSet(),
                favorites = json("favoriten.json")?.let { JSONArray(it).items().map { i -> i.toString() }.toSet() },
                created = head.optLong("erstellt"),
                events = list?.optJSONArray("uebernommen")?.let { TakenEvent.fromJson(it) }.orEmpty(),
                // Genau ein Ordner und ein Foto darin, sonst nichts
                pictures = names.filter { it.startsWith(PICTURES) }.associateBy { it.removePrefix(PICTURES) }
                    .filterKeys { name -> name.split('/').let { it.size == 2 && it.none { part -> part.isBlank() || part.startsWith(".") || '\\' in part } } && Sync.isPicture("${Pictures.FOLDER}/${name.substringBefore('/')}", name.substringAfter('/')) }
                    .mapValues { (_, name) -> { bytes(file, name) ?: throw IOException("Backup ist beschädigt") } },
            )
        } catch (e: org.json.JSONException) {
            throw IOException("Backup ist beschädigt")
        }
    }
}
