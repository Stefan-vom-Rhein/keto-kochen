package de.stretch.einkaufsliste.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** [optional]: Vorratszutat, die nicht automatisch auf die Liste kommt. */
data class Ingredient(
    val name: String,
    val amount: Double? = null,
    val unit: String = "",
    val optional: Boolean = false,
) {
    /** "Parmesan oder Bergkäse": die einzelnen Möglichkeiten; leer, wenn es nichts zu wählen gibt. */
    val options: List<Ingredient> by lazy { Alternatives.of(this) }

    fun scaled(factor: Double): Ingredient {
        if (amount == null) return this
        // "1 EL Butter oder 2 EL Öl": Auch die Menge im Namen gehört umgerechnet.
        val name = if (options.none { it.amount != amount || it.unit != unit }) if (unit.isEmpty()) Plural.of(name, amount * factor) else name
        else (listOf(options[0].name) + options.drop(1).map { it.scaled(factor).toString() }).joinToString(" oder ")
        return copy(name = name, amount = amount * factor)
    }

    override fun toString() = listOf(formatAmount(amount, unit), name).filter { it.isNotEmpty() }.joinToString(" ")
}

fun formatAmount(amount: Double?, unit: String): String {
    if (amount == null) return unit
    val (value, shown) = when {
        unit == "g" && amount >= 1000 -> amount / 1000 to "kg"
        unit == "ml" && amount >= 1000 -> amount / 1000 to "l"
        else -> amount to unit
    }
    val rounded = if (value >= 20) value.roundToLong().toDouble() else (value * 100).roundToLong() / 100.0
    val number = if (abs(rounded - rounded.roundToLong()) < 0.001) rounded.roundToLong().toString()
    else String.format(Locale.GERMAN, "%.2f", rounded).trimEnd('0')
    return if (shown.isEmpty()) number else "$number ${if (rounded > 1) plurals[shown] ?: shown else shown}"
}

private val plurals = mapOf("Dose" to "Dosen", "Packung" to "Packungen", "Zehe" to "Zehen", "Scheibe" to "Scheiben", "Glas" to "Gläser", "Tasse" to "Tassen", "Flasche" to "Flaschen",
    "Kasten" to "Kästen", "Kiste" to "Kisten",
    "Kopf" to "Köpfe", "Stange" to "Stangen", "Zweig" to "Zweige", "Blatt" to "Blätter", "Prise" to "Prisen", "Rolle" to "Rollen", "Netz" to "Netze", "Block" to "Blöcke", "Kelle" to "Kellen",
    "Tafel" to "Tafeln", "Kugel" to "Kugeln", "Knolle" to "Knollen", "Schale" to "Schalen", "Riegel" to "Riegel")

object IngredientParser {
    private class U(val unit: String, val factor: Double = 1.0)

    private val units: Map<String, U> = buildMap {
        fun add(unit: String, factor: Double, vararg names: String) = names.forEach { put(it, U(unit, factor)) }
        add("g", 1.0, "g", "gr", "gramm", "gram")
        add("g", 1000.0, "kg", "kilo", "kilogramm")
        add("g", 0.001, "mg")
        add("ml", 1.0, "ml", "milliliter")
        add("ml", 10.0, "cl")
        add("ml", 100.0, "dl")
        add("ml", 1000.0, "l", "liter", "ltr")
        add("cm", 1.0, "cm", "zentimeter")
        add("EL", 1.0, "el", "esslöffel", "essl", "tbsp")
        add("TL", 1.0, "tl", "teelöffel", "teel", "tsp")
        add("Prise", 1.0, "prise", "prisen", "pr", "msp", "messerspitze", "messerspitzen")
        add("Dose", 1.0, "dose", "dosen")
        add("Packung", 1.0, "packung", "packungen", "pck", "pkg", "pkt", "pack", "päckchen", "pckg", "pk", "packet", "packets", "paket", "pakete", "tüte", "tüten", "beutel")
        add("Bund", 1.0, "bund", "bd", "bunde")
        add("Zehe", 1.0, "zehe", "zehen")
        add("", 1.0, "stück", "stücke", "stk", "st", "x", "×")
        add("Scheibe", 1.0, "scheibe", "scheiben")
        add("Becher", 1.0, "becher")
        add("Glas", 1.0, "glas", "gläser")
        add("Tasse", 1.0, "tasse", "tassen", "cup", "cups")
        add("Flasche", 1.0, "flasche", "flaschen")
        add("Kasten", 1.0, "kasten", "kästen")
        add("Kiste", 1.0, "kiste", "kisten")
        add("Kopf", 1.0, "kopf", "köpfe")
        add("Stange", 1.0, "stange", "stangen")
        add("Zweig", 1.0, "zweig", "zweige")
        add("Blatt", 1.0, "blatt", "blätter")
        add("Handvoll", 1.0, "handvoll", "hand")
        add("Würfel", 1.0, "würfel")
        add("Netz", 1.0, "netz", "netze")
        add("Rolle", 1.0, "rolle", "rollen")
        add("Block", 1.0, "block", "blöcke")
        add("Tafel", 1.0, "tafel", "tafeln")
        add("Riegel", 1.0, "riegel")
        add("Kugel", 1.0, "kugel", "kugeln")
        add("Knolle", 1.0, "knolle", "knollen")
        add("Schale", 1.0, "schale", "schalen", "schälchen")
        add("Kelle", 1.0, "kelle", "kellen")
        add("Tropfen", 1.0, "tropfen")
        add("Spritzer", 1.0, "spritzer")
        add("Schuss", 1.0, "schuss")
    }

