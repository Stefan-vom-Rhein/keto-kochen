package de.stretch.einkaufsliste.core

/** Datei in einem Speicher im Netz; [version] ändert sich dort mit jedem Speichern, falls der Speicher so etwas kennt. */
data class CloudFile(val id: String, val name: String, val mime: String = GoogleDocs.DOC, val modified: Long = 0, val version: String = "") {
    val isDoc get() = mime == GoogleDocs.DOC
    /** Hat [other], dieselbe Datei zu einer anderen Zeit gelesen, noch denselben Stand? */
    fun isSame(other: CloudFile?) = other != null && if (version.isNotEmpty()) version == other.version else modified == other.modified
}

/** Speicher im Netz, in dem Rezepte liegen: Google Drive oder ein eigener Server. */
interface Cloud {
    /** Alle lesbaren Rezeptdateien eines Ordners und seiner Unterordner */
    fun documents(folder: String): List<CloudFile>
    /** Inhalt einer Datei; Google-Dokumente werden in das Format [extension] umgewandelt. */
    fun download(file: CloudFile, extension: String = "pdf"): ByteArray
    fun uploadNew(name: String, mime: String, bytes: ByteArray, folder: String): CloudFile
    /** Ersetzt die Datei nur, wenn sie dort noch den Stand von [file] hat, sonst [HttpException] 412. */
    fun uploadTo(file: CloudFile, mime: String, bytes: ByteArray): CloudFile
    /** Der Stand, den die Datei dort jetzt hat; null, wenn es sie nicht mehr gibt */
    fun current(file: CloudFile): CloudFile?
    fun trash(file: CloudFile)
}
