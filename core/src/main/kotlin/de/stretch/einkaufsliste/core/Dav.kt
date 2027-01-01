package de.stretch.einkaufsliste.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Dateien auf einem eigenen Server über WebDAV: Nextcloud, mailbox.org, ownCloud, OpenCloud, Seafile oder ein NAS. Kennungen sind Pfade unterhalb der Adresse [root]. */
class Dav(private val net: Net, root: String) : Cloud {
    private val root = root.toHttpUrl()

    private class Item(val path: String, val isFolder: Boolean, val modified: Long, val version: String, val size: Long) {
        val name get() = path.substringAfterLast('/')
    }

    private fun address(path: String, folder: Boolean = false): HttpUrl = root.newBuilder().apply {
        path.split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
        if (folder && path.isNotEmpty()) addPathSegment("")
    }.build()

    /** Ein Punkt am Anfang versteckt eine Datei oder einen Ordner. In "Userstore" nicht, da heißen die Ordner wie ihre Besitzer: Wer bei mailbox.org keinen Namen angegeben hat, heißt vielleicht ".. ..". */
    private val Item.isHidden get() = name.startsWith(".") && address(path).pathSegments.let { it.getOrNull(it.size - 2) } != USERS

    /** Vollständige Adresse eines Ordners zum Weitergeben, auch dann ohne Zugangsdaten, wenn sie in der eingetippten Adresse standen */
    fun url(folder: String): String = address(folder, true).newBuilder().username("").password("").build().toString()

