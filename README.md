# Keto Kochen

**Webseite: [keto-kochen.pages.dev](https://keto-kochen.pages.dev/)**

**Updates kommen über [Obtainium](#updates-mit-obtainium) am schnellsten.**

Rezepte, Wochenplan, Einkaufsliste und Kochmodus für Android ab Version 8. Die Liste füllt sich aus dem Essensplan im Kalender und aus deinen Rezepten.
32 Rezepte sind schon dabei, 25 davon keto. Ohne Konto, ohne Werbung und ohne Bibliotheken von Google-Diensten.

Rezepte und Bilder sind noch im Beta-Status.

*Keto Kochen is a free Android app with recipes, a meal planner, a shopping list and a step-by-step cooking mode. The app and its recipes are in German. Get the APK from the [latest release](https://github.com/Stefan-vom-Rhein/keto-kochen/releases/latest) or add this repository to Obtainium.*

<p>
<img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/1.png" width="24%" alt="Rezepte">
<img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/2.png" width="24%" alt="Kalender mit dem Stand des Einkaufs">
<img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/4.png" width="24%" alt="Einkaufsliste nach Gericht">
<img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/5.png" width="24%" alt="Kochmodus">
</p>

## Installieren

1. Öffne auf dem Handy die [neueste Version](https://github.com/Stefan-vom-Rhein/keto-kochen/releases/latest).
2. Lade unter „Assets“ die Datei `keto-kochen-….apk` herunter und öffne sie. Beim ersten Mal fragt Android, ob dein Browser Apps installieren darf.

### Updates mit Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium/releases) ist eine freie App, die neue Versionen direkt aus diesem Repository holt.

1. Installiere Obtainium.
2. Tippe auf „Hinzufügen“, trag bei „Quell-URL der App“ `https://github.com/Stefan-vom-Rhein/keto-kochen` ein und tippe auf das Plus daneben.
3. Tippe auf „Installieren“. Neue Versionen meldet Obtainium danach von selbst.

### Echtheit prüfen

Die SHA-256-Summe der Datei steht beim Download. Alle Versionen sind mit demselben Schlüssel signiert, Paketname `de.stretch.ketokochen`, SHA-256-Fingerabdruck des Zertifikats:

`CB:55:06:9C:04:36:82:DC:9F:14:F4:5F:0C:83:88:AF:3B:6F:BF:7D:BD:93:4C:A9:7C:70:12:A2:D4:9B:D8:4F`

Ein eigenes F-Droid-Repo gibt es auf [keto-kochen.pages.dev](https://keto-kochen.pages.dev). Im offiziellen F-Droid gibt es die App nicht.

## Einrichten

1. **Kalender** erlauben. Die App liest genau einen Kalender. Heißt er „Einkaufsliste“, wählt sie ihn von selbst, sonst wählst du ihn unter **Einstellungen**. Er muss auf dem Handy synchronisiert sein.
2. **Einstellungen › Ordner** wählen: `txt`, `md`, `html`, `json`, `doc`, `docx`, `odt` oder `pdf`, auch in Unterordnern. „Alte Versionen“ und „Papierkorb“ überspringt die App.
3. Optional mailbox.org, Nextcloud, einen eigenen Server oder Picnic verbinden. Die Anbindung an Monsieur Cuisine folgt als Beta.

Nichts davon ist Pflicht: Mit den mitgelieferten Rezepten geht es sofort los.

## Nicht streng keto?

Zu fast jedem Gericht hier passen Kritharaki als Beilage, die kleinen griechischen Reisnudeln. Wer es nicht streng keto mag, nimmt einfach diese. Oder Reis bzw. Nudeln dazu. So isst die ganze Familie mit, und nur die Beilage entscheidet, wie keto es wird.

## Kalendereinträge

Die App ordnet Termine so zu:

1. Zutaten in der Beschreibung (`Zutaten:` und darunter eine Zutat pro Zeile)
2. Zeile `Rezept: Name` in der Beschreibung, sonst der Titel, verglichen mit allen Rezeptnamen

Der Reiter **Kalender** zeigt die Gerichte der nächsten 3, 7, 30 oder 90 Tage, weiter schaut die App nicht voraus. Andere Termine lassen sich einblenden.
„Aktualisieren“ bittet Android, den Kalender neu abzugleichen. Fehlt ein Termin, zuerst in der Kalender-App nachsehen, ob er dort steht.

Hake an, wofür du einkaufen willst, und tippe auf „Zutaten übernehmen“. Das Gericht bleibt danach stehen, und rechts siehst du, wie weit der Einkauf ist:

| Rechts steht | Bedeutung |
|---|---|
| „wie Rezept“ oder „4 Pers.“ | Noch nicht übernommen. Antippen ändert die Personenzahl. Hast du schon alles, wählst du dort „Schon gekauft“ |
| „auf der Liste“ | Die Zutaten stehen auf der Einkaufsliste |
| „teilweise gekauft“ | Einige Zutaten sind abgehakt |
| „gekauft“ | Es fehlt nichts mehr |

Der Stand bleibt auch, wenn du auf der Einkaufsliste „Erledigt“ leerst. Übernommene Gerichte lassen sich nicht noch einmal auswählen. War es ein Versehen, tippst du rechts auf den Stand und nimmst das Gericht zurück.

Ein Tipp auf ein übernommenes Gericht öffnet das Rezept. Setzt du es dort noch einmal auf die Einkaufsliste, sind die Zutaten wieder offen, und im Kalender steht wieder „auf der Liste“.

Ändern sich die Zutaten danach im Kalender, steht beim Gericht zum Beispiel „Geändert: 3 statt 2 Zwiebeln“. Übernimmst du es dann noch einmal, kommt nur der Unterschied auf die Liste.

Nach seinem Termin bleibt ein Gericht noch drei Tage stehen, falls du es später kochst.

„für 4 Personen“ im Titel rechnet die Mengen um. Gleiche Zutaten mit gleicher Einheit werden addiert.

Eintragen kann die App selbst, siehe [Woche planen](#woche-planen), oder ein Agent, siehe [Eigenen Agenten einbinden](#eigenen-agenten-einbinden).

Steht dieselbe Zutatenliste innerhalb einer Woche in mehreren Terminen (Einkauf und Feier), zählt nur der erste.

Vorbereitungen haben einen Teller 🍽 statt des Kästchens und bringen nichts auf die Einkaufsliste. Am besten beginnt ihr Titel mit „Vorbereitung:“, zum Beispiel „Vorbereitung: Bohnen einweichen“. Auch „Salate vorbereiten“ oder „Tofu auftauen“ erkennt die App. Ist doch ein Gericht gemeint, tippst du den Termin an und ordnest ein Rezept zu.

Die Liste lässt sich **nach Gericht** oder **nach Regal** (Supermarktbereich) ordnen. Nach Gericht steht ganz oben, was du selbst eingetragen hast, auch wenn ein Gericht dasselbe braucht. Darunter kommt, was als Nächstes gekocht
wird, mit dem Tag dahinter. Ein Tipp auf diese Überschrift öffnet das Rezept. Zutaten, die mehrere Gerichte brauchen, stehen mit der Gesamtmenge unter „Für mehrere Gerichte“.

Oben wählst du den Zeitraum: 3, 7, 30 oder 90 Tage. Was später fällig ist, bleibt ausgeblendet, Überfälliges bleibt stehen. Es zählt der Tag im Kalender, auch wenn du das Rezept selbst auf die Liste setzt und das Gericht in den nächsten sieben Tagen geplant ist. Was zu keinem Termin gehört, ist immer zu sehen. „Leeren“ neben „Erledigt“ entfernt alles Abgehakte auf einmal.

## Woche planen

Im Reiter **Kalender** schlägt dir „Woche planen“ Gerichte aus deinen Rezepten vor, ohne Konto und ohne KI. Den Knopf gibt es, solange unter
**Einstellungen › Koch-Agent** „Die App selbst“ gewählt ist. Schreib, was du möchtest, oder tippe Zeitraum, Personen und Ernährung an:

| Wunsch | Zum Beispiel |
|---|---|
| Zeitraum | „7 Tage“, „nächste Woche“, „bis Sonntag“, „am Wochenende“ |
| Für alle Tage | „keto für 2“, „unter 30 Minuten“, „nur Favoriten“, „ohne Pilze“ |
| Bestimmter Tag | „Mittwoch Fisch“, „Freitag Lasagne für 6“, „Donnerstag auswärts“ |
| Irgendein Tag | „einmal Suppe“, „zweimal vegetarisch“ |
| Nachbessern | „tausche Freitag“, „Freitag lieber Fisch“, „verschiebe die Lasagne auf Samstag“, „streiche Sonntag“, „alles neu“ |
| Einkauf ohne Gericht | „Samstag Drogerie: Klopapier, Katzenfutter“ |

Nennst du ein Rezept beim Namen, kommt genau dieses. Sonst schlägt die App nur Hauptgerichte vor und keines doppelt. Was es in den letzten drei Wochen gab, kommt seltener dran, Favoriten öfter. Für „unter 30 Minuten“ muss im Rezept eine Zeit stehen.

In den Kalender kommt erst etwas, wenn du es bestätigst. Was dort schon steht, bleibt. Ändern und löschen kann die App nur, was sie selbst eingetragen und seither niemand bearbeitet hat.

Ob ein Gericht vegetarisch ist oder ohne Pilze auskommt, erkennt die App nur an den Namen der Zutaten. Bei Allergien verlass dich nicht darauf.

## Eigenen Agenten einbinden

Unter **Einstellungen › Koch-Agent** wählst du, wer Gerichte in den Kalender einträgt. Es ist immer genau einer, sonst stünde alles doppelt da.
Bei „Ein anderer Agent“ hakst du an, wohin er neue Rezepte legt, und gibst ihm die Anleitung `agent.md`: teilen, kopieren oder als Datei speichern.
Kalender und Orte hat die App darin schon eingetragen, Zugangsdaten nie. Änderst du die Einstellung, gib ihm die Anleitung neu.

- **Kalender:** Der Agent braucht Schreibrecht für den Kalender, den die App liest. Der Kalender muss auf dem Handy synchronisiert sein.
- **Cloud:** Jede verbundene Cloud lässt sich anhaken, voreingestellt sind alle. Den Zugang gibst du dem Agenten gesondert, am besten mit einem eigenen App-Passwort.
- **Ordner auf dem Handy:** für Agenten, die darauf Zugriff haben. Unter GrapheneOS gibst du ihnen mit
  [Storage Scopes](https://grapheneos.org/usage#storage-scopes) genau diesen Ordner frei.
- Ein Ort genügt: Was der Agent dort ablegt, Rezepte und Fotos, holt die App beim nächsten Abgleich und verteilt es an alle verbundenen Clouds. Von Hand aufs Handy kopieren musst du nichts.
- **Text über „Teilen“:** geht immer. Der Agent schreibt das Rezept in den Chat, du teilst den Text mit der App.

Mit der Anleitung hilft der Agent auch beim Import eigener Rezepte: aus Foto, Screenshot, handschriftlicher Notiz, Kochbuchseite, PDF, Word-Datei, Link oder ganzem Ordner. Neue Rezepte könnt ihr auch direkt beim Kochen zusammen ausarbeiten. Er fragt nach, was fehlt, und speichert erst nach deiner Freigabe. Alles, was er dafür wissen muss, steht in der Anleitung.

Die Vorlage der Anleitung: [agent.md](app/src/main/assets/agent.md)

## Alternativen

- **Zutaten mit „oder“:** Bei `50 g Parmesan oder Bergkäse` fragt die App vor dem Übernehmen, was du nimmst. Die letzte Wahl merkt sie sich. In der Zubereitung bleibt „oder“ einfach Text.
- **Mehrere Fassungen in einer Datei:** Hat ein Rezept Überschriften wie `## Variante: Pizza` und `## Variante: Focaccia`, wählst du zuerst die Fassung. Erst dann zeigt die App Zutaten und Schritte, gemischt wird nie.
  Nennt der Termin die Fassung schon, zum Beispiel „Keto-Teig Pizza“, fragt sie nicht.

## Kochen

Der Reiter **Kochen** zeigt die geplanten Gerichte und alle Rezepte. Im Kochmodus kommen erst die Zutaten zum Abhaken, dann ein
Schritt pro Seite mit den passenden Mengen. Zeitangaben wie „25 Minuten“ werden zu einem Timer in der Uhr-App, der Bildschirm
bleibt an. Die Schritte erkennt die App auch ohne Überschrift „Zubereitung“.

## Einkaufen oder schon zu Hause

Salz, Öl, Zucker, Gewürze und alles mit „schon da“ landen nicht zwischen den Einkäufen, sondern unten auf der Liste unter
**Bestimmt zu Hause**. Antippen setzt einen Posten auf die Einkaufsliste, **Alles da** blendet den Rest aus. Umgekehrt geht es
über das Menü eines Eintrags. Arbeitsschritte und Notizen zwischen den Zutaten werden übersprungen.

## Rezepte

Rezepte aus allen Quellen stehen in einer Liste: erst Keto, dann Vegan, dann alles andere, jeweils alphabetisch. Maßgeblich sind der Name
oder eine Zeile `Kategorie: Keto`. Der Einkaufswagen neben einem Rezept setzt die Zutaten auf die Liste.

Das Herz macht ein Rezept zum **Favoriten**. Liegt es noch nicht als MD-Datei vor, legt die App im Rezeptordner oder in der Bibliothek
eine ordentlich gegliederte an.

Die **Bibliothek** ist der Speicher der App. In „Keto Kochen“ liegen dort von Anfang an 32 Rezepte. Änderst du eins davon, ersetzt deine
Fassung das Original, und nach dem Löschen deiner Fassung ist es wieder da. Was du nicht brauchst, blendest du über das Menü des Rezepts aus.

### Fotos

In der Rezeptübersicht steht links ein kleines Foto vom fertigen Gericht, groß steht es über dem geöffneten Rezept. Antippen öffnet alle Fotos des Rezepts zum Wischen. Im Kochmodus stehen sie über dem Schritt, zu dem sie gehören. Ohne Foto steht in der Übersicht ein Teller.

- **Eingebaut** sind 15 Fotos zu 10 Gerichten, zum Beispiel Burger-Rolle und Brokkoli-Hähnchen. Für diese gelten immer die Fotos aus der App.
- **Eigene Fotos** legst du in den Rezeptordner auf dem Handy oder in eine verbundene Cloud: `Bilder/<Name der Rezeptdatei ohne .md>/`. „Bilder“ steht ganz oben im Ordner, auch wenn das Rezept in einem Unterordner liegt. Beispiel: `Bilder/Gemüselasagne/01-zutaten.webp`, `02-schichten.webp` und `03-fertig.webp`. Es gehen `jpg`, `jpeg`, `png` und `webp`.
- Das Foto mit „fertig“ im Namen kommt in die Übersicht, das mit „zutaten“ vor den ersten Schritt. Für die anderen sucht die App nach dem Namen den passenden Schritt. Ist er nicht eindeutig, steht das Foto nur in der Bildergalerie.
- Die App verändert keine Fotos. Beim Abgleich kopiert sie sie in deine Clouds, und wenn du ein Rezept löschst, gehen seine Fotos mit.

### Neue Rezepte

**+** im Reiter Rezepte oder „Teilen“ aus einer anderen App:

- **Foto** aus dem Kochbuch oder von eigener Handschrift
- **Screenshot** oder Bild, auch durchgescrollte und mehrere auf einmal
- **Datei**: PDF (auch eingescannt), Word, Excel, PowerPoint, OpenDocument, RTF, E-Book, E-Mail, Archiv oder der Export eines Kochbuch-Programms
- **Ordner** mit vielen Dateien auf einmal
- **Link** zu einer Rezeptseite oder kopierter Text
- selbst schreiben

Den Text erkennt die App auf dem Handy, ohne Internet. Du prüfst ihn kurz, schlecht lesbare Zeilen nennt sie dir. Danach landet das Rezept als
MD-Datei im Ordner, in der Cloud oder in beiden. Woher die Modelle stammen, steht in [ocr/README.md](ocr/README.md).

### Fotos

In der Rezeptübersicht steht links ein kleines Foto vom fertigen Gericht, groß steht es über dem geöffneten Rezept. Antippen öffnet alle Fotos des Rezepts zum Wischen. Im Kochmodus stehen sie über dem Schritt, zu dem sie gehören. Ohne Foto steht in der Übersicht ein Teller.

- **Eingebaut** sind 15 Fotos zu 10 Gerichten, zum Beispiel Burger-Rolle und Brokkoli-Hähnchen. Für diese gelten immer die Fotos aus der App.
- **Eigene Fotos** legst du in den Rezeptordner auf dem Handy oder in eine verbundene Cloud: `Bilder/<Name der Rezeptdatei ohne .md>/`. „Bilder“ steht ganz oben im Ordner, auch wenn das Rezept in einem Unterordner liegt. Beispiel: `Bilder/Gemüselasagne/01-zutaten.webp`, `02-schichten.webp` und `03-fertig.webp`. Es gehen `jpg`, `jpeg`, `png` und `webp`.
- Das Foto mit „fertig“ im Namen kommt in die Übersicht, das mit „zutaten“ vor den ersten Schritt. Für die anderen sucht die App nach dem Namen den passenden Schritt. Ist er nicht eindeutig, steht das Foto nur in der Bildergalerie.
- Die App verändert keine Fotos. Beim Abgleich kopiert sie sie in deine Clouds, und wenn du ein Rezept löschst, gehen seine Fotos mit.

### Texte von einem Agenten

Ein geteilter Text darf mehrere Gerichte enthalten:

- `Zutatenliste Nudelsalat (4 Personen):` beginnt ein Rezept
- `Dressing Nudelsalat:` und ähnliche Abschnitte gehören zum genannten Gericht
- `Einkaufsliste extra:` kommt nur auf die Einkaufsliste
- „schon da“, „vorhanden“ oder „optional“ bei einer Zutat: Sie steht nur unter „Bestimmt zu Hause“

Beispiel: [geteilter-text.txt](core/src/test/resources/geteilter-text.txt)

### Dateien aus einer Cloud-App

Unter **Einstellungen › Ordner** auf „Dateien hineinkopieren“ tippen, im Menü der Dateiauswahl zum Beispiel Google Drive öffnen und die Rezepte
markieren. Die App kopiert sie in den Rezeptordner, Google-Dokumente als PDF. Beim nächsten Mal kommen nur neue und geänderte Dateien dazu.

## Backup

**Einstellungen › Backup erstellen** sichert in eine ZIP-Datei, **Wiederherstellen** liest sie zurück. Beide Male hakst du ab, worum es geht:
eigene Rezepte samt Fotos, Einstellungen, Einkaufsliste, Favoriten. Deinstallieren löscht alles, was nur in der App liegt, ohne Rezeptordner also auch deine Rezepte und Fotos. In verbundenen Clouds bleiben sie.

## mailbox.org, Nextcloud und eigener Server

Unter **Einstellungen › Cloud** verbindest du mailbox.org, Nextcloud oder einen anderen Server mit WebDAV. Danach wählst du den Ordner mit deinen Rezepten.

- **mailbox.org:** Haupt-E-Mail-Adresse und ein Anwendungspasswort der Art „WebDAV-Client“
- **Nextcloud:** Adresse eingeben und im Browser zustimmen. Dein Passwort sieht die App nicht.
- **Eigener Server:** Adresse, Benutzername und Passwort, am besten ein App-Passwort

Mehrere Clouds dürfen gleichzeitig verbunden sein. Mit „Abgleichen“ bleiben alle auf demselben Stand. Beim ersten Mal zeigt
die App alle Dateien vorher an und löscht nichts, danach gleicht sie bei jedem Öffnen ab.

- **Es gilt, was auf dem Handy liegt:** im Rezeptordner, wenn du einen gewählt hast, sonst im Speicher der App. Die Clouds sind Kopien davon. Wählst du später einen Ordner, kopiert die App alles dorthin.
- **Neues und Geändertes** kommt von überall: Was du oder dein Agent in eine Cloud legt, holt die App aufs Handy und verteilt es an die anderen Clouds. Auch Fotos und Umbenennungen gehen mit. Kopiert werden nur eigene Rezepte und Fotos, nie die mitgelieferten.
- **Löschen** geht auf dem Handy, in der App oder im Rezeptordner. Dann verschwindet es auch in den Clouds: Nextcloud hebt es noch im Papierkorb auf, andere Server vielleicht nicht. Löschst du etwas nur in einer Cloud, stellt die App es dort wieder her. Fehlt auf dem Handy auf einmal sehr viel, fragt sie vorher nach.
- **Verschieden geändert:** Haben sich zwei Seiten geändert, bleiben beide Fassungen. Unter „Rezepte“ steht ein Hinweis, und du entscheidest.
- **Fotos:** Große kopiert die App im WLAN, mit „Jetzt abgleichen“ oder wenn du das Rezept öffnest. Fotos über 10 MB überspringt sie und nennt sie in den Einstellungen.
- **Ohne Netz** geht alles weiter, der nächste Abgleich holt es nach. Wann zuletzt abgeglichen wurde und was fehlt, steht bei jeder Cloud in den Einstellungen.
- **Trennen** beendet nur den Abgleich. Auf dem Handy und in der Cloud bleibt alles liegen.
- Gleiche Namen gelten als dasselbe Rezept (`Feta_Spinat_Muffins.pdf` = „Feta Spinat Muffins“).
- Hat sich ein Rezept in der Cloud oder im Rezeptordner geändert, während es in der App offen ist, warnt sie vor dem Speichern und überschreibt nichts ohne deine Bestätigung.
- Kopiert werden nur Rezepte, also Dateien mit Zutaten. Dateien mit „Einkaufsliste“, „Anleitung“, „Übergabe“, „Readme“, „Agent“
  oder „Muse“ im Namen gelten als Notizen. „Andere Dateien anzeigen“ blendet sie ein, über das Menü eines Rezepts lässt sich jede Datei ausblenden.
- Liegt ein Rezept als Dokument und als PDF vor, zeigt die App nur die neuere Datei.
- Unterordner liest die App in jeder Cloud zwei Ebenen tief, außer „Alte Versionen“. Dort kopiert und löscht sie nichts.

## Picnic

Anmeldung mit dem Picnic-Konto (DE, NL, FR), bei Bedarf mit SMS-Code. Angezeigt werden gespeicherte Rezepte, die Suche geht
über alle. Die App liest nur und verändert nie den Warenkorb.

Picnic ist ein unfreier Dienst ohne offizielle Schnittstelle. Die Endpunkte stammen aus [picnic-api](https://github.com/MRVDH/picnic-api) (MIT)
und können sich jederzeit ändern.

## Datenschutz

Die App sammelt nichts. Was wohin geht, wenn du etwas verbindest, steht in der [Datenschutzerklärung](app/src/main/assets/datenschutz.md) und in der App unter **Einstellungen › Datenschutz**.

## Fragen und Fehler

Schreib ein [Issue](https://github.com/Stefan-vom-Rhein/keto-kochen/issues). Dort kann jeder mitlesen, also keine Passwörter und nichts Persönliches.

## Bauen

Nötig sind JDK 17 oder 21 und das Android SDK 36.

```bash
./gradlew :core:test :app:testKetoDebugUnitTest   # Tests
./gradlew :app:assembleKetoRelease                # APK in app/build/outputs/apk/keto/release/
```

Das APK ist unsigniert. Zum Signieren gehört in diesen Ordner eine Datei `keystore.properties` mit `storeFile`, `storePassword`, `keyAlias` und `keyPassword`.
Sie und der Schlüssel stehen in `.gitignore`.

- `core/`: Parser, Zuordnung, Liste, Server- und Picnic-Client (reines Kotlin)
- `app/`: Oberfläche, Kalender, Ordnerzugriff, Texterkennung, dazu die Rezepte in `app/src/main/assets/rezepte`

Der Code kennt auch Google Drive. In dieser App ist es abgeschaltet, weil die Anmeldung eine unfreie Bibliothek von Google bräuchte.

## Lizenz

[GPL-3.0-or-later](LICENSE), auch für die mitgelieferten Rezepte und alle Bilder. App-Symbol und Titelbild zeichnet [fastlane/zeichnen.py](fastlane/zeichnen.py) ohne fremde Vorlage. Verwendete Bibliotheken und Modelle: [lizenzen.txt](app/src/main/assets/lizenzen.txt)
