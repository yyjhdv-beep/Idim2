package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.PrismApplication
import com.example.R
import com.example.data.DownloadStatus
import com.example.util.Formatters
import com.example.util.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var updateJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels(this)
    }

    private suspend fun localizedCtx(): Context {
        val settingsRepo = (application as PrismApplication).settingsRepository
        val lang = settingsRepo.settings.first().appLanguage
        return LocaleHelper.createLocalizedContext(this, lang)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                val repo = (application as PrismApplication).downloadRepository
                serviceScope.launch {
                    repo.pauseAll()
                    stopForegroundAndSelf()
                }
            }
            ACTION_RESUME_ALL -> {
                val repo = (application as PrismApplication).downloadRepository
                serviceScope.launch {
                    repo.resumeAll()
                }
            }
            ACTION_STOP -> {
                stopForegroundAndSelf()
            }
            else -> {
                acquireWakeLock()
                val initial = buildProgressNotification(
                    locCtx = this,
                    title = getString(R.string.notif_engine_title),
                    content = getString(R.string.notif_connecting),
                    subText = null,
                    progressPercent = -1
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        initial,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, initial)
                }
                startReactiveNotificationLoop()
            }
        }
        return START_NOT_STICKY
    }

    private fun startReactiveNotificationLoop() {
        if (updateJob?.isActive == true) return
        val repo = (application as PrismApplication).downloadRepository
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        updateJob = serviceScope.launch {
            combine(repo.allDownloads, repo.liveMetrics) { all, metricsMap ->
                all to metricsMap
            }.collect { (all, metricsMap) ->
                if (!isActive) return@collect

                val active = all.filter {
                    it.task.statusEnum == DownloadStatus.DOWNLOADING ||
                        it.task.statusEnum == DownloadStatus.PROBING
                }
                val queuedCount = all.count { it.task.statusEnum == DownloadStatus.QUEUED }

                if (active.isEmpty()) {
                    delay(450L)
                    val recheck = repo.allDownloads.first().none {
                        it.task.statusEnum == DownloadStatus.DOWNLOADING ||
                            it.task.statusEnum == DownloadStatus.PROBING
                    }
                    if (recheck) {
                        stopForegroundAndSelf()
                    }
                    return@collect
                }

                val locCtx = localizedCtx()
                val totalSpeed = metricsMap.values.sumOf { it.speedBytesPerSec }
                val totalBytes = active.sumOf { it.task.totalBytes.coerceAtLeast(0L) }
                val downloadedBytes = active.sumOf { it.task.downloadedBytes }
                val progress = if (totalBytes > 0L) {
                    ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                } else -1

                val title = when {
                    active.size == 1 -> active.first().task.fileName
                    queuedCount > 0 -> locCtx.getString(R.string.notif_active_with_queued, active.size, queuedCount)
                    else -> locCtx.getString(R.string.notif_active_count, active.size)
                }

                val speedText = Formatters.formatSpeed(totalSpeed)
                val sizeText = if (totalBytes > 0L) {
                    "${Formatters.formatBytes(downloadedBytes)} / ${Formatters.formatBytes(totalBytes)}"
                } else {
                    Formatters.formatBytes(downloadedBytes)
                }
                val maxEta = metricsMap.values.mapNotNull { it.etaSeconds }.maxOrNull()
                val subText = buildString {
                    if (progress in 0..100) append("$progress%")
                    if (maxEta != null) {
                        if (isNotEmpty()) append(" • ")
                        append(locCtx.getString(R.string.notif_eta, Formatters.formatDuration(maxEta)))
                    }
                }.takeIf { it.isNotBlank() }

                val notification = buildProgressNotification(
                    locCtx = locCtx,
                    title = title,
                    content = "$speedText • $sizeText",
                    subText = subText,
                    progressPercent = progress
                )
                nm.notify(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun buildProgressNotification(
        locCtx: Context,
        title: String,
        content: String,
        subText: String?,
        progressPercent: Int
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setSubText(subText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                locCtx.getString(R.string.action_pause),
                pauseIntent
            )

        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
        } else {
            builder.setProgress(100, 0, true)
        }
        return builder.build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PrismDM::DownloadTransferLock").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun stopForegroundAndSelf() {
        updateJob?.cancel()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "prism_active_downloads"
        const val ALERTS_CHANNEL_ID = "prism_download_alerts"
        const val NOTIFICATION_ID = 4041
        const val ACTION_START_OR_UPDATE = "com.example.action.START_OR_UPDATE"
        const val ACTION_PAUSE_ALL = "com.example.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.example.action.RESUME_ALL"
        const val ACTION_STOP = "com.example.action.STOP"

        fun ensureNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val activeChannel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notification_channel_desc)
                    setShowBadge(false)
                }
                val alertsChannel = NotificationChannel(
                    ALERTS_CHANNEL_ID,
                    context.getString(R.string.notification_alerts_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.notification_alerts_channel_desc)
                }
                nm.createNotificationChannel(activeChannel)
                nm.createNotificationChannel(alertsChannel)
            }
        }

        fun postAlertNotification(
            context: Context,
            taskId: String,
            fileName: String,
            succeeded: Boolean,
            detail: String
        ) {
            ensureNotificationChannels(context)
            val app = context.applicationContext as? PrismApplication
            val locCtx = if (app != null) {
                val lang = runBlocking { app.settingsRepository.settings.first().appLanguage }
                LocaleHelper.createLocalizedContext(context, lang)
            } else {
                context
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val openAppIntent = PendingIntent.getActivity(
                context,
                taskId.hashCode(),
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = if (succeeded) {
                locCtx.getString(R.string.notif_complete_title)
            } else {
                locCtx.getString(R.string.notif_failed_title)
            }

            val notification = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
                .setSmallIcon(
                    if (succeeded) android.R.drawable.stat_sys_download_done
                    else android.R.drawable.stat_notify_error
                )
                .setContentTitle(title)
                .setContentText("$fileName • $detail")
                .setAutoCancel(true)
                .setContentIntent(openAppIntent)
                .build()

            runCatching {
                nm.notify(taskId.hashCode(), notification)
            }
        }
    }
}
