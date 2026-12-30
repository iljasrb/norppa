package app.norppa.data.scrobble.parse

/**
 * Acts whose own name is written like a list of acts.
 *
 * Every rule that splits a credit reads "Simon & Garfunkel" as two artists, and a service with one
 * artist field then files the play under "Simon". No pattern tells such a name from a collaboration,
 * so the well-known ones are listed, each checked against a catalogue, and an account named like a
 * list vouches for itself ([joinAccount]).
 */
internal object CompoundActs {

    private val NAMES = listOf(
        "Above & Beyond", "Adam & The Ants", "Alexis & Fido", "Aly & Fila", "Angus & Julia Stone",
        "Ashford & Simpson", "Axwell /\\ Ingrosso", "Baby Rasta & Gringo", "Banks & Steelz",
        "Belle & Sebastian", "Big & Rich", "Bigflo & Oli", "Blank & Jones", "Block & Crown",
        "Blood, Sweat & Tears", "Bob Marley & The Wailers", "Bob Seger & The Silver Bullet Band",
        "Booker T. & The M.G.'s", "Brennan & Heart", "Brooks & Dunn", "Bruno & Marrone", "C & C Music Factory",
        "Camo & Krooked", "Captain & Tennille", "Chas & Dave", "Chase & Status", "Chino & Nacho",
        "Chitãozinho & Xororó", "Chloe x Halle", "Crosby, Stills & Nash", "Crosby, Stills, Nash & Young",
        "D-Block & S-te-Fan", "Dan + Shay", "Daryl Hall & John Oates", "Dead & Company", "Derek & The Dominos",
        "Diego & Victor Hugo", "Dimitri Vegas & Like Mike", "Dom & Roland", "Earth, Wind & Fire",
        "Echo & The Bunnymen", "Edson & Hudson", "Edward Sharpe & The Magnetic Zeros", "Eli & Fur",
        "Emerson, Lake & Palmer", "England Dan & John Ford Coley", "Eric B. & Rakim", "Fernando & Sorocaba",
        "Filo & Peri", "Flatt & Scruggs", "Florence + The Machine", "Gabriel & Dresden", "Gent & Jawns",
        "Gerry & The Pacemakers", "Gladys Knight & The Pips", "Grandmaster Flash & The Furious Five",
        "Hall & Oates", "Henrique & Juliano", "Hootie & The Blowfish", "Huey Lewis & The News",
        "Hugo & Guilherme", "Ike & Tina Turner", "Iron & Wine", "Israel & Rodolffo", "Jack & Jack",
        "Jan & Dean", "Joan Jett & The Blackhearts", "Joey Valence & Brae", "Jorge & Mateus", "Jowell & Randy",
        "João Bosco & Vinícius", "Katrina & The Waves", "KC & The Sunshine Band", "Klaus & Klaus",
        "Kool & The Gang", "Kruder & Dorfmeister", "Leandro & Leonardo", "Lilly Wood & The Prick", "Loco & Jam",
        "Loggins & Messina", "Lucas & Steve", "Macklemore & Ryan Lewis", "Maiara & Maraisa", "Marcos & Belutti",
        "Marcus & Martinus", "Martha Reeves & The Vandellas", "Matheus & Kauan", "Matt & Kim",
        "Medeski, Martin & Wood", "Mel & Kim", "Mike + The Mechanics", "Milk & Sugar", "Mumford & Sons",
        "Myon & Shane 54", "Nick Cave & The Bad Seeds", "Nico & Vinz", "Nik & Jay", "Now, Now",
        "Peaches & Herb", "Pep & Rash", "Pete Rock & C.L. Smooth", "Peter & Gordon", "Peter, Paul & Mary",
        "Pig&Dan", "Prince & The Revolution", "Rae & Christian", "Rakim & Ken-Y", "Rhythm & Sound",
        "Sam & Dave", "Sam & The Womp", "Seals & Crofts", "Sergio Mendes & Brasil '66",
        "Sharon Jones & The Dap-Kings", "She & Him", "Shovels & Rope", "Showbiz & A.G.", "Simon & Garfunkel",
        "Simone & Simaria", "Siouxsie & The Banshees", "Sly & Robbie", "Sly & The Family Stone",
        "Smokey Robinson & The Miracles", "Sonny & Cher", "Sunnery James & Ryan Marciano", "Super8 & Tab",
        "The Mamas & The Papas", "Tom Petty & The Heartbreakers", "Tones & I", "Toots & The Maytals",
        "Tyler, The Creator", "Victor & Leo", "W&W", "Wisin & Yandel", "Womack & Womack", "Years & Years",
        "Zager & Evans", "Zezé Di Camargo & Luciano", "Zion & Lennox", "Zé Neto & Cristiano",
    )

