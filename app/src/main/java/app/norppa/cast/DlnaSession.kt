package app.norppa.cast

import android.util.Log
import android.util.Xml
import app.norppa.data.remote.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.SAXException
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal data class DlnaDescriptor(
    val id: String,
    val name: String,
    val avTransportType: String,
    val avTransportUrl: String,
    val renderingControlType: String?,
    val renderingControlUrl: String?,
    val isSonos: Boolean = false,
)

internal suspend fun fetchDlnaDescriptor(location: String): DlnaDescriptor =
    withContext(Dispatchers.IO) {
        try {
            val locationUri = validatedLocalHttpUri(location)
            val response = localHttpRequest(locationUri, "GET")
            check(response.status in 200..299) { "DLNA descriptor fetch failed with HTTP ${response.status}" }
            parseDlnaDescriptor(locationUri, parseXml(response.body))
        } catch (error: Exception) {
            Log.w("NorppaCast", "fetchDlnaDescriptor failed: ${error.message}")
            throw error
        }
    }

internal fun parseDlnaDescriptor(location: URI, document: Document): DlnaDescriptor {
    val root = document.documentElement
    val devices = document.elements("device")
    val parent = devices.firstOrNull() ?: error("Missing DLNA device")
    fun Element.service(name: String) = children("serviceList").flatMap { it.children("service") }
        .firstOrNull { it.field("serviceType")?.contains(":$name:") == true }

    // Bridges can expose a server and a renderer with separate transport controls.
    val device = devices.firstOrNull {
        it.field("deviceType")?.contains(":MediaRenderer:") == true && it.service("AVTransport") != null
    } ?: devices.firstOrNull { it.service("AVTransport") != null } ?: error("Missing AVTransport service")
    val sonos = parent.field("manufacturer")?.contains("Sonos", true) == true
    val identity = if (sonos) parent else device
    val name = identity.field("roomName")?.takeIf { sonos }
        ?: identity.field("friendlyName") ?: parent.field("friendlyName") ?: error("Missing DLNA name")
    val base = root.field("URLBase")?.let { validatedLocalHttpUri(location.resolve(it).toString()) } ?: location
    val transport = requireNotNull(device.service("AVTransport"))
    val rendering = device.service("RenderingControl")
    return DlnaDescriptor(
        identity.field("UDN") ?: parent.field("UDN") ?: location.toString(),
        name,
        requireNotNull(transport.field("serviceType")),
        resolveLocalControlUrl(base, requireNotNull(transport.field("controlURL"))),
        rendering?.field("serviceType"),
        rendering?.field("controlURL")?.let { resolveLocalControlUrl(base, it) },
        sonos,
    )
}

