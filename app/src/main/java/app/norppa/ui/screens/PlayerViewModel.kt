package app.norppa.ui.screens

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.data.SettingsStore
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.repo.ExportProgress
import app.norppa.data.repo.ExportResult
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.OriginalDownloadRepository
import app.norppa.playback.DownloadRepository
import app.norppa.playback.DownloadStatus
import app.norppa.data.scrobble.ScrobbleAccountStore
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.data.scrobble.Scrobbler
import app.norppa.playback.PlaybackConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val downloads: DownloadRepository,
    private val originals: OriginalDownloadRepository,
    private val playback: PlaybackConnection,
    private val scrobbler: Scrobbler,
    private val accounts: ScrobbleAccountStore,
    private val settings: SettingsStore,
) : ViewModel() {

    /** Original-file exports in flight, keyed by track id; a separate thing from the offline cache. */
    val exports: StateFlow<Map<Long, ExportProgress>> = originals.exports

    /** Whether this track has an original file to download at all. */
    fun hasOriginal(track: Track): Boolean = originals.available(track)

    private val _askForFolder = MutableStateFlow<Track?>(null)

    /**
     * An export has nowhere to go until a folder is picked, and the folder is asked for per download
     * rather than remembered: a file leaves the app's world, so where it lands is the user's choice
     * each time. The screen opens the picker and calls [exportTo].
     */
    val askForFolder: StateFlow<Track?> = _askForFolder.asStateFlow()

    fun consumeFolderRequest() {
        _askForFolder.value = null
    }

    fun exportOriginal(track: Track) {
        if (!originals.available(track)) {
            playback.showMessage("This track has no file to download")
            return
        }
        _askForFolder.value = track
    }

    fun exportTo(folder: Uri, folderName: String?) {
        val track = _askForFolder.value ?: return
        _askForFolder.value = null
        viewModelScope.launch {
            when (val result = originals.export(track, folder)) {
                is ExportResult.Saved -> playback.showMessage(
                    "Exported “${result.name}”" + (folderName?.let { " to $it" } ?: ""),
                )
                ExportResult.Refused -> playback.showMessage("SoundCloud has no file to download for this track")
                ExportResult.Busy -> playback.showMessage("That track is already being exported")
                ExportResult.Failed -> playback.showMessage("Could not save the file — check the folder")
            }
        }
    }

    private val _playlists = MutableStateFlow<List<Playlist>?>(null)
    /** Null until the add-to-playlist dialog asks for the list. */
    val playlists: StateFlow<List<Playlist>?> = _playlists.asStateFlow()

    val likedIds: StateFlow<Set<Long>> = library.likedIds

    /** Shown as the animated mark under the player's seek bar while the normaliser is on. */
    val smartScrobbleOn: StateFlow<Boolean> = combine(settings.smartScrobble, settings.scrobblingEnabled) { smart, on ->
        smart && on
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), settings.smartScrobble.value && settings.scrobblingEnabled.value)

    /** Per-track download state, so the player's download button can show live progress. */
    val downloadStatuses: StateFlow<Map<Long, DownloadStatus>> = downloads.statuses().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(3_000),
        emptyMap(),
    )

    /** Tracks whose stream is still being resolved (spinner between tap and first byte). */
    val pendingDownloads: StateFlow<Set<Long>> = downloads.pending

    /**
     * What the next scrobble of the current track would say, or null when no service would receive
     * one. Recomputed when the track changes, when a service is connected or switched off, and when
     * the smart-scrobbling switch moves — never by talking to the network.
     */
    val scrobblePreview: StateFlow<ScrobblePreview?> = combine(
        playback.state.map { it.current }.distinctUntilChanged(),
        accounts.accounts.map { list -> list.any { it.enabled && it.connected } },
        settings.smartScrobble,
        settings.scrobblingEnabled,
        // Every catalogue answer, and every correction, redraws the sheet: a verdict that arrives
        // while it is open replaces the reading it was showing.
        scrobbler.answered,
        // Smart scrobbling on is reason enough to show what it reads: the reasoning is worth seeing
        // before any account is connected, and the sheet says plainly that nothing is being sent.
    ) { track, listening, smart, on, _ -> track.takeIf { on && (listening || smart) } }
        .mapLatest { track -> track?.let { scrobbler.preview(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Whether the sheet should already have a Scrobbling section, before the reading itself has been
     * worked out. The trace is a database read plus a parse, so it lands a beat after the sheet opens;
     * reserving the section keeps the details below it from jumping when it arrives.
     */
    val scrobbleSection: StateFlow<Boolean> = combine(
        playback.state.map { it.current },
        accounts.accounts.map { list -> list.any { it.enabled && it.connected } },
        settings.smartScrobble,
        settings.scrobblingEnabled,
    ) { track, listening, smart, on -> on && track != null && (listening || smart) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The listener says the artist or title is wrong; typed in the sheet, remembered for good. */
    fun correctScrobble(track: Track, artist: String, title: String) {
        viewModelScope.launch { scrobbler.correct(track, artist, title) }
    }

    /** Take a correction back and let the parser read the track again. */
    fun forgetScrobbleCorrection(trackId: Long) {
        viewModelScope.launch { scrobbler.forgetCorrection(trackId) }
    }

    fun toggleLike(track: Track) {
        viewModelScope.launch { library.toggleLike(track) }
    }

    fun download(track: Track) {
        viewModelScope.launch { downloads.download(track) }
    }

    fun removeDownload(trackId: Long) = downloads.remove(trackId)

    fun loadPlaylists(refresh: Boolean = false) {
        if (!refresh && _playlists.value != null) return
        viewModelScope.launch {
            _playlists.value = runCatching { library.myPlaylists() }.getOrDefault(emptyList())
        }
    }

    fun addToPlaylist(playlistId: Long, playlistTitle: String, track: Track) {
        viewModelScope.launch {
            val ok = library.addToPlaylist(playlistId, listOf(track.id))
            if (ok) {
                playback.showMessage("Added to “$playlistTitle”")
                loadPlaylists(refresh = true)
            } else {
                playback.showMessage("Could not add to “$playlistTitle”")
            }
        }
    }

    fun createPlaylistWith(title: String, track: Track) {
        viewModelScope.launch {
            val created = library.createPlaylist(title, listOf(track.id))
            if (created != null) {
                playback.showMessage("Created “${created.title}”")
                loadPlaylists(refresh = true)
            } else {
                playback.showMessage("Could not create the playlist")
            }
        }
    }

}