    private fun list(path: String, folder: Boolean): List<Item> {
        val answer = net.send("PROPFIND", address(path, folder), mapOf("Depth" to if (folder) "1" else "0", "Content-Type" to "application/xml; charset=utf-8"), QUERY)
        val found = xml(answer.bytes).all("response").mapNotNull { r ->
            val parts = r.first("href")?.textContent?.trim()?.let { answer.url.resolve(it) }?.pathSegments?.filter { it.isNotEmpty() } ?: return@mapNotNull null
            parts to r
        }
        // Hinter einem Vermittler kann der Pfad in der Antwort anders beginnen als in der Anfrage, deshalb zählt nur, was hinter dem Ordner selbst steht.
        val own = answer.url.pathSegments.filter { it.isNotEmpty() }.let { asked -> found.firstOrNull { it.first == asked } ?: found.minByOrNull { it.first.size } } ?: return emptyList()
        return found.filter { if (folder) it.first.size == own.first.size + 1 else it === own }.map { (parts, r) ->
            fun text(name: String) = r.all(name).firstNotNullOfOrNull { e -> e.textContent.trim().ifEmpty { null } }
            Item(if (!folder) path else if (path.isEmpty()) parts.last() else "$path/${parts.last()}", r.first("collection") != null,
                text("getlastmodified")?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() } ?: 0,
                text("getetag").orEmpty(), text("getcontentlength")?.toLongOrNull() ?: 0)
        }
    }

    /** Nextcloud Kochbuch legt jedes Rezept als "recipe.json" in einen eigenen Ordner. */
    private fun Item.file(top: String = "") = CloudFile(path, Sync.fileName(name, path.substringBeforeLast('/', "").substringAfterLast('/')), "", modified, version,
        path.substringBeforeLast('/', "").removePrefix(top).trim('/'), size)

    /** Unterordner, ohne versteckte */
    fun folders(path: String): List<CloudFile> = list(path, true).filter { it.isFolder && !it.isHidden }.map { CloudFile(it.path, it.name, "") }

    fun createFolder(path: String) { net.send("MKCOL", address(path, true)) }

    /** Der Ordner, mit dem die Auswahl beginnt. Bei mailbox.org liegt die eigene Ablage zwei Ebenen tief: "Userstore/Vorname Nachname". */
    fun home(): String = if (folders("").none { it.id == USERS }) "" else folders(USERS).singleOrNull()?.id ?: USERS

    override fun files(folder: String): List<CloudFile> {
        var level = list(folder, true)
        val files = mutableListOf<Item>()
        repeat(Sync.DEPTH) { depth ->
            files += level.filter { !it.isFolder && !it.isHidden }
            val folders = level.filter { it.isFolder && !it.isHidden && !Sync.isArchive(it.name) }
            // Ein einzelner gesperrter Ordner hält die übrigen nicht auf, ein Ausfall des Servers schon: Sonst sähe es aus, als wären Dateien gelöscht.
            level = if (depth == Sync.DEPTH - 1) emptyList() else folders.parallel { f ->
                try { list(f.path, true) } catch (e: HttpException) { if (e.status == 403 || e.status == 404) emptyList() else throw e }
            }.flatten()
        }
        return files.map { it.file(folder) }.filter { it.isPicture || it.name.substringAfterLast('.', "").lowercase() in Sync.types && it.size <= BIGGEST }
    }

    override fun download(file: CloudFile, extension: String): ByteArray = net.send("GET", address(file.id)).bytes

    private fun find(path: String): CloudFile? = try { list(path, false).firstOrNull()?.file() } catch (e: HttpException) { if (e.status == 404) null else throw e }

    /** Legt eine Datei an, ohne je eine vorhandene zu überschreiben. */
    override fun uploadNew(name: String, mime: String, bytes: ByteArray, folder: String): CloudFile {
        for (n in 1..50) {
            val path = (if (folder.isEmpty()) "" else "$folder/") + if (n == 1) name else "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.')}"
            if (find(path) != null) continue
            try { return put(path, mime, bytes, null) } catch (e: HttpException) { if (e.status != 412) throw e }
        }
        throw IOException("Der Name „$name“ ist auf dem Server schon vergeben.")
    }

    override fun current(file: CloudFile): CloudFile? = find(file.id)

    override fun uploadTo(file: CloudFile, mime: String, bytes: ByteArray): CloudFile = put(file.id, mime, bytes, file)

    /**
     * [known]: Stand, den die Datei dort haben muss, null für eine neue. Die App sieht immer selbst nach, denn manche Server übergehen die Bedingung,
     * andere lehnen auch eine erfüllte ab. Beachtet der Server sie, fällt auch auf, was in dem Augenblick dazwischen geschieht.
     */
    private fun put(path: String, mime: String, bytes: ByteArray, known: CloudFile?): CloudFile {
        if (known != null && !known.isSame(find(path))) throw HttpException(412, "")
        val type = mapOf("Content-Type" to mime)
        // Open-Xchange schreibt seine Kennung ohne Anführungszeichen, erwartet sie hier aber wie üblich mit. "W/" gilt für Bedingungen nicht.
        val condition = if (known == null) "If-None-Match" to "*" else known.version.takeIf { it.isNotEmpty() && !it.startsWith("W/") }?.let { "If-Match" to if (it.startsWith("\"")) it else "\"$it\"" }
        try {
            net.send("PUT", address(path), type + listOfNotNull(condition), bytes)
        } catch (e: HttpException) {
            if (e.status != 412 || condition == null || find(path).let { if (known == null) it != null else !known.isSame(it) }) throw e
            net.send("PUT", address(path), type, bytes)
        }
        return find(path) ?: throw IOException("Die Datei ist nicht auf dem Server angekommen.")
    }

    override fun trash(file: CloudFile) { net.send("DELETE", address(file.id)) }

    private fun inside(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"

    /** Groß- und Kleinschreibung zählt nicht, sonst stünden „Bilder“ und „bilder“ nebeneinander. */
    private fun child(folder: String, name: String): String? = list(folder, true).firstOrNull { it.isFolder && Sync.isSameName(it.name, name) }?.path

    override fun subfolder(root: String, path: String): String = path.split('/').filter { it.isNotEmpty() }.fold(root) { folder, name -> child(folder, name) ?: inside(folder, name).also { createFolder(it) } }

    private fun move(from: String, to: String, folder: Boolean) {
        net.send("MOVE", address(from, folder), mapOf("Destination" to address(to, folder).newBuilder().username("").password("").build().toString(), "Overwrite" to "F"))
    }

    override fun rename(file: CloudFile, name: String): CloudFile {
        val to = inside(file.id.substringBeforeLast('/', ""), name)
        if (to == file.id) return file
        move(file.id, to, false)
        return (find(to) ?: throw IOException("Die Datei ist nicht auf dem Server angekommen.")).copy(path = file.path)
    }

    override fun renameFolder(root: String, path: String, name: String): Boolean {
        val old = path.split('/').fold(root as String?) { folder, part -> folder?.let { child(it, part) } } ?: return false
        val parent = old.substringBeforeLast('/', "")
        if (child(parent, name).let { it != null && it != old }) return false
        move(old, inside(parent, name), true)
        return true
    }

    /** Nextcloud und seine Verwandten rechnen Vorschaubilder selbst aus. */
    override fun preview(file: CloudFile): ByteArray? {
        val at = root.pathSegments.indexOf("remote.php")
        if (at < 0) return null
        val own = if (root.pathSegments.getOrNull(at + 1) == "dav") root.pathSegments.drop(at + 4) else root.pathSegments.drop(at + 2)
        val path = "/" + (own.filter { it.isNotEmpty() } + file.id).joinToString("/")
        val url = root.newBuilder().encodedPath("/" + root.encodedPathSegments.take(at).joinToString("") { "$it/" } + "index.php/core/preview.png").addQueryParameter("file", path)
            .addQueryParameter("x", "$PREVIEW").addQueryParameter("y", "$PREVIEW").addQueryParameter("a", "1").build()
        return net.send("GET", url).bytes
    }

    companion object {
        private const val PREVIEW = 400
        private const val USERS = "Userstore"
        /** So große Dateien sind keine Rezepte. */
        private const val BIGGEST = 30_000_000L
        private val QUERY = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getlastmodified/><d:getetag/><d:getcontentlength/></d:prop></d:propfind>""".toByteArray()

        /** Sucht den Ordner, unter dem der Server seine Dateien anbietet. */
        fun root(net: Net, server: CloudServer, user: String): String {
            val base = server.url.toHttpUrl()
            val places = listOf(server.typed.toHttpUrl()) + listOf(listOf("remote.php", "dav", "files", user), listOf("remote.php", "webdav"), listOf("webdav"), listOf("dav"), listOf("seafdav")).map { parts ->
                base.newBuilder().apply { parts.forEach { addPathSegment(it) } }.build()
            }
            for (place in places) try {
                val root = if (place.pathSegments.last().isEmpty()) place else place.newBuilder().addPathSegment("").build()
                val answer = net.send("PROPFIND", root, mapOf("Depth" to "0", "Content-Type" to "application/xml; charset=utf-8"), QUERY)
                if (runCatching { xml(answer.bytes).tag == "multistatus" }.getOrDefault(false)) return answer.url.toString()
            } catch (e: HttpException) {
                // Weitere Versuche mit einem falschen Passwort würden den Zugang womöglich sperren.
                if (e.status == 401) throw e
            }
            throw IOException("Unter dieser Adresse bietet der Server keine Dateien an (WebDAV).")
        }
    }
}

/** Was unter einer Adresse zu finden ist; [product] nennen Nextcloud und seine Verwandten. */
data class CloudServer(val url: String, val typed: String, val product: String?) {
    companion object {
        /** mailbox.org bietet Dateien unter einer eigenen Adresse an, die sich nicht erraten lässt. */
        val mailbox = CloudServer("https://dav.mailbox.org/", "https://dav.mailbox.org/servlet/webdav.infostore/", "mailbox.org")
        private val mailboxHost = Regex("(?:^|[@/.])mailbox\\.org(?=[:/]|$)", RegexOption.IGNORE_CASE)

        private val inside = Regex("""/(?:index\.php|remote\.php|status\.php|apps|login|settings|s|f)(?:/.*)?$""")

        internal fun isMailbox(input: String) = mailboxHost.containsMatchIn(input.trim())

        /** Mögliche Adressen zu dem, was jemand eintippt oder aus dem Browser kopiert */
        fun addresses(input: String): List<HttpUrl> {
            val text = input.trim().substringBefore('?').substringBefore('#')
            val bare = text.replace(rx("^https?://", RegexOption.IGNORE_CASE), "")
            // Unverschlüsselt nur als zweite Wahl; ob das Ziel wirklich im Heimnetz steht, prüft die Verbindung.
            return (if (text.startsWith("https:", true)) listOf("https") else listOf("https", "http")).mapNotNull { "$it://$bare".toHttpUrlOrNull() }
        }

        fun find(input: String, trusted: String? = null): CloudServer {
            if (isMailbox(input)) return mailbox.copy(typed = addresses(input).firstOrNull { it.encodedPath.startsWith("/servlet/webdav") }?.toString() ?: mailbox.typed)
            val net = Net(trusted = trusted)
            var problem: IOException? = null
            for (typed in addresses(input).ifEmpty { throw IOException("Das ist keine Adresse. Beispiel: cloud.beispiel.de") }) {
                var failed: IOException? = null
                val base = typed.newBuilder().encodedPath(typed.encodedPath.replace(inside, "").trimEnd('/') + "/").build()
                for (place in listOf("") + if (base.encodedPath == "/") listOf("nextcloud/", "cloud/") else emptyList()) try {
                    val answer = net.send("GET", base.resolve(place + "status.php")!!)
                    val status = runCatching { JSONObject(answer.text) }.getOrNull()?.takeIf { it.has("installed") } ?: continue
                    if (status.optBoolean("maintenance")) throw IOException("Der Server wird gerade gewartet. Versuch es später noch einmal.")
                    return CloudServer(answer.url.resolve(".")!!.toString(), typed.toString(), status.text("productname") ?: "Nextcloud")
                } catch (e: HttpException) {
                    continue
                } catch (e: UnknownServer) {
                    throw e
                } catch (e: IOException) {
                    failed = e
                    break
                }
                if (failed == null) return CloudServer(base.toString(), typed.toString(), null)
                if (problem == null || typed.isHttps) problem = failed
            }
            throw problem ?: IOException("Unter dieser Adresse antwortet kein Server.")
        }
    }
}

/** Anmeldung bei Nextcloud im Browser: Die App sieht das Passwort nie und bekommt ein eigenes, das sich dort jederzeit widerrufen lässt. */
object Nextcloud {
    /** Offene Anmeldung: [page] zeigt der Browser, unter [endpoint] fragt die App nach, ob sie erlaubt wurde. */
    data class Pending(val server: String, val page: String, val endpoint: String, val token: String)

    /** Null, wenn der Server diese Art der Anmeldung nicht kennt. [name] steht bei Nextcloud in der Liste der verbundenen Geräte. */
    fun start(net: Net, server: String, name: String): Pending? {
        val base = server.toHttpUrl()
        val answer = try { net.send("POST", base.resolve("index.php/login/v2")!!, mapOf("User-Agent" to name)) } catch (e: HttpException) { return null }
        val json = runCatching { JSONObject(answer.text) }.getOrNull() ?: return null
        val poll = json.obj("poll")
        return Pending(server, sameWay(json.text("login") ?: return null, base), sameWay(poll.text("endpoint") ?: return null, base), poll.text("token") ?: return null)
    }

    /** Hinter einem Vermittler hält sich ein Server oft für unverschlüsselt erreichbar; dann gilt die Adresse, die funktioniert hat. */
    private fun sameWay(address: String, server: HttpUrl): String =
        address.toHttpUrl().let { a -> if (a.host == server.host && !a.isHttps && server.isHttps) a.newBuilder().scheme("https").port(server.port).build() else a }.toString()

    /** Server und Zugang, sobald der Nutzer im Browser zugestimmt hat; vorher null */
    fun poll(net: Net, pending: Pending): Pair<String, Login>? {
        val answer = try {
            net.send("POST", pending.endpoint.toHttpUrl(), mapOf("Content-Type" to "application/x-www-form-urlencoded"), "token=${pending.token.enc()}".toByteArray())
        } catch (e: HttpException) { if (e.status == 404) return null else throw e }
        val json = JSONObject(answer.text)
        val server = json.text("server")?.let { sameWay(it, pending.server.toHttpUrl()).trimEnd('/') + "/" }?.toHttpUrlOrNull()
        return (server?.toString() ?: pending.server) to Login(json.getString("loginName"), json.getString("appPassword"))
    }

    private val ocs = mapOf("OCS-APIRequest" to "true", "Accept" to "application/json")

    /** Der Ordner mit den Dateien des Nutzers; der Name zum Anmelden kann ein anderer sein, etwa die E-Mail-Adresse. */
    fun files(net: Net, server: String): String {
        val base = server.toHttpUrl()
        val id = runCatching { JSONObject(net.send("GET", base.resolve("ocs/v2.php/cloud/user?format=json")!!, ocs).text).obj("ocs").obj("data").text("id") }.getOrNull()
        return (if (id == null) base.resolve("remote.php/webdav/")!! else base.newBuilder().addPathSegments("remote.php/dav/files").addPathSegment(id).addPathSegment("").build()).toString()
    }

    /** Macht das Passwort der App ungültig. */
    fun revoke(net: Net, server: String) { net.send("DELETE", server.toHttpUrl().resolve("ocs/v2.php/core/apppassword")!!, ocs) }
}
