package de.stretch.einkaufsliste

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.stretch.einkaufsliste.core.Mirror
import de.stretch.einkaufsliste.core.Sync
import kotlinx.coroutines.delay
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sammelname für alle Clouds, solange keine verbunden ist */
const val CLOUD = "Cloud"

/** Eine Cloud oder mehrere; alle bekommen denselben Stand wie das Handy. */
@Composable
fun CloudSettings(model: AppModel) {
    Text("Nimm eine oder mehrere. Deine Rezepte und Fotos bleiben überall auf demselben Stand. " +
        if (model.folder == null) "Es gilt, was in der App steht, einen Ordner auf dem Handy brauchst du nicht." else "Es gilt, was im Rezeptordner auf dem Handy liegt.")
    SyncNotices(model)
    sources.filter { it.isCloud }.forEach { CloudRow(model, it) }
    if (model.syncing.isNotEmpty()) Button({ model.syncNow() }, enabled = model.busy == 0) { Text("Jetzt abgleichen") }
}

/** Wann zuletzt abgeglichen wurde, was noch aussteht und was nicht ging */
@Composable
private fun SyncStatus(model: AppModel, source: Source) {
    val state = model.syncState(source) ?: return
    val style = MaterialTheme.typography.bodySmall
    val error = MaterialTheme.colorScheme.error
    Text(if (state.time == 0L) "Noch nicht ganz abgeglichen" else "Zuletzt abgeglichen: ${SimpleDateFormat("d. MMMM, HH:mm", Locale.GERMAN).format(Date(state.time))}", style = style)
    state.problem?.let { Text("Zuletzt nicht geklappt: $it Beim nächsten Abgleich geht es weiter.", color = error, style = style) }
    (state.waiting.size + state.outgoing).let { if (it > 0) Text("${count(it, "großes Foto steht", "große Fotos stehen")} noch aus. Die App kopiert ${if (it == 1) "es" else "sie"} im WLAN oder mit „Jetzt abgleichen“.", style = style) }
    if (state.big.isNotEmpty()) Text("Größer als ${Mirror.BIGGEST shr 20} MB, nicht kopiert: ${state.big.joinToString()}", color = error, style = style)
    if (state.failed.isNotEmpty()) Text("Nicht kopiert: ${state.failed.joinToString()}", color = error, style = style)
}

/** Was der Nutzer beim Abgleich entscheiden muss; leer, wenn es nichts gibt */
@Composable
fun SyncNotices(model: AppModel, modifier: Modifier = Modifier) {
    val clashes = model.clashes.size
    if (clashes > 0) Notice((if (clashes == 1) "Eine Datei gibt" else "$clashes Dateien gibt") + " es in zwei verschiedenen Fassungen.", "Ansehen", modifier) { model.deciding = true }
    val missing = model.missingHere
    if (missing > 0) Notice("Auf dem Handy fehlen $missing Dateien, in deinen Clouds sind sie noch da.", "Entscheiden", modifier) { model.restoringMissing = true }
}

@Composable
private fun Notice(text: String, button: String, modifier: Modifier, onClick: () -> Unit) = Card(modifier.fillMaxWidth()) {
    Row(Modifier.padding(16.dp, 4.dp, 8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, Modifier.weight(1f)); TextButton(onClick) { Text(button) } }
}

@Composable
private fun CloudRow(model: AppModel, source: Source) = Column {
    val linked = model.isLinked(source)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(model.label(source), style = MaterialTheme.typography.titleMedium)
            Text(when {
                source == Source.GOOGLE && !linked -> "Mit deinem Google-Konto"
                source == Source.MAILBOX && !linked -> "Mit einem Anwendungspasswort"
                source == Source.NEXTCLOUD && !linked -> "Anmeldung im Browser"
                !linked -> "ownCloud, OpenCloud, Seafile oder ein NAS mit WebDAV"
                !model.connected(source) -> "Noch kein Ordner gewählt"
                source in model.syncing -> "Ordner „${model.folderName(source)}“, wird abgeglichen"
                else -> "Ordner „${model.folderName(source)}“, wird nicht abgeglichen"
            }, style = MaterialTheme.typography.bodySmall)
            SyncStatus(model, source)
        }
        if (linked) TextButton({ model.disconnect(source) }, Modifier.semantics { contentDescription = "${model.label(source)} trennen" }) { Text("Trennen") }
        else Button({ model.startLogin(source) }, Modifier.semantics { contentDescription = "${model.label(source)} verbinden" }, enabled = model.busy == 0) { Text("Verbinden") }
    }
    if (linked) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ model.browse(source) }, enabled = model.busy == 0) { Text(if (model.connected(source)) "Anderer Ordner" else "Ordner wählen") }
        if (source in model.syncing) TextButton({ model.stopSync(source) }, enabled = model.busy == 0) { Text("Abgleich beenden") }
        else if (model.connected(source)) Button({ model.prepareSync(source) }, enabled = model.busy == 0) { Text("Abgleichen") }
    }
}

