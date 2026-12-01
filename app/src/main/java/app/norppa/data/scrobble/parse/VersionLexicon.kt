package app.norppa.data.scrobble.parse

/**
 * What a version bracket can say.
 *
 * The taxonomy follows the trackparse specification (MIT, (c) 2026 Maksim Maksimov,
 * github.com/4matic/trackparse, spec v0.8.3) — its 27 version types, modifier words and junk kinds
 * were measured against thousands of real titles and are the same conventions SoundCloud uploads use.
 * The vocabulary lives in code rather than in an asset so that a missing or corrupt model file can
 * never change how a title is read.
 *
 * The full licence notice and the rest of what smart scrobbling owes is in `docs/THIRD-PARTY.md`.
 */
enum class VersionType(
    /** Capitalisation MusicBrainz and Last.fm both use for this version. */
    val canonical: String,
    /**
     * Whether the version is one the original artist (or their label) would have commissioned. A
     * cleared remix keeps the original act's artist page; an uncleared one belongs to whoever made it.
     */
    val cleared: Boolean,
) {
    REMIX("Remix", true),
    EDIT("Edit", true),
    REWORK("Rework", true),
    REFIX("Refix", true),
    DUB("Dub", true),
    VIP("VIP", true),
    EXTENDED("Extended Mix", true),
    RADIO("Radio Edit", true),
    CLUB("Club Mix", true),
    ORIGINAL("Original Mix", true),
    INSTRUMENTAL("Instrumental", true),
    ACAPELLA("Acapella", true),
    LIVE("Live", true),
    ACOUSTIC("Acoustic", true),
    REMASTER("Remastered", true),
    DEMO("Demo", true),
    REPRISE("Reprise", true),
    COVER("Cover", true),
    VERSION("Version", true),
    MIX("Mix", true),
    SPED_UP("Sped Up", true),
    SLOWED("Slowed", true),
    NIGHTCORE("Nightcore", true),

    /** Nobody cleared these, so the person who made the version is the artist of the recording. */
    BOOTLEG("Bootleg", false),
    MASHUP("Mashup", false),
    BLEND("Blend", false),
    FLIP("Flip", false),
    ;

    companion object {
        private val BY_NAME = entries.associateBy { it.name }

        fun of(name: String): VersionType? = BY_NAME[name.uppercase()]
    }
}

/** A version word that names a take rather than a version: "Extended", "Radio", "Instrumental". */
internal enum class VersionModifier(val canonical: String, val takes: Boolean) {
    RADIO("Radio", true),
    EXTENDED("Extended", true),
    CLUB("Club", true),
    ORIGINAL("Original", true),
    INSTRUMENTAL("Instrumental", true),
    ACOUSTIC("Acoustic", true),
    LIVE("Live", true),
    ACAPELLA("Acapella", true),
    DEMO("Demo", true),
    DUB("Dub", true),
    VIP("VIP", true),
    ;

    companion object {
        private val BY_NAME = entries.associateBy { it.name }
        fun of(word: String): VersionModifier? = BY_NAME[word.uppercase()]
    }
}

/**
 * The words a title can carry that are not part of it.
 *
 * [heads] maps what an uploader writes to the version it names, longest phrase first ("mash up" wins
 * over "up"). [modifiers] are the words that describe the take — kept out of the artist span, folded
 * into the version word.
 */
internal object VersionLexicon {

    /** Every spelling of a version head, folded, to the type it means. */
    val heads: Map<String, VersionType> = buildMap {
        fun put(type: VersionType, vararg spellings: String) {
            spellings.forEach { put(it, type) }
        }
        put(VersionType.REMIX, "remix", "rmx", "remixed", "remixes", "re-mix", "rmxd", "remıx", "r3mix")
        put(VersionType.EDIT, "edit", "edits", "re-edit", "reedit", "edt", "edit.")
        put(VersionType.REWORK, "rework", "re-work", "reworks", "rw")
        put(VersionType.REFIX, "refix", "re-fix", "refixes")
        put(VersionType.DUB, "dub", "dub mix", "dubmix")
        put(VersionType.VIP, "vip", "v.i.p", "vip mix", "vipmix")
        put(VersionType.FLIP, "flip", "flips", "flipp")
        put(VersionType.BOOTLEG, "bootleg", "bootlegs", "bootleg mix", "boolteg")
        put(VersionType.MASHUP, "mashup", "mash-up", "mash up", "mashups", "mashed up", "mash")
        put(VersionType.BLEND, "blend", "blends", "blended")
        put(VersionType.EXTENDED, "extended", "extended mix", "extended version", "extended edit", "ext")
        put(VersionType.RADIO, "radio edit", "radio version", "radio mix", "radio", "clean version", "clean edit")
        put(VersionType.CLUB, "club mix", "club version", "club edit", "club")
        put(VersionType.ORIGINAL, "original mix", "original version", "original", "orig")
        put(VersionType.INSTRUMENTAL, "instrumental", "instrumental mix", "inst", "instrumental version")
        put(VersionType.ACAPELLA, "acapella", "a cappella", "a capella", "acappella", "vocals only", "vocal only")
        put(VersionType.LIVE, "live", "live version", "live mix", "live recording")
        put(VersionType.ACOUSTIC, "acoustic", "acoustic version", "acoustic mix", "unplugged")
        put(VersionType.REMASTER, "remaster", "remastered", "remastered version", "remaster version")
        put(VersionType.DEMO, "demo", "demo version", "rough mix", "snippet")
        put(VersionType.REPRISE, "reprise")
        put(VersionType.COVER, "cover", "cover version", "covers")
        put(VersionType.VERSION, "version", "ver")
        put(VersionType.MIX, "mix", "mixes", "mixed", "mixdown")
        put(VersionType.SPED_UP, "sped up", "speed up", "sped up version", "spedup")
        put(VersionType.SLOWED, "slowed", "slowed reverb", "slowed + reverb", "slowed and reverb", "slowed down")
        put(VersionType.NIGHTCORE, "nightcore")
    }

