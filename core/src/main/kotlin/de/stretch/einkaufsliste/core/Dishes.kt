package de.stretch.einkaufsliste.core

private val ignore = RegexOption.IGNORE_CASE

/** Gericht, aus dem der Koch-Agent wählen kann. [ingredients] sind nur die Namen; [minutes] fehlt, wenn das Rezept keine Zeit nennt. */
data class Dish(
    val id: String, val title: String, val diet: Diet = Diet.OTHER, val ingredients: List<String> = emptyList(),
    val minutes: Int? = null, val favorite: Boolean = false, val category: String = "",
) {
    private val words: Set<String> by lazy { (ingredients + title).flatMap { Planner.tokens(it) }.toSet() }

    /** Kommt das Wort im Namen oder in einer Zutat vor? "Bohnen" trifft auch "Bohneneintopf". */
    fun has(word: String): Boolean = Planner.tokens(word).all { w ->
        val stem = if (w.length > 4) w.replace(rx("""(?:en|er|n|e|s)$"""), "") else w
        words.any { it == w || (if (stem.length >= 4) stem in it else it.startsWith(stem)) }
    }

    internal fun isWithin(limit: Int?) = limit == null || minutes != null && minutes <= limit

    /** Keine Soßen, Dips, Teige, Brote, Süßspeisen und Getränke: Danach plant niemand einen Abend. */
    val isMain: Boolean by lazy { !sideCategory.containsMatchIn(category) && !side.containsMatchIn(head()) && !(ingredients.any { sweet.containsMatchIn(it) } && ingredients.none { savory.containsMatchIn(it) }) }

    /** "Nudeln mit Tomatensoße" sind Nudeln, "Tomatensoße" ist eine Soße. */
    private fun head() = title.split(rx("""\s+(?:mit|in|im|auf|an|am|für|aus|von|vom|nach|und|à)\s+|\s*[(,–]""", ignore)).first().trim()

    /** Woran man merkt, dass zwei Tage hintereinander das Gleiche auf den Tisch kommt: Fleisch oder Fisch, Beilage und Form */
    internal val theme: Set<Kind> by lazy {
        listOf(listOf(Kind.FISH, Kind.CHICKEN, Kind.MEAT), listOf(Kind.PASTA, Kind.RICE, Kind.POTATO), listOf(Kind.SOUP, Kind.BAKE, Kind.SALAD, Kind.PIZZA, Kind.EGG)).mapNotNull { l -> l.firstOrNull { it.fits(this) } }.toSet()
    }

    companion object {
        private val side = Regex("""(?:so(?:ß|ss)en?|saucen?|dips?|cremes?|crèmes?|aufstrich|pesto|teig|brote?|brötchen|focaccia|ciabatta|baguettes?|fladen|mousse|pudding|(?<!r)eis|sorbet|smoothies?|shakes?|saft|säfte|limonade|tee|kaffee|""" +
            """cocktails?|likör|marmelade|konfitüre|gelee|chutney|dressing|vinaigrette|marinade|butter|mayonnaise|mayo|ketchup|gewürz\p{L}*|kekse?|plätzchen|cookies?|brownies?|pralinen?|riegel|granola|müsli|porridge|oats|breakfast|""" +
            """dessert|nachtisch|tiramisu|cotta|crumble|kompott|\bmett|hummus|guacamole|[tz]s?atsiki|tzatziki|topping|brühe|fond)$""", ignore)
        private val sideCategory = Regex("""dessert|nachtisch|nachspeise|süß|kuchen|gebäck|getränk|drink|soße|sauce|dip|aufstrich|beilage|brot|snack|frühstück|grundrezept""", ignore)
        private val sweet = Regex("""zucker|schoko|kakao|vanill|erythrit|xylit|süßstoff|stevia|marmelade|nutella|nougat|marzipan""", ignore)
        private val savory = Regex("""fleisch|(?<!ge)hack|speck|schinken|wurst|hähnchen|huhn|pute|fisch|lachs|garnele|käse(?!kuchen)|feta|mozzarella|parmesan|zwiebel|knoblauch|pfeffer|brühe|tomate|paprika|kartoffel|nudel|linsen|bohnen|kohl|senf|curry""", ignore)
        private val categoryLine = Regex("""(?:^|·)\s*kategorien?\s*:\s*([^·\n]+)""", setOf(ignore, RegexOption.MULTILINE))

        fun of(id: String, title: String, recipe: Recipe, diet: Diet, favorite: Boolean = false) = Dish(id, title, diet, (recipe.ingredients + recipe.variants.flatMap { it.ingredients }).map { it.name }.distinct(),
            RecipeParser.time(recipe.text)?.let { t -> Cooking.timers(t).sumOf { it.seconds } / 60 }?.takeIf { it > 0 }, favorite, categoryLine.find(recipe.text)?.groupValues?.get(1)?.trim().orEmpty())
    }
}

