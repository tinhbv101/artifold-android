package app.artifold.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

val PAGE_KINDS = listOf(
    "board" to "Whiteboard",
    "sheet" to "Sheet",
    "design" to "Design",
    "doc" to "Doc",
    "tasks" to "Tasks",
    "form" to "Form",
    "dashboard" to "Dashboard",
    "db" to "Database",
    "plain" to "Plain page",
)

data class PageFilter(
    val tab: PageTab = PageTab.Mine,
    val q: String = "",
    val kind: String? = null,
    val tag: String? = null,
    val folder: Long? = null,
    val extra: Map<String, String> = emptyMap(),
) {
    val narrowed get() = kind != null || tag != null || folder != null || extra.isNotEmpty()

    fun query(): Map<String, String> = buildMap {
        put("tab", tab.wire)
        if (q.isNotBlank()) put("q", q.trim())
        kind?.let { put("kind", it) }
        tag?.let { put("tag", it) }
        folder?.let { put("folder", it.toString()) }
        putAll(extra)
    }

    fun encode(): String = HttpUrl.Builder().scheme("https").host("x").apply {
        query().forEach { (k, v) -> addQueryParameter(k, v) }
    }.build().encodedQuery.orEmpty()

    companion object {
        private val OWN = setOf("tab", "q", "kind", "tag", "folder")

        fun parse(query: String): PageFilter {
            val url = "https://x/?$query".toHttpUrl()
            fun v(name: String) = url.queryParameter(name)?.ifBlank { null }
            return PageFilter(
                tab = PageTab.entries.firstOrNull { it.wire == v("tab") } ?: PageTab.Mine,
                q = v("q").orEmpty(),
                kind = v("kind"),
                tag = v("tag"),
                folder = v("folder")?.toLongOrNull(),
                extra = url.queryParameterNames.filter { it !in OWN }
                    .mapNotNull { k -> v(k)?.let { k to it } }.sortedBy { it.first }.toMap(),
            )
        }
    }
}
