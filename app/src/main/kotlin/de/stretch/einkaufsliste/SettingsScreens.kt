package de.stretch.einkaufsliste

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.stretch.einkaufsliste.core.Backup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsView(model: AppModel) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
    Section("Kalender") { CalendarSettings(model) }
    Section("Koch-Agent") { AgentSettings(model) }
    listOf(Source.LOCAL, sources.first { it.isCloud }, Source.PICNIC).forEach { SourceSettings(model, it) }
    Section("Backup") { BackupSettings(model) }
    Section("Über die App") { About() }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Heading(title)
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun CalendarSettings(model: AppModel) {
    val permission = rememberLauncherForActivityResult(RequestPermission()) { model.loadCalendar() }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val chosen = model.calendars.firstOrNull { it.id == model.calendar }
    if (!model.calendarAllowed) {
        Text("Die App liest geplante Gerichte aus deinem Kalender.")
        Button({ permission.launch(Manifest.permission.READ_CALENDAR) }) { Text("Kalender erlauben") }
        return
    }
    Text(when {
        model.calendars.isEmpty() -> "Auf dem Gerät ist noch kein Kalender."
        chosen == null -> "Noch kein Kalender gewählt. Heißt er „${AppModel.CALENDAR_NAME}“, wird er von selbst gewählt."
        else -> "${chosen.name} (${chosen.info})" + if (chosen.synced || chosen.local) "" else ". Schalte das in der Kalender-App ein."
    })
    if (model.calendars.isNotEmpty()) Button({ choosing = true }) { Text(if (chosen == null) "Kalender wählen" else "Anderen Kalender wählen") }
    CreateCalendar(model)
    if (choosing) CalendarDialog(model) { choosing = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentSettings(model: AppModel) {
    Text("Wer trägt Gerichte in den Kalender ein?")
    Column(Modifier.selectableGroup()) {
        listOf(Agent.APP to "Die App selbst", Agent.OTHER to "Ein anderer Agent, zum Beispiel Muse").forEach { (agent, label) ->
            Row(Modifier.fillMaxWidth().selectable(model.agent == agent, role = Role.RadioButton) { model.chooseAgent(agent) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(model.agent == agent, null, Modifier.padding(12.dp))
                Text(label)
            }
        }
    }
    if (model.agent == Agent.APP) {
        Text("Im Reiter Kalender schlägt dir „Woche planen“ Gerichte vor und trägt sie ein, wenn du zustimmst. Das geht ohne Konto und ohne KI.", style = MaterialTheme.typography.bodySmall)
        return
    }
    Text("Die App liest den Kalender dann nur und trägt selbst nichts ein.", style = MaterialTheme.typography.bodySmall)
    if (model.agentTargets.isNotEmpty()) {
        Text("Wohin legt er neue Rezepte?")
        Column { model.agentTargets.forEach { s -> CheckRow(model.agentPlace(s).name, s in model.agentPlaces) { model.setAgentPlace(s, it) } } }
    }
    Text(when {
        model.agentPlaces.isEmpty() -> "Neue Rezepte schickt der Agent als Text im Chat. Über „Teilen“ kommen sie in die App."
        model.agentPlaces.any { it.isCloud && it != Source.GOOGLE } -> "Benutzername und Passwort für den Server stehen nicht in der Anleitung. Gib sie dem Agenten gesondert."
        else -> "Der Agent braucht Zugriff auf jeden angehakten Ort."
    }, style = MaterialTheme.typography.bodySmall)
    Text("Gib deinem Agenten diese Anleitung (agent.md). Änderst du hier oder beim Kalender etwas, gib sie ihm neu.")
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val save = rememberLauncherForActivityResult(CreateDocument("text/markdown")) { uri -> if (uri != null) model.saveAgentGuide(uri) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "agent.md").putExtra(Intent.EXTRA_TEXT, model.agentGuide()), null))
        }) { Text("Anleitung teilen") }
        OutlinedButton({ clipboard.setText(AnnotatedString(model.agentGuide())); model.messages += "Anleitung kopiert." }) { Text("Kopieren") }
        OutlinedButton({ save.open(model, "agent.md") }, enabled = model.busy == 0) { Text("Als Datei speichern") }
    }
}

