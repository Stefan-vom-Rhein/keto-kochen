package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject

/** Was ein Gericht zu einem Posten beiträgt; ohne [dish] selbst eingetragen. [day] ist der Kochtag, [event] der Termin, aus dem er stammt. */
data class Share(val dish: String = "", val amount: Double? = null, val day: Long? = null, val event: String? = null) {
    /** Überfälliges, selbst Eingetragenes und Gerichte ohne Termin zählen immer dazu. */
    fun isDue(end: Long?) = end == null || day == null || day < end
}

data class ShoppingItem(
    val id: Long,
    val name: String,
    val amount: Double? = null,
    val unit: String = "",
    val category: String = Categories.of(name),
    val checked: Boolean = false,
    /** Ergeben zusammen [amount]; in Listen aus älteren Versionen fehlt die Aufteilung, wenn mehrere Gerichte den Posten brauchen. */
    val shares: List<Share> = emptyList(),
    /** Vermutlich zu Hause: steht nur zur Auswahl, nicht auf der eigentlichen Liste. */
    val home: Boolean = false,
) {
    val amountText get() = formatAmount(amount, unit)
    /** Gerichte, die den Posten brauchen */
    val sources: List<String> get() = shares.map { it.dish }.filter { it.isNotEmpty() }.distinct()

    private fun part(shares: List<Share>, amount: Double?) = copy(name = if (unit.isEmpty()) Plural.of(name, amount) else name, amount = amount, shares = shares)

    /** Der Teil, der vor [end] gebraucht wird; null, wenn alles noch Zeit hat. Abgehaktes wird nicht geteilt. */
    fun before(end: Long?): ShoppingItem? {
        val (now, later) = shares.partition { it.isDue(end) }
        if (checked || later.isEmpty()) return this
        if (now.isEmpty()) return null
        return part(now, amount?.let { all -> if (now.all { it.amount != null }) now.sumOf { it.amount!! } else all - later.sumOf { it.amount ?: 0.0 } })
    }

    /** Der Posten ohne die Anteile, für die [gone] gilt; null, wenn nichts übrig bleibt */
    internal fun without(gone: (Share) -> Boolean): ShoppingItem? {
        val (off, rest) = shares.partition(gone)
        return if (off.isEmpty()) this else if (rest.isEmpty()) null else part(rest, amount?.let { all -> if (rest.all { it.amount != null }) rest.sumOf { it.amount!! } else (all - off.sumOf { it.amount ?: 0.0 }).takeIf { it > 0.000001 } })
    }

    /** Was nach [before] noch offen ist */
    fun after(end: Long?): ShoppingItem? {
        val later = shares.filterNot { it.isDue(end) }
        if (checked || later.isEmpty()) return null
        val rest = amount?.minus(before(end)?.amount ?: 0.0)
        return if (rest != null && rest < 0.000001) null else part(later, rest)
    }
}

object ShoppingList {
    /** Größe und Zustand ändern nichts daran, was im Wagen landet. */
    private val adjectives = Regex("""^(?:(?:mittelgroß|groß|klein|mittler|frisch|reif|gerieben|gehackt|gewürfelt)e[rsn]?\s+)+""")

    /** Vergleichsschlüssel: "Zwiebeln" und "Zwiebel" sind dieselbe Zutat. */
    fun key(name: String): String = name.lowercase().replace(adjectives, "").replace(rx("""\s+"""), " ").trim().split(" ").joinToString(" ") { w ->
        Plural.singular(w) ?: if (w.length > 4 && (w.endsWith("en") || w.endsWith("eln") || w.endsWith("ern"))) w.dropLast(1) else w
    }

    /** So kauft man auch Vorräte: "1 Kasten Wasser" steht nicht zu Hause. */
    private val containers = setOf("Kasten", "Kiste", "Flasche")
    fun isHome(ingredient: Ingredient) = ingredient.optional || (Pantry.has(ingredient.name) && ingredient.unit !in containers)

    /** Wie [add], stellt aber Vorräte und "schon da" nur zur Auswahl. */
    fun addRecipe(items: List<ShoppingItem>, ingredients: List<Ingredient>, source: String, day: Long? = null, event: String? = null): List<ShoppingItem> {
        val (home, needed) = ingredients.partition { isHome(it) }
        return add(add(items, needed, source, day = day, event = event), home, source, home = true, day, event)
    }

