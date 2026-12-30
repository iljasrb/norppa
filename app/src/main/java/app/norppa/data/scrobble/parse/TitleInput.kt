package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.IdentitySource
import app.norppa.data.scrobble.TitleChunk

/** What the parser was told about an upload. The same shape as a SoundCloud track, without Android. */
internal data class TitleInput(
    val title: String,
    val uploader: String?,
    val publisherArtist: String? = null,
    val album: String? = null,
    val genre: String? = null,
    /** The title the release was registered under. Set by the distributor, so it carries no packaging. */
    val releaseTitle: String? = null,
    /** How this account writes its titles, when the listener's corrections have shown it. */
    val habit: DashHabit? = null,
)

/** Which side of the dash an account puts the act on. */
internal enum class DashHabit { ACT_FIRST, ACT_LAST, NO_ACT }

/** What the parser decided, with the reasoning that decided it. */
internal data class ParseResult(
    val artist: String?,
    /**
     * The credit as the truth of the reading: the acts in credit order. [artist] is only the rendered
     * display string derived from this list, so the payload layer can choose per service (Last.fm
     * takes the first act, ListenBrainz the joined string and every act's MBID).
     */
    val artistCredits: List<String> = emptyList(),
    val title: String,
    /** The title before the version credits are appended, including any of its own brackets. */
    val baseTitle: String = title,
    val version: VersionType? = null,
    val versionArtists: List<String> = emptyList(),
    val finalVersionArtists: List<String> = emptyList(),
    val source: IdentitySource,
    val confidence: Double,
    val reasons: List<String> = emptyList(),
    /** Every hypothesis that was considered, best first: the runner-up is what the margin is against. */
    val hypotheses: List<Hypothesis> = emptyList(),
    /** The title cut into the pieces the reading used, in the order they were typed. */
    val chunks: List<TitleChunk> = emptyList(),
)

/** One way of reading a title: which side is the act, which is the song, and what scored it. */
internal data class Hypothesis(
    val artistRaw: String,
    val titleRaw: String,
    val source: IdentitySource,
    val score: Double = 0.0,
    val features: Map<String, Double> = emptyMap(),
    val notes: List<String> = emptyList(),
    /** Which dash-separated sides ended up as the song; empty for a reading of the whole title. */
    val titleSides: Set<Int> = emptySet(),
    /** Which side this reading credits as the act, or null when no side names one. */
    val artistSide: Int? = null,
    /** Every side the act takes up, when several acts were written with dashes between them. */
    val artistSides: Set<Int> = setOfNotNull(artistSide),
    /** The act was in a bracket behind the song, so no side of its own is it. */
    val inBracket: Boolean = false,
    /** A bracket behind the song names the account and no version: what the account did is not said. */
    val songSigned: Boolean = false,
) {
    val habit: DashHabit?
        get() = when {
            artistRaw.isBlank() -> DashHabit.NO_ACT
            source == IdentitySource.DASH_FLIP -> DashHabit.ACT_LAST
            artistSide == 0 -> DashHabit.ACT_FIRST
            else -> null
        }
}
