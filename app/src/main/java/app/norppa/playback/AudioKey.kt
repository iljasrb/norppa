package app.norppa.playback

/**
 * What a piece of audio is kept under: its address without the signature. SoundCloud signs the same
 * file anew for every play, so by its whole address nothing would ever be found again.
 *
 * Playlists keep the whole address. They hold signed addresses themselves, and an old one would send
 * the player to files it may no longer fetch.
 */
internal fun audioKey(address: String): String {
    val path = address.substringBefore('?').substringBefore('#')
    val host = path.substringAfter("://").substringBefore('/')
    val ours = host.endsWith(".soundcloud.cloud") || host.endsWith(".sndcdn.com")
    return if (ours && !path.endsWith(".m3u8")) path else address
}
