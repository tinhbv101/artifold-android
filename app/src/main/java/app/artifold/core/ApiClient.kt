package app.artifold.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class UnauthorizedException : Exception("Your session has ended. Please sign in again.")
class ApiException(val status: Int, message: String) : Exception(message)

open class ConfirmNeededException(message: String, val confirm: String) : Exception(message)

class AccessGrowsException(users: Int, pages: Int, confirm: String) : ConfirmNeededException(
    "Restoring gives $users ${if (users == 1) "person" else "people"} new or higher access, on $pages ${if (pages == 1) "page" else "pages"}.",
    confirm,
)

/** Client for `/api/v1`. Auth is the bearer token only; OkHttp keeps no cookies by default. */
class ApiClient(
    val baseUrl: HttpUrl,
    val tokens: TokenStore,
    private val http: OkHttpClient = OkHttpClient(),
    /** Called after a 401 has cleared the stored token. */
    private val onUnauthorized: () -> Unit = {},
) {
    private val jsonType = "application/json".toMediaType()

    val securityUrl: HttpUrl get() = baseUrl.newBuilder().addPathSegments("settings/passkeys").build()

    // A server render takes up to 30 s; shares the connection pool with [http].
    private val exportHttp by lazy { http.newBuilder().readTimeout(EXPORT_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS).build() }

    suspend fun send(
        method: String,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        body: RequestBody? = null,
    ): String {
        val url = baseUrl.newBuilder().addPathSegments("api/v1").apply {
            path.forEach { addPathSegment(it) }
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        return request(method, url, body).decodeToString()
    }

    /** GETs an absolute URL the server handed out (e.g. `export_url`); the token never leaves the API origin. */
    suspend fun download(url: String): ByteArray {
        val u = url.toHttpUrlOrNull()
        require(u != null && u.scheme == baseUrl.scheme && u.host == baseUrl.host && u.port == baseUrl.port) { "Unexpected download address." }
        return request("GET", u, null)
    }

    /** `GET /pages/{id}/export.{pdf|png}`; [ExportFile.name] is the server's Content-Disposition name. */
    suspend fun export(id: String, format: String, max: Int = MAX_EXPORT_BYTES): ExportFile {
        val mime = requireNotNull(EXPORT_MIME[format]) { "Unsupported export format." }
        val url = baseUrl.newBuilder().addPathSegments("api/v1/pages").addPathSegment(id).addPathSegment("export.$format").build()
        val (bytes, headers) = fetch("GET", url, null, exportHttp, max)
        return ExportFile(dispositionFileName(headers["Content-Disposition"]), mime, bytes)
    }

    /** GETs a signed thumbnail URL with no credentials; null on any failure so the caller retries on a later load. */
    suspend fun thumbnail(url: String): ByteArray? {
        val u = url.toHttpUrlOrNull() ?: return null
        val req = Request.Builder().url(u).build()
        return try {
            // Closing an unread HTTP/2 body writes to the socket, so close it off the main thread too.
            withContext(Dispatchers.IO) {
                http.newCall(req).await().use { resp ->
                    val src = resp.body.source()
                    // Ask for one byte past the cap so an oversized body is detected without reading it all.
                    if (resp.code != 200 || src.request(THUMB_MAX_BYTES + 1L)) null else src.readByteArray()
                }
            }
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun request(method: String, url: HttpUrl, body: RequestBody?): ByteArray = fetch(method, url, body, http).first

    private suspend fun fetch(method: String, url: HttpUrl, body: RequestBody?, client: OkHttpClient, max: Int? = null): Pair<ByteArray, Headers> {
        val used = tokens.token
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .apply { if (used != null) header("Authorization", "Bearer $used") }
            .method(method, body ?: if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody() else null)
            .build()
        client.newCall(req).await().use { resp ->
            val bytes = withContext(Dispatchers.IO) {
                val src = resp.body.source()
                // Ask for one byte past the cap so an oversized body fails without being read into memory.
                if (max != null) require(!src.request(max + 1L)) { tooLarge(max) }
                src.readByteArray()
            }
            if (resp.code == 401) {
                // A late 401 for an old token must not end a session started since.
                if (tokens.token == used) {
                    tokens.token = null
                    onUnauthorized()
                }
                throw UnauthorizedException()
            }
            if (!resp.isSuccessful) {
                if (resp.code == 409) {
                    runCatching { json.decodeFromString<AudienceR>(bytes.decodeToString()) }.getOrNull()
                        ?.let { throw AccessGrowsException(it.users, it.pages, it.confirm) }
                    runCatching { json.decodeFromString<ConfirmR>(bytes.decodeToString()) }.getOrNull()
                        ?.let { throw ConfirmNeededException(it.error, it.confirm) }
                }
                val msg = runCatching { json.decodeFromString<JsonObject>(bytes.decodeToString())["error"]?.jsonPrimitive?.content }.getOrNull()
                throw ApiException(resp.code, msg ?: "Request failed (${resp.code})")
            }
            return bytes to resp.headers
        }
    }

    private suspend inline fun <reified T> call(
        method: String,
        vararg path: String,
        query: Map<String, String> = emptyMap(),
        body: RequestBody? = null,
    ): T = json.decodeFromString(send(method, path.toList(), query, body))

    private fun jsonBody(vararg fields: Pair<String, String>) =
        JsonObject(fields.associate { it.first to JsonPrimitive(it.second) }).toString().toRequestBody(jsonType)

    // Endpoints

    suspend fun exchange(code: String, verifier: String): TokenResponse =
        call("POST", "auth", "token", body = jsonBody("code" to code, "code_verifier" to verifier))

    suspend fun logout() { send("DELETE", listOf("auth", "session")) }
    suspend fun me(): User = call("GET", "me")

    suspend fun pages(tab: PageTab, q: String = ""): List<Page> = pageList(tab, q).pages

    suspend fun pageList(tab: PageTab, q: String = ""): PageList = pageList(PageFilter(tab, q))

    suspend fun pageList(filter: PageFilter): PageList = call("GET", "pages", query = filter.query())

    suspend fun tags(): List<Tag> = call<TagsR>("GET", "tags").tags
    suspend fun folders(): List<Folder> = call<FoldersR>("GET", "folders").folders
    suspend fun views(): List<SavedView> = call<ViewsR>("GET", "views").views

    suspend fun addToBoard(pageId: String, element: (x: Double, y: Double) -> JsonObject) {
        val frame = frameUrl(pageId).url
        val hello = liveHello(LiveBoard.streamUrl(frame))
        val token = hello.liveToken ?: throw ApiException(403, "You can't edit this board.")
        val (x, y) = LiveBoard.placement(hello.snapshot)
        val body = LiveBoard.opsBody(LiveBoard.newId(), element(x, y)).toRequestBody(jsonType)
        contentCall(Request.Builder().url(LiveBoard.opsUrl(frame, token)).post(body).build()) {}
    }

    private suspend fun liveHello(url: HttpUrl): LiveHello =
        contentCall(Request.Builder().url(url).header("Accept", "text/event-stream").build()) { resp ->
            LiveBoard.readHello(resp.body.source())
        }

    private suspend fun <T> contentCall(req: Request, read: (Response) -> T): T = http.newCall(req).await().use { resp ->
        withContext(Dispatchers.IO) {
            if (!resp.isSuccessful) {
                val text = runCatching { resp.peekBody(MAX_ERROR_BYTES).string() }.getOrDefault("")
                val msg = runCatching { json.decodeFromString<JsonObject>(text)["error"]?.jsonPrimitive?.content }.getOrNull()
                throw ApiException(resp.code, msg ?: "Request failed (${resp.code})")
            }
            read(resp)
        }
    }

    suspend fun page(id: String): PageDetail {
        val text = send("GET", listOf("pages", id))
        val f = json.decodeFromString<FrameFields>(text)
        return PageDetail(json.decodeFromString(text), f.frameUrl, f.refreshAfterMs, f.shell)
    }

    suspend fun frameUrl(id: String): FrameUrl = call("GET", "pages", id, "frame-url")

    suspend fun createPage(title: String, files: List<UploadFile>): Page =
        call("POST", "pages", body = multipart(mapOf("title" to title), files))

    suspend fun newVersion(id: String, baseVersion: Int, title: String?, files: List<UploadFile>): Page {
        val fields = buildMap { put("base_version", baseVersion.toString()); if (!title.isNullOrBlank()) put("title", title) }
        return call("POST", "pages", id, "versions", body = multipart(fields, files))
    }

    suspend fun versions(id: String): List<Version> = call<VersionsR>("GET", "pages", id, "versions").versions
    suspend fun restoreVersion(id: String, v: Int): Page = call("POST", "pages", id, "versions", v.toString(), "restore")
    suspend fun rename(id: String, title: String): Page = call("PATCH", "pages", id, body = jsonBody("title" to title))
    suspend fun trash(id: String) { send("DELETE", listOf("pages", id)) }
    suspend fun restore(id: String, confirm: String? = null): Page =
        call("POST", "pages", id, "restore", body = confirm?.let { jsonBody("confirm" to it) })
    suspend fun setPinned(id: String, on: Boolean) { send(if (on) "PUT" else "DELETE", listOf("pages", id, "pin")) }

    suspend fun comments(id: String): List<Comment> = call<CommentsR>("GET", "pages", id, "comments").comments
    suspend fun addComment(id: String, body: String): Comment =
        call("POST", "pages", id, "comments", body = jsonBody("body" to body))
    suspend fun deleteComment(id: String, cid: Long) { send("DELETE", listOf("pages", id, "comments", cid.toString())) }

    suspend fun sharing(id: String): Sharing = call("GET", "pages", id, "sharing")
    suspend fun share(id: String, email: String, role: String) {
        send("PUT", listOf("pages", id, "shares"), body = jsonBody("email" to email, "role" to role))
    }
    suspend fun unshare(id: String, email: String) { send("DELETE", listOf("pages", id, "shares", email)) }
    suspend fun setTeamAccess(id: String, role: String) {
        send("PUT", listOf("pages", id, "team-access"), body = jsonBody("role" to role))
    }
    suspend fun setPublicLink(id: String, on: Boolean, confirm: String? = null): String? {
        if (!on) { send("DELETE", listOf("pages", id, "public-link")); return null }
        return call<PublicR>("PUT", "pages", id, "public-link", body = confirm?.let { jsonBody("confirm" to it) }).publicUrl
    }
    suspend fun emails(q: String): List<String> = call<EmailsR>("GET", "emails", query = mapOf("q" to q)).emails

    suspend fun notifications(before: Long? = null, limit: Int = 50): Notifications {
        val query = buildMap { put("limit", limit.toString()); if (before != null) put("before", before.toString()) }
        return call("GET", "notifications", query = query)
    }
    suspend fun markRead(ids: List<Long>): Int =
        readNotes(JsonObject(mapOf("ids" to JsonArray(ids.map(::JsonPrimitive)))))
    suspend fun markAllRead(): Int = readNotes(JsonObject(mapOf("all" to JsonPrimitive(true))))
    suspend fun markPageRead(pageId: String): Int = readNotes(JsonObject(mapOf("page_id" to JsonPrimitive(pageId))))
    private suspend fun readNotes(body: JsonObject): Int =
        call<UnreadR>("POST", "notifications", "read", body = body.toString().toRequestBody(jsonType)).unread

    suspend fun snooze(id: Long, preset: Snooze) {
        val body = JsonObject(mapOf("id" to JsonPrimitive(id), "preset" to JsonPrimitive(preset.wire)))
        send("POST", listOf("notifications", "snooze"), body = body.toString().toRequestBody(jsonType))
    }
    suspend fun setWatch(pageId: String, mode: Watch) { send("PUT", listOf("pages", pageId, "watch"), body = jsonBody("mode" to mode.wire)) }

    suspend fun registerPush(platform: String, token: String) {
        send("POST", listOf("push", "devices"), body = jsonBody("platform" to platform, "token" to token))
    }
    suspend fun unregisterPush(platform: String, token: String) {
        send("DELETE", listOf("push", "devices"), body = jsonBody("platform" to platform, "token" to token))
    }

    suspend fun decideReview(id: String, round: Int, decision: String, note: String) {
        send("POST", listOf("pages", id, "review", "rounds", round.toString(), "decide"),
            body = jsonBody("decision" to decision, "note" to note.trim()))
    }
    suspend fun markCardDone(id: String, card: String) { send("POST", listOf("pages", id, "tasks", "cards", card, "done")) }

    suspend fun keys(): List<ApiKey> = call<KeysR>("GET", "keys").keys
    suspend fun createKey(name: String): NewKey = call("POST", "keys", body = jsonBody("name" to name))
    suspend fun deleteKey(id: Long) { send("DELETE", listOf("keys", id.toString())) }

    suspend fun members(): Members = call("GET", "admin", "whitelist")
    suspend fun addMember(email: String) { send("POST", listOf("admin", "whitelist"), body = jsonBody("email" to email)) }
    suspend fun removeMember(email: String) { send("DELETE", listOf("admin", "whitelist", email)) }

    companion object {
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
        const val THUMB_MAX_BYTES = 2 * 1024 * 1024
        private const val MAX_ERROR_BYTES = 64L * 1024
        const val EXPORT_READ_TIMEOUT_MS = 60_000L
        val EXPORT_MIME = mapOf("pdf" to "application/pdf", "png" to "image/png")

        /** multipart/form-data; each file's relative path goes in `filename` so folders survive. */
        fun multipart(fields: Map<String, String>, files: List<UploadFile>): MultipartBody =
            MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                fields.forEach { (k, v) -> addFormDataPart(k, v) }
                val octet = "application/octet-stream".toMediaType()
                files.forEach { addFormDataPart("files", it.path, it.bytes.toRequestBody(octet)) }
            }.build()
    }
}

@Serializable private class AudienceR(
    @kotlinx.serialization.SerialName("added_users") val users: Int,
    @kotlinx.serialization.SerialName("added_pages") val pages: Int,
    val confirm: String,
)
@Serializable private class ConfirmR(val error: String, val confirm: String)
@Serializable private class UnreadR(val unread: Int)
@Serializable private class TagsR(val tags: List<Tag> = emptyList())
@Serializable private class FoldersR(val folders: List<Folder> = emptyList())
@Serializable private class ViewsR(val views: List<SavedView> = emptyList())
@Serializable private class VersionsR(val versions: List<Version>)
@Serializable private class CommentsR(val comments: List<Comment>)
@Serializable private class KeysR(val keys: List<ApiKey>)
@Serializable private class EmailsR(val emails: List<String>)
@Serializable private class PublicR(@kotlinx.serialization.SerialName("public_url") val publicUrl: String)

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
    })
    cont.invokeOnCancellation { cancel() }
}
