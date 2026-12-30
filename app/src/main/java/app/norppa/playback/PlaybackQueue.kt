package app.norppa.playback

import app.norppa.data.model.Playlist
import app.norppa.data.model.Track
import app.norppa.data.repo.PlayableStream
import app.norppa.data.repo.StreamLookup
import kotlinx.coroutines.delay

private const val MAX_LOOKAHEAD = 12

/** Once playback ends the ticker stops. Keep the pending lookup alive for a few
 * retries, so the controller isn't released between a timeout and its retry. */
internal suspend fun lookupUpcoming(
    track: Track,
    lookup: suspend (Track) -> StreamLookup,
    canRetry: () -> Boolean,
    wait: suspend (Long) -> Unit = { delay(it) },
): StreamLookup {
    var result = lookup(track)
    repeat(3) { attempt ->
        if (result != StreamLookup.RetryLater || !canRetry()) return result
        wait(1000L shl attempt)
        if (!canRetry()) return StreamLookup.RetryLater
        result = lookup(track)
    }
    return result
}

internal class Resolved(val at: Int, val track: Track, val stream: PlayableStream)

/** Each occurrence keeps its origin through edits, including undo and shuffle. */
internal class QueueEntry(val track: Track, val source: Playlist? = null, val automatic: Boolean = false)

/** The logical queue is independent of the short-lived Media3 window. */
internal class PlaybackQueue {
    private var entries = emptyList<QueueEntry>()
    var tracks: List<Track> = emptyList()
        private set
    var index = 0
    val current get() = entries.getOrNull(index)

    private var restoring: QueueEntry? = null

    /** The queue as it was before shuffling. */
    private var ordered = emptyList<QueueEntry>()

    fun resume(entry: QueueEntry, state: PlaybackUiState): Long? {
        if (current !== entry || state.preparing || state.current?.id != entry.track.id) return null
        restoring = entry
        return state.positionMs
    }

    /** The first transition after restoring a lost window continues the existing history row. */
    fun resumed(mediaId: String?): Boolean {
        val pending = restoring ?: return false
        restoring = null
        return current === pending && mediaId == pending.track.id.toString()
    }

    /** A temporary failure stops the scan without shifting the Media3 window. */
    suspend fun resolveAt(
        from: Int,
        lookup: suspend (Track) -> StreamLookup,
        skipDrm: Boolean = false,
        proposed: List<Track>? = null,
        canAttempt: (Track) -> Boolean = { !it.isGoPlusLocked },
        stillCurrent: () -> Boolean = { true },
        onLicensed: (Track) -> Unit = {},
        onRemoved: () -> Unit = {},
    ): Resolved? {
        var at = from
        var scanned = 0
        while (scanned < MAX_LOOKAHEAD) {
            val track = (proposed ?: tracks).getOrNull(at) ?: break
            if (canAttempt(track)) {
                scanned++
                // The repository checks downloaded files before enforcing the network quota.
                val result = lookup(track)
                if (proposed == null && (!stillCurrent() || tracks.getOrNull(at) !== track)) return null
                if (result == StreamLookup.RetryLater) return null
                if (result is StreamLookup.Ready) {
                    val stream = result.stream
                    if (!skipDrm || !stream.isDrm) return Resolved(at, track, stream)
                    if (proposed == null) onLicensed(track)
                    at++
                    continue
                }
            }
            if (proposed == null && at > index) {
                remove(at)
                onRemoved()
            } else at++
        }
        return null
    }

    fun sourceAt(at: Int) = entries.getOrNull(at)?.source

    private fun replace(next: List<QueueEntry>) {
        entries = next
        // UI edit callbacks use this snapshot's reference to reject stale positions.
        tracks = next.map { it.track }
    }

    fun start(list: List<Track>, at: Int, from: Playlist?, station: Boolean, shuffle: Boolean) {
        index = at
        ordered = emptyList()
        replace(list.mapIndexed { i, track -> QueueEntry(track, from.takeUnless { station }, station && i > 0) })
        if (shuffle) shuffleUpcoming()
    }

    fun shuffleUpcoming() {
        ordered = entries
        replace(entries.take(index + 1) + entries.drop(index + 1).shuffled())
    }

    /** Puts the shuffled tracks back in order. Those added since then keep their places. */
    fun unshuffleUpcoming() {
        val places = ordered.withIndex().associate { (at, entry) -> entry to at }
        ordered = emptyList()
        val upcoming = entries.drop(index + 1)
        val sorted = upcoming.filter { it in places }.sortedBy { places.getValue(it) }.iterator()
        replace(entries.take(index + 1) + upcoming.map { if (it in places) sorted.next() else it })
    }

    fun appendTracks(list: List<Track>) = replace(entries + list.map { QueueEntry(it) })

    fun appendRecommendations(list: List<Track>) =
        replace(entries + list.map { QueueEntry(it, automatic = true) })

    fun remove(at: Int): QueueEntry {
        val next = entries.toMutableList()
        val removed = next.removeAt(at)
        replace(next)
        return removed
    }

    fun insert(at: Int, entry: QueueEntry) =
        replace(entries.toMutableList().apply { add(at.coerceIn(index + 1, size), entry) })

    fun move(from: Int, to: Int) =
        replace(entries.toMutableList().apply { add(to, removeAt(from)) })

    fun dropBlocked(allows: (Track) -> Boolean): Boolean {
        val kept = entries.filterIndexed { at, entry -> at <= index || !entry.automatic || allows(entry.track) }
        if (kept.size == entries.size) return false
        replace(kept)
        return true
    }
}
