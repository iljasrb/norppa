package app.norppa.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class User(
    val id: Long = 0L,
    val username: String = "",
    val permalink_url: String? = null,
    val avatar_url: String? = null,
    val full_name: String? = null,
    val description: String? = null,
    val followers_count: Long = 0L,
    val followings_count: Long = 0L,
    val track_count: Long? = null,
    val verified: Boolean = false,
    val city: String? = null,
    val country_code: String? = null,
) {
    val displayName: String get() = full_name?.takeIf { it.isNotBlank() } ?: username
    val avatarBig: String?
        get() = avatar_url?.replace("-large.", "-t500x500.")?.replace("-crop.", "-crop.")
}

@Serializable
data class Transcoding(
    val url: String = "",
    val preset: String? = null,
    val snipped: Boolean? = null,
    val format: Format = Format(),
)

@Serializable
data class Format(
    val protocol: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
)

@Serializable
data class Media(
    val transcodings: List<Transcoding> = emptyList(),
)

@Serializable
data class Track(
    val id: Long = 0L,
    val kind: String? = null,
    val title: String = "",
    val permalink_url: String? = null,
    val artwork_url: String? = null,
    val duration: Long = 0L,
    val full_duration: Long? = null,
    val genre: String? = null,
    val description: String? = null,
    val playback_count: Long? = null,
    val likes_count: Long? = null,
    val comment_count: Long? = null,
    val created_at: String? = null,
    val display_date: String? = null,
    val release_date: String? = null,
    val user: User? = null,
    val media: Media? = null,
    val track_authorization: String? = null,
    val policy: String? = null,
    val monetization_model: String? = null,
    val access: String? = null,
    val streamable: Boolean = true,
    val isrc: String? = null,
    val label_name: String? = null,
    val publisher_metadata: PublisherMetadata? = null,
) {
    val artworkBig: String?
        get() = artwork_url?.replace("-large.", "-t500x500.")

    val isGoPlusLocked: Boolean get() = policy.equals("SNIP", true) || policy.equals("BLOCK", true)
    val isDrm: Boolean
        get() = media?.transcodings?.any { it.format.protocol?.contains("encrypted") == true } == true
    val artist: String get() = user?.username ?: ""
}

@Serializable
data class PublisherMetadata(
    val artist: String? = null,
    val album_title: String? = null,
    val isrc: String? = null,
)

@Serializable
data class Playlist(
    val id: Long = 0L,
    val kind: String? = null,
    val title: String = "",
    val description: String? = null,
    val artwork_url: String? = null,
    val permalink_url: String? = null,
    val duration: Long = 0L,
    val track_count: Int = 0,
    val likes_count: Long? = null,
    val user: User? = null,
    val tracks: List<Track>? = null,
    @SerialName("is_album") val isAlbum: Boolean = false,
    val created_at: String? = null,
    val release_date: String? = null,
    val genre: String? = null,
) {
    val artworkBig: String?
        get() = artwork_url?.replace("-large.", "-t500x500.")
}

@Serializable
data class Comment(
    val id: Long = 0L,
    val body: String? = null,
    val created_at: String? = null,
    val timestamp: Long? = null,
    val user: User? = null,
)

@Serializable
data class LikeItem(
    val kind: String? = null,
    val track: Track? = null,
    val playlist: Playlist? = null,
    val created_at: String? = null,
)

@Serializable
data class ChartItem(
    val score: Double = 0.0,
    val track: Track? = null,
)

@Serializable
data class Collection<T>(
    val collection: List<T> = emptyList(),
    val next_href: String? = null,
)

@Serializable
data class StreamUrlResponse(
    val url: String = "",
)

/** /stream (the "for you" feed) mixes track objects with wrapped items, so it is decoded by hand. */
@Serializable
data class RawCollection(
    val collection: kotlinx.serialization.json.JsonArray? = null,
    val next_href: String? = null,
)
