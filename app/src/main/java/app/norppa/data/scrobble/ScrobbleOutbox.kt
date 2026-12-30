package app.norppa.data.scrobble

import android.util.Log
import app.norppa.data.EventLog
import app.norppa.data.ScrobbleDelivery
import app.norppa.data.SettingsStore
import app.norppa.data.local.NorppaDb
import app.norppa.data.local.ScrobbleEntity
import app.norppa.data.local.ScrobbleLogRow
import app.norppa.data.model.Track
import app.norppa.data.remote.NetworkMonitor
import app.norppa.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class ScrobbleStatus { WAITING, SENT, IGNORED, REFUSED }

/**
 * Hands plays to the services, and keeps the ones it could not hand over.
 *
 * Every play is a row in `scrobble_log` before the first request, so nothing is lost with the process.
 * What is waiting goes out when the network comes back, when an account is connected again, and on a
 * growing delay in between. A play may be sent twice if the app dies between the answer and the
 * write; every service files the same track at the same second once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ScrobbleOutbox @Inject constructor(
    private val db: NorppaDb,
    private val accounts: ScrobbleAccountStore,
    private val composer: ScrobbleComposer,
    private val audioscrobbler: AudioscrobblerClient,
    private val listenBrainz: ListenBrainzClient,
    private val settings: SettingsStore,
    private val network: NetworkMonitor,
    private val eventLog: EventLog,
    private val json: Json,
    @ApplicationScope private val scope: CoroutineScope,
) {

    /** An account that can take a play now. The credential is here so that a new sign-in is a change. */
    private data class Destination(val service: ScrobbleService, val account: String, val credential: String?)

    private val claimLock = Mutex()
    /** Rows somebody is already sending. */
    private val claimed = ConcurrentHashMap.newKeySet<Long>()

    private class Pause(val failures: Int, val until: Long)
    private val pauses = ConcurrentHashMap<ScrobbleService, Pause>()

    /** When a play that is waiting for MusicBrainz is looked at again, by row. */
    private val holds = ConcurrentHashMap<Long, Long>()

    /** Plays from before this were told to go out as they are. */
    @Volatile private var releasedAt = 0L

    private val wake = MutableStateFlow(0)

    init {
        scope.launch(Dispatchers.IO) {
            combine(
                network.online,
                accounts.accounts.map { destinations() },
                settings.scrobblingEnabled,
            ) { online, ready, enabled -> if (online && enabled) ready else emptyList() }
                .distinctUntilChanged()
                // Something that was in the way has moved, so nothing is worth waiting out any more.
                .onEach { pauses.clear() }
                .combine(wake) { ready, _ -> ready }
                .collectLatest { ready -> if (ready.isNotEmpty()) drain(ready) }
        }
    }

    fun log(limit: Int): Flow<List<ScrobbleLogRow>> = db.scrobbleLog(limit)

    fun hasDestination(): Boolean = destinations().isNotEmpty()

    /** Send everything that is waiting without sitting out the delays. */
    fun retryNow() {
        releasedAt = System.currentTimeMillis()
        holds.clear()
        pauses.clear()
        wake.update { it + 1 }
    }

    /**
     * Worth one try: a late "playing now" is noise, not history. A service that refused the sign-in would
     * refuse this too, and a play it takes later clears the refusal.
     */
    suspend fun nowPlaying(audio: ScrobbleTrack) {
        destinations().filter { accounts.account(it.service).error == null }
            .forEach { dispatch(it.service, audio, nowPlaying = true, retrying = false) }
    }

    /**
     * Files the play as the phone reads it now, then settles the reading and sends it. A doubtful reading
     * that MusicBrainz could not be asked about stays for up to [HOLD_MS], and the drain asks again.
     */
    suspend fun submit(track: Track, startedAt: Long) {
        val ready = destinations()
        if (ready.isEmpty()) return
        val patience = System.currentTimeMillis() + HOLD_MS
        fun ScrobbleTrack.held() = if (unsettled) copy(holdUntil = patience) else this
        val local = composer.compose(track, startedAt, allowNetwork = false)?.held() ?: return
        val rows = claimLock.withLock {
            ready.mapNotNull { destination ->
                val row = ScrobbleEntity(
                    trackId = track.id,
                    startedAt = startedAt,
                    service = destination.service.name,
                    account = destination.account,
                    artist = "",
                    title = "",
                    payload = "",
                    status = ScrobbleStatus.WAITING.name,
                ).carrying(local, destination.service)
                db.addScrobble(row).takeIf { it > 0 }?.let { id ->
                    claimed += id
                    row.copy(id = id)
                }
            }
        }
        try {
            if (!network.online.value) return
            val settled = composer.compose(track, startedAt, allowNetwork = true, logDecision = true)?.held() ?: local
            rows.forEach { if (settled.unsettled) hold(it, settled) else deliver(it, settled, retrying = false) }
        } finally {
            rows.forEach { claimed -= it.id }
            // Whatever is still waiting now belongs to the drain, which knows how long to wait.
            wake.update { it + 1 }
        }
        db.pruneScrobbles(KEEP)
    }

    /** A correction was typed or taken back: the plays of the track that have not left yet follow it. */
    suspend fun rewriteWaiting(trackId: Long) = claimLock.withLock {
        db.waitingScrobbles().filter { it.trackId == trackId && it.id !in claimed }.forEach { row ->
            val audio = composer.recompose(trackId, row.startedAt, allowNetwork = false) ?: return@forEach
            holds.remove(row.id)
            db.updateScrobble(row.carrying(audio, ScrobbleService.valueOf(row.service)).copy(note = ""))
        }
        wake.update { it + 1 }
    }

    private suspend fun hold(row: ScrobbleEntity, audio: ScrobbleTrack) {
        holds[row.id] = System.currentTimeMillis() + HOLD_RETRY_MS
        db.updateScrobble(row.carrying(audio, ScrobbleService.valueOf(row.service)).copy(note = "Checking the title"))
    }

    private suspend fun drain(ready: List<Destination>) {
        while (true) {
            val tried = mutableSetOf<Long>()
            while (true) {
                val now = System.currentTimeMillis()
                val row = claimLock.withLock {
                    waitingFor(ready).firstOrNull { row ->
                        row.id !in tried && row.id !in claimed && pausedUntil(row) <= now
                    }?.also { claimed += it.id }
                } ?: break
                tried += row.id
                try {
                    val filed = json.decodeFromString(ScrobbleTrack.serializer(), row.payload)
                    val audio = composer.recompose(row.trackId, row.startedAt, allowNetwork = true)
                        ?.copy(holdUntil = filed.holdUntil) ?: filed
                    if (audio.unsettled && System.currentTimeMillis() < audio.holdUntil && row.startedAt * 1_000 > releasedAt) {
                        hold(row, audio)
                    } else {
                        holds.remove(row.id)
                        deliver(row, audio, retrying = true)
                    }
                } finally {
                    claimed -= row.id
                }
            }
            val next = waitingFor(ready).filter { it.id !in claimed }.minOfOrNull(::pausedUntil) ?: return
            delay((next - System.currentTimeMillis()).coerceAtLeast(RETRY_FIRST_MS))
        }
    }

    private suspend fun waitingFor(ready: List<Destination>): List<ScrobbleEntity> =
        db.waitingScrobbles().filter { row ->
            ready.any { it.service.name == row.service && it.account == row.account }
        }

    private fun pausedUntil(row: ScrobbleEntity): Long =
        maxOf(pauses[ScrobbleService.valueOf(row.service)]?.until ?: 0L, holds[row.id] ?: 0L)

    /** Not cancellable: an answer that arrived has to be written down, or the play is sent again. */
    private suspend fun deliver(row: ScrobbleEntity, audio: ScrobbleTrack, retrying: Boolean) =
        withContext(NonCancellable) {
            val service = ScrobbleService.valueOf(row.service)
            val answer = dispatch(service, audio, nowPlaying = false, retrying = retrying)
            val status = when (answer.delivery) {
                ScrobbleDelivery.ACCEPTED -> ScrobbleStatus.SENT
                ScrobbleDelivery.IGNORED -> ScrobbleStatus.IGNORED
                ScrobbleDelivery.REFUSED -> ScrobbleStatus.REFUSED
                ScrobbleDelivery.FAILED, ScrobbleDelivery.SIGN_IN_REQUIRED -> ScrobbleStatus.WAITING
            }
            if (status == ScrobbleStatus.WAITING) {
                val failures = (pauses[service]?.failures ?: 0) + 1
                val wait = if (answer.delivery == ScrobbleDelivery.SIGN_IN_REQUIRED) RETRY_MAX_MS
                else maxOf(retryDelayMs(failures), answer.retryAfterMs)
                pauses[service] = Pause(failures, System.currentTimeMillis() + wait)
            } else {
                pauses.remove(service)
            }
            db.updateScrobble(
                row.carrying(audio, service).copy(
                    status = status.name,
                    note = answer.note,
                    attempts = row.attempts + 1,
                ),
            )
        }

    private fun ScrobbleEntity.carrying(audio: ScrobbleTrack, service: ScrobbleService) = copy(
        artist = if (service.isAudioscrobbler) audio.leadArtist else audio.artist,
        title = audio.title,
        payload = json.encodeToString(ScrobbleTrack.serializer(), audio),
    )

    private suspend fun dispatch(
        service: ScrobbleService,
        audio: ScrobbleTrack,
        nowPlaying: Boolean,
        retrying: Boolean,
    ): ScrobbleAnswer {
        val result = send(service, audio, nowPlaying, retrying)
        val error = result?.exceptionOrNull()
        if (error is CancellationException) throw error
        val answer = when {
            result == null -> ScrobbleAnswer(ScrobbleDelivery.SIGN_IN_REQUIRED, "Sign in again")
            error == null -> ScrobbleAnswer(ScrobbleDelivery.ACCEPTED)
            else -> scrobbleAnswer(error)
        }
        val refusal = error as? ScrobbleException
        eventLog.delivery(
            service, audio, answer.delivery, nowPlaying, retrying,
            apiError = refusal?.apiError,
            httpStatus = refusal?.httpStatus,
            ignoredCode = refusal?.ignoredCode,
        )
        when (answer.delivery) {
            ScrobbleDelivery.ACCEPTED ->
                if (accounts.account(service).error != null) accounts.setError(service, null)
            ScrobbleDelivery.SIGN_IN_REQUIRED -> accounts.setError(service, "Session refused — connect again")
            else -> Log.w(TAG, "${service.label} did not take a ${if (nowPlaying) "now-playing" else "scrobble"}: ${error?.message}")
        }
        return answer
    }

    /** Null when the account has no usable credentials. */
    private suspend fun send(
        service: ScrobbleService,
        audio: ScrobbleTrack,
        nowPlaying: Boolean,
        retrying: Boolean,
    ): Result<Unit>? {
        if (!service.isAudioscrobbler) {
            val token = accounts.token(service)?.takeIf { it.isNotBlank() } ?: return null
            // A listen that is handed over late is an import, which is what keeps its own time.
            return if (nowPlaying) listenBrainz.nowPlaying(token, audio)
            else listenBrainz.submit(token, audio, importing = retrying)
        }
        val key = accounts.apiKey(service)?.takeIf { it.isNotBlank() } ?: return null
        val secret = accounts.secret(service)?.takeIf { it.isNotBlank() } ?: return null
        val session = accounts.sessionKey(service)?.takeIf { it.isNotBlank() } ?: return null
        return if (nowPlaying) audioscrobbler.nowPlaying(service, key, secret, session, audio)
        else audioscrobbler.scrobble(service, key, secret, session, audio)
    }

    private fun destinations(): List<Destination> = accounts.accounts.value
        .filter { it.enabled && it.connected }
        .map { account ->
            Destination(
                service = account.service,
                account = account.username.orEmpty(),
                credential = if (account.service.isAudioscrobbler) accounts.sessionKey(account.service)
                else accounts.token(account.service),
            )
        }

    private companion object {
        const val TAG = "NorppaScrobble"

        /** How many finished scrobbles the history keeps. */
        const val KEEP = 500

        /** How long a doubtful play waits for MusicBrainz, and how often it is asked meanwhile. */
        const val HOLD_MS = 10 * 60_000L
        const val HOLD_RETRY_MS = 60_000L
    }
}

