package app.norppa.playback

import kotlin.math.*

internal const val DJ_EXIT_MS = 55_000L
internal const val DJ_ENTRY_MS = 80_000L
internal const val DJ_PCM_MS = 68_000L

/** Prefer the drop after the first breakdown, then the first full groove, then a song that opens at full power. */
private fun landingIn(marks: List<Landing>, limit: Long): Landing? {
    val near = marks.filter { it.atMs <= limit }
    return near.firstOrNull { it.kind == Mark.DROP }
        ?: near.firstOrNull { it.kind == Mark.ENTRY && it.leadBeats >= 3 }
        ?: near.firstOrNull { it.kind == Mark.ENTRY }
}

/** Swap decks on one downbeat. The outgoing song leaves on its own drop or at the end of a
 * phrase, and the buildup of the next song plays over its last bars without its bass. */
internal fun wildDrop(out: DjWindow, into: DjWindow, duration: Long, end: Long, remaining: Long): Blend? {
    val a = out.phrases ?: return null
    val b = into.phrases ?: return null
    val incoming = into.sourceDurationMs.takeIf { it > 0 } ?: 120000L
    val entry = landingIn(b.marks, min(DJ_ENTRY_MS, incoming / 2)) ?: return null
    val ratio = b.beatMs / a.beatMs
    val synced = abs(ratio - 1) <= .06
    val speed = if (synced && abs(ratio - 1) >= .0005) ratio else 1.0
    val clash = out.grid?.key?.let { x -> into.grid?.key?.let { y -> abs(x - y) in 2..10 } } == true
    val tail = out.structure

    fun plan(exit: Landing): Blend? {
        // Both builds need the same beat. A tempo jump gets only a short pickup.
        val bars = if (!synced) 0 else listOf(8, 4, 2, 1).firstOrNull { n ->
            n * 4 <= max(4, entry.leadBeats) && n * 4 * a.beatMs * speed <= entry.atMs
        } ?: 0
        val pickup = (if (bars > 0) bars * 4 * a.beatMs else min(a.beatMs, entry.atMs)).coerceAtLeast(1.0)
        val start = (exit.atMs - pickup).roundToLong()
        val swap = exit.atMs.roundToLong() - start
        // The cue compensates for the tempo change, so the two downbeats meet on one sample.
        val cue = (entry.atMs - (exit.atMs - start) * (if (bars > 0) speed else 1.0)).roundToLong().coerceAtLeast(0)
        if (duration - start + 1500 > remaining || entry.atMs > incoming - 30000) return null
        val stretched = bars > 0 && speed != 1.0
        val sync = if (stretched) min(end - start, max(swap * 4 / 3 + 1, swap + 1500)) else null
        val length = min(end - start, max(swap + 1000, sync ?: 0))
        return Blend(start, cue, length, speed = if (stretched) speed.toFloat() else 1f, bars = bars,
            swapMs = swap.coerceAtLeast(1), style = if (exit.kind == Mark.DROP) DjStyle.DROP_SWAP else DjStyle.SURPRISE,
            syncMs = sync, clash = clash)
    }

    return a.marks.filter { end - it.atMs in 1000.0..DJ_EXIT_MS.toDouble() }.mapNotNull { exit ->
        val rest = (end - exit.atMs) / DJ_EXIT_MS
        val busy = tail != null && (-2..2).all { (tail.at(exit.atMs.toLong() + it * 250)?.lead ?: 0f) > .6f }
        val score = when (exit.kind) {
            Mark.DROP -> 3.0
            Mark.ENTRY -> 1.0
            Mark.PHRASE -> if (exit.leadBeats == 32) 1.0 else .55
        } - .8 * rest - (if (busy) .5 else 0.0)
        plan(exit)?.let { it to score }
    }.maxByOrNull { it.second }?.first
}

/** The classic house mix. The next intro runs under the last groove for up to sixteen bars, the
 * bass changes hands on a shared phrase line, then the old song fades over eight more. */
internal fun longBlend(out: DjWindow, into: DjWindow, duration: Long, end: Long, remaining: Long): Blend? {
    val a = out.phrases ?: return null
    val b = into.phrases ?: return null
    // Loud masters are built for drops. Two calmer grooves have room for each other.
    if (max(out.loudness ?: 0.0, into.loudness ?: 0.0) > -7.5) return null
    val speed = b.beatMs / a.beatMs
    if (abs(speed - 1) > .04) return null
    val incoming = into.sourceDurationMs.takeIf { it > 0 } ?: 120000L
    val clash = out.grid?.key?.let { x -> into.grid?.key?.let { y -> abs(x - y) in 2..10 } } == true
    var best = Double.NEGATIVE_INFINITY
    var winner: Blend? = null
    for (exit in a.marks) {
        val rest = end - exit.atMs
        if (exit.kind == Mark.DROP || rest < 16 * a.beatMs || rest > 40000) continue
        for (entry in b.marks) for (bars in listOf(16, 8)) {
            val pickup = bars * 4 * a.beatMs
            val start = (exit.atMs - pickup).roundToLong()
            val cue = entry.atMs - (exit.atMs - start) * speed
            // Songs with music on the first beat can start a moment early on the grid.
            if (cue < -20 || cue > 20000 || duration - start + 1500 > remaining) continue
            if (entry.atMs > incoming - 60000) continue
            val score = bars / 8.0 + (if (entry.kind != Mark.PHRASE) 1.0 else if (entry.leadBeats == 32) .5 else 0.0) +
                (if (exit.leadBeats == 32) .5 else 0.0) - abs(rest - 32 * a.beatMs) / 15000 - cue / 20000
            if (score <= best) continue
            best = score
            val swap = exit.atMs.roundToLong() - start
            val fade = swap + min(rest, 32 * a.beatMs).roundToLong()
            val length = min(end - start, if (abs(speed - 1) < .0005) fade + 100 else fade + 4000)
            winner = Blend(start, cue.roundToLong().coerceAtLeast(0), length, speed.toFloat(), bars,
                swapMs = swap, style = DjStyle.LONG, syncMs = length, clash = clash)
        }
    }
    return winner
}

// Seek before decoding a late cue. Keep enough preroll for codec priming
// without keeping the entire skipped intro in the PCM buffer.
internal fun Blend.decodeOffsetMs(): Long =
    if (endsEarly) (cueMs - 2000).coerceAtLeast(0) else 0
