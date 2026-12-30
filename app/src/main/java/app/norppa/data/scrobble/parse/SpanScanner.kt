package app.norppa.data.scrobble.parse

/**
 * One piece of the upload title, with the offsets it occupies so a cleaned title can be rebuilt from
 * the original casing rather than from a folded copy.
 */
internal data class Span(
    val raw: String,
    val start: Int,
    val end: Int,
    val kind: SpanKind,
    /** The span was written after a space, or opens the title: how it is joined back. */
    val spaceBefore: Boolean = true,
) {
    /** The text inside the delimiters; the raw text for a bare span. */
    val inner: String
        get() = when (kind) {
            SpanKind.BARE, SpanKind.DASH, SpanKind.PIPE, SpanKind.SLASH -> raw
            else -> raw.substring(1, raw.length - 1)
        }

    val isGroup: Boolean
        get() = kind != SpanKind.BARE && kind != SpanKind.DASH && kind != SpanKind.PIPE && kind != SpanKind.SLASH
}

internal enum class SpanKind { BARE, PAREN, BRACKET, BRACE, CJK, ANGLE, QUOTE, STAR, PIPE, SLASH, DASH }

/**
 * Cuts a title into spans without interpreting them.
 *
 * The scanner is deliberately dumb: it knows where groups and separators are, not what they mean.
 * Everything after it works on spans, so a version bracket is never confused with a dash split and a
 * title that contains brackets is never truncated.
 */
internal object SpanScanner {

    private val OPENERS = mapOf(
        '(' to SpanKind.PAREN, '[' to SpanKind.BRACKET, '{' to SpanKind.BRACE,
        '（' to SpanKind.PAREN, '［' to SpanKind.BRACKET,
        '【' to SpanKind.CJK, '〖' to SpanKind.CJK, '「' to SpanKind.CJK, '『' to SpanKind.CJK,
        '〈' to SpanKind.ANGLE, '《' to SpanKind.ANGLE, '«' to SpanKind.ANGLE, '“' to SpanKind.QUOTE,
    )
    private val CLOSERS = mapOf(
        ')' to SpanKind.PAREN, ']' to SpanKind.BRACKET, '}' to SpanKind.BRACE,
        '）' to SpanKind.PAREN, '］' to SpanKind.BRACKET,
        '】' to SpanKind.CJK, '〗' to SpanKind.CJK, '」' to SpanKind.CJK, '』' to SpanKind.CJK,
        '〉' to SpanKind.ANGLE, '》' to SpanKind.ANGLE, '»' to SpanKind.ANGLE, '”' to SpanKind.QUOTE,
    )
    private const val STAR = '*'

    /** Dashes and pipes that separate an artist side from a title side, spaced or not. */
    private val SEPARATORS = setOf('–', '—', '|')

    /**
     * Marks that separate only when they are spaced. An unspaced one is part of the word it sits in —
     * "A·B·C", "A·B" — and splitting there invents acts that do
     * not exist and mangles the song.
     */
    private val SPACED_SEPARATORS = setOf('·', '•')

    fun scan(title: String, confirmsDash: ((String, Int) -> Boolean)? = null): List<Span> {
        val text = Text.stripInvisible(title)
        val spans = mutableListOf<Span>()
        var bareStart = -1
        var index = 0

        /**
         * The spacing the uploader typed. A title is joined back together from its spans, and inventing
         * a space where none was written is how "A(b)CD" became three words and "「A」~「B」" gained
         * gaps: the spacing is evidence, so it is kept.
         */
        fun spaceBefore(start: Int) = start == 0 || text[start - 1].isWhitespace()

        fun flushBare(until: Int) {
            if (bareStart < 0) return
            val raw = text.substring(bareStart, until)
            if (raw.isNotBlank()) {
                spans += Span(
                    raw = raw,
                    start = bareStart,
                    end = until,
                    kind = SpanKind.BARE,
                    // A bare span keeps its own leading space in the raw text, which is the space that
                    // was typed after the bracket in front of it: "(abc) d.e" is one act.
                    spaceBefore = spaceBefore(bareStart) || raw.first().isWhitespace(),
                )
            }
            bareStart = -1
        }

        while (index < text.length) {
            val char = text[index]
            val opener = OPENERS[char]
            if (opener != null) {
                flushBare(index)
                val close = matchingClose(text, index, char, opener)
                // An unclosed group is not a group: it stays part of the bare text.
                if (close > index) {
                    spans += Span(
                        raw = text.substring(index, close + 1),
                        start = index,
                        end = close + 1,
                        kind = opener,
                        spaceBefore = spaceBefore(index),
                    )
                    index = close + 1
                    continue
                }
            }
            if (char == STAR && spaceBefore(index) && text.getOrNull(index + 1)?.isWhitespace() == false) {
                val close = text.indexOf(STAR, index + 1)
                if (close > index && close - index in 3..80 &&
                    text.getOrNull(close + 1)?.isLetterOrDigit() != true
                ) {
                    flushBare(index)
                    spans += Span(
                        raw = text.substring(index, close + 1),
                        start = index,
                        end = close + 1,
                        kind = SpanKind.STAR,
                        spaceBefore = spaceBefore(index),
                    )
                    index = close + 1
                    continue
                }
            }
            if (char == '-') {
                val before = text.getOrNull(index - 1)
                val after = text.getOrNull(index + 1)
                val spaced = before?.isWhitespace() == true && after?.isWhitespace() == true
                if (spaced || (before != null && after != null && confirmsDash?.invoke(text, index) == true)) {
                    flushBare(index)
                    spans += Span(char.toString(), index, index + 1, SpanKind.DASH)
                    index += 1
                    continue
                }
            }
            if (char in SEPARATORS || (char in SPACED_SEPARATORS && char.separatesHere(text, index))) {
                flushBare(index)
                val kind = if (char == '|') SpanKind.PIPE else SpanKind.DASH
                spans += Span(char.toString(), index, index + 1, kind)
                index += 1
                continue
            }
            if (char == '/') {
                // "A / B" on its own is a credit list; inside a version bracket it is a version chain.
                val before = text.getOrNull(index - 1)
                val after = text.getOrNull(index + 1)
                if (before == ' ' && after == ' ') {
                    flushBare(index)
                    spans += Span(char.toString(), index, index + 1, SpanKind.SLASH)
                    index += 1
                    continue
                }
            }
            if (bareStart < 0) bareStart = index
            index += 1
        }
        flushBare(text.length)
        return spans
    }

    /** A spaced-only separator separates only when both of its neighbours are spaces. */
    private fun Char.separatesHere(text: String, at: Int): Boolean =
        text.getOrNull(at - 1) == ' ' && text.getOrNull(at + 1) == ' '

    /**
     * Where the group opened at [open] ends. Nesting one level deep is common ("(feat. X [Live])"),
     * so the scan counts depth rather than taking the first closer it sees.
     */
    private fun matchingClose(text: String, open: Int, opener: Char, kind: SpanKind): Int {
        var depth = 0
        for (position in open until text.length) {
            val char = text[position]
            if (OPENERS[char] == kind) depth++
            if (CLOSERS[char] == kind) {
                depth--
                if (depth == 0) return position
            }
        }
        return -1
    }
}
