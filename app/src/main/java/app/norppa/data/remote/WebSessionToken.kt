package app.norppa.data.remote

internal fun oauthTokenFromHeader(header: String?): String? = header
    ?.takeIf { it.startsWith("OAuth ", ignoreCase = true) }
    ?.substringAfter(' ')
    ?.trim()
    ?.takeIf { it.length > 20 }

internal fun oauthTokenFromCookies(cookies: String?): String? = cookies
    ?.splitToSequence(';')
    ?.map(String::trim)
    ?.firstOrNull { it.startsWith("oauth_token=") }
    ?.substringAfter('=')
    ?.takeIf { it.length > 20 && !it.startsWith("null") }

/** A signed-in browser session: its token, and the cookies of the origin that holds it. */
internal data class WebSession(val token: String, val cookies: String)

/**
 * The session in the WebView's cookie jar, skipping a token that is already known to be refused.
 *
 * A phone is redirected to `m.soundcloud.com`, whose `oauth_token` is a host-only cookie: asking the
 * jar about `soundcloud.com` does not return it. The mobile origin comes first because that is the
 * page the WebViews show; the other one can still hold a token from an older sign-in.
 */
internal fun webSession(rejectedToken: String?, cookiesFor: (String) -> String?): WebSession? =
    WEB_ORIGINS.firstNotNullOfOrNull { origin ->
        val cookies = cookiesFor(origin)
        oauthTokenFromCookies(cookies)
            ?.takeIf { it != rejectedToken }
            ?.let { WebSession(it, withoutRefreshToken(cookies.orEmpty())) }
    }

/** The refresh token belongs to the web page alone: only [CookieVault] keeps it, and only the page gets it back. */
private fun withoutRefreshToken(cookies: String): String = cookies
    .split(';')
    .map(String::trim)
    .filterNot { it.startsWith("oauth_refresh_token=") }
    .joinToString("; ")

/** Whether a request from the page goes to an API that carries the session's `Authorization` header. */
internal fun carriesWebSession(scheme: String?, host: String?): Boolean =
    scheme == "https" && host in WEB_API_HOSTS

internal val WEB_ORIGINS = listOf("https://m.soundcloud.com", "https://soundcloud.com")

/** The desktop site calls `api-v2`, the mobile site `api-mobi`, and both call `graph`. */
private val WEB_API_HOSTS = setOf("api-v2.soundcloud.com", "api-mobi.soundcloud.com", "graph.soundcloud.com")

internal val readSoundCloudPageToken = """
    (() => {
        if (location.origin !== 'https://soundcloud.com' && location.origin !== 'https://m.soundcloud.com') return null;
        const hydration = window.__sc_hydration;
        if (!Array.isArray(hydration)) return null;
        for (const entry of hydration) {
            const session = entry?.data?.session;
            const token = session?.oauth_token || session?.access_token;
            if (typeof token === 'string' && token.length > 20) return token;
        }
        return null;
    })()
""".trimIndent()

internal fun decodePageToken(result: String?): String? = attempt {
    org.json.JSONTokener(result ?: "null").nextValue() as? String
}?.takeIf { it.length > 20 }
