package app.norppa.data.scrobble.parse

/**
 * The words uploaders describe a sound with. They fill the ends of titles ("Song | DEEP HOUSE | EDM",
 * "Song [MELODIC TEKNO]") and stand where a remixer's name would ("Hard Techno Remix"), and a reading
 * that takes them for a name files the play under an act called "DEEP HOUSE".
 */
internal object Genres {

    /** Names of a genre on their own. */
    private val NAMES = setOf(
        "afrobeat", "afrobeats", "amapiano", "ambient", "blues", "breakbeat", "breakcore", "chillout",
        "classical", "dancehall", "dembow", "disco", "dnb", "downtempo", "drill", "drumstep", "dub",
        "dubstep", "edm", "electro", "electronica", "eurodance", "frenchcore", "funk", "gabber", "garage",
        "hardbass", "hardcore", "hardgroove", "hardstyle", "hardtek", "hardtekk", "house", "hyperpop",
        "indie", "jazz", "jumpstyle", "jungle", "kpop", "lofi", "makina", "metal", "midtempo", "phonk",
        "pop", "psytrance", "punk", "rap", "rawstyle", "reggae", "reggaeton", "rnb", "rock", "schranz",
        "soul", "speedcore", "synthwave", "techno", "tekk", "tekkno", "tekno", "terrorcore", "trance",
        "trap", "ukg", "uptempo", "frenchtempo", "funkotempo", "rawtempo", "slowtempo", "tekktempo", "krach", "zaag", "hip hop", "drum and bass", "drum bass", "big room",
        "r b", "lo fi", "k pop", "d b", "d n b",
    )

    /** Words that only shade a genre: "deep", "melodic", "brazilian". Alone they may be anything. */
    private val SHADES = setOf(
        "acid", "afro", "arabic", "art", "bachata", "balearic", "bass", "beat", "brazilian", "caribbean", "club",
        "classics", "dance", "dark", "deep", "dj", "drift", "driving", "emotional", "euphoric", "fast", "french", "full",
        "future", "german", "goa", "hard", "hi", "hitech", "industrial", "latin", "liquid", "melodic",
        "minimal", "mix", "music", "new", "nu", "old", "on", "organic", "peak", "progressive", "psy", "raw",
        "school", "set", "slow", "speed", "spiritual", "style", "tech", "tiktok", "time", "tribal", "type", "uk",
        "underground", "vocal", "2024", "2025", "2026", "2027",
    )

    /** Languages, instruments and moods that say how a version was made, not who made it. */
    private val MANNERS = setOf(
        "acoustic", "ambient", "bass", "cinematic", "classical", "drum", "drums", "english", "epic",
        "deutscher", "female", "fingerstyle", "finnish", "french", "german", "guitar", "italian", "japanese",
        "korean", "male", "metal", "movie", "orchestral", "piano", "portuguese", "punk", "russian",
        "soundtrack", "spanish", "swedish", "symphonic", "synth", "tv", "ukulele", "violin", "vocal",
    )

    /** Whether [text] is a genre and nothing else: "DEEP HOUSE", "Tekno / Hardtek", "UK Drill". */
    fun isGenre(text: String): Boolean {
        val words = wordsWithPhrases(text)
        return words.isNotEmpty() && words.any { it in NAMES } && words.all { it in NAMES || it in SHADES }
    }

    /** Whether the words in front of a version word describe it without naming anybody. */
    fun describesVersion(text: String): Boolean {
        val words = wordsWithPhrases(text)
        if (words.isEmpty()) return false
        val plain = words.all {
            it in NAMES || it in SHADES || it in MANNERS || it in VersionLexicon.modifierWords || YEAR.matches(it)
        }
        // A shade alone may be a name ("Raw Remix"), so something has to say what kind of version it is.
        return plain && words.any { it !in SHADES }
    }

    private fun wordsWithPhrases(text: String): List<String> {
        val words = Text.words(Text.fold(text)).filterNot { it == "n" }
        val out = mutableListOf<String>()
        var at = 0
        while (at < words.size) {
            val length = (3 downTo 2).firstOrNull { size ->
                at + size <= words.size && words.subList(at, at + size).joinToString(" ") in NAMES
            } ?: 1
            out += words.subList(at, at + length).joinToString(" ")
            at += length
        }
        return out
    }

    private val YEAR = Regex("(?:19|20)\\d{2}")
}
