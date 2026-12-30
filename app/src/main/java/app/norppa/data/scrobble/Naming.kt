package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.CompoundActs
import app.norppa.data.scrobble.parse.Text

/**
 * How an artist and a title are written when they leave for a scrobbling service.
 *
 * SoundCloud titles are free text: an uploader types curly quotes from a phone keyboard, shouts a
 * song's name in capitals, hangs "OUT NOW" off the end and puts the link to their own Bandcamp in
 * the middle. The services file what they are told, and their own metadata rules ask for the plain
 * version of all of that: one spelling of an act, collaborators joined the same way every time,
 * punctuation a catalogue can match, and nothing in the field that is not the field's own content.
 *
 * Only the finished string is treated here — the parser's reading is not touched, so the offline
 * measurements of the reading still describe what ships. Everything is idempotent: applying it to a
 * string it already produced changes nothing, which is what lets it run on cached answers too.
 */
internal object Naming {

    /**
     * The credit as it goes out: several acts joined with " & ", guests kept behind "feat.".
     *
     * A credit list typed as "A, B & C" or "A x B" or "A vs B" is one collaboration written five
     * ways; the services want one. A `feat.` clause is not the same thing — it says who is featured
     * rather than who the record is by — so it keeps its own marker and is only tidied inside.
     */
    fun credit(artist: String): String = plain(artist)
        .let { tidy(it) }
        .let { splitFeatured(it) }
        .let { (head, guest) ->
            if (guest == null) joinActs(head) else "${joinActs(head)} feat. ${joinActs(guest)}"
        }
        .trim()

    /** The display string of a credit list, i.e. what [credit] does for a list already in hand. */
    fun credits(acts: List<String>): String = acts
        .map { plain(it).trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" & ")

    /**
     * The title as it goes out: no marketing, plain punctuation.
     *
     * A title's own words are kept — including a version bracket, which is the release's own name for
     * the audio. What goes is the uploader talking to their audience: "OUT NOW", "FREE DOWNLOAD",
     * "follow me on…", a bare link, a promo group that holds nothing else.
     */
    fun title(text: String): String = plain(text)
        .let { stripPromo(it) }
        .let { Text.collapse(it) }
        .trim(' ', '-', '–', '—', '|', ',', ';', ':', '·', '/', '•')

    /**
     * Typographic punctuation and the lookalikes a phone keyboard produces, replaced with the ASCII
     * the services match on. Quotes, dashes, ellipses and the several spaces that are not a space.
     */
    fun plain(text: String): String {
        if (text.isEmpty()) return text
        val replaced = buildString(text.length) {
            text.forEach { character ->
                when (character) {
                    '\u2018', '\u2019', '\u201a', '\u201b', '\u2032', '\u00b4' -> append('\'')
                    '\u201c', '\u201d', '\u201e', '\u201f', '\u2033' -> append('"')
                    '\u2013', '\u2014', '\u2012', '\u2015', '\u2212', '\uFE63' -> append('-')
                    '\u2026' -> append("...")
                    '\u00a0', '\u2007', '\u2009', '\u200a', '\u202f', '\u3000' -> append(' ')
                    '\u00ad', '\u200b', '\u200c', '\u200d', '\u2060', '\ufeff' -> Unit
                    else -> append(character)
                }
            }
        }
        // A *spaced* tilde, bullet or middot separates two credits, and no service reads it as
        // anything: it becomes a space. Unspaced it is part of the word — "A·B" and "A·B·C"
        // are somebody's name, which is also how the parser reads them.
        val separated = replaced.replace(Regex("\\s+[~•·]\\s+"), " ")
        return Text.collapse(separated)
    }

    /** "A, B & C" → "A & B & C": every way of joining several acts, joined one way. */
    private fun joinActs(text: String): String {
        val acts = CompoundActs.protecting(text) { ACT_JOINER.split(it) }.map { it.trim() }.filter { it.isNotEmpty() }
        return if (acts.size <= 1) text.trim() else acts.joinToString(" & ")
    }

    /** The head and the featured acts, when the credit carries a feat marker at all. */
    private fun splitFeatured(text: String): Pair<String, String?> {
        val marker = FEAT_MARKER.find(text) ?: return text to null
        val head = text.substring(0, marker.range.first).trim()
        val guest = text.substring(marker.range.last + 1).trim()
        if (head.isEmpty() || guest.isEmpty()) return text to null
        return head to guest
    }

