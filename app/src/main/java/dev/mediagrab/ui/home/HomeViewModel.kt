package dev.mediagrab.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mediagrab.data.convert.ConvertSpec
import dev.mediagrab.data.convert.FormatCatalog
import dev.mediagrab.data.convert.TargetFormat
import dev.mediagrab.data.download.DownloadRequest
import dev.mediagrab.data.download.DownloadRepository
import dev.mediagrab.data.extract.MediaResolver
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaResolution
import dev.mediagrab.data.model.ResolveOutcome
import dev.mediagrab.data.prefs.SettingsRepository
import dev.mediagrab.debug.Redactor
import dev.mediagrab.debug.Telemetry
import dev.mediagrab.overlay.NowPlayingHolder
import dev.mediagrab.overlay.NowPlayingMedia
import dev.mediagrab.util.UrlUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val input: String = "",
    val isResolving: Boolean = false,
    val resolution: MediaResolution? = null,
    val selectedCandidateIndex: Int = 0,
    val error: String? = null,
    val formats: List<TargetFormat> = emptyList(),
    val selectedFormat: TargetFormat = TargetFormat.ORIGINAL,
    val spec: ConvertSpec = ConvertSpec(),
    val showAdvanced: Boolean = false,
    val startingDownload: Boolean = false,
) {
    val candidate: MediaCandidate? get() = resolution?.candidates?.getOrNull(selectedCandidateIndex)
    val canDownload: Boolean
        get() = resolution != null && candidate != null && !isResolving && !startingDownload
}

