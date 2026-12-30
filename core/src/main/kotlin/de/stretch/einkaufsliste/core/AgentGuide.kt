package de.stretch.einkaufsliste.core

/** Füllt die Vorlage app/src/main/assets/agent.md für einen fremden Agenten mit dem aus, was in der App eingestellt ist. Eine zweite Vorlage gibt es nicht. */
object AgentGuide {
    /** Ort für neue Rezepte: [name] steht oben in der Übersicht, [how] erklärt dem Agenten den Weg dorthin. */
    data class Place(val name: String, val how: String)

    fun drive(folder: String) = Place("Google Drive, Ordner „$folder“",
        "Lade die Datei in Google Drive in den Ordner „$folder“ hoch, mit der Endung `.md` und dem Typ `text/markdown`. Lege kein Google-Dokument an.")

    /** [address]: Ordner auf dem Server als vollständige WebDAV-Adresse */
    fun cloud(product: String, folder: String, address: String) = Place("$product, Ordner „$folder“",
        "Lege die Datei auf dem Server im Ordner „$folder“ ab. Per WebDAV geht das mit `PUT ${address.trimEnd('/')}/Gem%C3%BCselasagne.md`, Sonderzeichen im Namen dabei wie in Webadressen üblich umschreiben " +
            "(`ü` = `%C3%BC`, Leerzeichen = `%20`). Benutzername und App-Passwort bekommst du gesondert, sie stehen nicht in dieser Datei.")

    fun local(folder: String) = Place("Handy, Ordner „$folder“",
        "Läufst du auf dem Handy oder auf einem Gerät, das diesen Ordner abgleicht, speichere die Datei direkt im Ordner „$folder“. " +
            "Fehlt dir der Zugriff, bitte deinen Nutzer, dir genau diesen Ordner freizugeben, unter GrapheneOS über „Storage Scopes“ in den App-Einstellungen.")

    /** Geht immer, auch wenn der Agent nirgends schreiben darf. */
    val chat = Place("als Text im Chat",
        "Schreibe das Rezept vollständig als Text in den Chat, genau im Format oben und ohne Einleitung. Dein Nutzer teilt den Text auf dem Handy mit der App, sie prüft und speichert ihn.")

    fun fill(template: String, app: String, calendar: String, places: List<Place>): String {
        val all = (places - chat).ifEmpty { listOf(chat) }
        val ways = all.joinToString("\n") { "- **${it.name[0].uppercase()}${it.name.drop(1)}:** ${it.how}" } +
            if (chat in all) "" else "\n- **Kommst du dort nicht heran:** ${chat.how}"
        return template.replace("{APP}", app).replace("{KALENDER}", "„$calendar“").replace("{ABLAGE}", all.joinToString(" oder ") { it.name }).replace("{WEGE}", ways)
    }
}
