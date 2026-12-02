package app.norppa.data.remote

import java.net.URI

/**
 * What a link to soundcloud.com names, read from its shape alone.
 *
 * Deliberately separate from resolution: only the api-v2 `resolve` endpoint can say whether a
 * permalink still exists, so the path is used for nothing more than knowing which links are worth
 * asking about. Keeping that decision pure means every shape — including the ones that must not be
 * opened — is pinned down by a test, instead of by the intent filter, which cannot count path
 * segments.
 */
sealed interface SoundCloudLink {

    /** The address to resolve, canonicalised to `https://soundcloud.com/…`. */
    val url: String

    /** `/artist/track-slug`: a single upload. */
    data class Track(override val url: String) : SoundCloudLink

    /** `/artist`: an account. */
    data class User(override val url: String) : SoundCloudLink

    /** `/artist/sets/slug`: a playlist, which is how SoundCloud files an album as well. */
    data class Playlist(override val url: String) : SoundCloudLink

    /** `on.soundcloud.com/token`: a share link whose only content is a redirect. */
    data class ShortLink(override val url: String) : SoundCloudLink
}

object SoundCloudLinks {

    private const val CANONICAL = "https://soundcloud.com"
    private const val SHORT_HOST = "on.soundcloud.com"

    /** `www` and `m` serve the same permalinks; `resolve` only accepts the bare host. */
    private val permalinkHosts = setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com")

    private val schemes = setOf("http", "https", "soundcloud")

    /**
     * SoundCloud's own top-level pages. A permalink is free to be any word, so these only shadow a
     * user in theory — but saying a link cannot be opened beats opening an artist called "you".
     */
    private val reserved = setOf(
        "discover", "stream", "search", "tags", "charts", "you", "upload", "pages",
        "login", "signup", "oauth", "settings", "messages", "notifications", "imprint",
        "jobs", "terms", "privacy", "legal", "about", "help", "pro", "creators", "premium",
    )

    /** Second segments that are a tab of an artist page rather than a track. */
    private val tabSegments = setOf("tracks", "albums", "sets", "reposts", "likes", "comments", "popular")

    /**
     * The link a raw string names, or null when it is not one the app can open: another host, an
     * unknown scheme, a page with no object behind it, or a permalink shape SoundCloud does not
     * use. Anything after `?` or `#` is dropped, because the player's own share URLs carry
     * tracking there and the same track should resolve to the same address every time.
     */
    fun parse(raw: String): SoundCloudLink? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme !in schemes) return null
        val host = uri.host?.lowercase()?.removeSuffix(".") ?: return null
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }

        if (host == SHORT_HOST) {
            val token = segments.singleOrNull() ?: return null
            return SoundCloudLink.ShortLink("https://$SHORT_HOST/$token")
        }
        if (host !in permalinkHosts) return null

        val artist = segments.firstOrNull() ?: return null
        if (artist.lowercase() in reserved) return null
        return when {
            segments.size == 1 -> SoundCloudLink.User("$CANONICAL/$artist")
            segments.size == 2 -> {
                val second = segments[1]
                if (second.lowercase() in tabSegments) return null
                SoundCloudLink.Track("$CANONICAL/$artist/$second")
            }
            segments.size == 3 && segments[1].equals("sets", ignoreCase = true) ->
                SoundCloudLink.Playlist("$CANONICAL/$artist/sets/${segments[2]}")
            else -> null
        }
    }
}
