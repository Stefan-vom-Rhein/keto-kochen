package de.stretch.einkaufsliste.core

import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DavTest {
    private val servers = mutableListOf<FakeDav>()
    private fun fake(base: String = "/dav", https: SSLContext? = null) = FakeDav(base, https).also { servers += it }
    private fun FakeDav.open(password: String = "geheim") = Net(Login("ich", password)).let { net -> Dav(net, Dav.root(net, CloudServer.find("$url/dav"), "ich")) }

    @AfterTest fun stop() = servers.forEach { it.stop() }

    @Test fun dateien() {
        val server = fake().folder("Rezepte").file("Rezepte/Käse Spätzle.md", "alt").file("Rezepte/Foto.jpg", "x").file("Rezepte/.versteckt.md", "x").file("Notiz.md", "x")
            .folder("Rezepte/Keto").file("Rezepte/Keto/50% Brot + mehr.md", "Brot").folder("Rezepte/Alte Versionen").file("Rezepte/Alte Versionen/Käse Spätzle.md", "uralt")
            .folder("Rezepte/Keto/Lachs").file("Rezepte/Keto/Lachs/recipe.json", "{}")
        val dav = server.open()
        assertEquals("", dav.home())
        assertEquals(listOf("Rezepte"), dav.folders("").map { it.name })
        val files = dav.documents("Rezepte")
        assertEquals(setOf("Käse Spätzle.md", "50% Brot + mehr.md", "Lachs.json"), files.map { it.name }.toSet())
        assertEquals("Brot", dav.download(files.first { it.name.startsWith("50") }).decodeToString())

        val spaetzle = files.first { it.name == "Käse Spätzle.md" }
        assertEquals(1_790_000_000_000, spaetzle.modified)
        val new = dav.uploadTo(spaetzle, "text/markdown", "neu".toByteArray())
        assertEquals("neu", dav.download(new).decodeToString())
        // Der alte Stand gilt nicht mehr: Jemand anderes hat inzwischen gespeichert.
        assertEquals(412, assertFailsWith<HttpException> { dav.uploadTo(spaetzle, "text/markdown", "noch neuer".toByteArray()) }.status)

        assertEquals("Rezepte/Curry.md", dav.uploadNew("Curry.md", "text/markdown", "1".toByteArray(), "Rezepte").id)
        assertEquals("Rezepte/Curry (2).md", dav.uploadNew("Curry.md", "text/markdown", "2".toByteArray(), "Rezepte").id)
        dav.trash(new)
        assertFalse("Rezepte/Käse Spätzle.md" in server.entries)
        dav.createFolder("Rezepte/Süßes & mehr")
        assertTrue("Rezepte/Süßes & mehr" in server.entries)
        // Nach der ersten Anfrage meldet sich die App gleich mit an.
        assertEquals(1, server.requests.indexOfFirst { it == "PROPFIND /dav/" }.let { i -> server.requests.drop(i).takeWhile { it == "PROPFIND /dav/" }.size } - 3)
    }

    @Test fun mailboxOrg() {
        val server = fake("/servlet/webdav.infostore").folder("Userstore").folder("Userstore/Vorname Nachname").folder("Userstore/Vorname Nachname/Rezepte").folder("Public Files")
        server.refusesConditions = true
        server.oneRequestPerConnection = true
        val net = Net(Login("ich", "geheim"))
        val dav = Dav(net, Dav.root(net, CloudServer("${server.url}/", "${server.url}/servlet/webdav.infostore/", "mailbox.org"), "ich"))
        assertEquals("Userstore/Vorname Nachname", dav.home())
        val folder = "Userstore/Vorname Nachname/Rezepte"
        val first = dav.uploadNew("Curry.md", "text/markdown", "1".toByteArray(), folder)
        assertEquals("$folder/Curry.md", first.id)
        val second = dav.uploadTo(first, "text/markdown", "2".toByteArray())
        assertEquals("2", dav.download(second).decodeToString())
        // Auch ohne die Hilfe des Servers überschreibt die App keinen fremden Stand.
        assertEquals(412, assertFailsWith<HttpException> { dav.uploadTo(first, "text/markdown", "3".toByteArray()) }.status)
        assertEquals("2", server.entries.getValue("$folder/Curry.md").bytes!!.decodeToString())

        for (typed in listOf("mailbox.org", "https://mailbox.org/", "name@mailbox.org", "office.mailbox.org", "https://dav.mailbox.org/servlet/webdav.infostore/")) assertEquals(CloudServer.mailbox, CloudServer.find(typed), typed)
        assertEquals("https://dav.mailbox.org/servlet/webdav.infostore/Userstore/Vorname%20Nachname/", CloudServer.find("dav.mailbox.org/servlet/webdav.infostore/Userstore/Vorname Nachname/").typed)
        for (typed in listOf("meinmailbox.org", "mailbox.org.example.com", "cloud.example.com/mailbox.org.html")) assertFalse(CloudServer.isMailbox(typed), typed)
    }

    /** Der persönliche Ordner heißt wie sein Besitzer. Wer bei mailbox.org keinen Namen angegeben hat, heißt vielleicht ".. ..", und ein Punkt am Anfang versteckt sonst einen Ordner. */
    @Test fun mailboxOhneNamen() {
        val server = fake("/servlet/webdav.infostore").folder("Gelöschte Dateien").folder("Public infostore").folder(".intern").folder("Userstore").folder("Userstore/.. ..").folder("Userstore/.. ../Fotos").folder("Userstore/.. ../.versteckt")
        // In "Userstore" selbst darf niemand etwas anlegen.
        server.extra = { method, path, _ -> if (method == "MKCOL" && path.trimEnd('/').endsWith("Userstore/Rezepte")) 403 to "" else null }
        val net = Net(Login("ich", "geheim"))
        val dav = Dav(net, "${server.url}/servlet/webdav.infostore/")
        assertEquals("Userstore/.. ..", dav.home())
        assertEquals(listOf("Gelöschte Dateien", "Public infostore", "Userstore"), dav.folders("").map { it.name }.sorted())
        assertEquals(listOf(".. .."), dav.folders("Userstore").map { it.name })
        assertEquals(listOf("Fotos"), dav.folders(dav.home()).map { it.name })
        assertEquals(403, assertFailsWith<HttpException> { dav.createFolder("Userstore/Rezepte") }.status)
        val folder = "${dav.home()}/Rezepte"
        dav.createFolder(folder)
        assertEquals("$folder/Curry.md", dav.uploadNew("Curry.md", "text/markdown", "1".toByteArray(), folder).id)
        assertEquals("1", dav.download(dav.documents(folder).single()).decodeToString())
        assertEquals(listOf("Curry.md"), dav.documents("Userstore").map { it.name })
        assertEquals("${server.url}/servlet/webdav.infostore/Userstore/..%20../Rezepte/", dav.url(folder))
        // Auch wer die Adresse bis dorthin selbst eintippt, sieht den Ordner.
        assertEquals(listOf(".. .."), Dav(net, "${server.url}/servlet/webdav.infostore/Userstore/").folders("").map { it.name })
    }

    @Test fun anmeldung() {
        val server = fake().folder("Rezepte")
        // Ein falsches Passwort wird nicht an weiteren Adressen ausprobiert.
        val net = Net(Login("ich", "falsch"))
        assertEquals(401, assertFailsWith<HttpException> { Dav.root(net, CloudServer("${server.url}/", "${server.url}/dav", null), "ich") }.status)
        assertEquals(setOf("PROPFIND /dav/"), server.requests.toSet())
        // Dasselbe, wenn es später geändert wird
        val dav = server.open()
        dav.folders("")
        server.password = "anders"
        assertEquals(401, assertFailsWith<HttpException> { dav.folders("") }.status)

        val old = fake().apply { digest = true }.folder("Rezepte")
        assertEquals(listOf("Rezepte"), old.open().folders("").map { it.name })
        assertEquals(401, assertFailsWith<HttpException> { old.open("falsch") }.status)
    }

    /** Beim Lesen fragt die App vieles gleichzeitig ab. Keine der Anfragen darf daran scheitern, dass eine andere gerade die Anmeldung klärt. */
    @Test fun gleichzeitigAnmelden() {
        repeat(15) {
            val server = fake("/servlet/webdav.infostore").folder("Rezepte")
            for (n in 1..12) server.folder("Rezepte/$n").file("Rezepte/$n/Curry $n.md", "$n")
            server.oneRequestPerConnection = true
            val dav = Dav(Net(Login("ich", "geheim")), "${server.url}/servlet/webdav.infostore/")
            assertEquals(12, dav.documents("Rezepte").parallel { dav.download(it) }.size)
            // Auch gleich nach dem Start, wenn noch keine Anfrage weiß, wie der Server angemeldet werden will
            val start = Dav(Net(Login("ich", "geheim")), "${server.url}/servlet/webdav.infostore/")
            assertEquals(12, (1..12).toList().parallel(12) { start.documents("Rezepte/$it").size }.sum())
        }
    }

    /** Mit gespeicherten Zugangsdaten führt eine einzelne Ablehnung nicht gleich zu einer Meldung. Ist das Passwort wirklich falsch, bleibt es bei wenigen Versuchen. */
    @Test fun kurzAbgelehnt() {
        val server = fake().folder("Rezepte").file("Rezepte/Curry.md", "1")
        val dav = Dav(Net(Login("ich", "geheim"), saved = true), "${server.url}/dav/")
        server.hiccups.set(2)
        assertEquals("1", dav.download(dav.documents("Rezepte").single()).decodeToString())
        server.password = "anders"
        server.requests.clear()
        assertFailsWith<LoginRefused> { dav.documents("Rezepte") }
        assertEquals(3, server.requests.size)
        assertEquals(12, (1..12).toList().parallel(12) { assertFailsWith<LoginRefused> { dav.documents("Rezepte") } }.size)
        assertEquals(15, server.requests.size)
        // Stimmt es wieder, geht es ohne neues Verbinden weiter.
        server.password = "geheim"
        assertEquals("1", dav.download(dav.documents("Rezepte").single()).decodeToString())
    }

    /** Vor dem Speichern sieht die App selbst nach, denn nicht jeder Server prüft ihre Bedingung. */
    @Test fun fremdeAenderung() {
        for (bare in listOf(true, false)) for (refuses in listOf(true, false)) {
            val server = fake().folder("Rezepte").file("Rezepte/Curry.md", "1")
            server.bareTags = bare
            server.refusesConditions = refuses
            val dav = server.open()
            val old = dav.documents("Rezepte").single()
            val new = dav.uploadTo(old, "text/markdown", "2".toByteArray())
            assertEquals(new, dav.current(old))
            assertEquals(412, assertFailsWith<HttpException> { dav.uploadTo(old, "text/markdown", "3".toByteArray()) }.status)
            assertEquals("2", server.entries.getValue("Rezepte/Curry.md").bytes!!.decodeToString())
            server.entries.remove("Rezepte/Curry.md")
            assertNull(dav.current(new))
            assertEquals(412, assertFailsWith<HttpException> { dav.uploadTo(new, "text/markdown", "3".toByteArray()) }.status)
            assertFalse("Rezepte/Curry.md" in server.entries)
        }
    }

    @Test fun nextcloud() {
        val server = fake("/remote.php/dav/files/ich@beispiel.de").folder("Rezepte")
        var allowed = false
        var revoked = false
        server.extra = { method, path, body ->
            when (path) {
                "/status.php" -> 200 to """{"installed":true,"maintenance":false,"productname":"Meine Cloud"}"""
                "/index.php/login/v2" -> 200 to """{"poll":{"token":"T","endpoint":"${server.url}/login/v2/poll"},"login":"${server.url}/login/v2/flow/abc"}"""
                "/login/v2/poll" -> if (allowed && body == "token=T") 200 to """{"server":"${server.url}","loginName":"ich","appPassword":"geheim"}""" else 404 to "[]"
                "/ocs/v2.php/cloud/user" -> 200 to """{"ocs":{"data":{"id":"ich@beispiel.de"}}}"""
                "/ocs/v2.php/core/apppassword" -> { revoked = method == "DELETE"; 200 to "{}" }
                else -> null
            }
        }
        // So kopiert man die Adresse aus dem Browser.
        val found = CloudServer.find("${server.url}/index.php/apps/files?dir=/Rezepte")
        assertEquals(CloudServer("${server.url}/", "${server.url}/index.php/apps/files", "Meine Cloud"), found)
        val pending = Nextcloud.start(Net(), found.url, "Einkaufsliste (Android)")!!
        assertEquals("${server.url}/login/v2/flow/abc", pending.page)
        assertNull(Nextcloud.poll(Net(), pending))
        allowed = true
        val (address, login) = Nextcloud.poll(Net(), pending)!!
        assertEquals(Login("ich", "geheim"), login)
        val net = Net(login)
        val root = Nextcloud.files(net, address)
        assertEquals("${server.url}/remote.php/dav/files/ich@beispiel.de/", root)
        assertEquals(listOf("Rezepte"), Dav(net, root).folders("").map { it.name })
        Nextcloud.revoke(net, address)
        assertTrue(revoked)
    }

    @Test fun eigenesZertifikat() {
        val file = File.createTempFile("schluessel", ".p12").apply { delete() }
        val tool = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "a", "-keyalg", "EC", "-dname", "CN=nas", "-validity", "30", "-storetype", "PKCS12", "-keystore", file.path, "-storepass", "geheim")
            .redirectErrorStream(true).start()
        assertEquals(0, tool.also { it.inputStream.readBytes() }.waitFor())
        val keys = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, "geheim".toCharArray()) } }
        file.delete()
        val server = fake(https = SSLContext.getInstance("TLS").apply { init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, "geheim".toCharArray()) }.keyManagers, null, null) }).folder("Rezepte")
        val unknown = assertFailsWith<UnknownServer> { CloudServer.find("${server.url}/dav") }
        assertEquals("127.0.0.1", unknown.host)
        assertEquals(95, unknown.fingerprint.length)
        val found = CloudServer.find("${server.url}/dav", unknown.fingerprint)
        val net = Net(Login("ich", "geheim"), unknown.fingerprint)
        assertEquals(listOf("Rezepte"), Dav(net, Dav.root(net, found, "ich")).folders("").map { it.name })
        // Ein anderes Zertifikat als das bestätigte bleibt fremd.
        assertFailsWith<UnknownServer> { Dav(Net(Login("ich", "geheim"), "00:11"), "${server.url}/dav/").folders("") }
    }

    @Test fun heimnetz() {
        fun home(address: String) = Net.isHome(InetAddress.getByName(address))
        for (a in listOf("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.178.20", "169.254.1.1", "100.64.0.1", "100.127.255.254", "::1", "fe80::1", "fd00::1")) assertTrue(home(a), a)
        for (a in listOf("8.8.8.8", "100.63.0.1", "100.128.0.1", "172.32.0.1", "2001:db8::1")) assertFalse(home(a), a)
        assertEquals(listOf("https://cloud.beispiel.de/", "http://cloud.beispiel.de/"), CloudServer.addresses(" cloud.beispiel.de?x=1 ").map { it.toString() })
        assertEquals(listOf("https://cloud.beispiel.de/nc"), CloudServer.addresses("https://cloud.beispiel.de/nc").map { it.toString() })
    }

    @Test fun gleichzeitig() {
        assertEquals((1..50).map { it * 2 }, (1..50).toList().parallel { Thread.sleep(2); it * 2 })
        assertEquals("7", assertFailsWith<HttpException> { (1..20).toList().parallel { if (it == 7) throw HttpException(500, "7") else it } }.body)
    }
}
