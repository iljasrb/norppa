package app.norppa.data.remote

/**
 * What the edge's check page turned out to be.
 *
 * `UNDECIDED` is deliberate: a page that is still loading, or one that has not settled into a shape,
 * is not evidence of anything, and claiming "blocked" on a guess would take the check away from
 * someone who could have answered it.
 */
enum class EdgePage { BLOCKED, CHALLENGE, UNDECIDED }

/**
 * What a check page states about itself, read from inside the page.
 *
 * The rule is semantic, not textual and not template-specific: a page from the edge's captcha host that
 * offers **something to answer** is a check; one that offers **nothing to answer** is, whatever its
 * wording, the edge refusing this client outright. Both templates carry the same "need help" support
 * form, so that form says merely "this is an edge template page" — it is not the block marker it looks
 * like, which is exactly the mistake worth not making here.
 */
data class EdgePageSignals(
    /** `document.readyState == "complete"`: an unfinished page says nothing about its shape. */
    val loaded: Boolean,
    /** Something a person can actually use: a framed widget, a slider, or the captcha bundle loading. */
    val hasAnswerableWidget: Boolean,
    /** The shared support form (`data-dd-captcha-contact-form` / `#show-human-auth`): an edge template. */
    val hasTemplateNotice: Boolean,
    /** How long the loaded page has been showing this shape, so a widget that mounts late is not missed. */
    val settledMs: Long,
    /** Page title, for the log only. Never a decision: it is text in one language. */
    val title: String = "",
) {

    val page: EdgePage
        get() = when {
            !loaded -> EdgePage.UNDECIDED
            hasAnswerableWidget -> EdgePage.CHALLENGE
            // Nothing to answer, on a page that is unmistakably one of the edge's own, and it has had
            // time to mount whatever it was going to mount.
            hasTemplateNotice && settledMs >= SETTLE_MS -> EdgePage.BLOCKED
            else -> EdgePage.UNDECIDED
        }

    companion object {
        /** How long a loaded page must show no widget before "nothing to answer" is believed. */
        const val SETTLE_MS = 2_500L

        /**
         * The support form DataDome puts on its templates. Present on the block page *and* on the check,
         * so it only identifies the family the page belongs to.
         */
        const val NOTICE_SELECTOR = "[data-dd-captcha-contact-form], #show-human-auth"

        /**
         * What counts as something to answer. Attribute selectors carry bare values so the script needs
         * no quoting, which keeps it readable inside the bridge's JavaScript.
         */
        const val WIDGET_SELECTOR =
            "iframe, [role=slider], [class*=captcha__slider], [id*=ddv1], [data-dd-captcha-widget]"

        /** Script hosts only a real check loads. */
        val WIDGET_HOSTS = listOf("ct.captcha-delivery.com", "captcha.js")
    }
}
