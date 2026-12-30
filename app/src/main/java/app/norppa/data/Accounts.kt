package app.norppa.data

import app.norppa.data.local.ActiveProfileEntity
import app.norppa.data.local.NorppaDb
import app.norppa.data.model.User
import app.norppa.data.remote.Account
import app.norppa.data.remote.GUEST
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.Sessions
import app.norppa.data.remote.WebBridge
import app.norppa.data.remote.attempt
import app.norppa.data.repo.LibraryRepository
import app.norppa.di.ApplicationScope
import app.norppa.playback.DownloadRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Signing in, out, and changing between accounts. All of it runs in the app's scope, so that leaving
 * the page halfway does not leave one account's cookies with another's token.
 */
@Singleton
class Accounts @Inject constructor(
    private val session: SessionStore,
    private val db: NorppaDb,
    private val library: LibraryRepository,
    private val downloads: DownloadRepository,
    private val webBridge: WebBridge,
    private val searches: SearchHistoryStore,
    private val lastPlayed: LastPlayedStore,
    private val pickHistory: PickHistory,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val lock = Mutex()

    private fun change(block: suspend () -> Unit): Job = scope.launch(Dispatchers.Main) { lock.withLock { block() } }

    /** The queries go first: whoever hears of the new profile from [SessionStore] can already read its rows. */
    private suspend fun use(edit: (Sessions) -> Sessions) {
        db.setActiveProfile(ActiveProfileEntity(owner = edit(session.sessions.value).profile))
        session.update(edit)
        library.forgetAccount()
    }

    fun switchTo(profile: Long): Job = change {
        if (profile == session.profile.value) return@change
        use { it.switchedTo(profile) }
        webBridge.showAccount(session.profile.value)
    }

    fun browseAsGuest(): Job = change { use { it.switchedTo(GUEST) } }

    /** Empties the WebView for somebody else to sign in; [cancelSignIn] puts the account in use back. */
    fun prepareSignIn(): Job = change { webBridge.showAccount(GUEST) }

    fun cancelSignIn(): Job = change { webBridge.showAccount(session.profile.value) }

    fun signedIn(user: User, token: String, cookies: String?): Job = change {
        use { it.signedIn(Account(user.id, token, cookies?.takeIf(String::isNotBlank), user.username, user.avatar_url)) }
        webBridge.adoptSession(user.id)
        scope.launch { library.syncLikes(force = true) }
    }

    /** [erase] also removes what the phone knows about the account: history, stats, likes, blocks and searches. */
    fun signOut(profile: Long, erase: Boolean): Job = change {
        val wasActive = profile == session.profile.value
        webBridge.forgetSession(profile)
        use { it.signedOut(profile) }
        if (wasActive) webBridge.showAccount(session.profile.value)
        if (erase) {
            attempt { downloads.removeAllOf(profile) }
            db.deleteLikes(profile)
            db.deleteHistory(profile)
            db.deleteBlocks(profile)
            searches.erase(profile)
            lastPlayed.erase(profile)
            pickHistory.erase(profile)
        }
    }
}
