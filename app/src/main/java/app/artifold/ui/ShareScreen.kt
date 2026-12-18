package app.artifold.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.artifold.AppModel
import app.artifold.core.LiveBoard
import app.artifold.core.Page
import app.artifold.core.PageFilter
import app.artifold.core.PageTab
import app.artifold.core.dataUrl
import app.artifold.core.fitJpeg
import app.artifold.core.textPage
import app.artifold.widget.PinsWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

sealed interface Shared {
    data class Text(val text: String) : Shared
    data class Image(val uri: Uri) : Shared
}

@Composable
fun ShareScreen(model: AppModel, shared: Shared?, onOpenApp: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var boards by remember { mutableStateOf<List<Page>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(model.user) {
        if (model.user != null) error = attempt {
            boards = model.api.pageList(PageFilter(PageTab.All, kind = "board")).pages.filter { it.canEdit }
        }
    }

    fun send(label: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            error = attempt(block)
            busy = false
            if (error == null) {
                Toast.makeText(ctx, "Sent to $label", Toast.LENGTH_SHORT).show()
                onDone()
            }
        }
    }

    Scaffold(topBar = { PaperTopBar("Send to Artifold", onBack = onDone) }) { inner ->
        Box(Modifier.padding(inner).fillMaxSize()) {
            when {
                model.starting -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                shared == null -> Message("Couldn't read what was shared.", "Close", onDone)
                model.user == null -> Message("Sign in to Artifold first to share into a page.", "Open Artifold", onOpenApp)
                else -> Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        when (shared) {
                            is Shared.Text -> shared.text
                            is Shared.Image -> "1 image"
                        },
                        maxLines = 4, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (shared is Shared.Text) {
                        OutlinedButton({
                            send("a new page") {
                                val (title, file) = textPage(shared.text)
                                model.api.createPage(title, listOf(file))
                            }
                        }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Create a new page") }
                    }
                    ErrorText(error)
                    Text(
                        if (shared is Shared.Text) "Or add a sticky to a whiteboard" else "Add the image to a whiteboard",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    val list = boards
                    when {
                        list == null && error == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                        list != null && list.isEmpty() -> Text("You have no whiteboards you can edit.")
                        list != null -> LazyColumn {
                            items(list, key = { it.id }) { board ->
                                BoardRow(board, enabled = !busy) {
                                    send(board.title) {
                                        when (shared) {
                                            is Shared.Text -> model.api.addToBoard(board.id) { x, y -> LiveBoard.sticky(shared.text.trim(), x, y) }
                                            is Shared.Image -> {
                                                val img = boardImage(ctx, shared.uri)
                                                model.api.addToBoard(board.id) { x, y -> LiveBoard.image(img.src, img.width, img.height, x, y) }
                                            }
                                        }
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoardRow(board: Page, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick, Modifier.fillMaxWidth(), enabled = enabled) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(PinsWidget.icon(board.kind)), null, Modifier.size(20.dp))
            Text(board.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Message(text: String, action: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        Button(onClick, Modifier.padding(top = 16.dp)) { Text(action) }
    }
}

private class BoardImage(val src: String, val width: Int, val height: Int)

private const val DECODE_SIDE = 3200

private suspend fun boardImage(ctx: Context, uri: Uri): BoardImage = withContext(Dispatchers.Default) {
    val bmp = withContext(Dispatchers.IO) { decode(ctx, uri) } ?: error("Couldn't read the image.")
    val fit = fitJpeg(bmp.width, bmp.height) { w, h, q ->
        val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
        val opaque = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(scaled, 0f, 0f, null) }
        }
        ByteArrayOutputStream().also { opaque.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
    } ?: error("The image is too large for a board.")
    BoardImage(dataUrl(fit.bytes), fit.width, fit.height)
}

private fun decode(ctx: Context, uri: Uri): Bitmap? {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
            val side = maxOf(info.size.width, info.size.height)
            if (side > DECODE_SIDE) {
                decoder.setTargetSize(info.size.width * DECODE_SIDE / side, info.size.height * DECODE_SIDE / side)
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DECODE_SIDE) sample *= 2
    return ctx.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
