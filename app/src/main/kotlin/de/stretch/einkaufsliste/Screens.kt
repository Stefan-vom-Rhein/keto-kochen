package de.stretch.einkaufsliste

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.stretch.einkaufsliste.core.Categories
import de.stretch.einkaufsliste.core.Ingredient
import de.stretch.einkaufsliste.core.Purchase
import de.stretch.einkaufsliste.core.ShoppingItem
import de.stretch.einkaufsliste.core.ShoppingList
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Tab(val label: String, val icon: ImageVector) {
    LIST("Liste", Icons.Default.ShoppingCart),
    CALENDAR("Kalender", Icons.Default.DateRange),
    RECIPES("Rezepte", CookBook),
    COOK("Kochen", Icons.Default.PlayArrow),
    SETTINGS("Einstellungen", Icons.Default.Settings),
}

/** Unter diesem Namen merkt sich die Seite „Woche planen“, was eingetippt ist. */
private const val PLAN = "plan"

@Composable
fun AppScreen(model: AppModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.LIST) }
    val tabs = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        while (true) {
            // Nicht vom Text abhängig machen: Zwei gleiche Meldungen hintereinander würden sonst hängen bleiben.
            snapshotFlow { model.messages.isNotEmpty() }.first { it }
            snackbar.showSnackbar(model.messages[0])
            model.messages.removeAt(0)
        }
    }
    val open = model.opened
    val found = model.found
    val cooking = model.cooking
    val plan = model.plan
    val tidy = model.tidy
    val review = model.reviews.firstOrNull()
    val collected = model.collected
    val edited = collected.firstOrNull { it.id == model.editing }
    var discard by remember { mutableStateOf(false) }
    // Zurück schließt, was gerade obenauf liegt.
    val back: (() -> Unit)? = when {
        review != null -> ({ discard = true })
        edited != null -> ({ model.closeEdit() })
        collected.isNotEmpty() -> ({ discard = true })
        found != null -> ({ model.found = null })
        cooking != null -> ({ model.cooking = null })
        open != null -> ({ model.opened = null })
        plan != null -> ({ if (model.planChanges().isEmpty) model.closePlan() else discard = true })
        tidy != null -> ({ model.closeTidy() })
        tab != Tab.LIST -> ({ tab = Tab.LIST })
        else -> null
    }
    BackHandler(back != null) { back?.invoke() }
    // Der nächste Plan beginnt mit einer leeren Seite.
    LaunchedEffect(plan == null) { if (plan == null) tabs.removeState(PLAN) }

    Scaffold(
        // Beim Kochen, Prüfen und Planen über den Knöpfen, damit "Weiter" und "Speichern" frei bleiben.
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = if (cooking != null || review != null || collected.isNotEmpty()) 96.dp else if (plan != null && open == null && found == null) 120.dp else if (tidy != null && open == null) 80.dp else 0.dp)) },
        topBar = {
            when {
                review != null -> Bar("Rezept prüfen" + if (model.reviews.size > 1) " (noch ${model.reviews.size - 1})" else "", back)
                edited != null -> Bar("Rezept prüfen", back)
                collected.isNotEmpty() -> Bar("${collected.size} Rezepte gefunden", back)
                found != null -> Bar("Erkannte Rezepte", back)
                cooking != null -> Bar(if (cooking.choice.needsVariant) cooking.recipe.title else cooking.choice.title, back)
                open != null -> RecipeTopBar(model, open)
                plan != null -> Bar("Woche planen", back)
                tidy != null -> Bar("Doppelte Rezepte", back)
                tab == Tab.LIST -> ListTopBar(model) { tab = Tab.SETTINGS }
                tab == Tab.SETTINGS -> Bar(tab.label, back)
                else -> Bar(tab.label) {
                    if (tab == Tab.CALENDAR) IconButton({ model.syncCalendar() }) { Icon(Icons.Default.Refresh, "Aktualisieren") }
                    if (tab == Tab.RECIPES) IconButton({ model.refreshAll() }) { Icon(Icons.Default.Refresh, "Aktualisieren") }
                    SettingsButton { tab = Tab.SETTINGS }
                }
            }
        },
        bottomBar = {
            if (open == null && found == null && review == null && collected.isEmpty() && cooking == null && plan == null && tidy == null) NavigationBar {
                (Tab.entries - Tab.SETTINGS).forEach { t -> NavigationBarItem(tab == t, { tab = t }, { Icon(t.icon, null) }, label = { Text(t.label) }) }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
            if (model.busy > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
            ProgressRow(model)
            when {
                review != null -> key(review.id) { ReviewView(model, review) }
                edited != null -> key(edited.id) { ReviewView(model, remember { Review(edited.draft) }) { model.change(edited.id, it) } }
                collected.isNotEmpty() -> CollectedView(model)
                found != null -> key(found) { FoundView(model, found) }
                cooking != null -> CookingView(model, cooking)
                open != null -> key(open) { RecipeView(model, open) }
                // Nach einem geöffneten Rezept geht es an derselben Stelle weiter.
                plan != null -> tabs.SaveableStateProvider(PLAN) { PlanView(model, plan) }
                tidy != null -> TidyView(model, tidy)
                else -> tabs.SaveableStateProvider(tab) {
                    when (tab) {
                        Tab.LIST -> ListView(model) { model.chooseDays(model.listDays); tab = Tab.CALENDAR }
                        Tab.CALENDAR -> CalendarView(model)
                        Tab.RECIPES -> RecipesView(model)
                        Tab.COOK -> CookView(model)
                        Tab.SETTINGS -> SettingsView(model)
                    }
                }
            }
        }
    }
    if (discard) Confirm(when { review != null -> "Dieses Rezept nicht speichern?"; collected.isNotEmpty() -> "Keines der ${collected.size} Rezepte speichern?"; else -> "Den Plan nicht eintragen?" }, "Verwerfen", { discard = false }) {
        when { review != null -> model.dropReview(); collected.isNotEmpty() -> model.dropCollected(); else -> model.closePlan() }
    }
    model.choosing?.let { ChoiceDialog(model, it) }
    model.viewing?.let { v -> PhotoGallery(v) { model.viewing = null } }
    model.restoring?.let { RestoreDialog(model, it) }
    CloudDialogs(model)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    navigationIcon = { if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
    actions = actions,
)

@Composable
private fun SettingsButton(onClick: () -> Unit) = IconButton(onClick) { Icon(Icons.Default.Settings, "Einstellungen") }

@Composable
fun Menu(entries: List<Pair<String, () -> Unit>>) {
    if (entries.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Default.MoreVert, "Menü") }
        DropdownMenu(open, { open = false }) {
            entries.forEach { (label, action) -> DropdownMenuItem({ Text(label) }, { open = false; action() }) }
        }
    }
}

