package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Was ein Gericht zu einem Posten beiträgt; ohne [dish] selbst eingetragen. [day] ist der Kochtag, [event] der Termin, aus dem er stammt. */
data class Share(val dish: String = "", val amount: Double? = null, val day: Long? = null, val event: String? = null) {
    /** Überfälliges, selbst Eingetragenes und Gerichte ohne Termin zählen immer dazu. */
    fun isDue(end: Long?) = end == null || day == null || day < end
    /** Kam direkt aus einem Rezept und gehört zu keinem Termin. */
    val isLoose get() = dish.isNotEmpty() && event == null && day == null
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
    /** Selbst eingetragen, auch wenn Gerichte dasselbe brauchen */
    val isOwn get() = sources.isEmpty() || shares.any { it.dish.isEmpty() }

    internal fun part(shares: List<Share>, amount: Double?) = copy(name = if (unit.isEmpty()) Plural.of(name, amount) else name, amount = amount, shares = shares)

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
        return if (off.isEmpty()) this else if (rest.isEmpty()) null else part(rest, amount?.let { all -> if (rest.all { it.amount != null }) rest.sumOf { it.amount!! } else (all - off.sumOf { it.amount ?: 0.0 }).takeIf { it > MIN } })
    }

    /** Der Posten mit [by] weniger für diesen Anteil, bei null ganz ohne ihn. Eine unbekannte Teilmenge lässt sich nicht kürzen. */
    internal fun less(share: Share, by: Double?): ShoppingItem? {
        if (by != null && (amount == null || share.amount == null)) return this
        val rest = if (by == null) 0.0 else share.amount!! - by
        return if (rest < MIN) without { it == share } else part(shares.map { if (it == share) it.copy(amount = rest) else it }, amount!! - by!!)
    }

    /** Was nach [before] noch offen ist */
    fun after(end: Long?): ShoppingItem? {
        val later = shares.filterNot { it.isDue(end) }
        if (checked || later.isEmpty()) return null
        val rest = amount?.minus(before(end)?.amount ?: 0.0)
        return if (rest != null && rest < MIN) null else part(later, rest)
    }

    internal companion object {
        /** Weniger ist nur ein Rundungsfehler. */
        const val MIN = 0.000001
    }
}

object ShoppingList {
    /** Größe und Zustand ändern nichts daran, was im Wagen landet. */
    private val adjectives = Regex("""^(?:(?:mittelgroß|groß|klein|mittler|frisch|reif|gerieben|gehackt|gewürfelt)e[rsn]?\s+)+""")

    /** Vergleichsschlüssel: "Zwiebeln" und "Zwiebel" sind dieselbe Zutat. */
    fun key(name: String): String = name.lowercase().replace(adjectives, "").replace(rx("""\s+"""), " ").trim().split(" ").joinToString(" ") { w ->
        Plural.singular(w) ?: if (w.length > 4 && (w.endsWith("en") || w.endsWith("eln") || w.endsWith("ern"))) w.dropLast(1) else w
    }

