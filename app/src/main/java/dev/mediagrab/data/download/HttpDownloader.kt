package dev.mediagrab.data.download

import dev.mediagrab.data.extract.OkHttpProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

sealed interface DownloadOutcome {
    data class Success(
        val bytes: Long,
        val totalBytes: Long?,
        val contentType: String?,
    ) : DownloadOutcome

    data class Failure(val message: String, val retryable: Boolean = true) : DownloadOutcome
}

/**
 * Streams an HTTP(S) response into a file, resuming what is already on disk via a Range
 * request. Partial files are kept on cancellation so "pause" really is resumable.
 */
class HttpDownloader(private val client: OkHttpClient) {

    suspend fun download(
        url: String,
        destination: File,
        headers: Map<String, String> = emptyMap(),
        onProgress: (DownloadProgress) -> Unit = {},
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        val alreadyOnDisk = if (destination.exists()) destination.length() else 0L
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpProbe.USER_AGENT)
            .header("Accept", "*/*")
            .apply { if (alreadyOnDisk > 0L) header("Range", "bytes=$alreadyOnDisk-") }
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .build()

        try {
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 416 -> {
                        destination.delete()
                        return@withContext DownloadOutcome.Failure("Server refused to resume; will start over.")
                    }
                    response.code == 401 || response.code == 403 -> {
                        return@withContext DownloadOutcome.Failure("Access denied (${response.code}).", retryable = false)
                    }
                    !response.isSuccessful -> {
                        return@withContext DownloadOutcome.Failure(
                            "Server responded ${response.code}",
                            retryable = response.code >= 500 || response.code == 429,
                        )
                    }
                }

                val body = response.body ?: return@withContext DownloadOutcome.Failure("Empty response body.")
                val supportResume = response.code == 206
                var existing = if (supportResume && destination.exists()) destination.length() else 0L
                if (!supportResume && destination.exists()) {
                    destination.delete()
                    existing = 0L
                }

                val contentLength = body.contentLength()
                val totalBytes = if (contentLength > 0L) existing + contentLength else null
                destination.parentFile?.mkdirs()

                var written = existing
                val startedAt = System.currentTimeMillis()
                var lastReportAt = 0L

                FileOutputStream(destination, supportResume).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            written += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportAt >= PROGRESS_INTERVAL_MS) {
                                lastReportAt = now
                                onProgress(
                                    DownloadProgress(
                                        bytesDownloaded = written,
                                        totalBytes = totalBytes,
                                        bytesPerSecond = speed(written - existing, now - startedAt),
                                        phase = DownloadStatus.DOWNLOADING,
                                    ),
                                )
                            }
                        }
                        output.flush()
                    }
                }

                if (totalBytes != null && written < totalBytes) {
                    return@withContext DownloadOutcome.Failure(
                        "Connection closed early ($written of $totalBytes bytes).",
                        retryable = true,
                    )
                }

                onProgress(
                    DownloadProgress(
                        bytesDownloaded = written,
                        totalBytes = totalBytes ?: written,
                        bytesPerSecond = 0L,
                        phase = DownloadStatus.DOWNLOADING,
                    ),
                )
                DownloadOutcome.Success(
                    bytes = written,
                    totalBytes = totalBytes,
                    contentType = response.header("Content-Type"),
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            DownloadOutcome.Failure(error.message ?: "Network error", retryable = true)
        }
    }

    private fun speed(bytes: Long, elapsedMs: Long): Long {
        if (elapsedMs <= 0L || bytes <= 0L) return 0L
        return (bytes * 1000L) / elapsedMs
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 300L

        fun buildClient(cookieJar: okhttp3.CookieJar? = null): OkHttpClient = OkHttpProbe.defaultClient(cookieJar)
            .newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }
}