private fun Element.children(name: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
        .filter { (it.localName ?: it.nodeName) == name }

private fun Element.field(name: String) = children(name).firstOrNull()?.textContent?.trim()?.takeIf(String::isNotEmpty)

internal fun dlnaMetadata(mediaUrl: String, media: CastMedia): String = buildString {
    append("""<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="0" restricted="1">""")
    append("<dc:title>${xmlEscape(media.title)}</dc:title>")
    media.artist?.let {
        append("<dc:creator>${xmlEscape(it)}</dc:creator>")
        append("<upnp:artist>${xmlEscape(it)}</upnp:artist>")
    }
    append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
    media.artworkUrl?.let { append("<upnp:albumArtURI>${xmlEscape(it)}</upnp:albumArtURI>") }
    val mime = xmlEscape(media.mimeType.substringBefore(';').trim())
    append("""<res protocolInfo="http-get:*:$mime:*" """)
    // Sonos treats an explicit zero duration as an endless track.
    if (media.durationMs >= 1000L) append("""duration="${formatDlnaTime(media.durationMs)}" """)
    append(">${xmlEscape(mediaUrl)}</res></item></DIDL-Lite>")
}

internal class DlnaControlRejected(action: String, status: Int) :
    IllegalStateException("SOAP $action rejected with HTTP $status")

internal fun CastSessionState.dlnaEnded(
    stopped: Boolean,
    status: String?,
    position: Long,
    duration: Long,
    lastPlaying: Long?,
    interval: Long,
): Boolean {
    if (!stopped || status.equals("ERROR_OCCURRED", true)) return false
    if (hasEnded) return true
    if (duration <= 0L) return isPlaying && (lastPlaying ?: 0L) > 0L && status.equals("OK", true)
    return castPlaybackEndedNearDuration(isPlaying, stopped, position, duration, lastPlaying ?: position, interval)
}

internal suspend fun startDlnaPlayback(
    positionMs: Long,
    autoplay: Boolean,
    seek: suspend (Long) -> Unit,
    play: suspend () -> Unit,
): Long {
    // Some renderers only support Seek in PLAYING. Never start a paused handoff to seek.
    var positioned = positionMs <= 0L || attempt { seek(positionMs) } != null
    if (autoplay) {
        play()
        if (!positioned) positioned = attempt { seek(positionMs) } != null
    }
    return if (positioned) positionMs else 0L
}

internal class DlnaSession(
    private val scope: CoroutineScope,
    private val descriptorLocation: String,
) : CastSession {
    private val _state = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = _state.asStateFlow()
    private lateinit var descriptor: DlnaDescriptor
    private var pollingJob: Job? = null
    private var lastPoll: TimeMark? = null
    private var lastVolumePoll: TimeMark? = null

    @Volatile private var lastPlayingPositionMs: Long? = null

    @Volatile private var lastPlayingTrackUri: String? = null

    private val seekLock = Any()

    @Volatile private var seekGeneration = 0L

    private var restartPending = false
    private var pendingSeekMs: Long? = null

    @Volatile private var stopRequested = false

    @Volatile
    private var mediaGeneration = 0L

    @Volatile
    private var closed = false

    override suspend fun load(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    ) = withContext(Dispatchers.IO) {
        Log.d("NorppaCast", "load url=$mediaUrl positionMs=$positionMs autoplay=$autoplay")
        check(!closed)
        pollingJob?.cancelAndJoin()
        pollingJob = null
        this@DlnaSession.mediaGeneration = mediaGeneration
        seekGeneration++
        restartPending = false
        if (::descriptor.isInitialized) {
            runCatching { stop() }
        } else {
            descriptor = fetchDlnaDescriptor(descriptorLocation)
        }
        Log.d("NorppaCast", "descriptor name=${descriptor.name} isSonos=${descriptor.isSonos} avTransportUrl=${descriptor.avTransportUrl}")
        lastPoll = null
        lastVolumePoll = null
        lastPlayingPositionMs = null
        lastPlayingTrackUri = null
        stopRequested = false
        val didl = dlnaMetadata(mediaUrl, media)
        val setUriResult =
            runCatching {
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "SetAVTransportURI",
                    "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(
                        mediaUrl,
                    )}</CurrentURI><CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>",
                    logFailure = false,
                )
            }
        if (setUriResult.isFailure) {
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "SetAVTransportURI",
                "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(
                    mediaUrl,
                )}</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>",
                logFailure = false,
            )
        }
        Log.d("NorppaCast", "SetAVTransportURI done")
        normalizeSonosPlayMode()
        pendingSeekMs = null
        val startPosition = startDlnaPlayback(positionMs, autoplay, ::seekTo, ::play)
        if (!autoplay && positionMs > 0L && startPosition == 0L) pendingSeekMs = positionMs
        _state.value =
            CastSessionState(
                connected = true,
                isPlaying = autoplay,
                isBuffering = autoplay,
                positionMs = startPosition,
                durationMs = media.durationMs,
                volume = readVolume(logFailure = false) ?: _state.value.volume,
                mediaGeneration = mediaGeneration,
            )
        lastVolumePoll = TimeSource.Monotonic.markNow()
        if (pollingJob == null) {
            pollingJob =
                scope.launch(Dispatchers.IO) {
                    var consecutiveErrors = 0
                    while (isActive && !closed) {
                        delay((if (_state.value.isPlaying) POLL_INTERVAL_MS else IDLE_POLL_INTERVAL_MS).milliseconds)
                        val ok = runCatching { pollState() }.isSuccess
                        if (ok) {
                            consecutiveErrors = 0
                        } else {
                            consecutiveErrors++
                            if (consecutiveErrors >= MAX_CONSECUTIVE_POLL_ERRORS) {
                                close()
                            }
                        }
                    }
                }
        }
    }

    override suspend fun play() =
        withContext(Dispatchers.IO) {
            Log.d("NorppaCast", "play")
            stopRequested = false
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "Play",
                "<InstanceID>0</InstanceID><Speed>1</Speed>",
                logFailure = false,
            )
            pendingSeekMs?.let { target -> attempt { seekTo(target) } }
            _state.update { it.copy(isPlaying = true, isBuffering = true, hasEnded = false) }
            Unit
        }

    override suspend fun pause() =
        withContext(Dispatchers.IO) {
            Log.d("NorppaCast", "pause")
            soap(descriptor.avTransportUrl, descriptor.avTransportType, "Pause", "<InstanceID>0</InstanceID>", logFailure = false)
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
            Unit
        }

    override suspend fun seekTo(positionMs: Long) =
        withContext(Dispatchers.IO) {
            Log.d("NorppaCast", "seekTo positionMs=$positionMs")
            synchronized(seekLock) {
                pendingSeekMs = null
                seekGeneration++
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = null
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "Seek",
                    "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
                    logFailure = false,
                )
                _state.update { it.copy(positionMs = positionMs, hasEnded = false) }
            }
            Unit
        }

    override suspend fun setVolume(volume: Float) =
        withContext(Dispatchers.IO) {
            Log.d("NorppaCast", "setVolume volume=$volume")
            val controlUrl = descriptor.renderingControlUrl ?: return@withContext
            val controlType = descriptor.renderingControlType ?: return@withContext
            val requestedVolume = dlnaVolumePercent(volume)
            runCatching {
                soap(
                    controlUrl,
                    controlType,
                    "SetVolume",
                    "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$requestedVolume</DesiredVolume>",
                )
            }.onSuccess {
                synchronized(seekLock) {
                    val actualVolume = readVolume(logFailure = false) ?: requestedVolume / 100f
                    _state.value = _state.value.copy(volume = actualVolume)
                    lastVolumePoll = TimeSource.Monotonic.markNow()
                }
            }.onFailure {
                Log.w("NorppaCast", "Volume control failed: ${it::class.simpleName}: ${it.message}")
            }
            Unit
        }

    override suspend fun stop() =
        withContext(Dispatchers.IO) {
            Log.d("NorppaCast", "stop")
            stopRequested = true
            soap(descriptor.avTransportUrl, descriptor.avTransportType, "Stop", "<InstanceID>0</InstanceID>", logFailure = false)
            Unit
        }

    private fun pollState() =
        synchronized(seekLock) {
            val pollIntervalMs = lastPoll?.elapsedNow()?.inWholeMilliseconds?.coerceAtLeast(POLL_INTERVAL_MS) ?: POLL_INTERVAL_MS
            lastPoll = TimeSource.Monotonic.markNow()
            val current = _state.value
            val pollGeneration = mediaGeneration
            val pollSeekGeneration = seekGeneration
            val transport =
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "GetTransportInfo",
                    "<InstanceID>0</InstanceID>",
                )
            val transportState = transport.text("CurrentTransportState")
            val stopped = transportState == "STOPPED" || transportState == "NO_MEDIA_PRESENT"
            // Some devices discard position data as soon as the track ends.
            val position = if (transportState == "NO_MEDIA_PRESENT") null else try {
                soap(descriptor.avTransportUrl, descriptor.avTransportType, "GetPositionInfo", "<InstanceID>0</InstanceID>")
            } catch (error: Exception) {
                if (!stopped) throw error
                null
            }
            if (pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration) return@synchronized
            val positionMs = position?.text("RelTime")?.let(::parseDlnaTime) ?: current.positionMs
            val durationMs = position?.text("TrackDuration")?.let(::parseDlnaTime)?.takeIf { it > 0L } ?: current.durationMs
            val trackUri = position?.text("TrackURI")
            val transportStatus = transport.text("CurrentTransportStatus")
            val volume =
                if (lastVolumePoll?.elapsedNow()?.inWholeMilliseconds?.let { it >= VOLUME_POLL_INTERVAL_MS } != false) {
                    lastVolumePoll = TimeSource.Monotonic.markNow()
                    readVolume(logFailure = false) ?: current.volume
                } else {
                    current.volume
                }
            val isPlaying = transportState == "PLAYING" || transportState == "TRANSITIONING"
            val isBuffering = transportState == "TRANSITIONING"
            normalizeSonosPlayMode()
            if (pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration) return@synchronized
            if (!trackUri.isNullOrEmpty() && lastPlayingTrackUri != null && trackUri != lastPlayingTrackUri) {
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = trackUri
            }
            val wasPlaying = current.isPlaying && lastPlayingPositionMs != null
            val restarted =
                descriptor.isSonos &&
                    (
                        restartPending ||
                            castPlaybackRestartedNearDuration(
                                wasPlaying = wasPlaying,
                                isPlaying = transportState == "PLAYING",
                                sameMedia = trackUri != null && trackUri == lastPlayingTrackUri,
                                positionMs = positionMs,
                                durationMs = durationMs,
                                lastPlayingPositionMs = lastPlayingPositionMs ?: positionMs,
                                pollIntervalMs = pollIntervalMs,
                            )
                    )
            if (restarted) {
                restartPending = true
                runCatching {
                    soap(
                        descriptor.avTransportUrl,
                        descriptor.avTransportType,
                        "Stop",
                        "<InstanceID>0</InstanceID>",
                        logFailure = false,
                    )
                }.getOrThrow()
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = null
            } else if (transportState == "PLAYING") {
                lastPlayingPositionMs = positionMs
                lastPlayingTrackUri = trackUri
            }
            val updated =
                CastSessionState(
                    connected = true,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    volume = volume,
                    hasEnded = !stopRequested && (restarted || current.dlnaEnded(
                        stopped, transportStatus, positionMs, durationMs, lastPlayingPositionMs, pollIntervalMs,
                    )),
                    mediaGeneration = pollGeneration,
                )
            if (!_state.compareAndSet(current, updated)) return@synchronized
            if (isPlaying != current.isPlaying || isBuffering != current.isBuffering || positionMs != current.positionMs) {
                Log.d("NorppaCast", "poll state=$transportState pos=$positionMs dur=$durationMs ended=${updated.hasEnded}")
            }
        }

    private fun normalizeSonosPlayMode() {
        if (!descriptor.isSonos) return
        val mode =
            runCatching {
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "GetTransportSettings",
                    "<InstanceID>0</InstanceID>",
                    logFailure = false,
                ).text("PlayMode")
            }.getOrNull() ?: return
        if (mode == "NORMAL") return
        runCatching {
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "SetPlayMode",
                "<InstanceID>0</InstanceID><NewPlayMode>NORMAL</NewPlayMode>",
                logFailure = false,
            )
        }
    }

    private fun readVolume(logFailure: Boolean = true): Float? {
        val url = descriptor.renderingControlUrl ?: return null
        val type = descriptor.renderingControlType ?: return null
        return runCatching {
            soap(url, type, "GetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>", logFailure = logFailure)
                .text("CurrentVolume")
                ?.toFloatOrNull()
                ?.div(100f)
                ?.coerceIn(0f, 1f)
        }.getOrNull()
    }

    private fun soap(
        url: String,
        serviceType: String,
        action: String,
        arguments: String,
        logFailure: Boolean = true,
    ): Document {
        val endpoint = validatedLocalHttpUri(url)
        val envelope =
            """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${xmlEscape(
                serviceType,
            )}">$arguments</u:$action></s:Body></s:Envelope>"""
        val response =
            try {
                localHttpRequest(
                    uri = endpoint,
                    method = "POST",
                    headers =
                        mapOf(
                            "Content-Type" to "text/xml; charset=utf-8",
                            "SOAPACTION" to "\"$serviceType#$action\"",
                        ),
                    body = envelope.toByteArray(Charsets.UTF_8),
                )
            } catch (error: Exception) {
                if (logFailure) {
                    Log.w("NorppaCast", "SOAP $action request failed: ${error.message}", error)
                }
                throw error
            }
        if (response.status !in 200..299) {
            val error = if (response.status == 500 && action in setOf("Seek", "Pause")) {
                DlnaControlRejected(action, response.status)
            } else {
                IllegalStateException("SOAP $action failed with HTTP ${response.status}")
            }
            if (logFailure) {
                Log.w("NorppaCast", "SOAP $action request failed: ${error.message}", error)
            }
            throw error
        }
        return try {
            parseXml(response.body).also { Log.d("NorppaCast", "SOAP $action OK") }
        } catch (error: Exception) {
            if (logFailure) {
                Log.w("NorppaCast", "SOAP $action response could not be parsed: ${error.message}", error)
            }
            throw error
        }
    }

    override fun close() {
        if (closed) return
        Log.d("NorppaCast", "closing session")
        closed = true
        pollingJob?.cancel()
        _state.value = CastSessionState(mediaGeneration = mediaGeneration)
    }
}

