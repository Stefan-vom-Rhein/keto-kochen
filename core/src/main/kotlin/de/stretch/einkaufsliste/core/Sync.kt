package de.stretch.einkaufsliste.core

import java.text.Normalizer

/**
 * Abgleich zwischen Rezeptordner und einem Ordner im Netz. Löscht nie etwas und überschreibt nur, was sich auf genau einer Seite geändert hat.
 * Gibt es ein Rezept auf einer Seite mehrfach, zählt die neuere Datei.
 */
object Sync {
    /** Eine Datei auf einer der beiden Seiten; [doc] ist ein Google-Dokument, [share] ist ein Rezept und darf auf die andere Seite kopiert werden. */
    data class Entry(val id: String, val name: String, val modified: Long, val doc: Boolean = false, val share: Boolean = true, val version: String = "") {
        val extension get() = name.substringAfterLast('.', "").lowercase()
    }

    /** Stand beider Seiten nach dem letzten Abgleich. */
    data class Link(val cloudId: String, val cloudModified: Long, val localId: String, val localModified: Long, val localHash: String, val cloudVersion: String = "")

    data class Copy(val key: String, val from: Entry, val replace: Entry?)

    data class Plan(
        val downloads: List<Copy>,
        val uploads: List<Copy>,
        /** Auf beiden Seiten vorhanden, nur der Stand wird gemerkt. */
        val links: Map<String, Pair<Entry, Entry>>,
        /** Lassen sich nicht zusammenführen; beide Fassungen bleiben. */
        val conflicts: List<String>,
    ) {
        val isEmpty get() = downloads.isEmpty() && uploads.isEmpty()
    }

    val types = setOf("txt", "md", "json", "html", "htm", "docx", "doc", "odt", "pdf")
    /** In diese Formate gibt Google ein Dokument aus. */
    val docFormats = mapOf("pdf" to "application/pdf", "txt" to "text/plain", "md" to "text/markdown",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "odt" to "application/vnd.oasis.opendocument.text")

    /** Unterordner mit abgelösten Fassungen, etwa "Alte Versionen" */
    fun isArchive(folder: String) = rx("""^(?:alt|alte (?:version|fassung)\p{L}*|old(?: versions?)?|papierkorb|trash)$""", RegexOption.IGNORE_CASE).matches(folder.trim())

    /** Im Nextcloud-Kochbuch heißt jede Datei "recipe.json", den Namen des Rezepts trägt ihr Ordner. */
    fun fileName(name: String, folder: String) = if (name.equals("recipe.json", true) && folder.isNotEmpty()) "$folder.json" else name

    private val noise = Regex("""^(?:kopie von|copy of)\s+|\s+(?:kopie|copy|rezept)$|^rezept\s+""")

    /** "Feta_Spinat_Muffins.pdf", das Dokument "Feta Spinat Muffins" und "Kopie von Feta-Spinat-Muffins" sind dasselbe Rezept. */
    fun key(name: String): String {
        val base = if (name.substringAfterLast('.', "").lowercase() in types) name.substringBeforeLast('.') else name
        val words = Normalizer.normalize(base, Normalizer.Form.NFC).lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            .replace(rx("""[^\p{L}\p{N}]+"""), " ").trim()
        return words.replace(noise, "").ifEmpty { words }
    }

    private fun byKey(entries: List<Entry>): Map<String, Entry> =
        entries.groupBy { key(it.name) }.filterKeys { it.isNotEmpty() }.mapValues { (_, same) -> same.maxBy { it.modified } }

    /** [same] vergleicht beim ersten Abgleich, was es schon auf beiden Seiten gibt; null, wenn sich das nicht sagen lässt. */
    fun plan(cloud: List<Entry>, local: List<Entry>, known: Map<String, Link>, same: (Entry, Entry) -> Boolean? = { _, _ -> null }, hash: (Entry) -> String): Plan {
        val there = byKey(cloud)
        val here = byKey(local)
        val downloads = mutableListOf<Copy>()
        val uploads = mutableListOf<Copy>()
        val links = linkedMapOf<String, Pair<Entry, Entry>>()
        val conflicts = mutableListOf<String>()
        for (key in there.keys + here.keys) {
            val c = there[key]
            val l = here[key]
            val link = known[key]
            val cloudNew = c != null && (link == null || c.id != link.cloudId || c.modified != link.cloudModified || c.version != link.cloudVersion)
            // Die Änderungszeit ist auf manchen Geräten ungenau, daher entscheidet im Zweifel der Inhalt.
            val localNew = l != null && (link == null || ((l.id != link.localId || l.modified != link.localModified || l.modified == 0L) && hash(l) != link.localHash))
            when {
                // Fehlt eine Seite trotz früherem Abgleich, wurde dort gelöscht: nicht wiederherstellen.
                l == null -> if (cloudNew && c!!.share) downloads += Copy(key, c, null)
                c == null -> if (localNew && l.share) uploads += Copy(key, l, null)
                link == null -> { links[key] = c to l; if (same(c, l) == false) conflicts += l.name }
                // In einem anderen Format kommt die neue Fassung daneben, statt die alte zu ersetzen.
                cloudNew && !localNew -> downloads += Copy(key, c, l.takeIf { if (c.doc) it.extension in docFormats else it.extension == c.extension })
                localNew && !cloudNew -> uploads += Copy(key, l, c.takeIf { !it.doc && l.extension == it.extension })
                cloudNew || localNew -> { conflicts += l.name; links[key] = c to l }
            }
        }
        return Plan(downloads, uploads, links, conflicts)
    }
}
