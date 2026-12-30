package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ChunkRole
import app.norppa.data.scrobble.IdentitySource
import app.norppa.data.scrobble.ScrobbleModel
import app.norppa.data.scrobble.TitleChunk
import kotlin.math.exp

/**
 * Reads a SoundCloud upload as a scrobble: which acts are credited, what the song is called, and which
 * stage of a remix chain the audio is.
 *
 * The old rules were a priority cascade — the first branch that matched won, and no later signal could
 * outvote it. This reads every plausible way instead: the span scanner finds the structure, the version
 * reader names the stages, and each hypothesis is *scored*, so a publisher credit can overrule a dash
 * and a version bracket can tell the dash which way round it goes.
 *
 * Everything is deterministic and pure: no network, no Android, no clock. The MusicBrainz dialogue runs
 * outside this class and only ever improves on what it returns.
 */
internal class TitleParser(
    private val model: ScrobbleModel,
    private val weights: ScrobbleWeights = ScrobbleWeights.DEFAULT,
) {

    private val channels = Regex(
        "\\b(?:music|records?|recordings?|official|label|collective|network|channel|" +
            "tv|uploads?|management|entertainment|media|podcast|premiere|compilations?)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val leadingNumber = Regex("^\\s*(?:\\d{1,2}[.)](?!\\d)\\s*)+")

    private val SLASH_SPEED = Regex("\\s/\\s+(speed)\\s*$", RegexOption.IGNORE_CASE)
    private val DASH_AFTER = Regex("\\s-\\s|\\s*[–—]\\s*")

    /** The slash or backslash an uploader types between two takes: "sped up/nightcore". */
    private val TAKE_JOINERS = Regex("[\\\\/]+")

    /** The name a take is attributed to after the marker: "Slowed by Maker". */
    private val BY_TAIL = Regex("\\s+by\\s+\\S.*$", RegexOption.IGNORE_CASE)

    /**
     * Quote marks that wrap a title, and the mark that closes each. Apostrophes are not here: they end
     * real names ("Sick 'o Pussies") and are never packaging.
     */
    private val QUOTE_PAIRS = mapOf('“' to '”', '«' to '»', '"' to '"')

    /**
     * Every way the title could be read, best first, with the evidence that scored it.
     *
     * [parse] uses the winner; the weight trainer fits on the whole list and the debug log prints the
     * first three, which is what makes a wrong answer explainable instead of mysterious.
     */
    fun analyse(input: TitleInput): List<Hypothesis> = ranked(
        read(input),
        input.uploader.orEmpty(),
        input.publisherArtist,
        releaseSong(input),
        input.habit,
    )

    /** Every reading of [reading], best first, with the weights each one scored. */
    private fun ranked(
        reading: Reading,
        uploader: String,
        publisher: String?,
        release: String?,
        habit: DashHabit?,
    ): List<Hypothesis> =
        hypothesise(reading, uploader, publisher)
            .map { hypothesis ->
                val (score, features) = score(hypothesis, reading, uploader, publisher, release, habit)
                hypothesis.copy(
                    score = score,
                    features = features,
                    songSigned = signedGroup(hypothesis.titleRaw, uploader, publisher) != null,
                )
            }
            .sortedByDescending { it.score }

    fun parse(input: TitleInput): ParseResult = parseTyped(prepared(input))

    /**
     * The upload with its announcement taken off. "Premiere: Maker - Song" is a channel showing
     * somebody else's record, so the channel is not one of its artists even when the release info
     * lists it as one.
     */
    private fun prepared(input: TitleInput): TitleInput {
        val typed = Text.stripInvisible(input.title)
        val announced = ANNOUNCEMENT.find(typed)
        val title = (if (announced == null) typed else typed.substring(announced.range.last + 1))
            .let { FILE_ENDING.replace(it, "") }
            .let { SAVED_FROM.replace(it, "") }
            .let { STARRED_PROMO.replace(it, "") }
            .let { BARE_PROMO.replace(it, "") }
            .let { BARE_PRODUCER.replace(it, "") }
            .let { TRACK_NUMBER.replace(it, "") }
            .let { if (announced == null) it else withoutLabel(it, input) }
            .let { withoutPrefix(it, input) }
            .let { withoutSignature(it, input) }
            .let { GUEST_SIDE.replace(it, " $1") }
            .ifBlank { input.title }
        val publisher = if (announced == null) input.publisherArtist?.let { spelledAsList(it, input.uploader.orEmpty()) }
        else input.publisherArtist?.let { credit ->
            removeCredits(credit, listOf(input.uploader.orEmpty())).ifBlank { null }
        }
        return if (title == input.title && publisher == input.publisherArtist) input
        else input.copy(title = title, publisherArtist = publisher)
    }

    /** "Maker and Other" from the account Maker is two acts, though "and" alone never says so. */
    private fun spelledAsList(credit: String, uploader: String): String {
        val sides = AND.split(credit)
        return if (sides.size == 2 && sides.any { it in AccountNames.of(uploader) }) sides.joinToString(" & ") else credit
    }

    /**
     * What is written in front of the act: "[Event/Game] Maker - Song", "5. Maker - Song", "LBL012 Maker -
     * Song". It is no part of the name, and with it no other evidence recognises the name.
     */
    private fun withoutPrefix(title: String, input: TitleInput): String {
        val opening = title.trimStart()
        if (opening.firstOrNull() !in setOf('[', '【') && opening.substringBefore(' ').none(Char::isDigit)) return title
        val dash = SpanScanner.scan(title).firstOrNull { it.kind == SpanKind.DASH || it.kind == SpanKind.PIPE }
            ?: return title
        val side = title.substring(0, dash.start).trim()
        if (Text.fold(side) in model.knownArtists || vouched(side, input)) return title
        LEADING_GROUP.find(title)?.takeIf { it.range.last < dash.start }?.let { group ->
            val inner = group.groupValues[1]
            val rest = title.substring(group.range.last + 1)
            val packaging = inner.count(Char::isLetterOrDigit) > 1 && VersionReader.read(inner).isEmpty() &&
                !GUEST_GROUP.containsMatchIn(group.value) && VersionLexicon.junkReason(inner) == null
            if (packaging) return rest
        }
        // "5. Song - Maker" is a track list's own order, and there the number is in front of the song.
        val behind = title.substring(dash.end).split(" | ", " - ").first().trim()
        NUMBERED.find(title)?.takeIf { !vouched(behind, input) }?.let { return title.substring(it.range.last + 1) }
        val word = side.substringBefore(' ')
        val name = side.substring(word.length).trim()
        val number = word.any(Char::isDigit) && word.last().isLetterOrDigit() && !vouched(word, input)
        return if (number && name.firstOrNull()?.isLetterOrDigit() == true && vouched(name, input)) title.substring(word.length).trimStart() else title
    }

    /** "Song By Maker" from Maker's own account. */
    private fun withoutSignature(title: String, input: TitleInput): String {
        if (!title.contains(" by ", ignoreCase = true)) return title
        val signature = SIGNATURE.find(title) ?: return title
        val song = title.substring(0, signature.range.first)
        val version = VersionLexicon.typeOf(song.substringAfterLast(' '))
        return if (version == null && song.isNotBlank() && vouched(signature.groupValues[1], input)) song else title
    }

    /** Whether [name] is, as a whole, the account or an act the release info lists. */
    private fun vouched(name: String, input: TitleInput): Boolean = name in AccountNames.of(input.uploader.orEmpty()) ||
        Text.fold(name).let { it.isNotEmpty() && it in Text.credits(input.publisherArtist.orEmpty()) }

    /** "Maker - Song - Label", which is how a channel announces a record, without the label. */
    private fun withoutLabel(title: String, input: TitleInput): String {
        val dashes = SPACED_DASH.findAll(title).toList()
        if (dashes.size != 2) return title
        val label = title.substring(dashes[1].range.last + 1)
        val first = title.substring(0, dashes[0].range.first)
        val isLabel = first.any(Char::isLetter) && label.any(Char::isLetter) &&
            label.none { it in "()" } && VersionReader.read(label).isEmpty() && !SONG_PART.containsMatchIn(label) &&
            !sharesCredit(label, input.publisherArtist.orEmpty()) &&
            !" ${looseFold(input.releaseTitle.orEmpty())} ".contains(" ${looseFold(label)} ")
        return if (isLabel) title.substring(0, dashes[1].range.first) else title
    }

    private fun parseTyped(input: TitleInput): ParseResult {
        val uploaderName = input.uploader?.trim().orEmpty()
        val publisher = input.publisherArtist?.trim()?.takeIf { it.isNotEmpty() }

        val reading = read(input)
        if (reading.sides.isEmpty() && reading.versions.isEmpty()) {
            return raw(input, "nothing to read")
        }

        val hypotheses = ranked(reading, uploaderName, publisher, releaseSong(input), input.habit)
        val best = hypotheses.firstOrNull()
            ?: return raw(input, "no hypothesis")
        return render(input, reading, hypotheses, best)
    }

    /**
     * Every reading of [input], each one rendered through the ownership rules as if it had won, best
     * first. The weight trainer labels a row with the reading whose *rendered artist* reproduces the
     * gold credit — the shipped objective — so it needs the whole pipeline per hypothesis, not just
     * the scores.
     */
    internal fun analyseWithResults(typed: TitleInput): List<Pair<Hypothesis, ParseResult>> {
        val input = prepared(typed)
        val uploaderName = input.uploader?.trim().orEmpty()
        val publisher = input.publisherArtist?.trim()?.takeIf { it.isNotEmpty() }
        val reading = read(input)
        if (reading.sides.isEmpty() && reading.versions.isEmpty()) return emptyList()
        val hypotheses = ranked(reading, uploaderName, publisher, releaseSong(input), input.habit)
        if (hypotheses.isEmpty()) return emptyList()
        return hypotheses.map { it to render(input, reading, hypotheses, it) }
    }

    /** The whole answer for one reading that was chosen: ownership, rendering, confidence. */
    private fun render(
        input: TitleInput,
        reading: Reading,
        hypotheses: List<Hypothesis>,
        best: Hypothesis,
    ): ParseResult {
        val uploaderName = input.uploader?.trim().orEmpty()
        val publisher = input.publisherArtist?.trim()?.takeIf { it.isNotEmpty() }
        val margin = best.score - (hypotheses.getOrNull(1)?.score ?: BEST_WITHOUT_RIVAL)

        val reasons = mutableListOf<String>()
        best.notes.forEach { reasons += it }

        // The stages of the version, and who owns the audio because of them.
        val bareVersion = bareVersionOf(best.titleRaw, reading, input)
        val chain = (reading.versions + listOfNotNull(bareVersion)).map { credit ->
            credit.copy(makers = credit.makers.mapNotNull { versionMaker(it, input) })
        }
        val ownership = ownership(
            chain, best, uploaderName, publisher, reading.versions.isNotEmpty(),
            coveredBy = COVER_BY.find(input.title)?.groupValues?.get(1)?.trim(), reasons,
        )

        val baseArtist = ownership.artist
            ?.let { normaliseCredit(it) }
            // A name the release info spells the same way is the name: "Gezellige Uptempo" is not an act
            // called Gezellige that plays uptempo.
            ?.let { name ->
                val kept = acts(publisher.orEmpty()).map { Text.fold(it) }.toSet()
                acts(name).joinToString(" & ") { act ->
                    val account = AccountNames.of(uploaderName)
                    if (account.main != uploaderName && Text.fold(act) == Text.fold(uploaderName)) account.main
                    else if (Text.fold(act) in kept) act.trim()
                    else stripDecorations(stripGenre(act, input.genre), corroborated(act, uploaderName, publisher))
                }
            }
            ?.takeIf { it.isNotEmpty() }
        val baseTitle = cleanTitleText(
            if (bareVersion == null) best.titleRaw else stripBareVersion(best.titleRaw, bareVersion),
        )
        if (baseTitle.isEmpty()) return raw(input, "no title left after cleaning")

        val featured = featuredInActText(best.artistRaw)
        val artist = withFeatured(baseArtist, featured, best.artistRaw, reasons)
        val registered = registeredTitle(input, baseTitle, chain, best)
        val title = if (registered == null) renderTitle(baseTitle, chain, reading)
        else renderTitle(registered.base, registered.chain, reading.copy(trailingVersionSeparator = null))
        val named = registered?.chain ?: chain

        // With one side and no dash there is no orientation to guess: the only question left is whether
        // an act is named, and it is not. Saying so confidently also saves the catalogue a request.
        val confidence = if (reading.sides.size <= 1) {
            maxOf(confidence(margin, reasons.size, ownership.confident), CONFIDENT_NO_DASH)
        } else {
            confidence(margin, reasons.size, ownership.confident)
        }
        return ParseResult(
            artist = artist.ifEmpty { null },
            artistCredits = if (artist.isEmpty()) emptyList() else Text.creditNames(artist),
            title = title,
            baseTitle = registered?.base ?: baseTitle,
            chunks = chunksOf(reading, best),
            version = named.lastOrNull()?.type,
            versionArtists = named.flatMap { it.makers }.filter { it.isNotBlank() },
            finalVersionArtists = named.lastOrNull()?.makers.orEmpty(),
            source = ownership.source,
            confidence = confidence,
            reasons = reasons,
            hypotheses = hypotheses.take(4),
        )
    }

    /**
     * The typed title cut into the pieces [best] used, in the order it was typed: the act side, the
     * song, each version bracket, featured acts, and what was thrown away. A side the reading did not
     * credit is the song, which is what makes a flipped dash read correctly in the player.
     */
    private fun chunksOf(reading: Reading, best: Hypothesis): List<TitleChunk> = reading.pieces.map { piece ->
        val role = when (piece.kind) {
            Piece.Kind.VERSION -> ChunkRole.VERSION
            Piece.Kind.JUNK -> ChunkRole.JUNK
            Piece.Kind.TEXT -> if (piece.side in best.artistSides) ChunkRole.ACT else ChunkRole.SONG
        }
        TitleChunk(piece.text, role)
    }.filter { it.text.isNotBlank() }

    // ---- reading ----

    /** Everything the scanner found, classified. */
    private data class Reading(
        val sides: List<String>,
        val versions: List<VersionCredit>,
        val junk: List<String>,
        /** Which side index each version bracket followed, so a bracket can be read as title-first. */
        val versionAfterSide: List<Int> = emptyList(),
        /**
         * The separator that preceded each side, as the uploader typed it ("-", "/", "|"). A song that
         * spans several sides — a medley, "Dissident / Why Go / Deep" — keeps the separator it was
         * written with, because turning a slash into a dash invents a title nobody has.
         */
        val separators: List<String> = emptyList(),
        /** The title as it was typed, cut into the pieces the reading used, in order. */
        val pieces: List<Piece> = emptyList(),
        /**
         * The separator the uploader typed between the song and a version bracket that closes the
         * title — "Mindspin - (John Anno Remix)". It is part of how the title is written, so it is
         * rendered back where it was typed instead of being thrown away with the side it followed.
         */
        val trailingVersionSeparator: String? = null,
    )

    /** One span of the typed title, already classified but not yet assigned to act or song. */
    private data class Piece(val text: String, val kind: Kind, val side: Int?) {
        enum class Kind { TEXT, VERSION, JUNK }
    }

    /**
     * `Song - Slowed` is one song and its version, not an act and a song.
     *
     * A spaced dash reads as act-before-song, so `Song Name - Slowed` was filed under an act called
     * "Song Name" and a song called "Slowed": two pages that never existed. The right
     * side settles it when the whole of it is a version head, so the dash becomes a version separator,
     * the reading follows as usual, and the version is written where a version belongs.
     *
     * Only the speed markers are read this way, and the label set is why. Of the titles there that put
     * a bare version word after a dash, most mean it as the act: `Karmasutra (Punk Funk Dub) - Mashup`
     * is an act called "Mashup", and so are "Version", "Demo", "Live", "Original", "VIP" and "Ext" —
     * the same words the lexicon holds as version types. Slowed, sped up and nightcore are not names
     * anybody uploads under, so those three are the only heads that turn a dash into a version.
     *
     * The words uploaders put around one of them belong to it: a bare "Super Slowed" or "Slowed +
     * Reverb" after the dash was a name the artist field took and a song to go with it, so the scale
     * word and the reverb tail are read with the head. [VersionLexicon.takeTypeOf] is what decides
     * that; anything else in the phrase still leaves the dash alone.
     *
     * A word the vocabulary holds as an act is left alone even then: the shipped vocabulary is the
     * only witness that can outrank this rule.
     */
    private fun dashVersionAsGroup(input: TitleInput): String {
        val title = input.title
        val tail = SLASH_SPEED.find(title)
        if (tail != null &&
            SpanScanner.scan(title).any { it.kind == SpanKind.SLASH && it.start in tail.range }
        ) {
            return title.substring(0, tail.range.first) + " (${tail.groupValues[1]})"
        }
        val dash = DASH_AFTER.findAll(title).lastOrNull()
            ?.takeIf { it.range.last + 1 < title.length } ?: return title
        val head = title.substring(dash.range.last + 1).trim()
        if (head.isEmpty()) return title
        val song = title.substring(0, dash.range.first).trim()
        if (song.isEmpty()) return title
        if (closesAsVersion(head, song, input)) return "$song ($head)"
        // A take that opens the side, with the rest of the side still to be read: the maker's group
        // ("Song - Slowed & Reverb (Maker, Other)"), what else was done to the file ("Song - Sped Up
        // (Bass Boost)"), or the uploader's note. Only the take becomes a version, and the rest is
        // written back where it was typed, so the words around it keep their own reading.
        openingTake(head)?.let { take ->
            val rest = head.substring(take.length).trim()
            // Two version credits in one side is a chain this rule did not see the uploader write: a
            // group that is itself a take ("Song - Slowed (TikTok Version)") belongs to the reader that
            // already reads it, and inventing a second stage here made its first word the version maker.
            if (VersionReader.read(rest).isEmpty()) return "$song ($take) $rest".trim()
        }
        // Two takes joined by a slash are one take, and the slash is the only separator a scene uses
        // between them ("sped up/nightcore", "slowed/daycore"). The scanner reads that slash as a side
        // of its own, so it is folded here, and only for a side that is nothing but the take.
        val joined = head.replace(TAKE_JOINERS, " ").trim()
        if (joined != head) {
            val take = Text.fold(joined) !in model.knownArtists &&
                VersionLexicon.takeTypeOf(joined) != null
            return if (take) "$song ($joined)" else title
        }
        // A take that closes the side can still be a maker's ("Song - Maker Slowed") or an attribution
        // ("Song - Slowed by Maker"). The take is looked for at the end, and the words around it stay
        // where they were: the bracket reader is what turns "Slowed by Maker" into a maker's take.
        if (head.any { it in "()[]{}\"'“”«»|/" }) return title
        if (Text.fold(head) in model.knownArtists) return title
        val unattributed = BY_TAIL.replace(head, "").trim()
        val versionAt = if (VersionLexicon.speedTailOf(unattributed) != null) unattributed else head
        if (VersionLexicon.speedTailOf(versionAt) == null) return title
        // The words in front of the take are the song when the other side is the account: "Maker - Song Slowed".
        if (unattributed == head && vouched(song, input)) {
            val words = Text.words(head)
            val take = (1 until words.size).lastOrNull { VersionLexicon.takeTypeOf(words.takeLast(it).joinToString(" ")) != null }
            if (take != null) {
                return title.substring(0, dash.range.last + 1) + words.dropLast(take).joinToString(" ") +
                    " (${words.takeLast(take).joinToString(" ")})"
            }
        }
        return "$song ($head)"
    }

    /**
     * `Song - Radio Edit`, `Song - 2012 Remaster`: how the streaming stores write a version.
     *
     * The words in front of the version word must name nobody, and one word is enough only for the few
     * that nobody uploads under. When the other side is the act there would be no song left, so
     * `Maker - Original Mix` stays as it is.
     */
    private fun closesAsVersion(head: String, song: String, input: TitleInput): Boolean {
        if (head.any { it in "()[]{}|/" } || Text.fold(head) in model.knownArtists) return false
        val credit = VersionReader.read(head).singleOrNull() ?: return false
        if (credit.type in VersionLexicon.speedTypes) return false
        if (credit.makers.any { !Genres.describesVersion(it) }) {
            // "Song - Maker Remix": nobody is called that and no song is, so it is the version, unless
            // the other side is an act and this is what its song is called.
            return credit.type in REWORKED && Text.fold(credit.typeWords.lastOrNull().orEmpty()) ==
                Text.fold(VersionReader.canonicaliseWords(Text.words(head).last())) &&
                (SEPARATED.containsMatchIn(song) ||
                    // The release info names somebody else, so the other side is not the act either.
                    !input.publisherArtist.isNullOrBlank() && !corroborated(song, input.uploader.orEmpty(), input.publisherArtist) &&
                    credit.makers.all { it in AccountNames.of(input.uploader.orEmpty()) } &&
                    !vouched(input.publisherArtist, input.copy(publisherArtist = null)) ||
                    Text.fold(song) !in model.knownArtists &&
                    !corroborated(song, input.uploader.orEmpty(), input.publisherArtist) &&
                    credit.makers.any { corroborated(it, input.uploader.orEmpty(), input.publisherArtist) ||
                        Text.fold(it) in model.knownArtists })
        }
        if (Text.words(head).size < 2 && Text.fold(head) !in LONE_VERSIONS) return false
        return SEPARATED.containsMatchIn(song) ||
            !corroborated(song, input.uploader.orEmpty(), input.publisherArtist) &&
            !input.uploader.isNullOrBlank()
    }

    /**
     * The take a side opens with, as it was typed, when the side carries more after it.
     *
     * Only the part before the first bracket is looked at, and it has to be a take on its own, so a
     * side that merely mentions a take later ("Song - Foo (Sped Up)") is left to the bracket reader.
     * The slash a scene writes between two takes ("sped up/nightcore") is folded to the space the
     * take test reads, which is the only place those two words are one take.
     */
    private fun openingTake(head: String): String? {
        val at = head.indexOfFirst { it in "([{" }
        if (at <= 0) return null
        val take = head.substring(0, at).trim()
        if (take.isEmpty() || Text.fold(take) in model.knownArtists) return null
        return take.takeIf { VersionLexicon.takeTypeOf(take.replace(TAKE_JOINERS, " ")) != null }
    }

    private fun read(input: TitleInput): Reading {
        val title = dashVersionAsGroup(input)
        val detachedSpeed = title != input.title && SLASH_SPEED.containsMatchIn(input.title)
        val spans = SpanScanner.scan(title) { text, dash ->
            val left = text.substring(0, dash).trim()
            val credit = Text.fold(left)
            val publisher = input.publisherArtist.orEmpty()
            val releaseCredits = Text.credits(publisher)
            val leftCredits = Text.credits(left)
            val spaced = text[dash - 1].isWhitespace() || text[dash + 1].isWhitespace()
            credit.length >= 2 && (left in AccountNames.of(input.uploader.orEmpty()) ||
                credit == Text.fold(publisher) ||
                (leftCredits.size > 1 && leftCredits.all { it in releaseCredits }) ||
                (spaced && (credit in model.knownArtists ||
                    leftCredits.size > 1 && leftCredits.all { it in model.knownArtists })))
        }
        val sides = mutableListOf<String>()
        val versions = mutableListOf<VersionCredit>()
        val junk = mutableListOf<String>()
        val versionAfterSide = mutableListOf<Int>()
        val separators = mutableListOf<String>()
        val pieces = mutableListOf<Piece>()
        val bare = StringBuilder()
        var pendingSeparator: String? = null
        // How much of the side being accumulated has already been handed out as a piece. A bracket in
        // the middle of a side is a piece of its own, and the text before it has to come first or the
        // cards would be drawn out of order.
        var emitted = 0
        // The separator in front of the version bracket, kept only while that bracket stays the last
        // thing in the title: text written after it means the dash belonged to the side, not the version.
        var versionSeparator: String? = null
        // Whether the last thing read was a separator with nothing after it: "Song - (Remix)". A
        // bracket that becomes the song ("mewithoutYou - (B) (Demo)") spends the dash on itself.
        var afterSeparator = false
        // A bracket that was taken out leaves the space in front of it to whatever comes next.
        var gap = false

        fun emitText() {
            val text = bare.substring(emitted).trim()
            if (text.isNotEmpty()) pieces += Piece(text, Piece.Kind.TEXT, sides.size)
            emitted = bare.length
        }

        /**
         * Joins a piece back the way it was written. The spans carry the spacing the uploader typed,
         * so "A(b)CD" stays one word and "「A」~「B」" keeps its gaps.
         */
        fun appendText(part: String, spaceBefore: Boolean = true) {
            if (part.isEmpty()) return
            val spaced = spaceBefore || gap
            gap = false
            when {
                bare.isEmpty() || !spaced -> bare.append(part)
                else -> bare.append(' ').append(part)
            }
        }

        fun flushSide() {
            emitText()
            val text = bare.toString().trim()
            if (text.isNotEmpty()) {
                separators += pendingSeparator.orEmpty()
                sides += text
                pendingSeparator = null
            }
            bare.setLength(0)
            gap = false
            emitted = 0
        }

        for (span in spans) {
            when {
                span.kind == SpanKind.DASH || span.kind == SpanKind.PIPE || span.kind == SpanKind.SLASH -> {
                    flushSide()
                    pendingSeparator = span.raw
                    afterSeparator = true
                }

                span.isGroup -> {
                    emitText()
                    // A version typed in styled letters is still that version; a name keeps its letters.
                    val inner = span.inner.trim().let { typed ->
                        Text.plainLetters(typed).takeIf { it != typed && VersionReader.read(it).isNotEmpty() } ?: typed
                    }
                    when (val group = classifyGroup(inner, square = span.raw.first() in "[【〖", input)) {
                        is Group.Version -> {
                            versions += group.credits
                            gap = gap || span.spaceBefore
                            val detached = detachedSpeed && span == spans.last() && inner.equals("speed", ignoreCase = true)
                            versionAfterSide += if (detached) -1 else sides.size
                            pieces += Piece(inner, Piece.Kind.VERSION, sides.size)
                            // Only a separator with nothing read after it belongs to the bracket.
                            versionSeparator = if (afterSeparator) pendingSeparator else null
                            afterSeparator = false
                        }
                        is Group.Junk -> {
                            junk += inner
                            gap = gap || span.spaceBefore
                            pieces += Piece(inner, Piece.Kind.JUNK, sides.size)
                        }
                        is Group.Credit -> if (inner.isNotBlank()) {
                            versionSeparator = null
                            afterSeparator = false
                            // Bracket text that is neither junk nor a version is part of the song:
                            // "Delilah (pull me out of this)" keeps its brackets, and so does a guest
                            // a bracket merely names — "Cardigan (feat. Lil Durk)" is the song as
                            // MusicBrainz files it, not a credit the uploader typed.
                            appendText(span.raw, spaceBefore = span.spaceBefore)
                        }
                        Group.Empty -> junk += inner
                    }
                }

                else -> {
                    // Only what is junk goes: the punctuation a piece was typed with belongs to it,
                    // and the title's own edges are tidied once, on the whole title.
                    val cleaned = cleanPieceText(span.raw).ifEmpty { span.raw.trim() }
                    appendText(cleaned, spaceBefore = span.spaceBefore)
                    if (cleaned.isNotEmpty()) {
                        versionSeparator = null
                        afterSeparator = false
                    }
                }
            }
        }
        flushSide()
        return withoutPackaging(
            Reading(sides, versions, junk, versionAfterSide, separators, pieces, versionSeparator), input,
        )
    }

    /**
     * The reading without the sides that only describe the upload: its genre ("Song | DEEP HOUSE | EDM"),
     * the channel signing its own title ("Maker - Song | Channel"), and the tail of a title written as a
     * list of facts ("Song | Series | OST | Singer | Channel").
     */
    private fun withoutPackaging(reading: Reading, input: TitleInput): Reading {
        val sides = reading.sides
        if (sides.size < 2) return reading
        // "Maker @ Event | Place | Date" is a recording of a night, and all of it is the title.
        val stage = sides[0].substringBefore(" @ ", "").trim()
        if (stage.isNotEmpty() && vouched(stage, input)) return reading.copy(
            sides = listOf(joinSides(reading, sides.indices)),
            separators = listOf(""),
            versionAfterSide = reading.versionAfterSide.map { 0 },
            pieces = reading.pieces.map { if (it.side == null) it else it.copy(side = 0) },
        )
        val uploader = Text.fold(input.uploader.orEmpty())
        val publisher = input.publisherArtist.orEmpty()
        fun piped(index: Int) = reading.separators.getOrNull(index)?.trim() in PIPES
        fun isAct(index: Int): Boolean = sides[index] in AccountNames.of(input.uploader.orEmpty()) ||
            sharesCredit(sides[index], input.uploader.orEmpty()) || sharesCredit(sides[index], publisher)

        val kept = sides.indices.toMutableList()
        for (index in sides.indices.reversed()) {
            if (index == 0 || kept.size < 2) break
            val side = sides[index]
            val others = kept.filter { it != index }
            // With only an act left there would be no song: "Maker - Techno" is a track called Techno.
            val songLeft = others.any { !isAct(it) && sides[it].any(Char::isLetter) && (others.size > 1 || Text.fold(sides[it]) !in model.knownArtists) }
            val genre = Genres.isGenre(side) && !isAct(index) && songLeft &&
                (piped(index) || Text.words(side).size > 1)
            val signature = others.size > 1 && index == sides.lastIndex && Text.fold(side) == uploader &&
                Text.fold(publisher) != uploader && (piped(index) || others.any { sharesCredit(sides[it], publisher) })
            val date = others.size > 1 && DATE.matches(side)
            if (genre || signature || date) kept -= index
        }
        // Only a list that runs to the end of the title: a dash after a pipe is still a dash.
        val pipes = sides.indices.reversed().takeWhile { it > 0 && piped(it) }
        if (pipes.size >= 2 && publisher.isNotBlank() && (1..<pipes.last()).none { piped(it) }) {
            val dashed = kept.filter { it !in pipes }
            if (dashed.size > 1) {
                kept -= pipes.toSet()
            } else {
                val act = kept.firstOrNull { sharesCredit(sides[it], publisher) }
                val song = kept.first { it != act }
                kept.retainAll(listOfNotNull(act, song).toSet())
            }
        }
        if (kept.size == sides.size) return reading
        val moved = kept.withIndex().associate { (to, from) -> from to to }
        return reading.copy(
            sides = kept.map { sides[it] },
            separators = kept.map { reading.separators[it] },
            // A bracket that closed a dropped side is the version of the song all the same.
            versionAfterSide = reading.versionAfterSide.map { moved[it] ?: -1 },
            junk = reading.junk + sides.filterIndexed { index, _ -> index !in moved },
            pieces = reading.pieces.map { piece ->
                when {
                    piece.side == null || piece.kind != Piece.Kind.TEXT -> piece
                    piece.side in moved -> piece.copy(side = moved[piece.side])
                    else -> Piece(piece.text, Piece.Kind.JUNK, null)
                }
            },
        )
    }

    private sealed interface Group {
        data class Version(val credits: List<VersionCredit>) : Group
        data class Credit(val text: String) : Group
        data class Junk(val reason: String) : Group
        data object Empty : Group
    }

    private fun classifyGroup(inner: String, square: Boolean, input: TitleInput): Group {
        if (inner.isBlank()) return Group.Empty
        // A bracket that names a version is a version, whatever promo word it also carries. The version
        // is the only thing that tells this file apart from the original, so "(Exclusive Remix)",
        // "(Promo Only clean Edit)" and "(Grid Master Mix)" are kept; the junk words inside them stay
        // with them, because a catalogue spells those versions with them too.
        VersionReader.read(inner).let { credits ->
            if (credits.isNotEmpty()) return Group.Version(credits)
        }
        if (VersionLexicon.junkReason(inner) != null) return Group.Junk("promo")
        // A producer credit is metadata about someone who is not an artist of the recording.
        if (VersionLexicon.producerCredit.containsMatchIn(inner)) return Group.Junk("producer")
        // Square brackets are where a channel files the record: "[NCS Release]", "[PI06]", "[Phonk]".
        if (square && (CATALOGUE_NUMBER.matches(inner) || LABEL_GROUP.containsMatchIn(inner) ||
                Genres.isGenre(inner) || Text.sameLetters(inner, input.uploader.orEmpty()) ||
                Text.sameLetters(inner, withoutContainerTail(input.uploader.orEmpty())))
        ) return Group.Junk("label")
        // Every other bracket is text: a guest it names stays where it was typed, in the title.
        return Group.Credit(inner)
    }

    /** "Tronic Music" signs its records "[Tronic]". */
    private fun withoutContainerTail(account: String): String =
        Text.words(account).dropLastWhile { it.lowercase() in CONTAINER_TAILS }.joinToString(" ")

    // ---- hypotheses ----

    /**
     * The ways a dash can be read. The uploader and the publisher are deliberately *not* hypotheses:
     * a channel account is not the act of the track it reposts, so "the uploader is the artist" only
     * applies when no side names anybody at all, which [ownership] handles as its fallback.
     */
    private fun hypothesise(reading: Reading, uploader: String, publisher: String?): List<Hypothesis> {
        val sides = reading.sides
        if (sides.isEmpty()) return listOf(Hypothesis("", "", IdentitySource.RAW))
        val out = mutableListOf<Hypothesis>()
        // "Artist - Title …": the credit sits before the dash. Every side is tried, so a label prefix
        // ("Kontor Records - DJ Promo - Shut Up!") can be dropped instead of becoming the act.
        for (index in sides.indices) {
            val artist = sides[index]
            val title = joinSides(reading, index + 1 until sides.size)
            if (title.isBlank()) continue
            out += Hypothesis(
                artistRaw = artist,
                titleRaw = title,
                source = IdentitySource.PREFIX_WITH_PUBLISHER,
                notes = listOf("dash: '${artist.take(28)}' is the act, the rest is the song"),
                titleSides = (index + 1 until sides.size).toSet(),
                artistSide = index,
            )
        }
        // "Title - Artist": the credit trails the song, which is common on label and bootleg uploads.
        if (sides.size >= 2) {
            out += Hypothesis(
                artistRaw = sides.last(),
                titleRaw = joinSides(reading, 0 until sides.size - 1),
                source = IdentitySource.DASH_FLIP,
                notes = listOf("dash flipped: '${sides.last().take(28)}' trails the song"),
                titleSides = (0 until sides.size - 1).toSet(),
                artistSide = sides.lastIndex,
            )
        }
        actsAcrossSides(reading, uploader, publisher)?.let { count ->
            val acts = sides.take(count)
            out += Hypothesis(
                artistRaw = acts.joinToString(" & "),
                titleRaw = joinSides(reading, count until sides.size),
                source = IdentitySource.PREFIX_WITH_PUBLISHER,
                notes = listOf("dash: the first $count sides are acts, the rest is the song"),
                titleSides = (count until sides.size).toSet(),
                artistSide = 0,
                artistSides = (0 until count).toSet(),
            )
        }
        actInBracket(reading, uploader, publisher)?.let { (song, acts) ->
            out += Hypothesis(
                artistRaw = acts,
                titleRaw = song,
                source = IdentitySource.PREFIX_WITH_PUBLISHER,
                notes = listOf("the bracket behind the song names who made it"),
                titleSides = setOf(0),
                inBracket = true,
            )
        }
        // Nothing but a song: no side is an act, and the fallback decides who it belongs to.
        out += Hypothesis(
            artistRaw = "",
            titleRaw = joinSides(reading, sides.indices),
            source = IdentitySource.RAW,
            notes = listOf("no act in the title"),
            titleSides = sides.indices.toSet(),
        )
        return out
    }

    /**
     * How many of the leading sides are acts when each act got a dash of its own ("Maker - Other -
     * Song"), or null when that is not what the title says.
     *
     * "Maker - Song - Part Two" has the same shape and is far more common, so every one of the sides has
     * to be vouched for: by the release info where there is any, and otherwise by the vocabulary, for a
     * name long enough not to be an ordinary word.
     */
    private fun actsAcrossSides(reading: Reading, uploader: String, publisher: String?): Int? {
        val sides = reading.sides
        if (sides.size < 3) return null
        val credits = publisher?.takeIf { Text.fold(it) != Text.fold(uploader) }
        fun vouched(side: String): Boolean {
            val folded = Text.fold(side)
            if (credits != null) return Text.credits(side).all { it in Text.credits(credits) }
            return folded == Text.fold(uploader) || folded in model.knownArtists && folded.length >= 5
        }
        val count = sides.takeWhile(::vouched).size
        return count.takeIf { it >= 2 && it < sides.size && sides[it].any(Char::isLetter) }
    }

    /**
     * "Song (Maker & Other)": the song and the acts, for a title without a dash. Only when the release
     * info or the account names every act in the bracket, because a bracket is usually part of the song.
     */
    private fun actInBracket(reading: Reading, uploader: String, publisher: String?): Pair<String, String>? {
        val side = reading.sides.singleOrNull() ?: return null
        val group = SpanScanner.scan(side).lastOrNull()?.takeIf { it.isGroup && side.trimEnd().endsWith(it.raw) } ?: return null
        val inner = group.inner.trim()
        if (GUEST_GROUP.containsMatchIn(group.raw) || inner.none(Char::isLetter)) return null
        val song = side.trimEnd().removeSuffix(group.raw).trim()
        if (song.none(Char::isLetter)) return null
        val named = Text.credits(publisher.orEmpty()) + Text.fold(uploader)
        val acts = Text.credits(inner).filter { it.isNotEmpty() }
        return (song to inner).takeIf { acts.isNotEmpty() && acts.all { it in named } }
    }

    /** Whether the first side is the label showing the act on the second: "Label - Maker - Song". */
    private fun hasLabelPrefix(reading: Reading, uploader: String, publisher: String?): Boolean =
        reading.sides.size >= 3 && !publisher.isNullOrBlank() && uploader.isNotBlank() &&
            Text.fold(reading.sides[0]) == Text.fold(uploader) &&
            !sharesCredit(reading.sides[0], publisher) && sharesCredit(reading.sides[1], publisher)

    /**
     * Several sides written as one title with the separators the uploader typed. A medley stays a
     * medley ("Dissident / Why Go / Deep") and a hyphen stays a hyphen, because the separator is part
     * of how the song is named and not ours to normalise.
     */
    private fun joinSides(reading: Reading, indices: Iterable<Int>): String {
        val out = StringBuilder()
        for (index in indices) {
            if (index !in reading.sides.indices) continue
            if (out.isNotEmpty()) {
                val separator = reading.separators.getOrNull(index).orEmpty()
                out.append(if (separator.isBlank()) " - " else " $separator ")
            }
            out.append(reading.sides[index])
        }
        return out.toString()
    }

    // ---- scoring ----

    /**
     * Scores one hypothesis. The feature map carries the **raw** indicator values (1, -1, …); the
     * weights are applied exactly once, here, when the score is summed — so the map the UI and the
     * trainer read is the evidence itself, and a fitted table can be dotted against it directly.
     */
    private fun score(
        hypothesis: Hypothesis,
        reading: Reading,
        uploader: String,
        publisher: String?,
        release: String?,
        habit: DashHabit?,
    ): Pair<Double, Map<String, Double>> {
        val table = weights.asMap()
        fun sum(features: Map<String, Double>): Double =
            features.entries.sumOf { (name, value) -> (table[name] ?: 0.0) * value }
        val typedArtist = hypothesis.artistRaw.trim()
        // A bracket that names the account or the release's acts says who reworked this side, so it is the
        // song: "Act - Song (Maker & Other)" from Maker. The names in it are no evidence for the side.
        val signed = signedGroup(typedArtist, uploader, publisher)
        val artist = signed ?: typedArtist
        if (artist.isEmpty()) {
            // Worth keeping, and sometimes the right answer: "You Oughta Know - 2015 (Remastered)"
            // has a dash inside the song, and the act is in the metadata, not in the title.
            val feature = mutableMapOf<String, Double>()
            feature["noActPrior"] = 1.0
            if (habit == DashHabit.NO_ACT && reading.sides.size > 1) feature["accountHabit"] = 1.0
            adjacency(hypothesis, reading)?.let { feature["bracketAdjacency"] = it }
            releaseVote("", hypothesis.titleRaw, release)?.let { feature["releaseTitleSong"] = it }
            return sum(feature) to feature
        }
        val titleText = hypothesis.titleRaw.trim()
        val foldedArtist = Text.fold(artist)
        val foldedUploader = Text.fold(uploader)
        val credits = Text.credits(artist)
        val features = mutableMapOf<String, Double>()

        fun add(name: String, value: Double = 1.0) {
            if (value != 0.0) features[name] = value
        }

        if (habit != null && habit == hypothesis.habit && !hypothesis.inBracket) add("accountHabit")
        if (hypothesis.artistSides.size > 1) add("actsAcrossSides")
        if (hypothesis.inBracket) add("actInBracket")
        if (hypothesis.artistSide in 0..1 && hypothesis.artistSides.size == 1 &&
            hypothesis.source != IdentitySource.DASH_FLIP && hasLabelPrefix(reading, uploader, publisher)
        ) add("labelPrefix", if (hypothesis.artistSide == 1) 1.0 else -1.0)

        val account = AccountNames.of(uploader)
        // Spelled another way at the end of a longer title, the account is its channel: "Act - Song | My Tube".
        val ownName = artist in account &&
            (foldedArtist == foldedUploader || reading.sides.size <= 2 ||
                hypothesis.artistSide == 0 && Text.sameLetters(artist, uploader))
        if (ownName) add("uploaderEqual")
        else if (account.holdsAny(credits.filter { it != foldedArtist })) {
            add("uploaderCredit")
        }
        if (!publisher.isNullOrBlank() && signed == null && sharesCredit(artist, publisher)) add("publisherCredit")
        if (publisher != null && Text.fold(publisher) == foldedUploader) {
            add("publisherEchoesUploader")
        }
        // The name we matched may be a song with its version cut off it: a bracket followed this side,
        // and a bracket follows the song. The vocabulary then matched something the uploader did not
        // write as an act, so the hit is worth less than a clean name — and the side it was cut from
        // pays "titleIsKnownArtist" for the same fact, which would count one observation twice.
        val bracketOnAct = adjacency(hypothesis, reading) == -1.0
        val knownAsAct = !bracketOnAct && model.knownArtists.contains(foldedArtist)
        // One ordinary word in a list is weak: "Harbours & Kings" holds a known name and is a song.
        // The guests behind a known act may be anybody, and a long list is no song.
        val knownCredits = if (bracketOnAct) 0 else credits.count { it in model.knownArtists }
        val knownShare = when {
            knownCredits == 0 -> 0.0
            knownCredits == credits.size || credits.any { ' ' in it && it in model.knownArtists } -> 1.0
            else -> {
                val hosts = Text.credits(GUESTS_FROM.replace(artist, ""))
                if (hosts.size > 2 || hosts.isNotEmpty() && hosts.all { it in model.knownArtists }) 1.0
                else knownCredits.toDouble() / credits.size
            }
        }
        val knownCreditAsAct = knownShare > 0
        if (knownAsAct) add("knownWhole")
        else if (knownCreditAsAct) add("knownCredit", knownShare)
        if (uploader.isNotEmpty() && uploaderWordsIn(artist, uploader)) {
            add("uploaderWordsInArtist")
        }
        // The guests a side names in a bracket are not its shape: "Song (feat. A & B)" is still a song.
        if (isCreditList(GUEST_GROUP.replace(artist, " "))) add("creditListShape")
        if (artist.any { it.isDigit() }) add("hasDigits")
        val words = Text.words(artist).size
        if (words in 1..3) add("wordCount3")
        if (words >= 6) add("wordCountLong")
        val artistKnown = knownAsAct ||
            knownCreditAsAct ||
            sharesCredit(artist, publisher.orEmpty()) ||
            ownName || account.holdsAny(credits.filter { it != foldedArtist })
        // The side we would keep as a song is itself an act, whole or as one of several credits: the dash
        // is then the other way round. Credits count as well as the whole string, because the model knows
        // "Maker" and "Other" but not the credit list they are written in.
        if (!artistKnown && titleText.isNotEmpty() && namesAnAct(titleText)) {
            add("titleIsKnownArtist")
        }
        if (channels.containsMatchIn(artist) && !model.knownArtists.contains(foldedArtist)) {
            add("isChannel")
        }
        // A bracket sits next to the song it belongs to. That is the one structural signal an upload
        // gives for free, and it decides the dash direction when nothing else does.
        adjacency(hypothesis, reading)?.let { add("bracketAdjacency", it) }
        if (signed != null) add("bracketNamesUploader", -1.0)
        else bracketNamesUploader(hypothesis, reading, uploader, publisher)
            ?.let { add("bracketNamesUploader", it) }
        // A song is never just a number, so a title side that is one means the dash is inside the song.
        if (VersionLexicon.bareNumber.matches(titleText)) add("titleIsBareNumber")
        // Words after the registered title are only its act when something else knows them as one:
        // "Song - Sad Piano Type Beat".
        val trailsUnknown = hypothesis.source == IdentitySource.DASH_FLIP && !artistKnown
        releaseVote(artist, titleText, release)?.takeUnless { it > 0 && trailsUnknown }
            ?.let { add("releaseTitleSong", it) }
        if (Text.isAllCaps(artist)) add("allCaps")
        if (hypothesis.source != IdentitySource.DASH_FLIP) add("firstSidePrior")
        // capsRatio is 0 for caseless scripts (CJK, Arabic, Hebrew — no uppercase exists), which
        // would hand every non-Latin side this bonus whatever the evidence; the feature only means
        // something for a script that actually cases.
        if (artist.any { it.isLowerCase() || it.isUpperCase() } &&
            Text.capsRatio(artist) < 0.6 && artist == artist.trim()
        ) add("nameCasing")

        return sum(features) to features
    }

    /**
     * How the registered title sees a reading: 1 when it is the whole song side, a little less when the
     * song side only holds it, -1 when it is the side credited as the act or reaches across the dash.
     */
    private fun releaseVote(artist: String, song: String, release: String?): Double? {
        val registered = release?.let { looseFold(withoutVersions(it)) }?.takeIf { it.isNotEmpty() } ?: return null
        val title = looseFold(song)
        val act = looseFold(artist)
        return when {
            title == registered -> 1.0
            act.isNotEmpty() && (act == registered || " $registered ".startsWith(" $act ")) -> -1.0
            " $title ".contains(" $registered ") -> 0.6
            else -> null
        }
    }

    /**
     * The registered title without the act some distributors put in front of it, or null when there is
     * none or it says nothing the upload does.
     */
    private fun releaseSong(input: TitleInput): String? {
        val typed = input.releaseTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // The stores write versions after a dash, and here as in a title that is a version.
        val release = dashVersionAsGroup(input.copy(title = typed))
        val dash = DASH_AFTER.find(release) ?: return release
        // The upload title pasted into the release info of somebody's own edit says nothing about the song.
        val ownEdit = Text.sameLetters(typed, input.title) && SpanScanner.scan(typed).any { group ->
            group.isGroup && VersionReader.read(group.inner).any { credit -> credit.makers.any { vouched(it, input) } }
        }
        if (ownEdit) return null
        val first = release.substring(0, dash.range.first).trim()
        val last = release.substring(dash.range.last + 1).trim()
        fun isAct(side: String) = corroborated(side, input.uploader.orEmpty(), input.publisherArtist)
        return if (last.isNotEmpty() && isAct(first)) last else if (first.isNotEmpty() && isAct(last)) first else release
    }

    /** The song and the version it goes out with: the title is always one followed by the other. */
    private data class Named(val base: String, val chain: List<VersionCredit>)

    /**
     * The title as the release was registered, where it is the same song and the same version.
     *
     * An uploader adds what sells the upload ("Song 🕉️ Spiritual Hitech Psytrance") and the distributor
     * does not. The registered title is taken only when one of the two titles holds the other, because
     * uploaders also hang the original's release info on their own edits; and a version only the upload
     * names is kept, because that is what is playing. Null when the typed title stands.
     */
    private fun registeredTitle(
        input: TitleInput,
        baseTitle: String,
        chain: List<VersionCredit>,
        best: Hypothesis,
    ): Named? {
        val release = releaseSong(input)?.let { withoutPromoGroups(it) }?.takeIf { it.isNotEmpty() } ?: return null
        val versions = SpanScanner.scan(release).filter { it.isGroup }.flatMap { VersionReader.read(it.inner) }
        val song = cleanTitleText(withoutVersions(release)).ifEmpty { return null }
        val registered = looseFold(song).ifEmpty { return null }
        val typed = looseFold(baseTitle)
        val same = " $typed ".contains(" $registered ") || " $registered ".contains(" $typed ") ||
            registered == looseFold(best.titleRaw)
        if (!same) return null
        // A registered "Act - Song" is the whole upload title again, not a fuller name for the song.
        val act = looseFold(best.artistRaw)
        if (act.isNotEmpty() && registered == "$act $typed") return null
        if (versions.isEmpty() || chain.isEmpty()) return Named(song, chain.ifEmpty { versions })
        // Two mixes of one song are two recordings, and uploaders paste one's release info on the other.
        fun makers(credit: VersionCredit) = credit.makers.map { Text.fold(it) }.toSet()
        val ours = makers(chain.last())
        val theirs = makers(versions.last())
        val sameVersion = chain.last().type == versions.last().type &&
            (ours.isEmpty() || theirs.isEmpty() || ours.any { it in theirs })
        return if (sameVersion) Named(song, versions) else null
    }

    /** Letters and digits only, guests left out: how a registered title and a typed one are compared. */
    private fun looseFold(text: String): String = Text.fold(GUEST_GROUP.replace(text, " "))

    private fun withoutVersions(text: String): String {
        var out = text
        SpanScanner.scan(text).filter { it.isGroup && VersionReader.read(it.inner).isNotEmpty() }
            .forEach { out = out.replace(it.raw, " ") }
        return out
    }

    private fun withoutPromoGroups(text: String): String {
        var out = text
        SpanScanner.scan(text).filter { it.isGroup && VersionReader.read(it.inner).isEmpty() }.forEach { group ->
            if (VersionLexicon.junkReason(group.inner) == "promo") out = out.replace(group.raw, "")
        }
        return Text.collapse(out)
    }

    /**
     * +1 when the side a version bracket follows ended up as the song, -1 when it ended up as the act.
     * Null when the title carries no version at all, and the feature says nothing.
     */
    private fun adjacency(hypothesis: Hypothesis, reading: Reading): Double? {
        // The bracket follows the side that was still being accumulated when it was written, which
        // becomes side number [Reading.versionAfterSide]. That side is the song's.
        val adjacent = reading.versionAfterSide.filter { it >= 0 }
        if (adjacent.isEmpty()) return null
        return if (adjacent.any { it in hypothesis.titleSides }) 1.0 else -1.0
    }

    /**
     * +1 when the version bracket that names the account sits on the song's side, -1 when it sits on the
     * act's, null when no bracket names the account at all.
     *
     * The vote is withheld for the side the release credit already names. A remixer uploads both
     * "Artist - Song (My Remix)" and "Song - Artist (My Edit)", so where their bracket sits says nothing
     * once the metadata says which side is the act: a title with the act before the dash and the edit last
     * has its bracket after the act, and it is still the credit's record.
     */
    private fun bracketNamesUploader(
        hypothesis: Hypothesis,
        reading: Reading,
        uploader: String,
        publisher: String?,
    ): Double? {
        if (uploader.isBlank()) return null
        val sides = reading.versions.withIndex()
            .filter { (_, credit) -> credit.makers.any { names(it, uploader) } }
            .mapNotNull { (index, _) -> reading.versionAfterSide.getOrNull(index) }
        if (sides.isEmpty()) return null
        val bracketed = sides.mapNotNull { reading.sides.getOrNull(it) }
        // An edit written after a credit list is an edit of that record ("Song - Act One & Act Two [My
        // Edit]"); written after one name it marks the song the uploader reworked. Only the second case
        // says which way the dash goes, so the vote is withheld for the first.
        if (bracketed.any { isCreditList(it) }) return null
        val onSong = sides.any { it in hypothesis.titleSides }
        val onAct = sides.any { it !in hypothesis.titleSides }
        return when {
            onSong && !corroborated(hypothesis.titleRaw, uploader, publisher) -> 1.0
            onAct && !corroborated(hypothesis.artistRaw, uploader, publisher) -> -1.0
            else -> null
        }
    }

    /** [side] without its brackets when one of them is signed by the account or the release's acts, or null. */
    private fun signedGroup(side: String, uploader: String, publisher: String?): String? {
        if ('(' !in side && '[' !in side) return null
        val account = AccountNames.of(uploader)
        if (side in account) return null
        val named = Text.credits(publisher.orEmpty())
        val groups = SpanScanner.scan(side).filter { it.isGroup && !GUEST_GROUP.containsMatchIn(it.raw) }
        val outside = Text.collapse(groups.fold(side) { text, group -> text.replace(group.raw, " ") })
        val signed = groups.any { group ->
            val acts = Text.credits(group.inner)
            acts.isNotEmpty() && acts.all { it in named || account.holdsAny(listOf(it)) }
        }
        val acts = Text.credits(outside)
        val actList = acts.size > 1 && acts.any { it in model.knownArtists }
        return outside.takeIf { signed && !actList && it.isNotBlank() && !corroborated(it, uploader, publisher) }
    }

    /** Whether the text is an act the model knows, whole or as one of the credits in it. */
    private fun namesAnAct(text: String): Boolean {
        if (model.knownArtists.contains(Text.fold(text))) return true
        return Text.credits(text).any { credit -> credit.length >= 3 && model.knownArtists.contains(credit) }
    }

    /** Whether [name] is the person a credit names, by its words or by one of its credits. */
    private fun names(credit: String, name: String): Boolean {
        if (credit.isBlank() || name.isBlank()) return false
        return credit in AccountNames.of(name) || sharesCredit(credit, name) || uploaderWordsIn(credit, name)
    }

    /** "Maker(DJ)" uploading as "Maker - Song": the account is inside the act's name. */
    private fun uploaderWordsIn(artist: String, uploader: String): Boolean {
        val artistWords = Text.fold(artist).split(' ').filter { it.isNotEmpty() }.toSet()
        val uploaderWords = Text.fold(uploader).split(' ').filter { it.isNotEmpty() }
        if (uploaderWords.isEmpty() || artistWords.isEmpty()) return false
        return uploaderWords.all { it in artistWords }
    }

    private fun sharesCredit(first: String, second: String): Boolean {
        val a = Text.credits(first)
        val b = Text.credits(second)
        if (a.isEmpty() || b.isEmpty()) return false
        if (Text.fold(first) == Text.fold(second)) return true
        return a.any { it.length >= 3 && b.contains(it) }
    }

    /**
     * Whether the account or the release credit names this act, which is what makes an upload the
     * act's own record rather than somebody's repost of it.
     */
    private fun corroborated(artist: String, uploader: String, publisher: String?): Boolean {
        if (Text.fold(artist).isEmpty()) return false
        val account = AccountNames.of(uploader)
        if (uploader.isNotEmpty() && (artist in account || account.holdsAny(Text.credits(artist)) || sharesCredit(artist, uploader))) {
            return true
        }
        return publisher != null && sharesCredit(artist, publisher)
    }

    /** "A & B", "A x B", "A, B": how several acts are written in one field. */
    private fun isCreditList(text: String): Boolean {
        if (VersionLexicon.joiners.containsMatchIn(text)) return true
        return text.count { it == ',' } in 1..3 && Text.words(text).size >= 2
    }

    // ---- ownership ----

    private data class Ownership(
        val artist: String?,
        val source: IdentitySource,
        val confident: Boolean = true,
    )

    /**
     * Whose artist page the scrobble lands on, which is where the type of the version matters:
     *
     *  - a chain of two or more stages belongs to whoever made the last stage — they made the file
     *    that is playing;
     *  - one stage belongs to the original act when nobody had to clear it (remix, edit, rework, VIP,
     *    a sped-up upload …) and to the version maker when nobody could have (bootleg, mashup, flip);
     *  - with no version at all, the original act in the dash stands.
     */
    private fun ownership(
        chain: List<VersionCredit>,
        best: Hypothesis,
        uploader: String,
        publisher: String?,
        bracketed: Boolean,
        coveredBy: String?,
        reasons: MutableList<String>,
    ): Ownership {
        val last = chain.lastOrNull()
        // A version the title never bracketed — "Song MICRO MASHUP" — is a guess at where the song
        // stops. It may name the take, but it does not outrank an act the account or the release
        // credit already spells out: only a bracketed credit is the uploader marking the version.
        val bareTail = !bracketed && last != null &&
            best.artistRaw.isNotBlank() && corroborated(best.artistRaw, uploader, publisher)
        // Whose upload this is decides what a version means. When the dash act is the account, or the
        // act the release credit names, the mixes in the title are mixes of *their* song: whoever made
        // the last stage did not become the artist of it, and a chain of two is still one act's record.
        val base = best.artistRaw.takeIf { it.isNotBlank() }
        val ownUpload = base != null && chain.isNotEmpty() && chain.all { it.type.cleared } &&
            corroborated(base, uploader, publisher)
        if (ownUpload) {
            reasons += "${last?.type?.canonical ?: "version"} is a mix of ${base!!.take(28)}'s own upload, " +
                "so the act stays the artist"
            return Ownership(base, best.source)
        }
        if (chain.size >= 2 && last != null && last.makers.isNotEmpty()) {
            reasons += "chain of ${chain.size}: last stage (${last.canonical()}) owns the scrobble"
            return Ownership(makerOwns(last, publisher), IdentitySource.VERSION_MAKER)
        }
        // A cover is its performer's: "(Cover by Maker)", or whoever put it up. Any other name in the
        // bracket is as likely the act being covered: "(Avril Lavigne Metal Cover)".
        if (last?.type == VersionType.COVER) {
            val performer = coveredBy?.takeIf { it.isNotBlank() }
                ?: last.makers.filter { corroborated(it, uploader, publisher) }.joinToString(" & ").ifEmpty { null }
            if (performer != null) return Ownership(performer, IdentitySource.VERSION_MAKER)
            if (uploader.isNotEmpty() && (base == null || !corroborated(base, uploader, publisher))) {
                reasons += "a cover belongs to who performed it"
                return if (publisher != null) Ownership(publisher, IdentitySource.PUBLISHER)
                else Ownership(uploader, IdentitySource.UPLOADER)
            }
            if (base != null) return Ownership(base, best.source)
        }
        // "(Song A x Song B Mashup)" lists songs. When the release info names somebody else, that is
        // whose mashup it is.
        val mashedSongs = last?.type == VersionType.MASHUP && base == null && publisher != null &&
            last.makers.none { corroborated(it, uploader, publisher) }
        if (last != null && !last.type.cleared && last.makers.isNotEmpty() && !bareTail && !mashedSongs) {
            reasons += "${last.type.canonical} is not cleared, so ${last.makers.joinToString(" & ")} owns it"
            return Ownership(makerOwns(last, publisher), IdentitySource.BOOTLEG)
        }
        if (base != null) {
            if (last != null && last.makers.isNotEmpty()) {
                reasons += "${last.type.canonical} keeps the original act"
            }
            // A publisher credit list that names the version maker is describing the release, not the
            // act: the maker belongs in the title, not in the artist field.
            if (best.source == IdentitySource.PUBLISHER && last != null && last.makers.isNotEmpty()) {
                val trimmed = removeCredits(base, last.makers)
                if (trimmed.isNotEmpty()) return Ownership(trimmed, best.source)
            }
            // The release credits every act on it, and the dash names one of them: "USH | Boiler Floor"
            // on a release credited to "Gotec, USH" is Gotec and USH's record, and crediting USH alone
            // loses the second act the release names. A release that credits one name says nothing the
            // dash has not already said, so the dash side stands.
            val releaseActs = publisher?.takeIf { Text.credits(it).size > 1 && sharesCredit(base, it) }
            if (releaseActs != null) {
                reasons += "the release credits several acts, ${base.take(28)} among them, so the credit is all of them"
                // The act the title names leads it. A channel that lists itself first did not become the
                // artist, and the first name is the one a service with a single field files under.
                val listed = acts(releaseActs).map { it.trim() }.filter { it.isNotEmpty() }
                val typed = Text.credits(GUEST_GROUP.replace(base, " "))
                val account = AccountNames.of(uploader)
                val channelFirst = listed.firstOrNull()?.let { it in account } == true && typed.none { it in account } &&
                    !uploaderWordsIn(base, uploader) && typed.none { it.isNotEmpty() && uploaderWordsIn(uploader, it) } &&
                    listed.any { Text.fold(it) in typed }
                val typedFirst = if (channelFirst) listed.drop(1) + listed.first() else listed
                return Ownership(typedFirst.joinToString(" & "), IdentitySource.PUBLISHER)
            }
            return Ownership(base, best.source)
        }
        // Nothing names the original act. An uncleared version still has an author: its maker.
        if (last != null && !last.type.cleared && last.makers.isNotEmpty() && !mashedSongs) {
            return Ownership(last.makers.joinToString(" & "), IdentitySource.BOOTLEG)
        }
        // Who made the file when the title names nobody: the release credit minus whoever made this
        // version, then the account, then the version maker as the last honest answer.
        val releaseAll = publisher?.let { removeCredits(it, last?.makers.orEmpty()).ifBlank { it } }
            ?.takeIf { it.isNotBlank() }
        // A self-release lists the account among its credits, often spelled the way the label spells
        // it ("MAKER") rather than the way the account styles itself ("MAKΛR").
        val selfSpelling = if (releaseAll != null && uploader.isNotEmpty()) {
            acts(releaseAll).map { it.trim() }
                .firstOrNull { it.isNotEmpty() && Text.fold(it) == Text.fold(uploader) }
        } else {
            null
        }
        // Several acts on the release are several acts, whoever uploaded it: the account being one of
        // them says only how the file got here, not who made it.
        val severalActs = releaseAll?.takeIf { Text.credits(it).size > 1 }
        val wholeList = releaseAll?.takeIf {
            uploader.isEmpty() || !Text.credits(it).contains(Text.fold(uploader))
        }
        val makerCredit = last?.makers?.joinToString(" & ")?.takeIf { it.isNotBlank() }
        val artist = severalActs ?: selfSpelling ?: wholeList
            ?: uploader.takeIf { it.isNotBlank() } ?: makerCredit
        val source = when {
            artist == null -> IdentitySource.RAW
            artist == severalActs || artist == selfSpelling || artist == wholeList -> IdentitySource.PUBLISHER
            artist == makerCredit -> IdentitySource.VERSION_MAKER
            else -> IdentitySource.UPLOADER
        }
        return Ownership(artist, source, artist != null)
    }

    /**
     * Who owns the audio when a version maker does.
     *
     * A release credit that lists several acts and names that maker is the credit: the file is theirs
     * together ("Maker & Other"), and crediting the maker alone would drop an act the label
     * states. With no such credit the maker is the answer on their own.
     */
    private fun makerOwns(last: VersionCredit, publisher: String?): String {
        val makers = last.makers.joinToString(" & ")
        val release = publisher?.takeIf { Text.credits(it).size > 1 } ?: return makers
        val namesMaker = Text.credits(release).any { credit ->
            last.makers.any { maker -> credit == Text.fold(maker) || sharesCredit(maker, credit) }
        } || acts(release).any { credit -> last.makers.any { it in AccountNames.of(credit.trim()) } }
        return if (namesMaker) release else makers
    }

    // ---- rendering ----

    private fun renderTitle(baseTitle: String, chain: List<VersionCredit>, reading: Reading): String {
        val credits = chain.joinToString(" ") { "(${it.canonical()})" }
        if (credits.isEmpty()) return Text.collapse(baseTitle)
        // The song and its version bracket are joined the way they were typed: cleaning the title
        // took the trailing dash off the song, and putting it back keeps "Mindspin - (John Anno Remix)"
        // the title the release gives it.
        val separator = reading.trailingVersionSeparator.orEmpty()
        val joined = if (separator.isBlank()) "$baseTitle $credits" else "$baseTitle $separator $credits"
        return Text.collapse(joined)
    }

    /**
     * The guests a feat. marker in the act side's own text names: "Noisia ft. Foreign Beggars - Song"
     * credits both acts, rendered "Noisia feat. Foreign Beggars". Only the plain text counts — the
     * brackets are stripped first — because a bracket merely names a guest ("Cardigan (feat. Lil
     * Durk)") and the song keeps it, the way MusicBrainz files such a recording. "featuring" is not a
     * marker here: "Maker featuring Other" is one act's name as the catalogue files it.
     */
    private fun featuredInActText(actSide: String): List<String> {
        // The scanner already knows where the brackets are, so the plain text is what is left of them.
        val plain = SpanScanner.scan(actSide).filter { !it.isGroup }.joinToString(" ") { it.raw }
        val padded = " ${Text.collapse(plain)} "
        if (!FEAT_IN_TEXT.containsMatchIn(padded)) return emptyList()
        return FEAT_IN_TEXT.split(padded).drop(1)
            .flatMap { acts(it) }
            .map { it.trim(' ', ',', ';', '-', '–', '—') }
            .filter { it.isNotEmpty() && it.any(Char::isLetter) }
            .distinct()
    }

    /**
     * Renders the artist field from the credit: the acts in credit order joined " & ", with the guests
     * the title itself typed "feat." for appended as "feat. X". The guests only ride along when the
     * artist that won is the act side they were typed in (or names one of its credits) — a bootleg
     * belongs to its maker, and the original act's guests do not move to the maker's page.
     */
    private fun withFeatured(
        artist: String?,
        featured: List<String>,
        actSide: String,
        reasons: MutableList<String>,
    ): String {
        val base = artist.orEmpty()
        val names = featured.filter { it.isNotBlank() }.distinct()
        if (names.isEmpty()) return base
        if (base.isNotBlank() && !sharesCredit(base, actSide)) return base
        val baseCredits = Text.creditNames(base)
        val missing = names.filter { name -> baseCredits.none { sharesCredit(it, name) } }
        if (missing.isNotEmpty()) {
            reasons += "featured ${missing.joinToString(" & ")} moved into the artist field"
        }
        val head = baseCredits.filterNot { credit -> names.any { name -> sharesCredit(credit, name) } }
        val guests = names.ifEmpty { missing }
        val joined = guests.joinToString(" & ")
        return when {
            head.isEmpty() && base.isBlank() -> "feat. $joined"
            head.isEmpty() -> base.ifBlank { "feat. $joined" }
            else -> "${head.joinToString(" & ")} feat. $joined"
        }
    }

    private fun raw(input: TitleInput, reason: String): ParseResult = ParseResult(
        artist = null,
        title = Text.collapse(input.title),
        source = IdentitySource.RAW,
        confidence = 1.0,
        reasons = listOf("left as uploaded: $reason"),
    )

    private fun confidence(margin: Double, evidence: Int, confident: Boolean): Double {
        val raw = 1.0 / (1.0 + exp(-margin / 2.2))
        val bonus = (evidence - 1).coerceIn(0, 3) * 0.02
        return ((raw + bonus).coerceIn(0.0, 0.99)) * if (confident) 1.0 else 0.9
    }

    // ---- text helpers ----

    /** The acts of a credit list, as typed. */
    private fun acts(credit: String): List<String> =
        CompoundActs.protecting(credit) { VersionLexicon.joiners.split(it) }

    /**
     * One separator between several acts. "x", "×", "/", "+", "vs" and "b2b" become an ampersand;
     * a comma is left alone, because "Earth, Wind & Fire" is one act and not three.
     */
    fun normaliseCredit(artist: String): String {
        if (model.knownArtists.contains(Text.fold(artist))) return Text.collapse(artist).trim()
        val cleaned = VersionLexicon.producerCredit
            .split(VersionLexicon.versionTail.replace(GUEST_GROUP.replace(artist, " "), " ")).first()
        val split = acts(cleaned)
        if (split.size <= 1) return Text.collapse(cleaned).trim(' ', ',', ';', '-', '–', '—')
        return split.map { it.trim(' ', ',', ';', '-', '–', '—') }
            .filter { it.isNotEmpty() }
            .joinToString(" & ")
    }

    /**
     * "Kontor Records Promo" is the account, and "promo" is what the account is, not part of its name.
     * Only words that never end a real act name are cut, and a name that would disappear is kept whole.
     *
     * @param corroborated the metadata spells this name as it stands, so only the fixed container words
     *   are cut and the mined list is left alone: it holds words like "underground" and "records" that
     *   do end real acts ("The Velvet Underground").
     */
    /**
     * The words of the upload's genre that can be a tag: anything shorter than three characters is left
     * alone, because it would match initials.
     */
    private fun genreTags(genre: String?): Set<String> =
        Text.fold(genre.orEmpty()).split(' ').filter { it.length >= 3 }.toSet()

    /**
     * Whether a name is the upload's own genre rather than a person: "[Uptempo Bootleg]" on an Uptempo
     * track names the take, not a maker, and reading it as one files the play under "Uptempo".
     */
    private fun versionMaker(name: String, input: TitleInput): String? {
        fun known(credit: String): Boolean {
            val folded = Text.fold(credit)
            return folded.isNotEmpty() && (folded in model.knownArtists || vouched(credit, input))
        }
        if (vouched(name, input) || Text.sameLetters(name, input.publisherArtist.orEmpty())) return name
        // "Maker's Hardcore Style Bootleg" from Maker: the other words are what the version is called.
        signerIn(name, input)?.let { return it }
        // "Hard Techno Remix", "Spanish Version" and "Piano Cover" say what kind, not who.
        if (Genres.describesVersion(name) && (Text.words(name).size > 1 || !known(name))) return null
        if (known(name)) return name
        val genre = Text.fold(input.genre.orEmpty())
        val foldedName = Text.fold(name)
        if (foldedName.isNotEmpty() && (foldedName == genre || foldedName in genreTags(input.genre))) return null

        // A supported name can be followed by a genre or tempo description in the version credit.
        // Keep the description in the title to distinguish different edits by the same person.
        val words = Text.words(name)
        for (split in words.lastIndex downTo 1) {
            val descriptor = Text.fold(words.drop(split).joinToString(" "))
            val audioTag = descriptor == genre || descriptor in VERSION_GENRES || TEMPO_TAG.matches(descriptor)
            if (!audioTag) continue
            val maker = words.take(split).joinToString(" ").trimEnd('’', '\'')
                .let { POSSESSIVE_TAIL.replace(it, "") }
            if (known(maker)) return maker
        }
        return name
    }

    /** The account, or else an act the release info lists, where [name] holds it as whole words. */
    private fun signerIn(name: String, input: TitleInput): String? {
        val words = Text.words(name)
        // "DJ Maker" is how Maker is called, not Maker and a word more.
        if (words.size < 2 || words.size == 2 && Text.fold(words[0]) in setOf("dj", "mc")) return null
        val runs = (words.size - 1 downTo 1).flatMap { size ->
            words.windowed(size).map { run -> POSSESSIVE_TAIL.replace(run.joinToString(" "), "") }
        }.filter { AccountNames.letters(it).length >= 3 }
        return runs.firstOrNull { it in AccountNames.of(input.uploader.orEmpty()) }
            ?: runs.firstOrNull { vouched(it, input) }
    }

    private fun stripDecorations(artist: String, corroborated: Boolean): String {
        val parts = acts(artist).map { it.trim() }.filter { it.isNotEmpty() }
        val trimmed = parts.map { part ->
            val withoutPresenter = PRESENTER.replace(part, "").trim()
            val words = Text.words(withoutPresenter.ifEmpty { part })
            var kept = words
            while (kept.size > 2 && CONTAINER_TAILS.let { tails ->
                    val folded = kept.last().lowercase().trim(',', '.', ')', '(')
                    folded in tails || (!corroborated && folded in model.decorations)
                }
            ) {
                kept = kept.dropLast(1)
            }
            if (kept.isEmpty()) part else kept.joinToString(" ")
        }
        return trimmed.joinToString(" & ").trim()
    }

    /**
     * A genre tag the uploader appended to their own name is not part of the name: "l19u1d PHONK"
     * uploading a Phonk track is l19u1d. Only the last word of an act goes, only when it is a word of
     * the upload's genre, and never the whole name; a tag of one or two characters is left alone
     * because it would match initials. The title keeps its words: the tag was added to the credit.
     */
    private fun stripGenre(artist: String, genre: String?): String {
        val tags = genreTags(genre)
        if (tags.isEmpty()) return artist
        val parts = acts(artist).map { it.trim() }.filter { it.isNotEmpty() }
        val kept = parts.map { part ->
            val words = Text.words(part)
            // "Panda Eyes" on an upload whose genre field says "Panda Eyes" is the act, not a tag: every
            // word of it is a genre word, so there is no tagged name left underneath to strip down to.
            val isGenreItself = words.all { Text.fold(it) in tags }
            if (!isGenreItself && Text.fold(part) !in model.knownArtists && words.size > 1 && Text.fold(words.last()) in tags) {
                words.dropLast(1).joinToString(" ")
            } else {
                part
            }
        }
        return kept.joinToString(" & ")
    }

    private fun removeCredits(artist: String, minus: List<String>): String {
        val remove = minus.map { Text.fold(it) }.toSet()
        val parts = acts(artist).map { it.trim() }.filter { it.isNotEmpty() }
        val kept = parts.filterNot { Text.fold(it) in remove || remove.any { name -> sharesCredit(it, name) } }
        return kept.joinToString(" & ")
    }

    /** What a piece of the title loses on its own: junk and empty brackets, never its punctuation. */
    private fun cleanPieceText(text: String): String {
        var out = VersionLexicon.emoji.replace(text, "")
        out = Text.collapse(out)
        out = out.replace(EMPTY_GROUPS, "")
        return out.trim()
    }

    private fun cleanTitleText(text: String): String {
        var title = leadingNumber.replace(text, "")
        title = stripWrappingQuotes(title)
        title = VersionLexicon.emoji.replace(title, "")
        title = Text.collapse(title)
        title = title.replace(EMPTY_GROUPS, "")
        return Text.tidy(title)
    }

    /**
     * Quotes that wrap the whole title are packaging; a quote that closes one opened inside the title is
     * part of it. "Love Theme From “Thief of Hearts”" keeps its closing mark, and "“Song”" loses both.
     */
    private fun stripWrappingQuotes(text: String): String {
        var out = text.trim()
        while (out.length > 1) {
            val first = out.first()
            val closer = QUOTE_PAIRS[first] ?: break
            if (out.last() != closer) break
            val inside = out.substring(1, out.length - 1)
            // A closer that also opens inside the text means the outer marks are not a pair.
            if (inside.any { it == first || it == closer }) break
            out = inside.trim()
        }
        // A single mark at an edge is packaging; one whose partner sits inside the title is part of it.
        val first = out.firstOrNull()
        val opener = first?.let { QUOTE_PAIRS[it] }
        if (first != null && opener != null && !out.substring(1).contains(opener)) out = out.substring(1).trim()
        val last = out.lastOrNull()
        val openedBy = last?.let { mark -> QUOTE_PAIRS.entries.firstOrNull { it.value == mark }?.key }
        if (last != null && openedBy != null && !out.dropLast(1).contains(openedBy)) out = out.dropLast(1).trim()
        return out
    }

    /** A version head with no brackets: "Artist - Title Maker Remix". */
    private fun bareVersionOf(titleText: String, reading: Reading, input: TitleInput): VersionCredit? {
        if (reading.versions.isNotEmpty()) return null
        // A bare version can start immediately after a title bracket, as in "Song (feat. X)Maker Remix".
        if (titleText.any { it in ")]}】〗」』〉》»”*" }) {
            val spans = SpanScanner.scan(titleText)
            if (spans.size >= 3 && spans[spans.lastIndex - 1].isGroup && spans.last().kind == SpanKind.BARE) {
                val credit = VersionReader.read(spans.last().raw).singleOrNull()
                if (credit != null && credit.makers.isNotEmpty()) return credit
            }
        }
        val words = Text.words(titleText)
        if (words.size < 2) return null
        for (count in 1..minOf(3, words.size - 1)) {
            val tail = words.takeLast(count).joinToString(" ")
            val credit = VersionReader.read(tail).firstOrNull() ?: continue
            if (credit.makers.isEmpty() && credit.modifiers.isEmpty()) continue
            if (credit.makers.any { Genres.describesVersion(it) }) continue
            if (credit.makers.any {
                    Text.fold(it) !in model.knownArtists &&
                        !corroborated(it, input.uploader.orEmpty(), input.publisherArtist)
                }
            ) continue
            return credit
        }
        return null
    }

    private fun stripBareVersion(titleText: String, bare: VersionCredit): String {
        if (bare.makers.isEmpty() || bare.raw.isBlank()) return titleText
        if (titleText.endsWith(bare.raw, ignoreCase = true)) return titleText.dropLast(bare.raw.length).trimEnd()
        val words = Text.words(titleText)
        val tail = bare.raw
        if (words.size <= Text.words(tail).size) return titleText
        if (!Text.fold(titleText).endsWith(Text.fold(tail))) return titleText
        return Text.words(titleText).dropLast(Text.words(tail).size).joinToString(" ")
    }

    private companion object {
        val POSSESSIVE_TAIL = Regex("(?i)(?:['’]s|(?<=s)['’])$")
        val TEMPO_TAG = Regex("[0-9]{2,3} bpm(?: .+)?")
        val VERSION_GENRES = setOf(
            "breakcore", "dnb", "drum and bass", "drumstep", "dubstep", "frenchcore", "hardstyle",
            "hardtekk", "phonk", "rawstyle", "speedcore", "techno", "tekno", "uptempo",
        )
        const val BEST_WITHOUT_RIVAL = 3.0

        /** "Premiere: Maker - Song", "PREMIERE031: …", "[FREE DL] …": who put it up, before the title. */
        private val ANNOUNCEMENT = Regex(
            "^\\s*(?:\\W{0,3}\\s*premi[eè]re\\s*#?\\d*\\s*(?:[:|»]|[-–—](?=\\s))|(?:free\\s*(?:dl|download)|out\\s*now)\\s*[:|])\\s*(?:[A-D]\\d\\s+[-–—]\\s+)?",
            RegexOption.IGNORE_CASE,
        )

        private val SPACED_DASH = Regex("\\s+[-–—|]\\s+")

        /** The last side of a title that belongs to the song: "Song - Part Two". */
        private val SONG_PART = Regex("^\\s*(?:part|pt|vol|volume|chapter|act|side)\\b", RegexOption.IGNORE_CASE)

        private val COVER_BY = Regex("\\bcover(?:ed)?\\s+by\\s+([^()\\[\\]|]+)", RegexOption.IGNORE_CASE)

        /** The same advertising at the end, with no bracket around it. */
        private val BARE_PROMO = Regex(
            "(?:\\s+|(?<=[)\\]])\\s*)(?:[^\\p{L}\\p{N}\\s()\\[\\]]+\\s*)?(?:official\\s+(?:audio|(?:music\\s+|lyrics?\\s+)?video|visuali[sz]er)|" +
                "free\\s*(?:dl|download)|out\\s+now)[^\\p{L}\\p{N}()\\[\\]]*$",
            RegexOption.IGNORE_CASE,
        )

        /** "Song prod. by Maker": who made the beat, to the end of the title. */
        private val BARE_PRODUCER = Regex("(?<=[^\\s(\\[-])\\s+\\(?prod\\.?\\s+(?:by\\s+)?[^()\\[\\]|–—-]+$", RegexOption.IGNORE_CASE)

        /** The number a file was ripped with: "03 Song". A year or a "7 Seconds" is the song's own. */
        private val TRACK_NUMBER = Regex("^\\s*0\\d\\s*[-.)]?\\s+(?=\\p{L})")

        /** The file the title was named after: "Song.wav". */
        private val FILE_ENDING = Regex("(?<=\\S)\\.(?:wav|mp3|flac|aiff?|m4a|ogg)\\s*$", RegexOption.IGNORE_CASE)

        /** The page a file was saved from: "Maker - Song - YouTube". */
        private val SAVED_FROM = Regex("\\s+-\\s+YouTube\\.?\\s*$")

        private val GUESTS_FROM = Regex("\\s*[(\\[]?\\b(?:feat|ft|featuring)\\b.*$", RegexOption.IGNORE_CASE)

        private val STARRED_PROMO = Regex("\\s*\\*+\\s*(?:free|download|dl)\\s*\\*+\\s*$", RegexOption.IGNORE_CASE)

        private val LEADING_GROUP = Regex("^\\s*[\\[【]([^\\[\\]【】]+)[\\]】]\\s*(?=[^\\s\\-–—|])")

        private val NUMBERED = Regex("^\\s*\\d{1,3}[.)]\\s+(?=\\p{L})")

        private val SIGNATURE = Regex("(?<!\\b(?:prod|produced|mixed|remixed|edited|covered|arranged|written)\\.?|[|/–—-])\\s+by\\s+(@?[\\p{L}\\p{N}][^()\\[\\]|]*)$", RegexOption.IGNORE_CASE)

        /** "Song - Ft. Guest": the dash is not between an act and a song. */
        private val GUEST_SIDE = Regex("\\s+[-–—]\\s+((?:feat|ft)\\.?\\s(?:(?!\\s-\\s)[^–—|])*)$", RegexOption.IGNORE_CASE)

        private val AND = Regex("\\s+and\\s+", RegexOption.IGNORE_CASE)

        private val DATE = Regex("\\d{1,4}[./-]\\d{1,2}[./-]\\d{1,4}")

        private val GUEST_GROUP = Regex("\\s*[(\\[]\\s*(?:feat|ft|featuring)\\b[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)

        private val SEPARATED = Regex("\\s[-–—|]\\s|–|—")

        private val PIPES = setOf("|", "｜", "¦", "║")

        private val REWORKED = setOf(
            VersionType.REMIX, VersionType.EDIT, VersionType.BOOTLEG, VersionType.REWORK, VersionType.REFIX, VersionType.FLIP,
        )

        /** Version words that close a title alone and that nobody is called. */
        private val LONE_VERSIONS = setOf("remaster", "remastered", "instrumental", "acapella")

        /** A label's number for the record: "[PI06]", "[MLKL051]". With a space it may be an episode. */
        private val CATALOGUE_NUMBER = Regex("\\p{Lu}[\\p{Lu}\\d]{1,8}\\d")

        private val LABEL_GROUP = Regex("\\S\\s+(?:records?|recordings|release|music|vinyl available)$", RegexOption.IGNORE_CASE)

        /** Brackets with nothing in them: packaging the uploader left behind. */
        private val EMPTY_GROUPS = Regex("\\s*\\[\\s*\\]|\\(\\s*\\)")

        /** How an upload introduces the acts it presents: "By Maker", "Presented by Other". */
        private val PRESENTER = Regex("^(?:by|from|presented\\s+by)\\s+", RegexOption.IGNORE_CASE)

        /**
         * A feat. marker typed in the title's own text, as opposed to inside a bracket: "Noisia ft.
         * Foreign Beggars". The marker needs a space on either side, so the padded string is what gets
         * split. "featuring" is deliberately not here: it is how one act's name is spelled.
         */
        private val FEAT_IN_TEXT = Regex("\\s(?:feat\\.?|ft\\.)\\s", RegexOption.IGNORE_CASE)

        /** A title with no dash is read, not guessed: one side, one reading. */
        const val CONFIDENT_NO_DASH = 0.95

        /** Words an account adds to its own name; a real act can end in "DJ" but never in these. */
        val CONTAINER_TAILS = setOf(
            "promo", "presents", "present", "official", "channel", "uploads", "upload", "music",
            "records", "recordings", "label", "network", "collective", "media", "entertainment",
            "exclusive", "premiere", "tv", "podcast", "compilation", "compilations",
        )
    }
}
