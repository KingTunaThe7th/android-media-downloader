package dev.mediagrab.debug

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.atomic.AtomicInteger

/**
 * Batches events and POSTs them as NDJSON to the local debug server (`tools/event-server.py`).
 *
 * * never blocks the caller — [emit] only offers to a bounded channel
 * * batches up to [batchSize] events or flushes one second after the first event arrives
 * * drops events on the floor rather than growing memory or retrying when the server is down
 *
 * Give it a `Dispatchers.IO` scope: [kotlinx.coroutines.CoroutineScope.launch]ed posting is
 * synchronous OkHttp work.
 */
class HttpEventSink(
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val endpoint: () -> String?,
    private val token: String? = null,
    private val batchSize: Int = 25,
    private val flushIntervalMs: Long = 1_000L,
    capacity: Int = 512,
) : EventSink {

    private val queue = Channel<String>(capacity, BufferOverflow.DROP_OLDEST)
    private val dropped = AtomicInteger(0)
    private val sent = AtomicInteger(0)

    init {
        scope.launch { drain() }
    }

    override fun emit(event: AppEvent) {
        if (queue.trySend(event.toJson()).isFailure) {
            if (dropped.incrementAndGet() == 1) {
                Log.w(TAG, "event queue full, dropping events")
            }
        }
    }

    private suspend fun drain() {
        val batch = ArrayList<String>(batchSize)
        while (scope.isActive) {
            val first = withTimeoutOrNull(flushIntervalMs) { queue.receive() } ?: continue
            batch.clear()
            batch.add(first)
            while (batch.size < batchSize) {
                val next = queue.tryReceive().getOrNull() ?: break
                batch.add(next)
            }
            post(batch)
        }
    }

    private fun post(batch: List<String>) {
        val base = endpoint()?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return
        val url = if (base.endsWith("/events")) base else "$base/events"
        val payload = batch.joinToString(separator = "\n", postfix = "\n")

        val outcome = runCatching {
            val request = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(NDJSON))
                .apply {
                    token?.takeIf { it.isNotBlank() }?.let { header("X-Debug-Token", it) }
                    header("X-Session", "mediagrab-debug")
                }
                .build()
            client.newCall(request).execute().use { response -> response.isSuccessful to response.code }
        }

        outcome.onSuccess { (ok, code) ->
            if (ok) {
                sent.addAndGet(batch.size)
            } else {
                Log.w(TAG, "event POST rejected ($code) for ${batch.size} event(s)")
            }
        }.onFailure {
            Log.w(TAG, "event POST failed: ${it.message}")
        }
    }

    /** Events successfully delivered so far — handy in tests and the debug screen. */
    val sentCount: Int get() = sent.get()

    companion object {
        private const val TAG = "MediaGrab"
        private val NDJSON = "application/x-ndjson; charset=utf-8".toMediaType()
    }
}
