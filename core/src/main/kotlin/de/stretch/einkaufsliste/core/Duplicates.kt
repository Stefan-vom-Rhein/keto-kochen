package de.stretch.einkaufsliste.core

/** Findet im Rezeptordner Dateien, die dasselbe Gericht meinen. Maßgeblich ist die MD-Datei; ohne sie schlägt die App nur gleiche Kopien vor. Ändert selbst nichts. */
object Duplicates {
    /** [path] ab dem Rezeptordner, [name] wie in [Sync.fileName] */
    class File(val id: String, val path: String, val name: String, val modified: Long, val recipe: Recipe) {
        val extension = name.substringAfterLast('.', "").lowercase()
        internal val key = Sync.key(name)
        internal val base = dish(name)
        internal val title = Sync.key(recipe.title)
        internal val names = recipe.variants.flatMap { it.ingredients }.ifEmpty { recipe.ingredients }.map { Sync.key(it.name) }.toSet()
        internal val text = recipe.text.trim()
        internal val isNote = extension == "md"
    }

    /** [sure]: ist von vornherein angehakt; bei allem anderen soll der Nutzer erst vergleichen. */
    class Old(val file: File, val reason: String, val sure: Boolean)

    /** [keep] bleibt. Ohne MD-Datei und ohne gleiche Kopie gibt es keinen Vorschlag, dann stehen alle in [open]. */
    class Group(val title: String, val keep: File?, val old: List<Old>, val open: List<File> = emptyList())

    private val copy = Regex("""[\s_–-]*(?:\(\d{1,2}\)|(?<![\p{L}\p{N}])(?:kopie|copy)(?:[\s_]*\(?\d{1,2}\)?)?|(?<![\p{L}\p{N}])(?:alt|old|v\d{1,2}|(?:alte )?version(?: \d{1,2})?)\)?)$""", RegexOption.IGNORE_CASE)

    /** "Brot (1).md", "Brot - Kopie (2).md" und "Brot_alt.md" → "brot" */
    internal fun dish(name: String): String {
        var base = if (name.substringAfterLast('.', "").lowercase() in Sync.types) name.substringBeforeLast('.') else name
        while (true) base = base.replace(copy, "").trimEnd(' ', '_', '-', '–', '(').takeIf { it != base && it.isNotBlank() } ?: return Sync.key(base)
    }

    /** Anteil gemeinsamer Zutaten; null, wenn eine Datei zu wenige nennt, etwa ein eingescanntes PDF. */
    private fun overlap(a: File, b: File): Double? =
        if (a.names.size < 3 || b.names.size < 3) null else (a.names intersect b.names).size.toDouble() / (a.names union b.names).size

    private fun same(a: File, b: File) = a.text.isNotEmpty() && a.text == b.text && a.extension == b.extension

    /** Warum [file] zum Gericht von [keep] gehört; null, wenn es ein anderes ist. */
    private fun compare(file: File, keep: File): Old? {
        val shared = overlap(file, keep)
        val kind = file.extension.uppercase()
        return when {
            same(file, keep) -> Old(file, "Gleicher Inhalt", true)
            file.base == keep.base -> when {
                file.isNote -> Old(file, "Gleiches Gericht, aber anderer Inhalt. Bitte vergleichen", false)
                shared != null && shared < 0.3 -> Old(file, "$kind mit demselben Namen, aber anderen Zutaten. Bitte vergleichen", false)
                file.key == keep.key -> Old(file, "$kind zum selben Gericht", true)
                else -> Old(file, "$kind zum selben Gericht, alter Name", shared != null && shared >= 0.5)
            }
            // "Rezept" oder "Zutaten" heißen viele, deshalb müssen auch die Zutaten passen.
            file.title.isNotEmpty() && (file.title == keep.title || file.title == keep.base || file.base == keep.title) && shared != null && shared >= 0.5 ->
                Old(file, if (file.isNote) "Alter Name, anderer Inhalt. Bitte vergleichen" else "$kind zum selben Gericht, alter Name", !file.isNote)
            shared != null && shared >= 0.8 && file.names.size >= 5 -> Old(file, "Fast dieselben Zutaten, anderer Name. Bitte vergleichen", false)
            else -> null
        }
    }

    fun find(files: List<File>): List<Group> {
        // Bei gleichen Kopien bleibt die mit dem richtigen Namen, dann die neuere.
        val best = compareBy<File>({ it.key != it.base }, { it.title.isNotEmpty() && it.base != it.title }, { '/' in it.path }, { -it.modified }, { it.path })
        val (notes, others) = files.sortedWith(best).partition { it.isNote && RecipeParser.isRecipe(it.name, it.recipe) }
        val kept = LinkedHashMap<File, MutableList<Old>>()
        fun attach(file: File): Boolean {
            val (keep, old) = kept.keys.mapNotNull { k -> compare(file, k)?.let { k to it } }.minWithOrNull(compareBy({ !it.second.sure }, { it.first.base != file.base }, { -(overlap(file, it.first) ?: 0.0) })) ?: return false
            kept.getValue(keep) += old
            return true
        }
        for (f in notes) if (!attach(f)) kept[f] = mutableListOf()
        val rest = others.filter { !it.isNote && !attach(it) && RecipeParser.isRecipe(it.name, it.recipe) }
        val alone = rest.groupBy { it.base }.values.filter { it.size > 1 }.map { all ->
            val first = all.first()
            if (all.all { it === first || same(it, first) }) Group(first.recipe.title, first, all.drop(1).map { Old(it, "Gleicher Inhalt", true) })
            else Group(first.recipe.title, null, emptyList(), all)
        }
        return (kept.filterValues { it.isNotEmpty() }.map { (keep, old) -> Group(keep.recipe.title, keep, old.sortedBy { it.file.path }) } + alone).sortedWith(compareBy(Diet.alphabetical) { it.title })
    }
}