@Composable
fun Confirm(text: String, button: String, onDismiss: () -> Unit, title: String? = null, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = title?.let { { Text(it) } },
    text = { Text(text) },
    confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(button) } },
    dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
)

@Composable
fun Hint(text: String, button: String? = null, onClick: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (button != null) Button(onClick) { Text(button) }
}

/** Wie launch, aber ohne Absturz auf einem Handy, dem die App dafür fehlt */
fun <I> ActivityResultLauncher<I>.open(model: AppModel, input: I, missing: String = "Auf dem Handy fehlt die App „Dateien“.") =
    try { launch(input) } catch (e: ActivityNotFoundException) { model.messages += missing }

@Composable
fun Heading(text: String, overdue: Boolean = false, modifier: Modifier = Modifier) = Text(text, modifier.padding(16.dp, 16.dp, 16.dp, 4.dp),
    style = MaterialTheme.typography.titleSmall, color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)

/** Überschrift eines Gerichts; Antippen öffnet das Rezept. */
@Composable
private fun DishHeading(text: String, overdue: Boolean, onOpen: () -> Unit) {
    val color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Rezept öffnen", onClick = onOpen).heightIn(min = 48.dp).padding(16.dp, 12.dp, 16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall, color = color)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = color)
    }
}

@Composable
private fun Periods(value: Int, onChoose: (Int) -> Unit) = AppModel.PERIODS.forEach { d -> FilterChip(value == d, { onChoose(d) }, { Text("$d Tage") }) }

