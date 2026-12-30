package de.stretch.einkaufsliste

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import de.stretch.einkaufsliste.core.Diet
import de.stretch.einkaufsliste.core.Food
import de.stretch.einkaufsliste.core.MealPlan
import de.stretch.einkaufsliste.core.PlanDay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayFormat = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
private val examples = listOf("nächste Woche keto für 2", "Mittwoch Fisch, Freitag Lasagne, Donnerstag auswärts", "unter 30 Minuten, ohne Pilze, einmal Suppe", "Samstag Drogerie: Klopapier, Katzenfutter")

/** Speiseplan des Koch-Agenten: Vorgaben in Worten oder zum Antippen, darunter ein Vorschlag je Tag. Eingetragen wird erst nach Bestätigung. */
@Composable
fun PlanView(model: AppModel, plan: MealPlan) {
    var text by rememberSaveable { mutableStateOf("") }
    var toList by rememberSaveable { mutableStateOf(true) }
    var picking by remember { mutableStateOf<LocalDate?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) confirming = true else model.messages += "Ohne diese Erlaubnis kann die App nichts eintragen. Erlauben unter Android-Einstellungen › Apps."
    }
    if (!model.canPlan) return Hint("Zum Planen braucht die App Rezepte mit Zutaten. Leg unter „Rezepte“ welche an oder verbinde einen Ordner.")
    val isIdle = model.busy == 0
    fun ask() { if (isIdle) { model.askPlan(text); text = ""; focus.clearFocus() } }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            item(key = "wunsch") {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), maxLines = 4,
                    label = { Text(if (plan.isFilled) "Was soll anders sein?" else "Was wünschst du dir?") },
                    placeholder = { Text(if (plan.isFilled) "z. B. tausche Freitag, ohne Pilze" else "z. B. ${examples[0]}") },
                    trailingIcon = { if (plan.isFilled) IconButton(::ask, enabled = text.isNotBlank() && isIdle) { Icon(Icons.AutoMirrored.Filled.Send, "Wunsch übernehmen") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { if (text.isNotBlank()) ask() else focus.clearFocus() })
            }
            item(key = "vorgaben") { Rules(model, plan) }
            if (plan.isFilled) {
                items(plan.notes) { Text(it, Modifier.padding(16.dp, 4.dp), color = MaterialTheme.colorScheme.error) }
                items(plan.days, key = { it.date.toString() }) { DayRow(it, model) { picking = it.date } }
                items(plan.errands) { e ->
                    ListItem({ Text(e.title) }, overlineContent = { Text(e.date.format(dayFormat)) }, supportingContent = { Text("Einkauf: ${e.items.joinToString()}") },
                        trailingContent = { IconButton({ model.dropErrand(e) }) { Icon(Icons.Default.Close, "${e.title} entfernen") } })
                }
            } else {
                item { Heading("Zum Beispiel") }
                items(examples) { Text(it, Modifier.fillMaxWidth().clickable { text = it }.padding(16.dp, 12.dp)) }
            }
        }
        Column(Modifier.padding(16.dp, 8.dp)) {
            if (plan.isFilled) CheckRow("Zutaten auf die Einkaufsliste", toList) { toList = it }
            if (!plan.isFilled) Button(::ask, Modifier.fillMaxWidth(), enabled = isIdle) { Text("Vorschlag machen") }
            else Button({ permission.launch(Manifest.permission.WRITE_CALENDAR) }, Modifier.fillMaxWidth(), enabled = isIdle && !model.planChanges().isEmpty) { Text("In den Kalender eintragen") }
        }
    }
    picking?.let { date -> PickRecipe(model.allRecipes(), null, { picking = null }) { model.pickDay(date, it); picking = null } }
    if (confirming) model.planChanges().run {
        fun titles(days: List<PlanDay>) = days.joinToString { "${it.title} (${MealPlan.name(it.date)})" }
        Confirm(listOfNotNull("Kalender „${model.calendars.firstOrNull { it.id == model.calendar }?.name.orEmpty()}“",
            listOfNotNull(new.size.takeIf { it > 0 }?.let { count(it, "Gericht", "Gerichte") }, errands.size.takeIf { it > 0 }?.let { count(it, "Einkauf", "Einkäufe") }).takeIf { it.isNotEmpty() }?.let { "Neu: ${it.joinToString()}" },
            changed.takeIf { it.isNotEmpty() }?.let { "Geändert: ${titles(it)}" },
            deleted.takeIf { it.isNotEmpty() }?.let { "Gelöscht: ${titles(it)}" }).joinToString("\n"), "Eintragen", { confirming = false }) { model.savePlan(toList) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Rules(model: AppModel, plan: MealPlan) = Column(Modifier.padding(horizontal = 16.dp)) {
    val rules = plan.rules
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        AppModel.PLAN_DAYS.forEach { n -> FilterChip(plan.days.size == n, { model.planSpan(n) }, { Text("$n Tage") }) }
        Servings(plan.people) { model.planPeople(it) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        Food.entries.forEach { f -> FilterChip(rules.food == f, { model.planRules(rules.copy(food = f)) }, { Text(f.label) }) }
    }
    // Was sonst noch gilt, bleibt sichtbar und lässt sich einzeln zurücknehmen.
    val more = buildList {
        rules.minutes?.let { add("höchstens $it Min." to rules.copy(minutes = null)) }
        if (rules.favorites) add("nur Favoriten" to rules.copy(favorites = false))
        rules.without.forEach { add(it.text to rules.copy(without = rules.without - it)) }
        rules.every.forEach { add("immer ${it.text}" to rules.copy(every = rules.every - it)) }
    }
    if (more.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        more.forEach { (label, without) -> InputChip(true, { model.planRules(without) }, { Text(label) }, trailingIcon = { Icon(Icons.Default.Close, "aufheben", Modifier.size(18.dp)) }) }
    }
}

@Composable
private fun DayRow(day: PlanDay, model: AppModel, onPick: () -> Unit) {
    val name = MealPlan.name(day.date)
    val ref = (day.dish ?: day.known)?.let { model.recipeOf(it) }
    val details = if (day.taken != null) listOf("Steht schon im Kalender") else listOfNotNull("Kein Rezept".takeIf { day.title != null && day.dish == null }, day.dish?.diet?.takeIf { it != Diet.OTHER }?.label, day.dish?.minutes?.let { "$it Min." },
        model.peopleOf(day)?.takeIf { day.title != null }?.let { "$it Pers." }, day.wish?.let { "Wunsch: $it" }, "schon eingetragen".takeIf { day.event != null && day.title != null })
    ListItem(
        headlineContent = { Text(day.taken ?: day.title ?: if (day.free) "Frei" else "Noch offen") },
        modifier = if (ref == null) Modifier else Modifier.clickable { model.open(ref) },
        overlineContent = { Text(day.date.format(dayFormat)) },
        supportingContent = if (details.isEmpty()) null else ({ Text(details.joinToString(" · ")) }),
        trailingContent = if (day.taken != null) null else ({
            Row {
                IconButton({ model.swapDay(day.date) }, enabled = model.busy == 0) { Icon(Icons.Default.Refresh, "$name tauschen") }
                Menu(buildList {
                    add("Selbst wählen" to onPick)
                    if (day.title != null) add("Entfernen" to { model.clearDay(day.date); Unit })
                })
            }
        }),
    )
}
