package de.stretch.einkaufsliste

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import de.stretch.einkaufsliste.core.Choice
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.Recipe
import de.stretch.einkaufsliste.core.RecipeDraft
import de.stretch.einkaufsliste.core.RecipeParser
import de.stretch.einkaufsliste.core.ShoppingList
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Erst Keto, dann Vegan, dann alles andere, jeweils mit Überschrift. */
fun LazyListScope.byDiet(recipes: List<RecipeRef>, row: @Composable (RecipeRef) -> Unit) = recipes.groupBy { it.diet }.let { groups ->
    groups.forEach { (diet, group) ->
        // "Weitere Rezepte" allein sagt nichts.
        if (groups.size > 1 || diet != Diet.OTHER) item(key = diet) { Heading(diet.label) }
        items(group, key = { "${it.source}:${it.id}" }) { row(it) }
    }
}

@Composable
private fun FavoriteButton(model: AppModel, ref: RecipeRef) = model.isFavorite(ref).let { on ->
    IconButton({ model.toggleFavorite(ref) }) {
        Icon(if (on) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (on) "${ref.title} ist Favorit" else "${ref.title} zu den Favoriten",
            tint = if (on) MaterialTheme.colorScheme.primary else LocalContentColor.current)
    }
}

@Composable
fun RecipesView(model: AppModel) {
    var chosen by rememberSaveable { mutableStateOf(Source.LIBRARY) }
    // Ohne verbundene Cloud steht die erste für alle und führt zu den Einstellungen dafür.
    val tabs = sources.filter { !it.isCloud || model.connected(it) }.let { t -> if (t.any { it.isCloud }) t else (t + sources.first { it.isCloud }).sorted() }
    val source = chosen.takeIf { it in tabs } ?: if (chosen.isCloud) tabs.first { it.isCloud } else Source.LIBRARY
    var favorites by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(favorites, { favorites = true; query = "" }, { Text("Favoriten") })
        tabs.forEach { s -> FilterChip(!favorites && source == s, { favorites = false; chosen = s; query = "" }, { Text(if (s.isCloud && !model.connected(s)) CLOUD else if (s == Source.LOCAL) s.label else model.label(s)) }) }
    }
    if (!favorites && !model.connected(source)) return Column(Modifier.verticalScroll(rememberScrollState())) { SourceSettings(model, source) }
    if (!favorites && source != Source.PICNIC) SyncNotices(model, Modifier.padding(16.dp, 4.dp))
    val online = !favorites && source == Source.PICNIC
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), singleLine = true,
        placeholder = { Text(if (online) "Bei Picnic suchen" else "Suchen") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions { if (online) model.searchPicnic(query) })
    var all by rememberSaveable(source) { mutableStateOf(false) }
    val others = if (favorites) 0 else model.recipes(source, true).size - model.recipes(source).size
    val list = (if (favorites) model.allRecipes().filter { model.isFavorite(it) } else model.recipes(source, all)).filter { online || it.matches(query) }
    Box(Modifier.fillMaxSize()) {
        if (list.isEmpty() && model.busy == 0) Hint(when {
            query.isNotBlank() -> "Keine Rezepte gefunden."
            favorites -> "Noch keine Favoriten. Tippe bei einem Rezept auf das Herz."
            source == Source.LIBRARY -> "Noch leer. Leg mit + ein Rezept an: Foto, Screenshot, Datei, Link oder Text. Aus anderen Apps geht es auch über „Teilen“."
            else -> "Keine Rezepte gefunden."
        })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
            byDiet(list) { r ->
                val info = if (favorites) model.label(r.source) else r.info
                ListItem({ Text(r.title, style = LocalTextStyle.current.copy(lineBreak = LineBreak.Paragraph, hyphens = Hyphens.Auto)) }, Modifier.clickable { model.open(r) }, leadingContent = { Thumbnail(model.gallery(r)?.cover) }, supportingContent = if (info.isEmpty()) null else ({ Text(info) }),
                    trailingContent = {
                        Row {
                            FavoriteButton(model, r)
                            IconButton({ model.addToList(r) }) { Icon(Icons.Default.ShoppingCart, "${r.title} auf die Einkaufsliste") }
                        }
                    })
            }
            if (others > 0) item {
                TextButton({ all = !all }, Modifier.padding(horizontal = 8.dp)) {
                    Text(when {
                        source == Source.LIBRARY -> if (all) "Ausgeblendete verbergen" else "${count(others, "ausgeblendetes Rezept", "ausgeblendete Rezepte")} anzeigen"
                        all -> "Nur Rezepte anzeigen"
                        else -> "${count(others, "andere Datei", "andere Dateien")} anzeigen"
                    })
                }
            }
        }
        if (!online) AddRecipe(model, Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

@Composable
fun PickRecipe(recipes: List<RecipeRef>, onShowEvent: (() -> Unit)?, onClose: () -> Unit, onPick: (RecipeRef) -> Unit) {
    var query by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClose) { Text("Abbrechen") } }, title = { Text("Rezept zuordnen") },
        dismissButton = if (onShowEvent == null) null else ({ TextButton(onShowEvent) { Text("Aus Termin speichern") } }),
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Suchen") })
                if (recipes.isEmpty()) Text("Noch keine Rezepte. Verbinde unter „Rezepte“ einen Ordner oder leg eines an.", Modifier.padding(top = 16.dp))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    byDiet(recipes.filter { it.matches(query) }) { r -> ListItem({ Text(r.title) }, Modifier.clickable { onPick(r) }, supportingContent = { Text(r.source.label) }) }
                }
            }
        })
}

