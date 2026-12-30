package de.stretch.einkaufsliste.core

/** Einzahl und Mehrzahl von Zutaten, die man einzeln zählt. Es zählt das Ende des Wortes: "Gemüsezwiebel" wird wie "Zwiebel" behandelt. */
internal object Plural {
    /** Weibliche Wörter auf -n: Ein Eigenschaftswort davor bleibt, wie es ist ("rote Zwiebel", "rote Zwiebeln"). */
    private val withN = ("zwiebel kartoffel dattel wurzel tomate gurke zitrone limette orange mandarine karotte möhre rübe aubergine schalotte zehe scheibe schote stange knolle " +
        "banane birne pflaume feige traube kirsche beere pastinake sardelle garnele keule frikadelle waffel").split(' ').associateWith { it + "n" }
    private val others = mapOf("apfel" to "äpfel", "nuss" to "nüsse", "kürbis" to "kürbisse", "pilz" to "pilze", "pfirsich" to "pfirsiche", "champignon" to "champignons", "avocado" to "avocados",
        "mango" to "mangos", "kiwi" to "kiwis", "jalapeño" to "jalapeños", "habanero" to "habaneros", "chili" to "chilis", "filet" to "filets", "steak" to "steaks", "brust" to "brüste",
        "wurst" to "würste", "tortilla" to "tortillas", "wrap" to "wraps")
    /** Nur als ganzes Wort, sonst wäre auch "Brei" ein Ei. */
    private val eggs = Regex("""^(.*-|hühner|wachtel|)(ei|eier)$""", RegexOption.IGNORE_CASE)
    private val words = withN + others
    private val adjectives = Regex("""^(?:(?!oder )\p{Ll}+(?:e|er|es) )*$""")

    private fun String.like(old: String) = if (old.first().isUpperCase()) replaceFirstChar { it.uppercase() } else this

    private fun plural(word: String): String? {
        eggs.matchEntire(word)?.let { m -> return if (m.groupValues[2].length == 2) word + "er" else null }
        val (one, many) = words.entries.firstOrNull { word.endsWith(it.key, true) } ?: return null
        return word.dropLast(one.length) + many.like(word.takeLast(one.length))
    }

    fun singular(word: String): String? {
        eggs.matchEntire(word)?.let { m -> return if (m.groupValues[2].length == 4) word.dropLast(2) else null }
        val (one, many) = words.entries.firstOrNull { word.endsWith(it.value, true) } ?: return null
        return word.dropLast(many.length) + one.like(word.takeLast(many.length))
    }

    /** "Zwiebel" wird bei 2 zu "Zwiebeln", "Zwiebeln" bei ½ zu "Zwiebel"; was nicht sicher ist, bleibt stehen. */
    fun of(name: String, amount: Double?): String {
        val noun = name.substringAfterLast(' ')
        val before = name.removeSuffix(noun)
        if (amount == null || !adjectives.matches(before)) return name
        if (amount > 1) return plural(noun)?.let { before.replace(rx("""e[rs] """), "e ") + it } ?: name
        // "große Eier" ergäbe "großes Ei": Das Geschlecht steht nur bei den Wörtern auf -n fest.
        if (before.isNotEmpty() && withN.values.none { noun.endsWith(it, true) }) return name
        return singular(noun)?.let { before + it } ?: name
    }
}
