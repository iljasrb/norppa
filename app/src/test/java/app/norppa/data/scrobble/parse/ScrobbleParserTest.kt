package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.IdentitySource
import app.norppa.data.scrobble.hasAmbiguousOrder
import app.norppa.data.scrobble.ChunkRole
import app.norppa.data.scrobble.ScrobbleRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The table the parser has to satisfy: every combination of edit and remix credit the SoundCloud
 * corpus actually contains, with the exact strings that go to Last.fm.
 *
 * The conventions under test are the ones the product decided:
 *  - the artist field joins several acts with " & " and nothing else;
 *  - a version credit stays in the title, normalised to "(A & B Edit)";
 *  - a cleared version (remix, edit, rework, VIP …) leaves the original act as the artist;
 *  - an uncleared one (bootleg, mashup, flip) belongs to whoever made it;
 *  - a chain of versions belongs to whoever made the last stage;
 *  - featured acts move into the artist field.
 */
class ScrobbleParserTest {

    private val model = ScrobbleRules.fromBundled(
        File("src/main/assets/scrobble_model.json").readText(),
    )
    private val parser = TitleParser(model)

    private fun parse(title: String, uploader: String = "", publisher: String? = null, genre: String? = null) =
        parser.parse(TitleInput(title = title, uploader = uploader, publisherArtist = publisher, genre = genre))

    private fun assertIdentity(
        title: String,
        uploader: String = "",
        publisher: String? = null,
        genre: String? = null,
        artist: String?,
        song: String,
    ) {
        val result = parse(title, uploader, publisher, genre)
        assertEquals("artist of «$title»", artist, result.artist)
        assertEquals("title of «$title»", song, result.title)
    }

    @Test
    fun `word punctuation and wrapped names survive version parsing`() {
        val censored = parse(
            "The Dark Horror - F*ck You (Inswennity X Chrizens Edit Radio Edit) *FREE DL*",
            uploader = "INSWENNITY",
        )
        assertEquals("F*ck You", censored.baseTitle)
        assertIdentity(
            "EQUAL2 - Gangsta [(H)'s \"Little Friend\" Edit]",
            artist = "EQUAL2",
            song = "Gangsta ((H)'s \"Little Friend\" Edit)",
        )
    }

    @Test
    fun `release credits support a dash with no adjacent spaces`() {
        assertIdentity(
            "Arrow×SHIMADA-Break Free(MΣG² Edit)",
            uploader = "MΣG²",
            publisher = "Arrow×SHIMADA, MΣG²",
            artist = "Arrow×SHIMADA",
            song = "Break Free (MΣG² Edit)",
        )
    }

    @Test
    fun `bare mix words need evidence of a maker`() {
        val result = parse("SUICIDE YEAR REMIX", uploader = "pws")
        assertEquals("SUICIDE YEAR REMIX", result.title)
        assertEquals(emptyList<String>(), result.versionArtists)
        assertIdentity(
            "Max Don't Have Sex With Your Ex - E-rotic / speed",
            uploader = "## 1N UB3R",
            artist = "E-rotic",
            song = "Max Don't Have Sex With Your Ex (Sped Up)",
        )
    }

    @Test
    fun `a close reverse reading is ambiguous when nobody corroborates the credit`() {
        val picked = Hypothesis("Nova", "Echo", IdentitySource.PREFIX_WITH_PUBLISHER,
            score = 1.0, titleSides = setOf(1), artistSide = 0)
        val reversed = Hypothesis("Echo", "Nova", IdentitySource.DASH_FLIP,
            score = 0.9, titleSides = setOf(0), artistSide = 1)
        val result = ParseResult(
            artist = "Nova", title = "Echo", source = picked.source,
            confidence = 0.6, hypotheses = listOf(picked, reversed),
        )
        val input = TitleInput("Nova - Echo", uploader = "Uploads")
        assertTrue(hasAmbiguousOrder(result, input))
        assertFalse(hasAmbiguousOrder(result, input.copy(publisherArtist = "Nova")))
    }

    // ---- a remixer's upload of two acts' record: both sides and the bracket matter ----

    @Test
    fun `an edit credit keeps the original act and stays in the title`() {
        assertIdentity(
            title = "NUMBA 1 - Dr Donk & Invaderz [Czyser x SRG Edit] [Free dl]",
            uploader = "Czyser",
            publisher = "Dr Donk, Invaderz",
            artist = "Dr Donk & Invaderz",
            song = "NUMBA 1 (Czyser & SRG Edit)",
        )
    }

    // ---- what the player draws as the steps of its timeline ----

    @Test
    fun `the title is cut into the pieces the reading used`() {
        // The player shows these as steps instead of describing the cut in a sentence, so the roles and
        // the order are part of the contract: what was typed, piece by piece, and what it became.
        val result = parse(
            "NUMBA 1 - Dr Donk & Invaderz [Czyser x SRG Edit] [Free dl]",
            uploader = "Czyser",
            publisher = "Dr Donk, Invaderz",
        )
        assertEquals(
            listOf(
                "NUMBA 1" to ChunkRole.SONG,
                "Dr Donk & Invaderz" to ChunkRole.ACT,
                "Czyser x SRG Edit" to ChunkRole.VERSION,
                "Free dl" to ChunkRole.JUNK,
            ),
            result.chunks.map { it.text to it.role },
        )
    }

