package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import javax.net.ssl.SSLException

/** Der Hauptstand auf dem Handy: der Rezeptordner oder der Speicher der App. Nur was hier fehlt, gilt als gelöscht. */
interface Master {
    fun read(file: Sync.Entry): ByteArray
    /** Legt eine Datei an, ohne eine vorhandene zu ersetzen. */
    fun create(path: String, name: String, bytes: ByteArray): Sync.Entry
    fun write(file: Sync.Entry, bytes: ByteArray): Sync.Entry
    fun rename(file: Sync.Entry, name: String): Sync.Entry
    /** Benennt den Foto-Ordner eines Rezepts um; danach stehen alle Fotos unter neuen Kennungen in [pictures]. */
    fun renamePictures(folder: String, name: String)
    fun pictures(): List<Sync.Entry>
}

/** Gleicht eine Cloud mit dem Hauptstand ab. [files]: was dort liegt, [here]: was im Hauptstand liegt; beides hält der Abgleich selbst aktuell. */
class Mirror(
    private val master: Master, private val cloud: Cloud, private val root: String, var state: State,
    var files: List<CloudFile>, var here: List<Sync.Entry>,
    /** Darf diese Datei aus der Cloud neu in den Hauptstand? */
    private val share: (CloudFile) -> Boolean = { true },
    /** Vergleicht zwei Rezepte als Text; null, wenn sich das nicht sagen lässt */
    private val sameText: (Sync.Entry, Sync.Entry) -> Boolean? = { _, _ -> null },
) {
    /**
     * Was sich die App zu einer Cloud merkt. [waiting]: große Fotos, die es dort gibt, aber noch nicht auf dem Handy; [outgoing]: große Fotos, die noch dorthin müssen.
     * [time]: letzter vollständiger Abgleich, [problem]: warum der letzte Versuch gescheitert ist, [big]: zu große Fotos,
     * [failed]: was sich zuletzt nicht kopieren ließ
     */
    data class State(
        val links: Map<String, Sync.Link> = emptyMap(), val pictures: Map<String, Sync.Link> = emptyMap(), val waiting: List<CloudFile> = emptyList(), val outgoing: Int = 0,
        val big: List<String> = emptyList(), val failed: List<String> = emptyList(), val time: Long = 0, val problem: String? = null,
    ) {
        fun toJson(): JSONObject {
            fun links(all: Map<String, Sync.Link>) = JSONObject().apply {
                all.forEach { (k, l) -> put(k, JSONArray().put(l.cloudId).put(l.cloudModified).put(l.localId).put(l.localModified).put(l.localHash).put(l.cloudVersion).put(l.cloudName).put(l.localName).put(l.size)) }
            }
            return JSONObject().put("rezepte", links(links)).put("fotos", links(pictures)).put("gross", JSONArray(big)).put("fehler", JSONArray(failed)).put("offen", outgoing).put("zeit", time).put("problem", problem)
                .put("wartet", JSONArray(waiting.map { f -> JSONArray().put(f.id).put(f.name).put(f.mime).put(f.modified).put(f.version).put(f.path).put(f.size).put(f.preview) }))
        }

        companion object {
            /** Auch der Stand aus Version 1.15, in dem es noch keine Namen gab */
            fun links(json: JSONObject): Map<String, Sync.Link> = json.keys().asSequence().associateWith { k ->
                json.getJSONArray(k).run { Sync.Link(getString(0), getLong(1), getString(2), getLong(3), getString(4), optString(5), optString(6), optString(7), optLong(8)) }
            }

            fun fromJson(json: JSONObject) = State(links(json.obj("rezepte")), links(json.obj("fotos")),
                json.optJSONArray("wartet").items().filterIsInstance<JSONArray>().map { a -> CloudFile(a.getString(0), a.getString(1), a.getString(2), a.getLong(3), a.getString(4), a.getString(5), a.getLong(6), a.getString(7)) },
                json.optInt("offen"), json.optJSONArray("gross").items().map { it.toString() }, json.optJSONArray("fehler").items().map { it.toString() }, json.optLong("zeit"), json.text("problem"))
        }
    }

    /** Was ein Abgleich getan hat */
    class Result {
        var down = 0
        var up = 0
        var renamed = 0
        var trashed = 0
        /** Im Hauptstand ist etwas anders als vorher. */
        var changed = false
        var conflicts = emptyList<Sync.Conflict>()
        val failed = linkedSetOf<String>()
        /** So viele Dateien fehlen auf einmal im Hauptstand, dass die App vor dem Löschen in der Cloud nachfragt. */
        var held = 0
    }

    private fun CloudFile.entry() = Sync.Entry(id, name, modified, isDoc, isPicture || share(this), version, path, size)
    private fun find(e: Sync.Entry) = files.first { it.id == e.id }
    private fun link(c: CloudFile, l: Sync.Entry, hash: String) = Sync.Link(c.id, c.modified, l.id, l.modified, hash, c.version, c.name, l.name, l.size)

    private fun replace(old: Sync.Entry?, new: Sync.Entry) { here = here.filter { it.id != old?.id && it.id != new.id } + new }
    private fun replace(old: CloudFile?, new: CloudFile?) { files = files.filter { it.id != old?.id && it.id != new?.id } + listOfNotNull(new) }

    private fun set(picture: Boolean, key: String, link: Sync.Link?) {
        fun Map<String, Sync.Link>.with() = if (link == null) this - key else this + (key to link)
        state = if (picture) state.copy(pictures = state.pictures.with()) else state.copy(links = state.links.with())
    }

    /** Kennungen der Unterordner, damit keiner zweimal entsteht */
    private val folders = HashMap<String, String>()
    private fun folder(path: String): String = if (path.isEmpty()) root else folders.getOrPut(path) { cloud.subfolder(root, path) }

    private fun content(c: Sync.Entry, l: Sync.Entry): Boolean? = when {
        c.doc || c.extension != l.extension -> null
        else -> (if (c.isPicture) null else sameText(c, l)) ?: if (c.size > 0 && l.size > 0 && c.size != l.size) false else cloud.download(find(c)).contentEquals(master.read(l))
    }

    private fun plan(pictures: Boolean, rename: Boolean = true): Sync.Plan {
        val known = if (pictures) state.pictures else state.links
        return Sync.plan(files.filter { it.isPicture == pictures && counts(it.path, it.isPicture) }.map { it.entry() }, here.filter { it.isPicture == pictures && counts(it.path, it.isPicture) }, known,
            // Beim ersten Mal genügt bei Fotos die Größe, sonst müsste die App jedes laden.
            { c, l -> if (pictures && c.key !in known && c.size > 0 && l.size > 0) c.size == l.size else content(c, l) },
            { c, link -> hash(cloud.download(find(c))) == link.localHash }, rename) { hash(master.read(it)) }
    }

    /** Im Ordner „Bilder“ zählen nur Fotos. */
    private fun counts(path: String, picture: Boolean) = picture || !path.substringBefore('/').equals(Pictures.FOLDER, true)

    /** Was der erste Abgleich täte: nur kopieren, nichts löschen */
    fun preview(): Pair<Sync.Plan, Sync.Plan> = plan(false) to plan(true)

    /** Alle Rezepte; [delete]: auch dann löschen, wenn auf einmal sehr viel fehlt. Ohne Verbindung endet der Abgleich mit einer Ausnahme, [state] stimmt trotzdem. */
    fun recipes(delete: Boolean = false, result: Result = Result()): Result {
        if (state.time == 0L) merge()
        var plan = plan(false)
        for (round in 1..2) {
            if (plan.renamesThere.isEmpty() && plan.renamesHere.isEmpty()) break
            rename(plan, false, result)
            plan = plan(false, rename = round == 1)
        }
        run(plan, false, result, delete)
        return result
    }

    /** Solange noch kein Abgleich ganz durchgelaufen ist, wird nur zusammengeführt: Was auf einer Seite fehlt, war vielleicht nie da. Version 1.15 hat Gelöschtes stehen lassen. */
    private fun merge() {
        val there = files.associateBy { it.id }
        val own = here.associateBy { it.key }
        state = state.copy(links = state.links.filter { (key, link) ->
            val (c, l) = (there[link.cloudId]?.entry() ?: return@filter false) to (own[key] ?: return@filter false)
            val unchanged = c.modified == link.cloudModified && c.version == link.cloudVersion && l.modified == link.localModified
            // Diese Version hat verschiedene Fassungen nur einmal gemeldet; jetzt bleibt der Konflikt sichtbar.
            !(unchanged && !c.doc && c.extension == l.extension && sameText(c, l) == false)
        })
    }

    /** Der Foto-Ordner heißt wie das Rezept. Gehört er noch zu einem anderen oder ist der neue Name vergeben, bleibt er. */
    private fun carry(old: String, new: String, result: Result) {
        fun base(name: String) = name.substringBeforeLast('.')
        val photos = here.filter { it.isPicture }
        if (photos.none { Sync.isSameName(it.folder, base(old)) } || photos.any { Sync.isSameName(it.folder, base(new)) } || here.any { !it.isPicture && Sync.isSameName(base(it.name), base(old)) }) return
        attempt(base(new), result) { master.renamePictures(base(old), base(new)); here = here.filter { !it.isPicture } + master.pictures(); result.changed = true }
    }

    private fun rename(plan: Sync.Plan, pictures: Boolean, result: Result) {
        fun link(key: String) = (if (pictures) state.pictures else state.links).getValue(key)
        plan.renamesThere.forEach { r ->
            attempt(r.name, result) {
                val old = link(r.key)
                val new = cloud.rename(find(r.file), r.name)
                replace(find(r.file), new)
                set(pictures, r.key, null)
                val l = here.filter { it.key == r.to }.maxBy { it.modified }
                // War die Datei in der Cloud schon neuer, bleibt das zu sehen.
                set(pictures, r.to, if (r.file.modified == old.cloudModified && r.file.version == old.cloudVersion) link(new, l, old.localHash) else old.copy(cloudId = new.id, cloudName = new.name, localId = l.id, localName = l.name))
                result.renamed++
                if (!pictures) carry(old.localName.ifEmpty { old.cloudName }, l.name, result)
            }
        }
        plan.renamesHere.forEach { r ->
            attempt(r.name, result) {
                val old = link(r.key)
                val new = master.rename(r.file, r.name)
                replace(r.file, new)
                val c = files.first { it.entry().key == r.to }
                set(pictures, r.key, null)
                set(pictures, r.to, if (r.file.modified == old.localModified) link(c, new, old.localHash) else old.copy(cloudId = c.id, cloudName = c.name, cloudModified = c.modified, cloudVersion = c.version, localName = new.name))
                result.renamed++
                result.changed = true
                if (!pictures) carry(r.file.name, new.name, result)
            }
        }
    }

    private fun run(plan: Sync.Plan, pictures: Boolean, result: Result, delete: Boolean) {
        remember(plan, pictures)
        plan.downloads.forEach { attempt(it.from.name, result) { down(it, result) } }
        plan.uploads.forEach { attempt(it.from.name, result) { up(it, result) } }
        if (isSuspicious(plan, pictures) && !delete) result.held = plan.trash.size
        else plan.trash.forEach { (key, c) -> attempt(c.name, result) { trash(key, c, result) } }
        result.conflicts = plan.conflicts
    }

    /** Fehlt auf einmal mehr als die Hälfte, ist eher die Speicherkarte weg, als dass jemand aufgeräumt hat. */
    private fun isSuspicious(plan: Sync.Plan, pictures: Boolean) = plan.trash.size > 3 && plan.trash.size * 2 > (if (pictures) state.pictures else state.links).size ||
        plan.trash.size > 1 && here.none { it.isPicture == pictures }

    private fun remember(plan: Sync.Plan, pictures: Boolean) {
        plan.links.forEach { (key, pair) -> set(pictures, key, link(find(pair.first), pair.second, hash(master.read(pair.second)))) }
        plan.gone.forEach { set(pictures, it, null) }
    }

    /** Was nur diese eine Datei betrifft, hält die übrigen nicht auf. */
    private fun attempt(name: String, result: Result, block: () -> Unit) {
        try { block() } catch (e: IOException) { if (isLost(e)) throw e else result.failed += name } catch (e: RuntimeException) {
            // Auch so melden Ordner auf dem Handy, dass etwas nicht geht.
            result.failed += name
        }
    }

    private fun down(copy: Sync.Copy, result: Result) {
        val picture = copy.from.isPicture
        val file = find(copy.from)
        // Inzwischen schon geholt, weil jemand das Rezept geöffnet hat
        if (copy.replace == null && (if (picture) state.pictures else state.links)[copy.key]?.let { it.cloudId == file.id && it.cloudModified == file.modified && it.cloudVersion == file.version } == true) return
        val extension = copy.replace?.extension ?: if (file.isDoc) "pdf" else copy.from.extension
        val bytes = cloud.download(file, extension)
        // Eine leere Datei ist ein halber Upload und ersetzt kein Rezept.
        if (bytes.isEmpty()) throw IOException("leer")
        val old = copy.replace
        val new = if (old == null) master.create(file.path, if (file.isDoc) "${file.name}.$extension" else file.name, bytes) else {
            val now = master.read(old)
            // Manche Server melden eine neue Fassung, obwohl der Inhalt derselbe ist.
            if (now.contentEquals(bytes)) return set(picture, copy.key, link(file, old, hash(now)))
            // Gerade eben auf dem Handy geändert: Beim nächsten Mal ist das ein Konflikt.
            (if (picture) state.pictures else state.links)[copy.key]?.let { if (hash(now) != it.localHash) throw IOException("inzwischen geändert") }
            master.write(old, bytes)
        }
        replace(old, new)
        if (new.key != copy.key) throw IOException("Name nicht möglich")
        set(picture, copy.key, link(file, new, hash(bytes)))
        result.down++
        result.changed = true
    }

    private fun up(copy: Sync.Copy, result: Result) {
        val picture = copy.from.isPicture
        // Eine eben erst angelegte Datei steht bei Google Drive manchmal noch nicht in der Liste.
        (if (picture) state.pictures else state.links)[copy.key]?.takeIf { copy.replace == null && files.none { f -> f.id == it.cloudId } }?.let { link ->
            val there = cloud.current(CloudFile(link.cloudId, link.cloudName))
            if (there != null && System.currentTimeMillis() - there.modified < LAG) return
        }
        val bytes = master.read(copy.from)
        if (bytes.isEmpty()) throw IOException("leer")
        val old = copy.replace?.let(::find)
        // Tiefer, als die App liest, legt sie nichts ab, sonst sähe es beim nächsten Mal wie gelöscht aus.
        val path = copy.from.path.split('/').take(Sync.DEPTH - 1).joinToString("/")
        val new = if (old != null) cloud.uploadTo(old, mime(copy.from.extension), bytes) else cloud.uploadNew(copy.from.name, mime(copy.from.extension), bytes, folder(path))
        val file = new.copy(name = if (old != null) old.name else new.name, path = old?.path ?: path, size = bytes.size.toLong())
        // Der Name ist dort schon vergeben, obwohl er nicht in der Liste steht. Ein zweites Mal soll nichts herumliegen.
        if (file.entry().key != copy.key) { cloud.trash(new); throw IOException("Name schon vergeben") }
        replace(old, file)
        set(picture, copy.key, link(file, copy.from, hash(bytes)))
        result.up++
    }

    private fun trash(key: String, c: Sync.Entry, result: Result) {
        val file = find(c)
        val now = cloud.current(file)
        if (now != null) {
            if (!file.isSame(now)) return
            cloud.trash(file)
            result.trashed++
        }
        // Gemerkt bleibt der Stand, bis die Cloud die Datei auch nicht mehr aufzählt, sonst käme sie von dort zurück.
        replace(file, null)
    }

    // ---- Fotos ----

    /** Ein Schritt für ein Foto; einzeln, damit zwischendurch Zeit für anderes bleibt */
    class Step(val name: String, val size: Long, internal val down: Sync.Copy?, internal val up: Sync.Copy?, internal val trash: Pair<String, Sync.Entry>?)

    /** Erst die Ordner umbenennen, dann der Plan für die einzelnen Fotos. Die Ergebnisse landen in [result]. */
    fun pictures(result: Result, delete: Boolean = false): List<Step> {
        fun here() = here.filter { it.isPicture }
        fun there() = files.filter { it.isPicture }
        fun has(name: String, all: List<String>) = all.any { Sync.isSameName(it, name) }
        for ((old, new) in Sync.renamedFolders(here(), state.pictures)) if (has(old, there().map { it.entry().folder }) && !has(new, there().map { it.entry().folder })) attempt(new, result) {
            if (cloud.renameFolder(root, "${Pictures.FOLDER}/$old", new)) { files = cloud.files(root); relink(old, new); result.renamed++ }
        }
        for ((old, new) in Sync.renamedFolders(there().map { it.entry() }, state.pictures, true)) if (has(old, here().map { it.folder }) && !has(new, here().map { it.folder })) {
            attempt(new, result) { master.renamePictures(old, new); here = here.filter { !it.isPicture } + master.pictures(); relink(old, new); result.renamed++; result.changed = true }
        }
        var plan = plan(true)
        if (plan.renamesThere.isNotEmpty() || plan.renamesHere.isNotEmpty()) { rename(plan, true, result); plan = plan(true, rename = false) }
        remember(plan, true)
        result.conflicts = plan.conflicts
        val big = (plan.downloads + plan.uploads).filter { it.from.size > BIGGEST }
        state = state.copy(big = big.map { "${it.from.folder}/${it.from.name}" }.distinct(), waiting = emptyList(), outgoing = 0)
        val suspicious = isSuspicious(plan, true) && !delete
        if (suspicious) result.held = plan.trash.size
        // Das Kleine zuerst, damit schnell etwas zu sehen ist
        return ((plan.downloads - big.toSet()).map { Step(it.from.name, it.from.size, it, null, null) } + (plan.uploads - big.toSet()).map { Step(it.from.name, it.from.size, null, it, null) }).sortedBy { it.size } +
            if (suspicious) emptyList() else plan.trash.map { Step(it.second.name, 0, null, null, it) }
    }

    private fun relink(old: String, new: String) {
        val links = state.pictures.filterKeys { Sync.isSameName(it.substringBefore('/'), old) }
        state = state.copy(pictures = state.pictures - links.keys)
        links.values.forEach { link ->
            val l = here.firstOrNull { it.isPicture && Sync.isSameName(it.folder, new) && Sync.isSameName(it.name, link.localName) } ?: return@forEach
            val c = files.firstOrNull { it.isPicture && Sync.isSameName(it.path.substringAfterLast('/'), new) && Sync.isSameName(it.name, link.cloudName) } ?: return@forEach
            if (c.size == link.size) set(true, l.key, link(c, l, link.localHash))
        }
    }

    /** [small]: über mobile Daten nur kleine Fotos; die großen merkt sich die App als ausstehend. */
    fun run(step: Step, result: Result, small: Boolean = false) {
        if (small && step.size > SMALL) {
            state = if (step.down != null) state.copy(waiting = state.waiting + find(step.down.from)) else state.copy(outgoing = state.outgoing + 1)
            return
        }
        attempt(step.name, result) { if (step.down != null) down(step.down, result) else if (step.up != null) up(step.up, result) else trash(step.trash!!.first, step.trash.second, result) }
    }

    /** Ein ausstehendes Foto, das jetzt gebraucht wird */
    fun fetch(file: CloudFile) {
        val c = file.entry()
        val old = here.firstOrNull { it.key == c.key }
        if (old != null && state.pictures[c.key] == null) return
        if (files.none { it.id == file.id }) files = files + file
        down(Sync.Copy(c.key, c, old), Result())
        state = state.copy(waiting = state.waiting.filter { it.id != file.id })
    }

    // ---- Konflikte ----

    enum class Choice { HERE, THERE, BOTH }

    /** Der Nutzer hat entschieden; überschrieben wird nur, was er dabei gesehen hat. [suffix] kommt bei „beide behalten“ an den Namen der Fassung aus der Cloud. */
    fun settle(conflict: Sync.Conflict, choice: Choice, suffix: String) {
        val (key, c, l) = conflict
        val picture = c.isPicture
        val file = find(c)
        if (!file.isSame(cloud.current(file))) throw HttpException(412, "")
        val result = Result()
        when {
            choice == Choice.THERE && l != null && (if (c.doc) l.extension in Sync.docFormats else c.extension == l.extension) -> {
                val bytes = cloud.download(file, l.extension)
                val new = master.write(l, bytes)
                replace(l, new)
                set(picture, key, link(file, new, hash(bytes)))
            }
            choice == Choice.THERE && l == null -> { set(picture, key, null); down(Sync.Copy(key, c, null), result) }
            l == null -> { cloud.trash(file); replace(file, null); set(picture, key, null) }
            choice == Choice.HERE && !c.doc && c.extension == l.extension -> up(Sync.Copy(key, l, c), result)
            // Beide Formate bleiben nebeneinander, gemerkt wird der jetzige Stand.
            c.doc || c.extension != l.extension -> set(picture, key, link(file, l, hash(master.read(l))))
            else -> {
                val bytes = cloud.download(file)
                replace(null, master.create(c.path, "${c.name.substringBeforeLast('.')} ($suffix).${c.extension}", if (c.extension == "md") named(bytes, suffix) else bytes))
                up(Sync.Copy(key, l, c), result)
            }
        }
    }

    companion object {
        /** Mit demselben Titel ließen sich zwei Fassungen in der App nicht unterscheiden. */
        fun named(markdown: ByteArray, suffix: String): ByteArray = markdown.decodeToString().replaceFirst(Regex("""^(\uFEFF?#\h+\S.*?)\h*(?=\r?\n|$)"""), "$1 (" + Regex.escapeReplacement(suffix) + ")").toByteArray()

        /** Größere Fotos überspringt der Abgleich und meldet sie. */
        const val BIGGEST = 10L shl 20
        /** Bis hierhin gehen Fotos auch über mobile Daten von selbst. */
        const val SMALL = 300L shl 10
        private const val LAG = 300_000L

        fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** Ohne Verbindung, Anmeldung oder Speicherplatz scheitern auch alle weiteren. */
        fun isLost(e: IOException) = e is SocketException || e is SocketTimeoutException || e is UnknownHostException || e is SSLException || (e as? HttpException)?.status in setOf(401, 507)

        fun mime(extension: String) = Sync.docFormats[extension] ?: when (extension) {
            "doc" -> "application/msword"
            "json" -> "application/json"
            "jpg", "jpeg" -> "image/jpeg"
            "png", "webp" -> "image/$extension"
            else -> "text/html"
        }
    }
}
