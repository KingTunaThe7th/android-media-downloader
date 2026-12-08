package dev.mediagrab.data.extract

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class ProbeResult(
    val finalUrl: String,
    val statusCode: Int,
    val contentType: String?,
    val contentLength: Long?,
    val acceptRanges: Boolean,
    val ok: Boolean,
) {
    companion object {
        fun failed(url: String, code: Int = 0) = ProbeResult(url, code, null, null, false, false)
    }
}

/** Seam so the resolver can be unit-tested without a network. */
interface HttpProbe {
    suspend fun probe(url: String, headers: Map<String, String> = emptyMap()): ProbeResult
}

class OkHttpProbe(private val client: OkHttpClient) : HttpProbe {

    override suspend fun probe(url: String, headers: Map<String, String>): ProbeResult {
        val request = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val contentType = response.header("Content-Type")
                val length = response.header("Content-Length")?.toLongOrNull()
                ProbeResult(
                    finalUrl = response.request.url.toString(),
                    statusCode = response.code,
                    contentType = contentType,
                    contentLength = length?.takeIf { it > 0L },
                    acceptRanges = response.header("Accept-Ranges")?.contains("bytes", true) == true,
                    ok = response.isSuccessful,
                )
            }
        } catch (_: Exception) {
            ProbeResult.failed(url)
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/122.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}