    private fun tidy(text: String): String = Text.collapse(
        text.replace(Regex("\\s+([&,;])\\s*"), " $1 ").replace(Regex("\\s{2,}"), " ")
    )

    /**
     * Drops the uploader's own advertising from a title: a trailing promo group, a trailing promo
     * segment after a separator, a leading "(Official Video)", and any bare link.
     *
     * Only words that cannot be a song's own are cut, and only when they stand alone in their group
     * or segment — "Out of Nowhere" keeps its words, "(Out Now)" does not.
     */
    private fun stripPromo(text: String): String {
        var title = URL.replace(text, " ")
        var guard = 0
        while (guard++ < 4) {
            val group = TRAILING_GROUP.find(title)?.takeIf { isPromo(it.groupValues[1]) }
            if (group != null) {
                title = title.substring(0, group.range.first)
                continue
            }
            val leading = LEADING_GROUP.find(title)?.takeIf { isPromo(it.groupValues[1]) }
            if (leading != null) {
                title = title.substring(leading.range.last + 1)
                continue
            }
            val segment = TRAILING_SEGMENT.find(title)?.takeIf { isPromo(it.groupValues[1]) }
            if (segment != null) {
                title = title.substring(0, segment.range.first)
                continue
            }
            break
        }
        return title
    }

    /** Whether a group or segment holds nothing but words an uploader added for their own sake. */
    private fun isPromo(text: String): Boolean {
        val folded = Text.fold(text.replace(URL, " ")).trim()
        if (folded.isEmpty()) return true
        return folded in PROMO
    }

    /**
     * Every way uploaders join acts into one credit.
     *
     * A comma, a semicolon and an ampersand are joiners wherever they stand. The rest are joiners
     * only between spaces: "Maker+Other" and "AC/DC" are names the catalogue holds, and joining the
     * halves of one files the play under an act nobody has.
     */
    private val ACT_JOINER = Regex(
        "\\s*(?:,|;(?=\\s)|(?<=\\s);|(?<!\\b\\w)&|&(?!\\w\\b))\\s*|\\s+(?:${Text.JOINING_X}|×|vs\\.?|b2b|\\+|/|\\\\)\\s+",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The feat marker, which is the one joiner that says something other than "and". Spaced on both
     * sides, and the period belongs to the marker rather than to the act that follows it. Only
     * "feat." and "ft.": "featuring" is deliberately not a marker here, because the parser's
     * feat-in-text extraction and the credit-name split do not treat it as one either — rewriting
     * it here alone made the display string disagree with the credit list it was derived from.
     */
    private val FEAT_MARKER = Regex("\\s+(?:feat\\.?|ft\\.?)\\s+", RegexOption.IGNORE_CASE)

    private val URL = Regex("(?i)\\b(?:https?://|www\\.)\\S+")

    /** A bracketed group at the end of the title: the position promo usually takes. */
    private val TRAILING_GROUP = Regex("\\s*[\\(\\[\\{]([^)\\]}]*)[\\)\\]}]\\s*$")

    /** A bracketed group at the front: "(Official Video) Song". */
    private val LEADING_GROUP = Regex("^\\s*[\\(\\[\\{]([^)\\]}]*)[\\)\\]}]\\s*")

    /** A promo segment after a separator: "Song | OUT NOW". */
    private val TRAILING_SEGMENT = Regex("\\s+[-–—|•/]\\s*([^-–—|•/]+)$")

    /**
     * The words that are advertising rather than a song's name, folded. A word that could be either
     * is not here — "premiere" only when it stands alone, "exclusive" never, because releases are
     * titled that ("Exclusive Mix").
     */
    private val PROMO = setOf(
        "out now",
        "out now!",
        "now out",
        "free download",
        "free dl",
        "free download!",
        "download free",
        "download for free",
        "buy now",
        "buy link",
        "buy link in description",
        "link in bio",
        "link in description",
        "follow me",
        "follow us",
        "support the artist",
        "support the producer",
        "available now",
        "now available",
        "new single",
        "new track",
        "official video",
        "official audio",
        "official music video",
        "official lyric video",
        "lyric video",
        "music video",
        "video clip",
        "premiere",
        "exclusive premiere",
        "full version",
        "full song",
        "hq",
        "hd",
    )
}
