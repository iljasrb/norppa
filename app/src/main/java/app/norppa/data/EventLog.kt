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

enum class LogExport(val fileName: String) {
    TROUBLESHOOTING("troubleshooting"),
    SCROBBLING("scrobbling"),
}

enum class DiagnosticEvent {
    APP_STARTED,
    PLAYER_ERROR,
    STREAM_REQUEST,
    STREAM_RATE_LIMITED,
    NO_PLAYABLE_STREAM,
    SOUNDCLOUD_WEB_REQUEST,

    /** A play reported to SoundCloud's listening history, with the status it answered. */
    PLAY_REPORTED,
}

enum class ScrobbleDelivery {
    ACCEPTED,
    SIGN_IN_REQUIRED,
    IGNORED,
    FAILED,
    QUEUED_FOR_RETRY,
    DROPPED,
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
                    is Command.Append -> runCatching { append(command.export, command.entry) }
                    is Command.Snapshot -> command.result.complete(runCatching { read(command.export) })
                }
            }
        }
    }

    fun diagnostic(event: DiagnosticEvent, code: Int? = null, elapsedMs: Long? = null) {
        record(LogExport.TROUBLESHOOTING, event.name) {
            put("code", code)
            put("elapsed_ms", elapsedMs)
        }
    }

    fun decision(
        trackId: Long,
        audio: ScrobbleTrack,
        identity: ScrobbleIdentity?,
        nowPlaying: Boolean,
    ) {
        record(LogExport.SCROBBLING, "CREDIT_CHOSEN") {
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
        record(LogExport.SCROBBLING, outcome.name) {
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

    suspend fun snapshot(export: LogExport): String {
        val result = CompletableDeferred<Result<String>>()
        commands.send(Command.Snapshot(export, result))
        return result.await().getOrThrow()
    }

    private fun record(export: LogExport, event: String, fields: JSONObject.() -> Unit) {
        val entry = JSONObject().put("time", Instant.now().toString()).put("event", event).apply(fields)
        commands.trySend(Command.Append(export, entry.toString() + "\n"))
    }

    private fun append(export: LogExport, entry: String) {
        directory.mkdirs()
        val current = file(export)
        if (current.length() + entry.toByteArray().size > MAX_FILE_BYTES) {
            Files.move(current.toPath(), file(export, previous = true).toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        current.appendText(entry)
    }

    private fun read(export: LogExport): String = buildString {
        appendLine(
            JSONObject().put("log", export.fileName).put("version", BuildConfig.VERSION_NAME)
                .put("exported_at", Instant.now().toString()).toString()
        )
        for (file in listOf(file(export, previous = true), file(export))) {
            if (file.isFile) append(file.readText())
        }
    }

    private fun file(export: LogExport, previous: Boolean = false): File =
        directory.resolve("${export.fileName}${if (previous) ".previous" else ""}.jsonl")

    private sealed interface Command {
        data class Append(val export: LogExport, val entry: String) : Command
        data class Snapshot(val export: LogExport, val result: CompletableDeferred<Result<String>>) : Command
    }

    private companion object {
        const val MAX_FILE_BYTES = 128 * 1024L
        const val MAX_TEXT = 400
    }
}
