package app.norppa.data.scrobble

import app.norppa.data.ScrobbleDelivery
import app.norppa.data.ScrobbleDelivery.FAILED
import app.norppa.data.ScrobbleDelivery.IGNORED
import app.norppa.data.ScrobbleDelivery.REFUSED
import app.norppa.data.ScrobbleDelivery.SIGN_IN_REQUIRED
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which failures cost a play its place in the queue. Only a refusal that cannot change may. */
class ScrobbleAnswerTest {

    private fun api(code: Int) = scrobbleAnswer(ScrobbleException("no", apiError = code)).delivery
    private fun http(code: Int) = scrobbleAnswer(ScrobbleException("no", httpStatus = code)).delivery
    private fun ignored(code: Int) = scrobbleAnswer(ScrobbleException("no", ignoredCode = code)).delivery

    private fun assertAll(expected: ScrobbleDelivery, codes: List<Int>, answer: (Int) -> ScrobbleDelivery) =
        codes.forEach { assertEquals("code $it", expected, answer(it)) }

    @Test fun `a lost connection waits`() = assertEquals(FAILED, scrobbleAnswer(IOException("reset")).delivery)

    @Test fun `an outage and a rate limit wait`() {
        assertAll(FAILED, listOf(8, 11, 16, 29), ::api)
        assertAll(FAILED, listOf(408, 429, 500, 502, 503), ::http)
    }

    @Test fun `a refused sign-in waits for the listener`() {
        assertAll(SIGN_IN_REQUIRED, listOf(4, 9, 10, 13, 26), ::api)
        assertAll(SIGN_IN_REQUIRED, listOf(401, 403), ::http)
    }

    @Test fun `a submission the service cannot read is final`() {
        assertAll(REFUSED, listOf(6, 7), ::api)
        assertAll(REFUSED, listOf(400, 413, 422), ::http)
    }

    @Test fun `an unknown error is never final`() {
        assertEquals(FAILED, api(999))
        assertEquals(FAILED, http(418))
    }

    @Test fun `an ignored play is final unless only today's allowance is used up`() {
        assertAll(IGNORED, listOf(1, 2, 3, 4), ::ignored)
        assertEquals(FAILED, ignored(5))
    }

    @Test fun `the service's own wait is kept`() {
        val answer = scrobbleAnswer(ScrobbleException("busy", httpStatus = 429, retryAfterMs = 90_000))
        assertEquals(90_000L, answer.retryAfterMs)
    }

    @Test fun `the delay doubles up to half an hour`() {
        assertEquals(listOf(30L, 60L, 120L, 240L), (1..4).map { retryDelayMs(it) / 1000 })
        assertEquals(RETRY_MAX_MS, retryDelayMs(50))
    }
}
