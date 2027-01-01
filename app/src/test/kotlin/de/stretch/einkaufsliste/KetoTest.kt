package de.stretch.einkaufsliste

import android.app.Application
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Was „Keto Kochen“ für F-Droid ausmacht: ausschließlich freie Bibliotheken und deshalb kein Google Drive. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KetoTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test fun nurFreieBibliotheken() {
        for (name in listOf("com.google.android.gms.common.api.Api", "com.google.android.gms.auth.api.identity.Identity", "com.google.mlkit.common.MlKit"))
            assertTrue(name, runCatching { Class.forName(name) }.isFailure)
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.filter { it.startsWith("android.") || it.startsWith("com.") }
        assertEquals(setOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE", "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR", "com.android.alarm.permission.SET_ALARM"), permissions.toSet())
        assertEquals("Keto Kochen", app.getString(R.string.app_name))
        assertEquals(listOf(Source.LIBRARY, Source.LOCAL, Source.MAILBOX, Source.NEXTCLOUD, Source.SERVER, Source.PICNIC), sources)
        // Die Lizenzen verlangen ihren vollen Text.
        fun text(file: String) = app.assets.open(file).use { it.readBytes().decodeToString() }
        assertFalse("lizenzen-google.txt" in app.assets.list("")!!)
        assertTrue(text("datenschutz.md").startsWith("# Datenschutzerklärung für „Keto Kochen“"))
        for (part in listOf("PP-OCRv6", "MIT License", "TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION", "GNU GENERAL PUBLIC LICENSE", "END OF TERMS AND CONDITIONS")) assertTrue(part, part in text("lizenzen.txt"))
    }
}