// ---- Fassungen und "oder" ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OneOf(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) = FlowRow(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
    labels.forEachIndexed { i, label -> FilterChip(i == selected, { onSelect(i) }, { Text(label) }) }
}

/** Welche Fassung des Rezepts es werden soll. Solange das offen ist, zeigt die App weder Zutaten noch Schritte. */
@Composable
fun VariantChoice(choice: Choice, onChange: (Choice) -> Unit) {
    val names = choice.recipe.variants.map { it.title }
    if (names.size < 2) return
    if (!choice.needsVariant) return OneOf(names, choice.variant) { onChange(choice.choose(it)) }
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text("Welche Fassung?", style = MaterialTheme.typography.titleLarge)
        Text("Zutaten und Mengen sind verschieden.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        names.forEachIndexed { i, name -> FilledTonalButton({ onChange(choice.choose(i)) }, Modifier.fillMaxWidth().height(56.dp)) { Text(name) } }
    }
}

/** "Parmesan oder Bergkäse": Nur eine der Zutaten wird gebraucht. */
@Composable
fun IngredientChoice(choice: Choice, index: Int, servings: Int?, onChange: (Choice) -> Unit) {
    val options = choice.current.copy(ingredients = choice.current.ingredients[index].options).ingredientsFor(servings)
    if (options.isEmpty()) return
    val sameAmount = options.all { it.amount == options[0].amount && it.unit == options[0].unit }
    OneOf(options.map { if (sameAmount) it.name else it.toString() }, choice.options[index] ?: 0) { onChange(choice.choose(index, it)) }
}

@Composable
fun ChoiceDialog(model: AppModel, choosing: Choosing) {
    var choices by remember(choosing) { mutableStateOf(choosing.choices) }
    AlertDialog({ model.choosing = null }, title = { Text("Was nimmst du?") },
        confirmButton = { TextButton({ model.decided(choosing, choices) }, enabled = choices.none { it.needsVariant }) { Text("Übernehmen") } },
        dismissButton = { TextButton({ model.choosing = null }) { Text("Abbrechen") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                choices.forEachIndexed { n, choice ->
                    if (!choice.isOpen) return@forEachIndexed
                    val change = { new: Choice -> choices = choices.mapIndexed { i, c -> if (i == n) new else c } }
                    Heading(choice.recipe.title)
                    VariantChoice(choice, change)
                    if (!choice.needsVariant) choice.current.ingredients.indices.forEach { IngredientChoice(choice, it, choosing.servings[n], change) }
                }
            }
        })
}

