package app.artifold

import android.webkit.WebResourceResponse
import app.artifold.core.ApiClient
import app.artifold.core.TokenStore
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Debug-only in-app mock of /api/v1 and of the content origin, for screenshots without a server. */
object DevHooks {
    private const val CONTENT = "https://content.artifold.test"
    private const val API = "https://mock.artifold.test"

    private data class P(val id: String, val title: String, val owner: String, val vis: String, val pinned: Boolean, val hue: Int, val trashed: Boolean = false, val kind: String? = null)

    private val pages = listOf(
        P("p1", "Q4 roadmap", "Ann Lee", "team", true, 18),
        P("p2", "Design review: onboarding", "Ann Lee", "shared", false, 200, kind = "design"),
        P("p3", "Latency report, December", "Bo Tran", "private", false, 140, kind = "sheet"),
        P("p4", "Release planning board", "Ann Lee", "team", true, 40, kind = "board"),
        P("p6", "Meeting notes", "Bo Tran", "team", true, 260, kind = "doc"),
        P("p5", "Old draft", "Ann Lee", "private", false, 0, trashed = true),
    )

    private fun pageJson(p: P) = """{"id":"${p.id}","title":"${p.title}","version":2,
        "owner":{"email":"${p.owner.substringBefore(' ').lowercase()}@example.com","name":"${p.owner}"},
        "role":"owner","visibility":"${p.vis}","pinned":${p.pinned},
        "deleted_at":${if (p.trashed) "\"2026-12-06T09:00:00Z\"" else "null"},"updated_at":"2026-12-07T08:30:00Z",
        "thumb_url":null,
        "export_url":${if (p.kind == "sheet") "\"$API/api/v1/pages/${p.id}/export.xlsx\"" else "null"},
        "exports":${when { p.trashed -> "[]"; p.kind == null -> "[\"pdf\",\"png\"]"; p.kind == "design" -> "[\"pdf\"]"; else -> "[\"png\"]" }},
        "tags":${if (p.pinned) "[\"q4\"]" else "[]"},"folder_id":${if (p.kind == null) "1" else "null"},
        "kind":${if (p.kind == null) "null" else "\"${p.kind}\""}}"""

    private data class N(val id: Long, val kind: String, val page: String, val actor: String, val ref: String, val at: String)

    private val notes = listOf(
        N(4, "mention", "p2", "Bo Tran", "tth1", "2026-12-11T08:40:00Z"),
        N(3, "comment", "p1", "Bo Tran", "c1", "2026-12-11T07:10:00Z"),
        N(2, "share", "p3", "", "", "2026-12-10T16:00:00Z"),
        N(1, "reply", "p2", "Cy Pham", "tth0", "2026-12-09T10:00:00Z"),
    )
    private val readNotes = mutableSetOf(1L)
    private fun unread() = notes.count { it.id !in readNotes }

    private fun notesJson() = notes.joinToString(",", "[", "]") { n ->
        """{"id":${n.id},"kind":"${n.kind}","page_id":"${n.page}","page_title":"${pages.first { it.id == n.page }.title}",
        "actor_name":"${n.actor}","ref":"${n.ref}","created_at":"${n.at}","read":${n.id in readNotes}}"""
    }

