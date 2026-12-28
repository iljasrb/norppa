package app.norppa.data.lyrics

import app.norppa.data.local.LyricsEntity
import app.norppa.data.local.NorppaDb
import java.lang.reflect.Proxy
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class LyricsRefreshTest {
    @Test fun exactArtistOutranksCollaboratorAndRejectsSubstrings() {
        fun entry(name: String, seconds: Double = 200.0) = LrcLibEntry("Song", name, seconds, false, name)
        fun best(name: String, vararg hits: LrcLibEntry) = bestLyrics(hits.toList(), name, "Song", 200000)
        assertNull(best("Moon", entry("Moonlight")))
        assertNull(best("ABBA", entry("AB")))
        assertEquals("Moon", best("Moon feat. Star", entry("Moon")))
        assertEquals("Moon & Star", best("Moon & Star", entry("Moon"), entry("Moon & Star", 202.0)))
    }

    @Test fun cachedLinesSurviveOutageAndUpgradeToWords() = runBlocking {
        var row: LyricsEntity? = null
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(NorppaDb::class.java)) { _, method, args ->
            when (method.name) {
                "lyrics" -> row
                "putLyrics" -> { row = args[0] as LyricsEntity; Unit }
                else -> error(method.name)
            }
        } as NorppaDb
        var online = true
        var words = false
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            if (!online) throw IOException("offline")
            val body = if (chain.request().url.host == "lrclib.net") {
                """[{"trackName":"Song","artistName":"Moon","duration":60,"syncedLyrics":"[00:01]Test"}]"""
            } else if (!words) "{}" else buildJsonObject {
                put("ttml", """<tt><body dur="60s"><p begin="1s" end="2s"><span begin="1s" end="2s">Test</span></p></body></tt>""")
            }.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val repo = LyricsRepository(client, Json, db)
        var previews = 0
        suspend fun load() = repo.of(1, "Moon", "Song", 60000, byWord = true) {
            assertFalse(it.byWord)
            previews++
        }!!
        assertFalse(load().byWord)
        assertFalse(load().byWord)
        assertEquals(2, requests)
        row = row!!.copy(fetchedAt = 0)
        online = false
        assertFalse(load().byWord)
        assertEquals(0L, row!!.fetchedAt)
        online = true
        words = true
        assertTrue(load().byWord)
        assertEquals(2, previews)
        assertTrue(load().byWord)
        assertEquals(4, requests)
    }
}