internal fun formatDlnaTime(positionMs: Long): String {
    val totalSeconds = positionMs.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = totalSeconds % 3600L / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
}

internal fun parseDlnaTime(value: String): Long? {
    val parts = value.trim().split(':')
    if (parts.size != 3) return null
    val hours = parts[0].toLongOrNull() ?: return null
    val minutes = parts[1].toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    val seconds = parts[2].substringBefore('.').toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    return (hours * 3600L + minutes * 60L + seconds) * 1000L
}

private fun validatedLocalHttpUri(value: String): URI {
    val uri = URI(value)
    require(uri.scheme.equals("http", true))
    require(uri.userInfo == null && uri.host != null)
    require(InetAddress.getAllByName(uri.host).all(::isLocalNetworkAddress))
    return uri
}

private fun resolveLocalControlUrl(
    base: URI,
    controlUrl: String,
): String = validatedLocalHttpUri(base.resolve(controlUrl.trim()).toString()).toString()

private data class LocalHttpResponse(
    val status: Int,
    val body: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as LocalHttpResponse

        if (status != other.status) return false
        if (!body.contentEquals(other.body)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + body.contentHashCode()
        return result
    }
}

private fun localHttpRequest(
    uri: URI,
    method: String,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray = ByteArray(0),
): LocalHttpResponse {
    val address =
        InetAddress
            .getAllByName(uri.host)
            .sortedBy { if (it is Inet4Address) 0 else 1 }
            .firstOrNull(::isLocalNetworkAddress)
            ?: error("Invalid local address for host=${uri.host}")
    val port = uri.port.takeIf { it >= 0 } ?: 80
    val target =
        buildString {
            append(uri.rawPath?.takeIf(String::isNotEmpty) ?: "/")
            uri.rawQuery?.let { append('?').append(it) }
        }
    val host = if (uri.host.contains(':')) "[${uri.host}]" else uri.host
    return Socket().use { socket ->
        socket.connect(InetSocketAddress(address, port), HTTP_TIMEOUT_MS)
        socket.soTimeout = HTTP_TIMEOUT_MS
        val output = BufferedOutputStream(socket.getOutputStream())
        output.write(
            buildString {
                append("$method $target HTTP/1.1\r\n")
                append("Host: $host:$port\r\n")
                append("Connection: close\r\n")
                headers.forEach { (name, value) -> append("$name: $value\r\n") }
                if (body.isNotEmpty()) append("Content-Length: ${body.size}\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII),
        )
        output.write(body)
        output.flush()

        val input = BufferedInputStream(socket.getInputStream())
        val statusLine = readHttpLine(input) ?: error("Missing HTTP status")
        val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: error("Invalid HTTP status")
        val responseHeaders = linkedMapOf<String, String>()
        var headerBytes = statusLine.length
        while (true) {
            val line = readHttpLine(input) ?: error("Incomplete HTTP headers")
            headerBytes += line.length
            require(headerBytes <= MAX_HTTP_HEADER_BYTES)
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0) responseHeaders[line.substring(0, separator).trim().lowercase()] = line.substring(separator + 1).trim()
        }
        val responseBody =
            if (responseHeaders["transfer-encoding"]?.contains("chunked", true) == true) {
                readChunkedBody(input)
            } else {
                val length = responseHeaders["content-length"]?.toIntOrNull()
                if (length != null) {
                    require(length in 0..MAX_XML_BYTES)
                    input.readUpTo(length).also { require(it.size == length) }
                } else {
                    readUntilEof(input)
                }
            }
        LocalHttpResponse(status, responseBody)
    }
}

private fun readChunkedBody(input: BufferedInputStream): ByteArray {
    val output = ByteArrayOutputStream()
    while (true) {
        val size = readHttpLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: error("Invalid chunk")
        if (size == 0) {
            while (true) {
                if (readHttpLine(input).isNullOrEmpty()) break
            }
            return output.toByteArray()
        }
        require(size > 0 && output.size() + size <= MAX_XML_BYTES)
        val chunk = input.readUpTo(size)
        require(chunk.size == size)
        output.write(chunk)
        require(readHttpLine(input)?.isEmpty() == true)
    }
}

private fun readUntilEof(input: BufferedInputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return output.toByteArray()
        require(output.size() + count <= MAX_XML_BYTES)
        output.write(buffer, 0, count)
    }
}

