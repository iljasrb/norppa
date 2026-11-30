package app.norppa.data.repo

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.norppa.data.model.Track
import app.norppa.data.remote.SoundCloudApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** One export in flight, or the last one that finished for a track. */
data class ExportProgress(
    val trackId: Long,
    val bytes: Long = 0L,
    /** -1 while the server has not said how large the file is. */
    val total: Long = -1L,
) {
    val fraction: Float
        get() = when {
            total > 0L -> (bytes.toFloat() / total).coerceIn(0f, 1f)
            else -> 0f
        }
}

sealed interface ExportResult {
    /** [name] is the file as it now sits in the folder. */
    data class Saved(val name: String) : ExportResult
    /** The artist allows no more downloads, or SoundCloud refused the request. */
    data object Refused : ExportResult
    /** This track is already on its way out; one copy at a time is enough. */
    data object Busy : ExportResult
    /** The link was issued, but the bytes could not be written or fetched. */
    data object Failed : ExportResult
}

/**
 * Downloads a track's original file — the one the artist uploaded — into a folder the user picks
 * for that download, as a plain file they own. Deliberately unrelated to the offline cache:
 * [app.norppa.playback.DownloadRepository] fills a Media3 cache for playing inside the app, while an
 * export is a single copy that leaves the app's world (it can be moved, shared, or played by any
 * other app). Nothing about it is stored in the database, so the files outlive the app and need no
 * bookkeeping.
 *
 * Only tracks the artist marked downloadable carry one; the API answers
 * `GET tracks/{id}/download` with a signed S3 URL that expires in about two minutes, so the link is
 * resolved and consumed in one go. The file is streamed to the folder rather than buffered — these
 * are full-quality masters, a few minutes of audio can be a hundred megabytes.
 */
@Singleton
class OriginalDownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SoundCloudApi,
) {

    private val resolver: ContentResolver get() = context.contentResolver

    private val _exports = MutableStateFlow<Map<Long, ExportProgress>>(emptyMap())

    /** Exports in flight, by track id, so the player can show how far along one is. */
    val exports: StateFlow<Map<Long, ExportProgress>> = _exports.asStateFlow()

    /**
     * File transfer only: this client never talks to the API, it reads a pre-signed URL. Read
     * timeout is unlimited on purpose — a 100 MB master on a slow connection is minutes of work.
     */
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private fun isExporting(trackId: Long): Boolean = _exports.value.containsKey(trackId)

    /** Whether this track has an original file at all. */
    fun available(track: Track): Boolean = track.downloadable && track.has_downloads_left != false

    suspend fun export(track: Track, folder: Uri): ExportResult = withContext(Dispatchers.IO) {
        if (!available(track)) return@withContext ExportResult.Refused
        if (isExporting(track.id)) return@withContext ExportResult.Busy

        val signed = runCatching { api.trackDownload(track.id) }.getOrNull()?.redirectUri
            ?.takeIf { it.isNotBlank() }
            ?: return@withContext ExportResult.Refused

        _exports.update { it + (track.id to ExportProgress(track.id)) }
        try {
            val response = runCatching { client.newCall(Request.Builder().url(signed).build()).execute() }
                .getOrNull()
                ?: return@withContext ExportResult.Failed
            response.use {
                if (!response.isSuccessful) return@withContext ExportResult.Refused
                val body = response.body ?: return@withContext ExportResult.Failed
                val mime = body.contentType()?.toString()?.substringBefore(';')?.trim() ?: "audio/mpeg"
                val name = fileName(track, response.header("Content-Disposition"), mime)
                val document = createDocument(folder, mime, name)
                    ?: return@withContext ExportResult.Failed
                val written = runCatching {
                    body.byteStream().use { input ->
                        resolver.openOutputStream(document)?.use { output ->
                            copy(track.id, input, output, body.contentLength())
                        } ?: throw IllegalStateException("the folder refused the file")
                    }
                }.isSuccess
                if (!written) {
                    // A half-written document must not be left behind looking like a finished download.
                    runCatching { DocumentsContract.deleteDocument(resolver, document) }
                    return@withContext ExportResult.Failed
                }
                ExportResult.Saved(documentName(document) ?: name)
            }
        } finally {
            clear(track.id)
        }
    }

    private fun clear(trackId: Long) = _exports.update { it - trackId }

    private fun copy(trackId: Long, input: InputStream, output: OutputStream, total: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var written = 0L
        var lastReport = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            written += read
            // Progress is a UI signal, not a log: a report per 1% of a large file or per 512 KB of an
            // unknown-size one is plenty, and keeps the flow from turning into a hot loop.
            val step = if (total > 0L) (total / 100).coerceAtLeast(MIN_STEP) else MIN_STEP
            if (written - lastReport >= step) {
                lastReport = written
                _exports.update { it + (trackId to ExportProgress(trackId, written, total)) }
            }
        }
        output.flush()
        _exports.update { it + (trackId to ExportProgress(trackId, written, if (total > 0L) total else written)) }
    }

    /**
     * Creates the file inside the picked tree. Exporting the same track twice is a normal thing to
     * do: most document providers de-duplicate the name themselves ("… v1.wav (1)"), and the ones
     * that refuse instead get one retry under a numbered name.
     */
    private fun createDocument(folder: Uri, mime: String, name: String): Uri? {
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            folder,
            DocumentsContract.getTreeDocumentId(folder),
        )
        fun create(candidate: String): Uri? = runCatching {
            DocumentsContract.createDocument(resolver, parent, mime, candidate)
        }.getOrNull()
        create(name)?.let { return it }
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        val numbered = if (extension.isBlank()) "$base (2)" else "$base (2).$extension"
        return create(numbered)
    }

    private fun documentName(document: Uri): String? = runCatching {
        resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    /**
     * The server states the real filename in `Content-Disposition`'s RFC 5987 `filename*` form
     * (`filename*=utf-8''Artist%20-%20Title.wav`); anything else falls back to the track's own name.
     */
    private fun fileName(track: Track, disposition: String?, mime: String): String {
        val stated = disposition?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("filename*=", ignoreCase = true) }
            ?.substringAfter("''", "")
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }.getOrNull() }
        val fallback = listOfNotNull(track.user?.username?.takeIf { it.isNotBlank() }, track.title)
            .joinToString(" - ")
            .ifBlank { "track-${track.id}" }
        val name = (stated ?: fallback).sanitize()
        return if (name.substringAfterLast('.', "").length in 1..5) name else "$name.${extensionFor(mime)}"
    }

    private fun extensionFor(mime: String): String = when {
        mime.contains("wav") || mime.contains("wave") -> "wav"
        mime.contains("flac") -> "flac"
        mime.contains("ogg") -> "ogg"
        mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "m4a"
        else -> "mp3"
    }

    /** Filesystem-illegal characters, and the separators a folder provider would choke on. */
    private fun String.sanitize(): String = replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim()

    private companion object {
        const val MIN_STEP = 512L * 1024L
    }
}
