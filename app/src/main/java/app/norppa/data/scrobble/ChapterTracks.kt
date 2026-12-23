package app.norppa.data.scrobble

import app.norppa.data.Chapter
import app.norppa.data.model.Track
import app.norppa.data.tracklistOf

private const val MOST = 1_000
/** What stands in a tracklist where a name is missing. */
private val UNNAMED = Regex("""(?:id|unknown(?: (?:artist|track|title))?|unreleased|untitled|tba|\?+)""", RegexOption.IGNORE_CASE)
/** A remark on the track, not part of its name; at the end of the line, in brackets. */
private val REMARK = Regex("""\s*[(\[](?:unreleased|forthcoming|out now|id|\?+)[)\]]\s*$""", RegexOption.IGNORE_CASE)
private val DASH = Regex("""\s[-–—]\s""")

/** One track out of a mix, not an upload. How long it plays there says nothing about how long it is. */
internal val Track.isChapter: Boolean get() = id < 0

/**
 * The tracks a mix says it is made of. Those it does not name ("ID - ID"), or names without an artist,
 * are there with a null track: time spent in them must not count towards the one before.
 *
 * Their ids are made from the mix's and negative, which no upload's is, so a correction made to one
 * stays with that one.
 */
fun chapterTracks(mix: Track): List<Pair<Long, Track?>> {
    val length = mix.full_duration ?: mix.duration
    val chapters = tracklistOf(mix.description, length).take(MOST)
    return chapters.mapIndexed { index, chapter ->
        val end = chapters.getOrNull(index + 1)?.startMs ?: length
        chapter.startMs to chapter.asTrack(mix, index, end)
    }
}

private fun Chapter.asTrack(mix: Track, index: Int, endMs: Long): Track? {
    val name = generateSequence(title) { it.replace(REMARK, "") }.zipWithNext().first { (a, b) -> a == b }.first.trim()
    val sides = name.split(DASH)
    if (sides.size < 2 || sides.any { side -> side.isBlank() || UNNAMED.matches(side.trim(' ', '(', ')', '[', ']')) }) return null
    return Track(
        id = -(mix.id * MOST + index),
        title = name,
        artwork_url = mix.artwork_url,
        duration = endMs - startMs,
        user = mix.user,
    )
}
