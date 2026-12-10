package app.artifold.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.util.Base64
import java.util.UUID

/** Largest file the app saves from a page download or an export. */
const val MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024
const val MAX_BASE64_CHARS = (MAX_DOWNLOAD_BYTES + 2) / 3 * 4
const val TOO_LARGE = "This file is larger than ${MAX_DOWNLOAD_BYTES / 1024 / 1024} MB."

fun tooLarge(maxBytes: Int) = if (maxBytes == MAX_DOWNLOAD_BYTES) TOO_LARGE else "This file is larger than ${maxBytes / 1024 / 1024} MB."

/** Largest file the app saves from a page-menu export (.xlsx, PDF, PNG). */
const val MAX_EXPORT_BYTES = 50 * 1024 * 1024

/** Base64 characters per chunk read from a page; a multiple of 4 so each chunk decodes on its own. */
const val DOWNLOAD_CHUNK = 1 shl 20

private const val MAX_NAME_BYTES = 120

/** A plain file name (no folders) for the cache dir, with an extension from [mime] when it has none. */
fun safeFileName(name: String?, mime: String?): String {
    val base = name.orEmpty().substringAfterLast('/').replace(Regex("""[\\:*?"<>|\u0000-\u001f]"""), "_").trim()
    val ext = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        "text/html" -> "html"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/pdf" -> "pdf"
        "image/png" -> "png"
        else -> null
    }
    val stem = base.takeUnless { it.isEmpty() || it.all { c -> c == '.' } } ?: "download"
    return fitUtf8(if (ext != null && '.' !in stem) "$stem.$ext" else stem)
}

/** A page title as an export file name; '/' in a title is text, not a folder. */
fun exportFileName(title: String, ext: String = "xlsx") = safeFileName(title.replace('/', '-').ifBlank { "download" } + ".$ext", null)

/** The name in a Content-Disposition header: RFC 5987 `filename*` first, then the ASCII `filename`; unsanitized. */
fun dispositionFileName(header: String?): String? {
    if (header == null) return null
    Regex("""filename\*\s*=\s*UTF-8'[^']*'([^;\s]+)""", RegexOption.IGNORE_CASE).find(header)?.let { m ->
        // RFC 5987 has no '+' for space, so keep a literal '+' through URLDecoder.
        runCatching { URLDecoder.decode(m.groupValues[1].replace("+", "%2B"), "UTF-8") }.getOrNull()?.let { return it }
    }
    return Regex("""filename\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
}

/** Cuts the name to [MAX_NAME_BYTES] UTF-8 bytes on a code point boundary, keeping a short extension. */
private fun fitUtf8(name: String): String {
    if (name.toByteArray().size <= MAX_NAME_BYTES) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 && name.length - it <= 16 } ?: name.length
    val ext = name.substring(dot)
    val budget = MAX_NAME_BYTES - ext.toByteArray().size
    val out = StringBuilder()
    var used = 0
    var i = 0
    while (i < dot) {
        val cp = name.codePointAt(i)
        val n = String(Character.toChars(cp)).toByteArray().size
        if (used + n > budget) break
        out.appendCodePoint(cp)
        used += n
        i += Character.charCount(cp)
    }
    return out.append(ext).toString()
}

/** Decodes a page's base64 chunk by chunk; the page controls the chunks, so every size is checked here. */
class Base64Collector {
    private val out = ByteArrayOutputStream()
    private var chars = 0L

    fun add(chunk: String) {
        require(chunk.length <= DOWNLOAD_CHUNK) { "Chunk too long." }
        chars += chunk.length
        require(chars <= MAX_BASE64_CHARS) { TOO_LARGE }
        out.write(Base64.getDecoder().decode(chunk))
    }

    fun bytes(): ByteArray = out.toByteArray()
}

/** A new empty folder under [root] for one share; older ones go first so the cache does not grow. */
fun freshDir(root: File): File {
    root.listFiles()?.forEach { it.deleteRecursively() }
    return File(root, UUID.randomUUID().toString()).apply { mkdirs() }
}

/**
 * Wraps a page expression so only a primitive string of at most [max] chars (or null) crosses into the app;
 * `typeof`, `===` and a primitive's length cannot be patched by the page, unlike slice or JSON.stringify.
 */
fun boundedJs(expr: String, max: Int) =
    "(() => { try { const c = ($expr); " +
        "return c === null ? null : typeof c === 'string' && c.length <= $max ? c : false; } catch (e) { return false; } })()"

/** One page download at a time, and none for [cooldownMs] after one ends, so a script clicking in a loop cannot flood share sheets. */
class DownloadGate(private val cooldownMs: Long = 3_000, private val now: () -> Long = System::currentTimeMillis) {
    private var busy = false
    private var until = 0L

    @Synchronized fun tryStart(): Boolean {
        if (busy || now() < until) return false
        busy = true
        return true
    }

    @Synchronized fun finish() {
        busy = false
        until = now() + cooldownMs
    }
}

/** Phone in landscape: too short for the app's bars around page content. */
fun isCompactHeight(screenHeightDp: Int) = screenHeightDp < 480

/** Like the web: only plain pages swap in a fresh signed URL; live pages keep their stream on a live token. */
fun needsFreshFrame(kind: String?, elapsedMs: Long, refreshAfterMs: Long) = kind == null && elapsedMs > refreshAfterMs
