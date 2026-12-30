package app.norppa.cast

import okhttp3.OkHttpClient
import app.norppa.di.TransferClient
import android.content.Context
import android.util.Log
import app.norppa.BuildConfig
import app.norppa.data.SettingsStore
import app.norppa.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.BindException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Serialises cast operations; a remote stop marks itself so a receiver 'ended' is not misread. */
internal class CastOperationLock {
    private val mutex = Mutex()

    @Volatile var remoteStopRequested = false
        private set

    suspend fun <T> withLock(block: suspend CastOperationLock.() -> T): T = mutex.withLock { block() }

    suspend fun <T> withStopMarker(block: suspend () -> T): T =
        mutex.withLock {
            remoteStopRequested = true
            block()
        }

    fun markMediaActive() {
        remoteStopRequested = false
    }
}

/**
 * Owns casting end to end: discovery (mDNS for Google Cast and FreeCast, SSDP for DLNA and
 * Sonos), the connection to one receiver, the local stream proxy, and the state the player UI
 * renders. Ported from metrolist's JvmCastManager.
 *
 * The manager never touches the local ExoPlayer; [app.norppa.playback.PlaybackConnection] routes
 * transport commands here while [CastState.isConnected] and keeps the queue moving by calling
 * [replaceMedia] when the receiver reports a track end.
 */
