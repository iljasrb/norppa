package app.norppa

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.WebBridge
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.AppRoot
import app.norppa.ui.LocalPlayback
import app.norppa.ui.LocalSession
import app.norppa.ui.theme.NorppaTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var playback: PlaybackConnection
    @Inject lateinit var webBridge: WebBridge
    @Inject lateinit var session: SessionStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        playback.connect()
        // The bridge shares the WebView cookie jar with the login screen, so it has to exist before
        // the first like is tapped. Parking it here also keeps it in a window, which Android requires.
        if (session.accessToken != null) webBridge.attach(this)

        setContent {
            CompositionLocalProvider(
                LocalPlayback provides playback,
                LocalSession provides session,
            ) {
                NorppaTheme {
                    AppRoot(
                        startSignedIn = session.accessToken != null,
                        startAsGuest = session.guest,
                        onLoginScreenShown = { webBridge.attach(this@MainActivity) },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            webBridge.detach()
            playback.release()
        }
    }
}
