package de.stretch.einkaufsliste.core

/**
 * Datei in einem Speicher im Netz; [version] ändert sich dort mit jedem Speichern, falls der Speicher so etwas kennt.
 * [path]: Unterordner ab dem gewählten Ordner, [size]: 0, wenn unbekannt, [preview]: Adresse eines kleinen Vorschaubilds, falls der Speicher eines nennt
 */
data class CloudFile(
    val id: String, val name: String, val mime: String = GoogleDocs.DOC, val modified: Long = 0, val version: String = "",
    val path: String = "", val size: Long = 0, val preview: String = "",
) {
    val isDoc get() = mime == GoogleDocs.DOC
    val isPicture get() = Sync.isPicture(path, name)
    /** Hat [other], dieselbe Datei zu einer anderen Zeit gelesen, noch denselben Stand? */
    fun isSame(other: CloudFile?) = other != null && if (version.isNotEmpty()) version == other.version else modified == other.modified
}

/** Speicher im Netz, in dem Rezepte liegen: Google Drive oder ein eigener Server. */
interface Cloud {
    /** Alle lesbaren Rezeptdateien eines Ordners und seiner Unterordner, dazu die Fotos unter „Bilder“ */
    fun files(folder: String): List<CloudFile>
    /** Inhalt einer Datei; Google-Dokumente werden in das Format [extension] umgewandelt. */
    fun download(file: CloudFile, extension: String = "pdf"): ByteArray
    fun uploadNew(name: String, mime: String, bytes: ByteArray, folder: String): CloudFile
    /** Ersetzt die Datei nur, wenn sie dort noch den Stand von [file] hat, sonst [HttpException] 412. */
    fun uploadTo(file: CloudFile, mime: String, bytes: ByteArray): CloudFile
    /** Der Stand, den die Datei dort jetzt hat; null, wenn es sie nicht mehr gibt */
    fun current(file: CloudFile): CloudFile?
    fun trash(file: CloudFile)
    /** Kennung des Unterordners [path] in [root]; er wird angelegt, falls es ihn nicht gibt. */
    fun subfolder(root: String, path: String): String
    /** Ersetzt nie eine vorhandene Datei. */
    fun rename(file: CloudFile, name: String): CloudFile
    /** Benennt den Unterordner [path] in [root] um. False, wenn es ihn nicht gibt oder der neue Name schon vergeben ist. */
    fun renameFolder(root: String, path: String, name: String): Boolean
    /** Ein kleines Vorschaubild, falls der Speicher eines anbietet */
    fun preview(file: CloudFile): ByteArray? = null
}