    private fun respond(method: String, path: List<String>, query: String?, body: String): Pair<Int, String> {
        val tail = path.drop(2) // after api/v1
        return when {
            tail == listOf("auth", "token") ->
                200 to """{"token":"mock","user":{"id":1,"email":"ann@example.com","name":"Ann Lee","avatar_url":"","is_admin":true}}"""
            tail == listOf("me") -> 200 to """{"id":1,"email":"ann@example.com","name":"Ann Lee","avatar_url":"","is_admin":true,"unread":${unread()},"push":[]}"""
            tail == listOf("notifications") -> 200 to """{"items":${notesJson()},"unread":${unread()}}"""
            tail == listOf("notifications", "read") -> {
                if (body.contains("\"all\"")) notes.forEach { readNotes += it.id }
                else if (body.contains("\"page_id\"")) {
                    val page = body.substringAfter("\"page_id\":\"").substringBefore('"')
                    notes.filter { it.page == page }.forEach { readNotes += it.id }
                } else Regex("\\d+").findAll(body.substringAfter("[")).forEach { readNotes += it.value.toLong() }
                200 to """{"unread":${unread()}}"""
            }
            method != "GET" -> 204 to ""
            tail == listOf("tags") -> 200 to """{"tags":[{"name":"q4","count":3}]}"""
            tail == listOf("folders") -> 200 to """{"folders":[{"id":1,"name":"Planning","parent_id":null,"can_manage":true},{"id":2,"name":"2027","parent_id":1,"can_manage":true}]}"""
            tail == listOf("views") -> 200 to """{"views":[{"id":1,"name":"Boards","query":"kind=board&tab=all"}]}"""
            tail == listOf("pages") -> {
                val tab = query.orEmpty().substringAfter("tab=").substringBefore('&')
                val list = pages.filter { p ->
                    when (tab) {
                        "trash" -> p.trashed
                        "shared" -> !p.trashed && p.vis == "shared"
                        "team" -> !p.trashed && p.vis == "team"
                        else -> !p.trashed
                    }
                }.sortedByDescending { it.pinned }
                200 to """{"pages":[${list.joinToString(",") { pageJson(it) }}],"unread":${unread()}}"""
            }
            tail.size == 2 && tail[0] == "pages" -> {
                val p = pages.first { it.id == tail[1] }
                200 to pageJson(p).dropLast(1) + ""","frame_url":"$CONTENT/${p.id}/index.html","refresh_after_ms":600000}"""
            }
            tail.lastOrNull() == "export.xlsx" -> 200 to "mock workbook"
            tail.lastOrNull() == "export.pdf" -> 200 to "%PDF-1.7 mock"
            tail.lastOrNull() == "export.png" -> 200 to "mock image"
            tail.lastOrNull() == "frame-url" -> 200 to """{"url":"$CONTENT/${tail[1]}/index.html","refresh_after_ms":600000}"""
            tail.lastOrNull() == "versions" -> 200 to """{"versions":[
                {"version":2,"created_at":"2026-12-07T08:30:00Z","created_by":"ann@example.com","frame_url":"$CONTENT/${tail[1]}/index.html"},
                {"version":1,"created_at":"2026-12-05T15:00:00Z","created_by":"ann@example.com","frame_url":"$CONTENT/${tail[1]}/index.html"}]}"""
            tail.lastOrNull() == "comments" -> 200 to """{"comments":[{"id":1,"body":"Looks great, ship it.","created_at":"2026-12-07T09:00:00Z",
                "author":{"email":"bo@example.com","name":"Bo Tran"},"can_delete":false}]}"""
            tail.lastOrNull() == "sharing" -> 200 to """{"shares":[{"email":"bo@example.com","role":"editor"}],"team_role":"viewer","public_url":null}"""
            tail == listOf("emails") -> 200 to """{"emails":["bo@example.com"]}"""
            tail == listOf("keys") -> 200 to """{"keys":[{"id":1,"name":"Work laptop","prefix":"tp_ab12","created_at":"2026-12-01T10:00:00Z","last_used_at":"2026-12-07T07:00:00Z","revoked_at":null}]}"""
            tail == listOf("admin", "whitelist") -> 200 to """{"allowed":[{"email":"ann@example.com","added_at":"2026-12-01T10:00:00Z"},{"email":"bo@example.com","added_at":"2026-12-02T10:00:00Z"}],"admin_email":"ann@example.com"}"""
            else -> 404 to """{"error":"not found"}"""
        }
    }

    fun mockApi(tokens: TokenStore): ApiClient? {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val req = chain.request()
            val sent = req.body?.let { b -> okio.Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            val (code, body) = respond(req.method, req.url.pathSegments, req.url.encodedQuery, sent)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("mock")
                .body(body.toResponseBody()).build()
        }).build()
        return ApiClient("$API/".toHttpUrl(), tokens, client)
    }

    fun intercept(url: String): WebResourceResponse? {
        if (!url.startsWith("$CONTENT/")) return null
        val p = pages.firstOrNull { url.startsWith("$CONTENT/${it.id}/") } ?: return null
        val html = """<!doctype html><meta name=viewport content="width=device-width">
            <body style="margin:0;font:16px Georgia,serif;background:hsl(${p.hue},45%,94%);color:#2b2622">
            <div style="background:hsl(${p.hue},55%,42%);color:#fff;padding:28px 20px"><h1 style="margin:0">${p.title}</h1>
            <p style="margin:6px 0 0;opacity:.85">Published by ${p.owner}</p></div>
            <div style="padding:20px"><p>This is mock page content rendered in the content web view.</p>
            <div style="display:flex;gap:10px">${(1..3).joinToString("") { "<div style='flex:1;height:${40 + it * 22}px;background:hsl(${p.hue},50%,${50 + it * 8}%);border-radius:8px'></div>" }}</div>
            <p><a href="https://example.com">An external link</a></p>
            <p id="hash" style="font:13px monospace"></p></div>
            <script>const show = () => document.getElementById('hash').textContent = location.hash ? 'Opened at ' + location.hash : '';
            show(); addEventListener('hashchange', show);</script>"""
        return WebResourceResponse("text/html", "utf-8", html.byteInputStream())
    }
}
