package app.norppa.data

import android.content.Context
import app.norppa.BuildConfig
import app.norppa.data.scrobble.ScrobbleIdentity
import app.norppa.data.scrobble.ScrobbleService
import app.norppa.data.scrobble.ScrobbleTrack
import app.norppa.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Kept as two files so a chatty one cannot push the other out; exported as one. */
private enum class LogFile(val fileName: String) {
    TROUBLESHOOTING("troubleshooting"),
    SCROBBLING("scrobbling"),
}

enum class DiagnosticEvent {
    APP_STARTED,
    PLAYER_ERROR,
    STREAM_REQUEST,
    STREAM_RATE_LIMITED,
    NO_PLAYABLE_STREAM,

    /**
     * One write the bridge ran in the WebView, with what it was and how the edge answered: the verb,
     * the path, the status, and the *kind* of body (`body_kind`) because a 403 from api-v2 and a 403
     * from the edge's challenge page are the same number and different problems.
     */
    SOUNDCLOUD_WEB_REQUEST,

    /**
     * What the bridge page's cookie jar held when it finished loading. Booleans and counts only:
     * whether a session cookie was there decides whether a write can succeed at all, and a bridge
     * that is quietly signed out looks exactly like a broken login from the button.
     */
    BRIDGE_SESSION,

    /**
     * What the bridge page's own JavaScript reports about its environment: viewport, plugins,
     * `window.chrome`, `userAgentData`, `navigator.webdriver`, whether animation frames tick. These are
     * the questions bot detection asks, and the ones a WebView answers differently from a browser.
     * Numbers and booleans only.
     */
    BRIDGE_PROBE,

    /**
     * What the plain HTTP client answered for a write (`route` is `plain` or `graph`). The bridge's own
     * attempts are [SOUNDCLOUD_WEB_REQUEST]; this is the other route, and which one answered first
     * is what separates a working write from a write that only appears to work.
     */
    WRITE_ROUTE,

    /** The edge's check was put on screen (code 1 when it refuses this client outright). */
    CHALLENGE_SHOWN,

    /** The check was answered and its cookie taken; the refused write runs again after this. */
    CHALLENGE_PASSED,

    /** The check was closed without an answer. */
    CHALLENGE_DISMISSED,

    /** Still challenged directly after a solve: the app stops writing rather than asking again. */
    CHALLENGE_UNSOLVED,

    /** A play reported to SoundCloud's listening history, with the status it answered. */
    PLAY_REPORTED,
}

enum class ScrobbleDelivery {
    ACCEPTED,
    SIGN_IN_REQUIRED,
    IGNORED,
    /** The service will never take this one as it stands, so it is not sent again. */
    REFUSED,
    /** Nothing was decided: it stays in the queue and is sent again. */
    FAILED,
}

/** The export reads structured app events. Troubleshooting events contain only fixed names and numbers. */
@Singleton
class EventLog @Inject constructor(
    @ApplicationContext context: Context,
    @ApplicationScope scope: CoroutineScope,
) {
    private val directory = context.noBackupFilesDir.resolve("event_logs")
    private val commands = Channel<Command>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) {
            for (command in commands) {
                when (command) {
                    is Command.Append -> runCatching { append(command.file, command.entry) }
                    is Command.Snapshot -> command.result.complete(runCatching {
                        if (command.detailed) LogFile.entries.joinToString("\n") { read(it) }
                        else diagnosticSummary(read(LogFile.TROUBLESHOOTING).lineSequence())
                    })
                }
            }
        }
    }

    /**
     * A troubleshooting event. [fields] carries the shape of the call — a verb, a path, a count — and
     * must stay the same kind of thing: fixed names and numbers. Never a token, a cookie, or text the
     * account typed.
     */
    fun diagnostic(
        event: DiagnosticEvent,
        code: Int? = null,
        elapsedMs: Long? = null,
        fields: JSONObject.() -> Unit = {},
    ) {
        record(LogFile.TROUBLESHOOTING, event.name) {
            put("code", code)
            put("elapsed_ms", elapsedMs)
            fields()
        }
    }

    fun decision(
        trackId: Long,
        audio: ScrobbleTrack,
        identity: ScrobbleIdentity?,
        nowPlaying: Boolean,
    ) {
        record(LogFile.SCROBBLING, "CREDIT_CHOSEN") {
            put("track_id", trackId)
            put("play_started_at", audio.startedAt)
            put("kind", if (nowPlaying) "now_playing" else "scrobble")
            put("artist", audio.artist.take(MAX_TEXT))
            put("title", audio.title.take(MAX_TEXT))
            put("source", identity?.source?.name ?: "UPLOAD")
            put("recording_mbid", audio.mbid)
            put("reason", identity?.reasons?.joinToString(" | ")?.take(MAX_TEXT))
        }
    }

    fun delivery(
        service: ScrobbleService,
        audio: ScrobbleTrack,
        outcome: ScrobbleDelivery,
        nowPlaying: Boolean = false,
        retrying: Boolean = false,
        apiError: Int? = null,
        httpStatus: Int? = null,
        ignoredCode: Int? = null,
    ) {
        record(LogFile.SCROBBLING, outcome.name) {
            put("service", service.label)
            put("play_started_at", audio.startedAt)
            put("kind", if (nowPlaying) "now_playing" else "scrobble")
            put("artist", (if (service.isAudioscrobbler) audio.leadArtist else audio.artist).take(MAX_TEXT))
            put("title", audio.title.take(MAX_TEXT))
            put("retry", retrying)
            put("api_error", apiError)
            put("http_status", httpStatus)
            put("ignored_code", ignoredCode)
        }
    }

    /** Detailed exports require explicit consent for each file. */
    suspend fun snapshot(detailed: Boolean = false): String {
        val result = CompletableDeferred<Result<String>>()
        commands.send(Command.Snapshot(detailed, result))
        return result.await().getOrThrow()
    }

    private fun record(file: LogFile, event: String, fields: JSONObject.() -> Unit) {
        val entry = JSONObject().put("time", Instant.now().toString()).put("event", event).apply(fields)
        commands.trySend(Command.Append(file, entry.toString() + "\n"))
    }

    private fun append(file: LogFile, entry: String) {
        directory.mkdirs()
        val current = path(file)
        if (current.length() + entry.toByteArray().size > MAX_FILE_BYTES) {
            Files.move(current.toPath(), path(file, previous = true).toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        current.appendText(entry)
    }

    private fun read(file: LogFile): String = buildString {
        appendLine(
            JSONObject().put("log", file.fileName).put("version", BuildConfig.VERSION_NAME)
                .put("exported_at", Instant.now().toString()).toString()
        )
        for (part in listOf(path(file, previous = true), path(file))) {
            if (part.isFile) append(part.readText())
        }
    }

    private fun path(file: LogFile, previous: Boolean = false): File =
        directory.resolve("${file.fileName}${if (previous) ".previous" else ""}.jsonl")

    private sealed interface Command {
        data class Append(val file: LogFile, val entry: String) : Command
        data class Snapshot(val detailed: Boolean, val result: CompletableDeferred<Result<String>>) : Command
    }

    private companion object {
        const val MAX_FILE_BYTES = 128 * 1024L
        const val MAX_TEXT = 400
    }
}
