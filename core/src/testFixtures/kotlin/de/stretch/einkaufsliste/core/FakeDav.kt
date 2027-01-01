package de.stretch.einkaufsliste.core

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.TreeMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext

/** Kleiner WebDAV-Server mit den Eigenheiten echter Server. Ordner haben als Inhalt null. */
class FakeDav(private val base: String = "/dav", private val https: SSLContext? = null) {
    class Entry(val bytes: ByteArray?, var changed: Long = 1_790_000_000)

    val entries = TreeMap<String, Entry>()
    val requests = CopyOnWriteArrayList<String>()
    /** Lehnt Bedingungen auch dann ab, wenn sie erfüllt sind (wie mailbox.org laut deren Anleitung) */
    var refusesConditions = false
    /** Verweigert die Anmeldung auf einer weiterbenutzten Verbindung */
    var oneRequestPerConnection = false
    /** So viele der nächsten richtigen Anmeldungen lehnt der Server trotzdem ab */
    val hiccups = AtomicInteger()
    /** Kennungen ohne Anführungszeichen (wie Open-Xchange) */
    var bareTags = false
    var digest = false
    /** Nicht jeder Server kann umbenennen. */
    var canMove = true
    var password = "geheim"
    /** Weitere Adressen: Methode, Pfad und Inhalt der Anfrage → Status und Antwort */
    var extra: (String, String, String) -> Pair<Int, String>? = { _, _, _ -> null }
    private val ports = CopyOnWriteArrayList<Int>()
    private val pool = Executors.newCachedThreadPool()
    private val server: HttpServer = (if (https == null) HttpServer.create() else HttpsServer.create().apply { httpsConfigurator = HttpsConfigurator(https) }).apply {
        bind(InetSocketAddress("127.0.0.1", 0), 0)
        executor = pool
        createContext("/") { x -> x.use { try { answer(it) } catch (e: Exception) { it.sendResponseHeaders(500, -1) } } }
        start()
    }
    val url = "${if (https == null) "http" else "https"}://127.0.0.1:${server.address.port}"

    fun stop() { server.stop(0); pool.shutdownNow() }
    fun folder(path: String) = apply { entries[path] = Entry(null) }
    fun file(path: String, bytes: ByteArray, changed: Long = 1_790_000_000) = apply { entries[path] = Entry(bytes, changed) }
    fun file(path: String, text: String, changed: Long = 1_790_000_000) = apply { entries[path] = Entry(text.toByteArray(), changed) }
    private fun tag(e: Entry) = "${e.bytes.contentHashCode()}-${e.changed}".let { if (bareTags) it else "\"$it\"" }

    private fun allowed(x: HttpExchange): Boolean {
        val used = x.remoteAddress.port in ports
        ports += x.remoteAddress.port
        val sent = x.requestHeaders.getFirst("Authorization")
        fun md5(t: String) = MessageDigest.getInstance("MD5").digest(t.toByteArray()).joinToString("") { "%02x".format(it) }
        val right = if (!digest) sent == "Basic " + Base64.getEncoder().encodeToString("ich:$password".toByteArray())
            else sent?.startsWith("Digest ") == true && Regex("""(\w+)="?([^",]+)"?""").findAll(sent).associate { it.groupValues[1] to it.groupValues[2] }.let { d ->
                d["response"] == md5("${md5("ich:Test:$password")}:${d["nonce"]}:${d["nc"]}:${d["cnonce"]}:auth:${md5("${x.requestMethod}:${x.requestURI}")}")
            }
        if (right && !(oneRequestPerConnection && used) && hiccups.getAndUpdate { maxOf(it - 1, 0) } == 0) return true
        x.responseHeaders.add("WWW-Authenticate", if (digest) """Digest realm="Test", nonce="abc", qop="auth", algorithm=MD5""" else """Basic realm="Test"""")
        return false
    }

    private fun answer(x: HttpExchange) {
        val path = URLDecoder.decode(x.requestURI.rawPath.replace("+", "%2B"), "UTF-8")
        val body = x.requestBody.readBytes()
        requests += "${x.requestMethod} $path"
        fun send(status: Int, bytes: ByteArray = ByteArray(0)) { x.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong()); if (bytes.isNotEmpty()) x.responseBody.write(bytes) }
        extra(x.requestMethod, path, body.decodeToString())?.let { (status, text) -> return send(status, text.toByteArray()) }
        if (!path.startsWith(base)) return send(404)
        if (!allowed(x)) return send(401)
        val key = path.removePrefix(base).trim('/')
        val entry = if (key.isEmpty()) Entry(null) else entries[key]
        when (x.requestMethod) {
            "PROPFIND" -> {
                if (entry == null) return send(404)
                val children = if (x.requestHeaders.getFirst("Depth") == "1") entries.filterKeys { it.substringBeforeLast('/', "") == key && it.isNotEmpty() } else emptyMap()
                val all = mapOf(key to entry) + children
                send(207, all.entries.joinToString("", """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">""", "</D:multistatus>") { (k, e) ->
                    val href = "$base/$k".split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + if (e.bytes == null && k.isNotEmpty()) "/" else ""
                    val time = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochSecond(e.changed).atOffset(ZoneOffset.UTC))
                    "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype>${if (e.bytes == null) "<D:collection/>" else ""}</D:resourcetype>" +
                        "<D:getlastmodified>$time</D:getlastmodified>${if (e.bytes == null) "" else "<D:getetag>${tag(e).replace("\"", "&quot;")}</D:getetag><D:getcontentlength>${e.bytes.size}</D:getcontentlength>"}" +
                        "</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
                }.toByteArray())
            }
            "GET" -> if (entry?.bytes == null) send(404) else send(200, entry.bytes)
            "PUT" -> {
                val match = x.requestHeaders.getFirst("If-Match")
                val none = x.requestHeaders.getFirst("If-None-Match")
                if ((refusesConditions && (match ?: none) != null) || (match != null && match != entry?.let { tag(it) }) || (none != null && entry != null)) return send(412)
                entries[key] = Entry(body, (entry?.changed ?: 1_790_000_000) + 1)
                send(if (entry == null) 201 else 204)
            }
            "DELETE" -> if (entries.remove(key) == null) send(404) else { entries.keys.removeAll { it.startsWith("$key/") }; send(204) }
            "MOVE" -> {
                val target = URLDecoder.decode(java.net.URI(x.requestHeaders.getFirst("Destination")).rawPath.replace("+", "%2B"), "UTF-8").removePrefix(base).trim('/')
                if (entry == null) return send(404)
                if (!canMove) return send(405)
                if (target in entries) return send(412)
                entries.filterKeys { it == key || it.startsWith("$key/") }.toList().forEach { (k, e) -> entries.remove(k); entries[target + k.removePrefix(key)] = e }
                send(201)
            }
            "MKCOL" -> { entries[key] = Entry(null); send(201) }
            else -> send(405)
        }
    }
}
