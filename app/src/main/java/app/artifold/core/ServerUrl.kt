package app.artifold.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The server's https origin from what the user typed, or null; the sign-in token is only ever sent there. */
fun serverUrl(input: String): HttpUrl? {
    val text = input.trim()
    if (text.isEmpty()) return null
    val withScheme = if ("://" in text) text else "https://$text"
    val url = withScheme.toHttpUrlOrNull() ?: return null
    // Single-label hosts (localhost, intranet names) are refused: the server must have a real certificate.
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || '.' !in url.host) return null
    return HttpUrl.Builder().scheme("https").host(url.host).port(url.port).build()
}
