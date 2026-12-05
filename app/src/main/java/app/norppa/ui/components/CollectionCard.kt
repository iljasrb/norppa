package app.norppa.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.norppa.data.model.ArtworkUrls
import app.norppa.ui.theme.Dimens
import coil.compose.AsyncImage

/**
 * One row of a hub: a cover stack, what is inside, and where it goes.
 *
 * Big type, a 28dp corner and a whole finger's worth of card — the expressive side of Material 3,
 * built from what this Compose version actually ships (a tonal surface, a large shape, a press that
 * gives slightly). The subtitle is the loudest thing on the card because the count is what you come
 * here to check before opening a list.
 *
 * Shared by the Library hub and the profile hub: the two are the same gesture — "this collection has
 * its own page" — so they are the same card.
 */
@Composable
fun CollectionCard(
    title: String,
    subtitle: String,
    covers: List<String?>,
    icon: ImageVector,
    accent: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 900f),
        label = "card-press",
    )
    Card(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverStack(covers, icon, accent = accent)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Up to four covers in a 2×2 tile, the way the official app brands a collection. One cover fills the
 * tile; none falls back to the collection's icon.
 */
@Composable
fun CoverStack(
    covers: List<String?>,
    icon: ImageVector,
    size: Dp = 96.dp,
    accent: Boolean = false,
) {
    val urls = remember(covers) { covers.filterNotNull().distinct().take(4) }
    val cellPx = with(LocalDensity.current) { (size / 2).toPx().toInt() }
    when {
        urls.isEmpty() -> Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    if (accent) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHighest
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(size * 0.4f),
                tint = if (accent) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        urls.size == 1 -> Artwork(urls.first(), size, radius = 22.dp, icon = icon)
        else -> Column(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(22.dp)),
        ) {
            repeat(2) { row ->
                Row(Modifier.weight(1f)) {
                    repeat(2) { column ->
                        val index = row * 2 + column
                        val url = urls.getOrNull(index) ?: urls[index % urls.size]
                        AsyncImage(
                            model = ArtworkUrls.at(url, cellPx),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}
