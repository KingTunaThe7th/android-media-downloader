package dev.mediagrab.debug

import android.util.Log

/** Mirrors every event into logcat under one tag: `adb logcat -s MediaGrab`. */
class LogcatSink(private val tag: String = TAG) : EventSink {

    override fun emit(event: AppEvent) {
        Log.i(tag, event.toJson())
    }

    companion object {
        const val TAG = "MediaGrab"
    }
}
