package app.norppa.data.scrobble.parse

import java.text.Normalizer

/**
 * What a version bracket can say.
 *
 * The taxonomy follows the trackparse specification (MIT, (c) 2026 Maksim Maksimov,
 * github.com/4matic/trackparse, spec v0.8.3) — its 27 version types, modifier words and junk kinds
 * were measured against thousands of real titles and are the same conventions SoundCloud uploads use.
 * The vocabulary lives in code rather than in an asset so that a missing or corrupt model file can
 * never change how a title is read.
 *
 * The full licence notice and the rest of what smart scrobbling owes is in `docs/machine-docs/third-party.md`.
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

    /** Nobody has to clear a cover, but it is the performer's recording and not the writer's. */
    COVER("Cover", false),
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
        put(VersionType.SPED_UP, "sped up", "speed up", "sped up version", "spedup", "speed")
        // The same take spelled out: "daycore" is its own pitch-down sibling, "slowed to perfection" is a
        // slowed upload naming its own take, and "slowed n reverb" is the reverb tail with an "n". None
        // is a name anybody uploads under, so each is a head and none may be read as a maker.
        put(
            VersionType.SLOWED, "slowed", "slowed reverb", "slowed + reverb", "slowed and reverb", "slowed down",
            "slowed n reverb", "slowed to perfection", "daycore",
        )
        put(VersionType.NIGHTCORE, "nightcore")
    }

    /** Longest phrase first, so "vip mix" is never read as "vip" plus a stray word. */
    val headPhrases: List<String> = heads.keys.sortedByDescending { it.length }

    /**
     * The versions that are only a change of speed, and so are the ones uploaders post as a file of
     * their own: nobody is called "Slowed", "Sped Up" or "Nightcore", which is why these three are
     * also the only heads that turn a bare dash into a version separator.
     */
    val speedTypes: Set<VersionType> = setOf(VersionType.SLOWED, VersionType.SPED_UP, VersionType.NIGHTCORE)

    /**
     * The words that scale a speed marker instead of naming anybody: "Super Slowed", "Ultra Sped Up".
     *
     * They are not take words in general — an act can be called "Super" or "Deep" — so they name
     * nobody only in front of one of [speedTypes]. "Super Slowed" is somebody's slowed edit of a
     * speed marker; "Super Remix" is a remix by an act called Super.
     */
    val intensityWords: Set<String> = setOf("super", "ultra", "hyper", "double", "deep", "extra", "mega", "turbo")

    /** The last word of each speed head, and the type that word names on its own. */
    private val speedMarks: Map<String, VersionType> = linkedMapOf(
        "slowed" to VersionType.SLOWED,
        "sped" to VersionType.SPED_UP,
        "speed" to VersionType.SPED_UP,
        "spedup" to VersionType.SPED_UP,
        "nightcore" to VersionType.NIGHTCORE,
    )

    /**
     * The words uploaders dress a speed marker in: the one that scales it ("Super Slowed"), what the
     * file did to the audio ("Slowed Bass Boosted", "Slowed + Reverb") and the marker it was run
     * through ("Sped Up Nightcore").
     *
     * They name nobody only beside a marker, and they are read as dressing only there: on their own
     * "Reverb" is a song, "Super" is an act and "Daycore" is nobody. The whole set is a closed list,
     * which is what keeps "Slowed Sister" a name.
     */
    private val speedDressing: Set<String> = intensityWords + speedMarks.keys + setOf(
        // "grave" is the Brazilian funk word for the same thing a bass boost is, and the uploads that
        // use it write the whole take as "Speed Up + Grave".
        "hardstyle", "hardtekk", "bass", "boost", "boosted", "grave", "reverb", "reverbed", "reverd",
        "daycore", "phonk", "tiktok", "tik", "tok", "lofi", "8d", "version",
        "up", "down", "and", "n", "with", "w", "the", "&",
    )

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
        // Abbreviations of the words above. They are how a bracket says which take it is, never a
        // person: "(Inst. Mix)", "(Ext. Mix)", "(ver. Radio Edit)" name nobody, and reading one as a
        // maker put an act called "Inst." on the artist page.
        "inst", "ext", "orig", "ver", "vers", "edt", "mixdown",
    )

    /**
     * How each version word is spelled when the app writes it out. Canonicalising word by word, rather
     * than replacing the whole bracket with one type, keeps the words that make the version distinct:
     * "Maker club Edit" is a Club Edit and not a Club Mix, and "Special Radio Edit" keeps the
     * "Special" that tells it apart from the radio edit.
     *
     * The abbreviations ("Inst.", "Ext.", "Orig.", "ver.", "v.i.p.") are deliberately absent: they are
     * still version words (see [heads]), but expanding one rewrites a title the release spells its own
     * way — and left the abbreviation's full stop behind as "Instrumental. Mix".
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
        alias("VIP", "vip")
        alias("Extended", "extended")
        alias("Radio", "radio")
        alias("Club", "club")
        alias("Original", "original")
        alias("Instrumental", "instrumental")
        alias("Acoustic", "acoustic", "unplugged")
        alias("Live", "live")
        alias("Acapella", "acapella", "acappella", "cappella")
        alias("A Cappella", "a cappella", "a capella")
        alias("Demo", "demo")
        alias("Remastered", "remastered")
        alias("Remaster", "remaster")
        alias("Reprise", "reprise")
        alias("Cover", "cover")
        alias("Version", "version")
        alias("Bootleg", "bootleg")
        alias("Mashup", "mashup", "mash-up", "mash up", "mashed up")
        alias("Blend", "blend", "blended")
        alias("Flip", "flip", "flips")
        alias("Megamix", "megamix")
        alias("Sped Up", "sped up", "speed up", "spedup", "speed")
        alias("Slowed", "slowed", "slowed down")
        alias("Nightcore", "nightcore")
    }

    /** Longest phrase first, so "a cappella" is one word of output and not two. */
    val canonicalPhrases: List<String> = canonicalWord.keys.sortedByDescending { it.length }

    /**
     * Separators between the names of several acts. A comma counts because uploaders write credit
     * lists that way ("Maker, Other Edit") and because the publisher field is a comma list; a name that
     * survives as a whole is protected from being split by the vocabulary, not by this pattern.
     *
     * "and" is deliberately not here: it is a word, not a stylised separator, and acts are spelled with
     * it ("Maker and Other", "Maker and Other Again"). Rewriting it to an ampersand
     * scrobbles a real name to a page that does not exist.
     */
    val joiners: Regex = Regex(
        "\\s(?:${Text.JOINING_X}|×|&|\\+|/|vs\\.?|b2b)\\s|(?!(?<=\\d),(?=\\d)),\\s*",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The same separators without the comma: what a version credit joins with an ampersand when the app
     * writes it out. A comma is decided separately, because "Church, Los Angeles, January 13, 1972" is
     * one place and one date, not two acts.
     */
    val makerJoiners: Regex = Regex(
        "\\s(?:${Text.JOINING_X}|×|&|\\+|/|vs\\.?|b2b)\\s",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Words that introduce a featured act rather than a version maker. "with" and "w/" are not here:
     * they are ordinary English inside a song's own bracket ("(A Deal with God)", "(With the Two-Pronged
     * Crown)"), and reading one as a guest credit puts a phrase that is not a name in the artist field.
     */
    val featMarkers: Regex = Regex(
        "\\s(?:feat\\.?|ft\\.?|featuring|featuring\\.)\\s",
        RegexOption.IGNORE_CASE,
    )

    /** Promo and platform debris: never part of a title, never part of an artist. */
    val junk: Regex = Regex(
        "\\b(?:free\\s*(?:dl|d/l|download|dwnld)|out\\s*now|support(?:ed)?\\s*by|premiere|premiering|" +
            "exclusive|promo|hq|320|128|wav|mp3|flac|mastered|master(?=\\s*$)|buy\\s*now|bandcamp|stream\\s*now|" +
            "available\\s*now|on\\s+(?:spotify|bandcamp|beatport|all\\s+(?:streaming\\s+)?platforms)|free\\s*release|" +
            "tie\\s*-?breaker|full\\s*(?:track|stream(?:ing)?)|download|must\\s*listen|listen\\s*now|new\\s*release|released\\s*on|" +
            "played\\s*by|full\\s*song|preview|teaser|snippet|official\\s*(?:audio|video|visuali[sz]er)|" +
            "lyrics?\\s*video|music\\s*video|visuali[sz]er|clip\\s*officiel|for\\s*promotional\\s*use|" +
            "not\\s*for\\s*sale|djm?\\s*set|radio\\s*show|podcast|label\\s*release|" +
            "\\d{2,3}\\s*kbps|repost)\\b",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A bracket asking the listener for something: "(follow me)", "(like & share)". The words are only
     * a request when the bracket opens with them and holds little else, because songs use them too:
     * "(I Like That)".
     */
    private val request: Regex = Regex(
        "^\\s*(?:please\\s+)?(?:follow|like|share|comment)(?:\\W+(?:and|n|follow|like|share|comment|repost|me|us|for more|" +
            "@\\S+|on\\s+\\S+))*\\W*$",
        RegexOption.IGNORE_CASE,
    )

    /** A bracket that says what the upload shows, and nothing else. */
    private val tag: Regex = Regex("\\s*(?:explicit(?:\\s+version)?|(?:with\\s+)?lyrics?|letra|(?:official\\s+)?m/?v)\\s*", RegexOption.IGNORE_CASE)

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

    /**
     * "prod. by X" credits the producer, who is not the artist and not the version maker.
     *
     * The word boundary is load-bearing: without it "mix(ed) by" matches inside "remixed by", and the
     * publisher credit "Maker (remixed by Other)" was cut to "Maker (re" — a name that belongs
     * to nobody. A verb has to start a word to be a credit.
     */
    val producerCredit: Regex = Regex(
        "\\s*\\b(?:prod\\.?(?:uced)?\\s*(?:by)?|produced\\s*by|mix(?:ed)?\\s*by|master(?:ed)?\\s*by)\\s+",
        RegexOption.IGNORE_CASE,
    )

    /** `(remixed by X)`, `(prod. Y)` and friends: a credit line inside a bracket, never part of a name. */
    val versionTail: Regex = Regex(
        "\\s*\\((?:remixed|remix|prod\\.?|produced)\\b[^)]*\\)",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Emojis and pictographs read as junk of their own.
     *
     * The pictograph planes are unambiguous. The Basic Multilingual Plane is not: the dingbats and the
     * arrows are how acts write their own names — "愛乙女★DOLL", "きら☆ぴか", "♡", "♪", "✷" — and
     * `\p{So}`, which is every "symbol, other", ate all of them. Only the few marks that are always
     * emoji are listed for the BMP; everything else is a letter of somebody's name.
     */
    val emoji: Regex = Regex(
        // U+1F000-U+1FAFF, where emoji actually live. Written as code points: Java's regex reads a
        // valid surrogate pair as one character, so a class of lone surrogates never matches one.
        "[\\x{1F000}-\\x{1FAFF}]|" +
            // The BMP marks that are emoji and not typography, plus the invisible ones that carry no
            // meaning at all: variation selectors, the directional overrides, and the private use area
            // a missing glyph shows up as.
            "[\\u2764\\u2705\\u2714\\u2728\\u274C\\u2753\\u2757\\u26A1\\u2B50\\u2B55" +
            "\\uFE0F\\u202A\\u3030\\u303D\\uFF5F\\uE000-\\uF8FF]",
    )

    /**
     * A bracket that is only a track number, a quality tag or a chord: "01", "(320)", "[Am]".
     *
     * Two digits at least, and a key only when it is written as one: a single letter is part of a
     * title ("Mutate(d)", "Sky High McKay(e)"), and one digits-long bracket is how a release numbers
     * a part ("Laivoja kaksi (3)").
     *
     * [bareNumber] is broader on purpose — a side that is a bare number is evidence the dash is
     * inside the song — but a bracket the gold keeps is a bracket the gold keeps: "(1861)",
     * "(2006)", "(Take 3)" and "[ASOT 593]" are how releases name themselves, and calling them
     * numbers deleted them from the title.
     */
    val numberTag: Regex = Regex(
        "^\\s*(?:\\d{2,3}|\\d{2,3}\\s*kbps|[A-G][#b]?m(?:\\s+(?:minor|major))?|[A-G][#b]?\\s+(?:minor|major))\\s*$",
    )

    fun typeOf(phrase: String): VersionType? = heads[phrase.lowercase().trim()]

    /**
     * The type of a phrase that names a take and nobody else: a head with the words that scale it
     * ("Super Slowed") and the tail that keeps the reverb ("Slowed + Reverb").
     *
     * [typeOf] answers for the spellings somebody wrote down; this answers for the ones uploaders
     * combine themselves, which is why "Super Slowed" reached the artist field as an act. Only speed
     * markers and the words that dress one ([speedDressing]) may make up the phrase: anything else
     * means the phrase may name somebody, and then it is not a take.
     */
    fun takeTypeOf(phrase: String): VersionType? {
        val folded = Text.fold(Text.collapse(phrase.trim()))
        if (folded.isEmpty()) return null
        typeOf(folded)?.takeIf { it in speedTypes }?.let { return it }
        // A phrase built only from markers and their dressing is a take: "Super Slowed", "Sped Up
        // Nightcore", "Hardstyle Slowed". One word from outside both means it may name somebody, and
        // then it is not a take, so "Slowed Sister" stays a name.
        val words = Text.words(folded)
        if (words.none { it in speedMarks }) return null
        if (words.any { it !in speedMarks && it !in speedDressing }) return null
        // The file was run through the last marker of the chain: "Sped Up Nightcore" is a nightcore.
        return words.asReversed().firstNotNullOfOrNull { speedMarks[it] }
    }

    /**
     * The take a side names when the take closes it: "Slowed", "Super Slowed", "Slowed n Reverb", and
     * "Maker Super Slowed", where the words in front of the marker are the maker of the take.
     *
     * Only the end of the side is looked at, and only at the last few words: a marker that closes the
     * side is the version of the song beside it, which is what keeps "Slowed Sister" a name — the
     * marker is not last there.
     */
    fun speedTailOf(phrase: String): VersionType? {
        val words = Text.words(Text.fold(Text.collapse(phrase.trim())))
        for (count in minOf(TAIL_WORDS, words.size) downTo 1) {
            takeTypeOf(words.takeLast(count).joinToString(" "))?.let { return it }
        }
        return null
    }

    /** How many closing words a take may be spelled in: "Super Slowed + Reverb" is three. */
    private const val TAIL_WORDS = 4

    /**
     * Whether [name] only says how a speed marker was written: "Super" in "Super Slowed", both words
     * of "Sped Up" in "Sped Up Nightcore". Behind any other head a word is a maker, because an act
     * can be called Super or Deep.
     */
    fun dressesSpeed(name: String, type: VersionType?): Boolean {
        if (type !in speedTypes) return false
        val words = Text.words(Text.fold(name))
        return words.isNotEmpty() && words.all { it in speedDressing }
    }

    /** The junk reason a bracket carries, or null when it may be part of the identity. */
    fun junkReason(segment: String): String? {
        if (emoji.containsMatchIn(segment)) return "emoji"
        if (numberTag.matches(segment)) return "number"
        if (sourceCredit.containsMatchIn(segment)) return "source"
        if (junk.containsMatchIn(segment) || request.matches(segment) || tag.matches(segment)) return "promo"
        // Uploaders often spell promo labels in mathematical alphabets or full-width Latin.
        if (segment.any { it.isHighSurrogate() || it in '\uFF01'..'\uFF5E' } &&
            junk.containsMatchIn(Normalizer.normalize(segment, Normalizer.Form.NFKC))
        ) return "promo"
        return null
    }
}
