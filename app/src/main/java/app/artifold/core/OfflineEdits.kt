package app.artifold.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest

val OFFLINE_EDIT_KINDS = setOf("doc", "sheet")

const val MAX_PENDING_CHARS = 4 * 1024 * 1024
const val MAX_HELD_CHARS = 256 * 1024

const val UNSTORED = "Some edits could not be stored on this device. Keep this page open until they are saved."

data class SyncStatus(val known: Boolean, val live: Boolean, val edit: Boolean, val ops: JsonArray)

data class Frame(val url: String, val version: Int, val kind: String?, val shell: Boolean)

@Serializable
data class PendingEdits(val ops: JsonArray, val version: Int? = null, val kind: String? = null, val shell: Boolean = false) {
    fun replayableIn(frame: Frame) = shell && frame.shell && kind == frame.kind
}

fun waitingEdits(stored: List<PendingEdits>) = stored.filter { it.shell }.sumOf { it.ops.size }

private fun onlyIn(url: String, otherwise: String) =
    "if (location.pathname !== ${JsonPrimitive(url.toHttpUrl().encodedPath)}) return $otherwise; "

fun syncProbe(url: String) = "(() => { ${onlyIn(url, "null")}const c = window.Live && window.Live.connections && window.Live.connections[0]; " +
    "if (!c) return null; return JSON.stringify({ known: Boolean(c.me), live: Boolean(c.live), " +
    "edit: Boolean(c.me && c.me.canEdit), ops: c.outbox.unsentOps() }); })()"

data class RecordKey(val coll: String, val id: String)

fun recordProbe(url: String, keys: List<RecordKey>): String {
    val wanted = JsonArray(keys.map { JsonArray(listOf(JsonPrimitive(it.coll), JsonPrimitive(it.id))) })
    return "(() => { ${onlyIn(url, "null")}const c = window.Live && window.Live.connections && window.Live.connections[0]; " +
        "if (!c || !c.live || !c.me) return null; const s = c.state; " +
        "return JSON.stringify($wanted.map(([coll, id]) => (s[coll] && Object.hasOwn(s[coll], id) ? s[coll][id] : null))); })()"
}

private val STAMPED_ON_COMMENTS = setOf("by", "uid", "at")

private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.content.orEmpty()

private fun recordOf(op: JsonElement) = op.jsonObject.let { RecordKey(it.text("coll"), it.text("id")) }

private fun alreadyIn(record: JsonObject?, coll: String, ops: List<JsonObject>): Boolean {
    if (ops.any { "op_id" in it }) return false
    var after = record
    for (op in ops) {
        after = when (op.text("op")) {
            "delete" -> null
            "set" -> op["data"] as? JsonObject ?: return false
            "patch" -> {
                val fields = op["fields"] as? JsonObject ?: return false
                val before = after ?: return false
                JsonObject((before + fields).filterNot { (name, _) -> fields[name] == JsonNull })
            }
            else -> return false
        }
    }
    val stamped = if (coll == "comments") STAMPED_ON_COMMENTS else emptySet()
    return after?.minus(stamped) == record?.minus(stamped)
}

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

class OfflineEdits(private val frame: Frame, all: List<PendingEdits>) {
    private var heldEdits = all.filterNot { it.replayableIn(frame) }
    var undecided = heldEdits.any(::comparable)
        private set
    private var current = all.filter { it.replayableIn(frame) }
    private var replayed = false
    private val stored get() = JsonArray(current.flatMap { it.ops })

    val pending get() = stored.size
    val held get() = heldEdits.filterNot { undecided && comparable(it) }.sumOf { it.ops.size }

    private fun comparable(e: PendingEdits) = frame.shell && frame.kind in OFFLINE_EDIT_KINDS && (e.kind == null || e.kind == frame.kind)

    private fun opsToCheck() = heldEdits.filter(::comparable).flatMap { it.ops }

    fun toCheck() = opsToCheck().map(::recordOf).distinct()

    fun checked(raw: String?) {
        val keys = toCheck()
        val records = runCatching { ApiClient.json.parseToJsonElement(raw!!).jsonArray }.getOrNull()?.takeIf { it.size == keys.size }
        if (records != null) {
            val ops = opsToCheck().groupBy(::recordOf) { it.jsonObject }
            val saved = keys.filterIndexed { i, k -> alreadyIn(records[i] as? JsonObject, k.coll, ops.getValue(k)) }.toSet()
            heldEdits = heldEdits.map { e -> if (comparable(e)) e.copy(ops = JsonArray(e.ops.filterNot { recordOf(it) in saved })) else e }
                .filter { it.ops.isNotEmpty() }
        }
        undecided = false
    }

