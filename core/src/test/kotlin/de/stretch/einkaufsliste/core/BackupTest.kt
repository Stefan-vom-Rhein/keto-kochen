package de.stretch.einkaufsliste.core

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BackupTest {
    private fun read(bytes: ByteArray) = Backup.read(File.createTempFile("backup", ".zip").apply { deleteOnExit(); writeBytes(bytes) })
    private fun round(content: Backup.Content) = read(ByteArrayOutputStream().also { Backup.write(it, content) }.toByteArray())

    @Test fun hinUndZurueck() {
        val items = ShoppingList.addRecipe(emptyList(), listOf(Ingredient("Öl", 2.0, "EL"), Ingredient("Lauch", 1.0)), "Quiche", 5, "7@5")
        val events = listOf(TakenEvent("7@5", "Quiche", "Zutaten:\n- 1 Lauch", 4, items))
        val c = round(Backup.Content(mapOf("Quiche.md" to { "# Quiche".toByteArray() }, "Curry Soße.pdf" to { byteArrayOf(1, 2, 3) }), JSONObject().put("tage", 14), items, setOf("7@5"), setOf("quiche"), 99, events))
        assertEquals(Backup.Part.entries.toSet(), c.parts)
        assertEquals(listOf("Quiche.md", "Curry Soße.pdf"), c.recipes!!.keys.toList())
        assertEquals("# Quiche", c.recipes!!["Quiche.md"]!!().decodeToString())
        assertEquals(14, c.settings!!.getInt("tage"))
        assertEquals(items, c.items)
        assertEquals(mapOf("Quiche" to 5L), ShoppingList.due(c.items!!))
        assertEquals(setOf("7@5"), c.imported)
        assertEquals(events, c.events)
        assertEquals(setOf("quiche"), c.favorites)
        assertEquals(99, c.created)
    }

    /** Vor Version 1.15 standen die Kochtage neben der Liste. */
    @Test fun alteListe() {
        val zip = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z ->
                z.putNextEntry(ZipEntry("backup.json")); z.write("""{"art":"einkaufsliste"}""".toByteArray())
                z.putNextEntry(ZipEntry("einkaufsliste.json"))
                z.write("""{"posten":[{"id":1,"name":"Lauch","amount":1,"sources":["Quiche"]},{"id":2,"name":"Sahne","amount":400,"unit":"g","sources":["Quiche","Pasta"]}],"kochtage":{"Quiche":5,"Pasta":9},"termine":["7@5","1 lauch"]}""".toByteArray())
            }
        }.toByteArray()
        assertEquals(setOf("7@5", "1 lauch") to emptyList(), read(zip).run { imported to events })
        val items = read(zip).items!!
        assertEquals(mapOf("Quiche" to 5L, "Pasta" to 9L), ShoppingList.due(items))
        assertEquals(listOf(Share("Quiche", 1.0, 5)), items[0].shares)
        // Wie sich die Menge verteilt, ist nicht bekannt: Sie steht ganz da, sobald das erste Gericht ansteht, und kein zweites Mal.
        assertEquals(400.0, items[1].before(6)!!.amount)
        assertEquals(null, items[1].after(6))
        assertEquals(null, items[1].before(5))
    }

    @Test fun nurAngehaktes() {
        val c = round(Backup.Content(favorites = emptySet()))
        assertEquals(setOf(Backup.Part.FAVORITES), c.parts)
        assertEquals(setOf(Backup.Part.RECIPES), round(Backup.Content(recipes = emptyMap())).parts)
    }

    @Test fun fremdeDateien() {
        assertFailsWith<IOException> { read("kein Zip".toByteArray()) }
        fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()) } } }.toByteArray()
        assertFailsWith<IOException> { read(zip("a.txt" to "x")) }
        val head = "backup.json" to """{"art":"einkaufsliste"}"""
        assertFailsWith<IOException> { read(zip(head, "einstellungen.json" to "{kaputt")) }
        assertEquals(setOf("boese.md"), read(zip(head, "rezepte.json" to "[]", "rezepte/../../boese.md" to "x", "rezepte/.versteckt" to "x")).recipes!!.keys)
    }
}
