package app.artifold

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.IntentCompat
import app.artifold.core.acceptsSharedStream
import app.artifold.ui.ArtifoldTheme
import app.artifold.ui.ShareScreen
import app.artifold.ui.Shared

class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = (application as ArtifoldApplication).model(false)
        val shared = shared(intent)
        setContent {
            ArtifoldTheme(model.theme) {
                ShareScreen(model, shared, onOpenApp = {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                }, onDone = ::finish)
            }
        }
    }

    private fun shared(intent: Intent): Shared? {
        if (intent.action != Intent.ACTION_SEND) return null
        val type = intent.type.orEmpty()
        if (type.startsWith("image/")) {
            val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return null
            return if (acceptsSharedStream(uri.scheme, uri.authority, packageName)) Shared.Image(uri) else null
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() } ?: return null
        return Shared.Text(text)
    }
}
