package app.norppa.data.scrobble

import android.content.Context
import app.norppa.BuildConfig
import app.norppa.data.local.CanonicalArtistEntity
import app.norppa.data.local.FixEntity
import app.norppa.data.local.LookupEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.scrobble.parse.AccountNames
import app.norppa.data.scrobble.parse.DashHabit
import app.norppa.data.scrobble.parse.CompoundActs
import app.norppa.data.scrobble.parse.Hypothesis
import app.norppa.data.scrobble.parse.ParseResult
import app.norppa.data.scrobble.parse.ScrobbleWeights
import app.norppa.data.scrobble.parse.Text
import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.TitleParser
import app.norppa.data.scrobble.parse.VersionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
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
    private val json: Json,
) {

    @Volatile private var bundled: ScrobbleModel? = null
    @Volatile private var samplesSinceBuild = 0
    // Playback and the details sheet can ask for the same track at the same time.
    private val lookupLocks = Array(32) { Mutex() }
    private val cacheWrites = Mutex()
    @Volatile private var cacheGeneration = 0L

    /** What the corrections teach; null until read, and again after a correction changes. */
    @Volatile private var lessons: AccountLessons? = null

    /** Conversations MusicBrainz cut short, so that a second service does not start the same one at once. */
    private val cutShort = ConcurrentHashMap<String, Long>()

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
        cacheWrites.withLock {
            cacheGeneration++
            db.clearLookups()
            db.clearCanonicalArtists()
            spellings = null
        }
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
        fixedIdentity(track.id)?.let { return it }
        val uploadedArtist = track.publisher_metadata?.artist?.takeIf { it.isNotBlank() } ?: track.artist
        val input = inputOf(track)
        val parsed = parser().parse(input)
        val local = spelledTheRememberedWay(local(parsed, uploadedArtist).asCorrected(track.artist), track.artist)
        val ambiguous = hasAmbiguousOrder(parsed, input)
        val doubtful = ambiguous || local.confidence < DOUBTFUL
        val fallback = if (ambiguous) ScrobbleIdentity(
            artist = uploadedArtist,
            artistCredits = Text.creditNames(uploadedArtist),
            title = track.title,
            source = IdentitySource.RAW,
            version = local.version,
            reasons = listOf("Kept the upload details because the artist and title are ambiguous"),
            doubtful = true,
        ) else local.copy(doubtful = doubtful)
        val isrc = isrcOf(track)
        val duration = if (track.isChapter) 0L else (track.full_duration ?: track.duration).coerceAtLeast(0L)
        val key = keyFor(track.id, input, isrc, duration, ambiguous)
        when (val cached = cached(key, local)) {
            // A verdict on file is a verdict, and the memory outranks it: an act learned to be spelled
            // another way since that row was written is written the newly learned way here too, or two
            // uploads of one act leave as two artist pages, which is the whole reason the memory exists.
            is Cached.Hit -> return spelledTheRememberedWay(cached.identity, track.artist)
            Cached.Miss -> return fallback
            Cached.Absent -> Unit
        }
        // Now-playing has no time to wait for a lookup, and a reading with nothing to gain from one
        // keeps its own answer.
        val lookup = lookupPlan(input, parsed, local, isrc) ?: return fallback
        // Worth holding a play back for: a clear title gains an identifier from the catalogue, at most.
        val waits = doubtful || lookup.swap || lookup.namedNobody || local.confidence < UNSURE
        val unsettled = fallback.copy(unsettled = waits)
        if (!allowNetwork) return unsettled
        return lookupLocks[key.hashCode().mod(lookupLocks.size)].withLock {
            fixedIdentity(track.id)?.let { return@withLock it }
            when (val cached = cached(key, local)) {
                is Cached.Hit -> return@withLock spelledTheRememberedWay(cached.identity, track.artist)
                Cached.Miss -> return@withLock fallback
                Cached.Absent -> Unit
            }
            if (System.currentTimeMillis() - (cutShort[key] ?: 0L) < CUT_SHORT_MS) return@withLock unsettled
            val generation = cacheGeneration
            val spoken = dialogue(input, parsed, local, isrc, duration, lookup, ambiguous)
            fixedIdentity(track.id)?.let { return@withLock it }
            val stillCurrent = cacheWrites.withLock {
                if (generation != cacheGeneration) {
                    false
                } else {
                    spoken.spelling?.let { learn(it, typed = local.artist, uploader = track.artist) }
                    // A miss is worth remembering only after all the planned requests came back.
                    if (spoken.identity != null || spoken.concluded) remember(key, spoken.identity)
                    true
                }
            }
            if (!stillCurrent) return@withLock fallback
            spoken.identity?.let {
                log(track, it)
                return@withLock spelledTheRememberedWay(it, track.artist)
            }
            if (spoken.concluded) return@withLock fallback
            if (cutShort.size > 200) cutShort.clear()
            cutShort[key] = System.currentTimeMillis()
            unsettled
        }
    }

    /**
     * A catalogue answer as it goes out: the spelling memory applied, then the naming rules.
     *
     * The memory is what keeps one act one act: an answer learned about "Maker A" is written over
     * every later reading of it, offline included, so two uploads of the same act do not leave as two
     * artist pages with half the plays each.
     */
    private suspend fun spelledTheRememberedWay(
        identity: ScrobbleIdentity,
        uploader: String,
    ): ScrobbleIdentity = named(applyMemory(identity, uploader), uploader)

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
        lessons = null
    }

    /** The listener takes the correction back; the parser gets the track again. */
    suspend fun forgetFix(trackId: Long) = withContext(Dispatchers.IO) {
        db.deleteFix(trackId)
        lessons = null
    }

    /**
     * Other ways to read the upload, best first, for somebody who says this one is wrong. The last one is
     * the upload exactly as it is.
     */
    suspend fun alternatives(track: Track): List<Pair<String, String>> {
        val current = normalize(track, allowNetwork = false)
        val uploaded = track.publisher_metadata?.artist?.takeIf { it.isNotBlank() } ?: track.artist
        val readings = parser().analyseWithResults(inputOf(track))
            .map { (_, result) -> named(local(result, uploaded), track.artist) }
            .map { it.artist to it.title }
        return (readings + (track.artist to track.title))
            .filter { (artist, title) -> artist.isNotBlank() && title.isNotBlank() }
            .distinctBy { (artist, title) -> Text.fold(artist) to Text.fold(title) }
            .filterNot { (artist, title) ->
                Text.fold(artist) == Text.fold(current.artist) && Text.fold(title) == Text.fold(current.title)
            }
            .take(3)
    }

    /** An upload that names nobody is by the act the listener said this account is. */
    private suspend fun ScrobbleIdentity.asCorrected(uploader: String): ScrobbleIdentity {
        if (!Text.sameLetters(artist, uploader)) return this
        val name = lessons().nameOf(uploader)?.takeIf { it != artist } ?: return this
        return copy(
            artist = name,
            artistCredits = Text.creditNames(name),
            reasons = reasons + "you corrected this account's name before",
        )
    }

    private suspend fun lessons(): AccountLessons {
        lessons?.let { return it }
        val parser = parser()
        return withContext(Dispatchers.IO) {
            val corrections = db.correctedTracks().mapNotNull { row ->
                val track = runCatching { json.decodeFromString(Track.serializer(), row.json) }.getOrNull()
                track?.let { Correction(uploadOf(it), row.artist, row.title) }
            }
            if (corrections.isEmpty()) AccountLessons.NONE
            else AccountLessons.from(corrections, parser::analyseWithResults)
        }.also { lessons = it }
    }

    /**
     * The reasoning behind a reading, for the player's info tab: which stage decided, on what
     * evidence, how close the runner-up came, and whether a catalogue answer is already on file.
     */
    suspend fun trace(track: Track): ScrobbleTrace? {
        // A correction outranks everything, so there is nothing left to reason about.
        if (fixed(track.id) != null) return ScrobbleTrace(confidence = 1.0, decidedBy = Decider.LISTENER)
        val input = inputOf(track)
        val parsed = parser().parse(input)
        val isrc = isrcOf(track)
        val local = spelledTheRememberedWay(
            local(parsed, input.publisherArtist?.takeIf { it.isNotBlank() } ?: track.artist).asCorrected(track.artist),
            track.artist,
        )
        val duration = if (track.isChapter) 0L else (track.full_duration ?: track.duration).coerceAtLeast(0L)
        val ambiguous = hasAmbiguousOrder(parsed, input)
        val onFile = cached(keyFor(track.id, input, isrc, duration, ambiguous), local)
        val cachedHit = onFile as? Cached.Hit

        val best = parsed.hypotheses.firstOrNull()
        val rival = parsed.hypotheses.getOrNull(1)
        val namesAct = parsed.chunks.any { it.role == ChunkRole.ACT }
        return ScrobbleTrace(
            confidence = if (parsed.artist.isNullOrBlank()) 1.0 else parsed.confidence,
            decidedBy = if (cachedHit != null) Decider.CATALOGUE else Decider.TITLE,
            version = parsed.version?.canonical,
            versionArtists = parsed.versionArtists,
            chunks = parsed.chunks,
            artistFrom = if (namesAct) null else when (local.source) {
                IdentitySource.PUBLISHER, IdentitySource.PREFIX_WITH_PUBLISHER -> ArtistOrigin.RELEASE_INFO
                IdentitySource.BOOTLEG, IdentitySource.VERSION_MAKER -> ArtistOrigin.VERSION_MAKER
                else -> if (Text.sameLetters(local.artist, track.artist)) ArtistOrigin.UPLOADER
                else ArtistOrigin.RELEASE_INFO
            },
            clues = if (best != null && rival != null) cluesBetween(best, rival, track.isChapter) else emptyList(),
            rival = rival?.let { it.artistRaw.trim() to it.titleRaw.trim() },
            undecided = ambiguous && cachedHit == null,
            verdict = cachedHit?.identity?.let { CatalogueVerdict(it.artist, it.title, it.mbid) },
            // An answer is on file — the verdict, or a concluded "nothing under this name" — so the
            // scrobble will not ask again and neither should the sheet.
            onFile = onFile != Cached.Absent,
            wantsCatalogue = onFile == Cached.Absent && lookupPlan(input, parsed, local, isrc) != null,
        )
    }

    /** What told [best] apart from [rival], heaviest first. A clue both readings share decided nothing. */
    private suspend fun cluesBetween(best: Hypothesis, rival: Hypothesis, chapter: Boolean): List<TraceRow> {
        val table = ScrobbleWeights.of(model().weights).asMap()
        return (best.features.keys + rival.features.keys)
            .map { name ->
                val difference = (best.features[name] ?: 0.0) - (rival.features[name] ?: 0.0)
                TraceRow(label = if (chapter && name == "accountHabit") "Tracklists name the artist first" else evidenceLabel(name), weight = (table[name] ?: 0.0) * difference)
            }
            .filter { kotlin.math.abs(it.weight) > 0.005 }
            .sortedByDescending { kotlin.math.abs(it.weight) }
    }

    /** The upload, as the parser reads it: the same shape a SoundCloud track has, without Android. */
    private suspend fun inputOf(track: Track): TitleInput =
        uploadOf(track).let { upload ->
            // How an account titles its uploads is not how it writes a tracklist: there the act comes first.
            upload.copy(habit = if (track.isChapter) DashHabit.ACT_FIRST else lessons().habitOf(track.artist))
        }

    private fun uploadOf(track: Track) = TitleInput(
        title = track.title,
        uploader = track.artist,
        publisherArtist = track.publisher_metadata?.artist,
        album = track.publisher_metadata?.album_title,
        genre = track.genre,
        releaseTitle = track.publisher_metadata?.release_title,
    )

    private fun isrcOf(track: Track): String? =
        track.isrc?.trim()?.takeIf { it.isNotEmpty() }
            ?: track.publisher_metadata?.isrc?.trim()?.takeIf { it.isNotEmpty() }

    /** The listener's own answer for a track, if there is one. */
    private suspend fun fixed(trackId: Long): FixEntity? = withContext(Dispatchers.IO) { db.fix(trackId) }

    private suspend fun fixedIdentity(trackId: Long): ScrobbleIdentity? = fixed(trackId)?.let { fix ->
        ScrobbleIdentity(
            artist = fix.artist,
            artistCredits = Text.creditNames(fix.artist),
            title = fix.title,
            source = IdentitySource.OVERRIDE,
            reasons = listOf("corrected in the player"),
        )
    }

    /** What each scored feature is called when a listener reads it, about the artist unless it says otherwise. */
    private fun evidenceLabel(name: String): String = when (name) {
        "uploaderEqual" -> "Matches the uploader’s name"
        "uploaderCredit" -> "Uploader is one of the artists"
        "uploaderWordsInArtist" -> "Contains the uploader’s name"
        "publisherCredit" -> "Matches the release info"
        "publisherEchoesUploader" -> "Release info repeats the uploader"
        "knownWhole" -> "Known artist"
        "knownCredit" -> "Includes a known artist"
        "creditListShape" -> "Looks like several artists"
        "hasDigits" -> "Number in the name"
        "wordCount3" -> "Length of a typical name"
        "wordCountLong" -> "Long like a song title"
        "titleIsKnownArtist" -> "Song is also an artist’s name"
        "isChannel" -> "Looks like a channel"
        "allCaps" -> "All capitals"
        "firstSidePrior" -> "Artist usually comes first"
        "noActPrior" -> "No artist in the title"
        "bracketAdjacency" -> "Next to the version"
        "bracketNamesUploader" -> "Version names the uploader"
        "titleIsBareNumber" -> "Song would be only a number"
        "nameCasing" -> "Written like a name"
        "releaseTitleSong" -> "Song matches the release title"
        "accountHabit" -> "How you corrected this uploader before"
        "actsAcrossSides" -> "Several artists in a row"
        "labelPrefix" -> "Label written in front"
        "actInBracket" -> "Artists in the bracket"
        else -> name
    }

    /**
     * The bounded MusicBrainz dialogue, as it comes back: what it settled, and whether it settled
     * anything at all rather than being cut short.
     */
    private class Spoken(
        val identity: ScrobbleIdentity?,
        val concluded: Boolean,
        val spelling: MbVerdict? = null,
    )

    private class LookupPlan(
        val artist: String,
        val publisher: String?,
        val swap: Boolean,
        val spellingOnly: Boolean,
        val namedNobody: Boolean,
    )

    private fun lookupPlan(
        input: TitleInput,
        parsed: ParseResult,
        local: ScrobbleIdentity,
        isrc: String?,
    ): LookupPlan? {
        val accountOnly = ScrobbleRules.actIsOnlyTheAccount(
            local.artist, input.uploader.orEmpty(), input.publisherArtist,
        )
        val hasVersion = parsed.version != null
        val typedArtist = parsed.hypotheses.firstOrNull()?.artistRaw.orEmpty()
        val publisher = input.publisherArtist?.takeIf { credit ->
            credit.isNotBlank() && !Text.sameLetters(credit, input.uploader.orEmpty()) &&
                (!hasVersion || !Text.creditNames(credit).all { artist ->
                    parsed.versionArtists.any { Text.sameLetters(artist, it) }
                })
        }
        val namedNobody = if (hasVersion) {
            typedArtist.isBlank() && publisher == null
        } else {
            parsed.artist.isNullOrBlank() && !accountOnly
        }
        val sourceArtist = if (local.source == IdentitySource.BOOTLEG || local.source == IdentitySource.VERSION_MAKER) {
            Naming.credit(typedArtist).ifBlank { publisher ?: local.artist }
        } else {
            local.artist
        }
        val mirror = parsed.mirroredHypothesis()
        val swap = looksSwapped(parsed, mirror)
        // A plausible dash order can score highly from its shape alone. Verify both orders when
        // neither the account nor the release metadata confirms the selected credit.
        val uncheckedOrder = mirror != null && parsed.hypotheses.first().namesReleaseTitle().not() && typedArtist !in AccountNames.of(input.uploader.orEmpty()) &&
            !Text.sameLetters(typedArtist, publisher.orEmpty())
        val worth = ScrobbleRules.worthAskingCatalogue(
            isrc, local.confidence, sourceArtist, swap || uncheckedOrder, namedNobody, hasVersion,
        )
        return if (worth || accountOnly) LookupPlan(sourceArtist, publisher, swap, !worth, namedNobody) else null
    }

    private suspend fun dialogue(
        input: TitleInput,
        parsed: ParseResult,
        local: ScrobbleIdentity,
        isrc: String?,
        durationMs: Long,
        lookup: LookupPlan,
        ambiguous: Boolean,
    ): Spoken {
        val talk = MusicBrainzDialogue(musicBrainz)
        val baseTitle = Naming.title(parsed.baseTitle).ifEmpty { parsed.baseTitle }
        val title = if (parsed.version == null) {
            local.title
        } else {
            baseTitle + parsed.title.removePrefix(parsed.baseTitle)
        }
        val verdict = talk.resolve(
            isrc = isrc,
            artist = lookup.artist,
            title = title,
            baseTitle = baseTitle,
            uploadTitle = input.title,
            publisherArtist = lookup.publisher,
            versionArtists = local.versionArtists,
            version = local.version?.canonical,
            alternatives = catalogueAlternatives(parsed),
            durationMs = durationMs,
            swapSuspected = lookup.swap,
            spellingOnly = lookup.spellingOnly,
            namedNobody = lookup.namedNobody,
            typedArtist = parsed.hypotheses.firstOrNull()?.artistRaw.orEmpty(),
            selfVersionArtist = selfVersionArtist(input, parsed),
            wantsAlbum = input.album.isNullOrBlank(),
        ) ?: return Spoken(null, talk.concluded)
        if (ambiguous && verdict.mbid == null && !verdict.sourceOnly) return Spoken(null, talk.concluded)
        val keepMakerCredit = (local.source == IdentitySource.BOOTLEG || local.source == IdentitySource.VERSION_MAKER) &&
            !Text.sameLetters(local.artist, verdict.artist)
        val artist = if (keepMakerCredit) local.artist else verdict.artist
        return Spoken(
            named(
                local.copy(
                    artist = artist,
                    artistCredits = Text.creditNames(artist),
                    title = titleAfterVerdict(title, baseTitle, local.version != null, verdict),
                    source = IdentitySource.MUSICBRAINZ,
                    mbid = verdict.mbid,
                    artistMbids = if (keepMakerCredit) emptyList() else verdict.artistMbids,
                    releaseMbid = if (keepMakerCredit) null else verdict.releaseMbid,
                    releaseTitle = if (keepMakerCredit) null else verdict.releaseTitle,
                    confidence = verdict.confidence,
                    reasons = local.reasons + verdict.reasons,
                    exactMatch = verdict.exact,
                    foldEqual = verdict.foldEqual,
                )
            ),
            talk.concluded,
            spelling = verdict.takeUnless { keepMakerCredit },
        )
    }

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
    private fun looksSwapped(parsed: ParseResult, mirrored: Hypothesis?): Boolean {
        val best = parsed.hypotheses.firstOrNull() ?: return false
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

    private suspend fun cached(key: String, local: ScrobbleIdentity): Cached = withContext(Dispatchers.IO) {
        val row = db.lookup(key) ?: return@withContext Cached.Absent
        val age = System.currentTimeMillis() - row.fetchedAt
        // A miss is remembered for a week only: MusicBrainz gains recordings, and a title that was
        // unknown when it was played may well be there next month.
        val fresh = if (row.artist.isBlank()) age < MISS_TTL_MS else age < HIT_TTL_MS
        when {
            !fresh -> Cached.Absent
            row.artist.isBlank() -> Cached.Miss
            else -> Cached.Hit(
                local.copy(
                    artist = row.artist,
                    artistCredits = Text.creditNames(row.artist),
                    title = row.title,
                    source = IdentitySource.MUSICBRAINZ,
                    mbid = row.mbid.takeIf { it.isNotBlank() },
                    artistMbids = row.artistMbids.split(',').filter { it.isNotBlank() },
                    // Release data rides the recording id: a row that somehow carried one without
                    // the other must not let the release through on its own.
                    releaseMbid = row.releaseMbid.takeIf { it.isNotBlank() && row.mbid.isNotBlank() },
                    releaseTitle = row.releaseTitle.takeIf { it.isNotBlank() && row.mbid.isNotBlank() },
                    confidence = row.score / 100.0,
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
                releaseMbid = found?.releaseMbid.orEmpty(),
                releaseTitle = found?.releaseTitle.orEmpty(),
            )
        )
        db.pruneLookups(now - HIT_TTL_MS)
    }

    // Verdicts depend on the upload and its evidence. The prefix also expires results from older
    // resolvers: v6 withholds the recording MBID unless the names themselves identified the
    // recording, so v5 rows — some of which carried duration-only ids — must not be read; v8 only names
    // an album that is certain, where v7 took whichever release came first, compilations included.
    private fun keyFor(trackId: Long, input: TitleInput, isrc: String?, duration: Long, ambiguous: Boolean): String =
        listOf(input.title, input.uploader, input.publisherArtist, input.album, input.genre, isrc, input.habit?.name)
            .joinToString(separator = "", prefix = "recording-v9:$trackId:$duration:$ambiguous:") {
                val value = it.orEmpty()
                "${value.length}:$value"
            }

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

    private sealed interface Cached {
        data class Hit(val identity: ScrobbleIdentity) : Cached
        data object Miss : Cached
        data object Absent : Cached
    }

    companion object {
        /** Below this a reading is a guess, and a play waits for the catalogue below [UNSURE]. */
        private const val DOUBTFUL = 0.6
        private const val UNSURE = 0.75

        /** How long a conversation that was cut short is not started again. */
        private const val CUT_SHORT_MS = 20_000L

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

private fun ParseResult.mirroredHypothesis(): Hypothesis? {
    val best = hypotheses.firstOrNull() ?: return null
    val artistSide = best.artistSide ?: return null
    return hypotheses.drop(1).firstOrNull { other ->
        other.artistSide != null && other.artistSide in best.titleSides && artistSide in other.titleSides
    }
}

/** The release info names the song side of this reading, so which side is which is not a guess. */
private fun Hypothesis.namesReleaseTitle(): Boolean = (features["releaseTitleSong"] ?: 0.0) >= 1.0

internal fun hasAmbiguousOrder(parsed: ParseResult, input: TitleInput): Boolean {
    val best = parsed.hypotheses.firstOrNull() ?: return false
    val mirror = parsed.mirroredHypothesis() ?: return false
    if (best.songSigned && "knownWhole" !in best.features && !best.namesReleaseTitle()) return true
    if (best.namesReleaseTitle() || (best.features["accountHabit"] ?: 0.0) > 0.0) return false
    val knownTitleCredit = (best.features["titleIsKnownArtist"] ?: 0.0) > 0.0
    if (best.score - mirror.score >= 0.6 && !knownTitleCredit) return false
    val account = AccountNames.of(input.uploader.orEmpty())
    if (best.artistRaw in account || Text.creditNames(best.artistRaw).any { it in account }) return false
    return listOfNotNull(input.uploader, input.publisherArtist).none { supplied ->
        Text.sameLetters(best.artistRaw, supplied) ||
            Text.creditNames(best.artistRaw).any { Text.sameLetters(it, supplied) }
    }
}

internal fun catalogueAlternatives(parsed: ParseResult): List<MbReading> =
    (listOfNotNull(parsed.mirroredHypothesis()) + parsed.hypotheses.drop(1))
        .filter { it.artistRaw.isNotBlank() && it.titleRaw.isNotBlank() }
        .map { MbReading(Naming.credit(it.artistRaw), Naming.title(it.titleRaw)) }
        .distinct()

internal fun selfVersionArtist(input: TitleInput, parsed: ParseResult): String? {
    if (parsed.version != VersionType.REMIX && parsed.version != VersionType.EDIT &&
        parsed.version != VersionType.REWORK
    ) return null
    val uploader = input.uploader?.takeIf { it.isNotBlank() } ?: return null
    val maker = parsed.versionArtists.singleOrNull() ?: return null
    if (!Text.sameLetters(uploader, maker)) return null
    val typedArtist = parsed.hypotheses.firstOrNull()?.artistRaw.orEmpty()
    val publisher = input.publisherArtist.orEmpty()
    return uploader.takeIf {
        (typedArtist.isBlank() || Text.sameLetters(it, typedArtist)) &&
            (publisher.isBlank() || Text.sameLetters(it, publisher))
    }
}

/** A source match can replace the base title while preserving the upload's version credit. */
internal fun titleAfterVerdict(
    typed: String,
    baseTitle: String,
    hasVersion: Boolean,
    verdict: MbVerdict,
): String {
    if (!hasVersion || verdict.versionConfirmed) return verdict.title
    if (verdict.sourceOnly && typed.startsWith(baseTitle)) {
        return verdict.title + typed.removePrefix(baseTitle)
    }
    return typed
}

/** The parser alone: every title gets a reading, even if the reading is "leave it as uploaded". */
internal fun local(parsed: ParseResult, uploadedArtist: String): ScrobbleIdentity {
    val artist = parsed.artist?.takeIf { it.isNotBlank() } ?: uploadedArtist
    return named(ScrobbleIdentity(
        artist = artist.trim(),
        artistCredits = parsed.artistCredits.ifEmpty { Text.creditNames(artist) },
        title = parsed.title.trim(),
        source = if (parsed.artist.isNullOrBlank()) IdentitySource.RAW else parsed.source,
        version = parsed.version,
        versionArtists = parsed.versionArtists,
        finalVersionArtists = parsed.finalVersionArtists,
        confidence = if (parsed.artist.isNullOrBlank()) 1.0 else parsed.confidence,
        reasons = parsed.reasons,
    ))
}

/**
 * The identity as it goes out to a service: plain punctuation, one way of joining collaborations,
 * and no advertising in either field.
 *
 * A listener's own correction is left exactly as typed — a person who fixed a title meant it, and
 * rewriting their words would be the app arguing with the only witness that was there.
 *
 * @param account the uploader, whose own name may read like two acts and is one.
 */
internal fun named(identity: ScrobbleIdentity, account: String = ""): ScrobbleIdentity {
    if (identity.source == IdentitySource.OVERRIDE) return identity
    val artist = Naming.credit(identity.artist).ifEmpty { identity.artist }
    val title = Naming.title(identity.title).ifEmpty { identity.title }
    val credits = CompoundActs.joinAccount(Text.creditNames(artist), account)
    if (artist == identity.artist && title == identity.title && credits == identity.artistCredits) return identity
    return identity.copy(
        artist = artist,
        artistCredits = credits,
        title = title,
    )
}
