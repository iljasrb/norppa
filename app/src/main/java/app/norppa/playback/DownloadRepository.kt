package app.norppa.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import app.norppa.data.model.Track
import app.norppa.data.repo.MusicRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline = filling the same Media3 cache playback reads from, so a downloaded track simply plays
 * with no network and the download list is the cache's own index.
 */
@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val music: MusicRepository,
    private val manager: DownloadManager,
) {

    private val _busy = MutableStateFlow<Set<Long>>(emptySet())
    val busy: StateFlow<Set<Long>> = _busy.asStateFlow()

    fun downloads(): Flow<List<Download>> = flow {
        while (true) {
            emit(readAll())
            delay(1200)
        }
    }

    fun downloadedIds(): Flow<Set<Long>> = downloads().map { list ->
        list.filter { it.state == Download.STATE_COMPLETED }
            .mapNotNull { it.request.id.toLongOrNull() }
            .toSet()
    }

    private suspend fun readAll(): List<Download> = withContext(Dispatchers.IO) {
        runCatching {
            val cursor = manager.downloadIndex.getDownloads()
            try {
                buildList {
                    while (cursor.moveToNext()) add(cursor.download)
                }
            } finally {
                cursor.close()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun download(track: Track): Boolean = withContext(Dispatchers.IO) {
        val stream = music.resolveStream(track) ?: return@withContext false
        val request = DownloadRequest.Builder(track.id.toString(), Uri.parse(stream.url))
            .setMimeType(if (stream.hls) MimeTypes.APPLICATION_M3U8 else MimeTypes.AUDIO_MPEG)
            .build()
        runCatching {
            DownloadService.sendAddDownload(context, NorppaDownloadService::class.java, request, true)
        }.isSuccess
    }

    fun remove(trackId: Long) {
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