// ---- Liste ----

@Composable
private fun ListTopBar(model: AppModel, onSettings: () -> Unit) {
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    Bar("Einkaufsliste") {
        SettingsButton(onSettings)
        Menu(buildList {
            if (model.shown.any { !it.checked && !it.home }) {
                add("Teilen" to { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, model.listText()), null)) })
                if (model.isLinked(Source.GOOGLE)) add("In Google Docs speichern" to { model.exportToGoogle(); Unit })
            }
            if (model.items.any { it.checked }) add("Erledigte entfernen" to { model.removeChecked() })
            if (model.items.isNotEmpty()) add("Liste leeren" to { confirmClear = true })
        })
    }
    if (confirmClear) Confirm("Alle Einträge löschen${if (model.later > 0) ", auch die für später" else ""}? Gerichte, die noch nicht ganz gekauft sind, kannst du danach erneut aus dem Kalender übernehmen.", "Löschen", { confirmClear = false }) { model.clear() }
}

@Composable
private fun ListView(model: AppModel, onCalendar: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<ShoppingItem?>(null) }
    val list = rememberLazyListState()
    // Von selbst bliebe stehen, was gerade oben ist, und was davor dazukommt, wäre nicht zu sehen.
    fun toTop() = list.requestScrollToItem(0)
    fun submit() {
        if (input.isNotBlank()) { model.addText(input); if (model.byDish) toTop() }
        input = ""
    }
    OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), singleLine = true,
        placeholder = { Text("z. B. 500 g Mehl") },
        trailingIcon = { IconButton(::submit, enabled = input.isNotBlank()) { Icon(Icons.Default.Add, "Hinzufügen") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { submit() })
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Periods(model.listDays) { model.chooseListDays(it); toTop() } }
    if (model.items.isEmpty() && model.missing == 0) return Hint("Die Liste ist leer. Trag etwas ein oder übernimm Gerichte aus Kalender und Rezepten.")
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(model.byDish, { model.sortByDish(true); toTop() }, { Text("Nach Gericht") })
        FilterChip(!model.byDish, { model.sortByDish(false); toTop() }, { Text("Nach Regal") })
    }
    val due = model.due
    val open = ShoppingList.groups(model.shown, model.byDish, due)
    val home = model.shown.filter { it.home }.sortedBy { it.name.lowercase() }
    val done = model.shown.filter { it.checked && !it.home }
    // Nicht in der Liste: Kommt der Hinweis erst später dazu, stünde er dort oberhalb des Bildschirms.
    if (model.missing > 0) TextButton(onCalendar, Modifier.padding(horizontal = 4.dp)) {
        Text(count(model.missing, "Gericht", "Gerichte") + if (model.changed == model.missing) " im Kalender geändert" else " aus dem Kalender noch übernehmen")
    }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 80.dp)) {
        if (open.isEmpty() && home.isEmpty()) item(key = "leer") { Hint(if (model.later > 0) "In den nächsten ${model.listDays} Tagen ist nichts fällig." else if (model.items.isEmpty()) "Die Liste ist leer." else "Nichts mehr offen.") }
        open.forEach { (title, group) ->
            val day = if (model.byDish) due[title] else null
            item(key = "gruppe:$title") {
                val text = title + if (day != null) " · ${dayText(day)}" else ""
                val overdue = day != null && day < today()
                if (model.byDish && title != ShoppingList.SHARED && title != ShoppingList.OWN) DishHeading(text, overdue) { model.openDish(title) } else Heading(text, overdue)
            }
            items(group, key = { it.id }) { i ->
                // Steht das Gericht schon in der Überschrift, braucht es die Zeile darunter nicht.
                val named = model.byDish && title in i.sources
                val others = (if (named) i.sources - title else i.sources).joinToString()
                ItemRow(i, model, if (others.isNotEmpty() && (named || title == ShoppingList.OWN)) "auch für $others" else others) { editing = i }
            }
        }
        if (home.isNotEmpty()) item(key = "zuhause") { HomeItems(home, model) }
        if (done.isNotEmpty()) {
            item(key = "erledigt") {
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), Arrangement.SpaceBetween) {
                    Heading("Erledigt (${done.size})", modifier = Modifier.alignByBaseline())
                    TextButton({ model.removeChecked() }, Modifier.alignByBaseline()) { Text("Leeren") }
                }
            }
            items(done, key = { it.id }) { ItemRow(it, model, it.sources.joinToString()) { editing = it } }
        }
        if (model.later > 0) item(key = "später") {
            TextButton({ model.chooseListDays(AppModel.LOOKAHEAD) }, Modifier.padding(horizontal = 4.dp)) { Text("${count(model.later, "Eintrag", "Einträge")} für später anzeigen") }
        }
    }
    editing?.let { EditItem(it, model) { editing = null } }
}

