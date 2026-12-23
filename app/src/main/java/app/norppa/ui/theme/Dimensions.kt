package app.norppa.ui.theme

import androidx.compose.ui.unit.dp

/**
 * Every number that decides how the app looks. Two constants do most of the work: rows are 64dp
 * tall and artwork is 48dp square with a 6dp radius — small enough to feel dense, big enough to
 * recognise the cover at a glance.
 */
object Dimens {
    val listRowHeight = 64.dp
    val thumbnail = 48.dp
    val thumbnailRadius = 6.dp
    /** For lists that are looked through rather than known by heart: search and the feed. */
    val largeThumbnail = 60.dp
    val screenPadding = 16.dp
    val shelfArtwork = 148.dp
    val shelfStation = 128.dp
    val shelfAvatar = 96.dp
    val shelfPoster = 136.dp
    val shelfPosterHeight = 190.dp
    val shelfCorner = 22.dp
    val homeHero = 232.dp
    val homeHeroWide = 168.dp
    val homeTile = 60.dp
    val homeMix = 224.dp
    val homeWideCover = 104.dp
    val heroArtwork = 148.dp
    val pageCover = 208.dp
    val pageCoverWide = 148.dp
    val navBarHeight = 64.dp
    val floatingMargin = 12.dp
    val floatingGap = 8.dp
    val headerHeight = 64.dp
    /** The tabs, when they stand at the side. */
    val railWidth = 72.dp
    val shelfGap = 24.dp
    /** Between cards that belong to one group. */
    val cardGap = 12.dp

    /**
     * The floating now-playing bar: the cover, the two buttons and the progress line, plus the
     * margins that lift it off the list. Screens are told this much extra bottom padding through
     * `LocalBottomInset`, so the bar's footprint here and the padding every list reserves have to
     * be the same number.
     */
    val nowPlayingBarHeight = 76.dp
    val nowPlayingCorner = 26.dp
    val nowPlayingCover = 48.dp
    val nowPlayingCoverCorner = 16.dp
    val nowPlayingButton = 48.dp
}