    /** Fügt Zutaten hinzu und addiert Mengen gleicher, noch offener Einträge mit gleicher Einheit. */
    fun add(items: List<ShoppingItem>, ingredients: List<Ingredient>, source: String = "", home: Boolean = false, day: Long? = null, event: String? = null): List<ShoppingItem> =
        ingredients.fold(items) { list, i -> merge(list, ShoppingItem(nextId(list), i.name, i.amount, i.unit, shares = listOf(Share(source, i.amount, day, event)), home = home)) }

    private fun nextId(items: List<ShoppingItem>) = (items.maxOfOrNull { it.id } ?: 0) + 1

    private fun merge(items: List<ShoppingItem>, new: ShoppingItem): List<ShoppingItem> {
        val key = key(new.name)
        val old = items.firstOrNull { !it.checked && it.unit == new.unit && (it.amount == null) == (new.amount == null) && key(it.name) == key } ?: return items + new
        val amount = if (old.amount != null && new.amount != null) old.amount + new.amount else old.amount
        val name = if (new.name.startsWith(old.name)) new.name else old.name
        val sum = old.copy(
            // Aus "1 Zwiebel" und "1 Zwiebel" werden "2 Zwiebeln".
            name = if (new.unit.isEmpty()) Plural.of(name, amount) else name,
            amount = amount,
            home = old.home && new.home,
            shares = (old.shares + new.shares).groupBy { Triple(it.dish, it.day, it.event) }.values
                .map { same -> same.reduce { a, b -> a.copy(amount = if (a.amount != null && b.amount != null) a.amount + b.amount else null) } },
        )
        return items.map { if (it.id == old.id) sum else it }
    }

    // ---- Zeitraum: Änderungen treffen nur, was vor einem Tag gebraucht wird; der Rest bleibt als eigener Posten stehen. ----

    fun change(items: List<ShoppingItem>, id: Long, end: Long?, rest: (ShoppingItem) -> ShoppingItem = { it }, new: (ShoppingItem) -> ShoppingItem?): List<ShoppingItem> = items.flatMap { item ->
        val now = item.takeIf { it.id == id }?.before(end) ?: return@flatMap listOf(item)
        listOfNotNull(new(now), item.after(end)?.let { rest(it.copy(id = nextId(items))) })
    }

    /** Hakt ab. Ist ein Vorrat gekauft, reicht er auch für die späteren Gerichte. */
    fun check(items: List<ShoppingItem>, id: Long, end: Long?) = change(items, id, end, { if (Pantry.has(it.name)) it.copy(home = true) else it }) { it.copy(checked = true) }

    /** Nimmt den Haken zurück; steht dasselbe noch einmal offen auf der Liste, wird wieder ein Posten daraus. */
    fun uncheck(items: List<ShoppingItem>, id: Long): List<ShoppingItem> {
        val open = items.map { if (it.id == id) it.copy(checked = false) else it }
        val others = open.filter { it.id != id }
        val merged = merge(others, open.firstOrNull { it.id == id } ?: return items)
        return if (merged.size == others.size) merged else open
    }

    /** Von Hand geändert: Die Anteile der Gerichte ändern sich im selben Verhältnis. */
    fun edit(item: ShoppingItem, new: Ingredient, category: String): ShoppingItem {
        val factor = if (new.amount != null && item.amount != null && item.amount > 0) new.amount / item.amount else null
        return item.copy(name = new.name, amount = new.amount, unit = new.unit, category = category, shares = item.shares.map { s -> s.copy(amount = factor?.let { s.amount?.times(it) }) })
    }

    /** Verschobene Termine: [now] nennt zu einem Termin seine neue Kennung und den neuen Tag. */
    fun follow(items: List<ShoppingItem>, now: (String) -> Pair<String, Long>?): List<ShoppingItem> = items.map { item ->
        item.copy(shares = item.shares.map { s -> s.event?.let(now)?.let { (event, day) -> s.copy(event = event, day = day) } ?: s })
    }

    /** Ein Termin fällt weg oder bekommt ein anderes Gericht. Schon Abgehaktes bleibt stehen. */
    fun withdraw(items: List<ShoppingItem>, isGone: (String) -> Boolean): List<ShoppingItem> =
        items.mapNotNull { item -> if (item.checked) item else item.without { it.event?.let(isGone) == true } }