    private val ignore = RegexOption.IGNORE_CASE
    private val fractions = mapOf(
        '½' to 0.5, '¼' to 0.25, '¾' to 0.75, '⅓' to 1 / 3.0, '⅔' to 2 / 3.0, '⅛' to 0.125, '⅕' to 0.2,
    )
    private val numerals = mapOf("zwei" to 2, "drei" to 3, "vier" to 4, "fünf" to 5, "sechs" to 6, "sieben" to 7, "acht" to 8, "neun" to 9, "zehn" to 10, "zwölf" to 12)
    private const val NUM = """(?:\d+\s*/\s*\d+|\d+\s+\d+\s*/\s*\d+|\d+(?:[.,]\d+)?\s*[½¼¾⅓⅔⅛⅕]?|[½¼¾⅓⅔⅛⅕])"""
    private const val RANGE = """($NUM)(?:\s*(?:-|–|—|bis)\s*($NUM))?"""
    private const val ABOUT = """(?:(?:ca|mind|max)\.?|etwa|circa|ungefähr|mindestens|maximal|rund|knapp|gut|~|≈)?"""
    private const val SIZE = """kleine[rsn]?|große[rsn]?|mittlere[rsn]?|mittelgroße[rsn]?"""
    private val amountPattern = Regex("""^$ABOUT\s*$RANGE\s*(.*)$""", ignore)
    private val times = Regex("""^(\d{1,2})\s*[x×]\s*($NUM\s*(?:g|gr|kg|ml|cl|l)\b\.?)\s*(.+)$""", ignore)
    private const val MARK = """[-–—*•·▪◦‣●○■□►▶➢➤❖☐☑✓✔»›]"""
    private val bullet = Regex("""^\s*(?:$MARK|\[[ xX]?])\s*(?:(?:$MARK|\[[ xX]?])\s*)*""")
    private val numbered = Regex("""^\s*\d{1,2}[.)]\s*(?=$MARK\s*[^\s\d])""")
    // "Zehe/n" und "Dose(n)" stehen für Ein- und Mehrzahl.
    private val word = Regex("""^([\p{L}×]+)(?:/\p{L}{1,3}|\(\p{L}{1,3}\))?\.?(?:\s+|$)(.*)$""")
    private val oneWord = Regex("""^(?:ein|eine|einen|einer)\s+(.*)$""", ignore)
    private val half = Regex("""^(?:(?:ein|eine|einen|einer|1)\s+)?halbe[rsnm]?\s+(.+)$""", ignore)
    private val some = Regex("""^(?:etwas|einige[rsn]?|ein\s+(?:bisschen|wenig|paar)|evtl\.?|nach Belieben|reichlich|viel)\s+""", ignore)
    private val spaces = Regex("""\s+""")
    private val parens = Regex("""\([^)]*\)""")

    internal fun isUnit(word: String) = word in units
    fun hasBullet(line: String) = bullet.containsMatchIn(line)
    /** Entfernt Aufzählungszeichen, auch hinter einer Schrittnummer ("3. -Zwiebeln"). */
    fun stripBullet(line: String) = line.replace(numbered, "").replace(bullet, "").trim()
    fun startsWithAmount(line: String) = line.trim().trim('*').replace(circa, "").trimStart('~', '≈', ' ').firstOrNull()?.let { it.isDigit() || it in fractions } == true
    private val circa = Regex("""^(?:ca|circa)\b\.?\s*(?=\d)""", ignore)

