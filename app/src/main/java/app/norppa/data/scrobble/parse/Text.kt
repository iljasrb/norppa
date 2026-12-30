package app.norppa.data.scrobble.parse

import java.text.Normalizer

/**
 * String primitives the parser shares. Pure functions only, no Android types: the same code runs on
 * the phone, in a unit test and in the corpus miner, so the tuning that was measured is what ships.
 *
 * [fold] is the identity key. It lowercases, drops diacritics and flattens every credit separator, so
 * "Maker", "MAKER" and "Maker & Other" credits can be compared without a spelling table.
 */
internal object Text {

    /**
     * Separators between acts, flattened so "Maker & Other" and "Maker x Other" are one key.
     *
     * "and" is not one of them: it is how real names are spelled, and folding it away makes
     * "Maker and Other" impossible to match against the catalogue's "Maker + Other"
     * whichever way the uploader typed it.
     *
     * The characters [&×,+/] are separators unconditionally. Semicolons split credits when spaced.
     * These words split only when the whole
     * word is the separator, which is why [separatorWordAt] checks the boundaries: a name may begin
     * with one of them and keep its letters.
     */
    private val SEPARATOR_WORD_LIST = listOf("x", "feat", "ft", "featuring", "vs", "b2b")

    /**
     * An "x" that joins two acts, as a pattern: a word of its own with a name on either side. Everywhere
     * else it is a letter of the name: "Lil Nas X", "X Ambassadors", "X-Press 2", "DJ X & Other".
     */
    const val JOINING_X = "(?<=[^\\s&,;+/×]\\s{1,4})[xX](?=\\s{1,4}[^\\s&,;+/×])"

