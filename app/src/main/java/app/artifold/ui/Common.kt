package app.artifold.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import app.artifold.core.ConfirmNeededException
import app.artifold.core.MAX_DOWNLOAD_BYTES
import app.artifold.core.freshDir
import app.artifold.core.tooLarge
import app.artifold.core.UnauthorizedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaperTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

/** Runs an API call and returns its error message, or null; a 401 already sends the app to sign-in. */
suspend fun attempt(block: suspend () -> Unit): String? = try {
    block(); null
} catch (e: CancellationException) {
    throw e
} catch (_: UnauthorizedException) {
    null
} catch (e: Exception) {
    e.message ?: "Something went wrong."
}

fun relative(t: Instant): String {
    val d = Duration.between(t, Instant.now())
    return when {
        d.toMinutes() < 1 -> "just now"
        d.toMinutes() < 60 -> "${d.toMinutes()} min ago"
        d.toHours() < 24 -> "${d.toHours()} h ago"
        d.toDays() < 7 -> "${d.toDays()} d ago"
        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(t)
    }
}

fun dateTime(t: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(t)

/** Copies [text], flagged sensitive so it stays out of clipboard previews (API keys, public links). */
fun copy(ctx: Context, label: String, text: String) {
    val clip = ClipData.newPlainText(label, text).apply {
        description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    }
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/** Saves [bytes] in a fresh folder under cacheDir/exports and opens the share sheet for the file. */
suspend fun shareFile(ctx: Context, name: String, mime: String?, bytes: ByteArray, max: Int = MAX_DOWNLOAD_BYTES) {
    require(bytes.size <= max) { tooLarge(max) }
    val file = withContext(Dispatchers.IO) {
        File(freshDir(File(ctx.cacheDir, "exports")), name).apply { writeBytes(bytes) }
    }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mime?.substringBefore(';')?.trim()?.ifEmpty { null } ?: "application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(name, uri) }
    ctx.startActivity(Intent.createChooser(send, name))
}

fun openInBrowser(ctx: Context, url: HttpUrl) = try {
    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(ctx, Uri.parse(url.toString()))
} catch (_: ActivityNotFoundException) {
    Toast.makeText(ctx, "No browser is installed.", Toast.LENGTH_SHORT).show()
}

fun shareText(ctx: Context, subject: String, text: String) = ctx.startActivity(
    Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text),
        null,
    ),
)

@Composable
fun ConfirmDialog(title: String, action: String, asked: ConfirmNeededException, onDismiss: () -> Unit, onConfirm: (String) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(asked.message.orEmpty()) },
    confirmButton = { TextButton({ onConfirm(asked.confirm) }) { Text(action) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)

@Composable
fun ErrorText(error: String?, modifier: Modifier = Modifier) {
    if (error != null) Text(error, modifier, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}
