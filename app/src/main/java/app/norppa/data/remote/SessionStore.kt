package app.norppa.data.remote

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everything the login WebView hands us: the OAuth token the site itself uses, the web session
 * cookies, and the client_id observed on the same traffic. Stored in plain SharedPreferences —
 * these are SoundCloud session credentials for a personal music client, not something we can
 * meaningfully protect without pulling in a deprecated crypto library.
 */
@Singleton
class SessionStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("norppa_session", Context.MODE_PRIVATE)

    private val _loggedIn = MutableStateFlow(accessToken != null)
    val loggedIn: StateFlow<Boolean> = _loggedIn.asStateFlow()
    private val _signInRequired = MutableStateFlow(false)
    val signInRequired: StateFlow<Boolean> = _signInRequired.asStateFlow()

    private val _userId = MutableStateFlow(prefs.getLong(KEY_USER_ID, 0L).takeIf { it > 0L })
    val userId: StateFlow<Long?> = _userId.asStateFlow()

    var accessToken: String?
        get() = prefs.getString(KEY_TOKEN, null)
        @Synchronized set(value) {
            prefs.edit().putString(KEY_TOKEN, value).apply()
            _loggedIn.value = value != null
            _signInRequired.value = false
        }

    @Synchronized
    fun refreshToken(previous: String, replacement: String) {
        if (previous != replacement && accessToken == previous) accessToken = replacement
    }

    @Synchronized
    fun requireSignIn(rejectedToken: String) {
        if (accessToken == rejectedToken) _signInRequired.value = true
    }

    var cookies: String?
        get() = prefs.getString(KEY_COOKIES, null)
        set(value) = prefs.edit().putString(KEY_COOKIES, value).apply()

    /**
     * Swap one `name=value` pair inside the stored cookie string, keeping every other cookie as it is.
     *
     * The plain HTTP client sends this string verbatim, so a cookie the WebView earns is invisible to it
     * until it is written here. That is exactly the case after a captcha is answered: the WebView's jar
     * gets a usable `datadome`, and the plain client would otherwise keep presenting the challenge token
     * it stored before — refused, with no visible reason why.
     */
    fun replaceCookie(pair: String) {
        val name = pair.substringBefore('=')
        if (name.isBlank() || '=' !in pair) return
        val current = cookies.orEmpty()
        val parts = current.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val without = parts.filterNot { it.substringBefore('=') == name }
        cookies = (without + pair).joinToString("; ")
    }

    /** "Just looking" — the user chose to browse without signing in. */
    var guest: Boolean
        get() = prefs.getBoolean(KEY_GUEST, false)
        set(value) = prefs.edit().putBoolean(KEY_GUEST, value).apply()

    var username: String?
        get() = prefs.getString(KEY_USERNAME, null)
        set(value) = prefs.edit().putString(KEY_USERNAME, value).apply()

    var avatarUrl: String?
        get() = prefs.getString(KEY_AVATAR, null)
        set(value) = prefs.edit().putString(KEY_AVATAR, value).apply()

    /**
     * Order of the liked-tracks shelf. Lives here because this is the app's only preferences file;
     * everything else in it happens to be session state.
     */
    var likedSort: String?
        get() = prefs.getString(KEY_LIKED_SORT, null)
        set(value) = prefs.edit().putString(KEY_LIKED_SORT, value).apply()

    fun setUserId(id: Long?) {
        prefs.edit().putLong(KEY_USER_ID, id ?: 0L).apply()
        _userId.value = id
    }

    @Synchronized
    fun clear() {
        prefs.edit().clear().apply()
        _loggedIn.value = false
        _signInRequired.value = false
        _userId.value = null
    }

    private companion object {
        const val KEY_TOKEN = "access_token"
        const val KEY_COOKIES = "web_cookies"
        const val KEY_USER_ID = "user_id"
        const val KEY_USERNAME = "username"
        const val KEY_AVATAR = "avatar_url"
        const val KEY_GUEST = "guest"
        const val KEY_LIKED_SORT = "liked_sort"
    }
}