    @Test
    fun `a flipped dash marks the act where it was typed`() {
        val result = parse("Stigma (Mefjus Remix) - Noisia", uploader = "Noisia")
        assertEquals(
            listOf(
                "Stigma" to ChunkRole.SONG,
                "Mefjus Remix" to ChunkRole.VERSION,
                "Noisia" to ChunkRole.ACT,
            ),
            result.chunks.map { it.text to it.role },
        )
    }

    /**
     * A version bracket follows the song it belongs to, so the side it follows is a song even when the
     * vocabulary happens to know the words: "Vitality" and "Deja Vu" are artist names, but here they
     * are the records being remixed. MusicBrainz has "Mittsies — Vitality".
     */
    @Test
    fun `a version bracket keeps its side a song`() {
        assertIdentity(
            "Mittsies - Vitality (t+pazolite Remix)",
            uploader = "HIGH DEFINITION AUDIO",
            artist = "Mittsies",
            song = "Vitality (t+pazolite Remix)",
        )
        assertIdentity(
            "Initial D - Deja Vu (Geoxor Remix)",
            uploader = "Geoxor (Alternative)",
            artist = "Initial D",
            song = "Deja Vu (Geoxor Remix)",
        )
    }

    @Test
    fun `a trailing act with no version still flips`() {
        assertIdentity("Poochie - kors k", uploader = "XLev450X", artist = "kors k", song = "Poochie")
        assertIdentity("Big Daddy - USAO", uploader = "User 691473837", artist = "USAO", song = "Big Daddy")
    }

    @Test
    fun `a guest bracket is part of the song piece`() {
        val result = parse("Don Toliver - Cardigan (feat. Lil Durk)", uploader = "Don Toliver")
        assertEquals(
            listOf(
                "Don Toliver" to ChunkRole.ACT,
                "Cardigan" to ChunkRole.SONG,
                "(feat. Lil Durk)" to ChunkRole.SONG,
            ),
            result.chunks.map { it.text to it.role },
        )
    }

    // ---- plain remixes ----

    @Test
    fun `a remix names the remixer in the title only`() {
        assertIdentity("Noisia - Stigma (Mefjus Remix)", uploader = "Noisia", artist = "Noisia", song = "Stigma (Mefjus Remix)")
    }

    @Test
    fun `every spelling of remix becomes one spelling`() {
        for (spelling in listOf("Mefjus Remix", "Mefjus Rmx", "Mefjus RMX", "Mefjus rmx", "Remixed by Mefjus")) {
            assertIdentity("Camo - Numbers ($spelling)", uploader = "Camo", artist = "Camo", song = "Numbers (Mefjus Remix)")
        }
    }

    @Test
    fun `the dash can read the other way round`() {
        assertIdentity("Stigma (Mefjus Remix) - Noisia", uploader = "Noisia", artist = "Noisia", song = "Stigma (Mefjus Remix)")
    }

    @Test
    fun `owner tags and promo debris are not part of anything`() {
        assertIdentity(
            "Nafe Smallz - Know me better (Louca's Groove Edit)  [FREE DL]",
            uploader = "Louca's Groove",
            artist = "Nafe Smallz",
            song = "Know me better (Louca's Groove Edit)",
        )
    }

    // ---- two makers, every separator ----

    @Test
    fun `several makers are joined with an ampersand`() {
        for (credit in listOf(
            "Czyser x SRG Edit",
            "Czyser & SRG Edit",
            "Czyser × SRG Edit",
            "Czyser, SRG Edit",
            "Czyser / SRG Edit",
            "Czyser vs SRG Edit",
            "Czyser b2b SRG Edit",
        )) {
            assertIdentity(
                "NUMBA 1 - Dr Donk & Invaderz [$credit]",
                uploader = "Czyser",
                artist = "Dr Donk & Invaderz",
                song = "NUMBA 1 (Czyser & SRG Edit)",
            )
        }
    }

    // ---- uncleared versions belong to their maker ----

    @Test
    fun `a bootleg belongs to whoever made it`() {
        assertIdentity(
            "Missy X - Feel Me (GoldenEggs Bootleg)",
            uploader = "Golden Eggs",
            artist = "GoldenEggs",
            song = "Feel Me (GoldenEggs Bootleg)",
        )
    }

    @Test
    fun `a flip belongs to whoever made it`() {
        assertIdentity(
            "TLC - Creep ( Blookah & Know Good Flip )",
            uploader = "Know Good",
            artist = "Blookah & Know Good",
            song = "Creep (Blookah & Know Good Flip)",
        )
    }