    /** Longest phrase first, so "vip mix" is never read as "vip" plus a stray word. */
    val headPhrases: List<String> = heads.keys.sortedByDescending { it.length }

    /**
     * Phrasings that credit the version maker before the version word, and carry no name of their own:
     * "Remixed by X" and "X Remix" mean the same thing.
     */
    val byPhrases: List<String> = listOf("remixed by", "remix by", "edited by", "edit by", "flipped by", "reworked by", "bootleg by", "mashup by")

    /** Words that decorate a version bracket without naming anyone: "(Extended Mix)", "(Original)". */
    val modifierWords: Set<String> = setOf(
        "extended", "radio", "club", "original", "instrumental", "acoustic", "live", "acapella",
        "a capella", "cappella", "demo", "dub", "vip", "clean", "dirty", "explicit", "continuous",
        "short", "long", "full", "album", "single", "edit", "version", "mix", "remix", "rmx", "remaster",
        "remastered", "digital", "mono", "stereo", "main", "bonus", "deluxe", "instrumental",
        "special", "vocal", "vocals", "instrumental", "bonus", "mixed", "original",
        // Hardstyle and bass uploads name the take by what it does to the drums ("… kick edit"), so a
        // trailing take word is never read as part of the maker's name. Only take words go here: a
        // version head ("Bootleg", "Flip") decides ownership, and must never be read as nobody.
        "kick", "kickedit",
    )

    /**
     * How each version word is spelled when the app writes it out. Canonicalising word by word, rather
     * than replacing the whole bracket with one type, keeps the words that make the version distinct:
     * "Maker club Edit" is a Club Edit and not a Club Mix, and "Special Radio Edit" keeps the
     * "Special" that tells it apart from the radio edit.
     */
    val canonicalWord: Map<String, String> = buildMap {
        // Named `alias`, not `put`: a local `put(String, String)` would shadow the map's own and call
        // itself for ever.
        fun alias(canonical: String, vararg spellings: String) {
            spellings.forEach { this[it] = canonical }
        }
        alias("Remix", "remix", "rmx", "remixed", "remixes", "re-mix", "r3mix")
        alias("Edit", "edit", "edits", "edt")
        alias("Re-Edit", "re-edit", "reedit")
        alias("Mix", "mix", "mixes", "mixed", "mixdown")
        alias("Rework", "rework", "re-work", "reworked")
        alias("Refix", "refix", "re-fix")
        alias("Dub", "dub", "dubmix")
        alias("VIP", "vip", "v.i.p")
        alias("Extended", "extended", "ext")
        alias("Radio", "radio")
        alias("Club", "club")
        alias("Original", "original", "orig")
        alias("Instrumental", "instrumental", "inst")
        alias("Acoustic", "acoustic", "unplugged")
        alias("Live", "live")
        alias("Acapella", "acapella", "acappella", "cappella")
        alias("A Cappella", "a cappella", "a capella")
        alias("Demo", "demo")
        alias("Remastered", "remaster", "remastered")
        alias("Reprise", "reprise")
        alias("Cover", "cover")
        alias("Version", "version", "ver")
        alias("Bootleg", "bootleg")
        alias("Mashup", "mashup", "mash-up", "mash up", "mashed up")
        alias("Blend", "blend", "blended")
        alias("Flip", "flip", "flips")
        alias("Megamix", "megamix")
        alias("Sped Up", "sped up", "speed up", "spedup")
        alias("Slowed", "slowed", "slowed down")
        alias("Nightcore", "nightcore")
    }

    /** Longest phrase first, so "a cappella" is one word of output and not two. */
    val canonicalPhrases: List<String> = canonicalWord.keys.sortedByDescending { it.length }

