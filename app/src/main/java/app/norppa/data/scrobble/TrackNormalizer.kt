package app.norppa.data.scrobble

import android.content.Context
import app.norppa.BuildConfig
import app.norppa.data.local.CanonicalArtistEntity
import app.norppa.data.local.FixEntity
import app.norppa.data.local.LookupEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.scrobble.parse.ParseResult
import app.norppa.data.scrobble.parse.ScrobbleWeights
import app.norppa.data.scrobble.parse.Text
import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.TitleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns what SoundCloud says about a track into what a scrobbling service should be told.
 *
 * The parser reads the title on its own: it is deterministic, costs microseconds and never waits for
 * the network. When its best reading is thin — or when the song may be on a catalogue at all — the
 * MusicBrainz dialogue is asked, within a fixed budget, and its verdict is cached so a track is never
 * asked about twice. A listener's own correction in the player outranks both, forever.
 */
@Singleton
class TrackNormalizer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: NorppaDb,
    private val musicBrainz: MusicBrainzClient,
) {

    @Volatile private var bundled: ScrobbleModel? = null
    @Volatile private var samplesSinceBuild = 0

    /** The parser and the model it reads with, built once and rebuilt when the corpus moves. */
    private val parsers = ParserCache(
        buildModel = { buildModel() },
        buildParser = { model -> TitleParser(model, ScrobbleWeights.of(model.weights)) },
    )

    /** The likes changed, so the next scrobble learns from them again. */
    fun invalidate() {
        parsers.invalidate()
        samplesSinceBuild = 0
    }

    /**
     * Forget every answer the catalogue gave: the verdict cached per track, and the spelling
     * remembered per act.
     *
     * A verdict is kept for ninety days and a miss for seven, which is the right trade for an answer
     * that was right and the wrong one for an answer that was not — a wrong reading would otherwise
     * outlive the version of the code that made it. What is not touched is the listener's own
     * correction: that is not a cache of anything.
     */
    suspend fun forgetLearned() = withContext(Dispatchers.IO) {
        db.clearLookups()
        db.clearCanonicalArtists()
        spellings = null
    }


    /**
     * [count] more tracks were seen — a mix opened, a station extended, the feed refreshed — so the
     * corpus grew. Rebuilding is a walk over thousands of rows, so it waits until enough has piled up
     * to be worth it: the model is only ever needed at the next scrobble anyway.
     */
    fun observe(count: Int) {
        if (!parsers.built) return
        samplesSinceBuild += count
        if (samplesSinceBuild >= REBUILD_AFTER) invalidate()
    }

    suspend fun normalize(track: Track, allowNetwork: Boolean): ScrobbleIdentity {
        // A listener's own answer is the answer, and it outranks the parser, the catalogue and the
        // cache alike: it was typed by a person who could hear the track.
        fixed(track.id)?.let { fix ->
            return ScrobbleIdentity(
                artist = fix.artist,
                artistCredits = Text.creditNames(fix.artist),
                title = fix.title,
                source = IdentitySource.OVERRIDE,
                confidence = 1.0,
                reasons = listOf("corrected in the player"),
            )
        }
        val uploadedArtist = track.publisher_metadata?.artist?.takeIf { it.isNotBlank() } ?: track.artist
        val input = inputOf(track)
        val parsed = parser().parse(input)
        val local = spelledTheRememberedWay(local(parsed, uploadedArtist), track.artist)
        val isrc = (track.isrc ?: track.publisher_metadata?.isrc)?.trim()?.takeIf { it.isNotEmpty() }
        val key = keyFor(isrc, local.artist, local.title)
        when (val cached = cached(key)) {
            // A verdict on file is a verdict, and the memory outranks it: an act learned to be spelled
            // another way since that row was written is written the newly learned way here too, or two
            // uploads of one act leave as two artist pages, which is the whole reason the memory exists.
            is Cached.Hit -> return spelledTheRememberedWay(cached.identity, track.artist)
            Cached.Miss -> return local
            Cached.Absent -> Unit
        }
        // Now-playing has no time to wait for a lookup, and a reading with nothing to gain from one
        // keeps its own answer.
        if (!allowNetwork) return local
        val swap = looksSwapped(parsed)
        // An act whose only witness is the account's own name is worth one artist-name question even
        // when the reading itself is confident: the account is a weak source of how an act spells
        // itself, and that is the whole Golden Eggs / GoldenEggs case.
        val accountOnly = ScrobbleRules.actIsOnlyTheAccount(
            artist = local.artist,
            uploader = track.artist,
            publisherArtist = input.publisherArtist,
        )
        // A title that named no act is the case the song-alone question exists for: the artist field
        // then holds nothing but the upload's own signature. Unless that signature is the account's own
        // name — there the act is not in doubt, only how it is spelled, and a recording search would
        // answer a different question ("which record was this cut from") with a different act.
        val namedNobody = parsed.artist.isNullOrBlank() && !accountOnly
        val worth = ScrobbleRules.worthAskingCatalogue(
            isrc = isrc,
            confidence = local.confidence,
            artist = local.artist,
            swapSuspected = swap,
            namedNobody = namedNobody,
        )
        if (!worth && !accountOnly) return local

        val spoken = dialogue(
            input, parsed, local, isrc, (track.full_duration ?: track.duration).coerceAtLeast(0L), swap,
            spellingOnly = !worth,
            namedNobody = namedNobody,
        )
        // A verdict is an answer and is kept. A miss is only an answer when the catalogue actually
        // heard every question: a service that was down, or a budget that ran out first, used to be
        // remembered as "nothing there" for a week — and, worse, the cached miss short-circuits above,
        // so the track could not even try again on the next play.
        if (spoken.identity != null || spoken.concluded) remember(key, spoken.identity)
        spoken.identity?.let { log(track, it) }
        return spoken.identity?.let { spelledTheRememberedWay(named(it), track.artist) } ?: local
    }

    /**
     * A catalogue answer as it goes out: the spelling memory applied, then the naming rules.
     *
     * The memory is what keeps one act one act: an answer learned about "Golden Eggs" is written over
     * every later reading of it, offline included, so two uploads of the same act do not leave as two
     * artist pages with half the plays each.
     */
    private suspend fun spelledTheRememberedWay(
        identity: ScrobbleIdentity,
        uploader: String,
    ): ScrobbleIdentity = named(applyMemory(identity, uploader))

    /**
     * The listener corrected this track. What they typed is kept against the track itself — not
     * against its artist and title — so it survives being played from a different screen, and it is
     * never expired: a person who fixed a title meant it.
     */
    suspend fun rememberFix(track: Track, artist: String, title: String) = withContext(Dispatchers.IO) {
        val cleanArtist = artist.trim()
        val cleanTitle = title.trim()
        if (cleanArtist.isEmpty() || cleanTitle.isEmpty()) return@withContext
        db.putFix(
            FixEntity(
                trackId = track.id,
                artist = cleanArtist,
                title = cleanTitle,
                savedAt = System.currentTimeMillis(),
            )
        )
    }

    /** The listener takes the correction back; the parser gets the track again. */
    suspend fun forgetFix(trackId: Long) = withContext(Dispatchers.IO) {
        db.deleteFix(trackId)
    }

    /**
     * The reasoning behind a reading, for the player's info tab: which stage decided, on what
     * evidence, how close the runner-up came, and whether a catalogue answer is already on file.
     */
    suspend fun trace(track: Track): ScrobbleTrace? {
        // A correction outranks everything, so there is nothing left to reason about.
        fixed(track.id)?.let { fix -> return traceOfFix(fix) }
        val input = inputOf(track)
        val parsed = parser().parse(input)
        val isrc = (track.isrc ?: track.publisher_metadata?.isrc)?.trim()?.takeIf { it.isNotEmpty() }
        val local = spelledTheRememberedWay(
            local(parsed, track.publisher_metadata?.artist ?: track.artist),
            track.artist,
        )
        val onFile = cached(keyFor(isrc, local.artist, local.title))
        val cachedHit = onFile as? Cached.Hit

        // Every weight the winning reading was scored on, heaviest first. The feature map carries the
        // raw indicator; the weight it was read with is what turns it into the contribution the sheet
        // draws. The sheet has room: a person who doubts the answer is exactly the person who wants to
        // see all of the argument.
        val table = ScrobbleWeights.of(model().weights).asMap()
        val evidence = parsed.hypotheses.firstOrNull()?.features.orEmpty().entries
            .map { (name, value) -> TraceRow(label = evidenceLabel(name), weight = (table[name] ?: 0.0) * value) }
            .sortedByDescending { kotlin.math.abs(it.weight) }

        val stages = mutableListOf(
            TraceStage(
                stage = ScrobbleTrace.TRACE_SEAL,
                headline = if (parsed.artist.isNullOrBlank()) "No act in the title" else "Read from the title",
                rows = evidence,
            ),
        )
        if (cachedHit != null) {
            stages += TraceStage(
                stage = ScrobbleTrace.TRACE_BRAINZ,
                headline = "${cachedHit.identity.artist} — ${cachedHit.identity.title}",
            )
        }
        return ScrobbleTrace(
            chunks = parsed.chunks,
            confidence = if (parsed.artist.isNullOrBlank()) 1.0 else parsed.confidence,
            decidedBy = if (cachedHit != null) ScrobbleTrace.TRACE_BRAINZ else ScrobbleTrace.TRACE_SEAL,
            version = parsed.version?.canonical,
            versionArtists = parsed.versionArtists,
            stages = stages,
            reasons = parsed.reasons,
            // An answer is on file — the verdict, or a concluded "nothing under this name" — so the
            // scrobble will not ask again and neither should the sheet.
            onFile = onFile != Cached.Absent,
            // Unfiled, and worth one bounded conversation: the sheet turns the wave for it. The same
            // precedence the scrobble uses — a title that named nobody buys the song-alone question
            // unless the account's own name is what stands in for the act.
            wantsCatalogue = onFile == Cached.Absent && ScrobbleRules.worthAskingCatalogue(
                isrc = isrc,
                confidence = parsed.confidence,
                artist = local.artist,
                swapSuspected = looksSwapped(parsed),
                namedNobody = parsed.artist.isNullOrBlank() && !ScrobbleRules.actIsOnlyTheAccount(
                    artist = local.artist,
                    uploader = track.artist,
                    publisherArtist = track.publisher_metadata?.artist,
                ),
            ),
        )
    }

    /** The reasoning when the answer was typed by the listener: short, because there is nothing to weigh. */
    private fun traceOfFix(fix: FixEntity) = ScrobbleTrace(
        confidence = 1.0,
        decidedBy = ScrobbleTrace.TRACE_LISTENER,
        stages = listOf(
            TraceStage(
                stage = ScrobbleTrace.TRACE_LISTENER,
                headline = "${fix.artist} — ${fix.title}",
            ),
        ),
        corrected = true,
    )

    /** The upload, as the parser reads it: the same shape a SoundCloud track has, without Android. */
    private fun inputOf(track: Track) = TitleInput(
        title = track.title,
        uploader = track.artist,
        publisherArtist = track.publisher_metadata?.artist,
        album = track.publisher_metadata?.album_title,
        genre = track.genre,
    )

    /** The listener's own answer for a track, if there is one. */
    private suspend fun fixed(trackId: Long): FixEntity? = withContext(Dispatchers.IO) { db.fix(trackId) }

    /** What each scored feature is called when a listener reads it. */
    private fun evidenceLabel(name: String): String = when (name) {
        "uploaderEqual" -> "the account names itself"
        "uploaderCredit" -> "the account is one credit"
        "uploaderWordsInArtist" -> "the account is inside the name"
        "publisherCredit" -> "the publisher agrees"
        "publisherEchoesUploader" -> "the publisher echoes the account"
        "knownWhole" -> "a known act"
        "knownCredit" -> "one credit is a known act"
        "creditListShape" -> "reads as several acts"
        "hasDigits" -> "a number in the name"
        "wordCount3" -> "name length"
        "wordCountLong" -> "long enough to be a song"
        "titleIsKnownArtist" -> "the song side is a known act"
        "isChannel" -> "reads as a channel"
        "allCaps" -> "shouted"
        "firstSidePrior" -> "the act usually comes first"
        "noActPrior" -> "no act in the title"
        "bracketAdjacency" -> "sits beside the version"
        "bracketNamesUploader" -> "the version names the uploader"
        "titleIsBareNumber" -> "the song side is only a number"
        "nameCasing" -> "ordinary name casing"
        else -> name
    }

    /** The parser alone: every title gets a reading, even if the reading is "leave it as uploaded". */
    private fun local(parsed: ParseResult, uploadedArtist: String): ScrobbleIdentity {
        val artist = parsed.artist?.takeIf { it.isNotBlank() } ?: uploadedArtist
        return named(ScrobbleIdentity(
            artist = artist.trim(),
            artistCredits = parsed.artistCredits.ifEmpty { Text.creditNames(artist) },
            title = parsed.title.trim(),
            source = if (parsed.artist.isNullOrBlank()) IdentitySource.RAW else parsed.source,
            version = parsed.version,
            versionArtists = parsed.versionArtists,
            confidence = if (parsed.artist.isNullOrBlank()) 1.0 else parsed.confidence,
            reasons = parsed.reasons,
        ))
    }

    /**
     * The bounded MusicBrainz dialogue, as it comes back: what it settled, and whether it settled
     * anything at all rather than being cut short.
     */
    private class Spoken(val identity: ScrobbleIdentity?, val concluded: Boolean)

    /**
     * The bounded MusicBrainz dialogue.
     *
     * One reading of the title is already in hand, so the questions are asked in the order that
     * settles identity fastest: an exact ISRC, then the artist the parser named, then the reading it
     * rejected, then the song title alone, then the title as the uploader spelled it. MusicBrainz wins
     * on identity; the version credit the uploader typed stays in the title, because a catalogue
     * usually holds no edit at all.
     */
    private suspend fun dialogue(
        input: TitleInput,
        parsed: ParseResult,
        local: ScrobbleIdentity,
        isrc: String?,
        durationMs: Long,
        swapSuspected: Boolean,
        spellingOnly: Boolean = false,
        namedNobody: Boolean = false,
    ): Spoken {
        val talk = MusicBrainzDialogue(musicBrainz)
        val baseTitle = local.title.substringBefore(" (").trim()
        // The readings the parser weighed and rejected, so the catalogue can arbitrate the orientation
        // instead of only confirming it. Each one costs a request, so only the top two are offered.
        val alternatives = parsed.hypotheses
            .drop(1)
            .filter { it.artistRaw.isNotBlank() && it.titleRaw.isNotBlank() }
            .map { MbReading(it.artistRaw.trim(), it.titleRaw.substringBefore(" (").trim()) }
            .distinct()
        val verdict = talk.resolve(
            isrc = isrc,
            artist = local.artist,
            title = local.title,
            baseTitle = baseTitle,
            uploadTitle = input.title,
            publisherArtist = input.publisherArtist,
            versionArtists = local.versionArtists,
            version = local.version?.canonical,
            alternatives = alternatives,
            durationMs = durationMs,
            swapSuspected = swapSuspected,
            spellingOnly = spellingOnly,
            namedNobody = namedNobody,
            typedArtist = parsed.hypotheses.firstOrNull()?.artistRaw.orEmpty(),
        ) ?: return Spoken(null, talk.concluded)
        // MusicBrainz wins on who the act is, and on how the song is written when it holds this very
        // recording. What it does not get to do is drop a version credit the uploader typed: a catalogue
        // usually holds no edit at all, and losing the bracket would lose what the audio is.
        val title = titleFrom(local, verdict)
        // What the catalogue taught about this act is kept before the answer is dressed for the
        // services: the memory is about names, and the naming pass is about how a name is written.
        learn(verdict, typed = local.artist, uploader = input.uploader.orEmpty())
        return Spoken(
            named(
                ScrobbleIdentity(
                    artist = verdict.artist,
                    artistCredits = Text.creditNames(verdict.artist),
                    title = title,
                    source = IdentitySource.MUSICBRAINZ,
                    version = local.version,
                    versionArtists = local.versionArtists,
                    mbid = verdict.mbid,
                    artistMbids = verdict.artistMbids,
                    confidence = verdict.confidence,
                    reasons = local.reasons + verdict.reasons,
                    exactMatch = verdict.exact,
                    foldEqual = verdict.foldEqual,
                )
            ),
            talk.concluded,
        )
    }

    /**
     * The title the scrobble will carry.
     *
     * The catalogue writes the song the way the world files it, and that spelling is half of what it
     * was asked for. A version credit the uploader typed is the other half: a catalogue usually holds
     * no edit at all, so its title may have no bracket to keep. The bracket stays unless the catalogue
     * named this very recording — in which case its writing of it, bracket included, is the canonical
     * one.
     */
    private fun titleFrom(local: ScrobbleIdentity, verdict: MbVerdict): String =
        titleAfterVerdict(local.title, local.version?.canonical, verdict.title, verdict.exact)

    /**
     * Whether the parser's own reading may be the two halves the wrong way round.
     *
     * Two things say so, and both are read off the parser's own work rather than off the network:
     *
     *  - its "the side I kept as the song is an act I know" prior fired, which is a reading that
     *    contradicts itself;
     *  - the mirrored reading — the very same dash read the other way, with the two roles exchanged —
     *    scored within a whisker of the winner. That is a coin toss nothing local can settle.
     *
     * The flag buys the catalogue's orientation question, which costs two requests, so it is only ever
     * set when one of those holds. It is deliberately *not* set for every dash title: a convention that
     * is usually right does not need a catalogue to confirm it.
     */
    private fun looksSwapped(parsed: ParseResult): Boolean {
        val best = parsed.hypotheses.firstOrNull() ?: return false
        val winner = best.artistSide
        val mirrored = parsed.hypotheses.drop(1).firstOrNull { other ->
            winner != null && other.artistSide != null &&
                other.artistSide in best.titleSides && winner in other.titleSides
        }
        if (mirrored != null && best.score - mirrored.score < SWAP_MARGIN) return true
        return (best.features[SWAP_FEATURE] ?: 0.0) > 0.0
    }

    private suspend fun parser(): TitleParser = parsers.parser()

    private suspend fun model(): ScrobbleModel = parsers.model()

    private suspend fun buildModel(): ScrobbleModel = withContext(Dispatchers.IO) {
        val base = bundledModel()
        // Mixes, stations and the feed: what this phone has actually seen. It only ever adds
        // per-account habits — which artist an account uploads, how it writes a credit, which bracket
        // text is promo — and never changes which names count as artists.
        val corpus = db.learnSamples(CORPUS_SAMPLES).map { row ->
            ScrobbleRules.CorpusSample(row.title, row.uploader, row.artist, row.album, row.genre)
        }
        ScrobbleRules.merge(base, corpus)
    }

    /** The model mined offline from public SoundCloud data and shipped in the APK. */
    private fun bundledModel(): ScrobbleModel = bundled ?: runCatching {
        context.assets.open(BUNDLED_MODEL).bufferedReader().use { reader ->
            ScrobbleRules.fromBundled(reader.readText())
        }
    }.getOrDefault(ScrobbleModel()).also { bundled = it }

    private suspend fun cached(key: String): Cached = withContext(Dispatchers.IO) {
        val row = db.lookup(key) ?: return@withContext Cached.Absent
        val age = System.currentTimeMillis() - row.fetchedAt
        // A miss is remembered for a week only: MusicBrainz gains recordings, and a title that was
        // unknown when it was played may well be there next month.
        val fresh = if (row.artist.isBlank()) age < MISS_TTL_MS else age < HIT_TTL_MS
        when {
            !fresh -> Cached.Absent
            row.artist.isBlank() -> Cached.Miss
            else -> Cached.Hit(
                ScrobbleIdentity(
                    artist = row.artist,
                    artistCredits = Text.creditNames(row.artist),
                    title = row.title,
                    source = IdentitySource.MUSICBRAINZ,
                    mbid = row.mbid.takeIf { it.isNotBlank() },
                    artistMbids = row.artistMbids.split(',').filter { it.isNotBlank() },
                )
            )
        }
    }

    private suspend fun remember(key: String, found: ScrobbleIdentity?) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        db.putLookup(
            LookupEntity(
                key = key,
                artist = found?.artist.orEmpty(),
                title = found?.title.orEmpty(),
                score = ((found?.confidence ?: 0.0) * 100).toInt(),
                fetchedAt = now,
                mbid = found?.mbid.orEmpty(),
                artistMbids = found?.artistMbids.orEmpty().joinToString(","),
            )
        )
        db.pruneLookups(now - HIT_TTL_MS)
    }

    private fun keyFor(isrc: String?, artist: String, title: String): String =
        if (isrc != null) "isrc:$isrc"
        else "q:${ScrobbleRules.fold(artist)}|${ScrobbleRules.fold(title)}"

    private fun log(track: Track, identity: ScrobbleIdentity) {
        if (!BuildConfig.DEBUG) return
        android.util.Log.d(
            "NorppaScrobble",
            "${track.artist} — ${track.title}  ->  ${identity.artist} — ${identity.title} " +
                "[${identity.source} ${"%.2f".format(identity.confidence)}] ${identity.reasons.firstOrNull().orEmpty()}",
        )
    }

    /**
     * The spelling memory: how the catalogue writes an act, learned once and applied to every later
     * reading of it, online or not.
     *
     * Two keys live in it, and they answer two different questions. `act:<name>` is what the catalogue
     * confirmed about an act when it named the exact recording — the strongest thing a catalogue says,
     * and the only thing allowed to rename an act. `account:<name>` is what it said about the act an
     * *account* is named after, which is a claim about a spelling rather than about a song, so a
     * respelling that moves no letters is enough to learn it.
     */
    @Volatile private var spellings: Map<String, String>? = null

    private suspend fun remembered(): Map<String, String> {
        spellings?.let { return it }
        val loaded = withContext(Dispatchers.IO) {
            runCatching { db.canonicalArtists().associate { it.key to it.name } }.getOrDefault(emptyMap())
        }
        spellings = loaded
        return loaded
    }

    /** The identity with every credit the memory knows written the way it was learned. */
    private suspend fun applyMemory(identity: ScrobbleIdentity, uploader: String): ScrobbleIdentity {
        if (identity.source == IdentitySource.OVERRIDE) return identity
        val memory = remembered()
        if (memory.isEmpty()) return identity
        val accountFold = ScrobbleRules.fold(uploader)
        val credits = Text.creditNames(identity.artist).ifEmpty { listOf(identity.artist) }
        var changed = false
        val rewritten = credits.map { credit ->
            val folded = ScrobbleRules.fold(credit)
            val known = memory["act:$folded"]
                ?: memory["account:$folded"]?.takeIf { folded == accountFold }
            // A remembered name is only used for the act it was learned about: the same letters, or
            // the memory would be renaming a different act.
            val name = known?.takeIf { it.isNotBlank() && Text.sameLetters(it, credit) }
            if (name == null || name == credit) return@map credit
            changed = true
            name
        }
        if (!changed) return identity
        val artist = rewritten.joinToString(" & ")
        return identity.copy(
            artist = artist,
            artistCredits = rewritten,
            reasons = identity.reasons + "written the way the catalogue files the act",
        )
    }

    /**
     * What a catalogue answer teaches. Nothing is remembered from a guess: an act is renamed only from
     * an answer that named this very recording, while a spelling the catalogue merely respelled — same
     * letters, its own spacing — is remembered for the account it belongs to.
     */
    private suspend fun learn(verdict: MbVerdict, typed: String, uploader: String) = withContext(Dispatchers.IO) {
        if (!verdict.exact && !verdict.foldEqual) return@withContext
        val before = Text.creditNames(typed)
        val after = Text.creditNames(verdict.artist)
        // A credit list whose length changed is not a respelling; there is nothing to pair up.
        if (before.isEmpty() || before.size != after.size) return@withContext
        val accountFold = ScrobbleRules.fold(uploader)
        val now = System.currentTimeMillis()
        val rows = mutableListOf<CanonicalArtistEntity>()
        before.zip(after).forEach { (was, renamed) ->
            if (was == renamed) return@forEach
            val foldWas = ScrobbleRules.fold(was)
            if (foldWas.isEmpty()) return@forEach
            if (verdict.exact) {
                rows += CanonicalArtistEntity("act:$foldWas", renamed, KIND_ACT, now)
            }
            if (foldWas == accountFold) {
                rows += CanonicalArtistEntity("account:$foldWas", renamed, KIND_ACCOUNT, now)
            }
        }
        if (rows.isEmpty()) return@withContext
        runCatching { db.putCanonicalArtists(rows) }
        spellings = (spellings ?: emptyMap()) + rows.associate { it.key to it.name }
    }

    /**
     * The identity as it goes out to a service: plain punctuation, one way of joining collaborations,
     * and no advertising in either field.
     *
     * A listener's own correction is left exactly as typed — a person who fixed a title meant it, and
     * rewriting their words would be the app arguing with the only witness that was there.
     */
    private fun named(identity: ScrobbleIdentity): ScrobbleIdentity {
        if (identity.source == IdentitySource.OVERRIDE) return identity
        val artist = Naming.credit(identity.artist).ifEmpty { identity.artist }
        val title = Naming.title(identity.title).ifEmpty { identity.title }
        if (artist == identity.artist && title == identity.title) return identity
        return identity.copy(
            artist = artist,
            artistCredits = Text.creditNames(artist),
            title = title,
        )
    }

    private sealed interface Cached {
        data class Hit(val identity: ScrobbleIdentity) : Cached
        data object Miss : Cached
        data object Absent : Cached
    }

    companion object {
        private const val HIT_TTL_MS = 90L * 24 * 60 * 60 * 1000
        private const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000

        /** How much of the seen corpus the model learns from: thousands of rows are still a hot build. */
        private const val CORPUS_SAMPLES = 4000

        /** New samples worth a rebuild of the model. */
        private const val REBUILD_AFTER = 64

        /** The shipped model: mined from public tracks only, no user data in it. */
        private const val BUNDLED_MODEL = "scrobble_model.json"

        /** The two kinds of remembered spelling; the key's prefix says which one a row is. */
        const val KIND_ACT = "act"
        const val KIND_ACCOUNT = "account"

        /** The parser's own feature for "the side I kept as the song is an act I know". */
        private const val SWAP_FEATURE = "titleIsKnownArtist"

        /**
         * How close the mirrored reading has to come before the orientation is a coin toss worth a
         * catalogue's opinion. Below this the two readings are within noise of each other.
         */
        private const val SWAP_MARGIN = 0.6
    }
}

/**
 * The title a scrobble carries, given what the catalogue said.
 *
 * The catalogue writes the song the way the world files it, and that spelling is half of what it was
 * asked for. A version credit the uploader typed is the other half, and the catalogue usually holds
 * the record rather than the edit cut from it: `Rave Devolution(苔原 KICK Edit)` is one upload of a
 * recording the catalogue files as `Rave Devolution`, and taking its title would send the edit out as
 * the original.
 *
 * So a typed version survives unless the verdict itself carries it — its title contains the version's
 * own word — or unless the upload typed no version at all. A title the catalogue spells the same way
 * as the reading is always worth taking, because that is a spelling and not a version decision.
 */
internal fun titleAfterVerdict(
    typed: String,
    versionWord: String?,
    verdictTitle: String,
    verdictExact: Boolean,
): String {
    if (versionWord == null) return verdictTitle
    if (Text.fold(verdictTitle) == Text.fold(typed)) return verdictTitle
    if (!verdictExact) return typed
    return if (Text.fold(verdictTitle).contains(Text.fold(versionWord))) verdictTitle else typed
}
