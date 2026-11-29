package app.norppa.data.remote

import android.util.Log
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adds everything api-v2 expects: the `client_id` query param, browser-shaped headers, the OAuth
 * token and the web cookies. Also does the boring-but-necessary retry ladder: a rotated client_id
 * gives 401/403, an expired session gives 401, and public reads still work anonymously.
 */
@Singleton
class AuthInterceptor @Inject constructor(
    private val clientIdProvider: ClientIdProvider,
    private val session: SessionStore,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!isSoundCloud(original.url.host)) return chain.proceed(original)

        var clientId = clientIdProvider.cached() ?: runBlocking { clientIdProvider.get() }
        var token = session.accessToken

        fun build(id: String, oauth: String?, withCookies: Boolean = true): okhttp3.Request =
            original.newBuilder()
                .url(original.url.newBuilder().setQueryParameter("client_id", id).build())
                .removeHeader("Authorization")
                .removeHeader("Cookie")
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Accept", "application/json, text/javascript, */*; q=0.1")
                .header("Origin", "https://soundcloud.com")
                .header("Referer", "https://soundcloud.com/")
                .header("X-SoundCloud-Client", id)
                .header("X-Client-UUID", UUID.randomUUID().toString())
                .apply {
                    oauth?.let { header("Authorization", "OAuth $it") }
                    if (withCookies) session.cookies?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                }
                .build()

        // Stream lookups are a public read and a stale OAuth token turns each of them into two
        // requests (401, then the anonymous retry). Ask anonymously from the start; a private track
        // still gets its retry with the token below.
        val serverSidePublic = original.url.encodedPath.startsWith("/media/")
        var response = chain.proceed(
            if (serverSidePublic) build(clientId, null, withCookies = false) else build(clientId, token),
        )

        if (response.code == 401 || response.code == 403) {
            val fresh = runBlocking { clientIdProvider.refresh(force = true) }
            if (fresh != null && fresh != clientId) {
                clientId = fresh
                response.close()
                response = chain.proceed(build(clientId, token))
            }
        }
        if (response.code == 403 && !isPublicRead(original.url)) {
            // DataDome wall on a write/read we cannot retry anonymously.
            Log.w(TAG, "blocked ${original.method} ${original.url.encodedPath} (403)")
        }
        if (response.code == 401 && isPublicRead(original.url) && (token != null || session.cookies != null)) {
            response.close()
            response = chain.proceed(build(clientId, null, withCookies = false))
        }
        if (response.code == 401 && serverSidePublic && token != null) {
            // Private or Go+ track: this one does need the session it was asked for.
            response.close()
            response = chain.proceed(build(clientId, token))
        }
        return response
    }

    private fun isSoundCloud(host: String) = host == "soundcloud.com" || host.endsWith(".soundcloud.com")

    private fun isPublicRead(url: HttpUrl): Boolean {
        val path = url.encodedPath
        return url.queryParameter("q") != null ||
            path.startsWith("/search/") ||
            path.startsWith("/tracks/") ||
            path.startsWith("/media/") ||
            path.startsWith("/playlists/") ||
            path.startsWith("/users/") ||
            path == "/resolve" ||
            path == "/charts" ||
            // A signed-out or stale session still gets the public home selections anonymously.
            path == "/mixed-selections"
    }

    private companion object {
        const val TAG = "NorppaAuth"
    }
}
