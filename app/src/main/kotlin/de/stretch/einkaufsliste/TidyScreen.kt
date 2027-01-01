package de.stretch.einkaufsliste

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.stretch.einkaufsliste.core.Duplicates
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Doppelte Dateien im Rezeptordner: was bleibt und was nach „Alte Versionen“ darf. */
@Composable
fun TidyView(model: AppModel, tidy: AppModel.Tidy) {
    if (tidy.groups.isEmpty()) return Hint("Nichts doppelt gefunden.")
    var asking by remember { mutableStateOf(false) }
    val files = count(tidy.chosen.size, "Datei", "Dateien")
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            tidy.groups.forEach { g ->
                item { Heading(g.title) }
                g.keep?.let { item { FileRow(model, it, "Bleibt") } }
                items(g.old) { o ->
                    val newer = if (!o.sure && g.keep != null && o.file.modified > g.keep!!.modified) " (neuer als die Datei, die bleibt)" else ""
                    FileRow(model, o.file, o.reason + newer, !o.sure, o.file.id in tidy.chosen) { model.chooseOld(o.file.id, it) }
                }
                items(g.open) { FileRow(model, it, "Keine MD-Datei dazu, bleibt liegen") }
            }
        }
        Button({ asking = true }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), enabled = tidy.chosen.isNotEmpty() && model.busy == 0) {
            Text(if (tidy.chosen.isEmpty()) "Nichts angehakt" else "$files verschieben")
        }
    }
    if (asking) Confirm("$files in den Unterordner „${LocalRecipes.ARCHIVE}“ verschieben? " +
        if (model.syncing.isEmpty()) "Gelöscht wird nichts." else "Auf dem Handy wird nichts gelöscht. In deinen Clouds verschwinden sie beim Abgleich, wenn es dort nichts Neueres gibt.", "Verschieben", { asking = false }) { model.moveOld() }
}

/** [onChoose] nur bei Dateien, die verschoben werden dürfen */
@Composable
private fun FileRow(model: AppModel, file: Duplicates.File, info: String, warn: Boolean = false, chosen: Boolean = false, onChoose: ((Boolean) -> Unit)? = null) = ListItem(
    { Text(file.path) }, Modifier.clickable(enabled = model.busy == 0) { model.open(RecipeRef(Source.LOCAL, file.id, file.recipe.title)) },
    leadingContent = { if (onChoose != null) Checkbox(chosen, onChoose, Modifier.semantics { contentDescription = file.path }) else Spacer(Modifier.width(48.dp)) },
    supportingContent = {
        Column {
            Text(info, color = if (warn) MaterialTheme.colorScheme.error else LocalContentColor.current)
            if (file.modified > 0) Text("Geändert am ${SimpleDateFormat("d. MMMM yyyy", Locale.GERMAN).format(Date(file.modified))}")
        }
    })
