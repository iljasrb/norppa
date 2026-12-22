package app.norppa.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Card(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.screenPadding)
            .pressScale(interaction, pressed = 0.96f),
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
            CoverStack(covers, icon)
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

private val CoverCorner = 18.dp

/**
 * Up to four covers in a 2×2 tile, the way the official app brands a collection. One cover fills the
 * tile; none falls back to the collection's icon.
 */
@Composable
fun CoverStack(
    covers: List<String?>,
    icon: ImageVector,
    size: Dp = 96.dp,
) {
    val urls = remember(covers) { covers.filterNotNull().distinct().take(4) }
    val cellPx = with(LocalDensity.current) { (size / 2).toPx().toInt() }
    when {
        urls.isEmpty() -> Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(CoverCorner))
                .background(
                    MaterialTheme.colorScheme.surfaceContainerHighest
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(size * 0.4f),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        urls.size == 1 -> Artwork(urls.first(), size, radius = CoverCorner, icon = icon)
        else -> Column(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(CoverCorner)),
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

private class Tile(
    val title: String,
    val subtitle: String,
    val covers: List<String?>,
    val icon: ImageVector,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

class CollectionGridScope internal constructor() {
    private val entries = mutableListOf<Tile>()
    internal fun rows(): List<List<Any>> = entries.chunked(2)

    fun tile(
        title: String,
        subtitle: String,
        covers: List<String?>,
        icon: ImageVector,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        entries += Tile(title, subtitle, covers, icon, enabled, onClick)
    }
}

/** Collections two to a row, every tile the same size. */
@Composable
fun CollectionGrid(content: CollectionGridScope.() -> Unit) {
    val rows = CollectionGridScope().apply(content).rows()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Dimens.screenPadding)) {
        val tileWidth = (maxWidth - Dimens.cardGap) / 2
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.cardGap)) {
            rows.forEach { row ->
                Row(
                    Modifier.height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.cardGap),
                ) {
                    row.forEach { CollectionTile(it as Tile, tileWidth) }
                }
            }
        }
    }
}

private val TileInset = 12.dp

@Composable
private fun CollectionTile(tile: Tile, width: Dp) {
    val interaction = remember { MutableInteractionSource() }
    Card(
        onClick = tile.onClick,
        enabled = tile.enabled,
        interactionSource = interaction,
        modifier = Modifier.width(width).fillMaxHeight().pressScale(interaction, pressed = 0.95f),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(TileInset)) {
            CoverStack(tile.covers, tile.icon, size = width - TileInset * 2)
            Text(
                tile.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
            )
            Text(
                tile.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
            )
        }
    }
}
