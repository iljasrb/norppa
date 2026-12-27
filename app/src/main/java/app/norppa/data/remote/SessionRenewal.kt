package app.norppa.data.remote

import app.norppa.di.PlainClient
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** Never forward renewal credentials or a stale cookie to an API endpoint. */
internal fun apiCookies(raw: String?, token: String): String? = raw?.split(';')?.map { it.trim() }
    ?.filter { it.contains('=') && it.substringBefore('=') !in setOf("oauth_token", "oauth_refresh_token") }
    ?.plus("oauth_token=$token")?.joinToString("; ")

internal fun cookieValue(raw: String?, name: String) = raw?.split(';')?.map { it.trim() }
    ?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.takeIf { it.isNotBlank() && it != "null" }

// A routing hint only. The account identity always comes from a TLS-protected /me response.
private fun tokenHint(token: String, field: String): String? = attempt {
    val payload = token.split('.').getOrNull(1) ?: return@attempt null
    val claims = Json.parseToJsonElement(Base64.getUrlDecoder().decode(payload).decodeToString()).jsonObject
    claims[field]?.jsonPrimitive?.content
}

internal fun tokenClientId(token: String): String? = tokenHint(token, "client_id")
    ?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{8,128}")) }

internal fun dueSoon(token: String, nowSeconds: Long): Boolean {
    val expiry = tokenHint(token, "exp")?.toLongOrNull() ?: return false
    return expiry in nowSeconds..nowSeconds + 360
}

internal enum class Identity { MATCH, REJECTED, DIFFERENT, UNKNOWN }
internal sealed interface Grant {
    @Serializable
    class Rotated(val access: String, val refresh: String?) : Grant
    object Invalid : Grant
    object Unavailable : Grant
}

internal fun identity(code: Int, body: String, owner: Long): Identity {
    if (code == 401) return Identity.REJECTED
    if (code !in 200..299) return Identity.UNKNOWN
    val id = attempt { Json.parseToJsonElement(body).jsonObject["id"]?.jsonPrimitive?.content?.toLongOrNull() }
    return when {
        id == null || id <= 0 -> Identity.UNKNOWN
        id == owner -> Identity.MATCH
        else -> Identity.DIFFERENT
    }
}

internal fun parseGrant(code: Int, body: String): Grant {
    val response = attempt { Json.parseToJsonElement(body).jsonObject } ?: return Grant.Unavailable
    fun field(name: String) = attempt { response[name]?.jsonPrimitive?.content }
        ?.takeIf { it.isNotBlank() && it != "null" && it.all { c -> c in '!'..'~' && c != ';' } }
    if (code == 400 && field("error") == "invalid_grant") return Grant.Invalid
    if (code !in 200..299) return Grant.Unavailable
    val access = field("access_token")?.takeIf { it.length > 20 } ?: return Grant.Unavailable
    return Grant.Rotated(access, field("refresh_token"))
}

/** Separate transport avoids interceptor recursion, credential logging, redirects
 * and transparent retries of a single-use token. */
@Singleton
class SessionRenewal @Inject constructor(@PlainClient base: OkHttpClient) {
    private val http = base.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(5, TimeUnit.SECONDS).build()
    private val agent by lazy { androidWebUserAgent() }

    internal suspend fun verify(owner: Long, token: String, clientId: String): Identity = withContext(Dispatchers.IO) {
        attempt {
            val url = okhttp3.HttpUrl.Builder().scheme("https").host("api-v2.soundcloud.com")
                .addPathSegment("me").addQueryParameter("client_id", clientId).build()
            val request = Request.Builder().url(url).header("Authorization", "OAuth $token")
                .header("User-Agent", agent).header("Accept", "application/json").build()
            http.newCall(request).execute().use { identity(it.code, it.body?.string().orEmpty(), owner) }
        } ?: Identity.UNKNOWN
    }

    internal suspend fun rotate(refresh: String, clientId: String): Grant = withContext(Dispatchers.IO) {
        attempt {
            val form = FormBody.Builder().add("grant_type", "refresh_token")
                .add("client_id", clientId).add("refresh_token", refresh).build()
            val request = Request.Builder().url("https://secure.soundcloud.com/oauth/token")
                .header("User-Agent", agent).post(object : okhttp3.RequestBody() {
                    override fun contentType() = form.contentType()
                    override fun contentLength() = form.contentLength()
                    override fun isOneShot() = true
                    override fun writeTo(sink: okio.BufferedSink) = form.writeTo(sink)
                }).build()
            http.newCall(request).execute().use { parseGrant(it.code, it.body?.string().orEmpty()) }
        } ?: Grant.Unavailable
    }
}
