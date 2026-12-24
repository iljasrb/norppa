package app.norppa.data.remote

import android.content.Context
import android.content.SharedPreferences
import app.norppa.di.ScrapeClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SoundCloud's api-v2 needs a `client_id` on every request. There is no signup for one, so — like
 * every third-party client — we read the one the website itself ships, from the homepage: either
 * the `apiClient` hydration blob or, as a fallback, the web player's JS bundle.
 *
 * Cached forever; refreshed when SoundCloud rotates it (we see 401/403 and ask for a new one).
 */
@Singleton
class ClientIdProvider @Inject constructor(
    @ApplicationContext context: Context,
    @ScrapeClient private val client: OkHttpClient,
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("norppa_client_id", Context.MODE_PRIVATE)

    private val mutex = Mutex()
    private var lastAttempt = 0L
    private var lastSucceeded = false

    fun cached(): String? = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() }

    /**
     * The id to send, or null when there is none: an empty `client_id=` is a request that the server
     * will refuse, and a refusal that looks like the edge wall is worse than an obvious failure.
     */
    suspend fun get(): String? = cached() ?: refresh()

    /**
     * Returns the current id, fetching a fresh one at most every few minutes.
     *
     * [force] means "a request was refused, maybe the id rotated", not "scrape now": a 403 that has
     * nothing to do with the id (a track the account cannot stream, say) would otherwise make every
     * refused request scrape the homepage and its bundles. One scrape a minute is the whole budget.
     */
    suspend fun refresh(force: Boolean = false): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val window = when {
                !force && lastSucceeded -> 5 * 60_000L
                !force -> 20_000L
                else -> FORCED_WINDOW_MS
            }
            if (lastAttempt != 0L && now - lastAttempt < window) return@withLock cached()
            lastAttempt = now
            lastSucceeded = false
            val found = runCatching { scrape() }.getOrNull()
            if (found != null) {
                prefs.edit().putString(KEY, found).apply()
                lastSucceeded = true
            }
            found ?: cached()
        }
    }

    private fun scrape(): String? {
        val html = fetch("https://soundcloud.com") ?: return null
        HYDRATION_ID.find(html)?.groupValues?.get(1)?.let { return it }

        // The id lives in one of the last bundles the page loads; fetching all forty of them to
        // find it is a page load's worth of traffic for one string.
        val scripts = SCRIPT_SRC.findAll(html)
            .map { it.groupValues[1] }
            .filter { it.startsWith("https://a-v2.sndcdn.com/assets/") }
            .toList()
            .asReversed()
            .take(MAX_SCRIPTS)
        for (script in scripts) {
            val js = fetch(script) ?: continue
            JS_CLIENT_ID.find(js)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    private fun fetch(url: String): String? = try {
        client.newCall(
            Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
        ).execute().use { if (it.isSuccessful) it.body?.string() else null }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val KEY = "client_id"

        /** How often a refusal may trigger a scrape, however many requests are refused. */
        const val FORCED_WINDOW_MS = 60_000L

        /** Enough bundles to find the id; the rest of the page's scripts are never read. */
        const val MAX_SCRIPTS = 4
        val HYDRATION_ID = Regex(""""apiClient"\s*,\s*"data"\s*:\s*\{[^}]{0,120}?"id"\s*:\s*"([a-zA-Z0-9]{32})"""")
        val SCRIPT_SRC = Regex("""src="(https://a-v2\.sndcdn\.com/assets/[^"]+\.js)"""")
        val JS_CLIENT_ID = Regex("""client_id["']?\s*[=:]\s*["']([a-zA-Z0-9]{32})["']""")
    }
}

/** Only for finding the `client_id`: a phone is sent to the mobile site, whose page does not carry it. */
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/**
 * The user agent a WebView on this device would report, built from the engine's own version.
 *
 * A WebView must not present a desktop one: its JavaScript reports an Android engine, the screen size
 * and the touch support of a phone, and a desktop Chrome string on top of that is a mismatch — which
 * is exactly the signal bot detection reads. The login screen has always used this; the bridge did
 * not, and the bridge is the client the edge kept challenging.
 */
internal fun androidWebUserAgent(): String {
    val major = runCatching {
        android.webkit.WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')
    }.getOrNull() ?: "131"
    return "Mozilla/5.0 (Linux; Android ${android.os.Build.VERSION.RELEASE}; ${android.os.Build.MODEL}) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
}
