package de.stretch.einkaufsliste.core

import java.text.Normalizer

/** Ein Foto zu einem Rezept. [uri]: wo es liegt, [file]: Dateiname, [modified]: damit ein ersetztes Foto neu geladen wird */
data class Picture(val uri: String, val file: String, val modified: Long = 0) {
    private val base = file.substringBeforeLast('.')
    /** Die Nummer am Anfang: "03-aufrollen.webp" ist das dritte. Längere Zahlen sind ein Datum der Kamera. */
    val number = Regex("""^\d{1,3}(?!\d)""").find(base)?.value?.toInt()
    /** Der Name ohne Nummer */
    val name = (if (number == null) base else base.dropWhile { it.isDigit() }).replace(Regex("""[-_\s]+"""), " ").trim(' ', '.', ')')
    /** Das fertige Gericht */
    val isDone = Regex("""\bfertig""", RegexOption.IGNORE_CASE).containsMatchIn(name)
    val isIngredients = Regex("""\bzutaten""", RegexOption.IGNORE_CASE).containsMatchIn(name)
}

/** Die Fotos eines Rezepts in der Reihenfolge ihrer Nummern. [cover] steht in der Übersicht und über dem Rezept. [fixed]: Dateiname → Platz im Kochmodus, null bei Fotos des Nutzers */
data class Gallery(val pictures: List<Picture>, val cover: Picture?, private val fixed: Map<String, String>? = null) {
    /** Welche Fotos auf welche Seite des Kochmodus gehören: 0 sind die Zutaten, danach kommt ein Schritt pro Seite. Was nicht eindeutig passt, fehlt hier. */
    fun pages(steps: List<String>): Map<Int, List<Picture>> {
        val last = steps.indexOfLast { !RecipeParser.isTips(it) } + 1
        val pages = if (fixed == null) Pictures.guess(pictures, steps.take(last)) else pictures.map { p ->
            when (val place = fixed[p.file]) {
                null -> null
                Pictures.START -> 0
                Pictures.END -> last
                else -> steps.indices.filter { place in steps[it] }.singleOrNull()?.plus(1)
            }
        }
        // Ohne Schritte gibt es nur die Seite mit den Zutaten, und das fertige Gericht gehört nicht dorthin.
        return pictures.zip(pages).filter { (p, page) -> page != null && (page > 0 || !p.isDone) }.groupBy({ it.second!! }, { it.first })
    }
}

/** Fotos zu Rezepten: welche die App mitbringt, wie sie zu Schritten passen und wie sie heißen. */
object Pictures {
    val types = setOf("jpg", "jpeg", "png", "webp")
    /** Ordner mit den Fotos, in der App und im Rezeptordner des Nutzers; darin einer je Rezept */
    const val FOLDER = "Bilder"

    /** Platz im Kochmodus: bei den Zutaten, am letzten Schritt oder beim einzigen Schritt, in dem dieser Text steht */
    internal const val START = "^"
    internal const val END = "$"

    /** Alle fest eingebauten Fotos: Ordner unter assets/bilder → Datei und Platz im Kochmodus. Andere Fotos kommen nicht in die App. */
    val builtin: Map<String, Map<String, String>> = mapOf(
        "Burger-Rolle" to mapOf("01-teig-verstreichen.webp" to "verstreichen", "02-fuellung.webp" to "verteilen", "03-aufrollen.webp" to "aufrollen", "04-fertig-gerollt.webp" to END),
        "Keto Philly Cheesesteak-Pfanne" to mapOf("01-zutaten.webp" to START),
        "Keto Cheeseburger Auflauf" to mapOf("01-fertig.webp" to END),
        "Zucchini Nudeln mit Lachs" to mapOf("01-fertig.webp" to END),
        "Brokkoli Haehnchen" to mapOf("01-form.webp" to "Auflaufform", "02-kaese-drauf.webp" to "Käse darüber", "03-fertig.webp" to END),
        "Eier-Hackpfanne" to mapOf("01-fertig.webp" to END),
        "Denglish Breakfast" to mapOf("01-fertig.webp" to END),
        "Rote-Bete-Salat" to mapOf("01-fertig.webp" to END),
        "Nudelsalat mit Curry" to mapOf("01-fertig.webp" to END),
        "Thunfisch-Rahm" to mapOf("01-fertig.webp" to END),
    )
    /** So heißt ein Rezept in der Datei, wenn sein Ordner anders heißt. */
    private val titles = mapOf("Brokkoli-Hähnchen aus dem Ofen" to "Brokkoli Haehnchen")
    /** Solange es kein Foto vom fertigen Gericht gibt, steht dieses in der Übersicht. */
    private val covers = mapOf("Keto Philly Cheesesteak-Pfanne" to "01-zutaten.webp")
    private val folders = (builtin.keys.associateBy { it } + titles).mapKeys { Sync.key(it.key) }

    /** Die eingebauten Fotos zu einem Rezept, das genau so heißt; [asset] macht aus dem Pfad eine Adresse. */
    fun builtin(names: List<String>, asset: (String) -> String): Gallery? {
        val folder = names.firstNotNullOfOrNull { folders[Sync.key(it)] } ?: return null
        val places = builtin.getValue(folder)
        val pictures = places.keys.map { Picture(asset("$folder/$it"), it) }
        return Gallery(pictures, pictures.firstOrNull { it.file == covers[folder] } ?: cover(pictures), places)
    }

