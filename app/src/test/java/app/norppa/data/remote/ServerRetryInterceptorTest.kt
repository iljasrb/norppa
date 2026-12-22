package app.norppa.data.remote

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerRetryInterceptorTest {

    /** The final status and how many requests reached the wire, answering with [codes] in turn. */
    private fun run(vararg codes: Int, path: String = "/me", post: Boolean = false): Pair<Int, Int> {
        var sent = 0
        val client = OkHttpClient.Builder()
            .addInterceptor(ServerRetryInterceptor(delayMs = 0))
            .addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
                    .code(codes[sent++]).body("".toResponseBody()).build()
            }
            .build()
        val request = Request.Builder().url("https://example.test$path")
            .apply { if (post) post("".toRequestBody()) }.build()
        return client.newCall(request).execute().use { it.code } to sent
    }

    @Test fun `a read is asked again once`() {
        assertEquals(200 to 2, run(503, 200))
        assertEquals(502 to 2, run(503, 502, 200))
    }

    @Test fun `writes, stream lookups and other refusals are not`() {
        assertEquals(503 to 1, run(503, 200, post = true))
        assertEquals(503 to 1, run(503, 200, path = "/media/soundcloud:tracks:1/stream"))
        assertEquals(429 to 1, run(429, 200))
        assertEquals(500 to 1, run(500, 200))
    }
}
