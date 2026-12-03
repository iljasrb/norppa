package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ChunkRole
import app.norppa.data.scrobble.ScrobbleRules
import org.junit.Assert.assertEquals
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

    @Test
    fun `a credit list on the artist side is an ampersand list`() {
        val result = parse("DJ Distortion X Mc Raw X Bass D X King Matthew - Hardcore", uploader = "dj distortion")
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
}
