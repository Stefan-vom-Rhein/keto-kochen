package de.stretch.einkaufsliste

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private val consent = registerForActivityResult(StartIntentSenderForResult()) {
        model.onConsent(it.data)
    }

    /** Text, Link, Bild oder Datei, aus einer anderen App geteilt. */
    private fun readShared(intent: Intent) {
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val files = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }.filter { it.scheme == ContentResolver.SCHEME_CONTENT }
        // Zu einer Seite schicken manche Browser noch ein Vorschaubild mit.
        if (text != null && (files.isEmpty() || intent.type?.startsWith("text/") == true)) model.readText(text)
        else if (files.isNotEmpty()) model.read(files)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShared(intent)
    }

    override fun onStart() {
        super.onStart()
        model.onStart()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Aus der Übersicht zuletzt benutzter Apps kommt eine längst erledigte Freigabe noch einmal an.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) readShared(intent)
        // Vor der Oberfläche anlegen, denn das Modell lädt sofort im Hintergrund los.
        val model = model
        setContent {
            AppTheme { AppScreen(model) }
            LaunchedEffect(model.consent) {
                model.consent?.let {
                    model.consent = null
                    consent.launch(IntentSenderRequest.Builder(it.intentSender).build())
                }
            }
        }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> LocalContext.current.let { if (dark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }
        dark -> darkColorScheme(primary = Color(0xFF9CD49F), secondary = Color(0xFFB8CCB6))
        else -> lightColorScheme(primary = Color(0xFF2E6B3A), secondary = Color(0xFF506350))
    }
    MaterialTheme(colorScheme = colors, content = content)
}
