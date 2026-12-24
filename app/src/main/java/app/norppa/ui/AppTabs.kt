package app.norppa.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.norppa.ui.components.FrostSource
import app.norppa.ui.components.Haptic
import app.norppa.ui.components.frosted
import app.norppa.ui.components.neighbours
import app.norppa.ui.components.pressScale
import app.norppa.ui.components.rememberHaptics
import app.norppa.ui.theme.Dimens
import app.norppa.ui.theme.Motion

internal data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

internal val tabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("feed", "Feed", Icons.Filled.Whatshot),
    Tab("search", "Search", Icons.Filled.Search),
    Tab("library", "Library", Icons.Filled.LibraryMusic),
)

/**
 * The pill of the open tab. There is one, and it glides from tab to tab; on a page that belongs to
 * none of them it fades, and comes back where it is next needed.
 */
@Stable
private class TabPill {
    val bounds = mutableStateMapOf<Int, Rect>()
    val at = Animatable(0f)
    val shown = Animatable(0f)

    fun Modifier.drawsPill(colour: Color): Modifier = drawBehind {
        val from = bounds[floor(at.value).toInt().coerceIn(tabs.indices)] ?: return@drawBehind
        val to = bounds[ceil(at.value).toInt().coerceIn(tabs.indices)] ?: return@drawBehind
        val rect = lerp(from, to, at.value - floor(at.value))
        drawRoundRect(
            colour.copy(alpha = shown.value.coerceIn(0f, 1f)),
            rect.topLeft,
            rect.size,
            CornerRadius(rect.minDimension / 2),
        )
    }

    fun Modifier.standsAt(index: Int): Modifier = onPlaced { bounds[index] = it.boundsInParent() }
}

@Composable
private fun rememberTabPill(current: String?): TabPill {
    val pill = remember { TabPill() }
    val index = tabs.indexOfFirst { it.route == current }
    LaunchedEffect(index) {
        if (index < 0) {
            pill.shown.animateTo(0f, Motion.fastEffects())
        } else {
            if (pill.shown.value == 0f) pill.at.snapTo(index.toFloat())
            launch { pill.shown.animateTo(1f, Motion.effects()) }
            pill.at.animateTo(index.toFloat(), Motion.spatial())
        }
    }
    return pill
}

/** The tabs as a floating toolbar of frosted glass: icons, and the open tab as a pill with its name in it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BottomTabs(current: String?, page: FrostSource, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val pill = rememberTabPill(current)
    HorizontalFloatingToolbar(
        expanded = true,
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = Dimens.floatingMargin, vertical = Dimens.floatingGap)
            .fillMaxWidth()
            .height(Dimens.navBarHeight)
            .frosted(page, CircleShape),
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
            toolbarContainerColor = Color.Transparent,
        ),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        with(pill) {
            Row(
                Modifier.weight(1f).height(48.dp).drawsPill(MaterialTheme.colorScheme.primaryContainer),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = current == tab.route
                    val share by animateFloatAsState(if (selected) 1.7f else 1f, Motion.spatial(), label = "Tab width")
                    TabItem(tab, selected, named = true, Modifier.weight(share).fillMaxHeight().standsAt(index)) { onSelect(tab.route) }
                }
            }
        }
    }
}

/** The same tabs down the side, where a wide window has room to spare and none at the bottom. */
@Composable
internal fun SideTabs(current: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val pill = rememberTabPill(current)
    with(pill) {
        Column(
            modifier
                .width(Dimens.railWidth)
                .fillMaxHeight()
                .wrapContentHeight()
                .drawsPill(MaterialTheme.colorScheme.primaryContainer),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            tabs.forEachIndexed { index, tab ->
                if (index > 0) Spacer(Modifier.height(6.dp))
                TabItem(tab, current == tab.route, named = false, Modifier.size(56.dp, 48.dp).standsAt(index)) { onSelect(tab.route) }
            }
        }
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, named: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val tint by animateColorAsState(
        if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        Motion.effects(),
        label = "Tab colour",
    )
    // The whole cell takes the tap, right up to its neighbours.
    Row(
        modifier
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
            ) {
                if (!selected) {
                    haptics(Haptic.STEP)
                    onSelect()
                }
            }
            .semantics { contentDescription = tab.label }
            .pressScale(interaction),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        AnimatedVisibility(
            visible = selected && named,
            enter = fadeIn(Motion.effects()) + expandHorizontally(Motion.spatial()),
            exit = fadeOut(Motion.fastEffects()) + shrinkHorizontally(Motion.spatial()),
        ) {
            Text(
                tab.label,
                modifier = Modifier.padding(start = 8.dp).clearAndSetSemantics {},
                style = MaterialTheme.typography.labelLarge,
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