// ---- Einzelnes Rezept ----

@Composable
fun RecipeTopBar(model: AppModel, open: OpenRecipe) {
    var confirm by remember { mutableStateOf(false) }
    // Was nur im Termin steht, lässt sich speichern, sonst nichts.
    val ref = open.ref
    Bar(open.recipe.title, { model.opened = null }) {
        if (ref != null) FavoriteButton(model, ref)
        Menu(buildList {
            add("Als MD-Datei speichern" to { model.review(listOf(open.recipe)) })
            if (ref != null && model.canHide(ref)) model.isHidden(ref).let {
                add((if (it) "Wieder einblenden" else if (ref.source == Source.BUILTIN) "Ausblenden" else "Kein Rezept, ausblenden") to { model.setHidden(ref, !it) })
            }
            if (ref != null && ref.source != Source.BUILTIN && ref.source != Source.PICNIC) add("Löschen" to { confirm = true })
        })
    }
    if (!confirm || ref == null) return
    if (ref.source == Source.LIBRARY) Confirm(
        if (model.replacesBuiltin(ref)) "Deine Fassung von „${ref.title}“ löschen? Dann steht wieder das ursprüngliche Rezept in der Bibliothek."
        else "„${ref.title}“ aus der Bibliothek löschen?", "Löschen", { confirm = false }) { model.deleteFromLibrary(ref) }
    else Confirm(model.trashQuestion(ref) + if (model.replacesBuiltin(ref)) " Danach steht wieder das ursprüngliche Rezept in der Bibliothek." else "", "Löschen", { confirm = false }) { model.trash(ref) }
}

@Composable
fun RecipeView(model: AppModel, open: OpenRecipe) {
    val recipe = open.recipe
    val choice = open.choice
    val current = choice.result()
    /** Aus dem Kalender geöffnet, gelten die Personen von dort. */
    fun people(recipe: Recipe) = recipe.servings?.let { open.slot?.servings ?: it }
    var servings by rememberSaveable { mutableStateOf(people(current)) }
    var excluded by remember { mutableStateOf(current.home()) }
    val change = { new: Choice ->
        if (new.variant != choice.variant) { servings = people(new.current); excluded = new.result().home() }
        open.choice = new
        model.remember(new)
    }
    var editing by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf(recipe.text) }
    var confirm by remember { mutableStateOf(false) }
    if (editing) {
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().height(480.dp).padding(16.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ if (open.ref?.let(model::isDocument) == true) confirm = true else model.saveRecipe(open, text) }) { Text("Speichern") }
            TextButton({ editing = false; text = recipe.text }) { Text("Abbrechen") }
        }
        if (confirm) Confirm("Das Google-Dokument wird durch reinen Text ersetzt. Formatierungen und Bilder gehen verloren.", "Ersetzen", { confirm = false }) { model.saveRecipe(open, text) }
        model.overwriting?.takeIf { it.open === open }?.let { o -> Confirm(o.question, o.button, { model.keepOther() }, "Achtung: inzwischen geändert") { model.saveRecipe(o.open, o.text, o) } }
        return
    }
    val ingredients = current.ingredientsFor(servings)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        val gallery = model.gallery(open.ref, recipe.title)
        if (gallery != null) item { RecipePhoto(gallery, recipe) { model.viewing = Viewing(recipe.title, gallery, it, recipe.text) } }
        item { VariantChoice(choice, change) }
        fun edit() = item { OutlinedButton({ editing = true }, Modifier.fillMaxWidth().padding(16.dp, 0.dp)) { Text("Rezept bearbeiten") } }
        if (choice.needsVariant) { if (open.editable) edit(); return@LazyColumn }
        item {
            Row(Modifier.fillMaxWidth().padding(end = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Heading("Zutaten")
                if (current.servings != null) Servings(servings) { servings = it ?: current.servings }
            }
        }
        if (ingredients.isEmpty()) item { Hint("Keine Zutaten erkannt. Am besten klappt eine Überschrift „Zutaten“ mit einer Zutat pro Zeile.") }
        val (home, needed) = ingredients.indices.partition { ShoppingList.isHome(ingredients[it]) }
        fun rows(indices: List<Int>) = items(indices) { i ->
            fun toggle() { excluded = if (i in excluded) excluded - i else excluded + i }
            ListItem({ Text(ingredients[i].toString()) }, Modifier.clickable { toggle() }, leadingContent = { Checkbox(i !in excluded, { toggle() }) })
            IngredientChoice(choice, i, servings, change)
        }
        rows(needed)
        if (home.isNotEmpty()) item { Heading("Bestimmt zu Hause") }
        rows(home)
        item {
            Column(Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val chosen = ingredients.filterIndexed { i, _ -> i !in excluded }
                Button({ model.addIngredients(chosen, choice.title, open.slot); model.opened = null }, Modifier.fillMaxWidth(), enabled = chosen.isNotEmpty()) { Text("Auf die Einkaufsliste") }
                OutlinedButton({ model.cook(choice, servings, model.gallery(open.ref, recipe.title)) }, Modifier.fillMaxWidth()) { Text("Kochen") }
            }
        }
        if (open.editable) edit()
        item {
            Column(Modifier.padding(16.dp)) {
                Text(if (current.steps.isEmpty()) current.text else current.steps.withIndex().joinToString("\n\n") { (i, s) -> "${i + 1}. $s" })
            }
        }
    }
}

