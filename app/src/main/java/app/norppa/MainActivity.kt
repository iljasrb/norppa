package app.norppa

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.norppa.data.remote.ReadOnlyReason
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import app.norppa.data.remote.SessionStore
import app.norppa.data.remote.WebBridge
import app.norppa.playback.PlaybackConnection
import app.norppa.ui.AppRoot
import app.norppa.data.SettingsStore
import app.norppa.ui.components.LocalHapticsEnabled
import app.norppa.data.remote.ChallengeGate
import app.norppa.ui.ChallengeSheet
import app.norppa.ui.LocalPlayback
import app.norppa.ui.LocalSession
import app.norppa.ui.theme.NorppaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var playback: PlaybackConnection
    @Inject lateinit var webBridge: WebBridge
    @Inject lateinit var session: SessionStore
    @Inject lateinit var challengeGate: ChallengeGate
    @Inject lateinit var debugActions: DebugActions

    /**
     * The address the activity was last opened with. A link arrives whenever someone taps one —
     * while the app is running as well — so it is handed down as a flow instead of being read once
     * in [onCreate]; [AppRoot] decides what to do with it.
     */
    private val link = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The bridge has to exist before the first like is tapped, and in a window, which Android requires.
        if (session.accessToken != null) lifecycleScope.launch { webBridge.attachAfterFirstFrame(this@MainActivity) }
        lifecycleScope.launch {
            session.loggedIn.drop(1).collect { if (it) webBridge.attach(this@MainActivity) }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    kotlinx.coroutines.delay(2_000)
                    app.norppa.data.remote.attempt { webBridge.maintainSession() }
                    kotlinx.coroutines.delay(5 * 60_000L)
                }
            }
        }

        // A restored activity is on the screen it was on when it died; opening its link again would
        // throw that away. Only the intent that actually started this process is followed.
        if (savedInstanceState == null) link.value = intent.viewedAddress()

        // Debug builds only: a probe extra runs one write through the real repositories, so the bridge
        // and the edge's check can be verified from a script instead of a finger.
        if (debugActions.requested(intent)) lifecycleScope.launch { debugActions.run(intent) }

        setContent {
            val currentLink by link.collectAsStateWithLifecycle()
            // A write the edge answered with its check: show it, and take the cookie the answer earns.
            val challenge by challengeGate.pending.collectAsStateWithLifecycle()
            challenge?.let { pending ->
                ChallengeSheet(
                    challenge = pending,
                    onPassed = { cookie -> lifecycleScope.launch { challengeGate.onPassed(cookie) } },
                    onBlocked = { challengeGate.onBlocked() },
                    onDismiss = { challengeGate.onDismissed() },
                )
            }
            // Writes that cannot be saved right now (the edge refused a check, or refused outright):
            // said once, in one line, instead of a button that silently does nothing.
            val writeState by challengeGate.readOnly.collectAsStateWithLifecycle()
            CompositionLocalProvider(
                LocalHapticsEnabled provides settings.haptics,
                LocalPlayback provides playback,
                LocalSession provides session,
            ) {
                NorppaTheme {
                    Box(
                        Modifier.fillMaxSize(),
                    ) {
                    AppRoot(
                        startSignedIn = session.accessToken != null,
                        startAsGuest = session.sessions.value.guest,
                        link = currentLink,
                        onLoginScreenShown = { webBridge.attach(this@MainActivity) },
                        // Dropping the address keeps a second tap on the same link a new request:
                        // a flow only emits when the value changes, and this one would not.
                        onLinkTaken = { link.value = null },
                    )
                    writeState?.let { reason ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 88.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = when (reason) {
                                        ReadOnlyReason.BLOCKED ->
                                            "SoundCloud blocked changes from this network."
                                        ReadOnlyReason.CHECK_LOOP ->
                                            "SoundCloud still blocks changes after verification."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { challengeGate.clearReadOnly() },
                                ) { Text("Dismiss") }
                            }
                        }
                    }
                    }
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

    override fun onStart() {
        super.onStart()
        playback.onUiVisible(true)
    }

    override fun onStop() {
        playback.onUiVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        webBridge.detach(this)
        if (isFinishing) playback.onActivityFinished()
        super.onDestroy()
    }
}
