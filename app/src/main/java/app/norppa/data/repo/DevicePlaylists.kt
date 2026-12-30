package app.norppa.data.repo

import android.content.Context
import android.util.AtomicFile
import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.remote.SoundCloudLink
import app.norppa.data.remote.SoundCloudLinks
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.URI
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Keep the portable schema separate from API objects. No stream URLs, credentials or user profiles.
@Serializable
internal data class SavedTrack(
    val id: Long, val title: String, val artist: String = "", val artistId: Long = 0,
    val duration: Long = 0, val url: String? = null, val artwork: String? = null,
) {
    fun clean(): SavedTrack {
        require(id > 0 && title.isNotBlank() && title.length <= 2048 && artist.length <= 1024)
        require(artistId >= 0 && duration in 0..604800000L)
        val link = url?.let { SoundCloudLinks.parse(it) as? SoundCloudLink.Track }
        val cover = artwork?.let { runCatching { URI(it) }.getOrNull() }
            ?.takeIf { it.scheme == "https" && it.host?.endsWith(".sndcdn.com") == true && it.userInfo == null && it.port == -1 }
        return copy(url = link?.url, artwork = cover?.let { "https://${it.host}${it.rawPath}" })
    }

    fun track() = Track(id = id, kind = "device-track", title = title, user = User(id = artistId, username = artist),
        duration = duration, permalink_url = url, artwork_url = artwork)

    companion object {
        fun from(t: Track) = SavedTrack(t.id, t.title, t.artist, t.user?.id ?: 0,
            t.duration, t.permalink_url, t.artwork_url).clean()
    }
}

@Serializable
internal data class DeviceList(val name: String, val tracks: List<SavedTrack>, val key: String = "") {
    fun playlist() = Playlist(id = UUID.fromString(key).leastSignificantBits or Long.MIN_VALUE,
        urn = "device:$key", title = name, track_count = tracks.size, tracks = tracks.map { it.track() },
        artwork_url = tracks.firstNotNullOfOrNull { it.artwork }, duration = tracks.sumOf { it.duration })
}

@Serializable
internal data class PlaylistBackup(val format: String, val version: Int, val playlists: List<DeviceList>)

internal data class Imported(val created: Int, val added: Int, val duplicates: Int, val skipped: Int = 0)

internal object PlaylistFiles {
    const val MAX_BYTES = 16 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }
    private const val FORMAT = "norppa-playlists"

    fun encode(lists: List<DeviceList>, portable: Boolean = true): ByteArray {
        val content = if (portable) lists.map { it.copy(key = "") } else lists
        return json.encodeToString(PlaylistBackup(FORMAT, 1, content)).encodeToByteArray()
            .also { require(it.size <= MAX_BYTES) }
    }

    fun decode(text: String): List<DeviceList> {
        val backup = json.decodeFromString<PlaylistBackup>(text)
        require(backup.format == FORMAT && backup.version == 1)
        return backup.playlists.map { list ->
            require(list.name.trim().length in 1..160)
            list.copy(name = list.name.trim(), tracks = list.tracks.map { it.clean() })
        }
    }

    fun merge(current: List<DeviceList>, incoming: List<DeviceList>): Pair<List<DeviceList>, Imported> {
        val names = linkedMapOf<String, DeviceList>()
        val tracks = mutableMapOf<String, LinkedHashMap<Long, SavedTrack>>()
        var added = 0
        var duplicates = 0
        for ((index, list) in (current + incoming).withIndex()) {
            val name = list.name.trim().lowercase()
            val original = index < current.size
            names.getOrPut(name) {
                if (original) list else list.copy(key = UUID.randomUUID().toString(), name = list.name.trim())
            }
            val entries = tracks.getOrPut(name) { linkedMapOf() }
            for (track in list.tracks) {
                val new = entries.putIfAbsent(track.id, track) == null
                if (!original) { if (new) added++ else duplicates++ }
            }
        }
        val result = names.map { (name, list) -> list.copy(tracks = tracks.getValue(name).values.toList()) }
        return result to Imported(result.size - current.size, added, duplicates)
    }

    fun m3u(list: DeviceList): String = buildString {
        fun line(text: String) = text.replace('\n', ' ').replace('\r', ' ')
        appendLine("#EXTM3U")
        appendLine("#PLAYLIST:${line(list.name)}")
        for (t in list.tracks) {
            appendLine("#EXTINF:${t.duration / 1000},${line(t.artist)} - ${line(t.title)}")
            appendLine(t.url ?: "https://soundcloud.com/tracks/${t.id}")
        }
    }
}

/** A single device library, independent of the selected SoundCloud profile. */
@Singleton
class DevicePlaylists @Inject constructor(@ApplicationContext context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "device-playlists.json"))
    private val lock = Mutex()
    private var saved: List<DeviceList>? = null
    private val state = MutableStateFlow<List<Playlist>?>(null)
    val playlists = flow {
        app.norppa.data.remote.attempt { snapshot() } ?: emit(emptyList())
        emitAll(state.filterNotNull())
    }

    private fun publish(lists: List<DeviceList>) {
        saved = lists
        state.value = lists.map { it.playlist() }
    }

    private fun read(): List<DeviceList> {
        saved?.let { return it }
        val data = try { file.readFully() } catch (_: java.io.FileNotFoundException) { null }
        val lists = data?.let { PlaylistFiles.decode(it.decodeToString()) }.orEmpty()
        publish(lists)
        return lists
    }

    internal suspend fun snapshot() = withContext(Dispatchers.IO) { lock.withLock { read() } }

    private suspend fun <T> edit(block: (List<DeviceList>) -> Pair<List<DeviceList>, T>): T =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val old = read()
                val (next, result) = block(old)
                if (old != next) {
                    val bytes = PlaylistFiles.encode(next, portable = false)
                    val stream = file.startWrite()
                    try {
                        stream.write(bytes)
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                    publish(next)
                }
                result
            }
        }

    internal suspend fun merge(lists: List<DeviceList>) = edit { PlaylistFiles.merge(it, lists) }

    suspend fun create(name: String, track: Track? = null): Playlist = edit { all ->
        val title = name.trim()
        require(title.length in 1..160 && all.none { it.name.equals(title, true) })
        val list = DeviceList(title, listOfNotNull(track?.let(SavedTrack::from)), UUID.randomUUID().toString())
        (listOf(list) + all) to list.playlist()
    }

    private suspend fun change(route: String, block: (DeviceList) -> DeviceList?): Boolean = edit { all ->
        val current = all.single { "device:${it.key}" == route }
        val next = block(current)
        if (next != null) require(next.name.length in 1..160 && all.none { it != current && it.name.equals(next.name, true) })
        all.mapNotNull { if (it == current) next else it } to (next != current)
    }

    suspend fun add(route: String, track: Track) = change(route) { list ->
        if (list.tracks.any { it.id == track.id }) list else list.copy(tracks = list.tracks + SavedTrack.from(track))
    }
    suspend fun rename(route: String, name: String) = change(route) { it.copy(name = name.trim()) }
    suspend fun delete(route: String) = change(route) { null }
    suspend fun remove(route: String, ids: Set<Long>) = change(route) { it.copy(tracks = it.tracks.filterNot { t -> t.id in ids }) }
    suspend fun move(route: String, expected: List<Long>, at: Int, by: Int) = change(route) { list ->
        val tracks = list.tracks.toMutableList()
        require(tracks.map { it.id } == expected)
        require(at >= 0 && at + by in tracks.indices)
        tracks.add(at + by, tracks.removeAt(at))
        list.copy(tracks = tracks)
    }
}
