package app.norppa.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Only emit known event names, bounded status codes and counts. Never copy a raw field. */
internal fun diagnosticSummary(lines: Sequence<String>): String {
    val events = DiagnosticEvent.entries.associateBy { it.name }
    val counts = sortedMapOf<String, Int>()
    for (line in lines) {
        val fields = try {
            Json.parseToJsonElement(line) as? JsonObject ?: continue
        } catch (_: IllegalArgumentException) {
            continue // A partial line must never fall back to raw output.
        }
        val event = events[(fields["event"] as? JsonPrimitive)?.content] ?: continue
        val code = (fields["code"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        val status = when (event) {
            DiagnosticEvent.PLAYER_ERROR -> code?.takeIf { it in 1000..6999 }
            DiagnosticEvent.CHALLENGE_UNSOLVED -> code?.takeIf { it in 1..2 }
            DiagnosticEvent.STREAM_REQUEST, DiagnosticEvent.SOUNDCLOUD_WEB_REQUEST,
            DiagnosticEvent.WRITE_ROUTE, DiagnosticEvent.PLAY_REPORTED -> code?.takeIf { it == 0 || it in 100..599 }
            else -> null
        }
        val key = if (status == null) event.name else "${event.name} code=$status"
        counts[key] = (counts[key] ?: 0) + 1
    }
    return buildString {
        appendLine("Norppa diagnostic summary")
        if (counts.isEmpty()) appendLine("No diagnostic events recorded.")
        counts.forEach { (key, count) -> appendLine("$key count=$count") }
    }
}