    /** Nur, was im Topf landet: "kleine Dosen Tomatenmark" → "tomatenmark" */
    internal fun bare(name: String): String = name.lowercase().replace(adjectives, "").let { n -> if (' ' in n && IngredientParser.isUnit(n.substringBefore(' '))) n.substringAfter(' ') else n }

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
            shares = sum(old.shares + new.shares),
        )
        return items.map { if (it.id == old.id) sum else it }
    }

    /** Ein Anteil je Gericht und Termin */
    private fun sum(shares: List<Share>) = shares.groupBy { Triple(it.dish, it.day, it.event) }.values
        .map { same -> same.reduce { a, b -> a.copy(amount = if (a.amount != null && b.amount != null) a.amount + b.amount else null) } }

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

    /** Verschobene Termine: [now] nennt zu einem Anteil die neue Kennung seines Termins und den neuen Tag. */
    fun follow(items: List<ShoppingItem>, now: (Share) -> Pair<String, Long>?): List<ShoppingItem> =
        items.map { item -> item.copy(shares = item.shares.map { s -> now(s)?.let { (event, day) -> s.copy(event = event, day = day) } ?: s }) }

    /** Ein Termin fällt weg oder bekommt ein anderes Gericht. Schon Abgehaktes bleibt stehen, außer mit [all]. */
    fun withdraw(items: List<ShoppingItem>, all: Boolean = false, isGone: (String) -> Boolean): List<ShoppingItem> =
        items.mapNotNull { item -> if (item.checked && !all) item else item.without { it.event?.let(isGone) == true } }

    /** Offene Zutaten, die direkt aus dem Rezept [dish] kamen, gehören jetzt zu diesem Termin, und damit gilt sein Tag. Abgehaktes kann vom letzten Mal sein. */
    fun claim(items: List<ShoppingItem>, dish: String, event: String, day: Long): List<ShoppingItem> = items.map { i ->
        if (i.checked) i else i.copy(shares = sum(i.shares.map { if (it.isLoose && it.dish == dish) it.copy(event = event, day = day) else it }))
    }

    /**
     * Steht schon auf der Liste, was der Termin mit den Zutaten [new] braucht? Infrage kommen nur Anteile, für die [isFree] gilt, abgehakt oder nicht.
     * Reichen sie für alles außer Vorräten und dem, was mit [bought] schon gekauft ist, gehören sie ab jetzt zu ihm. Fehlt etwas, ist das Ergebnis null.
     */
    fun adopt(items: List<ShoppingItem>, new: List<ShoppingItem>, bought: Set<String> = emptySet(), isFree: (Share) -> Boolean): List<ShoppingItem>? {
        val needs = new.filter { !it.home }.ifEmpty { return null }.filter { key(it.name) !in bought }.flatMap { i -> i.shares.map { i to it } }
        return needs.fold(items) { list, (need, mine) ->
            var missing = mine.amount
            var done = false
            list.map { item ->
                if (item.home || key(item.name) != key(need.name)) item else item.copy(shares = sum(item.shares.flatMap { s ->
                    val (wanted, there) = missing to s.amount
                    if (done || !isFree(s)) listOf(s)
                    // Anders gemessen oder ohne Menge: Dann genügt, dass es dafür auf der Liste steht.
                    else if (wanted == null || there == null || item.unit != need.unit) { done = true; listOf(mine.copy(amount = there)) }
                    else {
                        missing = maxOf(wanted - there, 0.0)
                        done = wanted - there < ShoppingItem.MIN
                        listOfNotNull(mine.copy(amount = minOf(wanted, there)), s.copy(amount = there - wanted).takeIf { there - wanted >= ShoppingItem.MIN })
                    }
                }))
            }.also { if (!done) return null }
        }
    }

    // ---- Schon übernommene Termine: Ändert sich einer im Kalender, kommt nur der Unterschied auf die Liste. ----

    /** Nur die Anteile, für die [keep] gilt */
    fun of(items: List<ShoppingItem>, keep: (Share) -> Boolean): List<ShoppingItem> = items.filter { it.shares.any(keep) }.mapNotNull { i -> i.without { !keep(it) } }

    /** Eine Zutat für ein Gericht. Verrechnen lässt sich nur, was in derselben Einheit gemessen ist. */
    private data class Need(val dish: String, val name: String, val unit: String, val measured: Boolean)

    private fun need(item: ShoppingItem, share: Share) = Need(share.dish, key(item.name), item.unit, item.amount != null)

    /** Zutat → was davon gebraucht wird, als Posten nur für dieses Gericht */
    private fun needs(items: List<ShoppingItem>): Map<Need, ShoppingItem> = items.flatMap { i -> i.shares.map { need(i, it) to i.part(listOf(it), it.amount) } }
        .groupBy({ it.first }, { it.second }).mapValues { (_, same) ->
            same.reduce { a, b -> a.copy(amount = if (a.amount != null && b.amount != null) a.amount + b.amount else null, home = a.home && b.home) }
        }

    private fun isSame(a: Map<Need, ShoppingItem>, b: Map<Need, ShoppingItem>) = a.keys == b.keys && a.all { (need, item) ->
        val other = b.getValue(need)
        item.home == other.home && (item.amount == null) == (other.amount == null) && abs((item.amount ?: 0.0) - (other.amount ?: 0.0)) < ShoppingItem.MIN
    }

    /** Nimmt [by] vom offenen Anteil des Termins weg, bei null alles. */
    private fun less(items: List<ShoppingItem>, event: String, need: Need, by: Double?): List<ShoppingItem> = items.mapNotNull { item ->
        val share = if (item.checked) null else item.shares.firstOrNull { it.event == event && need(item, it) == need }
        if (share == null) item else item.less(share, by)
    }

    /**
     * Setzt die Zutaten eines Termins auf die Liste. [old] ist, was er beim letzten Mal brachte; null, wenn er noch nicht übernommen war.
     * Hat er sich seither geändert, zählt nur der Unterschied: Was gekauft oder gelöscht ist, kommt nicht wieder. Hat er sich nicht geändert, kommt nur dazu, was auf der Liste fehlt.
     */
    fun take(items: List<ShoppingItem>, event: String, old: List<ShoppingItem>?, new: List<ShoppingItem>): List<ShoppingItem> {
        val (from, to) = listOf(old.orEmpty(), new).map { list -> list.flatMap { it.sources }.distinct().singleOrNull() }
        val now = needs(new)
        // Heißt das einzige Gericht jetzt anders, sind es trotzdem dieselben Zutaten. Gekauftes, das es nicht mehr braucht, war für das alte.
        fun rename(list: List<ShoppingItem>, isMine: (Share) -> Boolean = { true }) = if (from == null || to == null || from == to) list
            else list.map { i ->
                i.copy(shares = i.shares.map { s -> s.copy(dish = to).takeIf { s.dish == from && isMine(s) && (!i.checked || need(i, it) in now) } ?: s })
            }
        fun put(list: List<ShoppingItem>, item: ShoppingItem) = merge(list, item.copy(id = nextId(list)))

        var list = rename(items) { it.event == event }
        val before = needs(rename(old.orEmpty()))
        val changed = old != null && !isSame(before, now)
        val had = if (changed) before else needs(of(list) { it.event == event })
        if (changed) for (need in had.keys - now.keys) list = less(list, event, need, null)
        for ((need, item) in now) {
            val was = had[need]
            val more = if (item.amount == null || was?.amount == null) 0.0 else item.amount - was.amount
            if (was == null) list = put(list, item)
            else if (changed && was.home != item.home) {
                val rest = less(list, event, need, null)
                // Steht nichts mehr offen da, ist es gekauft oder gelöscht. Nur was plötzlich fehlt, kommt dann noch auf die Liste.
                val isDone = rest == list && (item.home || list.any { i -> i.checked && i.shares.any { it.event == event && need(i, it) == need } })
                if (!isDone) list = put(rest, item)
            } else if (more > ShoppingItem.MIN) list = put(list, item.part(item.shares.map { it.copy(amount = more) }, more))
            else if (changed && more < -ShoppingItem.MIN) list = less(list, event, need, -more)
        }
        return list
    }

    /** Was an den Zutaten anders ist, in Worten; null, wenn sich für die Liste nichts ändert */
    fun changes(old: List<Ingredient>, new: List<Ingredient>): String? {
        val (was, now) = listOf(old, new).map { list -> addRecipe(emptyList(), list, "").groupBy { key(it.name) } }
        fun List<ShoppingItem>.amount() = map { it.amountText }.filter { it.isNotEmpty() }.joinToString(" + ")
        val words = now.mapNotNull { (key, items) ->
            val name = items[0].name
            val before = was[key] ?: return@mapNotNull "neu " + "${items.amount()} $name".trim()
            val (amount, last) = items.amount() to before.amount()
            val home = items.all { it.home }
            when {
                amount == last -> if (home == before.all { it.home }) null else if (home) "$name schon da" else "$name nicht mehr da"
                last.isEmpty() -> "jetzt $amount $name"
                amount.isEmpty() -> "$name ohne Menge"
                else -> "$amount statt $last ${before[0].name}"
            }
        } + (was - now.keys).values.map { "ohne ${it[0].name}" }
        return if (words.isEmpty()) null else if (words.size <= 4) words.joinToString() else words.take(3).joinToString() + " und ${words.size - 3} weitere"
    }

    /** Gericht → erster Kochtag */
    fun due(items: List<ShoppingItem>): Map<String, Long> =
        items.flatMap { it.shares }.filter { it.dish.isNotEmpty() && it.day != null }.groupBy { it.dish }.mapValues { (_, shares) -> shares.minOf { it.day!! } }

    const val SHARED = "Für mehrere Gerichte"
    const val OWN = "Selbst eingetragen"

    /**
     * Offene Einkäufe in Gruppen: nach Gericht oder nach Supermarktbereich. [due] nennt zu Gerichten den Kochtag.
     * Selbst Eingetragenes ist wichtig und zeitlos, es steht ganz oben. Dann kommt, was zuerst fällig ist, der Rest in der Reihenfolge des Hinzufügens.
     */
    fun groups(items: List<ShoppingItem>, byDish: Boolean, due: Map<String, Long> = emptyMap()): List<Pair<String, List<ShoppingItem>>> {
        val open = items.filter { !it.checked && !it.home }
        val aisle = compareBy<ShoppingItem>({ Categories.order.indexOf(it.category) }, { it.name.lowercase() })
        if (!byDish) return open.sortedWith(aisle).groupBy { it.category }.toList()
        fun rank(title: String) = when (title) { OWN -> 0; SHARED -> 2; else -> 1 }
        // Was mehrere Gerichte brauchen, muss zum ersten davon da sein.
        fun title(item: ShoppingItem) = if (item.isOwn) OWN else item.sources.run { singleOrNull() ?: filter { it in due }.minByOrNull { due.getValue(it) } ?: SHARED }
        return open.sortedBy { it.id }.groupBy(::title).toList()
            .sortedWith(compareBy({ rank(it.first) }, { due[it.first] ?: Long.MAX_VALUE })).map { (title, group) -> title to group.sortedWith(aisle) }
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
