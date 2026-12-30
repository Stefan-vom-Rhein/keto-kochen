package de.stretch.einkaufsliste

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.stretch.einkaufsliste.core.Diet

/** Ein ganzes Kochbuch zu lesen dauert; der Bildschirm bleibt so lange an, weil Android die Arbeit sonst anhält. */
@Composable
fun ProgressRow(model: AppModel) {
    val what = model.progress ?: return
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(what, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        TextButton({ model.stop() }) { Text("Stopp") }
    }
}

/** Wohin gespeichert wird; bei nur einem Ort gibt es nichts zu wählen. */
@Composable
fun TargetChips(model: AppModel, targets: Set<Source>, onChange: (Set<Source>) -> Unit) {
    if (model.targets.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        model.targets.forEach { t -> FilterChip(t in targets, { onChange(if (t in targets) targets - t else targets + t) }, { Text(model.label(t)) }) }
    }
}

/** Alle Rezepte aus einem Kochbuch oder Ordner: anhaken, antippen zum Prüfen, zusammen speichern. */
@Composable
fun CollectedView(model: AppModel) {
    var targets by rememberSaveable { mutableStateOf(model.usualTargets) }
    val known by remember { derivedStateOf { model.known(targets) } }
    val all = model.collected
    val chosen = all.count { it.chosen }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().clickable { model.chooseAll(chosen < all.size) }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(chosen == all.size, { model.chooseAll(it) })
            Text("Alle auswählen")
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(all, key = { it.id }) { r ->
                val parts = listOfNotNull(
                    r.draft.diet.label.takeIf { r.draft.diet != Diet.OTHER },
                    if (r.ingredients == 0) null else count(r.ingredients, "Zutat", "Zutaten"),
                    if (r.steps == 0) null else count(r.steps, "Schritt", "Schritte"),
                    r.file,
                )
                val hint = when {
                    r.ingredients == 0 -> "Keine Zutaten erkannt, bitte prüfen"
                    r.doubtful -> "Ist das ein Rezept? Bitte prüfen"
                    r.key in known -> if (r.chosen) "Gibt es schon, wird ersetzt" else "Gibt es schon"
                    else -> null
                }
                ListItem({ Text(r.draft.title.ifBlank { "Ohne Namen" }) }, Modifier.clickable { model.edit(r.id) },
                    leadingContent = { Checkbox(r.chosen, { model.choose(r.id, it) }, Modifier.semantics { contentDescription = r.draft.title }) },
                    supportingContent = {
                        Column {
                            Text(parts.joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (hint != null) Text(hint, color = MaterialTheme.colorScheme.error)
                        }
                    })
            }
        }
        Column(Modifier.padding(16.dp, 8.dp)) {
            TargetChips(model, targets) { targets = it }
            Button({ model.saveCollected(targets) }, Modifier.fillMaxWidth(), enabled = chosen > 0 && targets.isNotEmpty() && model.busy == 0) { Text("${count(chosen, "Rezept", "Rezepte")} speichern") }
        }
    }
}
