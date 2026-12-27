package app.norppa.data.remote

import android.content.Context
import android.util.AtomicFile
import android.webkit.CookieManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The web cookies of the accounts that are not in use. A WebView has one cookie jar, so switching
 * accounts means putting one account's cookies away and laying out the other's.
 *
 * These include the token the site renews a session with, so the file stays out of device backups and
 * only the dedicated renewal client may use a refresh cookie outside WebView.
 */
@Singleton
class CookieVault @Inject constructor(
    @ApplicationContext context: Context,
    private val json: Json,
    private val session: SessionStore,
) {
    @Serializable
    private data class Vault(
        val holder: Long, val jars: Map<Long, Map<String, String>> = emptyMap(),
        val pending: Map<Long, Grant.Rotated> = emptyMap(),
    )

    private val secure = SessionFile(context, "soundcloud.cookies.v1")
    private val legacy = AtomicFile(File(context.noBackupFilesDir, "web_cookies.json"))

    // Read when first needed, and only touched on the main thread. Without a file the jar is from a
    // version that knew one account.
    private var vault: Vault? = null

    private val storage = kotlinx.coroutines.sync.Mutex()

    private suspend fun vault(): Vault = vault ?: withContext(Dispatchers.IO) {
        storage.withLock {
            val encrypted = secure.read()
            val old = if (encrypted == null) attempt { legacy.readFully().decodeToString() } else null
            val decoded = (encrypted ?: old)?.let { json.decodeFromString(Vault.serializer(), it) }
            if (old != null) {
                secure.write(old)
                check(secure.read() == old)
            }
            if (decoded != null) legacy.delete()
            decoded
        }
    }.let { read -> vault ?: (read ?: Vault(session.profile.value)).also { vault = it } }

    private suspend fun save(new: Vault) {
        vault = new
        storage.withLock {
            withContext(Dispatchers.IO) { secure.write(json.encodeToString(Vault.serializer(), new)) }
        }
    }

    /** Whether the WebView is signed in as [profile]; false while it is not known yet. */
    fun holds(profile: Long): Boolean = vault?.holder == profile

    suspend fun isHolding(profile: Long): Boolean = withContext(Dispatchers.Main) { vault().holder == profile }

    internal suspend fun pending(profile: Long) = vault().pending[profile]

    internal suspend fun stage(profile: Long, result: Grant.Rotated?) {
        val current = vault()
        val pending = if (result == null) current.pending - profile else current.pending + (profile to result)
        if (pending != current.pending) save(current.copy(pending = pending))
    }

    /** Only the matching browser account may supply a refresh cookie. */
    internal suspend fun refreshCookie(owner: Account): String? {
        val current = vault()
        if (current.holder != owner.id) return null
        val live = snapshot()
        val saved = current.jars[owner.id].orEmpty()
        return pairedRefresh(live, owner.token) ?: pairedRefresh(saved, owner.token)
    }

    internal suspend fun install(owner: Account, grant: Grant.Rotated) {
        if (!holds(owner.id) || !session.sessions.value.owns(owner)) return
        val live = snapshot()
        val jar = if (pairedRefresh(live, owner.token) != null) live
            else vault().jars[owner.id].orEmpty()
        val manager = CookieManager.getInstance()
        val exchanged = pairedRefresh(jar, owner.token) ?: return
        for ((origin, raw) in jar) {
            for ((name, value) in listOf("oauth_token" to grant.access, "oauth_refresh_token" to grant.refresh)) {
                val previous = cookieValue(raw, name)
                if (previous != (if (name == "oauth_token") owner.token else exchanged)) continue
                val domain = if (jar.values.all { cookieValue(it, name) == previous }) "; $EVERYWHERE" else ""
                val cookie = if (value == null) "$name=; Path=/; Secure; Max-Age=0" else "$name=$value; $KEPT"
                manager.setCookie(origin, "$cookie$domain; HttpOnly")
            }
        }
        manager.flush()
        keep()
    }

    /** The jar now belongs to [profile], which just signed in there. */
    suspend fun adopt(profile: Long) = withContext(Dispatchers.Main) {
        save(vault().copy(holder = profile, pending = vault().pending - profile))
        keep()
    }

    /** Writes down the cookies of the account in the jar, which the site renews as it goes. */
    suspend fun keep() = withContext(Dispatchers.Main) {
        val now = vault()
        if (now.holder == GUEST) return@withContext
        val jar = snapshot()
        // A jar without a session is one the site signed out of; what was kept is worth more.
        if (jar.values.none { oauthTokenFromCookies(it) != null } || now.jars[now.holder] == jar) return@withContext
        save(now.copy(jars = now.jars + (now.holder to jar)))
    }

    /** Puts away what is in the jar and lays out [profile]'s cookies, which are none for a guest. */
    suspend fun open(profile: Long) = withContext(Dispatchers.Main) {
        keep()
        val manager = CookieManager.getInstance()
        // Not a session: it is what the site's bot check thinks of this phone.
        val edge = manager.getCookie(WEB_ORIGINS.last())?.let(::cookiePairs)?.firstOrNull { it.startsWith("$EDGE_COOKIE=") }
        suspendCancellableCoroutine { done -> manager.removeAllCookies { done.resume(Unit) } }
        edge?.let { manager.setCookie(WEB_ORIGINS.last(), "$it; $EVERYWHERE; $KEPT") }
        cookiesToSet(vault().jars[profile].orEmpty()).forEach { (origin, cookie) -> manager.setCookie(origin, cookie) }
        manager.flush()
        save(vault().copy(holder = profile))
    }

    suspend fun forget(profile: Long) = withContext(Dispatchers.Main) {
        val now = vault()
        save(now.copy(holder = if (now.holder == profile) GUEST else now.holder, jars = now.jars - profile, pending = now.pending - profile))
    }

    private fun snapshot(): Map<String, String> = WEB_ORIGINS.associateWith {
        CookieManager.getInstance().getCookie(it).orEmpty()
    }
}

