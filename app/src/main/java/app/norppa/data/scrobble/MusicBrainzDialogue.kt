package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.Text
import app.norppa.data.scrobble.parse.VersionReader
import kotlinx.coroutines.CancellationException

/** What the catalogue settled, and why. */
data class MbVerdict(
    val artist: String,
    val title: String,
    val confidence: Double,
    val reasons: List<String>,
    /** The recording the catalogue named, when the answer came from a recording rather than a name. */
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
     * ("Golden Eggs" filed as "GoldenEggs"). Nothing about which act it is was decided, so this is not
     * an identification; but a difference that changes no letters is also not a guess, which is why
     * it rides at high confidence and may be remembered.
     */
    val foldEqual: Boolean = false,
)

/** One reading of the upload: which act it credits, and what song it leaves behind. */
data class MbReading(val artist: String, val title: String)

/**
 * The MusicBrainz half of smart scrobbling: a conversation with a budget.
 *
 * The old client asked one question and gave up. This one spends its requests where they change the
 * answer, and stops when the budget is gone:
 *
 *  1. an ISRC, which is an exact key and settles everything;
 *  2. the credited artist with the song, which is the normal case;
 *  3. the reading the parser rejected, when it lost by a whisker: a catalogue can arbitrate an
 *     orientation that the title alone cannot;
 *  4. the song alone, re-ranked locally, for when the title names nobody and the act is in the
 *     catalogue;
 *  5. the artist name alone, which tells us whether a dash prefix is a real act at all, and how it is
 *     spelled;
 *  6. the title the uploader typed, for when the parser's cleaning was the thing that was wrong;
 *  7. the title with the version attached, which is how an edit finds its parent recording;
 *  8. the first credit of a credit list, because a catalogue holds one name and never a blob;
 *  9. the *other* way round, when the parser's own reading looks inverted: the song side is put
 *     through the artist question, and if the catalogue knows it as an act while the artist side is a
 *     name it has never heard of, the flipped reading is asked about as a recording. This is the only
 *     question that can settle an artist and a title that were swapped;
 * 10. the spelling of each act of the credit, for the uploads no recording settled: a catalogue files
 *     an act under one name, and the one the listeners' libraries use is not always the one typed.
 *
 * Every round can end the conversation early, and a hit is only accepted when the local re-rank
 * prefers it to every alternative by a margin — except an *exact* hit, which is the catalogue naming
 * what was already asked about. Nothing here throws: a failed request is one turn fewer. [catalogue]
 * and [clock] are the reasons this can be measured in a unit test without a network.
 *
 * The budget is measured in requests *and* in wall-clock time, and the two have to agree with the
 * service: at its documented one request per second, ten questions are ten seconds of conversation.
 * A deadline shorter than that does not save time, it just ends the conversation before the two
 * questions that would have answered it.
 */
