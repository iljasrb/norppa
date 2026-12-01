package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.IdentitySource
import app.norppa.data.scrobble.ScrobbleModel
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
    private val leadingNumber = Regex("^\\s*(?:\\d{1,2}[.)]\\s*)+")
    /** Straight and curly double quotes wrap a title; an apostrophe can be the first character of one. */
    private val wrappingQuotes = Regex("^[\\s\"“”]+|[\\s\"“”]+$")

    /**
     * Every way the title could be read, best first, with the evidence that scored it.
     *
     * [parse] uses the winner; the weight trainer fits on the whole list and the debug log prints the
     * first three, which is what makes a wrong answer explainable instead of mysterious.
     */
    fun analyse(input: TitleInput): List<Hypothesis> {
        val reading = read(input.title)
        return hypothesise(reading)
            .map { hypothesis ->
                val (score, features) = score(hypothesis, reading, input.uploader.orEmpty(), input.publisherArtist)
                hypothesis.copy(score = score, features = features)
            }
            .sortedByDescending { it.score }
    }

    fun parse(input: TitleInput): ParseResult {
        val uploaderName = input.uploader?.trim().orEmpty()
        val publisher = input.publisherArtist?.trim()?.takeIf { it.isNotEmpty() }

        val reading = read(input.title)
        if (reading.sides.isEmpty() && reading.versions.isEmpty()) {
            return raw(input, "nothing to read")
        }

        val hypotheses = hypothesise(reading)
            .map { hypothesis ->
                val (score, features) = score(hypothesis, reading, uploaderName, publisher)
                hypothesis.copy(score = score, features = features)
            }
            .sortedByDescending { it.score }

        val best = hypotheses.firstOrNull()
            ?: return raw(input, "no hypothesis")
        val margin = best.score - (hypotheses.getOrNull(1)?.score ?: BEST_WITHOUT_RIVAL)

        val reasons = mutableListOf<String>()
        best.notes.forEach { reasons += it }

        // The stages of the version, and who owns the audio because of them.
        val chain = reading.versions + bareVersionOf(best.titleRaw, reading).let {
            if (it == null) emptyList() else listOf(it)
        }
        val ownership = ownership(chain, best, uploaderName, publisher, reasons)

        val baseArtist = ownership.artist
            ?.let { normaliseCredit(it) }
            ?.let { stripDecorations(it) }
            ?.takeIf { it.isNotEmpty() }
        val baseTitle = cleanTitleText(stripBareVersion(best.titleRaw, chain))
        if (baseTitle.isEmpty()) return raw(input, "no title left after cleaning")

        val featured = reading.featured
            .flatMap { VersionReader.splitMakers(it) }
            .filter { it.isNotBlank() }
        val artist = withFeatured(baseArtist, featured, reasons)
        val title = renderTitle(baseTitle, chain, reading)

        // With one side and no dash there is no orientation to guess: the only question left is whether
        // an act is named, and it is not. Saying so confidently also saves the catalogue a request.
        val confidence = if (reading.sides.size <= 1) {
            maxOf(confidence(margin, reasons.size, ownership.confident), CONFIDENT_NO_DASH)
        } else {
            confidence(margin, reasons.size, ownership.confident)
        }
        return ParseResult(
            artist = artist.ifEmpty { null },
            title = title,
            version = chain.lastOrNull()?.type,
            versionArtists = chain.flatMap { it.makers }.filter { it.isNotBlank() },
            source = ownership.source,
            confidence = confidence,
            reasons = reasons,
            hypotheses = hypotheses.take(4),
        )
    }

    // ---- reading ----

    /** Everything the scanner found, classified. */
    private data class Reading(
        val sides: List<String>,
        val versions: List<VersionCredit>,
        val featured: List<String>,
        val junk: List<String>,
        /** Which side index each version bracket followed, so a bracket can be read as title-first. */
        val versionAfterSide: List<Int> = emptyList(),
    )

    private fun read(title: String): Reading {
        val spans = SpanScanner.scan(title)
        val sides = mutableListOf<String>()
        val versions = mutableListOf<VersionCredit>()
        val featured = mutableListOf<String>()
        val junk = mutableListOf<String>()
        val versionAfterSide = mutableListOf<Int>()
        val bare = StringBuilder()

        fun flushSide() {
            val text = bare.toString().trim()
            if (text.isNotEmpty()) sides += text
            bare.setLength(0)
        }

        for (span in spans) {
            when {
                span.kind == SpanKind.DASH || span.kind == SpanKind.PIPE || span.kind == SpanKind.SLASH -> {
                    flushSide()
                }

                span.isGroup -> {
                    val inner = span.inner.trim()
                    when (val group = classifyGroup(inner)) {
                        is Group.Version -> {
                            versions += group.credits
                            versionAfterSide += sides.size
                        }
                        is Group.Featured -> featured += group.names
                        is Group.Junk -> junk += inner
                        is Group.Credit -> if (inner.isNotBlank()) {
                            // Bracket text that is neither junk nor a version is part of the song:
                            // "Delilah (pull me out of this)" keeps its brackets.
                            bare.append(if (bare.isEmpty()) span.raw else " ${span.raw}")
                        }
                        Group.Empty -> junk += inner
                    }
                }

                else -> {
                    val cleaned = cleanTitleText(span.raw).ifEmpty { span.raw.trim() }
                    if (cleaned.isNotEmpty()) {
                        if (bare.isEmpty()) bare.append(cleaned) else bare.append(' ').append(cleaned)
                    }
                }
            }
        }
        flushSide()
        return Reading(sides, versions, featured, junk, versionAfterSide)
    }

    private sealed interface Group {
        data class Version(val credits: List<VersionCredit>) : Group
        data class Featured(val names: List<String>) : Group
        data class Credit(val text: String) : Group
        data class Junk(val reason: String) : Group
        data object Empty : Group
    }

    private fun classifyGroup(inner: String): Group {
        if (inner.isBlank()) return Group.Empty
        if (VersionLexicon.junkReason(inner) != null) return Group.Junk("promo")
        if (VersionLexicon.featMarkers.containsMatchIn(" $inner ")) {
            // The marker needs a space on either side, so the padded string is what gets split.
            val names = VersionLexicon.featMarkers.split(" $inner ").drop(1)
                .flatMap { VersionReader.splitMakers(it) }
                .filter { it.isNotBlank() }
            if (names.isNotEmpty()) return Group.Featured(names)
        }
        VersionReader.read(inner).let { credits ->
            if (credits.isNotEmpty()) return Group.Version(credits)
        }
        // A producer credit is metadata about someone who is not an artist of the recording.
        if (VersionLexicon.producerCredit.containsMatchIn(inner)) return Group.Junk("producer")
        // Bracket text that only decorates the original act's name ("[Official]", "(HQ)") is junk;
        // a bracket that names something is left as artist evidence.
        return Group.Credit(inner)
    }

    // ---- hypotheses ----

    /**
     * The ways a dash can be read. The uploader and the publisher are deliberately *not* hypotheses:
     * a channel account is not the act of the track it reposts, so "the uploader is the artist" only
     * applies when no side names anybody at all, which [ownership] handles as its fallback.
     */
    private fun hypothesise(reading: Reading): List<Hypothesis> {
        val sides = reading.sides
        if (sides.isEmpty()) return listOf(Hypothesis("", "", IdentitySource.RAW))
        val out = mutableListOf<Hypothesis>()
        // "Artist - Title …": the credit sits before the dash. Every side is tried, so a label prefix
        // ("Kontor Records - DJ Promo - Shut Up!") can be dropped instead of becoming the act.
        for (index in sides.indices) {
            val artist = sides[index]
            val title = sides.drop(index + 1).joinToString(" - ")
            if (title.isBlank()) continue
            out += Hypothesis(
                artistRaw = artist,
                titleRaw = title,
                source = IdentitySource.PREFIX_WITH_PUBLISHER,
                notes = listOf("dash: '${artist.take(28)}' is the act, the rest is the song"),
                titleSides = (index + 1 until sides.size).toSet(),
            )
        }
        // "Title - Artist": the credit trails the song, which is common on label and bootleg uploads.
        if (sides.size >= 2) {
            out += Hypothesis(
                artistRaw = sides.last(),
                titleRaw = sides.dropLast(1).joinToString(" - "),
                source = IdentitySource.DASH_FLIP,
                notes = listOf("dash flipped: '${sides.last().take(28)}' trails the song"),
                titleSides = (0 until sides.size - 1).toSet(),
            )
        }
        // Nothing but a song: no side is an act, and the fallback decides who it belongs to.
        out += Hypothesis(
            artistRaw = "",
            titleRaw = sides.joinToString(" - "),
            source = IdentitySource.RAW,
            notes = listOf("no act in the title"),
            titleSides = sides.indices.toSet(),
        )
        return out
    }

    // ---- scoring ----

    private fun score(
        hypothesis: Hypothesis,
        reading: Reading,
        uploader: String,
        publisher: String?,
    ): Pair<Double, Map<String, Double>> {
        val artist = hypothesis.artistRaw.trim()
        if (artist.isEmpty()) {
            // Worth keeping, and sometimes the right answer: "You Oughta Know - 2015 (Remastered)"
            // has a dash inside the song, and the act is in the metadata, not in the title.
            val feature = mutableMapOf<String, Double>()
            feature["noActPrior"] = weights.noActPrior
            adjacency(hypothesis, reading)?.let { feature["bracketAdjacency"] = weights.bracketAdjacency * it }
            return (feature.values.sum()) to feature
        }
        val titleText = hypothesis.titleRaw.trim()
        val foldedArtist = Text.fold(artist)
        val foldedUploader = Text.fold(uploader)
        val credits = Text.credits(artist)
        val features = mutableMapOf<String, Double>()

        fun add(name: String, weight: Double, value: Double = 1.0) {
            if (value != 0.0) features[name] = value * weight
        }

        if (foldedUploader.isNotEmpty() && foldedArtist == foldedUploader) add("uploaderEqual", weights.uploaderEqual)
        else if (foldedUploader.isNotEmpty() && credits.any { it == foldedUploader }) {
            add("uploaderCredit", weights.uploaderCredit)
        }
        if (!publisher.isNullOrBlank() && sharesCredit(artist, publisher)) add("publisherCredit", weights.publisherCredit)
        if (publisher != null && Text.fold(publisher) == foldedUploader) {
            add("publisherEchoesUploader", weights.publisherEchoesUploader)
        }
        if (model.knownArtists.contains(foldedArtist)) add("knownWhole", weights.knownWhole)
        else if (credits.any { model.knownArtists.contains(it) }) add("knownCredit", weights.knownCredit)
        if (uploader.isNotEmpty() && uploaderWordsIn(artist, uploader)) {
            add("uploaderWordsInArtist", weights.uploaderWordsInArtist)
        }
        if (isCreditList(artist)) add("creditListShape", weights.creditListShape)
        if (artist.any { it.isDigit() }) add("hasDigits", weights.hasDigits)
        val words = Text.words(artist).size
        if (words in 1..3) add("wordCount3", weights.wordCount3)
        if (words >= 6) add("wordCountLong", weights.wordCountLong)
        val artistKnown = model.knownArtists.contains(foldedArtist) ||
            credits.any { model.knownArtists.contains(it) } ||
            sharesCredit(artist, publisher.orEmpty()) ||
            (foldedUploader.isNotEmpty() && (foldedArtist == foldedUploader || credits.contains(foldedUploader)))
        if (!artistKnown && titleText.isNotEmpty() && model.knownArtists.contains(Text.fold(titleText))) {
            add("titleIsKnownArtist", weights.titleIsKnownArtist)
        }
        if (channels.containsMatchIn(artist) && !model.knownArtists.contains(foldedArtist)) {
            add("isChannel", weights.isChannel)
        }
        // A bracket sits next to the song it belongs to. That is the one structural signal an upload
        // gives for free, and it decides the dash direction when nothing else does.
        adjacency(hypothesis, reading)?.let { add("bracketAdjacency", weights.bracketAdjacency, it) }
        // A song is never just a number, so a title side that is one means the dash is inside the song.
        if (VersionLexicon.bareNumber.matches(titleText)) add("titleIsBareNumber", weights.titleIsBareNumber)
        if (Text.isAllCaps(artist)) add("allCaps", weights.allCaps)
        if (hypothesis.source != IdentitySource.DASH_FLIP) add("firstSidePrior", weights.firstSidePrior)
        if (Text.capsRatio(artist) < 0.6 && artist == artist.trim()) add("nameCasing", weights.nameCasing)

        return features.values.sum() to features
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
        reasons: MutableList<String>,
    ): Ownership {
        val last = chain.lastOrNull()
        if (chain.size >= 2 && last != null && last.makers.isNotEmpty()) {
            reasons += "chain of ${chain.size}: last stage (${last.canonical()}) owns the scrobble"
            return Ownership(last.makers.joinToString(" & "), IdentitySource.VERSION_MAKER)
        }
        if (last != null && !last.type.cleared && last.makers.isNotEmpty()) {
            reasons += "${last.type.canonical} is not cleared, so ${last.makers.joinToString(" & ")} owns it"
            return Ownership(last.makers.joinToString(" & "), IdentitySource.BOOTLEG)
        }
        val base = best.artistRaw.takeIf { it.isNotBlank() }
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
            return Ownership(base, best.source)
        }
        // Nothing names the original act. An uncleared version still has an author: its maker.
        if (last != null && !last.type.cleared && last.makers.isNotEmpty()) {
            return Ownership(last.makers.joinToString(" & "), IdentitySource.BOOTLEG)
        }
        // Who made the file when the title names nobody: the release credit minus whoever made this
        // version, then the account, then the version maker as the last honest answer.
        val releaseAll = publisher?.let { removeCredits(it, last?.makers.orEmpty()) }
            ?.takeIf { it.isNotBlank() }
        // A self-release lists the account among its credits, often spelled the way the label spells
        // it ("VIENCA") rather than the way the account styles itself ("VIENCΛ").
        val selfSpelling = if (releaseAll != null && uploader.isNotEmpty()) {
            VersionLexicon.joiners.split(releaseAll).map { it.trim() }
                .firstOrNull { it.isNotEmpty() && Text.fold(it) == Text.fold(uploader) }
        } else {
            null
        }
        val wholeList = releaseAll?.takeIf {
            uploader.isEmpty() || !Text.credits(it).contains(Text.fold(uploader))
        }
        val makerCredit = last?.makers?.joinToString(" & ")?.takeIf { it.isNotBlank() }
        val artist = selfSpelling ?: wholeList ?: uploader.takeIf { it.isNotBlank() } ?: makerCredit
        val source = when {
            artist == null -> IdentitySource.RAW
            artist == selfSpelling || artist == wholeList -> IdentitySource.PUBLISHER
            artist == makerCredit -> IdentitySource.VERSION_MAKER
            else -> IdentitySource.UPLOADER
        }
        return Ownership(artist, source, artist != null)
    }

    // ---- rendering ----

    private fun renderTitle(baseTitle: String, chain: List<VersionCredit>, reading: Reading): String {
        val credits = chain.joinToString(" ") { "(${it.canonical()})" }
        val joined = if (credits.isEmpty()) baseTitle else "$baseTitle $credits"
        return Text.collapse(joined)
    }

    private fun withFeatured(artist: String?, featured: List<String>, reasons: MutableList<String>): String {
        val base = artist.orEmpty()
        val names = featured.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (names.isEmpty()) return base
        val already = names.filter { name -> sharesCredit(base, name) }
        val missing = names - already.toSet()
        if (missing.isEmpty()) return base
        reasons += "featured ${missing.joinToString(" & ")} moved into the artist field"
        val credit = missing.joinToString(" & ")
        return if (base.isEmpty()) "feat. $credit" else "$base feat. $credit"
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

    /**
     * One separator between several acts. "x", "×", "/", "+", "vs" and "b2b" become an ampersand;
     * a comma is left alone, because "Earth, Wind & Fire" is one act and not three.
     */
    fun normaliseCredit(artist: String): String {
        if (model.knownArtists.contains(Text.fold(artist))) return Text.collapse(artist).trim()
        val cleaned = VersionLexicon.producerCredit.split(artist).first()
        val split = VersionLexicon.joiners.split(cleaned)
        if (split.size <= 1) return Text.collapse(cleaned).trim(' ', ',', ';', '-', '–', '—')
        return split.map { it.trim(' ', ',', ';', '-', '–', '—') }
            .filter { it.isNotEmpty() }
            .joinToString(" & ")
    }

    /**
     * "Kontor Records Promo" is the account, and "promo" is what the account is, not part of its name.
     * Only words that never end a real act name are cut, and a name that would disappear is kept whole.
     */
    private fun stripDecorations(artist: String): String {
        val parts = VersionLexicon.joiners.split(artist).map { it.trim() }.filter { it.isNotEmpty() }
        val trimmed = parts.map { part ->
            val words = Text.words(part)
            var kept = words
            while (kept.size > 2 && CONTAINER_TAILS.let { tails ->
                    val folded = kept.last().lowercase().trim(',', '.', ')', '(')
                    folded in tails || folded in model.decorations
                }
            ) {
                kept = kept.dropLast(1)
            }
            if (kept.isEmpty()) part else kept.joinToString(" ")
        }
        return trimmed.joinToString(" & ").trim()
    }

    private fun removeCredits(artist: String, minus: List<String>): String {
        val remove = minus.map { Text.fold(it) }.toSet()
        val parts = VersionLexicon.joiners.split(artist).map { it.trim() }.filter { it.isNotEmpty() }
        val kept = parts.filterNot { Text.fold(it) in remove || remove.any { name -> sharesCredit(it, name) } }
        return kept.joinToString(" & ")
    }

    private fun cleanTitleText(text: String): String {
        var title = leadingNumber.replace(text, "")
        title = wrappingQuotes.replace(title, "")
        title = VersionLexicon.emoji.replace(title, "")
        title = Text.collapse(title)
        title = title.replace(Regex("\\s*\\[\\s*\\]|\\(\\s*\\)"), "")
        return Text.tidy(title)
    }

    /** A version head with no brackets: "Artist - Title Maker Remix". */
    private fun bareVersionOf(titleText: String, reading: Reading): VersionCredit? {
        if (reading.versions.isNotEmpty()) return null
        val words = Text.words(titleText)
        if (words.size < 2) return null
        for (count in 1..minOf(3, words.size - 1)) {
            val tail = words.takeLast(count).joinToString(" ")
            val credit = VersionReader.read(tail).firstOrNull() ?: continue
            if (credit.makers.isEmpty() && credit.modifiers.isEmpty()) continue
            return credit
        }
        return null
    }

    private fun stripBareVersion(titleText: String, chain: List<VersionCredit>): String {
        val bare = chain.lastOrNull { it.raw.isNotBlank() && it.makers.isNotEmpty() } ?: return titleText
        val words = Text.words(titleText)
        val tail = bare.raw
        if (words.size <= Text.words(tail).size) return titleText
        if (!Text.fold(titleText).endsWith(Text.fold(tail))) return titleText
        return Text.words(titleText).dropLast(Text.words(tail).size).joinToString(" ")
    }

    private companion object {
        const val BEST_WITHOUT_RIVAL = 3.0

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
