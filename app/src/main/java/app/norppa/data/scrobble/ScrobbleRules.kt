package app.norppa.data.scrobble

import app.norppa.data.model.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer

/** Where a cleaned artist/title came from. Also what the debug log prints. */
enum class IdentitySource {
    /** A dash prefix in the title, corroborated by publisher metadata or by the uploader's name. */
    PREFIX_WITH_PUBLISHER,

    /** SoundCloud's own publisher metadata named the artist. */
    PUBLISHER,

    /** The uploader is the artist and the title repeats it: a self-upload written as "Artist - Title". */
    SELF_DASH,

    /** The prefix names an artist the liked set already knows. */
    KNOWN_ARTIST,

    /** The uploader's labelled majority says who the artist is. */
    UPLOADER,

    /** The uploader's own learned habit: their titles credit the artist before a dash. */
    UPLOADER_DASH,

    /** A promo or channel account: its dash prefix credits the artist it is reposting. */
    CHANNEL_DASH,

    /** A remix: the title's prefix is the original artist, and the remixer stays in the title. */
    REMIX_PREFIX,

    /** A bootleg or mashup: the person who made it is the artist, whoever sang the original. */
    BOOTLEG,

    /** MusicBrainz, by ISRC or by a high-scoring search. */
    MUSICBRAINZ,

    /** Nothing was confident enough; the upload metadata goes out untouched. */
    RAW,
}

data class ScrobbleIdentity(
    val artist: String,
    val title: String,
    val source: IdentitySource,
)

/**
 * What the liked set teaches. Everything here is derived from the likes alone — no network, no
 * Android types — so the tuning that was measured on a replay is exactly what ships.
 *
 * Uploaders and phrases are keyed folded; artists keep the spelling they were labelled with.
 *
 * @param knownArtists folded publisher-artist names: the vocabulary of artists the likes know.
 * @param knownCredits the same vocabulary split on its credit separators, so that "Dr. Donk" is
 *   recognised inside a publisher blob like "Dr Donk & Brainstorm".
 * @param uploaderArtists uploader -> the artist that uploader's labelled tracks agree on.
 * @param noisePhrases folded bracket/star-delimited text that recurs in titles and that no publisher
 *   artist or album title ever uses. It extends the fixed promo lexicon, never replaces it.
 * @param dashCreditUploaders uploaders whose labelled titles put the artist before a dash, so a dash
 *   prefix from them is a credit even when nothing else corroborates it.
 * @param decorations folded words that decorate an uploader's name ("official", "records") and never
 *   form part of an artist's name, so "Kongsted(DJ)" can still be read as "Kongsted".
 */
class ScrobbleModel(
    val knownArtists: Set<String> = emptySet(),
    val uploaderArtists: Map<String, String> = emptyMap(),
    val noisePhrases: Set<String> = emptySet(),
    val dashCreditUploaders: Set<String> = emptySet(),
    val decorations: Set<String> = emptySet(),
    val knownCredits: Set<String> = emptySet(),
) {
    val isEmpty: Boolean
        get() = knownArtists.isEmpty() && uploaderArtists.isEmpty() && noisePhrases.isEmpty() &&
            dashCreditUploaders.isEmpty() && decorations.isEmpty() && knownCredits.isEmpty()

    /** Everything the likes have ever called an artist, whole or as one credit of several. */
    val vocabulary: Set<String>
        get() = if (knownCredits.isEmpty()) knownArtists else knownArtists + knownCredits
}

/**
 * The rules a messy SoundCloud upload goes through before it becomes a scrobble. Pure on purpose: the
 * same code runs on the phone and in a replay of the liked set, so the tuning and the shipping agree.
 *
 * The order is the whole design, and it is about evidence: a dash prefix is how uploaders credit the
 * artist, so it wins — but only when something corroborates that the left side is a name. Without
 * corroboration a dash could be part of a title, and the upload metadata is safer than a guess.
 *
 * The parts that decide orientation matter most, because an uploader who writes "Song - Artist (my
 * edit)" is the single biggest source of wrong artists: when the dash's right side is a name the likes
 * know (or the uploader itself), the dash is read backwards and the left side becomes the title.
 *
 * The learning side is deliberately narrow, because a wrong artist is worse than a messy one:
 *
 * - [modelFrom] mines promo phrases, per-uploader dash habits, name decorations and the artist
 *   vocabulary from the labelled parts of its corpus (tracks whose publisher metadata names an
 *   artist). The corpus is the liked set plus every track that came through a mix, a station or the
 *   feed — thousands of tracks of which most are released, so the habits are learned from far more
 *   evidence than 392 likes could ever give.
 * - Only the likes widen the artist vocabulary. A name that just the wider corpus knows was measured
 *   to swing orientation decisions without resolving anything, so it does not get a vote.
 * - Every learned set is empty when nothing carries a label, and the fixed noise lexicon stays the
 *   floor, so smart scrobbling never gets worse than it was before the model existed.
 * - Thresholds (>= 2 labelled tracks, >= 80% agreement, and the same for dash style) were re-derived
 *   by measuring precision against publisher labels with the labelled track itself held out. Labels
 *   that name the remixer are not artist ground truth — the convention here wants the original
 *   artist — so they are excluded rather than counted as misses.
 */
