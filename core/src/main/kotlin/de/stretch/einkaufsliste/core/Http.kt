package de.stretch.einkaufsliste.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

open class HttpException(val status: Int, val body: String) : IOException("HTTP $status")

/** Der Server nimmt Benutzername und Passwort nicht an, auch nicht auf einer eigenen Verbindung. Ob das Passwort falsch ist, sagt er damit nicht. */
class LoginRefused : HttpException(401, "")

class HttpResponse(val bytes: ByteArray, private val headers: Map<String, List<String>>) {
    val body: String by lazy { bytes.toString(Charsets.UTF_8) }

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
}

internal fun String.enc(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

fun http(method: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null): HttpResponse =
    httpBytes(method, url, headers, body?.toByteArray())

fun httpBytes(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        // HttpURLConnection kennt PATCH nicht; Google-APIs akzeptieren die Kopfzeile stattdessen.
        if (method == "PATCH") {
            connection.requestMethod = "POST"
            connection.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        } else connection.requestMethod = method
        headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
        if (body != null) {
            connection.doOutput = true
            if (headers.keys.none { it.equals("Content-Type", true) })
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connection.outputStream.use { it.write(body) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
        if (status !in 200..299) throw HttpException(status, bytes.toString(Charsets.UTF_8))
        return HttpResponse(bytes, connection.headerFields.filterKeys { it != null })
    } finally {
        connection.disconnect()
    }
}
