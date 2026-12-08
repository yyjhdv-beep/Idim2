package com.example

import com.example.data.FileCategory
import com.example.engine.SegmentedDownloadEngine
import com.example.util.FileUtils
import com.example.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrismEngineUnitTest {

    @Test
    fun `buildSegments splits supported file into requested thread ranges without gaps`() {
        val total = 10_000_000L
        val segments = SegmentedDownloadEngine.buildSegments(
            downloadId = "dl-1",
            totalBytes = total,
            supportsRanges = true,
            requestedThreads = 8
        )
        assertEquals(8, segments.size)
        assertEquals(0L, segments.first().startByte)
        assertEquals(total - 1L, segments.last().endByte)
        for (i in 0 until segments.size - 1) {
            assertEquals(segments[i].endByte + 1L, segments[i + 1].startByte)
        }
        val summedBytes = segments.sumOf { it.segmentLength }
        assertEquals(total, summedBytes)
    }

    @Test
    fun `buildSegments falls back to single segment when ranges unsupported`() {
        val segments = SegmentedDownloadEngine.buildSegments(
            downloadId = "dl-2",
            totalBytes = 5_000_000L,
            supportsRanges = false,
            requestedThreads = 8
        )
        assertEquals(1, segments.size)
        assertEquals(0L, segments[0].startByte)
        assertEquals(4_999_999L, segments[0].endByte)
    }

    @Test
    fun `parseTotalFromContentRange extracts total bytes`() {
        assertEquals(10485760L, SegmentedDownloadEngine.parseTotalFromContentRange("bytes 0-0/10485760"))
        assertEquals(null, SegmentedDownloadEngine.parseTotalFromContentRange("bytes 0-0/*"))
    }

    @Test
    fun `extractUrlsFromText finds distinct http and https urls`() {
        val raw = """
            Download one: https://example.com/archive.zip,
            and two: http://cdn.test.org/video.mp4
            duplicate: https://example.com/archive.zip
        """.trimIndent()
        val urls = FileUtils.extractUrlsFromText(raw)
        assertEquals(
            listOf("https://example.com/archive.zip", "http://cdn.test.org/video.mp4"),
            urls
        )
    }

    @Test
    fun `categorizeFile maps extensions accurately`() {
        assertEquals(FileCategory.MEDIA, FileUtils.categorizeFile("movie.mkv", null))
        assertEquals(FileCategory.DOCUMENTS, FileUtils.categorizeFile("spec.pdf", null))
        assertEquals(FileCategory.ARCHIVES, FileUtils.categorizeFile("release.tar.gz", null))
        assertEquals(FileCategory.PROGRAMS, FileUtils.categorizeFile("model.safetensors", null))
    }

    @Test
    fun `formatBytes and formatSpeed format human readable strings`() {
        assertTrue(Formatters.formatBytes(1024L * 1024L).contains("1.0 MB"))
        assertTrue(Formatters.formatSpeed(2048L * 1024L).contains("2.0 MB/s"))
        assertEquals("1m 5s", Formatters.formatDuration(65L))
    }

    @Test
    fun `resolveBrowserInput converts queries to Google search and preserves URLs`() {
        assertEquals(
            SegmentedDownloadEngine.GOOGLE_HOME_URL,
            SegmentedDownloadEngine.resolveBrowserInput("   ")
        )
        assertEquals(
            "https://www.google.com/search?q=ubuntu+iso+download",
            SegmentedDownloadEngine.resolveBrowserInput("ubuntu iso download")
        )
        assertEquals(
            "https://www.google.com/search?q=debian",
            SegmentedDownloadEngine.resolveBrowserInput("debian")
        )
        assertEquals(
            "https://github.com/explore",
            SegmentedDownloadEngine.resolveBrowserInput("github.com/explore")
        )
        assertEquals(
            "https://example.com/archive.zip",
            SegmentedDownloadEngine.resolveBrowserInput("https://example.com/archive.zip")
        )
    }

    @Test
    fun `isDirectDownloadUrl detects archive and binary files accurately`() {
        assertTrue(FileUtils.isDirectDownloadUrl("https://cdn.example.com/files/release-1.0.zip?token=abc"))
        assertTrue(FileUtils.isDirectDownloadUrl("https://example.com/app.apk"))
        assertTrue(!FileUtils.isDirectDownloadUrl("https://www.google.com/search?q=download.zip"))
        assertTrue(!FileUtils.isDirectDownloadUrl("https://example.com/index.html"))
    }
}
