package app.norppa.data.remote

import android.util.Log
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adds what api-v2 expects: the `client_id`, browser-shaped headers, the OAuth token and the web cookies.
 * Retries when an id was rotated or a session renewed, and public reads anonymously.
 */
@Singleton
class AuthInterceptor @Inject constructor(
    private val clientIdProvider: ClientIdProvider,
    private val session: SessionStore,
    private val webBridge: WebBridge,
) : Interceptor {

    /** The WebView's own, so that one session is one device. */
    private val userAgent by lazy { androidWebUserAgent() }

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!carriesWebSession(original.url.scheme, original.url.host) || original.url.port != 443) {
            return chain.proceed(original.newBuilder().removeHeader("Authorization").removeHeader("Cookie").build())
        }
        val owner = session.sessions.value.active
        val explicitToken = oauthTokenFromHeader(original.header("Authorization"))

        // Scraping the id is a page load plus a few bundles. Never let that wait be unbounded: this
        // runs on an OkHttp dispatcher thread, and the default pool is five calls per host — five
        // stalled scrapes would stall every api-v2 call behind them.
        val clientId = clientIdProvider.cached()
            ?: runBlocking { withTimeoutOrNull(CLIENT_ID_WAIT_MS) { clientIdProvider.get() } }
            ?: ""
        if (clientId.isEmpty()) {
            Log.w(TAG, "no client_id; ${original.method} ${original.url.encodedPath} will be refused")
        }
        var id = clientId

        fun build(id: String, oauth: String?, withCookies: Boolean = true): okhttp3.Request =
            original.newBuilder()
                .url(original.url.newBuilder().setQueryParameter("client_id", id).build())
                .removeHeader("Authorization")
                .removeHeader("Cookie")
                .header("User-Agent", userAgent)
                .header("Accept", "application/json, text/javascript, */*; q=0.1")
                .header("Origin", "https://soundcloud.com")
                .header("Referer", "https://soundcloud.com/")
                .apply {
                    oauth?.let { header("Authorization", "OAuth $it") }
                    val current = session.sessions.value.active
                    if (withCookies && explicitToken == null && current != null && current.id == owner?.id) {
                        apiCookies(current.cookies, oauth ?: current.token)?.let { header("Cookie", withoutEdgeToken(it)) }
                    }
                }
                .build()

        // Stream lookups are a public read and a stale OAuth token turns each of them into two
        // requests (401, then the anonymous retry). Ask anonymously from the start; a private track
        // still gets its retry with the token below.
        val savedToken = explicitToken ?: owner?.token
        val serverSidePublic = original.url.encodedPath.startsWith("/media/")
        val publicRead = isPublicRead(original)
        var token = if (serverSidePublic) null else savedToken
        val withCookies = !serverSidePublic
        var response = chain.proceed(build(id, token, withCookies))

        if (response.code == 401 && token != null && explicitToken == null && !original.body.isSingleSend()) {
            val rejected = token
            runBlocking {
                withTimeoutOrNull(SESSION_WAIT_MS) { attempt { webBridge.recoverSession(rejected) } }
            }
            val current = session.sessions.value.active
            if (current?.id != owner?.id) return response
            val replacement = current?.token?.takeIf { it != rejected }
            if (replacement != null) {
                token = replacement
                response.close()
                response = chain.proceed(build(id, token))
            }
        }
        if ((response.code == 401 || response.code == 403 && publicRead) && !original.body.isSingleSend()) {
            val fresh = runBlocking { withTimeoutOrNull(CLIENT_ID_WAIT_MS) { clientIdProvider.refresh(force = true) } }
            if (session.userId != owner?.id) return response
            if (fresh != null && fresh != id) {
                id = fresh
                response.close()
                response = chain.proceed(build(id, token, withCookies))
            }
        }
        if (response.code == 401 && publicRead && withCookies && (token != null || session.cookies != null)) {
            response.close()
            response = chain.proceed(build(id, null, withCookies = false))
        }
        if (response.code == 401 && serverSidePublic && savedToken != null) {
            // Private or Go+ track: this one does need the session it was asked for.
            response.close()
            response = chain.proceed(build(id, savedToken, withCookies = false))
        }
        return response
    }

    /** The stored cookies without `datadome`, which belongs to the WebView: from another client it counts against us. */
    private fun withoutEdgeToken(cookies: String): String = cookies
        .split(';')
        .map { it.trim() }
        .filterNot { it.startsWith("datadome=") }
        .joinToString("; ")

    /**
     * A read that is worth retrying without the session. Never a write: an anonymous one is answered with a
     * captcha page, which looks like a broken session.
     */
    private fun isPublicRead(request: okhttp3.Request): Boolean {
        if (request.tag(AccountRead::class.java) != null) return false
        if (request.tag(PublicCommentQuery::class.java) != null) return true
        if (request.method != "GET") return false
        val url: HttpUrl = request.url
        val path = url.encodedPath
        return url.queryParameter("q") != null ||
            path.startsWith("/search/") ||
            path.startsWith("/tracks/") ||
            path.startsWith("/media/") ||
            path.startsWith("/playlists/") ||
            path.startsWith("/users/") ||
            // A signed-out or stale session still gets the public home selections anonymously.
            path == "/mixed-selections"
    }

    private companion object {
        const val TAG = "NorppaAuth"

        /** How long a request may wait for a `client_id` before going out without one. */
        const val CLIENT_ID_WAIT_MS = 6_000L
        const val SESSION_WAIT_MS = 20_000L
    }
}

internal object PublicCommentQuery

private fun okhttp3.RequestBody?.isSingleSend() = this != null && (isOneShot() || isDuplex())