class HomeViewModel(
    private val resolver: MediaResolver,
    private val repository: DownloadRepository,
    private val settingsRepository: SettingsRepository,
    private val telemetry: Telemetry = Telemetry.disabled(),
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var resolveJob: Job? = null

    init {
        viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            _state.update {
                it.copy(
                    spec = it.spec.copy(
                        fps = settings.gifFps,
                        width = settings.gifWidth,
                        dither = settings.gifDither,
                    ),
                )
            }
        }
    }

    fun onInputChanged(value: String) {
        _state.update { it.copy(input = value, error = null) }
    }

    fun submitIncomingLink(link: String) {
        if (link.isBlank()) return
        _state.update { it.copy(input = link.trim()) }
        resolve()
    }

    fun resolve() {
        val raw = _state.value.input
        if (raw.isBlank()) {
            _state.update { it.copy(error = "Paste a link first.") }
            return
        }
        resolveJob?.cancel()
        _state.update {
            it.copy(isResolving = true, error = null, resolution = null, startingDownload = false)
        }

        val startedAt = System.currentTimeMillis()
        telemetry.log("resolve_started", "host" to Redactor.host(raw))

        resolveJob = viewModelScope.launch {
            when (val outcome = resolver.resolve(raw)) {
                is ResolveOutcome.Failed -> {
                    telemetry.log(
                        "resolve_failed",
                        "host" to Redactor.host(raw),
                        "message" to Redactor.message(outcome.message),
                        "durationMs" to (System.currentTimeMillis() - startedAt),
                    )
                    _state.update {
                        it.copy(isResolving = false, error = outcome.message)
                    }
                }

                is ResolveOutcome.Found -> {
                    val resolution = outcome.resolution
                    val kind = resolution.bestKind
                    val formats = FormatCatalog.formatsFor(kind)
                    val settings = settingsRepository.settings.first()
                    val remembered = settings.defaultFormatId
                        ?.takeIf { settings.rememberFormatPerKind }
                        ?.let { id -> formats.firstOrNull { it.id == id } }
                    telemetry.log(
                        "resolve_ok",
                        "host" to Redactor.host(resolution.finalUrl),
                        "durationMs" to (System.currentTimeMillis() - startedAt),
                        "candidates" to resolution.candidates.size,
                        "kind" to kind.name.lowercase(),
                        "direct" to resolution.direct,
                        "url" to Redactor.url(resolution.candidates.firstOrNull()?.url),
                    )
                    _state.update {
                        it.copy(
                            isResolving = false,
                            resolution = resolution,
                            selectedCandidateIndex = 0,
                            formats = formats,
                            selectedFormat = remembered ?: FormatCatalog.defaultFormatFor(kind),
                            error = null,
                        )
                    }
                    NowPlayingHolder.set(
                        NowPlayingMedia(
                            title = resolution.pageTitle ?: "Found media",
                            subtitle = resolution.candidates.firstOrNull()?.shortLabel,
                            mediaUrl = resolution.candidates.firstOrNull()?.url,
                            thumbnailUrl = resolution.thumbnailUrl,
                        ),
                    )
                }
            }
        }
    }


    fun selectCandidate(index: Int) {
        val resolution = _state.value.resolution ?: return
        if (index !in resolution.candidates.indices) return
        val candidate = resolution.candidates[index]
        val formats = FormatCatalog.formatsFor(candidate.kind)
        _state.update { current ->
            current.copy(
                selectedCandidateIndex = index,
                formats = formats,
                selectedFormat = if (current.selectedFormat in formats) {
                    current.selectedFormat
                } else {
                    FormatCatalog.defaultFormatFor(candidate.kind)
                },
            )
        }
    }

    fun selectFormat(format: TargetFormat) {
        _state.update { it.copy(selectedFormat = format) }
        telemetry.log("format_selected", "format" to format.id)
        viewModelScope.launch {
            if (settingsRepository.settings.first().rememberFormatPerKind) {
                settingsRepository.setDefaultFormat(format.id)
            }
        }
    }

    fun toggleAdvanced() {
        _state.update { it.copy(showAdvanced = !it.showAdvanced) }
    }

    fun updateSpec(spec: ConvertSpec) {
        _state.update { it.copy(spec = spec.normalized()) }
    }

    fun download() {
        val current = _state.value
        val resolution = current.resolution ?: return
        val candidate = current.candidate ?: return

        _state.update { it.copy(startingDownload = true) }
        viewModelScope.launch {
            val title = suggestedTitle(resolution, candidate)
            val request = DownloadRequest(
                sourceUrl = resolution.sourceUrl,
                mediaUrl = candidate.url,
                pageUrl = resolution.finalUrl.takeIf { !resolution.direct },
                title = title,
                mimeType = candidate.mimeType,
                sizeBytes = candidate.sizeBytes,
                thumbnailUrl = resolution.thumbnailUrl,
                format = current.selectedFormat,
                spec = current.spec,
                // Hotlink-protected hosts (/get_file/ style) require the page as Referer, and
                // gated CDNs (Facebook, Instagram) require the user agent that found the link.
                headers = candidate.headers + if (resolution.direct || "Referer" in candidate.headers) {
                    emptyMap()
                } else {
                    mapOf("Referer" to resolution.finalUrl)
                },
                audioUrl = candidate.audioUrl,
            )
            repository.enqueue(request)
            _state.update { it.copy(startingDownload = false) }
            telemetry.log(
                "download_enqueued",
                "format" to current.selectedFormat.id,
                "kind" to candidate.kind.name.lowercase(),
                "host" to Redactor.host(candidate.url),
                "mime" to candidate.mimeType,
                "sizeBytes" to candidate.sizeBytes,
                "fps" to current.spec.fps,
                "width" to current.spec.width,
                "trimStartMs" to current.spec.trimStartMs,
                "trimEndMs" to current.spec.trimEndMs,
            )
            _messages.emit("Queued \"$title\" as ${current.selectedFormat.label}")
        }
    }

    private fun suggestedTitle(resolution: MediaResolution, candidate: MediaCandidate): String {
        resolution.pageTitle?.takeIf { it.isNotBlank() }?.let { return it }
        UrlUtils.fileName(candidate.url)?.takeIf { it.isNotBlank() }?.let {
            return it.substringBeforeLast('.')
        }
        return "MediaGrab ${candidate.kind.name.lowercase()}"
    }
}
