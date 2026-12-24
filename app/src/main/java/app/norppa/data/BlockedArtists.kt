package app.norppa.data

import app.norppa.data.local.BlockedArtistEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.Track
import app.norppa.data.model.User
import app.norppa.data.remote.SessionStore
import app.norppa.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Artists the listener does not want picked for them. Only what the app chooses by itself leaves them
 * out: stations, autoplay and the lists that fill themselves. Everything asked for by name still plays.
 */
@Singleton
class BlockedArtists @Inject constructor(
    private val db: NorppaDb,
    private val session: SessionStore,
    @ApplicationScope scope: CoroutineScope,
) {
    val artists: StateFlow<List<BlockedArtistEntity>> =
        db.blockedArtists().stateIn(scope, SharingStarted.Eagerly, emptyList())

    val ids: StateFlow<Set<Long>> =
        db.blockedArtists().map { rows -> rows.mapTo(HashSet()) { it.id } as Set<Long> }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    fun allows(track: Track): Boolean = track.user?.id !in ids.value

    suspend fun block(user: User) =
        db.blockArtist(BlockedArtistEntity(session.profile.value, user.id, user.username, user.avatar_url, System.currentTimeMillis()))

    suspend fun unblock(id: Long) = db.unblockArtist(session.profile.value, id)
}
