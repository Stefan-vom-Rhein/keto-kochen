package de.stretch.einkaufsliste.core

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate

private val ignore = RegexOption.IGNORE_CASE

/** Was ein Tag oder irgendein Tag bringen soll: "Fisch", "was mit Hähnchen", "Lasagne". [first]: Zu "Fisch und Salat" gibt es selten ein einzelnes Rezept, dann zählt das Erste. */
class Wish private constructor(val text: String, internal val taste: Taste, internal val minutes: Int?, internal val first: Wish?) {
    internal fun fits(dish: Dish) = (taste.isEmpty || taste.fits(dish)) && dish.isWithin(minutes)
    /** Steht das Gewünschte schon im Namen? Wer Fisch möchte, denkt eher an Lachs als an ein Omelett mit "Scampi oder Chorizo". */
    internal fun isTitleOf(dish: Dish) = !taste.isEmpty && taste.fits(dish.copy(ingredients = emptyList()))
    /** Ist genau dieses Rezept gemeint? */
    internal fun isNameOf(dish: Dish) = !taste.isEmpty && !taste.isGeneral && (Planner.isSame(dish.title, text) || taste.isNameOf(dish))
    override fun equals(other: Any?) = other is Wish && other.text == text && other.minutes == minutes
    override fun hashCode() = text.hashCode()
    override fun toString() = text

    companion object {
        /** null, wenn nur Füllwörter dastehen */
        internal fun of(text: String, minutes: Int? = null): Wish? {
            if (Taste.bare(text).isEmpty() && minutes == null) return null
            fun part(joint: Regex) = text.split(joint).filter { Taste.bare(it).isNotEmpty() }.takeIf { it.size > 1 && !Taste.isNegative(text) }?.let { of(it[0], minutes) }
            // "Spaghetti mit Tomatensoße" ist ein bestimmtes Gericht, "Fisch mit Kartoffeln" eine Richtung.
            val first = part(rx("""\s+und\s+""", ignore)) ?: part(rx("""\s+mit\s+""", ignore))?.takeIf { it.taste.isGeneral }
            return Wish(Taste.label(text).ifEmpty { "höchstens $minutes Minuten" }, Taste(text), minutes, first)
        }
    }
}

/** Einkauf ohne Gericht: "Samstag Drogerie: Klopapier, Katzenfutter" */
data class Errand(val date: LocalDate, val title: String, val items: List<String>)

/** Ein Wunsch in Worten, zerlegt. Gelesen wird ohne KI: feste Wörter und Muster, alles andere gilt als Name eines Gerichts oder einer Zutat. */
class PlanRequest internal constructor(
    /** Ausdrücklich genannter Zeitraum */
    val days: List<LocalDate>?,
    /** Nur einzelne Tage genannt: "morgen", "Montag und Mittwoch". Gilt als Zeitraum, solange es noch keinen Plan gibt. */
    val only: List<LocalDate>?,
    val people: Int?, val food: Food?, val minutes: Int?, val favorites: Boolean?,
    val without: List<Wish>, val every: List<Wish>, val some: List<Wish>, val fixed: Map<LocalDate, Fixed>, val free: Set<LocalDate>,
    val changes: List<Change>, val errands: List<Errand>, val again: Boolean,
    /** Was nicht zu verstehen oder nicht zu prüfen war */
    val notes: List<String>,
) {
    data class Fixed(val wish: Wish?, val people: Int? = null)

    sealed interface Change {
        data class Swap(val date: LocalDate, val wish: Wish?) : Change
        /** Ist der andere Tag belegt, tauschen beide den Platz. */
        data class Move(val from: LocalDate, val to: LocalDate) : Change
        data class Remove(val date: LocalDate) : Change
    }

    val isEmpty get() = days == null && only == null && people == null && food == null && minutes == null && favorites == null && without.isEmpty() && every.isEmpty() && some.isEmpty() &&
        fixed.isEmpty() && free.isEmpty() && changes.isEmpty() && errands.isEmpty() && !again

    companion object {
        const val MAX_DAYS = 31

        /** [current]: Tage des Plans, um den es geht; darin sucht "Freitag" zuerst. [isNew]: Es gibt noch keinen Vorschlag, der sich nachbessern ließe. */
        fun read(text: String, today: LocalDate, current: List<LocalDate> = emptyList(), isNew: Boolean = current.isEmpty()): PlanRequest = PlanReader(today, current, isNew).read(text)
    }
}

private object Words {
    /** Steht im Text, wo ein Zeitraum genannt war. */
    const val MARK = '\uE000'
    /** Steht, wo eine Unverträglichkeit genannt war. */
    const val ALLERGY = '\uE001'
    const val WEEKDAY = """montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag"""
    const val MONTH = """jan(?:uar)?|feb(?:ruar)?|märz|apr(?:il)?|mai|juni?|juli?|aug(?:ust)?|sept?(?:ember)?|okt(?:ober)?|nov(?:ember)?|dez(?:ember)?"""
    const val SEVERAL = """\d{1,3}|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf|vierzehn"""
    const val NUMBER = """$SEVERAL|ein(?:e[mnr]?)?|ne|(?:ein\s+)?paar"""