private fun readHttpLine(input: BufferedInputStream): String? {
    val output = ByteArrayOutputStream()
    while (output.size() <= MAX_HTTP_LINE_BYTES) {
        val value = input.read()
        if (value < 0) return null
        if (value == '\n'.code) {
            val bytes = output.toByteArray()
            val length = if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            return bytes.copyOf(length).toString(Charsets.US_ASCII)
        }
        output.write(value)
    }
    error("HTTP line too long")
}

private fun disallowDlnaDoctype(bytes: ByteArray) {
    // Android's DOM factory has no disallow-doctype feature. Check tokens before
    // building the DOM, retaining the parser's XML encoding detection.
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    parser.setInput(ByteArrayInputStream(bytes), null)
    while (parser.nextToken() != XmlPullParser.END_DOCUMENT) {
        if (parser.eventType == XmlPullParser.DOCDECL) {
            throw XmlPullParserException("DOCTYPE is not allowed")
        }
    }
}

private fun parseXml(bytes: ByteArray): Document {
    require(!bytes.toString(Charsets.UTF_8).contains("<!DOCTYPE", ignoreCase = true))
    disallowDlnaDoctype(bytes)
    val factory = DocumentBuilderFactory.newInstance()
    // XInclude is off by default; Android's factory throws on setXIncludeAware, even when disabling it.
    factory.isNamespaceAware = true
    factory.isExpandEntityReferences = false
    return factory
        .newDocumentBuilder()
        .apply {
            setEntityResolver { _, _ -> throw SAXException("External entities are not allowed") }
        }.parse(ByteArrayInputStream(bytes))
}