/** Die Clouds stehen zusammen unter einer Überschrift. */
@Composable
fun SourceSettings(model: AppModel, source: Source) = Section(if (source.isCloud) CLOUD else source.label) {
    when (source) {
        Source.BUILTIN, Source.LIBRARY -> Unit
        Source.LOCAL -> FolderSettings(model)
        Source.PICNIC -> PicnicSettings(model)
        else -> CloudSettings(model)
    }
}

@Composable
private fun FolderSettings(model: AppModel) {
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri -> if (uri != null) model.chooseFolder(uri) }
    Text(model.folder?.lastPathSegment?.substringAfter(':')?.ifEmpty { "Hauptordner" }
        ?: "Ordner mit deinen Rezepten als Text, Markdown, HTML, JSON, Word, OpenDocument oder PDF.")
    Button({ picker.open(model, model.folder) }) { Text(if (model.folder == null) "Ordner wählen" else "Anderen Ordner wählen") }
    if (model.folder != null) {
        val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) model.importFiles(uris) }
        OutlinedButton({ files.open(model, arrayOf("*/*")) }, enabled = model.busy == 0) { Text("Dateien hineinkopieren") }
        Text("Aus Downloads oder einer anderen App, die in der Dateiauswahl links im Menü steht.", style = MaterialTheme.typography.bodySmall)
        if (Edition.TIDY) {
            OutlinedButton({ model.findDuplicates() }, enabled = model.busy == 0) { Text("Doppelte Rezepte suchen") }
            Text("Findet Kopien, alte Namen und PDF- oder Word-Dateien, zu denen es eine MD-Datei gibt. Verschoben wird erst, wenn du zustimmst.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PicnicSettings(model: AppModel) {
    if (model.picnic) {
        Text("Verbunden. Gespeicherte Picnic-Rezepte stehen unter „Rezepte“ und werden mit dem Kalender abgeglichen.")
        TextButton({ model.logoutPicnic() }) { Text("Abmelden") }
        return
    }
    if (model.picnicNeedsCode) {
        var code by remember { mutableStateOf("") }
        Text("Picnic hat dir einen Code per SMS geschickt.")
        OutlinedTextField(code, { code = it }, label = { Text("SMS-Code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Row {
            Button({ model.verifyPicnic(code) }, enabled = code.isNotBlank() && model.busy == 0) { Text("Bestätigen") }
            TextButton({ model.logoutPicnic() }) { Text("Abbrechen") }
        }
        return
    }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Text("Inoffizielle Schnittstelle, nur lesend. Dein Passwort wird nicht gespeichert.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("DE" to "Deutschland", "NL" to "Niederlande", "FR" to "Frankreich").forEach { (c, label) ->
            FilterChip(model.picnicCountry == c, { model.chooseCountry(c) }, { Text(label) })
        }
    }
    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("E-Mail") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Passwort") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    Button({ model.loginPicnic(user, password); password = "" }, enabled = user.isNotBlank() && password.isNotEmpty() && model.busy == 0) { Text("Anmelden") }
}

// ---- Backup ----

@Composable
fun CheckRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, Modifier.padding(12.dp), enabled)
        Text(label, color = if (enabled) LocalContentColor.current else MaterialTheme.colorScheme.outline)
    }

/** Die vier Punkte zum Abhaken; [available] sind die, die es überhaupt gibt. */
@Composable
private fun Checklist(parts: Set<Backup.Part>, sizes: Map<Backup.Part, Int?>, available: Set<Backup.Part>, onChange: (Set<Backup.Part>) -> Unit) = Backup.Part.entries.forEach { p ->
    CheckRow(p.label + (sizes[p]?.let { " ($it)" } ?: ""), p in parts, p in available) { onChange(if (it) parts + p else parts - p) }
}