object ScrobbleRules {

    /** An uploader is mapped to an artist when this share of its labelled tracks agree. */
    private const val CONSENSUS = 0.8

    /** …and only after this many labelled tracks, so one lucky match is not a mapping. */
    private const val MIN_LABELLED = 2

    /** A dash prefix is trusted for an uploader when this share of its labelled prefixes are credits. */
    private const val DASH_SHARE = 0.8

    /** …and only after this many labelled dash prefixes, so a single title is not a habit. */
    private const val MIN_DASH = 2

    /** A mined noise phrase has to have been seen this often in the liked titles. */
    private const val MIN_NOISE_SEEN = 2

    /** A decoration has to appear in this many different uploader names before it is learned. */
    private const val MIN_DECOR_USERS = 2

    /** The empty model: [cleanTitle] with this behaves exactly like the pre-model rules. */
    private val NO_MODEL = ScrobbleModel()

    /** Lenient by design: a newer bundled model may carry keys this build does not read yet. */
    private val BUNDLED_JSON = Json { ignoreUnknownKeys = true }

    /**
     * One track reduced to the fields the rules learn from, so a corpus of seen tracks can be mined
     * without keeping their JSON around.
     */
    data class CorpusSample(
        val title: String,
        val uploader: String,
        /** The publisher credit, empty for an unreleased upload. */
        val artist: String,
        val album: String,
        /** The upload's own genre, which protects it from having its genre mined as promo debris. */
        val genre: String = "",
    ) {
        companion object {
            fun of(track: Track) = CorpusSample(
                title = track.title,
                uploader = track.artist,
                artist = publishedArtist(track).orEmpty(),
                album = track.publisher_metadata?.album_title.orEmpty(),
                genre = track.genre.orEmpty(),
            )
        }
    }

    /**
     * What a corpus says about how people name things, with no vocabulary in it: which artist an
     * account uploads, how it writes a credit, which bracket text is promo, which words decorate an
     * account name. These are per-uploader facts, so they are the part that is safe to learn on a
     * phone — they never decide what counts as an artist's name.
     */
    private class Habits(
        val uploaderArtists: Map<String, String> = emptyMap(),
        val dashCreditUploaders: Set<String> = emptySet(),
        val noisePhrases: Set<String> = emptySet(),
        val decorations: Set<String> = emptySet(),
    )

    /** The model mined from the given tracks alone: vocabulary and habits from the same set. */
    fun modelFrom(tracks: List<Track>): ScrobbleModel {
        val samples = tracks.map(CorpusSample::of)
        return build(vocabulary(samples), habits(samples))
    }

    /** …and from those tracks plus a wider corpus, which only ever adds habits. */
    fun modelFrom(tracks: List<Track>, corpus: List<CorpusSample>): ScrobbleModel {
        val samples = tracks.map(CorpusSample::of)
        return build(vocabulary(samples), habits(samples + corpus))
    }

    /**
     * The bundled public model plus what this phone has seen.
     *
     * The vocabulary is the bundled one and only the bundled one: nothing the user listens to may
     * change which names count as artists. The habits are unioned, and this phone's own observation
     * wins for an account both know, because it is the more recent evidence about that account.
     */
    fun merge(base: ScrobbleModel, corpus: List<CorpusSample>): ScrobbleModel {
        if (corpus.isEmpty()) return base
        val local = habits(corpus)
        return ScrobbleModel(
            knownArtists = base.knownArtists,
            knownCredits = base.knownCredits,
            uploaderArtists = base.uploaderArtists + local.uploaderArtists,
            noisePhrases = base.noisePhrases + local.noisePhrases,
            dashCreditUploaders = base.dashCreditUploaders + local.dashCreditUploaders,
            decorations = base.decorations + local.decorations,
        )
    }

    /** The shipped, mined-from-public-data model. Empty when the asset is missing or unreadable. */
    fun fromBundled(text: String): ScrobbleModel {
        val dto = runCatching {
            BUNDLED_JSON.decodeFromString(BundledModel.serializer(), text)
        }.getOrNull() ?: return NO_MODEL
        val artists = mutableSetOf<String>()
        val artistCredits = mutableSetOf<String>()
        dto.artists.forEach { raw ->
            val artist = clearArtist(raw)
            val folded = fold(artist)
            if (artist.isEmpty() || folded.isEmpty()) return@forEach
            artists += folded
            artistCredits += credits(artist)
        }
        return ScrobbleModel(
            knownArtists = artists,
            uploaderArtists = dto.uploaders.filterKeys { it.isNotEmpty() },
            noisePhrases = dto.noise.toSet(),
            dashCreditUploaders = dto.dash.toSet(),
            decorations = dto.decorations.toSet(),
            knownCredits = artistCredits,
        )
    }

