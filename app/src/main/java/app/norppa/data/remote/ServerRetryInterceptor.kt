package app.norppa.data.remote

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Asks once more when a read is answered by a gateway that could not reach the server behind it.
 *
 * Reads only: a write that failed this way may have landed. Never a 429, which asks for fewer
 * requests, and never `/media/`, whose requests are counted against a daily allowance.
 */
internal class ServerRetryInterceptor(private val delayMs: Long = 400) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (response.code !in GATEWAY_ERRORS || request.method != "GET") return response
        if (request.url.encodedPath.startsWith("/media/")) return response
        response.close()
        Thread.sleep(delayMs)
        if (chain.call().isCanceled()) throw IOException("Canceled")
        return chain.proceed(request)
    }

    private companion object {
        val GATEWAY_ERRORS = setOf(502, 503, 504)
    }
}
