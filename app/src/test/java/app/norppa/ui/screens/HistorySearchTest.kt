package app.norppa.ui.screens

import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.repo.historyMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySearchTest {
    @Test fun mergeKeepsNewestPlayAcrossDevices() {
        val a = Track(id = 1)
        val b = Track(id = 2)
        val remote = listOf(HistoryItem(a, 40), HistoryItem(b, 10), HistoryItem(a, 5))
        val local = listOf(HistoryItem(b, 50), HistoryItem(a, 20))
        assertEquals(listOf(HistoryItem(b, 50), HistoryItem(a, 40)), mergeHistory(remote, local))
    }

    @Test fun secondsAndMillisecondsSortTogether() {
        assertEquals(1_750_000_000_000L, historyMillis(1_750_000_000L))
        assertEquals(1_750_000_000_123L, historyMillis(1_750_000_000_123L))
    }

    @Test fun searchMatchesTitleAndUploader() {
        val t = Track(title = "Lake 100%", user = User(username = "Aalto"))
        assertTrue(t.matchesSearch("  LAKE "))
        assertTrue(t.matchesSearch("aalto"))
        assertTrue(t.matchesSearch("100%"))
        assertTrue(t.matchesSearch(" "))
    }
}