    private fun build(vocabulary: Pair<Set<String>, Set<String>>, habits: Habits) = ScrobbleModel(
        knownArtists = vocabulary.first,
        uploaderArtists = habits.uploaderArtists,
        noisePhrases = habits.noisePhrases,
        dashCreditUploaders = habits.dashCreditUploaders,
        decorations = habits.decorations,
        knownCredits = vocabulary.second,
    )

    /** The artist names a corpus carries, folded, plus the individual credits inside them. */
    private fun vocabulary(samples: List<CorpusSample>): Pair<Set<String>, Set<String>> {
        val known = mutableSetOf<String>()
        val knownCredits = mutableSetOf<String>()
        samples.forEach { sample ->
            // A label that folds to nothing (".", "=(") is junk, and an empty fold in the vocabulary
            // would make every piece of punctuation look like a known artist.
            val artist = clearArtist(sample.artist)
            val folded = fold(artist)
            if (artist.isEmpty() || folded.isEmpty()) return@forEach
            known += folded
            knownCredits += credits(artist)
        }
        return known to knownCredits
    }

    /** The per-account habits of a corpus. Never widens the vocabulary. */
    private fun habits(samples: List<CorpusSample>): Habits {
        val labelled = mutableMapOf<String, MutableMap<String, Int>>()
        val dashCredits = mutableMapOf<String, Int>()
        val dashRejects = mutableMapOf<String, Int>()
        val noiseSeen = mutableMapOf<String, Int>()
        val usersOfWord = mutableMapOf<String, MutableSet<String>>()
        val labelText = StringBuilder()

        samples.forEach { sample ->
            // Everything a publisher artist or album title ever contains: a phrase that shows up here
            // is part of a name, so it can never be learned as noise or as decoration.
            labelText.append(fold(sample.artist + " | " + sample.album)).append(" || ")

            val uploader = fold(sample.uploader)
            words(uploader).forEach { word -> usersOfWord.getOrPut(word) { mutableSetOf() } += uploader }

            val artist = clearArtist(sample.artist)
            if (artist.isEmpty() || uploader.isEmpty()) return@forEach
            val bucket = labelled.getOrPut(uploader) { mutableMapOf() }
            bucket[artist] = (bucket[artist] ?: 0) + 1

            // Does this uploader's dash prefix name the artist? That is a per-account habit, so it is
            // counted per account instead of being assumed for everyone.
            val split = anySplit(cleanTitle(sample.title))
            if (split != null) {
                if (creditsOverlap(split.first, artist) || fold(split.first) == fold(artist)) {
                    dashCredits[uploader] = (dashCredits[uploader] ?: 0) + 1
                } else {
                    dashRejects[uploader] = (dashRejects[uploader] ?: 0) + 1
                }
            }
        }

        samples.forEach { sample ->
            // The upload's own genre word is content, not promo debris.
            val genreWords = fold(sample.genre).split(' ').filter { it.isNotEmpty() }.toSet()
            segmentMatches(sample.title).forEach { segment ->
                // A remix or bootleg credit is never noise, however often it recurs.
                val credit = REMIX_WORDS.containsMatchIn(segment) || BOOTLEG_WORDS.containsMatchIn(segment)
                if (!credit) {
                    val phrase = fold(segment)
                    if (phrase.isNotEmpty() && PROMO_SHAPED.containsMatchIn(phrase) &&
                        genreWords.none { it.length >= 3 && it in phrase.split(' ') }
                    ) {
                        noiseSeen[phrase] = (noiseSeen[phrase] ?: 0) + 1
                    }
                }
            }
        }

        val labels = labelText.toString()
        val uploaders = labelled.mapNotNull { (uploader, bucket) ->
            val total = bucket.values.sum()
            val best = bucket.maxByOrNull { it.value } ?: return@mapNotNull null
            val share = best.value.toDouble() / total
            if (total >= MIN_LABELLED && share >= CONSENSUS) uploader to best.key else null
        }.toMap()
        val dashTrusted = dashCredits.mapNotNull { (uploader, granted) ->
            val rejected = dashRejects[uploader] ?: 0
            val seen = granted + rejected
            val share = granted.toDouble() / seen
            if (seen >= MIN_DASH && share >= DASH_SHARE) uploader else null
        }.toSet()
        val noise = noiseSeen.mapNotNull { (phrase, seen) ->
            if (seen >= MIN_NOISE_SEEN && !labels.contains(phrase)) phrase else null
        }.toSet()
        val decorations = usersOfWord.mapNotNull { (word, users) ->
            if (users.size >= MIN_DECOR_USERS && word.length >= 2 && !labels.contains(word)) word else null
        }.toSet()
        return Habits(uploaders, dashTrusted, noise, decorations)
    }

    /** The on-disk shape of the bundled model, written by the mining script in the repo. */
    @Serializable
    private data class BundledModel(
        val version: Int = 1,
        val tracks: Int = 0,
        val artists: List<String> = emptyList(),
        val uploaders: Map<String, String> = emptyMap(),
        val dash: List<String> = emptyList(),
        val noise: List<String> = emptyList(),
        val decorations: List<String> = emptyList(),
    )

