package app.norppa.data.scrobble

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayCountTest {

    /** How much each play heard, for stretches of a track in seconds, played one after the other. */
    private fun plays(vararg stretches: IntRange, everyMs: Long = 500): List<Long> {
        val plays = mutableListOf(PlayCount())
        for (stretch in stretches) {
            var at = stretch.first * 1_000L + everyMs
            while (at <= stretch.last * 1_000L) {
                if (plays.last().startsAgainAt(at)) plays += PlayCount()
                plays.last().moveTo(at, playing = true)
                at += everyMs
            }
        }
        return plays.map { it.listenedMs / 1_000 }
    }

    @Test fun `a track played through is one play`() = assertEquals(listOf(240L), plays(0..240))

    @Test fun `rewinding stays in the same play`() {
        assertEquals(1, plays(0..125, 110..240).size)
        assertEquals(1, plays(0..110, 95..180, 165..240).size)
    }

    @Test fun `skipping ahead is not listening`() = assertEquals(1, plays(0..10, 180..240).size)

    @Test fun `starting over is another play`() {
        assertEquals(listOf(240L, 240L), plays(0..240, 0..240))
        assertEquals(listOf(100L, 240L), plays(0..100, 0..240))
    }

    @Test fun `a receiver that reports seldom is still heard`() {
        assertEquals(listOf(240L, 240L), plays(0..240, 0..240, everyMs = 3_000))
    }

    @Test fun `a pause is not listening`() {
        val count = PlayCount()
        count.moveTo(1_000, playing = true)
        count.moveTo(2_000, playing = false)
        assertEquals(1_000L, count.listenedMs)
    }
}
