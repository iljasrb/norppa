package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.TitleParser
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The cache that hands out the parser.
 *
 * This exists because of a bug that shipped: building the parser needs the model, and the first
 * version called `model()` from inside `parser()`'s lock. A [kotlinx.coroutines.sync.Mutex] is not
 * reentrant, so the first scrobble of the process waited for itself forever — no scrobble was sent
 * and the player's reasoning panel never appeared, with nothing in the log to say why. Every test here
 * runs under a timeout so that mistake fails the build instead of the phone.
 */
class ParserCacheTest {

    private val deadline = 2_000L

    @Test
    fun `asking for the parser builds it instead of waiting for itself`() = runBlocking {
        val cache = ParserCache(buildModel = { ScrobbleModel() }, buildParser = { TitleParser(it) })
        val parser = withTimeout(deadline) { cache.parser() }
        assertNotNull(parser)
    }

    @Test
    fun `the model is built once and the parser is kept`() = runBlocking {
        var builds = 0
        val cache = ParserCache(
            buildModel = { builds++; ScrobbleModel() },
            buildParser = { TitleParser(it) },
        )
        val first = withTimeout(deadline) { cache.parser() }
        val second = withTimeout(deadline) { cache.parser() }
        assertSame("the parser is built once", first, second)
        assertEquals("one model build", 1, builds)
    }

    @Test
    fun `the model is not built twice when the parser needs it`() = runBlocking {
        var builds = 0
        val cache = ParserCache(
            buildModel = { builds++; ScrobbleModel() },
            buildParser = { TitleParser(it) },
        )
        withTimeout(deadline) { cache.model() }
        withTimeout(deadline) { cache.parser() }
        withTimeout(deadline) { cache.model() }
        assertEquals("one model build across both calls", 1, builds)
    }

    @Test
    fun `the corpus moving rebuilds both`() = runBlocking {
        var builds = 0
        val cache = ParserCache(
            buildModel = { builds++; ScrobbleModel() },
            buildParser = { TitleParser(it) },
        )
        val first = withTimeout(deadline) { cache.parser() }
        cache.invalidate()
        val second = withTimeout(deadline) { cache.parser() }
        assertNotSame("a new parser after invalidate", first, second)
        assertEquals("two builds", 2, builds)
        assertEquals(true, cache.built)
    }
}
