package dev.mediagrab.data.download

import dev.mediagrab.data.extract.OkHttpProbe
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class HttpDownloaderTest {

    private lateinit var server: MockWebServer
    private lateinit var downloader: HttpDownloader
    private lateinit var target: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        downloader = HttpDownloader(OkHttpProbe.defaultClient())
        target = File.createTempFile("mediagrab-test", ".bin")
        target.delete()
    }

    @After
    fun tearDown() {
        server.shutdown()
        target.delete()
    }

    @Test
    fun `downloads a full body and reports progress`() = runBlocking {
        val payload = "0123456789".repeat(100)
        server.enqueue(MockResponse().setResponseCode(200).setBody(payload))

        val progress = mutableListOf<DownloadProgress>()
        val outcome = downloader.download(server.url("/file.mp4").toString(), target) {
            progress.add(it)
        }

        assertTrue(outcome is DownloadOutcome.Success)
        outcome as DownloadOutcome.Success
        assertEquals(payload.length.toLong(), outcome.bytes)
        assertEquals(payload, target.readText())
        assertTrue(progress.isNotEmpty())
        assertEquals(DownloadStatus.DOWNLOADING, progress.last().phase)
    }

    @Test
    fun `resumes from a partial file using a range request`() = runBlocking {
        val payload = "abcdefghij"
        target.writeText(payload.take(4))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setBody(payload.drop(4)),
        )

        val outcome = downloader.download(server.url("/file.mp4").toString(), target)

        val request = server.takeRequest()
        assertEquals("bytes=4-", request.getHeader("Range"))
        assertTrue(outcome is DownloadOutcome.Success)
        assertEquals(payload, target.readText())
    }

    @Test
    fun `restarts when the server ignores the range header`() = runBlocking {
        val payload = "fresh-content"
        target.writeText("stale")
        server.enqueue(MockResponse().setResponseCode(200).setBody(payload))

        val outcome = downloader.download(server.url("/file.mp4").toString(), target)

        assertTrue(outcome is DownloadOutcome.Success)
        assertEquals(payload, target.readText())
    }

    @Test
    fun `follows redirects`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final.mp4"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("final-bytes"))

        val outcome = downloader.download(server.url("/start.mp4").toString(), target)

        assertTrue(outcome is DownloadOutcome.Success)
        assertEquals("final-bytes", target.readText())
    }

    @Test
    fun `server errors surface as retryable failures`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))

        val outcome = downloader.download(server.url("/file.mp4").toString(), target)

        assertTrue(outcome is DownloadOutcome.Failure)
        outcome as DownloadOutcome.Failure
        assertTrue(outcome.retryable)
        assertTrue(outcome.message.contains("500"))
    }

    @Test
    fun `forbidden is not retryable`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))

        val outcome = downloader.download(server.url("/file.mp4").toString(), target)

        assertTrue(outcome is DownloadOutcome.Failure)
        assertTrue(!(outcome as DownloadOutcome.Failure).retryable)
    }

    @Test
    fun `sends user supplied headers`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        downloader.download(
            url = server.url("/file.mp4").toString(),
            destination = target,
            headers = mapOf("Referer" to "https://site.test/watch"),
        )

        val request = server.takeRequest()
        assertEquals("https://site.test/watch", request.getHeader("Referer"))
        assertTrue(request.getHeader("User-Agent")!!.contains("Mozilla"))
    }
}
