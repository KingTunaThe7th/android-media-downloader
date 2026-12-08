package dev.mediagrab.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mediagrab.BuildConfig
import dev.mediagrab.overlay.OverlayController

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    overlayController: OverlayController,
    modifier: Modifier = Modifier,
    onSendTestEvent: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var overlayGranted by remember { mutableStateOf(overlayController.canDrawOverlays()) }
    var notificationAccess by remember { mutableStateOf(overlayController.hasNotificationAccess()) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSection("Downloads") {
            SwitchRow(
                title = "Wi-Fi only",
                subtitle = "Queue downloads until an unmetered network is available",
                checked = settings.wifiOnly,
                onCheckedChange = viewModel::setWifiOnly,
            )
            HorizontalDivider()
            SwitchRow(
                title = "Remember my format",
                subtitle = "Preselect the format you used last time",
                checked = settings.rememberFormatPerKind,
                onCheckedChange = viewModel::setRememberFormat,
            )
        }

        SettingsSection("Animated GIF defaults") {
            Text("Frame rate: ${settings.gifFps} fps", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = settings.gifFps.toFloat(),
                onValueChange = { viewModel.setGifFps(it.toInt()) },
                valueRange = 5f..30f,
                steps = 24,
            )
            Text("Width: ${settings.gifWidth}px", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = settings.gifWidth.toFloat(),
                onValueChange = { viewModel.setGifWidth((it.toInt() / 20) * 20) },
                valueRange = 160f..1280f,
            )
            SwitchRow(
                title = "Dithering",
                subtitle = "Smoother gradients, slightly larger files",
                checked = settings.gifDither,
                onCheckedChange = viewModel::setGifDither,
            )
        }


        SettingsSection("Floating bubble") {
            SwitchRow(
                title = "Show bubble over other apps",
                subtitle = "Needs the \"display over other apps\" permission",
                checked = settings.overlayCrossApp,
                onCheckedChange = { enabled ->
                    if (enabled && !overlayController.canDrawOverlays()) {
                        runCatching {
                            context.startActivity(overlayController.requestOverlayPermissionIntent())
                        }
                    } else {
                        overlayGranted = overlayController.canDrawOverlays()
                        viewModel.setOverlayCrossApp(enabled)
                        overlayController.setCrossAppOverlayEnabled(enabled)
                    }
                },
            )
            if (!overlayGranted) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(overlayController.requestOverlayPermissionIntent())
                        }
                        overlayGranted = overlayController.canDrawOverlays()
                    },
                ) { Text("Grant overlay permission") }
            }
            HorizontalDivider()
            SwitchRow(
                title = "Read now-playing info",
                subtitle = if (notificationAccess) {
                    "Notification access granted — the bubble can show what other apps play"
                } else {
                    "Requires notification access (Settings › Special access)"
                },
                checked = notificationAccess,
                onCheckedChange = {
                    runCatching {
                        context.startActivity(overlayController.requestNotificationAccessIntent())
                    }
                    notificationAccess = overlayController.hasNotificationAccess()
                },
            )
        }

        SettingsSection("Site logins (cookies.txt)") {
            Text(
                "Instagram, private Facebook videos and Reddit only serve their files to a " +
                    "signed-in session. Export cookies in Netscape format and paste them here — " +
                    "they stay on this device and are only sent to those sites.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            var cookieText by remember(settings.cookiesTxt) { mutableStateOf(settings.cookiesTxt) }
            OutlinedTextField(
                value = cookieText,
                onValueChange = { cookieText = it },
                label = { Text("cookies.txt contents") },
                placeholder = { Text("instagram.com   TRUE   /   TRUE   0   sessionid   abc123") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { viewModel.setCookiesTxt(cookieText) }) { Text("Save") }
                OutlinedButton(
                    onClick = {
                        cookieText = ""
                        viewModel.setCookiesTxt("")
                    },
                ) { Text("Clear") }
            }
            Text(
                text = if (settings.cookiesTxt.isBlank()) {
                    "No cookies saved"
                } else {
                    "Saved · ${settings.cookiesTxt.lineSequence().count { it.contains('\t') }} cookie lines"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsSection("Screen recording") {
            Text(
                "If a player blocks extraction, the bubble's Record button asks for capture " +
                    "consent and saves an MP4 of the screen instead.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "DRM-protected video records as a black rectangle — that is the DRM, not a bug.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (BuildConfig.DEBUG) {
            SettingsSection("Developer · event log") {
                val effectiveUrl = settings.debugLogUrl.ifBlank { BuildConfig.DEBUG_LOG_URL }
                Text(
                    text = if (settings.debugLogging) {
                        "Posting to $effectiveUrl"
                    } else {
                        "Event posting disabled (logcat only)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                var urlText by remember(settings.debugLogUrl) {
                    mutableStateOf(settings.debugLogUrl.ifBlank { BuildConfig.DEBUG_LOG_URL })
                }
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("Server URL") },
                    placeholder = { Text("http://192.168.18.81:8787") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.setDebugLogUrl(urlText.trim()) }) { Text("Save") }
                    OutlinedButton(onClick = onSendTestEvent) { Text("Send test event") }
                }

                SwitchRow(
                    title = "Send events",
                    subtitle = "Every event is also mirrored to logcat: adb logcat -s MediaGrab",
                    checked = settings.debugLogging,
                    onCheckedChange = viewModel::setDebugLogging,
                )
            }
        }

        SettingsSection("About") {
            Text("MediaGrab ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (BuildConfig.FFMPEG_ENABLED) {
                    "Build: FFmpeg enabled (MP3, WebM targets available)"
                } else {
                    "Build: platform codecs only (MP4, M4A, WAV, GIF, images)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
