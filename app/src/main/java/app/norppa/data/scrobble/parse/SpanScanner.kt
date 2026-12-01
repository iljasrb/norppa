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
        '【' to SpanKind.CJK, '〖' to SpanKind.CJK, '「' to SpanKind.CJK, '『' to SpanKind.CJK,
        '〈' to SpanKind.ANGLE, '《' to SpanKind.ANGLE, '«' to SpanKind.ANGLE, '“' to SpanKind.QUOTE,
    )
    private val CLOSERS = mapOf(
        ')' to SpanKind.PAREN, ']' to SpanKind.BRACKET, '}' to SpanKind.BRACE,
        '】' to SpanKind.CJK, '〗' to SpanKind.CJK, '」' to SpanKind.CJK, '』' to SpanKind.CJK,
        '〉' to SpanKind.ANGLE, '》' to SpanKind.ANGLE, '»' to SpanKind.ANGLE, '”' to SpanKind.QUOTE,
    )
    private const val STAR = '*'

    /** Dashes and pipes that separate an artist side from a title side. */
    private val SEPARATORS = setOf('–', '—', '|', '·', '•')

    fun scan(title: String): List<Span> {
        val text = Text.stripInvisible(title)
        val spans = mutableListOf<Span>()
        var bareStart = -1
        var index = 0

        fun flushBare(until: Int) {
            if (bareStart < 0) return
            val raw = text.substring(bareStart, until)
            if (raw.isNotBlank()) spans += Span(raw, bareStart, until, SpanKind.BARE)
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
                    spans += Span(text.substring(index, close + 1), index, close + 1, opener)
                    index = close + 1
                    continue
                }
            }
            if (char == STAR) {
                flushBare(index)
                val close = text.indexOf(STAR, index + 1)
                if (close > index && close - index in 3..80) {
                    spans += Span(text.substring(index, close + 1), index, close + 1, SpanKind.STAR)
                    index = close + 1
                    continue
                }
            }
            if (char == '-') {
                // " - " splits; "Maker- Song" and "Maker(DJ)" do not.
                val before = text.getOrNull(index - 1)
                val after = text.getOrNull(index + 1)
                val spaced = before == ' ' && after == ' '
                if (spaced) {
                    flushBare(index)
                    spans += Span(char.toString(), index, index + 1, SpanKind.DASH)
                    index += 1
                    continue
                }
            }
            if (char in SEPARATORS) {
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
