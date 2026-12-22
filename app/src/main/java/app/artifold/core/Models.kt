package app.artifold.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant
import java.time.OffsetDateTime

/** RFC 3339, with or without fractional seconds. */
object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): Instant = OffsetDateTime.parse(decoder.decodeString()).toInstant()
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())
}

typealias Time = @Serializable(InstantSerializer::class) Instant

@Serializable
data class User(
    val id: Long,
    val email: String,
    val name: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("is_admin") val isAdmin: Boolean = false,
    /** Push providers the server has on ("fcm", "apns"); only `GET /me` carries it. */
    val push: List<String> = emptyList(),
)

@Serializable
data class Person(val email: String, val name: String = "") {
    val display get() = name.ifEmpty { email }
}

@Serializable
enum class Role { @SerialName("owner") Owner, @SerialName("editor") Editor, @SerialName("viewer") Viewer }

@Serializable
enum class Visibility { @SerialName("private") Private, @SerialName("shared") Shared, @SerialName("team") Team }

enum class PageTab(val wire: String, val title: String) {
    Mine("mine", "Mine"), Shared("shared", "Shared"), Team("team", "Team"), All("all", "All"), Trash("trash", "Trash")
}

@Serializable
data class Page(
    val id: String,
    val title: String,
    val version: Int,
    val owner: Person,
    val role: Role,
    val visibility: Visibility,
    val pinned: Boolean = false,
    @SerialName("deleted_at") val deletedAt: Time? = null,
    @SerialName("updated_at") val updatedAt: Time,
    @SerialName("thumb_url") val thumbUrl: String? = null,
    @SerialName("export_url") val exportUrl: String? = null,
    /** Live kind: "board", "sheet" or "design"; absent for a plain page. */
    val kind: String? = null,
    /** Unix seconds of the thumbnail file; changes on every re-render, 0 from older servers. */
    @SerialName("thumb_rev") val thumbRev: Long = 0,
    /** Export formats the server offers for this page ("pdf", "png"); empty from older servers. */
    val exports: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    @SerialName("folder_id") val folderId: Long? = null,
) {
    val thumbKey get() = "$id@$version@$thumbRev"
    val canEdit get() = role != Role.Viewer && deletedAt == null
    val isOwner get() = role == Role.Owner
    val kindLabel get() = when (kind) {
        "board" -> "Whiteboard"
        "sheet" -> "Sheet"
        "design" -> "Design"
        "doc" -> "Doc"
        "tasks" -> "Tasks"
        "form" -> "Form"
        "dashboard" -> "Dashboard"
        "db" -> "Database"
        else -> null
    }
}

@Serializable
data class Tag(val name: String, val count: Int = 0)

@Serializable
data class Folder(
    val id: Long,
    val name: String,
    @SerialName("parent_id") val parentId: Long? = null,
    @SerialName("can_manage") val canManage: Boolean = false,
)

fun childFolders(folders: List<Folder>, parent: Long?) = folders.filter { it.parentId == parent }

@Serializable
data class SavedView(val id: Long, val name: String, val query: String)

@Serializable
data class FrameUrl(val url: String, @SerialName("refresh_after_ms") val refreshAfterMs: Long)

/** `GET /pages/{id}` returns the page fields and the frame URL in one flat object. */
data class PageDetail(val page: Page, val frameUrl: String, val refreshAfterMs: Long, val shell: Boolean = false) {
    val frame get() = Frame(frameUrl, page.version, page.kind, shell)
}

@Serializable
internal data class FrameFields(
    @SerialName("frame_url") val frameUrl: String,
    @SerialName("refresh_after_ms") val refreshAfterMs: Long,
    val shell: Boolean = false,
)

@Serializable
data class Version(
    val version: Int,
    @SerialName("created_at") val createdAt: Time,
    @SerialName("created_by") val createdBy: String,
    @SerialName("frame_url") val frameUrl: String,
)

@Serializable
data class Comment(
    val id: Long,
    val body: String,
    @SerialName("created_at") val createdAt: Time,
    val author: Person,
    @SerialName("can_delete") val canDelete: Boolean = false,
)

@Serializable
data class Share(val email: String, val role: String)

@Serializable
data class Sharing(
    val shares: List<Share> = emptyList(),
    @SerialName("team_role") val teamRole: String = "none",
    @SerialName("public_url") val publicUrl: String? = null,
)

