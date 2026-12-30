package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element

/** Ein Rezept aus einem Format mit eigenen Feldern; Zwischentitel in [lines] beginnen mit "### ". */
internal class Fields(
    val title: String, val lines: List<String>, val steps: List<String>, val servings: String? = null, val time: String? = null,
    val notes: List<String> = emptyList(), val tags: String? = null, val source: String? = null,
) {
    fun recipe(): Recipe {
        val number = servings?.let { rx("""\d+""").find(it)?.value?.toIntOrNull() }?.takeIf { it in 1..100 }
        val rows = lines.map { it.replace(rx("""\s+"""), " ").trim() }.filter { it.isNotEmpty() }
        val parts = steps.flatMap { it.split(rx("""\n\s*\n""")) }.map { it.trim() }.filter { it.isNotEmpty() }
        val text = buildString {
            time?.let { append("Zeit: ").append(it).append("\n\n") }
            tags?.let { append("Kategorie: ").append(it).append("\n\n") }
            append("## Zutaten").append(if (number == null) "" else " für $number Portionen").append("\n\n")
            rows.forEach { append(if (it.startsWith("#")) "\n$it\n\n" else "- ${IngredientParser.stripBullet(it)}\n") }
            if (parts.isNotEmpty()) append("\n## Zubereitung\n\n")
            parts.forEachIndexed { i, p -> append(if (p.startsWith("#") || parts.size == 1 || rx("""^\d{1,2}[.)]\s""").containsMatchIn(p)) p else "${i + 1}. ${p.replace("\n", "\n   ")}").append("\n") }
            val tips = notes.flatMap { it.lines() }.map { it.trim() }.filter { it.isNotEmpty() }
            if (tips.isNotEmpty()) append("\n## Tipps\n\n").append(tips.joinToString("\n") { "- $it" }).append("\n")
            source?.let { append("\nQuelle: ").append(it).append("\n") }
        }
        val own = rows.filter { !it.startsWith("#") }.flatMap { IngredientParser.parseLine(it) }
        val read = RecipeParser.parse(title, "# $title\n\n$text")
        // Deutet der Text etwas anders, zählen die Felder.
        return if (read.variants.isEmpty() && read.ingredients.size >= own.distinct().size * 0.8 && read.servings == number) read
            else Recipe(title, number, own, parts.joinToString("\n\n")).let { it.copy(text = it.toMarkdown()) }
    }
}

private val ignore = RegexOption.IGNORE_CASE
private fun minutes(total: Int) = total.takeIf { it > 0 }?.let { if (it % 60 == 0) "${it / 60} Stunden" else if (it > 90) "${it / 60} Stunden ${it % 60} Minuten" else "$it Minuten" }?.replace(rx("""^1 Stunden"""), "1 Stunde")

/** Rezepte aus JSON: schema.org, Nextcloud-Kochbuch, Mealie, Tandoor, Paprika, Chefkoch und Ähnliches */
internal object JsonRecipes {
    private val ingredients = listOf("recipeIngredient", "ingredients", "zutaten", "ingredient", "ingredientGroups", "recipeIngredients")
    private val steps = listOf("recipeInstructions", "instructions", "directions", "steps", "zubereitung", "anleitung", "preparation", "method", "recipeDirections")
    private val isoTime = Regex("""^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?""")

    fun all(name: String, root: Any?): List<Recipe> {
        val found = mutableListOf<Recipe>()
        walk(root) { o -> recipe(name, o)?.let { found += it } == null }
        return found
    }

    /** Google Notizen: Titel und Text oder Liste */
    fun note(root: Any?): Pair<String, String>? = (root as? JSONObject)?.takeIf { it.has("textContent") || it.has("listContent") }?.let { o ->
        o.text("title").orEmpty() to (o.text("textContent") ?: o.optJSONArray("listContent").objects().joinToString("\n") { "- " + it.text("text").orEmpty() })
    }

