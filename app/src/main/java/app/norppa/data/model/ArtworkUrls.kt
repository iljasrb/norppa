package app.norppa.data.model

/**
 * SoundCloud stores every cover at a few preset sizes and api-v2 always hands out the 100px one
 * (`…-large.jpg`). The same asset is published at fixed suffixes, so the app picks the smallest one
 * that still covers the requested pixel size: crisp where it matters (the player), cheap in lists.
 *
 * Sizes verified against 35 distinct artworks: `-t500x500` and `-t1080x1080` resolve for all of them,
 * `-original` 404s for some, so it is deliberately not used.
 */
object ArtworkUrls {

    private val SUFFIX = Regex("""-(large|t\d+x\d+|crop|badge|small|tiny|mini|original)\.(jpg|jpeg|png|webp)$""")

    fun at(url: String?, pixels: Int): String? {
        if (url.isNullOrBlank()) return null
        // Signed artwork (al.sndcdn.com/labs-…?q=…) is generated per playlist and its path is not a
        // size-suffixed asset: rewriting it breaks the signature, so hand it over untouched.
        if (url.contains("al.sndcdn.com") || url.contains("?")) return url
        val match = SUFFIX.find(url) ?: return url
        val base = url.substring(0, match.range.first)
        val extension = match.groupValues[2]
        val suffix = when {
            pixels <= 100 -> "-large"
            pixels <= 200 -> "-t200x200"
            pixels <= 300 -> "-t300x300"
            pixels <= 500 -> "-t500x500"
            else -> "-t1080x1080"
        }
        return "$base$suffix.$extension"
    }
}
