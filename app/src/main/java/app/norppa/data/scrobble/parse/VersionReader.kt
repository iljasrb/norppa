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
            .replace(VersionLexicon.makerJoiners, join)
        return Text.collapse(text).let { VersionReader.collapseCommaCredits(it, join) }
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
 *  4. Several heads separated by a spaced "/" or "|" in one bracket are a chain and yield several
 *     credits; an unspaced separator stays inside the name it belongs to.
 */
internal object VersionReader {

    /** The lexicon as an automaton: one scan per bracket, instead of one scan per spelling. */
    private val headIndex = PhraseIndex(VersionLexicon.headPhrases)
    private val canonicalIndex = PhraseIndex(VersionLexicon.canonicalPhrases)

    /**
     * Heads of a chain are separated by a *spaced* "/" or "|". An unspaced one belongs to a name:
     * "(AC/DC Remix)" is one maker, and splitting it scored the play for "AC & DC".
     */
    private val CHAIN_SPLIT = Regex("\\s+[/|]\\s+")

    private val TRAILING_POSSESSIVE = Regex("(?i)['\u2019]s$")
    private val TRAILING_YEAR = Regex("\\s*\\(?(?:19|20)\\d{2}\\)?\\s*$")

    /** Marks that wrap a bracket's text, and are never part of a name. */
    private val EDGE = charArrayOf(' ', ',', ';', ':')
    private val DASHES = charArrayOf('-', '\u2013', '\u2014')

    /**
     * A bracket's own packaging punctuation, trimmed off both ends.
     *
     * A *leading* dash is trimmed only when nothing is glued to it. "( - Maker Remix )" is packaging,
     * but "(-Press 2 Remix)", "(-Tended Club Mix)" and "(-Men Remix)" name acts whose names begin with
     * a dash, and cutting it scrobbles a credit that no artist page has.
     */
    private fun trimEdges(text: String): String {
        var out = text.trim(*EDGE)
        if (out.startsWith('(') && out.endsWith(')')) {
            val group = SpanScanner.scan(out).singleOrNull()
            if (group?.kind == SpanKind.PAREN) out = group.inner.trim(*EDGE)
        }
        while (out.isNotEmpty() && out.first() in DASHES) {
            val next = out.getOrNull(1)
            if (next != null && !next.isWhitespace()) break
            out = out.substring(1).trim(*EDGE)
        }
        while (out.isNotEmpty() && out.last() in DASHES) out = out.dropLast(1).trim(*EDGE)
        return out
    }

    /** Null when the text is not a version credit at all. */
    fun read(text: String): List<VersionCredit> {
        val cleaned = trimEdges(Text.collapse(Text.stripInvisible(text)))
        // "(From "Cars" / Soundtrack Version)" says where the song is from.
        if (cleaned.isEmpty() || VersionLexicon.sourceCredit.containsMatchIn(cleaned)) return emptyList()
        // "X Remix / Y Edit" is two stages of the same chain.
        val parts = if (CHAIN_SPLIT.containsMatchIn(cleaned)) CHAIN_SPLIT.split(cleaned) else listOf(cleaned)
        // "Maker Remix / Other Edit": a part with no version head of its own is the maker of the part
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
        // The quoted text is kept: a catalogue names the recording "(Maker's “Title” Remix)" and a
        // nickname like "Eric “Dunks” Duncan" is the person's own spelling. Cutting it made a version
        // that exists into one that does not.
        val part = trimEdges(rawPart)
        if (part.isEmpty()) return null

        // The version word is the last one that names a version: "Extended 16:9 Ratio Club Mix" is a
        // club mix, not an extended mix that lost its tail.
        // Rightmost first (the version word ends the bracket), then longest: "Original Mix" is an
        // original mix and not a plain "Mix" that happens to end in the same place.
        //
        // One pass over the bracket, not one per spelling: see [PhraseIndex]. The automaton folds case
        // per character rather than lowercasing a copy, so an offset from the scan is an offset in the
        // text as typed — which matters, because a lowercase can change a string's length ("İ").
        var headEnd = -1
        var headAt = -1
        var head: String? = null
        headIndex.forEachMatch(part) { pattern, at ->
            val phrase = VersionLexicon.headPhrases[pattern]
            if (isSpeedGarage(part, phrase, at)) return@forEachMatch
            val end = at + phrase.length
            // `head` is compared against itself, and a tie on both end and length is the same phrase:
            // so the later one of two equal candidates is the same candidate.
            if (end > headEnd || (end == headEnd && phrase.length > (head?.length ?: 0))) {
                headEnd = end
                headAt = at
                head = phrase
            }
        }
        val headPhrase = head ?: return null
        val type = VersionLexicon.typeOf(headPhrase) ?: return null

        val text = part
        val before = text.substring(0, headAt)
        val after = text.substring(headAt + headPhrase.length)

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
            // "Super Slowed" and "Sped Up Nightcore" dress the take: nobody is called "Super" in front of
            // a speed marker, so the words there name no act. Behind any other head one might ("Super
            // Remix"), and then it stays a maker.
            .filterNot { name -> VersionLexicon.dressesSpeed(name, type) }
        val named = makers.any { !isOnlyModifierWords(it) }
        // "Remixed by Maker" and "Maker Remix" are the same credit; the app writes the second.
        val effectiveRaw = if (before.isBlank() && byTail != null) "$byTail $headPhrase" else text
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

    /** "Speed Garage" is a genre, and its first word is not the "speed" of a sped-up upload. */
    private fun isSpeedGarage(text: String, phrase: String, at: Int): Boolean =
        phrase == "speed" && text.startsWith(" garage", at + phrase.length, ignoreCase = true)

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
        val cleaned = trimEdges(withoutYear)
        if (cleaned.isEmpty()) return emptyList()
        val parts = VersionLexicon.featMarkers.split(cleaned).flatMap { segment ->
            VersionLexicon.joiners.split(segment)
        }
        return parts.map { trimEdges(it) }
            .filter { it.isNotEmpty() }
            .filterNot { it.equals("and", true) }
            // A year is not an act: "(2014 Mashup)" names a take, and the digits are the year it was
            // released, not the person who made it.
            .filter { name -> name.any(Char::isLetter) }
    }

