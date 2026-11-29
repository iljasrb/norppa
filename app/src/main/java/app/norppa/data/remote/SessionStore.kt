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

    private val _userId = MutableStateFlow(prefs.getLong(KEY_USER_ID, 0L).takeIf { it > 0L })
    val userId: StateFlow<Long?> = _userId.asStateFlow()

    var accessToken: String?
        get() = prefs.getString(KEY_TOKEN, null)
        set(value) {
            prefs.edit().putString(KEY_TOKEN, value).apply()
            _loggedIn.value = value != null
        }

    var cookies: String?
        get() = prefs.getString(KEY_COOKIES, null)
        set(value) = prefs.edit().putString(KEY_COOKIES, value).apply()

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

    /** Merge one `name=value` cookie into the stored web session. */
    fun putCookie(pair: String) {
        val name = pair.substringBefore('=').trim()
        if (name.isEmpty()) return
        val kept = cookies.orEmpty().split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.substringBefore('=') != name }
        cookies = (kept + pair).joinToString("; ")
    }

    fun clear() {
        prefs.edit().clear().apply()
        _loggedIn.value = false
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
