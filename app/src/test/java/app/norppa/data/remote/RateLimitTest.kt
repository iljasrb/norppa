package app.norppa.data.remote

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RateLimitTest {

    private var now = 1_000_000L
    private val limit = RateLimit { now }

    @Test fun `the break grows while refusals keep coming`() {
        val waits = List(6) {
            limit.hit(null)
            val wait = limit.remainingMs()
            now += wait + 3_000
            wait
        }
        assertEquals(listOf(5_000L, 15_000L, 45_000L, 120_000L, 300_000L, 300_000L), waits)
    }

    @Test fun `requests refused together count once`() {
        repeat(5) { limit.hit(null) }
        assertEquals(5_000L, limit.remainingMs())
    }

    @Test fun `a quiet spell starts over`() {
        repeat(3) { limit.hit(null); now += 60_000 }
        now += 11 * 60_000
        limit.hit(null)
        assertEquals(5_000L, limit.remainingMs())
    }

    @Test fun `what the server asks for is used and never shortens a break`() {
        limit.hit(30_000)
        assertEquals(30_000L, limit.remainingMs())
        limit.hit(2_000)
        assertEquals(30_000L, limit.remainingMs())
    }

    private class Wire(val limit: RateLimit, vararg val codes: Int, val retryAfter: String? = null) {
        var sent = 0
        private val client = OkHttpClient.Builder()
            .addInterceptor(RateLimitInterceptor(limit, patienceMs = 1_500))
            .addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
                    .code(codes[sent++]).body("".toResponseBody())
                    .apply { retryAfter?.let { header("Retry-After", it) } }
                    .build()
            }
            .build()

        fun ask(path: String = "/me", post: Boolean = false): Int = client.newCall(
            Request.Builder().url("https://example.test$path")
                .apply { if (post) post("".toRequestBody()) }.build(),
        ).execute().use { it.code }
    }

    private fun live() = RateLimit(System::currentTimeMillis)

    @Test fun `a read waits out a short break and is asked again`() {
        val wire = Wire(live(), 429, 200, retryAfter = "1")
        assertEquals(200, wire.ask())
        assertEquals(2, wire.sent)
    }

    @Test fun `nothing is sent during a long break`() {
        val wire = Wire(live(), 429, 200, retryAfter = "60")
        assertEquals(429, wire.ask())
        assertEquals(429, wire.ask())
        assertEquals(1, wire.sent)
    }

    @Test fun `a write is not repeated`() {
        val wire = Wire(live(), 429, 200, retryAfter = "1")
        assertEquals(429, wire.ask(post = true))
        assertEquals(1, wire.sent)
    }

    @Test fun `stream lookups keep their own allowance`() {
        val wire = Wire(live().apply { hit(60_000) }, 429, 200)
        assertEquals(429, wire.ask("/media/1/stream"))
        assertEquals(200, wire.ask("/media/1/stream"))
    }

    @Test fun `retry-after is seconds or a date`() {
        assertEquals(7_000L, retryAfterMs(" 7 "))
        assertEquals(5_000L, retryAfterMs("Thu, 01 Jan 1970 00:00:05 GMT", now = 0))
        assertNull(retryAfterMs("soon"))
    }
}
