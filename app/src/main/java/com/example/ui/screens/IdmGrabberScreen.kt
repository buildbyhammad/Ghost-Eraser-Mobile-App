package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.media.MediaSnifferParser
import com.example.media.SniffedMediaCandidate
import com.example.ui.components.FullScreenStreamPreviewDialog
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPrimaryButton
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MutedMauve
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.OnCrimson
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.SoftEmerald
import com.example.ui.theme.VelvetOxblood
import com.example.ui.theme.WarmPorcelain
import com.example.ui.viewmodel.HubViewModel
import java.util.concurrent.atomic.AtomicReference

private data class PlatformQuickLink(val name: String, val url: String)

private val QUICK_PLATFORMS = listOf(
    PlatformQuickLink("YouTube", "https://m.youtube.com/shorts"),
    PlatformQuickLink("TikTok", "https://www.tiktok.com"),
    PlatformQuickLink("Instagram", "https://www.instagram.com"),
    PlatformQuickLink("Douyin", "https://www.douyin.com"),
    PlatformQuickLink("RedNote", "https://www.xiaohongshu.com"),
    PlatformQuickLink("Kuaishou", "https://www.kuaishou.com"),
    PlatformQuickLink("X", "https://x.com"),
    PlatformQuickLink("Facebook", "https://m.facebook.com"),
    PlatformQuickLink("Bilibili", "https://m.bilibili.com")
)