@Composable
private fun BackupSettings(model: AppModel) {
    val context = LocalContext.current
    var choosing by rememberSaveable { mutableStateOf(false) }
    var parts by rememberSaveable { mutableStateOf(Backup.Part.entries.toSet()) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri -> if (uri != null) model.createBackup(uri, parts) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) model.openBackup(uri) }
    Text("Sichert in eine Datei, was du selbst angelegt hast. Damit ziehst du auch auf ein anderes Handy um.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ choosing = true }, enabled = model.busy == 0) { Text("Backup erstellen") }
        OutlinedButton({ open.open(model, arrayOf("*/*")) }, enabled = model.busy == 0) { Text("Wiederherstellen") }
    }
    if (choosing) AlertDialog({ choosing = false }, title = { Text("Was soll ins Backup?") },
        text = { Column { Checklist(parts, remember { model.backupSizes() }, Backup.Part.entries.toSet()) { parts = it } } },
        confirmButton = {
            TextButton({
                choosing = false
                save.open(model, "${context.getString(R.string.app_name)} Backup ${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())}.zip")
            }, enabled = parts.isNotEmpty()) { Text("Speichern") }
        },
        dismissButton = { TextButton({ choosing = false }) { Text("Abbrechen") } })
}

@Composable
fun RestoreDialog(model: AppModel, restore: Restore) {
    val content = restore.content
    var parts by remember(restore) { mutableStateOf(content.parts) }
    var replace by remember(restore) { mutableStateOf(false) }
    val sizes = mapOf(Backup.Part.RECIPES to content.recipes?.size, Backup.Part.LIST to content.items?.size, Backup.Part.FAVORITES to content.favorites?.size)
    AlertDialog({ model.closeBackup() }, title = { Text("Was wiederherstellen?") },
        text = {
            Column {
                Text("Backup vom ${SimpleDateFormat("d. MMMM yyyy, HH:mm", Locale.GERMAN).format(Date(content.created))}")
                Checklist(parts, sizes, content.parts) { parts = it }
                if (Backup.Part.RECIPES in parts) CheckRow("Vorhandene Rezepte überschreiben", replace) { replace = it }
                if (Backup.Part.LIST in parts && model.items.isNotEmpty()) Text("Die jetzige Einkaufsliste wird ersetzt.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton({ model.restore(parts, replace) }, enabled = parts.isNotEmpty()) { Text("Wiederherstellen") } },
        dismissButton = { TextButton({ model.closeBackup() }) { Text("Abbrechen") } })
}

// ---- Über die App ----

@Composable
private fun About() {
    val context = LocalContext.current
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    val texts = remember {
        val there = context.assets.list("").orEmpty().toSet()
        mapOf("Datenschutz" to listOf("datenschutz.md"), "Lizenzen" to listOf("lizenzen.txt", "lizenzen-google.txt")).mapValues { (_, files) -> files.filter { it in there } }.filterValues { it.isNotEmpty() }
    }
    Text("${context.getString(R.string.app_name)} ${remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }}")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { texts.keys.forEach { OutlinedButton({ shown = it }) { Text(it) } } }
    texts[shown]?.let { TextDialog(shown!!, it) { shown = null } }
}

/** Mitgelieferte Texte: Absätze durch Leerzeilen getrennt, Überschriften mit "#" */
@Composable
private fun TextDialog(title: String, files: List<String>, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(onClose, title = { Text(title) }, confirmButton = { TextButton(onClose) { Text("Schließen") } },
        text = {
            val paragraphs = remember(files) { files.flatMap { f -> context.assets.open(f).use { it.readBytes().decodeToString() }.trim().split("\n\n") } }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(paragraphs) { p ->
                    if (p.startsWith("#")) Text(p.trimStart('#', ' '), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    else Text(p, style = MaterialTheme.typography.bodySmall)
                }
            }
        })
}
