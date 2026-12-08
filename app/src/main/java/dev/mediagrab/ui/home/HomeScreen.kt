package dev.mediagrab.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dev.mediagrab.data.convert.TargetFormat
import dev.mediagrab.R
import dev.mediagrab.util.Formats
import android.content.ClipboardManager

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    onRecordInstead: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = context.getSystemService(ClipboardManager::class.java)

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message -> snackbarHostState.showSnackbar(message) }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Paste a link", style = MaterialTheme.typography.titleMedium)
        Text(
            "Any page with a video, audio file or image — MediaGrab finds the real media URL.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = state.input,
            onValueChange = viewModel::onInputChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Link") },
            placeholder = { Text("https://…") },
            singleLine = true,
            trailingIcon = {
                Row {
                    if (state.input.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onInputChanged("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear")
                        }
                    }
                    IconButton(
                        onClick = {
                            val pasted = clipboard?.primaryClip
                                ?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                            if (!pasted.isNullOrBlank()) viewModel.onInputChanged(pasted.trim())
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_paste), contentDescription = "Paste")
                    }
                }
            },
        )

        Button(
            onClick = viewModel::resolve,
            enabled = !state.isResolving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.isResolving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
                Text("Looking…")
            } else {
                Icon(Icons.Default.Search, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Find media")
            }
        }

        if (state.error != null) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = state.error.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    TextButton(onClick = onRecordInstead) {
                        Text("Record the screen instead")
                    }
                }
            }
        }

        if (state.isResolving) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }


        state.resolution?.let { resolution ->
            ResolutionCard(
                state = state,
                onCandidateSelected = viewModel::selectCandidate,
            )

            if (state.formats.size > 1) {
                FormatSection(
                    state = state,
                    onFormatSelected = viewModel::selectFormat,
                    onToggleAdvanced = viewModel::toggleAdvanced,
                    onSpecChanged = viewModel::updateSpec,
                )
            }

            Button(
                onClick = viewModel::download,
                enabled = state.canDownload,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                if (state.startingDownload) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                }
                Spacer(Modifier.width(8.dp))
                Text("Download as ${state.selectedFormat.label}")
            }

            Text(
                text = "From: ${resolution.finalUrl}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ResolutionCard(
    state: HomeUiState,
    onCandidateSelected: (Int) -> Unit,
) {
    val resolution = state.resolution ?: return
    val candidate = state.candidate

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                resolution.thumbnailUrl?.let { thumb ->
                    AsyncImage(
                        model = thumb,
                        contentDescription = null,
                        modifier = Modifier
                            .size(56.dp)
                            .padding(end = 12.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolution.pageTitle ?: "Found media",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val details = listOfNotNull(
                        candidate?.kind?.name?.lowercase()?.replaceFirstChar { it.uppercase() },
                        Formats.resolution(candidate?.width, candidate?.height),
                        Formats.shortSize(candidate?.sizeBytes).takeIf { it.isNotBlank() },
                        candidate?.mimeType,

                    ).joinToString(" · ")
                    if (details.isNotBlank()) {
                        Text(
                            text = details,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (resolution.candidates.size > 1) {
                CandidateChips(
                    labels = resolution.candidates.map { it.shortLabel },
                    selectedIndex = state.selectedCandidateIndex,
                    onSelected = onCandidateSelected,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidateChips(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            FilterChip(
                selected = index == selectedIndex,
                onClick = { onSelected(index) },
                label = { Text(label, maxLines = 1) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormatSection(
    state: HomeUiState,
    onFormatSelected: (TargetFormat) -> Unit,
    onToggleAdvanced: () -> Unit,
    onSpecChanged: (dev.mediagrab.data.convert.ConvertSpec) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Output format",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onToggleAdvanced) {
                Icon(Icons.Default.MoreVert, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(if (state.showAdvanced) "Hide options" else "More options")
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.formats.forEach { format ->
                val estimate = Formats.size(
                    dev.mediagrab.data.convert.FormatCatalog.estimateBytes(
                        format = format,
                        sourceSizeBytes = state.candidate?.sizeBytes,
                        spec = state.spec,
                    ),
                )
                FilterChip(
                    selected = state.selectedFormat == format,
                    onClick = { onFormatSelected(format) },
                    label = {
                        Text(
                            if (estimate.isBlank() || estimate == "unknown size") format.label
                            else "${format.label} · $estimate",
                            maxLines = 1,
                        )
                    },
                )
            }
        }

        if (state.showAdvanced) {
            AdvancedPanel(state = state, onSpecChanged = onSpecChanged)
        }
    }
}

@Composable
private fun AdvancedPanel(
    state: HomeUiState,
    onSpecChanged: (dev.mediagrab.data.convert.ConvertSpec) -> Unit,
) {
    val spec = state.spec
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("GIF / re-encode options", style = MaterialTheme.typography.labelLarge)
            Text(
                "Frame rate ${spec.fps} fps",
                style = MaterialTheme.typography.labelSmall,
            )
            Slider(
                value = spec.fps.toFloat(),
                onValueChange = { onSpecChanged(spec.copy(fps = it.toInt())) },
                valueRange = 5f..30f,
                steps = 24,
            )
            Text("Width ${spec.width}px", style = MaterialTheme.typography.labelSmall)
            Slider(
                value = spec.width.toFloat(),
                onValueChange = { onSpecChanged(spec.copy(width = (it.toInt() / 20) * 20)) },
                valueRange = 160f..1280f,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Dithering", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                Switch(
                    checked = spec.dither,
                    onCheckedChange = { onSpecChanged(spec.copy(dither = it)) },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Loop GIF", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                Switch(
                    checked = spec.loop,
                    onCheckedChange = { onSpecChanged(spec.copy(loop = it)) },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondsField(
                    label = "Trim from",
                    seconds = spec.trimStartMs / 1000,
                    modifier = Modifier.weight(1f),
                ) { value -> onSpecChanged(spec.copy(trimStartMs = (value ?: 0L) * 1000)) }
                SecondsField(
                    label = "Trim to",
                    seconds = spec.trimEndMs?.div(1000),
                    modifier = Modifier.weight(1f),
                ) { value -> onSpecChanged(spec.copy(trimEndMs = value?.times(1000))) }
            }
        }
    }
}

@Composable
private fun SecondsField(
    label: String,
    seconds: Long?,
    modifier: Modifier = Modifier,
    onChange: (Long?) -> Unit,
) {
    var text by remember(seconds) { mutableStateOf(seconds?.toString() ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw.filter { it.isDigit() }
            onChange(text.toLongOrNull())
        },
        label = { Text(label) },
        singleLine = true,
        modifier = modifier,
    )
}