/** Vorräte als Auswahl: Antippen setzt sie auf die Einkaufsliste. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeItems(home: List<ShoppingItem>, model: AppModel) = Column {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
        Heading("Bestimmt zu Hause")
        TextButton({ model.removeHome() }) { Text("Alles da") }
    }
    Text("Antippen, was fehlt.", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        home.forEach { i ->
            AssistChip({ model.setHome(i, false) }, { Text(Ingredient(i.name, i.amount, i.unit).toString()) },
                leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(AssistChipDefaults.IconSize)) })
        }
    }
}

@Composable
private fun ItemRow(item: ShoppingItem, model: AppModel, dishes: String, onEdit: () -> Unit) = ListItem(
    modifier = Modifier.clickable { model.toggle(item) },
    leadingContent = { Checkbox(item.checked, { model.toggle(item) }) },
    headlineContent = {
        Text(Ingredient(item.name, item.amount, item.unit).toString(), textDecoration = if (item.checked) TextDecoration.LineThrough else null)
    },
    supportingContent = if (dishes.isEmpty()) null else ({ Text(dishes, maxLines = 1, overflow = TextOverflow.Ellipsis) }),
    trailingContent = { IconButton(onEdit) { Icon(Icons.Default.MoreVert, "${item.name} bearbeiten") } },
)

@Composable
private fun EditItem(item: ShoppingItem, model: AppModel, onClose: () -> Unit) {
    var text by remember { mutableStateOf(Ingredient(item.name, item.amount, item.unit).toString()) }
    var category by remember { mutableStateOf(item.category) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text("Eintrag bearbeiten") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(text, { text = it }, singleLine = true)
                OutlinedButton({ model.setHome(item, true); onClose() }) { Text("Habe ich zu Hause") }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Categories.order.forEach { c -> FilterChip(c == category, { category = c }, { Text(c) }) }
                }
            }
        },
        confirmButton = { TextButton({ model.edit(item, text, category); onClose() }) { Text("Speichern") } },
        dismissButton = { TextButton({ model.remove(item); onClose() }) { Text("Löschen") } })
}

// ---- Kalender ----

@Composable
private fun CalendarView(model: AppModel) {
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (!granted) model.messages += "Ohne Kalenderzugriff geht der Import nicht. Erlauben unter Android-Einstellungen › Apps."
        model.loadCalendar()
    }
    var assigning by remember { mutableStateOf<PlannedMeal?>(null) }
    if (!model.calendarAllowed) return Hint("Die App liest geplante Gerichte aus deinem Kalender.", "Kalender erlauben") { permission.launch(Manifest.permission.READ_CALENDAR) }
    if (model.calendars.isEmpty()) return Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Hint("Auf dem Gerät ist noch kein Kalender. Leg hier einen an oder richte in den Android-Einstellungen ein Konto mit Kalender ein.")
        CreateCalendar(model)
    }
    var showCalendars by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Der Kalender steht hinten: Er wechselt selten, der Zeitraum soll ganz zu sehen sein.
        Periods(model.days, model::chooseDays)
        AssistChip({ showCalendars = true }, { Text(model.calendars.firstOrNull { it.id == model.calendar }?.name ?: "Kalender wählen") })
    }
    if (showCalendars) CalendarDialog(model) { showCalendars = false }
    if (model.calendar == null) return Hint("Die App liest genau einen Kalender. Heißt er „${AppModel.CALENDAR_NAME}“, wird er von selbst gewählt.", "Kalender wählen") { showCalendars = true }
    if (model.agent == Agent.APP) FilledTonalButton({ model.openPlan() }, Modifier.padding(16.dp, 4.dp), enabled = model.busy == 0) { Text("Woche planen") }
    var all by rememberSaveable { mutableStateOf(false) }
    // Übernommene Gerichte bleiben stehen, und Vorbereitungen gehören dazu; ausgeblendet ist nur, was mit dem Kochen nichts zu tun hat.
    val dishes = model.meals.filter { it.isDish }
    val cooking = model.meals.filter { it.isDish || it.preparation }
    val shown = if (all) model.meals else cooking
    val format = remember { SimpleDateFormat("EEEE, d. MMMM", Locale.GERMAN) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            val open = dishes.filter { it.isOpen && it.duplicateOf == null }
            if (dishes.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    val done = dishes.count { it.imported && it.change == null }
                    Text(count(dishes.size, "Gericht", "Gerichte") + if (done > 0) ", $done übernommen" else "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val every = open.all { it.selected }
                    if (open.isNotEmpty()) TextButton({ model.selectAll(!every) }) { Text(if (every) "Keine auswählen" else "Alle auswählen") }
                }
            }
            if (shown.isEmpty()) item { Hint("Keine Gerichte in den nächsten ${model.days} Tagen.") }
            shown.groupBy { format.format(Date(it.event.begin)) }.forEach { (day, meals) ->
                val overdue = meals.any(model::isOverdue)
                item(key = day) { Heading(if (overdue) "Überfällig · $day" else if (model.isPast(meals[0])) "Vergangen · $day" else day, overdue) }
                items(meals, key = { it.event.key }) { MealRow(it, model) { assigning = it } }
            }
            item {
                Column(Modifier.padding(horizontal = 8.dp)) {
                    val later = model.laterMeals.size
                    if (later > 0) TextButton({ model.chooseDays(AppModel.LOOKAHEAD) }) { Text("${count(later, "Gericht", "Gerichte")} später anzeigen") }
                    val others = model.meals.size - cooking.size
                    if (others > 0) TextButton({ all = !all }) { Text(if (all) "Nur Gerichte anzeigen" else "${count(others, "weiteren Termin", "weitere Termine")} anzeigen") }
                }
            }
        }
        val count = shown.count { it.selected && it.isOpen }
        Button({ model.importMeals() }, Modifier.fillMaxWidth().padding(16.dp), enabled = count > 0 && model.busy == 0) {
            Text(if (count > 0) "Zutaten übernehmen ($count)" else if (dishes.isNotEmpty() && dishes.none { it.isOpen }) "Alles übernommen" else "Kein Gericht ausgewählt")
        }
    }
    assigning?.let { meal -> PickRecipe(model.allRecipes(), if (meal.inline.isEmpty()) null else ({ assigning = null; model.showMeal(meal) }), { assigning = null }) { model.assign(meal, it); assigning = null } }
}

@Composable
fun CalendarDialog(model: AppModel, onClose: () -> Unit) {
    AlertDialog(onClose, title = { Text("Kalender mit Einkaufslisten") },
        confirmButton = { TextButton(onClose) { Text("Abbrechen") } },
        text = {
            LazyColumn {
                items(model.calendars, key = { it.id }) { c ->
                    fun choose() { onClose(); model.chooseCalendar(c.id) }
                    ListItem({ Text(c.name) }, Modifier.clickable { choose() }, supportingContent = { Text(c.info) },
                        leadingContent = { RadioButton(c.id == model.calendar, { choose() }) })
                }
                item { CreateCalendar(model, onClose) }
            }
        })
}

val DeviceCalendar.info get() = if (local) "nur auf diesem Gerät" else account + if (synced) "" else " · wird nicht synchronisiert"

/** Legt den Kalender auf dem Gerät an, falls es ihn noch nicht gibt. */
@Composable
fun CreateCalendar(model: AppModel, onDone: () -> Unit = {}) {
    if (model.calendars.any { it.name.equals(AppModel.CALENDAR_NAME, true) }) return
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted -> if (granted) model.createCalendar(); onDone() }
    OutlinedButton({ permission.launch(Manifest.permission.WRITE_CALENDAR) }) { Text("Kalender „${AppModel.CALENDAR_NAME}“ anlegen") }
}