    private val atHome = Regex("""\b(?:schon da|ist da|was da ist|noch da|vorhanden|vorrätig|im vorrat|zu ?hause|aus der eigenen küche|aus dem vorrat)\b""", ignore)
    private val optionalWord = Regex("""^(?:optional|evtl\.?|eventuell|wer mag)\s*[:,]?\s+|\(optional\)""", ignore)
    private val opening = Regex("""^(?:zum\s+\p{L}+\s*[,:]\s*|nach\s+(?:geschmack|bedarf|wunsch)\s*:?\s+|entweder\s+)""", ignore)
    private val label = Regex("""^(\p{L}[\p{L} -]{0,40}):\s+(.+)$""")

    fun isAtHome(text: String) = atHome.containsMatchIn(text)

    /** Zerlegt eine Zutatenzeile; "Salz und Pfeffer" ergibt zwei Zutaten. Vorhandenes ("schon da") ist optional. */
    fun parseLine(raw: String): List<Ingredient> {
        val plain = stripBullet(cleanText(raw)).replace("**", "").replace("__", "")
        val optional = isAtHome(plain) || optionalWord.containsMatchIn(plain)
        val text = plain.replace(optionalWord, "").replace(opening, "").trimEnd(' ', ',', ';')
        val found = labelled(text) ?: (pantryList(text) ?: several(text))?.flatMap { parsePlain(it) } ?: parsePlain(text)
        return if (optional) found.map { it.copy(optional = true) } else found
    }

    /** "Mirin-Ersatz: 4 EL Reisessig & 1 TL Honig", "Mehl: 200 g", "Gewürze: Salz, Pfeffer" */
    private fun labelled(text: String): List<Ingredient>? {
        val (name, rest) = label.find(text)?.destructured ?: return null
        if (isOnlyAmount(rest)) return parsePlain("$rest $name")
        if (!startsWithAmount(rest)) return (pantryList(rest) ?: several(rest))?.flatMap { parsePlain(it) } ?: parsePlain(rest)
        return rest.split(rx("""\s*(?:&|\+|\bund\b|,)\s*(?=$NUM\s*\p{L})""")).flatMap { parsePlain(it) }
    }

    /** "Oregano, ital. Kräuter, Salz und Pfeffer": Aufzählung ohne Mengen, die mindestens zur Hälfte aus Vorräten besteht. */
    fun pantryList(text: String): List<String>? {
        val line = stripBullet(text).replace(parens, " ").replace("**", "").replace(rx("""\s+aus der eigenen Küche""", ignore), "").trim().trimEnd('.', ',')
        if (line.any { it.isDigit() || it in fractions }) return null
        val parts = line.split(rx("""\s*,\s*|\s+und\s+|\s*&\s*""")).map { it.trim() }
        // "Muskat Salz Pfeffer" ganz ohne Trennzeichen
        if (parts.size == 1) return line.split(spaces).takeIf { w -> w.size > 1 && w.all { it.firstOrNull()?.isUpperCase() == true && Pantry.has(it) } }
        // "Butter, Margarine oder Öl" ist eine Wahl, "Salz, Pfeffer oder Chili" nicht.
        if (" oder " in line && !parts.dropLast(1).all { Pantry.has(it) }) return null
        val valid = parts.all { p ->
            val words = p.split(" ")
            words.size <= (if (" oder " in p) 5 else 3) && words.any { it.firstOrNull()?.isUpperCase() == true } && words[0].lowercase() !in setOf("zum", "für", "oder", "aus", "in", "mit")
        }
        return parts.takeIf { valid && parts.count { Pantry.has(it) } * 2 >= parts.size }
    }

    private val comma = Regex(""",(?:\s+|(?=\p{Lu}))(?![^(]*\))""")

    /** Mehrere Zutaten in einer Zeile: "3 EL Honig, 1 EL Senf, Salz", "Milch(250ml), Schinken(200g)". */
    private fun several(text: String): List<String>? {
        val parts = text.split(comma).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val (measured, other) = parts.partition { hasAmount(it) }
        if (measured.isEmpty() || measured.any { isOnlyAmount(it) || !rx("""\p{Lu}""").containsMatchIn(it) || rx("""^$NUM\s*(?:%|cm\b|mm\b)""").containsMatchIn(it) }) return null
        fun short(p: String) = p.first().isUpperCase() && p.split(spaces).size <= 3 && !p.any { it.isDigit() }
        // Eine einzelne Menge mit Zusatz ("3 Eier, Größe M") bleibt eine Zutat, außer der Rest sind Vorräte.
        val pantry = other.flatMap { it.split(rx("""\s+(?:und|&)\s+""")) }
        if (!(measured.size >= 2 && other.all(::short)) && !pantry.all { short(it) && Pantry.has(it) }) return null
        return parts.flatMap { p -> if (p in other) p.split(rx("""\s+(?:und|&)\s+""")) else listOf(p) }
    }

