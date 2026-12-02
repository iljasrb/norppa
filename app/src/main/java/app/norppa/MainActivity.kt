package app.norppa

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.WebBridge
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.AppRoot
import app.norppa.ui.LocalPlayback
import app.norppa.ui.LocalSession
import app.norppa.ui.theme.NorppaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var playback: PlaybackConnection
    @Inject lateinit var webBridge: WebBridge
    @Inject lateinit var session: SessionStore

    /**
     * The address the activity was last opened with. A link arrives whenever someone taps one —
     * while the app is running as well — so it is handed down as a flow instead of being read once
     * in [onCreate]; [AppRoot] decides what to do with it.
     */
    private val link = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        playback.connect()
        // The bridge shares the WebView cookie jar with the login screen, so it has to exist before
        // the first like is tapped. Parking it here also keeps it in a window, which Android requires.
        if (session.accessToken != null) webBridge.attach(this)

        // A restored activity is on the screen it was on when it died; opening its link again would
        // throw that away. Only the intent that actually started this process is followed.
        if (savedInstanceState == null) link.value = intent.viewedAddress()

        setContent {
            val currentLink by link.collectAsStateWithLifecycle()
            CompositionLocalProvider(
                LocalPlayback provides playback,
                LocalSession provides session,
            ) {
                NorppaTheme {
                    AppRoot(
                        startSignedIn = session.accessToken != null,
                        startAsGuest = session.guest,
                        link = currentLink,
                        onLoginScreenShown = { webBridge.attach(this@MainActivity) },
                        // Dropping the address keeps a second tap on the same link a new request:
                        // a flow only emits when the value changes, and this one would not.
                        onLinkTaken = { link.value = null },
                    )
                }
            }
        }
    }

    /** `singleTop` keeps this activity in front, so a second link arrives here rather than there. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.viewedAddress()?.let { link.value = it }
    }

    private fun Intent?.viewedAddress(): String? =
        if (this?.action == Intent.ACTION_VIEW) dataString?.takeIf { it.isNotBlank() } else null

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            webBridge.detach()
            playback.release()
        }
    }
}