    @Test
    fun `a mashup belongs to whoever made it`() {
        assertIdentity(
            "Beethoven - Symphony (RVNS Mashup)",
            uploader = "RVNS",
            artist = "RVNS",
            song = "Symphony (RVNS Mashup)",
        )
    }

    // ---- source credits, and titles with no dash ----

    @Test
    fun `where a song comes from is junk and the account is the act`() {
        // A game or film credit names neither the version nor the act.
        assertIdentity(
            title = "Live Fast Die Young [from \"Arcaea\"]",
            uploader = "anubasu-anubasu",
            artist = "anubasu-anubasu",
            song = "Live Fast Die Young",
        )
    }

    @Test
    fun `a title with no dash is read rather than guessed`() {
        // Nothing to disambiguate, so there is nothing to be unsure about.
        val result = parse("Live Fast Die Young", uploader = "anubasu-anubasu")
        assertEquals("anubasu-anubasu", result.artist)
        assertEquals("Live Fast Die Young", result.title)
        assertTrue("confidence ${result.confidence}", result.confidence >= 0.9)
    }

    // ---- retitles, possessives, take words ----

    @Test
    fun `a quoted retitle stays with the version it names`() {
        // The retitle is the version's own name: a catalogue files "(Maker's "Title" Edit)" as exactly
        // that, and cutting the quote scrobbles a version nobody has. Over 25 003 held-out recordings
        // keeping it is worth 0.2 pp of title accuracy.
        assertIdentity(
            title = "Mr. Polska x Ski Aggu x Natte Visstick - Spring (EQUAL2'S \"SUPER SPRING VIP\" EDIT) [FREE DL]",
            uploader = "EQUAL2",
            artist = "Mr. Polska & Ski Aggu & Natte Visstick",
            song = "Spring (EQUAL2'S \"SUPER SPRING VIP\" Edit)",
        )
    }

    @Test
    fun `the same retitle in smart quotes reads the same way`() {
        assertIdentity(
            title = "Spring (EQUAL2\u2019S \u201cSUPER SPRING VIP\u201d EDIT)",
            uploader = "EQUAL2",
            artist = "EQUAL2",
            song = "Spring (EQUAL2\u2019S \u201cSUPER SPRING VIP\u201d Edit)",
        )
    }

    @Test
    fun `a possessive in front of the version word is not part of the name`() {
        // The title keeps the possessive as uploaded — a catalogue keeps it too — but the credit names
        // the act, not the act's possessive.
        assertIdentity(
            title = "Menniel & Oxytocin - Final Fracture [newfall's edit]",
            uploader = "Menniel",
            artist = "Menniel & Oxytocin",
            song = "Final Fracture (newfall's Edit)",
        )
    }

    @Test
    fun `a take word after the maker is not part of the maker`() {
        // The take word stays in the title, where it keeps the version distinct, but the credit is
        // only the act that made it.
        assertIdentity(
            title = "EQUAL2, ADJUZT & THE STRAIKERZ - INCOMING (IASON KICK EDIT)",
            uploader = "EQUAL2",
            artist = "EQUAL2 & ADJUZT & THE STRAIKERZ",
            song = "INCOMING (IASON KICK Edit)",
        )
    }

    // ---- chains ----

    @Test
    fun `a chain belongs to the last stage and keeps every stage`() {
        assertIdentity(
            "Song (Clozee Remix) (RVNS Edit)",
            uploader = "RVNS",
            artist = "RVNS",
            song = "Song (Clozee Remix) (RVNS Edit)",
        )
    }

    @Test
    fun `a chain in one bracket becomes the same chain as two`() {
        // Two stages in one bracket are two stages: the app always writes them out one bracket each, so
        // the same audio never lands under two spellings.
        assertIdentity(
            "Song (Clozee Remix / RVNS Edit)",
            uploader = "RVNS",
            artist = "RVNS",
            song = "Song (Clozee Remix) (RVNS Edit)",
        )
    }

    @Test
    fun `an unspaced slash stays inside the maker's name`() {
        // "AC/DC" is one act. Splitting the bracket on the unspaced slash read two makers and
        // rendered "(AC & DC Remix)", filing the play on an act that does not exist; only a spaced
        // separator chains two stages (covered by the test above).
        val result = parse("Song (AC/DC Remix)")
        assertEquals(listOf("AC/DC"), result.versionArtists)
        assertEquals("Song (AC/DC Remix)", result.title)
    }

    @Test
    fun `a caseless script never earns the name-casing bonus`() {
        // capsRatio is 0 for scripts without case (CJK, Arabic, Hebrew), so the bonus used to fire
        // on every non-Latin act side whatever the evidence said.
        val cjkAct = parse("歌名 - Song").hypotheses.firstOrNull { it.artistRaw.contains("歌名") }
        assertTrue("a reading that credits the CJK side exists", cjkAct != null)
        assertFalse("nameCasing must not fire for a caseless script", cjkAct!!.features.containsKey("nameCasing"))
        // …and it still fires for a Latin side, which is what the feature exists for.
        val latinAct = parse("artist - Song").hypotheses.firstOrNull { it.artistRaw == "artist" }
        assertTrue("nameCasing still fires for a cased script", latinAct!!.features.containsKey("nameCasing"))
    }

