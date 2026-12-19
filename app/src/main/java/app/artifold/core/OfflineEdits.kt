package app.artifold.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest

val OFFLINE_EDIT_KINDS = setOf("doc", "sheet")

const val MAX_PENDING_CHARS = 4 * 1024 * 1024

data class SyncStatus(val known: Boolean, val live: Boolean, val edit: Boolean, val ops: JsonArray)

const val SYNC_PROBE = "(() => { const c = window.Live && window.Live.connections && window.Live.connections[0]; " +
    "if (!c) return null; return JSON.stringify({ known: Boolean(c.me), live: Boolean(c.live), " +
    "edit: Boolean(c.me && c.me.canEdit), ops: c.outbox.unsentOps() }); })()"

fun parseSyncStatus(raw: String?): SyncStatus? = runCatching {
    val o = ApiClient.json.parseToJsonElement(raw!!).jsonObject
    val ops = o.getValue("ops").jsonArray
    require(ops.all { it is JsonObject })
    SyncStatus(o.flag("known"), o.flag("live"), o.flag("edit"), ops)
}.getOrNull()

private fun JsonObject.flag(name: String) = get(name)?.jsonPrimitive?.boolean ?: false

sealed interface SyncAction {
    data object None : SyncAction
    data object Discard : SyncAction
    data class Replay(val ops: JsonArray) : SyncAction
    data class Save(val ops: JsonArray) : SyncAction
}

class OfflineEdits(private var stored: JsonArray) {
    private var replayed = false

    val pending get() = stored.size

    fun step(s: SyncStatus?): SyncAction {
        if (s == null || !s.known) return SyncAction.None
        if (!replayed) {
            if (!s.live) return SyncAction.None
            replayed = true
            return when {
                stored.isEmpty() -> SyncAction.None
                !s.edit -> SyncAction.Discard.also { stored = JsonArray(emptyList()) }
                else -> SyncAction.Replay(stored)
            }
        }
        if (!s.edit || s.ops == stored) return SyncAction.None
        stored = s.ops
        return SyncAction.Save(s.ops)
    }

    fun replayFailed() {
        replayed = false
    }
}

fun replayScript(ops: JsonArray): String {
    val plain = JsonArray(ops.map { JsonObject(it.jsonObject - "if_seq") })
    return "(() => { const c = window.Live && window.Live.connections && window.Live.connections[0]; " +
        "if (!c || !c.live || !c.me || !c.me.canEdit) return false; c.send(${ApiClient.json.encodeToString(JsonArray.serializer(), plain)}); return true; })()"
}

fun sameDocument(current: String?, loaded: String): Boolean {
    val a = current?.toHttpUrlOrNull() ?: return false
    val b = loaded.toHttpUrlOrNull() ?: return false
    return a.scheme == b.scheme && a.host == b.host && a.port == b.port && a.encodedPath == b.encodedPath
}

class PendingOpsStore(private val dir: File, private val maxChars: Int = MAX_PENDING_CHARS) {
    private fun file(id: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$name.json")
    }

    @Synchronized fun load(id: String): JsonArray = runCatching {
        ApiClient.json.parseToJsonElement(file(id).readText()).jsonArray
    }.getOrDefault(JsonArray(emptyList()))

    @Synchronized fun save(id: String, ops: JsonArray) {
        val f = file(id)
        if (ops.isEmpty()) {
            f.delete()
            return
        }
        val text = ApiClient.json.encodeToString(JsonArray.serializer(), ops)
        if (text.length > maxChars) return
        dir.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) tmp.delete()
    }

    @Synchronized fun clear() {
        dir.deleteRecursively()
    }
}

fun waitingLabel(n: Int) = "Waiting to sync ($n)"

fun showWaiting(live: Boolean, waiting: Int) = waiting > 0 && !live

fun offlineLabel(kind: String?, waiting: Int) = when {
    kind !in OFFLINE_EDIT_KINDS -> "Offline copy"
    waiting > 0 -> "Offline \u2014 editing paused \u00b7 ${waitingLabel(waiting)}"
    else -> "Offline \u2014 editing paused"
}