    private fun recipe(name: String, o: JSONObject): Recipe? {
        // Tandoor führt die Zutaten bei jedem Schritt.
        val nested = o.optJSONArray("steps").objects().filter { it.optJSONArray("ingredients") != null }
        val lines = if (nested.isNotEmpty()) nested.flatMap { s -> listOfNotNull(s.text("name")?.takeIf { nested.size > 1 }?.let { "### $it" }) + lines(s.opt("ingredients")) }
            else ingredients.firstNotNullOfOrNull { k -> lines(o.opt(k)).takeIf { l -> l.any { !it.startsWith("#") } } }.orEmpty()
        val title = listOf("name", "title", "titel", "recipeName", "Name", "Titel").firstNotNullOfOrNull { o.text(it) }?.let { RecipeParser.htmlToText(it) }
        if (lines.none { !it.startsWith("#") } || (title == null && o.opt("ingredients") is String)) return null
        fun value(vararg keys: String) = keys.firstNotNullOfOrNull { k -> o.opt(k)?.takeIf { it != JSONObject.NULL && it.toString().isNotBlank() && it.toString() != "0" } }
        val total = listOf("totalTime", "total_time", "gesamtzeit").firstNotNullOfOrNull { time(o.opt(it)) }
            ?: listOf(listOf("prepTime", "prep_time", "working_time", "preparationTime"), listOf("cookTime", "cook_time", "waiting_time", "performTime", "cookingTime")).mapNotNull { keys -> keys.firstNotNullOfOrNull { time(o.opt(it)) } }.takeIf { it.isNotEmpty() }?.sum()
        val tags = listOf("recipeCategory", "keywords", "tags", "categories", "kategorie").flatMap { k -> o.opt(k).let { v -> if (v is JSONArray) v.items().map { if (it is JSONObject) it.text("name").orEmpty() else it.toString() } else listOf((v as? String).orEmpty()) } }.filter { it.isNotBlank() }
        val notes = listOf("notes", "notizen", "tipps").flatMap { k -> o.opt(k).let { v -> if (v is JSONArray) v.items().map { if (it is JSONObject) listOfNotNull(it.text("title"), it.text("text")).joinToString(": ") else it.toString() } else listOf((v as? String).orEmpty()) } }
        val link = listOf("url", "source_url", "orgURL", "source").firstNotNullOfOrNull { o.text(it) }?.takeIf { "://" in it || ' ' in it }
        return Fields(title ?: name, lines, texts(steps.firstNotNullOfOrNull { o.opt(it) }), value("recipeYield", "recipeServings", "servings", "portionen", "yield", "yields", "portions")?.toString(),
            total?.let { minutes(it) }, notes.map { RecipeParser.htmlToText(it) }, tags.joinToString().replace('\n', ' ').ifEmpty { null }, link).recipe()
    }

