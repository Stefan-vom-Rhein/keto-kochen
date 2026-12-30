package de.stretch.einkaufsliste.core

/** Datei in einem Speicher im Netz; [version] ändert sich dort mit jedem Speichern, falls der Speicher so etwas kennt. */
data class CloudFile(val id: String, val name: String, val mime: String = GoogleDocs.DOC, val modified: Long = 0, val version: String = "") {
    val isDoc get() = mime == GoogleDocs.DOC
}

/** Speicher im Netz, in dem Rezepte liegen: Google Drive oder ein eigener Server. */
interface Cloud {
    /** Alle lesbaren Rezeptdateien eines Ordners und seiner Unterordner */
    fun documents(folder: String): List<CloudFile>
    /** Inhalt einer Datei; Google-Dokumente werden in das Format [extension] umgewandelt. */
    fun download(file: CloudFile, extension: String = "pdf"): ByteArray
    fun uploadNew(name: String, mime: String, bytes: ByteArray, folder: String): CloudFile
    fun uploadTo(file: CloudFile, mime: String, bytes: ByteArray): CloudFile
    fun trash(file: CloudFile)
}