    /** Fotos des Nutzers zu einem Rezept */
    fun own(pictures: List<Picture>): Gallery? = pictures.takeIf { it.isNotEmpty() }?.sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.file.lowercase() }))?.let { Gallery(it, cover(it)) }

    private fun cover(pictures: List<Picture>) = pictures.lastOrNull { it.isDone && it.name.startsWith("fertig", true) } ?: pictures.lastOrNull { it.isDone }

    /** "02-kaese-drauf.webp" wird „Käse drauf“. Wie ein Wort mit Umlaut geschrieben wird, weiß das Rezept: [text]. */
    fun caption(picture: Picture, text: String): String {
        val umlauts by lazy { Regex("""\p{L}+""").findAll(Normalizer.normalize(text, Normalizer.Form.NFC)).map { it.value }.filter { w -> w.any { it in "äöüßÄÖÜ" } }.associateBy(::plain) }
        return Regex("""\p{L}+""").replace(picture.name) { m -> umlauts[m.value.lowercase()] ?: m.value }.replaceFirstChar { it.uppercase() }.ifEmpty { "Foto" + (picture.number?.let { " $it" } ?: "") }
    }

    // ---- Fotos des Nutzers den Schritten zuordnen ----

    private fun plain(word: String) = Normalizer.normalize(word, Normalizer.Form.NFC).lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
    private fun words(text: String) = plain(text).split(Regex("""[^\p{L}]+""")).filter { it.length >= 4 && it !in noise }
    private val noise = setOf("foto", "fotos", "bild", "bilder", "photo", "image", "schritt", "step", "fertig", "danach", "dann", "nach", "noch", "alles", "alle", "eine", "einen", "einer", "oder", "dazu", "ohne", "beim")
    private val prefixes = listOf("durch", "unter", "auf", "aus", "ein", "vor", "ab", "an", "um", "zu", "")
    private val endings = listOf("ungen", "ung", "ten", "ter", "te", "en", "er", "es", "et", "n", "e", "t", "s")

    /** Gleich für "aufrollen" und "aufgerollt", "Füllung" und "füllen" */
    private fun stem(word: String): String {
        val participle = prefixes.first { word.startsWith(it + "ge") || it.isEmpty() }.let { p -> if (word.startsWith(p + "ge") && word.length >= p.length + 6) p + word.drop(p.length + 2) else word }
        return endings.firstOrNull { participle.endsWith(it) && participle.length - it.length >= 4 }?.let { participle.removeSuffix(it) } ?: participle
    }

    /**
     * Ordnet Fotos nach Name und Reihenfolge den Seiten des Kochmodus zu, null heißt unklar.
     * Zählt ein Wort aus dem Namen zu genau einem Schritt, passt das Foto dorthin. Kommen mehrere infrage, entscheidet die Lage zwischen den Nachbarn, aber nur, wenn genau einer übrig bleibt.
     */
    internal fun guess(pictures: List<Picture>, steps: List<String>): List<Int?> {
        val texts = steps.map { s -> words(s) }
        val stems = texts.map { t -> t.map(::stem).toSet() }
        fun hits(word: String): Set<Int> = stems.indices.filter { stem(word) in stems[it] }
            // "Form" meint auch die „Auflaufform“, solange nirgends das Wort selbst steht.
            .ifEmpty { texts.indices.filter { i -> texts[i].any { it.endsWith(word) } } }.map { it + 1 }.toSet()
        // Sicher ist, was das Foto selbst sagt.
        val sure = pictures.map { p ->
            when {
                p.isDone -> steps.size.takeIf { it > 0 }
                p.isIngredients -> 0
                else -> Regex("""\bschritt (\d+)""", RegexOption.IGNORE_CASE).find(p.name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..steps.size }
            }
        }
        val possible = pictures.mapIndexed { i, p ->
            val places = if (sure[i] != null || p.isDone) emptyList() else words(p.name).map(::hits).filter { it.isNotEmpty() }
            places.filter { it.size == 1 }.ifEmpty { places }.reduceOrNull(Set<Int>::intersect).orEmpty()
        }
        val found = pictures.indices.map { possible[it].singleOrNull() }
        if (pictures.any { it.number == null }) return pictures.indices.map { sure[it] ?: found[it] }
        // Widersprechen sich Nummern und Schritte, ist keines der beiden Fotos sicher.
        val ordered = found.mapIndexed { i, page -> page?.takeIf { found.withIndex().none { (k, other) -> other != null && (k < i && other > page || k > i && other < page) } } }
        val known = pictures.indices.map { sure[it] ?: ordered[it] }
        return pictures.indices.map { i ->
            known[i] ?: run {
                if (found[i] != null) return@run null
                val before = known.take(i).filterNotNull().maxOrNull() ?: 0
                val after = known.drop(i + 1).filterNotNull().minOrNull() ?: (steps.size + 1)
                possible[i].singleOrNull { it in before + 1 until after }
            }
        }
    }
}
