package com.example.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.data.FileCategory
import java.io.File
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object Formatters {

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Unknown"
        if (bytes < 1024L) return "$bytes B"
        val unit = 1024.0
        val exp = (ln(bytes.toDouble()) / ln(unit)).toInt().coerceIn(1, 4)
        val suffix = arrayOf("KB", "MB", "GB", "TB")[exp - 1]
        val value = bytes / unit.pow(exp.toDouble())
        return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, suffix)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        return "${formatBytes(bytesPerSec)}/s"
    }

    fun formatDuration(seconds: Long?): String {
        if (seconds == null || seconds < 0L) return "--"
        if (seconds < 60L) return "${seconds}s"
        val mins = seconds / 60L
        val secs = seconds % 60L
        if (mins < 60L) return "${mins}m ${secs}s"
        val hours = mins / 60L
        val remMins = mins % 60L
        return "${hours}h ${remMins}m"
    }
}

object FileUtils {

    private val mediaExtensions = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "flv", "m4v", "ts",
        "mp3", "flac", "wav", "aac", "ogg", "m4a", "opus",
        "jpg", "jpeg", "png", "webp", "gif", "svg", "heic"
    )
    private val documentExtensions = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "txt", "md", "csv", "json", "xml", "epub", "html"
    )
    private val archiveExtensions = setOf(
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "iso", "tgz"
    )
    private val programExtensions = setOf(
        "apk", "aab", "exe", "msi", "dmg", "deb", "rpm", "appimage", "bin", "safetensors", "gguf", "onnx"
    )

    fun categorizeFile(fileName: String, mimeType: String?): FileCategory {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext in mediaExtensions) return FileCategory.MEDIA
        if (ext in documentExtensions) return FileCategory.DOCUMENTS
        if (ext in archiveExtensions) return FileCategory.ARCHIVES
        if (ext in programExtensions) return FileCategory.PROGRAMS

        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        return when {
            mime.startsWith("video/") || mime.startsWith("audio/") || mime.startsWith("image/") -> FileCategory.MEDIA
            mime.startsWith("text/") || mime.contains("pdf") || mime.contains("document") || mime.contains("json") -> FileCategory.DOCUMENTS
            mime.contains("zip") || mime.contains("compressed") || mime.contains("archive") || mime.contains("tar") -> FileCategory.ARCHIVES
            mime.contains("android.package") || mime.contains("executable") -> FileCategory.PROGRAMS
            else -> FileCategory.OTHER
        }
    }

    fun extractFileName(
        url: String,
        contentDisposition: String? = null,
        mimeType: String? = null
    ): String {
        // 1. Check Content-Disposition filename* or filename
        if (!contentDisposition.isNullOrBlank()) {
            val utf8Match = Regex("""filename\*\s*=\s*(?:UTF-8''|utf-8'')([^;\r\n]+)""")
                .find(contentDisposition)
            if (utf8Match != null) {
                val decoded = runCatching {
                    URLDecoder.decode(utf8Match.groupValues[1].trim('"', ' '), "UTF-8")
                }.getOrNull()
                if (!decoded.isNullOrBlank()) return sanitizeFileName(decoded)
            }
            val standardMatch = Regex("""filename\s*=\s*"?([^";\r\n]+)"?""")
                .find(contentDisposition)
            if (standardMatch != null) {
                val name = standardMatch.groupValues[1].trim()
                if (name.isNotBlank()) return sanitizeFileName(name)
            }
        }

        // 2. Fallback to URL path segment
        val parsedUri = runCatching { Uri.parse(url) }.getOrNull()
        val lastSegment = parsedUri?.lastPathSegment
            ?.substringBefore('?')
            ?.substringBefore('#')
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }

        var candidate = if (!lastSegment.isNullOrBlank() && lastSegment != "/") {
            sanitizeFileName(lastSegment)
        } else {
            val host = parsedUri?.host?.replace(".", "_") ?: "prism"
            "download_${host}_${System.currentTimeMillis() % 10000}"
        }

        // 3. Append extension from MIME type if missing
        if (!candidate.contains('.') && !mimeType.isNullOrBlank()) {
            val cleanMime = mimeType.substringBefore(';').trim()
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(cleanMime)
            if (!ext.isNullOrBlank()) {
                candidate = "$candidate.$ext"
            }
        }
        return candidate
    }

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_").trim()
        return cleaned.ifBlank { "prism_download_${System.currentTimeMillis() % 10000}" }
    }

    fun inferMimeType(fileName: String, headerMime: String?): String {
        val cleanHeader = headerMime?.substringBefore(';')?.trim()
        if (!cleanHeader.isNullOrBlank() && cleanHeader != "application/octet-stream") {
            return cleanHeader
        }
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext.isNotBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return cleanHeader ?: "application/octet-stream"
    }

    fun getDownloadsDirectory(context: Context): File {
        val dir = File(context.filesDir, "downloads")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun exportToPublicDownloads(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String
    ): Uri? {
        if (!sourceFile.exists()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PrismDM")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                null
            }
        } else {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", sourceFile)
        }
    }

    fun openFile(context: Context, file: File, mimeType: String): Boolean {
        if (!file.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open with").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        }.getOrDefault(false)
    }

    fun shareFile(context: Context, file: File, mimeType: String): Boolean {
        if (!file.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share file").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        }.getOrDefault(false)
    }

    fun isOnWifiOrEthernet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private val directDownloadExtensions = setOf(
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz",
        "iso", "img", "bin", "dmg", "exe", "msi", "apk", "aab", "deb", "rpm", "appimage",
        "torrent", "safetensors", "gguf", "onnx", "dat"
    )

    fun isDirectDownloadUrl(url: String): Boolean {
        val clean = url.trim()
        if (!clean.startsWith("http://", ignoreCase = true) &&
            !clean.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        val path = clean.substringBefore('?').substringBefore('#')
        val lastSeg = path.substringAfterLast('/', "")
        val ext = lastSeg.substringAfterLast('.', "").lowercase(Locale.US)
        return ext.isNotEmpty() && ext in directDownloadExtensions
    }

    fun extractUrlsFromText(text: String): List<String> {
        val urlRegex = Regex("""https?://[^\s<>"{}|\\^`\[\]]+""", RegexOption.IGNORE_CASE)
        return urlRegex.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')') }
            .distinct()
            .toList()
    }
}
