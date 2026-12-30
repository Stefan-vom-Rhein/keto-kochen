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
import de.stretch.einkaufsliste.core.Sync
import kotlinx.coroutines.delay
import java.security.MessageDigest

/** Sammelname für alle Clouds, solange keine verbunden ist */
const val CLOUD = "Cloud"

/** Eine Cloud oder mehrere; alle bleiben über den Rezeptordner auf demselben Stand. */
@Composable
fun CloudSettings(model: AppModel) {
    Text("Nimm eine oder mehrere. Mit einem Rezeptordner auf dem Handy bleiben alle auf demselben Stand.")
    sources.filter { it.isCloud }.forEach { CloudRow(model, it) }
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
                model.folder == null -> "Ordner „${model.folderName(source)}“. Zum Abgleichen wähle noch den Rezeptordner auf dem Handy."
                else -> "Ordner „${model.folderName(source)}“"
            }, style = MaterialTheme.typography.bodySmall)
        }
        if (linked) TextButton({ model.disconnect(source) }, Modifier.semantics { contentDescription = "${model.label(source)} trennen" }) { Text("Trennen") }
        else Button({ model.startLogin(source) }, Modifier.semantics { contentDescription = "${model.label(source)} verbinden" }, enabled = model.busy == 0) { Text("Verbinden") }
    }
    if (linked) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ model.browse(source) }, enabled = model.busy == 0) { Text(if (model.connected(source)) "Anderer Ordner" else "Ordner wählen") }
        if (source in model.syncing) TextButton({ model.stopSync(source) }, enabled = model.busy == 0) { Text("Abgleich beenden") }
        else if (model.connected(source) && model.folder != null) Button({ model.prepareSync(source) }, enabled = model.busy == 0) { Text("Abgleichen") }
    }
}

/** Alles, was beim Verbinden nacheinander zu beantworten ist; es kann aus den Einstellungen und aus „Rezepte“ kommen. */
@Composable
fun CloudDialogs(model: AppModel) {
    model.login?.let { LoginDialog(model, it) }
    model.browsing?.let { FolderDialog(model, it) }
    model.syncPlan?.let { (source, plan) -> SyncDialog(model.place(source), plan, { model.refuseSync() }) { model.startSync(source) } }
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
private fun SyncDialog(place: String, plan: Sync.Plan, onClose: () -> Unit, onStart: () -> Unit) = AlertDialog(onClose,
    title = { Text("Mit dem Rezeptordner abgleichen?") },
    confirmButton = { TextButton(onStart) { Text("Abgleichen") } },
    dismissButton = { TextButton(onClose) { Text("Nein") } },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            if (plan.downloads.isNotEmpty()) Text("Aus $place holen (${plan.downloads.size}):\n" + plan.downloads.joinToString("\n") { it.from.name })
            if (plan.uploads.isNotEmpty()) Text("Nach $place hochladen (${plan.uploads.size}):\n" + plan.uploads.joinToString("\n") { it.from.name })
            Text("Danach geschieht das bei jedem Start. Gelöscht wird nie etwas.")
        }
    })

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
