package de.stretch.einkaufsliste

/** „Keto Kochen“ für F-Droid: mitgelieferte Rezepte und nur freie Bibliotheken, deshalb kein Google Drive. */
object Edition {
    val drive: DriveAccess? = null
    const val OWN_PROJECT = false
    /** Sucht im Rezeptordner nach doppelten Dateien und alten Namen, nur in „Einkaufsliste“ */
    const val TIDY = false
}