    private val CREDIT_SPLIT = Regex(
        "\\s*(?:,|;(?=\\s)|(?<=\\s);|&|$JOINING_X|×|/|\\+|\\.\\s|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b|\\bb2b\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )
    /**
     * The same separators for splitting a *display* string, minus the bare ". " — "Dr. Maker" is one
     * act, and a period followed by a space is not a credit separator. "featuring" is not one either:
     * MusicBrainz files "Maker featuring Other" as one act's name.
     *
     * A "+" splits only when it is spaced: "Maker+Other" is one act with a plus in the name, and it is
     * an act the catalogue holds, so splitting it sends half a name to every service. A "/" is the
     * same: "AC/DC" is one act, and cutting it sends Last.fm the artist "AC" — a page nobody has. And
     * "S&M" is one word, not an S and an M.
     */
    private val CREDIT_NAME_SPLIT = Regex(
        "\\s*(?:,|;(?=\\s)|(?<=\\s);|(?<!\\b\\w)&|&(?!\\w\\b)|$JOINING_X|×|(?<=\\s)/(?=\\s)|(?<=\\s)\\+(?=\\s)|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b|\\bb2b\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )

    /** Zero-width and bidirectional characters survive copying and break exact matching. */
    private val INVISIBLE = Regex("[\\u200b-\\u200f\\u202a-\\u202e\\u2060\\ufeff\\u00ad]")

    fun stripInvisible(text: String): String = INVISIBLE.replace(text, "")

    /**
     * Letters drawn as mathematical symbols or full-width forms, written plainly: "𝐬𝐥𝐨𝐰𝐞𝐝" is "slowed".
     * Only those two blocks, because the same normalisation would rewrite marks that belong to a name.
     */
    fun plainLetters(text: String): String {
        if (text.none { it.isHighSurrogate() || it in '\uFF10'..'\uFF5A' }) return text
        return STYLED.replace(text) { Normalizer.normalize(it.value, Normalizer.Form.NFKC) }
    }

    private val STYLED = Regex("[\\x{1D400}-\\x{1D7FF}\\uFF10-\\uFF19\\uFF21-\\uFF3A\\uFF41-\\uFF5A]+")

    /**
     * Letters that look like Latin ones but are not: "MAKΛR" with a Greek capital lambda, Cyrillic
     * "А" in "MАKER". Uploaders use them for style, and an unfixed fold makes the same act two acts.
     */
    private val HOMOGLYPHS: Map<Char, Char> = buildMap {
        // Greek capitals that are drawn like Latin ones.
        put('Α', 'A'); put('Β', 'B'); put('Ε', 'E'); put('Ζ', 'Z'); put('Η', 'H'); put('Ι', 'I')
        put('Κ', 'K'); put('Λ', 'A'); put('Μ', 'M'); put('Ν', 'N'); put('Ο', 'O'); put('Ρ', 'P')
        put('Τ', 'T'); put('Υ', 'Y'); put('Χ', 'X')
        // …and the Cyrillic ones.
        put('А', 'A'); put('В', 'B'); put('Е', 'E'); put('К', 'K'); put('М', 'M'); put('Н', 'H')
        put('О', 'O'); put('Р', 'P'); put('С', 'C'); put('Т', 'T'); put('У', 'Y'); put('Х', 'X')
        put('а', 'a'); put('е', 'e'); put('о', 'o'); put('р', 'p'); put('с', 'c'); put('у', 'y')
        put('і', 'i'); put('ѕ', 's'); put('ј', 'j')
    }

    /** The homoglyph substitution on its own: one character for one character, never a length change. */
    internal fun homoglyphs(text: String): String {
        if (!hasHomoglyph(text)) return text
        return buildString(text.length) { text.forEach { append(HOMOGLYPHS[it] ?: it) } }
    }

    /** Every key of [HOMOGLYPHS] is Greek or Cyrillic, so the map is only asked about those. */
    private fun hasHomoglyph(text: String): Boolean {
        for (index in text.indices) {
            val char = text[index]
            if (char.code in HOMOGLYPH_FIRST..HOMOGLYPH_LAST && char in HOMOGLYPHS) return true
        }
        return false
    }

    private const val HOMOGLYPH_FIRST = 0x370
    private const val HOMOGLYPH_LAST = 0x4FF

    /**
     * Runs of spacing collapse to one space. Java's `\s` is ASCII here, so a no-break space is a
     * character of the name and stays; only the six ASCII blanks are spacing.
     *
     * A regex would do it, and did, but this is called on every piece of every title and the common
     * case is a string with no run in it at all, which now costs one scan and a trim.
     */
    fun collapse(text: String): String {
        var run = 0
        var index = 0
        while (index < text.length - 1) {
            if (isAsciiSpace(text[index]) && isAsciiSpace(text[index + 1])) {
                run++
                break
            }
            index++
        }
        if (run == 0) return text.trim()
        val out = StringBuilder(text.length)
        index = 0
        while (index < text.length) {
            if (isAsciiSpace(text[index])) {
                var end = index
                while (end < text.length && isAsciiSpace(text[end])) end++
                // One blank is a blank, whatever it is: the rule is about runs, and a tab between two
                // words is not two spaces.
                if (end - index == 1) out.append(text[index]) else out.append(' ')
                index = end
            } else {
                out.append(text[index])
                index++
            }
        }
        return out.toString().trim()
    }

    /** The six blanks Java's `\s` matches without the Unicode flag. */
    private fun isAsciiSpace(char: Char): Boolean = when (char) {
        ' ', '\t', '\n', '\u000B', '\u000C', '\r' -> true
        else -> false
    }

    /**
     * Lowercased, unaccented, separators flattened. Names only — never a display string.
     *
     * This is the parser's hottest function: every hypothesis scores with it, several times over, and
     * a screenful of cards is a screenful of folds. It was four regex passes, a normalise and a split
     * per call; it is now one pass over the code points, with the normalise skipped for the ASCII
     * names that are almost all of what arrives. `FoldEquivalenceTest` keeps the old pipeline as the
     * definition and asserts the two agree on every code point.
     */
    fun fold(name: String): String {
        // One walk to find out what the name needs. Almost every name is ASCII with no homoglyph in
        // it, and then the normalise, the homoglyph copy and the lowercase all keep the same instance.
        var needsNormalise = false
        var needsHomoglyphs = false
        for (index in name.indices) {
            val code = name[index].code
            if (code < 0x80) continue
            needsNormalise = true
            if (code in HOMOGLYPH_FIRST..HOMOGLYPH_LAST && name[index] in HOMOGLYPHS) needsHomoglyphs = true
        }
        val substituted = if (needsHomoglyphs) homoglyphs(name) else name
        // NFD is the identity on ASCII, which is nearly every name: skip the walk when it is.
        val decomposed =
            if (needsNormalise) Normalizer.normalize(substituted, Normalizer.Form.NFD) else substituted
        return foldCodePoints(decomposed.lowercase())
    }

    /** One pass: drop marks, cut credit separators, keep the letters and digits of the name. */
    private fun foldCodePoints(text: String): String {
        val out = StringBuilder(text.length)
        var gap = false
        var at = 0
        while (at < text.length) {
            // ASCII is nearly every character of nearly every name, and there the class of a
            // character is a table read instead of a code-point walk.
            if (text[at].code < 0x80) {
                // "Maker x Other", "A feat B": the word itself is the separator, so it leaves a gap
                // where it stood rather than becoming a word of the name. A separator word can only
                // begin at the start of a run of letters, because inside one both neighbours are
                // word characters and there is no boundary.
                val separator = if (ASCII_LETTER[text[at].code]) separatorWordAt(text, at) else 0
                if (separator > 0) {
                    gap = out.isNotEmpty()
                    at += separator
                    continue
                }
                var end = at
                while (end < text.length && text[end].code < 0x80 && ASCII_NAME[text[end].code]) end++
                if (end > at) {
                    if (gap) out.append(' ')
                    out.append(text, at, end)
                    gap = false
                    at = end
                } else {
                    // "&" and the rest of the credit separators stand where a gap belongs, which is
                    // what makes "Maker & Other" and "Maker x Other" the same key.
                    gap = out.isNotEmpty()
                    at++
                }
                continue
            }
            val code = text.codePointAt(at)
            val width = Character.charCount(code)
            when {
                // A combining mark is part of the letter before it, so it goes without a gap:
                // "é" is one letter and must not become "e a".
                isMark(code) -> at += width
                // "&" and the rest of the credit separators stand where a gap belongs, which is what
                // makes "Maker & Other" and "Maker x Other" the same key.
                isSeparatorChar(code) -> {
                    gap = out.isNotEmpty()
                    at += width
                }
                isNameChar(code) -> {
                    if (gap) out.append(' ')
                    out.appendCodePoint(code)
                    gap = false
                    at += width
                }
                else -> {
                    gap = out.isNotEmpty()
                    at += width
                }
            }
        }
        return out.toString()
    }

    /** ASCII classes, in the order [foldCodePoints] asks about them. */
    private val ASCII_NAME = BooleanArray(0x80) { code ->
        code in 'a'.code..'z'.code || code in 'A'.code..'Z'.code || code in '0'.code..'9'.code
    }
    private val ASCII_LETTER = BooleanArray(0x80) { code ->
        code in 'a'.code..'z'.code || code in 'A'.code..'Z'.code
    }

    /** A letter or a digit, in any script: what a name is made of. */
    private fun isNameChar(code: Int): Boolean {
        if (Character.isLetter(code)) return true
        return when (Character.getType(code)) {
            Character.DECIMAL_DIGIT_NUMBER.toInt(),
            Character.LETTER_NUMBER.toInt(),
            Character.OTHER_NUMBER.toInt(),
            -> true
            else -> false
        }
    }

    /** The single-character credit separators: they are a gap, and never part of a name. */
    private fun isSeparatorChar(code: Int): Boolean =
        code == '&'.code || code == '×'.code || code == ','.code ||
            code == ';'.code || code == '+'.code || code == '/'.code

    private fun isMark(code: Int): Boolean = Character.getType(code) == Character.NON_SPACING_MARK.toInt()

    /** Whether a char is a word char to Java's `\b`: ASCII only, because that is the default there. */
    private fun isBoundaryChar(char: Char): Boolean =
        char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '_'

    /**
     * The length of the separator word starting at [at], or 0.
     *
     * Java's `\b` is not "the neighbour is not a letter": it is "the characters on either side of this
     * offset disagree about being word characters", and a word character there means ASCII. That is why
     * "vſu" folds to "u": with Unicode case folding `vſ` *is* the separator "vs", and the mark that
     * makes `ſ` a non-word character puts a boundary between it and the "u".
     */
    private fun separatorWordAt(text: String, at: Int): Int {
        if (!boundaryAt(text, at)) return 0
        for (word in SEPARATOR_WORD_LIST) {
            val end = matchWord(text, at, word) ?: continue
            if (boundaryAt(text, end) && (word != "x" || joinsNames(text, at, end))) return end - at
        }
        return 0
    }

    /**
     * [word] read from [at] with combining marks ignored, as the offsets just past it; null when the
     * letters do not match. The marks are skipped rather than compared because the rule this replaces
     * dropped them first: in "f\u0308t" the letters spell "ft".
     */
    private fun matchWord(text: String, at: Int, word: String): Int? {
        var index = at
        for (char in word) {
            while (index < text.length && isMark(text.codePointAt(index))) {
                index += Character.charCount(text.codePointAt(index))
            }
            if (index >= text.length) return null
            if (foldedLetter(text[index]) != foldedLetter(char)) return null
            index++
        }
        return index
    }

    /** The same rule as [JOINING_X], for the "x" between [start] and [end]. */
    private fun joinsNames(text: String, start: Int, end: Int): Boolean {
        fun nameAt(from: Int, step: Int): Boolean {
            var at = from
            while (at in text.indices && isMark(text[at].code)) at += step
            val gap = at
            while (at in text.indices && (isAsciiSpace(text[at]) || isMark(text[at].code))) at += step
            return at != gap && at in text.indices && !isSeparatorChar(text[at].code)
        }
        return nameAt(start - 1, -1) && nameAt(end, 1)
    }

    /** A letter as it compares case-insensitively, the same way Java's Unicode case folding does. */
    private fun foldedLetter(char: Char): Char =
        Character.toLowerCase(Character.toUpperCase(char))

    /** Whether `\b` holds at [at]: the characters on either side disagree about being word characters. */
    private fun boundaryAt(text: String, at: Int): Boolean {
        var before = at - 1
        while (before >= 0) {
            val code = text.codePointBefore(before + 1)
            if (!isMark(code)) break
            before -= Character.charCount(code)
        }
        var after = at
        while (after < text.length) {
            val code = text.codePointAt(after)
            if (!isMark(code)) break
            after += Character.charCount(code)
        }
        val wordBefore = before >= 0 && isBoundaryChar(text[before])
        val wordAfter = after < text.length && isBoundaryChar(text[after])
        return wordBefore != wordAfter
    }

    /** The individual credits inside a credit list, folded. */
    fun credits(name: String): List<String> =
        CREDIT_SPLIT.split(name)
            .map { fold(it) }
            .filter { it.isNotEmpty() }

    /**
     * The individual credits inside a credit list as they are displayed, in credit order and without
     * folding: the list behind a rendered artist string like "A & B feat. C". This is what a payload
     * splits per service — Last.fm takes [first], ListenBrainz sends every MBID — so the order here is
     * the credit order the uploader typed.
     */
    fun creditNames(name: String): List<String> {
        val parts = CompoundActs.protecting(name) { CREDIT_NAME_SPLIT.split(it) }
            // A leading ". " is the feat marker's ("feat. X" splits into ". X"). One that closes a
            // name is the name's own: "The Notorious B.I.G.".
            .map { it.trim(' ', ',', ';').let { act -> if (act.startsWith(". ")) act.drop(2).trim() else act } }
            .filter { it != "." }
            .filter { it.isNotEmpty() }
        // A name that is nothing but a separator ("vs", "&") splits into nothing, and an artist with
        // no credits at all is sent to the services as an artist with no name to look up. The name
        // itself is always the last word on what it is.
        if (parts.isNotEmpty()) return parts
        return listOfNotNull(name.trim().takeIf { it.isNotEmpty() })
    }

    fun words(text: String): List<String> = text.split(' ').filter { it.isNotEmpty() }

    fun isAllCaps(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        return letters.length >= 4 && letters.all { it.isUpperCase() }
    }

    /** Share of letters that are uppercase, for the "loud titles" prior. */
    fun capsRatio(text: String): Double {
        val letters = text.count { it.isLetter() }
        if (letters < 4) return 0.0
        return text.count { it.isLetter() && it.isUpperCase() }.toDouble() / letters
    }

    /**
     * Whether two names are the same run of letters and digits, whatever the spacing, case or
     * punctuation between them: "Maker A" and "MakerA" are one act written two ways, and so
     * are "Maker-Z" and "MAKER Z". A name whose letters differ is a different spelling of the name, which
     * is a claim no spacing can settle.
     */
    fun sameLetters(first: String, second: String): Boolean {
        val a = fold(first).filter { it.isLetterOrDigit() }
        val b = fold(second).filter { it.isLetterOrDigit() }
        return a.isNotEmpty() && a == b
    }

    /**
     * Normalised edit distance, 1.0 for identical strings. Cheaper and more forgiving than equality
     * when a catalogue is re-ranked against what an uploader typed.
     */
    fun similarity(first: String, second: String): Double {
        val a = fold(first)
        val b = fold(second)
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val longest = maxOf(a.length, b.length)
        return 1.0 - levenshtein(a, b).toDouble() / longest
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, substitution)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    /** Removes the punctuation left behind when a group or a promo word is cut out. */
    fun tidy(text: String): String = collapse(
        TRAILING_SEPARATOR.replace(text, " ")
            .trim(' ', '-', '–', '—', '|', ',', ';', ':', '·', '/', '•'),
    )

    private val TRAILING_SEPARATOR = Regex("\\s*([-–—|/])\\s*$")
}
