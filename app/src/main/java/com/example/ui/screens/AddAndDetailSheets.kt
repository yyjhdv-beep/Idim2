package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DownloadPriority
import com.example.data.DownloadStatus
import com.example.data.DownloadWithSegments
import com.example.data.LiveDownloadMetrics
import com.example.ui.ProbeUiState
import com.example.ui.components.SegmentedProgressBar
import com.example.ui.components.StatusBadge
import com.example.ui.theme.PrismEmerald
import com.example.util.Formatters
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewDownloadSheet(
    initialUrl: String?,
    defaultThreads: Int,
    probeState: ProbeUiState,
    onProbeUrl: (String) -> Unit,
    onResetProbe: () -> Unit,
    onStartDownload: (url: String, customFileName: String?, threads: Int, speedLimitKbps: Int, priority: DownloadPriority) -> Unit,
    onImportBatch: (rawText: String, threads: Int, priority: DownloadPriority) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current

    var isBatchMode by remember { mutableStateOf(false) }
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl.orEmpty()) }
    var fileNameInput by remember { mutableStateOf("") }
    var batchInput by remember { mutableStateOf("") }
    var threadsSlider by remember(defaultThreads) { mutableFloatStateOf(defaultThreads.toFloat()) }
    var speedLimitKbps by remember { mutableIntStateOf(0) }
    var selectedPriority by remember { mutableStateOf(DownloadPriority.NORMAL) }

    LaunchedEffect(probeState) {
        if (probeState is ProbeUiState.Ready && fileNameInput.isBlank()) {
            fileNameInput = probeState.result.fileName
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onResetProbe()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.sheet_new_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = !isBatchMode,
                    onClick = { isBatchMode = false },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    modifier = Modifier.testTag("mode_single_url")
                ) { Text(stringResource(R.string.mode_single_url)) }
                SegmentedButton(
                    selected = isBatchMode,
                    onClick = { isBatchMode = true },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    modifier = Modifier.testTag("mode_batch_import")
                ) { Text(stringResource(R.string.mode_batch_import)) }
            }

            if (!isBatchMode) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        if (probeState !is ProbeUiState.Idle) onResetProbe()
                    },
                    label = { Text(stringResource(R.string.url_input_label)) },
                    placeholder = { Text("https://example.com/archive.zip") },
                    singleLine = true,
                    trailingIcon = {
                        Row {
                            IconButton(
                                onClick = {
                                    clipboard.getText()?.text?.trim()?.let { pasted ->
                                        urlInput = pasted
                                        if (pasted.startsWith("http", ignoreCase = true)) {
                                            onProbeUrl(pasted)
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("paste_url_button")
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = stringResource(R.string.cd_paste_url))
                            }
                            IconButton(
                                onClick = { onProbeUrl(urlInput) },
                                modifier = Modifier.testTag("probe_url_button")
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.cd_inspect_url))
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_download_url_input")
                )

                // Probe Result Card
                when (probeState) {
                    is ProbeUiState.Probing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.probing_status), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is ProbeUiState.Ready -> {
                        val info = probeState.result
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = PrismEmerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (info.supportsRanges) {
                                            stringResource(R.string.probe_multi_supported)
                                        } else {
                                            stringResource(R.string.probe_single_stream)
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        R.string.probe_size_mime,
                                        Formatters.formatBytes(info.contentLength),
                                        info.mimeType
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    is ProbeUiState.Error -> {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = probeState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                    ProbeUiState.Idle -> Unit
                }

                OutlinedTextField(
                    value = fileNameInput,
                    onValueChange = { fileNameInput = it },
                    label = { Text(stringResource(R.string.filename_input_label)) },
                    placeholder = { Text(stringResource(R.string.filename_input_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_download_filename_input")
                )
            } else {
                OutlinedTextField(
                    value = batchInput,
                    onValueChange = { batchInput = it },
                    label = { Text(stringResource(R.string.batch_input_label)) },
                    placeholder = { Text("https://site.com/file1.zip\nhttps://site.com/file2.mp4") },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("batch_urls_input")
                )
            }

            // Thread / Segment Slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(R.string.parallel_connections), style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = stringResource(R.string.segments_count, threadsSlider.roundToInt()),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = threadsSlider,
                    onValueChange = { threadsSlider = it },
                    valueRange = 1f..16f,
                    steps = 14,
                    modifier = Modifier.testTag("threads_slider")
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.queue_priority), style = MaterialTheme.typography.titleSmall)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    DownloadPriority.entries.forEachIndexed { idx, prio ->
                        SegmentedButton(
                            selected = selectedPriority == prio,
                            onClick = { selectedPriority = prio },
                            shape = SegmentedButtonDefaults.itemShape(idx, DownloadPriority.entries.size),
                            modifier = Modifier.testTag("new_priority_${prio.name.lowercase()}")
                        ) {
                            Text(stringResource(prio.labelRes))
                        }
                    }
                }
            }

            if (!isBatchMode) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.bandwidth_limit), style = MaterialTheme.typography.titleSmall)
                    val caps = listOf(
                        0 to stringResource(R.string.cap_unlimited),
                        512 to "512 KB/s",
                        1024 to "1 MB/s",
                        5120 to "5 MB/s"
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        caps.forEach { (kbps, label) ->
                            FilterChip(
                                selected = speedLimitKbps == kbps,
                                onClick = { speedLimitKbps = kbps },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onResetProbe()
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        val threads = threadsSlider.roundToInt().coerceIn(1, 16)
                        if (isBatchMode) {
                            onImportBatch(batchInput, threads, selectedPriority)
                        } else {
                            onStartDownload(
                                urlInput.trim(),
                                fileNameInput.trim().takeIf { it.isNotBlank() },
                                threads,
                                speedLimitKbps,
                                selectedPriority
                            )
                        }
                        onDismiss()
                    },
                    enabled = if (isBatchMode) batchInput.isNotBlank() else urlInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1.4f)
                        .minimumInteractiveComponentSize()
                        .testTag("start_download_confirm_button")
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (isBatchMode) {
                            stringResource(R.string.action_queue_batch)
                        } else {
                            stringResource(R.string.action_start_download)
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DownloadDetailSheet(
    item: DownloadWithSegments,
    metrics: LiveDownloadMetrics?,
    isVerifyingHash: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSetPriority: (DownloadPriority) -> Unit,
    onPrioritizeNow: () -> Unit,
    onOpenFile: () -> Unit,
    onShareFile: () -> Unit,
    onExportDownloads: () -> Unit,
    onVerifySha256: () -> Unit,
    onUpdateSpeedLimit: (Int) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val task = item.task
    val segments = item.sortedSegments
    var expectedHash by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.fileName,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    StatusBadge(status = task.statusEnum)
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("detail_delete_button")
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete_download),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            SegmentedProgressBar(
                segments = segments,
                overallProgress = task.progressFraction,
                status = task.statusEnum,
                height = 10.dp
            )

            // Key Metadata Grid
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DetailRow(
                        stringResource(R.string.detail_progress),
                        "${Formatters.formatBytes(task.downloadedBytes)} / ${Formatters.formatBytes(task.totalBytes)}"
                    )
                    DetailRow(stringResource(R.string.detail_mime), task.mimeType)
                    DetailRow(
                        stringResource(R.string.detail_range_accel),
                        if (task.supportsRanges) {
                            stringResource(R.string.detail_range_enabled, segments.size)
                        } else {
                            stringResource(R.string.detail_range_single)
                        }
                    )
                    if (metrics != null && task.statusEnum == DownloadStatus.DOWNLOADING) {
                        DetailRow(
                            stringResource(R.string.detail_live_speed),
                            Formatters.formatSpeed(metrics.speedBytesPerSec)
                        )
                        DetailRow(
                            stringResource(R.string.detail_eta),
                            Formatters.formatDuration(metrics.etaSeconds)
                        )
                    }
                    DetailRow(stringResource(R.string.detail_source_url), task.finalUrl)
                }
            }

            // Per-Connection Segment Inspector
            if (segments.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.segment_map_title, segments.size),
                    style = MaterialTheme.typography.titleMedium
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    segments.forEach { seg ->
                        val segSpeed = metrics?.segmentSpeeds?.get(seg.segmentIndex) ?: 0L
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.segment_thread, seg.segmentIndex + 1),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    val segTotal = if (seg.segmentLength > 0L) Formatters.formatBytes(seg.segmentLength) else "--"
                                    Text(
                                        text = "${Formatters.formatBytes(seg.downloadedBytes)} / $segTotal" +
                                            if (segSpeed > 0L) " • ${Formatters.formatSpeed(segSpeed)}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { seg.progressFraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                            }
                        }
                    }
                }
            }

            // Queue Priority & Per-Download Speed Cap
            if (task.statusEnum != DownloadStatus.COMPLETED) {
                Text(stringResource(R.string.queue_priority), style = MaterialTheme.typography.titleSmall)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    DownloadPriority.entries.forEachIndexed { idx, prio ->
                        SegmentedButton(
                            selected = task.priorityEnum == prio,
                            onClick = { onSetPriority(prio) },
                            shape = SegmentedButtonDefaults.itemShape(idx, DownloadPriority.entries.size),
                            modifier = Modifier.testTag("detail_priority_${prio.name.lowercase()}")
                        ) {
                            Text(stringResource(prio.labelRes))
                        }
                    }
                }

                if (task.statusEnum == DownloadStatus.QUEUED || task.statusEnum == DownloadStatus.PAUSED) {
                    OutlinedButton(
                        onClick = onPrioritizeNow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("detail_prioritize_now_button")
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_prioritize_now))
                    }
                }

                Text(stringResource(R.string.per_transfer_cap), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to stringResource(R.string.cap_unlimited),
                        512 to "512 KB/s",
                        1024 to "1 MB/s",
                        5120 to "5 MB/s"
                    ).forEach { (kbps, label) ->
                        val selected = (task.speedLimitBytesPerSec / 1024L).toInt() == kbps
                        FilterChip(
                            selected = selected,
                            onClick = { onUpdateSpeedLimit(kbps) },
                            label = { Text(label) }
                        )
                    }
                }
            }

            // SHA-256 Integrity Checksum Verifier (Completed files)
            if (task.statusEnum == DownloadStatus.COMPLETED) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Text(stringResource(R.string.integrity_title), style = MaterialTheme.typography.titleMedium)

                if (task.sha256 != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = task.sha256,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    OutlinedTextField(
                        value = expectedHash,
                        onValueChange = { expectedHash = it.trim() },
                        label = { Text(stringResource(R.string.compare_sha256)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (expectedHash.isNotBlank()) {
                        val matches = expectedHash.equals(task.sha256, ignoreCase = true)
                        Text(
                            text = if (matches) {
                                stringResource(R.string.checksum_match)
                            } else {
                                stringResource(R.string.checksum_mismatch)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (matches) PrismEmerald else MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onVerifySha256,
                        enabled = !isVerifyingHash,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("verify_sha256_button")
                    ) {
                        if (isVerifyingHash) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.computing_sha256))
                        } else {
                            Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.compute_sha256))
                        }
                    }
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (task.statusEnum) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.PROBING, DownloadStatus.QUEUED -> {
                        Button(
                            onClick = onPause,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.pause_transfer))
                        }
                    }
                    DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                        Button(
                            onClick = onResume,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.resume_transfer))
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        Button(
                            onClick = onOpenFile,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_open_short))
                        }
                        OutlinedButton(
                            onClick = onShareFile,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_share))
                        }
                    }
                }
            }

            if (task.statusEnum == DownloadStatus.COMPLETED && task.exportedUri == null) {
                OutlinedButton(
                    onClick = onExportDownloads,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("export_public_downloads_button")
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.export_public_downloads))
                }
            } else if (task.exportedUri != null) {
                Text(
                    text = stringResource(R.string.saved_public_downloads),
                    style = MaterialTheme.typography.labelMedium,
                    color = PrismEmerald,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(120.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
