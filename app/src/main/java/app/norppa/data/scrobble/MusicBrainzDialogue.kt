package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.SpanScanner
import app.norppa.data.scrobble.parse.Text
import app.norppa.data.scrobble.parse.VersionReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** What the catalogue settled, and why. */
data class MbVerdict(
    val artist: String,
    val title: String,
    val confidence: Double,
    val reasons: List<String>,
    /** The ID for the recording that played, when the evidence identifies it. */
    val mbid: String? = null,
    /** The acts on the recording's credit, by MBID: what lets a service split a credit list. */
    val artistMbids: List<String> = emptyList(),
    /**
     * The catalogue holds *this very* act and song — the names it returned are the ones that were
     * asked for, down to punctuation and case. Its spelling is then the canonical one, not a guess,
     * which is what lets the scrobble take its formatting as it is.
     */
    val exact: Boolean = false,
    /**
     * The answer only respelled what was asked about: once the name is folded — case, spaces,
     * punctuation and credit separators flattened — it is the same act, spelled the catalogue's way
     * ("Maker A" filed as "MakerA"). Nothing about which act it is was decided, so this is not
     * an identification; but a difference that changes no letters is also not a guess, which is why
     * it rides at high confidence and may be remembered.
     */
    val foldEqual: Boolean = false,
    /** The catalogue found the song behind a version. Only its song metadata can be used. */
    val sourceOnly: Boolean = false,
    /** The catalogue confirmed the uploaded version, possibly with its credit in a comment. */
    val versionConfirmed: Boolean = false,
    /** Where the identified recording was released, until [MusicBrainzDialogue.resolve] picks the album. */
    val releases: List<MbReleaseInfo> = emptyList(),
    /**
     * The album of the identified recording, when there is no doubt about it. Only ever set together with
     * [mbid]: release data rides the same identification, so a wrong recording can never donate its album.
     */
    val releaseMbid: String? = null,
    val releaseTitle: String? = null,
)

/** One reading of the upload: which act it credits, and what song it leaves behind. */
data class MbReading(val artist: String, val title: String)

/**
 * The MusicBrainz half of smart scrobbling: a conversation with a budget.
 *
 * The ISRC and the full version are checked first. Artist/title searches can then identify the
 * source song behind an upload or resolve an ambiguous credit. Artist searches resolve spelling.
 * A failed request makes the lookup inconclusive so the next play can try again.
 */
