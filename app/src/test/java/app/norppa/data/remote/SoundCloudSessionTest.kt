package app.norppa.data.remote

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
    fun `a session scoped to the mobile site is found`() {
        val token = "example-OAuth-token-for-testing"
        val jar = mapOf(
            "https://soundcloud.com" to "sc_anonymous_id=1",
            "https://m.soundcloud.com" to "sc_anonymous_id=1; oauth_token=$token; oauth_refresh_token=secret",
        )
        assertEquals(WebSession(token, "sc_anonymous_id=1; oauth_token=$token"), webSession(null, jar::get))
        assertNull(webSession(token, jar::get))
    }

    @Test
    fun `a refused token on one site does not hide a new one on the other`() {
        val old = "example-OAuth-token-refused"
        val new = "example-OAuth-token-accepted"
        val jar = mapOf(
            "https://m.soundcloud.com" to "oauth_token=$old",
            "https://soundcloud.com" to "oauth_token=$new",
        )
        assertEquals(new, webSession(old, jar::get)?.token)
        assertEquals(old, webSession(null, jar::get)?.token)
    }

    @Test
    fun `only SoundCloud's own APIs are read for a session`() {
        assertTrue(carriesWebSession("https", "api-mobi.soundcloud.com"))
        assertTrue(carriesWebSession("https", "api-v2.soundcloud.com"))
        assertFalse(carriesWebSession("http", "api-mobi.soundcloud.com"))
        assertFalse(carriesWebSession("https", "example.com"))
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
