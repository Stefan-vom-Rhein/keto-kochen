package de.stretch.einkaufsliste.core

import java.text.Normalizer

/**
 * Abgleich zwischen dem Hauptstand auf dem Handy und einer Cloud. Der Hauptstand hat recht, Neues und Geändertes aus der Cloud kommt aber hinein.
 * Gelöscht wird nur, was im Hauptstand fehlt und in der Cloud noch so daliegt wie beim letzten Abgleich. Fehlt etwas nur in der Cloud, kommt es dorthin zurück.
 * Ist etwas auf beiden Seiten verschieden geändert, bleibt beides stehen, bis der Nutzer entscheidet.
 * Gibt es ein Rezept auf einer Seite mehrfach, zählt die neuere Datei.
 */
object Sync {
    /**
     * Eine Datei auf einer der beiden Seiten; [doc] ist ein Google-Dokument, [share] darf neu auf die andere Seite kopiert werden.
     * [path]: Unterordner, [size]: 0, wenn unbekannt
     */
    data class Entry(val id: String, val name: String, val modified: Long, val doc: Boolean = false, val share: Boolean = true, val version: String = "", val path: String = "", val size: Long = 0) {
        val extension get() = name.substringAfterLast('.', "").lowercase()
        val isPicture = isPicture(path, name)
        /** Ordner eines Fotos, so wie sein Rezept heißt */
        val folder get() = path.substringAfterLast('/')
        val key = if (isPicture) "${plain(folder)}/${plain(name)}" else key(name)
    }

    /** Stand beider Seiten nach dem letzten Abgleich. Die Namen fehlen bei Ständen aus Version 1.15. */
    data class Link(
        val cloudId: String, val cloudModified: Long, val localId: String, val localModified: Long, val localHash: String, val cloudVersion: String = "",
        val cloudName: String = "", val localName: String = "", val size: Long = 0,
    )

    data class Copy(val key: String, val from: Entry, val replace: Entry?)
    /** [file] soll heißen wie auf der anderen Seite; [key] gilt bisher, [to] danach. */
    data class Rename(val key: String, val to: String, val file: Entry, val name: String)
    /** Beide Seiten verschieden geändert; [local] ist null, wenn die Datei im Hauptstand gelöscht und in der Cloud geändert wurde. */
    data class Conflict(val key: String, val cloud: Entry, val local: Entry?)

    data class Plan(
        val downloads: List<Copy> = emptyList(),
        val uploads: List<Copy> = emptyList(),
        /** Auf beiden Seiten vorhanden, nur der Stand wird gemerkt. */
        val links: Map<String, Pair<Entry, Entry>> = emptyMap(),
        /** Bleiben auf beiden Seiten, wie sie sind, bis der Nutzer entscheidet. */
        val conflicts: List<Conflict> = emptyList(),
        /** Im Hauptstand gelöscht, also auch in der Cloud */
        val trash: List<Pair<String, Entry>> = emptyList(),
        /** Auf beiden Seiten weg */
        val gone: Set<String> = emptySet(),
        /** Zuerst umbenennen, danach neu planen: erst in der Cloud, dann im Hauptstand */
        val renamesThere: List<Rename> = emptyList(),
        val renamesHere: List<Rename> = emptyList(),
    ) {
        val isEmpty get() = downloads.isEmpty() && uploads.isEmpty() && trash.isEmpty() && renamesThere.isEmpty() && renamesHere.isEmpty()
    }

    /** So viele Ebenen liest die App in einer Cloud: den Ordner selbst, seine Unterordner und deren Unterordner. */
    const val DEPTH = 3

    val types = setOf("txt", "md", "json", "html", "htm", "docx", "doc", "odt", "pdf")
    /** In diese Formate gibt Google ein Dokument aus. */
    val docFormats = mapOf("pdf" to "application/pdf", "txt" to "text/plain", "md" to "text/markdown",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "odt" to "application/vnd.oasis.opendocument.text")

    /** Unterordner mit abgelösten Fassungen, etwa "Alte Versionen" */
    fun isArchive(folder: String) = rx("""^(?:alt|alte (?:version|fassung)\p{L}*|old(?: versions?)?|papierkorb|trash)$""", RegexOption.IGNORE_CASE).matches(folder.trim())

