package app.norppa.data.scrobble

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Per-service credentials and sessions. Each service is set up by its own user — Last.fm and Libre.fm
 * with an API key and shared secret they registered themselves, ListenBrainz with a user token — so
 * nothing here is baked into the APK.
 *
 * The prefs file is separate from `norppa_session` because signing out of SoundCloud must not throw
 * away a scrobbling session, and separate from `norppa_settings` because these are secrets.
 */
@Singleton
class ScrobbleAccountStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("norppa_scrobbling", Context.MODE_PRIVATE)

    /** Last failure per service, shown once in settings and never written to disk. */
    private val errors = ConcurrentHashMap<ScrobbleService, String>()

    private val _accounts = MutableStateFlow(readAccounts())
    val accounts: StateFlow<List<ScrobbleAccount>> = _accounts.asStateFlow()

    fun account(service: ScrobbleService): ScrobbleAccount =
        _accounts.value.firstOrNull { it.service == service } ?: ScrobbleAccount(service)

    fun apiKey(service: ScrobbleService): String? = prefs.getString(key(service, "api_key"), null)

    fun secret(service: ScrobbleService): String? = prefs.getString(key(service, "secret"), null)

    fun sessionKey(service: ScrobbleService): String? = prefs.getString(key(service, "session"), null)

    fun token(service: ScrobbleService): String? = prefs.getString(key(service, "token"), null)

    fun setEnabled(service: ScrobbleService, enabled: Boolean) {
        prefs.edit().putBoolean(key(service, "enabled"), enabled).apply()
        publish()
    }

    /** The key and secret are kept across a disconnect: reconnecting should be one tap, not a form. */
    fun setCredentials(service: ScrobbleService, apiKey: String, secret: String) {
        prefs.edit()
            .putString(key(service, "api_key"), apiKey)
            .putString(key(service, "secret"), secret)
            .apply()
        publish()
    }

    fun setSession(service: ScrobbleService, sessionKey: String, username: String) {
        prefs.edit()
            .putString(key(service, "session"), sessionKey)
            .putString(key(service, "user"), username)
            .putBoolean(key(service, "enabled"), true)
            .apply()
        errors.remove(service)
        publish()
    }

    fun setToken(service: ScrobbleService, token: String, username: String) {
        prefs.edit()
            .putString(key(service, "token"), token)
            .putString(key(service, "user"), username)
            .putBoolean(key(service, "enabled"), true)
            .apply()
        errors.remove(service)
        publish()
    }

    /** Forget the session, keep the key and secret, and stop submitting. */
    fun disconnect(service: ScrobbleService) {
        prefs.edit()
            .remove(key(service, "session"))
            .remove(key(service, "token"))
            .remove(key(service, "user"))
            .putBoolean(key(service, "enabled"), false)
            .apply()
        errors.remove(service)
        publish()
    }

    fun setError(service: ScrobbleService, message: String?) {
        if (message == null) errors.remove(service) else errors[service] = message
        publish()
    }

    private fun publish() {
        _accounts.value = readAccounts()
    }

    private fun readAccounts(): List<ScrobbleAccount> = ScrobbleService.entries.map { service ->
        val enabled = prefs.getBoolean(key(service, "enabled"), false)
        val username = prefs.getString(key(service, "user"), null)
        val error = errors[service]
        if (service.isAudioscrobbler) {
            val session = prefs.getString(key(service, "session"), null)
            ScrobbleAccount(
                service = service,
                enabled = enabled,
                configured = !apiKey(service).isNullOrBlank() && !secret(service).isNullOrBlank(),
                connected = !session.isNullOrBlank(),
                username = username,
                error = error,
            )
        } else {
            val token = prefs.getString(key(service, "token"), null)
            ScrobbleAccount(
                service = service,
                enabled = enabled,
                configured = !token.isNullOrBlank(),
                connected = !token.isNullOrBlank(),
                username = username,
                error = error,
            )
        }
    }

    private fun key(service: ScrobbleService, name: String): String = when (service) {
        ScrobbleService.LASTFM -> "lastfm_$name"
        ScrobbleService.LIBREFM -> "librefm_$name"
        ScrobbleService.LISTENBRAINZ -> "listenbrainz_$name"
    }
}