    /** Null when nothing local is confident enough; the caller may ask MusicBrainz, then fall back. */
    fun normalize(track: Track, model: ScrobbleModel): ScrobbleIdentity? {
        val uploader = track.artist.trim()
        val folded = fold(uploader)
        val cleaned = cleanTitle(track.title, model)
        val split = splitArtist(cleaned)
        val credit = creditOf(cleaned)
        var published = publishedArtist(track)?.let(::clearArtist)?.takeIf { it.isNotEmpty() }

        // A publisher that only echoes a channel's own name is not evidence about who made the track.
        if (published != null && folded.isNotEmpty() && fold(published) == folded && isChannel(folded)) {
            val left = split?.let { cleanPrefix(it.first) }
            if (left != null && credits(left).any { it in model.vocabulary }) published = null
        }

        // Which way round is the dash? "Song - Artist (my edit)" is common enough to be worth reading.
        val flip = orientation(split, uploader, folded, model, credit)

        // A remix credits its remixer, and the remixer is whoever is not the original artist. Labels
        // and SoundCloud's own metadata both often put the remixer in the artist field, so a dash
        // prefix — "Artist - Song (X Remix)" — is the better answer as long as the credit does not
        // name the prefix itself.
        if (credit?.kind == CreditKind.REMIX) {
            if (flip != null) return ScrobbleIdentity(flip.artist, flip.title, IdentitySource.REMIX_PREFIX)
            var remixSplit = split
            if (remixSplit == null || words(cleanPrefix(remixSplit.first)).size > 8) {
                remixSplit = splitArtistLoose(cleaned)
            }
            if (remixSplit != null) {
                val left = cleanPrefix(remixSplit.first)
                if (left.isNotEmpty() && !mentions(credit.text, left)) {
                    val title = trimEcho(left, remixSplit.second)
                    return ScrobbleIdentity(left, title, IdentitySource.REMIX_PREFIX)
                }
            }
        }
        // A bootleg belongs to the person who made it: the original belongs in the title, not in the
        // artist field, or the scrobble claims a play of a recording it is not.
        if (credit?.kind == CreditKind.BOOTLEG) {
            val artist = uploader.takeIf { it.isNotBlank() } ?: published
            if (artist != null) return ScrobbleIdentity(artist, cleaned, IdentitySource.BOOTLEG)
        }

        if (flip != null) {
            return ScrobbleIdentity(flip.artist, flip.title, IdentitySource.PREFIX_WITH_PUBLISHER)
        }

        if (split != null && published != null) {
            val left = cleanPrefix(split.first)
            val echoesUploader = folded.isNotEmpty() && fold(left) == folded
            if (left.isNotEmpty() && (creditsOverlap(left, published) || echoesUploader)) {
                val title = trimEcho(left, split.second)
                return ScrobbleIdentity(left, title, IdentitySource.PREFIX_WITH_PUBLISHER)
            }
        }
        if (published != null) {
            val artist = if (credit != null) trimPublisher(published, credit.text) else published
            return ScrobbleIdentity(artist, trimEcho(artist, cleaned), IdentitySource.PUBLISHER)
        }

        if (split != null) {
            val left = cleanPrefix(split.first)
            if (left.isNotEmpty()) {
                if (folded.isNotEmpty() && fold(left) == folded) {
                    return ScrobbleIdentity(left, trimEcho(left, split.second), IdentitySource.SELF_DASH)
                }
                // "Kongsted(DJ)" uploading "Kongsted - Chuck Norris": the prefix is the uploader's own
                // name, by one of its credits or by a subset of its words.
                if (selfDash(left, folded, model)) {
                    return ScrobbleIdentity(left, trimEcho(left, split.second), IdentitySource.SELF_DASH)
                }
                if (knownName(left, model)) {
                    return ScrobbleIdentity(left, trimEcho(left, split.second), IdentitySource.KNOWN_ARTIST)
                }
                val mapped = model.uploaderArtists[folded]
                if (mapped != null && creditsOverlap(left, mapped)) {
                    return ScrobbleIdentity(mapped, trimEcho(mapped, split.second), IdentitySource.UPLOADER)
                }
            }
        }
        val mapped = model.uploaderArtists[folded]
        if (split != null && mapped == null) {
            val left = cleanPrefix(split.first)
            if (left.isNotEmpty() && dashLicensed(folded, model)) {
                return ScrobbleIdentity(left, trimEcho(left, split.second), dashSource(folded, model))
            }
        }
        // A channel that writes "Noiseflow- Wait For Me" needs the looser split to be seen at all.
        if (split == null && mapped == null && dashLicensed(folded, model)) {
            val loose = splitArtistLoose(cleaned)
            val left = loose?.let { cleanPrefix(it.first) }
            if (loose != null && left != null && left.isNotEmpty() &&
                (knownName(left, model) || isChannel(folded))
            ) {
                return ScrobbleIdentity(left, trimEcho(left, loose.second), dashSource(folded, model))
            }
        }
        if (mapped != null) {
            return ScrobbleIdentity(mapped, trimEcho(mapped, cleaned), IdentitySource.UPLOADER)
        }
        return null
    }

