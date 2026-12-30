package de.stretch.einkaufsliste.core

/** Erkennt Arbeitsschritte und Notizen, die zwischen Zutaten stehen ("In Erdnussöl anbraten", "Decke mitbringen"). */
object Instructions {
    private val verbs = """
        abdecken abgießen abholen abkühlen ablöschen abschmecken abspülen abtropfen anbraten andünsten anrichten anrösten anschwitzen aufkochen
        aufheizen auftauen ausdrücken auspressen ausrollen backen bestreichen bestreuen beträufeln bestellen besorgen braten bringen dazugeben denken
        dünsten durchziehen einfetten einkaufen einlegen einrühren einweichen erhitzen erwärmen formen frittieren füllen garen garnieren geben gießen
        glasieren grillen hacken halbieren heizen herausnehmen hinzufügen hinzugeben kaufen kneten kochen köcheln lassen legen machen marinieren
        mischen mitbringen mitkochen mitnehmen nehmen packen pellen pressen probieren pürieren putzen quellen raspeln rauspressen reiben reinigen
        rösten rühren salzen schälen schichten schlagen schmelzen schmoren schneiden schwenken servieren stellen streuen trocknen überbacken
        umrühren unterheben untermischen unterrühren vermengen vermischen verquirlen verrühren verteilen vorbereiten vorheizen waschen wenden
        zerstampfen aufschlagen bereitstellen heben sieben untermengen verfeinern
        würfeln würzen zerdrücken zerkleinern ziehen zubereiten zugeben zusammenrühren
        geht wird werden muss müssen soll sollte kann können verträgt bleibt reicht passt schmeckt
    """.trim().split(Regex("""\s+""")).toSet()

    private val opening = Regex(
        """^(?:in|im|am|an|auf|alles|dann|danach|anschließend|zuerst|zunächst|zuletzt|nun|jetzt|während|sobald|wenn|falls|nur|bitte|nicht|abends|morgens|""" +
            """mittags|vorher|den|dem|nach(?!\s+(?:belieben|geschmack))|bei(?!\s+bedarf))\s""", RegexOption.IGNORE_CASE)
    private val duration = Regex("""^[\d\s.,/–-]+(?:bis\s+\d+\s*)?(?:min|minuten?|std|stunden?|h|sekunden?|sek|tage?|uhr|grad|°)(?![\p{L}-])""", RegexOption.IGNORE_CASE)
    private val number = Regex("""^\d+[.)]\s+""")

    fun matches(raw: String): Boolean {
        val stripped = IngredientParser.stripBullet(raw).trim('*', '_', '#', ' ')
        if (duration.containsMatchIn(stripped)) return true
        val line = IngredientParser.stripBullet(stripped.replace(number, ""))
        // "3 Eier trennen" bleibt eine Zutat; ein nummerierter Schritt wie "1. Backen" nicht.
        if (line == stripped && line.firstOrNull()?.let { it.isDigit() || it in "½¼¾⅓⅔⅛" } == true) return false
        if (opening.containsMatchIn(line)) return true
        val head = line.split(',', '(', ';', ':', '.').first().replace(rx("""\bzu[mr]\s+\p{L}+""", RegexOption.IGNORE_CASE), "").trim()
        if (head.length > 60) return true
        val words = head.split(rx("""[^\p{L}]+""")).filter { it.isNotEmpty() }
        // "Mit Salz, Pfeffer, Zitrone abschmecken."
        val end = line.trimEnd('.', '!', ' ').substringAfterLast(' ')
        if (end in verbs && ' ' in line && (',' !in line || line.none(Char::isDigit)) && !rx("""\bzu[mr]?\s+\p{L}+[.!]?$""", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        // Kleingeschrieben ein Verb; am Zeilenanfang auch groß, sofern noch etwas folgt ("Würzen mit Salz").
        return words.withIndex().any { (i, w) -> w in verbs || (i == 0 && words.size > 1 && w.lowercase() in verbs) }
    }
}

/** Was die meisten Küchen vorrätig haben. */
object Pantry {
    private val words = setOf("salz", "pfeffer", "zucker", "mehl", "öl", "essig", "senf", "honig", "wasser", "leitungswasser", "edelsüß", "rosenscharf",
        "oregano", "zimt", "muskat", "muskatnuss", "kreuzkümmel", "kümmel", "lorbeer", "lorbeerblatt", "lorbeerblätter", "currypulver", "curry", "kurkuma",
        "chiliflocken", "natron", "speisestärke", "stärke", "mirin", "gewürze", "nudelwasser", "kochwasser", "pastawasser", "salzwasser", "eiswürfel", "bouillon", "brühe", "brühwürfel", "sojasauce", "sojasoße")
    private val endings = listOf("öl", "salz", "pfeffer", "zucker", "mehl", "essig", "backpulver", "paprikapulver", "brühe", "bouillon", "gewürz", "stärke")

    fun has(name: String): Boolean = name.lowercase().split(rx("""[^\p{L}]+""")).let { all -> all.none { it == "thc" || it == "cbd" } && all.any { w -> w in words || endings.any { w.endsWith(it) } } }
}
