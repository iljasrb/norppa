package app.norppa.data.repo

import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.SoundCloudLink
import app.norppa.data.remote.SoundCloudLinks
import app.norppa.di.PlainClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/** Where a link lands, once SoundCloud has said what it names. */
sealed interface LinkTarget {

    /** The upload itself: a resolved track already carries the transcodings playback needs. */
    data class Track(val track: app.norppa.data.model.Track) : LinkTarget

    /** An account, by id: the artist screen fetches the profile and its shelves itself. */
    data class Artist(val id: Long) : LinkTarget

    /** A playlist route key — a numeric id, or the urn of one of the generated playlists. */
    data class Playlist(val key: String) : LinkTarget
}

/**
 * Turns a link into something the app can show.
 *
 * SoundCloud is asked rather than guessed: `resolve` is the only authority on whether a permalink
 * still exists, so a link to a deleted or private object fails here, where the failure can be put
 * into a sentence, instead of landing on a screen that will never fill.
 */
@Singleton
class LinkResolver @Inject constructor(
    private val api: SoundCloudApi,
    private val json: Json,
    @PlainClient private val http: OkHttpClient,
) {

    /**
     * Redirects off, on purpose: a short link's whole content is the address it points at, and
     * OkHttp would otherwise follow it into the HTML page and swallow the only thing worth having.
     */
    private val noRedirects = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun resolve(link: SoundCloudLink): LinkTarget? = withContext(Dispatchers.IO) {
        val url = when (link) {
            is SoundCloudLink.ShortLink -> expand(link.url) ?: return@withContext null
            else -> link.url
        }
        val body = runCatching { api.resolve(url) }.getOrNull() ?: return@withContext null
        when (body["kind"]?.jsonPrimitive?.contentOrNull) {
            "track" -> runCatching { json.decodeFromJsonElement<Track>(body) }.getOrNull()
                ?.takeIf { it.id != 0L }
                ?.let { track -> LinkTarget.Track(track) }
            "user" -> runCatching { json.decodeFromJsonElement<User>(body) }.getOrNull()
                ?.takeIf { it.id != 0L }
                ?.let { user -> LinkTarget.Artist(user.id) }
            "playlist" -> runCatching { json.decodeFromJsonElement<Playlist>(body) }.getOrNull()
                ?.takeIf { it.id != 0L || it.urn != null }
                ?.let { playlist -> LinkTarget.Playlist(playlist.routeKey) }
            else -> null
        }
    }

    /** The permalink an `on.soundcloud.com` token redirects to, or null when the token is spent. */
    private fun expand(shortUrl: String): String? = runCatching {
        val request = Request.Builder().url(shortUrl).get().build()
        noRedirects.newCall(request).execute().use { response ->
            val location = response.header("Location") ?: return@use null
            val target = response.request.url.resolve(location) ?: return@use null
            // A share link can point at another host we will not open; the raw address is handed
            // on either way and the resolve call has the final say.
            SoundCloudLinks.parse(target.toString())?.url ?: target.toString()
        }
    }.getOrNull()
}
