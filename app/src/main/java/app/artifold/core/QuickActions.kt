package app.artifold.core

import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException

enum class QuickAction(val label: String) {
    Approve("Approve"),
    RequestChanges("Request changes"),
    MarkDone("Mark done"),
}

data class QuickPush(
    val pageId: String,
    val kind: String,
    val ref: String?,
    val round: Int?,
    val card: String?,
    val title: String,
    val body: String,
) {
    val actions: List<QuickAction>
        get() = if (round != null) listOf(QuickAction.Approve, QuickAction.RequestChanges) else listOf(QuickAction.MarkDone)

    fun toMap(): Map<String, String> = buildMap {
        put("page_id", pageId)
        put("kind", kind)
        put("title", title)
        put("body", body)
        ref?.let { put("ref", it) }
        round?.let { put("round", it.toString()) }
        card?.let { put("card", it) }
    }

    companion object {
        fun from(data: Map<String, String>): QuickPush? {
            val pageId = data["page_id"]?.takeIf { it.isNotBlank() } ?: return null
            val kind = data["kind"].orEmpty()
            val round = data["round"]?.toIntOrNull()?.takeIf { it > 0 && kind == "review_request" }
            val card = data["card"]?.takeIf { it.isNotBlank() && (kind == "assign" || kind == "due") }
            if (round == null && card == null) return null
            return QuickPush(pageId, kind, data["ref"], round, card, data["title"].orEmpty(), data["body"].orEmpty())
        }
    }
}

suspend fun ApiClient.runQuickAction(push: QuickPush, action: QuickAction, note: String?) {
    when (action) {
        QuickAction.Approve -> decideReview(push.pageId, requireNotNull(push.round), "approved", note.orEmpty())
        QuickAction.RequestChanges -> decideReview(push.pageId, requireNotNull(push.round), "changes", note.orEmpty())
        QuickAction.MarkDone -> markCardDone(push.pageId, requireNotNull(push.card))
    }
}

fun quickResultText(action: QuickAction, error: Throwable?): String = when {
    error == null -> when (action) {
        QuickAction.Approve -> "Approved."
        QuickAction.RequestChanges -> "Changes requested."
        QuickAction.MarkDone -> "Marked as done."
    }
    error is UnauthorizedException -> "Your session has ended. Open Artifold to sign in again."
    error is IOException || error is TimeoutCancellationException -> "Couldn't reach the server. Try again from the app."
    error is ApiException && error.status == 400 && action == QuickAction.RequestChanges -> "Add a note saying what needs changing."
    error is ApiException && error.status == 409 && action == QuickAction.MarkDone -> "This board has no done column."
    error is ApiException && error.status == 409 -> "This review request is no longer current."
    error is ApiException && error.status == 403 -> "You can't do this on this page."
    error is ApiException && error.status == 404 -> "This item no longer exists."
    error is ApiException -> "Something went wrong (${error.status}). Try again from the app."
    else -> "Something went wrong. Try again from the app."
}
