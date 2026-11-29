package app.norppa.data.model

/** One horizontal shelf on the home screen. */
data class Shelf(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val tracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val artists: List<User> = emptyList(),
)

sealed interface SearchResult {
    data class Tracks(val tracks: List<Track>) : SearchResult
    data class Artists(val artists: List<User>) : SearchResult
    data class Playlists(val playlists: List<Playlist>) : SearchResult
}

enum class StreamSource { PROGRESSIVE, HLS }