    /** Genuine types whose bracket may also carry a take modifier: "Radio Edit", "Extended Mix". */
    val genericHeads: Set<VersionType> = setOf(VersionType.MIX, VersionType.EDIT, VersionType.VERSION)

    /**
     * Prefix forms that name a take before the title rather than after it: "Sped Up", "Nightcore",
     * "Slowed + Reverb". Read on the left of a title they are versions, not artists.
     */
    val prefixForms: Map<String, VersionType> = mapOf(
        "live" to VersionType.LIVE,
        "remastered" to VersionType.REMASTER,
        "remaster" to VersionType.REMASTER,
        "acoustic" to VersionType.ACOUSTIC,
        "instrumental" to VersionType.INSTRUMENTAL,
        "nightcore" to VersionType.NIGHTCORE,
        "slowed" to VersionType.SLOWED,
        "slowed + reverb" to VersionType.SLOWED,
        "sped up" to VersionType.SPED_UP,
        "speed up" to VersionType.SPED_UP,
    )

    /**
     * Separators between the names of several acts. A comma counts because uploaders write credit
     * lists that way ("Maker, Other Edit") and because the publisher field is a comma list; a name that
     * survives as a whole is protected from being split by the vocabulary, not by this pattern.
     */
    val joiners: Regex = Regex(
        "\\s(?:x|×|&|\\+|/|and|vs\\.?|b2b)\\s|,\\s*",
        RegexOption.IGNORE_CASE,
    )

    /** Words that introduce a featured act rather than a version maker. */
    val featMarkers: Regex = Regex(
        "\\s(?:feat\\.?|ft\\.?|featuring|featuring\\.|w/|with)\\s",
        RegexOption.IGNORE_CASE,
    )

    /** Promo and platform debris: never part of a title, never part of an artist. */
    val junk: Regex = Regex(
        "\\b(?:free\\s*(?:dl|d/l|download|dwnld)|out\\s*now|support(?:ed)?\\s*by|premiere|premiering|" +
            "exclusive|promo|hq|320|128|wav|mp3|flac|master(?:ed)?|buy\\s*now|bandcamp|stream\\s*now|" +
            "available\\s*now|download|must\\s*listen|listen\\s*now|new\\s*release|released\\s*on|" +
            "played\\s*by|full\\s*song|preview|teaser|snippet|official\\s*(?:audio|video|visuali[sz]er)|" +
            "lyrics?\\s*video|music\\s*video|visuali[sz]er|clip\\s*officiel|for\\s*promotional\\s*use|" +
            "not\\s*for\\s*sale|djm?\\s*set|radio\\s*show|podcast|label\\s*release|" +
            "\\d{2,3}\\s*kbps|follow|like|repost|share|comment)\\b",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A bracket that says where the song comes from — a game, a film, a compilation — names neither the
     * act nor the version: `[from "Arcaea"]`, `(from the album …)`, `[OST]`. Anchored at the start,
     * because "from" inside a title is ordinary English ("Far From Home").
     */
    val sourceCredit: Regex = Regex(
        "^\\s*(?:from|off|taken\\s+from|as\\s+heard\\s+(?:in|on)|featured\\s+in|" +
            "appears\\s+(?:in|on)|original\\s+soundtrack|ost|soundtrack)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** A bracket that is only a year, a catalogue number or a key. */
    val bareNumber: Regex = Regex("^\\s*(?:\\d{2,4}|[A-Z]{1,4}[- ]?\\d{1,4}|[A-G][#b]?\\s*minor|[A-G][#b]?\\s*major)\\s*$")

    /** "prod. by X" credits the producer, who is not the artist and not the version maker. */
    val producerCredit: Regex = Regex(
        "\\s*(?:prod\\.?(?:uced)?\\s*(?:by)?|produced\\s*by|mix(?:ed)?\\s*by|master(?:ed)?\\s*by)\\s+",
        RegexOption.IGNORE_CASE,
    )

    /** Emojis and pictographs read as junk of their own. */
    val emoji: Regex = Regex(
        "[\\u2190-\\u21FF\\u2600-\\u27BF\\u2B00-\\u2BFF\\uFE0F\\u202A\\u3030\\u303D\\uFF5F\\u2122\\u00AE\\u00A9" +
            "\\uE000-\\uF8FF]|\\p{So}",
    )

    fun typeOf(phrase: String): VersionType? = heads[phrase.lowercase().trim()]

    /** The junk reason a bracket carries, or null when it may be part of the identity. */
    fun junkReason(segment: String): String? {
        if (emoji.containsMatchIn(segment)) return "emoji"
        if (bareNumber.matches(segment)) return "number"
        if (sourceCredit.containsMatchIn(segment)) return "source"
        return if (junk.containsMatchIn(segment)) "promo" else null
    }
}