    /** The artist a MusicBrainz query should be made with, when the local rules gave up. */
    fun artistGuess(track: Track, model: ScrobbleModel): String {
        val cleaned = cleanTitle(track.title, model)
        splitArtist(cleaned)?.let { return it.first }
        return model.uploaderArtists[fold(track.artist)] ?: track.artist
    }

    fun publishedArtist(track: Track): String? =
        track.publisher_metadata?.artist?.takeIf { it.isNotBlank() }

    /** `(remixed by X)`, `(prod. Y)` and friends belong in neither artist nor the scrobble. */
    fun clearArtist(artist: String): String {
        val cleared = ARTIST_TAIL.replace(artist, " ")
        return SPACES.replace(cleared, " ").trim(' ', ',', ';')
    }

    fun cleanTitle(raw: String): String = cleanTitle(raw, NO_MODEL)

    /**
     * [cleanTitle] with what the liked set taught about promo phrases. The fixed lexicon stays the
     * floor: the mined phrases only add segments it does not already strip.
     */
    fun cleanTitle(raw: String, model: ScrobbleModel): String {
        var title = INVISIBLE.replace(raw, "")
        title = BRACKETS.replace(title) { match ->
            if (isNoise(match.value) || coveredByLexicon(match.value, model.noisePhrases)) "" else match.value
        }
        title = STARS.replace(title) { match ->
            if (isNoise(match.value) || coveredByLexicon(match.value, model.noisePhrases)) "" else match.value
        }
        val stripped = TRAILING_PROMO.replace(title, " ")
        if (stripped != title) {
            // The promo words were removed in place, so the debris they left behind has to go too:
            // "… FREE DOWNLOAD 2021 IS AVAILABLE NOW!!!!" ends as "…" and not as "2021 IS !!!!"".
            title = stripped
            while (true) {
                val trimmed = PROMO_DEBRIS.replace(title, "")
                if (trimmed == title) break
                title = trimmed
            }
        }
        title = TRAILING_SEPARATORS.replace(title, "")
        title = TRACK_NUMBER.replace(title, "")
        title = title.trim(' ', '-', '–', '—', '|')
        title = WRAPPING_QUOTES.replace(title, "")
        return SPACES.replace(title, " ").trim()
    }

    /** Promo words are noise, unless the same bracket also carries a remix credit. */
    private fun isNoise(segment: String): Boolean =
        NOISE.containsMatchIn(segment) && !REMIX_WORDS.containsMatchIn(segment) &&
            !BOOTLEG_WORDS.containsMatchIn(segment)

    /**
     * Whether the mined phrases consume [segment] from end to end, longest phrase first. A segment
     * that only partly matches keeps its text: a phrase is noise only when it is all of the bracket.
     */
    private fun coveredByLexicon(segment: String, lexicon: Set<String>): Boolean {
        if (lexicon.isEmpty()) return false
        val words = words(fold(segment))
        if (words.isEmpty()) return false
        var index = 0
        while (index < words.size) {
            var step = 0
            for (length in 3 downTo 1) {
                if (index + length <= words.size &&
                    lexicon.contains(words.subList(index, index + length).joinToString(" "))
                ) {
                    step = length
                    break
                }
            }
            if (step == 0) return false
            index += step
        }
        return true
    }

    /** A dash prefix with its container debris removed; empty when nothing nameable is left. */
    private fun cleanPrefix(left: String): String {
        var prefix = INVISIBLE.replace(left, "")
        prefix = TRACK_NUMBER.replace(prefix, "")
        prefix = LEADING_TAG.replace(prefix, "")
        prefix = PRESENTER_TAIL.replace(prefix) { match ->
            // "DJ Promo - Shut Up!" is a name, not a container: the trailing word only goes when a
            // credit is still left in front of it, or when the word is a presenter verb that ends
            // no name. Truncating an artist is a wrong scrobble; leaving a stray word is only messy.
            val before = prefix.substring(0, match.range.first)
            if (PRESENTER_VERB.containsMatchIn(match.value) || words(fold(before)).size >= 2) "" else match.value
        }
        return SPACES.replace(prefix, " ").trim(' ', ',', ';', '-', '–', '—', '|')
    }

    private fun stripBrackets(text: String): String = SPACES.replace(BRACKETS.replace(text, " "), " ").trim()

    private fun bracketsOf(text: String): String =
        BRACKETS.findAll(text).map { it.value }.joinToString(" ")

    /** `S3RL feat DEFI BRILATOR` -> `S3RL`: the act before any featured credit. */
    private fun firstCredit(text: String): String =
        FEATURED.split(text, 2).first().trim(' ', ',', ';', '-', '–', '—', '|')

    /** The dash is flipped: `Title - Artist`. Null when the dash reads forwards. */
    private class Flipped(val artist: String, val title: String)

