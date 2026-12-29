package app.norppa.ui.screens

import app.norppa.data.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class LyricsRequestsTest {
    @Test fun correctionRefreshesSameUploadAndClosedPlayerDoesNoLookup() = runBlocking {
        val track = Track(id = 7, title = "Upload")
        val revision = MutableStateFlow(0)
        val open = MutableStateFlow(false)
        val requests = lyricsRequests(flowOf(track), open, flowOf(false), revision.map { Unit }) {
            check(open.value)
            LyricsKey(it.id, "Artist", if (revision.value == 0) it.title else "Corrected", 120000, null)
        }
        assertNull(requests.first())
        open.value = true
        val seen = mutableListOf<String>()
        withTimeout(3000) {
            requests.take(2).collect { request ->
                seen += request!!.first.title
                revision.value++
            }
        }
        assertEquals(listOf("Upload", "Corrected"), seen)
    }
}