    val days = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
    val shortDays = days.map { it.take(2) }
    private val numbers = listOf("null", "ein", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun", "zehn", "elf", "zwölf", "dreizehn", "vierzehn").withIndex().associate { it.value to it.index } +
        mapOf("fünfzehn" to 15, "zwanzig" to 20, "dreißig" to 30, "dreissig" to 30, "vierzig" to 40, "fünfundvierzig" to 45, "sechzig" to 60, "neunzig" to 90)
    fun number(text: String): Int = text.toIntOrNull() ?: numbers[text.lowercase()] ?: if (text.endsWith("paar", true)) 3 else 1

    // ---- Schreibweisen ----

    val word = Regex("""\p{L}{4,}""")
    /** Ohne Umlaute getippt */
    val umlauts = listOf("für", "fürs", "übers", "über", "nächste", "nächsten", "nächster", "nächstes", "übermorgen", "auswärts", "täglich", "höchstens", "lösche", "löschen", "ändere", "ändern", "märz", "fünf", "zwölf",
        "hähnchen", "hühnchen", "geflügel", "nüsse", "nüssen", "käse", "gemüse", "möchte", "möchten", "hätte", "hätten", "außer", "länger").associateBy { it.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss") }
    /** Wörter, auf die es ankommt, mit dem Anfang, an dem man sie richtig geschrieben erkennt */
    val important = WEEKDAY.split('|').associateWith { it } + mapOf("auswärts" to "auswärts", "vegetarisch" to "vegetari", "wochenende" to "wochenende", "silvester" to "silvester", "tausche" to "tausch", "vertausche" to "vertausch",
        "verschiebe" to "verschieb", "streiche" to "streich", "personen" to "person", "minuten" to "minut", "favoriten" to "favorit", "hähnchen" to "hähnchen", "hühnchen" to "hühnchen")
    /** Der Punkt einer Abkürzung beendet keinen Satz. */
    val abbreviated = Regex("""(?<!\p{L})(max|min|std|ca|pers|evtl|inkl|bzw|usw)\.""", ignore)
    val clock = Regex("""(?<![\p{L}\p{N}])(?:(?:um|gegen|ab|bis)\s+)?\d{1,2}(?:[:.]\d\d)?\s*uhr(?!\p{L})|(?<!\d)\d{1,2}:\d\d(?!\d)""", ignore)
    val hurry = Regex("""(?<!\p{L})(?:nicht\s+(?:(?:so|zu|allzu)\s+)?lange?(?:\s+dauern)?|(?:nur\s+)?(?:wenig|keine?|kaum)\s+zeit|eilig|ruckzuck|zackig)(?!\p{L})""", ignore)
    val except = Regex("""(?<!\p{L})(?:alles\s+)?außer(?!\p{L})""", ignore)
    val lowCarb = Regex("""(?<!\p{L})(?:low\s+carb|(?:ohne|keine|wenig)\s+(?:kohlenhydrate|carbs)|kohlenhydratarm\p{L}*)(?!\p{L})""", ignore)
    val workdays = Regex("""(?<!\p{L})(?:unter\s+der\s+woche|werktags|wochentags|an\s+(?:werk|wochen)tagen)(?!\p{L})""", ignore)
    val family = Regex("""(?<![\p{L}\p{N}])($NUMBER)\s+erwachsenen?\s*(?:und|plus|\+|,)\s*($NUMBER)\s+kinder?n?(?!\p{L})""", ignore)
    private const val SHORT = "Mo|Di|Mi|Do|Fr|Sa|So"
    /** "Mo-Fr", "Mo: Fisch", "Mi, Fr", "Sa und So". Klein geschrieben nur am Anfang eines Teils und in einer Reihe, denn "so" ist ein Wort und "Frutti di Mare" ein Gericht. */
    val short = Regex("""(?<![\p{L}\p{N}])(?:(?i:$SHORT)(?=\.?\s*(?:-|–|bis)\s*(?i:$SHORT)(?!\p{L}))|(?:$SHORT)(?=\.?\s*:|\.\s)|(?:Mo|Di|Mi|Fr|Sa)(?!\p{L}))\.?|""" +
        """(?<=(?<!\p{L})(?i:$SHORT)\.?\s?(?:-|–|bis|und|/|,)\s?)(?i:$SHORT)(?!\p{L})\.?|(?<=[-–]\s?|bis )(?:$SHORT)(?!\p{L})\.?|(?<=^|[,;\n(]\s?|[Ww]oche |und |am |ab )(?:mo|di|mi|[Dd]o|fr|sa)(?!\p{L})\.?""")
    val feasts = mapOf("heiligabend" to "24.12.", "silvester" to "31.12.", "neujahr" to "1.1.")
    val feast = Regex("""(?<![\p{L}-])(?:heiligabend|silvester|neujahr)(?![\p{L}-])""", ignore)

    // ---- Tage ----

    /** So stehen Tage im Text, sobald sie erkannt sind. Der Buchstabe dahinter: w = nur der Wochentag genannt, e = jeder dieser Wochentage, s = Wochenende. */
    const val DAY = """@\d{4}-\d\d-\d\d[wes]?"""
    val day = Regex(DAY)
    /** Mehrere Tage gehören nur zusammen, wenn danach kein eigener Wunsch kommt: "tausche Freitag, Mittwoch Fisch" */
    const val DAYS = """$DAY(?:(?:\s*,\s*|\s+und\s+|\s+)$DAY)*(?=\s*(?:$|[,;.\n!?)]|(?:weg|aus|raus|gegen|durch|in|zu|und|bitte|doch|lieber|möchte|ich|mal|(?:et)?was|ein|noch|streichen|löschen|entfernen|weglassen|""" +
        """fällt|fallen|entfällt|(?:aus)?tauschen|ersetzen|wechseln|ändern)(?!\p{L})))"""
    val point = Regex("""(?<![\p{L}\p{N}@])(?:(?:am|an|den|dem|diesen|dieser|kommenden|kommender)\s+)*(?:(jeden|immer)\s+)?(?:(nächste[nrm]?)\s+)?(?:($WEEKDAY)(s)?(?:abends?|mittags?)?|(heute|morgen|übermorgen)(?:\s+(?:abend|mittag))?|""" +
        """(\d{4})-(\d\d)-(\d\d)|(\d{1,2})\.\s?(\d{1,2})\.(?:(\d{4}|\d\d)(?!\d))?|(\d{1,2})\.\s?($MONTH)(?:\s+(\d{4}))?)(?![\p{L}\p{N}])""", ignore)
    val nextWeek = Regex("""(?<!\p{L})(?:für\s+)?(?:die\s+|der\s+|in\s+)*(?:nächste[rn]?|kommende[rn]?)\s+woche(?!\p{L})""", ignore)
    val thisWeek = Regex("""(?<!\p{L})(?:für\s+)?(?:die\s+)?diese[rn]?\s+woche(?!\p{L})""", ignore)
    val someDays = Regex("""(?<![\p{L}\p{N}])(?<!an )(?<!davon )(?:für\s+)?(?:die\s+|den\s+)?(?:nächsten?\s+|kommenden?\s+)?($NUMBER)[\s-]*(tagen?|wochen?|monate?)(?:-\p{L}+)?(?!\p{L})""", ignore)
    /** "5 Gerichte für nächste Woche" sind die ersten fünf Tage davon. */
    val someDishes = Regex("""(?<![\p{L}\p{N}])($SEVERAL)\s+(?:(?:gericht|rezept|mahlzeit)e?n?|(?:abend)?essen)(?!\p{L})""", ignore)
    /** "drei vegetarische Tage" */
    val someSuch = Regex("""(?<![\p{L}\p{N}])($SEVERAL)\s+((?!mal\s)\p{L}+e)\s+(?:tage|abende|gerichte|rezepte|essen)(?!\p{L})""", ignore)
    val oneWeek = Regex("""(?<!\p{L})(?:für\s+)?(?:die|der|ganze|meine[nr]?|unsere[nr]?)\s+(?:ganze\s+)?woche(?!\p{L})|(?<!\p{L})(?:wochen|speise|essens)plan(?!\p{L})|^\s*woche(?!\p{L})""", ignore)
    /** "zweimal die Woche Fisch" nennt keinen Zeitraum. */
    val perWeek = Regex("""(?<![\p{L}\p{N}])((?:ein|zwei|drei|vier|fünf)mal|\d\s*(?:x|mal))\s*(?:/|die|pro|in\s+der|je|jede)\s*woche(?!\p{L})""", ignore)
    val weekend = Regex("""(?<!\p{L})(?:(?:fürs|für|übers|über|am|an|das|dem|dieses|diesem|kommendes|kommenden)\s+)*(?:(nächstes|nächsten)\s+)?wochenende(?!\p{L})""", ignore)
    val range = Regex("""(?:von\s+|vom\s+)?($DAY)\s*(?:-|–|bis(?:\s+(?:zum|einschließlich))?)\s*($DAY)""", ignore)
    val until = Regex("""(?<!\p{L})bis(?:\s+(?:zum|einschließlich))?\s+($DAY)""", ignore)
    val from = Regex("""(?<!\p{L})ab\s+($DAY)""", ignore)

    // ---- Was für einen Tag oder für alle gilt ----

    val split = Regex("""[;\n!?]+|,(?!\d)|(?<!\d)\.(?=\s|$)""")
    val away = Regex("""(?<!\p{L})(?:auswärts|(?<!-)frei|kochfrei|unterwegs|(?:essen\s+gehen|geh(?:e|en)\s+(?:wir|ich)\s+(?:aus\s+)?essen)|(?:essen|sind)\s+(?:wir|ich)\s+bei|bei\s+(?:den\s+|meinen\s+|unseren\s+|meiner\s+)?(?:oma|opa|mama|papa|mutter|eltern|schwiegereltern|freunden)|""" +
        """nicht\s+(?:da|kochen|gekocht|zu\s?hause)|verreist|weg|eingeladen|(?:wird\s+)?bestell\p{L}*|lieferdienst|restaurant|reste(?:essen|tag)?|nicht?s?\s*$|kein(?:e[ns]?)?\s+(?:kochen|essen|gericht)|keins)(?!\p{L})""", ignore)
    val people = Regex("""(?<!\p{L})(?:zu\s+(zweit|dritt|viert|fünft|sechst|siebt|acht)|für\s+(mich(?:\s+allein\p{L}*)?|eine\s+person)|für\s+(uns\s+(?:beide|zwei))|(?:für\s+|wir\s+sind\s+(?:zu\s+)?|sind\s+wir\s+(?:zu\s+)?)(?:uns\s+)?($SEVERAL)(?:\s+(?:personen?|leute|pers|esser|portionen?|erwachsene))?|""" +
        """($SEVERAL|eine?)\s+(?:personen?|leute|pers|esser|portionen?))(?![\p{L}\p{N}])(?![\s-]*(?:tag|woch|monat|min|std|stund|x(?!\p{L})|mal(?!\p{L})))""", ignore)
    val limit = Regex("""(?<![\p{L}\p{N}])(?<!mindestens )(?<!über )(?<!mehr als )(?<!länger als )(?:(?:unter|höchstens|maximal|max|bis(?:\s+zu)?|weniger\s+als|nicht\s+(?:länger|mehr)\s+als|innerhalb\s+von|in|nur)\s+)*""" +
        """(\d{1,3}(?:,\d)?|½|(?:eine[rn]?\s+)?halben?|$SEVERAL|eine[rn]?|fünfzehn|zwanzig|drei(?:ß|ss)ig|vierzig|fünfundvierzig|sechzig|neunzig)[\s-]*(minuten?|min|stunden?|std)(?:-\p{L}+)?(?!\p{L})""", ignore)
    val quick = Regex("""(?<!\p{L})(?:schnell\p{L}*|fixe?s?|blitz\p{L}*)(?!\p{L})""", ignore)
    val favorite = Regex("""(?<!\p{L})(?:(?:nur|meine[nrs]?|unsere[nrs]?|aus|von|mit|den|die)\s+)*(?:favorit\p{L}*|lieblings\p{L}*)(?!\p{L})""", ignore)
    val count = Regex("""(?<![\p{L}\p{N}])(?:(?:und|mindestens|davon|an|bitte|auch|gerne?)\s+)*(?:(ein|zwei|drei|vier|fünf)mal|(\d)\s*(?:x|mal)|(?:irgend)?ein(?:e[mn]?)?\s+(?:tag|abend)|irgendwann|(?<=an |davon )($SEVERAL)(?:\s+(?:tagen?|abenden?|mal))?|($SEVERAL)\s+(?:tagen?|abenden?|mal|gerichten?|rezepten?)|($SEVERAL)(?=\s+mit\s))(?!\p{L})""", ignore)
    val atMost = Regex("""(?:nur|höchstens|maximal|max|nicht\s+(?:mehr|öfter)\s+als)\s*$""", ignore)
    val vague = Regex("""(?<!\p{L})(?:wenig\p{L}*|selten\p{L}*|kaum|nicht\s+(?:so\s+|zu\s+|allzu\s+|nur\s+)?(?:viel\p{L}*|oft|immer|jeden)|zu\s*viel\p{L}*|danach|anschließend|letzte[rns]?\s+(?:woche|mal))(?!\p{L})""", ignore)
    /** "Samstag kommt Besuch, da was Veganes": meint den Tag davor */
    val there = Regex("""^\s*(?:da|dafür|dann)\s""", ignore)
    val every = Regex("""(?<!\p{L})(?:jeden?\s+(?:tag|abend)|täglich|immer|nur|ausschließlich|alles|überall)(?!\p{L})|$MARK\s*(?=\p{L})(?!mit\s)""", ignore)
    val exclusion = Regex("""(?<!\p{L})(?:ohne|kein\p{L}*|nichts?(?:\s+mit)?)\s+(.+?)(?=\s+(?:aber|dafür|sondern|und\s+(?:nur|mit|bitte|schnell))(?!\p{L})|\s+mit\s|[()]|$)""", ignore)
    /** Die App kennt nur die Namen der Zutaten. Wer etwas nicht verträgt, darf sich darauf nicht verlassen. */
    val allergy = Regex("""(?<!\p{L})(?:(?:ohne|kein\p{L}*)\s+)?(?:(?:gluten|la[ck]tose|fru[ck]tose|histamin)\p{L}*|\p{L}*allergi\p{L}*|\p{L}*unverträglich\p{L}*)(?!\p{L})""", ignore)

    // ---- Einkäufe ----

    val errand = Regex("""(?:^|(?<=[,;\n]|\.\s))((?:\s*$DAY\s*,)?[^,;:\n]{1,80})(?<!\d):(?!\d|//)\s*([^;\n]+)""")
    val shop = Regex("""drogerie|einkauf|einkäufe|markt|apotheke|bäcker|metzger|besorg|kaufen|(?<!\p{L})(?:dm|rossmann|lidl|aldi|rewe|edeka|penny|netto|kaufland|müller)(?!\p{L})""", ignore)
    val meal = Regex("""(?<!\p{L})(?:(?:abend|mittag)?essen|abends?|mittags?|frühstück|(?:vor|haupt|nach)speise|hauptgericht|nachtisch|dessert|beilage|gerichte?|wünsche?|wunsch|(?:wochen|speise|essens)?plan)(?!\p{L})""", ignore)

    // ---- Nachbessern ----

    private const val WISH = """(?:\s+(?:gegen|durch|in|zu)\s+([^,;\n@]+?)(?=\s+und\s+(?:tausch|verschieb|streich|lösch|den\s|am\s|@)|[,;\n]|\.(?:\s|$)|$))?"""
    private const val FILL = """(?:(?:bitte|das|die|den|gericht|essen|vom|von|aus)\s+)*"""
    val switch = Regex("""(?<!\p{L})(?:ver)?tausch\p{L}*\s+$FILL($DAY)\s+(?:und|mit|gegen)\s+(?:den\s+)?($DAY)(?=\s*(?:$|[,;.\n!?)]|(?:und|bitte|aus)(?!\p{L})))|($DAY)\s+(?:und|mit)\s+($DAY)\s+(?:bitte\s+)?(?:ver)?tauschen""", ignore)
    val move = Regex("""(?<!\p{L})(?:verschieb|verleg|schieb)\p{L}*\s+$FILL($DAY)(?:\s+\p{L}+){0,3}?\s+(?:auf|zu|nach)\s+(?:den\s+)?($DAY)|($DAY)\s+(?:bitte\s+)?(?:auf|zu|nach)\s+(?:den\s+)?($DAY)\s+(?:verschieben|verlegen|schieben)""", ignore)
    val swap = Regex("""(?<!\p{L})(?:tausch|wechs[el]|ersetz|änder|austausch)\p{L}*\s+$FILL($DAYS)(?:\s+(?:bitte\s+)?aus)?$WISH""", ignore)
    val other = Regex("""($DAYS)\s+(?:(?:bitte|doch|lieber|möchte|ich|mal)\s+)*(?:(?:noch\s+)?(?:(?:et)?was|ein)\s+(?:ganz\s+)?(?:anderes|andres|neues)(?:\s+gericht)?|(?:aus)?tauschen|ersetzen|wechseln|ändern)(?:(?=\s+(?:mit|ohne|gegen|durch|in)\s)(?:\s+(?:gegen|durch|in))?([^,;\n.]+))?|""" +
        """(?<!\p{L})(?:(?:et)?was|ein)\s+(?:anderes|neues)(?:\s+gericht)?\s+(?:für\s+)?($DAYS)|($DAY)\s+(?:gegen|durch)\s+([^,;\n.@]+)""", ignore)
    /** Betrifft jeden genannten Tag, nicht nur einen davon: "am Wochenende was anderes" */
    val changing = Regex("""(?<!\p{L})(?:anderes|andres|neues|(?:aus)?tausch\p{L}*|streich\p{L}*|lösch\p{L}*|entfern\p{L}*|raus|jeweils)(?!\p{L})""", ignore)
    val remove = Regex("""(?<!\p{L})(?:streich|lösch|entfern|lass)\p{L}*\s+$FILL($DAYS)(?:\s+(?:weg|aus|raus))?|($DAYS)\s+(?:bitte\s+)?(?:streichen|löschen|entfernen|raus|weglassen|(?:fällt|fallen)\s+(?:aus|weg)|entfällt)(?!\p{L})""", ignore)
    val again = Regex("""(?<!\p{L})(?:(?:mach\s+|plane?\s+)?(?:alles|komplett|ganz)\s+(?:neu|anders)|neu\s+(?:mischen|planen|würfeln)|(?:andere|neue)\s+(?:vorschläge|gerichte|rezepte)|(?:noch\s*mal|noch\s+einmal)\s+(?:neu|von\s+vorne?))(?!\p{L})|^\s*(?:bitte\s+)?(?:neu|noch\s*mal|noch\s+einmal|(?:et)?was\s+(?:ganz\s+)?(?:anderes|neues))(?:\s+bitte)?\s*[.!]?\s*$""", ignore)
}

private class PlanReader(private val today: LocalDate, private val current: List<LocalDate>, private val isNew: Boolean) {
    private var text = ""
    private var period: List<LocalDate>? = null
    /** Ein Datum oder Wochentag genannt, nicht nur "morgen" */
    private var isDated = false

    private var people: Int? = null
    private var food: Food? = null
    private var minutes: Int? = null
    private var favorites: Boolean? = null
    private val without = mutableListOf<Wish>()
    private val every = mutableListOf<Wish>()
    private val some = mutableListOf<Wish>()
    private val fixed = LinkedHashMap<LocalDate, PlanRequest.Fixed>()
    private val free = LinkedHashSet<LocalDate>()
    private val changes = mutableListOf<PlanRequest.Change>()
    private val errands = mutableListOf<Errand>()
    private val notes = LinkedHashSet<String>()

    /** Tage, zu denen erst der nächste Teil etwas sagt: "Montag, Mittwoch und Freitag Fisch" */
    private var waiting = emptyList<LocalDate>()
    /** Tage, um die es zuletzt ging */
    private var latest = emptyList<LocalDate>()
    /** Tage, zu denen gar nichts dabeisteht */
    private val bare = LinkedHashSet<LocalDate>()
    /** "ohne Pilze, Zwiebeln und Nüsse": Der letzte Teil hat etwas ausgeschlossen. */
    private var isExcluding = false

    private val scope get() = period ?: current.ifEmpty { days(today, today.plusDays(6)) }

    fun read(input: String): PlanRequest {
        text = tidy(input)
        readPeriod()
        readErrands()
        readChanges()
        val again = Words.again.containsMatchIn(text)
        text = Words.again.replace(text, " ")
        clauses().forEach { readClause(it) }
        val only = bare.sorted().ifEmpty { if (!isDated && fixed.size == 1 && free.isEmpty()) fixed.keys.toList() else emptyList() }
        return PlanRequest(period, only.takeIf { period == null && it.isNotEmpty() && (fixed.keys + free + errands.map { e -> e.date }).all { d -> d in it } },
            people, food, minutes, favorites, without, every, some, fixed, free, changes, errands, again, notes.toList())
    }

    // ---- Schreibweisen ----

    private fun tidy(input: String): String {
        var t = cleanText(input).take(MAX_LENGTH).replace('@', ' ').replace(Words.MARK, ' ').replace(Words.ALLERGY, ' ').trim()
        t = Words.word.replace(t) { correct(it.value) }
        t = Words.abbreviated.replace(t, "$1")
        t = Words.clock.replace(t, " ")
        t = Words.hurry.replace(t, " schnell ")
        t = Words.except.replace(t, " ohne ")
        t = Words.lowCarb.replace(t, "low-carb")
        t = Words.someSuch.replace(t) { m -> if (Food.named(m.groupValues[2]) != null || Words.quick.matches(m.groupValues[2])) "${m.groupValues[1]} mal ${m.groupValues[2]}" else m.value }
        t = Words.workdays.replace(t) { Words.days.take(5).joinToString(" ", " ", " ") { day -> "jeden $day" } }
        t = Words.family.replace(t) { m -> "${Words.number(m.groupValues[1]) + Words.number(m.groupValues[2])} Personen" }
        t = Words.allergy.replace(t) { m -> notes += "„${m.value}“ kann die App nicht prüfen, denn sie kennt nur die Namen der Zutaten."; " ${Words.ALLERGY} " }
        t = Words.feast.replace(t) { m -> " ${Words.feasts.getValue(m.value.lowercase())} " }
        return Words.short.replace(t) { m -> Words.days[Words.shortDays.indexOfFirst { it.equals(m.value.trimEnd('.'), true) }] }
    }

    /** Fehlende Umlaute und kleine Tippfehler in Wörtern, auf die es ankommt: "naechste", "Mitwoch" */
    private fun correct(word: String): String {
        val w = word.lowercase()
        Words.umlauts[w]?.let { return it }
        if (w.length < 6 || Words.important.values.any { w.startsWith(it) }) return word
        return Words.important.keys.firstOrNull { isClose(w, it) } ?: word
    }

    /** Höchstens ein Buchstabe falsch, zu viel oder zu wenig oder zwei vertauscht */
    private fun isClose(a: String, b: String): Boolean {
        val same = a.zip(b).takeWhile { (x, y) -> x == y }.size
        val x = a.substring(same)
        val y = b.substring(same)
        return x.drop(1) == y.drop(1) || x.drop(1) == y || x == y.drop(1) || (x.length > 1 && y.length > 1 && x[0] == y[1] && x[1] == y[0] && x.drop(2) == y.drop(2))
    }

    // ---- Zeitraum und Tage ----

    private fun tag(date: LocalDate) = "@$date"
    private fun date(token: String) = LocalDate.parse(token.substring(1, 11))
    private fun datesIn(text: String) = Words.day.findAll(text).map { date(it.value) }.toList()
    private fun days(from: LocalDate, to: LocalDate) = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.take(PlanRequest.MAX_DAYS).toList()
    private fun tokens(dates: List<LocalDate>) = dates.joinToString(" ", " ", " ", transform = ::tag)

    /** Was im selben Satzteil sonst noch steht */
    private fun around(m: MatchResult) = text.substring(0, m.range.first).split(Words.split).last() + " " + text.substring(m.range.last + 1).split(Words.split, 2)[0]

    /** Steht da höchstens, was für alle Tage gelten kann: Ernährung, Personen, Dauer, Favoriten, Ausgeschlossenes? */
    private fun isRule(text: String): Boolean {
        val rest = listOf(Words.people, Words.limit, Words.quick, Words.favorite, Words.exclusion).fold(text) { t, rx -> rx.replace(t, " ") }
        return !Words.count.containsMatchIn(rest) && !Words.changing.containsMatchIn(rest) && Taste.bare(rest).split(' ').all { it.isEmpty() || Food.named(it) != null }
    }
    private fun isBlank(text: String) = Taste.bare(text).isEmpty() && !Words.away.containsMatchIn(text) && !Words.changing.containsMatchIn(text)

    private fun take(rx: Regex, days: (MatchResult) -> List<LocalDate>?) {
        if (period != null) return
        val (m, dates) = rx.findAll(text).firstNotNullOfOrNull { m -> days(m)?.let { m to it } } ?: return
        period = dates
        text = text.replaceRange(m.range, " ${Words.MARK} ")
    }

    private fun readPeriod() {
        text = Words.perWeek.replace(text, "$1 ")
        val monday = today.with(DayOfWeek.MONDAY)
        take(Words.nextWeek) { days(monday.plusDays(7), monday.plusDays(13)) }
        // Beim Nachbessern heißt "diese Woche ohne Fleisch" nicht, dass der Plan kürzer werden soll.
        take(Words.thisWeek) { m -> days(today, monday.plusDays(6)).takeIf { isNew || isBlank(around(m)) } }
        val isWeek = period != null
        take(Words.someDays) { m ->
            // "einen Tag Fisch" ist ein Wunsch, beim Nachbessern auch "zwei Tage Fisch".
            val n = Words.number(m.groupValues[1]) * when (m.groupValues[2][0].lowercaseChar()) { 'w' -> 7; 'm' -> 30; else -> 1 }
            if (n < 2 || !(isNew || isRule(around(m)))) null else days(today, today.plusDays(n.coerceAtMost(PlanRequest.MAX_DAYS) - 1L))
        }
        if (isNew) take(Words.oneWeek) { days(today, today.plusDays(6)) }
        else text = Words.oneWeek.replace(Words.thisWeek.replace(text, " "), " ")
        val isCounted = period != null && !isWeek
        if (isNew) Words.someDishes.find(text)?.takeIf { isRule(around(it)) }?.let { m ->
            val n = Words.number(m.groupValues[1])
            period = (period ?: days(today, today.plusDays(PlanRequest.MAX_DAYS - 1L))).take(n)
            text = text.replaceRange(m.range, " ${Words.MARK} ")
        }

        text = Words.weekend.replace(text) { m ->
            isDated = true
            val week = if (isWeek) scope.first().with(DayOfWeek.MONDAY) else if (m.groupValues[1].isNotEmpty() && today.dayOfWeek >= DayOfWeek.SATURDAY) monday.plusDays(7) else monday
            if (week.plusDays(5) < today) " ${tag(week.plusDays(6))} " else " ${tag(week.plusDays(5))}s bis ${tag(week.plusDays(6))} "
        }
        text = Words.point.replace(text) { m -> find(m)?.let { " $it " } ?: m.value }
        while (true) readRange(Words.range.find(text) ?: break)
        Words.from.find(text)?.let { m ->
            val start = date(m.groupValues[1])
            if (isNew || isBlank(around(m))) setPeriod(m, days(start, start.plusDays((if (isCounted) period!!.size else current.size.coerceIn(1, PlanRequest.MAX_DAYS).takeIf { current.isNotEmpty() } ?: 7) - 1L)))
            else text = text.replaceRange(m.range, tokens(current.filter { it >= start }.ifEmpty { listOf(start) }))
        }
        Words.until.find(text)?.let { m ->
            val end = date(m.groupValues[1])
            if (isNew || isBlank(around(m))) setPeriod(m, days(maxOf(period?.first() ?: today, today), end).ifEmpty { listOf(end) })
            else text = text.replaceRange(m.range, tokens(current.filter { it <= end }.ifEmpty { listOf(end) }))
        }
        // Erst jetzt steht der Zeitraum fest: "ab Montag, Mittwoch Fisch" meint den Mittwoch danach.
        text = Words.day.replace(text) { m ->
            val date = date(m.value)
            when (m.value.last()) {
                'w' -> tag(period?.first()?.let { first -> generateSequence(first) { it.plusDays(1) }.first { it.dayOfWeek == date.dayOfWeek } } ?: date)
                'e' -> tokens(scope.filter { it.dayOfWeek == date.dayOfWeek && it >= today }.ifEmpty { listOf(date) })
                else -> tag(date)
            }
        }
    }

    private fun setPeriod(m: MatchResult, dates: List<LocalDate>) { period = dates; text = text.replaceRange(m.range, " ${Words.MARK} ") }

    /** "Montag bis Freitag" ist ein Zeitraum, "Montag bis Mittwoch auswärts" sind drei einzelne Tage. */
    private fun readRange(m: MatchResult) {
        val start = date(m.groupValues[1])
        var end = date(m.groupValues[2])
        while (end < start) end = end.plusDays(7)
        val dates = days(start, end)
        val rest = around(m)
        // "nächste Woche Montag bis Mittwoch"
        val isPart = text.substring(0, m.range.first).trimEnd().endsWith(Words.MARK) || text.substring(m.range.last + 1).trimStart().startsWith(Words.MARK)
        // "unter der Woche für 2, am Wochenende für 4"
        val isWeekend = m.groupValues[1].endsWith('s')
        val isAmong = isWeekend && Words.day.findAll(text.removeRange(m.range)).any { date(it.value) !in dates }
        val isPeriod = !Words.away.containsMatchIn(rest) && !Words.day.containsMatchIn(rest) && !isAmong && (isPart || period == null && if (isNew) isRule(rest) else isBlank(rest))
        when {
            isPeriod -> setPeriod(m, dates)
            // "am Wochenende Lasagne" heißt nicht zwei Mal Lasagne.
            isWeekend && !isRule(rest) && !Words.away.containsMatchIn(rest) && !Words.changing.containsMatchIn(rest) -> text = text.replaceRange(m.range, tokens(dates.take(1)))
            else -> text = text.replaceRange(m.range, tokens(dates))
        }
    }

    private fun find(m: MatchResult): String? {
        val g = m.groupValues
        if (g[5].isNotEmpty()) return tag(today.plusDays(when (g[5].lowercase()) { "heute" -> 0L; "morgen" -> 1L; else -> 2L }))
        isDated = true
        fun on(year: String, month: Int, day: String): String? = try {
            val y = year.toIntOrNull()?.let { if (it < 100) 2000 + it else it }
            // Ohne Jahr ist der nächste gemeint, Ende Dezember also der Januar darauf.
            tag(LocalDate.of(y ?: today.year, month, day.toInt()).let { if (y == null && it < today) it.plusYears(1) else it })
        } catch (_: DateTimeException) { null }
        return when {
            g[3].isNotEmpty() -> {
                val index = Words.days.indexOfFirst { it.equals(g[3], true) }.let { if (it < 0) 5 else it } + 1
                val first = if (g[2].isEmpty()) today else today.plusDays(1)
                val date = scope.firstOrNull { it.dayOfWeek.value == index && it >= first } ?: generateSequence(first) { it.plusDays(1) }.first { it.dayOfWeek.value == index }
                tag(date) + if (g[1].isNotEmpty() || g[4].isNotEmpty()) "e" else if (g[2].isEmpty()) "w" else ""
            }
            g[6].isNotEmpty() -> on(g[6], g[7].toInt(), g[8])
            g[9].isNotEmpty() -> on(g[11], g[10].toInt(), g[9])
            else -> on(g[14], listOf("jan", "feb", "mär", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez").indexOf(g[13].lowercase().take(3)) + 1, g[12])
        }
    }

    // ---- Einkäufe und Änderungen ----

    private fun readErrands() {
        text = Words.errand.replace(text) { m ->
            val (label, content) = m.destructured
            val name = Words.day.replace(label, " ").replace(rx("""^[\s,-]*(?:am|den|zum|zur)\s|\s+""", ignore), " ").trim(' ', '-', ',', Words.MARK)
            val date = datesIn(label).firstOrNull()
            // "Mittwoch: Fisch" und "Samstag für 6: Raclette" sind Gerichte.
            val isErrand = Words.shop.containsMatchIn(name) || (date != null && Wish.of(Words.people.replace(name, " "))?.taste?.isGeneral == false && !Words.meal.containsMatchIn(name))
            if (!isErrand) return@replace "$label $content"
            val parts = content.split(rx("""\s*,(?!\d)\s*|\s+und\s+|\.\s+(?=(?:am\s+)?@|(?:ohne|kein|einmal|für|nur)\s)""", ignore))
            // Ab dem nächsten Tag geht es wieder ums Essen.
            val end = parts.indexOfFirst { Words.day.containsMatchIn(it) }.let { if (it < 0) parts.size else it }
            val items = parts.take(end).map { it.trim(' ', '.', Words.MARK) }.filter { it.isNotEmpty() }
            if (items.isNotEmpty()) errands += Errand(date ?: scope.first(), name.replaceFirstChar { it.uppercase() }, items)
            parts.drop(end).joinToString(", ")
        }
    }

    private fun readChanges() {
        fun command(rx: Regex, read: (MatchResult) -> List<PlanRequest.Change>) { text = rx.replace(text) { m -> changes += read(m); " , " } }
        fun move(m: MatchResult) = datesIn(m.value).let { (a, b) -> listOf(PlanRequest.Change.Move(a, b)) }
        command(Words.switch, ::move)
        command(Words.move, ::move)
        command(Words.swap) { m -> datesIn(m.groupValues[1]).map { PlanRequest.Change.Swap(it, Wish.of(m.groupValues[2])) } }
        command(Words.other) { m -> datesIn(m.groupValues[1] + m.groupValues[3] + m.groupValues[4]).map { PlanRequest.Change.Swap(it, Wish.of(m.groupValues[2] + m.groupValues[5])) } }
        command(Words.remove) { m -> datesIn(m.value).map { PlanRequest.Change.Remove(it) } }
    }

    // ---- Wünsche ----

    /** Ein Wunsch je Teil: "Mittwoch Fisch und Freitag Lasagne", auch ganz ohne Satzzeichen */
    private fun clauses(): List<String> = text.split(Words.split).flatMap { part ->
        fun isFull(s: String) = Taste.bare(Words.day.replace(s, " ")).isNotEmpty() || Words.away.containsMatchIn(s) || Words.people.containsMatchIn(s)
        val pieces = mutableListOf("")
        for (piece in part.split(rx("""\s+(?:und|sonst|ansonsten|aber|außerdem)\s+(?=.*\S)""", ignore))) {
            val last = pieces.last()
            val starts = Words.day.containsMatchIn(piece) || Words.day.containsMatchIn(last) || Words.count.containsMatchIn(piece) || rx("""^\s*(?:ohne|kein\p{L}*|nur|alles)\s""", ignore).containsMatchIn(piece)
            // "Mittwoch Fisch und Salat" gehört zusammen, "Montag und Dienstag auswärts" auch.
            val isSame = !isFull(last) || !isFull(piece) || !starts || (Words.day.containsMatchIn(last) && !Words.day.containsMatchIn(piece) && !Words.count.containsMatchIn(piece) && !Words.every.containsMatchIn(piece))
            if (last.isEmpty()) pieces[pieces.lastIndex] = piece else if (isSame) pieces[pieces.lastIndex] = "$last und $piece" else pieces += piece
        }
        pieces.flatMap { clause ->
            val marks = rx("""${Words.DAY}(?:(?:\s+und)?\s+${Words.DAY})*""").findAll(clause).toList()
            if (marks.size < 2) return@flatMap listOf(clause)
            val before = clause.substring(0, marks[0].range.first)
            val cuts = if (isBlank(before)) marks.drop(1).map { it.range.first } else marks.dropLast(1).map { it.range.last + 1 }
            (listOf(0) + cuts + clause.length).zipWithNext { a, b -> clause.substring(a, b) }
        }
    }.filter { it.isNotBlank() }

    private fun readClause(clause: String) {
        val named = datesIn(clause)
        var rest = Words.day.replace(clause, " ")
        // "Montag und Mittwoch, keto": Die Vorgabe gilt allgemein, geplant werden nur diese Tage.
        val refersBack = named.isEmpty() && latest.isNotEmpty() && Words.there.containsMatchIn(clause)
        val dates = if (refersBack) latest else if (named.isEmpty() && isRule(rest)) emptyList() else waiting + named
        waiting = emptyList()
        if (dates.isNotEmpty()) latest = dates
        var persons: Int? = null
        rest = Words.people.replace(rest) { m ->
            val (together, one, both, several, plain) = m.destructured
            persons = when {
                together.isNotEmpty() -> listOf("zweit", "dritt", "viert", "fünft", "sechst", "siebt", "acht").indexOf(together.lowercase()) + 2
                one.isNotEmpty() -> 1
                both.isNotEmpty() -> 2
                else -> Words.number(several + plain)
            }.coerceIn(1, 100)
            " "
        }
        var most: Int? = null
        rest = Words.limit.replace(rest) { m ->
            val n = m.groupValues[1]
            val value = if ("halb" in n.lowercase() || n == "½") 0.5 else n.replace(',', '.').toDoubleOrNull() ?: Words.number(n).toDouble()
            most = (value * if (m.groupValues[2].startsWith("st", true)) 60 else 1).toInt()
            " "
        }
        if (dates.isEmpty()) return readGeneral(rest, persons, most)
        isExcluding = false
        if (Words.away.containsMatchIn(rest)) { free += dates; return }
        val wish = Wish.of(Words.every.replace(rest, " "), most)
        if (wish?.taste?.isChatter == true) return unclear(clause)
        if (wish == null && persons == null) { if (!refersBack) { waiting = dates; bare += dates }; return }
        bare -= dates.toSet()
        dates.forEach { d -> fixed[d] = PlanRequest.Fixed(wish ?: fixed[d]?.wish, persons ?: fixed[d]?.people) }
    }

    /** Ein Teil ohne Tag: gilt für alle Tage oder für irgendeinen */
    private fun readGeneral(clause: String, persons: Int?, most: Int?) {
        persons?.let { people = it }
        val continues = isExcluding
        isExcluding = false
        var rest = clause
        Words.count.find(rest)?.let { m ->
            val before = rest.substring(0, m.range.first)
            val after = Wish.of(rest.substring(m.range.last + 1), most)
            val wish = after ?: Wish.of(before, most)
            if (wish == null || Words.atMost.containsMatchIn(before)) return unclear(clause)
            val n = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { Words.number(it) } ?: 1
            repeat(n.coerceIn(1, PlanRequest.MAX_DAYS)) { some += wish }
            // "keto, aber zweimal Nudeln" ohne Komma: Davor steht, was für alle gilt.
            if (after != null && before.isNotBlank()) readGeneral(before, null, null)
            return
        }
        if (Words.vague.containsMatchIn(rest)) return unclear(clause)
        most?.let { minutes = it }
        if (Words.quick.containsMatchIn(rest)) { if (minutes == null) minutes = Taste.QUICK; rest = Words.quick.replace(rest, " ") }
        if (continues && rest.isNotBlank() && !Words.exclusion.containsMatchIn(rest) && !Words.favorite.containsMatchIn(rest) && rest.split(' ').none { Food.named(it.trim('.')) != null }) {
            // "ohne Pilze, Zwiebeln und Nüsse"
            exclude(rest)
            return
        }
        var isExclusion = false
        rest = Words.exclusion.replace(rest) { m ->
            isExclusion = true
            when {
                Food.named(Taste.bare(m.groupValues[1])) != null -> food = Food.ALL
                Words.favorite.containsMatchIn(m.groupValues[1]) -> favorites = false
                else -> exclude(m.groupValues[1])
            }
            " "
        }
        if (Words.favorite.containsMatchIn(rest)) { favorites = true; rest = Words.favorite.replace(rest, " ") }
        rest = rest.split(' ').filter { word -> Food.named(word.trim('.', ':', '(', ')'))?.also { food = it } == null }.joinToString(" ")
        // "Eva mag keine Pilze": Was neben dem Ausgeschlossenen steht, ist selten ein Gericht.
        if ((isExclusion || Words.ALLERGY in rest) && !Taste(rest).isGeneral) return
        val all = Words.every.containsMatchIn(rest)
        val wish = Wish.of(Words.every.replace(rest, " ")) ?: return
        if (wish.taste.isChatter) unclear(clause) else if (all) every += wish else some += wish
    }

    private fun unclear(clause: String) {
        val said = Words.day.replace(clause) { MealPlan.name(date(it.value)) }.replace(Words.MARK, ' ').replace(Words.ALLERGY, ' ')
        notes += "Nicht verstanden: „${said.trim().replace(rx("""\s+"""), " ")}“."
    }

    private fun exclude(what: String) {
        if (Taste.bare(what).isEmpty()) return
        Wish.of("ohne " + what.replace(rx("""\s+oder\s+|\s*/\s*""", ignore), " und ").trim())?.let { without += it; isExcluding = true }
    }

    private companion object { const val MAX_LENGTH = 2000 }
}