    private fun time(value: Any?): Int? = when (value) {
        is Number -> value.toInt()
        is String -> isoTime.find(value)?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: 0 }?.let { (d, h, m) -> d * 1440 + h * 60 + m }?.takeIf { it > 0 }
            ?: Cooking.timers(value.replace(rx("""\b(?:hours?|hrs?|h)\b""", ignore), "Std").replace(rx("""\b(?:minutes?|mins?|m)\b""", ignore), "Min")).sumOf { it.seconds / 60 }.takeIf { it > 0 }
        else -> null
    }?.takeIf { it in 1..20_000 }

    private fun lines(node: Any?): List<String> = when (node) {
        is String -> RecipeParser.htmlToText(node.replace("\n", "<br>")).lines().map { it.trim() }.filter { it.isNotEmpty() }.map { if (it.endsWith(":") && !IngredientParser.startsWithAmount(it)) "### " + it.dropLast(1) else it }
        is JSONArray -> node.items().flatMap { lines(it) }
        is JSONObject -> {
            fun text(vararg keys: String) = keys.firstNotNullOfOrNull { k -> node.opt(k).let { v -> if (v is JSONObject) v.text("name") else (v as? String)?.trim()?.ifEmpty { null } } }
            val group = listOf("ingredients", "items", "zutaten").firstNotNullOfOrNull { node.optJSONArray(it) }
            val heading = text("title", "header", "section")
            when {
                group != null -> listOfNotNull((heading ?: text("name"))?.trimEnd(':')?.let { "### $it" }) + lines(group)
                node.optBoolean("is_header") || node.optBoolean("isHeading") -> listOfNotNull((text("note", "name", "text"))?.let { "### $it" })
                else -> {
                    val label = text("name", "zutat", "food", "ingredient", "item", "label")
                    val amount = listOf("amount", "quantity", "menge", "qty").firstNotNullOfOrNull { k -> node.opt(k)?.takeIf { it != JSONObject.NULL } }?.toString()?.let { a -> a.toDoubleOrNull()?.let { if (it == 0.0) "" else formatAmount(it) } ?: a }.orEmpty()
                    val whole = text("display", "originalText", "original") ?: if (label == null) text("text", "note") else null
                    val more = if (whole == null) text("note", "usageInfo", "notiz")?.trim(',', ' ')?.let { ", $it" }.orEmpty() else ""
                    listOfNotNull(heading?.let { "### $it" }, (whole ?: label?.let { "$amount ${text("unit", "einheit").orEmpty()} $it$more" })?.let { RecipeParser.htmlToText(it) })
                }
            }
        }
        else -> emptyList()
    }

    private fun formatAmount(value: Double) = if (value == Math.rint(value)) value.toLong().toString() else value.toBigDecimal().round(java.math.MathContext(4)).stripTrailingZeros().toPlainString().replace('.', ',')

    private fun texts(node: Any?): List<String> = when (node) {
        is String -> listOf(RecipeParser.htmlToText(node.replace("\n", "<br>")))
        is JSONArray -> node.items().flatMap { texts(it) }
        is JSONObject -> {
            val name = listOf("name", "title").firstNotNullOfOrNull { node.text(it) }?.trim()
            val text = listOf("text", "instruction", "instructions", "description", "step", "content").firstNotNullOfOrNull { node.text(it) }
            if (node.has("itemListElement")) listOfNotNull(name?.let { "### $it" }) + texts(node.opt("itemListElement"))
            else text?.let { t -> listOf(listOfNotNull(name?.takeIf { it.isNotEmpty() && it !in t && !rx("""^(?:schritt|step)?\s*\d*$""", ignore).matches(it) }?.let { "$it:" }, RecipeParser.htmlToText(t.replace("\n", "<br>"))).joinToString("\n")) }.orEmpty()
        }
        else -> emptyList()
    }
}

/** Rezepte aus XML: CookML, RecipeML, Gourmet, KRecipes, My CookBook, MasterCook, Living Cookbook und alles, was ähnlich aufgebaut ist */
internal object XmlRecipes {
    private val recipes = setOf("recipe", "rezept", "krecipes-recipe", "rcpe")
    private val item = setOf("ingredient", "ing", "recipeingredient", "zutat", "ingr")
    private val group = setOf("inggroup", "ing-div", "part", "krecipes-ingredient-group", "ingredientgroup", "ingredient-group", "gruppe")
    private val list = setOf("ingredients", "zutaten", "ingredient-list")
    private val steps = setOf("directions", "instructions", "recipetext", "recipeprocedures", "preparation", "zubereitung", "anleitung", "krecipes-directions", "procedure", "steps", "method", "dirs")
    private val notes = setOf("note", "notes", "comments", "tip", "tips", "hint", "modifications", "remark", "notizen", "tipps")

    private val Element.low get() = tag.lowercase()
    private fun Element.attribute(vararg names: String) = attributes.let { a -> (0 until a.length).map { a.item(it) }.firstOrNull { it.nodeName.lowercase() in names && it.nodeValue.isNotBlank() }?.nodeValue?.trim() }
    /** Das erste Element mit einem dieser Namen; in Zutaten und Schritten wird nicht gesucht. */
    private fun Element.field(vararg names: String): Element? = elements.firstNotNullOfOrNull { e -> if (e.low in names) e else if (e.low in item || e.low in group || e.low in list || e.low in steps) null else e.field(*names) }
    private fun Element.value(vararg names: String): String? = attribute(*names) ?: field(*names)?.let { it.attribute("qty") ?: it.textContent }?.trim()?.ifEmpty { null } ?: elements.firstOrNull { it.low == "head" }?.attribute(*names)
    private fun Element.inner(vararg names: String): String? = attribute(*names) ?: elements.firstNotNullOfOrNull { e -> if (e.low in names) e.textContent.trim().ifEmpty { null } else e.inner(*names) }

