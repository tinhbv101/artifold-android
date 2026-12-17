package app.artifold

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import app.artifold.ui.ArtifoldTheme
import app.artifold.ui.Root
import app.artifold.ui.ThemeMode

class MainActivity : ComponentActivity() {
    private lateinit var model: AppModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = (application as ArtifoldApplication).model(BuildConfig.DEBUG && intent.getBooleanExtra("mock", false))
        if (savedInstanceState == null) handle(intent)
        setContent {
            val dark = when (model.theme) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            DisposableEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(bars, bars)
                onDispose {}
            }
            ArtifoldTheme(model.theme) { Root(model) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(model::handleRedirect)
        // A tapped push carries its data as extras; reopening from Recents must not replay it.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            intent.getStringExtra("page_id")?.let { model.openFromPush(it, intent.getStringExtra("ref")) }
        }
    }
}
