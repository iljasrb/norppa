package app.norppa.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionsTest {
    private val one = Account(1, "token-one", username = "one")
    private val two = Account(2, "token-two", username = "two")
    private val both = Sessions().signedIn(one).signedIn(two)

    @Test
    fun `the account that signs in is the one in use`() {
        assertEquals(listOf(one, two), both.accounts)
        assertEquals(two, both.active)
    }

    @Test
    fun `signing in again renews the account in its place`() {
        val renewed = both.signedIn(one.copy(token = "token-new"))
        assertEquals(listOf("token-new", "token-two"), renewed.accounts.map { it.token })
        assertEquals(1L, renewed.profile)
    }

    @Test
    fun `a guest keeps the accounts but uses none`() {
        val guest = both.switchedTo(GUEST)
        assertNull(guest.active)
        assertTrue(guest.guest)
        assertEquals(one, guest.switchedTo(1).active)
    }

    @Test
    fun `an unknown account cannot be switched to`() = assertEquals(both, both.switchedTo(3))

    @Test
    fun `signing out of the account in use moves on to the next`() {
        val left = both.signedOut(2)
        assertEquals(one, left.active)
        val nobody = left.signedOut(1)
        assertEquals(GUEST, nobody.profile)
        assertFalse(nobody.guest)
    }

    @Test
    fun `signing out of another account changes nothing for the one in use`() =
        assertEquals(two, both.signedOut(1).active)
}

class CookieVaultTest {
    private val mobile = "https://m.soundcloud.com"
    private val site = "https://soundcloud.com"

    @Test
    fun `cookies go back to where they came from`() {
        val set = cookiesToSet(mapOf(mobile to "id=1; oauth_token=abc=; datadome=x", site to "id=1; datadome=x"))
        assertEquals(2, set.size)
        val (shared, own) = set
        assertTrue(shared.second.startsWith("id=1; Domain=.soundcloud.com;"))
        assertEquals(mobile, own.first)
        assertTrue(own.second.startsWith("oauth_token=abc=; Path=/"))
        assertFalse(own.second.contains("Domain="))
    }

    @Test
    fun `a jar nobody kept sets nothing`() = assertEquals(emptyList<Any>(), cookiesToSet(emptyMap()))
}
