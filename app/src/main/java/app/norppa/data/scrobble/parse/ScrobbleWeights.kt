package app.norppa.data.scrobble.parse

/**
 * The weights the hypotheses are scored with.
 *
 * These are the defaults, hand-set from the SoundCloud corpus and meant to be replaced by fitted
 * values: [app.norppa.data.scrobble.ScrobbleRules] reads a mined table over the top of them, so the
 * order below is the shape of the model, not the final tuning. A feature that says nothing about the
 * artist/title orientation is simply not listed.
 */
internal data class ScrobbleWeights(
    /** The side names the uploader: a self-upload written "Artist - Title". */
    val uploaderEqual: Double = 3.2,
    /** The side shares one credit with the uploader name. */
    val uploaderCredit: Double = 1.4,
    /** The side shares a credit with SoundCloud's publisher metadata. */
    val publisherCredit: Double = 2.6,
    /**
     * The whole side is an artist the mined vocabulary knows. Fitted on 334k hypothesis sets, which
     * put membership lower than the hand-set guess: with fifty thousand names in the vocabulary, one
     * hit is weaker evidence than it looked.
     */
    val knownWhole: Double = 1.35,
    /** One credit of the side is known. */
    val knownCredit: Double = 1.05,
    /** The account's own name sits inside the act side: "Maker(DJ)" uploading "Maker - …". */
    val uploaderWordsInArtist: Double = 1.6,
    /** The side reads as a credit list ("A & B", "A x B"), which is how several acts are written. */
    val creditListShape: Double = 1.2,
    /** A number inside the side: titles carry them ("Song 1"), artists rarely do. */
    val hasDigits: Double = -1.1,
    /** One to three words is the length most act names have. */
    val wordCount3: Double = 0.5,
    /** Six words or more is a title. */
    val wordCountLong: Double = -1.4,
    /** The side we would keep as a title is itself a known artist: the dash is the other way round. */
    val titleIsKnownArtist: Double = -1.6,
    /** A promo account, label or channel name. */
    val isChannel: Double = -1.8,
    /** Shouted titles are common, but plenty of acts are all caps too ("MAKER", "OTHER"). */
    val allCaps: Double = -0.15,
    /** The publisher credit only repeats the account name, so it is no independent witness. */
    val publisherEchoesUploader: Double = 0.8,
    /** "Artist - Title" is far more common on SoundCloud than "Title - Artist". */
    val firstSidePrior: Double = 0.9,
    /**
     * A reading with no act in the title has to earn its place: it is right when the dash sits inside
     * the song and the act is in the metadata, and wrong every other time.
     */
    val noActPrior: Double = -1.2,
    /** The bracket sits beside the song it belongs to, which tells the dash which way round it goes. */
    val bracketAdjacency: Double = 0.6,
    /**
     * The version bracket names the account: the uploader remixed one side of the dash, and the side
     * carrying their credit is the song. It is the adjacency signal with the person attached, which is
     * why it is worth a whole name: "Artist - Song (My Remix)" from the remixer's account is never
     * "Song - Artist".
     */
    val bracketNamesUploader: Double = 2.2,
    /** A song is never only a number: a numeric title side means the dash is inside the song. */
    val titleIsBareNumber: Double = -2.5,
    /** The side keeps ordinary word casing, as names do. */
    val nameCasing: Double = 0.3,
    /**
     * The song side is the title the release was registered under, or the act side is. The distributor
     * wrote it knowing which was which, so it settles the dash against every guess above.
     */
    val releaseTitleSong: Double = 4.0,
    /** The listener corrected this account before, and it wrote its titles this way round. */
    val accountHabit: Double = 3.0,
    /** Several sides are acts that something vouches for: "Maker - Other - Song". */
    val actsAcrossSides: Double = 1.6,
    /** The side in front is the label's own account, and the release info names the act after it. */
    val labelPrefix: Double = 2.0,
    /** The acts are in a bracket behind the song, and the release info or the account names them. */
    val actInBracket: Double = 1.6,
) {
    /**
     * The names the feature map uses, in one place so the trainer and the reader cannot drift.
     *
     * Built once: it is asked for by every hypothesis of every title, and it never changes.
     */
    fun asMap(): Map<String, Double> = table

    private val table: Map<String, Double> by lazy { buildTable() }

    private fun buildTable(): Map<String, Double> = linkedMapOf(
        "uploaderEqual" to uploaderEqual,
        "uploaderCredit" to uploaderCredit,
        "uploaderWordsInArtist" to uploaderWordsInArtist,
        "publisherCredit" to publisherCredit,
        "publisherEchoesUploader" to publisherEchoesUploader,
        "knownWhole" to knownWhole,
        "knownCredit" to knownCredit,
        "creditListShape" to creditListShape,
        "hasDigits" to hasDigits,
        "wordCount3" to wordCount3,
        "wordCountLong" to wordCountLong,
        "titleIsKnownArtist" to titleIsKnownArtist,
        "isChannel" to isChannel,
        "allCaps" to allCaps,
        "firstSidePrior" to firstSidePrior,
        "noActPrior" to noActPrior,
        "bracketAdjacency" to bracketAdjacency,
        "bracketNamesUploader" to bracketNamesUploader,
        "titleIsBareNumber" to titleIsBareNumber,
        "nameCasing" to nameCasing,
        "releaseTitleSong" to releaseTitleSong,
        "accountHabit" to accountHabit,
        "actsAcrossSides" to actsAcrossSides,
        "labelPrefix" to labelPrefix,
        "actInBracket" to actInBracket,
    )

    companion object {
        val DEFAULT = ScrobbleWeights()

        /** A fitted table, with anything missing falling back to [DEFAULT]. */
        fun of(values: Map<String, Double>): ScrobbleWeights {
            if (values.isEmpty()) return DEFAULT
            fun get(name: String, fallback: Double) = values[name] ?: fallback
            val d = DEFAULT
            return ScrobbleWeights(
                uploaderEqual = get("uploaderEqual", d.uploaderEqual),
                uploaderCredit = get("uploaderCredit", d.uploaderCredit),
                uploaderWordsInArtist = get("uploaderWordsInArtist", d.uploaderWordsInArtist),
                publisherCredit = get("publisherCredit", d.publisherCredit),
                publisherEchoesUploader = get("publisherEchoesUploader", d.publisherEchoesUploader),
                knownWhole = get("knownWhole", d.knownWhole),
                knownCredit = get("knownCredit", d.knownCredit),
                creditListShape = get("creditListShape", d.creditListShape),
                hasDigits = get("hasDigits", d.hasDigits),
                wordCount3 = get("wordCount3", d.wordCount3),
                wordCountLong = get("wordCountLong", d.wordCountLong),
                titleIsKnownArtist = get("titleIsKnownArtist", d.titleIsKnownArtist),
                isChannel = get("isChannel", d.isChannel),
                allCaps = get("allCaps", d.allCaps),
                firstSidePrior = get("firstSidePrior", d.firstSidePrior),
                noActPrior = get("noActPrior", d.noActPrior),
                bracketAdjacency = get("bracketAdjacency", d.bracketAdjacency),
                bracketNamesUploader = get("bracketNamesUploader", d.bracketNamesUploader),
                titleIsBareNumber = get("titleIsBareNumber", d.titleIsBareNumber),
                nameCasing = get("nameCasing", d.nameCasing),
                releaseTitleSong = get("releaseTitleSong", d.releaseTitleSong),
                accountHabit = get("accountHabit", d.accountHabit),
                actsAcrossSides = get("actsAcrossSides", d.actsAcrossSides),
                labelPrefix = get("labelPrefix", d.labelPrefix),
                actInBracket = get("actInBracket", d.actInBracket),
            )
        }
    }
}
