package de.stretch.einkaufsliste.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClientsTest {
    private val requests = mutableListOf<Triple<String, String, String>>()
    private var answer: (String, String) -> String = { _, _ -> "{}" }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val path = x.requestURI.toString()
            requests += Triple(x.requestMethod, path, x.requestBody.readBytes().toString(Charsets.UTF_8))
            val bytes = answer(x.requestMethod, path).toByteArray()
            x.responseHeaders.add("x-picnic-auth", "KEY${requests.size}")
            x.sendResponseHeaders(200, bytes.size.toLong().let { if (it == 0L) -1 else it })
            x.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    @AfterTest fun stop() = server.stop(0)

    @Test fun googleDocs() {
        answer = { method, path ->
            when {
                "pageToken" in path -> """{"files":[{"id":"b","name":"B"}]}"""
                method == "GET" && path.startsWith("/files?") -> """{"nextPageToken":"n","files":[{"id":"a","name":"A"}]}"""
                "/export" in path -> "\uFEFFZutaten\r\n\r\n\r\n* 2 Eier"
                method == "GET" -> """{"body":{"content":[{"endIndex":1},{"endIndex":20}]}}"""
                path.startsWith("/files?") -> """{"id":"neu","name":"Test"}"""
                else -> "{}"
            }
        }
        val g = GoogleDocs("T", base, base)
        assertEquals(listOf("a", "b"), g.documents("ordner").map { it.id })
        assertEquals("Zutaten\n\n* 2 Eier", g.read("a"))
        assertEquals("neu", g.create("Test", "Hallo", null).id)
        val update = JSONObject(requests.last().third).getJSONArray("requests")
        assertEquals(19, update.getJSONObject(0).getJSONObject("deleteContentRange").getJSONObject("range").getInt("endIndex"))
        assertEquals("Hallo", update.getJSONObject(1).getJSONObject("insertText").getString("text"))
        g.trash(CloudFile("a", "A"))
        assertTrue("trashed" in requests.last().third)
    }

    @Test fun driveDateien() {
        var file = """{"id":"a","name":"A.pdf","mimeType":"application/pdf","modifiedTime":"2026-02-23T01:41:04.141Z"}"""
        answer = { method, path ->
            when {
                "alt=media" in path -> "PDF"
                "trashed" in path && path.startsWith("/files/a?") -> file
                "/export" in path -> "EXPORT"
                method == "GET" -> """{"files":[{"id":"a","name":"A.pdf","mimeType":"application/pdf","modifiedTime":"2026-02-23T01:41:04.141Z"},
                    {"id":"b","name":"B","mimeType":"application/vnd.google-apps.document"},{"id":"c","name":"Foto.jpg","mimeType":"image/jpeg"}]}"""
                else -> """{"id":"neu","name":"N.pdf","mimeType":"application/pdf","modifiedTime":"2026-02-23T01:41:04Z"}"""
            }
        }
        val g = GoogleDocs("T", base, base, "$base/upload")
        val (pdf, doc) = g.documents("ordner").also { assertEquals(2, it.size) }
        assertEquals(1771810864141, pdf.modified)
        assertEquals("PDF", g.download(pdf).decodeToString())
        assertEquals("EXPORT", g.download(doc).decodeToString())
        assertTrue("application%2Fpdf" in requests.last().second)
        assertEquals("neu", g.uploadNew("N.pdf", "application/pdf", "INHALT".toByteArray(), "ordner").id)
        val (method, path, body) = requests.last()
        assertEquals("POST", method)
        assertTrue(path.startsWith("/upload/files?uploadType=multipart"))
        assertTrue("\r\n\r\nINHALT\r\n--teil-" in body && "\"parents\":[\"ordner\"]" in body)
        // Vor dem Überschreiben sieht die App nach, ob die Datei dort noch so ist wie beim Laden.
        val stand = file
        g.uploadTo(pdf, "application/pdf", "NEU".toByteArray())
        assertEquals("NEU", requests.last().third)
        for (other in listOf(stand.replace("04.141Z", "09.000Z"), stand.replace("}", ""","trashed":true}"""))) {
            file = other
            requests.clear()
            assertEquals(412, assertFailsWith<HttpException> { g.uploadTo(pdf, "application/pdf", "NEU".toByteArray()) }.status)
            assertEquals(412, assertFailsWith<HttpException> { g.writeTo(pdf, "NEU") }.status)
            assertEquals(setOf("GET"), requests.map { it.first }.toSet())
        }
        assertNull(g.current(pdf))
    }

    @Test fun driveUnterordner() {
        answer = { _, path ->
            if ("unter" in path) """{"files":[{"id":"b","name":"B.md","mimeType":"text/markdown"}]}"""
            else """{"files":[{"id":"a","name":"A.md","mimeType":"text/markdown"},{"id":"unter","name":"Keto","mimeType":"application/vnd.google-apps.folder"}]}"""
        }
        assertEquals(listOf("a", "b"), GoogleDocs("T", base, base).documents("ordner").map { it.id })
    }

    @Test fun picnicLogin() {
        var stored = ""
        answer = { _, path -> if (path == "/user/login") """{"second_factor_authentication_required":true}""" else "" }
        val p = Picnic("DE", null, base) { stored = it }
        assertTrue(p.login("a@b.de", "geheim"))
        assertEquals("", stored)
        assertEquals(32, JSONObject(requests[0].third).getString("secret").length)
        p.verify("123456")
        assertEquals("KEY3", stored)
    }

    @Test fun picnicFusion() {
        fun text(t: String, type: String = "BODY") = """{"type":"RICH_TEXT","textType":"$type","markdown":"$t"}"""
        fun contexts(data: String) = """"analytics":{"contexts":[{"schema":"iglu:tech.picnic.snowplow.analytics/recipe/jsonschema/1-0-0","data":$data}]}"""
        val tile = """{"type":"PML",${contexts("""{"recipe_id":"r1"}""")},"pml":{"component":{"type":"STACK","children":[${text("#(#333333)Pasta al Forno#(#333333)", "SUBTITLE1")},${text("20 min")}]}}}"""
        answer = { _, path ->
            if ("details-page" in path) """{"layout":[
                {"id":"x","recipe_id":"r1","recipe_name":"Pasta al Forno","portions":2,"selling_units":[
                  {"ingredient_id":"i1","selling_unit_id":"s1","quantity":1},{"ingredient_id":"i2","selling_unit_id":"s2","quantity":2}]},
                {"type":"STATE_BOUNDARY","id":"sellableContentState","state":{"ingredientsState":[{"ingredientId":"i2","ingredientType":"CUPBOARD"}]}},
                {"type":"PML","id":"a-selling-unit-tile-1",${contexts("""{"selling_units":[{"ingredient_id":"i1"}]}""")},"pml":{"component":{"children":[${text("Penne", "SUBTITLE1")},${text("500 g")},${text("(150 g benötigt)")}]}}},
                {"type":"PML","id":"a-selling-unit-tile-2",${contexts("""{"selling_units":[{"ingredient_id":"i2"}]}""")},"pml":{"component":{"children":[${text("Olivenöl", "SUBTITLE1")},${text("500 ml")}]}}},
                {"id":"instructions-section","pml":{"component":{"type":"STACK","children":[{"type":"STACK","children":[${text("Schritt 1")},${text("**Kochen**")}]}]}}}
            ]}""" else """{"layout":{"body":[$tile,$tile]}}"""
        }
        val p = Picnic("DE", "K", base)
        assertEquals(listOf(PicnicRecipe("r1", "Pasta al Forno", "20 min")), p.savedRecipes())
        val r = p.recipe("r1")
        assertEquals(listOf(Ingredient("Penne", 150.0, "g"), Ingredient("Olivenöl", 1000.0, "ml", optional = true)), r.ingredients)
        assertEquals(2, r.servings)
        assertEquals("1. Kochen", r.text)
    }

    @Test fun picnicRsc() {
        val long = "Größe: äöü\nzweite Zeile"
        val size = long.toByteArray().size.toString(16)
        answer = { _, path ->
            when {
                path == "/bootstrap" -> """{"in_app_feature_config":{"client_component_cdn_base_url":"$base/cdn/"}}"""
                path.startsWith("/cdn/") -> """x("act_fetchSearchResults_12ab")"""
                "/action/" in path -> """0:["$","${'$'}L1",null,{"storeResults":{"MEALS":{"sections":[{"items":[{"type":"selling-group","sellableType":"SELLING_GROUP","id":"r9","text":{"title":{"text":"Curry"},"tags":[{"text":"25 min"}]}}]}]}}}]"""
                "search-page" in path -> "1:I[\"./search-page-content/results/index.tsx\",[\"chunk.1\"],\"R\"]\n0:[\"$\",\"\$L1\",null,{\"params\":{\"searchId\":\"s\",\"searchSessionId\":\"t\",\"requestedEntityType\":\"RECIPE\"}}]"
                else -> "1:I[\"./x/index.tsx\",[],\"X\"]\n5:T$size,${long}6:{\"title\":{\"prefix\":\"Bio \",\"title\":\"Kokosmilch\"},\"stepper\":{\"count\":2}}\n" +
                    "0:[\"$\",\"\$L1\",null,{\"viewModel\":{\"header\":{\"name\":\"Curry\",\"portions\":4},\"content\":{\"instructions\":{\"steps\":[{\"body\":\"$5\"}]}," +
                    "\"ingredients\":{\"items\":[{\"type\":\"ingredient\",\"packageAmount\":\"400 ml\",\"row\":\"$6\"},{\"type\":\"section-title\",\"section\":\"cupboard\"}," +
                    "{\"type\":\"ingredient\",\"componentAmount\":\"2 EL\",\"row\":{\"title\":{\"title\":\"Öl\"}}}]}}}}]\n"
            }
        }
        val p = Picnic("DE", "K", base)
        val r = p.recipe("r9")
        assertEquals(listOf(Ingredient("Bio Kokosmilch", 800.0, "ml"), Ingredient("Öl", 2.0, "EL", optional = true)), r.ingredients)
        assertEquals("1. $long", r.text)
        assertEquals(listOf(PicnicRecipe("r9", "Curry", "25 min")), p.search("curry"))
        assertTrue(requests.any { it.second == "/pages/action/act_fetchSearchResults_12ab" && "RECIPE" in it.third })
    }
}
