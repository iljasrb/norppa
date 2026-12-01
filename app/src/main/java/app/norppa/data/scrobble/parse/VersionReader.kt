package app.norppa.data.scrobble.parse

/**
 * One stage of a version credit: the type, who made it, and the take it names.
 *
 * "Maker x Other Edit"  -> type EDIT, makers [Maker, Other], self = false
 * "Extended Mix"       -> type EXTENDED, makers [], self = true
 * "Maker EDIT"         -> type EDIT, makers [Maker]
 * "Remixed by Maker"   -> type REMIX, makers [Maker]
 * "X Remix / Y Edit"   -> two credits, in order (a chain inside one bracket)
 */
internal data class VersionCredit(
    val type: VersionType,
    val makers: List<String>,
    val modifiers: List<VersionModifier> = emptyList(),
    val raw: String = "",
    /**
     * Words that describe the take without naming anyone: "Special" in "Special Radio Edit", "7\" DJ"
     * in "7\" DJ Edit". They stay in front of the type word so the version keeps its own identity.
     */
    val qualifiers: List<String> = emptyList(),
    /** The version words as the app writes them, in the order the uploader wrote them. */
    val typeWords: List<String> = emptyList(),
) {
    /** Nobody was named, so the original act made this version. */
    val self: Boolean get() = makers.isEmpty()

    /**
     * What belongs in the scrobble title: "(Maker & Other Edit)".
     *
     * One separator everywhere — ampersand — so the same version never lands on an artist page under
     * two spellings, which is what happened when uploaders mixed "x", "&", "," and "/".
     */
    /**
     * The bracket as the scrobble should carry it: everything the uploader wrote, with the version
     * words spelled the one way the app spells them and the credits joined with an ampersand.
     *
     * Keeping the rest of the text — "Special", "16:9 Ratio", "Maker's Mix" — is what keeps this
     * version distinct from the plain remix it would otherwise collapse into.
     */
    fun canonical(join: String = " & "): String {
        val text = VersionReader.canonicaliseWords(raw.ifBlank { type.canonical })
            .replace(VersionLexicon.joiners, join)
        return text.replace(Regex("\\s{2,}"), " ").trim()
    }
}

/**
 * Reads a bracket (or a version-looking tail of a bare span) as a version credit.
 *
 * The rules, in the order they are tried:
 *  1. A named version head anywhere in the text, longest phrase first ("vip mix" before "vip").
 *  2. The head's position decides what the maker is: text before it ("Maker Remix"), or after it
 *     when the head starts the bracket ("Remix by Maker").
 *  3. Everything left that is only a modifier word ("Extended", "Radio") describes the take and is
 *     folded into the type instead of being read as a name.
 *  4. Several heads separated by "/" or "|" in one bracket are a chain and yield several credits.
 */
internal object VersionReader {

    private val CHAIN_SPLIT = Regex("\\s*[/|]\\s*")

    /**
     * A retitle inside a version bracket — `(MAKER'S "SOMETHING ELSE" EDIT)` — names the take, not the
     * person: what is left is `(MAKER Edit)`. The possessive goes with it, because it only existed to
     * own the quoted words. A name that merely contains an apostrophe is untouched, since no quote
     * follows it.
     */
    private val QUOTED_RETITLE = Regex("""(?:['\u2019][sS]\s*)?[""\u201c\u00ab][^""\u201d\u00bb]*[""\u201d\u00bb]""")
    private val TRAILING_POSSESSIVE = Regex("(?i)['\u2019]s$")
    private val TRAILING_YEAR = Regex("\\s*\\(?(?:19|20)\\d{2}\\)?\\s*$")

    /** Null when the text is not a version credit at all. */
    fun read(text: String): List<VersionCredit> {
        val cleaned = Text.collapse(Text.stripInvisible(text)).trim(' ', ',', ';', '-', '–', '—')
        if (cleaned.isEmpty()) return emptyList()
        // "X Remix / Y Edit" is two stages of the same chain.
        val parts = if (CHAIN_SPLIT.containsMatchIn(cleaned)) CHAIN_SPLIT.split(cleaned) else listOf(cleaned)
        // "Clozee Remix / RVNS Edit": a part with no version head of its own is the maker of the part
        // that follows it, not a stage that disappears.
        val merged = mutableListOf<String>()
        var carry = ""
        parts.forEach { part ->
            val withCarry = if (carry.isEmpty()) part else "$carry & $part"
            if (readOne(part) == null && parts.size > 1) {
                carry = withCarry
            } else {
                merged += withCarry
                carry = ""
            }
        }
        if (carry.isNotEmpty() && merged.isNotEmpty()) merged[merged.size - 1] = "$carry ${merged.last()}"
        return merged.mapNotNull { readOne(it) }
    }

