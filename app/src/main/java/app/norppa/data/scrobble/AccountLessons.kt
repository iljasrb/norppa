package app.norppa.data.scrobble

import app.norppa.data.scrobble.parse.DashHabit
import app.norppa.data.scrobble.parse.Hypothesis
import app.norppa.data.scrobble.parse.ParseResult
import app.norppa.data.scrobble.parse.Text
import app.norppa.data.scrobble.parse.TitleInput

/** One upload and what the listener said it really is. */
internal data class Correction(val upload: TitleInput, val artist: String, val title: String)

/**
 * What the listener's corrections say about the accounts they were made on, so that fixing one upload
 * also fixes the next one written the same way.
 *
 * Nothing is stored: the lessons are read out of the corrections themselves, so taking a correction back
 * takes its lesson along. Corrections of one account that disagree teach nothing.
 */
internal class AccountLessons private constructor(
    private val habits: Map<String, DashHabit>,
    private val names: Map<String, String>,
) {
    /** How this account writes a title with a dash in it. */
    fun habitOf(uploader: String?): DashHabit? = habits[Text.fold(uploader.orEmpty())]

    /** The act behind this account, for an upload that names nobody else. */
    fun nameOf(uploader: String?): String? = names[Text.fold(uploader.orEmpty())]

    companion object {
        val NONE = AccountLessons(emptyMap(), emptyMap())

        fun from(
            corrections: List<Correction>,
            read: (TitleInput) -> List<Pair<Hypothesis, ParseResult>>,
        ): AccountLessons {
            val habits = mutableMapOf<String, MutableList<DashHabit>>()
            val names = mutableMapOf<String, MutableList<String>>()
            corrections.forEach { correction ->
                val account = Text.fold(correction.upload.uploader.orEmpty())
                if (account.isEmpty()) return@forEach
                val readings = read(correction.upload)
                // A lone side is no dash, and has no order to learn.
                val dashed = readings.any { (it, _) -> it.artistSide != null }
                habitIn(correction, readings)?.takeIf { dashed }?.let { habits.getOrPut(account, ::mutableListOf) += it }
                if (namesTheAccount(correction, readings)) names.getOrPut(account, ::mutableListOf) += correction.artist
            }
            return AccountLessons(
                habits.mapNotNull { (account, seen) -> seen.distinct().singleOrNull()?.let { account to it } }.toMap(),
                names.mapNotNull { (account, seen) ->
                    val name = seen.distinctBy(Text::fold).singleOrNull() ?: return@mapNotNull null
                    // "Maker Official" is Maker, which one correction can say. That an account called
                    // something else altogether is Maker takes two, or a channel would become an act.
                    val related = Text.fold(name).split(' ').all { it in account.split(' ') } ||
                        Text.sameLetters(name, account)
                    if (related || seen.size > 1) account to seen.last() else null
                }.toMap(),
            )
        }

        private fun habitIn(correction: Correction, readings: List<Pair<Hypothesis, ParseResult>>): DashHabit? {
            fun same(left: String, right: String) = Text.fold(left).isNotEmpty() && Text.fold(left) == Text.fold(right)
            val acted = readings.firstOrNull { (hypothesis, _) ->
                hypothesis.artistRaw.isNotBlank() && same(Naming.credit(hypothesis.artistRaw), Naming.credit(correction.artist))
            }?.first
            if (acted != null) return acted.habit
            val whole = readings.firstOrNull { (hypothesis, _) -> hypothesis.artistRaw.isBlank() } ?: return null
            return DashHabit.NO_ACT.takeIf { same(whole.second.title, correction.title) }
        }

        private fun namesTheAccount(correction: Correction, readings: List<Pair<Hypothesis, ParseResult>>): Boolean {
            val credited = readings.firstOrNull()?.second?.artist ?: correction.upload.uploader.orEmpty()
            return Text.fold(credited) == Text.fold(correction.upload.uploader.orEmpty()) &&
                correction.artist != credited &&
                readings.none { (it, _) -> Text.fold(it.artistRaw) == Text.fold(correction.artist) }
        }
    }
}
