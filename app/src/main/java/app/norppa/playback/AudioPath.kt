package app.norppa.playback

import app.norppa.cast.CastProtocol
import app.norppa.cast.CastState
import app.norppa.cast.castVolumePercent
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10

/** One stop of the sound on its way from SoundCloud to the ear. */
data class PathStep(val stage: String, val summary: String, val details: List<Pair<String, String?>> = emptyList())

data class Signal(val bits: String? = null, val rateHz: Int? = null, val channels: Int? = null) {
    fun label(): String? = listOfNotNull(
        bits?.let { "$it PCM" },
        rateHz?.let(::rateLabel),
        channels?.let(::channelLabel),
    ).joinToString(", ").ifEmpty { null }
}

data class TrackReading(
    val signal: Signal,
    val bufferMs: Int,
    val underruns: Int,
    val deviceType: String?,
    val deviceName: String?,
    val deviceMaxRateHz: Int?,
)

/** What [AudioPathMonitor] measured. */
data class AudioPathReading(
    val codec: String?,
    val bitrate: Int?,
    val source: Signal,
    val decoder: String?,
    val decoded: Signal?,
    val trimStart: Int,
    val trimEnd: Int,
    val speed: Float,
    val volume: Float,
    val track: TrackReading?,
    val mixerRateHz: Int?,
    val mediaVolume: Int,
    val mediaVolumeMax: Int,
    /** Auto DJ volume matching. */
    val matched: Float = 1f,
)

/** The path through this phone. */
internal fun localPath(
    stats: AudioStats?,
    reading: AudioPathReading?,
    downloaded: Boolean,
): List<PathStep> {
    val source = sourceStep(stats, reading, downloaded) ?: return emptyList()
    if (reading == null) return listOf(source)
    return listOfNotNull(
        source,
        reading.decoder?.let { PathStep("Decoder", reading.decoded?.label() ?: "Starting", listOf("Name" to it)) },
        reading.decoded?.let { processingStep(reading, it) },
        reading.track?.let { mixerStep(reading, it) },
        reading.track?.deviceType?.let { type ->
            PathStep(
                "Output",
                reading.track.deviceName ?: type,
                listOf(
                    "Type" to type.takeIf { reading.track.deviceName != null },
                    "Volume" to "${reading.mediaVolume} of ${reading.mediaVolumeMax}",
                ),
            )
        },
    )
}

/** The path while a receiver plays: the phone hands the stream on and the receiver decodes it. */
internal fun castPath(stats: AudioStats?, cast: CastState, downloaded: Boolean): List<PathStep> {
    val device = cast.device ?: return emptyList()
    val url = cast.media?.streamUrl
    val known = (stats ?: AudioStats()).let {
        it.copy(
            bitrateKbps = it.bitrateKbps ?: url?.let(::nominalKbps),
            protocol = it.protocol ?: cast.media?.let { media -> if (media.hls) "HLS" else "Progressive" },
        )
    }
    return listOfNotNull(
        sourceStep(known, null, downloaded),
        PathStep("Phone", "Passed on unchanged"),
        PathStep(
            "Receiver",
            device.name,
            listOf(
                "Connection" to when (device.protocol) {
                    CastProtocol.FCAST -> "FCast"
                    CastProtocol.GOOGLE_CAST -> "Google Cast"
                    CastProtocol.DLNA -> "DLNA"
                    CastProtocol.SONOS -> "Sonos"
                },
                "Volume" to "${castVolumePercent(cast.volume)}%",
            ),
        ),
    )
}

private fun sourceStep(stats: AudioStats?, reading: AudioPathReading?, downloaded: Boolean): PathStep? {
    if (stats == null && reading == null) return null
    val codec = (reading?.codec ?: stats?.codec)?.let(::codecLabel)
    val kbps = reading?.bitrate?.div(1000) ?: stats?.bitrateKbps
    val signal = Signal(
        rateHz = reading?.source?.rateHz ?: stats?.sampleRateHz,
        channels = reading?.source?.channels ?: stats?.channels,
    )
    return PathStep(
        "Source",
        listOfNotNull(codec, kbps?.let { "$it kbps" }).joinToString(", ").ifEmpty { "SoundCloud" },
        listOf(
            "Format" to signal.label(),
            "Delivery" to if (downloaded) "Downloaded" else stats?.protocol,
            "Encryption" to stats?.encryption,
        ),
    )
}

private fun processingStep(reading: AudioPathReading, decoded: Signal): PathStep? {
    val out = reading.track?.signal
    val details = listOfNotNull(
        // Media3 drops the silence an encoder pads a file with, which is what makes albums gapless.
        ("Gapless trim" to "${number(reading.trimStart)} + ${number(reading.trimEnd)} samples")
            .takeIf { reading.trimStart > 0 || reading.trimEnd > 0 },
        ("Bit depth" to "${decoded.bits} to ${out?.bits}")
            .takeIf { decoded.bits != null && out?.bits != null && decoded.bits != out.bits },
        ("Speed" to String.format(Locale.getDefault(), "%.2f×", reading.speed)).takeIf { reading.speed != 1f },
        ("Volume" to "${(reading.volume * 100).toInt()}%").takeIf { reading.volume != 1f },
        ("Auto DJ volume" to decibels(20 * log10(reading.matched.toDouble())))
            .takeIf { abs(reading.matched - 1f) > .006f },
    )
    return PathStep("Processing", details.joinToString(", ") { it.first }, details).takeIf { details.isNotEmpty() }
}

private fun mixerStep(reading: AudioPathReading, track: TrackReading): PathStep? {
    val mixer = reading.mixerRateHz ?: return null
    val from = track.signal.rateHz
    return PathStep(
        "Mixer",
        if (from == null || from == mixer) rateLabel(mixer) else "${rateLabel(from)} to ${rateLabel(mixer)}",
        listOf("Buffer" to "${track.bufferMs} ms", "Dropouts" to number(track.underruns)),
    )
}

internal fun decibels(value: Double): String =
    String.format(Locale.getDefault(), "%+.1f dB", value).replace('-', '−')

/** SoundCloud names the preset in the address (`/aac_160k/`, `.128.mp3/`), and its manifests carry no bitrate. */
internal fun nominalKbps(url: String): Int? {
    val path = url.substringBefore('?')
    val match = Regex("""/[a-z0-9]+_(\d{2,3})k/""").find(path) ?: Regex("""\.(\d{2,3})\.(?:mp3|opus|m4a)\b""").find(path)
    return match?.groupValues?.get(1)?.toIntOrNull()
}

internal fun codecLabel(codec: String): String = when (codec.lowercase()) {
    "mp4a.40.2" -> "AAC-LC"
    "mp4a.40.5" -> "HE-AAC"
    "mp4a.40.29" -> "HE-AAC v2"
    "mp4a.40.34", "mp4a.6b", "mp4a.69", "audio/mpeg" -> "MP3"
    "audio/mp4a-latm" -> "AAC"
    "opus", "audio/opus" -> "Opus"
    "flac", "audio/flac" -> "FLAC"
    else -> codec
}

private fun channelLabel(count: Int): String = when (count) {
    1 -> "Mono"
    2 -> "Stereo"
    else -> "$count channels"
}

internal fun rateLabel(hz: Int): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 }.format(hz / 1000.0) + " kHz"

private fun number(value: Int): String = NumberFormat.getIntegerInstance().format(value)
