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

/** One post in the feed of the people you follow: a track or a playlist, and who put it there. */
data class FeedPost(
    val track: Track? = null,
    val playlist: Playlist? = null,
    /** Set when it is a repost. */
    val repostedBy: User? = null,
    /** When it was posted or reposted, as the server writes dates. */
    val postedAt: String? = null,
) {
    /** The same music, however often and by whomever it was posted. */
    val key: String get() = track?.let { "track-${it.id}" } ?: "playlist-${playlist?.routeKey}"

    val artist: User? get() = track?.user ?: playlist?.user
}

data class FeedPage(val posts: List<FeedPost>, val next: String? = null)

/** Uploads and reposts as posts. Anything else in the stream, or without its music, is left out. */
fun List<StreamItem>.asPosts(): List<FeedPost> = mapNotNull { item ->
    if (item.track == null && item.playlist == null) return@mapNotNull null
    FeedPost(
        track = item.track,
        playlist = item.playlist.takeIf { item.track == null },
        repostedBy = item.user.takeIf { item.isRepost },
        postedAt = item.created_at,
    )
}
