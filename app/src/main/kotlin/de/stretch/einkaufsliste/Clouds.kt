package de.stretch.einkaufsliste

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.stretch.einkaufsliste.core.Cloud
import de.stretch.einkaufsliste.core.CloudFile
import de.stretch.einkaufsliste.core.CloudServer
import de.stretch.einkaufsliste.core.Dav
import de.stretch.einkaufsliste.core.GoogleDocs
import de.stretch.einkaufsliste.core.HttpException
import de.stretch.einkaufsliste.core.Login
import de.stretch.einkaufsliste.core.Net
import de.stretch.einkaufsliste.core.Nextcloud
import de.stretch.einkaufsliste.core.Recipe
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.UnknownServer
import de.stretch.einkaufsliste.core.parallel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Zugang zu einer Cloud samt gewähltem Ordner. Bei Google hat die App weder Adresse noch Passwort, dort ist [folder] eine Kennung, sonst ein Pfad unterhalb von [root].
 * [server] steht nur da, wenn die App ein eigenes Passwort bekommen hat; beim Trennen meldet sie es wieder ab.
 * [trusted]: Fingerabdruck eines Zertifikats, das der Nutzer bestätigt hat
 */
data class CloudAccount(
    val product: String? = null, val root: String = "", val login: Login = Login("", ""), val trusted: String? = null, val server: String? = null,
    val folder: String? = null, val folderName: String? = null,
) {
    val host: String get() = URI(root).host.orEmpty()

    fun toJson(): JSONObject = JSONObject().put("name", product).put("adresse", root).put("benutzer", login.user).put("passwort", login.password)
        .put("zertifikat", trusted).put("server", server).put("ordner", folder).put("ordner_name", folderName)

    companion object {
        fun fromJson(json: JSONObject): CloudAccount {
            fun text(key: String) = if (json.isNull(key)) null else json.getString(key)
            return CloudAccount(text("name"), json.getString("adresse"), Login(json.getString("benutzer"), json.getString("passwort")), text("zertifikat"), text("server"), text("ordner"), text("ordner_name"))
        }
    }
}

/** Laufende Anmeldung bei einem eigenen Server: erst die Adresse, dann die Zustimmung im Browser ([pending]) oder Benutzer und Passwort. */
data class CloudLogin(
    val source: Source,
    val address: String = "",
    val server: CloudServer? = null,
    val pending: Nextcloud.Pending? = null,
    val trusted: String? = null,
    /** Der Server weist sich mit einem Zertifikat aus, das der Nutzer erst bestätigen muss. */
    val unknown: UnknownServer? = null,
    /** Was beim letzten Versuch schiefging */
    val problem: String? = null,
) {
    /** Während der Nutzer im Browser zustimmt, darf Android die App beenden. */
    fun save(): ArrayList<String>? = pending?.let { p -> arrayListOf(source.name, address, server!!.url, server.typed, server.product.orEmpty(), p.server, p.page, p.endpoint, p.token, trusted.orEmpty()) }

    companion object {
        fun load(saved: List<String>): CloudLogin? = saved.takeIf { it.size == 10 }?.let { s ->
            CloudLogin(Source.valueOf(s[0]), s[1], CloudServer(s[2], s[3], s[4].ifEmpty { null }), Nextcloud.Pending(s[5], s[6], s[7], s[8]), s[9].ifEmpty { null })
        }
    }
}

/** Auswahl eines Ordners in der Cloud. Bei Google stehen alle in einer Liste, sonst geht es Ebene für Ebene; [path] ist dann der offene. */
data class Browsing(val source: Source, val path: String?, val folders: List<CloudFile>)

/** So heißt ein Rezept, solange sein Inhalt nicht gelesen ist. */
fun CloudFile.title() = if (isDoc) name else name.substringBeforeLast('.').replace('_', ' ')
val CloudFile.isText get() = name.substringAfterLast('.').lowercase() in setOf("md", "txt")

/** Die verbundenen Clouds: Zugänge, gewählte Ordner und was darin zuletzt lag. */
class Clouds(private val store: Store, private val local: LocalRecipes, private val google: suspend () -> GoogleDocs) {
    /** Dateien eines Ordners mit ihrem Inhalt; was sich nicht lesen ließ, fehlt in [read]. */
    private class Content(val files: List<CloudFile>, val read: Map<String, RecipeFile>, val pictures: List<CloudFile>)

    private var accounts by mutableStateOf(sources.filter { it.isCloud }.mapNotNull { s -> store.account(s)?.let { s to it } }.toMap())
    private var contents by mutableStateOf(emptyMap<Source, Content>())
    /** Je Zugang einer, denn er merkt sich, wie der Server angemeldet werden will. */
    private val servers = ConcurrentHashMap<CloudAccount, Dav>()

    operator fun get(source: Source): CloudAccount? = accounts[source]
    /** Ohne gewählten Ordner bleibt außen vor, was sonst noch in der Cloud liegt. */
    val connected: List<Source> get() = sources.filter { accounts[it]?.folder != null }
    fun files(source: Source): List<CloudFile> = contents[source]?.files.orEmpty()
    /** Dazu die Fotos */
    fun all(source: Source): List<CloudFile> = contents[source]?.let { it.files + it.pictures }.orEmpty()
    fun recipes(source: Source): Map<String, RecipeFile> = contents[source]?.read.orEmpty()
    /** Aus einem Termin verlinkte Google-Dokumente liegen nicht unbedingt im gewählten Ordner. */
    fun file(ref: RecipeRef): CloudFile = files(ref.source).firstOrNull { it.id == ref.id } ?: CloudFile(ref.id, ref.title)

