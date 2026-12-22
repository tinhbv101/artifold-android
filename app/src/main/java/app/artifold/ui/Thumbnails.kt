package app.artifold.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DesignServices
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.ViewKanban
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.artifold.core.ApiClient
import app.artifold.core.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** Page snapshots keyed by `id@version@rev`, in memory and in the cache dir. */
object ThumbnailCache {
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // New folder so snapshots cached by the old WebView renderer are never shown.
    private fun file(ctx: Context, key: String) = File(File(ctx.cacheDir, "server-thumbs"), key.replace('/', '_') + ".jpg")

    fun get(ctx: Context, key: String): Bitmap? = memory.get(key) ?: file(ctx, key).takeIf { it.exists() }
        ?.let { BitmapFactory.decodeFile(it.path) }?.also { memory.put(key, it) }

    fun put(ctx: Context, key: String, bmp: Bitmap) {
        memory.put(key, bmp)
        runCatching {
            file(ctx, key).apply { parentFile?.mkdirs() }.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        }
    }

    fun clear(ctx: Context) {
        memory.evictAll()
        File(ctx.cacheDir, "server-thumbs").deleteRecursively()
    }
}

private val downloads = Semaphore(4)

/** Cached thumbnail for the page's version and rev, else the server-rendered image; null (and not cached) on any failure. */
suspend fun loadThumbnail(ctx: Context, api: ApiClient, page: Page): Bitmap? {
    val key = page.thumbKey
    withContext(Dispatchers.IO) { ThumbnailCache.get(ctx, key) }?.let { return it }
    val url = page.thumbUrl ?: return null
    val bytes = downloads.withPermit { api.thumbnail(url) } ?: return null
    return withContext(Dispatchers.Default) { decode(bytes) }
        ?.also { withContext(Dispatchers.IO) { ThumbnailCache.put(ctx, key, it) } }
}

private fun decode(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 480) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
fun Thumbnail(page: Page, api: ApiClient, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, page.thumbKey, page.thumbUrl) { value = loadThumbnail(ctx, api, page) }
    Box(
        modifier.fillMaxWidth().aspectRatio(4f / 3f).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(4f / 3f), contentScale = ContentScale.Crop)
        } else {
            thumbIcon(page)?.let { Icon(it, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Placeholder icon when the page has no thumbnail URL; null while an image is expected. */
internal fun thumbIcon(page: Page): ImageVector? = if (page.thumbUrl != null) null else when {
    page.deletedAt != null -> Icons.Outlined.Delete
    page.kind == "board" -> Icons.Outlined.Draw
    page.kind == "sheet" -> Icons.Outlined.TableChart
    page.kind == "design" -> Icons.Outlined.DesignServices
    page.kind == "doc" -> Icons.Outlined.Description
    page.kind == "tasks" -> Icons.Outlined.ViewKanban
    page.kind == "form" -> Icons.AutoMirrored.Outlined.ListAlt
    page.kind == "dashboard" -> Icons.Outlined.Dashboard
    page.kind == "db" -> Icons.Outlined.Storage
    else -> Icons.AutoMirrored.Outlined.Article
}
