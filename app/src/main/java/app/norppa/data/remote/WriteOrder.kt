package app.norppa.data.remote

/**
 * Which client a write goes out from.
 *
 * SoundCloud's edge refuses anything that creates something (`PUT`, `POST`) from a plain HTTP client, and each
 * refusal counts against this phone. The WebView is a real browser, and once a check has been answered there
 * its writes land. So a create starts in the WebView, and the plain client only gets one that never left it:
 * sending it twice could create it twice. Removals are not challenged, and the plain client needs no page.
 *
 * [graph] is the player's own mutation, where there is one: the last resort for either.
 */
internal suspend fun <T : Any> sendWrite(
    create: Boolean,
    landed: (T) -> Boolean,
    unsent: (T) -> Boolean,
    bridge: suspend () -> T,
    plain: suspend () -> T,
    graph: (suspend () -> T)? = null,
): T {
    val first = if (create) bridge() else plain()
    if (landed(first)) return first
    val second = when {
        !create -> bridge()
        unsent(first) -> plain()
        else -> first
    }
    if (landed(second) || graph == null) return second
    return graph().takeIf(landed) ?: second
}
