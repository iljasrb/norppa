package app.norppa.data

import android.content.Context
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.profileKey
import app.norppa.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The last thing played: a track, and the playlist, album or mix it was played from, if any. */
@Serializable
data class LastPlayed(val track: Track, val playlist: Playlist? = null, val at: Long = 0L)

/** Kept on the device for each profile, because no server says what a track was played from. */
@Singleton
class LastPlayedStore @Inject constructor(
    @ApplicationContext context: Context,
    private val json: Json,
    private val session: SessionStore,
    @ApplicationScope scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("norppa_last_played", Context.MODE_PRIVATE)

    private val _last = MutableStateFlow(load())
    val last: StateFlow<LastPlayed?> = _last.asStateFlow()

    init {
        scope.launch { session.profile.collect { _last.value = load() } }
    }

    private fun load(): LastPlayed? = prefs.getString(profileKey(KEY, session.profile.value), null)
        ?.let { runCatching { json.decodeFromString<LastPlayed>(it) }.getOrNull() }

    fun erase(profile: Long) = prefs.edit().remove(profileKey(KEY, profile)).apply()

    fun remember(track: Track, playlist: Playlist?) {
        // The tracks of a playlist can be a megabyte, and are read again when it is opened anyway.
        val played = LastPlayed(track, playlist?.copy(tracks = null), System.currentTimeMillis())
        _last.value = played
        prefs.edit().putString(profileKey(KEY, session.profile.value), json.encodeToString(LastPlayed.serializer(), played)).apply()
    }

    private companion object {
        const val KEY = "last"
    }
}
