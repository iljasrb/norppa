package app.norppa.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import app.norppa.data.SettingsStore
import app.norppa.data.local.DownloadOwnerEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.remote.SessionStore
import app.norppa.data.repo.MusicRepository
import app.norppa.data.repo.PlayableStream
import app.norppa.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** What the UI needs to draw one download: its Media3 state plus a 0..1 progress value. */
data class DownloadStatus(
    val state: Int,
    val progress: Float,
) {
    val isActive: Boolean get() = state == Download.STATE_QUEUED || state == Download.STATE_DOWNLOADING
    val isComplete: Boolean get() = state == Download.STATE_COMPLETED
}

/**
 * Offline = filling the same Media3 cache playback reads from, so a downloaded track simply plays
 * with no network. The track's own JSON rides along in the download request's `data` blob, which is
 * the only place Media3 keeps per-download metadata — that is what lets the downloads screen show a
 * title and cover instead of a numeric id.
 */
@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val music: MusicRepository,
    private val manager: DownloadManager,
    private val json: Json,
    private val db: NorppaDb,
    private val session: SessionStore,
    private val settings: SettingsStore,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val changes = MutableStateFlow(0)
    private val _pending = MutableStateFlow<Set<Long>>(emptySet())

    /** Tracks whose stream is still being resolved, before Media3 knows about the download. */
    val pending: StateFlow<Set<Long>> = _pending.asStateFlow()

    init {
        // Playback reads from the same cache the downloads fill, so a finished download has to be
        // answerable by resolveStream even if the downloads screen was never opened this session —
        // including a cold start with no connection at all.
        manager.addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(
                downloadManager: DownloadManager,
                download: Download,
                finalException: Exception?,
            ) {
                changes.update { it + 1 }
                if (download.state == Download.STATE_COMPLETED) register(download)
                else download.request.id.toLongOrNull()?.let(music::forgetDownload)
            }

            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                changes.update { it + 1 }
                download.request.id.toLongOrNull()?.let(music::forgetDownload)
            }
        })
        scope.launch(Dispatchers.IO) {
            readAll().filter { it.state == Download.STATE_COMPLETED }.forEach(::register)
        }
    }

    /** Tells playback this download is on disk, under the URI Media3 wrote it to. */
    private fun register(download: Download) {
        // The request id is the track id. Requests from older builds carry no track JSON, so the
        // metadata blob is not needed here — it only lets the downloads screen draw a title.
        val trackId = download.request.id.toLongOrNull() ?: trackOf(download)?.id ?: return
        music.rememberDownload(
            trackId,
            PlayableStream(
                url = download.request.uri.toString(),
                hls = download.request.mimeType == MimeTypes.APPLICATION_M3U8,
            ),
        )
    }

    /** Read again when Media3 reports a change, and once a second for the progress of a running download. */
    private val all: Flow<List<Download>> = flow {
        while (true) {
            val seen = changes.value
            val all = readAll()
            emit(all)
            val wait = if (all.any { !it.isTerminalState }) 1_000L else Long.MAX_VALUE
            withTimeoutOrNull(wait) { changes.first { it != seen } }
        }
    }

    /** What the profile in use has downloaded, or everything while downloads are shared. */
    fun downloads(): Flow<List<Download>> =
        combine(all, db.downloadOwners(), settings.separateDownloads, session.profile) { list, owners, apart, profile ->
            if (!apart) return@combine list
            val mine = owners.filter { it.owner == profile }.mapTo(HashSet()) { it.trackId.toString() }
            list.filter { it.request.id in mine }
        }

    /** What nobody owns yet goes to the profile in use. The files are never stored twice. */
    suspend fun setSeparate(separate: Boolean) {
        if (separate) {
            val owned = db.downloadOwners().first().mapTo(HashSet()) { it.trackId }
            val profile = session.profile.value
            db.addDownloadOwners(
                readAll().mapNotNull { it.request.id.toLongOrNull() }.filterNot { it in owned }
                    .map { DownloadOwnerEntity(profile, it) },
            )
        }
        settings.setSeparateDownloads(separate)
    }

    fun statuses(): Flow<Map<Long, DownloadStatus>> = downloads().map { list ->
        list.mapNotNull { download ->
            val id = download.request.id.toLongOrNull() ?: return@mapNotNull null
            id to DownloadStatus(download.state, (download.percentDownloaded / 100f).coerceIn(0f, 1f))
        }.toMap()
    }

    /** The track a download belongs to, recovered from the request's data blob. */
    fun trackOf(download: Download): Track? {
        val bytes = download.request.data ?: return null
        if (bytes.isEmpty()) return null
        return runCatching { json.decodeFromString(Track.serializer(), String(bytes)) }.getOrNull()
    }

    private suspend fun readAll(): List<Download> = withContext(Dispatchers.IO) {
        runCatching {
            val cursor = manager.downloadIndex.getDownloads()
            try {
                buildList { while (cursor.moveToNext()) add(cursor.download) }
            } finally {
                cursor.close()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun download(track: Track): Boolean {
        val profile = session.profile.value
        val apart = settings.separateDownloads.value
        if (apart) db.addDownloadOwners(listOf(DownloadOwnerEntity(profile, track.id)))
        val started = fetch(track)
        if (apart && !started) db.deleteDownloadOwner(track.id, profile)
        return started
    }

    private suspend fun fetch(track: Track): Boolean = withContext(Dispatchers.IO) {
        // Already on disk: resolveStream would hand back the cached URI, which is not something to
        // download again.
        if (music.isDownloaded(track.id)) return@withContext true
        val stream = music.resolveStream(track) ?: return@withContext false
        // The cache holds encrypted segments, but we have no persistent offline license.
        if (stream.isDrm) return@withContext false
        val request = DownloadRequest.Builder(track.id.toString(), Uri.parse(stream.url))
            .setMimeType(if (stream.hls) MimeTypes.APPLICATION_M3U8 else MimeTypes.AUDIO_MPEG)
            .setData(json.encodeToString(Track.serializer(), track).toByteArray())
            .build()
        _pending.update { it + track.id }
        val sent = runCatching {
            DownloadService.sendAddDownload(context, NorppaDownloadService::class.java, request, true)
        }.isSuccess
        // Hold the spinner until Media3 actually reports the download, so the UI never flickers back
        // to the "not downloaded" icon for the ~second the request sits in the service queue.
        for (attempt in 0 until 20) {
            if (runCatching { manager.downloadIndex.getDownload(track.id.toString()) }.getOrNull() != null) {
                break
            }
            delay(100)
        }
        _pending.update { it - track.id }
        sent
    }

    /** The file goes when nobody else has it among their downloads. */
    fun remove(trackId: Long) {
        val profile = session.profile.value
        scope.launch {
            if (settings.separateDownloads.value) db.deleteDownloadOwner(trackId, profile)
            else db.deleteDownloadOwners(trackId)
            if (!db.isDownloadOwned(trackId)) delete(trackId)
        }
    }

    /** For an account that leaves the phone. Shared downloads stay. */
    suspend fun removeAllOf(profile: Long) {
        db.downloadOwners().first().filter { it.owner == profile }.forEach { row ->
            db.deleteDownloadOwner(row.trackId, profile)
            if (settings.separateDownloads.value && !db.isDownloadOwned(row.trackId)) delete(row.trackId)
        }
    }

    private fun delete(trackId: Long) {
        _pending.update { it - trackId }
        runCatching {
            DownloadService.sendRemoveDownload(
                context,
                NorppaDownloadService::class.java,
                trackId.toString(),
                false,
            )
        }
    }
}
