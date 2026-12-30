package de.stretch.einkaufsliste.core

import java.text.Collator
import java.util.Locale

/** Reihenfolge der Rezepte: erst Keto, dann Vegan, dann alles andere. */
enum class Diet(val label: String) {
    KETO("Keto"), VEGAN("Vegan"), OTHER("Weitere Rezepte");

    companion object {
        private val keto = Regex("""(?<![\p{L}\p{N}])keto(?!\p{Ll}{4,})""", RegexOption.IGNORE_CASE)
        private val vegan = Regex("""(?<![\p{L}\p{N}])vegan(?:e[rsnm]?|ism\p{L}*)?(?![\p{L}])""", RegexOption.IGNORE_CASE)
        private val not = Regex("""\b(?:nicht|kein[ems]*|un)\s+(?:keto|vegan)\b""", RegexOption.IGNORE_CASE)
        private val tag = Regex("""^[#*_\s-]*(?:tags?|kategorien?|ernährung|ernährungsform|art)\s*:""", RegexOption.IGNORE_CASE)
        private const val MEAT = """(?<!ge)hack(?!t)|fleisch(?!tomate)|speck|schinken|wurst|würst|salami|hähnchen|haehnchen|huhn|hühner(?!ei)|pute|truthahn|\bente(?:n|\b)|gans\b|gänse|geflügel|rind(?!e\b)|schwein|lamm|kalb|gulasch|roulade|steak|bacon|serrano|chorizo|""" +
            """pancetta|prosciutto|schmalz|lachs|fisch|garnele|krabbe|shrimp|scampi|forelle|kabeljau|hering|matjes|makrele|sardelle|sardine|muschel(?!nudel)|worcester|gelatine"""
        private val meat = Regex(MEAT, RegexOption.IGNORE_CASE)
        private val animal = Regex("""$MEAT|milch|butter|sahne|rahm|joghurt|quark|skyr|käse|parmesan|pecorino|mozzarella|feta\b|halloumi|schmand|crème|creme fraiche|mascarpone|ricotta|gouda|emmentaler|gruyère|camembert|cheddar|honig|ghee|""" +
            """\beiern?\b|\bei\b|eigelb|eiweiß""", RegexOption.IGNORE_CASE)
        private val plantBased = Regex("""vegan|vegetar|veggie|pflanz|kokos|hafer|soja|mandel|reis(?=milch|drink)|erdnuss|tofu|seitan|kakao|hefe|kichererbse|cashew|margarine""", RegexOption.IGNORE_CASE)

        /** Maßgeblich sind Name, Überschriften und Stichwörter; [name] ist der Dateiname mit Unterordner. */
        fun of(name: String, recipe: Recipe? = null): Diet {
            val titles = listOf(name.replace('_', ' '), recipe?.title.orEmpty()) + recipe?.variants.orEmpty().map { it.title } +
                recipe?.text.orEmpty().lines().filter { it.trimStart().startsWith("#") || tag.containsMatchIn(it) }
            fun named(word: Regex) = titles.any { word.containsMatchIn(it.replace(not, " ")) }
            return when {
                named(keto) -> KETO
                named(vegan) -> VEGAN
                // Steht "vegan" nur im Text, entscheiden die Zutaten.
                recipe != null && vegan.containsMatchIn(recipe.text.replace(not, " ")) && recipe.ingredients.none { isAnimal(it.name) } -> VEGAN
                else -> OTHER
            }
        }

        internal fun isPlant(name: String) = plantBased.containsMatchIn(name)
        internal fun isAnimal(name: String) = animal.containsMatchIn(name) && !isPlant(name)
        /** Fleisch oder Fisch, auch als Brühe */
        internal fun isMeat(name: String) = meat.containsMatchIn(name) && !isPlant(name)

        private val collator = Collator.getInstance(Locale.GERMAN).apply { strength = Collator.SECONDARY }

        /** Alphabetisch wie im Wörterbuch, Wort für Wort: "Äpfel" steht bei A, "Vegane Soße" vor "Veganes Mett". */
        val alphabetical: Comparator<String> = Comparator { a, b ->
            val (x, y) = listOf(a, b).map { it.split(' ', '-') }
            // Sortiert wird auch im Hintergrund, der Vergleich selbst verträgt aber keine zwei Aufrufe gleichzeitig.
            synchronized(collator) { x.zip(y).firstNotNullOfOrNull { (v, w) -> collator.compare(v, w).takeIf { it != 0 } } } ?: x.size.compareTo(y.size)
        }
    }
}