    /**
     * "Song - Artist (my edit)" is written by whole scenes of uploaders, and taking the left side as
     * the artist scrobbles the song title to a stranger's page. The dash is flipped only when the
     * right side is a name — the uploader's own, or one the likes know — and the left side is not.
     */
    private fun orientation(
        split: Pair<String, String>?,
        uploader: String,
        folded: String,
        model: ScrobbleModel,
        credit: RemixCredit?,
    ): Flipped? {
        if (split == null) return null
        val left = cleanPrefix(split.first)
        val bare = stripBrackets(split.second).trim(' ', ',', ';', '-', '–', '—', '|')
        val creditPart = bracketsOf(split.second)
        if (bare.isEmpty()) {
            // "TURN ME ON - (MrBass edit)": the right side is only the remixer's credit, so the
            // uploader is the creator and the credit belongs in the title.
            return if (credit != null && left.isNotEmpty()) {
                Flipped(uploader, "$left $creditPart".trim())
            } else {
                null
            }
        }
        if (SPACED_DASH.containsMatchIn(bare) || TIGHT_DASH.containsMatchIn(bare)) return null
        if (REMIX_WORDS.containsMatchIn(bare) || BOOTLEG_WORDS.containsMatchIn(bare)) return null
        if (left.isEmpty() || knownName(left, model)) return null
        val first = firstCredit(bare)
        if (first.isEmpty()) return null
        val rightIsUploader = folded.isNotEmpty() && fold(first) == folded
        if (!rightIsUploader && !knownName(first, model)) return null
        val artist = if (rightIsUploader) uploader else first
        return Flipped(artist, "$left $creditPart".trim())
    }

    /** `Bass Slut - Cryogenic` with artist `Cryogenic` names the artist twice; drop the echo. */
    private fun trimEcho(artist: String, title: String): String {
        val split = splitArtist(title) ?: splitArtistLoose(title) ?: return title
        val first = firstCredit(stripBrackets(split.second))
        if (first.isEmpty() || artist.isEmpty()) return title
        if (fold(first) != fold(artist) || fold(split.first) == fold(artist)) return title
        return cleanPrefix(split.first)
    }

    /** A publisher blob that credits the remixer as a co-artist: keep the acts the credit omits. */
    private fun trimPublisher(published: String, creditText: String): String {
        val parts = PUBLISHER_SPLIT.split(published).filter { it.isNotBlank() }
        if (parts.size < 2 || creditText.isBlank()) return published
        val named = fold(creditText)
        val kept = parts.filter { !named.contains(fold(it)) }
        if (kept.isEmpty() || kept.size == parts.size) return published
        return kept.joinToString(", ")
    }

    /**
     * The prefix is the uploader's own name, by one of its credits or by a subset of its words. The
     * `|` guard keeps a pipe-separated event title out, and a prefix shorter than four characters
     * has to justify itself with a decoration the likes already know.
     */
    private fun selfDash(prefix: String, folded: String, model: ScrobbleModel): Boolean {
        if (prefix.isEmpty() || prefix.contains('|')) return false
        if (credits(prefix).any { it in credits(folded) }) return true
        val prefixWords = words(fold(prefix))
        val uploaderWords = words(folded)
        if (prefixWords.isEmpty() || !uploaderWords.containsAll(prefixWords)) return false
        val residue = uploaderWords.toMutableList()
        prefixWords.forEach { residue.remove(it) }
        if (residue.isEmpty()) return false
        if (fold(prefix).length >= 4) return true
        return residue.all { it in model.decorations }
    }

    /** Whether the text credits an artist the likes know, whole or as one of its credits. */
    private fun knownName(text: String, model: ScrobbleModel): Boolean {
        // Punctuation folds to nothing, and nothing is not a name.
        if (text.isEmpty() || model.vocabulary.isEmpty()) return false
        val folded = fold(text)
        if (folded.isEmpty()) return false
        if (folded in model.vocabulary) return true
        return credits(text).any { it in model.vocabulary }
    }

    /** An account whose name says it reposts other artists rather than making this track. */
    private fun isChannel(uploader: String): Boolean =
        uploader.isNotEmpty() && CHANNEL_NAME.containsMatchIn(uploader)

    /** Whether this account's dash prefix may be read as a credit on its own: habit or channel. */
    private fun dashLicensed(folded: String, model: ScrobbleModel): Boolean =
        folded in model.dashCreditUploaders || isChannel(folded)

    private fun dashSource(folded: String, model: ScrobbleModel): IdentitySource =
        if (folded in model.dashCreditUploaders) IdentitySource.UPLOADER_DASH else IdentitySource.CHANNEL_DASH

    /**
     * The remix or bootleg credit in a title, with what kind it is. Bracketed only: a dash tail reads
     * the same as "Artist - Title", and guessing wrong there is worse than leaving the title alone.
     * `(Radio Edit)` and friends name a version, not a remixer, so they never open the remix branch.
     */
    private fun creditOf(title: String): RemixCredit? {
        BRACKETS.findAll(title).forEach { match ->
            val text = match.value.trim('[', '(', ']', ')', '【', '】').trim()
            if (RADIO_ONLY.matches(text)) return@forEach
            val kind = when {
                BOOTLEG_WORDS.containsMatchIn(text) -> CreditKind.BOOTLEG
                REMIX_WORDS.containsMatchIn(text) -> CreditKind.REMIX
                else -> null
            }
            if (kind != null) return RemixCredit(kind, text)
        }
        return null
    }

