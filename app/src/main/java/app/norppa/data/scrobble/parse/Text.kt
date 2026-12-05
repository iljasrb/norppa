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

    private val COMBINING = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}&]+")
    /** Separators are single characters here, so the fold can never match nothing and rewrite a name. */
    private val SEPARATOR_CHARS = Regex("[&×,;+/]")
    /**
     * Separators between acts, flattened so "Maker & Other" and "Maker x Other" are one key.
     *
     * "and" is not one of them: it is how real names are spelled, and folding it away makes
     * "Florence and the Machine" impossible to match against the catalogue's "Florence + the Machine"
     * whichever way the uploader typed it.
     */
    private val SEPARATOR_WORDS = Regex("\\b(?:x|feat|ft|featuring|vs|b2b)\\b", RegexOption.IGNORE_CASE)
    private val CREDIT_SPLIT = Regex(
        "\\s*(?:,|;|&|\\bx\\b|×|/|\\+|\\.\\s|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b|\\bb2b\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )
    /**
     * The same separators for splitting a *display* string, minus the bare ". " — "Dr. Donk" is one
     * act, and a period followed by a space is not a credit separator. "featuring" is not one either:
     * MusicBrainz files "The Tamperer featuring Maya" as one act's name.
     */
    private val CREDIT_NAME_SPLIT = Regex(
        "\\s*(?:,|;|&|\\bx\\b|×|/|\\+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b|\\bb2b\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )

    /** Zero-width and bidirectional characters survive copying and break exact matching. */
    private val INVISIBLE = Regex("[\\u200b-\\u200f\\u202a-\\u202e\\u2060\\ufeff\\u00ad]")
    private val SPACES = Regex("\\s{2,}")

    fun stripInvisible(text: String): String = INVISIBLE.replace(text, "")

    /**
     * Letters that look like Latin ones but are not: "VIENCΛ" with a Greek capital lambda, Cyrillic
     * "А" in "MАKI". Uploaders use them for style, and an unfixed fold makes the same act two acts.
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

    private fun homoglyphs(text: String): String {
        if (text.none { it in HOMOGLYPHS }) return text
        return buildString(text.length) { text.forEach { append(HOMOGLYPHS[it] ?: it) } }
    }

    fun collapse(text: String): String = SPACES.replace(text, " ").trim()

    /** Lowercased, unaccented, separators flattened. Names only — never a display string. */
    fun fold(name: String): String {
        val stripped = Normalizer.normalize(homoglyphs(name), Normalizer.Form.NFD)
        val plain = COMBINING.replace(stripped, "").lowercase()
        val separated = SEPARATOR_WORDS.replace(SEPARATOR_CHARS.replace(plain, " "), " ")
        return words(NON_WORD.replace(separated, " ")).joinToString(" ")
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
    fun creditNames(name: String): List<String> =
        CREDIT_NAME_SPLIT.split(name)
            // A trailing "." is the feat marker's, not the name's ("feat. X" splits into "X").
            .map { it.trim(' ', ',', ';', '.') }
            .filter { it.isNotEmpty() }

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
     * punctuation between them: "Golden Eggs" and "GoldenEggs" are one act written two ways, and so
     * are "Jay-Z" and "JAY Z". A name whose letters differ is a different spelling of the name, which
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
        text.replace(Regex("\\s*([-–—|/])\\s*$"), " ")
            .trim(' ', '-', '–', '—', '|', ',', ';', ':', '·', '/', '•'),
    )
}
