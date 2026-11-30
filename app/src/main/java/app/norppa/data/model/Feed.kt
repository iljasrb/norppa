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