class MusicBrainzDialogue(
    private val catalogue: MbCatalogue,
    private val maxRequests: Int = 10,
    /**
     * Long enough for the four questions a dash split needs — one per orientation, plus the version
     * check either can ask for. Measured against the live catalogue on "Samba De Janeiro - Bellini
     * (NØRA HARD EDIT)": four questions took 17 s, at one gated request per second and 1–7 s per
     * answer, and a 12 s budget cancelled the conversation after the answer had arrived. The service
     * also refuses every other request for seconds at a time while it is busy, which is what the rest
     * of the allowance is for.
     */
    private val deadlineMs: Long = 30_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    private var asked = 0

    /**
     * A question this conversation wanted to ask and could not: the budget refused it, the deadline
     * passed, or the request never came back.
     *
     * It matters because "no verdict" and "no such recording" are not the same sentence, and only the
     * second is worth remembering — see [concluded].
     */
    private var inconclusive = false

    /**
     * Whether the conversation actually finished its questions and heard every answer.
     *
     * A caller may remember a *miss* only when this is true. A service that was down, or a budget that
     * ran out before the question that would have answered, says nothing at all about whether the
     * catalogue holds the recording, and caching it as "nothing there" is what kept a track filed under
     * the uploader's own words for a week after one dropped connection.
     */
    var concluded = false
        private set

    /** Null until the first question, so a clock that starts at zero is not mistaken for "unset". */
    private var startedAt: Long? = null

    /**
     * Every answer the catalogue gave about how a name is spelled, by folded name.
     *
     * A credit repeats its acts — inside one upload's credit list, and across the questions this
     * conversation asks — and the same name is never worth two requests to a public catalogue.
     */
    private val spellings = mutableMapOf<String, MbArtistName?>()

    private fun canAsk(): Boolean {
        val now = clock()
        val start = startedAt ?: now.also { startedAt = it }
        if (asked >= maxRequests) return false
        return now - start < deadlineMs
    }

    /** How much of the time budget is left, for a question that is worth asking only if it fits. */
    private fun msLeft(): Long {
        val start = startedAt ?: return deadlineMs
        return deadlineMs - (clock() - start)
    }

    /**
     * Whether a question may still be asked. A refusal is not an answer, so the conversation is no
     * longer one that concluded anything — and a caller that remembers it as "nothing there" would be
     * remembering the budget rather than the catalogue.
     */
    private fun askable(): Boolean {
        if (canAsk()) return true
        inconclusive = true
        return false
    }

    /**
     * One question, and its answer when there was one.
     *
     * Nothing here throws: a request that failed is one turn fewer, and the conversation marks itself
     * inconclusive instead, so its silence is not mistaken for a negative answer.
     */
    private suspend fun <T> ask(block: suspend () -> T?): T? {
        if (!askable()) return null
        asked++
        return try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Throwable) {
            inconclusive = true
            null
        }
    }

    /**
     * How the catalogue spells a name, and the act's MBID when it returned one, or null when it does
     * not know it.
     *
     * A question the budget refused is not an answer, so it is not remembered: the caller can try the
     * same name again and be refused again, rather than be told the catalogue has never heard of it.
     */
    private suspend fun spelling(name: String): MbArtistName? {
        val key = Text.fold(name)
        if (key.isEmpty()) return null
        if (spellings.containsKey(key)) return spellings[key]
        if (!askable()) return null
        val answer = ask { catalogue.artistNamed(name) }
        spellings[key] = answer
        return answer
    }

    /**
     * What the upload will be scrobbled as: the conversation below, and then the spelling of the
     * credit it settled on.
     *
     * A verdict that came from a recording already carries the catalogue's own credit line, so the
     * spelling has work to do only when the conversation settled nothing: the credit the uploader typed
     * is then what goes out, and it is written the way uploaders write — "KASAI HARCORES" for the act
     * the catalogue files as 葛西ハーコーズ, "Electonikz" for "Electronikz". Respelling is not an
     * identification, so [MbVerdict.confidence] says as much and the reasons name the acts that moved.
     *
     * @param artist the act the parser settled on
     * @param title the song, cleaned and with its version credit attached
     * @param baseTitle the song without the version credit, which is what a catalogue holds
     * @param uploadTitle what the uploader typed, uncleaned
     * @param version the type of the version the audio is, when the title named one
     * @param alternatives the readings the parser weighed and rejected, best first
     * @param swapSuspected whether the parser's own reading may be the two halves the wrong way round,
     *   which is what buys the orientation question at step 9. Nothing else does: the question is
     *   worth two requests only when the local reading is already known to be a coin toss.
     * @param namedNobody whether the title named no act at all, so [artist] is only what the upload was
     *   signed with. The song-alone question is then the first one asked, because a recording credited
     *   to an account nobody claims to be is not a reading of anything.
     */
    suspend fun resolve(
        isrc: String?,
        artist: String,
        title: String,
        baseTitle: String,
        uploadTitle: String,
        publisherArtist: String?,
        versionArtists: List<String>,
        version: String? = null,
        alternatives: List<MbReading> = emptyList(),
        durationMs: Long = 0L,
        swapSuspected: Boolean = false,
        spellingOnly: Boolean = false,
        namedNobody: Boolean = false,
        typedArtist: String = "",
        selfVersionArtist: String? = null,
        wantsAlbum: Boolean = false,
    ): MbVerdict? {
        val settled = withTimeoutOrNull(deadlineMs) {
            val verdict = if (spellingOnly) {
                spell(artist, title)
            } else {
                settle(
                    isrc, artist, title, baseTitle, uploadTitle, publisherArtist, versionArtists, version,
                    alternatives, durationMs, swapSuspected, namedNobody, typedArtist, selfVersionArtist,
                ) ?: spell(artist, title)
            }
            concluded = !inconclusive
            verdict
        }
        return if (settled != null && wantsAlbum) withAlbum(settled) else settled
    }

    /**
     * The verdict with the album its recording is on. It is asked for after everything else and may fail
     * without taking the verdict along: a scrobble without an album is still right.
     */
    private suspend fun withAlbum(verdict: MbVerdict): MbVerdict {
        val recording = verdict.mbid ?: return verdict
        val releases = verdict.releases.ifEmpty {
            try {
                withTimeoutOrNull(ALBUM_QUESTION_MS) { catalogue.releasesOf(recording) }.orEmpty()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                emptyList()
            }
        }
        val album = albumFor(verdict.artist, releases) ?: return verdict
        return verdict.copy(releaseMbid = album.mbid, releaseTitle = album.title)
    }

    /** The catalogue's spelling of the credit, and nothing else. */
    private suspend fun spell(artist: String, title: String): MbVerdict? {
        val canonical = canonicalCredit(artist) ?: return null
        return MbVerdict(
            artist = canonical.credit,
            title = title,
            confidence = if (canonical.foldEqual) FOLD_EQUAL_CONFIDENCE else SPELLING_CONFIDENCE,
            reasons = canonical.reasons,
            // The acts' MBIDs are worth sending even when no recording was settled: a multi-act
            // credit is exactly what a service needs ids for.
            artistMbids = canonical.mbids,
            foldEqual = canonical.foldEqual,
        )
    }

    /** The conversation itself: every question whose answer can settle which recording is playing. */
    private suspend fun settle(
        isrc: String?,
        artist: String,
        title: String,
        baseTitle: String,
        uploadTitle: String,
        publisherArtist: String?,
        versionArtists: List<String>,
        version: String? = null,
        alternatives: List<MbReading> = emptyList(),
        durationMs: Long = 0L,
        swapSuspected: Boolean = false,
        namedNobody: Boolean = false,
        typedArtist: String = "",
        selfVersionArtist: String? = null,
    ): MbVerdict? {
        val reasons = mutableListOf<String>()

        val our = MbReading(if (namedNobody) "" else artist, baseTitle)
        val readings = (listOf(our) + alternatives)
            .filter { it.artist.isNotBlank() && it.title.isNotBlank() }
            .distinctBy { Text.fold(it.artist) + "|" + Text.fold(it.title) }
            .take(ALTERNATIVES + 1)

        fun ranked(
            candidate: MbTrack,
            reading: MbReading,
            prior: Double = 0.0,
            allowReorderedCredit: Boolean = false,
        ): Ranked? {
            val sameVersion = version != null && matchesVersion(candidate, reading.title, baseTitle, title)
            if (!sameVersion && Text.fold(candidate.title) != Text.fold(reading.title)) return null
            val creditMatches = sameArtistCredit(candidate.artist, reading.artist, allowReorderedCredit) ||
                (reading == our && publisherArtist != null && sameArtistCredit(candidate.artist, publisherArtist))
            if (reading.artist.isNotBlank() && !creditMatches) return null
            if (version == null && !compatibleDuration(candidate, durationMs)) return null
            // A different edit of the same song can't supply the source artist or the upload's ID.
            if (version != null && !sameVersion && !isSourceRecording(candidate, reading.title)) return null
            if (sameVersion && !compatibleDuration(candidate, durationMs)) return null
            val comparableDuration = if (version == null || sameVersion) durationMs else 0L
            return Ranked(
                candidate,
                reading,
                rank(candidate, reading, publisherArtist, versionArtists, version, comparableDuration) - prior,
            )
        }

        fun verdict(best: Ranked, candidates: List<Ranked>, fallbackConfidence: Double): MbVerdict =
            recordingVerdict(best, candidates, title, baseTitle, version, durationMs, reasons, fallbackConfidence)

        val isrcHits = isrc?.let { code -> ask { catalogue.byIsrc(code) } }.orEmpty()
            .filter { usable(it, uploadTitle) }
        if (isrcHits.isNotEmpty()) {
            val matches = isrcHits.filter { candidate ->
                compatibleDuration(candidate, durationMs) && (if (version == null) {
                    isrcHits.size == 1 || Text.fold(candidate.title) == Text.fold(baseTitle)
                } else {
                    matchesVersion(candidate, baseTitle, baseTitle, title)
                })
            }
            val hit = matches.singleOrNull()
            if (hit != null) {
                reasons += "ISRC $isrc identifies ${hit.artist} — ${hit.title}"
                val identified = hit.mbid.takeIf { it.isNotBlank() }
                return MbVerdict(
                    artist = hit.artist,
                    title = if (version != null) withVersionTitle(hit, baseTitle, baseTitle, title) else hit.title,
                    confidence = 0.98,
                    reasons = reasons,
                    mbid = identified,
                    artistMbids = hit.artistMbids,
                    versionConfirmed = version != null,
                    releases = hit.releases,
                )
            }
        }

        // Look for the uploaded version before accepting a match for the song it was made from.
        val suffix = title.removePrefix(baseTitle).takeIf { it != title && it.isNotBlank() }
        suspend fun findVersion(reading: MbReading): MbVerdict? {
            if (version == null || suffix == null) return null
            val comment = suffix.trim().removeSurrounding("(", ")")
            val versionTitle = reading.title + suffix
            val versionQuery = "recording:\"${versionTitle.escape()}\" OR " +
                "(recording:\"${reading.title.escape()}\" AND comment:\"${comment.escape()}\")"
            val versioned = search(versionQuery, 8, uploadTitle).orEmpty()
                .filter { matchesVersion(it, reading.title, baseTitle, title) }
                .mapNotNull { ranked(it, reading) }
                .sortedByDescending { it.score }
            val best = decisive(versioned, ACCEPT) ?: return null
            reasons += "MusicBrainz has this version as ${best.candidate.artist} — ${best.candidate.title}"
            return verdict(best, versioned, 0.86)
        }

        /**
         * [findVersion] for a reading that already fit, which may therefore be declined.
         *
         * The question costs a gated request and however long the search server takes, so it is asked
         * only while the conversation can still wait for it, and never in a way that can cancel the
         * verdict it was meant to refine.
         */
        suspend fun affordableVersion(reading: MbReading): MbVerdict? {
            if (version == null || suffix == null) return null
            val left = msLeft()
            if (left < VERSION_QUESTION_MS) {
                reasons += "the version was not checked: the budget was spent on the act and the song"
                return null
            }
            return withTimeoutOrNull(left - VERSION_QUESTION_MARGIN_MS) { findVersion(reading) }
        }
        findVersion(our)?.let { return it }
        if (selfVersionArtist != null) {
            findSelfPublishedVersion(baseTitle, selfVersionArtist, durationMs, uploadTitle)?.let { return it }
        }
        if (version != null && suffix != null) {
            val sourceByIsrc = isrcHits.filter { isSourceRecording(it, baseTitle) }
                .mapNotNull { ranked(it, our) }
                .sortedByDescending { it.score }
            decisive(sourceByIsrc, ACCEPT)?.let { best ->
                return verdict(best, sourceByIsrc, 0.84)
            }
        }

        // Test the possible artist/title orientations with the catalogue.
        val credited = readings.flatMap { reading ->
            search(query(reading.artist, reading.title), 5, uploadTitle).orEmpty().mapNotNull {
                ranked(it, reading, if (reading == our) 0.0 else ALTERNATIVE_PRIOR)
            }
        }.sortedByDescending { it.score }
        decisive(credited, ACCEPT)?.let { best ->
            val fromOurs = best.reading == our
            reasons += "musicbrainz: ${best.candidate.artist} — ${best.candidate.title}"
            if (!fromOurs) {
                reasons += "the catalogue agrees with the reading we rejected: " +
                    "'${best.reading.artist}' is the act, not '${artist.take(28)}'"
                if (!matchesVersion(best.candidate, best.reading.title, baseTitle, title)) {
                    // A version this reading does not already carry is worth one more question only
                    // while there is time for one. The answer above is the answer: asking anyway and
                    // letting the deadline land mid-request threw it away, and the upload then went
                    // out with the reading the catalogue had just overruled.
                    affordableVersion(best.reading)?.let { return it }
                }
            }
            return verdict(best, credited, if (fromOurs) 0.84 else 0.74)
        }

        // A title-only match needs separation from other plausible artists with the same song name.
        val held = readings.ifEmpty { listOf(our) }
        val byTitle = search("recording:\"${baseTitle.escape()}\"", 12, uploadTitle).orEmpty()
            .mapNotNull { candidate -> held.mapNotNull { ranked(candidate, it) }.maxByOrNull { it.score } }
            .sortedByDescending { it.score }
        decisive(byTitle, ACCEPT)?.let { best ->
            reasons += "the song alone finds ${best.candidate.artist} — ${best.candidate.title}"
            return verdict(best, byTitle, 0.8)
        }

        val known = spelling(artist)
        if (known != null && (known.exact || sameArtistCredit(known.name, artist))) {
            val canonical = known.name
            reasons += "musicbrainz knows the act as \"$canonical\""
            val raw = search("recording:\"${uploadTitle.escape()}\"", 5, uploadTitle).orEmpty()
                .mapNotNull { ranked(it, our) }
                .sortedByDescending { it.score }
            decisive(raw, WEAK)?.let { best ->
                reasons += "the upload's own spelling finds ${best.candidate.artist} — ${best.candidate.title}"
                return verdict(best, raw, 0.72)
            }
        }

        // A title typed with "X" may be indexed under just its first credit.
        val typed = typedArtist.ifBlank { artist }
        val first = ScrobbleRules.firstCreditName(artist)
        if (ScrobbleRules.isXSeparated(typed) && first.isNotBlank()) {
            val firstCredit = MbReading(first, baseTitle)
            val hits = search(query(first, baseTitle), 3, uploadTitle).orEmpty()
                .mapNotNull { candidate ->
                    ranked(candidate, our, allowReorderedCredit = true)
                        ?: ranked(candidate, firstCredit)?.copy(reading = our)
                }
                .sortedByDescending { it.score }
            decisive(hits, WEAK)?.let { best ->
                reasons += "the first credit alone finds ${best.candidate.artist} — ${best.candidate.title}"
                return verdict(best, hits, 0.76)
            }
        }

        if (swapSuspected) {
            swap(artist, baseTitle, title, publisherArtist, versionArtists, version, durationMs, reasons)
                ?.let { return it }
        }
        return null
    }

    /**
     * A producer can release their upload under a shorter title and put the featured acts in the
     * structured artist credit. Check the lead act, the full guest credit, and the upload's length.
     */
    private suspend fun findSelfPublishedVersion(
        baseTitle: String,
        uploader: String,
        durationMs: Long,
        uploadTitle: String,
    ): MbVerdict? {
        if (durationMs <= 0) return null
        val group = SpanScanner.scan(baseTitle).lastOrNull()?.takeIf { it.isGroup } ?: return null
        val guestMarker = FEATURE_PREFIX.find(group.inner.trim()) ?: return null
        val guests = group.inner.trim().substring(guestMarker.range.last + 1)
        val song = Text.stripInvisible(baseTitle).substring(0, group.start).trim()
        if (song.isEmpty() || guests.isBlank()) return null

        val names = askedSpellings(uploader).joinToString(" OR ") { "artistname:\"${it.escape()}\"" }
        val hits = search("recording:\"${song.escape()}\" AND ($names)", 12, uploadTitle).orEmpty()
        val matches = hits.filter { candidate ->
            val marker = FEATURE_CREDIT.find(candidate.artist) ?: return@filter false
            candidate.mbid.isNotBlank() &&
                Text.sameLetters(candidate.artist.substring(0, marker.range.first), uploader) &&
                Text.sameLetters(candidate.artist.substring(marker.range.last + 1), guests) &&
                Text.fold(candidate.title) == Text.fold(song) &&
                VersionReader.read(candidate.comment).isEmpty() &&
                candidate.lengthMs > 0 && kotlin.math.abs(candidate.lengthMs - durationMs) <= RELEASE_DURATION_MS
        }.distinctBy { it.mbid }
        val hit = matches.singleOrNull() ?: return null
        val identified = hit.mbid.takeIf { it.isNotBlank() }
        return MbVerdict(
            artist = hit.artist,
            title = hit.title,
            confidence = EXACT_CONFIDENCE,
            reasons = listOf("MusicBrainz confirms the released version by its artist, guests and duration"),
            mbid = identified,
            artistMbids = hit.artistMbids,
            versionConfirmed = true,
            releases = hit.releases,
        )
    }

    /**
     * An upload that reads "Song - Act" is read as act "Song" and song "Act": the dash convention the
     * parser learned is only a convention. Two questions settle it, and both have to hold — a
     * self-titled song is a real thing, and turning one around would be worse than leaving it:
     *
     *  - the side we called the act is a name the catalogue has never heard of, and
     *  - the side we kept as the song *is* one, exactly, and not merely something the search engine
     *    scored highly.
     *
     * With the orientation settled the flipped reading is asked about as a recording, and only a fit
     * against it is accepted: a name is evidence about a name, not about the song that goes with it.
     */
    private suspend fun swap(
        artist: String,
        baseTitle: String,
        title: String,
        publisherArtist: String?,
        versionArtists: List<String>,
        version: String?,
        durationMs: Long,
        reasons: MutableList<String>,
    ): MbVerdict? {
        val songSide = baseTitle.trim()
        val actSide = artist.trim()
        if (songSide.isEmpty() || actSide.isEmpty()) return null
        if (Text.fold(songSide) == Text.fold(actSide)) return null
        if (spelling(actSide) != null) return null
        val known = spelling(songSide)?.takeIf { it.exact } ?: return null
        val flipped = MbReading(known.name, actSide)
        val candidates = search(query(flipped.artist, flipped.title), 5, title).orEmpty()
            .mapNotNull { candidate ->
                val sameVersion = version != null && matchesVersion(candidate, flipped.title, baseTitle, title)
                if (!sameArtistCredit(candidate.artist, flipped.artist) ||
                    (!sameVersion && Text.fold(candidate.title) != Text.fold(flipped.title))
                ) return@mapNotNull null
                if ((version != null && !sameVersion && !isSourceRecording(candidate, flipped.title)) ||
                    ((version == null || sameVersion) && !compatibleDuration(candidate, durationMs))
                ) {
                    return@mapNotNull null
                }
                val duration = if (version == null || sameVersion) durationMs else 0L
                Ranked(candidate, flipped, rank(candidate, flipped, publisherArtist, versionArtists, version, duration))
            }
            .sortedByDescending { it.score }
        val best = decisive(candidates, ACCEPT) ?: return null
        reasons += "the artist and the title are the wrong way round: \"${known.name}\" is the act, " +
            "\"$actSide\" is the song"
        return recordingVerdict(best, candidates, title, baseTitle, version, durationMs, reasons, 0.72)
    }

    /**
     * The candidates one question came back with, minus the ones that cannot be this upload.
     *
     * A catalogue files karaoke, tribute and "in the style of" recordings as recordings of the same
     * song, and it files cast and orchestra versions beside the original. Filing a play against one of
     * those is worse than filing it against the uploader's own words, so they are dropped here unless
     * the upload itself says what it is.
     */
    private suspend fun search(query: String, limit: Int, uploadTitle: String): List<MbTrack>? =
        ask { catalogue.searchRecordings(query, limit) }
            ?.filter { usable(it, uploadTitle) }

    /** Whether a candidate can be the recording that is playing. */
    private fun usable(candidate: MbTrack, uploadTitle: String): Boolean {
        if (candidate.artist.isBlank() || candidate.title.isBlank()) return false
        // Special-purpose artists are not acts: a scrobble filed against one lands nowhere.
        if (SPECIAL_ACT.matches(candidate.artist.trim())) return false
        // A karaoke or tribute release is the same song by someone else. The upload has to have said
        // so for it to be the right answer.
        val text = Text.fold(candidate.title + " " + candidate.comment)
        val upload = Text.fold(uploadTitle)
        val impostor = IMPOSTOR_WORDS.any { it in text && it !in upload }
        return !impostor
    }

    private data class Ranked(val candidate: MbTrack, val reading: MbReading, val score: Double)

    private fun decisive(ranked: List<Ranked>, minimum: Double): Ranked? {
        val best = ranked.firstOrNull()?.takeIf { it.score >= minimum } ?: return null
        val credit = Text.fold(best.candidate.artist)
        val rival = ranked.firstOrNull {
            it.candidate != best.candidate && (it.reading != best.reading || Text.fold(it.candidate.artist) != credit)
        }
        return best.takeIf { rival == null || best.score - rival.score >= MARGIN }
    }

    private fun recordingVerdict(
        best: Ranked,
        candidates: List<Ranked>,
        title: String,
        baseTitle: String,
        version: String?,
        durationMs: Long,
        reasons: MutableList<String>,
        fallbackConfidence: Double,
    ): MbVerdict {
        val (candidate, reading, score) = best
        val sameVersion = version != null && matchesVersion(candidate, reading.title, baseTitle, title)
        val sourceOnly = version != null && !sameVersion
        val sameCredit = sameArtistCredit(candidate.artist, reading.artist)
        val sameTitle = Text.fold(candidate.title) == Text.fold(reading.title) ||
            Text.fold(candidate.title) == Text.fold(title)
        val unmarkedRecording = version == null && VersionReader.read(candidate.comment).isEmpty()
        val exact = sameCredit && Text.fold(candidate.artist) == Text.fold(reading.artist) &&
            (sameVersion || (sameTitle && unmarkedRecording))
        val competingRecording = candidates.any {
            it.candidate != candidate && it.candidate.mbid != candidate.mbid && score - it.score < MARGIN
        }
        /**
         * An MBID is sent to services that give a submitted id top precedence over their own
         * mapper, so it may only go out when the *names* identify the recording — the artist credit
         * and the title (or the version) agree. Duration agreement alone used to satisfy this, and
         * a wrong recording can agree on duration by accident: one bad id poisons the listener's
         * stats permanently, so the weak paths are gone. An ISRC match identifies on its own and
         * never comes through here.
         */
        val identified = if (version == null) {
            sameTitle && unmarkedRecording && sameCredit
        } else {
            sameVersion && sameCredit
        }
        val mbid = candidate.mbid.takeIf {
            it.isNotBlank() && identified && !competingRecording && compatibleDuration(candidate, durationMs)
        }
        if (exact && mbid != null) reasons += "MusicBrainz confirms the recording"
        else if (exact) reasons += "MusicBrainz agrees on the track and artist names"
        if (sourceOnly) reasons += "MusicBrainz found the source song"
        return MbVerdict(
            artist = candidate.artist,
            title = if (sameVersion) withVersionTitle(candidate, reading.title, baseTitle, title) else candidate.title,
            confidence = if (exact) EXACT_CONFIDENCE else confidenceOf(score, fallbackConfidence),
            reasons = reasons,
            mbid = mbid,
            artistMbids = candidate.artistMbids,
            exact = exact,
            sourceOnly = sourceOnly,
            versionConfirmed = sameVersion,
            releases = candidate.releases,
        )
    }

    private fun matchesVersion(candidate: MbTrack, song: String, baseTitle: String, title: String): Boolean {
        val suffix = title.removePrefix(baseTitle)
        if (suffix == title || suffix.isBlank()) return false
        val expected = Text.fold(song + suffix)
        return Text.fold(candidate.title) == expected ||
            (Text.fold(candidate.title) == Text.fold(song) &&
                Text.fold(VersionReader.read(candidate.comment).joinToString(" ") { it.canonical() }) == Text.fold(suffix))
    }

    private fun withVersionTitle(candidate: MbTrack, song: String, baseTitle: String, title: String): String =
        if (Text.fold(candidate.title) == Text.fold(song)) candidate.title + title.removePrefix(baseTitle)
        else candidate.title

    private fun isSourceRecording(candidate: MbTrack, baseTitle: String): Boolean =
        Text.fold(candidate.title) == Text.fold(baseTitle) && VersionReader.read(candidate.comment).isEmpty()

    private fun compatibleDuration(candidate: MbTrack, durationMs: Long): Boolean =
        durationMs <= 0 || candidate.lengthMs <= 0 ||
            kotlin.math.abs(candidate.lengthMs - durationMs) < DURATION_CONTRADICTS_MS

    /** A credit rewritten the catalogue's way, with one reason per act that changed, and the acts' MBIDs. */
    private data class Canonical(
        val credit: String,
        val reasons: List<String>,
        /** The MBIDs of the acts the catalogue named, in credit order, for the acts it answered. */
        val mbids: List<String> = emptyList(),
        /** Whether every act that moved only moved in its case, spacing or punctuation. */
        val foldEqual: Boolean = false,
    )

    /**
     * The credit with each act spelled the way the catalogue files it, or null when every act is
     * already spelled that way or no act could be asked about.
     *
     * One act at a time, because that is the shape of the question a catalogue can answer. A credit
     * that names a single act was already asked about at step 5 and is answered from what it said; a
     * list is asked act by act, and asked for only while the conversation has a request left — the
     * budget belongs to identity first. Only letters move: the separators stay as typed, and an act the
     * catalogue does not know, or knows under a name that is itself several acts, keeps what was
     * written. The MBID of every act the catalogue did name is collected on the way, so a multi-act
     * credit gets its ids even when no recording was settled at all.
     */
    private suspend fun canonicalCredit(credit: String): Canonical? {
        val list = CreditList.of(credit)
        val acts = list.acts.toMutableList()
        val reasons = mutableListOf<String>()
        val mbids = mutableListOf<String>()
        // Every act that moved has to have moved within its own letters for the whole answer to count
        // as a respelling rather than an identification of a different act.
        var allFoldEqual = true
        var moved = 0
        acts.forEachIndexed { index, act ->
            val typed = act.trim()
            if (typed.isEmpty()) return@forEachIndexed
            val known = spelling(typed) ?: return@forEachIndexed
            if (known.mbid.isNotBlank()) mbids += known.mbid
            val canonical = known.name.trim().takeIf { CreditList.namesOneAct(it) }
                ?: return@forEachIndexed
            if (canonical == typed) return@forEachIndexed
            acts[index] = canonical
            moved++
            val sameLetters = Text.sameLetters(canonical, typed)
            if (!sameLetters) allFoldEqual = false
            reasons += if (sameLetters) {
                "\"$typed\" is filed as \"$canonical\", the same name spaced its own way"
            } else {
                "\"$typed\" is filed as \"$canonical\""
            }
        }
        if (reasons.isEmpty() && mbids.isEmpty()) return null
        return Canonical(list.spelled(acts), reasons, mbids, foldEqual = moved > 0 && allFoldEqual)
    }

    private fun sameArtistCredit(left: String, right: String, unordered: Boolean = false): Boolean {
        val leftNames = Text.creditNames(left).map { Text.fold(it).replace(" ", "") }
        val rightNames = Text.creditNames(right).map { Text.fold(it).replace(" ", "") }
        if (leftNames.isEmpty()) return false
        return if (unordered) leftNames.sorted() == rightNames.sorted() else leftNames == rightNames
    }

    private fun query(artist: String, title: String): String =
        "recording:\"${title.escape()}\" AND artist:\"${artist.escape()}\""

    /**
     * Re-ranks a candidate against what the upload actually said. A catalogue hit is only useful if it
     * is *this* act and *this* song; the score MusicBrainz attached describes its own result set.
     *
     * Which recording it is matters as much as which song: a candidate whose artist *is* the version
     * maker is the mix, not the record it was cut from, and a candidate that carries a different
     * version word ("Song (Original Mix)" for an upload of "(X Remix)") is a different take.
     */
    internal fun rank(
        candidate: MbTrack,
        reading: MbReading,
        publisherArtist: String?,
        versionArtists: List<String>,
        version: String?,
        durationMs: Long = 0L,
    ): Double {
        var score = 0.0
        // Exact agreement is the strongest thing a candidate can offer, and fuzzy agreement must not be
        // able to outbid it: an uploader's own typo and the catalogue's neighbour can both look close.
        if (Text.fold(candidate.artist) == Text.fold(reading.artist) &&
            (Text.fold(candidate.title) == Text.fold(reading.title) || Text.fold(baseOf(candidate.title)) == Text.fold(reading.title))
        ) {
            score += EXACT_AGREEMENT
        }
        val titleFit = maxOf(
            Text.similarity(candidate.title, reading.title),
            Text.similarity(baseOf(candidate.title), reading.title),
        )
        score += TITLE_WEIGHT * titleFit
        val artistFit = if (reading.artist.isBlank() && publisherArtist.isNullOrBlank()) {
            // The upload named nobody: the catalogue is not contradicting an act, it is supplying the
            // one the title never had, so the term is neutral-positive rather than a failed match.
            MISSING_ACT_FIT
        } else {
            maxOf(
                Text.similarity(candidate.artist, reading.artist),
                publisherArtist?.let { Text.similarity(candidate.artist, it) } ?: 0.0,
            )
        }
        score += ARTIST_WEIGHT * artistFit

        val ours = version?.lowercase()?.let { setOf(it) }.orEmpty()
        val theirs = versionWordsIn(candidate)
        if (theirs.any { it in ours }) score += VERSION_AGREEMENT
        score -= VERSION_DISCORD * theirs.count { it !in ours }.coerceAtMost(2)
        // A catalogue title or comment that names the person who made this version is a witness.
        if (versionArtists.isNotEmpty() && versionArtists.any { witnessIn(candidate, it) }) {
            score += VERSION_WITNESS
        }
        // …unless it names them as the artist, which is the mix being credited as the record.
        if (versionArtists.any { names(candidate.artist, it) }) score -= VERSION_MAKER_AS_ARTIST
        // A recording that runs a minute longer is not the file that is playing: the length the
        // catalogue holds is the cheapest independent check on a title that looks right.
        if (durationMs > 0 && candidate.lengthMs > 0) {
            val gapMs = kotlin.math.abs(candidate.lengthMs - durationMs)
            score += when {
                gapMs <= DURATION_AGREES_MS -> DURATION_AGREEMENT
                gapMs >= DURATION_CONTRADICTS_MS -> -DURATION_AGREEMENT
                else -> 0.0
            }
        }
        return score
    }

    /** The version words a candidate carries in its title or its disambiguation comment. */
    private fun versionWordsIn(candidate: MbTrack): Set<String> =
        (VersionReader.read(candidate.title) + VersionReader.read(candidate.comment))
            .flatMap { it.typeWords }
            .map { it.lowercase() }
            .toSet()

    private fun witnessIn(candidate: MbTrack, name: String): Boolean =
        candidate.title.contains(name, ignoreCase = true) || candidate.comment.contains(name, ignoreCase = true)

    private fun names(artist: String, name: String): Boolean {
        if (artist.isBlank() || name.isBlank()) return false
        if (Text.fold(artist) == Text.fold(name)) return true
        return Text.credits(artist).any { credit -> credit.length >= 3 && Text.credits(name).contains(credit) }
    }

    /** A candidate's song without its version credits, for the fit against a base title. */
    private fun baseOf(title: String): String {
        val spans = SpanScanner.scan(title)
        val base = spans.dropLastWhile { it.isGroup && VersionReader.read(it.inner).isNotEmpty() }
        if (base.isEmpty() || base.size == spans.size) return title
        return Text.stripInvisible(title).substring(0, base.last().end).trim()
    }

    private fun confidenceOf(score: Double, base: Double): Double =
        (base + 0.03 * (score - ACCEPT)).coerceIn(0.5, 0.95)

    private fun String.escape(): String = replace("\\", "\\\\").replace("\"", "\\\"")

    /**
     * A credit list as the uploader spaced it: the acts, and the text between them.
     *
     * Respelling an act means putting the credit back together around it, and a credit put back
     * together by rule would lose the way it was written ("A X B", "A, B", "A vs B"). Keeping the
     * separators verbatim is also what keeps a rewrite to the letters of the acts: the credit goes out
     * with the same number of acts it arrived with.
     */
    private class CreditList private constructor(
        val acts: List<String>,
        private val separators: List<String>,
    ) {

        fun spelled(names: List<String>): String = buildString {
            acts.forEachIndexed { index, _ ->
                if (index > 0) append(separators[index - 1])
                append(names[index])
            }
        }

        companion object {
            /** The ways uploaders join acts, spaced as typed; "and" is not one of them, it is a name. */
            private val BREAK = Regex(
                "\\s*(?:,|;(?=\\s)|(?<=\\s);|&|\\bx\\b|×|/|\\+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b)\\s*",
                RegexOption.IGNORE_CASE,
            )

            fun of(credit: String): CreditList {
                val acts = mutableListOf<String>()
                val separators = mutableListOf<String>()
                var from = 0
                BREAK.findAll(credit).forEach { separator ->
                    acts += credit.substring(from, separator.range.first)
                    separators += separator.value
                    from = separator.range.last + 1
                }
                acts += credit.substring(from)
                // A trailing separator is not followed by an act, so it belongs to the last one's text.
                if (acts.size > 1 && acts.last().isBlank()) {
                    acts.removeAt(acts.lastIndex)
                    val trailing = separators.removeAt(separators.lastIndex)
                    acts[acts.lastIndex] = acts.last() + trailing
                }
                return CreditList(acts, separators)
            }

            /** Whether a name is one act, which is what the credit it would replace has room for. */
            fun namesOneAct(name: String): Boolean = of(name).acts.size == 1
        }
    }

    private companion object {
        val FEATURE_PREFIX = Regex("^(?:feat\\.?|ft\\.?|featuring)\\s+", RegexOption.IGNORE_CASE)
        val FEATURE_CREDIT = Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+", RegexOption.IGNORE_CASE)
        const val RELEASE_DURATION_MS = 1_000L
        const val TITLE_WEIGHT = 2.0
        const val ARTIST_WEIGHT = 1.6

        /** What an act the upload never named is worth: enough to accept a strong song match alone. */
        const val MISSING_ACT_FIT = 0.7
        const val VERSION_WITNESS = 0.6
        const val VERSION_AGREEMENT = 0.3

        /** A different take is a different recording: "(Original Mix)" does not answer "(X Remix)". */
        const val VERSION_DISCORD = 0.9

        /** The version maker in the artist field is the mix, not the record it was cut from. */
        const val VERSION_MAKER_AS_ARTIST = 1.2

        /** Two recordings within this of each other are the same file, or close enough for a scrobble. */
        const val DURATION_AGREES_MS = 4_000L

        /** …and this far apart is a different edit of it, however alike the titles look. */
        const val DURATION_CONTRADICTS_MS = 25_000L

        const val DURATION_AGREEMENT = 0.4

        /** How many rejected readings are worth a request each. */
        const val ALTERNATIVES = 2

        /** The parser's own reading keeps the benefit of the doubt against one it rejected. */
        const val ALTERNATIVE_PRIOR = 0.25

        /**
         * What one more version question needs: a gated request, plus the search server's own
         * patience. A verdict in hand is not traded for a version nobody asked for when the budget
         * cannot see the question through.
         */
        const val VERSION_QUESTION_MS = 4_500L
        const val VERSION_QUESTION_MARGIN_MS = 500L
        const val ALBUM_QUESTION_MS = 10_000L

        /** Enough local agreement to accept a catalogue hit. */
        const val ACCEPT = 2.6

        /** …and enough separation from the next reading to prefer it to the parser's own. */
        const val MARGIN = 0.3

        const val WEAK = 1.9

        /**
         * What an exact name agreement adds on top of the fit. A catalogue that holds this very act and
         * song is not a better guess than one that reads alike — it is a different kind of answer.
         */
        const val EXACT_AGREEMENT = 0.8

        /**
         * What an exact recording is worth as a confidence. Nothing short of an ISRC is higher, because
         * nothing short of an exact name agreement is surer.
         */
        const val EXACT_CONFIDENCE = 0.93

        /**
         * Names MusicBrainz files under its "special purpose artist" convention. They are not acts: a
         * scrobble filed against one belongs to nobody.
         */
        val SPECIAL_ACT = Regex(
            "^(?:\\[?(?:unknown|no artist|anonymous|traditional|various artists?|various)\\]?)$",
            RegexOption.IGNORE_CASE,
        )

        /**
         * The words that mean a recording is a performance of the song by somebody else. A catalogue
         * holds these beside the original, and the original is the one that is playing.
         */
        val IMPOSTOR_WORDS = listOf(
            "karaoke",
            "tribute",
            "in the style of",
            "originally performed",
            "made famous by",
            "cover version",
            "string quartet tribute",
            "8 bit",
            "lullaby version",
        )

        /**
         * What a credit that only changed spelling is worth. Nothing about the song was confirmed, so
         * this cannot stand where a hit is expected to: it is a correction, not an identification.
         */
        const val SPELLING_CONFIDENCE = 0.6

        /**
         * A respelling that moved no letters — only spaces, case or punctuation — at a confidence that
         * says so. It is still not an identification, but between two spellings of the same act the
         * catalogue's is the one every listener's library files plays under, so taking it is the
         * safer of the two answers.
         */
        const val FOLD_EQUAL_CONFIDENCE = 0.92
    }
}