/** Was davon vermutlich im Haus ist */
private fun Recipe.home() = ingredients.indices.filter { ShoppingList.isHome(ingredients[it]) }.toSet()

@Composable
fun FoundView(model: AppModel, found: Found) {
    var chosen by remember { mutableStateOf(found.recipes.toSet()) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            items(found.recipes) { f ->
                fun toggle() { chosen = if (f in chosen) chosen - f else chosen + f }
                val (home, needed) = f.recipe.ingredients.partition { if (f.extra) it.optional else ShoppingList.isHome(it) }
                ListItem({ Text(f.recipe.title) }, Modifier.clickable { toggle() },
                    leadingContent = { Checkbox(f in chosen, { toggle() }) },
                    supportingContent = {
                        Text(if (f.recipe.variants.size > 1) f.recipe.info else listOfNotNull(needed.joinToString().ifEmpty { null }, home.joinToString().ifEmpty { null }?.let { "Bestimmt zu Hause: $it" }).joinToString("\n"))
                    })
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val list = found.recipes.filter { it in chosen }
            Button({ model.takeFound(list, true) }, Modifier.fillMaxWidth(), enabled = list.isNotEmpty()) { Text("Speichern und auf die Einkaufsliste") }
            OutlinedButton({ model.takeFound(list, false) }, Modifier.fillMaxWidth(), enabled = list.any { !it.extra }) { Text("Nur in der Bibliothek speichern") }
        }
    }
}

// ---- Rezepte erfassen ----

/** Öffnet die Kamera-App. Es gibt immer nur ein Foto, das nach dem Lesen wieder gelöscht wird. */
@Composable
private fun rememberCamera(model: AppModel, onPhoto: (List<Uri>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val file = File(context.cacheDir, AppModel.PHOTO)
    fun uri() = FileProvider.getUriForFile(context, "${context.packageName}.dateien", file)
    val camera = rememberLauncherForActivityResult(TakePicture()) { taken -> if (taken) onPhoto(listOf(uri())) }
    return {
        file.parentFile!!.mkdirs()
        camera.open(model, uri(), "Keine Kamera-App gefunden.")
    }
}

@Composable
private fun rememberImages(model: AppModel, onImages: (List<Uri>) -> Unit): () -> Unit {
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(10)) { if (it.isNotEmpty()) onImages(it) }
    return { picker.open(model, PickVisualMediaRequest(ImageOnly)) }
}