/** Ernährungsweise, nach der der Koch-Agent auswählt */
enum class Food(val label: String, words: String) {
    ALL("Alles", "alles"), KETO("Keto", """keto\p{L}*|low-?carb"""), VEGAN("Vegan", """vegan\p{L}*"""), VEGGIE("Vegetarisch", """vegetarisch\p{L}*|vegetarier\p{L}*|veggie|fleischlos\p{L}*""");

    private val named = Regex(words, ignore)

    fun fits(dish: Dish) = when (this) {
        ALL -> true
        KETO -> dish.diet == Diet.KETO
        VEGAN -> dish.diet == Diet.VEGAN || dish.ingredients.isNotEmpty() && dish.ingredients.none { Diet.isAnimal(it) }
        VEGGIE -> dish.diet == Diet.VEGAN || dish.ingredients.isNotEmpty() && (dish.ingredients + dish.title).none { Diet.isMeat(it) }
    }

    companion object {
        fun named(word: String): Food? = (entries - ALL).firstOrNull { it.named.matches(word) }
    }
}

/** Arten von Gerichten und Zutaten, wie man sie sich wünscht. [names]: So heißen sie in einem Wunsch. [strict]: Gewünscht zählt nur der Name des Gerichts, denn Eier sind auch im Kuchen. */
internal enum class Kind(names: String, words: String, private val strict: Boolean = false, private val meat: Boolean = false) {
    FISH("""fisch(?:gerichte?)?s?|meeresfrüchte\p{L}*""", """lachs(?!schinken)|fisch(?!so|sau)|garnele|krabbe|shrimp|scampi|forelle|kabeljau|dorsch|zander|hering|matjes|makrele|sardine|muschel(?!nudel)|scholle|pangasius|dorade|heilbutt|calamari""", meat = true),
    CHICKEN("""huhn|hühnchen\p{L}*|hähnchen\p{L}*|hühnerfleisch|chicken""", """hähnchen|haehnchen|huhn|hühn(?!er(?:brühe|fond|ei|bouillon))|chicken""", meat = true),
    POULTRY("""geflügel\p{L}*""", """${CHICKEN_WORDS}|pute|truthahn|\bente(?:n|\b)|gans\b|gänse|geflügel(?!brühe|fond)""", meat = true),
    MEAT("""fleisch(?:gerichte?|ig\p{L}*)?""", """(?<!ge)hack(?!t)|fleisch(?!tomate|brühe|los)|speck|schinken|wurst|würst|salami|rind(?!e\b|er(?:brühe|fond|bouillon))|schwein|lamm|gulasch|roulade|steak|bacon|schnitzel|kass?e?ler|chorizo|""" +
        """gyros|kalb|\bmett\b|cabanossi|serrano|pancetta|prosciutto|rippchen|beef|pute|truthahn|\bente(?:n|\b)|gans\b|gänse|geflügel(?!brühe|fond)|$CHICKEN_WORDS""", meat = true),
    PASTA("""nudeln?(?:gerichte?)?|pasta(?:gerichte?)?""", """nudel(?!holz)|pasta|spaghetti|penne|makkaroni|maccheroni|tagliatelle|fusilli|lasagne|orecchiette|farfalle|linguin|rigatoni|spätzle|ravioli|tortellini|cannelloni|fettuccin|gnocchi"""),
    RICE("""reis(?:gerichte?)?""", """(?<![pk])reis\b|risotto|paella|sushi"""),
    POTATO("""kartoffeln?(?:gerichte?)?|pommes""", """kartoffel(?!stärke|mehl)|pommes|rösti|gnocchi"""),
    MUSHROOM("""pilze?n?|champignons?""", """pilz|champignon|pfifferling|shiitake|seitling|enoki|portobello"""),
    CHEESE("""käse""", """käse|parmesan|mozzarella|feta\b|gouda|emmentaler|gruyère|pecorino|halloumi|camembert|cheddar|mascarpone|ricotta"""),
    NUTS("""nuss|nüssen?""", """nuss|nüsse|mandel|cashew|pistazie|pekan"""),
    SOUP("""suppen?|eintopf|eintöpfe|süppchen""", """suppe(?!n)|eintopf|süppchen|ramen|gazpacho|minestrone|soljanka|borschtsch""", strict = true),
    BAKE("""auflauf|aufläufe|gratins?|überbackene[sr]?|ofengerichte?""", """auflauf|gratin|lasagne|überbacken|moussaka|\bofen|blech|quiche""", strict = true),
    SALAD("""salate?n?""", """salat""", strict = true),
    PIZZA("""pizzas?|pizzen""", """pizza|pinsa|flammkuchen""", strict = true),
    PAN("""pfannen?(?:gerichte?)?""", """pfanne""", strict = true),
    EGG("""eiern?|ei|eierspeisen?|eiergerichte?""", """omelett|frittata|rührei|\beier?\b|spiegelei|shakshuka|eigelb|eiweiß""", strict = true);

