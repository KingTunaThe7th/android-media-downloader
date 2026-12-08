package dev.mediagrab.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.mediagrab.AppContainer
import dev.mediagrab.overlay.NowPlayingHolder
import dev.mediagrab.ui.downloads.DownloadsScreen
import dev.mediagrab.ui.downloads.DownloadsViewModel
import dev.mediagrab.ui.home.HomeScreen
import dev.mediagrab.ui.home.HomeViewModel
import dev.mediagrab.ui.settings.SettingsScreen
import dev.mediagrab.ui.settings.SettingsViewModel
import kotlinx.coroutines.launch

private enum class Tab(val label: String) { HOME("Home"), DOWNLOADS("Downloads"), SETTINGS("Settings") }

@Composable
fun MediaGrabRoot(
    container: AppContainer,
    incomingUrl: String?,
    captureRequested: Boolean,
    onUrlConsumed: () -> Unit,
    onCaptureConsumed: () -> Unit,
    onRequestScreenCapture: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val context = LocalContext.current

    val homeViewModel: HomeViewModel = viewModel(
        factory = simpleViewModelFactory {
            HomeViewModel(
                resolver = container.mediaResolver,
                repository = container.downloadRepository,
                settingsRepository = container.settingsRepository,
                telemetry = container.telemetry,
            )
        },
    )
    val downloadsViewModel: DownloadsViewModel = viewModel(
        factory = simpleViewModelFactory { DownloadsViewModel(container.downloadRepository) },
    )
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = simpleViewModelFactory { SettingsViewModel(container.settingsRepository) },
    )

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        container.telemetry.log("permission_result", "permission" to "post_notifications", "granted" to granted)
    }
    val legacyStoragePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        container.telemetry.log("permission_result", "permission" to "write_external_storage", "granted" to granted)
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            // Only legacy devices need this; API 29+ writes through MediaStore.
            legacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(incomingUrl) {
        val url = incomingUrl ?: return@LaunchedEffect
        tab = Tab.HOME
        homeViewModel.submitIncomingLink(url)
        onUrlConsumed()
    }

    LaunchedEffect(captureRequested) {
        if (captureRequested) {
            onRequestScreenCapture()
            onCaptureConsumed()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                NowPlayingStrip(
                    onUse = { url ->
                        tab = Tab.HOME
                        homeViewModel.submitIncomingLink(url)
                    },
                )
                NavigationBar {
                    Tab.entries.forEach { entry ->
                        NavigationBarItem(
                            selected = tab == entry,
                            onClick = { tab = entry },
                            icon = {
                                Icon(
                                    imageVector = when (entry) {
                                        Tab.HOME -> Icons.Default.Home
                                        Tab.DOWNLOADS -> Icons.AutoMirrored.Filled.List
                                        Tab.SETTINGS -> Icons.Default.Settings
                                    },
                                    contentDescription = entry.label,
                                )
                            },
                            label = { Text(entry.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (tab) {
                Tab.HOME -> HomeScreen(
                    viewModel = homeViewModel,
                    snackbarHostState = snackbarHostState,
                    onRecordInstead = onRequestScreenCapture,
                )
                Tab.DOWNLOADS -> DownloadsScreen(viewModel = downloadsViewModel)
                Tab.SETTINGS -> SettingsScreen(
                    viewModel = settingsViewModel,
                    overlayController = container.overlayController,
                    onSendTestEvent = {
                        container.telemetry.log("test_event", "source" to "settings")
                        uiScope.launch {
                            snackbarHostState.showSnackbar(
                                "Test event queued — check the server console or logcat",
                            )
                        }
                    },
                )
            }
        }
    }

}
@Composable
private fun NowPlayingStrip(onUse: (String) -> Unit) {
    val current by NowPlayingHolder.state.collectAsStateWithLifecycle()
    val media = current ?: return

    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
                media.subtitle?.let { subtitle ->
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            media.mediaUrl?.let { url ->
                TextButton(onClick = { onUse(url) }) { Text("Use") }
            }
        }
    }
}

