package dev.mediagrab

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mediagrab.overlay.ScreenRecordService
import dev.mediagrab.ui.MediaGrabRoot
import dev.mediagrab.ui.theme.MediaGrabTheme

class MainActivity : ComponentActivity() {

    private var incomingUrl by mutableStateOf<String?>(null)
    private var captureRequested by mutableStateOf(false)

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        val granted = result.resultCode == RESULT_OK && data != null
        container().telemetry.log("projection_consent", "granted" to granted)
        if (granted) {
            ScreenRecordService.start(this, result.resultCode, data!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container().notifications.ensureChannels()
        handleIntent(intent)

        setContent {
            MediaGrabTheme {
                MediaGrabRoot(
                    container = container(),
                    incomingUrl = incomingUrl,
                    captureRequested = captureRequested,
                    onUrlConsumed = { incomingUrl = null },
                    onCaptureConsumed = { captureRequested = false },
                    onRequestScreenCapture = ::requestScreenCapture,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun container(): AppContainer = (application as MediaGrabApp).container

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                incomingUrl = intent.getStringExtra(Intent.EXTRA_TEXT)
            }
            Intent.ACTION_VIEW -> {
                incomingUrl = intent.dataString
            }
        }
        intent.getStringExtra(EXTRA_MEDIA_URL)?.let { incomingUrl = it }
        if (intent.getBooleanExtra(EXTRA_START_CAPTURE, false)) {
            captureRequested = true
        }
        container().telemetry.log(
            "intent_received",
            "action" to (intent.action ?: "explicit").substringAfterLast('.'),
            "hasUrl" to (incomingUrl != null),
            "capture" to captureRequested,
        )
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return
        runCatching { projectionLauncher.launch(manager.createScreenCaptureIntent()) }
    }

    companion object {
        const val EXTRA_MEDIA_URL = "dev.mediagrab.extra.MEDIA_URL"
        const val EXTRA_MEDIA_TITLE = "dev.mediagrab.extra.MEDIA_TITLE"
        const val EXTRA_START_CAPTURE = "dev.mediagrab.extra.START_CAPTURE"
    }
}
