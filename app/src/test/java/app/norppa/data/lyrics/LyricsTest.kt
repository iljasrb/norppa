package app.norppa.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsTest {

    @Test fun `lines are timed, sorted, and may repeat`() {
        val lyrics = parseLrc("[ar:Maker]\n[00:12.50]One\n[00:20.5][00:05]<00:05.10>Two\n[00:30.123]\nnothing")!!
        assertEquals(listOf(5_000L to "Two", 12_500L to "One", 20_500L to "Two", 30_123L to ""), lyrics.lines.map { it.atMs to it.text })
        assertEquals(listOf(-1, 0, 1, 3), listOf(4_999L, 5_000L, 13_000L, 99_000L).map(lyrics::at))
    }

    @Test fun `words without times are no use here`() {
        assertNull(parseLrc("One\nTwo"))
        assertNull(parseLrc("[00:01.00]\n[00:02.00]"))
        assertNull(parseLrc(""))
    }

    private fun entry(title: String = "Song", artist: String = "Maker", seconds: Double = 200.0, lrc: String? = "x", instrumental: Boolean = false) =
        LrcLibEntry(title, artist, seconds, instrumental, lrc)

    @Test fun fuzzyTitleKeepsArtistTimingAndVersionChecks() {
        fun find(vararg hits: LrcLibEntry) = bestLyrics(hits.toList(), "Maker", "Nightfall (Official Audio)", 200_000)
        val typo = entry(title = "Nightfal")
        assertEquals("x", find(typo))
        assertEquals("exact", find(typo, entry(title = "Nightfall", seconds = 201.0, lrc = "exact")))
        assertNull(find(typo.copy(artistName = "Other"), typo.copy(duration = 204.0), entry(title = "Nightfall Live")))
        assertNull(best(entry(title = "Sang")))
    }

    private fun best(vararg found: LrcLibEntry, artist: String = "Maker & Other") = bestLyrics(found.toList(), artist, "Song", 200_000)

    @Test fun `the closest length wins`() =
        assertEquals("near", best(entry(seconds = 202.5, lrc = "far"), entry(seconds = 200.4, lrc = "near")))

    @Test fun `another edit, act, title or an instrumental does not do`() {
        assertNull(best(entry(seconds = 240.0)))
        assertNull(best(entry(artist = "Somebody")))
        assertNull(best(entry(title = "Song (Live)")))
        assertNull(best(entry(instrumental = true)))
        assertNull(best(entry(lrc = null)))
    }

    @Test fun `timed words make up the line`() {
        val line = parseLrc("[00:10.00]<00:10.00>Pa<00:10.200>per <00:10.500>boat<00:11.000>")!!.lines.single()
        assertEquals("Paper boat", line.text)
        assertEquals(listOf("Pa", "per ", "boat"), line.words.map { it.text })
        assertEquals(listOf(0f, 1f, 5f, 6f, 8f, 10f), listOf(9_000L, 10_100L, 10_499L, 10_500L, 10_750L, 12_000L).map { kotlin.math.round(line.sung(it)) })
    }

    @Test fun `a line sung twice has no times for its words`() =
        assertEquals(listOf(true, true), parseLrc("[00:01][00:09]<00:01>Paper <00:02>boat<00:03>")!!.lines.map { it.words.isEmpty() })

    private fun ttml(body: String, dur: String = "1:00.000") =
        """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><body dur="$dur"><div>$body</div></body></tt>"""

    @Test fun `ttml becomes timed words`() {
        val lrc = lrcFromTtml(ttml(
            """<p begin="1.5" end="3.0"><span begin="1.5" end="2.0">Paper</span> <span begin="2.2" end="3.0">boat</span> """ +
                """<span ttm:role="x-bg"><span begin="2.5" end="3.5">(ooh)</span></span></p>""" +
                """<p begin="0:20.0" end="0:22.0">Rock &amp; <span begin="0:21.0" end="0:22.0">roll</span></p>""",
        ), 60_500)!!
        val lines = parseLrc(lrc)!!.lines
        assertEquals(listOf(1_500L to "Paper boat", 3_000L to "", 20_000L to "Rock & roll"), lines.map { it.atMs to it.text })
        assertEquals(listOf(LyricWord(1_500, 2_000, "Paper "), LyricWord(2_200, 3_000, "boat")), lines[0].words)
    }

    @Test fun `ttml for another edit, or none at all`() {
        val line = """<p begin="1.5" end="3.0">Paper</p>"""
        assertNull(lrcFromTtml(ttml(line), 70_000))
        assertEquals("[00:01.500]Paper", lrcFromTtml(ttml(line), 60_000))
        assertNull(lrcFromTtml(ttml(""), 60_000))
        assertNull(lrcFromTtml("not xml", 60_000))
    }
}