    fun toStore() = heldEdits + current

    fun discardHeld() {
        heldEdits = emptyList()
        undecided = false
    }

    fun step(s: SyncStatus?): SyncAction {
        if (s == null || !s.known) return SyncAction.None
        if (!replayed) {
            if (!s.live) return SyncAction.None
            replayed = true
            return when {
                stored.isEmpty() -> SyncAction.None
                !s.edit -> SyncAction.Discard.also { current = emptyList() }
                else -> SyncAction.Replay(stored)
            }
        }
        if (!s.edit || s.ops == stored) return SyncAction.None
        current = if (s.ops.isEmpty()) emptyList() else listOf(PendingEdits(s.ops, frame.version, frame.kind, frame.shell))
        return SyncAction.Save(s.ops)
    }

    fun replayFailed() {
        replayed = false
    }
}

fun replayScript(ops: JsonArray, url: String): String {
    val plain = JsonArray(ops.map { JsonObject(it.jsonObject - "if_seq") })
    return "(() => { ${onlyIn(url, "false")}const c = window.Live && window.Live.connections && window.Live.connections[0]; " +
        "if (!c || !c.live || !c.me || !c.me.canEdit) return false; c.send(${ApiClient.json.encodeToString(JsonArray.serializer(), plain)}); return true; })()"
}

fun sameDocument(current: String?, loaded: String): Boolean {
    val a = current?.toHttpUrlOrNull() ?: return false
    val b = loaded.toHttpUrlOrNull() ?: return false
    return a.scheme == b.scheme && a.host == b.host && a.port == b.port && a.encodedPath == b.encodedPath
}

class PendingOpsStore(
    private val dir: File,
    private val maxChars: Int = MAX_PENDING_CHARS,
    private val maxHeldChars: Int = MAX_HELD_CHARS,
) {
    private fun file(id: String, extension: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$name.$extension")
    }

    private fun current(id: String) = file(id, "v2.json")
    private fun unversioned(id: String) = file(id, "json")

    @Synchronized fun load(id: String): List<PendingEdits> {
        val old = runCatching { ApiClient.json.parseToJsonElement(unversioned(id).readText()).jsonArray }.getOrNull()
            ?.takeIf { ops -> ops.isNotEmpty() && ops.all { it is JsonObject } }
        val stored = runCatching { ApiClient.json.decodeFromString<List<PendingEdits>>(current(id).readText()) }.getOrDefault(emptyList())
        return listOfNotNull(old?.let { PendingEdits(it) }) + stored
    }

    @Synchronized fun save(id: String, edits: List<PendingEdits>): Boolean {
        var heldChars = 0
        val kept = edits.filter { e ->
            if (e.shell) return@filter true
            val size = ApiClient.json.encodeToString(e).length
            (heldChars + size <= maxHeldChars).also { if (it) heldChars += size }
        }
        if (ApiClient.json.encodeToString(kept.filter { it.shell }).length > maxChars) return false
        return runCatching { write(id, kept) }.getOrDefault(false) && kept.size == edits.size
    }

    private fun write(id: String, edits: List<PendingEdits>): Boolean {
        val f = current(id)
        if (edits.isEmpty()) {
            f.delete()
        } else {
            dir.mkdirs()
            val tmp = File(f.path + ".tmp")
            tmp.writeText(ApiClient.json.encodeToString(edits))
            if (!tmp.renameTo(f)) {
                tmp.delete()
                return false
            }
        }
        unversioned(id).delete()
        return true
    }

    @Synchronized fun clear() {
        dir.deleteRecursively()
    }
}

fun waitingLabel(n: Int) = "Waiting to sync ($n)"

fun heldLabel(n: Int) =
    if (n == 1) "1 edit from an earlier visit may not have been saved." else "$n edits from an earlier visit may not have been saved."

fun showWaiting(live: Boolean, waiting: Int) = waiting > 0 && !live

fun offlineLabel(kind: String?, waiting: Int) = when {
    kind !in OFFLINE_EDIT_KINDS -> "Offline copy"
    waiting > 0 -> "Offline \u2014 editing paused \u00b7 ${waitingLabel(waiting)}"
    else -> "Offline \u2014 editing paused"
}
