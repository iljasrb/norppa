package app.norppa.playback

import kotlin.math.*

/** A short, native-speed pickup can bridge unrelated tempos. Only the landing
 * is shared. Keep the new drums out until the outgoing bass has cleared. */
internal fun dropBlend(
    out: DjWindow, into: DjWindow, end: Long, available: Long, trim: Long, duration: Long,
): Blend? {
    val a = out.structure ?: return null
    val b = into.structure ?: return null
    val next = into.grid?.takeIf { it.confidence >= .55 } ?: return null
    val beat = next.barMs / 4
    val quiet = into.edge?.quietMs ?: 0L
    val tail = out.edge
    val grid = out.grid?.takeIf { it.confidence >= .47 }
    val exits = mutableListOf<Long>()
    val limit = out.exitLeadMs.coerceIn(2200, 4000)
    if (grid != null) {
        val period = grid.barMs / 4
        val last = floor((end - grid.phraseMs - 750) / period)
        for (i in 0..12) {
            val hit = (grid.phraseMs + (last - i) * period).roundToLong()
            if (end - hit > limit) break
            if (grid.steady || tail?.attacks?.any { abs(duration - tail.quietMs - it - hit) <= 35 } == true)
                exits += hit
        }
    }
    tail?.attacks?.mapTo(exits) { duration - tail.quietMs - it }
    // Preserve a final line, build or answering impact even after a short gap.
    val exit = exits.distinct().filter { end - it in 750..limit }.filter { hit ->
        val rest = (hit - 250 until end step 250).mapNotNull { a.at(it) }
        rest.size >= 3 && rest.none { it.lead > .55 || it.build || it.impact }
    }.minByOrNull { abs(end - it - 1300) } ?: return null

    // Impact flags can precede the kick by several blocks. Locate the strongest
    // bass rise in the first cluster and snap it to the measured pulse.
    val first = b.blocks.indexOfFirst { it.impact }
    if (first < 0) return null
    val attack = (first..min(first + 4, b.blocks.lastIndex)).maxBy {
        b.blocks[it].low - (b.blocks.getOrNull(it - 1)?.low ?: 0f)
    }
    val rise = b.start + attack * 250L
    val drop = (next.phraseMs + round((rise - next.phraseMs) / beat) * beat).roundToLong()
    if (abs(drop - rise) > 160 || drop - quiet < 1500) return null
    val before = (drop - 1500 until drop - 250 step 250).mapNotNull { b.at(it) }
    val after = (drop + 125 until drop + 1125 step 250).mapNotNull { b.at(it) }
    if (before.size < 4 || after.size < 4) return null
    val floor = before.map { it.low }.average()
    val bass = after.map { it.low }.average()
    if (bass < max(.025, floor * 2.2) || after.count { it.low > floor * 1.5 } < 2 ||
        after.map { it.level }.average() < before.map { it.level }.average() * 1.2) return null

    val maxCue = if (trim == 15000L && next.steady && next.confidence >= .65) 30000L else trim
    for (bars in listOf(2, 1)) {
        val cue = max(min(quiet, trim), drop - (bars * next.barMs).roundToLong())
        val pickup = drop - cue
        val length = end - exit + pickup
        if (cue > maxCue || pickup < 1400 || length > available || duration - exit + drop + 500 > 59000) continue
        if ((0L until cue step 250).any { b.at(it)?.let { s -> s.lead > .55 || s.impact } != false }) continue
        val start = exit - pickup
        if ((0L until pickup step 250).any {
                val x = a.at(start + it)
                val y = b.at(cue + it)
                x == null || y == null || x.build || x.impact || (x.lead > .5 && y.lead > .45)
            }) continue
        return Blend(start, cue, length, swapMs = pickup, style = DjStyle.DROP)
    }
    return null
}