    // ---- versions with no maker ----

    @Test
    fun `a version nobody signed keeps its own word`() {
        assertIdentity("Pendulum - Tarantula (Mix)", uploader = "Pendulum", artist = "Pendulum", song = "Tarantula (Mix)")
        assertIdentity("Pendulum - Tarantula (Extended Mix)", uploader = "Pendulum", artist = "Pendulum", song = "Tarantula (Extended Mix)")
        assertIdentity("Pendulum - Tarantula (Radio Edit)", uploader = "Pendulum", artist = "Pendulum", song = "Tarantula (Radio Edit)")
    }

    @Test
    fun `an artist reworking their own track keeps their own page`() {
        assertIdentity("USAO - Phalanx (USAO VIP)", uploader = "USAO", artist = "USAO", song = "Phalanx (USAO VIP)")
        assertIdentity("USAO - Phalanx(N4Gi EDIT)", uploader = "N4Gi", artist = "USAO", song = "Phalanx (N4Gi Edit)")
    }

    // ---- featured acts ----
    //
    // The contract: a featured act moves into the artist field ONLY when the upload title itself
    // typed "feat." in the plain text of the credit — not when a bracket merely names a guest.

    @Test
    fun `a feat marker typed in the act credit moves the guest into the artist field`() {
        val result = parse("Noisia ft. Foreign Beggars - Shellshock", uploader = "Noisia")
        assertEquals("Noisia feat. Foreign Beggars", result.artist)
        assertEquals("Shellshock", result.title)
        assertEquals(listOf("Noisia", "Foreign Beggars"), result.artistCredits)
    }

    @Test
    fun `a bracket that merely names a guest stays in the title`() {
        val result = parse("Don Toliver - Cardigan (feat. Lil Durk)", uploader = "Don Toliver")
        assertEquals("Don Toliver", result.artist)
        assertEquals("Cardigan (feat. Lil Durk)", result.title)
        assertEquals(listOf("Don Toliver"), result.artistCredits)
    }

    @Test
    fun `a feat marker in the song text stays in the title`() {
        assertIdentity(
            "Sub Focus - Out the Blue ft. Alice Gold",
            uploader = "Sub Focus",
            artist = "Sub Focus",
            song = "Out the Blue ft. Alice Gold",
        )
    }

    @Test
    fun `a guest bracket after the song keeps the song's own brackets`() {
        // MusicBrainz files "Never Stop (feat. N'Dea Davenport) (Radio Edit)" under The Brand New
        // Heavies with the feat. parenthetical in the recording title, so it stays there.
        assertIdentity(
            "The Brand New Heavies - Never Stop (feat. N'Dea Davenport) (Radio Edit)",
            uploader = "The Brand New Heavies",
            artist = "The Brand New Heavies",
            song = "Never Stop (feat. N'Dea Davenport) (Radio Edit)",
        )
    }

    @Test
    fun `a guest bracket on a release upload stays in the title too`() {
        // The release credits two acts and the title names neither, so both are the act: the account
        // being one of them says how the file got here, not who made it.
        assertIdentity(
            "Pretty Issue (Remix) [feat. Hunxho]",
            uploader = "Fresco Trey",
            publisher = "Fresco Trey, JinoDaDon",
            artist = "Fresco Trey & JinoDaDon",
            song = "Pretty Issue [feat. Hunxho] (Remix)",
        )
    }

    // ---- self uploads and containers ----

    @Test
    fun `an account that names itself in the dash`() {
        assertIdentity("Kongsted - Chuck Norris", uploader = "Kongsted", artist = "Kongsted", song = "Chuck Norris")
    }

    @Test
    fun `a container word at the end of a name is not a container`() {
        assertIdentity("DJ Promo - Shut Up!", uploader = "Early Hardcore Channel", artist = "DJ Promo", song = "Shut Up!")
        assertIdentity("Kontor Records Promo - Song", uploader = "Kontor Records", artist = "Kontor Records", song = "Song")
    }

    // ---- a name is spelled the way it was typed ----

    @Test
    fun `a bracket inside a word stays part of it`() {
        // "B(if)tek" is one act, and padding the bracket out scrobbles to three names that do not
        // exist — which is what the whole name being unreadable costs.
        assertIdentity("B(if)tek - We Think You're Dishy", artist = "B(if)tek", song = "We Think You're Dishy")
        assertIdentity(
            "ENV(itre) - OCTODZE (CULPRATE REMIX)",
            artist = "ENV(itre)",
            song = "OCTODZE (CULPRATE Remix)",
        )
    }

