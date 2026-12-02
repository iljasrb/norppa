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
 * rejected can still win when the catalogue is sure, and the budget and the deadline really do bound
 * the conversation.
 */
class MusicBrainzDialogueTest {

    /** A catalogue that answers from a script and remembers every question it was asked. */
    private class Scripted(
        private val answer: (String) -> List<MbTrack> = { emptyList() },
        private val isrc: MbTrack? = null,
        private val artist: String? = null,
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

        override suspend fun artistNamed(name: String): String? {
            queries += "artist:$name"
            return artist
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
        val catalogue = Scripted(artist = "Dr. Donk")
        val verdict = resolve(dialogue(catalogue), artist = "Dr Donk", title = "NUMBA 1", baseTitle = "NUMBA 1")
        assertEquals("Dr. Donk", verdict?.artist)
        assertEquals("NUMBA 1", verdict?.title)
    }
}
