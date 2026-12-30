package de.stretch.einkaufsliste.core

import java.io.IOException
import java.nio.charset.Charset

/** Rezepte von Internetseiten: Die meisten hinterlegen Zutaten und Schritte maschinenlesbar (schema.org). */
object Web {
    private val url = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

    /** Adresse aus einem geteilten Text wie "Lasagne - https://…"; null, wenn das Rezept schon im Text steht. */
    fun link(text: String): String? = url.find(text)?.value?.trimEnd('.', ',', ')', '!')?.takeIf { AgentText.read(text.replace(url, "")).none { it.recipe.ingredients.size > 1 } }

    /** Lädt die Seite und liest das Rezept daraus. */
    fun recipe(link: String, load: (String) -> HttpResponse = ::load): Recipe {
        val address = link.replaceFirst(rx("^http:", RegexOption.IGNORE_CASE), "https:")
        val page = load(address)
        val head = page.bytes.decodeToString(0, minOf(page.bytes.size, 4096))
        val charset = Regex("""charset=["']?([\w-]+)""", RegexOption.IGNORE_CASE).let { it.find(page.header("Content-Type").orEmpty()) ?: it.find(head) }?.groupValues?.get(1)
        val html = page.bytes.toString(charset?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8)
        val recipe = RecipeParser.parse(address.substringAfterLast('/').substringBefore('?').substringBeforeLast('.').replace('-', ' ').ifBlank { "Rezept" }, html)
        if (recipe.ingredients.size < 2) throw IOException("Auf der Seite steht kein lesbares Rezept. Ein Screenshot davon geht meist trotzdem.")
        return recipe.copy(text = recipe.text.trimEnd() + "\n\nQuelle: $address")
    }

    private fun load(url: String) = httpBytes("GET", url, mapOf("User-Agent" to "Mozilla/5.0 (Android; Mobile) Einkaufsliste", "Accept" to "text/html", "Accept-Language" to "de"), null)
}