/** Mobile and desktop cookies can have different scopes. Use a split pair
 * only when every access cookie agrees and the refresh value is unambiguous. */
internal fun pairedRefresh(jar: Map<String, String>, token: String): String? {
    val matching = jar.values.filter { oauthTokenFromCookies(it) == token }
    if (matching.isEmpty()) return null
    val direct = matching.mapNotNull { cookieValue(it, "oauth_refresh_token") }.distinct()
    if (direct.isNotEmpty()) return direct.singleOrNull()
    if (jar.values.mapNotNull(::oauthTokenFromCookies).any { it != token }) return null
    return jar.values.mapNotNull { cookieValue(it, "oauth_refresh_token") }.distinct().singleOrNull()
}

private const val EDGE_COOKIE = "datadome"
private const val EVERYWHERE = "Domain=.soundcloud.com"
private const val KEPT = "Path=/; Secure; Max-Age=31536000"

private fun cookiePairs(cookies: String): List<String> =
    cookies.split(';').map(String::trim).filter { it.contains('=') }

/**
 * A jar only says name and value. What every origin sees was set for the whole domain; what one of
 * them sees alone was set for that host.
 */
internal fun cookiesToSet(jar: Map<String, String>): List<Pair<String, String>> {
    val perOrigin = jar.mapValues { (_, cookies) -> cookiePairs(cookies).filterNot { it.startsWith("$EDGE_COOKIE=") }.toSet() }
    val shared = perOrigin.values.reduceOrNull { all, next -> all intersect next }.orEmpty()
    fun attributes(pair: String) = if (pair.startsWith("oauth_refresh_token=")) "$KEPT; HttpOnly" else KEPT
    return shared.map { perOrigin.keys.first() to "$it; $EVERYWHERE; ${attributes(it)}" } +
        perOrigin.flatMap { (origin, pairs) -> (pairs - shared).map { origin to "$it; ${attributes(it)}" } }
}