    private fun hasAmount(part: String) = startsWithAmount(part) || amountBehind(part) != null

    private val unitNames = units.keys.filter { it !in setOf("x", "×", "st", "pr", "hand", "cm", "zentimeter") }.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
    private const val NOT_OWN = """(?!(?:auf|für|pro|je|bei|von|aus|nach|in|mit|und|oder)\b)"""
    private val inText = Regex("""(\p{Lu}[\p{L}-]+)(?:\s+$NOT_OWN\p{Ll}+)?\s*(?:\([^()\d]*\)\s*)?\(?(?:$NOT_OWN\p{Ll}+\.?\s+)?($RANGE\s*(?i:$unitNames|$SIZE))(?![\p{L}])""")

    /** Mengen mitten in kurzen Notizen: "Butter(20gr) und Milch(gekocht 50ml) unterrühren", "Speck anbraten (50gr)". */
    fun findInText(line: String): List<Ingredient> = inText.findAll(line)
        // "Sahne und 50 g Parmesan": Die Menge gehört zum folgenden Wort.
        .filterNot { m -> '(' !in m.value && rx("""^\s+\p{Lu}""").containsMatchIn(line.substring(m.range.last + 1)) }
        .flatMap { parsePlain("${it.groupValues[2]} ${it.groupValues[1]}") }.toList()

    /** "Zucker, erst 1 EL" oder "Hafer-Sahne, 80-100 ml": Die Menge steht hinter dem Namen. */
    private fun trailingAmount(line: String): Ingredient? {
        val parts = line.replace(parens, " ").split(rx(""",\s+""")).map { it.trim() }
        val name = cleanName(parts[0]).ifEmpty { return null }
        for (part in parts.drop(1)) {
            val m = amountPattern.find(part.replace(rx("""^(?:erst|zuerst|je)\s+""", ignore), "")) ?: continue
            val unit = if (m.groupValues[3].isBlank()) U("") else units[m.groupValues[3].trim().trimEnd('.').lowercase()] ?: continue
            val amount = number(m.groupValues[2].ifEmpty { m.groupValues[1] }) ?: continue
            return Ingredient(name, amount * unit.factor, unit.unit)
        }
        return null
    }

    private val behind = Regex("""^(\p{L}[\p{L} .-]*?)\s*$RANGE\s*(\p{L}+)?\.?$""")
    private val behindParens = Regex("""^(\p{L}[^()\d]*?)\s*\(\s*$ABOUT\s*$RANGE\s*(\p{L}+)?[^()]*\)(.*)$""", ignore)
    private val counted = Regex("""\b(?:typ|type|nr|no|stufe|teil|schritt|seite|sorte|größe|variante|version|rezept)\.?$""", ignore)

    /** "Knoblauch ½ Zehe", "Paprika 1 1/2" oder "Butter (20 g)" */
    private fun amountBehind(raw: String): Ingredient? {
        val line = raw.replace(rx("""\([^()\d]*\)"""), " ").replace(rx("""\s+als\s+\p{L}+$"""), "").trim()
        val m = behindParens.find(line) ?: behind.find(line) ?: return null
        val amount = number(m.groupValues[3].ifEmpty { m.groupValues[2] }) ?: return null
        val inParens = '(' in line
        val unitName = m.groupValues[4].lowercase()
        val name = cleanName(m.groupValues[1] + if (inParens) m.groupValues[5] else "").ifEmpty { return null }
        if (counted.containsMatchIn(m.groupValues[1].trim())) return null
        val unit = units[unitName]
        return when {
            unit != null -> Ingredient(name, amount * unit.factor, unit.unit)
            rx(SIZE).matches(unitName) -> Ingredient("$unitName $name", amount)
            // Ohne Einheit nur kleine Stückzahlen, sonst ist es "Mehl 405".
            unitName.isEmpty() && amount <= 12 && (!inParens || rx("""\(\s*$RANGE\s*\)""").containsMatchIn(line)) -> Ingredient(name, amount)
            else -> null
        }
    }

