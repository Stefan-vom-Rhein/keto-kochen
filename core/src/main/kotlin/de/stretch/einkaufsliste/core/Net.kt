package de.stretch.einkaufsliste.core

import okhttp3.Challenge
import okhttp3.Credentials
import okhttp3.Headers
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class Login(val user: String, val password: String)

/** Der Server weist sich mit einem Zertifikat aus, das keine anerkannte Stelle für diese Adresse bestätigt, etwa einem selbst ausgestellten. */
class UnknownServer(val host: String, val certificate: X509Certificate) : IOException("Das Zertifikat von $host ist nicht bestätigt.") {
    val fingerprint get() = fingerprint(certificate)
}

/** SHA-256 eines Zertifikats, so geschrieben wie im Browser */
fun fingerprint(certificate: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

/** Antwort eines Servers; [url] ist die Adresse nach allen Weiterleitungen. */
class Answer(val url: HttpUrl, val bytes: ByteArray, private val headers: Headers) {
    val text get() = bytes.decodeToString()
    fun header(name: String): String? = headers[name]
}

/**
 * Verbindung zu eigenen Servern und zu Agenten. Unverschlüsselt spricht sie nur mit Geräten im Heimnetz.
 * [trusted]: Fingerabdruck eines Zertifikats, das der Nutzer selbst bestätigt hat.
 */
class Net(private val login: Login? = null, private val trusted: String? = null, seconds: Long = 30) {
    /** Zuletzt abgelehntes Zertifikat; der Grund steckt je nach Android-Version verschieden tief in der Ausnahme. */
    @Volatile private var refused: X509Certificate? = null
    @Volatile private var basic = false
    /** Manche Server verweigern die Anmeldung auf einer Verbindung, die schon einmal benutzt wurde; dann bekommt jede Anfrage eine neue. */
    @Volatile private var fresh = false

    private val trust = object : X509TrustManager {
        override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = try {
            system.checkServerTrusted(chain, type)
        } catch (e: CertificateException) {
            if (fingerprint(chain[0]) != trusted) { refused = chain[0]; throw e } else Unit
        }
        override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = system.checkClientTrusted(chain, type)
        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
    }

    private val client = shared.newBuilder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(seconds, TimeUnit.SECONDS).writeTimeout(seconds, TimeUnit.SECONDS)
        .sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trust), null) }.socketFactory, trust)
        .hostnameVerifier(HostnameVerifier { host, session ->
            shared.hostnameVerifier.verify(host, session) || (session.peerCertificates[0] as X509Certificate).let { c -> (fingerprint(c) == trusted).also { if (!it) refused = c } }
        })
        .proxySelector(direct)
        .addNetworkInterceptor { chain ->
            // Die Verbindung steht, gesendet ist noch nichts: Erst jetzt ist sicher, wohin ein Name wirklich führt.
            if (!chain.request().isHttps && !isHome(chain.connection()!!.socket().inetAddress)) throw IOException("Unverschlüsselt (http) geht nur im Heimnetz. Der Server braucht eine Adresse mit https.")
            chain.proceed(chain.request())
        }.build()

    /** Schickt eine Anfrage; Weiterleitungen folgt sie nur beim Lesen. Alles außer 2xx ist eine [HttpException]. */
    fun send(method: String, url: HttpUrl, headers: Map<String, String> = emptyMap(), body: ByteArray? = null): Answer {
        var to = url
        repeat(5) {
            val own = login?.takeIf { to.host == url.host && (to.isHttps || !url.isHttps) }
            var next: HttpUrl? = null
            fun exchange(authorization: String?): Pair<Answer?, List<Challenge>> {
                val content = (body ?: ByteArray(0).takeIf { method == "POST" || method == "PUT" })?.toRequestBody()
                val more = listOfNotNull(authorization?.let { "Authorization" to it }, ("Connection" to "close").takeIf { fresh })
                val request = Request.Builder().url(to).headers((headers + more).toHeaders()).method(method, content).build()
                refused = null
                val response = try { client.newCall(request).execute() } catch (e: SSLException) { refused?.let { throw UnknownServer(to.host, it) }; throw e }
                return response.use { r ->
                    val bytes = r.body.bytes()
                    next = if (r.code in setOf(301, 302, 303, 307, 308) && (method == "GET" || method == "PROPFIND")) r.header("Location")?.let { to.resolve(it) } else null
                    when {
                        r.isSuccessful || next != null -> Answer(to, bytes, r.headers) to emptyList()
                        r.code == 401 && own != null -> null to r.challenges()
                        else -> throw HttpException(r.code, bytes.decodeToString())
                    }
                }
            }
            val password = own?.let { Credentials.basic(it.user, it.password, Charsets.UTF_8) }
            var (answer, challenges) = exchange(password?.takeIf { basic })
            if (answer == null && !basic) {
                val digest = challenges.firstNotNullOfOrNull { c -> if (c.scheme.equals("Digest", true)) digest(c, own!!, method, to) else null }
                    ?.takeUnless { to.isHttps && challenges.any { c -> c.scheme.equals("Basic", true) } }
                basic = digest == null
                answer = exchange(digest ?: password).first
            }
            if (answer == null && basic && !fresh) {
                fresh = true
                client.connectionPool.evictAll()
                answer = exchange(password).first
                if (answer == null) fresh = false
            }
            if (answer == null) throw HttpException(401, "")
            to = next ?: return answer
            if (url.isHttps && !to.isHttps) throw IOException("Der Server leitet auf eine unverschlüsselte Adresse um.")
        }
        throw IOException("Der Server leitet immer wieder um.")
    }

    companion object {
        /** Gemeinsam für alle, damit offene Verbindungen weiterbenutzt werden */
        private val shared by lazy { OkHttpClient() }
        private val system: X509TrustManager by lazy {
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().first()
        }

        /** Unverschlüsselt nie über einen Proxy, sonst wäre nicht zu erkennen, wohin es geht. */
        private val direct = object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = if (uri.scheme == "http") listOf(Proxy.NO_PROXY) else getDefault()?.select(uri) ?: listOf(Proxy.NO_PROXY)
            override fun connectFailed(uri: URI, address: SocketAddress, e: IOException) { getDefault()?.connectFailed(uri, address, e) }
        }

        /** Dieses Gerät, das Heimnetz oder ein VPN wie WireGuard und Tailscale */
        fun isHome(address: InetAddress): Boolean = address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress || address.address.let { b ->
            if (b.size == 4) b[0].toInt() == 100 && (b[1].toInt() and 0xC0) == 0x40 else (b[0].toInt() and 0xFE) == 0xFC
        }

        /** Anmeldung, bei der das Passwort nicht mitgeschickt wird (RFC 7616); manche älteren Server verlangen sie. */
        private fun digest(challenge: Challenge, login: Login, method: String, url: HttpUrl): String? {
            val given = challenge.authParams
            val algorithm = given["algorithm"] ?: "MD5"
            val hash = MessageDigest.getInstance(if (algorithm.startsWith("SHA-256", true)) "SHA-256" else if (algorithm.startsWith("MD5", true)) "MD5" else return null)
            fun h(text: String) = hash.digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
            val nonce = given["nonce"] ?: return null
            val own = UUID.randomUUID().toString().replace("-", "")
            val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
            val user = h("${login.user}:${given["realm"].orEmpty()}:${login.password}").let { if (algorithm.endsWith("-sess", true)) h("$it:$nonce:$own") else it }
            val simple = given["qop"]?.split(',')?.none { it.trim() == "auth" } ?: true
            val proof = h(if (simple) "$user:$nonce:${h("$method:$path")}" else "$user:$nonce:00000001:$own:auth:${h("$method:$path")}")
            fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            return "Digest username=${quoted(login.user)}, realm=${quoted(given["realm"].orEmpty())}, nonce=${quoted(nonce)}, uri=${quoted(path)}, response=\"$proof\"" +
                (given["algorithm"]?.let { ", algorithm=$it" } ?: "") + (given["opaque"]?.let { ", opaque=${quoted(it)}" } ?: "") + if (simple) "" else ", qop=auth, nc=00000001, cnonce=\"$own\""
        }
    }
}

/** Fragt vieles gleichzeitig ab, aber nicht mehr auf einmal, als ein Server gern beantwortet. Der erste Fehler beendet alles. */
fun <A, B> Collection<A>.parallel(threads: Int = 6, block: (A) -> B): List<B> {
    if (size < 2) return map(block)
    val pool = Executors.newFixedThreadPool(minOf(size, threads))
    try {
        return map<A, Future<B>> { pool.submit<B> { block(it) } }.map { try { it.get() } catch (e: ExecutionException) { throw e.cause ?: e } }
    } finally {
        pool.shutdownNow()
    }
}
