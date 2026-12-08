package dev.mediagrab.ui.downloads

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mediagrab.data.download.DownloadStatus
import dev.mediagrab.data.local.DownloadEntity
import dev.mediagrab.R
import dev.mediagrab.util.Formats

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    modifier: Modifier = Modifier,
) {
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${downloads.size} item${if (downloads.size == 1) "" else "s"}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (downloads.any { it.downloadStatus.isFinished }) {
                TextButton(onClick = viewModel::clearFinished) { Text("Clear finished") }
            }
        }

        if (downloads.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Nothing here yet.\nPaste a link on the Home tab.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(downloads, key = { it.id }) { entity ->
                    DownloadRow(
                        entity = entity,
                        onPause = { viewModel.pause(entity.id) },
                        onResume = { viewModel.resume(entity.id) },
                        onRetry = { viewModel.retry(entity.id) },
                        onCancel = { viewModel.cancel(entity.id) },
                        onDelete = { viewModel.delete(entity.id) },
                    )
                }
            }
        }
    }
}


@Composable
private fun DownloadRow(
    entity: DownloadEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val status = entity.downloadStatus

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entity.fileName.ifBlank { entity.title },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusLabel(entity),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                when (status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED ->
                        IconButton(onClick = onPause) {
                            Icon(painterResource(R.drawable.ic_pause), contentDescription = "Pause")
                        }

                    DownloadStatus.PAUSED ->
                        IconButton(onClick = onResume) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume")
                        }

                    DownloadStatus.FAILED ->
                        IconButton(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = "Retry")
                        }

                    DownloadStatus.COMPLETED ->
                        IconButton(
                            onClick = {
                                val uri = entity.outputUri ?: return@IconButton
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(Uri.parse(uri), entity.mimeType ?: "*/*")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        },
                                    )
                                }
                            },
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "Open")
                        }

                    else -> Unit
                }

                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove from list")
                }
            }

            if (status.isActive || status == DownloadStatus.PAUSED) {
                LinearProgressIndicator(
                    progress = { entity.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = progressLabel(entity),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (status == DownloadStatus.QUEUED || status == DownloadStatus.PAUSED) {
                TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
                    Text("Cancel")
                }
            }
        }
    }
}

private fun statusLabel(entity: DownloadEntity): String {
    val base = when (entity.downloadStatus) {
        DownloadStatus.QUEUED -> "Queued"
        DownloadStatus.DOWNLOADING -> "Downloading"
        DownloadStatus.CONVERTING -> "Converting"
        DownloadStatus.COMPLETED -> "Saved · ${entity.outputPath ?: "MediaStore"}"
        DownloadStatus.FAILED -> "Failed · ${entity.errorMessage ?: "unknown error"}"
        DownloadStatus.CANCELLED -> "Cancelled"
        DownloadStatus.PAUSED -> "Paused"
    }
    return "$base · ${entity.format.label}"
}

private fun progressLabel(entity: DownloadEntity): String {
    val downloaded = Formats.size(entity.downloadedBytes)
    val total = entity.totalBytes.takeIf { it > 0L }?.let { Formats.size(it) }
    return if (total != null) {
        "$downloaded of $total · ${(entity.fraction * 100).toInt()}%"
    } else {
        downloaded
    }
}