    fun label(source: Source): String = accounts[source]?.let { a -> when (source) { Source.NEXTCLOUD -> a.product; Source.SERVER -> a.host; else -> null } } ?: source.label
    /** Kurz, für Sätze wie "aus Drive geholt" */
    fun place(source: Source): String = if (source == Source.GOOGLE) "Drive" else label(source)

    fun keep(source: Source, account: CloudAccount?) {
        val before = accounts[source]
        accounts = if (account == null) accounts - source else accounts + (source to account)
        store.save(source, account)
        if (account != null && before?.copy(folderName = null) == account.copy(folderName = null)) return
        contents = contents - source
        store.saveTexts(source, emptyMap())
    }

    suspend fun cloud(source: Source): Cloud = if (source == Source.GOOGLE) google() else server(source)

    suspend fun <T> open(source: Source, block: (Cloud) -> T): T {
        val cloud = cloud(source)
        return withContext(Dispatchers.IO) { block(cloud) }
    }

    private fun server(source: Source): Dav {
        val account = accounts[source]?.copy(folder = null, folderName = null) ?: throw IOException("${source.label} ist nicht verbunden.")
        return servers.getOrPut(account) { Dav(Net(account.login, account.trusted, saved = true), account.root) }
    }

    /** WebDAV-Adresse des gewählten Ordners */
    fun url(source: Source): String = server(source).url(accounts[source]?.folder.orEmpty())

    suspend fun home(source: Source): String = withContext(Dispatchers.IO) { server(source).home() }
    suspend fun folders(source: Source, path: String): List<CloudFile> = withContext(Dispatchers.IO) { server(source).folders(path) }
    suspend fun createFolder(source: Source, path: String) = withContext(Dispatchers.IO) { server(source).createFolder(path) }

    /** Liest auch die Inhalte, denn erst daran sind Rezepte von Notizen zu unterscheiden. Unverändertes kommt aus dem Speicher. */
    suspend fun load(source: Source) {
        val account = accounts[source] ?: return
        val folder = account.folder ?: return
        val before = recipes(source)
        val new = open(source) { cloud ->
            val (pictures, files) = cloud.files(folder).partition { it.isPicture }
            val names = files.associateBy { it.id }
            val known = before.ifEmpty { store.loadTexts(source).mapNotNull { (id, t) -> names[id]?.let { id to RecipeFile(it.name, t.modified, RecipeParser.parse(it.title(), t.text), t.version) } }.toMap() }
            val read = files.parallel { f ->
                known[f.id]?.takeIf { it.fileName == f.name && it.modified == f.modified && it.version == f.version && (f.modified > 0 || f.version.isNotEmpty()) }
                    ?.let { return@parallel f.id to it }
                val text = try { bytes(cloud, f) } catch (e: HttpException) { if (e.status == 401) throw e else null }
                // Nicht Lesbares bleibt mit seinem Dateinamen sichtbar und wird beim nächsten Mal erneut versucht.
                text?.let { runCatching { f.id to RecipeFile(f.name, f.modified, parse(f, it), f.version) }.getOrNull() }
            }.filterNotNull().toMap()
            store.saveTexts(source, read.mapValues { (_, r) -> CloudText(r.modified, if (r.fileName.substringAfterLast('.').lowercase() in setOf("json", "html", "htm")) r.recipe.toMarkdown() else r.recipe.text, r.version) })
            Content(files, read, pictures)
        }
        // Inzwischen getrennt oder anderer Ordner
        if (accounts[source] == account) contents = contents + (source to new)
    }

    private fun bytes(cloud: Cloud, file: CloudFile): ByteArray = if (cloud is GoogleDocs && file.isDoc) cloud.read(file.id).toByteArray() else cloud.download(file)
    private fun parse(file: CloudFile, bytes: ByteArray): Recipe = if (file.isDoc) RecipeParser.parse(file.title(), bytes.decodeToString()) else local.parse(file.name, bytes)

    /** Rezept und der Stand der Datei, aus dem es gelesen ist */
    suspend fun read(ref: RecipeRef): Pair<Recipe, CloudFile> {
        val file = file(ref)
        recipes(ref.source)[ref.id]?.takeIf { it.modified >= 0 }?.let { r -> return r.recipe to file.copy(modified = r.modified, version = r.version) }
        return open(ref.source) { cloud ->
            // Den Stand vor dem Inhalt holen: Ändert sich dazwischen etwas, fällt es beim Speichern auf.
            val now = cloud.current(file)?.let { file.copy(modified = it.modified, version = it.version) } ?: file
            parse(file, bytes(cloud, file)) to now
        }
    }

    /** Beim nächsten Laden neu lesen, auch wenn der Server die Änderung noch nicht meldet */
    fun forget(id: String) {
        contents = contents.mapValues { (_, c) -> if (id in c.read) Content(c.files, c.read.mapValues { (i, r) -> if (i == id) RecipeFile(r.fileName, -1, r.recipe) else r }, c.pictures) else c }
    }

    fun keepPictures(source: Source, pictures: List<CloudFile>) {
        contents = contents.mapValues { (s, c) -> if (s == source) Content(c.files, c.read, pictures) else c }
    }

    fun remove(ref: RecipeRef) {
        contents = contents.mapValues { (s, c) -> if (s == ref.source) Content(c.files.filter { it.id != ref.id }, c.read - ref.id, c.pictures) else c }
    }
}
