package app.norppa.data.scrobble

import app.norppa.data.EventLog
import app.norppa.data.SettingsStore
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.scrobble.parse.Text
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Writes the submission for a track: what smart scrobbling reads, shaped by the listener's settings. */
@Singleton
class ScrobbleComposer @Inject constructor(
    private val smartScrobble: TrackNormalizer,
    private val settings: SettingsStore,
    private val eventLog: EventLog,
    private val db: NorppaDb,
    private val json: Json,
) {

    /** Null when the upload leaves no usable artist or title. */
    suspend fun compose(
        track: Track,
        startedAt: Long,
        allowNetwork: Boolean,
        logDecision: Boolean = false,
    ): ScrobbleTrack? {
        val uploadedArtist = track.publisher_metadata?.artist?.takeIf { it.isNotBlank() } ?: track.artist
        // The experimental switch, gated by the master switch: off means the upload metadata goes
        // out exactly as before.
        val identity = if (settings.smartScrobble.value && settings.scrobblingEnabled.value) {
            val normalized = smartScrobble.normalize(track, allowNetwork)
            if (settings.useVersionArtist.value) normalized.withVersionArtistCredit() else normalized
        } else {
            null
        }
        val artist = (identity?.artist ?: uploadedArtist).trim()
        val title = (identity?.title ?: track.title).trim()
        if (artist.isBlank() || title.isBlank()) return null
        return ScrobbleTrack(
            artist = artist,
            artistCredits = identity?.artistCredits?.ifEmpty { Text.creditNames(artist) }
                ?: Text.creditNames(artist),
            title = title,
            // The catalogue's release title only ever fills an album the upload left blank, and
            // only when the recording itself was identified — it never overwrites upload data.
            album = track.publisher_metadata?.album_title?.takeIf { it.isNotBlank() }
                ?: identity?.releaseTitle?.takeIf { it.isNotBlank() && identity.mbid != null },
            durationSeconds = if (track.isChapter) 0L else track.playedLengthMs().coerceAtLeast(0L) / 1000,
            // Versioned uploads can carry the source song's ISRC. A confirmed version has its own MBID.
            isrc = if (identity?.version == null && identity?.source != IdentitySource.OVERRIDE) {
                track.isrc?.takeIf { it.isNotBlank() } ?: track.publisher_metadata?.isrc
            } else {
                null
            },
            mbid = identity?.mbid,
            artistMbids = identity?.artistMbids.orEmpty(),
            releaseMbid = identity?.releaseMbid?.takeIf { it.isNotBlank() && identity.mbid != null },
            // The upload's own genre, raw: ListenBrainz reads it as tags, and no parser touches it.
            tags = track.genre?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(it) }.orEmpty(),
            startedAt = startedAt.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000),
            leadArtistOnly = settings.leadArtistOnly.value,
            unsettled = identity?.unsettled == true,
            doubtful = identity?.doubtful == true,
        ).also { audio ->
            if (logDecision) eventLog.decision(track.id, audio, identity, nowPlaying = startedAt <= 0L)
        }
    }

    /**
     * The same submission written again from the cached track, for a play that had to wait: a lookup
     * the first attempt could not make, or a correction typed since, still reaches it.
     */
    suspend fun recompose(trackId: Long, startedAt: Long, allowNetwork: Boolean): ScrobbleTrack? {
        val cached = db.track(trackId) ?: return null
        val track = runCatching { json.decodeFromString(Track.serializer(), cached.json) }.getOrNull() ?: return null
        return compose(track, startedAt, allowNetwork)
    }
}

/** The length of the whole track, not of a preview clip. */
internal fun Track.playedLengthMs(): Long = (full_duration ?: duration).takeIf { it > 0 } ?: duration