    /** What tells a name worth looking up from the ones no rule would split. */
    private val LIST_LIKE = Regex("[&,+/]|\\s(?:x|and|y)\\s", RegexOption.IGNORE_CASE)
    private val AND_WORD = Regex("\\s(?:and|y|und|et|og|och|ja)\\s", RegexOption.IGNORE_CASE)
    private val BRACKETED = Regex("(?<=\\S\\s{0,2})\\((?!\\s*(?:feat|ft)\\b)[^()]*\\)", RegexOption.IGNORE_CASE)
    private val JOINING_X = Regex("\\sx\\s", RegexOption.IGNORE_CASE)

    /** Any of the names, however its parts are joined: "Chase and Status", "Chase + Status". */
    private val ANY_NAME: Regex = run {
        val joint = Regex("\\s*[&,+/\\\\]+\\s*|\\s(?:x|and|y)\\s", RegexOption.IGNORE_CASE)
        val names = NAMES.sortedByDescending { it.length }.joinToString("|") { name ->
            joint.split(name).filter { it.isNotBlank() }
                .joinToString("(?:\\s*,?\\s*[&+,]\\s*|\\s*/\\\\\\s*|\\s+(?:x|and|y)\\s+)") { Regex.escape(it) }
        }
        Regex("(?<![\\p{L}\\p{N}])(?:$names)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    }

    /**
     * Splits [text] with [split], leaving the listed names whole: their joiners are swapped for
     * private-use characters no pattern matches, and swapped back in the pieces.
     */
    fun protecting(text: String, split: (String) -> List<String>): List<String> {
        if (!LIST_LIKE.containsMatchIn(text)) return split(text)
        var found = false
        val masked = ANY_NAME.replace(text) { match ->
            found = true
            mask(match.value)
        }
        // What stands in a bracket belongs to the name in front of it: "Maker (Other & Third)".
        val whole = BRACKETED.replace(masked) { match ->
            found = true
            mask(match.value)
        }
        return if (found) split(whole).map(::unmask) else split(text)
    }

    private fun mask(name: String) = name.replace(JOINING_X, " \uE003 ")
        .replace('&', '\uE000').replace(',', '\uE001').replace('+', '\uE002').replace('/', '\uE004')

    private fun unmask(name: String) = name.replace('\uE003', 'x')
        .replace('\uE000', '&').replace('\uE001', ',').replace('\uE002', '+').replace('\uE004', '/')

    /**
     * Joins the acts of [credits] that together are the account's own name: "Jowell", "Randy" from
     * the account "Jowell y Randy" are one act, and a guest after them stays another.
     */
    fun joinAccount(credits: List<String>, account: String): List<String> {
        if (credits.size < 2 || !LIST_LIKE.containsMatchIn(account)) return credits
        val name = letters(account)
        if (name.isEmpty()) return credits
        for (start in credits.indices) {
            for (end in start + 2..credits.size) {
                val run = credits.subList(start, end)
                if (run.joinToString("") { letters(it) } != name) continue
                val whole = if (',' in account) account.trim() else run.joinToString(" & ")
                return credits.subList(0, start) + whole + credits.subList(end, credits.size)
            }
        }
        return credits
    }

    private fun letters(name: String) =
        Text.fold(AND_WORD.replace(name, " & ")).filter { it.isLetterOrDigit() }
}