class MusicBrainzDialogue(
    private val catalogue: MbCatalogue,
    private val maxRequests: Int = 10,
    private val deadlineMs: Long = 12_000L,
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
    ): MbVerdict? = try {
        // The reading is already the confident one; all that is in doubt is how the catalogue spells
        // an act whose only witness is the account's own name. Asking for recordings here would be
        // asking a question nobody asked and risking a new answer to it, so one artist-name question
        // is the whole conversation.
        if (spellingOnly) {
            spell(artist, title)
        } else {
            settle(
                isrc, artist, title, baseTitle, uploadTitle, publisherArtist, versionArtists, version,
                alternatives, durationMs, swapSuspected, namedNobody, typedArtist,
            ) ?: spell(artist, title)
        }
    } finally {
        concluded = !inconclusive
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
    ): MbVerdict? {
        val reasons = mutableListOf<String>()

        // 1. An ISRC is the recording. Nothing else needs asking.
        if (isrc != null) {
            val exact = ask { catalogue.byIsrc(isrc) }
            if (exact != null) {
                reasons += "isrc $isrc is exactly ${exact.artist} — ${exact.title}"
                return MbVerdict(
                    artist = exact.artist,
                    title = exact.title,
                    confidence = 0.98,
                    reasons = reasons,
                    mbid = exact.mbid.takeIf { it.isNotBlank() },
                    artistMbids = exact.artistMbids,
                )
            }
        }

        // An act the title never named is not a reading of the title: it is what the upload was signed
        // with. Blanking it here is what makes the song alone the first question asked, instead of
        // spending a request to be told the catalogue holds no such recording by that account.
        val our = MbReading(if (namedNobody) "" else artist, baseTitle)
        val readings = (listOf(our) + alternatives)
            .filter { it.artist.isNotBlank() && it.title.isNotBlank() }
            .distinctBy { Text.fold(it.artist) + "|" + Text.fold(it.title) }
            .take(ALTERNATIVES + 1)

        // 2/3. The act and the song as we read it, then the reading it beat. Each answer is ranked
        // against the reading it was asked for, so a confirmed alternative is a real disagreement.
        val asked = readings.mapNotNull { reading ->
            val candidates = search(query(reading.artist, reading.title), 5, uploadTitle)
            if (candidates.isNullOrEmpty()) null else reading to candidates
        }
        val ranked = asked.flatMap { (reading, candidates) ->
            candidates.map { candidate ->
                Ranked(
                    candidate = candidate,
                    reading = reading,
                    score = rank(candidate, reading, publisherArtist, versionArtists, version, durationMs) -
                        (if (reading == our) 0.0 else ALTERNATIVE_PRIOR),
                )
            }
        }.sortedByDescending { it.score }

        val best = ranked.firstOrNull()
        val rival = ranked.firstOrNull { it.reading != best?.reading }
        if (best != null && best.score >= ACCEPT && (rival == null || best.score - rival.score >= MARGIN)) {
            val fromOurs = best.reading == our
            reasons += "musicbrainz: ${best.candidate.artist} — ${best.candidate.title} (${best.score.asPercent()})"
            if (!fromOurs) {
                reasons += "the catalogue agrees with the reading we rejected: " +
                    "'${best.reading.artist}' is the act, not '${artist.take(28)}'"
            }
            // The catalogue holding this very act and song is not a guess: its spelling is the
            // canonical one, which is what the scrobble then carries.
            val same = exact(best.candidate, best.reading, title)
            if (same) reasons += "musicbrainz files this recording with exactly this spelling"
            return MbVerdict(
                artist = best.candidate.artist,
                title = best.candidate.title,
                confidence = if (same) EXACT_CONFIDENCE else confidenceOf(best.score, if (fromOurs) 0.84 else 0.74),
                reasons = reasons,
                mbid = best.candidate.mbid.takeIf { it.isNotBlank() },
                artistMbids = best.candidate.artistMbids,
                exact = same,
            )
        }

        // 4. The song alone: the title names nobody, or names the wrong one, and the catalogue knows
        // which act recorded it. Ranked against every reading we hold, because that is the question
        // this step exists to answer.
        val byTitle = search("recording:\"${baseTitle.escape()}\"", 12, uploadTitle)
        // Every reading is a fair reading for this question; with none left (a title that names
        // nobody) the question is our own.
        val held = readings.ifEmpty { listOf(our) }
        val byTitleBest = byTitle.orEmpty()
            .map { candidate ->
                Ranked(
                    candidate = candidate,
                    reading = our,
                    score = held.maxOf {
                        rank(candidate, it, publisherArtist, versionArtists, version, durationMs)
                    },
                )
            }
            .maxByOrNull { it.score }
        if (byTitleBest != null && byTitleBest.score >= ACCEPT) {
            reasons += "the song alone finds ${byTitleBest.candidate.artist} — ${byTitleBest.candidate.title}"
            val same = exact(byTitleBest.candidate, our, title)
            return MbVerdict(
                artist = byTitleBest.candidate.artist,
                title = byTitleBest.candidate.title,
                confidence = if (same) EXACT_CONFIDENCE else confidenceOf(byTitleBest.score, 0.8),
                reasons = reasons,
                mbid = byTitleBest.candidate.mbid.takeIf { it.isNotBlank() },
                artistMbids = byTitleBest.candidate.artistMbids,
                exact = same,
            )
        }

        // 5. The act alone: is the dash prefix a name at all, and how does the catalogue spell it?
        val known = spelling(artist)
        if (known != null) {
            val canonical = known.name
            reasons += "musicbrainz knows the act as \"$canonical\""
            // 6. The upload as typed, for when our cleaning was the wrong part.
            val raw = search("recording:\"${uploadTitle.escape()}\"", 5, uploadTitle)
            val match = raw.orEmpty().maxByOrNull {
                rank(it, our, publisherArtist, versionArtists, version, durationMs)
            }
            if (match != null && rank(match, our, publisherArtist, versionArtists, version, durationMs) >= WEAK) {
                reasons += "the upload's own spelling finds ${match.artist} — ${match.title}"
                val same = exact(match, our, title)
                return MbVerdict(
                    artist = match.artist,
                    title = match.title,
                    confidence = if (same) EXACT_CONFIDENCE else 0.72,
                    reasons = reasons,
                    mbid = match.mbid.takeIf { it.isNotBlank() },
                    artistMbids = match.artistMbids,
                    exact = same,
                )
            }
            // The catalogue's spelling is the one listeners' libraries use, so it is adopted even when
            // it differs only in punctuation or casing.
            if (canonical.trim() != artist.trim()) {
                return MbVerdict(canonical, title, confidence = 0.7, reasons = reasons)
            }
        }

        // 7. The version as a whole: "Song (X Remix)" is a recording of its own when it is in there.
        if (versionArtists.isNotEmpty()) {
            val versioned = search("recording:\"${title.escape()}\"", 5, uploadTitle)
            val hit = versioned.orEmpty().maxByOrNull {
                rank(it, our, publisherArtist, versionArtists, version, durationMs)
            }
            if (hit != null && rank(hit, our, publisherArtist, versionArtists, version, durationMs) >= WEAK) {
                reasons += "the version itself is catalogued as ${hit.artist} — ${hit.title}"
                val same = exact(hit, our, title)
                return MbVerdict(
                    artist = hit.artist,
                    title = hit.title,
                    confidence = if (same) EXACT_CONFIDENCE else 0.78,
                    reasons = reasons,
                    mbid = hit.mbid.takeIf { it.isNotBlank() },
                    artistMbids = hit.artistMbids,
                    exact = same,
                )
            }
        }

        // 8. A credit list is not a name: ask again with the act a catalogue is most likely to hold.
        // Whether the uploader typed the list is what matters, not how it was rendered: the artist
        // field joins acts with " & ", so an "A x B x C" upload looks like a duo by the time it gets
        // here, and the question below was never asked of exactly the uploads it was written for.
        val typed = typedArtist.ifBlank { artist }
        val first = ScrobbleRules.firstCreditName(artist)
        if (ScrobbleRules.isXSeparated(typed) && first.isNotBlank()) {
            // The question names one act, so it is answered against one act: ranking it against the
            // whole blob would fail the hit on the text the question deliberately left out.
            val single = MbReading(first, baseTitle)
            val answer = search(query(first, baseTitle), 3, uploadTitle)
            val hit = answer.orEmpty().maxByOrNull {
                rank(it, single, publisherArtist, versionArtists, version, durationMs)
            }
            if (hit != null && rank(hit, single, publisherArtist, versionArtists, version, durationMs) >= WEAK) {
                reasons += "the first credit alone finds ${hit.artist} — ${hit.title}"
                val same = exact(hit, single, title)
                return MbVerdict(
                    artist = hit.artist,
                    title = hit.title,
                    confidence = if (same) EXACT_CONFIDENCE else 0.76,
                    reasons = reasons,
                    mbid = hit.mbid.takeIf { it.isNotBlank() },
                    artistMbids = hit.artistMbids,
                    exact = same,
                )
            }
        }

        // 9. The orientation, when the parser's own reading looks like a coin toss.
        if (swapSuspected) {
            swap(artist, title, publisherArtist, versionArtists, version, durationMs, reasons)?.let { return it }
        }
        return null
    }

    /**
     * 9. The other way round.
     *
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
        title: String,
        publisherArtist: String?,
        versionArtists: List<String>,
        version: String?,
        durationMs: Long,
        reasons: MutableList<String>,
    ): MbVerdict? {
        val songSide = title.trim()
        val actSide = artist.trim()
        if (songSide.isEmpty() || actSide.isEmpty()) return null
        if (Text.fold(songSide) == Text.fold(actSide)) return null
        // Usually already answered at step 5, so this costs nothing when the act is a real name.
        if (spelling(actSide) != null) return null
        // `exact` is the whole point: "We Will Rock You" is also the name of a cast recording, and a
        // title is not an act because a search engine returned one that scored 100.
        val known = spelling(songSide)?.takeIf { it.exact } ?: return null
        val flipped = MbReading(known.name, actSide)
        val candidates = search(query(flipped.artist, flipped.title), 5, songSide) ?: return null
        val best = candidates
            .map { candidate -> candidate to rank(candidate, flipped, publisherArtist, versionArtists, version, durationMs) }
            .maxByOrNull { it.second } ?: return null
        if (best.second < ACCEPT) return null
        reasons += "the artist and the title are the wrong way round: \"${known.name}\" is the act, " +
            "\"$actSide\" is the song"
        val same = exact(best.first, flipped, title)
        return MbVerdict(
            artist = best.first.artist,
            title = best.first.title,
            confidence = if (same) EXACT_CONFIDENCE else confidenceOf(best.second, 0.72),
            reasons = reasons,
            mbid = best.first.mbid.takeIf { it.isNotBlank() },
            artistMbids = best.first.artistMbids,
            exact = same,
        )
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

    /** Whether the catalogue named exactly this act and song, rather than one that reads like it. */
    private fun exact(candidate: MbTrack, reading: MbReading, fullTitle: String): Boolean {
        if (Text.fold(candidate.artist) != Text.fold(reading.artist)) return false
        val title = Text.fold(candidate.title)
        return title == Text.fold(reading.title) || title == Text.fold(fullTitle)
    }

    private data class Ranked(val candidate: MbTrack, val reading: MbReading, val score: Double)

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
        var text = title.trim()
        while (true) {
            val stripped = text.replace(Regex("\\s*\\([^()]*\\)\\s*$"), "").trim()
            if (stripped == text || stripped.isEmpty()) return text
            text = stripped
        }
    }

    private fun confidenceOf(score: Double, base: Double): Double =
        (base + 0.03 * (score - ACCEPT)).coerceIn(0.5, 0.95)

    private fun Double.asPercent(): String = "${(this * 100).toInt()}%"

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
                "\\s*(?:,|;|&|\\bx\\b|×|/|\\+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bvs\\.?\\b)\\s*",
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
