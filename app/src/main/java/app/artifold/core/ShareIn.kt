package app.artifold.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.BufferedSource
import java.util.Base64
import java.util.UUID
import kotlin.math.roundToInt

@Serializable
data class LiveRecord(val coll: String, val id: String, val data: JsonObject? = null, val deleted: Boolean = false)

@Serializable
data class LiveHello(val liveToken: String? = null, val snapshot: List<LiveRecord> = emptyList())

object LiveBoard {
    private const val MAX_HELLO_CHARS = 8L * 1024 * 1024
    private const val GAP = 40.0
    private const val DEFAULT_W = 160.0
    private const val STICKY = 160
    private const val MAX_IMAGE_W = 480

    fun streamUrl(frameUrl: String): HttpUrl = frameUrl.toHttpUrl().newBuilder()
        .removePathSegment(frameUrl.toHttpUrl().pathSize - 1).addPathSegments("_live/stream").build()

    fun opsUrl(frameUrl: String, liveToken: String): HttpUrl {
        val u = frameUrl.toHttpUrl()
        return u.newBuilder().removePathSegment(u.pathSize - 1).removePathSegment(u.pathSize - 2)
            .addPathSegment(liveToken).addPathSegments("_live/ops").build()
    }

    fun readHello(src: BufferedSource): LiveHello {
        var event = ""
        while (true) {
            val line = src.readUtf8LineStrict(MAX_HELLO_CHARS)
            when {
                line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                line.startsWith("data:") && event == "hello" ->
                    return ApiClient.json.decodeFromString(line.removePrefix("data:").trim())
            }
        }
    }

    fun placement(snapshot: List<LiveRecord>): Pair<Double, Double> {
        val boxes = snapshot.filter { it.coll == "elements" && !it.deleted }.mapNotNull { r ->
            val d = r.data ?: return@mapNotNull null
            val x = d.num("x") ?: return@mapNotNull null
            val y = d.num("y") ?: return@mapNotNull null
            Triple(x, y, x + (d.num("w") ?: DEFAULT_W))
        }
        if (boxes.isEmpty()) return 0.0 to 0.0
        return boxes.maxOf { it.third } + GAP to boxes.minOf { it.second }
    }

    private fun JsonObject.num(k: String) = (get(k) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

    fun newId() = "share:" + UUID.randomUUID().toString().replace("-", "").take(16)

    fun sticky(text: String, x: Double, y: Double) = JsonObject(
        mapOf(
            "type" to JsonPrimitive("shape"), "kind" to JsonPrimitive("rounded"), "color" to JsonPrimitive("yellow"),
            "x" to JsonPrimitive(x), "y" to JsonPrimitive(y), "w" to JsonPrimitive(STICKY), "h" to JsonPrimitive(STICKY),
            "text" to JsonPrimitive(text),
        ),
    )

    fun image(src: String, width: Int, height: Int, x: Double, y: Double): JsonObject {
        val w = minOf(width, MAX_IMAGE_W)
        val h = (height.toDouble() * w / width).roundToInt()
        return JsonObject(
            mapOf(
                "type" to JsonPrimitive("image"), "x" to JsonPrimitive(x), "y" to JsonPrimitive(y),
                "w" to JsonPrimitive(w), "h" to JsonPrimitive(h), "src" to JsonPrimitive(src),
            ),
        )
    }

    fun opsBody(id: String, data: JsonObject): String = JsonObject(
        mapOf(
            "ops" to JsonArray(
                listOf<JsonElement>(
                    JsonObject(mapOf("op" to JsonPrimitive("set"), "coll" to JsonPrimitive("elements"), "id" to JsonPrimitive(id), "data" to data)),
                ),
            ),
            "client_batch_id" to JsonPrimitive(UUID.randomUUID().toString()),
        ),
    ).toString()
}

const val MAX_IMAGE_DATA_URL = 200 * 1024 - 1024
private const val JPEG_PREFIX = "data:image/jpeg;base64,"
private const val MAX_SIDE = 1600
private const val MIN_SIDE = 64
private val QUALITIES = listOf(85, 70, 55, 40)

class FittedImage(val bytes: ByteArray, val width: Int, val height: Int)

fun dataUrl(jpeg: ByteArray) = JPEG_PREFIX + Base64.getEncoder().encodeToString(jpeg)

private fun dataUrlLength(bytes: Int) = JPEG_PREFIX.length + (bytes + 2) / 3 * 4

fun fitJpeg(width: Int, height: Int, encode: (w: Int, h: Int, quality: Int) -> ByteArray): FittedImage? {
    var scale = minOf(1.0, MAX_SIDE.toDouble() / maxOf(width, height))
    while (maxOf(width, height) * scale >= MIN_SIDE) {
        val w = maxOf(1, (width * scale).roundToInt())
        val h = maxOf(1, (height * scale).roundToInt())
        for (q in QUALITIES) {
            val bytes = encode(w, h, q)
            if (dataUrlLength(bytes.size) <= MAX_IMAGE_DATA_URL) return FittedImage(bytes, w, h)
        }
        scale /= 2
    }
    return null
}

private const val MAX_TITLE = 80

fun textPage(text: String): Pair<String, UploadFile> {
    val title = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(MAX_TITLE) ?: "Shared note"
    val html = "<!doctype html><html lang=\"vi\"><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>${escapeHtml(title)}</title>" +
        "<body style=\"margin:24px;font:16px/1.6 system-ui,sans-serif;white-space:pre-wrap;overflow-wrap:anywhere\">" +
        escapeHtml(text.trim()) + "</body></html>"
    return title to UploadFile("index.html", html.toByteArray())
}

private fun escapeHtml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

fun acceptsSharedStream(scheme: String?, authority: String?, ownPackage: String) =
    scheme == "content" && authority != null && authority != "$ownPackage.files"