/** Alles, was beim Verbinden nacheinander zu beantworten ist; es kann aus den Einstellungen und aus „Rezepte“ kommen. */
@Composable
fun CloudDialogs(model: AppModel) {
    model.login?.let { LoginDialog(model, it) }
    model.browsing?.let { FolderDialog(model, it) }
    model.syncPlan?.let { (source, plan) -> SyncDialog(model.place(source), model.folder != null, plan, { model.refuseSync() }) { model.startSync(source) } }
    if (model.deciding) model.clashes.firstOrNull()?.let { ClashDialog(model, it) { model.deciding = false } } ?: SideEffect { model.deciding = false }
    if (model.restoringMissing) MissingDialog(model) { model.restoringMissing = false }
    model.googleProblem?.let { GoogleHelp(it) { model.googleProblem = null } }
}

// ---- Anmeldung ----

@Composable
private fun LoginDialog(model: AppModel, login: CloudLogin) {
    val cancel = @Composable { TextButton({ model.endLogin() }) { Text("Abbrechen") } }
    when {
        login.unknown != null -> AlertDialog({ model.endLogin() }, title = { Text("Ist das dein Server?") }, dismissButton = cancel,
            confirmButton = { TextButton({ model.trustServer() }) { Text("Ja, vertrauen") } },
            text = {
                Text("Das Zertifikat von ${login.unknown.host} ist von keiner anerkannten Stelle bestätigt. Bei einem Server zu Hause ist das normal, sonst brich hier ab.\n\nFingerabdruck (SHA-256):\n${login.unknown.fingerprint}",
                    Modifier.verticalScroll(rememberScrollState()))
            })
        login.pending != null -> BrowserLogin(model, login, cancel)
        login.server != null -> PasswordLogin(model, login, cancel)
        else -> {
            val address = rememberTextFieldState(login.address)
            fun next() { if (address.text.isNotBlank()) model.findServer(address.text.toString()) }
            AlertDialog({ model.endLogin() }, title = { Text(login.source.label) }, dismissButton = cancel,
                confirmButton = { TextButton(::next, enabled = address.text.isNotBlank() && model.busy == 0) { Text("Weiter") } },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(address, label = { Text("Adresse") }, placeholder = { Text("cloud.beispiel.de") }, lineLimits = TextFieldLineLimits.SingleLine,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), onKeyboardAction = { next() })
                        Text(if (login.source == Source.NEXTCLOUD) "So, wie du sie im Browser eingibst." else "Die WebDAV-Adresse deines Servers. Oft genügt der Anfang, den Rest sucht die App.", style = MaterialTheme.typography.bodySmall)
                        Progress(model, login)
                    }
                })
        }
    }
}

/** Nextcloud: Zugestimmt wird im Browser, die App bekommt danach ein eigenes Passwort. */
@Composable
private fun BrowserLogin(model: AppModel, login: CloudLogin, cancel: @Composable () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(login.pending) { while (true) { delay(2000); model.checkLogin() } }
    AlertDialog({}, title = { Text(login.server?.product ?: login.source.label) }, dismissButton = cancel,
        confirmButton = { TextButton({ open(context, login.pending!!.page) }) { Text("Browser öffnen") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Melde dich im Browser an und erlaube den Zugriff. Danach geht es hier von selbst weiter. Dein Passwort sieht die App nicht.")
                TextButton({ model.usePassword() }) { Text("Lieber mit App-Passwort anmelden") }
            }
        })
}

@Composable
private fun PasswordLogin(model: AppModel, login: CloudLogin, cancel: @Composable () -> Unit) {
    val user = rememberTextFieldState()
    // Nicht über einen Neustart gemerkt, sonst läge es unverschlüsselt im gespeicherten Zustand.
    val password = remember { TextFieldState() }
    val mailbox = login.source == Source.MAILBOX
    val ready = user.text.isNotBlank() && password.text.isNotEmpty() && model.busy == 0
    fun signIn() { if (ready) model.signIn(user.text.toString(), password.text.toString()) }
    AlertDialog({}, title = { Text(login.server?.product ?: login.source.label) }, dismissButton = cancel,
        confirmButton = { TextButton(::signIn, enabled = ready) { Text("Anmelden") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(user, label = { Text(if (mailbox) "Deine Haupt-E-Mail-Adresse" else "Benutzername") }, lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(keyboardType = if (mailbox) KeyboardType.Email else KeyboardType.Text, imeAction = ImeAction.Next))
                OutlinedSecureTextField(password, label = { Text(if (mailbox) "Anwendungspasswort" else "Passwort") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), onKeyboardAction = { signIn() })
                Text(if (mailbox) "Das Anwendungspasswort legst du bei mailbox.org unter Einstellungen › Sicherheit › Anwendungspasswörter an, Art „WebDAV-Client“. Mit Zwei-Faktor-Anmeldung geht es nur so."
                    else "Kann dein Server App-Passwörter, nimm eines davon. Es bleibt auf diesem Handy.", style = MaterialTheme.typography.bodySmall)
                Progress(model, login)
            }
        })
}