private class WebViewSnifferBridge(
    private val onUrlSniffed: (url: String, title: String, mime: String) -> Unit,
    private val onPageUrlChanged: (url: String, title: String) -> Unit
) {
    @JavascriptInterface
    fun onMediaFound(url: String?, title: String?, mime: String?) {
        val safeUrl = url?.trim().orEmpty()
        if (!safeUrl.startsWith("http://") && !safeUrl.startsWith("https://")) return
        if (MediaSnifferParser.isLikelyVideoStream(safeUrl, mime)) {
            onUrlSniffed(safeUrl, title.orEmpty(), mime ?: "video/mp4")
        }
    }

    @JavascriptInterface
    fun onUrlChanged(url: String?, title: String?) {
        val safeUrl = url?.trim().orEmpty()
        if (safeUrl.startsWith("http://") || safeUrl.startsWith("https://")) {
            onPageUrlChanged(safeUrl, title.orEmpty())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdmGrabberScreen(
    viewModel: HubViewModel,
    onNavigateToQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val backendStatus by viewModel.backendStatus.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    var showStreamsSheet by remember { mutableStateOf(false) }

    fun submitLink(raw: String) {
        focusManager.clearFocus()
        viewModel.submitVideoLink(raw)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 96.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(
                text = "Capture Video",
                style = MaterialTheme.typography.headlineMedium,
                color = WarmPorcelain
            )

            // Centered, Perfectly Aligned Liquid Glass Search Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(VelvetOxblood.copy(alpha = 0.90f), SmokedMaroon.copy(alpha = 0.96f))
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.30f),
                                RoseBlush.copy(alpha = 0.22f),
                                Color.White.copy(alpha = 0.06f)
                            )
                        ),
                        shape = RoundedCornerShape(30.dp)
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 18.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        tint = RoseBlush,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = stringResource(R.string.grab_placeholder),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MutedMauve,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = WarmPorcelain),
                            cursorBrush = SolidColor(LiquidCrimson),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { submitLink(inputText) }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("idm_url_omnibox")
                        )
                    }

                    if (inputText.isNotEmpty()) {
                        IconButton(
                            onClick = { inputText = "" },
                            modifier = Modifier.testTag("capture_clear_input")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear link", tint = MutedMauve, modifier = Modifier.size(18.dp))
                        }
                    }

                    IconButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clip.isNotBlank()) {
                                inputText = clip.trim()
                                submitLink(clip)
                            } else {
                                viewModel.showBanner("Clipboard is empty")
                            }
                        },
                        modifier = Modifier.testTag("idm_paste_button")
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste link", tint = ChampagneGold, modifier = Modifier.size(19.dp))
                    }

                    LiquidGlassPrimaryButton(
                        onClick = { submitLink(inputText) },
                        enabled = !uiState.isExtractingBackend,
                        height = 48.dp,
                        modifier = Modifier.testTag("idm_go_button")
                    ) {
                        if (uiState.isExtractingBackend) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = OnCrimson, strokeWidth = 2.dp)
                        } else {
                            Text("Go", style = MaterialTheme.typography.labelLarge, color = OnCrimson, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Symmetric 2x3 Platform Grid -> Opens Fullscreen Mobile View
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QUICK_PLATFORMS.chunked(3).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { platform ->
                            LiquidGlassCard(
                                cornerRadius = 18.dp,
                                elevated = true,
                                onClick = { viewModel.openPlatformFullscreen(platform.name, platform.url) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("platform_chip_${platform.name.lowercase()}")
                            ) {
                                Text(
                                    text = platform.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = WarmPorcelain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Full-Screen Mobile View when tapping a Platform button or resolving a social share link
    val activePlatformUrl = uiState.activePlatformUrl
    if (!activePlatformUrl.isNullOrBlank()) {
        FullScreenPlatformMobileDialog(
            initialUrl = activePlatformUrl,
            platformTitle = uiState.activePlatformTitle,
            detectedStreams = uiState.detectedStreams,
            isColabOnline = backendStatus.isOnline,
            isExtractingBackend = uiState.isExtractingBackend,
            onStreamSniffed = viewModel::registerSniffedStream,
            onPreviewStream = viewModel::openFullscreenPreview,
            onOpenSizesSheet = { showStreamsSheet = true },
            onCloudExtract = viewModel::tryCloudExtractFallback,
            onDismiss = viewModel::closePlatformFullscreen
        )
    }

    // TikTok / Reels / Shorts-Style Fullscreen Video Preview + Size/Format Picker
    uiState.previewCandidate?.let { selected ->
        FullScreenStreamPreviewDialog(
            candidates = uiState.detectedStreams.ifEmpty { listOf(selected) },
            selectedCandidate = selected,
            isPreparingDownload = uiState.isPreparingColabDownload,
            onSelectCandidate = viewModel::selectPreviewVariant,
            onDownloadSelected = { chosen ->
                viewModel.startCaptureDownloadFromCandidate(chosen, onQueued = onNavigateToQueue)
            },
            onDismiss = viewModel::closeFullscreenPreview
        )
    }

    // Multi-Size / Multi-Format Bottom Sheet
    if (showStreamsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showStreamsSheet = false },
            sheetState = sheetState,
            containerColor = SmokedMaroon,
            contentColor = WarmPorcelain,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Select Quality", style = MaterialTheme.typography.titleLarge, color = WarmPorcelain)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    uiState.detectedStreams.forEachIndexed { index, candidate ->
                        LiquidGlassCard(
                            cornerRadius = 18.dp,
                            elevated = true,
                            onClick = {
                                showStreamsSheet = false
                                viewModel.openFullscreenPreview(candidate)
                            },
                            contentPadding = PaddingValues(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = candidate.qualityLabel,
                                            style = MonoBadgeStyle,
                                            color = RoseBlush,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(CrimsonContainer)
                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                        Text(
                                            text = candidate.formatLabel,
                                            style = MonoBadgeStyle,
                                            color = SoftEmerald,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(ObsidianNoir)
                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                        if (candidate.estimatedBytes > 0L) {
                                            Text(
                                                text = formatStreamBytes(candidate.estimatedBytes),
                                                style = MonoBadgeStyle,
                                                color = ChampagneGold
                                            )
                                        }
                                    }
                                    Text(
                                        text = candidate.title.ifBlank { "Video ${index + 1}" },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = WarmPorcelain,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                LiquidGlassPrimaryButton(
                                    onClick = {
                                        viewModel.startCaptureDownloadFromCandidate(candidate, onQueued = onNavigateToQueue)
                                        showStreamsSheet = false
                                    },
                                    height = 48.dp,
                                    modifier = Modifier.testTag("download_candidate_$index")
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = "Download", tint = OnCrimson, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun FullScreenPlatformMobileDialog(
    initialUrl: String,
    platformTitle: String,
    detectedStreams: List<SniffedMediaCandidate>,
    isColabOnline: Boolean,
    isExtractingBackend: Boolean,
    onStreamSniffed: (SniffedMediaCandidate) -> Unit,
    onPreviewStream: (SniffedMediaCandidate) -> Unit,
    onOpenSizesSheet: () -> Unit,
    onCloudExtract: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var currentUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var pageTitle by remember(platformTitle) { mutableStateOf(platformTitle) }
    val safeUrlRef = remember(initialUrl) { AtomicReference(initialUrl) }
    val safeTitleRef = remember(platformTitle) { AtomicReference(platformTitle) }
    var pageProgress by remember { mutableIntStateOf(0) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.apply {
                stopLoading()
                destroy()
            }
            webViewRef.value = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianNoir)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Minimal Frosted Fullscreen Mobile Browser Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SmokedMaroon)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("fullscreen_platform_close")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = WarmPorcelain, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { webViewRef.value?.goBack() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = WarmPorcelain, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { webViewRef.value?.goForward() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward", tint = WarmPorcelain, modifier = Modifier.size(19.dp))
                    }
                    Text(
                        text = pageTitle.ifBlank { platformTitle },
                        style = MaterialTheme.typography.titleSmall,
                        color = WarmPorcelain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp)
                    )
                    IconButton(onClick = { webViewRef.value?.reload() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload", tint = WarmPorcelain, modifier = Modifier.size(19.dp))
                    }
                    if (isColabOnline) {
                        IconButton(
                            onClick = { onCloudExtract(currentUrl) },
                            modifier = Modifier.testTag("browser_cloud_extract")
                        ) {
                            if (isExtractingBackend) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = ChampagneGold, strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Bolt, contentDescription = "Extract via Colab", tint = ChampagneGold, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                    IconButton(
                        onClick = { webViewRef.value?.evaluateJavascript(MediaSnifferParser.SNIFFER_JS, null) },
                        modifier = Modifier.testTag("browser_rescan_button")
                    ) {
                        Icon(Icons.Rounded.Radar, contentDescription = "Scan video", tint = RoseBlush, modifier = Modifier.size(19.dp))
                    }
                }

                if (pageProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { pageProgress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = LiquidCrimson,
                        trackColor = ObsidianNoir
                    )
                }

                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            isVerticalScrollBarEnabled = false
                            isHorizontalScrollBarEnabled = false
                            overScrollMode = View.OVER_SCROLL_NEVER

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                userAgentString = MediaSnifferParser.MOBILE_CHROME_UA
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                allowFileAccess = false
                                allowContentAccess = false
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                cacheMode = WebSettings.LOAD_DEFAULT
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                            addJavascriptInterface(
                                WebViewSnifferBridge(
                                    onUrlSniffed = { foundUrl, foundTitle, foundMime ->
                                        val ref = safeUrlRef.get().orEmpty()
                                        val latestTitle = safeTitleRef.get().orEmpty()
                                        val cookies = runCatching { CookieManager.getInstance().getCookie(foundUrl) }.getOrNull().orEmpty()
                                        onStreamSniffed(
                                            SniffedMediaCandidate(
                                                url = foundUrl,
                                                title = foundTitle.ifBlank { latestTitle }.ifBlank { "${MediaSnifferParser.detectPlatform(ref)} Clip" },
                                                platform = MediaSnifferParser.detectPlatform(ref),
                                                mimeType = foundMime,
                                                referer = ref,
                                                cookieHeader = cookies,
                                                userAgent = MediaSnifferParser.MOBILE_CHROME_UA,
                                                isHls = MediaSnifferParser.isHlsUrl(foundUrl)
                                            )
                                        )
                                    },
                                    onPageUrlChanged = { updatedUrl, updatedTitle ->
                                        safeUrlRef.set(updatedUrl)
                                        if (updatedTitle.isNotBlank()) safeTitleRef.set(updatedTitle)
                                        post {
                                            currentUrl = updatedUrl
                                            if (updatedTitle.isNotBlank()) pageTitle = updatedTitle
                                        }
                                    }
                                ),
                                "GhostIdmBridge"
                            )

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    pageProgress = newProgress
                                }

                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) {
                                        pageTitle = title
                                        safeTitleRef.set(title)
                                    }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase() ?: return true
                                    return scheme != "http" && scheme != "https"
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    super.doUpdateVisitedHistory(view, url, isReload)
                                    if (!url.isNullOrBlank() && (url.startsWith("http://") || url.startsWith("https://"))) {
                                        currentUrl = url
                                        safeUrlRef.set(url)
                                    }
                                }

                                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                    val reqUrl = request?.url?.toString().orEmpty()
                                    val accept = request?.requestHeaders?.get("Accept")
                                    if (MediaSnifferParser.isLikelyVideoStream(reqUrl, accept)) {
                                        val ref = request?.requestHeaders?.get("Referer") ?: safeUrlRef.get().orEmpty()
                                        val latestTitle = safeTitleRef.get().orEmpty()
                                        val cookies = runCatching { CookieManager.getInstance().getCookie(reqUrl) }.getOrNull().orEmpty()
                                        onStreamSniffed(
                                            SniffedMediaCandidate(
                                                url = reqUrl,
                                                title = latestTitle.ifBlank { "${MediaSnifferParser.detectPlatform(ref)} Clip" },
                                                platform = MediaSnifferParser.detectPlatform(ref),
                                                mimeType = if (MediaSnifferParser.isHlsUrl(reqUrl)) "application/x-mpegURL" else "video/mp4",
                                                referer = ref,
                                                cookieHeader = cookies,
                                                userAgent = MediaSnifferParser.MOBILE_CHROME_UA,
                                                isHls = MediaSnifferParser.isHlsUrl(reqUrl)
                                            )
                                        )
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (!url.isNullOrBlank()) {
                                        currentUrl = url
                                        safeUrlRef.set(url)
                                    }
                                    view?.evaluateJavascript(MediaSnifferParser.SNIFFER_JS, null)
                                }
                            }

                            webViewRef.value = this
                            loadUrl(initialUrl)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }

            // Always-visible Floating Download Bar in fullscreen mobile browser (works for YouTube Shorts + all platforms!)
            AnimatedVisibility(
                visible = true,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                val isShort = currentUrl.contains("/shorts/", ignoreCase = true)
                if (detectedStreams.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidGlassPrimaryButton(
                            onClick = { detectedStreams.firstOrNull()?.let(onPreviewStream) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("idm_detected_streams_pill")
                        ) {
                            Icon(Icons.Rounded.PlayCircle, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Download Video (${detectedStreams.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = OnCrimson,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        LiquidGlassCard(
                            cornerRadius = 50.dp,
                            elevated = true,
                            accentTint = ChampagneGold,
                            onClick = onOpenSizesSheet,
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("capture_formats_sheet_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 14.dp)
                                    .align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.Tune, contentDescription = "Quality", tint = ChampagneGold, modifier = Modifier.size(18.dp))
                                Text("Quality", style = MonoBadgeStyle, color = WarmPorcelain)
                            }
                        }
                    }
                } else {
                    LiquidGlassPrimaryButton(
                        onClick = {
                            val liveUrl = webViewRef.value?.url?.takeIf { it.startsWith("http") } ?: currentUrl
                            onCloudExtract(liveUrl)
                        },
                        enabled = !isExtractingBackend,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("idm_universal_grab_button")
                    ) {
                        if (isExtractingBackend) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = OnCrimson, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Extracting HD Video...",
                                style = MaterialTheme.typography.titleSmall,
                                color = OnCrimson,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Icon(Icons.Rounded.Download, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isShort && isColabOnline -> "Download YouTube Short (HD)"
                                    isShort -> "Download YouTube Short"
                                    isColabOnline -> "Download Video (Colab HD)"
                                    else -> "Download This Video"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = OnCrimson,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatStreamBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    return "%.1f MB".format(mb)
}