    /** Gericht → erster Kochtag */
    fun due(items: List<ShoppingItem>): Map<String, Long> =
        items.flatMap { it.shares }.filter { it.dish.isNotEmpty() && it.day != null }.groupBy { it.dish }.mapValues { (_, shares) -> shares.minOf { it.day!! } }

    const val SHARED = "Für mehrere Gerichte"
    const val OWN = "Selbst eingetragen"

    /**
     * Offene Einkäufe in Gruppen: nach Gericht oder nach Supermarktbereich. [due] nennt zu Gerichten den Kochtag;
     * was zuerst fällig ist, steht oben, der Rest folgt in der Reihenfolge des Hinzufügens.
     */
    fun groups(items: List<ShoppingItem>, byDish: Boolean, due: Map<String, Long> = emptyMap()): List<Pair<String, List<ShoppingItem>>> {
        val open = items.filter { !it.checked && !it.home }
        val aisle = compareBy<ShoppingItem>({ Categories.order.indexOf(it.category) }, { it.name.lowercase() })
        if (!byDish) return open.sortedWith(aisle).groupBy { it.category }.toList()
        fun last(title: String) = when (title) { SHARED -> 1; OWN -> 2; else -> 0 }
        // Was mehrere Gerichte brauchen, muss zum ersten davon da sein.
        fun title(sources: List<String>) = when (sources.size) { 0 -> OWN; 1 -> sources[0]; else -> sources.filter { it in due }.minByOrNull { due.getValue(it) } ?: SHARED }
        return open.sortedBy { it.id }.groupBy { title(it.sources) }.toList()
            .sortedWith(compareBy({ last(it.first) }, { due[it.first] ?: Long.MAX_VALUE })).map { (title, group) -> title to group.sortedWith(aisle) }
    }

    /** [day] schreibt den Kochtag hinter das Gericht. */
    fun toText(items: List<ShoppingItem>, byDish: Boolean = false, due: Map<String, Long> = emptyMap(), day: (Long) -> String = { "" }): String =
        groups(items, byDish, due).joinToString("\n\n") { (title, group) ->
            title + (due[title]?.takeIf { byDish }?.let { " (${day(it)})" } ?: "") + "\n" + group.joinToString("\n") { "- " + Ingredient(it.name, it.amount, it.unit) }
        }

    fun toJson(items: List<ShoppingItem>): JSONArray = JSONArray().apply {
        items.forEach { i ->
            val shares = JSONArray().apply { i.shares.forEach { s -> put(JSONObject().put("gericht", s.dish).put("menge", s.amount).put("tag", s.day).put("termin", s.event)) } }
            // "sources" lesen Versionen vor 1.15 aus einem Backup.
            put(JSONObject().put("id", i.id).put("name", i.name).put("amount", i.amount).put("unit", i.unit).put("category", i.category)
                .put("checked", i.checked).put("home", i.home).put("sources", JSONArray(i.sources)).put("anteile", shares))
        }
    }

    /** [due]: Gericht → Kochtag, aus Listen von vor Version 1.15 */
    fun fromJson(json: JSONArray, due: Map<String, Long> = emptyMap()): List<ShoppingItem> = json.objects().map { o ->
        val amount = o.number("amount")
        val sources = o.optJSONArray("sources").items().map { it.toString() }
        val shares = o.optJSONArray("anteile")?.objects()?.map { s -> Share(s.optString("gericht"), s.number("menge"), s.number("tag")?.toLong(), s.text("termin")) }
            ?: sources.map { Share(it, amount.takeIf { sources.size == 1 }, due[it]) }
        ShoppingItem(o.getLong("id"), o.getString("name"), amount, o.text("unit") ?: "", o.text("category") ?: Categories.OTHER, o.optBoolean("checked"), shares,
            // Listen aus älteren Versionen: Vorräte aus Rezepten nachträglich aussortieren.
            home = if (o.has("home")) o.optBoolean("home") else !o.optBoolean("checked") && sources.isNotEmpty() && Pantry.has(o.getString("name")))
    }
}