/** Dass etwas läuft oder woran der letzte Versuch gescheitert ist */
@Composable
private fun Progress(model: AppModel, login: CloudLogin) =
    if (model.busy > 0) LinearProgressIndicator(Modifier.fillMaxWidth()) else login.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) } ?: Unit

// ---- Ordner und Abgleich ----

@Composable
private fun FolderDialog(model: AppModel, list: Browsing) {
    var naming by remember(list) { mutableStateOf(false) }
    val name = remember(list) { TextFieldState("Rezepte") }
    val path = list.path
    AlertDialog({ model.endBrowsing() }, title = { Text(path?.substringAfterLast('/')?.ifEmpty { null } ?: "Ordner mit deinen Rezepten") },
        dismissButton = { TextButton({ model.endBrowsing() }) { Text("Abbrechen") } },
        confirmButton = { if (path != null) TextButton({ model.takeFolder(list.source, path, model.folderTitle(path)) }, enabled = model.busy == 0) { Text("Diesen nehmen") } },
        text = {
            Column {
                if (model.busy > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f, false)) {
                    if (!path.isNullOrEmpty()) item { ListItem({ Text("Eine Ebene höher") }, Modifier.clickable { model.browse(list.source, path.substringBeforeLast('/', "")) }) }
                    items(list.folders, key = { it.id }) { f -> ListItem({ Text(f.name) }, Modifier.clickable { if (path == null) model.takeFolder(list.source, f.id, f.name) else model.browse(list.source, f.id) }) }
                    if (list.folders.isEmpty()) item { Text(if (path == null) "In deinem Drive ist noch kein Ordner." else "Hier sind keine weiteren Ordner.", Modifier.padding(16.dp)) }
                }
                if (path != null) if (naming) Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(name, Modifier.weight(1f), label = { Text("Name") }, lineLimits = TextFieldLineLimits.SingleLine)
                    TextButton({ model.createFolder(name.text.toString()) }, enabled = name.text.isNotBlank() && model.busy == 0) { Text("Anlegen") }
                } else TextButton({ naming = true }) { Text("Neuer Ordner") }
            }
        })
}

/** Zeigt vor dem ersten Abgleich genau, welche Dateien kopiert werden. */
@Composable
private fun SyncDialog(place: String, folder: Boolean, plan: Sync.Plan, onClose: () -> Unit, onStart: () -> Unit) = AlertDialog(onClose,
    title = { Text(if (folder) "Mit dem Rezeptordner abgleichen?" else "Mit der App abgleichen?") },
    confirmButton = { TextButton(onStart) { Text("Abgleichen") } },
    dismissButton = { TextButton(onClose) { Text("Nein") } },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            for ((all, what) in listOf(plan.downloads to "Aus $place holen", plan.uploads to "Nach $place hochladen")) {
                val (photos, recipes) = all.partition { it.from.isPicture }
                if (recipes.isNotEmpty()) Text("$what (${recipes.size}):\n" + recipes.joinToString("\n") { it.from.name })
                if (photos.isNotEmpty()) Text("$what: ${count(photos.size, "Foto", "Fotos")}")
            }
            Text("Jetzt wird nichts gelöscht. Danach gleicht die App bei jedem Öffnen ab. Löschst du später etwas ${if (folder) "im Rezeptordner oder " else ""}in der App, verschwindet es auch bei $place. Löschst du etwas nur bei $place, kommt es von hier zurück.")
        }
    })

