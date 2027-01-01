package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.UUID

/** Google Drive und Docs: auflisten, lesen, anlegen, überschreiben, in den Papierkorb legen. */
open class GoogleDocs(
    private val token: String,
    private val drive: String = "https://www.googleapis.com/drive/v3",
    private val docs: String = "https://docs.googleapis.com/v1",
    private val upload: String = "https://www.googleapis.com/upload/drive/v3",
) : Cloud {
    private val headers get() = mapOf("Authorization" to "Bearer $token")

    private fun call(method: String, url: String, body: JSONObject? = null) = http(method, url, headers, body?.toString()).body

    private fun file(json: JSONObject) = CloudFile(json.getString("id"), json.getString("name"), json.text("mimeType") ?: DOC,
        json.text("modifiedTime")?.let { Instant.parse(it).toEpochMilli() } ?: 0, size = json.text("size")?.toLongOrNull() ?: 0, preview = json.text("thumbnailLink").orEmpty())

    private fun list(query: String): List<CloudFile> = listWithParents(query).map { it.first }

    /** Dazu die Kennung des Ordners, in dem eine Datei liegt */
    private fun listWithParents(query: String): List<Pair<CloudFile, String>> {
        val files = mutableListOf<Pair<CloudFile, String>>()
        var page: String? = null
        do {
            val url = "$drive/files?q=${query.enc()}&pageSize=200&orderBy=name&fields=${"nextPageToken,files($FIELDS)".enc()}" +
                "&supportsAllDrives=true&includeItemsFromAllDrives=true" + (page?.let { "&pageToken=${it.enc()}" } ?: "")
            val json = JSONObject(call("GET", url))
            json.optJSONArray("files").objects().mapTo(files) { file(it) to it.optJSONArray("parents").items().firstOrNull()?.toString().orEmpty() }
            page = json.text("nextPageToken")
            // Eine abgeschnittene Liste sähe aus, als wäre der Rest gelöscht.
            if (files.size > 20_000) throw IOException("In Google Drive sind zu viele Dateien.")
        } while (page != null)
        return files
    }

    open fun folders() = list("mimeType='$FOLDER' and trashed=false")

    private fun children(folders: List<String>) = folders.chunked(20).flatMap { part ->
        listWithParents("trashed=false and (" + part.joinToString(" or ") { "'${it.replace("'", "")}' in parents" } + ")")
    }

    override fun files(folder: String): List<CloudFile> {
        val files = mutableListOf<CloudFile>()
        // Kennung → Pfad
        var level = mapOf(folder to "")
        repeat(Sync.DEPTH) {
            if (level.isEmpty()) return@repeat
            val only = level.values.singleOrNull()
            val (folders, found) = children(level.keys.toList()).map { (f, parent) -> f.copy(path = level[parent] ?: only.orEmpty()) }.partition { it.mime == FOLDER }
            files += found
            level = folders.filterNot { Sync.isArchive(it.name) || it.name.startsWith(".") }.associate { it.id to (if (it.path.isEmpty()) it.name else "${it.path}/${it.name}") }
        }
        return files.distinctBy { it.id }.filter {
            !it.name.startsWith(".") && (it.isDoc || it.isPicture || (it.name.substringAfterLast('.', "").lowercase() in Sync.types && !it.mime.startsWith("application/vnd.google-apps")))
        }
    }

    override fun download(file: CloudFile, extension: String): ByteArray = httpBytes("GET",
        if (file.isDoc) "$drive/files/${file.id.enc()}/export?mimeType=${Sync.docFormats.getValue(extension).enc()}"
        else "$drive/files/${file.id.enc()}?alt=media&supportsAllDrives=true", headers, null).bytes

    override fun uploadNew(name: String, mime: String, bytes: ByteArray, folder: String): CloudFile {
        val boundary = "teil-${UUID.randomUUID()}"
        val meta = JSONObject().put("name", name).put("mimeType", mime).put("parents", JSONArray().put(folder))
        val head = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: $mime\r\n\r\n"
        return file(JSONObject(httpBytes("POST", "$upload/files?uploadType=multipart&fields=${FIELDS.enc()}&supportsAllDrives=true",
            headers + ("Content-Type" to "multipart/related; boundary=$boundary"), head.toByteArray() + bytes + "\r\n--$boundary--\r\n".toByteArray()).body))
    }

    override fun current(file: CloudFile): CloudFile? = try {
        JSONObject(call("GET", "$drive/files/${file.id.enc()}?fields=${"$FIELDS,trashed".enc()}&supportsAllDrives=true")).takeIf { !it.optBoolean("trashed") }?.let { file(it) }
    } catch (e: HttpException) { if (e.status == 404) null else throw e }

    /** Drive kennt keine Bedingung beim Speichern, also sieht die App vorher nach. */
    private fun check(file: CloudFile) { if (!file.isSame(current(file))) throw HttpException(412, "") }

    override fun uploadTo(file: CloudFile, mime: String, bytes: ByteArray): CloudFile {
        check(file)
        return file(JSONObject(httpBytes("PATCH",
            "$upload/files/${file.id.enc()}?uploadType=media&fields=${FIELDS.enc()}&supportsAllDrives=true", headers + ("Content-Type" to mime), bytes).body))
    }

    fun name(id: String): String = JSONObject(call("GET", "$drive/files/${id.enc()}?fields=name&supportsAllDrives=true")).getString("name")

    open fun read(id: String): String = call("GET", "$drive/files/${id.enc()}/export?mimeType=${"text/plain".enc()}")
        .removePrefix("\uFEFF").replace("\r\n", "\n").replace(rx("\n{3,}"), "\n\n")

    open fun create(name: String, text: String, folderId: String?): CloudFile {
        val body = JSONObject().put("name", name).put("mimeType", DOC)
        if (folderId != null) body.put("parents", JSONArray().put(folderId))
        val file = JSONObject(call("POST", "$drive/files?fields=id,name&supportsAllDrives=true", body))
        write(file.getString("id"), text)
        return CloudFile(file.getString("id"), file.getString("name"))
    }

    /** Ersetzt den Text eines Dokuments, das dort noch den Stand von [file] hat. */
    fun writeTo(file: CloudFile, text: String) { check(file); write(file.id, text) }

    /** Ersetzt den gesamten Text des Dokuments. */
    open fun write(id: String, text: String) {
        val doc = JSONObject(call("GET", "$docs/documents/${id.enc()}?fields=${"body(content(endIndex))".enc()}"))
        val end = doc.obj("body").optJSONArray("content").objects().lastOrNull()?.optInt("endIndex") ?: 2
        val requests = JSONArray()
        // Der letzte Zeilenumbruch eines Dokuments lässt sich nicht löschen.
        if (end > 2) requests.put(JSONObject().put("deleteContentRange", JSONObject()
            .put("range", JSONObject().put("startIndex", 1).put("endIndex", end - 1))))
        if (text.isNotEmpty()) requests.put(JSONObject().put("insertText", JSONObject()
            .put("location", JSONObject().put("index", 1)).put("text", text)))
        if (requests.length() > 0) call("POST", "$docs/documents/${id.enc()}:batchUpdate", JSONObject().put("requests", requests))
    }

    private fun child(folder: String, name: String): String? =
        list("mimeType='$FOLDER' and trashed=false and '${folder.replace("'", "")}' in parents").firstOrNull { Sync.isSameName(it.name, name) }?.id

    override fun subfolder(root: String, path: String): String = path.split('/').filter { it.isNotEmpty() }.fold(root) { folder, name ->
        child(folder, name) ?: JSONObject(call("POST", "$drive/files?fields=id&supportsAllDrives=true", JSONObject().put("name", name).put("mimeType", FOLDER).put("parents", JSONArray().put(folder)))).getString("id")
    }

    private fun name(id: String, name: String) = file(JSONObject(call("PATCH", "$drive/files/${id.enc()}?fields=${FIELDS.enc()}&supportsAllDrives=true", JSONObject().put("name", name))))

    override fun rename(file: CloudFile, name: String): CloudFile = name(file.id, name).copy(path = file.path)

    override fun renameFolder(root: String, path: String, name: String): Boolean {
        val parent = path.split('/').dropLast(1).fold(root as String?) { folder, part -> folder?.let { child(it, part) } } ?: return false
        val old = child(parent, path.substringAfterLast('/')) ?: return false
        if (child(parent, name).let { it != null && it != old }) return false
        name(old, name)
        return true
    }

    override fun preview(file: CloudFile): ByteArray? =
        // Die Anmeldung geht nur an Google selbst.
        file.preview.takeIf { rx("^https://[^/]+\\.googleusercontent\\.com/").containsMatchIn(it) }?.let { httpBytes("GET", it.replace(rx("=s\\d+$"), "=s400"), headers, null).bytes }

    override fun trash(file: CloudFile) {
        call("PATCH", "$drive/files/${file.id.enc()}?supportsAllDrives=true", JSONObject().put("trashed", true))
    }

    companion object {
        const val DOC = "application/vnd.google-apps.document"
        private const val FOLDER = "application/vnd.google-apps.folder"
        private const val FIELDS = "id,name,mimeType,modifiedTime,size,thumbnailLink,parents"
    }
}
