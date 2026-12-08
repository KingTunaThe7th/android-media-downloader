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
        val head = execute(url, headers, useHead = true)
        if (head.ok || head.statusCode == 0 || head.statusCode == 404 || head.statusCode == 410) {
            return head
        }
        // Plenty of sites (Facebook, several CDNs) answer HEAD with 400/403/405 even though GET
        // works. Ask again with a one-byte range request: same headers, method they accept.
        val ranged = execute(url, headers, useHead = false)
        return if (ranged.ok || ranged.contentType != null) ranged else head
    }

    private fun execute(url: String, headers: Map<String, String>, useHead: Boolean): ProbeResult {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .apply { headers.forEach { (key, value) -> header(key, value) } }
        if (useHead) builder.head() else builder.get().header("Range", "bytes=0-0")

        return try {
            client.newCall(builder.build()).execute().use { response ->
                val contentType = response.header("Content-Type")
                val length = parseContentRangeTotal(response.header("Content-Range"))
                    ?: response.header("Content-Length")?.toLongOrNull()
                ProbeResult(
                    finalUrl = response.request.url.toString(),
                    statusCode = response.code,
                    contentType = contentType,
                    contentLength = length?.takeIf { it > 0L },
                    acceptRanges = response.code == 206 ||
                        response.header("Accept-Ranges")?.contains("bytes", true) == true,
                    ok = response.isSuccessful,
                )
            }
        } catch (_: Exception) {
            ProbeResult.failed(url)
        }
    }

    /** `Content-Range: bytes 0-0/12345678` → 12345678 */
    private fun parseContentRangeTotal(header: String?): Long? =
        header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0L }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/122.0 Mobile Safari/537.36"

        fun defaultClient(cookieJar: okhttp3.CookieJar? = null): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .apply { cookieJar?.let { cookieJar(it) } }
            .build()
    }
}
