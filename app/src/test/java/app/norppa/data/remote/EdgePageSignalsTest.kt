package app.norppa.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The classifier behind "the edge is blocking writes" may only say so on positive evidence, so the cases
 * that matter are the ones where it must *not* claim a block.
 *
 * Both templates carry DataDome's support form, so `hasTemplateNotice` alone means nothing; what separates
 * them is whether the page offers something to answer, and whether it has had time to mount it.
 */
class EdgePageSignalsTest {

    private val settled = EdgePageSignals.SETTLE_MS + 500

    @Test
    fun `the blocked template is recognised`() {
        // Measured on device: the page that refuses writes carries the support form and, after settling,
        // nothing to answer.
        val page = EdgePageSignals(
            loaded = true,
            hasAnswerableWidget = false,
            hasTemplateNotice = true,
            settledMs = settled,
            title = "You have been blocked",
        )
        assertEquals(EdgePage.BLOCKED, page.page)
    }

    @Test
    fun `the slider is a challenge, not a block`() {
        val page = EdgePageSignals(
            loaded = true,
            hasAnswerableWidget = true,
            hasTemplateNotice = true,
            settledMs = 400,
        )
        assertEquals(EdgePage.CHALLENGE, page.page)
    }

    @Test
    fun `a page that is still loading decides nothing`() {
        val page = EdgePageSignals(
            loaded = false,
            hasAnswerableWidget = false,
            hasTemplateNotice = false,
            settledMs = 9_000,
        )
        assertEquals(EdgePage.UNDECIDED, page.page)
    }

    @Test
    fun `a widget that has not mounted yet decides nothing`() {
        // The whole point of the settle window: the support form is there, the widget may still be coming.
        val page = EdgePageSignals(
            loaded = true,
            hasAnswerableWidget = false,
            hasTemplateNotice = true,
            settledMs = 800,
        )
        assertEquals(EdgePage.UNDECIDED, page.page)
    }

    @Test
    fun `an unrecognised page decides nothing even after settling`() {
        // A translated or restyled template must leave the check on screen rather than pull it away with a
        // claim the app cannot support.
        val page = EdgePageSignals(
            loaded = true,
            hasAnswerableWidget = false,
            hasTemplateNotice = false,
            settledMs = 9_000,
            title = "…",
        )
        assertEquals(EdgePage.UNDECIDED, page.page)
    }
}
