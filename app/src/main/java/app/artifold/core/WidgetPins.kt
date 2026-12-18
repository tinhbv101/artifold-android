package app.artifold.core

import kotlinx.serialization.Serializable

const val WIDGET_PINS = 4

@Serializable
data class WidgetPin(val id: String, val title: String, val kind: String? = null)

@Serializable
data class WidgetState(val signedIn: Boolean = false, val pins: List<WidgetPin> = emptyList()) {
    fun encode(): String = ApiClient.json.encodeToString(this)

    companion object {
        fun decode(text: String?): WidgetState =
            text?.let { runCatching { ApiClient.json.decodeFromString<WidgetState>(it) }.getOrNull() } ?: WidgetState()
    }
}

fun widgetPins(pages: List<Page>): List<WidgetPin> =
    pages.filter { it.pinned && it.deletedAt == null }.take(WIDGET_PINS).map { WidgetPin(it.id, it.title, it.kind) }