@Singleton
class CastManager @Inject constructor(
    @ApplicationContext context: Context,
    private val settings: SettingsStore,
    @TransferClient private val client: OkHttpClient,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val mdnsDiscovery = AndroidMdnsCastDiscovery(context)
    private val devicesById = linkedMapOf<String, CastDevice>()
    private val devicesLock = Any()
    private val operationLock = CastOperationLock()
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()
    private val _state = MutableStateFlow(CastState())
    val state: StateFlow<CastState> = _state.asStateFlow()
    private val discovering = AtomicBoolean(false)
    private val discoveryGeneration = AtomicLong()
    private var discoveryJob: Job? = null
    private var sessionStateJob: Job? = null
    private var streamRequestJob: Job? = null
    private var session: CastSession? = null
    private var proxy: CastProxyServer? = null
    private var mediaGeneration = 0L

    private val enabledJob =
        scope.launch {
            settings.castEnabled.collect { enabled ->
                if (!enabled) {
                    stopDiscovery()
                    discoveryJob?.join()
                    operationLock.withLock {
                        disconnectLocked(stopRemote = true, finalState = _state.value.afterDisconnect())
                    }
                }
            }
        }

    fun startDiscovery() {
        if (!settings.castEnabled.value || !discovering.compareAndSet(false, true)) return
        Log.d("NorppaCast", "CastManager: discovery started")
        val generation = discoveryGeneration.incrementAndGet()
        val previousDiscovery = discoveryJob
        discoveryJob =
            scope.launch(Dispatchers.IO) {
                previousDiscovery?.join()
                try {
                    if (!settings.castEnabled.value || !discovering.get()) return@launch
                    mdnsDiscovery.start(
                        { addDevice(it, generation) },
                        { removeDevice(it, generation) },
                    ) { error ->
                        Log.w("NorppaCast", "mDNS discovery failed: ${error.name}")
                        if (discovering.get()) showError(error)
                    }
                    var dlnaFailureLogged = false
                    while (discovering.get() && settings.castEnabled.value && isActive) {
                        val result = runCatching { discoverDlna(systemCastNetworkAddresses(), generation) }
                        if (result.isSuccess) {
                            dlnaFailureLogged = false
                        } else {
                            val error = result.exceptionOrNull()
                            if (error != null && error !is CancellationException && !dlnaFailureLogged) {
                                dlnaFailureLogged = true
                                Log.w("NorppaCast", "DLNA discovery failed", error)
                            }
                        }
                        delay(DISCOVERY_INTERVAL_MS.milliseconds)
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { mdnsDiscovery.stop() }
                }
            }
    }

    fun stopDiscovery() {
        Log.d("NorppaCast", "CastManager: discovery stopped")
        discovering.set(false)
        discoveryGeneration.incrementAndGet()
        discoveryJob?.cancel()
        synchronized(devicesLock) {
            devicesById.clear()
            publishDevices()
        }
    }

    fun showError(error: CastError) {
        if (settings.castEnabled.value) _state.value = _state.value.copy(error = error)
    }

    /**
     * Connects to [device] and loads [media] at [positionMs]. [refresh] re-resolves the stream
     * when SoundCloud's signed URL expires mid-cast; it must return a fresh upstream URL or null.
     */
    suspend fun cast(
        device: CastDevice,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        refresh: (suspend () -> String?)?,
        shouldCommit: () -> Boolean = { true },
    ): Boolean =
        operationLock.withLock {
            if (!settings.castEnabled.value || !shouldCommit()) return@withLock false
            Log.d("NorppaCast", "CastManager: cast to ${device.name} (${device.protocol}) ${device.host}:${device.port} track=${media.trackId} hls=${media.hls} pos=$positionMs autoplay=$autoplay")
            disconnectLocked(stopRemote = true)
            markMediaActive()
            val nextMediaGeneration = ++mediaGeneration
            _state.value =
                CastState(
                    status = CastConnectionStatus.CONNECTING,
                    device = device,
                    volume = volume.coerceIn(0f, 1f),
                    mediaGeneration = nextMediaGeneration,
                    media = media.copy(licenseUri = null),
                )
            if (!isCastable(media, device)) {
                _state.value = CastState(error = CastError.UNSUPPORTED_STREAM, mediaGeneration = nextMediaGeneration)
                return@withLock false
            }
            var stage = "resolve_receiver"
            try {
                val (nextProxy, nextSession) =
                    withContext(Dispatchers.IO) {
                        val receiverAddress = resolveReceiverAddress(device.host)
                        stage = "select_route"
                        val localAddress = localAddressFor(receiverAddress)
                        stage = "start_proxy"
                        val nextProxy =
                            CastProxyServer(receiverAddress, localAddress, media, refresh, client = client).also { proxy = it }
                        Log.d("NorppaCast", "CastManager: proxy on ${localAddress.hostAddress}:${nextProxy.port}, receiver $receiverAddress, url=${nextProxy.mediaUrl()}")
                        stage = "create_session"
                        val nextSession: CastSession =
                            when (device.protocol) {
                                CastProtocol.FCAST ->
                                    FcastSession(scope, receiverAddress, device.port, BuildConfig.VERSION_NAME)
                                CastProtocol.GOOGLE_CAST ->
                                    GoogleCastSession(scope, receiverAddress, device.port)
                                CastProtocol.DLNA, CastProtocol.SONOS ->
                                    DlnaSession(scope, requireNotNull(device.endpoint))
                            }
                        session = nextSession
                        nextProxy to nextSession
                    }
                if (!settings.castEnabled.value || !shouldCommit()) {
                    disconnectLocked(stopRemote = false)
                    return@withLock false
                }
                stage = "load_session"
                nextSession.load(
                    mediaUrl = nextProxy.mediaUrl(),
                    media = media,
                    positionMs = positionMs.coerceAtLeast(0L),
                    autoplay = autoplay,
                    volume = volume.coerceIn(0f, 1f),
                    mediaGeneration = nextMediaGeneration,
                )
                if (!settings.castEnabled.value || !shouldCommit()) {
                    disconnectLocked(stopRemote = true)
                    return@withLock false
                }
                _state.value =
                    _state.value.copy(
                        status = CastConnectionStatus.CONNECTED,
                        device = device,
                        isPlaying = autoplay,
                        isBuffering = nextSession.state.value.isBuffering,
                        positionMs = positionMs.coerceAtLeast(0L),
                        durationMs = media.durationMs,
                        volume = nextSession.state.value.volume,
                        hasEnded = false,
                        error = null,
                        media = media.copy(licenseUri = null),
                    )
                observeSessionState(nextSession, device, nextMediaGeneration)
                if (autoplay) watchStreamRequest(nextProxy, nextMediaGeneration)
                Log.d("NorppaCast", "CastManager: connected to ${device.name}, generation=$nextMediaGeneration")
                true
            } catch (e: CancellationException) {
                disconnectLocked(stopRemote = false)
                throw e
            } catch (error: Exception) {
                Log.w("NorppaCast", "CastManager: connection failed during $stage (${device.protocol}): ${error.message}", error)
                disconnectLocked(
                    stopRemote = false,
                    finalState =
                        CastState(
                            error =
                                (
                                    if (stage == "start_proxy" && error is BindException) {
                                        CastError.STREAM_PORT_UNAVAILABLE
                                    } else {
                                        CastError.CONNECTION_FAILED
                                    }
                                    ).takeIf { shouldCommit() },
                            mediaGeneration = nextMediaGeneration,
                        ),
                )
                false
            }
        }

    /** Loads a different track on the already-connected receiver, without dropping the session. */
    suspend fun replaceMedia(
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        refresh: (suspend () -> String?)?,
        shouldCommit: () -> Boolean = { true },
    ): Boolean =
        operationLock.withLock {
            if (!settings.castEnabled.value || !shouldCommit()) return@withLock false
            Log.d("NorppaCast", "CastManager: replaceMedia track=${media.trackId} pos=$positionMs autoplay=$autoplay")
            val activeSession = session ?: return@withLock false
            val device = _state.value.device ?: return@withLock false
            if (!isCastable(media, device)) {
                showError(CastError.UNSUPPORTED_STREAM)
                return@withLock false
            }
            val activeProxy = proxy ?: return@withLock false
            var stagedUrl: String? = null
            val nextMediaGeneration = mediaGeneration + 1L
            try {
                val replacementUrl = activeProxy.stageMedia(media, refresh).also { stagedUrl = it }
                sessionStateJob?.cancelAndJoin()
                sessionStateJob = null
                if (!shouldCommit()) {
                    activeProxy.discardMedia(replacementUrl)
                    stagedUrl = null
                    observeSessionState(activeSession, device, mediaGeneration)
                    return@withLock false
                }
                activeSession.load(
                    mediaUrl = replacementUrl,
                    media = media,
                    positionMs = positionMs.coerceAtLeast(0L),
                    autoplay = autoplay,
                    volume = volume.coerceIn(0f, 1f),
                    mediaGeneration = nextMediaGeneration,
                )
                withContext(NonCancellable) {
                    markMediaActive()
                    mediaGeneration = nextMediaGeneration
                    activeProxy.commitMedia(replacementUrl)
                    stagedUrl = null
                    _state.value =
                        _state.value.copy(
                            status = CastConnectionStatus.CONNECTED,
                            isPlaying = autoplay,
                            isBuffering = activeSession.state.value.isBuffering,
                            positionMs = positionMs.coerceAtLeast(0L),
                            durationMs = media.durationMs,
                            volume = activeSession.state.value.volume,
                            hasEnded = false,
                            error = null,
                            mediaGeneration = nextMediaGeneration,
                            media = media.copy(licenseUri = null),
                        )
                    observeSessionState(activeSession, device, nextMediaGeneration)
                    if (autoplay) watchStreamRequest(activeProxy, nextMediaGeneration)
                }
                true
            } catch (e: CancellationException) {
                stagedUrl?.let(activeProxy::discardMedia)
                throw e
            } catch (error: Exception) {
                Log.w("NorppaCast", "CastManager: media replacement failed (${device.protocol}): ${error.message}", error)
                stagedUrl?.let(activeProxy::discardMedia)
                val lastState = _state.value
                disconnectLocked(
                    stopRemote = false,
                    finalState = lastState.afterDisconnect(CastError.PLAYBACK_FAILED, mediaGeneration),
                )
                false
            }
        }

    suspend fun play() =
        control {
            it.play()
            operationLock.markMediaActive()
            proxy?.let { activeProxy -> watchStreamRequest(activeProxy, mediaGeneration) }
        }

    suspend fun pause() =
        control {
            streamRequestJob?.cancel()
            it.pause()
        }

    suspend fun stop() {
        operationLock.withStopMarker {
            streamRequestJob?.cancel()
            controlLocked { it.stop() }
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false, hasEnded = false)
        }
    }

    suspend fun seekTo(positionMs: Long) =
        control {
            val targetMs = positionMs.coerceAtLeast(0L)
            it.seekTo(targetMs)
            _state.value = _state.value.copy(positionMs = targetMs)
        }

    suspend fun setVolume(volume: Float) = control { it.setVolume(volume.coerceIn(0f, 1f)) }

    suspend fun disconnect(stopRemote: Boolean = true) {
        operationLock.withLock { disconnectLocked(stopRemote) }
    }

    private fun watchStreamRequest(activeProxy: CastProxyServer, generation: Long) {
        streamRequestJob?.cancel()
        streamRequestJob =
            scope.launch {
                delay(STREAM_REQUEST_TIMEOUT_MS)
                val current = _state.value
                if (proxy === activeProxy && current.isConnected && current.mediaGeneration == generation &&
                    !current.hasEnded && !activeProxy.hasMediaRequest
                ) {
                    showError(CastError.STREAM_UNREACHABLE)
                }
            }
    }

    private fun observeSessionState(
        activeSession: CastSession,
        device: CastDevice,
        expectedMediaGeneration: Long,
    ) {
        sessionStateJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                activeSession.state.collect { playback ->
                    if (
                        session !== activeSession ||
                        _state.value.mediaGeneration != expectedMediaGeneration ||
                        playback.mediaGeneration != expectedMediaGeneration
                    ) {
                        return@collect
                    }
                    if (!playback.connected) {
                        Log.w("NorppaCast", "CastManager: session reported disconnected (generation=$expectedMediaGeneration)")
                        val lastState = _state.value
                        scope.launch {
                            operationLock.withLock {
                                if (
                                    session !== activeSession ||
                                    _state.value.mediaGeneration != expectedMediaGeneration
                                ) {
                                    return@withLock
                                }
                                disconnectLocked(
                                    stopRemote = false,
                                    finalState = lastState.afterDisconnect(CastError.PLAYBACK_FAILED),
                                )
                            }
                        }
                        return@collect
                    }
                    val ended = acceptedCastPlaybackEnd(playback.hasEnded, operationLock.remoteStopRequested)
                    if (ended != _state.value.hasEnded || playback.isPlaying != _state.value.isPlaying) {
                        Log.d("NorppaCast", "CastManager: receiver state playing=${playback.isPlaying} buffering=${playback.isBuffering} pos=${playback.positionMs} dur=${playback.durationMs} ended=$ended")
                    }
                    _state.value =
                        _state.value.copy(
                            status = CastConnectionStatus.CONNECTED,
                            device = device,
                            isPlaying = playback.isPlaying,
                            isBuffering = playback.isBuffering,
                            positionMs = playback.positionMs,
                            durationMs = playback.durationMs,
                            volume = playback.volume,
                            hasEnded = ended,
                            error = if (playback.licensedLoadFailed) CastError.PLAYBACK_FAILED else _state.value.error.takeUnless {
                                it == CastError.STREAM_UNREACHABLE && proxy?.hasMediaRequest == true
                            },
                            mediaGeneration = expectedMediaGeneration,
                        )
                }
            }
    }

    private suspend fun control(block: suspend (CastSession) -> Unit) {
        operationLock.withLock { controlLocked(block) }
    }

    private suspend fun controlLocked(block: suspend (CastSession) -> Unit) {
        if (!settings.castEnabled.value) return
        val activeSession = session ?: return
        try {
            block(activeSession)
        } catch (error: CancellationException) {
            throw error
        } catch (error: DlnaControlRejected) {
            // A renderer can reject a transport action and keep playing the current URI.
            Log.w("NorppaCast", "Receiver rejected control", error)
        } catch (error: Exception) {
            Log.w("NorppaCast", "Receiver control request failed", error)
            val lastState = _state.value
            disconnectLocked(
                stopRemote = false,
                finalState = lastState.afterDisconnect(CastError.PLAYBACK_FAILED),
            )
        }
    }

    private suspend fun disconnectLocked(
        stopRemote: Boolean,
        finalState: CastState = CastState(error = _state.value.error, mediaGeneration = _state.value.mediaGeneration),
    ) {
        Log.d("NorppaCast", "CastManager: disconnect stopRemote=$stopRemote error=${finalState.error} wasConnected=${_state.value.isConnected}")
        operationLock.markMediaActive()
        val oldSession = session
        val oldProxy = proxy
        session = null
        proxy = null
        streamRequestJob?.cancel()
        streamRequestJob = null
        sessionStateJob?.cancel()
        sessionStateJob = null
        withContext(NonCancellable + Dispatchers.IO) {
            if (oldSession != null && stopRemote) {
                runCatching { oldSession.stop() }
            }
            runCatching { oldSession?.close() }
            runCatching { oldProxy?.close() }
        }
        _state.value = finalState
    }

    private fun isCastable(media: CastMedia, device: CastDevice): Boolean =
        (media.licenseUri == null || device.protocol == CastProtocol.GOOGLE_CAST) &&
        media.streamUrl.isNotBlank() && runCatching { validatedStreamUrl(media.streamUrl) }.isSuccess

    private fun localAddressFor(receiverAddress: InetAddress): InetAddress {
        val connectedAddress =
            runCatching {
                DatagramSocket().use { socket ->
                    socket.connect(receiverAddress, 9)
                    socket.localAddress.takeUnless { it.isAnyLocalAddress || it.isLoopbackAddress }
                }
            }.getOrNull()
        if (connectedAddress != null) return connectedAddress

        val candidates = systemCastNetworkAddresses()
        val sameFamily = candidates.filter { it.javaClass == receiverAddress.javaClass }
        val receiverBytes = receiverAddress.address
        val subnetMatch =
            sameFamily.firstOrNull { candidate ->
                val candBytes = candidate.address
                candBytes.size == receiverBytes.size &&
                    candBytes.size >= 2 &&
                    candBytes[0] == receiverBytes[0] &&
                    candBytes[1] == receiverBytes[1]
            }
        if (subnetMatch != null) return subnetMatch

        sameFamily.firstOrNull()?.let { return it }
        candidates.firstOrNull { isLocalNetworkAddress(it) && !it.isLoopbackAddress }?.let { return it }

        throw IllegalStateException("No route to Cast receiver ($receiverAddress)")
    }

    private fun addDevice(device: CastDevice, generation: Long) {
        synchronized(devicesLock) {
            if (!settings.castEnabled.value || !discovering.get() || generation != discoveryGeneration.get()) return
            Log.d("NorppaCast", "CastManager: device found ${device.name} (${device.protocol}) ${device.host}:${device.port}")
            devicesById[device.id] = device
            publishDevices()
        }
    }

    private fun removeDevice(id: String, generation: Long) {
        synchronized(devicesLock) {
            if (generation != discoveryGeneration.get()) return
            Log.d("NorppaCast", "CastManager: device lost $id")
            devicesById.remove(id)
            publishDevices()
        }
    }

    private fun publishDevices() {
        _devices.value =
            devicesById.values.sortedWith(compareBy<CastDevice> { it.name.lowercase() }.thenBy { it.protocol.ordinal })
    }

    // Logs each unreadable device once per session, since discovery repeats every few seconds.
    private val failedDlnaLocations = ConcurrentHashMap.newKeySet<String>()

    private suspend fun discoverDlna(addresses: List<InetAddress>, generation: Long) {
        val locations =
            withContext(Dispatchers.IO) {
                addresses.filterIsInstance<Inet4Address>()
                    .map { address ->
                        async {
                            try {
                                searchSsdp(address)
                            } catch (error: java.io.IOException) {
                                Log.w("NorppaCast", "SSDP unavailable on $address", error)
                                emptyList()
                            }
                        }
                    }
                    .awaitAll()
                    .flatten()
                    .distinct()
                    .take(MAX_DLNA_DEVICES)
            }
        val discovered =
            coroutineScope {
                locations
                    .map { location ->
                        async(Dispatchers.IO) {
                            runCatching {
                                val descriptor = fetchDlnaDescriptor(location)
                                val uri = URI(location)
                                CastDevice(
                                    id = "dlna:${descriptor.id}",
                                    name = descriptor.name,
                                    protocol = if (descriptor.isSonos) CastProtocol.SONOS else CastProtocol.DLNA,
                                    host = uri.host,
                                    port = uri.port.takeIf { it >= 0 } ?: 80,
                                    endpoint = location,
                                )
                            }.onFailure { error ->
                                if (error is CancellationException) throw error
                                if (failedDlnaLocations.add(location)) {
                                    Log.w("NorppaCast", "DLNA device description failed", error)
                                }
                            }.getOrNull()
                        }
                    }
                    .awaitAll()
                    .filterNotNull()
            }
        val sonos = discovered.filter { it.protocol == CastProtocol.SONOS }
        val visible =
            sonos
                .takeIf { it.isNotEmpty() }
                ?.let { sonosGroupDevices(it) }
                ?.let { groups -> discovered.filterNot { it.protocol == CastProtocol.SONOS } + groups }
                ?: discovered
        synchronized(devicesLock) {
            if (!settings.castEnabled.value || !discovering.get() || generation != discoveryGeneration.get()) return
            devicesById.replaceDlnaDevices(visible)
            publishDevices()
        }
    }

    private fun searchSsdp(localAddress: Inet4Address): List<String> {
        val requests =
            SSDP_SEARCH_TARGETS.map { searchTarget ->
                (
                    "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: $searchTarget\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII)
            }
        val target = InetSocketAddress("239.255.255.250", 1900)
        val locations = linkedSetOf<String>()
        DatagramSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(localAddress, 0))
            val start = TimeSource.Monotonic.markNow()
            repeat(2) { requests.forEach { bytes -> socket.send(DatagramPacket(bytes, bytes.size, target)) } }
            val buffer = ByteArray(65_507)
            while (locations.size < MAX_DLNA_DEVICES) {
                val remaining = SSDP_TIMEOUT_MS - start.elapsedNow().inWholeMilliseconds
                if (remaining <= 0) break
                socket.soTimeout = remaining.toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: java.net.SocketTimeoutException) {
                    break
                }
                if (!isLocalNetworkAddress(packet.address)) continue
                parseSsdpLocation(packet.data.copyOf(packet.length).toString(Charsets.UTF_8))?.let(locations::add)
            }
        }
        return locations.toList()
    }

    private companion object {
        const val DISCOVERY_INTERVAL_MS = 15_000L
        const val SSDP_TIMEOUT_MS = 3_000
        const val MAX_DLNA_DEVICES = 32
        const val STREAM_REQUEST_TIMEOUT_MS = 15_000L

        // Sonos players answer ZonePlayer searches reliably; generic renderers answer MediaRenderer.
        val SSDP_SEARCH_TARGETS =
            listOf(
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:schemas-upnp-org:device:ZonePlayer:1",
                "urn:schemas-upnp-org:service:AVTransport:1",
            )
    }
}

internal fun MutableMap<String, CastDevice>.replaceDlnaDevices(discovered: List<CastDevice>) {
    entries.removeAll { it.value.protocol == CastProtocol.DLNA || it.value.protocol == CastProtocol.SONOS }
    discovered.forEach { put(it.id, it) }
}

internal fun parseSsdpLocation(response: String): String? {
    if (response
            .lineSequence()
            .firstOrNull()
            ?.split(' ')
            ?.getOrNull(1) != "200"
    ) {
        return null
    }
    return response
        .lineSequence()
        .mapNotNull { line ->
            val separator = line.indexOf(':')
            if (separator <= 0 || !line.substring(0, separator).trim().equals("location", true)) return@mapNotNull null
            line.substring(separator + 1).trim().takeIf(String::isNotEmpty)
        }
        .firstOrNull()
}
