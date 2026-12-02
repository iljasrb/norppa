package app.norppa.ui.components

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The play/like/follower counts printed under every title.
 *
 * The three-decimal trim is the part that breaks: `"1.0M".replace(".0M", "M")` only matches when the
 * separator is a dot, so a locale that prints `1,0M` used to show the decimal it was written to hide.
 * The last test states that directly, by formatting under one.
 */
class FormatCountTest {

    private val original: Locale = Locale.getDefault()

    @After
    fun restoreLocale() {
        Locale.setDefault(original)
    }

    @Test
    fun countsUnderAThousandPrintInFull() {
        assertEquals("0", formatCount(0L))
        assertEquals("7", formatCount(7L))
        assertEquals("999", formatCount(999L))
        assertEquals("0", formatCount(null))
    }

    @Test
    fun thousandsKeepOneDecimalAndDropItWhenRound() {
        assertEquals("1K", formatCount(1_000L))
        assertEquals("1.5K", formatCount(1_500L))
        assertEquals("21.3K", formatCount(21_267L))
        assertEquals("999.9K", formatCount(999_949L))
    }

    @Test
    fun millionsKeepOneDecimalAndDropItWhenRound() {
        assertEquals("1M", formatCount(1_000_000L))
        assertEquals("2.5M", formatCount(2_500_000L))
    }

    /** A comma decimal separator must not survive into the trim. */
    @Test
    fun theTrimHoldsInALocaleThatWritesCommas() {
        Locale.setDefault(Locale.GERMANY)
        assertEquals("1M", formatCount(1_000_000L))
        assertEquals("1K", formatCount(1_000L))
        assertEquals("1.5K", formatCount(1_500L))
    }
}
