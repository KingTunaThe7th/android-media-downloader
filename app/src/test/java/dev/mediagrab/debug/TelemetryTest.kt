package dev.mediagrab.debug

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class TelemetryTest {

    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun sink(endpoint: String? = server.url("/").toString(), token: String? = null) = HttpEventSink(
        client = OkHttpClient(),
        scope = scope,
        endpoint = { endpoint },
        token = token,
        flushIntervalMs = 60,
    )

    @Test
    fun `posts a batch of ndjson events`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(202))
        server.enqueue(MockResponse().setResponseCode(202))
        val telemetry = Telemetry(listOf(sink()), sessionId = "sess01")

        telemetry.log("app_start", "version" to "1.0.0")
        telemetry.log("resolve_ok", "durationMs" to 1240L, "candidates" to 3)

        // Batching is timing dependent: drain whatever POSTs arrive until both events show up.
        val lines = mutableListOf<String>()
        var firstRequest: okhttp3.mockwebserver.RecordedRequest? = null
        val deadline = System.currentTimeMillis() + 5_000
        while (lines.size < 2 && System.currentTimeMillis() < deadline) {
            val request = server.takeRequest(1, TimeUnit.SECONDS) ?: continue
            if (firstRequest == null) firstRequest = request
            lines += request.body.readUtf8().trim().lines().filter { it.isNotBlank() }
        }

        assertEquals("expected both events, got $lines", 2, lines.size)
        assertTrue(lines[0].contains("\"event\":\"app_start\""))
        assertTrue(lines[1].contains("\"session\":\"sess01\""))
        assertTrue(lines[1].contains("\"candidates\":3"))

        assertEquals("POST", firstRequest!!.method)
        assertEquals("/events", firstRequest.path)
        assertTrue(firstRequest.getHeader("Content-Type")!!.startsWith("application/x-ndjson"))
    }

    @Test
    fun `sends the debug token when configured`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(202))
        val telemetry = Telemetry(listOf(sink(token = "hunter2")))

        telemetry.log("test_event")

        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("hunter2", request.getHeader("X-Debug-Token"))
    }

    @Test
    fun `a failing server never throws and never blocks logging`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        val telemetry = Telemetry(listOf(sink()))

        telemetry.log("first")
        server.takeRequest(5, TimeUnit.SECONDS)

        server.enqueue(MockResponse().setResponseCode(202))
        telemetry.log("second")
        val second = server.takeRequest(5, TimeUnit.SECONDS)

        assertTrue("logging continued after a failure", second != null)
        assertTrue(second!!.body.readUtf8().contains("\"event\":\"second\""))
    }

    @Test
    fun `no endpoint means no network traffic`() = runBlocking {
        val telemetry = Telemetry(listOf(sink(endpoint = null)))

        telemetry.log("dropped_event")
        delay(300)

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `disabled telemetry is inert`() {
        val telemetry = Telemetry.disabled()
        assertFalse(telemetry.isEnabled)
        telemetry.log("ignored", "field" to 1)
        telemetry.flush()
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `fan out to several sinks shares one event and session`() {
        val first = RecordingSink()
        val second = RecordingSink()
        val clock = 1700000000000L
        val telemetry = Telemetry(listOf(first, second), sessionId = "sess02", clock = { clock })

        telemetry.log("format_selected", "format" to "gif")

        assertEquals(1, first.events.size)
        assertEquals(1, second.events.size)
        val event = first.events.single()
        assertEquals("format_selected", event.name)
        assertEquals("sess02", event.sessionId)
        assertEquals(clock, event.timestamp)
        assertEquals("gif", event.fields["format"])
    }

    @Test
    fun `a throwing sink does not break the others`() {
        val recording = RecordingSink()
        val telemetry = Telemetry(listOf(ThrowingSink(), recording))

        telemetry.log("survives")

        assertEquals(1, recording.events.size)
    }

    private class RecordingSink : EventSink {
        val events = mutableListOf<AppEvent>()
        override fun emit(event: AppEvent) {
            events += event
        }
    }

    private class ThrowingSink : EventSink {
        override fun emit(event: AppEvent) = throw IllegalStateException("boom")
    }
}
