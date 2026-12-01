package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.IdentitySource

/** What the parser was told about an upload. The same shape as a SoundCloud track, without Android. */
internal data class TitleInput(
    val title: String,
    val uploader: String?,
    val publisherArtist: String? = null,
    val album: String? = null,
    val genre: String? = null,
)

/** What the parser decided, with the reasoning that decided it. */
internal data class ParseResult(
    val artist: String?,
    val title: String,
    val version: VersionType? = null,
    val versionArtists: List<String> = emptyList(),
    val source: IdentitySource,
    val confidence: Double,
    val reasons: List<String> = emptyList(),
    /** Every hypothesis that was considered, best first. The debug log prints the top ones. */
    val hypotheses: List<Hypothesis> = emptyList(),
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
)
