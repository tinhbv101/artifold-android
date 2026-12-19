package app.artifold.core

import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest

@Serializable
data class OfflineEntry(val id: String, val title: String, val at: Long, val kind: String? = null)

class OfflineStore(private val dir: File, private val max: Int = 20, private val now: () -> Long = System::currentTimeMillis) {
    private val index get() = File(dir, "index.json")

    fun archive(id: String): File {
        dir.mkdirs()
        val name = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$name.mht")
    }

    @Synchronized fun entries(): List<OfflineEntry> = runCatching {
        ApiClient.json.decodeFromString<List<OfflineEntry>>(index.readText())
    }.getOrDefault(emptyList()).filter { archive(it.id).exists() }.sortedByDescending { it.at }

    fun find(id: String): File? = archive(id).takeIf { it.exists() && entries().any { e -> e.id == id } }

    @Synchronized fun saved(id: String, title: String, kind: String? = null) {
        if (!archive(id).exists()) return
        val all = listOf(OfflineEntry(id, title, now(), kind)) + entries().filter { it.id != id }
        all.drop(max).forEach { archive(it.id).delete() }
        write(all.take(max))
    }

    @Synchronized fun remove(id: String) {
        archive(id).delete()
        write(entries().filter { it.id != id })
    }

    @Synchronized fun clear() {
        dir.deleteRecursively()
    }

    private fun write(list: List<OfflineEntry>) {
        dir.mkdirs()
        index.writeText(ApiClient.json.encodeToString(list))
    }
}