    @Test
    fun `an unspaced dot is part of the word it sits in`() {
        // A dot or a bullet separates only when it is spaced; "Ad·ver·sary" is one act and not two.
        assertIdentity(
            "Ad·ver·sary - Bone Music (Antigen Shift Remix)",
            artist = "Ad·ver·sary",
            song = "Bone Music (Antigen Shift Remix)",
        )
        assertIdentity("P·A·L - Cighid (Edit) [FREE DL]", artist = "P·A·L", song = "Cighid (Edit)")
        // …and a spaced one still separates.
        assertIdentity("Artist · Song", artist = "Artist", song = "Song")
    }

    @Test
    fun `a version abbreviation names nobody`() {
        // "(ver. Radio Edit)" says which take it is; nobody is called "ver.", and the abbreviation is
        // left the way the release spells it.
        assertIdentity("Song (ver. Radio Edit)", artist = null, song = "Song (ver. Radio Edit)")
        assertIdentity("Song (Inst. Mix)", artist = null, song = "Song (Inst. Mix)")
    }

    @Test
    fun `a name that begins with a dash keeps it`() {
        assertIdentity(
            "Guano Apes - Open Your Eyes (-Tended Club Mix)",
            artist = "Guano Apes",
            song = "Open Your Eyes (-Tended Club Mix)",
        )
        assertIdentity(
            "Bombs (-Press 2 Remix) - Faithless",
            artist = "Faithless",
            song = "Bombs (-Press 2 Remix)",
        )
    }

    @Test
    fun `an initial is part of the maker's name`() {
        assertIdentity("Mac Miller - Clubhouse (Tape B Flip)", artist = "Tape B", song = "Clubhouse (Tape B Flip)")
        assertIdentity(
            "CRW Crew & Red Carpet - Feel Alright (Nicky G Mashup)",
            artist = "Nicky G",
            song = "Feel Alright (Nicky G Mashup)",
        )
    }

    // ---- what the uploader typed is what goes out ----

    @Test
    fun `the dash typed in front of the version bracket is part of the title`() {
        assertIdentity("310 - Mindspin - (John Anno Remix)", artist = "310", song = "Mindspin - (John Anno Remix)")
        assertIdentity("UNDONE - (Remastered)", artist = null, song = "UNDONE - (Remastered)")
        // …and it is not borrowed from the dash that split the act off the song.
        assertIdentity("P·A·L - Cighid (Edit)", artist = "P·A·L", song = "Cighid (Edit)")
        assertIdentity("Artist - Song - (Remix)", artist = "Artist", song = "Song - (Remix)")
        assertIdentity("Song (Remix)", artist = null, song = "Song (Remix)")
    }

    @Test
    fun `a symbol in a name is a letter of it`() {
        // The dingbats and the arrows are typography, not emoji: acts spell themselves with them.
        assertIdentity("愛乙女★DOLL - Song", artist = "愛乙女★DOLL", song = "Song")
        assertIdentity("きら☆ぴか - Song", artist = "きら☆ぴか", song = "Song")
        assertIdentity("Alexander “Skip” Spence - War in Peace (Instrumental)",
            artist = "Alexander “Skip” Spence", song = "War in Peace (Instrumental)")
        assertIdentity("(həd) p.e. - Girlfriend (Demo) [FREE DL]", artist = "(həd) p.e.", song = "Girlfriend (Demo)")
        // A real emoji is still debris, in the title and in a bracket of its own.
        assertIdentity("Song 🔥", artist = null, song = "Song")
        assertIdentity("Song (🔥)", artist = null, song = "Song")
    }

    @Test
    fun `a bracket of digits is only junk when it is a track number or a tag`() {
        assertIdentity("Artist - Song [01]", artist = "Artist", song = "Song")
        assertIdentity("Artist - Song (320)", artist = "Artist", song = "Song")
        assertIdentity("Artist - Song [Am]", artist = "Artist", song = "Song")
        // A year, a part number and an episode are how a release names itself.
        assertIdentity("Why Have My Loved Ones Gone (1861) (Live)",
            artist = null, song = "Why Have My Loved Ones Gone (1861) (Live)")
        assertIdentity("Night Beat (Take 3) (Instrumental)", artist = null, song = "Night Beat (Take 3) (Instrumental)")
        assertIdentity("7 Instead Of 8 [ASOT 593] (Original Mix)",
            artist = null, song = "7 Instead Of 8 [ASOT 593] (Original Mix)")
        // The bracket is part of the song; with no act in the title the reworker is the honest answer.
        assertIdentity("Mutate(d) (Pinch Rework)", artist = "Pinch", song = "Mutate(d) (Pinch Rework)")
    }

    @Test
    fun `the punctuation between two pieces is kept as typed`() {
        assertIdentity(
            "All Good Things (2006): All Good Things (Come To An End) (Radio Edit)",
            artist = null,
            song = "All Good Things (2006): All Good Things (Come To An End) (Radio Edit)",
        )
        assertIdentity("So Solid Crew - “Oh No” That’s the Word (Remix)",
            artist = "So Solid Crew", song = "“Oh No” That’s the Word (Remix)")
    }

