package com.example.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.PrismApplication
import com.example.R
import com.example.data.AppLanguage
import com.example.data.AppThemeMode
import com.example.data.DownloadPriority
import com.example.data.DownloadStatus
import com.example.data.DownloadWithSegments
import com.example.data.EngineSettings
import com.example.data.FileCategory
import com.example.data.LiveDownloadMetrics
import com.example.data.TelemetrySample
import com.example.data.UrlProbeResult
import com.example.util.FileUtils
import com.example.util.LocaleHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class QueueFilter(@StringRes val labelRes: Int, val label: String) {
    ALL(R.string.filter_all, "All"),
    ACTIVE(R.string.filter_active, "Active"),
    PAUSED(R.string.filter_paused, "Paused"),
    COMPLETED(R.string.filter_done, "Done")
}

sealed interface ProbeUiState {
    data object Idle : ProbeUiState
    data object Probing : ProbeUiState
    data class Ready(val result: UrlProbeResult) : ProbeUiState
    data class Error(val message: String) : ProbeUiState
}

data class GrabbedLink(
    val url: String,
    val title: String,
    val extension: String,
    val category: FileCategory
)

data class PrismUiState(
    val downloads: List<DownloadWithSegments> = emptyList(),
    val filteredDownloads: List<DownloadWithSegments> = emptyList(),
    val liveMetrics: Map<String, LiveDownloadMetrics> = emptyMap(),
    val telemetryHistory: List<TelemetrySample> = emptyList(),
    val totalSpeedBytesPerSec: Long = 0L,
    val settings: EngineSettings = EngineSettings(),
    val queueFilter: QueueFilter = QueueFilter.ALL,
    val categoryFilter: FileCategory = FileCategory.ALL,
    val searchQuery: String = "",
    val activeCount: Int = 0,
    val queuedCount: Int = 0,
    val completedCount: Int = 0,
    val waitingForWifiCount: Int = 0,
    val isWifiConnected: Boolean = true,
    val totalDownloadedBytes: Long = 0L,
    val probeState: ProbeUiState = ProbeUiState.Idle,
    val selectedDownloadId: String? = null,
    val verifyingHashId: String? = null,
    val pendingSharedUrl: String? = null,
    val browserCurrentUrl: String = com.example.engine.SegmentedDownloadEngine.GOOGLE_HOME_URL,
    val grabbedLinks: List<GrabbedLink> = emptyList()
)

class PrismViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as PrismApplication
    private val repository = app.downloadRepository
    private val settingsRepo = app.settingsRepository

    private val queueFilter = MutableStateFlow(QueueFilter.ALL)
    private val categoryFilter = MutableStateFlow(FileCategory.ALL)
    private val searchQuery = MutableStateFlow("")
    private val probeState = MutableStateFlow<ProbeUiState>(ProbeUiState.Idle)
    private val selectedDownloadId = MutableStateFlow<String?>(null)
    private val verifyingHashId = MutableStateFlow<String?>(null)
    private val pendingSharedUrl = MutableStateFlow<String?>(null)
    private val browserCurrentUrl = MutableStateFlow(com.example.engine.SegmentedDownloadEngine.GOOGLE_HOME_URL)
    private val grabbedLinks = MutableStateFlow<List<GrabbedLink>>(emptyList())

    private val _events = MutableSharedFlow<String>()
    val events: SharedFlow<String> = _events.asSharedFlow()

    val uiState: StateFlow<PrismUiState> = combine(
        repository.allDownloads,
        repository.liveMetrics,
        repository.telemetryHistory,
        repository.totalSpeedBytesPerSec,
        repository.isWifiConnected,
        settingsRepo.settings,
        queueFilter,
        categoryFilter,
        searchQuery,
        probeState,
        selectedDownloadId,
        verifyingHashId,
        pendingSharedUrl,
        browserCurrentUrl,
        grabbedLinks
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val all = values[0] as List<DownloadWithSegments>
        @Suppress("UNCHECKED_CAST")
        val metrics = values[1] as Map<String, LiveDownloadMetrics>
        @Suppress("UNCHECKED_CAST")
        val history = values[2] as List<TelemetrySample>
        val totalSpeed = values[3] as Long
        val isWifi = values[4] as Boolean
        val settings = values[5] as EngineSettings
        val qFilter = values[6] as QueueFilter
        val cFilter = values[7] as FileCategory
        val query = values[8] as String
        val probe = values[9] as ProbeUiState
        val selectedId = values[10] as String?
        val verifyingId = values[11] as String?
        val sharedUrl = values[12] as String?
        val browserUrl = values[13] as String
        @Suppress("UNCHECKED_CAST")
        val links = values[14] as List<GrabbedLink>

        val filtered = all.filter { item ->
            val task = item.task
            val matchesQueue = when (qFilter) {
                QueueFilter.ALL -> true
                QueueFilter.ACTIVE -> task.statusEnum == DownloadStatus.DOWNLOADING ||
                    task.statusEnum == DownloadStatus.PROBING ||
                    task.statusEnum == DownloadStatus.QUEUED
                QueueFilter.PAUSED -> task.statusEnum == DownloadStatus.PAUSED ||
                    task.statusEnum == DownloadStatus.FAILED
                QueueFilter.COMPLETED -> task.statusEnum == DownloadStatus.COMPLETED
            }
            val matchesCat = cFilter == FileCategory.ALL || task.categoryEnum == cFilter
            val matchesSearch = query.isBlank() ||
                task.fileName.contains(query, ignoreCase = true) ||
                task.url.contains(query, ignoreCase = true)
            matchesQueue && matchesCat && matchesSearch
        }

        val activeCount = all.count {
            it.task.statusEnum == DownloadStatus.DOWNLOADING || it.task.statusEnum == DownloadStatus.PROBING
        }
        val queuedCount = all.count { it.task.statusEnum == DownloadStatus.QUEUED }
        val completedCount = all.count { it.task.statusEnum == DownloadStatus.COMPLETED }
        val waitingWifiCount = all.count { it.task.pausedForWifi }
        val totalDownloaded = all.sumOf { it.task.downloadedBytes }

        PrismUiState(
            downloads = all,
            filteredDownloads = filtered,
            liveMetrics = metrics,
            telemetryHistory = history,
            totalSpeedBytesPerSec = totalSpeed,
            settings = settings,
            queueFilter = qFilter,
            categoryFilter = cFilter,
            searchQuery = query,
            activeCount = activeCount,
            queuedCount = queuedCount,
            completedCount = completedCount,
            waitingForWifiCount = waitingWifiCount,
            isWifiConnected = isWifi,
            totalDownloadedBytes = totalDownloaded,
            probeState = probe,
            selectedDownloadId = selectedId,
            verifyingHashId = verifyingId,
            pendingSharedUrl = sharedUrl,
            browserCurrentUrl = browserUrl,
            grabbedLinks = links
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PrismUiState()
    )

    fun setQueueFilter(filter: QueueFilter) {
        queueFilter.value = filter
    }

    fun setCategoryFilter(category: FileCategory) {
        categoryFilter.value = category
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun selectDownload(id: String?) {
        selectedDownloadId.value = id
    }

    fun consumePendingSharedUrl() {
        pendingSharedUrl.value = null
    }

    fun setIncomingSharedText(text: String) {
        val urls = FileUtils.extractUrlsFromText(text)
        if (urls.isNotEmpty()) {
            pendingSharedUrl.value = urls.first()
        }
    }

    fun probeUrl(url: String) {
        if (url.isBlank()) {
            probeState.value = ProbeUiState.Error("Enter a valid HTTP or HTTPS URL")
            return
        }
        probeState.value = ProbeUiState.Probing
        viewModelScope.launch {
            val result = repository.probeUrl(url)
            probeState.value = if (result.isReachable) {
                ProbeUiState.Ready(result)
            } else {
                ProbeUiState.Error(result.probeError ?: "Unable to inspect URL")
            }
        }
    }

    fun resetProbe() {
        probeState.value = ProbeUiState.Idle
    }

    private suspend fun emitLocalized(@StringRes resId: Int, vararg args: Any) {
        val lang = settingsRepo.settings.first().appLanguage
        val ctx = LocaleHelper.createLocalizedContext(app, lang)
        val msg = if (args.isEmpty()) ctx.getString(resId) else ctx.getString(resId, *args)
        _events.emit(msg)
    }

    fun startDownload(
        url: String,
        customFileName: String? = null,
        threads: Int? = null,
        speedLimitKbps: Int = 0,
        priority: DownloadPriority = DownloadPriority.NORMAL
    ) {
        viewModelScope.launch {
            repository.enqueueDownload(
                url = url,
                customFileName = customFileName,
                requestedThreads = threads,
                speedLimitKbps = speedLimitKbps,
                priority = priority,
                startImmediately = true
            )
            probeState.value = ProbeUiState.Idle
            val lang = settingsRepo.settings.first().appLanguage
            val ctx = LocaleHelper.createLocalizedContext(app, lang)
            _events.emit(ctx.getString(R.string.msg_added_queue, ctx.getString(priority.labelRes)))
        }
    }

    fun importBatchLinks(
        rawText: String,
        threads: Int? = null,
        priority: DownloadPriority = DownloadPriority.NORMAL
    ) {
        val urls = FileUtils.extractUrlsFromText(rawText)
        if (urls.isEmpty()) {
            viewModelScope.launch { emitLocalized(R.string.msg_invalid_urls) }
            return
        }
        viewModelScope.launch {
            val count = repository.enqueueBatch(urls, threads, priority)
            emitLocalized(R.string.msg_queued_batch, count)
        }
    }

    fun setDownloadPriority(id: String, priority: DownloadPriority) {
        viewModelScope.launch {
            repository.setDownloadPriority(id, priority)
            val lang = settingsRepo.settings.first().appLanguage
            val ctx = LocaleHelper.createLocalizedContext(app, lang)
            _events.emit(ctx.getString(R.string.msg_priority_set, ctx.getString(priority.labelRes)))
        }
    }

    fun prioritizeAndStartNow(id: String) {
        viewModelScope.launch {
            repository.prioritizeAndStartNow(id)
            emitLocalized(R.string.msg_prioritized_front)
        }
    }

    fun pauseDownload(id: String) {
        viewModelScope.launch { repository.pauseDownload(id) }
    }

    fun resumeDownload(id: String) {
        viewModelScope.launch { repository.resumeDownload(id) }
    }

    fun pauseAll() {
        viewModelScope.launch {
            repository.pauseAll()
            emitLocalized(R.string.msg_paused_all)
        }
    }

    fun resumeAll() {
        viewModelScope.launch {
            repository.resumeAll()
            emitLocalized(R.string.msg_resumed_all)
        }
    }

    fun updateTaskSpeedLimit(id: String, limitKbps: Int) {
        viewModelScope.launch {
            repository.updateTaskSpeedLimit(id, limitKbps)
            if (limitKbps == 0) {
                emitLocalized(R.string.msg_speed_cap_removed)
            } else {
                emitLocalized(R.string.msg_speed_capped, limitKbps)
            }
        }
    }

    fun deleteDownload(id: String, deleteFile: Boolean = true) {
        viewModelScope.launch {
            if (selectedDownloadId.value == id) {
                selectedDownloadId.value = null
            }
            repository.deleteDownload(id, deleteFile)
            emitLocalized(R.string.msg_removed_download)
        }
    }

    fun clearCompleted() {
        viewModelScope.launch {
            repository.clearCompleted()
            emitLocalized(R.string.msg_cleared_completed)
        }
    }

    fun verifySha256(id: String) {
        verifyingHashId.value = id
        viewModelScope.launch {
            val hash = repository.verifySha256(id)
            verifyingHashId.value = null
            if (hash != null) {
                emitLocalized(R.string.msg_sha256_computed)
            } else {
                emitLocalized(R.string.msg_file_not_found)
            }
        }
    }

    fun exportToPublicDownloads(id: String) {
        viewModelScope.launch {
            val uri = repository.exportToPublicDownloads(id)
            if (uri != null) {
                emitLocalized(R.string.msg_saved_downloads)
            } else {
                emitLocalized(R.string.msg_export_failed)
            }
        }
    }

    fun updateBrowserUrl(url: String) {
        browserCurrentUrl.value = url
    }

    fun updateGrabbedLinks(urls: List<String>) {
        val downloadableExtensions = setOf(
            "zip", "rar", "7z", "tar", "gz", "xz", "iso", "bin", "img",
            "mp4", "mkv", "webm", "mp3", "flac", "wav", "ogg",
            "pdf", "epub", "docx", "xlsx", "csv", "json", "apk", "exe", "dmg",
            "safetensors", "gguf", "onnx"
        )
        val mapped = urls.distinct().mapNotNull { raw ->
            val clean = raw.trim()
            if (!clean.startsWith("http", ignoreCase = true)) return@mapNotNull null
            val name = FileUtils.extractFileName(clean)
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in downloadableExtensions && !clean.contains("download", ignoreCase = true)) {
                return@mapNotNull null
            }
            GrabbedLink(
                url = clean,
                title = name,
                extension = ext.uppercase().ifBlank { "FILE" },
                category = FileUtils.categorizeFile(name, null)
            )
        }
        grabbedLinks.value = mapped
    }

    // Engine settings
    fun setDefaultThreads(threads: Int) {
        viewModelScope.launch { settingsRepo.setDefaultThreads(threads) }
    }

    fun setMaxConcurrent(max: Int) {
        viewModelScope.launch { settingsRepo.setMaxConcurrentDownloads(max) }
    }

    fun setGlobalSpeedLimitKbps(kbps: Int) {
        viewModelScope.launch { settingsRepo.setGlobalSpeedLimitKbps(kbps) }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setWifiOnly(enabled) }
    }

    fun setAutoExport(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoExportToDownloads(enabled) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { settingsRepo.setThemeMode(mode) }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch { settingsRepo.setAppLanguage(language) }
    }
}
