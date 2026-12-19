package app.norppa.cast

import android.util.Log
import app.norppa.BuildConfig
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSink
import okio.buffer
import okio.sink
import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Serves the current track to a cast receiver over the LAN.
 *
 * norppa's streams are HLS manifests whose segment URLs are signed and expire within minutes, so
 * the receiver never sees a SoundCloud URL: it gets `http://<phone>/media/<token>/...` and this
 * server fetches upstream itself. Manifests are rewritten on the fly so every segment and variant
 * playlist routes back through the proxy, and when the CDN answers 401/403/404/410 the stream is
 * re-resolved through [refresh] and the request retried — a segment that expired mid-track is
 * mapped to the same segment of the fresh manifest by position.
 *
 * Ported from metrolist's CastProxyServer, which proxied a single progressive file with range
 * support; the HLS manifest rewriting and expiry mapping are new.
 */
internal class CastProxyServer(
    private val receiverAddress: InetAddress,
    private val localAddress: InetAddress,
    media: CastMedia,
    refresh: (suspend () -> String?)?,
    streamPort: Int = 0,
) : Closeable {

    /** The last manifest served for a stream: where it came from and its URIs in order. */
    private data class ManifestInfo(val sourceUrl: String, val uris: List<String>)

    private class Stream(
        val media: CastMedia,
        /** Re-resolves this track's stream when its signed URL expires; null disables retry. */
        val refresh: (suspend () -> String?)?,
    ) {
        val token =
            ByteArray(24).also(SecureRandom()::nextBytes)
                .let(Base64.getUrlEncoder().withoutPadding()::encodeToString)

        @Volatile var upstreamUrl: String = validatedStreamUrl(media.streamUrl)

        @Volatile var active = true

        @Volatile var requested = false

        @Volatile var lastManifest: ManifestInfo? = null

        /**
         * Short id -> upstream URL for every URI rewritten into a manifest. The ids keep the
         * proxied URLs tiny: SoundCloud's signed segment URLs are ~3 KB each, and embedding one
         * in a query parameter produced manifest lines the receivers' HLS parsers refuse.
         */
        val urlIds = ConcurrentHashMap<String, String>()
        val idCounter = AtomicInteger(0)

        val sockets = ConcurrentHashMap.newKeySet<Socket>()
        val calls = ConcurrentHashMap.newKeySet<Call>()
    }

    @Volatile private var currentStream = Stream(media, refresh)
    private val streams = ConcurrentHashMap<String, Stream>().apply { put(currentStream.token, currentStream) }

    private val server =
        ServerSocket().apply {
            try {
                reuseAddress = true
                bind(InetSocketAddress(localAddress, streamPort), PROXY_BACKLOG)
            } catch (error: Exception) {
                close()
                throw error
            }
        }

    private val workers =
        ThreadPoolExecutor(
            4,
            4,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(PROXY_BACKLOG),
            { runnable -> Thread(runnable, "cast-media-proxy").apply { isDaemon = true } },
        )

    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val calls = ConcurrentHashMap.newKeySet<Call>()

    private val client =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

    @Volatile private var closed = false

    val port: Int
        get() = server.localPort

    val hasMediaRequest: Boolean
        get() = currentStream.requested

    private val acceptThread =
        thread(name = "cast-media-accept", isDaemon = true) {
            while (!closed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                if (!isAllowedClient(socket.inetAddress)) {
                    runCatching { socket.close() }
                    continue
                }
                sockets.add(socket)
                if (closed) {
                    closeClient(socket)
                    break
                }
                try {
                    workers.execute {
                        try {
                            runProxyWorker { handle(socket) }
                        } finally {
                            closeClient(socket)
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    closeClient(socket)
                }
            }
        }

    fun mediaUrl(): String = mediaUrl(currentStream)

    /** A staged replacement stream; [commitMedia] makes it current, [discardMedia] drops it. */
    fun stageMedia(media: CastMedia, refresh: (suspend () -> String?)?): String {
        val stream = Stream(media, refresh)
        streams[stream.token] = stream
        return mediaUrl(stream)
    }

    fun commitMedia(url: String) {
        val token = URI(url).rawPath.substringAfterLast('/')
        currentStream = requireNotNull(streams[token])
        streams.keys.filter { it != token }.forEach { oldToken -> streams.remove(oldToken)?.let(::closeStream) }
    }

    fun discardMedia(url: String) {
        streams.remove(URI(url).rawPath.substringAfterLast('/'))?.let(::closeStream)
    }

    private fun mediaUrl(stream: Stream): String {
        val rawHost = requireNotNull(localAddress.hostAddress).substringBefore('%')
        val host = if (rawHost.contains(':')) "[$rawHost]" else rawHost
        return "http://$host:$port/media/${stream.token}"
    }

    private fun isAllowedClient(clientAddress: InetAddress): Boolean {
        if (clientAddress == receiverAddress) return true
        if (clientAddress.hostAddress?.substringBefore('%') == receiverAddress.hostAddress?.substringBefore('%')) return true
        return isLocalNetworkAddress(clientAddress)
    }

    /** Only fetch upstream hosts this stream already deals with; the proxy is not an open relay. */
    private fun hostAllowed(stream: Stream, host: String): Boolean {
        val upstreamHost = runCatching { URI(stream.upstreamUrl).host }.getOrNull() ?: return false
        if (host.equals(upstreamHost, ignoreCase = true)) return true
        val upstreamDomain = upstreamHost.split('.').takeLast(2).joinToString(".")
        val hostDomain = host.split('.').takeLast(2).joinToString(".")
        return upstreamDomain.isNotEmpty() && hostDomain.equals(upstreamDomain, ignoreCase = true)
    }

    private fun handle(socket: Socket) {
        socket.use {
            if (!isAllowedClient(it.inetAddress)) {
                Log.w("NorppaCast", "CastProxy: rejecting non-LAN client ${it.inetAddress.hostAddress}")
                writeError(it, 403, "Forbidden")
                return
            }
            it.soTimeout = 15_000
            val input = BufferedInputStream(it.getInputStream())
            val requestLine = readAsciiLine(input, 8_192) ?: return
            Log.d("NorppaCast", "CastProxy: ${it.inetAddress.hostAddress} -> $requestLine")
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0)
            val rawPath = parts.getOrNull(1) ?: run {
                writeError(it, 404, "Not Found")
                return
            }
            val path = rawPath.substringBefore('?')
            val head = method == "HEAD"

            val pathParts = path.split('/')
            if (pathParts.size < 3 || pathParts[1] != "media") {
                writeError(it, 404, "Not Found")
                return
            }
            val stream = streams[pathParts[2]] ?: run {
                writeError(it, 404, "Not Found")
                return
            }
            stream.sockets.add(it)
            stream.requested = true
            try {
                if (!stream.active) return
                val headers = linkedMapOf<String, String>()
                var totalHeaderBytes = requestLine.length
                while (true) {
                    val line = readAsciiLine(input, 8_192) ?: return
                    totalHeaderBytes += line.length
                    if (totalHeaderBytes > 32_768) {
                        writeError(it, 431, "Request Header Fields Too Large")
                        return
                    }
                    if (line.isEmpty()) break
                    val separator = line.indexOf(':')
                    if (separator > 0) {
                        headers[line.substring(0, separator).trim().lowercase()] = line.substring(separator + 1).trim()
                    }
                }
                if (BuildConfig.DEBUG) {
                    Log.d("NorppaCast", "CastProxy: request headers $headers")
                }

                // Cast receivers fetch media through Chromium in CORS mode (they send
                // Origin: https://www.gstatic.com); without these headers the response is
                // blocked and the receiver behaves as if the manifest never arrived.
                if (method == "OPTIONS") {
                    writePreflight(socket, headers["origin"])
                    return
                }
                if (method != "GET" && !head) {
                    writeError(it, 405, "Method Not Allowed")
                    return
                }

                when (pathParts.getOrNull(3)) {
                    null, "" -> serveEntry(socket, stream, headers["range"], head)
                    "f" -> {
                        val id = pathParts.getOrNull(4)
                        val upstream = id?.let(stream.urlIds::get)
                        if (upstream == null) {
                            Log.w("NorppaCast", "CastProxy: unknown media id $id")
                            writeError(socket, 404, "Not Found")
                            return
                        }
                        serveFetched(socket, stream, upstream, headers["range"], head, allowRefresh = true, id = id)
                    }
                    else -> writeError(socket, 404, "Not Found")
                }
            } finally {
                stream.sockets.remove(it)
            }
        }
    }

    /** The URL handed to the receiver: the manifest for HLS, the file itself for progressive. */
    private fun serveEntry(socket: Socket, stream: Stream, range: String?, head: Boolean) {
        if (stream.media.hls) {
            serveManifest(socket, stream, stream.upstreamUrl, head, allowRefresh = true)
        } else {
            serveFetched(socket, stream, stream.upstreamUrl, range, head, allowRefresh = true)
        }
    }

    /**
     * Fetches [url] upstream and relays it. Manifests are rewritten so every URI inside routes
     * back through this proxy; anything else is streamed through with its upstream headers.
     * On an expired signature the stream is re-resolved once and the request retried.
     */
    private fun serveFetched(
        socket: Socket,
        stream: Stream,
        url: String,
        range: String?,
        head: Boolean,
        allowRefresh: Boolean,
        id: String? = null,
    ) {
        val target = runCatching { validatedStreamUrl(url) }.getOrNull() ?: run {
            Log.w("NorppaCast", "CastProxy: refusing invalid upstream url (host=${runCatching { URI(url).host }.getOrNull()})")
            writeError(socket, 403, "Forbidden")
            return
        }
        if (!hostAllowed(stream, URI(target).host.orEmpty())) {
            Log.w("NorppaCast", "CastProxy: host not allowed: ${URI(target).host} (upstream=${runCatching { URI(stream.upstreamUrl).host }.getOrNull()})")
            writeError(socket, 403, "Forbidden")
            return
        }
        Log.d("NorppaCast", "CastProxy: upstream GET ${URI(target).host}${URI(target).rawPath} range=$range")
        val request =
            Request.Builder()
                .url(target)
                .get()
                .apply { range?.let { header("Range", it) } }
                .build()
        val call = client.newCall(request)
        calls.add(call)
        stream.calls.add(call)
        try {
            if (closed || !stream.active) {
                call.cancel()
                return
            }
            call.execute().use { response ->
                Log.d("NorppaCast", "CastProxy: upstream ${URI(target).host}${URI(target).rawPath} -> HTTP ${response.code}")
                if (response.code in EXPIRED_STATUSES && allowRefresh) {
                    Log.d("NorppaCast", "CastProxy: upstream expired (${response.code}), re-resolving stream")
                    val retried = refreshAndMap(stream, url)
                    if (retried != null) {
                        // The id the receiver holds now points at the fresh URL, so the next
                        // segment request does not need another re-resolve.
                        if (id != null) stream.urlIds[id] = retried
                        Log.d("NorppaCast", "CastProxy: retrying mapped url host=${runCatching { URI(retried).host }.getOrNull()}")
                        serveFetched(socket, stream, retried, range, head, allowRefresh = false, id = id)
                        return
                    }
                    Log.w("NorppaCast", "CastProxy: re-resolve could not map the failed url")
                }
                val body = response.body ?: run {
                    writeError(socket, 502, "Bad Gateway")
                    return
                }
                val contentType = response.header("Content-Type")
                val looksLikeManifest =
                    contentType?.contains("mpegurl", ignoreCase = true) == true ||
                        target.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
                if (looksLikeManifest && response.code in 200..299) {
                    val text = body.string()
                    if (text.startsWith("#EXTM3U")) {
                        Log.d("NorppaCast", "CastProxy: rewriting manifest from ${URI(target).host}${URI(target).rawPath}")
                        serveManifestText(socket, stream, target, text, head)
                        return
                    }
                    Log.w("NorppaCast", "CastProxy: expected a manifest but the body does not start with #EXTM3U")
                }
                relay(socket, response.code, contentType, response.header("Content-Length"),
                    response.header("Content-Range"), body.byteStream(), head)
            }
        } finally {
            calls.remove(call)
            stream.calls.remove(call)
        }
    }

    private fun serveManifest(socket: Socket, stream: Stream, url: String, head: Boolean, allowRefresh: Boolean) {
        val target = runCatching { validatedStreamUrl(url) }.getOrNull() ?: run {
            writeError(socket, 403, "Forbidden")
            return
        }
        val call = client.newCall(Request.Builder().url(target).get().build())
        calls.add(call)
        stream.calls.add(call)
        try {
            Log.d("NorppaCast", "CastProxy: manifest GET ${URI(target).host}${URI(target).rawPath}")
            call.execute().use { response ->
                Log.d("NorppaCast", "CastProxy: manifest -> HTTP ${response.code}")
                if (response.code in EXPIRED_STATUSES && allowRefresh && stream.refresh != null) {
                    Log.d("NorppaCast", "CastProxy: manifest expired (${response.code}), re-resolving")
                    val fresh = runBlocking { stream.refresh.invoke() }
                    if (fresh != null) {
                        stream.upstreamUrl = validatedStreamUrl(fresh)
                        serveManifest(socket, stream, stream.upstreamUrl, head, allowRefresh = false)
                        return
                    }
                    Log.w("NorppaCast", "CastProxy: re-resolve returned no fresh url")
                }
                if (response.code !in 200..299) {
                    writeError(socket, 502, "Bad Gateway")
                    return
                }
                val text = response.body?.string() ?: run {
                    writeError(socket, 502, "Bad Gateway")
                    return
                }
                if (!text.startsWith("#EXTM3U")) {
                    Log.w("NorppaCast", "CastProxy: entry url did not return a manifest")
                    writeError(socket, 502, "Bad Gateway")
                    return
                }
                serveManifestText(socket, stream, target, text, head)
            }
        } finally {
            calls.remove(call)
            stream.calls.remove(call)
        }
    }

    /**
     * Re-resolves the stream after an expired signature and maps the failed URL to its replacement.
     * Every proxied id is re-pointed at the fresh manifest by position, so the receiver's pending
     * segment requests keep working without one re-resolve per segment. Returns the URL to retry,
     * or null when the request cannot be saved.
     */
    private fun refreshAndMap(stream: Stream, failedUrl: String): String? {
        val refreshBlock = stream.refresh ?: return null
        val fresh = runBlocking { refreshBlock.invoke() } ?: return null
        val freshUrl = runCatching { validatedStreamUrl(fresh) }.getOrNull() ?: return null
        stream.upstreamUrl = freshUrl
        val previous = stream.lastManifest
        if (previous == null) {
            // Nothing served yet: the entry URL itself expired, retry with the fresh one.
            return freshUrl
        }
        if (failedUrl == previous.sourceUrl) {
            // The manifest we last served expired; the receiver re-fetches it, so hand back the fresh entry.
            return freshUrl
        }
        val freshManifest = fetchManifestUris(freshUrl) ?: return null
        val failedIndex = previous.uris.indexOf(failedUrl)
        if (failedIndex < 0) {
            // The failed URL was a manifest (variant playlist): map it by position ignoring the query.
            val manifestIndex = previous.uris.indexOfFirst { it.substringBefore('?') == failedUrl.substringBefore('?') }
            if (manifestIndex < 0 || manifestIndex >= freshManifest.size) return null
            stream.lastManifest = ManifestInfo(freshUrl, freshManifest)
            return freshManifest[manifestIndex]
        }
        // Re-point every id at the fresh manifest by position; signatures expire together.
        stream.urlIds.entries
            .sortedBy { it.key.removePrefix("s").toIntOrNull() ?: 0 }
            .forEach { (id, oldUrl) ->
                val index = previous.uris.indexOf(oldUrl)
                if (index >= 0 && index < freshManifest.size) stream.urlIds[id] = freshManifest[index]
            }
        stream.lastManifest = ManifestInfo(freshUrl, freshManifest)
        return freshManifest[failedIndex]
    }

    /** Fetches a manifest (following one level of variant playlists) and lists its URIs in order. */
    private fun fetchManifestUris(url: String): List<String>? {
        val text = fetchText(url) ?: return null
        if (!text.startsWith("#EXTM3U")) return null
        val uris = manifestUris(text, url)
        // A master playlist points at variant playlists; the segments live one level down.
        if (text.contains("#EXT-X-STREAM-INF")) {
            val variant = uris.firstOrNull() ?: return uris
            val variantText = fetchText(variant) ?: return uris
            return if (variantText.startsWith("#EXTM3U")) manifestUris(variantText, variant) else uris
        }
        return uris
    }

    private fun fetchText(url: String): String? =
        runCatching {
            client.newCall(Request.Builder().url(validatedStreamUrl(url)).get().build())
                .execute()
                .use { response ->
                    if (response.code !in 200..299) null else response.body?.string()
                }
        }.getOrNull()

    /** Rewrites a manifest so every URI routes through the proxy, and serves it. */
    private fun serveManifestText(socket: Socket, stream: Stream, sourceUrl: String, text: String, head: Boolean) {
        val uris = mutableListOf<String>()
        val rewritten = rewriteManifest(text, sourceUrl) { absolute ->
            uris.add(absolute)
            proxyFetchUrl(stream, absolute)
        }
        stream.lastManifest = ManifestInfo(sourceUrl, uris)
        Log.d("NorppaCast", "CastProxy: serving manifest source=${URI(sourceUrl).host}${URI(sourceUrl).rawPath} uris=${uris.size}")
        if (BuildConfig.DEBUG) {
            text.lineSequence().forEachIndexed { i, line -> Log.d("NorppaCast", "M3U8-ORIG[$i]: $line") }
            rewritten.lineSequence().forEachIndexed { i, line -> Log.d("NorppaCast", "M3U8-NEW[$i]: $line") }
        }
        val bytes = rewritten.toByteArray(Charsets.UTF_8)
        val output = downstreamSink(socket)
        output.write(
            buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/vnd.apple.mpegurl\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Accept-Ranges: none\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII),
        )
        if (!head) output.write(bytes)
        output.flush()
    }

    /**
     * Rewrites every URI in an m3u8 — segment lines, variant playlist lines and `URI="..."`
     * attributes (keys, maps, alternative renditions) — through [map], which receives the
     * absolute upstream URL and returns what the receiver should see.
     */
    private fun rewriteManifest(text: String, baseUrl: String, map: (String) -> String): String {
        val base = URI(baseUrl)
        val resolve: (String) -> String = { raw ->
            runCatching { base.resolve(raw.trim()).toString() }.getOrDefault(raw.trim())
        }
        val out = StringBuilder(text.length + 256)
        val lines = text.split('\n')
        lines.forEachIndexed { index, line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> out.append(line)
                trimmed.startsWith("#") -> {
                    val uriRegex = Regex("""URI="([^"]*)"""")
                    val replaced = uriRegex.replace(line) { match ->
                        val absolute = resolve(match.groupValues[1])
                        "URI=\"${map(absolute)}\""
                    }
                    out.append(replaced)
                }
                else -> out.append(map(resolve(trimmed)))
            }
            if (index < lines.lastIndex) out.append('\n')
        }
        return out.toString()
    }

    /** The ordered absolute URIs of a manifest, without rewriting. */
    private fun manifestUris(text: String, baseUrl: String): List<String> {
        val base = URI(baseUrl)
        val uris = mutableListOf<String>()
        text.split('\n').forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> Unit
                trimmed.startsWith("#") -> {
                    Regex("""URI="([^"]*)"""").findAll(line).forEach { match ->
                        uris.add(runCatching { base.resolve(match.groupValues[1]).toString() }.getOrDefault(match.groupValues[1]))
                    }
                }
                else -> uris.add(runCatching { base.resolve(trimmed).toString() }.getOrDefault(trimmed))
            }
        }
        return uris
    }

    private fun proxyFetchUrl(stream: Stream, absoluteUpstreamUrl: String): String {
        val id =
            stream.urlIds.entries.firstOrNull { it.value == absoluteUpstreamUrl }?.key
                ?: "s${stream.idCounter.incrementAndGet()}".also { stream.urlIds[it] = absoluteUpstreamUrl }
        val rawHost = requireNotNull(localAddress.hostAddress).substringBefore('%')
        val host = if (rawHost.contains(':')) "[$rawHost]" else rawHost
        return "http://$host:$port/media/${stream.token}/f/$id"
    }

    /** Streams an upstream response back, passing through status, type, length and range headers. */
    private fun relay(
        socket: Socket,
        status: Int,
        contentType: String?,
        contentLength: String?,
        contentRange: String?,
        body: java.io.InputStream,
        head: Boolean,
    ) {
        val output = downstreamSink(socket)
        val reason = if (status == 206) "Partial Content" else if (status in 200..299) "OK" else "Error"
        output.write(
            buildString {
                append("HTTP/1.1 $status $reason\r\n")
                append("Content-Type: ${contentType ?: "application/octet-stream"}\r\n")
                contentLength?.let { append("Content-Length: $it\r\n") }
                contentRange?.let { append("Content-Range: $it\r\n") }
                append("Accept-Ranges: bytes\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII),
        )
        if (!head) {
            body.use { source ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        output.flush()
    }

    private fun downstreamSink(socket: Socket): BufferedSink =
        socket.sink().apply { timeout().timeout(30_000, TimeUnit.MILLISECONDS) }.buffer()

    private fun writeError(socket: Socket, status: Int, reason: String) {
        Log.w("NorppaCast", "CastProxy: answering $status $reason to ${socket.inetAddress.hostAddress}")
        val output = downstreamSink(socket)
        output.write(
            "HTTP/1.1 $status $reason\r\nContent-Length: 0\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
                .toByteArray(Charsets.US_ASCII),
        )
        output.flush()
    }

    /** Answers a CORS preflight; receivers fetch media cross-origin from https://www.gstatic.com. */
    private fun writePreflight(socket: Socket, origin: String?) {
        Log.d("NorppaCast", "CastProxy: CORS preflight from $origin")
        val output = downstreamSink(socket)
        output.write(
            buildString {
                append("HTTP/1.1 204 No Content\r\n")
                append("Access-Control-Allow-Origin: ${origin ?: "*"}\r\n")
                append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                append("Access-Control-Allow-Headers: Range, Origin, Accept, Content-Type\r\n")
                append("Access-Control-Max-Age: 86400\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII),
        )
        output.flush()
    }

    private fun closeStream(stream: Stream) {
        stream.active = false
        stream.sockets.forEach(::closeClient)
        stream.calls.forEach(Call::cancel)
    }

    private fun closeClient(socket: Socket) {
        runCatching { socket.close() }
        sockets.remove(socket)
    }

    override fun close() {
        closed = true
        runCatching {
            server.close()
            // The JDK can defer closing the listener until the blocked accept call exits.
            if (Thread.currentThread() !== acceptThread) acceptThread.join(2_000L)
        }
        workers.shutdownNow()
        sockets.forEach(::closeClient)
        calls.forEach(Call::cancel)
    }

    private companion object {
        const val PROXY_BACKLOG = 8
        val EXPIRED_STATUSES = setOf(401, 403, 404, 410)
    }
}

private fun runProxyWorker(block: () -> Unit) {
    try {
        block()
    } catch (error: Exception) {
        if (error is SocketException || error is SocketTimeoutException || error is InterruptedException) {
            Log.d("NorppaCast", "CastProxy client worker stopped (${error.javaClass.simpleName}: ${error.message})")
        } else {
            Log.w("NorppaCast", "CastProxy client worker failed: ${error.message}", error)
        }
    }
}

private fun readAsciiLine(input: BufferedInputStream, maxLength: Int): String? {
    val bytes = ArrayList<Byte>()
    while (bytes.size <= maxLength) {
        val value = input.read()
        if (value < 0) return null
        if (value == '\n'.code) {
            if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.removeAt(bytes.lastIndex)
            return bytes.toByteArray().toString(Charsets.US_ASCII)
        }
        bytes += value.toByte()
    }
    return null
}