    @Test
    fun `a credit list on the artist side is an ampersand list`() {        val result = parse("DJ Distortion X Mc Raw X Bass D X King Matthew - Hardcore", uploader = "dj distortion")
        assertEquals("DJ Distortion & Mc Raw & Bass D & King Matthew", result.artist)
        assertEquals("Hardcore", result.title)
    }

    // ---- the release credit is the credit ----

    @Test
    fun `a release that credits two acts is credited to both`() {
        // The dash names one of them, and crediting it alone loses the act the release also names.
        assertIdentity(
            title = "USH | Boiler Floor - Gotec Club | 2H Hard Industrial Set",
            uploader = "USH",
            publisher = "Gotec, USH",
            artist = "Gotec & USH",
            song = "Boiler Floor - Gotec Club | 2H Hard Industrial Set",
        )
    }

    @Test
    fun `a release that credits one act leaves the dash as it is`() {
        // One name says nothing the dash has not already said, so there is no list to credit.
        assertIdentity(
            title = "USH | Boiler Floor - Gotec Club | 2H Hard Industrial Set",
            uploader = "USH",
            publisher = "USH",
            artist = "USH",
            song = "Boiler Floor - Gotec Club | 2H Hard Industrial Set",
        )
    }

    @Test
    fun `an uncleared version of a two-act release still belongs to its maker`() {
        assertIdentity(
            title = "USH | Boiler Floor (Czyser Bootleg)",
            uploader = "Czyser",
            publisher = "Gotec, USH",
            artist = "Czyser",
            song = "Boiler Floor (Czyser Bootleg)",
        )
    }

    @Test
    fun `a release credit can confirm a dash with a missing space`() {
        assertIdentity("Sample Artist- Sample Song", publisher = "Sample Artist", artist = "Sample Artist", song = "Sample Song")
    }

    @Test
    fun `styled promo labels are removed without changing the song text`() {
        assertIdentity(
            "Maker - 𝕾𝖔𝖓𝖌 [𝐅𝐑𝐄𝐄 𝐃𝐎𝐖𝐍𝐋𝐎𝐀𝐃]", uploader = "Maker",
            artist = "Maker", song = "𝕾𝖔𝖓𝖌",
        )
    }

    @Test
    fun `a genre or tempo description does not extend a corroborated maker name`() {
        val result = parse("Original Artist - Song (Example Maker's 190 BPM Frenchcore Bootleg)", uploader = "Example Maker")
        assertEquals("Example Maker", result.artist)
        assertEquals(listOf("Example Maker"), result.versionArtists)
        assertEquals("Song (Example Maker's 190 BPM Frenchcore Bootleg)", result.title)
    }

    // ---- the genre tag an uploader appends ----

    @Test
    fun `a genre tag appended to the act is not part of the name`() {
        // The uploader tagged their own credit with the genre; the act is the name before it, and the
        // song keeps every word it was given.
        assertIdentity(
            title = "l19u1d PHONK - ПХОНК",
            uploader = "l19u1d",
            genre = "Phonk",
            artist = "l19u1d",
            song = "ПХОНК",
        )
    }

    @Test
    fun `the genre tag is read whatever case it is typed in`() {
        for (genre in listOf("Phonk", "phonk", "PHONK")) {
            assertIdentity("l19u1d PHONK - ПХОНК", uploader = "l19u1d", genre = genre, artist = "l19u1d", song = "ПХОНК")
        }
    }

    @Test
    fun `only a last word the genre names is dropped`() {
        assertIdentity("Phonk l19u1d - ПХОНК", uploader = "l19u1d", genre = "Phonk", artist = "Phonk l19u1d", song = "ПХОНК")
        assertIdentity("l19u1d PHONK - ПХОНК", uploader = "l19u1d", genre = "Hardcore", artist = "l19u1d PHONK", song = "ПХОНК")
        // "ID" is a genre an uploader tags with, and two letters are not a word to match a name on.
        assertIdentity("l19u1d ID - ПХОНК", uploader = "l19u1d", genre = "ID", artist = "l19u1d ID", song = "ПХОНК")
    }

    @Test
    fun `an act that is only the genre word keeps its name`() {
        assertIdentity("PHONK - ПХОНК", uploader = "PHONK", genre = "Phonk", artist = "PHONK", song = "ПХОНК")
    }

    // ---- trusting less than a dash ----

    @Test
    fun `the publisher carries the act when the title names nobody`() {
        assertIdentity("FLEX IT (VIENCA EDIT)", uploader = "VIENCΛ", publisher = "VIENCA, MPH, y3kfae", artist = "MPH & y3kfae", song = "FLEX IT (VIENCA Edit)")
    }

    @Test
    fun `an account that only reposts is not the act`() {
        val result = parse("qwvxz - plin", uploader = "unheardofaccount")
        // Nothing recognises either name, so the reading is the conventional one and the engine says
        // so with a low confidence rather than shouting.
        assertTrue(result.confidence < 0.82)
    }

