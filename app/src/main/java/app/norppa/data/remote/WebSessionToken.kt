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