    private fun find(root: Element): List<Element> = if (root.low in recipes) listOf(root) else root.elements.flatMap { find(it) }.toList()

    fun all(name: String, root: Element): List<Recipe> = find(root).map { r ->
        Fields(r.value("title", "titel", "name", "recipename") ?: name, lines(r), r.sections(steps).flatMap { s -> s.children().ifEmpty { listOf(s.textContent) } }.map(::tidy),
            r.value("servings", "servingqty", "yield", "yields", "portionen", "serv", "persons", "quantity", "menge"), r.value("totaltime", "timetotal", "gesamtzeit", "cooktime", "cookingtime")?.takeIf { it.any(Char::isLetter) && it.any(Char::isDigit) },
            r.sections(notes).flatMap { n -> n.children().ifEmpty { listOf(n.textContent) } }.map(::tidy), r.sections(setOf("category", "cat", "categories", "kategorie", "keywords", "catt")).joinToString { tidy(it.textContent).replace('\n', ' ') }.ifEmpty { null },
            r.value("url", "source", "quelle")?.let(::tidy)?.replace('\n', ' ')).recipe()
    }.filter { it.ingredients.isNotEmpty() || it.steps.isNotEmpty() }

    private fun Element.sections(names: Set<String>): List<Element> = elements.flatMap { e -> if (e.low in names) listOf(e) else if (e.low in item || e.low in group && names !== steps) emptyList() else e.sections(names) }.toList()
    private fun Element.children(): List<String> = elements.flatMap { e -> if (e.elements.any { it.low !in setOf("b", "i", "u", "br", "a") }) e.children() else listOf(e.textContent) }.toList()
    private fun tidy(text: String) = RecipeParser.htmlToText(text.trim().replace("\n", "<br>"))

    private fun lines(node: Element): List<String> = node.elements.flatMap { e ->
        when (e.low) {
            in item -> e.elements.filter { it.low == "li" }.map { it.textContent }.toList().ifEmpty { listOf(line(e)) }.map { l -> if (l.trim().endsWith(":")) "### " + l.trim().dropLast(1) else l }
            in group -> listOfNotNull((e.attribute("title", "name", "titel") ?: e.elements.firstOrNull { it.low in setOf("groupname", "title", "name", "titel") }?.textContent)?.trim()?.ifEmpty { null }?.let { "### $it" }) + lines(e)
            in list -> lines(e).ifEmpty { e.elements.filter { it.low == "li" }.map { it.textContent }.toList() }.ifEmpty { tidy(e.textContent).lines() }
            in steps -> emptyList()
            else -> lines(e)
        }
    }.toList()

    private fun line(e: Element): String {
        val amount = e.inner("qty", "amount", "quantity", "menge", "amt")?.replace(rx("""[^\d.,/½¼¾⅓⅔⅛\s–-].*$"""), "")?.trim().orEmpty()
        val name = e.inner("item", "ingredient", "name", "zutat", "food") ?: return e.textContent.replace(rx("""\s+"""), " ").trim()
        val unit = e.inner("unit", "einheit", "units").orEmpty()
        val more = e.inner("inote", "prep", "inti", "notes", "note", "preparation")
        return listOf(amount.replace(rx("""^0+(?:[.,]0+)?$"""), "").replace(rx("""[.,]0+$"""), ""), unit, name).filter { it.isNotEmpty() }.joinToString(" ") + if (more == null) "" else ", $more"
    }

    /** Evernote: Titel und Inhalt jeder Notiz */
    fun notes(root: Element): List<Pair<String, String>> = root.all("note").map { n -> n.first("title")?.textContent?.trim().orEmpty() to RecipeParser.htmlToText(n.first("content")?.textContent.orEmpty(), true) }
}

