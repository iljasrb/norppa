package app.norppa.data.remote

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import retrofit2.Retrofit

class SoundCloudSessionTest {
    @Test
    fun `a signed-in page can supply an OAuth token without an OAuth cookie`() {
        val token = "example-OAuth-token-for-testing"
        assertNull(oauthTokenFromCookies("session=123; other=abc"))
        assertEquals(token, oauthTokenFromHeader("OAuth $token"))
        assertEquals(token, oauthTokenFromCookies("session=123; oauth_token=$token; other=abc"))
        assertNull(oauthTokenFromHeader("Basic $token"))
    }

    @Test
    fun `loading a playlist before editing uses a full account-only read`() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            assertEquals("/playlists/123", request.url.encodedPath)
            assertEquals("full", request.url.queryParameter("representation"))
            assertSame(AccountRead, request.tag(AccountRead::class.java))
            okhttp3.Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .body("".toResponseBody())
                .build()
        }.build()
        val api = Retrofit.Builder()
            .baseUrl("https://api-v2.soundcloud.com/")
            .client(client)
            .build()
            .create(SoundCloudApi::class.java)

        assertEquals(401, api.playlistForEdit(123L).code())
    }
}