    private data class RemixCredit(val kind: CreditKind, val text: String)

    /** Whether [credit] names [name], by any of the credits it carries. */
    private fun mentions(credit: String, name: String): Boolean {
        val haystack = fold(credit)
        return credits(name).any { part -> part.length >= 3 && haystack.contains(part) }
    }

    /** `"Artist - Title"`, and the no-spaces `ARTIST-TITLE` that all-caps uploads use. */
    fun splitArtist(title: String): Pair<String, String>? {
        SPACED_DASH.matchEntire(title)?.let { match ->
            val left = match.groupValues[1].trim()
            val right = match.groupValues[2].trim()
            if (left.isNotEmpty() && right.isNotEmpty() && left.split(' ').size <= 8) return left to right
        }
        TIGHT_DASH.matchEntire(title)?.let { match ->
            return match.groupValues[1].trim() to match.groupValues[2].trim()
        }
        return null
    }

    /**
     * A split that tolerates no space before the dash ("Minaj- Turn Me On") and a twelve-word credit
     * list. The space after the dash is still required, so "D-Block & S-te-Fan" stays in one piece.
     */
    private fun splitArtistLoose(title: String): Pair<String, String>? {
        LOOSE_DASH.matchEntire(title)?.let { match ->
            val left = match.groupValues[1].trim()
            val right = match.groupValues[2].trim()
            if (left.isNotEmpty() && right.isNotEmpty() && left.split(' ').size <= 12) return left to right
        }
        return null
    }

    private fun anySplit(title: String): Pair<String, String>? =
        splitArtist(title) ?: splitArtistLoose(title)

    /** Lowercased, unaccented, with every credit separator flattened, for comparing names only. */
    fun fold(name: String): String {
        val clean = INVISIBLE.replace(name, "")
        val decomposed = Normalizer.normalize(clean, Normalizer.Form.NFKD).replace(COMBINING, "")
        val unified = CREDIT_FOLD.replace(decomposed.lowercase(), "&")
        return SPACES.replace(NON_WORD.replace(unified, " "), " ").trim()
    }

    fun creditsOverlap(first: String, second: String): Boolean =
        credits(first).any { it in credits(second) }

    /**
     * The first act of a credit list, folded. A catalogue query asks for one name, and a SoundCloud
     * blob like "DJ Distortion X Mc Raw X Bass D X King Matthew" never matches anything as a whole —
     * the first credit is the one a catalogue entry is most likely to name.
     */
    fun firstCreditName(name: String): String = credits(name).firstOrNull() ?: fold(name)

    /**
     * Several acts joined by a stylised x — "DJ Distortion X Mc Raw X Bass D X King Matthew". It is a
     * credit list an uploader typed, not a name any catalogue holds, so it is worth asking one what
     * the recording is actually filed under.
     */
    fun isXSeparated(name: String): Boolean = X_SEPARATED.containsMatchIn(name)

    private fun credits(name: String): Set<String> = CREDIT_SPLIT.split(name)
        .mapNotNull { part -> fold(part).takeIf { it.isNotEmpty() } }
        .toSet()

    private fun words(text: String): List<String> = text.split(' ').filter { it.isNotEmpty() }

    /**
     * A mined phrase is only noise when it is promo-shaped. Without this, any bracket text that
     * recurs twice becomes "noise": a genre ("hardstyle"), an album tag ("from arcaea") or a personal
     * tag ("respect for beam", "peril"). Measured on 1852 seen tracks, the guard drops 14 such phrases
     * and leaves every real promo one.
     */
    private val PROMO_SHAPED = Regex(
        "(free\\s*dl|free\\s*download|out\\s*now|premiere|sped\\s*up|slowed|reverb|prod\\b|" +
            "follow|download|link|spotify|ncs|release|version|mix\\b|unreleased|quality|" +
            "follower|special|tiktok|full\\s*(?:set|track|version|song)|vip|preview|teaser|" +
            "exclusive|available)",
        RegexOption.IGNORE_CASE,
    )

    /** Every bracket and star-delimited segment of a title, in the order the cleaners see them. */
    private fun segmentMatches(title: String): List<String> =
        BRACKETS.findAll(title).map { it.value }.toList() +
            STARS.findAll(title).map { it.value }.toList()

