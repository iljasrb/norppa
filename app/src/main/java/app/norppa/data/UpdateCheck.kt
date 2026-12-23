package app.norppa.data

import app.norppa.BuildConfig
import app.norppa.data.remote.attempt
import app.norppa.data.remote.await
import app.norppa.di.PlainClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class Release(val tag_name: String = "", val html_url: String = "") {
    val version: String get() = tag_name.trimStart('v', 'V')
}

/** Compares "0.10.1" with "0.9" number by number; whatever follows the numbers does not count. */
fun isNewer(version: String, than: String): Boolean {
    fun numbers(text: String) = text.trimStart('v', 'V').takeWhile { it.isDigit() || it == '.' }
        .split('.').map { it.toIntOrNull() ?: 0 }
    val a = numbers(version)
    val b = numbers(than)
    return (0 until maxOf(a.size, b.size)).map { (a.getOrElse(it) { 0 }).compareTo(b.getOrElse(it) { 0 }) }
        .firstOrNull { it != 0 }?.let { it > 0 } ?: false
}

/** Asks GitHub whether there is a newer norppa. Only ever says so; it downloads and installs nothing. */
@Singleton
class UpdateCheck @Inject constructor(
    @PlainClient private val client: OkHttpClient,
    private val json: Json,
) {
    private val _newer = MutableStateFlow<Release?>(null)
    val newer: StateFlow<Release?> = _newer.asStateFlow()
    private var askedAt = 0L

    suspend fun ask() {
        val now = System.currentTimeMillis()
        if (now - askedAt < AGAIN_AFTER_MS) return
        askedAt = now
        val latest = withContext(Dispatchers.IO) {
            attempt {
                client.newCall(Request.Builder().url(LATEST).header("Accept", "application/vnd.github+json").build())
                    .await().use { answer -> if (answer.isSuccessful) answer.body?.string() else null }
                    ?.let { json.decodeFromString<Release>(it) }
            }
        } ?: return
        _newer.value = latest.takeIf { it.html_url.startsWith("https://github.com/") && isNewer(it.version, BuildConfig.VERSION_NAME) }
    }

    private companion object {
        const val LATEST = "https://api.github.com/repos/iljasrb/norppa/releases/latest"
        const val AGAIN_AFTER_MS = 6 * 60 * 60_000L
    }
}
