package de.stretch.einkaufsliste

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import de.stretch.einkaufsliste.core.GoogleDocs
import java.io.IOException

/** Zugang zu Google Drive; in dieser App gibt es ihn nicht, siehe [Edition]. */
interface DriveAccess {
    /** [ask] zeigt einen Zustimmungsdialog und liefert dessen Antwort; ohne [ask] wird nicht nachgefragt. */
    suspend fun open(app: Application, ask: (suspend (PendingIntent) -> Intent?)?): GoogleDocs
}

/** Google hat die Anmeldung abgelehnt; [code] steht so auch in der Anleitung. */
class LoginException(val code: Int, val reason: String?) : IOException("Google-Anmeldung fehlgeschlagen (Code $code).") {
    companion object {
        /** Google-Play-Dienste fehlen, sind veraltet oder abgeschaltet. */
        val NO_SERVICES = setOf(1, 2, 3, 9, 17)
    }
}