private fun Document.elements(localName: String): List<Element> {
    val namespaced = getElementsByTagNameNS("*", localName)
    val nodes = if (namespaced.length > 0) namespaced else getElementsByTagName(localName)
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
}

private fun Document.text(localName: String): String? = elements(localName).firstOrNull()?.textContent?.trim()

private fun xmlEscape(value: String): String =
    buildString(value.length) {
        value.forEach {
            append(
                when (it) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    '"' -> "&quot;"
                    '\'' -> "&apos;"
                    else -> it
                },
            )
        }
    }

private const val MAX_XML_BYTES = 1_048_576
private const val MAX_HTTP_HEADER_BYTES = 32_768
private const val MAX_HTTP_LINE_BYTES = 8_192
private const val HTTP_TIMEOUT_MS = 8_000
private const val POLL_INTERVAL_MS = 1_000L
private const val IDLE_POLL_INTERVAL_MS = 5_000L
private const val VOLUME_POLL_INTERVAL_MS = 15_000L
private const val MAX_CONSECUTIVE_POLL_ERRORS = 5

internal data class SonosZone(
    val coordinatorId: String,
    val name: String,
    val location: String,
)

/**
 * Lists each visible Sonos group once, at its coordinator. Every grouped, bonded or satellite speaker answers SSDP,
 * but only the coordinator accepts transport commands; the others fail with UPnP error 800.
 */
