package app.norppa.data

import android.content.Context
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The last thing played: a track, and the playlist, album or mix it was played from, if any. */
@Serializable
data class LastPlayed(val track: Track, val playlist: Playlist? = null, val at: Long = 0L)

/** Kept on the device, because no server says what a track was played from. */
@Singleton
class LastPlayedStore @Inject constructor(
    @ApplicationContext context: Context,
    private val json: Json,
) {
    private val prefs = context.getSharedPreferences("norppa_last_played", Context.MODE_PRIVATE)

    private val _last = MutableStateFlow(
        prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString<LastPlayed>(it) }.getOrNull() },
    )
    val last: StateFlow<LastPlayed?> = _last.asStateFlow()

    fun remember(track: Track, playlist: Playlist?) {
        // The tracks of a playlist can be a megabyte, and are read again when it is opened anyway.
        val played = LastPlayed(track, playlist?.copy(tracks = null), System.currentTimeMillis())
        _last.value = played
        prefs.edit().putString(KEY, json.encodeToString(LastPlayed.serializer(), played)).apply()
    }

    private companion object {
        const val KEY = "last"
    }
}
