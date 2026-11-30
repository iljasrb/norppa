package app.norppa.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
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
        get() = ArtworkUrls.at(avatar_url, 500)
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
    /** The artist published a file for download, and SoundCloud still has quota for it. */
    val downloadable: Boolean = false,
    val has_downloads_left: Boolean? = null,
    val isrc: String? = null,
    val label_name: String? = null,
    val publisher_metadata: PublisherMetadata? = null,
) {
    val artworkBig: String?
        get() = ArtworkUrls.at(artwork_url, 500)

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
    @Serializable(with = LenientIdSerializer::class) val id: Long = 0L,
    val urn: String? = null,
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
    /** "public" or "private"; owned playlists only. */
    val sharing: String? = null,
) {
    val isPrivate: Boolean get() = sharing == "private"

    val artworkBig: String?
        get() = ArtworkUrls.at(artwork_url, 500)

    /** What the playlist route needs: system playlists ("Your Mix 1") are only addressable by urn. */
    val routeKey: String get() = urn ?: id.toString()
}

/**
 * One shelf of SoundCloud's home feed. `/mixed-selections` returns the whole page in one call;
 * [items] mixes playlists (including "system-playlist" entries such as Your Mix or an artist station)
 * with plain users.
 */
@Serializable
data class Selection(
    val urn: String = "",
    val query_urn: String? = null,
    val title: String = "",
    val description: String? = null,
    val style: String? = null,
    val social_proof: String? = null,
    val items: SelectionItems? = null,
)

@Serializable
data class SelectionItems(val collection: List<SelectionItem> = emptyList())

@Serializable
data class SelectionCollection(
    val collection: List<Selection> = emptyList(),
    val next_href: String? = null,
)

@Serializable
data class SelectionItem(
    @Serializable(with = LenientIdSerializer::class) val id: Long = 0L,
    val urn: String? = null,
    val kind: String? = null,
    val title: String = "",
    val username: String = "",
    val avatar_url: String? = null,
    val artwork_url: String? = null,
    /** Generated playlists often have no `artwork_url`; the cover is precomputed here instead. */
    val calculated_artwork_url: String? = null,
    val track_count: Int = 0,
    val followers_count: Long = 0L,
    val user: User? = null,
    @SerialName("is_album") val isAlbum: Boolean = false,
) {
    val isUser: Boolean get() = kind == "user"

    fun asPlaylist(): Playlist = Playlist(
        id = id,
        urn = urn,
        kind = kind,
        title = title,
        artwork_url = artwork_url ?: calculated_artwork_url,
        track_count = track_count,
        user = user,
        isAlbum = isAlbum,
    )

    fun asUser(): User = user ?: User(
        id = id,
        username = username,
        avatar_url = avatar_url,
        followers_count = followers_count,
    )
}

@Serializable
data class CommentRef(val urn: String? = null)

@Serializable
data class Comment(
    val id: Long = 0L,
    val body: String? = null,
    val created_at: String? = null,
    val timestamp: Long? = null,
    val user: User? = null,
    /** api-v2 states a comment's own id inside `self`; api-v2 alone has no way to address it. */
    val self: CommentRef? = null,
    /** How many people liked it, and whether this account is one of them. */
    val likes: Int = 0,
    val liked: Boolean = false,
) {
    /** The urn the reaction mutation addresses. A comment created just now states it too. */
    val urn: String get() = self?.urn ?: "soundcloud:comments:$id"
}

@Serializable
data class LikeItem(
    val kind: String? = null,
    val track: Track? = null,
    val playlist: Playlist? = null,
    val created_at: String? = null,
)

@Serializable
data class Collection<T>(
    val collection: List<T> = emptyList(),
    val next_href: String? = null,
)

/** Where a downloadable track's original file lives; the signed URL expires within minutes. */
@Serializable
data class DownloadRedirect(
    val redirectUri: String = "",
)

@Serializable
data class StreamUrlResponse(
    val url: String = "",
    /** Only sent for DRM content: the ticket the Widevine licence server wants in `license_token`. */
    val licenseAuthToken: String? = null,
)

/** /stream (the "for you" feed) mixes track objects with wrapped items, so it is decoded by hand. */
@Serializable
data class RawCollection(
    val collection: kotlinx.serialization.json.JsonArray? = null,
    val next_href: String? = null,
)

/**
 * Item ids arrive as numbers for ordinary playlists and as urns (`soundcloud:system-playlists:…`) for
 * the generated ones, so accept both and keep 0 when there is no numeric part.
 */
object LenientIdSerializer : kotlinx.serialization.KSerializer<Long> {
    override val descriptor =
        kotlinx.serialization.descriptors.PrimitiveSerialDescriptor("LenientId", kotlinx.serialization.descriptors.PrimitiveKind.LONG)

    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): Long {
        val jsonDecoder = decoder as? kotlinx.serialization.json.JsonDecoder
            ?: return decoder.decodeLong()
        val element = jsonDecoder.decodeJsonElement()
        if (element is kotlinx.serialization.json.JsonPrimitive) {
            element.longOrNull?.let { return it }
            element.contentOrNull?.substringAfterLast(':')?.toLongOrNull()?.let { return it }
        }
        return 0L
    }

    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: Long) =
        encoder.encodeLong(value)
}
