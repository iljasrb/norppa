package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.TitleInput
import app.norppa.data.scrobble.parse.TitleParser
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The MusicBrainz dialogue, run against a scripted catalogue: no network, no waiting, and a fixed
 * clock, so the steps and the re-ranker can be measured instead of trusted.
 *
 * What is pinned here is the behaviour that took the most care: the version maker is never accepted as
 * the act, a different take is not accepted for the version that is playing, a reading the parser
 * rejected can still win when the catalogue is sure, the acts of a credit are respelled without
 * changing how many there are, and the budget and the deadline really do bound the conversation. Also
 * whether the conversation concluded at all: a song-only title is asked about the song alone, and a
 * request that never came back is not the same answer as "the catalogue has nothing".
 */
class MusicBrainzDialogueTest {

    /** A catalogue that answers from a script and remembers every question it was asked. */
    private class Scripted(
        private val answer: (String) -> List<MbTrack> = { emptyList() },
        private val isrc: MbTrack? = null,
        private val otherIsrcRecordings: List<MbTrack> = emptyList(),
        private val spelling: (String) -> MbArtistName? = { null },
    ) : MbCatalogue {
        val queries = mutableListOf<String>()

        override suspend fun byIsrc(isrc: String): List<MbTrack> {
            queries += "isrc:$isrc"
            return listOfNotNull(this.isrc) + otherIsrcRecordings
        }

        override suspend fun searchRecordings(query: String, limit: Int): List<MbTrack> {
            queries += query
            return answer(query)
        }

        override suspend fun artistNamed(name: String): MbArtistName? {
            queries += "artist:$name"
            return spelling(name)
        }
    }

    private fun dialogue(catalogue: MbCatalogue, requests: Int = 6, deadlineMs: Long = 3_000L): MusicBrainzDialogue {
        var now = 0L
        val scripted = catalogue as? Scripted
        return MusicBrainzDialogue(catalogue, requests, deadlineMs) {
            // Every question costs a second of the wall clock, which is what MusicBrainz' own rate
            // limit does in production.
            scripted?.queries?.size?.let { now = it * 1_000L }
            now
        }
    }

    private fun resolve(
        talk: MusicBrainzDialogue,
        artist: String = "Dr Donk & Invaderz",
        title: String = "NUMBA 1 (Czyser & SRG Edit)",
        baseTitle: String = "NUMBA 1",
        isrc: String? = null,
        publisher: String? = null,
        versionArtists: List<String> = emptyList(),
        version: String? = null,
        alternatives: List<MbReading> = emptyList(),
        swapSuspected: Boolean = false,
        spellingOnly: Boolean = false,
        namedNobody: Boolean = false,
        typedArtist: String = "",
        durationMs: Long = 0L,
        selfVersionArtist: String? = null,
    ): MbVerdict? = runBlocking {
        talk.resolve(
            isrc = isrc,
            artist = artist,
            title = title,
            baseTitle = baseTitle,
            uploadTitle = "$artist - $baseTitle",
            publisherArtist = publisher,
            versionArtists = versionArtists,
            version = version,
            alternatives = alternatives,
            swapSuspected = swapSuspected,
            spellingOnly = spellingOnly,
            namedNobody = namedNobody,
            typedArtist = typedArtist,
            durationMs = durationMs,
            selfVersionArtist = selfVersionArtist,
        )
    }

    @Test
    fun `an isrc settles the conversation in one request`() {
        val catalogue = Scripted(isrc = MbTrack("Dr Donk & Invaderz", "NUMBA 1", 100))
        val verdict = resolve(dialogue(catalogue), isrc = "GBAYE0000001")
        assertEquals("Dr Donk & Invaderz — NUMBA 1", "${verdict?.artist} — ${verdict?.title}")
        assertEquals(1, catalogue.queries.size)
        assertTrue(verdict!!.confidence > 0.95)
    }