internal const val RETRY_FIRST_MS = 30_000L
internal const val RETRY_MAX_MS = 30 * 60_000L

/** 30 s, 1 min, 2 min … half an hour. */
internal fun retryDelayMs(failures: Int): Long =
    (RETRY_FIRST_MS shl (failures - 1).coerceIn(0, 6)).coerceAtMost(RETRY_MAX_MS)

/** What an attempt came to. [note] is written for the history screen. */
internal data class ScrobbleAnswer(
    val delivery: ScrobbleDelivery,
    val note: String = "",
    val retryAfterMs: Long = 0L,
)

/**
 * What a failure means for the play: never again, not until the listener signs in, or later.
 * Anything unrecognised is later, because a play dropped by mistake cannot be brought back.
 */
internal fun scrobbleAnswer(error: Throwable): ScrobbleAnswer {
    val refusal = error as? ScrobbleException
        ?: return ScrobbleAnswer(ScrobbleDelivery.FAILED, "No connection to the service")
    refusal.ignoredCode?.let { code ->
        return when (code) {
            1 -> ScrobbleAnswer(ScrobbleDelivery.IGNORED, "Artist not accepted")
            2 -> ScrobbleAnswer(ScrobbleDelivery.IGNORED, "Title not accepted")
            3 -> ScrobbleAnswer(ScrobbleDelivery.IGNORED, "Too old")
            4 -> ScrobbleAnswer(ScrobbleDelivery.IGNORED, "Phone clock is wrong")
            5 -> ScrobbleAnswer(ScrobbleDelivery.FAILED, "Daily limit reached", retryAfterMs = 60 * 60_000L)
            else -> ScrobbleAnswer(ScrobbleDelivery.IGNORED, "Not accepted")
        }
    }
    val message = refusal.message.orEmpty()
    refusal.apiError?.let { code ->
        return when (code) {
            // Authentication failed, bad session, bad key, bad signature, suspended key.
            4, 9, 10, 13, 26 -> ScrobbleAnswer(ScrobbleDelivery.SIGN_IN_REQUIRED, "Sign in again")
            // A parameter the service will not read however often it is sent.
            6, 7 -> ScrobbleAnswer(ScrobbleDelivery.REFUSED, message)
            else -> ScrobbleAnswer(ScrobbleDelivery.FAILED, message)
        }
    }
    return when (val status = refusal.httpStatus) {
        401, 403 -> ScrobbleAnswer(ScrobbleDelivery.SIGN_IN_REQUIRED, "Sign in again")
        400, 413, 422 -> ScrobbleAnswer(ScrobbleDelivery.REFUSED, message)
        429 -> ScrobbleAnswer(ScrobbleDelivery.FAILED, "Service is busy", refusal.retryAfterMs)
        else -> ScrobbleAnswer(
            ScrobbleDelivery.FAILED,
            if (status != null && status >= 500) "Service is down" else message,
            refusal.retryAfterMs,
        )
    }
}
