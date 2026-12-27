package app.norppa.data.repo

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.norppa.data.remote.SoundCloudApi
import app.norppa.data.remote.SoundCloudLink
import app.norppa.data.remote.SoundCloudLinks
import app.norppa.data.remote.attempt
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun InputStream.readPlaylist(): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        require(bytes.size() + n <= PlaylistFiles.MAX_BYTES)
        bytes.write(buffer, 0, n)
    }
    return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").trim()
}

internal suspend fun importLinks(text: String, filename: String, resolve: suspend (SoundCloudLink) -> SavedTrack?):
    Pair<DeviceList, Int> {
    var name = filename.substringBeforeLast('.').trim().ifBlank { "Imported playlist" }
    val tracks = mutableListOf<SavedTrack>()
    val resolved = mutableMapOf<String, SavedTrack?>()
    val linkPattern = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE)
    var skipped = 0
    for (line in text.lineSequence().map { it.trim() }) {
        if (line.startsWith("#PLAYLIST:", true)) name = line.substringAfter(':').trim().ifBlank { name }
        if (line.isEmpty() || line.startsWith('#')) continue
        val link = linkPattern.findAll(line).mapNotNull { SoundCloudLinks.parse(it.value) }
            .firstOrNull { it is SoundCloudLink.Track || it is SoundCloudLink.ShortLink }
        if (link == null) { skipped++; continue }
        if (!resolved.containsKey(link.url)) {
            require(resolved.size < 2000)
            resolved[link.url] = resolve(link)
        }
        val track = resolved[link.url]
        if (track != null) tracks += track else skipped++
    }
    require(tracks.isNotEmpty())
    return DeviceList(name.take(160), tracks) to skipped
}

class PlaylistTransfer @Inject constructor(
    @ApplicationContext context: Context,
    private val device: DevicePlaylists,
    private val resolver: LinkResolver,
    private val api: SoundCloudApi,
) {
    private val files = context.contentResolver

    internal suspend fun importFile(uri: Uri): Imported = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val text = requireNotNull(files.openInputStream(uri)).use { it.readPlaylist() }
        if (text.startsWith('{')) {
            val lists = PlaylistFiles.decode(text)
            require(lists.isNotEmpty())
            return@withContext device.merge(lists)
        }
        require(!text.startsWith('[') && !text.contains('\u0000'))
        val filename = attempt {
            files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.orEmpty()
        val (list, skipped) = importLinks(text, filename) { link ->
            attempt {
                val numeric = link.url.removePrefix("https://soundcloud.com/tracks/").toLongOrNull()
                val track = if (numeric != null && numeric > 0) api.track(numeric)
                    else (resolver.resolve(link) as? LinkTarget.Track)?.track
                track?.let(SavedTrack::from)
            }
        }
        device.merge(listOf(list)).copy(skipped = skipped)
    }

    suspend fun export(uri: Uri, route: String?, m3u: Boolean) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val lists = device.snapshot().filter { route == null || route == "device:${it.key}" }
        require(lists.isNotEmpty())
        val bytes = if (m3u) PlaylistFiles.m3u(lists.single()).encodeToByteArray() else PlaylistFiles.encode(lists)
        requireNotNull(files.openOutputStream(uri, "wt")).use { it.write(bytes) }
    }
}
