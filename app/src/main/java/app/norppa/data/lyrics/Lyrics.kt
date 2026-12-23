package app.norppa.data.lyrics

/** A word, or a part of one, with the space behind it. */
data class LyricWord(val atMs: Long, val endMs: Long, val text: String)

/** [words] are there when they are timed one by one, and then make up the whole of [text]. */
data class LyricLine(val atMs: Long, val text: String, val words: List<LyricWord> = emptyList()) {
    /** How many characters of [text] have been sung at [positionMs], the last one in part. */
    fun sung(positionMs: Long): Float {
        var before = 0
        for (word in words) {
            if (positionMs < word.endMs) {
                val share = (positionMs - word.atMs).toFloat() / (word.endMs - word.atMs).coerceAtLeast(1)
                return before + share.coerceIn(0f, 1f) * word.text.trimEnd().length
            }
            before += word.text.length
        }
        return text.length.toFloat()
    }
}

/** Lines in time order; an empty line is a pause in the singing. */
data class Lyrics(val lines: List<LyricLine>) {
    val byWord: Boolean = lines.any { it.words.isNotEmpty() }

    /** Index of the line being sung at [positionMs], or -1 before the first. */
    fun at(positionMs: Long): Int {
        var low = 0
        var high = lines.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (lines[middle].atMs <= positionMs) low = middle + 1 else high = middle
        }
        return low - 1
    }
}

private val STAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val WORD_STAMP = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")

private fun MatchResult.ms(): Long {
    val (minutes, seconds, fraction) = destructured
    return (minutes.toLong() * 60 + seconds.toLong()) * 1_000 + fraction.padEnd(3, '0').toLong()
}

/**
 * Reads LRC: `[mm:ss.xx]words`, where one line may carry several times, and `<mm:ss.xx>` may stand in
 * front of each word and behind the last. Null when nothing is timed.
 */
fun parseLrc(text: String): Lyrics? {
    val lines = text.lineSequence().flatMap { raw ->
        val line = raw.trim()
        val stamps = generateSequence(STAMP.matchAt(line, 0)) { STAMP.matchAt(line, it.range.last + 1) }.toList()
        val rest = if (stamps.isEmpty()) "" else line.substring(stamps.last().range.last + 1)
        // The times of the words belong to one singing of the line, so a repeated one goes without.
        val words = if (stamps.size == 1) wordsOf(rest) else emptyList()
        val whole = if (words.isEmpty()) rest.replace(WORD_STAMP, "").trim() else words.joinToString("") { it.text }
        stamps.asSequence().map { LyricLine(it.ms(), whole, words) }
    }.sortedBy { it.atMs }.toList()
    return Lyrics(lines).takeIf { lines.any { it.text.isNotEmpty() } }
}

private fun wordsOf(line: String): List<LyricWord> {
    val stamps = WORD_STAMP.findAll(line).toList()
    if (stamps.size < 2 || line.substring(0, stamps.first().range.first).isNotBlank()) return emptyList()
    val words = mutableListOf<LyricWord>()
    stamps.forEachIndexed { index, stamp ->
        val next = stamps.getOrNull(index + 1)
        val piece = line.substring(stamp.range.last + 1, next?.range?.first ?: line.length)
        when {
            // Nothing is sung between the end of one word and the start of the next.
            piece.isBlank() -> words.lastOrNull()?.let { words[words.lastIndex] = it.copy(text = it.text + piece) }
            else -> words += LyricWord(stamp.ms(), next?.ms() ?: (stamp.ms() + LAST_WORD_MS), piece)
        }
    }
    if (words.zipWithNext().any { (a, b) -> b.atMs < a.atMs }) return emptyList()
    if (words.isNotEmpty()) words[words.lastIndex] = words.last().let { it.copy(text = it.text.trimEnd()) }
    return words
}

/** For a last word that does not say when it ends. */
private const val LAST_WORD_MS = 600L
