package app.norppa.data.scrobble

import android.content.Context
import app.norppa.BuildConfig
import app.norppa.data.local.LookupEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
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
 * Local rules run first: they resolve most of a real liked set and cost nothing. What they cannot place
 * is worth one MusicBrainz question, answered from a cache afterwards so a track is never looked up
 * twice. Everything unresolved ends up exactly as uploaded — this is gated by design, because a wrong
 * artist is worse than a messy one.
 */
@Singleton
class TrackNormalizer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: NorppaDb,
    private val musicBrainz: MusicBrainzClient,
) {

    @Volatile private var learned: ScrobbleModel? = null
    @Volatile private var bundled: ScrobbleModel? = null
    @Volatile private var samplesSinceBuild = 0
    private val building = Mutex()

    /** The likes changed, so the next scrobble learns from them again. */
    fun invalidate() {
        learned = null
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
        val model = model()
        val local = ScrobbleRules.normalize(track, model)
        if (local != null && !worthACatalogueCredit(local)) {
            log(track, local)
            return local
        }

        val cleaned = ScrobbleRules.cleanTitle(track.title, model)
        val guess = local?.artist ?: ScrobbleRules.artistGuess(track, model)
        // "Artist - Title" splits into the artist and the title, and catalogues only ever hold the
        // title: querying the whole string asks for a recording literally named "Dr. Dre - The Next
        // Episode", which nothing answers.
        val target = ScrobbleRules.splitArtist(cleaned)?.second ?: cleaned
        val isrc = (track.isrc ?: track.publisher_metadata?.isrc)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val key = keyFor(isrc, guess, target)

        when (val cached = cached(key)) {
            is Cached.Hit -> return cached.identity
            Cached.Miss -> return local ?: raw(track)
            Cached.Absent -> Unit
        }
        // Now-playing has no time to wait for a lookup, and a scrobble must not be held up by one
        // either: the upload's own answer goes out now and the lookup is cached for the next play.
        if (!allowNetwork) return local ?: raw(track)

        val found = lookUp(guess, target, isrc)
        remember(key, found)
        found?.let { log(track, it) }
        return found ?: local ?: raw(track)
    }

    /**
     * Publisher metadata that names several acts at once is a credit list the uploader typed, not a
     * name a catalogue holds: "DJ Distortion X Mc Raw X Bass D X King Matthew" scrobbles a recording
     * to a string no artist page answers to. Everything else the rules place is taken as final — a
     * lookup per play is not what a public one-request-per-second service is for.
     */
    private fun worthACatalogueCredit(local: ScrobbleIdentity): Boolean =
        local.source == IdentitySource.PUBLISHER && ScrobbleRules.isXSeparated(local.artist)

    private suspend fun lookUp(guess: String, target: String, isrc: String?): ScrobbleIdentity? {
        // An ISRC is an exact key: whatever MusicBrainz returns for it is the recording.
        if (isrc != null) {
            musicBrainz.byIsrc(isrc)?.let { match ->
                return ScrobbleIdentity(match.artist, match.title, IdentitySource.MUSICBRAINZ)
            }
        }
        // A credit list asks for its first act: the recording credited to that act is the one whose
        // other credits the overlap check below still has to match.
        val match = musicBrainz.search(ScrobbleRules.firstCreditName(guess), target) ?: return null
        if (match.score < MIN_SCORE) return null
        // A search hit is only trusted when the title comes back the way we cleaned it and the artist
        // is one we were already guessing at; otherwise it is a different recording of the same name.
        if (ScrobbleRules.fold(match.title) != ScrobbleRules.fold(target)) return null
        if (!ScrobbleRules.creditsOverlap(match.artist, guess)) return null
        return ScrobbleIdentity(match.artist, match.title, IdentitySource.MUSICBRAINZ)
    }

    private fun raw(track: Track) =
        ScrobbleIdentity(track.artist, track.title, IdentitySource.RAW)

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
            else -> Cached.Hit(ScrobbleIdentity(row.artist, row.title, IdentitySource.MUSICBRAINZ))
        }
    }

    private suspend fun remember(key: String, found: ScrobbleIdentity?) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        db.putLookup(
            LookupEntity(
                key = key,
                artist = found?.artist.orEmpty(),
                title = found?.title.orEmpty(),
                score = 0,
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
                "[${identity.source}]",
        )
    }

    private sealed interface Cached {
        data class Hit(val identity: ScrobbleIdentity) : Cached
        data object Miss : Cached
        data object Absent : Cached
    }

    private companion object {
        const val MIN_SCORE = 90
        const val HIT_TTL_MS = 90L * 24 * 60 * 60 * 1000
        const val MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000

        /** How much of the seen corpus the model learns from: thousands of rows are still a hot build. */
        const val CORPUS_SAMPLES = 4000

        /** New samples worth a rebuild of the model. */
        const val REBUILD_AFTER = 64

        /** The shipped model: mined from public tracks only, no user data in it. */
        const val BUNDLED_MODEL = "scrobble_model.json"
    }
}