/** Zwei Fassungen nebeneinander; überschrieben wird erst, was der Nutzer hier wählt. */
@Composable
private fun ClashDialog(model: AppModel, clash: AppModel.Clash, onClose: () -> Unit) {
    val there = if (clash.place == Source.LIBRARY.label) "in der Bibliothek" else "bei ${clash.place}"
    AlertDialog(onClose, title = { Text(clash.title) }, dismissButton = { TextButton(onClose) { Text("Später") } }, confirmButton = {},
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(if (clash.gone) "Auf dem Handy gelöscht, bei ${clash.place} aber seither geändert." else "Auf dem Handy und $there gibt es verschiedene Fassungen.")
                clash.picture?.let { (own, other) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Handy" to own, clash.place to other).forEach { (name, p) -> Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.labelLarge); ClashPhoto(p) } } }
                }
                if (clash.here != null && clash.there != null) {
                    val (a, b) = listOf(clash.here, clash.there).map { t -> t.lines().map { it.trim() }.filter { it.isNotEmpty() } }
                    for ((name, lines) in listOf("auf dem Handy" to a - b.toSet(), there to b - a.toSet())) if (lines.isNotEmpty()) {
                        Text("Nur $name:", style = MaterialTheme.typography.labelLarge)
                        Text(lines.take(12).joinToString("\n") + if (lines.size > 12) "\n… und ${lines.size - 12} weitere Zeilen" else "", style = MaterialTheme.typography.bodySmall)
                    }
                }
                val free = model.busy == 0
                fun choose(choice: Mirror.Choice) = model.settle(clash, choice)
                Button({ choose(Mirror.Choice.HERE) }, Modifier.fillMaxWidth(), free) { Text(if (clash.gone) "Auch bei ${clash.place} löschen" else "Fassung vom Handy behalten") }
                Button({ choose(Mirror.Choice.THERE) }, Modifier.fillMaxWidth(), free) { Text(if (clash.gone) "Zurückholen" else "Fassung aus ${clash.place} nehmen") }
                if (!clash.gone) OutlinedButton({ choose(Mirror.Choice.BOTH) }, Modifier.fillMaxWidth(), free) { Text("Beide behalten") }
            }
        })
}

/** Fehlt auf dem Handy auf einmal sehr viel, war es vielleicht ein Versehen. */
@Composable
private fun MissingDialog(model: AppModel, onClose: () -> Unit) = AlertDialog(onClose, title = { Text("Auch in den Clouds löschen?") },
    text = { Text("Auf dem Handy fehlen auf einmal viele Dateien, die beim letzten Abgleich noch da waren: ${model.missingHere}. Hast du sie gelöscht, oder soll die App sie zurückholen?") },
    confirmButton = { TextButton({ onClose(); model.restoreMissing() }, enabled = model.busy == 0) { Text("Zurückholen") } },
    dismissButton = { TextButton({ onClose(); model.deleteMissing() }, enabled = model.busy == 0) { Text("Löschen") } })

private fun open(context: Context, address: String) = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
} catch (e: ActivityNotFoundException) {
    Toast.makeText(context, "Kein Browser gefunden.", Toast.LENGTH_LONG).show()
}

// ---- Google ----

/** Google lässt nur Apps zu, die in einem Cloud-Projekt eingetragen sind. Gehört es dem Nutzer, steht hier, was noch fehlt. */
@Composable
private fun GoogleHelp(problem: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    fun console(path: String) = open(context, "https://console.cloud.google.com/$path")
    AlertDialog(onClose, title = { Text("Google-Anmeldung fehlgeschlagen") }, confirmButton = { TextButton(onClose) { Text("Schließen") } },
        text = {
            if (problem == AppModel.NO_PLAY) Text(problem)
            else if (!Edition.OWN_PROJECT) Text("$problem\n\nVersuch es später noch einmal. Rezepte aus deinem Ordner liest die App auch ohne Google.")
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("$problem\n\nMeist fehlt die einmalige Einrichtung bei Google. Für Rezepte im Ordner brauchst du Google nicht.")
                TextButton({ console("auth/overview") }) { Text("1. Projekt und Zustimmungsbildschirm") }
                TextButton({ console("flows/enableapi?apiid=drive.googleapis.com,docs.googleapis.com") }) { Text("2. Drive- und Docs-API aktivieren") }
                TextButton({ console("auth/audience") }) { Text("3. Dich als Testnutzer eintragen") }
                TextButton({ console("auth/clients/create") }) { Text("4. OAuth-Client „Android“ anlegen") }
                Text("Für Schritt 4 kopieren:")
                TextButton({ clipboard.setText(AnnotatedString(context.packageName)) }) { Text("Paketname kopieren") }
                TextButton({ clipboard.setText(AnnotatedString(signingSha1(context))) }) { Text("SHA-1 kopieren") }
            }
        })
}

@Suppress("DEPRECATION", "PackageManagerGetSignatures")
private fun signingSha1(context: Context): String {
    val signature = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures!!.first()
    return MessageDigest.getInstance("SHA-1").digest(signature.toByteArray()).joinToString(":") { "%02X".format(it) }
}