@Composable
private fun AddRecipe(model: AppModel, modifier: Modifier) {
    val clipboard = LocalClipboardManager.current
    val camera = rememberCamera(model) { model.read(it) }
    val images = rememberImages(model) { model.read(it) }
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { if (it.isNotEmpty()) model.read(it) }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) model.readFolder(it) }
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        FloatingActionButton({ open = true }) { Icon(Icons.Default.Add, "Neues Rezept") }
        DropdownMenu(open, { open = false }) {
            listOf<Pair<String, () -> Unit>>(
                "Foto machen" to camera,
                "Screenshot oder Bild wählen" to images,
                "Dateien importieren" to { files.open(model, arrayOf("*/*")) },
                "Ganzen Ordner importieren" to { folder.open(model, null) },
                "Kopierten Text oder Link einfügen" to { model.readText(clipboard.getText()?.text.orEmpty()) },
                "Selbst schreiben" to { model.writeRecipe() },
            ).forEach { (label, action) -> DropdownMenuItem({ Text(label) }, { open = false; action() }, enabled = model.busy == 0) }
        }
    }
}

/** Das gelesene Rezept berichtigen und als MD-Datei speichern */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewView(model: AppModel, review: Review, onChange: ((RecipeDraft) -> Unit)? = null) {
    var title by rememberSaveable { mutableStateOf(review.draft.title) }
    var diet by rememberSaveable { mutableStateOf(review.draft.diet) }
    var body by rememberSaveable { mutableStateOf(review.draft.body) }
    var targets by rememberSaveable { mutableStateOf(model.usualTargets) }
    val draft = RecipeDraft(title, diet, body)
    // Ein Rezept aus einer Liste wird erst mit ihr zusammen gespeichert.
    LaunchedEffect(draft) { onChange?.invoke(draft) }
    // Zeigt beim Berichtigen, was die App versteht.
    val recipe by produceState<Recipe?>(null, body) {
        delay(300)
        value = withContext(Dispatchers.Default) { RecipeParser.parse(title, draft.markdown) }
    }
    val existing = targets.filter { model.has(it, title) }
    val ready = title.isNotBlank() && body.isNotBlank() && model.busy == 0
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Diet.entries.forEach { d -> FilterChip(diet == d, { diet = d }, { Text(if (d == Diet.OTHER) "Weder noch" else d.label) }) }
            }
            if (review.unsure.isNotEmpty()) Text("Schlecht zu lesen, bitte prüfen:\n" + review.unsure.joinToString("\n") { "„$it“" }, color = MaterialTheme.colorScheme.error)
            OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth(), label = { Text("Rezept") })
            recipe?.let { r ->
                Text(if (r.ingredients.isEmpty()) "Noch keine Zutaten erkannt. Schreib sie einzeln in Zeilen unter „## Zutaten“." else "Erkannt: ${count(r.ingredients.size, "Zutat", "Zutaten")}, ${count(r.steps.count { !RecipeParser.isTips(it) }, "Schritt", "Schritte")}", style = MaterialTheme.typography.bodySmall)
            }
            if (review.scanned) {
                val more = { uris: List<Uri> -> model.readMore(review, draft, uris); Unit }
                val camera = rememberCamera(model, more)
                val images = rememberImages(model, more)
                Text("Geht das Rezept auf der nächsten Seite weiter?")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(camera, enabled = model.busy == 0) { Text("Noch ein Foto") }
                    OutlinedButton(images, enabled = model.busy == 0) { Text("Noch ein Bild") }
                }
            }
        }
        if (onChange != null) Button({ onChange(draft); model.closeEdit() }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), enabled = title.isNotBlank()) { Text("Fertig") }
        else Column(Modifier.padding(16.dp, 8.dp)) {
            TargetChips(model, targets) { targets = it }
            if (existing.isNotEmpty()) Text("„${title.trim()}“ gibt es dort schon (${existing.joinToString { model.label(it) }}).", style = MaterialTheme.typography.bodySmall)
            Button({ model.saveReview(draft, targets) }, Modifier.fillMaxWidth(), enabled = ready && targets.isNotEmpty()) { Text(if (existing.isEmpty()) "Speichern" else "Ersetzen") }
        }
    }
}
