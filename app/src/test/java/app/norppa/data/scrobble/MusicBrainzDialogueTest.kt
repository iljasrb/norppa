package app.norppa.data.scrobble

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
 * changing how many there are, and the budget and the deadline really do bound the conversation.
 */
class MusicBrainzDialogueTest {

    /** A catalogue that answers from a script and remembers every question it was asked. */
    private class Scripted(
        private val answer: (String) -> List<MbTrack> = { emptyList() },
        private val isrc: MbTrack? = null,
        private val spelling: (String) -> MbArtistName? = { null },
    ) : MbCatalogue {
        val queries = mutableListOf<String>()
        var advanceMs = 0L

        override suspend fun byIsrc(isrc: String): MbTrack? {
            queries += "isrc:$isrc"
            return this.isrc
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
}