    private val named = Regex(names, ignore)
    private val words = Regex(words, ignore)

    fun isNamed(word: String) = named.matches(word)
    fun breaks(food: Food) = when (food) {
        Food.ALL -> false
        Food.KETO -> this == PASTA || this == RICE || this == POTATO
        Food.VEGAN -> meat || this == CHEESE || this == EGG
        Food.VEGGIE -> meat
    }
    /** Ein Wunsch wie "einmal Fisch" */
    fun fits(dish: Dish) = if (strict) words.containsMatchIn(dish.title) else isIn(dish)
    /** Für "ohne Eier" zählen auch die Zutaten. */
    fun isIn(dish: Dish) = !(meat && dish.diet == Diet.VEGAN) && (dish.ingredients + dish.title).any { words.containsMatchIn(it) && !(meat && Diet.isPlant(it)) }
}

private const val CHICKEN_WORDS = """hähnchen|haehnchen|huhn|hühn(?!er(?:brühe|fond|ei|bouillon))|chicken"""

/** Was ein Gericht erfüllen soll: "schnelles Nudelgericht", "was mit Hähnchen", "Fisch oder Salat", "Suppe ohne Sahne" */
internal class Taste(text: String) {
    private class Option(val tests: List<(Dish) -> Boolean>, val names: List<String>, val kinds: List<Kind>, val foods: List<Food>)

    private val options = text.split(rx("""\s+(?:oder|bzw\.?)\s+""", ignore)).map { read(it) }.filter { it.tests.isNotEmpty() || it.names.isNotEmpty() }
    val isEmpty get() = options.isEmpty()
    /** Nennt nur Arten und Eigenschaften, kein bestimmtes Gericht */
    val isGeneral get() = options.isNotEmpty() && options.all { it.names.isEmpty() }
    /** Nur Gerede, kein Wunsch: "darf länger dauern" */
    val isChatter get() = options.isNotEmpty() && options.all { o -> o.tests.isEmpty() && o.names.all { chatter.matches(it) } }
    /** Könnte der Name eines Gerichts sein, zu dem es kein Rezept gibt: "Königsberger Klopse" */
    val isName get() = options.singleOrNull()?.names?.let { it.size in 1..4 && it.none { word -> chatter.matches(word) } } == true

    fun fits(dish: Dish) = options.any { o -> o.tests.all { it(dish) } && o.names.all { dish.has(it) } }

    /** Heißt das Gericht genau so? "schnelles Omelett" nennt das Omelett, nicht das Pizza-Omelett. */
    fun isNameOf(dish: Dish) = options.any { o -> o.names.isNotEmpty() && Planner.isSame(dish.title, o.names.joinToString(" ")) }

    /** Widerspricht der Wunsch selbst der Ernährungsweise? "vegetarisch, einmal Fisch" ist so gemeint. */
    fun breaks(food: Food) = options.any { o -> o.foods.isNotEmpty() && food !in o.foods || o.kinds.any { it.breaks(food) } }

