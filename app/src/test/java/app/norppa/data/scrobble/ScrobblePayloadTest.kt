package app.norppa.data.scrobble

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/**
 * What each service actually receives.
 *
 * The payload is the whole contract with Last.fm, Libre.fm and ListenBrainz, and a field that is
 * silently missing is a scrobble that never lands. So the clients are run against a transport that
 * records the request and answers with a canned reply, and every field the API documents is checked
 * here: the signed form for the two Audioscrobbler services, the JSON listen for ListenBrainz, and
 * the query and client string MusicBrainz is asked with.
 */
class ScrobblePayloadTest {

    private val json = Json { ignoreUnknownKeys = true }

    /** A transport that answers every request with [body] and keeps what it was sent. */
    private fun transport(body: String = "{}", status: Int = 200): Pair<OkHttpClient, MutableList<Request>> {
        val seen = mutableListOf<Request>()
        val interceptor = Interceptor { chain ->
            seen += chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build() to seen
    }

    private fun Request.form(): Map<String, String> {
        val body = this.body as FormBody
        return (0 until body.size).associate { body.name(it) to body.value(it) }
    }

    private fun Request.text(): String {
        val buffer = Buffer()
        this.body?.writeTo(buffer)
        return buffer.readUtf8()
    }

    private fun track(mbid: String? = "b1a9c0e0-0000-4000-8000-00000000abcd") = ScrobbleTrack(
        artist = "Dr Donk & Invaderz",
        artistCredits = listOf("Dr Donk", "Invaderz"),
        title = "NUMBA 1 (Czyser & SRG Edit)",
        album = "NUMBA",
        durationSeconds = 245,
        isrc = "GBAYE0000001",
        mbid = mbid,
        artistMbids = listOf(
            "13e018c6-ec4d-44a2-95fe-911e123f9484",
            "9cbf5209-7a15-4bfa-b5b7-cd1abb02bcec",
        ),
        startedAt = 1_700_000_000,
    )

    /**
     * The signature Last.fm documents: md5 of the parameters in key order, then the secret — with
     * `format` and `callback` left out, as the authspec requires.
     */
    private fun expectedSignature(fields: Map<String, String>, secret: String): String {
        val raw = fields.filterKeys { it != "api_sig" && it != "format" && it != "callback" }.toSortedMap()
            .entries.joinToString(separator = "") { (name, value) -> name + value } + secret
        return MessageDigest.getInstance("MD5")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
    }

    @Test
    fun `version artist credit keeps the title and drops identifiers for the original credit`() {
        val original = ScrobbleIdentity(
            artist = "Original Artist",
            artistCredits = listOf("Original Artist"),
            title = "Song (Remixer Remix) (Editor & Coeditor Edit)",
            source = IdentitySource.MUSICBRAINZ,
            versionArtists = listOf("Remixer", "Editor", "Coeditor"),
            finalVersionArtists = listOf("Editor", "Coeditor"),
            mbid = "recording",
            artistMbids = listOf("original-artist"),
        )
        val version = original.withVersionArtistCredit()
        assertEquals("Editor & Coeditor", version.artist)
        assertEquals(listOf("Editor", "Coeditor"), version.artistCredits)
        assertEquals(original.title, version.title)
        assertNull(version.mbid)
        assertTrue(version.artistMbids.isEmpty())

        val corrected = original.copy(source = IdentitySource.OVERRIDE)
        assertEquals(corrected, corrected.withVersionArtistCredit())
        val unnamed = original.copy(finalVersionArtists = emptyList())
        assertEquals(unnamed, unnamed.withVersionArtistCredit())
    }

    @Test
    fun `a Last fm scrobble carries every field the API documents, signed`() {
        val (client, seen) = transport("""{"scrobbles":{"@attr":{"accepted":1}}}""")
        val audioscrobbler = AudioscrobblerClient(client, json)
        runBlocking {
            val result = audioscrobbler.scrobble(ScrobbleService.LASTFM, "key", "secret", "session", track())
            assertTrue(result.isSuccess)
        }
        assertEquals(1, seen.size)
        val request = seen.single()
        assertEquals("https://ws.audioscrobbler.com/2.0/", request.url.toString())
        val form = request.form()
        assertEquals("track.scrobble", form["method"])
        assertEquals("key", form["api_key"])
        assertEquals("json", form["format"])
        assertEquals("session", form["sk"])
        // One artist field, no notion of a credit: the FIRST act of the credit is what goes out.
        assertEquals("Dr Donk", form["artist[0]"])
        assertEquals("NUMBA 1 (Czyser & SRG Edit)", form["track[0]"])
        assertEquals("1700000000", form["timestamp[0]"])
        assertEquals("245", form["duration[0]"])
        assertEquals("NUMBA", form["album[0]"])
        assertEquals("b1a9c0e0-0000-4000-8000-00000000abcd", form["mbid[0]"])
        // Last.fm takes one recording id and no per-act ids, so nothing about the credit is sent.
        assertEquals(null, form["artist_mbids[0]"])
        assertEquals(expectedSignature(form, "secret"), form["api_sig"])
        // The client string is what the service uses to complain about a misbehaving client.
        assertTrue(request.header("User-Agent")!!.startsWith("norppa/"))
    }

    @Test
    fun `an ignored Last fm play is reported even when HTTP succeeds`() = runBlocking {
        val (http, _) = transport(
            """{"scrobbles":{"@attr":{"accepted":0,"ignored":1},"scrobble":{"ignoredMessage":{"code":"1"}}}}""",
        )
        val result = AudioscrobblerClient(http, json).scrobble(
            ScrobbleService.LASTFM, "key", "secret", "session", track(),
        )
        assertEquals(1, (result.exceptionOrNull() as? ScrobbleException)?.ignoredCode)
    }

    @Test
    fun `a Libre fm scrobble goes to GNU FM with the same fields`() {
        val (client, seen) = transport("""{"scrobbles":{"@attr":{"accepted":1}}}""")
        val audioscrobbler = AudioscrobblerClient(client, json)
        runBlocking {
            audioscrobbler.scrobble(ScrobbleService.LIBREFM, "key", "secret", "session", track()).getOrThrow()
        }
        val request = seen.single()
        assertEquals("https://libre.fm/2.0/", request.url.toString())
        val form = request.form()
        assertEquals("track.scrobble", form["method"])
        assertEquals("Dr Donk", form["artist[0]"])
        assertEquals(expectedSignature(form, "secret"), form["api_sig"])
    }

    @Test
    fun `the one artist field carries the main act and nothing else`() {
        // What Last.fm and Libre.fm are sent: the first act of the credit, with no guest. A name that
        // holds a separator is a name, so it leaves whole — a split here files the play under half of
        // it, which is an artist page nobody has.
        assertEquals("Dr Donk", track().leadArtist)
        assertEquals("AC/DC", track().copy(artist = "AC/DC", artistCredits = emptyList()).leadArtist)
        assertEquals("Maker+Other", track().copy(artist = "Maker+Other", artistCredits = emptyList()).leadArtist)
        assertEquals("Maker", track().copy(artist = "Maker & Other", artistCredits = emptyList()).leadArtist)
        assertEquals("Maker", track().copy(artist = "Maker feat. Other", artistCredits = emptyList()).leadArtist)
        assertEquals("Maker", track().copy(artist = "Maker ft. Other", artistCredits = emptyList()).leadArtist)
        // The credit list can carry the guest too, and the guest is still not the act the play is by.
        assertEquals("Dr Donk", track().copy(artist = "Dr Donk feat. Invaderz").leadArtist)
    }

    @Test
    fun `the first artist only switch decides what the one artist field carries`() {
        val credit = track().copy(leadArtistOnly = false)
        assertEquals("Dr Donk & Invaderz", credit.leadArtist)
        assertEquals("Dr Donk", credit.copy(leadArtistOnly = true).leadArtist)

        // The switch is the payload's: a scrobble sent with it off really does carry the whole credit.
        val (client, seen) = transport("""{"scrobbles":{"@attr":{"accepted":1}}}""")
        runBlocking {
            AudioscrobblerClient(client, json)
                .scrobble(ScrobbleService.LASTFM, "key", "secret", "session", credit).getOrThrow()
        }
        assertEquals("Dr Donk & Invaderz", seen.single().form()["artist[0]"])
    }

    @Test
    fun `the sheet is told the act the services will file the play under`() {
        // The sheet shows the credit and, beside it, the name a one-artist field gets: a preview that
        // carried only the credit would promise a list to a service that receives one name.
        assertEquals("Dr Donk", ScrobblePreview(artist = "Dr Donk & Invaderz", title = "NUMBA", smart = true).leadArtist)
        assertEquals("Dr Donk", ScrobblePreview(artist = "Dr Donk", title = "NUMBA", smart = true).leadArtist)
    }

    @Test
    fun `now playing sends the track but never a timestamp`() {
        val (client, seen) = transport("""{"nowplaying":{}}""")
        val audioscrobbler = AudioscrobblerClient(client, json)
        runBlocking {
            audioscrobbler.nowPlaying(ScrobbleService.LASTFM, "key", "secret", "session", track()).getOrThrow()
        }
        val form = seen.single().form()
        assertEquals("track.updateNowPlaying", form["method"])
        assertEquals("Dr Donk", form["artist"])
        assertEquals("NUMBA 1 (Czyser & SRG Edit)", form["track"])
        assertEquals("245", form["duration"])
        assertEquals("b1a9c0e0-0000-4000-8000-00000000abcd", form["mbid"])
        assertNull(form["timestamp"])
        assertNull(form["artist[0]"])
    }

    @Test
    fun `an albumless and id-less track still scrobbles`() {
        val (client, seen) = transport("""{"scrobbles":{"@attr":{"accepted":1}}}""")
        val audioscrobbler = AudioscrobblerClient(client, json)
        val bare = track(mbid = null).copy(album = null)
        runBlocking {
            audioscrobbler.scrobble(ScrobbleService.LASTFM, "key", "secret", "session", bare).getOrThrow()
        }
        val form = seen.single().form()
        assertNull("an empty album is not sent as a blank one", form["album[0]"])
        assertNull(form["mbid[0]"])
        assertEquals("Dr Donk", form["artist[0]"])
    }

    @Test
    fun `a ListenBrainz listen carries the metadata and the recording id`() {
        val (client, seen) = transport("""{"status":"ok"}""")
        val listenBrainz = ListenBrainzClient(client, json)
        runBlocking { listenBrainz.submit("token", track()).getOrThrow() }
        val request = seen.single()
        assertEquals("https://api.listenbrainz.org/1/submit-listens", request.url.toString())
        assertEquals("Token token", request.header("Authorization"))
        val body = json.parseToJsonElement(request.text()).jsonObject
        assertEquals("single", body["listen_type"]!!.jsonPrimitive.content)
        val listen = body["payload"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        assertEquals("1700000000", listen["listened_at"]!!.jsonPrimitive.content)
        val metadata = listen["track_metadata"]!!.jsonObject
        // artist_name stays the joined display string; the split happens through artist_mbids.
        assertEquals("Dr Donk & Invaderz", metadata["artist_name"]!!.jsonPrimitive.content)
        assertEquals("NUMBA 1 (Czyser & SRG Edit)", metadata["track_name"]!!.jsonPrimitive.content)
        assertEquals("NUMBA", metadata["release_name"]!!.jsonPrimitive.content)
        val info = metadata["additional_info"]!!.jsonObject
        assertEquals("245000", info["duration_ms"]!!.jsonPrimitive.content)
        assertEquals("GBAYE0000001", info["isrc"]!!.jsonPrimitive.content)
        assertEquals("b1a9c0e0-0000-4000-8000-00000000abcd", info["recording_mbid"]!!.jsonPrimitive.content)
        // The credit's acts, in credit order: what lets the listen map to the recording's own credit.
        assertEquals(
            listOf(
                "13e018c6-ec4d-44a2-95fe-911e123f9484",
                "9cbf5209-7a15-4bfa-b5b7-cd1abb02bcec",
            ),
            (info["artist_mbids"] as kotlinx.serialization.json.JsonArray).map { it.jsonPrimitive.content },
        )
        // artist_names is not a field the server reads, so it is not sent.
        assertNull(info["artist_names"])
        assertEquals("norppa", info["submission_client"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a ListenBrainz listen sends the credit's mbids even without a recording verdict`() {
        // The acts' ids can come from per-act lookups, not only from a settled recording: a multi-act
        // credit is exactly what needs them, and recording_mbid stays absent when none was found.
        val (client, seen) = transport("""{"status":"ok"}""")
        val listenBrainz = ListenBrainzClient(client, json)
        runBlocking { listenBrainz.submit("token", track(mbid = null)).getOrThrow() }
        val body = json.parseToJsonElement(seen.single().text()).jsonObject
        val listen = (body["payload"] as kotlinx.serialization.json.JsonArray)[0].jsonObject
        val metadata = listen["track_metadata"]!!.jsonObject
        assertEquals("Dr Donk & Invaderz", metadata["artist_name"]!!.jsonPrimitive.content)
        val info = metadata["additional_info"]!!.jsonObject
        assertNull(info["recording_mbid"])
        assertEquals(
            listOf(
                "13e018c6-ec4d-44a2-95fe-911e123f9484",
                "9cbf5209-7a15-4bfa-b5b7-cd1abb02bcec",
            ),
            (info["artist_mbids"] as kotlinx.serialization.json.JsonArray).map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `now playing to ListenBrainz means right now, so it carries no timestamp`() {
        val (client, seen) = transport("""{"status":"ok"}""")
        val listenBrainz = ListenBrainzClient(client, json)
        runBlocking { listenBrainz.nowPlaying("token", track()).getOrThrow() }
        val body = json.parseToJsonElement(seen.single().text()).jsonObject
        assertEquals("playing_now", body["listen_type"]!!.jsonPrimitive.content)
        val listen = (body["payload"] as kotlinx.serialization.json.JsonArray)[0].jsonObject
        assertNull(listen["listened_at"])
    }

    @Test
    fun `a retried listen is an import, so it keeps the time it happened`() {
        val (client, seen) = transport("""{"status":"ok"}""")
        val listenBrainz = ListenBrainzClient(client, json)
        runBlocking { listenBrainz.submit("token", track(), importing = true).getOrThrow() }
        val body = json.parseToJsonElement(seen.single().text()).jsonObject
        assertEquals("import", body["listen_type"]!!.jsonPrimitive.content)
        val listen = (body["payload"] as kotlinx.serialization.json.JsonArray)[0].jsonObject
        assertEquals("1700000000", listen["listened_at"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an unregistered MusicBrainz ISRC leaves no candidates`() = runBlocking {
        val (http, requests) = transport(status = 404)
        assertTrue(MusicBrainzClient(http, json).byIsrc("ZZAAA2400000").isEmpty())
        assertEquals(1, requests.size)
    }

    @Test
    fun `a MusicBrainz recording is read with its own id and its credit's ids`() {
        val body = """
            {"recordings":[
              {"id":"F613B932-5C0D-4895-9B86-3C644AB50348","score":100,"title":"Raveworld",
               "length":351000,"disambiguation":"",
               "artist-credit":[
                 {"name":"DJ Distortion","joinphrase":" & ","artist":{"id":"13e018c6-ec4d-44a2-95fe-911e123f9484","name":"DJ Distortion"}},
                 {"name":"MC R.A.W.","joinphrase":" vs ","artist":{"id":"9cbf5209-7a15-4bfa-b5b7-cd1abb02bcec","name":"MC R.A.W."}},
                 {"name":"Bass-D & King Matthew","joinphrase":"","artist":{"id":"not-a-uuid","name":"Bass-D & King Matthew"}}
               ]},
              {"id":"","score":90,"title":"","artist-credit":[]}
            ]}
        """.trimIndent()
        val (client, _) = transport(body)
        val musicBrainz = MusicBrainzClient(client, json)
        val hits = runBlocking { musicBrainz.searchRecordings("""recording:"Raveworld"""") }
        val hit = hits.single()
        // A MusicBrainz id is a 36-character UUID, written in lower case.
        assertEquals("f613b932-5c0d-4895-9b86-3c644ab50348", hit.mbid)
        assertEquals(
            listOf(
                "13e018c6-ec4d-44a2-95fe-911e123f9484",
                "9cbf5209-7a15-4bfa-b5b7-cd1abb02bcec",
            ),
            hit.artistMbids,
        )
        assertEquals("DJ Distortion & MC R.A.W. vs Bass-D & King Matthew", hit.artist)
    }

    @Test
    fun `a MusicBrainz search asks with both fields and a client string with a contact`() {
        val (client, seen) = transport("""{"recordings":[]}""")
        val musicBrainz = MusicBrainzClient(client, json)
        runBlocking { musicBrainz.searchRecordings("""recording:"NUMBA 1" AND artist:"Dr Donk"""") }
        val request = seen.single()
        assertEquals("https://musicbrainz.org/ws/2/recording", request.url.toString().substringBefore('?'))
        assertEquals("""recording:"NUMBA 1" AND artist:"Dr Donk"""", request.url.queryParameter("query"))
        assertEquals("json", request.url.queryParameter("fmt"))
        // A search already carries credits and releases, and does not take `inc`.
        assertNull(request.url.queryParameter("inc"))
        // MusicBrainz asks for a client string with somewhere to send a complaint.
        assertTrue(request.header("User-Agent")!!.contains("https://"))
    }

    @Test
    fun `a recording answer carries its releases with what kind they are`() {
        val (client, _) = transport(
            """{"recordings":[{"id":"b1a9c0e0-0000-4000-8000-00000000abcd","title":"NUMBA 1","length":245000,""" +
                """"artist-credit":[{"name":"Dr Donk","joinphrase":"","artist":{"id":"13e018c6-ec4d-44a2-95fe-911e123f9484","name":"Dr Donk"}}],""" +
                """"releases":[""" +
                """{"id":"c1a9c0e0-0000-4000-8000-00000000aaa2","title":"Chartmix","status":"Official","date":"1997",""" +
                """"release-group":{"id":"g2","primary-type":"Album","secondary-types":["DJ-mix"]}},""" +
                """{"id":"c1a9c0e0-0000-4000-8000-00000000aaa1","title":"NUMBA","status":"Official","date":"1998-05-12",""" +
                """"release-group":{"id":"g1","primary-type":"Album"}}""" +
                "]}]}",
        )
        val hit = runBlocking { MusicBrainzClient(client, json).searchRecordings("""recording:"NUMBA 1"""") }.single()
        assertEquals(2, hit.releases.size)
        // The mix came out first, but it is not what the recording belongs to.
        assertEquals("NUMBA", albumFor("Dr Donk", hit.releases)?.title)
    }

    @Test
    fun `a search-hint alias matched through the client is not an exact name`() {
        val (client, _) = transport(
            """{"artists":[{"id":"13e018c6-ec4d-44a2-95fe-911e123f9484","name":"Led Zeppelin","score":100,""" +
                """"aliases":[{"name":"Led Zepplin","type":"Search hint"}]}]}""",
        )
        val found = runBlocking { MusicBrainzClient(client, json).artistNamed("Led Zepplin") }
        // The misspelling redirects to the act: it exists and is spelled "Led Zeppelin", but the
        // written form is not canonical and must not be blessed as exact.
        assertEquals("Led Zeppelin", found?.name)
        assertEquals(false, found?.exact)
        assertEquals(true, found?.viaSearchHint)
    }

    @Test
    fun `a real-name alias matched through the client is exact`() {
        val (client, _) = transport(
            """{"artists":[{"id":"13e018c6-ec4d-44a2-95fe-911e123f9484","name":"Led Zeppelin","score":100,""" +
                """"aliases":[{"name":"Zeppelin","type":"Artist name"}]}]}""",
        )
        val found = runBlocking { MusicBrainzClient(client, json).artistNamed("Zeppelin") }
        assertEquals(true, found?.exact)
        assertEquals(false, found?.viaSearchHint)
    }

    @Test
    fun `a ListenBrainz listen carries tags and the release id next to the recording id`() {
        val (client, seen) = transport("""{"status":"ok"}""")
        val listenBrainz = ListenBrainzClient(client, json)
        val withRelease = track().copy(
            releaseMbid = "c1a9c0e0-0000-4000-8000-00000000aaa1",
            tags = listOf("drum and bass"),
        )
        runBlocking { listenBrainz.submit("token", withRelease).getOrThrow() }
        val body = json.parseToJsonElement(seen.single().text()).jsonObject
        val listen = body["payload"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        val info = listen["track_metadata"]!!.jsonObject["additional_info"]!!.jsonObject
        assertEquals("c1a9c0e0-0000-4000-8000-00000000aaa1", info["release_mbid"]!!.jsonPrimitive.content)
        assertEquals(
            "drum and bass",
            (info["tags"]!! as kotlinx.serialization.json.JsonArray)[0].jsonPrimitive.content,
        )
    }

    @Test
    fun `a release id without a recording id is never sent`() {
        val (client, seen) = transport("""{"status":"ok"}""")
        val listenBrainz = ListenBrainzClient(client, json)
        // A release id on its own says nothing about which recording played; it rides the recording id.
        val orphaned = track(mbid = null).copy(releaseMbid = "c1a9c0e0-0000-4000-8000-00000000aaa1")
        runBlocking { listenBrainz.submit("token", orphaned).getOrThrow() }
        val body = json.parseToJsonElement(seen.single().text()).jsonObject
        val listen = body["payload"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        val info = listen["track_metadata"]!!.jsonObject["additional_info"]!!.jsonObject
        assertNull(info["release_mbid"])
        assertNull(info["recording_mbid"])
    }
}