    private fun readOne(rawPart: String): VersionCredit? {
        val part = unquote(rawPart).trim(' ', ',', ';', '-', '–', '—')
        if (part.isEmpty()) return null
        val folded = part.lowercase()

        // The version word is the last one that names a version: "Extended 16:9 Ratio Club Mix" is a
        // club mix, not an extended mix that lost its tail.
        // Rightmost first (the version word ends the bracket), then longest: "Original Mix" is an
        // original mix and not a plain "Mix" that happens to end in the same place.
        val head = VersionLexicon.headPhrases
            .mapNotNull { phrase -> lastIndexOfPhrase(folded, phrase)?.let { it + phrase.length to phrase } }
            .maxWithOrNull(compareBy({ it.first }, { it.second.length }))
            ?.second ?: return null
        val type = VersionLexicon.typeOf(head) ?: return null

        val text = part
        val headAt = text.lowercase().lastIndexOf(head)
        val before = text.substring(0, headAt)
        val after = text.substring(headAt + head.length)

        // "Remix by Maker" / "Remixed by Maker": the name follows the head.
        val byTail = stripBy(after)
        val makerRaw = if (before.isBlank() && byTail != null) byTail else before.trim().trimEnd('-', '–', '—', ':', ',')
        val leftoverTail = if (before.isBlank() && byTail != null) "" else after.trim().trimStart('-', '–', '—', ':', ',')

        val modifiers = modifiersIn(leftoverTail.ifBlank { after })
        // "Maker VIP Edit": VIP belongs to the take, not to the name in front of it. Only a trailing
        // take word is dropped, because a whole act can be spelled like one ("Edit", "Mixed") — the
        // first word is always read as a name if there is nothing else.
        val makers = splitMakers(makerRaw)
            .map { trimTakeWords(it) }
            .filterIndexed { index, name -> index == 0 || !isOnlyModifierWords(name) }
        val named = makers.any { !isOnlyModifierWords(it) }
        // "Remixed by Maker" and "Maker Remix" are the same credit; the app writes the second.
        val effectiveRaw = if (before.isBlank() && byTail != null) "$byTail $head" else text
        val versionWords = versionWordsOf(effectiveRaw)
        val qualifiers = if (named) emptyList() else qualifierWords(text, versionWords)
        return VersionCredit(
            type = type,
            makers = if (named) makers else emptyList(),
            modifiers = modifiers,
            raw = effectiveRaw,
            qualifiers = qualifiers,
            typeWords = versionWords,
        )
    }

    /** Drops a quoted retitle, and the possessive that only existed to own it. */
    fun unquote(text: String): String = QUOTED_RETITLE
        .replace(text, " ")
        .replace(Regex("\\s{2,}"), " ")
        .trim()

    /** "by Maker" -> "Maker"; anything else -> null. */
    private fun stripBy(text: String): String? {
        val trimmed = text.trim()
        val folded = trimmed.lowercase()
        for (prefix in listOf("by ", "remixed by ", "edited by ", "flipped by ")) {
            if (folded.startsWith(prefix)) return trimmed.substring(prefix.length).trim()
        }
        return null
    }

    /**
     * The maker side, split on the joiners uploaders use. A single name is never split: "Maker One"
     * stays whole, and "Maker(DJ)" is one act. A trailing year is not a name.
     */
    fun splitMakers(raw: String): List<String> {
        val withoutYear = TRAILING_YEAR.replace(raw, "")
        val cleaned = withoutYear.trim(' ', ',', ';', ':', '-', '–', '—', '(', ')')
        if (cleaned.isEmpty()) return emptyList()
        val parts = VersionLexicon.featMarkers.split(cleaned).flatMap { segment ->
            VersionLexicon.joiners.split(segment)
        }
        return parts.map { it.trim(' ', ',', ';', ':', '-', '–', '—') }
            .filter { it.isNotEmpty() }
            .filterNot { it.equals("and", true) }
    }

    /**
     * "Maker Kick" is Maker's kick edit, not an act called Maker Kick: a trailing take word is dropped
     * as long as a name is left. Only the end of the name is touched, because take words are written
     * after the person ("Special Radio Edit"), never before.
     */
    private fun trimTakeWords(name: String): String {
        // "Maker's edit" credits Maker: the possessive belongs to the words that follow it, and the
        // title keeps it as written, because a catalogue keeps it too.
        val words = TRAILING_POSSESSIVE.replace(name, "").split(' ').toMutableList()
        while (words.size > 1 && isOnlyModifierWords(words.last())) words.removeAt(words.lastIndex)
        return words.joinToString(" ")
    }