    /**
     * "Maker Kick" is Maker's kick edit, not an act called Maker Kick: a trailing take word is dropped
     * as long as a name is left. Only the end of the name is touched, because take words are written
     * after the person ("Special Radio Edit"), never before.
     *
     * Only a word that *is* a take word goes: a single letter is an initial, and "Nicky G", "Tape B"
     * and "Stephane K" are names, not edits.
     */
    private fun trimTakeWords(name: String): String {
        // "Maker's edit" credits Maker: the possessive belongs to the words that follow it, and the
        // title keeps it as written, because a catalogue keeps it too.
        val words = TRAILING_POSSESSIVE.replace(name, "").split(' ').toMutableList()
        while (words.size > 1 && isTakeWord(words.last())) words.removeAt(words.lastIndex)
        return words.joinToString(" ")
    }

    /** A word that describes a take rather than naming anyone: "Kick", "Radio", "Extended". */
    private fun isTakeWord(word: String): Boolean {
        val bare = word.lowercase().trim(',', '.', ')', '(')
        if (bare.length <= 1) return false
        return bare in VersionLexicon.modifierWords || VersionModifier.of(bare) != null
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
     * A comma list inside a version credit is a list of makers only when every part could be a name. A
     * place and a date ("Church, Los Angeles, January 13, 1972") or a numbered part ("…, Pt. 2") is one
     * name's detail, so those commas stay: joining them would put an ampersand in a place name.
     */
    fun collapseCommaCredits(text: String, join: String): String {
        if (!text.contains(',')) return text
        val parts = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size !in 2..3) return text
        val nameShaped = parts.all { part ->
            val words = Text.words(part)
            words.size in 1..3 &&
                words.none { word -> word.any(Char::isDigit) } &&
                words.first().lowercase().trim('.') !in NON_NAME_STARTS
        }
        return if (nameShaped) parts.joinToString(join) else text
    }

    /** A part that opens with one of these continues the name before it instead of being a name. */
    private val NON_NAME_STARTS = setOf("pt", "part", "vol", "no", "op", "feat", "and", "live", "at", "from")

    /**
     * Rewrites every version word in [text] to its canonical spelling and leaves the rest alone:
     * "club Edit" -> "Club Edit", "Maker Rmx" -> "Maker Remix".
     */
    fun canonicaliseWords(text: String): String {
        val matches = canonicalMatches(text)
        if (matches.isEmpty()) return text
        val consumed = BooleanArray(text.length)
        val replacements = mutableListOf<Triple<Int, Int, String>>()
        for ((phrase, at) in matches) {
            val end = at + phrase.length
            if ((at until end).none { consumed[it] }) {
                (at until end).forEach { consumed[it] = true }
                replacements += Triple(at, end, VersionLexicon.canonicalWord.getValue(phrase))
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
        val matches = canonicalMatches(part)
        if (matches.isEmpty()) return emptyList()
        val consumed = BooleanArray(part.length)
        val found = mutableListOf<Pair<Int, String>>()
        for ((phrase, at) in matches) {
            val end = at + phrase.length
            if ((at until end).none { consumed[it] }) {
                (at until end).forEach { consumed[it] = true }
                found += at to VersionLexicon.canonicalWord.getValue(phrase)
            }
        }
        return found.sortedBy { it.first }.map { it.second }.distinct()
    }

    /**
     * Every canonical spelling in [text], longest phrase first and then in reading order: the order the
     * phrase-by-phrase scan used, and the order the "first phrase to claim a character keeps it" rule
     * is written against. One pass finds them all; the sort is over the handful that were found.
     */
    private fun canonicalMatches(text: String): List<Pair<String, Int>> {
        val found = mutableListOf<Pair<Int, Int>>()
        canonicalIndex.forEachMatch(text) { pattern, at ->
            if (!isSpeedGarage(text, VersionLexicon.canonicalPhrases[pattern], at)) found += pattern to at
        }
        if (found.isEmpty()) return emptyList()
        if (found.size > 1) found.sortWith(compareBy({ it.first }, { it.second }))
        return found.map { (pattern, at) -> VersionLexicon.canonicalPhrases[pattern] to at }
    }
}