    /** Im Nextcloud-Kochbuch heißt jede Datei "recipe.json", den Namen des Rezepts trägt ihr Ordner. */
    fun fileName(name: String, folder: String) = if (name.equals("recipe.json", true) && folder.isNotEmpty()) "$folder.json" else name

    /** Fotos zählen nur unter „Bilder/Rezeptname“ direkt im Rezeptordner. */
    fun isPicture(path: String, name: String) = path.count { it == '/' } == 1 && path.substringBefore('/').equals(Pictures.FOLDER, true) && !name.startsWith(".") && name.substringAfterLast('.', "").lowercase() in Pictures.types

    /** Umlaute schreiben manche Systeme als zwei Zeichen. */
    private fun plain(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()
    fun isSameName(a: String, b: String) = plain(a) == plain(b)

    private val noise = Regex("""^(?:kopie von|copy of)\s+|\s+(?:kopie|copy|rezept)$|^rezept\s+""")

    /** "Feta_Spinat_Muffins.pdf", das Dokument "Feta Spinat Muffins" und "Kopie von Feta-Spinat-Muffins" sind dasselbe Rezept. */
    fun key(name: String): String {
        val base = if (name.substringAfterLast('.', "").lowercase() in types) name.substringBeforeLast('.') else name
        val words = Normalizer.normalize(base, Normalizer.Form.NFC).lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            .replace(rx("""[^\p{L}\p{N}]+"""), " ").trim()
        return words.replace(noise, "").ifEmpty { words }
    }

    private fun byKey(entries: List<Entry>): Map<String, Entry> =
        entries.groupBy { it.key }.filterKeys { it.isNotEmpty() }.mapValues { (_, same) -> same.maxBy { it.modified } }

    private fun Entry.isNew(link: Link) = id != link.cloudId || modified != link.cloudModified || version != link.cloudVersion

    /**
     * [same] vergleicht den Inhalt beider Seiten; null, wenn sich das nicht sagen lässt. [moved]: Hat diese neue Datei der Cloud den Inhalt, der zuletzt abgeglichen war?
     * [rename] aus: Umbenennen ging nicht, dann wird neu kopiert und das Alte gelöscht.
     */
    fun plan(
        cloud: List<Entry>, local: List<Entry>, known: Map<String, Link>, same: (Entry, Entry) -> Boolean? = { _, _ -> null },
        moved: (Entry, Link) -> Boolean = { _, _ -> false }, rename: Boolean = true, hash: (Entry) -> String,
    ): Plan {
        val there = byKey(cloud)
        val here = byKey(local)
        if (rename) renames(there, here, local, known, moved, hash).let { if (!it.isEmpty) return it }
        val downloads = mutableListOf<Copy>()
        val uploads = mutableListOf<Copy>()
        val links = linkedMapOf<String, Pair<Entry, Entry>>()
        val conflicts = mutableListOf<Conflict>()
        val trash = mutableListOf<Pair<String, Entry>>()
        val gone = mutableSetOf<String>()
        for (key in there.keys + here.keys + known.keys) {
            val c = there[key]
            val l = here[key]
            val link = known[key]
            val cloudNew = c != null && (link == null || c.isNew(link))
            // Die Änderungszeit ist auf manchen Geräten ungenau, daher entscheidet im Zweifel der Inhalt.
            val localNew = l != null && (link == null || ((l.id != link.localId || l.modified != link.localModified || l.modified == 0L) && hash(l) != link.localHash))
            when {
                c == null && l == null -> gone += key
                // Im Hauptstand gelöscht. Was sich in der Cloud seither geändert hat, geht dabei nicht verloren.
                l == null -> if (link == null) { if (c!!.share) downloads += Copy(key, c, null) } else if (cloudNew) conflicts += Conflict(key, c!!, null) else trash += key to c!!
                // Neu, oder nur in der Cloud gelöscht
                c == null -> if (link != null || l.share) uploads += Copy(key, l, null)
                link == null -> if (same(c, l) == false) conflicts += Conflict(key, c, l) else links[key] = c to l
                // In einem anderen Format kommt die neue Fassung daneben, statt die alte zu ersetzen.
                cloudNew && !localNew -> downloads += Copy(key, c, l.takeIf { if (c.doc) it.extension in docFormats else it.extension == c.extension })
                localNew && !cloudNew -> uploads += Copy(key, l, c.takeIf { !it.doc && l.extension == it.extension })
                cloudNew && localNew -> if (same(c, l) == true) links[key] = c to l else conflicts += Conflict(key, c, l)
            }
        }
        return Plan(downloads, uploads, links, conflicts, trash, gone)
    }

    /** Fehlt ein Name und ist dafür ein neuer mit demselben Inhalt da, wurde umbenannt. */
    private fun renames(there: Map<String, Entry>, here: Map<String, Entry>, local: List<Entry>, known: Map<String, Link>, moved: (Entry, Link) -> Boolean, hash: (Entry) -> String): Plan {
        val onThere = mutableListOf<Rename>()
        val onHere = mutableListOf<Rename>()
        fun fits(new: Entry, old: Entry, link: Link) = new.isPicture == old.isPicture && (!new.isPicture || isSameName(new.folder, old.folder)) && (link.size == 0L || new.size == 0L || new.size == link.size)
        fun bare(name: String, like: Entry) = if (like.doc) name.substringBeforeLast('.') else name
        val newHere = here.filterKeys { it !in known && it !in there }.toMutableMap()
        val newThere = there.filterKeys { it !in known && it !in here }.toMutableMap()
        for ((key, link) in known) {
            val c = there[key]
            val l = here[key]
            when {
                l == null && c != null -> newHere.entries.firstOrNull { (_, e) -> fits(e, c, link) && (c.doc || e.extension == c.extension) && hash(e) == link.localHash }?.let { (to, e) ->
                    newHere -= to
                    onThere += Rename(key, to, c, bare(e.name, c))
                }
                c == null && l != null -> newThere.entries.firstOrNull { (_, e) -> e.id == link.cloudId || !e.doc && fits(e, l, link) && e.extension == l.extension && moved(e, link) }?.let { (to, e) ->
                    newThere -= to
                    onHere += Rename(key, to, l, if (e.doc) "${e.name}.${l.extension}" else "${e.name.substringBeforeLast('.')}.${l.name.substringAfterLast('.')}")
                }
                // "Feta_Muffins.md" heißt jetzt "Feta Muffins.md": derselbe Schlüssel, aber ein anderer Name. Liegt das Alte noch daneben, ist es eine zweite Datei.
                c != null && l != null && !l.isPicture && link.localName.isNotEmpty() -> {
                    val newName = l.name != link.localName && c.name == link.cloudName && local.none { it.name == link.localName } && hash(l) == link.localHash
                    if (newName && (c.doc || l.extension == c.extension) && bare(l.name, c) != c.name) onThere += Rename(key, key, c, bare(l.name, c))
                    else if (!newName && c.name != link.cloudName && c.id == link.cloudId && !c.doc && l.name == link.localName && c.extension == l.extension && c.name != l.name) onHere += Rename(key, key, l, c.name)
                }
            }
        }
        return Plan(renamesThere = onThere, renamesHere = onHere)
    }

    /**
     * Ganze Foto-Ordner, die auf einer Seite anders heißen als beim letzten Abgleich: alter und neuer Name.
     * [there]: Die Seite, auf der umbenannt wurde, ist die Cloud.
     */
    fun renamedFolders(now: List<Entry>, known: Map<String, Link>, there: Boolean = false): List<Pair<String, String>> {
        val folders = now.groupBy { plain(it.folder) }
        val before = known.entries.groupBy { it.key.substringBefore('/') }
        return before.mapNotNull { (old, links) ->
            if (old in folders) return@mapNotNull null
            val files = links.associate { (key, link) -> key.substringAfter('/') to link }
            folders.filterKeys { it !in before }.values.maxByOrNull { new -> new.count { e -> files[plain(e.name)]?.let { it.size == e.size || there && it.cloudId == e.id } == true } }
                ?.takeIf { new -> new.count { e -> files[plain(e.name)]?.let { it.size == e.size || there && it.cloudId == e.id } == true } * 2 >= files.size }
                ?.let { old to it.first().folder }
        }
    }
}
