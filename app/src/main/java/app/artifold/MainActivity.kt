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
import app.artifold.ui.ThumbnailRenderer

class MainActivity : ComponentActivity() {
    private lateinit var model: AppModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = (application as ArtifoldApplication).model(BuildConfig.DEBUG && intent.getBooleanExtra("mock", false))
        if (savedInstanceState == null) handle(intent)
        ThumbnailRenderer.attach(this)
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

    override fun onDestroy() {
        ThumbnailRenderer.detach(this)
        super.onDestroy()
    }

    private fun handle(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(model::handleRedirect)
    }
}