@Composable
private fun MealRow(meal: PlannedMeal, model: AppModel, onAssign: () -> Unit) {
    // Eine Vorbereitung hat keinen Einkauf, auch wenn eine ältere Version einmal Zutaten aus ihr übernommen hat.
    val purchase = if (meal.isDish) model.purchase(meal) else null
    // Übernommen und seither unverändert: Da gibt es nichts mehr auszuwählen.
    val done = purchase != null && !meal.isOpen
    ListItem(
        modifier = Modifier.clickable(onClickLabel = if (done) "Rezept öffnen" else "Rezept zuordnen") { if (done) model.openMeal(meal) else onAssign() },
        leadingContent = {
            if (done) Box(Modifier.size(48.dp), Alignment.Center) { Icon(if (purchase == Purchase.DONE) Icons.Default.Check else Icons.Default.ShoppingCart, null, tint = MaterialTheme.colorScheme.primary) }
            // Hier gibt es nichts einzukaufen.
            else if (meal.preparation && !meal.hasRecipe) Box(Modifier.size(48.dp), Alignment.Center) { Icon(Plate, null, Modifier.testTag("Teller"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            else Checkbox(meal.selected, { model.toggleMeal(meal) }, enabled = meal.isOpen)
        },
        headlineContent = { Text(meal.event.title.ifBlank { "(ohne Titel)" }) },
        supportingContent = {
            val source = when {
                meal.duplicateOf != null -> "Gleiche Zutaten wie „${meal.duplicateOf}“"
                meal.inline.isNotEmpty() -> "Im Termin: ${meal.inline.joinToString { it.title }}"
                meal.refs.isNotEmpty() -> "${model.titleOf(meal)} · ${model.label(meal.refs[0].source)}"
                meal.preparation -> "Vorbereitung, kein Gericht"
                else -> "Kein Rezept – antippen zum Zuordnen"
            }
            Column {
                Text(source + if (purchase != null && meal.servings != null) " · ${meal.servings} Pers." else "")
                if (meal.change != null) Text("Geändert: ${meal.change}", color = MaterialTheme.colorScheme.error)
            }
        },
        trailingContent = if (purchase != null) ({ PurchaseState(purchase) { model.release(meal) } })
            else if (meal.hasRecipe) ({ Servings(meal.servings, "Schon gekauft" to { model.markBought(meal) }) { model.setServings(meal, it) } }) else null,
    )
}

/** Wie weit der Einkauf ist. Antippen nimmt das Gericht zurück, falls es ein Versehen war. */
@Composable
private fun PurchaseState(purchase: Purchase, onRelease: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) {
            Text(purchase.label, Modifier.widthIn(max = 96.dp), color = if (purchase == Purchase.DONE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(if (purchase == Purchase.DONE) "Doch nicht gekauft" else "Von der Liste nehmen") }, { open = false; onRelease() })
        }
    }
}

/** Ohne Angabe gilt die Portionszahl des Rezepts. [extra] steht im Menü ganz oben. */
@Composable
fun Servings(value: Int?, extra: Pair<String, () -> Unit>? = null, onChange: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text(value?.let { "$it Pers." } ?: "wie Rezept") }
        DropdownMenu(open, { open = false }) {
            if (extra != null) { DropdownMenuItem({ Text(extra.first) }, { open = false; extra.second() }); HorizontalDivider() }
            DropdownMenuItem({ Text("wie Rezept") }, { open = false; onChange(null) })
            (1..12).forEach { n -> DropdownMenuItem({ Text("$n Pers.") }, { open = false; onChange(n) }) }
        }
    }
}
