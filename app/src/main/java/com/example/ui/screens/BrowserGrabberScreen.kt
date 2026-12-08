package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.engine.SegmentedDownloadEngine
import com.example.ui.GrabbedLink
import com.example.ui.components.CategoryIconBadge
import com.example.util.FileUtils
import org.json.JSONArray

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserGrabberScreen(
    currentUrl: String,
    grabbedLinks: List<GrabbedLink>,
    onUrlChanged: (String) -> Unit,
    onLinksGrabbed: (List<String>) -> Unit,
    onInterceptDownload: (String) -> Unit,
    onBatchDownload: (List<String>) -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    var addressInput by remember(currentUrl) { mutableStateOf(currentUrl) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var showGrabbedSheet by remember { mutableStateOf(false) }

    val bookmarks = remember {
        listOf(
            R.string.bookmark_google to SegmentedDownloadEngine.GOOGLE_HOME_URL,
            R.string.bookmark_debian_mirrors to "https://cdimage.debian.org/debian-cd/current/amd64/iso-cd/",
            R.string.bookmark_github_releases to "https://github.com/explore"
        )
    }

    fun navigateInput(raw: String) {
        val resolved = SegmentedDownloadEngine.resolveBrowserInput(raw)
        focusManager.clearFocus()
        if (FileUtils.isDirectDownloadUrl(resolved)) {
            onInterceptDownload(resolved)
        } else {
            addressInput = resolved
            onUrlChanged(resolved)
            webViewRef?.loadUrl(resolved)
        }
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Google Search Omnibox & Navigation Controls
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        singleLine = true,
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (addressInput.isNotEmpty()) {
                                    IconButton(
                                        onClick = { addressInput = "" },
                                        modifier = Modifier.testTag("browser_clear_address_button")
                                    ) {
                                        Icon(
                                            Icons.Rounded.Clear,
                                            contentDescription = stringResource(R.string.cd_clear_url),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { navigateInput(addressInput) },
                                    modifier = Modifier.testTag("browser_go_button")
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = stringResource(R.string.cd_search_web),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        },
                        placeholder = { Text(stringResource(R.string.browser_url_placeholder)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { navigateInput(addressInput) },
                            onGo = { navigateInput(addressInput) }
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("browser_address_input")
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(
                            onClick = { webViewRef?.goBack() },
                            enabled = canGoBack,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("browser_back_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back)
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.goForward() },
                            enabled = canGoForward,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("browser_forward_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = stringResource(R.string.cd_forward)
                            )
                        }
                        IconButton(
                            onClick = { navigateInput(SegmentedDownloadEngine.GOOGLE_HOME_URL) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("browser_home_button")
                        ) {
                            Icon(
                                Icons.Rounded.Home,
                                contentDescription = stringResource(R.string.cd_home_google)
                            )
                        }
                        IconButton(
                            onClick = {
                                if (isLoading) webViewRef?.stopLoading() else webViewRef?.reload()
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("browser_refresh_button")
                        ) {
                            Icon(
                                if (isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.cd_reload_page)
                            )
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(bookmarks) { (titleRes, url) ->
                                AssistChip(
                                    onClick = { navigateInput(url) },
                                    label = { Text(stringResource(titleRes)) }
                                )
                            }
                        }
                    }

                    if (isLoading && loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Embedded WebView with automatic DownloadListener + Direct File Interception + JS Link Extractor
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                                isLoading = newProgress < 100
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                isLoading = true
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                                if (!url.isNullOrBlank()) {
                                    addressInput = url
                                    onUrlChanged(url)
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                                view?.evaluateJavascript(
                                    "(function(){var a=document.querySelectorAll('a[href]');var out=[];for(var i=0;i<a.length;i++){out.push(a[i].href);}return JSON.stringify(out);})();"
                                ) { rawJson ->
                                    if (!rawJson.isNullOrBlank() && rawJson != "null") {
                                        val links = parseJsonStringList(rawJson)
                                        onLinksGrabbed(links)
                                    }
                                }
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val targetUrl = request?.url?.toString()
                                if (!targetUrl.isNullOrBlank() &&
                                    request.isForMainFrame &&
                                    FileUtils.isDirectDownloadUrl(targetUrl)
                                ) {
                                    onInterceptDownload(targetUrl)
                                    return true
                                }
                                return false
                            }
                        }

                        setDownloadListener { downloadUrl, _, _, _, _ ->
                            if (!downloadUrl.isNullOrBlank()) {
                                onInterceptDownload(downloadUrl)
                            }
                        }

                        loadUrl(currentUrl)
                        webViewRef = this
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }

        // Grabbed Links Floating Action Pill
        if (grabbedLinks.isNotEmpty()) {
            ExtendedFloatingActionButton(
                onClick = { showGrabbedSheet = true },
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
                    .testTag("grabbed_links_fab")
            ) {
                BadgedBox(
                    badge = {
                        Badge(containerColor = MaterialTheme.colorScheme.primary) {
                            Text(grabbedLinks.size.toString())
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = stringResource(R.string.cd_captured_links))
                }
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.grabbed_links_label))
            }
        }
    }

    if (showGrabbedSheet) {
        GrabbedLinksSheet(
            links = grabbedLinks,
            onDownloadSelected = { selectedUrls ->
                onBatchDownload(selectedUrls)
                showGrabbedSheet = false
            },
            onDismiss = { showGrabbedSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GrabbedLinksSheet(
    links: List<GrabbedLink>,
    onDownloadSelected: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selectedUrls = remember(links) {
        mutableStateListOf<String>().apply {
            addAll(links.take(1).map { it.url })
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.captured_links_title, links.size),
                    style = MaterialTheme.typography.titleLarge
                )
                AssistChip(
                    onClick = {
                        if (selectedUrls.size == links.size) {
                            selectedUrls.clear()
                        } else {
                            selectedUrls.clear()
                            selectedUrls.addAll(links.map { it.url })
                        }
                    },
                    label = {
                        Text(
                            if (selectedUrls.size == links.size) {
                                stringResource(R.string.clear_all)
                            } else {
                                stringResource(R.string.select_all)
                            }
                        )
                    }
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(links, key = { it.url }) { link ->
                    val checked = selectedUrls.contains(link.url)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                if (checked) selectedUrls.remove(link.url) else selectedUrls.add(link.url)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    if (it) selectedUrls.add(link.url) else selectedUrls.remove(link.url)
                                }
                            )
                            CategoryIconBadge(category = link.category)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = link.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = link.url,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { onDownloadSelected(selectedUrls.toList()) },
                enabled = selectedUrls.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("queue_grabbed_links_button")
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.queue_selected_count, selectedUrls.size))
            }
        }
    }
}

private fun parseJsonStringList(raw: String): List<String> {
    return runCatching {
        // WebView evaluateJavascript returns a JSON-encoded string literal
        val unwrapped = if (raw.startsWith("\"") && raw.endsWith("\"")) {
            org.json.JSONTokener(raw).nextValue() as String
        } else {
            raw
        }
        val arr = JSONArray(unwrapped)
        (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
    }.getOrDefault(emptyList())
}