    private val partOf = Regex("""^(?:(?:saft|schale|abrieb|zesten?)(?:\s+(?:und|u\.|&)\s+(?:saft|schale|abrieb))?)\s+(?:von\s+)?(?:einer?|einem|(?=$NUM))\s*(.+)$""", ignore)

    private fun parsePlain(raw: String): List<Ingredient> {
        val line = raw.replace(spaces, " ").trim().trimEnd('.', ';', ',')
        if (line.isEmpty()) return emptyList()
        // "Saft von 1/2 Zitrone": Gekauft wird die Zitrone.
        partOf.find(line)?.let { m -> return m.groupValues[1].let { if (startsWithAmount(it)) parsePlain(it) else withUnit(1.0, it) } }
        times.find(line)?.let { m ->
            return parsePlain("${m.groupValues[2]} ${m.groupValues[3]}").map { i -> i.copy(amount = i.amount?.times(m.groupValues[1].toInt())) }
        }
        half.find(line)?.let { return withUnit(0.5, it.groupValues[1]) }
        numerals[line.substringBefore(' ').lowercase()]?.let { return withUnit(it.toDouble(), line.substringAfter(' ', "")) }
        val match = amountPattern.find(line)
        if (match == null) {
            (trailingAmount(line) ?: amountBehind(line))?.let { return listOf(it) }
            val parts = line.split(rx("""\s*,\s*|\s+und\s+|\s*&\s*"""))
            // Im Deutschen beginnen Zutaten groß; "Zwiebeln, gewürfelt" bleibt so eine Zutat.
            if (parts.size > 1 && " oder " !in line && parts.all { it.firstOrNull()?.isUpperCase() == true && it.split(" ").size <= 3 }) {
                return parts.flatMap { parseSingle(it) }
            }
            return parseSingle(line)
        }
        val amount = number(match.groupValues[2].ifEmpty { match.groupValues[1] })
        return withUnit(amount, match.groupValues[3])
    }

    private fun parseSingle(text: String): List<Ingredient> {
        some.find(text)?.let { m -> return listOfNotNull(cleanName(text.substring(m.range.last + 1)).ifEmpty { null }?.let { Ingredient(it) }) }
        oneWord.find(text)?.let { return withUnit(1.0, it.groupValues[1]) }
        // "Prise Salz" ohne Zahl
        word.find(text)?.let { m ->
            val u = units[m.groupValues[1].lowercase()]
            if (u != null && u.unit.isNotEmpty() && m.groupValues[2].isNotBlank() && m.groupValues[1].length > 3) {
                return withUnit(1.0, text)
            }
        }
        val name = cleanName(text)
        return if (name.isEmpty()) emptyList() else listOf(Ingredient(name))
    }

    private val plural = Regex("""(\p{L})\((n|en|er|e|s|nen)\)""")

    private fun withUnit(amount: Double?, rest: String): List<Ingredient> {
        var unit = U("")
        var name = rest.trim()
        word.find(name)?.let { m ->
            units[m.groupValues[1].lowercase()]?.let { found ->
                if (m.groupValues[2].isNotBlank()) { unit = found; name = m.groupValues[2] }
            }
        }
        // "2 Ei(er)", "500 g Tomate(n)"
        name = name.replace(plural) { m -> if (unit.unit.isNotEmpty() || (amount ?: 1.0) > 1) m.groupValues[1] + m.groupValues[2] else m.groupValues[1] }
        val names = Regex("""^([^,()]+?)\s+(?:und|&)\s+([^,()]+)$""").find(name)?.destructured?.toList()?.takeIf { l -> l.all { Pantry.has(it) && ' ' !in it.trim() } } ?: listOf(name)
        return names.map { cleanName(it) }.filter { it.isNotEmpty() }.map { n ->
            Ingredient(n, amount?.times(unit.factor), if (n[0].isDigit() && unit.unit.isEmpty()) "Stück" else unit.unit)
        }
    }

    /** Liest nur eine Menge wie "150 g" oder "(2 Stück benötigt)". */
    fun parseAmount(text: String): Pair<Double, String>? {
        val match = amountPattern.find(text.trim().trim('(', ')')) ?: return null
        val amount = number(match.groupValues[2].ifEmpty { match.groupValues[1] }) ?: return null
        val unitWord = word.find(match.groupValues[3])?.groupValues?.get(1)?.lowercase()
        val unit = units[unitWord] ?: U("")
        return amount * unit.factor to unit.unit
    }