    companion object {
        /** Bis hierhin gilt ein Rezept als schnell. */
        const val QUICK = 30
        private val not = Regex("""ohne|kein\p{L}*|nicht|nichts|bloß""", ignore)
        private val quick = Regex("""schnell\p{L}*|fix\p{L}*|zackig\p{L}*|blitz\p{L}*""", ignore)
        private val favorite = Regex("""favorit\p{L}*|lieblings\p{L}*""", ignore)
        private val filler = Regex("""(?:irgend)?(?:et)?was|(?:irgend)?(?:ein|eine|einen|einem|einer|eines)|der|die|das|den|dem|des|mit|und|als|gerichte?|rezepte?|essen|gern|gerne|lieber|mal|wieder|bitte|auch|lecker\p{L}*|gut\p{L}*|schön\p{L}*|so|zum|zur|am|an|im|in|""" +
            """für|von|aus|nach|gibt|gibts|es|koch(?:en?|t|st)?|mach\p{L}*|wir|ich|mir|uns|möchte\p{L}*|will|wollen|soll|sollen|sollte|hätte\p{L}*|haben|abends?|mittags?|abendessen|mittagessen|dann|noch|nur|ja|doch|dazu|plan(?:en?|t|st|s)?|wochenplan|speiseplan|""" +
            """essensplan|erstell\p{L}*|gib|woche|tage?n?|bloß|einfach\p{L}*|also|dabei|sein|wäre|mehr|sonst|alle|alles|okay|ok|danke|hallo|hi|kannst|du|zu|bei|auf|jeweils|je|jede[nrs]?|nächste[nrs]?|kommende[nrs]?|kommt|kommen|besuch|gäste?n?|freunde?n?|familie|ha(?:be|b|t|st)|muss|müssen|darf|dürfen|geht|gehen|mag|mögen|isst|""" +
            """viel\p{L}*|überrasch\p{L}*|egal|beliebig\p{L}*|vorschl[aä]g\p{L}*|idee\p{L}*|abwechslung\p{L}*|irgendwie|monat|sofort|sind|ist|bin|brauch\p{L}*|bräucht\p{L}*|da|rest|mich|euch|passt|neue[nrs]?|ganze[nrs]?|paar|besonder\p{L}*|speziell\p{L}*|toll\p{L}*|wünsch\p{L}*|lust|appetit|hunger|(?:auf|ver)brauch\p{L}*|verwert\p{L}*|übrig|weg|ma|hab|ne|nen|bissch?en|na|dass?|geben|besten?|ander(?:e[nrs]?)?|andre[nrs]?|verschieden\p{L}*""", ignore)
        private val joining = Regex("""und|oder|mit""", ignore)
        private val chatter = Regex("""dauer\p{L}*|länger|kürzer|zeit|leute|vielleicht|eventuell|evtl|weiß|weiss|überleg\p{L}*|spontan|später|früher|arbeit\p{L}*|geburtstag|auf(?:wend|wänd)ig\p{L}*|ausgefallen\p{L}*""", ignore)

        fun isNegative(text: String) = words(text).any { not.matches(it) }

        /** Ohne Füllwörter; leer, wenn nichts übrig bleibt */
        fun bare(text: String) = words(text).filterNot { filler.matches(it) }.joinToString(" ")
        /** Wie [bare], behält aber die Bindewörter dazwischen: "Hähnchen mit Reis" */
        fun label(text: String): String {
            val words = words(text).filter { !filler.matches(it) || joining.matches(it) }.dropWhile { joining.matches(it) }.dropLastWhile { joining.matches(it) }
            return words.filterIndexed { i, w -> i == 0 || !joining.matches(w) || !joining.matches(words[i - 1]) }.joinToString(" ")
        }
        private fun words(text: String) = text.split(rx("""[^\p{L}\p{N}-]+""")).map { it.trim('-') }.filter { it.any(Char::isLetter) }

        private fun read(text: String): Option {
            val tests = mutableListOf<(Dish) -> Boolean>()
            val names = mutableListOf<String>()
            val kinds = mutableListOf<Kind>()
            val foods = mutableListOf<Food>()
            var without = false
            var excluded = false
            for (word in words(text)) {
                if (not.matches(word)) { without = true; excluded = false; continue }
                // "ohne Fleisch mit Käse": Das "mit" beendet, was es nicht geben soll; in "nichts mit Käse" gehört es dazu.
                if (word.equals("mit", true) && excluded) without = false
                if (filler.matches(word)) continue
                val negative = without
                excluded = negative
                val kind = Kind.entries.firstOrNull { it.isNamed(word) }
                val food = Food.named(word)
                if (!negative) { kind?.let { kinds += it }; food?.let { foods += it } }
                val test: ((Dish) -> Boolean)? = when {
                    kind != null -> { d -> if (negative) !kind.isIn(d) else kind.fits(d) }
                    food != null -> { d -> food.fits(d) != negative }
                    quick.matches(word) -> { d -> d.minutes != null && d.minutes <= QUICK }
                    favorite.matches(word) -> { d -> d.favorite != negative }
                    negative -> { d -> !d.has(word) }
                    else -> null
                }
                if (test != null) tests += test else names += word
            }
            return Option(tests, names, kinds, foods)
        }
    }
}