object Categories {
    const val OTHER = "Sonstiges"
    private val keywords: List<Pair<String, List<String>>> = listOf(
        // Zusammengesetzte Wörter zuerst: "Tomatenmark" ist kein Gemüse, "Kokosmilch" keine Milch.
        "Gewürze & Backen" to listOf("olivenöl", "edelsüß", "rosenscharf"),
        "Konserven & Soßen" to listOf("tomatenmark", "passierte", "gehackte tomaten", "stückige tomaten", "geschälte tomaten", "kokosmilch", "kidneybohnen", "kichererbsen",
            "miracel", "condimento", "brühe", "bouillon", "fond", "ketchup", "senf", "mayo", "sojasoße", "sojasauce", "soße", "sauce", "pesto", "essig", "oliven", "kapern", "mais", "erdnussbutter", "marmelade", "honig"),
        "Tiefkühl" to listOf("tiefkühl", "tk-", "tk ", "eiscreme", "speiseeis"),
        "Gewürze & Backen" to listOf("salz", "paprikapulver", "pulver", "pfeffer", "zucker", "mehl", "backpulver", "hefe", "vanill", "zimt", "curry", "kreuzkümmel", "kümmel",
            "muskat", "oregano", "thymian", "rosmarin", "lorbeer", "stärke", "gewürz", "chiliflocken", "kakao", "schokolade", "mandel", "nüsse", "nuss", "rosinen", "öl", "sesam", "puderzucker"),
        "Obst & Gemüse" to listOf("zwiebel", "knoblauch", "tomate", "kartoffel", "karotte", "möhre", "paprika", "gurke", "salat", "zucchini", "aubergine", "brokkoli",
            "blumenkohl", "kohl", "spinat", "lauch", "porree", "sellerie", "pilz", "champignon", "apfel", "äpfel", "banane", "zitrone", "limette", "orange", "beere", "avocado",
            "ingwer", "petersilie", "basilikum", "schnittlauch", "koriander", "dill", "minze", "chili", "kürbis", "spargel", "bohnen", "erbsen", "rucola", "radieschen",
            "fenchel", "birne", "traube", "mango", "ananas", "rote bete", "schalotte", "obst", "gemüse", "kräuter"),
        "Fleisch & Fisch" to listOf("hack", "fleisch", "hähnchen", "huhn", "pute", "rind", "schwein", "speck", "schinken", "wurst", "würstchen", "salami", "lachs", "fisch",
            "garnele", "steak", "filet", "schnitzel", "lamm", "gulasch", "bacon"),
        "Kühlregal" to listOf("milch", "butter", "sahne", "joghurt", "quark", "käse", "mozzarella", "parmesan", "feta", "schmand", "crème", "creme", "eier", "ei", "eigelb",
            "mascarpone", "ricotta", "tofu", "gouda", "margarine", "frischkäse"),
        "Brot & Backwaren" to listOf("brot", "brötchen", "toast", "baguette", "tortilla", "wrap", "semmel", "fladen"),
        "Nudeln, Reis & Getreide" to listOf("nudel", "spaghetti", "pasta", "penne", "lasagne", "makkaroni", "tagliatelle", "fusilli", "gnocchi", "reis", "couscous", "bulgur",
            "linsen", "haferflocken", "quinoa", "müsli", "polenta", "grieß"),
        "Getränke" to listOf("wasser", "wein", "bier", "saft", "cola", "limo", "kaffee", "tee", "sprudel"),
        "Haushalt" to listOf("papier", "spülmittel", "waschmittel", "müllbeutel", "seife", "shampoo", "zahnpasta", "alufolie", "schwamm", "reiniger"),
    )
    val order: List<String> = listOf("Obst & Gemüse", "Brot & Backwaren", "Fleisch & Fisch", "Kühlregal", "Nudeln, Reis & Getreide",
        "Konserven & Soßen", "Gewürze & Backen", "Tiefkühl", "Getränke", "Haushalt", OTHER)

    /** Enden zufällig wie "Reis", "Eier" oder "Nuss". */
    private val lookalikes = listOf("preis", "kreis", "feier", "genuss")

    fun of(name: String): String {
        val n = name.lowercase().trim()
        val words = n.split(rx("""[^\p{L}-]+"""))
        for ((category, list) in keywords) {
            // Kurze Stichwörter ("ei", "öl", "tee") nur als Wort oder Wortende, sonst trifft "ei" auch "Reis".
            if (list.any { k -> if (k.length <= 4) words.any { w -> w == k || (k != "ei" && w.endsWith(k) && lookalikes.none { w.endsWith(it) }) } else k in n }) return category
        }
        return OTHER
    }
}
