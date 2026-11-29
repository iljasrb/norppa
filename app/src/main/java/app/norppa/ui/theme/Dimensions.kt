package app.norppa.ui.theme

import androidx.compose.ui.unit.dp

/**
 * Every number that decides how the app looks. Two constants do most of the work: rows are 64dp
 * tall and artwork is 48dp square with a 6dp radius — small enough to feel dense, big enough to
 * recognise the cover at a glance.
 */
object Dimens {
    val miniPlayerHeight = 64.dp
    val listRowHeight = 64.dp
    val thumbnail = 48.dp
    val thumbnailRadius = 6.dp
    val screenPadding = 16.dp
    val rowGap = 2.dp
    val sectionGap = 24.dp
    val shelfCardWidth = 148.dp
    val shelfArtwork = 148.dp
    val heroArtwork = 148.dp
    val navBarHeight = 80.dp
    val playerArtworkMax = 320.dp
}
