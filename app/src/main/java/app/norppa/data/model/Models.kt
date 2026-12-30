package app.norppa.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.Serializable

@Serializable
data class User(
    val id: Long = 0L,
    val urn: String? = null,
    val username: String = "",
    val permalink: String? = null,
    val permalink_url: String? = null,
    val avatar_url: String? = null,
    val full_name: String? = null,
    val first_name: String? = null,
    val last_name: String? = null,
    val description: String? = null,
    val followers_count: Long = 0L,
    val followings_count: Long = 0L,
    val track_count: Long? = null,
    val playlist_count: Long? = null,
    val likes_count: Long? = null,
    val reposts_count: Long? = null,
    val comments_count: Long? = null,
    val verified: Boolean = false,
    val city: String? = null,
    val country_code: String? = null,
) {
    val displayName: String get() = full_name?.takeIf { it.isNotBlank() } ?: username

    /**
     * The address the account is known by on the site, which is not always the permalink api-v2 puts
     * in [permalink_url]: that one carries the numeric id (`soundcloud.com/users/1234`) for accounts
     * whose vanity address the API does not hand out.
     */
    val pageUrl: String
        get() = permalink_url ?: permalink?.takeIf { it.isNotBlank() }?.let { "https://soundcloud.com/$it" }
            ?: "https://soundcloud.com/users/$id"

    /**
     * `users/{urn}/web-profiles` is keyed by urn and refuses a bare id, so the urn is built from the
     * id when the payload did not carry one.
     */
    val userUrn: String get() = urn?.takeIf { it.isNotBlank() } ?: "soundcloud:users:$id"

    /** Where the account says it is, as one line: "Berlin, DE". */
    val place: String?
        get() = listOfNotNull(
            city?.takeIf { it.isNotBlank() },
            country_code?.takeIf { it.isNotBlank() }?.uppercase(),
        ).joinToString(", ").takeIf { it.isNotEmpty() }
}

/** One link a profile lists beside its description: a Bandcamp, an Instagram, an alt account. */
@Serializable
data class WebProfile(
    val url: String = "",
    val network: String? = null,
    val title: String? = null,
    val username: String? = null,
) {
    /** What the link is called: its own title, else the network, else the host. */
    val label: String
        get() = title?.takeIf { it.isNotBlank() }
            ?: network?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }
            ?: url.substringAfter("//").substringBefore('/')

    /** The handle shown after the label, when the link is one. */
    val handle: String?
        get() = username?.takeIf { it.isNotBlank() }?.takeIf { it != label }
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
    /** Space-separated, with the ones of several words in quotes. */
    val tag_list: String? = null,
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
    /** Unknown metadata is resolved at download time. A preview never counts as a clear alternative. */
    val requiresOnlineLicense: Boolean
        get() = isDrm && media?.transcodings.orEmpty().none {
            it.snipped != true && !it.url.contains("/preview/") &&
                (it.format.protocol == "hls" || it.format.protocol == "progressive")
        }
    val artist: String get() = user?.username ?: ""
}

@Serializable
data class PublisherMetadata(
    val artist: String? = null,
    val album_title: String? = null,
    val isrc: String? = null,
    /** The title the release was registered under, without what the uploader added to it. */
    val release_title: String? = null,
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
    /** Set on albums; empty on ordinary playlists. */
    val label_name: String? = null,
    /** "public" or "private"; owned playlists only. */
    val sharing: String? = null,
    /** Complete order before unavailable track stubs were hidden. */
    @kotlinx.serialization.Transient val originalTrackIds: List<Long>? = null,
) {
    val isPrivate: Boolean get() = sharing == "private"

    /** Made by SoundCloud ("Your Mix 1", a station) and known by urn only; its numeric id means nothing. */
    val isSystem: Boolean get() = urn?.startsWith("soundcloud:system-playlists:") == true

    /** The same playlist under one name, whichever endpoint it came from. */
    val likeKey: String get() = if (isSystem) urn.orEmpty() else playlistUrn(id)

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
    /** Oldest first; of a long thread only the start, and [replyCount] is how many there are. */
    val replies: List<Comment> = emptyList(),
    val replyCount: Int = 0,
) {
    /** The urn the reaction mutation addresses. A comment created just now states it too. */
    val urn: String get() = self?.urn ?: "soundcloud:comments:$id"
}

@Serializable
data class LikeItem(
    val kind: String? = null,
    val track: Track? = null,
    val playlist: Playlist? = null,
    val system_playlist: Playlist? = null,
    val created_at: String? = null,
)

/**
 * One entry of an account's activity stream (`stream/users/{id}`): an upload, a repost, or a new
 * playlist. A repost carries the track or playlist it points at plus the account that reposted it,
 * and its own `created_at` is the moment the repost happened, not the upload.
 */
@Serializable
data class StreamItem(
    val type: String = "",
    val created_at: String? = null,
    val caption: String? = null,
    val uuid: String? = null,
    /** Whoever owns the entry: the uploader for an upload, the reposter for a repost. */
    val user: User? = null,
    val track: Track? = null,
    val playlist: Playlist? = null,
) {
    val isTrackRepost: Boolean get() = type == "track-repost"
    val isPlaylistRepost: Boolean get() = type == "playlist-repost"
    val isRepost: Boolean get() = isTrackRepost || isPlaylistRepost
}

fun playlistUrn(id: Long): String = "soundcloud:playlists:$id"

/** Like [IdCollection], for things that are only known by urn. */
@Serializable
data class UrnCollection(val collection: List<String> = emptyList())

/** What the interaction-state endpoints answer with: bare ids or urns, in one page. */
@Serializable
data class IdCollection(
    val collection: List<@Serializable(with = LenientIdSerializer::class) Long> = emptyList(),
    val next_href: String? = null,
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