    @Test
    fun `a hit for the act and the song is accepted`() {
        val catalogue = Scripted(answer = { query ->
            if (query.contains("artist:\"Dr Donk & Invaderz\"")) {
                listOf(MbTrack("Dr Donk & Invaderz", "NUMBA 1", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(dialogue(catalogue))
        assertEquals("Dr Donk & Invaderz", verdict?.artist)
        assertEquals("NUMBA 1", verdict?.title)
    }

    /**
     * An "A x B x C" credit is rendered with " & ", so the field the dialogue reads no longer shows
     * that the uploader typed a list. The whole list finds nothing in the catalogue, whose record is
     * filed under the three names in another order; the first act alone finds it.
     */
    @Test
    fun `a typed x-list is asked about by its first act`() {
        val catalogue = Scripted(answer = { query ->
            if (query.equals("recording:\"Spring\" AND artist:\"mr polska\"", ignoreCase = true)) {
                listOf(MbTrack("Ski Aggu & Mr. Polska & Natte Visstick", "Spring", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue, requests = 10, deadlineMs = 20_000L),
            artist = "Mr. Polska & Ski Aggu & Natte Visstick",
            title = "Spring (EQUAL2'S SUPER SPRING VIP EDIT)",
            baseTitle = "Spring",
            typedArtist = "Mr. Polska x Ski Aggu x Natte Visstick",
        )
        assertTrue(
            "the first credit was never asked about: ${catalogue.queries}",
            catalogue.queries.any { it.contains("artist:\"mr polska\"", true) },
        )
        assertEquals("Ski Aggu & Mr. Polska & Natte Visstick", verdict?.artist)
    }

    @Test
    fun `a list typed with an ampersand is not searched act by act`() {
        // "Chase & Status" is one act and "A & B" is usually two: the rendering is not evidence that
        // the uploader typed a list, so the answer to the whole credit is the only one worth asking.
        val catalogue = Scripted(answer = { emptyList() })
        resolve(
            dialogue(catalogue, requests = 10),
            artist = "Dr Donk & Invaderz",
            title = "NUMBA 1 (Czyser & SRG Edit)",
            baseTitle = "NUMBA 1",
            typedArtist = "Dr Donk & Invaderz",
        )
        assertTrue(
            "no act was singled out: ${catalogue.queries}",
            catalogue.queries.none { it == "recording:\"NUMBA 1\" AND artist:\"Dr Donk\"" },
        )
    }

    @Test
    fun `a title that named nobody asks the song alone, and takes the act it finds`() {
        // The upload is signed with an account name and says nothing about who the act is. Asking
        // "recording:X AND artist:<account>" costs a request to be told no, so the song alone is the
        // first question — and the act it comes back with is the answer.
        val catalogue = Scripted(answer = { query ->
            if (query.contains("recording:\"Beyond the way\"")) {
                listOf(MbTrack("GoldenEggs", "Beyond the way", 100))
            } else {
                emptyList()
            }
        })
        val talk = dialogue(catalogue)
        val verdict = resolve(
            talk,
            artist = "Golden Eggs",
            title = "Beyond the way",
            baseTitle = "Beyond the way",
            namedNobody = true,
        )
        assertEquals(1, catalogue.queries.size)
        assertTrue(
            "the account's name is not a credit to search with: ${catalogue.queries}",
            catalogue.queries.none { it.contains("artist:") },
        )
        assertEquals("GoldenEggs", verdict?.artist)
        assertTrue(talk.concluded)
    }

    @Test
    fun `a title and duration match alone never sends the recording id`() {
        // The upload named nobody, the song alone found an act, and the duration agreed. That used
        // to be enough to send the recording MBID — but services give a submitted id top precedence
        // over their own mapper, and duration is corroboration, not identification: a different
        // pressing of the same song agrees on length by accident, and one wrong id poisons the
        // listener's stats permanently. The names must identify the recording.
        val catalogue = Scripted(answer = { query ->
            if (query.contains("recording:\"Beyond the way\"")) {
                listOf(
                    MbTrack("GoldenEggs", "Beyond the way", 100, lengthMs = 200_000L, mbid = "duration-only"),
                )
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Golden Eggs",
            title = "Beyond the way",
            baseTitle = "Beyond the way",
            namedNobody = true,
            durationMs = 200_000L,
        )
        assertEquals("GoldenEggs", verdict?.artist)
        assertNull("duration agreement alone must not send an MBID", verdict?.mbid)
    }

    @Test
    fun `an unspaced semicolon stays in the artist and similar search hits are rejected`() {
        val upload = "Lia;quo - Crystal Corruption"
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        val parsed = TitleParser(model).parse(TitleInput(upload, uploader = "lolololololol"))
        assertEquals("Lia;quo", parsed.artist)
        assertEquals(listOf("Lia;quo"), parsed.artistCredits)
        assertEquals("Lia;quo", Naming.credit(parsed.artist.orEmpty()))
        assertEquals("lia quo", ScrobbleRules.firstCreditName(parsed.artist.orEmpty()))

        val catalogue = Scripted(answer = {
            listOf(
                MbTrack("Lia & Quo", "Crystal Corruption", 100, mbid = "split-credit"),
                MbTrack("Lia;quo", "Crystal Corruption II", 100, mbid = "similar-title"),
            )
        })
        val talk = dialogue(catalogue, deadlineMs = 10_000)
        assertNull(resolve(talk, artist = "Lia;quo", baseTitle = "Crystal Corruption", title = "Crystal Corruption"))
        assertTrue(talk.concluded)
        assertTrue(catalogue.queries.contains("artist:Lia;quo"))
        assertFalse(catalogue.queries.any { it == "artist:Lia" || it == "artist:quo" })
    }

    @Test
    fun `an answer that found nothing concludes`() {
        // Enough budget and time for the whole conversation to run: every question was asked, every
        // answer was "no", and that is a miss worth remembering.
        val talk = dialogue(Scripted(), requests = 10, deadlineMs = 60_000L)
        assertNull(resolve(talk))
        assertTrue(
            "the catalogue answered every question, and holds nothing",
            talk.concluded,
        )
    }

    @Test
    fun `a request that never came back is not a conclusion`() {
        // A service that was down says nothing about what it holds. The answer is still null, but the
        // caller is told so it does not remember a week of "nothing there" from a dropped connection.
        val talk = dialogue(Scripted(answer = { throw IOException("MusicBrainz did not answer") }))
        assertNull(resolve(talk))
        assertFalse("a failed request is not an answer", talk.concluded)
    }

    @Test
    fun `a budget that runs out is not a conclusion either`() {
        // One request is allowed and the first question spends it, so the questions that would have
        // answered are refused rather than answered "no".
        val catalogue = Scripted(answer = { emptyList() })
        val talk = dialogue(catalogue, requests = 1)
        assertNull(resolve(talk))
        assertFalse("nothing to say about a catalogue that was never asked", talk.concluded)
    }

    @Test
    fun `the version maker is never accepted as the act`() {
        // The upload is Bryan Ferry's "Shameless" edited by Ultradelux; the catalogue only holds the
        // editor's own upload of it. Taking that hit would scrobble the song to the editor.
        val catalogue = Scripted(answer = { query ->
            if (query.contains("recording:\"Shameless\"")) {
                listOf(MbTrack("Ultradelux", "Shameless (Ultradelux Remix)", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Bryan Ferry",
            title = "Shameless (Ultradelux Remix)",
            baseTitle = "Shameless",
            versionArtists = listOf("Ultradelux"),
            version = "Remix",
        )
        assertNull("the editor's own upload is not the record", verdict)
    }

    @Test
    fun `a different take is not accepted for the version that is playing`() {
        val catalogue = Scripted(answer = { query ->
            if (query.contains("artist:\"ABBA\"")) {
                listOf(
                    MbTrack("ABBA", "Lovers (Original Mix)", 100),
                    MbTrack("ABBA", "Lovers (Polar Remix)", 100),
                )
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "ABBA",
            title = "Lovers (Polar Remix)",
            baseTitle = "Lovers",
            versionArtists = listOf("Polar"),
            version = "Remix",
        )
        assertEquals("Lovers (Polar Remix)", verdict?.title)
    }

    @Test
    fun `the source ISRC cannot label a remix even when the source credit is exact`() {
        val source = MbTrack("ABBA", "Lovers", 100, mbid = "original")
        val catalogue = Scripted(isrc = source, answer = { query ->
            if (query.startsWith("recording:\"Lovers\"")) listOf(source) else emptyList()
        })
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 10_000L),
            artist = "ABBA",
            title = "Lovers (Polar Remix)",
            baseTitle = "Lovers",
            isrc = "GBAYE0000001",
            version = "Remix",
            versionArtists = listOf("Polar"),
        )
        assertEquals("ABBA", verdict?.artist)
        assertTrue(verdict!!.sourceOnly)
        assertNull(verdict.mbid)
        assertFalse(verdict.exact)
    }

    @Test
    fun `all ISRC results are checked for the version being played`() {
        val source = MbTrack("ABBA", "Lovers", 100, mbid = "original")
        val remix = source.copy(title = "Lovers (Polar Remix)", mbid = "remix")
        val catalogue = Scripted(isrc = source, otherIsrcRecordings = listOf(remix))
        val verdict = resolve(
            dialogue(catalogue),
            artist = "ABBA",
            title = "Lovers (Polar Remix)",
            baseTitle = "Lovers",
            isrc = "GBAYE0000001",
            version = "Remix",
            versionArtists = listOf("Polar"),
        )
        assertEquals(listOf("isrc:GBAYE0000001"), catalogue.queries)
        assertEquals("remix", verdict?.mbid)
    }

    @Test
    fun `an exact version found by its comment wins before the source search`() {
        val source = MbTrack("ABBA", "Lovers", 100, mbid = "original")
        val remix = source.copy(comment = "Polar Remix", mbid = "remix")
        val differentRemix = source.copy(comment = "Another Remix", mbid = "different-remix")
        val catalogue = Scripted(answer = { listOf(source, differentRemix, remix) })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "ABBA",
            title = "Lovers (Polar Remix)",
            baseTitle = "Lovers",
            version = "Remix",
            versionArtists = listOf("Polar"),
        )
        assertEquals(
            listOf("recording:\"Lovers (Polar Remix)\" OR (recording:\"Lovers\" AND comment:\"Polar Remix\")"),
            catalogue.queries,
        )
        assertEquals("Lovers (Polar Remix)", verdict?.title)
        assertEquals("remix", verdict?.mbid)
        assertTrue(verdict!!.versionConfirmed)
    }

    @Test
    fun `a title shared by competing artists settles neither credit nor recording`() {
        val catalogue = Scripted(answer = {
            listOf(
                MbTrack("First Artist", "Same Title", 100, mbid = "first"),
                MbTrack("Second Artist", "Same Title", 100, mbid = "second"),
            )
        })
        assertNull(resolve(
            dialogue(catalogue),
            artist = "Uploader",
            title = "Same Title",
            baseTitle = "Same Title",
            namedNobody = true,
        ))
    }

    @Test
    fun `matching artist and title alone do not pick between two otherwise identical recordings`() {
        val catalogue = Scripted(answer = {
            listOf(
                MbTrack("ABBA", "Lovers", 100, mbid = "first"),
                MbTrack("ABBA", "Lovers", 100, mbid = "second"),
            )
        })
        val verdict = resolve(dialogue(catalogue), artist = "ABBA", title = "Lovers", baseTitle = "Lovers")
        assertEquals("ABBA", verdict?.artist)
        assertNull(verdict?.mbid)
    }

    @Test
    fun `a reading the parser rejected can win when the catalogue is sure`() {
        // "Shameless - Bryan Ferry" read the wrong way round: the catalogue holds no act called
        // Shameless, and holds Bryan Ferry with the song.
        val catalogue = Scripted(answer = { query ->
            if (query.contains("artist:\"Bryan Ferry\"")) {
                listOf(MbTrack("Bryan Ferry", "Shameless", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Shameless",
            title = "Bryan Ferry",
            baseTitle = "Bryan Ferry",
            alternatives = listOf(MbReading("Bryan Ferry", "Shameless")),
        )
        assertEquals("Bryan Ferry", verdict?.artist)
        assertEquals("Shameless", verdict?.title)
        assertTrue(
            "the disagreement is part of the answer",
            verdict!!.reasons.any { it.contains("rejected") },
        )
    }

    @Test
    fun `MusicBrainz recovers Bellini from the NØRA upload and keeps its edit credit`() {
        val upload = "Samba De Janeiro - Bellini  (NØRA HARD EDIT)"
        val model = ScrobbleRules.fromBundled(File("src/main/assets/scrobble_model.json").readText())
        val parsed = TitleParser(model).parse(TitleInput(upload, uploader = "NØRA"))
        val song = "Samba de Janeiro"
        val rightWay = "recording:\"Samba De Janeiro\" AND artist:\"Bellini\""
        val catalogue = Scripted(answer = { query ->
            if (query.equals(rightWay, ignoreCase = true)) {
                listOf(
                    MbTrack("Bellini", song, 100, comment = "DJ-mixed: Dancemania", mbid = "dj-mix"),
                    MbTrack("Bellini", song, 100, mbid = "original"),
                )
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 10_000L),
            artist = parsed.artist.orEmpty(),
            title = parsed.title,
            baseTitle = parsed.baseTitle,
            version = parsed.version?.canonical,
            versionArtists = parsed.versionArtists,
            alternatives = catalogueAlternatives(parsed),
        )
        assertTrue(catalogue.queries.any { it.equals(rightWay, ignoreCase = true) })
        assertEquals("Bellini", verdict?.artist)
        assertEquals("Samba de Janeiro (NØRA HARD Edit)", titleAfterVerdict(
            parsed.title, parsed.baseTitle, hasVersion = true, verdict = checkNotNull(verdict),
        ))
        assertNull(verdict.mbid)
    }

    @Test
    fun `a fuzzy hit for the reverse order cannot swap the artist and title`() {
        val catalogue = Scripted(answer = { query ->
            if (query == "recording:\"Shameless\" AND artist:\"Bryan Ferry\"") {
                listOf(MbTrack("Bryan Ferry", "Shameless Love", 100, mbid = "other-song"))
            } else {
                emptyList()
            }
        })
        assertNull(resolve(
            dialogue(catalogue),
            artist = "Shameless",
            title = "Bryan Ferry",
            baseTitle = "Bryan Ferry",
            alternatives = listOf(MbReading("Bryan Ferry", "Shameless")),
        ))
    }

    @Test
    fun `an answer the catalogue just gave is not spent on a version check`() {
        // Measured against the live catalogue on "Samba De Janeiro - Bellini (NØRA HARD EDIT)": the two
        // orientation searches answer on the second question, and the version check the rejected
        // reading then asks for is the third. Asked close to the deadline, that question cancelled the
        // conversation and the swap went out instead of the answer that had already arrived.
        val queries = mutableListOf<String>()
        val catalogue = object : MbCatalogue {
            override suspend fun byIsrc(isrc: String): List<MbTrack> = emptyList()

            override suspend fun searchRecordings(query: String, limit: Int): List<MbTrack> {
                queries += query
                return when {
                    query == "recording:\"Samba De Janeiro\" AND artist:\"Bellini\"" ->
                        listOf(MbTrack("Bellini", "Samba de Janeiro", 100, mbid = "original"))
                    // The version check the rejected reading asks for: slow, so the wait outlasts the
                    // deadline and cancels the whole conversation. That is the case that lost the
                    // verdict this test is about.
                    query.contains("Samba De Janeiro (NØRA HARD Edit)") -> {
                        kotlinx.coroutines.delay(4_000)
                        emptyList()
                    }
                    else -> emptyList()
                }
            }

            override suspend fun artistNamed(name: String): MbArtistName? = null
        }
        val talk = MusicBrainzDialogue(catalogue, maxRequests = 10, deadlineMs = 1_400L) {
            queries.size * 400L
        }
        val verdict = runBlocking {
            talk.resolve(
                isrc = null,
                artist = "Samba De Janeiro",
                title = "Bellini (NØRA HARD Edit)",
                baseTitle = "Bellini",
                uploadTitle = "Samba De Janeiro - Bellini  (NØRA HARD EDIT)",
                publisherArtist = null,
                versionArtists = listOf("NØRA HARD"),
                version = "Edit",
                alternatives = listOf(MbReading("Bellini", "Samba De Janeiro")),
                swapSuspected = true,
                typedArtist = "Samba De Janeiro",
            )
        }
        assertEquals("Bellini", verdict?.artist)
        assertEquals("Samba de Janeiro", verdict?.title)
        assertTrue(
            "the rejected reading's version check was declined, not asked for",
            queries.none { it.contains("Samba De Janeiro (NØRA HARD Edit)") },
        )
        assertTrue(
            "the answer says what was left out and why",
            verdict!!.reasons.any { it.contains("version was not checked") },
        )
    }

    @Test
    fun `a self released remix can match the catalogue title and structured guest credit`() {
        val input = TitleInput(
            "Beyond the way (feat. 初音ミク + 鏡音リン・レン)GoldenEggs remix",
            uploader = "Golden Eggs",
            publisherArtist = "Golden Eggs",
            genre = "Uptempo",
        )
        val parsed = TitleParser(ScrobbleModel()).parse(input)
        val selfArtist = selfVersionArtist(input, parsed)
        assertEquals("Golden Eggs", selfArtist)
        assertEquals("Beyond the way (feat. 初音ミク + 鏡音リン・レン)", parsed.baseTitle)
        assertEquals(listOf("GoldenEggs"), parsed.versionArtists)
        val released = MbTrack(
            "GoldenEggs feat. 初音ミク + 鏡音リン・レン", "Beyond the way", 95,
            lengthMs = 199_203L, mbid = "42ae1bf4-3df8-445d-b00f-7e7084fc4ca9",
        )
        val query = "recording:\"Beyond the way\" AND (artistname:\"Golden Eggs\" OR artistname:\"GoldenEggs\")"
        val catalogue = Scripted(answer = {
            if (it == query) {
                listOf(
                    released.copy(artist = "Giga feat. 初音ミク + 鏡音リン・レン", score = 100, mbid = "original"),
                    released.copy(lengthMs = 190_000L, mbid = "different-edit"),
                    released.copy(artist = "GoldenEggs feat. 初音ミク", mbid = "missing-guest"),
                    released,
                )
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 10_000L),
            artist = parsed.artist.orEmpty(),
            title = parsed.title,
            baseTitle = parsed.baseTitle,
            version = parsed.version?.canonical,
            versionArtists = parsed.versionArtists,
            namedNobody = true,
            durationMs = 199_236L,
            selfVersionArtist = selfArtist,
        )
        assertTrue(query in catalogue.queries)
        assertEquals(released.artist, verdict?.artist)
        assertEquals(released.mbid, verdict?.mbid)
        assertEquals("Beyond the way", titleAfterVerdict(
            parsed.title, parsed.baseTitle, hasVersion = true, verdict = checkNotNull(verdict),
        ))
    }

    @Test
    fun `the title alone finds the act when the upload names nobody`() {
        val catalogue = Scripted(answer = { query ->
            if (query.startsWith("recording:\"Troy\"")) {
                listOf(MbTrack("Sinéad O’Connor", "Troy", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "",
            title = "Troy (John Creamer & Stephane K Remix)",
            baseTitle = "Troy",
            versionArtists = listOf("John Creamer", "Stephane K"),
            version = "Remix",
        )
        assertEquals("Sinéad O’Connor", verdict?.artist)
    }

    @Test
    fun `a credit list is asked about one credit at a time`() {
        val blob = "DJ Distortion X Mc Raw X Bass D X King Matthew"
        val catalogue = Scripted(answer = { query ->
            if (query.contains("artist:\"dj distortion\"")) {
                listOf(MbTrack("DJ Distortion", "Hardcore", 100))
            } else {
                emptyList()
            }
        })
        // Six seconds of budget, because this is the eighth question: under the shipped three-second
        // deadline the conversation has usually ended by the time a credit list gets its turn.
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 6_000L),
            artist = blob,
            title = "Hardcore",
            baseTitle = "Hardcore",
        )
        assertEquals("DJ Distortion", verdict?.artist)
        assertTrue(catalogue.queries.any { it.contains("artist:\"dj distortion\"") })
    }

    @Test
    fun `the request budget bounds the conversation`() {
        val catalogue = Scripted()
        resolve(
            dialogue(catalogue, requests = 2),
            artist = "Some Act",
            title = "Some Song",
            versionArtists = listOf("Some Remixer"),
            version = "Remix",
        )
        assertEquals(2, catalogue.queries.size)
    }

    @Test
    fun `the deadline bounds the conversation too`() {
        val catalogue = Scripted()
        resolve(dialogue(catalogue, requests = 6, deadlineMs = 1_500L), artist = "Some Act", title = "Some Song")
        assertTrue("asked ${catalogue.queries.size} questions inside 1.5s", catalogue.queries.size <= 2)
    }

    @Test
    fun `the canonical spelling of an act is adopted when the song is already right`() {
        val catalogue = Scripted(spelling = { MbArtistName("Dr. Donk") })
        val verdict = resolve(dialogue(catalogue), artist = "Dr Donk", title = "NUMBA 1", baseTitle = "NUMBA 1")
        assertEquals("Dr. Donk", verdict?.artist)
        assertEquals("NUMBA 1", verdict?.title)
    }

    @Test
    fun `a credit list is respelled act by act when the catalogue files the acts differently`() {
        // A credit list settles nothing — no recording is filed under the blob the uploader glued —
        // so the acts of it are the one thing the catalogue can still correct. Ten seconds, because
        // the spelling comes after the recording questions have been asked and answered.
        val catalogue = Scripted(
            spelling = { name ->
                when (name) {
                    "KASAI HARCORES" -> MbArtistName("葛西ハーコーズ")
                    "Electonikz" -> MbArtistName("Electronikz")
                    else -> null
                }
            },
        )
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 10_000L),
            artist = "KASAI HARCORES X Electonikz",
            title = "Starlight",
            baseTitle = "Starlight",
        )
        assertEquals("葛西ハーコーズ X Electronikz", verdict?.artist)
        assertEquals("Starlight", verdict?.title)
        // Only the letters moved: the credit still names two acts, joined the way the uploader joined
        // them.
        assertEquals(1, verdict!!.artist.count { it == 'X' })
        assertEquals(2, verdict.reasons.count { it.contains("is filed as") })
        assertTrue(verdict.confidence < 0.7)
    }

    @Test
    fun `an act the catalogue does not know keeps what the uploader typed`() {
        val catalogue = Scripted(
            spelling = { name -> if (name == "Electonikz") MbArtistName("Electronikz") else null },
        )
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 10_000L),
            artist = "Electonikz & Nobody Knows This One",
            title = "Untitled",
            baseTitle = "Untitled",
        )
        assertEquals("Electronikz & Nobody Knows This One", verdict?.artist)
        assertEquals(1, verdict!!.reasons.count { it.contains("is filed as") })
    }

    @Test
    fun `the spelling step cannot spend more than the budget`() {
        // Four acts and five requests: the four recording questions come first, and the credit is
        // respelled with what is left of them — never with a request the conversation does not have.
        val catalogue = Scripted(
            spelling = { name -> if (name.contains(" X ")) null else MbArtistName("Spelled $name") },
        )
        val verdict = resolve(
            dialogue(catalogue, requests = 5, deadlineMs = 10_000L),
            artist = "Act One X Act Two X Act Three X Act Four",
            title = "Song",
            baseTitle = "Song",
        )
        assertEquals(5, catalogue.queries.size)
        // The one act the budget had room for was respelled, and the credit still names four.
        assertEquals("Spelled Act One X Act Two X Act Three X Act Four", verdict?.artist)
        assertEquals(3, verdict!!.artist.count { it == 'X' })
    }

    @Test
    fun `an act a credit repeats is only asked about once`() {
        // The same act can appear twice in one credit, and the spelling of it is one fact: the second
        // mention costs no request, which is a request the conversation keeps.
        val catalogue = Scripted(spelling = { name -> if (name == "Electonikz") MbArtistName("Electronikz") else null })
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 10_000L),
            artist = "Electonikz X Lone Wolf X Electonikz",
            title = "Untitled",
            baseTitle = "Untitled",
        )
        assertEquals("Electronikz X Lone Wolf X Electronikz", verdict?.artist)
        assertEquals(1, catalogue.queries.count { it == "artist:Electonikz" })
    }

    @Test
    fun `an exact hit takes the catalogue's spelling and says that it is exact`() {
        // The uploader typed a plain apostrophe and no accent; the catalogue files the act with both,
        // and files the song with a "2" the uploader also typed. It is the same recording, so the
        // scrobble carries the catalogue's writing of it — and says that is what happened.
        val catalogue = Scripted(answer = { query ->
            if (query.contains("artist:\"Sinead O'Connor\"")) {
                listOf(MbTrack("Sinéad O’Connor", "Nothing Compares 2 U", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Sinead O'Connor",
            title = "Nothing Compares 2 U",
            baseTitle = "Nothing Compares 2 U",
        )
        assertEquals("Sinéad O’Connor", verdict?.artist)
        assertEquals("Nothing Compares 2 U", verdict?.title)
        assertTrue("the catalogue holds this very recording", verdict!!.exact)
        assertTrue("an exact hit outranks a guess", verdict.confidence >= 0.9)
        assertNull(verdict.mbid)
        assertTrue(verdict.reasons.any { it.contains("agrees on the track and artist names") })
    }

    @Test
    fun `an inverted reading is turned around when the catalogue knows the song side as an act`() {
        // "Shameless - Bryan Ferry" read as act "Shameless": no act is called that, and Bryan Ferry is
        // an act with a song called Shameless. Only the orientation question can say so.
        val catalogue = Scripted(
            answer = { query ->
                if (query.contains("artist:\"Bryan Ferry\"")) {
                    listOf(MbTrack("Bryan Ferry", "Shameless", 100))
                } else {
                    emptyList()
                }
            },
            spelling = { name -> if (name == "Bryan Ferry") MbArtistName("Bryan Ferry", exact = true) else null },
        )
        val verdict = resolve(
            dialogue(catalogue, requests = 10, deadlineMs = 10_000L),
            artist = "Shameless",
            title = "Bryan Ferry",
            baseTitle = "Bryan Ferry",
            swapSuspected = true,
        )
        assertEquals("Bryan Ferry", verdict?.artist)
        assertEquals("Shameless", verdict?.title)
        assertTrue(verdict!!.reasons.any { it.contains("wrong way round") })
    }

    @Test
    fun `a song whose name is also an act is left alone`() {
        // Both sides are names the catalogue knows: the song is self-titled, which is a real thing and
        // not a reading to turn around. Nothing may move.
        val catalogue = Scripted(
            spelling = { name ->
                when (name) {
                    "Shameless" -> MbArtistName("Shameless", exact = true)
                    "Bryan Ferry" -> MbArtistName("Bryan Ferry", exact = true)
                    else -> null
                }
            },
        )
        val verdict = resolve(
            dialogue(catalogue, requests = 10, deadlineMs = 10_000L),
            artist = "Shameless",
            title = "Bryan Ferry",
            baseTitle = "Bryan Ferry",
            swapSuspected = true,
        )
        assertNull("the orientation was never in doubt", verdict)
    }

    @Test
    fun `the orientation question is only asked when the parser doubts it`() {
        // Two requests is the price of the question, so a reading the parser is sure of never pays it:
        // the song side is not put through the artist question at all.
        val catalogue = Scripted(
            answer = { query ->
                if (query.contains("artist:\"Bryan Ferry\"")) {
                    listOf(MbTrack("Bryan Ferry", "Shameless", 100))
                } else {
                    emptyList()
                }
            },
            spelling = { name -> if (name == "Bryan Ferry") MbArtistName("Bryan Ferry", exact = true) else null },
        )
        resolve(
            dialogue(catalogue, requests = 10, deadlineMs = 10_000L),
            artist = "Shameless",
            title = "Bryan Ferry",
            baseTitle = "Bryan Ferry",
        )
        assertTrue(
            "the flipped reading was never asked about: ${catalogue.queries}",
            catalogue.queries.none { it.contains("artist:\"Bryan Ferry\"") },
        )
    }

    @Test
    fun `a karaoke recording of the song is not the answer`() {
        // The catalogue files a karaoke version under the artist asked about. It is the same song by
        // somebody else: filing the play against it would credit an act that never recorded it.
        val catalogue = Scripted(answer = { query ->
            if (query.contains("artist:\"ABBA\"")) {
                listOf(MbTrack("Karaoke Kings", "Lovers (Karaoke Version)", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(dialogue(catalogue), artist = "ABBA", title = "Lovers", baseTitle = "Lovers")
        assertNull(verdict)
    }

    @Test
    fun `a special purpose artist is never the answer`() {
        // "Various Artists" is a filing convention, not an act: a scrobble filed against it belongs to
        // nobody, which is worse than the uploader's own words.
        val catalogue = Scripted(answer = { query ->
            if (query.contains("artist:\"ABBA\"")) {
                listOf(MbTrack("Various Artists", "Lovers", 100))
            } else {
                emptyList()
            }
        })
        val verdict = resolve(dialogue(catalogue), artist = "ABBA", title = "Lovers", baseTitle = "Lovers")
        assertNull(verdict)
    }

    @Test
    fun `a multi-act credit gets its artist mbids even when no recording was settled`() {
        // The credit's acts are asked about one by one after the recording questions came back empty:
        // their MBIDs are what lets a service split the credit, and they do not need a recording
        // verdict to exist.
        val catalogue = Scripted(
            spelling = { name ->
                when (name) {
                    "Dr Donk" -> MbArtistName("Dr Donk", "13e018c6-ec4d-44a2-95fe-911e123f9484")
                    "Invaderz" -> MbArtistName("Invaderz", "9cbf5209-7a15-4bfa-b5b7-cd1abb02bcec")
                    else -> null
                }
            },
        )
        val verdict = resolve(
            dialogue(catalogue, deadlineMs = 10_000L),
            artist = "Dr Donk & Invaderz",
            title = "NUMBA 1",
            baseTitle = "NUMBA 1",
        )
        assertEquals("Dr Donk & Invaderz", verdict?.artist)
        assertNull("no recording was settled", verdict?.mbid)
        assertEquals(
            listOf(
                "13e018c6-ec4d-44a2-95fe-911e123f9484",
                "9cbf5209-7a15-4bfa-b5b7-cd1abb02bcec",
            ),
            verdict?.artistMbids,
        )
    }

    // ---- the spelling question, which is the Golden Eggs / GoldenEggs case ----

    /**
     * The account is "Golden Eggs" and the catalogue files the act as "GoldenEggs": the same name once
     * case and spaces are folded away. That is not a guess about which act it is, so the answer is a
     * respelling at high confidence rather than the old 0.6.
     */
    @Test
    fun `a respelling that moves no letters is a confident correction`() {
        val catalogue = Scripted(spelling = { name ->
            if (name == "Golden Eggs") MbArtistName("GoldenEggs", "6b1b1b1b", exact = false) else null
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Golden Eggs",
            title = "Beyond The Way",
            baseTitle = "Beyond The Way",
            spellingOnly = true,
        )
        assertEquals("GoldenEggs", verdict?.artist)
        assertEquals("Beyond The Way", verdict?.title)
        assertTrue("a fold-equal respelling is not a 0.6 guess", verdict!!.confidence > 0.9)
        assertTrue(verdict.foldEqual)
    }

    /**
     * A spelling that differs by letters — "Electonikz" for "Electronikz" — is a claim about the act,
     * not about its spacing, so it keeps the old low confidence and is not remembered as a respelling.
     */
    @Test
    fun `a respelling that moves letters stays a low-confidence correction`() {
        val catalogue = Scripted(spelling = { name ->
            if (name == "Electonikz") MbArtistName("Electronikz") else null
        })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Electonikz",
            title = "Some Song",
            baseTitle = "Some Song",
            spellingOnly = true,
        )
        assertEquals("Electronikz", verdict?.artist)
        assertEquals(false, verdict!!.foldEqual)
        assertTrue(verdict.confidence < 0.7)
    }

    /**
     * The reading is already the confident one, so the only question worth asking is how the act is
     * spelled: one artist-name request, and no recording search that could replace the song.
     */
    @Test
    fun `the spelling-only question costs one artist request and never a recording search`() {
        val catalogue = Scripted(
            answer = { query -> listOf(MbTrack("Somebody Else", "Beyond The Way", 100)) },
            spelling = { name -> if (name == "Golden Eggs") MbArtistName("GoldenEggs") else null },
        )
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Golden Eggs",
            title = "Beyond The Way",
            baseTitle = "Beyond The Way",
            spellingOnly = true,
        )
        assertEquals("GoldenEggs", verdict?.artist)
        assertEquals(listOf("artist:Golden Eggs"), catalogue.queries)
    }

    @Test
    fun `an act the catalogue does not know keeps what was typed`() {
        val catalogue = Scripted(spelling = { null })
        val verdict = resolve(
            dialogue(catalogue),
            artist = "Golden Eggs",
            title = "Beyond The Way",
            baseTitle = "Beyond The Way",
            spellingOnly = true,
        )
        assertNull(verdict)
    }
}
