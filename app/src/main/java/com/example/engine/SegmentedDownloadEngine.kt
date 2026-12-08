package com.example.engine

import com.example.data.DownloadSegmentEntity
import com.example.data.UrlProbeResult
import com.example.util.FileUtils
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.min

class SpeedLimiter {
    @Volatile
    private var bytesPerSecondLimit: Long = 0L
    private var availableTokens: Double = 0.0
    private var lastRefillTimeNs: Long = System.nanoTime()
    private val lock = Any()

    fun setLimitBytesPerSec(limit: Long) {
        synchronized(lock) {
            bytesPerSecondLimit = limit.coerceAtLeast(0L)
            availableTokens = limit.toDouble()
            lastRefillTimeNs = System.nanoTime()
        }
    }

    fun getLimitBytesPerSec(): Long = bytesPerSecondLimit

    suspend fun acquire(bytes: Int) {
        if (bytes <= 0) return
        while (true) {
            val limit = bytesPerSecondLimit
            if (limit <= 0L) return

            var waitMs = 0L
            synchronized(lock) {
                val now = System.nanoTime()
                val elapsedSec = (now - lastRefillTimeNs) / 1_000_000_000.0
                if (elapsedSec > 0) {
                    availableTokens = min(
                        limit.toDouble(),
                        availableTokens + elapsedSec * limit.toDouble()
                    )
                    lastRefillTimeNs = now
                }
                if (availableTokens >= bytes) {
                    availableTokens -= bytes
                    return
                } else {
                    val deficit = bytes - availableTokens
                    waitMs = ((deficit / limit.toDouble()) * 1000.0).toLong().coerceIn(5L, 250L)
                }
            }
            delay(waitMs)
        }
    }
}

object SegmentedDownloadEngine {

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15) PrismDM/1.0 OkHttp/4.10"

    fun probeUrl(url: String): UrlProbeResult {
        val normalized = normalizeUrl(url)
        // First try HEAD
        try {
            val headReq = Request.Builder()
                .url(normalized)
                .head()
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val finalUrl = resp.request.url.toString()
                    val length = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    val acceptRanges = resp.header("Accept-Ranges")?.lowercase() ?: ""
                    val supportsRanges = acceptRanges.contains("bytes") && length > 0L
                    val disposition = resp.header("Content-Disposition")
                    val rawMime = resp.header("Content-Type")
                    val fileName = FileUtils.extractFileName(finalUrl, disposition, rawMime)
                    val mime = FileUtils.inferMimeType(fileName, rawMime)
                    val etag = resp.header("ETag")

                    // Some servers return 200 to HEAD without Content-Length or Accept-Ranges; verify with Range GET if length <= 0
                    if (length > 0L) {
                        return UrlProbeResult(
                            originalUrl = normalized,
                            finalUrl = finalUrl,
                            fileName = fileName,
                            mimeType = mime,
                            contentLength = length,
                            supportsRanges = supportsRanges,
                            etag = etag
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to Range GET probe
        }

        // Fallback: GET with Range: bytes=0-0
        return try {
            val rangeReq = Request.Builder()
                .url(normalized)
                .get()
                .header("User-Agent", USER_AGENT)
                .header("Range", "bytes=0-0")
                .build()
            httpClient.newCall(rangeReq).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    return UrlProbeResult(
                        originalUrl = normalized,
                        finalUrl = resp.request.url.toString(),
                        fileName = FileUtils.extractFileName(normalized),
                        mimeType = "application/octet-stream",
                        contentLength = -1L,
                        supportsRanges = false,
                        etag = null,
                        isReachable = false,
                        probeError = "HTTP ${resp.code}: ${resp.message}"
                    )
                }
                val finalUrl = resp.request.url.toString()
                val isPartial = resp.code == 206
                val contentRange = resp.header("Content-Range")
                val parsedTotal = parseTotalFromContentRange(contentRange)
                    ?: resp.header("Content-Length")?.toLongOrNull()
                    ?: -1L
                val acceptRanges = resp.header("Accept-Ranges")?.lowercase() ?: ""
                val supportsRanges = (isPartial || acceptRanges.contains("bytes")) && parsedTotal > 0L
                val disposition = resp.header("Content-Disposition")
                val rawMime = resp.header("Content-Type")
                val fileName = FileUtils.extractFileName(finalUrl, disposition, rawMime)
                val mime = FileUtils.inferMimeType(fileName, rawMime)
                val etag = resp.header("ETag")

                UrlProbeResult(
                    originalUrl = normalized,
                    finalUrl = finalUrl,
                    fileName = fileName,
                    mimeType = mime,
                    contentLength = parsedTotal,
                    supportsRanges = supportsRanges,
                    etag = etag
                )
            }
        } catch (e: Exception) {
            UrlProbeResult(
                originalUrl = normalized,
                finalUrl = normalized,
                fileName = FileUtils.extractFileName(normalized),
                mimeType = "application/octet-stream",
                contentLength = -1L,
                supportsRanges = false,
                etag = null,
                isReachable = false,
                probeError = e.localizedMessage ?: "Connection failed"
            )
        }
    }

    fun parseTotalFromContentRange(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        // Format: bytes 0-0/123456 or bytes 0-1023/*
        val totalPart = contentRange.substringAfter('/', "").trim()
        return totalPart.toLongOrNull()
    }

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            "https://$trimmed"
        } else {
            trimmed
        }
    }

    const val GOOGLE_HOME_URL = "https://www.google.com"

    fun resolveBrowserInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return GOOGLE_HOME_URL
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        val hasWhitespace = trimmed.any { it.isWhitespace() }
        val hostPart = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
        val looksLikeDomain = !hasWhitespace && (
            hostPart.equals("localhost", ignoreCase = true) ||
                hostPart.startsWith("localhost:", ignoreCase = true) ||
                (hostPart.contains('.') &&
                    !hostPart.startsWith('.') &&
                    !hostPart.endsWith('.') &&
                    hostPart.substringAfterLast('.').length >= 2)
            )
        return if (looksLikeDomain) {
            "https://$trimmed"
        } else {
            val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
            "https://www.google.com/search?q=$encoded"
        }
    }

    fun buildSegments(
        downloadId: String,
        totalBytes: Long,
        supportsRanges: Boolean,
        requestedThreads: Int
    ): List<DownloadSegmentEntity> {
        val minChunkSize = 128L * 1024L // 128 KB minimum per thread
        if (!supportsRanges || totalBytes <= 0L || totalBytes < minChunkSize * 2) {
            val endByte = if (totalBytes > 0L) totalBytes - 1L else -1L
            return listOf(
                DownloadSegmentEntity(
                    id = "${downloadId}_0",
                    downloadId = downloadId,
                    segmentIndex = 0,
                    startByte = 0L,
                    endByte = endByte,
                    downloadedBytes = 0L,
                    isCompleted = false
                )
            )
        }

        val maxPossibleBySize = (totalBytes / minChunkSize).toInt().coerceAtLeast(1)
        val effectiveThreads = requestedThreads.coerceIn(1, 16).coerceAtMost(maxPossibleBySize)
        val chunkSize = totalBytes / effectiveThreads

        return (0 until effectiveThreads).map { index ->
            val start = index * chunkSize
            val end = if (index == effectiveThreads - 1) totalBytes - 1L else ((index + 1) * chunkSize) - 1L
            DownloadSegmentEntity(
                id = "${downloadId}_$index",
                downloadId = downloadId,
                segmentIndex = index,
                startByte = start,
                endByte = end,
                downloadedBytes = 0L,
                isCompleted = false
            )
        }
    }
}