    /** A name made only of take/modifier words names no one: "(Extended Mix)", "(Radio Edit)". */
    fun isOnlyModifierWords(name: String): Boolean {
        val words = Text.words(name.lowercase()).filter { it.length > 1 }
        if (words.isEmpty()) return true
        return words.all { word ->
            word.trim(',', '.', ')', '(') in VersionLexicon.modifierWords ||
                VersionModifier.of(word.trim(',', '.', ')', '(')) != null
        }
    }

    private fun modifiersIn(text: String): List<VersionModifier> {
        val words = Text.words(text.lowercase().trim(',', '.', ')', '('))
        return words.mapNotNull { VersionModifier.of(it.trim(',', '.', ')', '(')) }.distinct()
    }

    /**
     * The words left in a bracket once the head and the take words are accounted for: they are the
     * qualifier of an unsigned version ("Special", "7\" DJ"), not a name.
     */
    private fun qualifierWords(part: String, versionWords: List<String>): List<String> = Text.words(part)
        .filter { word ->
            val bare = word.lowercase().trim(',', '.', ')', '(')
            VersionLexicon.canonicalWord[bare] == null &&
                bare !in VersionLexicon.modifierWords &&
                VersionModifier.of(bare) == null
        }

    /**
     * Rewrites every version word in [text] to its canonical spelling and leaves the rest alone:
     * "club Edit" -> "Club Edit", "Maker Rmx" -> "Maker Remix".
     */
    fun canonicaliseWords(text: String): String {
        val folded = text.lowercase()
        val consumed = BooleanArray(folded.length)
        val replacements = mutableListOf<Triple<Int, Int, String>>()
        VersionLexicon.canonicalPhrases.forEach { phrase ->
            var from = 0
            while (true) {
                val at = folded.indexOf(phrase, from)
                if (at < 0) break
                val end = at + phrase.length
                val free = (at until end).none { consumed[it] }
                val startsWord = at == 0 || !folded[at - 1].isLetterOrDigit()
                val endsWord = end == folded.length || !folded[end].isLetterOrDigit()
                if (free && startsWord && endsWord) {
                    (at until end).forEach { consumed[it] = true }
                    replacements += Triple(at, end, VersionLexicon.canonicalWord.getValue(phrase))
                }
                from = at + 1
            }
        }
        if (replacements.isEmpty()) return text
        val out = StringBuilder(text)
        replacements.sortedByDescending { it.first }.forEach { (start, end, word) ->
            out.replace(start, end, word)
        }
        return out.toString()
    }

    /**
     * The version words of a bracket, canonicalised and in order: "club Edit" -> [Club, Edit]. Multi
     * word phrases are matched first so "a cappella" does not become two words.
     */
    private fun versionWordsOf(part: String): List<String> {
        val folded = part.lowercase()
        val consumed = BooleanArray(folded.length)
        val found = mutableListOf<Pair<Int, String>>()
        VersionLexicon.canonicalPhrases.forEach { phrase ->
            var from = 0
            while (true) {
                val at = folded.indexOf(phrase, from)
                if (at < 0) break
                val end = at + phrase.length
                val free = (at until end).none { consumed[it] }
                val startsWord = at == 0 || !folded[at - 1].isLetterOrDigit()
                val endsWord = end == folded.length || !folded[end].isLetterOrDigit()
                if (free && startsWord && endsWord) {
                    (at until end).forEach { consumed[it] = true }
                    found += at to VersionLexicon.canonicalWord.getValue(phrase)
                }
                from = at + 1
            }
        }
        return found.sortedBy { it.first }.map { it.second }.distinct()
    }

    /** Where the phrase occurs as a whole word, or null. */
    private fun lastIndexOfPhrase(folded: String, phrase: String): Int? {
        var from = 0
        var found: Int? = null
        while (true) {
            val at = folded.indexOf(phrase, from)
            if (at < 0) return found
            val before = folded.getOrNull(at - 1)
            val after = folded.getOrNull(at + phrase.length)
            val startsWord = before == null || !before.isLetterOrDigit()
            val endsWord = after == null || !after.isLetterOrDigit()
            if (startsWord && endsWord) {
                found = at
                from = at + 1
            } else {
                from = at + 1
            }
        }
    }

    /** Whole-word containment that also copes with a head glued to a bracket edge. */
    private fun containsPhrase(folded: String, phrase: String): Boolean {
        var from = 0
        while (true) {
            val at = folded.indexOf(phrase, from)
            if (at < 0) return false
            val before = folded.getOrNull(at - 1)
            val after = folded.getOrNull(at + phrase.length)
            val startsWord = before == null || !before.isLetterOrDigit()
            val endsWord = after == null || !after.isLetterOrDigit()
            if (startsWord && endsWord) return true
            from = at + 1
        }
    }
}