/** Austauschformate alter Kochbuchprogramme als Text: MealMaster und RezKonv */
internal object MealMaster {
    private val start = Regex("""^(?:MMMMM|-{5,}|={5,}|@@@@@)[-=]*\s*(?:.*(?:meal-?master|rezkonv|recipe extracted|now you're cooking).*)$""", ignore)
    private val units = mapOf("x" to "", "sm" to "kleine", "md" to "mittlere", "lg" to "große", "cn" to "Dose", "pk" to "Pck.", "pn" to "Prise", "dr" to "Tropfen", "ds" to "Spritzer", "ct" to "Karton", "bn" to "Bund", "sl" to "Scheiben", "ea" to "Stück",
        "t" to "TL", "ts" to "TL", "tb" to "EL", "c" to "Tasse", "lb" to "Pfund", "g" to "g", "kg" to "kg", "ml" to "ml", "cl" to "cl", "dl" to "dl", "l" to "l", "oz" to "oz", "fl" to "fl oz", "pt" to "pt", "qt" to "qt", "mg" to "mg", "cb" to "cm³", "cg" to "cg", "dg" to "dg", "ga" to "gal")
    private val rezkonvUnits = mapOf("gramm" to "g", "essl." to "EL", "teel." to "TL", "tasse(n)" to "Tassen", "liter" to "l", "deziliter" to "dl", "milliliter" to "ml", "pack." to "Pck.", "prise(n)" to "Prise", "zehe(n)" to "Zehen", "dose(n)" to "Dosen", "scheibe(n)" to "Scheiben", "bund" to "Bund", "stück" to "Stück", "groß." to "große", "klein." to "kleine", "messersp." to "Msp.")

    fun matches(text: String) = text.lineSequence().any { start.matches(it.trim()) }

    fun all(text: String): List<Recipe> {
        val lines = text.lines()
        val starts = lines.indices.filter { start.matches(lines[it].trim()) }
        return starts.mapIndexed { n, s -> read(lines.subList(s + 1, starts.getOrNull(n + 1) ?: lines.size), "rezkonv" in lines[s].lowercase()) }.filter { it.ingredients.isNotEmpty() }
    }

    private fun read(all: List<String>, rezkonv: Boolean): Recipe {
        val lines = all.dropLastWhile { it.isBlank() }.let { l -> l.indexOfFirst { rx("""^(?:MMMMM|-----|=====|@@@@@)\s*$""").matches(it) }.let { if (it > 0) l.subList(0, it) else l } }
        fun head(name: String) = lines.take(12).firstNotNullOfOrNull { rx("""^\s*(?:$name)\s*:\s*(.*)$""", ignore).find(it)?.groupValues?.get(1)?.trim()?.ifEmpty { null } }
        val items = mutableListOf<String>()
        val right = mutableListOf<String>()
        val steps = mutableListOf<String>()
        var source: String? = null
        var body = lines.indexOfFirst { rx("""^\s*(?:yield|servings|menge|ergibt|portionen)\s*:""", ignore).containsMatchIn(it) } + 1
        val section = Regex("""^(?:MMMMM|-{5}|={5}|@{5})[-=@]*\s*(.*?)\s*[-=@]*$""")
        // Mengen stehen rechtsbündig in den ersten sieben Spalten, danach folgen Einheit und Zutat.
        val row = if (rezkonv) Regex("""^([ \d.,/½¼¾-]{7}) (.{9}) (\S.*)$""") else Regex("""^([ \d.,/½¼¾-]{7}) (..) {1,2}(\S.*)$""")
        fun add(line: String, to: MutableList<String>): Boolean {
            val (amount, unit, name) = row.find(line)?.destructured ?: return false
            if (name.startsWith("-") && to.isNotEmpty() && amount.isBlank()) { to[to.lastIndex] += (if (name.startsWith("--")) ", " else " ") + name.trimStart('-', ' '); return true }
            val u = unit.trim()
            if (amount.isBlank() && u.isNotEmpty() && !rezkonv && u.lowercase() !in units) return false
            to += listOf(amount.trim(), if (u == "T") "EL" else (if (rezkonv) rezkonvUnits[u.lowercase()] else units[u.lowercase()]) ?: u, name.trim().replace(rx("""\s*;\s*"""), ", ")).filter { it.isNotEmpty() }.joinToString(" ")
            return true
        }
        while (body < lines.size) {
            val line = lines[body]
            val title = section.find(line)?.groupValues?.get(1)
            when {
                title != null && rx("""^(?:quelle|source)$""", ignore).matches(title) -> {
                    val text = lines.drop(body + 1).takeWhile { it.isNotBlank() && !section.matches(it) }
                    source = text.map { it.trim() }.firstOrNull { !it.startsWith("--") }
                    body += text.size
                }
                title != null -> { items += right; right.clear(); if (title.isNotEmpty()) items += "### " + title.lowercase().replaceFirstChar { it.uppercase() } }
                line.isBlank() -> if (steps.isNotEmpty()) steps += "" else { items += right; right.clear() }
                steps.isEmpty() && !rezkonv && line.length > 41 && row.matches(line.substring(41)) && add(line.substring(0, 41).trimEnd(), items) -> add(line.substring(41), right)
                steps.isEmpty() && add(line, items) -> Unit
                line.startsWith(":") -> Unit
                else -> steps += line.trim()
            }
            body++
        }
        items += right
        return Fields(head("title|titel") ?: "Rezept", items, listOf(steps.joinToString("\n").trim()), head("yield|servings|menge|portionen"), null, emptyList(), head("categories|kategorien?"), source).recipe()
    }
}

