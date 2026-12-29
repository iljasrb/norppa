package app.norppa.playback

import app.norppa.data.model.Playlist
import app.norppa.data.model.Track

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

    fun sourceAt(at: Int) = entries.getOrNull(at)?.source

    private fun replace(next: List<QueueEntry>) {
        entries = next
        // UI edit callbacks use this snapshot's reference to reject stale positions.
        tracks = next.map { it.track }
    }

    fun start(list: List<Track>, at: Int, from: Playlist?, station: Boolean, shuffle: Boolean) {
        index = at
        replace(list.mapIndexed { i, track -> QueueEntry(track, from.takeUnless { station }, station && i > 0) })
        if (shuffle) shuffleUpcoming()
    }

    fun shuffleUpcoming() = replace(entries.take(index + 1) + entries.drop(index + 1).shuffled())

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