    // ---- structure ----

    @Test
    fun `brackets in the song title survive`() {
        assertIdentity(
            "Fred again.. - Delilah (pull me out of this) [RVNS Edit]",
            uploader = "RVNS",
            artist = "Fred again..",
            song = "Delilah (pull me out of this) (RVNS Edit)",
        )
    }

    @Test
    fun `homoglyph spellings fold together`() {
        val latin = parser.parse(TitleInput("Track", "VIENCA", "VIENCA"))
        val greek = parser.parse(TitleInput("Track", "VIENCΛ", "VIENCA"))
        assertEquals(latin.artist, greek.artist)
    }

    // ---- a version word after the dash is a version, not a song ----

    @Test
    fun `a bare version after the dash becomes a version of the song`() {
        assertIdentity(
            title = "Some Song - Slowed",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Slowed)",
        )
    }

    @Test
    fun `the version after the dash carries its type`() {
        val sped = parse("Some Song - Sped Up", uploader = "Some Account")
        assertEquals("Some Song (Sped Up)", sped.title)
        assertEquals(VersionType.SPED_UP, sped.version)

        val reverb = parse("Some Song - Slowed + Reverb", uploader = "Some Account")
        assertEquals("Some Song (Slowed & Reverb)", reverb.title)
        assertEquals(VersionType.SLOWED, reverb.version)
    }

    @Test
    fun `a word that scales the version scales the version, not the act`() {
        // Uploaders write a speed marker as one phrase with a word in front of it ("Super Slowed"), and
        // only the bare spelling was a version head: the dash stayed a song/artist split, so the song
        // side became an act called after the song and the version became the song.
        assertIdentity(
            title = "Some Song - Super Slowed",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Super Slowed)",
        )
        assertIdentity(
            title = "Some Song - Ultra Slowed",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Ultra Slowed)",
        )
        assertIdentity(
            title = "Some Song - Hyper Sped Up",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Hyper Sped Up)",
        )
    }

    @Test
    fun `a reverb tail behind the scaled version stays in the version`() {
        assertIdentity(
            title = "Some Song - Super Slowed + Reverb",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Super Slowed & Reverb)",
        )
        assertIdentity(
            title = "Some Song - Deep Slowed n Reverb",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Deep Slowed n Reverb)",
        )
    }

    @Test
    fun `the release credit carries the act when the dash carries only a version`() {
        // Nothing on the dash names an act once the version is read and the version names nobody, so
        // the only name in the upload is the one the release credit states.
        val result = parse(
            "Some Song - Super Slowed",
            uploader = "Some Account",
            publisher = "Some Account, Other Account",
        )
        assertEquals("artist of «Some Song - Super Slowed»", "Some Account & Other Account", result.artist)
        assertEquals("title of «Some Song - Super Slowed»", "Some Song (Super Slowed)", result.title)
        assertEquals(VersionType.SLOWED, result.version)
        assertEquals(emptyList<String>(), result.versionArtists)
    }

    @Test
    fun `a scale word inside a version bracket names nobody`() {
        // The bracket route reaches the same reading: "Super" scales the take instead of being a maker,
        // which is what the player lists as who made the version.
        val result = parse("Some Song (Super Slowed)", uploader = "Some Account")
        assertEquals("Some Account", result.artist)
        assertEquals("Some Song (Super Slowed)", result.title)
        assertEquals(emptyList<String>(), result.versionArtists)
    }

    @Test
    fun `a take that opens the side keeps what the uploader wrote after it`() {
        // The take comes first and the rest of the side follows it: what else was done to the file, the
        // maker's own group, or a note. Only the take is the version; the group keeps its own reading.
        val doubled = parse("Some Song - Sped Up (Bass Boost)", uploader = "Some Account")
        assertEquals("Some Account", doubled.artist)
        assertEquals("Some Song (Bass Boost) (Sped Up)", doubled.title)
        assertEquals(VersionType.SPED_UP, doubled.version)

        val makers = parse("Some Song - Slowed & Reverb (Some Maker, Other Maker)", uploader = "Some Account")
        assertEquals("Some Account", makers.artist)
        assertEquals(VersionType.SLOWED, makers.version)
        assertTrue(makers.title.contains("(Slowed & Reverb)"))
        assertTrue(makers.title.contains("(Some Maker, Other Maker)"))
        // The makers of the version are still read as makers, not as the act.
        assertEquals(emptyList<String>(), makers.versionArtists)
    }

    @Test
    fun `two takes joined by a slash are one take`() {
        // A scene joins the two markers with a slash and no spaces, and the scanner reads that slash as
        // a side of its own: the last side then looked like an act called after the second take.
        assertIdentity(
            title = "Some Song - Sped Up/Nightcore",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Sped Up Nightcore)",
        )
        assertIdentity(
            title = "Some Song - Slowed / Daycore",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Slowed Daycore)",
        )
    }

    @Test
    fun `a take word that is also an act name stays an act after the dash`() {
        // Only the speed markers turn a dash into a version. "Mashup" and "Live" are names accounts
        // upload under, and reading one as a version deletes the act from the scrobble.
        assertIdentity(
            title = "Some Song - Mashup",
            uploader = "Some Account",
            artist = "Some Song",
            song = "Mashup",
        )
        assertIdentity(
            title = "Some Song - Live",
            uploader = "Some Account",
            artist = "Some Song",
            song = "Live",
        )
    }

    @Test
    fun `an em dash before a version reads the same way`() {
        assertIdentity(
            title = "Some Song – Slowed",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Slowed)",
        )
    }

    @Test
    fun `a chain of speed markers is the marker the file was run through`() {
        assertIdentity(
            title = "Some Song - Sped Up Nightcore",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Sped Up Nightcore)",
        )
        assertIdentity(
            title = "Some Song - Hardstyle Slowed",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Hardstyle Slowed)",
        )
    }

    @Test
    fun `a maker named beside the take keeps the song`() {
        // The take closes the side, so the words in front of the marker are whoever made it: the song
        // stays the song and the maker stays in the bracket.
        val named = parse("Some Song - Some Maker Slowed", uploader = "Some Account")
        assertEquals("Some Account", named.artist)
        assertEquals("Some Song (Some Maker Slowed)", named.title)
        assertEquals(listOf("Some Maker"), named.versionArtists)

        val attributed = parse("Some Song - Slowed by Some Maker", uploader = "Some Account")
        assertEquals("Some Account", attributed.artist)
        assertEquals("Some Song (Some Maker Slowed)", attributed.title)
    }

    @Test
    fun `a side that only begins with a marker stays a name`() {
        // A take closes the side or it is not the take: "Slowed Sister" is a name and the song is
        // theirs. A take word that is not a speed marker is not read as one at all.
        assertEquals(null, parse("Some Song - Slowed Sister", uploader = "Some Account").version)
        assertEquals(null, parse("Some Song - Bass Boosted", uploader = "Some Account").version)
    }

    @Test
    fun `the slowed spellings uploads invent are one take`() {
        assertIdentity(
            title = "Some Song - Slowed to Perfection",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Slowed to Perfection)",
        )
        assertIdentity(
            title = "Some Song - Daycore",
            uploader = "Some Account",
            artist = "Some Account",
            song = "Some Song (Daycore)",
        )
    }

    @Test
    fun `a dash before a real act name is still an act`() {
        assertIdentity(
            title = "Spring - Mr. Polska",
            uploader = "Mr. Polska",
            artist = "Mr. Polska",
            song = "Spring",
        )
    }

    // ---- a plus glued into a name is not a credit separator ----

    @Test
    fun `a plus with no spaces is part of the act name`() {
        assertEquals(listOf("t+pazolite"), Text.creditNames("t+pazolite"))
        assertEquals(listOf("t", "pazolite"), Text.creditNames("t + pazolite"))
    }

    @Test
    fun `an act whose name holds a plus stays one credit`() {
        val r = parse(
            "t+pazolite - Rave Devolution(苔原 KICK Edit)",
            uploader = "苔原",
            publisher = "苔原",
        )
        assertEquals("t+pazolite", r.artist)
        assertEquals(listOf("t+pazolite"), r.artistCredits)
        assertEquals("Rave Devolution (苔原 KICK Edit)", r.title)
        assertEquals(VersionType.EDIT, r.version)
    }

    // ---- the upload's own metadata is not part of a name ----

    @Test
    fun `a remix line inside a publisher credit does not cut the act name`() {
        val r = parse(
            "Spider Dance (Camellia Remix)",
            uploader = "FPSK",
            publisher = "Toby Fox (remixed by Camellia)",
            genre = "Drumstep",
        )
        assertEquals("Toby Fox", r.artist)
        assertEquals("Spider Dance (Camellia Remix)", r.title)
        assertEquals(VersionType.REMIX, r.version)
    }

    @Test
    fun `a genre that is the whole act does not shorten it`() {
        val r = parse(
            "Panda Eyes x Teminite - Highscore",
            uploader = "Panda Eyes",
            publisher = "Panda Eyes, Teminite",
            genre = "Panda Eyes",
        )
        assertEquals("Panda Eyes & Teminite", r.artist)
        assertEquals(listOf("Panda Eyes", "Teminite"), r.artistCredits)
        assertEquals("Highscore", r.title)
    }

    @Test
    fun `the genre inside a version bracket is not a maker`() {
        val r = parse(
            "NIMDA - RENEGADE BXSTARD [Uptempo Bootleg]",
            uploader = "NIMDA",
            genre = "Uptempo",
        )
        assertEquals("NIMDA", r.artist)
        assertEquals("RENEGADE BXSTARD (Uptempo Bootleg)", r.title)
        assertEquals(VersionType.BOOTLEG, r.version)
        assertEquals(emptyList<String>(), r.versionArtists)
    }
}
