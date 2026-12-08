package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.unit.LayoutDirection
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.data.DownloadPriority
import com.example.data.DownloadStatus
import com.example.data.DownloadTaskEntity
import com.example.data.FileCategory
import com.example.data.PrismDatabase
import com.example.engine.SegmentedDownloadEngine
import com.example.service.DownloadForegroundService
import com.example.util.LocaleHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var db: PrismDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PrismDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Prism DM", appName)
    }

    @Test
    fun `insert and observe download task with segments in Room`() = runTest {
        val dao = db.downloadDao()
        val task = DownloadTaskEntity(
            id = "test-1",
            url = "https://example.com/10Mb.dat",
            fileName = "10Mb.dat",
            category = FileCategory.OTHER.name,
            localPath = "/tmp/10Mb.dat",
            totalBytes = 10_485_760L,
            supportsRanges = true,
            threadCount = 4,
            status = DownloadStatus.DOWNLOADING.name
        )
        val segments = SegmentedDownloadEngine.buildSegments(
            downloadId = task.id,
            totalBytes = task.totalBytes,
            supportsRanges = true,
            requestedThreads = 4
        )
        dao.upsertTask(task)
        dao.upsertSegments(segments)

        val loaded = dao.observeAllDownloadsWithSegments().first()
        assertEquals(1, loaded.size)
        assertEquals("10Mb.dat", loaded.first().task.fileName)
        assertEquals(4, loaded.first().sortedSegments.size)
    }

    @Test
    fun `queued downloads respect priority ordering and wifi pause flags`() = runTest {
        val dao = db.downloadDao()
        val lowTask = DownloadTaskEntity(
            id = "low",
            url = "https://example.com/low.zip",
            fileName = "low.zip",
            localPath = "/tmp/low.zip",
            status = DownloadStatus.QUEUED.name,
            priority = DownloadPriority.LOW.level,
            queueOrder = 1L
        )
        val normalTask = DownloadTaskEntity(
            id = "normal",
            url = "https://example.com/normal.zip",
            fileName = "normal.zip",
            localPath = "/tmp/normal.zip",
            status = DownloadStatus.QUEUED.name,
            priority = DownloadPriority.NORMAL.level,
            queueOrder = 2L
        )
        val highTask = DownloadTaskEntity(
            id = "high",
            url = "https://example.com/high.zip",
            fileName = "high.zip",
            localPath = "/tmp/high.zip",
            status = DownloadStatus.QUEUED.name,
            priority = DownloadPriority.HIGH.level,
            queueOrder = 3L
        )
        dao.upsertTask(lowTask)
        dao.upsertTask(normalTask)
        dao.upsertTask(highTask)

        val ordered = dao.getTasksByStatus(listOf(DownloadStatus.QUEUED.name))
        assertEquals(listOf("high", "normal", "low"), ordered.map { it.id })

        dao.updateTaskStatus(
            id = "normal",
            status = DownloadStatus.PAUSED.name,
            errorMessage = "Waiting for Wi-Fi connection",
            pausedForWifi = true
        )
        val wifiWaiting = dao.getTasksPausedForWifi()
        assertEquals(listOf("normal"), wifiWaiting.map { it.id })
    }

    @Test
    fun `foreground service creates progress and alert notification channels`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DownloadForegroundService.ensureNotificationChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNotNull(nm.getNotificationChannel(DownloadForegroundService.CHANNEL_ID))
        assertNotNull(nm.getNotificationChannel(DownloadForegroundService.ALERTS_CHANNEL_ID))
    }

    @Test
    fun `persian localization resolves fa strings and RTL layout direction`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val faContext = LocaleHelper.createLocalizedContext(context, AppLanguage.PERSIAN)
        assertEquals("پریزم DM", faContext.getString(R.string.app_name))
        assertEquals("دانلودها", faContext.getString(R.string.nav_downloads))
        assertEquals("تکمیل شده", faContext.getString(R.string.status_completed))
        assertTrue(LocaleHelper.isRtl(AppLanguage.PERSIAN, context.resources.configuration))
        assertEquals(
            LayoutDirection.Rtl,
            LocaleHelper.layoutDirection(AppLanguage.PERSIAN, context.resources.configuration)
        )
        assertFalse(LocaleHelper.isRtl(AppLanguage.ENGLISH, context.resources.configuration))
        assertEquals(
            LayoutDirection.Ltr,
            LocaleHelper.layoutDirection(AppLanguage.ENGLISH, context.resources.configuration)
        )
    }

    @Test
    fun `main activity launches and composes without ActivityResultRegistryOwner error`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)
        val wrapped = LocaleHelper.createLocalizedContext(activity, AppLanguage.PERSIAN)
        assertEquals("پریزم DM", wrapped.getString(R.string.app_name))
        assertEquals(activity, (wrapped as? android.content.ContextWrapper)?.baseContext)
        controller.pause().stop().destroy()
    }
}
