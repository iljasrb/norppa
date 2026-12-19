package app.norppa.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.norppa.cast.CastDevice
import app.norppa.cast.CastError
import app.norppa.cast.CastProtocol
import app.norppa.cast.CastState

/**
 * The receiver picker behind the player's cast button. Discovery runs only while the dialog is
 * open — mDNS and SSDP both keep multicast sockets busy, so an always-on scan would drain battery
 * for a list nobody is looking at.
 */
@Composable
fun CastDeviceDialog(
    devices: List<CastDevice>,
    state: CastState,
    onDismiss: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onDeviceClick: (CastDevice) -> Unit,
    onDisconnect: () -> Unit,
) {
    DisposableEffect(Unit) {
        onStartDiscovery()
        onDispose(onStopDiscovery)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cast to") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                val connected = state.device
                if (state.isConnected && connected != null) {
                    Text(
                        "Playing on ${connected.name}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                state.error?.let { error ->
                    Text(
                        error.message(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (devices.isEmpty()) {
                    Text(
                        "No receivers found. Make sure the device is on the same Wi-Fi network.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                devices.forEach { device ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onDeviceClick(device) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                device.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                protocolName(device.protocol),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (state.isConnected && state.device?.id == device.id) {
                            Text(
                                "Connected",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (state.isConnected) {
                TextButton(onClick = onDisconnect) { Text("Disconnect") }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (state.isConnected) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

@Composable
private fun protocolName(protocol: CastProtocol): String =
    when (protocol) {
        CastProtocol.FCAST -> "FreeCast"
        CastProtocol.GOOGLE_CAST -> "Google Cast"
        CastProtocol.DLNA -> "DLNA"
        CastProtocol.SONOS -> "Sonos"
    }

private fun CastError.message(): String =
    when (this) {
        CastError.DISCOVERY_FAILED -> "Receiver discovery failed — check the Wi-Fi connection."
        CastError.NO_MEDIA -> "Nothing is playing to cast."
        CastError.UNSUPPORTED_STREAM -> "This track can't be cast."
        CastError.CONNECTION_FAILED -> "Couldn't connect to the receiver."
        CastError.PLAYBACK_FAILED -> "Playback on the receiver stopped unexpectedly."
        CastError.STREAM_PORT_UNAVAILABLE -> "Couldn't open the local stream port."
        CastError.STREAM_UNREACHABLE -> "The receiver can't reach this phone's stream."
    }
