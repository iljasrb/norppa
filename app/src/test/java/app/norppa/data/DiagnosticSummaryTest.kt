package app.norppa.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticSummaryTest {
    @Test fun onlyKnownEventsAndBoundedCodesSurvive() {
        val request = """{"event":"WRITE_ROUTE","code":403,"path":"/users/123","time":"today"}"""
        val summary = diagnosticSummary(sequenceOf(
            request, request, """{"event":"CREDIT_CHOSEN","title":"private"}""",
            """{"event":"PLAY_REPORTED","code":123456789}""",
            """{"event":"private","code":200}""", """{"event":"APP_STARTED","code":"123"}""",
            """{"event":"STREAM_REQUEST","code":{"private":1}}""", "{broken", "[]",
        ))
        assertEquals(
            "Norppa diagnostic summary\nAPP_STARTED count=1\nPLAY_REPORTED count=1\n" +
                "STREAM_REQUEST count=1\nWRITE_ROUTE code=403 count=2\n",
            summary,
        )
    }
}
