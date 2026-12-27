package app.norppa.data.remote

import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class SessionRenewalTest {
    private val token = "example-test-access-token-1234567"
    private val owner = Account(41, token)

    @Test fun onlyAnAccountRejectionIsEvidenceOfExpiry() {
        for (code in listOf(0, 302, 400, 403, 429, 500, 503)) {
            assertEquals(Identity.UNKNOWN, identity(code, "", 41))
        }
        assertEquals(Identity.UNKNOWN, identity(200, "<html>", 41))
        assertEquals(Identity.UNKNOWN, identity(200, "{}", 41))
        assertEquals(Identity.REJECTED, identity(401, "", 41))
        assertEquals(Identity.MATCH, identity(200, """{"id":41}""", 41))
        assertEquals(Identity.DIFFERENT, identity(200, """{"id":42}""", 41))
    }

    @Test fun aLateResponseCannotReplaceAnotherAccountOrNewToken() {
        val accounts = Sessions().signedIn(owner)
        assertTrue(accounts.owns(owner))
        assertFalse(accounts.signedOut(41).owns(owner))
        assertFalse(accounts.signedIn(Account(42, token)).owns(owner))
        assertFalse(accounts.signedIn(owner.copy(token = "new")).owns(owner))
        assertFalse(accounts.switchedTo(GUEST).owns(owner))
        assertFalse(accounts.toString().contains(token))
    }

    @Test fun apiRequestsExcludeRefreshAndStaleAccessCookies() {
        val raw = "sid=value; oauth_token=old; oauth_refresh_token=private=; oauth_token=older"
        assertEquals("sid=value; oauth_token=$token", apiCookies(raw, token))
        assertEquals("private=", cookieValue(raw, "oauth_refresh_token"))
        assertNull(apiCookies(null, token))
        val restored = cookiesToSet(mapOf("https://m.soundcloud.com" to raw,
            "https://soundcloud.com" to "sid=value"))
        val secret = restored.single { it.second.startsWith("oauth_refresh_token=") }
        assertTrue(secret.second.contains("Secure") && secret.second.contains("HttpOnly"))
        assertFalse(secret.second.contains("Domain="))
    }

    @Test fun splitMobileCookiesNeverCombineDifferentAccounts() {
        val split = mapOf("mobile" to "oauth_refresh_token=renew", "site" to "oauth_token=$token")
        assertEquals("renew", pairedRefresh(split, token))
        assertNull(pairedRefresh(split, "other"))
        assertNull(pairedRefresh(split + ("mobile" to "oauth_token=another-test-access-token; oauth_refresh_token=renew"), token))
        assertNull(pairedRefresh(split + ("third" to "oauth_refresh_token=ambiguous"), token))
    }

    @Test fun clientHintDoesNotAuthorizeAnIdentity() {
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"client_id":"test_client_1","id":41}""".toByteArray())
        assertEquals("test_client_1", tokenClientId("header.$payload.signature"))
        assertNull(tokenClientId("opaque"))
        assertNull(tokenClientId("header.invalid.signature"))
        assertEquals(Identity.DIFFERENT, identity(200, """{"id":42}""", 41))
    }

    @Test fun expiryTimeOnlySchedulesRenewal() {
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"exp":1000}""".toByteArray())
        val access = "header.$payload.signature"
        assertFalse(dueSoon(access, 600))
        assertTrue(dueSoon(access, 900))
        assertFalse(dueSoon(access, 1001))
        assertFalse(dueSoon("opaque", 900))
    }

    @Test fun onlyInvalidGrantIsDefinitive() {
        assertSame(Grant.Invalid, parseGrant(400, """{"error":"invalid_grant"}"""))
        assertSame(Grant.Unavailable, parseGrant(400, """{"error":"invalid_client"}"""))
        assertSame(Grant.Unavailable, parseGrant(503, """{"error":"invalid_grant"}"""))
        assertSame(Grant.Unavailable, parseGrant(200, """{"access_token":null}"""))
        assertSame(Grant.Unavailable, parseGrant(200, """{"access_token":"$token;extra=x"}"""))
        val result = parseGrant(200, """{"access_token":"$token","refresh_token":"rotated"}""") as Grant.Rotated
        assertEquals(token, result.access)
        assertEquals("rotated", result.refresh)
        val saved = Json.encodeToString(Grant.Rotated.serializer(), result)
        assertEquals(result.refresh, Json.decodeFromString(Grant.Rotated.serializer(), saved).refresh)
        assertNull((parseGrant(200, """{"access_token":"$token"}""") as Grant.Rotated).refresh)
    }

    @Test fun fixedEndpointsAndNoCredentialMixing() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertTrue(request.url.isHttps)
            assertNull(request.header("Cookie"))
            assertFalse(request.url.toString().contains("renewal-secret"))
            val body = if (calls++ == 0) {
                assertEquals("https://secure.soundcloud.com/oauth/token", request.url.toString())
                assertEquals("POST", request.method)
                assertNull(request.header("Authorization"))
                val form = requireNotNull(request.body)
                assertTrue(form.isOneShot())
                val bytes = okio.Buffer()
                form.writeTo(bytes)
                assertEquals("grant_type=refresh_token&client_id=app&refresh_token=renewal-secret", bytes.readUtf8())
                """{"access_token":"$token","refresh_token":"new"}"""
            } else {
                assertEquals("https://api-v2.soundcloud.com/me?client_id=app", request.url.toString())
                assertEquals("OAuth $token", request.header("Authorization"))
                """{"id":41}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val renewal = SessionRenewal(client)
        val result = renewal.rotate("renewal-secret", "app") as Grant.Rotated
        assertEquals(Identity.MATCH, renewal.verify(owner.id, result.access, "app"))
        assertEquals(2, calls)
    }

    @Test fun outageLeavesSessionRecoverable() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build()
        val renewal = SessionRenewal(client)
        assertSame(Grant.Unavailable, renewal.rotate("secret", "app"))
        assertEquals(Identity.UNKNOWN, renewal.verify(41, token, "app"))
    }
}
