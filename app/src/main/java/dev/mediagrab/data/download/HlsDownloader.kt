package dev.mediagrab.data.download

import dev.mediagrab.data.extract.M3u8Parser
import dev.mediagrab.data.extract.OkHttpProbe
import dev.mediagrab.util.UrlUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Downloads an HLS stream by concatenating its segments into a single MPEG-TS file.
 * Encrypted (AES-128 / SAMPLE-AES) playlists are rejected with a clear message instead of
 * producing a corrupt file.
 */
class HlsDownloader(private val client: OkHttpClient) {

    suspend fun download(
        playlistUrl: String,
        destination: File,
        headers: Map<String, String> = emptyMap(),
        onProgress: (DownloadProgress) -> Unit = {},
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        try {
            val playlist = fetchText(playlistUrl, headers)
                ?: return@withContext DownloadOutcome.Failure("Couldn't read the stream playlist.")

            if (M3u8Parser.isEncrypted(playlist)) {
                return@withContext DownloadOutcome.Failure(ENCRYPTED_MESSAGE, retryable = false)
            }

            val mediaPlaylistUrl: String
            val mediaPlaylist: String
            if (M3u8Parser.isMasterPlaylist(playlist)) {
                val variants = M3u8Parser.parseMaster(playlist, playlistUrl)
                if (variants.isEmpty()) {
                    return@withContext DownloadOutcome.Failure("The playlist lists no playable variants.")
                }
                mediaPlaylistUrl = variants.first().url
                mediaPlaylist = fetchText(mediaPlaylistUrl, headers)
                    ?: return@withContext DownloadOutcome.Failure("Couldn't read the selected variant.")
            } else {
                mediaPlaylistUrl = playlistUrl
                mediaPlaylist = playlist
            }

            if (M3u8Parser.isEncrypted(mediaPlaylist)) {
                return@withContext DownloadOutcome.Failure(ENCRYPTED_MESSAGE, retryable = false)
            }

            val segments = M3u8Parser.parseSegments(mediaPlaylist, mediaPlaylistUrl)
            if (segments.isEmpty()) {
                return@withContext DownloadOutcome.Failure("The playlist contains no segments.")
            }

            destination.parentFile?.mkdirs()
            if (destination.exists()) destination.delete()

            var written = 0L
            val startedAt = System.currentTimeMillis()
            FileOutputStream(destination, false).use { output ->
                segments.forEachIndexed { index, segmentUrl ->
                    coroutineContext.ensureActive()
                    val request = Request.Builder()
                        .url(segmentUrl)
                        .header("User-Agent", OkHttpProbe.USER_AGENT)
                        .apply { headers.forEach { (key, value) -> header(key, value) } }
                        .build()

                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            return@withContext DownloadOutcome.Failure(
                                "Segment ${index + 1} failed (${response.code}).",
                                retryable = response.code >= 500,
                            )
                        }
                        val body = response.body
                            ?: return@withContext DownloadOutcome.Failure("Segment ${index + 1} was empty.")
                        body.byteStream().use { input ->
                            val buffer = ByteArray(SEGMENT_BUFFER)
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                written += read
                            }
                        }
                    }

                    val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                    onProgress(
                        DownloadProgress(
                            bytesDownloaded = written,
                            totalBytes = null,
                            bytesPerSecond = (written * 1000L) / elapsed,
                            phase = DownloadStatus.DOWNLOADING,
                        ),
                    )
                }
                output.flush()
            }

            DownloadOutcome.Success(bytes = written, totalBytes = written, contentType = "video/mp2t")
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            DownloadOutcome.Failure(error.message ?: "Stream download failed.", retryable = true)
        }
    }

    private fun fetchText(url: String, headers: Map<String, String>): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpProbe.USER_AGENT)
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val SEGMENT_BUFFER = 64 * 1024
        private const val ENCRYPTED_MESSAGE =
            "This stream is encrypted (AES-128). MediaGrab only saves clear streams."

        fun isHls(url: String, mimeType: String?): Boolean =
            UrlUtils.pathExtension(url) == "m3u8" || mimeType?.contains("mpegurl", true) == true
    }
}

