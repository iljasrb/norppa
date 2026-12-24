package app.norppa.data.remote

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * The accounts on this phone, and shortcuts to the one in use. Changing which one that is goes through
 * [app.norppa.data.Accounts], because more than this has to follow.
 *
 * Plain SharedPreferences: these are session credentials for a personal music client, not something
 * that can be meaningfully protected without pulling in a deprecated crypto library.
 */
@Singleton
class SessionStore @Inject constructor(@ApplicationContext context: Context, private val json: Json) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("norppa_session", Context.MODE_PRIVATE)

    private val _sessions = MutableStateFlow(read(context))
    val sessions: StateFlow<Sessions> = _sessions.asStateFlow()

    private val _profile = MutableStateFlow(_sessions.value.profile)

    /** The account in use, or [GUEST]. */
    val profile: StateFlow<Long> = _profile.asStateFlow()

    private val _loggedIn = MutableStateFlow(accessToken != null)
    val loggedIn: StateFlow<Boolean> = _loggedIn.asStateFlow()

    private val _signInRequired = MutableStateFlow(false)
    val signInRequired: StateFlow<Boolean> = _signInRequired.asStateFlow()

    val accessToken: String? get() = _sessions.value.active?.token
    val userId: Long? get() = _sessions.value.active?.id
    val cookies: String? get() = _sessions.value.active?.cookies

    /** Order of the liked-tracks shelf, for every account. */
    var likedSort: String?
        get() = prefs.getString(KEY_LIKED_SORT, null)
        set(value) = prefs.edit { putString(KEY_LIKED_SORT, value) }

    @Synchronized
    fun update(edit: (Sessions) -> Sessions) {
        val old = _sessions.value
        val new = edit(old)
        if (new == old) return
        prefs.edit { putString(KEY_SESSIONS, json.encodeToString(Sessions.serializer(), new)) }
        _sessions.value = new
        if (new.active?.token != old.active?.token) _signInRequired.value = false
        _loggedIn.value = new.active != null
        _profile.value = new.profile
    }

    /** The site replaced a token. The account it belonged to may no longer be the one in use. */
    fun refreshToken(previous: String, replacement: String) = update { sessions ->
        val owner = sessions.accounts.firstOrNull { it.token == previous } ?: return@update sessions
        sessions.edited(owner.id) { it.copy(token = replacement) }
    }

    @Synchronized
    fun requireSignIn(rejectedToken: String) {
        if (accessToken == rejectedToken) _signInRequired.value = true
    }

    fun setCookies(cookies: String) = update { it.edited(it.profile) { account -> account.copy(cookies = cookies) } }

    /**
     * Swaps one `name=value` pair in the cookies of the account in use. The plain HTTP client sends that
     * string verbatim, so a cookie the WebView earns is invisible to it until it is written here.
     */
    fun replaceCookie(pair: String) {
        val name = pair.substringBefore('=').trim()
        if (name.isEmpty()) return
        val others = cookies.orEmpty().split(';').map(String::trim)
            .filter { it.isNotEmpty() && it.substringBefore('=') != name }
        setCookies((others + pair).joinToString("; "))
    }

    private fun read(context: Context): Sessions {
        prefs.getString(KEY_SESSIONS, null)?.let { saved ->
            attempt { json.decodeFromString(Sessions.serializer(), saved) }?.let { return it }
        }
        return adoptSingleAccount(context)
    }

    /** Earlier versions held one account, and kept searches and the last track for whoever used the app. */
    private fun adoptSingleAccount(context: Context): Sessions {
        val token = prefs.getString("access_token", null)
        val id = prefs.getLong("user_id", 0L)
        val sessions = if (token != null && id > 0L) {
            val account = Account(
                id = id,
                token = token,
                cookies = prefs.getString("web_cookies", null),
                username = prefs.getString("username", null),
                avatarUrl = prefs.getString("avatar_url", null),
            )
            Sessions(listOf(account), id)
        } else {
            Sessions(guest = prefs.getBoolean("guest", false))
        }
        for ((file, key) in listOf("norppa_search" to "recent", "norppa_last_played" to "last")) {
            val old = context.getSharedPreferences(file, Context.MODE_PRIVATE)
            val value = old.getString(key, null) ?: continue
            old.edit { putString(profileKey(key, sessions.profile), value).remove(key) }
        }
        prefs.edit {
            putString(KEY_SESSIONS, json.encodeToString(Sessions.serializer(), sessions))
            listOf("access_token", "web_cookies", "user_id", "username", "avatar_url", "guest").forEach(::remove)
        }
        return sessions
    }

    private companion object {
        const val KEY_SESSIONS = "sessions"
        const val KEY_LIKED_SORT = "liked_sort"
    }
}

/** Where a preference that each profile has for itself is kept. */
internal fun profileKey(key: String, profile: Long): String = "${key}_$profile"
