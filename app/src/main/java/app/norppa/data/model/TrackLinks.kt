package app.norppa.data.model

/**
 * Where a track lives on the web, which is the whole of what sharing one hands over.
 *
 * api-v2 states the page as `permalink_url` and that string is already the canonical
 * `https://soundcloud.com/<artist>/<slug>`, so it is passed through untouched instead of being
 * rebuilt: the only other identifier a [Track] carries is a numeric id, and a URL made from that
 * is not the address a browser or a SoundCloud app would land on — the slug is the artist's, not
 * the track's.
 */
object TrackLinks {

    /**
     * Null when there is no public page to open. A download queued by a build that stored no track
     * JSON is recovered without one, and a bare id cannot stand in for it.
     */
    fun permalink(track: Track): String? =
        track.permalink_url?.trim()?.takeIf { it.isNotEmpty() }
}