@Serializable
data class ApiKey(
    val id: Long,
    val name: String,
    val prefix: String,
    @SerialName("created_at") val createdAt: Time,
    @SerialName("last_used_at") val lastUsedAt: Time? = null,
    @SerialName("revoked_at") val revokedAt: Time? = null,
)

@Serializable
data class NewKey(val key: String, val item: ApiKey)

@Serializable
data class Member(val email: String, @SerialName("added_at") val addedAt: Time? = null)

@Serializable
data class Members(val allowed: List<Member> = emptyList(), @SerialName("admin_email") val adminEmail: String = "")

@Serializable
data class TokenResponse(val token: String, val user: User)

class UploadFile(val path: String, val bytes: ByteArray)

class ExportFile(val name: String?, val mime: String, val bytes: ByteArray)

@Serializable
data class PageList(val pages: List<Page>, val unread: Int = 0)

@Serializable
data class Notification(
    val id: Long,
    val kind: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("page_title") val pageTitle: String,
    @SerialName("actor_name") val actorName: String = "",
    val ref: String = "",
    @SerialName("created_at") val createdAt: Time,
    val read: Boolean = false,
) {
    val line: String get() {
        val someone = actorName.ifBlank { "Someone" }
        return when (kind) {
            "assign" -> "$someone assigned you a task in $pageTitle"
            "due" -> "A task of yours is due soon in $pageTitle"
            "review_request" -> "$someone asked you to review $pageTitle"
            "review_decision" -> "$someone answered your review request on $pageTitle"
            "suggest" -> "$someone suggested an edit in $pageTitle"
            "version" -> "$someone published a new version of $pageTitle"
            "audience" -> "$someone widened access on the parent page, so more people can open $pageTitle"
            "retention" -> "$pageTitle moves to the trash on $ref because it has not been edited for a long time"
            "automation" -> listOf("Automation: ${ref.drop(1)}", pageTitle).filter { it.isNotBlank() }.joinToString(" \u2014 ")
            "mention" -> "$someone mentioned you in $pageTitle"
            "reply" -> "$someone replied to a comment in $pageTitle"
            "share" -> "$someone shared $pageTitle with you"
            else -> "$someone commented in $pageTitle"
        }
    }
}

enum class Snooze(val wire: String, val label: String) {
    Hour("1h", "Snooze for 1 hour"),
    Tomorrow("tomorrow", "Snooze until tomorrow morning"),
    NextWeek("next_week", "Snooze until Monday morning"),
}

enum class Watch(val wire: String, val label: String, val done: String) {
    Follow("watch", "Follow this page", "You now follow this page."),
    Mute("mute", "Mute this page", "This page is muted."),
    Default("default", "Default notifications", "This page is back to default notifications."),
}

@Serializable
data class Notifications(val items: List<Notification> = emptyList(), val unread: Int = 0)

data class ActivityPage(val items: List<Notification> = emptyList(), val hasMore: Boolean = true) {
    val before: Long? get() = items.lastOrNull()?.id
    fun plus(page: List<Notification>, limit: Int) = ActivityPage((items + page).distinctBy { it.id }, page.size >= limit)
}

suspend fun reloadFeed(want: Int, limit: Int, fetch: suspend (before: Long?) -> Notifications): Pair<ActivityPage, Int> {
    var feed = ActivityPage()
    var unread: Int
    do {
        val next = fetch(feed.before)
        feed = feed.plus(next.items, limit)
        unread = next.unread
    } while (feed.hasMore && feed.items.size < want)
    return feed to unread
}

// Same id rule as the design runtime, so nothing else can ride into the fragment.
private val THREAD_ID = Regex("^[A-Za-z0-9_.~:@+-]{1,40}$")

/** `t<thread>` opens that design thread, `c<id>` the page comments, `k<card>` a task card, `r<round>` the review; anything else opens the page. */
fun refFragment(ref: String?): String? = when {
    ref == null -> null
    ref.startsWith("t") && THREAD_ID.matches(ref.drop(1)) -> "thread=" + ref.drop(1)
    ref.startsWith("k") && THREAD_ID.matches(ref.drop(1)) -> "card=" + ref.drop(1)
    ref.startsWith("r") && ref.length > 1 && ref.drop(1).all(Char::isDigit) -> "review"
    ref.startsWith("c") -> "comments"
    else -> null
}

fun withFragment(url: String, fragment: String?): String =
    if (fragment == null) url else url.substringBefore('#') + "#" + fragment
