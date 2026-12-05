package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ScrobbleRules
import org.junit.Test
import java.io.File

/**
 * How long one title takes to read, and where the time goes.
 *
 * The parser is the only CPU-bound thing this app does per track, and it is the one piece the app
 * repeats for every card on a screen, so a regression in it is felt as a stutter rather than a bug.
 * This measures throughput on a deterministic corpus instead of trusting a feeling: the numbers it
 * prints are the ones quoted in `docs/machine-docs/scrobbling.md`.
 *
 * Run it with the full corpus and more repetitions:
 *
 *     ./gradlew :app:testDebugUnitTest --tests '*ParseThroughputTest' -Dnorppa.bench.iterations=20
 */
class ParseThroughputTest {

    private val model = ScrobbleRules.fromBundled(
        File("src/main/assets/scrobble_model.json").readText(),
    )
    private val parser = TitleParser(model, ScrobbleWeights.of(model.weights))

    /** Deterministic, so two runs compare like with like. */
    private fun corpus(): List<TitleInput> {
        val acts = listOf(
            "Dr Donk", "Invaderz", "Golden Eggs", "mewithoutYou", "Noisia", "Foreign Beggars",
            "Aphex Twin", "Burial", "Skee Mask", "DJ Seinfeld", "Peggy Gou", "Kettama",
            "Vierre Cloud", "Sewerslvt", "Machine Girl", "100 gecs", "Jane Remover", "Dltzk",
        )
        val songs = listOf(
            "Late Night Drive", "Mindspin", "Dissident", "Why Go", "Deep", "Rumble",
            "NUMBA 1", "Where's My Money", "Windowlicker", "Archangel", "Flyby Vfr",
            "It Makes the Sound", "Every Day Is a New Day", "REACT", "PROMO ONLY",
        )
        val versions = listOf(
            "", " (Original Mix)", " (John Anno Remix)", " [Czyser x SRG Edit] [Free dl]",
            " (Exclusive Remix)", " (VIP)", " (Bootleg)", " (feat. Lil Durk)", " (Demo)",
            " (Extended Mix)", " (Promo Only clean Edit)", " (Grid Master Mix)",
            " (Sped Up)", " (Slowed + Reverb)", " (2019 Remaster)",
        )
        val uploaders = listOf(
            "drdonk", "Golden Eggs", "GoldenEggs", "Kontor Records", "l19u1d PHONK",
            "nowthatspromo", "somechannel", "",
        )
        val shapes = listOf(
            { a: String, t: String, v: String -> "$a - $t$v" },
            { a: String, t: String, v: String -> "$t - $a$v" },
            { a: String, t: String, v: String -> "$a - $t$v [OUT NOW]" },
            { a: String, t: String, v: String -> "PREMIERE: $a - $t$v" },
            { a: String, t: String, v: String -> "$a & $t$v" },
            { a: String, t: String, v: String -> "$a feat. $t$v" },
        )
        val out = ArrayList<TitleInput>(4096)
        var i = 0
        for (a in acts) for (t in songs) for (v in versions) for (u in uploaders) {
            val shape = shapes[i % shapes.size]
            out += TitleInput(
                title = shape(a, t, v),
                uploader = u,
                publisherArtist = if (i % 5 == 0) a else null,
                album = null,
                genre = if (i % 7 == 0) "Phonk" else null,
            )
            i++
        }
        return out
    }

    /** The shapes that are hardest: long, many separators, many brackets, mixed scripts, emoji. */
    private fun adversarial(): List<TitleInput> = listOf(
        TitleInput("A - B - C - D - E - F - G - H - I - J - K - L", "u"),
        TitleInput((1..40).joinToString(" - ") { "Side$it" }, "u"),
        TitleInput((1..40).joinToString(" ") { "[$it]" }, "u"),
        TitleInput("Artist - " + "word ".repeat(500), "u"),
        TitleInput("Artist - Song" + " (Remix)".repeat(60), "u"),
        TitleInput("Аrtist - Sоng (Rеmix) [Οfficial]", "uploader"),
        TitleInput("ÅÄÖ - 𝔘𝔫𝔦𝔠𝔬𝔡𝔢 (Över Mix) 🎵🎧", "ü"),
        TitleInput("Artist - Song " + "\u200b".repeat(50) + " (Remix)", "u"),
        TitleInput("& & & & & & & & & & & &", "&"),
        TitleInput("- - - - - - - - - -", "-"),
    )

    private inline fun measure(label: String, reps: Int, block: () -> Unit): Double {
        repeat(minOf(reps, 3)) { block() }
        var best = Long.MAX_VALUE
        repeat(reps) {
            val start = System.nanoTime()
            block()
            best = minOf(best, System.nanoTime() - start)
        }
        return best / 1_000.0
    }

    @Test
    fun throughput() {
        val reps = System.getProperty("norppa.bench.iterations")?.toIntOrNull() ?: 5
        val inputs = corpus()

        val parseMicros = measure("parse", reps) { inputs.forEach { parser.parse(it) } } / inputs.size
        val analyseMicros = measure("analyse", reps) { inputs.forEach { parser.analyse(it) } } / inputs.size
        val scanMicros = measure("scan", reps) { inputs.forEach { SpanScanner.scan(it.title) } } / inputs.size
        val foldMicros = measure("fold", reps) { inputs.forEach { Text.fold(it.title) } } / inputs.size
        val tidyMicros = measure("tidy", reps) { inputs.forEach { Text.tidy(it.title) } } / inputs.size
        val versionMicros = measure("version", reps) { inputs.forEach { VersionReader.read(it.title) } } / inputs.size

        val hard = adversarial()
        val hardMicros = measure("hard", reps) { hard.forEach { parser.parse(it) } } / hard.size

        println(
            """
            |parse   ${"%8.2f".format(parseMicros * 1000)} ns/title   ${"%9.0f".format(1_000_000 / parseMicros)} titles/s   n=${inputs.size}
            |analyse ${"%8.2f".format(analyseMicros * 1000)} ns/title
            |scan    ${"%8.2f".format(scanMicros * 1000)} ns/title
            |version ${"%8.2f".format(versionMicros * 1000)} ns/title
            |fold    ${"%8.2f".format(foldMicros * 1000)} ns/title
            |tidy    ${"%8.2f".format(tidyMicros * 1000)} ns/title
            |hard    ${"%8.2f".format(hardMicros * 1000)} ns/title   (n=${hard.size}, worst-case shapes)
            """.trimMargin(),
        )
    }
}
