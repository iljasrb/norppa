package app.norppa.ui.screens

import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.attempt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.delay
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.norppa.cast.CastDevice
import app.norppa.cast.CastManager
import app.norppa.cast.CastState
import app.norppa.data.SettingsStore
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.repo.ExportProgress
import app.norppa.data.repo.ExportResult
import app.norppa.data.repo.LibraryRepository
import app.norppa.data.repo.OriginalDownloadRepository
import app.norppa.data.scrobble.ScrobbleAccountStore
import app.norppa.data.scrobble.ScrobblePreview
import app.norppa.data.scrobble.Scrobbler
import app.norppa.playback.DownloadRepository
import app.norppa.playback.DownloadStatus
import app.norppa.playback.PlaybackConnection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A track's title and artist as smart scrobbling reads them. */
data class SmartNames(val trackId: Long, val title: String, val artist: String)

private const val SMART_NAMES_AFTER_MS = 900L

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val session: SessionStore,
    private val downloads: DownloadRepository,
    private val originals: OriginalDownloadRepository,
    private val playback: PlaybackConnection,
    private val scrobbler: Scrobbler,
    private val accounts: ScrobbleAccountStore,
    private val settings: SettingsStore,
    private val cast: CastManager,
) : ViewModel() {

    /** Receivers found on the LAN; discovery runs while the cast dialog is open. */
    val castDevices: StateFlow<List<CastDevice>> = cast.devices

    val castState: StateFlow<CastState> = cast.state

    val coverBackdrop: StateFlow<Boolean> = settings.coverBackdrop

    /** The settings toggle; off hides the cast button and stops discovery. */
    val castEnabled: StateFlow<Boolean> = settings.castEnabled

    fun startCastDiscovery() = cast.startDiscovery()

    fun stopCastDiscovery() = cast.stopDiscovery()

    fun castTo(device: CastDevice) = playback.castTo(device)

    fun audioPath(trackId: Long) = playback.audioPath(trackId)

    fun disconnectCast() = playback.disconnectCast()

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

    /**
     * The tracks this account has reposted. One bulk call on start (`me/track_reposts/ids`) answers
     * for all of them, so the button is filled before it is first tapped.
     */
    val repostedIds: StateFlow<Set<Long>> = library.repostedIds

    init {
        // This outlives the pages, and with them a change of account.
        viewModelScope.launch {
            session.profile.collectLatest {
                _playlists.value = null
                attempt { library.syncReposts() }
            }
        }
    }

    /** Per-track download state, so the player's download button can show live progress. */
    val downloadStatuses: StateFlow<Map<Long, DownloadStatus>> = downloads.statuses().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(3_000),
        emptyMap(),
    )

    /** Tracks whose stream is still being resolved (spinner between tap and first byte). */
    val pendingDownloads: StateFlow<Set<Long>> = downloads.pending

    /** A preview belongs to the track that was current when the work started. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val scrobblePreview: StateFlow<Pair<Long, ScrobblePreview>?> = combine(
        playback.state.map { it.current }.distinctUntilChanged(),
        accounts.accounts.map { list -> list.any { it.enabled && it.connected } },
        settings.smartScrobble,
        settings.scrobblingEnabled,
        scrobbler.answered,
    ) { track, listening, smart, enabled, _ -> track.takeIf { enabled && (listening || smart) } }
        .combine(settings.useVersionArtist) { track, _ -> track }
        .mapLatest { track ->
            track?.let { scrobbler.preview(it)?.let { preview -> track.id to preview } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The track out of a mix that is playing now, and how it is read. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val scrobblePart: StateFlow<Pair<Track, ScrobblePreview>?> = combine(
        combine(playback.state, settings.scrobbleChapters) { state, _ ->
            state.current?.let { scrobbler.partAt(it, state.positionMs) }
        }.distinctUntilChanged(),
        accounts.accounts,
        settings.smartScrobble,
        scrobbler.answered,
    ) { part, _, _, _ -> part }
        .mapLatest { part -> part?.let { scrobbler.preview(it)?.let { preview -> part to preview } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * The names smart scrobbling reads out of the upload, for the player to show. A track that has just
     * started keeps its own names for a moment, so that the change can be seen.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val smartNames: StateFlow<SmartNames?> = flow {
        var seen: Long? = null
        emitAll(
            scrobblePreview.transformLatest { preview ->
                val names = preview?.takeIf { it.second.smart }
                    ?.let { (id, reading) -> SmartNames(id, reading.title, reading.artist) }
                if (names != null && names.trackId != seen) {
                    emit(null)
                    delay(SMART_NAMES_AFTER_MS)
                    seen = names.trackId
                }
                emit(names)
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

    /** A repost write in flight, so the button can spin instead of accepting a second tap. */
    private val _repostBusy = MutableStateFlow(false)
    val repostBusy: StateFlow<Boolean> = _repostBusy.asStateFlow()

    /** Repost, or take the repost back. The button flips first and rolls back if SoundCloud refuses. */
    fun toggleRepost(track: Track) = setReposted(track, track.id !in library.repostedIds.value)

    /** Repost with a line of text above it, which only exists once the repost does. */
    fun repostWithCaption(track: Track, caption: String) = setReposted(track, true, caption)

    private fun setReposted(track: Track, reposted: Boolean, caption: String? = null) {
        if (_repostBusy.value) return
        _repostBusy.value = true
        viewModelScope.launch {
            val ok = runCatching {
                if (caption == null) library.setTrackReposted(track, reposted)
                else library.setTrackReposted(track, reposted, caption)
            }.getOrDefault(false)
            _repostBusy.value = false
            playback.showMessage(
                when {
                    ok && reposted -> "Reposted to your profile"
                    ok -> "Repost removed"
                    reposted -> "Couldn’t repost this track"
                    else -> "Couldn’t remove the repost"
                },
            )
        }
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
