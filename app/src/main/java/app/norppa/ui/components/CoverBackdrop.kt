package app.norppa.ui.components

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import app.norppa.data.model.ArtworkUrls
import app.norppa.ui.theme.Motion
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Small enough to blur in no time; stretched over the screen, the smallness is most of the blur. */
private const val SIDE = 48
private const val RADIUS = 3
private const val PASSES = 3

/** Blurring averages colours towards grey; this gives back what it took. */
internal val Vivid = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.9f) })

/** Where the sharp cover is, so that the blurred one can lie exactly under it. */
class BackdropAnchor {
    internal var backdrop: LayoutCoordinates? = null
    internal var top by mutableFloatStateOf(0f)

    /** Goes on the cover, which has to be as wide as the backdrop. */
    fun Modifier.anchorsBackdrop(): Modifier = onGloballyPositioned { cover ->
        val under = backdrop?.takeIf { it.isAttached } ?: return@onGloballyPositioned
        top = under.localPositionOf(cover, Offset.Zero).y
    }
}

/**
 * The cover, blurred over the whole player, under enough of the surface colour to keep text readable
 * on any artwork. It lies under the sharp cover and is mirrored above and below it, so whatever the
 * cover fades into has the colours the cover had there. The last cover stays until the next one is
 * ready, and then fades into it.
 */
@Composable
fun CoverBackdrop(url: String?, anchor: BackdropAnchor, dimmed: Boolean, next: String?, modifier: Modifier = Modifier) {
    // Prepare the small background while the next sharp cover loads in the strip.
    val upcoming = rememberBlurredCover(next, retainPrevious = false)
    var prepared by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    LaunchedEffect(next, upcoming) {
        if (next != null && upcoming != null) prepared = next to upcoming
    }
    val ready = remember(url) { prepared?.takeIf { it.first == url }?.second }
    val blurred = rememberBlurredCover(url, ready = ready)
    val surface = MaterialTheme.colorScheme.surface
    // Text in the queue sits on the bright part, so it is dimmed for as long as the queue is up.
    val dim = animateFloatAsState(if (dimmed) 0.62f else 0f, Motion.effects(), label = "Backdrop dim")
    AnimatedContent(
        targetState = blurred,
        modifier = modifier.fillMaxSize().onGloballyPositioned { anchor.backdrop = it }.drawWithContent {
            drawContent()
            fun veil(alpha: Float) = surface.copy(alpha = maxOf(alpha, dim.value))
            // Lightly over the status bar, clear around the cover, then down to almost solid under the
            // title and the controls.
            drawRect(
                Brush.verticalGradient(
                    0f to veil(0.5f),
                    0.14f to veil(0.05f),
                    0.48f to veil(0.05f),
                    0.62f to veil(0.7f),
                    0.76f to veil(0.82f),
                    1f to veil(0.94f),
                ),
            )
        },
        transitionSpec = {
            ContentTransform(fadeIn(Motion.slowEffects()), ExitTransition.KeepUntilTransitionsFinished, sizeTransform = null)
        },
        label = "Backdrop",
    ) { image ->
        Box(
            Modifier.fillMaxSize().background(surface).drawWithCache {
                val shader = image?.let { ImageShader(it, TileMode.Clamp, TileMode.Mirror) }
                val place = Matrix()
                onDrawBehind {
                    if (shader == null) return@onDrawBehind
                    val scale = size.width / SIDE
                    place.setScale(scale, scale)
                    place.postTranslate(0f, anchor.top)
                    shader.setLocalMatrix(place)
                    drawRect(ShaderBrush(shader), colorFilter = Vivid)
                }
            },
        )
    }
}

/** The cover at [url], blurred. Keeps the last one until the next is ready. */
@Composable
internal fun rememberBlurredCover(
    url: String?,
    retainPrevious: Boolean = true,
    ready: ImageBitmap? = null,
): ImageBitmap? {
    val context = LocalContext.current
    var blurred by remember(if (retainPrevious) null else url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, ready) {
        if (ready != null) {
            blurred = ready
            return@LaunchedEffect
        }
        val model = ArtworkUrls.at(url, 100)
        blurred = if (model == null) null else {
            val request = ImageRequest.Builder(context).data(model).size(SIDE).allowHardware(false).build()
            context.imageLoader.execute(request).drawable?.let { cover ->
                withContext(Dispatchers.Default) {
                    val pixels = IntArray(SIDE * SIDE)
                    cover.toBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888).getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
                    Bitmap.createBitmap(blur(pixels, SIDE, RADIUS, PASSES), SIDE, SIDE, Bitmap.Config.ARGB_8888)
                        .asImageBitmap()
                }
            }
        }
    }
    return blurred
}

/** Box blur of a square image; three passes of it are as good as a Gaussian. Edges repeat outwards. */
internal fun blur(pixels: IntArray, side: Int, radius: Int, passes: Int): IntArray {
    var from = pixels
    repeat(passes) {
        // Each half blurs the rows and turns the image on its side, so two of them do both directions.
        repeat(2) { from = blurRowsAndTranspose(from, side, radius) }
    }
    return from
}

private fun blurRowsAndTranspose(from: IntArray, side: Int, radius: Int): IntArray {
    val to = IntArray(from.size)
    val window = radius * 2 + 1
    for (row in 0 until side) {
        for (column in 0 until side) {
            var r = 0
            var g = 0
            var b = 0
            for (offset in -radius..radius) {
                val pixel = from[row * side + (column + offset).coerceIn(0, side - 1)]
                r += pixel shr 16 and 0xff
                g += pixel shr 8 and 0xff
                b += pixel and 0xff
            }
            to[column * side + row] =
                (0xff shl 24) or (r / window shl 16) or (g / window shl 8) or (b / window)
        }
    }
    return to
}
