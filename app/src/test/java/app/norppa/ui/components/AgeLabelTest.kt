package app.norppa.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * The comment list prints how old each comment is, so the arithmetic has to hold at every boundary
 * and it has to survive whatever SoundCloud sends.
 */
class AgeLabelTest {

    private val now = Instant.parse("2026-12-01T12:00:00.000Z").toEpochMilli()

    private fun ago(iso: String) = formatAge(iso, now)

    @Test
    fun readsSecondsMinutesHours() {
        assertEquals("now", ago("2026-12-01T11:59:30.000Z"))
        assertEquals("now", ago("2026-12-01T12:00:00.000Z"))
        assertEquals("1m", ago("2026-12-01T11:59:00.000Z"))
        assertEquals("59m", ago("2026-12-01T11:01:00.000Z"))
        assertEquals("1h", ago("2026-12-01T11:00:00.000Z"))
        assertEquals("23h", ago("2026-11-30T13:00:00.000Z"))
    }

    @Test
    fun readsDaysWeeksMonthsYears() {
        assertEquals("1d", ago("2026-11-30T12:00:00.000Z"))
        assertEquals("6d", ago("2026-11-25T12:00:00.000Z"))
        assertEquals("1w", ago("2026-11-24T12:00:00.000Z"))
        assertEquals("4w", ago("2026-11-03T12:00:00.000Z"))
        assertEquals("1mo", ago("2026-11-01T12:00:00.000Z"))
        assertEquals("11mo", ago("2026-01-02T12:00:00.000Z"))
        assertEquals("2y", ago("2024-11-30T12:00:00.000Z"))
    }

    /** A phone clock behind the server's must not print a negative age. */
    @Test
    fun clampsTheFutureToNow() {
        assertEquals("now", ago("2026-12-01T12:00:30.000Z"))
    }

    /** api-v2 and the web player both send offsets, not only `Z`. */
    @Test
    fun acceptsAnOffset() {
        assertEquals("2h", ago("2026-12-01T12:00:00+02:00"))
    }

    @Test
    fun showsNothingWhenThereIsNoDate() {
        assertNull(formatAge(null, now))
        assertNull(formatAge("", now))
        assertNull(formatAge("not a date", now))
    }
}
