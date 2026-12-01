package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.TitleParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The parser the app is currently reading titles with, and the model behind it.
 *
 * Both are expensive to build — the model behind the parser is a walk over the liked corpus — and both
 * are needed on every scrobble, so they are built once and kept until the corpus changes.
 *
 * The lock is the whole reason this class exists. Building the parser needs the model, and a
 * [Mutex] is not reentrant: a `parser()` that locked and then called `model()` would wait for itself,
 * forever, on the first scrobble of the process. So the model is built *inside* the one lock here, and
 * [model] is never called from [parser]. That is not a style choice; getting it wrong hangs the
 * feature silently, which is exactly what a test here checks.
 */
internal class ParserCache(
    private val buildModel: suspend () -> ScrobbleModel,
    private val buildParser: (ScrobbleModel) -> TitleParser,
) {

    @Volatile private var modelValue: ScrobbleModel? = null
    @Volatile private var parserValue: TitleParser? = null
    private val building = Mutex()

    /** True once a model has been built, which is what tells [observe] there is something to rebuild. */
    val built: Boolean get() = modelValue != null

    /** The corpus changed: the next scrobble learns from it again. */
    fun invalidate() {
        modelValue = null
        parserValue = null
    }

    suspend fun model(): ScrobbleModel {
        modelValue?.let { return it }
        return building.withLock { modelValue ?: buildModel().also { modelValue = it } }
    }

    suspend fun parser(): TitleParser {
        parserValue?.let { return it }
        return building.withLock {
            parserValue ?: run {
                val model = modelValue ?: buildModel().also { modelValue = it }
                buildParser(model).also { parserValue = it }
            }
        }
    }
}
