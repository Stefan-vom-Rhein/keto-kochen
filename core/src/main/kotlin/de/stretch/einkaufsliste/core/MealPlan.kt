package de.stretch.einkaufsliste.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Was für jeden Tag gilt */
data class Rules(val food: Food = Food.ALL, val minutes: Int? = null, val favorites: Boolean = false, val without: List<Wish> = emptyList(), val every: List<Wish> = emptyList()) {
    internal fun isAllowed(dish: Dish) = without.all { it.fits(dish) }
    internal fun fits(dish: Dish) = food.fits(dish) && dish.isWithin(minutes) && (!favorites || dish.favorite) && isAllowed(dish) && every.all { it.fits(dish) }

    /** Ein ausdrücklicher Wunsch geht vor, wenn er den Vorgaben selbst widerspricht ("vegetarisch, einmal Fisch") oder das Gericht beim Namen nennt. Ausgeschlossenes kommt nie. */
    internal fun yieldsTo(wish: Wish, dish: Dish) = isAllowed(dish) && (food.fits(dish) || wish.taste.breaks(food) || dish.isNamed(wish))

    /** Was ein so gewünschtes Gericht nicht einhält */
    internal fun conflict(wish: Wish, dish: Dish): String? = when {
        !food.fits(dish) && !wish.taste.breaks(food) -> "ist nicht ${food.label.lowercase()}"
        !dish.isWithin(minutes) && wish.minutes == null -> dish.minutes?.let { "braucht $it Minuten" } ?: "nennt keine Zeit"
        favorites && !dish.favorite -> "ist kein Favorit"
        else -> null
    }
}

private fun Dish.isNamed(wish: Wish) = !wish.taste.isEmpty && !wish.taste.isGeneral && Planner.score(title, wish.text) >= Planner.THRESHOLD

/**
 * Ein Tag im Plan. [taken]: Dieser Termin steht schon im Kalender und bleibt, wie er ist; [known] ist sein Gericht. [event]: eigener Termin der App, den sie ändern darf.
 * [text]: gewünschtes Gericht, zu dem es kein Rezept gibt. [loose]: Der Wunsch gilt nicht genau diesem Tag. [pinned]: von Hand ausgesucht.
 */
data class PlanDay(
    val date: LocalDate, val dish: Dish? = null, val text: String? = null, val wish: Wish? = null, val people: Int? = null, val free: Boolean = false,
    val taken: String? = null, val known: Dish? = null, val event: Long? = null, val pinned: Boolean = false, val loose: Boolean = false,
    /** Schon abgelehnt; kommt erst wieder, wenn sonst nichts mehr passt */
    internal val rejected: Set<String> = emptySet(),
    /** Wie der Tag vor einem Tausch aussah, falls sich nichts anderes findet */
    internal val last: PlanDay? = null,
) {
    val title get() = dish?.title ?: text
    val isOpen get() = title == null && !free && taken == null
    internal val meal get() = dish ?: known

    internal fun emptied() = copy(dish = null, text = null, free = false, pinned = false)
    internal fun swapped(new: Wish?) = emptied().copy(wish = new ?: wish, loose = new == null && loose, last = takeIf { title != null }, rejected = (if (new == null) rejected else emptySet()) + setOfNotNull(dish?.id))
    internal fun cancelled() = emptied().copy(free = true, wish = null, loose = false)
}

