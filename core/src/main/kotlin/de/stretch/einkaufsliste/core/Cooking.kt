package de.stretch.einkaufsliste.core

/** Hilfen für den Kochmodus. */
object Cooking {
    data class Timer(val label: String, val seconds: Int)

    private val time = Regex("""(\d+(?:[.,]\d+)?|½|eine halbe|eine|einer)\s*(?:(?:-|–|bis)\s*\d+(?:[.,]\d+)?\s*)?(minuten?|min|stunden?|std|sekunden?|sek)\b""", RegexOption.IGNORE_CASE)

    /** Zeitangaben eines Schritts; bei "10-15 Minuten" zählt die kürzere, damit man rechtzeitig nachsieht. */
    fun timers(step: String): List<Timer> = time.findAll(step).mapNotNull { m ->
        val value = when (val t = m.groupValues[1].lowercase()) {
            "½", "eine halbe" -> 0.5
            "eine", "einer" -> 1.0
            else -> t.replace(',', '.').toDouble()
        }
        val unit = m.groupValues[2].lowercase()
        val factor = if (unit.startsWith("st")) 3600 else if (unit.startsWith("sek")) 1 else 60
        // Android-Wecker nehmen höchstens 24 Stunden an.
        val seconds = (value * factor).toInt().takeIf { it in 1..86_400 } ?: return@mapNotNull null
        val label = when {
            seconds % 3600 == 0 -> "${seconds / 3600} Std."
            seconds >= 3600 -> "${seconds / 3600} Std. ${seconds % 3600 / 60} Min."
            seconds >= 60 -> "${seconds / 60} Min."
            else -> "$seconds Sek."
        }
        Timer(label, seconds)
    }.distinct().toList()

    /** Zutaten, die ein Schritt nennt ("Spinat" trifft "Blattspinat"). "Kleine Klumpen" meint nicht "3 kleine Dosen Tomatenmark". */
    fun mentioned(step: String, ingredients: List<Ingredient>): List<Ingredient> {
        val names = ingredients.map { Planner.tokens(ShoppingList.bare(it.name)) }
        fun find(fits: (String) -> Boolean) = names.indices.filter { names[it].any(fits) }
        // Heißt eine Zutat genau so, ist die ähnliche nicht gemeint: "Tomaten" und "Tomatenmark"
        val found = Planner.tokens(step).flatMap { w ->
            find { Planner.same(w, it) }.ifEmpty { find { t -> (t.length >= 4 && w.startsWith(t)) || (w.length >= 4 && t.startsWith(w)) || (w.length >= 5 && t.endsWith(w)) } }
        }.toSet()
        return ingredients.filterIndexed { i, _ -> i in found }
    }
}