    private val NOISE = Regex(
        "(official\\s*(video|audio|music\\s*video|lyrics?|visuali[sz]er)|lyric\\s*video|audio|video|" +
            "free\\s*download|free\\s*dl|out\\s*now|available\\s*now|premiere|ncs\\s*release|exclusive|" +
            "teaser|snippet|hq|hd|4k|visuali[sz]er|new\\s*song|release|" +
            "now\\s*on\\s*spotify|on\\s*all\\s*(?:platforms|stores)|spotify|apple\\s*music|pre-?save|" +
            "follower\\s*special|link\\s*in\\s*bio)",
        RegexOption.IGNORE_CASE,
    )
    private val BRACKETS = Regex("[\\[(【][^\\])】]*[\\]\\)】]")
    private val STARS = Regex("\\*[^*]{2,40}\\*")
    private val TRAILING_PROMO = Regex(
        "\\s*(?:free\\s*download|free\\s*dl|out\\s*now|available\\s*now)\\s*",
        RegexOption.IGNORE_CASE,
    )

    /** What a promo strip leaves behind when the promo words sat in the middle of the title. */
    private val PROMO_DEBRIS = Regex(
        "[\\s\\-–—|]*(?:(?:19|20)\\d\\d|\\b(?:is|now|and|available|out)\\b|!+|\\s)+$",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_SEPARATORS = Regex("[\\s\\-–—|]+$")
    private val WRAPPING_QUOTES = Regex("^[\\s'\"‘’“”]+|[\\s'\"‘’“”]+$")
    private val SPACES = Regex("\\s{2,}")
    private val SPACED_DASH = Regex("^\\s*(.{1,60}?)\\s+[-–—]\\s+(.+)$")
    private val LOOSE_DASH = Regex("^\\s*(.{3,60}?)\\s*[-–—]\\s+(.+)$")
    private val TIGHT_DASH = Regex("^\\s*([A-Z0-9][A-Z0-9 .&']{2,30})-(.+)$")

    /** A leading listing index ("5. ", "01.") is a container, not part of a name. */
    private val TRACK_NUMBER = Regex("^\\s*(?:\\d{1,2}[.)]\\s*)+")

    /** …and so is a leading catalogue tag ("[BOFU2016] ", "[HCTK-002] "). */
    private val LEADING_TAG = Regex("^(?:\\[[^\\]]{1,24}\\]\\s*)+")

    /** …and a trailing presenter credit ("… PRESENTS") or container word ("… Promo"). */
    private val PRESENTER_TAIL = Regex(
        "\\s*\\b(?:presents|pres\\.?|promo|special|vol\\.?|mixtape|compilation)\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /** Only a verb form of [PRESENTER_TAIL] can never be the last word of a name. */
    private val PRESENTER_VERB = Regex("\\b(?:presents|pres\\.?)\\b", RegexOption.IGNORE_CASE)

    /** Zero-width and bidirectional characters survive copying and break exact matching. */
    private val INVISIBLE = Regex("[\\u200b-\\u200f\\u202a-\\u202e\\u2060\\ufeff]")

    /** An account that reposts other artists rather than making the track it uploads. */
    private val CHANNEL_NAME = Regex(
        "(\\bmusic\\b|\\brecords?\\b|\\brecordings?\\b|\\bpromo\\b|promotions?|official|\\blabel\\b|" +
            "\\bcollective\\b|\\bnetwork\\b|\\bchannel\\b|\\btv\\b|\\buploads?\\b|\\bmanagement\\b|" +
            "\\bnightcore\\b|compilations?|entertainment|\\bdubs\\b|dubstep|underground|\\bmedia\\b)",
        RegexOption.IGNORE_CASE,
    )

    /**
     * `(Radio Edit)`, `(Extended Mix)` … name a version rather than a remixer, and must not let a
     * title-first upload take the song title as the artist.
     */
    private val RADIO_ONLY = Regex(
        "^\\s*(?:(?:radio|extended|original|album|live|single|instrumental)\\s+)?(?:edit|mix|version)s?\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val FEATURED = Regex("\\s+(?:feat\\.?|ft\\.?|featuring|vs\\.?|with)\\s+", RegexOption.IGNORE_CASE)
    private val PUBLISHER_SPLIT = Regex("\\s*[,;]\\s*")
    private enum class CreditKind { REMIX, BOOTLEG }

    /**
     * Remix words keep the original artist in front and the remixer in the title. "Cover" is not one:
     * a cover belongs to whoever performs it, and "edit"/"vip" are close enough to a remix to treat
     * the same way.
     */
    private val REMIX_WORDS = Regex(
        "\\b(remix|rmx|remixed|vip|flip|refix|rework|re-work|dub|edit)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val BOOTLEG_WORDS = Regex(
        "\\b(bootleg|mashup|mash-up|blend)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val ARTIST_TAIL = Regex(
        "\\s*\\((?:remixed|remix|prod\\.?|produced)\\b[^)]*\\)",
        RegexOption.IGNORE_CASE,
    )
    /** The stylised x between credits: written with spaces, unlike "Xzibit" or "Skrillex". */
    private val X_SEPARATED = Regex("\\s+(?:x|×)\\s+", RegexOption.IGNORE_CASE)

    private val CREDIT_SPLIT = Regex(
        "\\s*(?:,|;|&|\\bx\\b|×|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val CREDIT_FOLD = Regex("\\s*(?:&|\\bx\\b|×|,|;|feat\\.?|ft\\.?|vs\\.?)\\s*")
    private val COMBINING = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}&]+")
}
