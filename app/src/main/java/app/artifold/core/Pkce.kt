package app.artifold.core

import okhttp3.HttpUrl
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** RFC 7636 helpers for the mobile sign-in flow. */
object Pkce {
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    fun verifier(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.let(b64::encodeToString)

    fun challenge(verifier: String): String =
        b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun startUrl(base: HttpUrl, challenge: String): HttpUrl = base.newBuilder()
        .addPathSegments("auth/mobile/start")
        .addQueryParameter("code_challenge", challenge)
        .build()

    /** Reads the one-time code from `artifold://auth?code=…`; anything else is rejected. */
    fun code(uri: String): String? {
        val u = runCatching { URI(uri) }.getOrNull() ?: return null
        if (u.scheme != "artifold" || u.host != "auth") return null
        return u.rawQuery?.split('&')
            ?.map { it.substringBefore('=') to it.substringAfter('=', "") }
            ?.firstOrNull { it.first == "code" }
            ?.second?.let { URLDecoder.decode(it, "UTF-8") }
            ?.takeIf { it.isNotEmpty() }
    }
}
