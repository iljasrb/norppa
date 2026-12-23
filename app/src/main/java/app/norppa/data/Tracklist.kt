package app.norppa.data

/** One track of a mix: where it starts, and what the uploader calls it. */
data class Chapter(val startMs: Long, val title: String)

private const val CLOCK = """(?:(\d{1,2}):)?(\d{1,3}):(\d{2})"""
private val LEADING = Regex("""^(?:\d{1,3}\s*[.)\-:]\s+)?[\[(]?$CLOCK[\])]?(?:\s*[-–—]\s*[\[(]?(?:\d{1,2}:)?\d{1,3}:\d{2}[\])]?)?\s*[-–—|:.]*\s*(\S.*)$""")
private val TRAILING = Regex("""^(\S.*?)\s*[-–—|:@]*\s*[\[(]?$CLOCK[\])]?$""")
private val NUMBER = Regex("""^\d{1,3}\s*[.)]\s+""")

/** Fewer times than this in a description are remarks, not a tracklist. */
private const val ENOUGH = 3

/**
 * The tracklist a description holds, or nothing. It has to look like one: every line of it with its
 * time on the same side, the times rising, and all of them inside the track.
 */
fun tracklistOf(description: String?, durationMs: Long): List<Chapter> {
    val lines = description.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
    val leading = chapters(lines, durationMs) { line ->
        LEADING.find(line)?.let { chapter(it.groupValues.subList(1, 4), it.groupValues[4]) }
    }
    if (leading.isNotEmpty()) return leading
    return chapters(lines, durationMs) { line ->
        TRAILING.find(line)?.let { chapter(it.groupValues.subList(2, 5), it.groupValues[1]) }
    }
}

private fun chapter(clock: List<String>, title: String): Chapter {
    val (hours, minutes, seconds) = clock.map { it.toLongOrNull() ?: 0L }
    return Chapter(((hours * 60 + minutes) * 60 + seconds) * 1_000, title.replace(NUMBER, "").trim())
}

private fun chapters(lines: List<String>, durationMs: Long, read: (String) -> Chapter?): List<Chapter> {
    val found = lines.mapNotNull(read).filter { it.title.any(Char::isLetterOrDigit) }
    val rising = found.zipWithNext().all { (a, b) -> a.startMs < b.startMs }
    return found.takeIf { it.size >= ENOUGH && rising && it.last().startMs < durationMs }.orEmpty()
}

/** Index of the chapter playing at [positionMs], or -1 before the first. */
fun List<Chapter>.at(positionMs: Long): Int = indexOfLast { it.startMs <= positionMs }
