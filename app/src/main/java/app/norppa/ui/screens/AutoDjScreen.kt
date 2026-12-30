package app.norppa.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.norppa.ui.theme.Dimens
import kotlin.math.sin

@Composable
internal fun AutoDjScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val dj by viewModel.autoDj.collectAsStateWithLifecycle()
    SettingsPage("Auto DJ (Beta)", onBack) {
        SettingsGroup {
            BlendPreview(dj.enabled)
            SettingSwitch("Mix tracks", dj.enabled, { viewModel.setAutoDj(dj.copy(enabled = it)) })
            SettingSwitch(
                "Wild mode", dj.wild, { viewModel.setAutoDj(dj.copy(wild = it)) },
                description = "Swap drops, trade basslines and cut between tempos. Can skip up to 80 seconds of an intro and 55 seconds of an ending.",
                enabled = dj.enabled,
            )
        }
        Text("Mixing uses extra data and battery. It pauses while casting or using a sleep timer.",
            Modifier.padding(horizontal = Dimens.screenPadding), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// Two envelopes meet at a hard cut when off and overlap when mixing is enabled.
@Composable
private fun BlendPreview(enabled: Boolean) {
    val overlap by animateFloatAsState(if (enabled) .28f else 0f, tween(420), label = "Crossfade")
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding).padding(top = 20.dp).height(48.dp)) {
        val step = size.width / 80
        repeat(80) { i ->
            val t = (i + .5f) / 80
            for (side in 0..1) {
                val x = if (side == 0) t else 1 - t
                val gain = ((.5f + overlap - x) / (.02f + 2 * overlap)).coerceIn(0f, 1f)
                if (gain == 0f) continue
                val height = size.height * gain * (.29f + .11f * sin(i * 1.7f + side) + .07f * sin(i * .49f))
                val center = Offset(t * size.width, size.height / 2)
                drawLine(if (side == 0) colors.primary else colors.tertiary,
                    center, center + Offset(0f, if (side == 0) -height else height), step * .64f, StrokeCap.Round)
                drawLine(if (side == 0) colors.primary else colors.tertiary,
                    center, center + Offset(0f, if (side == 0) height else -height), step * .64f, StrokeCap.Round, alpha = .45f)
            }
        }
    }
}
