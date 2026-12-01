package app.norppa.data.scrobble

import android.content.Context
import app.norppa.BuildConfig
import app.norppa.data.local.FixEntity
import app.norppa.data.local.LookupEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.ScrobbleWeights
import app.norppa.data.scrobble.parse.TitleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    @Volatile private var learned: ScrobbleModel? = null
    @Volatile private var bundled: ScrobbleModel? = null
    @Volatile private var parser: TitleParser? = null
    @Volatile private var samplesSinceBuild = 0
    private val building = Mutex()

    /** The likes changed, so the next scrobble learns from them again. */
    fun invalidate() {
        learned = null
        parser = null
        samplesSinceBuild = 0
    }

    /**
     * [count] more tracks were seen — a mix opened, a station extended, the feed refreshed — so the
     * corpus grew. Rebuilding is a walk over thousands of rows, so it waits until enough has piled up
     * to be worth it: the model is only ever needed at the next scrobble anyway.
     */
    fun observe(count: Int) {
        if (learned == null) return
        samplesSinceBuild += count
        if (samplesSinceBuild >= REBUILD_AFTER) invalidate()
    }

    suspend fun normalize(track: Track, allowNetwork: Boolean): ScrobbleIdentity {
        // A listener's own answer is the answer, and it outranks the parser, the catalogue and the
        // cache alike: it was typed by a person who could hear the track.
        fixed(track.id)?.let { fix ->
            return ScrobbleIdentity(
                artist = fix.artist,
                title = fix.title,
                source = IdentitySource.OVERRIDE,
                confidence = 1.0,
                reasons = listOf("corrected in the player"),
            )
        }
        val uploadedArtist = track.publisher_metadata?.artist?.takeIf { it.isNotBlank() } ?: track.artist
        val input = TitleInput(
            title = track.title,
            uploader = track.artist,
            publisherArtist = track.publisher_metadata?.artist,
            album = track.publisher_metadata?.album_title,
            genre = track.genre,
        )
        val local = local(input, uploadedArtist)
        val isrc = (track.isrc ?: track.publisher_metadata?.isrc)?.trim()?.takeIf { it.isNotEmpty() }
        val key = keyFor(isrc, local.artist, local.title)
        when (val cached = cached(key)) {
            is Cached.Hit -> return cached.identity
            Cached.Miss -> return local
            Cached.Absent -> Unit
        }
        // Now-playing has no time to wait for a lookup, and a confident reading needs no help.
        if (!allowNetwork || local.confidence >= CONFIDENT_ENOUGH) return local

        val found = dialogue(input, local, isrc)
        remember(key, found)
        found?.let { log(track, it) }
        return found ?: local
    }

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
        val input = TitleInput(
            title = track.title,
            uploader = track.artist,
            publisherArtist = track.publisher_metadata?.artist,
            album = track.publisher_metadata?.album_title,
            genre = track.genre,
        )
        // A correction outranks everything, so there is nothing left to reason about.
        fixed(track.id)?.let { fix -> return traceOfFix(fix) }
        val parser = parser()
        val hypotheses = parser.analyse(input)
        if (hypotheses.isEmpty()) return null
        val parsed = parser.parse(input)
        val best = hypotheses.first()
        val isrc = (track.isrc ?: track.publisher_metadata?.isrc)?.trim()?.takeIf { it.isNotEmpty() }
        val local = local(input, track.publisher_metadata?.artist ?: track.artist)
        val cachedHit = cached(keyFor(isrc, local.artist, local.title)) as? Cached.Hit

        // Every weight the winning reading was scored on, heaviest first. The sheet has room: a person
        // who doubts the answer is exactly the person who wants to see all of the argument.
        val evidence = best.features.entries
            .sortedByDescending { kotlin.math.abs(it.value) }
            .map { (name, value) -> TraceRow(label = evidenceLabel(name), detail = evidenceDetail(name), weight = value) }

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
                headline = "MusicBrainz named this earlier",
                rows = listOf(TraceRow("recording", "${cachedHit.identity.artist} — ${cachedHit.identity.title}", 1.0)),
            )
        }
        return ScrobbleTrace(
            confidence = if (parsed.artist.isNullOrBlank()) 1.0 else parsed.confidence,
            decidedBy = if (cachedHit != null) ScrobbleTrace.TRACE_BRAINZ else ScrobbleTrace.TRACE_SEAL,
            version = parsed.version?.canonical,
            versionArtists = parsed.versionArtists,
            stages = stages,
            rejected = hypotheses.drop(1).filter { it.artistRaw.isNotBlank() }.take(3).map {
                TraceReading(it.artistRaw, it.titleRaw, it.score)
            },
            // Thin and unfiled: the catalogue is worth one bounded conversation.
            wantsCatalogue = cachedHit == null && parsed.confidence < CONFIDENT_ENOUGH,
        )
    }

    /** The reasoning when the answer was typed by the listener: short, because there is nothing to weigh. */
    private fun traceOfFix(fix: FixEntity) = ScrobbleTrace(
        confidence = 1.0,
        decidedBy = ScrobbleTrace.TRACE_LISTENER,
        stages = listOf(
            TraceStage(
                stage = ScrobbleTrace.TRACE_LISTENER,
                headline = "You corrected this track",
                rows = listOf(TraceRow("artist", fix.artist, 1.0), TraceRow("title", fix.title, 1.0)),
            ),
        ),
        corrected = true,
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
        "titleIsBareNumber" -> "the song side is only a number"
        "nameCasing" -> "ordinary name casing"
        else -> name
    }

    private fun evidenceDetail(name: String): String = when {
        name.startsWith("known") -> "recognised"
        name == "publisherCredit" || name == "publisherEchoesUploader" -> "matches"
        name == "uploaderEqual" -> "matches exactly"
        else -> "counts"
    }

    /** The parser alone: every title gets a reading, even if the reading is "leave it as uploaded". */
    private suspend fun local(input: TitleInput, uploadedArtist: String): ScrobbleIdentity {
        val parsed = parser().parse(input)
        val artist = parsed.artist?.takeIf { it.isNotBlank() } ?: uploadedArtist
        return ScrobbleIdentity(
            artist = artist.trim(),
            title = parsed.title.trim(),
            source = if (parsed.artist.isNullOrBlank()) IdentitySource.RAW else parsed.source,
            version = parsed.version,
            versionArtists = parsed.versionArtists,
            confidence = if (parsed.artist.isNullOrBlank()) 1.0 else parsed.confidence,
            reasons = parsed.reasons,
        )
    }

    /**
     * The bounded MusicBrainz dialogue.
     *
     * One reading of the title is already in hand, so the questions are asked in the order that
     * settles identity fastest: an exact ISRC, then the artist the parser named, then the song title
     * alone, then the title as the uploader spelled it. MusicBrainz wins on identity; the version
     * credit the uploader typed stays in the title, because a catalogue usually holds no edit at all.
     */
    private suspend fun dialogue(
        input: TitleInput,
        local: ScrobbleIdentity,
        isrc: String?,
    ): ScrobbleIdentity? {
        val talk = MusicBrainzDialogue(musicBrainz)
        val baseTitle = local.title.substringBefore(" (").trim()
        val verdict = talk.resolve(
            isrc = isrc,
            artist = local.artist,
            title = local.title,
            baseTitle = baseTitle,
            uploadTitle = input.title,
            publisherArtist = input.publisherArtist,
            versionArtists = local.versionArtists,
        ) ?: return null
        // MusicBrainz wins on who the act is. The version credit the uploader typed stays in the title:
        // a catalogue usually holds no edit at all, and dropping it would lose what the audio is.
        val title = if (local.version != null) local.title else verdict.title
        return ScrobbleIdentity(
            artist = verdict.artist,
            title = title,
            source = IdentitySource.MUSICBRAINZ,
            version = local.version,
            versionArtists = local.versionArtists,
            confidence = verdict.confidence,
            reasons = local.reasons + verdict.reasons,
        )
    }

    private suspend fun parser(): TitleParser {
        parser?.let { return it }
        return building.withLock {
            parser ?: TitleParser(model(), ScrobbleWeights.of(model().weights)).also { parser = it }
        }
    }

    private suspend fun model(): ScrobbleModel {
        learned?.let { return it }
        return building.withLock {
            learned ?: buildModel().also { learned = it }
        }
    }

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
                    title = row.title,
                    source = IdentitySource.MUSICBRAINZ,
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

    private sealed interface Cached {
        data class Hit(val identity: ScrobbleIdentity) : Cached
        data object Miss : Cached
        data object Absent : Cached
    }

    companion object {
        /** Above this the reading stands, and no request is spent on it. */
        const val CONFIDENT_ENOUGH = 0.82

        private const val HIT_TTL_MS = 90L * 24 * 60 * 60 * 1000
        private const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000

        /** How much of the seen corpus the model learns from: thousands of rows are still a hot build. */
        private const val CORPUS_SAMPLES = 4000

        /** New samples worth a rebuild of the model. */
        private const val REBUILD_AFTER = 64

        /** The shipped model: mined from public tracks only, no user data in it. */
        private const val BUNDLED_MODEL = "scrobble_model.json"
    }
}