/** Speiseplan des Koch-Agenten. Wählt nur unter vorhandenen Rezepten und ohne KI: erst die Wünsche zu festen Tagen, dann die zu irgendeinem Tag, dann der Rest nach Punkten. */
data class MealPlan(
    val days: List<PlanDay>, val rules: Rules = Rules(), val people: Int? = null, val errands: List<Errand> = emptyList(), val seed: Long = 0, val notes: List<String> = emptyList(),
    /** Es gab schon einen Vorschlag; ab jetzt wird nachgebessert. */
    val isFilled: Boolean = false,
    /** Wünsche, die noch keinen Tag haben */
    internal val some: List<Wish> = emptyList(),
) {
    /** Was es zu wählen gibt. [recent]: Gericht → Tage, an denen es im Kalender steht. [taken]: Tage, die dort schon belegt sind. */
    class Kitchen(val dishes: List<Dish>, val recent: Map<String, List<LocalDate>> = emptyMap(), val taken: Map<LocalDate, PlanDay> = emptyMap())

    /** Übernimmt einen Wunsch in Worten. Was schon passt, bleibt stehen. */
    fun ask(text: String, today: LocalDate, kitchen: Kitchen): MealPlan {
        val request = PlanRequest.read(resolve(text), today, days.map { it.date }, !isFilled)
        if (request.isEmpty) return if (isFilled) copy(notes = request.notes.ifEmpty { listOf("Das habe ich nicht verstanden. Nenn zum Beispiel einen Tag, ein Gericht oder eine Zutat.") }) else fill(kitchen, request.notes)
        val plan = apply(request, kitchen)
        val end = today.plusDays(AHEAD)
        val (days, errands) = plan.days.filter { it.date >= today && it.date < end } to plan.errands.filter { it.date >= today && it.date < end }
        val note = "Geplant wird ab heute und höchstens $AHEAD Tage voraus."
        return if (days.size + errands.size == plan.days.size + plan.errands.size) plan else if (days.isEmpty()) copy(notes = listOf(note)) else plan.copy(days = days, errands = errands, notes = plan.notes + note)
    }

    /** "tausche die Lasagne gegen Fisch": Statt des Tages darf auch das geplante Gericht genannt sein. */
    private fun resolve(text: String): String {
        /** Tag des Gerichts, das am Anfang von [words] steht, und wie viele Wörter es nennen */
        fun find(words: List<String>): Pair<PlanDay, Int>? {
            // Mit "auf" oder "zum Samstag" endet kein Name.
            val ends = (words.size.coerceAtMost(8) downTo 1).filter { Planner.tokens(words[it - 1]).isNotEmpty() && Taste.bare(words[it - 1]).isNotEmpty() }
            fun find(isMeant: (String) -> ((PlanDay) -> Boolean)?) = ends.firstNotNullOfOrNull { n -> isMeant(words.take(n).joinToString(" "))?.let { days.firstOrNull(it) }?.let { it to n } }
            return find { said -> Planner.tokens(said).let { name -> { d -> d.title?.let { Planner.tokens(it) }?.let { title -> name.all { w -> title.any { it == w || w.length >= 4 && w in it } } } == true } } }
                // "tausche den Fisch"
                ?: find { said -> Wish.of(said)?.takeIf { it.taste.isGeneral }?.let { wish -> { d -> d.dish?.let { wish.fits(it) } == true } } }
        }
        fun words(text: String) = text.trim().split(rx("""\s+""")).filter { it.isNotEmpty() }
        val first = verbFirst.replace(leave.replace(text, "$1 weglassen")) { m ->
            val (verb, name) = m.destructured
            val words = words(name)
            val (day, n) = find(words) ?: return@replace m.value
            val rest = words.drop(n).joinToString(" ")
            if (verb.endsWith("statt", true)) "tausche ${day.date} gegen $rest" else "$verb ${day.date} $rest"
        }
        return verbLast.replace(first) { m ->
            val (name, verb) = m.destructured
            // "Pilze weglassen" meint die Zutat, "Lasagne weglassen" das Gericht.
            if (rx("""(?:raus|weglassen)$""", RegexOption.IGNORE_CASE).containsMatchIn(verb) && Wish.of(name)?.taste?.isGeneral == true) return@replace " ohne $name"
            val words = words(name)
            val (day, n) = find(words) ?: return@replace m.value
            if (n < words.size) m.value else "${day.date} $verb"
        }
    }

    fun apply(request: PlanRequest, kitchen: Kitchen): MealPlan {
        val notes = request.notes.toMutableList()
        var plan = copy(notes = emptyList())
        (request.days ?: request.only.takeIf { !isFilled })?.let { plan = plan.span(it, kitchen) }
        // Genannte Tage außerhalb des Zeitraums kommen dazu.
        val named = request.fixed.keys + request.free + request.changes.filterIsInstance<PlanRequest.Change.Move>().map { it.to } - plan.days.map { it.date }.toSet()
        if (named.isNotEmpty()) plan = plan.span((plan.days.map { it.date } + named).sorted(), kitchen)

        // Was es gar nicht gibt, darf nicht jeden Tag leeren.
        val (every, unknown) = request.every.partition { w -> kitchen.dishes.any { w.fits(it) } }
        unknown.forEach { notes += "Nichts Passendes zu „${it.text}“ gefunden." }
        plan = plan.copy(people = request.people ?: people, errands = (errands + request.errands).distinct(), some = plan.some + request.some).under(rules.copy(
            food = request.food ?: rules.food, minutes = request.minutes ?: rules.minutes, favorites = request.favorites ?: rules.favorites,
            without = (rules.without + request.without).distinct(), every = (rules.every + every).distinct()), kitchen)
        if (request.again) plan = plan.copy(seed = seed + 1, days = plan.days.map { if (it.event == null && !it.pinned && !it.free) it.emptied() else it })

        fun edit(date: LocalDate, change: (PlanDay) -> PlanDay) {
            val old = plan.days.firstOrNull { it.date == date }
            when {
                old == null -> notes += "${name(date)} gehört nicht zum Plan."
                old.taken != null -> notes += taken(old)
                else -> plan = plan.copy(days = plan.days.map { if (it.date == date) change(it) else it })
            }
        }
        request.fixed.forEach { (date, f) -> edit(date) { d ->
            val people = f.people ?: d.people
            when {
                f.wish == null -> d.copy(people = people)
                d.dish != null && f.wish.isMetBy(d.dish, kitchen) -> d.copy(wish = f.wish, loose = false, people = people)
                else -> d.emptied().copy(wish = f.wish, loose = false, people = people, last = d.takeIf { it.title != null })
            }
        } }
        request.free.forEach { date -> edit(date) { it.cancelled() } }
        for (change in request.changes) when (change) {
            is PlanRequest.Change.Swap -> edit(change.date) { it.swapped(change.wish) }
            is PlanRequest.Change.Remove -> edit(change.date) { it.cancelled() }
            is PlanRequest.Change.Move -> plan = plan.move(change.from, change.to, notes)
        }
        return plan.fill(kitchen, notes)
    }

    /** Andere Vorgaben. Sie gehen vor älteren Wünschen: Nach "ohne Fisch" oder "vegetarisch" bleibt der Fischtag nicht, wie er ist. */
    fun under(new: Rules, kitchen: Kitchen): MealPlan {
        val plan = copy(rules = new)
        fun isOutdated(wish: Wish) = plan.matching(wish, kitchen).isEmpty() || new.food != rules.food && wish.taste.breaks(new.food)
        return if (new == rules) plan else plan.copy(days = days.map { d -> if (d.wish != null && d.dish != null && isOutdated(d.wish)) d.copy(wish = null, loose = false) else d })
    }

    /** Anderer Zeitraum: Tage, die bleiben, behalten ihr Gericht. Fällt "einmal Fisch" mit seinem Tag weg, kommt der Fisch an einem anderen. */
    fun span(dates: List<LocalDate>, kitchen: Kitchen): MealPlan {
        val (kept, gone) = days.partition { it.date in dates }
        val old = kept.associateBy { it.date }
        val events = kept.mapNotNull { it.event }.toSet()
        return copy(days = dates.map { date -> old[date] ?: kitchen.taken[date]?.takeIf { it.event == null || it.event !in events } ?: PlanDay(date) }, some = some + gone.filter { it.loose }.mapNotNull { it.wish })
    }

    fun swap(date: LocalDate, kitchen: Kitchen) = on(date) { it.swapped(null) }.fill(kitchen)
    /** Der Tag bleibt frei, bis jemand etwas dafür aussucht. */
    fun remove(date: LocalDate) = on(date) { it.cancelled() }
    fun pick(date: LocalDate, dish: Dish) = on(date) { it.emptied().copy(dish = dish, pinned = true, wish = null, loose = false) }
    private fun on(date: LocalDate, change: (PlanDay) -> PlanDay) = copy(days = days.map { if (it.date == date && it.taken == null) change(it) else it }, notes = emptyList())

    private fun move(from: LocalDate, to: LocalDate, notes: MutableList<String>): MealPlan {
        val a = days.firstOrNull { it.date == from }
        val b = days.firstOrNull { it.date == to }
        listOfNotNull(a, b).firstOrNull { it.taken != null }?.let { notes += taken(it); return this }
        if (a == null || b == null || a.title == null) { notes += "Am ${name(from)} ist nichts geplant, das sich verschieben lässt."; return this }
        // Der Termin wandert mit seinem Gericht. War der andere Tag leer oder frei, ist es danach dieser.
        val rest = if (b.title == null) PlanDay(from, free = true, event = b.event) else b.copy(date = from)
        return copy(days = days.map { when (it.date) { from -> rest; to -> a.copy(date = to); else -> it } })
    }

    /** Füllt offene Tage und ersetzt, was nicht mehr zu den Vorgaben passt. Von Hand Gewähltes und schon Eingetragenes bleibt. */
    fun fill(kitchen: Kitchen, before: List<String> = emptyList()): MealPlan {
        val notes = before.toMutableList()
        fun isRight(d: PlanDay, dish: Dish) = if (d.wish == null) rules.fits(dish) else d.wish.fits(dish) && (rules.fits(dish) || rules.yieldsTo(d.wish, dish))
        fun realistic(wish: Wish) = wish.first?.takeIf { matching(wish, kitchen).isEmpty() && matching(it, kitchen).isNotEmpty() }?.also { notes += "Zu „${wish.text}“ gibt es kein einzelnes Rezept, geplant ist „${it.text}“." } ?: wish
        val days = days.map { d -> if (d.dish == null || d.pinned || d.event != null || isRight(d, d.dish)) d else d.emptied() }.map { d -> if (d.isOpen && d.wish != null) d.copy(wish = realistic(d.wish)) else d }.toMutableList()

        /** Das beste noch nicht verplante Gericht für diesen Tag */
        fun choose(i: Int, candidates: List<Dish>, wish: Wish? = null): Dish? {
            val used = days.mapNotNull { it.meal?.id }.toSet()
            val fresh = candidates.filter { it.id !in used }
            val left = fresh.filter { it.id !in days[i].rejected }.ifEmpty { fresh }
            return left.filter { wish?.isNameOf(it) == true }.ifEmpty { left }.maxByOrNull { points(it, i, days, kitchen, wish) }
        }
        fun isMovable(d: PlanDay) = d.wish == null && !d.pinned && d.event == null && d.dish != null
        fun warn(d: PlanDay) { rules.conflict(d.wish!!, d.dish!!)?.let { notes += "${name(d.date)}: „${d.dish.title}“ $it." } }

        // Wünsche mit wenig Auswahl zuerst, sonst nimmt ihnen ein anderer Tag das einzige passende Gericht weg.
        for (i in days.indices.filter { days[it].isOpen && days[it].wish != null }.sortedBy { matching(days[it].wish!!, kitchen).size }) {
            val d = days[i]
            val wish = d.wish!!
            val candidates = matching(wish, kitchen)
            var dish = choose(i, candidates, wish)
            fun rank(dish: Dish?) = if (dish == null) 0 else if (dish.id in d.rejected) 1 else if (!wish.isNameOf(dish)) 2 else 3
            // Steht Passenderes schon an einem Tag ohne eigenen Wunsch, zieht es um.
            val from = days.indices.filter { isMovable(days[it]) && days[it].dish in candidates }.maxByOrNull { rank(days[it].dish) }
            if (from != null && rank(days[from].dish) > rank(dish)) { dish = days[from].dish; days[from] = days[from].emptied() }
            days[i] = when {
                dish != null -> d.copy(dish = dish).also { warn(it) }
                // Ein bestimmtes Gericht kann auch ohne Rezept im Kalender stehen.
                wish.taste.isName && kitchen.dishes.none { wish.fits(it) } -> d.copy(text = wish.text.replaceFirstChar { it.uppercase() }).also { notes += "Zu „${wish.text}“ gibt es kein Rezept." }
                else -> d.also { notes += "${name(d.date)}: Nichts Passendes zu „${wish.text}“ gefunden." }
            }
        }

        // Jeder Wunsch braucht einen eigenen Tag, zwei Mal Fisch also zwei.
        val waiting = some.map { realistic(it) }.filter { wish ->
            val i = days.indices.firstOrNull { i -> days[i].wish == null && !days[i].free && days[i].meal?.let { wish.isMetBy(it, kitchen) } == true } ?: return@filter true
            days[i] = days[i].copy(wish = wish, loose = true)
            false
        }
        for (wish in waiting.sortedBy { matching(it, kitchen).size }) {
            val candidates = matching(wish, kitchen)
            val places = days.indices.filter { days[it].isOpen && days[it].wish == null }.ifEmpty { days.indices.filter { isMovable(days[it]) } }
            val best = places.mapNotNull { i -> choose(i, candidates, wish)?.let { Triple(i, it, points(it, i, days, kitchen, wish)) } }.maxByOrNull { it.third }
            if (best != null) days[best.first] = days[best.first].emptied().copy(dish = best.second, wish = wish, loose = true).also { warn(it) }
            else notes += if (candidates.isEmpty()) "Nichts Passendes zu „${wish.text}“ gefunden." else if (places.isEmpty()) "Für „${wish.text}“ ist kein Tag mehr frei." else "Zu „${wish.text}“ gibt es kein weiteres Rezept."
        }

        val main = kitchen.dishes.filter { it.isMain && rules.fits(it) }
        for (i in days.indices) if (days[i].isOpen && days[i].wish == null) choose(i, main)?.let { days[i] = days[i].copy(dish = it) }

        for ((i, d) in days.withIndex()) {
            val last = d.last ?: continue
            if (d.isOpen) days[i] = d.copy(dish = last.dish, text = last.text, wish = last.wish, loose = last.loose, pinned = last.pinned)
            if (days[i].title == last.title) notes += "${name(d.date)}: Etwas anderes Passendes gibt es nicht."
        }
        val missing = days.count { it.isOpen && it.wish == null }
        if (missing > 0) notes += if (main.isEmpty()) "Kein Rezept passt zu allen Vorgaben." else "Für ${if (missing == 1) "einen Tag" else "$missing Tage"} fehlt ein passendes Rezept. Kein Gericht kommt doppelt vor."
        return copy(days = days.map { it.copy(last = null) }, notes = notes.distinct(), some = emptyList(), isFilled = true)
    }

    /** Gibt es ein Rezept, das genau so heißt, zählt nur dieses. */
    private fun Wish.isMetBy(dish: Dish, kitchen: Kitchen) = fits(dish) && (isNameOf(dish) || kitchen.dishes.none { isNameOf(it) })

    /** Erst, was auch die Vorgaben erfüllt, sonst, wovor sie zurücktreten */
    private fun matching(wish: Wish, kitchen: Kitchen): List<Dish> {
        val all = kitchen.dishes.filter { wish.fits(it) && rules.isAllowed(it) }
        val main = all.filter { it.isNamed(wish) }.ifEmpty { all.filter { it.isMain } }
        return main.filter { rules.fits(it) }.ifEmpty { main.filter { rules.yieldsTo(wish, it) } }
    }

    /** Zufall, der bei gleichem Startwert gleich bleibt, dazu Favoriten, Abwechslung zum Nachbartag und Abstand zum letzten Mal */
    private fun points(dish: Dish, i: Int, days: List<PlanDay>, kitchen: Kitchen, wish: Wish?): Double {
        val date = days[i].date
        fun distance(other: LocalDate) = abs(ChronoUnit.DAYS.between(date, other))
        var points = chance(dish)
        if (dish.favorite) points += 0.4
        if (wish?.isTitleOf(dish) == true) points += 1.0
        for (other in days) if (distance(other.date) == 1L) other.meal?.let { points -= 0.6 * (it.theme intersect dish.theme).size }
        // Für die Tage im Plan zählt, was dort jetzt steht, nicht der Kalender.
        kitchen.recent[dish.id]?.filter { day -> days.none { it.date == day } }?.minOfOrNull { distance(it) }?.let { if (it < RECENT) points -= 1.5 * (RECENT - it) / RECENT }
        return points
    }

    /** Gleichmäßig verteilt zwischen 0 und 1, für denselben Startwert immer gleich (SplitMix64) */
    private fun chance(dish: Dish): Double {
        var z = seed * -0x61c8864680b583ebL + dish.id.hashCode() * 0x2545F4914F6CDD1DL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return ((z xor (z ushr 31)) ushr 11) / (1L shl 53).toDouble()
    }

    companion object {
        /** So viele Tage lang gilt ein Gericht als kürzlich gegessen. */
        const val RECENT = 21L
        /** Weiter schaut die App im Kalender nicht voraus. */
        const val AHEAD = 90L

        fun start(dates: List<LocalDate>, kitchen: Kitchen, seed: Long, people: Int? = null, rules: Rules = Rules()) = MealPlan(emptyList(), rules, people, seed = seed).span(dates, kitchen)

        private val names = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
        fun name(date: LocalDate) = names[date.dayOfWeek.value - 1]
        private fun taken(day: PlanDay) = "${name(day.date)}: „${day.taken}“ steht schon im Kalender und bleibt."

        private val leave = Regex("""(?<!\p{L})lass\p{L}*\s+(?:(?:bitte|den|die|das|mal)\s+)*([^,;\n]+?)\s+(?:bitte\s+)?(?:weg|raus|aus)(?!\p{L})""", RegexOption.IGNORE_CASE)
        private val verbFirst = Regex("""(?<!\p{L})((?:ver)?tausch\p{L}*|ersetz\p{L}*|streich\p{L}*|lösch\p{L}*|entfern\p{L}*|(?:ver)?schieb\p{L}*|verleg\p{L}*|(?:an)?statt)\s+(?:(?:bitte|das|die|den|dem|der)\s+)*([^,;\n]+)""", RegexOption.IGNORE_CASE)
        private val verbLast = Regex("""(?<=^|[,;\n])\s*(?:(?:bitte|das|die|den)\s+)*([^,;\n]+?)\s+((?:bitte\s+)?(?:(?:aus)?tauschen|ersetzen|streichen|löschen|entfernen|raus|weglassen)|(?:auf|am|zu)\s+[^,;\n]+?\s+verschieben)(?=\s*(?:$|[,;.\n!?]))""", RegexOption.IGNORE_CASE)
    }
}