/** Cooklang: Zutaten stehen im Text der Schritte, "@Mehl{200%g}" */
internal object Cooklang {
    private val thing = Regex("""([@#~])(?:([^@#~{}\n]*?)\{([^}]*)\}|([\p{L}\d_-]+))(?:\(([^)]*)\))?""")

    fun matches(text: String) = rx("""@[^@{}\n]{1,40}\{[^}\n]*\}""").containsMatchIn(text)

    fun read(name: String, text: String): Recipe {
        val meta = mutableMapOf<String, String>()
        var body = text
        if (text.startsWith("---")) text.indexOf("\n---", 3).takeIf { it > 0 }?.let { end ->
            text.substring(3, end).lines().forEach { l -> if (':' in l) meta[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':').trim().trim('"') }
            body = text.substring(end + 4)
        }
        val items = mutableListOf<String>()
        val steps = mutableListOf<String>()
        for (raw in body.replace(rx("""\[-[\s\S]*?-]"""), "").lines()) {
            val line = raw.replace(rx("""\s--\s.*$|^--.*$"""), "")
            if (line.startsWith(">>")) { meta[line.drop(2).substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim(); continue }
            if (line.startsWith("=")) { val part = line.trim('=', ' '); if (part.isNotEmpty()) { items += "### $part"; steps += "### $part" }; continue }
            if (line.startsWith(">")) { steps += line.drop(1).trim(); continue }
            steps += line.replace(thing) { m ->
                val (kind, long, amount, short, more) = m.destructured
                val label = (long + short).trim()
                val (value, unit) = amount.substringBefore('%').trim() to amount.substringAfter('%', "").trim()
                if (kind == "@" && label.isNotEmpty()) items += listOf(value, unit, label).filter { it.isNotEmpty() }.joinToString(" ") + if (more.isEmpty()) "" else ", $more"
                if (kind == "~") "$value $unit".trim().ifEmpty { label } else label
            }
        }
        return Fields(meta["title"] ?: name, items, steps.joinToString("\n").split(rx("""\n\s*\n""")).map { it.replace('\n', ' ').trim() }, meta["servings"] ?: meta["portionen"] ?: meta["serves"], meta["time"] ?: meta["zeit"] ?: meta["total time"],
            emptyList(), meta["tags"] ?: meta["category"] ?: meta["kategorie"], meta["source"] ?: meta["quelle"]).recipe()
    }
}

/** Tabellen: ein Rezept je Zeile, eine Zutat je Zeile oder ein Rezept je Blatt */
internal object TableRecipes {
    private enum class Column(pattern: String) {
        TITLE("rezept(?:name|titel)?|titel|gerichte?|name(?: des (?:rezepts|gerichts))?|recipe(?: ?name)?|title|bezeichnung"), LINES("zutat(?:en)?(?:liste)?|ingredients?|lebensmittel|artikel"), STEPS("zubereitung|anleitung|arbeitsschritte|schritte|directions|instructions|method|steps|preparation"),
        AMOUNT("mengen?|amount|quantity|qty|anzahl"), UNIT("einheit(?:en)?|unit|mengeneinheit"), SERVINGS("portion(?:en)?|personen|servings?|yield|für personen"), TIME("(?:gesamt|koch|zubereitungs)?(?:zeit|dauer)|total time|time"),
        TAGS("kategorien?|category|categories|tags?|art|ernährung"), NOTES("notizen?|bemerkung(?:en)?|tipps?|notes?|hinweise?|kommentare?"), SOURCE("quelle|source|url|link");
        val regex = Regex("(?:$pattern)", RegexOption.IGNORE_CASE)
    }

