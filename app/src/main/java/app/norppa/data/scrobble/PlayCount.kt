package app.norppa.data.scrobble

/**
 * How much of one play was heard, from the positions the player reports.
 *
 * Only a step that looks like a tick is listening; a longer one is a seek. Going back is a seek too,
 * unless it goes back to the start: that is the track being played again.
 */
internal class PlayCount {
    var listenedMs = 0L
        private set
    private var positionMs = 0L

    /** Whether [position] is the start of another play of the same track. */
    fun startsAgainAt(position: Long): Boolean = position < START_MS && position + BACK_MS < positionMs

    fun moveTo(position: Long, playing: Boolean) {
        val step = position - positionMs
        positionMs = position
        if (playing && step in 1..MAX_STEP_MS) listenedMs += step
    }

    private companion object {
        /** The player is sampled twice a second; a receiver may take a few seconds to report. */
        const val MAX_STEP_MS = 5_000L

        /** A repeat may first be seen a whole step in. */
        const val START_MS = 5_000L

        /** Positions wobble a little without anybody having moved them. */
        const val BACK_MS = 2_000L
    }
}