internal fun parseSonosZoneGroups(zoneGroupState: String): List<SonosZone> =
    parseXml(zoneGroupState.toByteArray(Charsets.UTF_8)).elements("ZoneGroup").mapNotNull { group ->
        val coordinator = group.getAttribute("Coordinator").takeIf(String::isNotEmpty) ?: return@mapNotNull null
        val members = group.childElements("ZoneGroupMember")
        val leader = members.firstOrNull { it.getAttribute("UUID") == coordinator } ?: return@mapNotNull null
        if (leader.getAttribute("Invisible") == "1") return@mapNotNull null
        val names =
            members
                .filter { it.getAttribute("Invisible") != "1" }
                .map { it.getAttribute("ZoneName").trim() }
                .filter(String::isNotEmpty)
                .distinct()
        SonosZone("uuid:$coordinator", names.joinToString(" + ").ifEmpty { coordinator }, leader.getAttribute("Location"))
    }

/** Replaces discovered Sonos speakers with their group coordinators, or returns null when the topology is unavailable. */
internal suspend fun sonosGroupDevices(speakers: List<CastDevice>): List<CastDevice>? =
    withContext(Dispatchers.IO) {
        speakers.firstNotNullOfOrNull { speaker ->
            runCatching {
                val location = validatedLocalHttpUri(checkNotNull(speaker.endpoint))
                val control = validatedLocalHttpUri(location.resolve(SONOS_TOPOLOGY_CONTROL_PATH).toString())
                val response =
                    localHttpRequest(
                        uri = control,
                        method = "POST",
                        headers =
                            mapOf(
                                "Content-Type" to "text/xml; charset=utf-8",
                                "SOAPACTION" to "\"$SONOS_TOPOLOGY_SERVICE#GetZoneGroupState\"",
                            ),
                        body = SONOS_TOPOLOGY_REQUEST.toByteArray(Charsets.UTF_8),
                    )
                check(response.status in 200..299) { "Sonos topology request failed with HTTP ${response.status}" }
                val state = parseXml(response.body).text("ZoneGroupState") ?: error("Missing ZoneGroupState")
                parseSonosZoneGroups(state).mapNotNull { zone ->
                    runCatching {
                        val uri = validatedLocalHttpUri(zone.location)
                        CastDevice(
                            id = "dlna:${zone.coordinatorId}",
                            name = zone.name,
                            protocol = CastProtocol.SONOS,
                            host = uri.host,
                            port = uri.port.takeIf { it >= 0 } ?: 80,
                            endpoint = zone.location,
                        )
                    }.getOrNull()
                }
            }.onFailure { Log.w("NorppaCast", "sonosGroupDevices failed: ${it.message}") }.getOrNull()
        }
    }

private fun Element.childElements(localName: String): List<Element> {
    val namespaced = getElementsByTagNameNS("*", localName)
    val nodes = if (namespaced.length > 0) namespaced else getElementsByTagName(localName)
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
}

private const val SONOS_TOPOLOGY_CONTROL_PATH = "/ZoneGroupTopology/Control"
private const val SONOS_TOPOLOGY_SERVICE = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
private const val SONOS_TOPOLOGY_REQUEST =
    """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
        """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:GetZoneGroupState """ +
        """xmlns:u="$SONOS_TOPOLOGY_SERVICE"></u:GetZoneGroupState></s:Body></s:Envelope>"""
