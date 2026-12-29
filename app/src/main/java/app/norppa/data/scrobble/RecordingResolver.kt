package app.norppa.data.scrobble

import android.util.Log
import app.norppa.data.SettingsStore
import app.norppa.data.model.Track
import app.norppa.data.scrobble.parse.Text
import app.norppa.di.ApplicationScope
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class Recording(val artist: String, val title: String, val identity: ScrobbleIdentity?) {
    val credits = identity?.artistCredits?.ifEmpty { Text.creditNames(artist) } ?: Text.creditNames(artist)
}

/** The player, lyrics and submissions read the same recording without modifying the upload. */
@Singleton
class RecordingResolver @Inject constructor(
    private val smartScrobble: TrackNormalizer,
    private val settings: SettingsStore,
    private val accounts: ScrobbleAccountStore,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val enabled get() = settings.smartScrobble.value && settings.scrobblingEnabled.value

    internal suspend fun resolve(track: Track, allowNetwork: Boolean): Recording? {
        val identity = if (enabled) {
            val result = smartScrobble.normalize(track, allowNetwork)
            if (settings.useVersionArtist.value) result.withVersionArtistCredit() else result
        } else null
        val artist = (identity?.artist ?: track.publisher_metadata?.artist?.takeIf { it.isNotBlank() } ?: track.artist).trim()
        val title = (identity?.title ?: track.title).trim()
        return if (artist.isBlank() || title.isBlank()) null else Recording(artist, title, identity)
    }

    private val _answered = MutableStateFlow(0)
    val changes = combine(_answered, settings.smartScrobble, settings.scrobblingEnabled, settings.useVersionArtist) {
        _, _, _, _ -> Unit
    }

    internal fun corrected() {
        askingFor = null
        _answered.update { it + 1 }
    }

    internal fun forget(trackId: Long? = null) {
        if (trackId == null) asked.clear() else asked.remove(trackId)
        corrected()
    }

    /** The track MusicBrainz is being asked about right now, if any — the wave turns for it. */
    @Volatile private var askingFor: Long? = null

    /**
     * Tracks already taken to the catalogue in this session. A miss is remembered for a week anyway;
     * this only stops the same thin reading from being asked twice while the sheet is open.
     */
    private val asked = Collections.synchronizedSet(LinkedHashSet<Long>())

    suspend fun preview(track: Track): ScrobblePreview? {
        val smart = enabled
        val (audio, trace, parts) = withContext(Dispatchers.Default) {
            val audio = resolve(track, allowNetwork = false) ?: return@withContext null
            val trace = if (smart) smartScrobble.trace(track) else null
            val parts = if (settings.scrobbleChapters.value) chapterTracks(track).count { it.second != null } else 0
            Triple(audio, trace, parts)
        } ?: return null
        val asking = trace != null && askQuietly(track, trace)
        val asks = trace?.wantsCatalogue == true
        return ScrobblePreview(
            artist = audio.artist,
            artistCount = audio.credits.size,
            title = audio.title,
            smart = smart,
            pending = smart && asks && !asking && track.id !in asked,
            trace = trace?.copy(asking = asking),
            connected = accounts.accounts.value.any { it.enabled && it.connected },
            leadArtist = if (settings.leadArtistOnly.value) leadArtistOf(audio.artist, audio.credits) else audio.artist,
            doubtful = smart && audio.identity?.doubtful == true && trace?.corrected != true,
            chapters = parts,
        )
    }

    /** Other ways to read [track], for a listener who doubts the one it got. */
    suspend fun alternatives(track: Track): List<Pair<String, String>> = smartScrobble.alternatives(track)

    /**
     * Start the dialogue for a thin reading, once, and report whether it is now running. The request
     * lives in the application scope, so closing the sheet does not throw its answer away.
     */
    private fun askQuietly(track: Track, trace: ScrobbleTrace): Boolean {
        if (!trace.wantsCatalogue) return askingFor == track.id
        if (askingFor == track.id) return true
        if (!asked.add(track.id)) return false
        if (asked.size > 512) asked.clear()
        askingFor = track.id
        lookup(track, preview = true)
        return true
    }

    internal fun lookup(track: Track, preview: Boolean = false) = scope.launch(Dispatchers.IO) {
        try {
            smartScrobble.normalize(track, allowNetwork = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Log.d("NorppaScrobble", "MusicBrainz lookup failed for ${track.id}", failed)
        } finally {
            if (preview && askingFor == track.id) askingFor = null
            _answered.update { it + 1 }
        }
    }
}
