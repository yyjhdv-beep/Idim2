package com.example.data

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import com.example.engine.SegmentedDownloadEngine
import com.example.engine.SpeedLimiter
import com.example.service.DownloadForegroundService
import com.example.util.FileUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao,
    private val settingsRepository: SettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val taskLimiters = ConcurrentHashMap<String, SpeedLimiter>()
    private val globalLimiter = SpeedLimiter()
    private val scheduleMutex = Mutex()

    private val _liveMetrics = MutableStateFlow<Map<String, LiveDownloadMetrics>>(emptyMap())
    val liveMetrics: StateFlow<Map<String, LiveDownloadMetrics>> = _liveMetrics.asStateFlow()

    private val _telemetryHistory = MutableStateFlow<List<TelemetrySample>>(emptyList())
    val telemetryHistory: StateFlow<List<TelemetrySample>> = _telemetryHistory.asStateFlow()

    private val _totalSpeedBytesPerSec = MutableStateFlow(0L)
    val totalSpeedBytesPerSec: StateFlow<Long> = _totalSpeedBytesPerSec.asStateFlow()

    private val _isWifiConnected = MutableStateFlow(FileUtils.isOnWifiOrEthernet(context))
    val isWifiConnected: StateFlow<Boolean> = _isWifiConnected.asStateFlow()

    val allDownloads: Flow<List<DownloadWithSegments>> = dao.observeAllDownloadsWithSegments()

    init {
        registerNetworkMonitor()
        scope.launch {
            settingsRepository.settings.collect { settings ->
                globalLimiter.setLimitBytesPerSec(settings.globalSpeedLimitKbps * 1024L)
                onNetworkOrPolicyChanged()
            }
        }
        scope.launch {
            recoverInterruptedTasks()
        }
        scope.launch {
            runTelemetryLoop()
        }
    }

    private fun registerNetworkMonitor() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    updateWifiState()
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val wifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    val changed = _isWifiConnected.value != wifiOrEth
                    _isWifiConnected.value = wifiOrEth
                    if (changed) {
                        scope.launch { onNetworkOrPolicyChanged() }
                    }
                }

                override fun onLost(network: Network) {
                    updateWifiState()
                }
            })
        }
    }

    private fun updateWifiState() {
        val nowWifi = FileUtils.isOnWifiOrEthernet(context)
        val changed = _isWifiConnected.value != nowWifi
        _isWifiConnected.value = nowWifi
        if (changed) {
            scope.launch { onNetworkOrPolicyChanged() }
        }
    }

    private suspend fun onNetworkOrPolicyChanged() {
        val settings = settingsRepository.settings.first()
        val onWifi = FileUtils.isOnWifiOrEthernet(context)
        _isWifiConnected.value = onWifi

        if (settings.wifiOnly && !onWifi) {
            // Pause active transfers cleanly so they wait for Wi-Fi
            val activeIds = activeJobs.keys.toList()
            activeIds.forEach { id ->
                activeJobs.remove(id)?.cancel()
                dao.updateTaskStatus(
                    id = id,
                    status = DownloadStatus.PAUSED.name,
                    errorMessage = "Waiting for Wi-Fi connection",
                    pausedForWifi = true
                )
                removeMetrics(id)
            }
            val queued = dao.getTasksByStatus(listOf(DownloadStatus.QUEUED.name))
            queued.forEach { task ->
                dao.updateTaskStatus(
                    id = task.id,
                    status = DownloadStatus.PAUSED.name,
                    errorMessage = "Waiting for Wi-Fi connection",
                    pausedForWifi = true
                )
            }
            syncForegroundService()
        } else {
            // Re-queue any tasks that were waiting for Wi-Fi
            val waitingForWifi = dao.getTasksPausedForWifi()
            if (waitingForWifi.isNotEmpty()) {
                waitingForWifi.forEach { task ->
                    dao.updateTaskStatus(
                        id = task.id,
                        status = DownloadStatus.QUEUED.name,
                        errorMessage = null,
                        pausedForWifi = false
                    )
                }
                scheduleQueue()
            } else if (!settings.wifiOnly || onWifi) {
                scheduleQueue()
            }
        }
    }

    fun observeDownload(id: String): Flow<DownloadWithSegments?> = dao.observeDownloadWithSegments(id)

    suspend fun probeUrl(url: String): UrlProbeResult = withContext(Dispatchers.IO) {
        SegmentedDownloadEngine.probeUrl(url)
    }

    suspend fun enqueueDownload(
        url: String,
        customFileName: String? = null,
        requestedThreads: Int? = null,
        speedLimitKbps: Int = 0,
        priority: DownloadPriority = DownloadPriority.NORMAL,
        startImmediately: Boolean = true
    ): String {
        val settings = settingsRepository.settings.first()
        val normalizedUrl = SegmentedDownloadEngine.normalizeUrl(url)
        val id = UUID.randomUUID().toString()
        val initialFileName = FileUtils.sanitizeFileName(
            customFileName?.takeIf { it.isNotBlank() } ?: FileUtils.extractFileName(normalizedUrl)
        )
        val downloadsDir = FileUtils.getDownloadsDirectory(context)
        val localFile = File(downloadsDir, "${id.take(8)}_$initialFileName")
        val threads = (requestedThreads ?: settings.defaultThreads).coerceIn(1, 16)
        val category = FileUtils.categorizeFile(initialFileName, null)
        val waitingForWifi = startImmediately && settings.wifiOnly && !FileUtils.isOnWifiOrEthernet(context)
        val queuePos = if (priority == DownloadPriority.HIGH) {
            (dao.getMinQueueOrder() ?: System.currentTimeMillis()) - 1L
        } else {
            System.currentTimeMillis()
        }

        val task = DownloadTaskEntity(
            id = id,
            url = normalizedUrl,
            finalUrl = normalizedUrl,
            fileName = initialFileName,
            mimeType = FileUtils.inferMimeType(initialFileName, null),
            category = category.name,
            localPath = localFile.absolutePath,
            threadCount = threads,
            status = when {
                !startImmediately -> DownloadStatus.PAUSED.name
                waitingForWifi -> DownloadStatus.PAUSED.name
                else -> DownloadStatus.QUEUED.name
            },
            priority = priority.level,
            queueOrder = queuePos,
            pausedForWifi = waitingForWifi,
            errorMessage = if (waitingForWifi) "Waiting for Wi-Fi connection" else null,
            speedLimitBytesPerSec = speedLimitKbps * 1024L
        )
        dao.upsertTask(task)
        if (startImmediately && !waitingForWifi) {
            scheduleQueue()
        }
        return id
    }

    suspend fun enqueueBatch(
        urls: List<String>,
        requestedThreads: Int? = null,
        priority: DownloadPriority = DownloadPriority.NORMAL
    ): Int {
        var added = 0
        urls.map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .forEach { url ->
                enqueueDownload(
                    url = url,
                    requestedThreads = requestedThreads,
                    priority = priority,
                    startImmediately = true
                )
                added++
            }
        return added
    }

    suspend fun setDownloadPriority(id: String, priority: DownloadPriority) {
        val currentOrder = if (priority == DownloadPriority.HIGH) {
            (dao.getMinQueueOrder() ?: System.currentTimeMillis()) - 1L
        } else {
            System.currentTimeMillis()
        }
        dao.updateTaskPriority(id, priority.level, currentOrder)
        scheduleQueue()
    }

    suspend fun prioritizeAndStartNow(id: String) {
        val target = dao.getDownloadWithSegments(id) ?: return
        if (target.task.statusEnum == DownloadStatus.COMPLETED) return

        val minOrder = (dao.getMinQueueOrder() ?: System.currentTimeMillis()) - 1L
        dao.updateTaskPriority(id, DownloadPriority.HIGH.level, minOrder)

        val settings = settingsRepository.settings.first()
        if (settings.wifiOnly && !FileUtils.isOnWifiOrEthernet(context)) {
            dao.updateTaskStatus(
                id = id,
                status = DownloadStatus.PAUSED.name,
                errorMessage = "Waiting for Wi-Fi connection",
                pausedForWifi = true
            )
            return
        }

        // If all concurrent slots are full and this task isn't running, preempt lowest-priority active task
        if (!activeJobs.containsKey(id) && activeJobs.size >= settings.maxConcurrentDownloads) {
            val activeTasks = dao.getTasksByStatus(
                listOf(DownloadStatus.DOWNLOADING.name, DownloadStatus.PROBING.name)
            )
            val victim = activeTasks
                .filter { it.id != id }
                .minWithOrNull(compareBy<DownloadTaskEntity> { it.priority }.thenByDescending { it.queueOrder })
            if (victim != null) {
                activeJobs.remove(victim.id)?.cancel()
                removeMetrics(victim.id)
                dao.updateTaskStatus(
                    id = victim.id,
                    status = DownloadStatus.QUEUED.name,
                    errorMessage = null,
                    pausedForWifi = false
                )
            }
        }

        dao.updateTaskStatus(
            id = id,
            status = DownloadStatus.QUEUED.name,
            errorMessage = null,
            pausedForWifi = false
        )
        scheduleQueue()
    }

    suspend fun pauseDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        dao.updateTaskStatus(
            id = id,
            status = DownloadStatus.PAUSED.name,
            errorMessage = null,
            pausedForWifi = false
        )
        removeMetrics(id)
        syncForegroundService()
        scheduleQueue()
    }

    suspend fun pauseAll() {
        val activeIds = activeJobs.keys.toList()
        activeIds.forEach { id ->
            activeJobs.remove(id)?.cancel()
            dao.updateTaskStatus(
                id = id,
                status = DownloadStatus.PAUSED.name,
                errorMessage = null,
                pausedForWifi = false
            )
            removeMetrics(id)
        }
        val queued = dao.getTasksByStatus(listOf(DownloadStatus.QUEUED.name))
        queued.forEach { task ->
            dao.updateTaskStatus(
                id = task.id,
                status = DownloadStatus.PAUSED.name,
                errorMessage = null,
                pausedForWifi = false
            )
        }
        syncForegroundService()
    }

    suspend fun resumeDownload(id: String) {
        val existing = dao.getDownloadWithSegments(id) ?: return
        if (existing.task.statusEnum == DownloadStatus.COMPLETED) return
        val settings = settingsRepository.settings.first()
        if (settings.wifiOnly && !FileUtils.isOnWifiOrEthernet(context)) {
            dao.updateTaskStatus(
                id = id,
                status = DownloadStatus.PAUSED.name,
                errorMessage = "Waiting for Wi-Fi connection",
                pausedForWifi = true
            )
            return
        }
        dao.updateTaskStatus(
            id = id,
            status = DownloadStatus.QUEUED.name,
            errorMessage = null,
            pausedForWifi = false
        )
        scheduleQueue()
    }

    suspend fun resumeAll() {
        val settings = settingsRepository.settings.first()
        val pausedOrFailed = dao.getTasksByStatus(
            listOf(DownloadStatus.PAUSED.name, DownloadStatus.FAILED.name)
        )
        if (settings.wifiOnly && !FileUtils.isOnWifiOrEthernet(context)) {
            pausedOrFailed.forEach { task ->
                dao.updateTaskStatus(
                    id = task.id,
                    status = DownloadStatus.PAUSED.name,
                    errorMessage = "Waiting for Wi-Fi connection",
                    pausedForWifi = true
                )
            }
            return
        }
        pausedOrFailed.forEach { task ->
            dao.updateTaskStatus(
                id = task.id,
                status = DownloadStatus.QUEUED.name,
                errorMessage = null,
                pausedForWifi = false
            )
        }
        scheduleQueue()
    }

    suspend fun updateTaskSpeedLimit(id: String, limitKbps: Int) {
        val bytesPerSec = limitKbps.coerceAtLeast(0) * 1024L
        dao.updateTaskSpeedLimit(id, bytesPerSec)
        taskLimiters[id]?.setLimitBytesPerSec(bytesPerSec)
    }

    suspend fun deleteDownload(id: String, deleteFileFromDisk: Boolean = true) {
        activeJobs.remove(id)?.cancel()
        removeMetrics(id)
        val existing = dao.getDownloadWithSegments(id)
        if (deleteFileFromDisk && existing != null) {
            runCatching { File(existing.task.localPath).delete() }
        }
        dao.deleteTaskById(id)
        syncForegroundService()
        scheduleQueue()
    }

    suspend fun clearCompleted() {
        dao.clearTasksWithStatus(DownloadStatus.COMPLETED.name)
    }

    suspend fun verifySha256(id: String): String? = withContext(Dispatchers.IO) {
        val existing = dao.getDownloadWithSegments(id) ?: return@withContext null
        val file = File(existing.task.localPath)
        if (!file.exists()) return@withContext null
        val hash = FileUtils.computeSha256(file)
        dao.updateTaskSha256(id, hash)
        hash
    }

    suspend fun exportToPublicDownloads(id: String): String? = withContext(Dispatchers.IO) {
        val existing = dao.getDownloadWithSegments(id) ?: return@withContext null
        val file = File(existing.task.localPath)
        if (!file.exists()) return@withContext null
        val uri = FileUtils.exportToPublicDownloads(
            context = context,
            sourceFile = file,
            displayName = existing.task.fileName,
            mimeType = existing.task.mimeType
        ) ?: return@withContext null
        val uriStr = uri.toString()
        dao.updateTaskExportedUri(id, uriStr)
        uriStr
    }

    private suspend fun recoverInterruptedTasks() {
        val interrupted = dao.getTasksByStatus(
            listOf(DownloadStatus.DOWNLOADING.name, DownloadStatus.PROBING.name)
        )
        interrupted.forEach { task ->
            dao.updateTaskStatus(
                id = task.id,
                status = DownloadStatus.PAUSED.name,
                errorMessage = null,
                pausedForWifi = false
            )
        }
        val queued = dao.getTasksByStatus(listOf(DownloadStatus.QUEUED.name))
        if (queued.isNotEmpty()) {
            scheduleQueue()
        }
    }

    suspend fun scheduleQueue() {
        scheduleMutex.withLock {
            val settings = settingsRepository.settings.first()
            if (settings.wifiOnly && !FileUtils.isOnWifiOrEthernet(context)) {
                return
            }
            val activeCount = activeJobs.size
            val availableSlots = (settings.maxConcurrentDownloads - activeCount).coerceAtLeast(0)
            if (availableSlots == 0) return

            val queuedTasks = dao.getTasksByStatus(listOf(DownloadStatus.QUEUED.name))
            queuedTasks.take(availableSlots).forEach { task ->
                if (!activeJobs.containsKey(task.id)) {
                    val job = scope.launch {
                        executeDownloadTask(task.id)
                    }
                    activeJobs[task.id] = job
                }
            }
            syncForegroundService()
        }
    }

    private suspend fun executeDownloadTask(downloadId: String) {
        try {
            val initial = dao.getDownloadWithSegments(downloadId) ?: return
            var task = initial.task
            var segments = initial.sortedSegments

            val settings = settingsRepository.settings.first()
            if (settings.wifiOnly && !FileUtils.isOnWifiOrEthernet(context)) {
                dao.updateTaskStatus(
                    id = downloadId,
                    status = DownloadStatus.PAUSED.name,
                    errorMessage = "Waiting for Wi-Fi connection",
                    pausedForWifi = true
                )
                return
            }

            if (!FileUtils.isNetworkConnected(context)) {
                dao.updateTaskStatus(
                    id = downloadId,
                    status = DownloadStatus.FAILED.name,
                    errorMessage = "No internet connection",
                    pausedForWifi = false
                )
                DownloadForegroundService.postAlertNotification(
                    context = context,
                    taskId = downloadId,
                    fileName = task.fileName,
                    succeeded = false,
                    detail = "No internet connection"
                )
                return
            }

            if (segments.isEmpty()) {
                dao.updateTaskStatus(downloadId, DownloadStatus.PROBING.name, errorMessage = null)
                val probe = SegmentedDownloadEngine.probeUrl(task.url)
                if (!probe.isReachable) {
                    val err = probe.probeError ?: "Unable to reach URL"
                    dao.updateTaskStatus(downloadId, DownloadStatus.FAILED.name, errorMessage = err)
                    DownloadForegroundService.postAlertNotification(
                        context = context,
                        taskId = downloadId,
                        fileName = task.fileName,
                        succeeded = false,
                        detail = err
                    )
                    return
                }

                val category = FileUtils.categorizeFile(probe.fileName, probe.mimeType)
                val targetFile = File(
                    FileUtils.getDownloadsDirectory(context),
                    "${downloadId.take(8)}_${probe.fileName}"
                )
                if (targetFile.absolutePath != task.localPath) {
                    val oldFile = File(task.localPath)
                    if (oldFile.exists()) oldFile.renameTo(targetFile)
                    task = task.copy(localPath = targetFile.absolutePath)
                    dao.upsertTask(task)
                }

                segments = SegmentedDownloadEngine.buildSegments(
                    downloadId = downloadId,
                    totalBytes = probe.contentLength,
                    supportsRanges = probe.supportsRanges,
                    requestedThreads = task.threadCount
                )

                dao.updateTaskMetadata(
                    id = downloadId,
                    finalUrl = probe.finalUrl,
                    fileName = probe.fileName,
                    mimeType = probe.mimeType,
                    category = category.name,
                    totalBytes = probe.contentLength,
                    supportsRanges = probe.supportsRanges,
                    etag = probe.etag,
                    threadCount = segments.size
                )
                dao.upsertSegments(segments)
                task = dao.getDownloadWithSegments(downloadId)?.task ?: return
            }

            dao.updateTaskStatus(downloadId, DownloadStatus.DOWNLOADING.name, errorMessage = null)
            syncForegroundService()

            val destFile = File(task.localPath)
            destFile.parentFile?.mkdirs()

            val limiter = SpeedLimiter().apply {
                setLimitBytesPerSec(task.speedLimitBytesPerSec)
            }
            taskLimiters[downloadId] = limiter

            val segmentProgress = ConcurrentHashMap<Int, AtomicLong>()
            val segmentCompleted = ConcurrentHashMap<Int, Boolean>()
            segments.forEach { seg ->
                segmentProgress[seg.segmentIndex] = AtomicLong(seg.downloadedBytes)
                segmentCompleted[seg.segmentIndex] = seg.isCompleted
            }

            RandomAccessFile(destFile, "rw").use { raf ->
                if (task.totalBytes > 0L && raf.length() < task.totalBytes) {
                    raf.setLength(task.totalBytes)
                }
                val fileChannel = raf.channel

                coroutineScope {
                    val monitorJob = launch {
                        var lastTotal = segmentProgress.values.sumOf { it.get() }
                        var lastTime = System.currentTimeMillis()
                        val lastSegBytes = mutableMapOf<Int, Long>()
                        segments.forEach { lastSegBytes[it.segmentIndex] = it.downloadedBytes }

                        while (isActive) {
                            delay(400L)
                            val now = System.currentTimeMillis()
                            val elapsedSec = ((now - lastTime).coerceAtLeast(100L)) / 1000.0
                            val currentTotal = segmentProgress.values.sumOf { it.get() }
                            val deltaTotal = (currentTotal - lastTotal).coerceAtLeast(0L)
                            val speed = (deltaTotal / elapsedSec).toLong()

                            val segSpeeds = mutableMapOf<Int, Long>()
                            var activeConns = 0
                            segments.forEach { seg ->
                                val idx = seg.segmentIndex
                                val cur = segmentProgress[idx]?.get() ?: 0L
                                val prev = lastSegBytes[idx] ?: cur
                                val segSpeed = ((cur - prev).coerceAtLeast(0L) / elapsedSec).toLong()
                                segSpeeds[idx] = segSpeed
                                lastSegBytes[idx] = cur
                                if (segmentCompleted[idx] != true) activeConns++
                                dao.updateSegmentProgress(
                                    segmentId = seg.id,
                                    downloadedBytes = cur,
                                    isCompleted = segmentCompleted[idx] == true
                                )
                            }
                            dao.updateTaskProgress(downloadId, currentTotal)

                            val eta = if (speed > 0L && task.totalBytes > currentTotal) {
                                (task.totalBytes - currentTotal) / speed
                            } else null

                            updateMetrics(
                                LiveDownloadMetrics(
                                    downloadId = downloadId,
                                    speedBytesPerSec = speed,
                                    etaSeconds = eta,
                                    activeConnections = activeConns,
                                    segmentSpeeds = segSpeeds
                                )
                            )

                            lastTotal = currentTotal
                            lastTime = now
                        }
                    }

                    val workers = segments.filter { !it.isCompleted }.map { seg ->
                        async(Dispatchers.IO) {
                            downloadSingleSegment(
                                url = task.finalUrl,
                                segment = seg,
                                fileChannel = fileChannel,
                                progressCounter = segmentProgress[seg.segmentIndex]!!,
                                taskLimiter = limiter,
                                onComplete = { segmentCompleted[seg.segmentIndex] = true }
                            )
                        }
                    }

                    workers.awaitAll()
                    monitorJob.cancel()
                }
            }

            var totalDownloaded = 0L
            segments.forEach { seg ->
                val doneBytes = segmentProgress[seg.segmentIndex]?.get() ?: seg.downloadedBytes
                val completed = segmentCompleted[seg.segmentIndex] == true
                totalDownloaded += doneBytes
                dao.updateSegmentProgress(seg.id, doneBytes, completed)
            }
            dao.updateTaskProgress(downloadId, totalDownloaded)

            if (segments.all { segmentCompleted[it.segmentIndex] == true }) {
                dao.updateTaskStatus(
                    id = downloadId,
                    status = DownloadStatus.COMPLETED.name,
                    errorMessage = null,
                    completedAt = System.currentTimeMillis(),
                    pausedForWifi = false
                )
                val latestSettings = settingsRepository.settings.first()
                if (latestSettings.autoExportToDownloads) {
                    exportToPublicDownloads(downloadId)
                }
                DownloadForegroundService.postAlertNotification(
                    context = context,
                    taskId = downloadId,
                    fileName = task.fileName,
                    succeeded = true,
                    detail = com.example.util.Formatters.formatBytes(totalDownloaded)
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val err = e.localizedMessage ?: "Transfer interrupted"
            dao.updateTaskStatus(
                id = downloadId,
                status = DownloadStatus.FAILED.name,
                errorMessage = err,
                pausedForWifi = false
            )
            val failedTask = dao.getDownloadWithSegments(downloadId)?.task
            DownloadForegroundService.postAlertNotification(
                context = context,
                taskId = downloadId,
                fileName = failedTask?.fileName ?: "Download",
                succeeded = false,
                detail = err
            )
        } finally {
            activeJobs.remove(downloadId)
            taskLimiters.remove(downloadId)
            removeMetrics(downloadId)
            syncForegroundService()
            scheduleQueue()
        }
    }

    private suspend fun downloadSingleSegment(
        url: String,
        segment: DownloadSegmentEntity,
        fileChannel: FileChannel,
        progressCounter: AtomicLong,
        taskLimiter: SpeedLimiter,
        onComplete: () -> Unit
    ) {
        val currentOffset = segment.startByte + progressCounter.get()
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) PrismDM/1.0 OkHttp/4.10")

        val isBoundedRange = segment.endByte >= segment.startByte && segment.endByte >= 0L
        if (isBoundedRange) {
            if (currentOffset > segment.endByte) {
                onComplete()
                return
            }
            requestBuilder.header("Range", "bytes=$currentOffset-${segment.endByte}")
        }

        val call = SegmentedDownloadEngine.httpClient.newCall(requestBuilder.build())
        call.execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }

            var writePosition = if (response.code == 206) currentOffset else 0L
            if (response.code == 200 && segment.segmentIndex == 0 && progressCounter.get() > 0L) {
                progressCounter.set(0L)
            }

            val body = response.body ?: throw IllegalStateException("Empty response body")
            val input = body.byteStream()
            val buffer = ByteArray(16 * 1024)

            input.use { stream ->
                while (true) {
                    if (!kotlinx.coroutines.currentCoroutineContext().isActive) {
                        call.cancel()
                        throw CancellationException("Segment cancelled")
                    }
                    val read = stream.read(buffer)
                    if (read == -1) break
                    if (read > 0) {
                        globalLimiter.acquire(read)
                        taskLimiter.acquire(read)

                        val bytesToWrite = if (isBoundedRange) {
                            val remaining = (segment.endByte - writePosition + 1L).toInt()
                            read.coerceAtMost(remaining.coerceAtLeast(0))
                        } else {
                            read
                        }
                        if (bytesToWrite <= 0) break

                        val bb = ByteBuffer.wrap(buffer, 0, bytesToWrite)
                        while (bb.hasRemaining()) {
                            val written = fileChannel.write(bb, writePosition)
                            writePosition += written
                        }
                        progressCounter.addAndGet(bytesToWrite.toLong())

                        if (isBoundedRange && writePosition > segment.endByte) {
                            break
                        }
                    }
                }
            }
            onComplete()
        }
    }

    private fun updateMetrics(metrics: LiveDownloadMetrics) {
        _liveMetrics.update { current ->
            current + (metrics.downloadId to metrics)
        }
    }

    private fun removeMetrics(downloadId: String) {
        _liveMetrics.update { current ->
            current - downloadId
        }
    }

    private suspend fun runTelemetryLoop() {
        while (true) {
            delay(1000L)
            val totalSpeed = _liveMetrics.value.values.sumOf { it.speedBytesPerSec }
            _totalSpeedBytesPerSec.value = totalSpeed
            val sample = TelemetrySample(
                timestampMs = System.currentTimeMillis(),
                totalSpeedBytesPerSec = totalSpeed
            )
            _telemetryHistory.update { list ->
                (list + sample).takeLast(60)
            }
        }
    }

    private fun syncForegroundService() {
        val activeCount = activeJobs.size
        val intent = Intent(context, DownloadForegroundService::class.java)
        if (activeCount > 0) {
            intent.action = DownloadForegroundService.ACTION_START_OR_UPDATE
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        } else {
            intent.action = DownloadForegroundService.ACTION_STOP
            runCatching {
                context.startService(intent)
            }
        }
    }
}
