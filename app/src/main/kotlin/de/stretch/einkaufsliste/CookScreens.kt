package de.stretch.einkaufsliste

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.AlarmClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import de.stretch.einkaufsliste.core.AgentText
import de.stretch.einkaufsliste.core.Choice
import de.stretch.einkaufsliste.core.Cooking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reiter "Kochen": geplante Gerichte zuerst, darunter alle Rezepte. */
@Composable
fun CookView(model: AppModel) {
    var query by rememberSaveable { mutableStateOf("") }
    val planned = model.toCook
    val recipes = model.allRecipes()
    if (planned.isEmpty() && recipes.isEmpty()) return Hint("Noch nichts zu kochen. Verbinde unter „Rezepte“ deinen Ordner oder leg ein Rezept an.")
    val format = remember { SimpleDateFormat("EEE, d. MMM", Locale.GERMAN) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (planned.isNotEmpty()) item { Heading("Geplant") }
        planned.forEach { meal ->
            val day = format.format(Date(meal.event.begin))
            if (meal.refs.isNotEmpty()) item { CookRow(model.titleOf(meal), day) { model.cook(meal) } }
            else items(meal.inline.filterNot { AgentText.isExtra(it) }) { r -> CookRow(r.title, day) { model.cookPlanned(r, meal) } }
        }
        if (recipes.isNotEmpty()) {
            item { Heading("Alle Rezepte") }
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), singleLine = true, placeholder = { Text("Suchen") })
            }
            byDiet(recipes.filter { it.matches(query) }) { r -> CookRow(r.title, r.source.label) { model.cook(r) } }
        }
    }
}

@Composable
private fun CookRow(title: String, info: String, onClick: () -> Unit) =
    ListItem({ Text(title) }, Modifier.clickable(onClick = onClick), supportingContent = { Text(info) })

/** Kochmodus: erst alle Zutaten, dann ein Schritt pro Seite. Der Bildschirm bleibt an. */
@Composable
fun CookingView(model: AppModel, session: CookingSession) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val choice = session.choice
    val recipe = choice.result()
    val steps = choice.current.steps
    val ingredients = recipe.ingredientsFor(session.servings)
    val page = session.page
    val photos = remember(session.gallery, steps) { session.gallery?.pages(steps).orEmpty() }
    val show: @Composable () -> Unit = { session.gallery?.let { g -> photos[page]?.let { StepPhotos(it, recipe) { p -> model.viewing = Viewing(recipe.title, g, p, recipe.text) } } } }
    Column(Modifier.fillMaxSize()) {
        if (steps.isNotEmpty()) LinearProgressIndicator({ page.toFloat() / steps.size }, Modifier.fillMaxWidth())
        key(page) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                if (page == 0) {
                    val change = { new: Choice ->
                        model.remember(new)
                        // Was sonst schon bereitsteht, bleibt abgehakt. Eine andere Fassung hat eigene Zutaten.
                        model.cooking = CookingSession(new, session.servings, session.gallery).apply {
                            if (new.variant == choice.variant) ready = session.ready.filter { (new.options[it] ?: 0) == (choice.options[it] ?: 0) }.toSet()
                        }
                    }
                    VariantChoice(choice, change)
                    if (!choice.needsVariant) {
                        show()
                        Heading("Zutaten bereitstellen" + (session.servings?.let { " ($it Pers.)" } ?: ""))
                        ingredients.forEachIndexed { i, ingredient ->
                            fun toggle() { session.ready = if (i in session.ready) session.ready - i else session.ready + i }
                            ListItem({ Text(ingredient.toString(), style = MaterialTheme.typography.titleLarge) }, Modifier.clickable { toggle() },
                                leadingContent = { Checkbox(i in session.ready, { toggle() }) })
                            IngredientChoice(choice, i, session.servings, change)
                        }
                        if (steps.isEmpty()) Hint("Dieses Rezept enthält keine Zubereitung.")
                    }
                } else Step(steps[page - 1], page, steps.size, recipe.title, Cooking.mentioned(steps[page - 1], ingredients).map { it.toString() }, show) { model.messages += it }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            val size = Modifier.weight(1f).height(64.dp)
            if (page > 0) OutlinedButton({ session.page-- }, size) { Text("Zurück", style = MaterialTheme.typography.titleMedium) }
            if (page < steps.size || choice.needsVariant) Button({ session.page++ }, size, enabled = !choice.needsVariant) { Text(if (page == 0) "Los geht’s" else "Weiter", style = MaterialTheme.typography.titleMedium) }
            else Button({ model.cooking = null }, size) { Text("Fertig", style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Step(text: String, number: Int, count: Int, title: String, ingredients: List<String>, photos: @Composable () -> Unit, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    Heading("Schritt $number von $count")
    photos()
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(24.dp), Alignment.Start) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Cooking.timers(text).forEach { timer ->
                FilledTonalButton({
                    // Die Uhr-App klingelt auch bei gesperrtem Handy.
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, timer.seconds)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, title).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    try {
                        context.startActivity(intent)
                        onMessage("Timer gestellt: ${timer.label}")
                    } catch (e: ActivityNotFoundException) {
                        onMessage("Keine Uhr-App für Timer gefunden.")
                    }
                }) { Text("Timer ${timer.label}") }
            }
        }
        if (ingredients.isNotEmpty()) Column {
            ingredients.forEach { Text(it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
