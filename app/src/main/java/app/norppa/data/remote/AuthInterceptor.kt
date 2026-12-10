package app.norppa.data.remote

import android.util.Log
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
    private val webBridge: WebBridge,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!isSoundCloud(original.url.host)) return chain.proceed(original)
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
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Accept", "application/json, text/javascript, */*; q=0.1")
                .header("Origin", "https://soundcloud.com")
                .header("Referer", "https://soundcloud.com/")
                .header("X-SoundCloud-Client", id)
                .header("X-Client-UUID", UUID.randomUUID().toString())
                .apply {
                    oauth?.let { header("Authorization", "OAuth $it") }
                    if (withCookies) {
                        session.cookies?.takeIf { it.isNotBlank() }?.let { header("Cookie", withoutEdgeToken(it)) }
                    }
                }
                .build()

        // Stream lookups are a public read and a stale OAuth token turns each of them into two
        // requests (401, then the anonymous retry). Ask anonymously from the start; a private track
        // still gets its retry with the token below.
        val savedToken = explicitToken ?: session.accessToken
        val serverSidePublic = original.url.encodedPath.startsWith("/media/")
        val publicRead = isPublicRead(original)
        var token = if (serverSidePublic) null else savedToken
        val withCookies = !serverSidePublic
        var response = chain.proceed(build(id, token, withCookies))

        if (response.code == 401 && token != null && explicitToken == null && !original.body.isSingleSend()) {
            val rejected = token
            val fresh = runBlocking {
                withTimeoutOrNull(SESSION_WAIT_MS) { webBridge.recoverSession(rejected) }
            }
            if (fresh != null) {
                token = fresh
                response.close()
                response = chain.proceed(build(id, token))
            }
        }
        if ((response.code == 401 || response.code == 403 && publicRead) && !original.body.isSingleSend()) {
            val fresh = runBlocking { withTimeoutOrNull(CLIENT_ID_WAIT_MS) { clientIdProvider.refresh(force = true) } }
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
            response = chain.proceed(build(id, session.accessToken))
        } else if (response.code == 401 && explicitToken == null && !publicRead) {
            token?.let(session::requireSignIn)
        }
        return response
    }

    /**
     * The stored cookies without `datadome`.
     *
     * That cookie is minted for the client that earned it — the WebView — and an OkHttp call presenting it
     * is a client showing a token that is not its own, which is worse than showing none: measured, the edge
     * answers 403 either way, but the mismatch is one more reason for it to score this client badly. The
     * bridge sends the real one, because there the token is its own.
     */
    private fun withoutEdgeToken(cookies: String): String = cookies
        .split(';')
        .map { it.trim() }
        .filterNot { it.startsWith("datadome=") }
        .joinToString("; ")

    private fun isSoundCloud(host: String) = host == "soundcloud.com" || host.endsWith(".soundcloud.com")

    /**
     * A read that is worth retrying without the session. The method is part of the question: a `PUT`
     * or `POST` on one of these paths answered 401 because the token was refused, and retrying it
     * anonymously turns a write into exactly the request the edge challenges — an anonymous write is
     * answered 403 with a captcha page, which is then indistinguishable from a broken session.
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
        const val SESSION_WAIT_MS = 5_000L
    }
}

internal object PublicCommentQuery

private fun okhttp3.RequestBody?.isSingleSend() = this != null && (isOneShot() || isDuplex())
