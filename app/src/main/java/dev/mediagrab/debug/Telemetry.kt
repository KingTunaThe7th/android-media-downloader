package dev.mediagrab.debug

import kotlin.random.Random

/** Where events go. Implementations must never throw — telemetry never breaks the app. */
interface EventSink {
    fun emit(event: AppEvent)
    fun flush() = Unit
}

/**
 * Fan-out logger for "what is the user doing" events.
 *
 * A single shared instance lives in `AppContainer`. Release builds get [disabled], so call sites
 * never need to check `BuildConfig.DEBUG` and nothing opens a socket.
 */
class Telemetry(
    private val sinks: List<EventSink> = emptyList(),
    val sessionId: String = newSessionId(),
    private val clock: () -> Long = System::currentTimeMillis,
) {

    val isEnabled: Boolean get() = sinks.isNotEmpty()

    fun log(name: String, vararg fields: Pair<String, Any?>) {
        log(name, fields.toMap(LinkedHashMap(fields.size)))
    }

    fun log(name: String, fields: Map<String, Any?>) {
        if (sinks.isEmpty()) return
        val event = AppEvent(
            name = name,
            timestamp = clock(),
            sessionId = sessionId,
            fields = fields,
        )
        for (sink in sinks) {
            runCatching { sink.emit(event) }
        }
    }

    fun flush() {
        for (sink in sinks) runCatching { sink.flush() }
    }

    companion object {
        private val NOOP = Telemetry(emptyList(), sessionId = "disabled")

        fun disabled(): Telemetry = NOOP

        private fun newSessionId(): String =
            Random.nextLong().toULong().toString(16).padStart(16, '0').takeLast(6)
    }
}
