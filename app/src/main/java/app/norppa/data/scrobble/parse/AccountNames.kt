package app.norppa.data.scrobble.parse

/**
 * The names an account goes by. "Maker/Label", "Maker(メーカー)", "Maker | EXTRAS" and "officialMaker" all
 * upload as Maker, and a title only ever writes the one name.
 */
internal class AccountNames private constructor(private val typed: String) {

    /** Every name, letters and digits only. */
    private val keys: Set<String>

    /** The account without the note its owner hung behind the name: "Maker [ALT]" is Maker. */
    val main: String

    init {
        val plain = typed.all { it.isLetterOrDigit() || it == ' ' } && !WORTH_CUTTING.containsMatchIn(typed)
        if (plain) {
            keys = setOf(letters(typed))
            main = typed
        } else {
            // A bar inside a bracket parts the notes in it: "Maker (Techno | House)".
            val bracketed = GROUP.findAll(typed).any { '|' in it.value }
            val name = if (bracketed) GROUP.replace(typed) { if ('|' in it.value) " " else it.value }.trim() else typed
            val parts = SPLIT.split(name).filter { it.isNotBlank() }
            val names = parts.flatMap { part ->
                val groups = GROUP.findAll(part).map { it.groupValues[1] }.toList()
                groups + part + GROUP.replace(part, " ") + groups.fold(part) { text, _ -> TAIL.replace(text, "") }
            }
            keys = (names + names.map { GLUED.replace(it.trim(), "") }.filter { letters(it).length >= SHORTEST })
                .map(::letters)
                .filter { it.length >= SHORTEST && it !in NOTES }
                .toSet() + letters(typed)

            val sides = PIPE.split(name, 2)
            val first = if (sides.size == 2 && letters(sides[0]).length >= SHORTEST && isNote(sides[1], sides[0])) sides[0] else name
            val note = TAIL_GROUP.find(first)?.takeIf { isNote(it.groupValues[1], first) }
            main = (if (note == null) first else first.substring(0, note.range.first)).trim().ifEmpty { typed }
        }
    }

    /** Whether [text] says something about the account [name] and is no name of its own beside it. */
    private fun isNote(text: String, name: String): Boolean = letters(text) in OWNER_NOTES || '@' in text || ':' in text ||
        name.any(::isLatin) && text.any(Char::isLetter) && text.none(::isLatin)

    private fun isLatin(char: Char): Boolean = Character.UnicodeScript.of(char.code) == Character.UnicodeScript.LATIN

    operator fun contains(name: String): Boolean = letters(name).let { it.isNotEmpty() && it in keys }

    /** The same for names that are folded already. */
    fun holdsAny(folded: Collection<String>): Boolean =
        folded.any { name -> name.filter { it != ' ' }.let { it.isNotEmpty() && it in keys } }

    companion object {
        /** Below this a part of a name is initials: "AC/DC" is not an account of AC. */
        private const val SHORTEST = 3

        private val PIPE = Regex("\\s+[|｜]\\s+")
        private val SPLIT = Regex("\\s*[/|｜]\\s*|\\s+(?:aka|a\\.k\\.a\\.?)\\s+", RegexOption.IGNORE_CASE)
        private val GROUP = Regex("[(\\[（【]([^)\\]）】]*)[)\\]）】]")
        private val TAIL_GROUP = Regex("\\s*[(\\[]([^)\\]]*)[)\\]]\\s*$")
        private val TAIL = Regex("\\s*[(\\[（【][^)\\]）】]*[)\\]）】]\\s*$")
        private val WORTH_CUTTING = Regex("off?icial| aka |\\sv\\d$", RegexOption.IGNORE_CASE)
        private val GLUED = Regex("^official[\\s._-]*|[\\s._-]*off?icial$|\\s+v\\d$", RegexOption.IGNORE_CASE)

        /** What an owner notes behind the name of a second or a national account. */
        private val OWNER_NOTES = setOf(
            "alt", "alternative", "archive", "backup", "bootlegs", "edits", "extra", "extras", "music",
            "official", "remixes", "second", "secondary", "unreleased",
        )

        /** A country does tell two acts of one name apart, so it stays, but it is no name by itself. */
        private val NOTES = OWNER_NOTES + "usa"

        @Volatile private var last: AccountNames? = null

        /** Every reading of a title asks about the one account that uploaded it. */
        fun of(account: String): AccountNames =
            last?.takeIf { it.typed == account } ?: AccountNames(account).also { last = it }

        fun letters(name: String): String = Text.fold(name).filter { it.isLetterOrDigit() }
    }
}