    fun all(name: String, sheets: List<Sheet>): List<Recipe> = sheets.filter { s -> s.rows.any { r -> r.any { it.isNotBlank() } } }.let { full ->
        full.flatMap { s -> read(if (full.size > 1 && !rx("""^(?:tabelle|sheet|blatt)?\s*\d*$""", ignore).matches(s.name)) s.name else name, s.rows) }
    }

    private fun read(name: String, rows: List<List<String>>): List<Recipe> {
        fun columns(row: List<String>) = Column.entries.mapNotNull { c -> row.indexOfFirst { c.regex.matches(it.trim().trimEnd(':')) }.takeIf { it >= 0 }?.let { c to it } }.toMap()
        val head = rows.indices.take(15).firstOrNull { columns(rows[it]).size >= 2 }
        val columns = head?.let { columns(rows[it]) }.orEmpty()
        fun List<String>.at(c: Column) = columns[c]?.let { getOrNull(it) }?.trim()?.ifEmpty { null }
        fun List<String>.line() = listOfNotNull(at(Column.AMOUNT), at(Column.UNIT), at(Column.LINES)).joinToString(" ")
        val body = if (head == null) rows else rows.drop(head + 1)
        if (Column.TITLE in columns && Column.LINES in columns) {
            if (Column.AMOUNT !in columns) return body.filter { it.at(Column.TITLE) != null && it.at(Column.LINES) != null }.map { r ->
                val list = r.at(Column.LINES)!!
                Fields(r.at(Column.TITLE)!!, if ('\n' in list) list.lines() else list.split(rx(if (';' in list) """;\s*""" else """,\s+""")), listOfNotNull(r.at(Column.STEPS)), r.at(Column.SERVINGS), r.at(Column.TIME)?.let { if (it.all(Char::isDigit)) "$it Minuten" else it },
                    listOfNotNull(r.at(Column.NOTES)), r.at(Column.TAGS), r.at(Column.SOURCE)).recipe()
            }
            // Der Name steht oft nur in der ersten Zeile seines Rezepts.
            var last = ""
            return body.filter { r -> r.any { it.isNotBlank() } }.groupBy { r -> r.at(Column.TITLE)?.also { last = it } ?: last }.filterKeys { it.isNotEmpty() }.map { (title, r) ->
                Fields(title, r.map { it.line() }, r.mapNotNull { it.at(Column.STEPS) }.distinct(), r.firstNotNullOfOrNull { it.at(Column.SERVINGS) }, r.firstNotNullOfOrNull { it.at(Column.TIME) }?.let { if (it.all(Char::isDigit)) "$it Minuten" else it },
                    r.mapNotNull { it.at(Column.NOTES) }.distinct(), r.firstNotNullOfOrNull { it.at(Column.TAGS) }, r.firstNotNullOfOrNull { it.at(Column.SOURCE) }).recipe()
            }
        }
        val text = if (Column.LINES in columns && (Column.AMOUNT in columns || Column.UNIT in columns)) {
            val end = body.indexOfFirst { r -> r.at(Column.LINES) == null && r.count { it.isNotBlank() } == 1 }.let { if (it < 0) body.size else it }
            (rows.take(head!!).map { it.plain() } + "Zutaten:" + body.take(end).map { "- " + it.line() } + "" + body.drop(end).map { it.plain() })
        } else rows.map { it.plain() }
        return Cookbook.recipes(name, text.joinToString("\n"))
    }

    private fun List<String>.plain() = filter { it.isNotBlank() }.joinToString(" ") { it.trim() }
}