    /** "250 ml" ohne Namen dahinter */
    fun isOnlyAmount(text: String): Boolean = amountPattern.find(text.trim())
        ?.let { m -> m.groupValues[3].isBlank() || m.groupValues[3].trim().trimEnd('.').lowercase() in units } ?: false

    private val tails = listOf(
        // "Champignons * in Scheiben" mit Fußnote
        Regex("""\s+\*.*$"""),
        Regex("""\s+(?:statt|anstatt|anstelle)\s.*$""", ignore),
        Regex("""\s+für\s+(?:de[nmr]|die|das|eine?n?)\s.*$""", ignore),
        Regex("""\s+(?:nach (?:Belieben|Geschmack|Wahl|Bedarf|Gusto)|bei Bedarf|zum \p{L}+|als \p{L}+|aus der eigenen Küche|aus dem (?:Vorrat|Kühlregal|Garten))$""", ignore),
        Regex("""(?:\s+(?:sehr|fein|grob|klein|frisch|leicht|vollständig|in (?:(?:feine|dünne|kleine|grobe|dicke) )?(?:Scheiben|Würfel|Streifen|Ringe|Stücke)))*""" +
            """\s+(?:gehackt|gewürfelt|geschnitten|gehäuft|aufgetaut|abgekühlt|geschält|gepresst|zerdrückt|halbiert|geviertelt|gewaschen|geputzt|entkernt)!?$""", ignore),
    )

    private fun shorten(text: String): String {
        var name = text
        repeat(3) { name = tails.fold(name) { n, tail -> n.replace(tail, "") } }
        return name.replace(spaces, " ").trim(' ', '-', '–', ':', '.', '*')
    }

    private fun cleanName(text: String): String {
        val plain = Alternatives.normalize(text).replace(parens, " ").replace(spaces, " ").trim()
        // Ein Komma trennt den Zusatz ab, außer in "1,5 % Fett".
        return Alternatives.name(plain, ::shorten) ?: shorten(plain.split(rx("""[,;](?!\d)"""))[0])
    }

    private fun number(text: String): Double? {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty()) return null
        fractions[t.last()]?.let { f -> return (t.dropLast(1).trim().toDoubleOrNull() ?: 0.0) + f }
        if ('/' in t) {
            val (left, denominator) = t.split('/').map { it.trim() }
            val parts = left.split(spaces)
            val d = denominator.toDoubleOrNull()?.takeIf { it > 0 } ?: return null
            return (if (parts.size == 2) parts[0].toDouble() else 0.0) + parts.last().toDouble() / d
        }
        return t.toDoubleOrNull()
    }
}

private val invisible = Regex("[\u00AD\u200B-\u200F\u202A-\u202E\u2060\uFEFF]")
private val wideSpaces = Regex("[\u00A0\u2000-\u200A\u202F\u3000]")
private val symbolBullet = Regex("(?m)^([ \\t]*)[\uE000-\uF8FF]\\s*")
private val symbols = Regex("[\uE000-\uF8FF]")
private val joined = mapOf("\uFB00" to "ff", "\uFB01" to "fi", "\uFB02" to "fl", "\uFB03" to "ffi", "\uFB04" to "ffl")
/** Manche PDFs verlieren zusammengezogene Buchstaben: "Pfe er", "Chili ocken". */
private val lost = listOf("(?i)\\b(pfe) (er)" to "$1ff$2", "(?i)(karto) (el)" to "$1ff$2", "(?i)(lö) (el)\\b" to "$1ff$2", "(?i)\\b(wa) (eln?)\\b" to "$1ff$2", "(?i)\\b(au) (auf)" to "$1fl$2",
    "(?i)\\b(mu) (ns?)\\b" to "$1ffi$2", "(\\p{L}{2}) (ocken)\\b" to "$1fl$2", "(\\p{L}{2}) (eisch)" to "$1fl$2", "(^|\\s) (üssig)" to "$1fl$2").map { (a, b) -> Regex(a) to b }

/** Entfernt unsichtbare Zeichen und vereinheitlicht Aufzählungszeichen aus Google Docs, Word und PDF. */
internal fun cleanText(text: String): String {
    var t = text.replace(invisible, "").replace(wideSpaces, " ").replace(symbolBullet, "$1- ").replace(symbols, "")
    if (t.any { it in '\uFB00'..'\uFB04' }) joined.forEach { (a, b) -> t = t.replace(a, b) }
    if (" ocken" in t || " er" in t || " el" in t || " eisch" in t || " auf" in t || " n" in t) lost.forEach { (a, b) -> t = t.replace(a, b) }
    return t
}
