package dev.mediagrab.debug

/** One telemetry record. Flat by design so it serialises to a single NDJSON line. */
data class AppEvent(
    val name: String,
    val timestamp: Long,
    val sessionId: String,
    val fields: Map<String, Any?> = emptyMap(),
) {
    fun toJson(): String = Json.obj(
        LinkedHashMap<String, Any?>(fields.size + 3).apply {
            put("event", name)
            put("ts", timestamp)
            put("session", sessionId)
            putAll(fields)
        },
    )
}
