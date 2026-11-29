package app.norppa.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The last handful of searches, newest first.
 *
 * A dozen short strings do not deserve a database or a DataStore dependency, so this is one
 * SharedPreferences key with a `\u0001` separator — a query can contain any character a user can type,
 * and that one cannot.
 */
@Singleton
class SearchHistoryStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("norppa_search", Context.MODE_PRIVATE)

    private val _queries = MutableStateFlow(load())
    val queries: StateFlow<List<String>> = _queries.asStateFlow()

    /** New searches go to the front; repeats are moved, not duplicated. */
    fun record(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        commit(
            listOf(clean) + _queries.value.filterNot { it.equals(clean, ignoreCase = true) },
        )
    }

    fun remove(query: String) = commit(_queries.value.filterNot { it == query })

    fun clear() = commit(emptyList())

    private fun commit(list: List<String>) {
        val kept = list.take(LIMIT)
        _queries.value = kept
        prefs.edit().putString(KEY, kept.joinToString(SEPARATOR)).apply()
    }

    private fun load(): List<String> = prefs.getString(KEY, null)
        ?.split(SEPARATOR)
        ?.filter { it.isNotBlank() }
        ?.take(LIMIT)
        .orEmpty()

    private companion object {
        const val LIMIT = 12
        const val KEY = "recent"
        const val SEPARATOR = "\u0001"
    }
}
