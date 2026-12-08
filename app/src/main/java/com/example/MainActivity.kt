package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.AppThemeMode
import com.example.ui.PrismViewModel
import com.example.ui.screens.BrowserGrabberScreen
import com.example.ui.screens.DownloadDetailSheet
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.EngineSettingsScreen
import com.example.ui.screens.NewDownloadSheet
import com.example.ui.screens.TelemetryScreen
import com.example.ui.theme.PrismTheme
import com.example.util.FileUtils
import com.example.util.LocaleHelper
import kotlinx.coroutines.launch
import java.io.File

enum class PrismDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    DOWNLOADS("downloads", R.string.nav_downloads, Icons.Rounded.Download, Icons.Outlined.Download),
    BROWSER("browser", R.string.nav_grabber, Icons.Rounded.Public, Icons.Outlined.Public),
    TELEMETRY("telemetry", R.string.nav_telemetry, Icons.Rounded.Speed, Icons.Outlined.Speed),
    SETTINGS("settings", R.string.nav_settings, Icons.Rounded.Tune, Icons.Outlined.Tune)
}

class MainActivity : ComponentActivity() {

    private val viewModel: PrismViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val darkTheme = when (uiState.settings.themeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            val baseContext = LocalContext.current
            val sysConfig = LocalConfiguration.current
            val appLanguage = uiState.settings.appLanguage
            val localizedContext = remember(baseContext, appLanguage, sysConfig) {
                LocaleHelper.createLocalizedContext(baseContext, appLanguage)
            }
            val layoutDirection = remember(appLanguage, sysConfig) {
                LocaleHelper.layoutDirection(appLanguage, sysConfig)
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalLayoutDirection provides layoutDirection,
                LocalActivityResultRegistryOwner provides this@MainActivity,
                LocalOnBackPressedDispatcherOwner provides this@MainActivity
            ) {
                PrismTheme(darkTheme = darkTheme) {
                    PrismRootApp(viewModel = viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared ->
                    viewModel.setIncomingSharedText(shared)
                }
            }
            Intent.ACTION_VIEW -> {
                intent.dataString?.let { url ->
                    viewModel.setIncomingSharedText(url)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrismRootApp(viewModel: PrismViewModel) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: PrismDestination.DOWNLOADS.route

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showNewDownloadSheet by remember { mutableStateOf(false) }
    var prefillUrl by remember { mutableStateOf<String?>(null) }

    // Android 13+ notification runtime permission for foreground download progress
    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun navigateToDownloads() {
        if (currentRoute != PrismDestination.DOWNLOADS.route) {
            navController.navigate(PrismDestination.DOWNLOADS.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(uiState.pendingSharedUrl) {
        uiState.pendingSharedUrl?.let { url ->
            prefillUrl = url
            viewModel.probeUrl(url)
            showNewDownloadSheet = true
            navigateToDownloads()
            viewModel.consumePendingSharedUrl()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 680.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                val activeDest = PrismDestination.entries.firstOrNull { it.route == currentRoute }
                    ?: PrismDestination.DOWNLOADS
                TopAppBar(
                    title = {
                        Text(
                            text = if (activeDest == PrismDestination.DOWNLOADS) {
                                stringResource(R.string.app_name)
                            } else {
                                stringResource(activeDest.labelRes)
                            },
                            style = MaterialTheme.typography.headlineSmall
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        PrismDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(dest.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag("nav_tab_${dest.route}")
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (currentRoute == PrismDestination.DOWNLOADS.route) {
                    FloatingActionButton(
                        onClick = {
                            prefillUrl = null
                            showNewDownloadSheet = true
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("fab_new_download")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.action_add_download)
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        PrismDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(dest.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag("rail_tab_${dest.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = PrismDestination.DOWNLOADS.route,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(PrismDestination.DOWNLOADS.route) {
                        DownloadsScreen(
                            uiState = uiState,
                            onQueueFilterSelected = viewModel::setQueueFilter,
                            onCategoryFilterSelected = viewModel::setCategoryFilter,
                            onSearchQueryChange = viewModel::setSearchQuery,
                            onOpenAddSheet = {
                                prefillUrl = null
                                showNewDownloadSheet = true
                            },
                            onPauseAll = viewModel::pauseAll,
                            onResumeAll = viewModel::resumeAll,
                            onPauseTask = viewModel::pauseDownload,
                            onResumeTask = viewModel::resumeDownload,
                            onPrioritizeTask = viewModel::prioritizeAndStartNow,
                            onToggleWifiOnly = viewModel::setWifiOnly,
                            onOpenFile = { item ->
                                val ok = FileUtils.openFile(
                                    context,
                                    File(item.task.localPath),
                                    item.task.mimeType
                                )
                                if (!ok) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.msg_no_app_open)
                                        )
                                    }
                                }
                            },
                            onSelectTask = viewModel::selectDownload,
                            onDeleteTask = { id -> viewModel.deleteDownload(id, deleteFile = true) },
                            onClearCompleted = viewModel::clearCompleted
                        )
                    }

                    composable(PrismDestination.BROWSER.route) {
                        BrowserGrabberScreen(
                            currentUrl = uiState.browserCurrentUrl,
                            grabbedLinks = uiState.grabbedLinks,
                            onUrlChanged = viewModel::updateBrowserUrl,
                            onLinksGrabbed = viewModel::updateGrabbedLinks,
                            onInterceptDownload = { interceptedUrl ->
                                prefillUrl = interceptedUrl
                                viewModel.probeUrl(interceptedUrl)
                                showNewDownloadSheet = true
                                navigateToDownloads()
                            },
                            onBatchDownload = { urls ->
                                viewModel.importBatchLinks(urls.joinToString("\n"))
                                navigateToDownloads()
                            }
                        )
                    }

                    composable(PrismDestination.TELEMETRY.route) {
                        TelemetryScreen(uiState = uiState)
                    }

                    composable(PrismDestination.SETTINGS.route) {
                        EngineSettingsScreen(
                            uiState = uiState,
                            onSetDefaultThreads = viewModel::setDefaultThreads,
                            onSetMaxConcurrent = viewModel::setMaxConcurrent,
                            onSetGlobalSpeedLimit = viewModel::setGlobalSpeedLimitKbps,
                            onSetWifiOnly = viewModel::setWifiOnly,
                            onSetAutoExport = viewModel::setAutoExport,
                            onSetThemeMode = viewModel::setThemeMode,
                            onSetAppLanguage = viewModel::setAppLanguage
                        )
                    }
                }
            }
        }
    }

    if (showNewDownloadSheet) {
        NewDownloadSheet(
            initialUrl = prefillUrl,
            defaultThreads = uiState.settings.defaultThreads,
            probeState = uiState.probeState,
            onProbeUrl = viewModel::probeUrl,
            onResetProbe = viewModel::resetProbe,
            onStartDownload = { url, customFileName, threads, speedLimitKbps, priority ->
                viewModel.startDownload(url, customFileName, threads, speedLimitKbps, priority)
                navigateToDownloads()
            },
            onImportBatch = { rawText, threads, priority ->
                viewModel.importBatchLinks(rawText, threads, priority)
                navigateToDownloads()
            },
            onDismiss = {
                showNewDownloadSheet = false
                prefillUrl = null
            }
        )
    }

    val selectedDownload = uiState.downloads.firstOrNull { it.task.id == uiState.selectedDownloadId }
    if (selectedDownload != null) {
        DownloadDetailSheet(
            item = selectedDownload,
            metrics = uiState.liveMetrics[selectedDownload.task.id],
            isVerifyingHash = uiState.verifyingHashId == selectedDownload.task.id,
            onPause = { viewModel.pauseDownload(selectedDownload.task.id) },
            onResume = { viewModel.resumeDownload(selectedDownload.task.id) },
            onSetPriority = { prio -> viewModel.setDownloadPriority(selectedDownload.task.id, prio) },
            onPrioritizeNow = { viewModel.prioritizeAndStartNow(selectedDownload.task.id) },
            onOpenFile = {
                val ok = FileUtils.openFile(
                    context,
                    File(selectedDownload.task.localPath),
                    selectedDownload.task.mimeType
                )
                if (!ok) {
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            context.getString(R.string.msg_no_app_open)
                        )
                    }
                }
            },
            onShareFile = {
                FileUtils.shareFile(
                    context,
                    File(selectedDownload.task.localPath),
                    selectedDownload.task.mimeType
                )
            },
            onExportDownloads = { viewModel.exportToPublicDownloads(selectedDownload.task.id) },
            onVerifySha256 = { viewModel.verifySha256(selectedDownload.task.id) },
            onUpdateSpeedLimit = { kbps -> viewModel.updateTaskSpeedLimit(selectedDownload.task.id, kbps) },
            onDelete = { viewModel.deleteDownload(selectedDownload.task.id, deleteFile = true) },
            onDismiss = { viewModel.selectDownload(null) }
        )
    }
}
