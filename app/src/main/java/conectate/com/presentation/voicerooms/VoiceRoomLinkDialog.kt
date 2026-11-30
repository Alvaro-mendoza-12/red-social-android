package conectate.com.presentation.voicerooms

import android.net.Uri
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import conectate.com.R
import kotlinx.coroutines.delay

internal fun isVoiceRoomWebLink(link: String): Boolean = runCatching {
    val uri=Uri.parse(link)
    uri.scheme?.lowercase() in listOf("https", "http") && !uri.host.isNullOrBlank()
}.getOrDefault(false)

/** Keeps shared links in the room, with visible loading, recovery and navigation. */
@Composable
internal fun VoiceRoomLinkDialog(link: String, onDismiss: () -> Unit) = key(link) {
    val validLink = isVoiceRoomWebLink(link)
    val initialHost = Uri.parse(link).host.orEmpty()
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(!validLink) }
    var rendererLost by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var currentHost by remember { mutableStateOf(initialHost) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val dismissLatest by rememberUpdatedState(onDismiss)
    fun disposePreview(rendererAvailable: Boolean = true) {
        val page = webView ?: return
        webView = null
        if (rendererAvailable) {
            page.stopLoading()
            page.webChromeClient = null
        }
        (page.parent as? ViewGroup)?.removeView(page)
        page.destroy()
    }
    fun closePreview() {
        disposePreview()
        dismissLatest()
    }
    fun retry() {
        failed = false
        progress = 0
        loadGeneration++
        if (rendererLost) {
            currentHost = initialHost
            rendererLost = false
        } else webView?.reload()
    }
    DisposableEffect(lifecycle, link) {
        var dismissed = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (!dismissed && (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE ||
                    event == androidx.lifecycle.Lifecycle.Event.ON_STOP)) {
                dismissed = true
                // This is a temporary external-page preview. Destroying it on
                // dismissal stops HTML media, iframe players and Web Audio too;
                // WebView.onPause alone does not stop JavaScript playback.
                // Background recomposition can be suspended. Release on the
                // lifecycle thread immediately, before asking Compose to close.
                closePreview()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val failLoad = { failed=true; progress=100 }
    LaunchedEffect(link,loadGeneration,failed) {
        if (!failed) {
            delay(20_000)
            if(progress<100) { webView?.stopLoading(); failLoad() }
        }
    }
    DisposableEffect(link) {
        onDispose {
            disposePreview()
        }
    }
    Dialog(onDismissRequest = ::closePreview, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { if (canGoBack && webView != null) webView?.goBack() else closePreview() }
        Surface(Modifier.padding(16.dp).widthIn(max=640.dp).fillMaxWidth().fillMaxHeight(0.86f),shape=RoundedCornerShape(20.dp)) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={ webView?.goBack() },enabled=canGoBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack,stringResource(R.string.room_link_back))
                    }
                    Text(currentHost,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    IconButton(onClick = ::retry, enabled = validLink) {
                        Icon(Icons.Default.Refresh,stringResource(R.string.room_link_retry))
                    }
                    IconButton(onClick = ::closePreview) { Icon(Icons.Default.Close,stringResource(R.string.room_link_close)) }
                }
                if(progress<100 && !failed) {
                    LinearProgressIndicator(progress={ progress/100f },modifier=Modifier.fillMaxWidth().testTag("room_link_loading"))
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (validLink && !rendererLost) AndroidView(factory={ context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled=true
                            settings.domStorageEnabled=true
                            settings.allowFileAccess=false
                            settings.allowContentAccess=false
                            settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webChromeClient=object: WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    if (view != null && view === webView) progress = newProgress
                                }
                            }
                            webViewClient=object: WebViewClient() {
                                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                    if (view === webView) {
                                        disposePreview(rendererAvailable = false)
                                        rendererLost = true
                                        canGoBack = false
                                        failLoad()
                                    }
                                    return true
                                }

                                override fun shouldOverrideUrlLoading(view: WebView?,request: WebResourceRequest?): Boolean {
                                    val allowed=request?.url?.toString()?.let(::isVoiceRoomWebLink)==true
                                    if (view !== webView || view == null) return true
                                    if(!allowed && request?.isForMainFrame==true) failLoad()
                                    return !allowed
                                }
                                override fun onPageStarted(view: WebView?,url: String?,favicon: android.graphics.Bitmap?) {
                                    if (view == null || view !== webView) return
                                    failed=false; progress=0; loadGeneration++
                                    currentHost=Uri.parse(url.orEmpty()).host.orEmpty()
                                    canGoBack=view.canGoBack()
                                }
                                override fun onPageFinished(view: WebView?,url: String?) {
                                    if (view == null || view !== webView) return
                                    progress=100; canGoBack=view.canGoBack()
                                }
                                override fun onReceivedError(view: WebView?,request: WebResourceRequest?,error: WebResourceError?) {
                                    if (view != null && view === webView && request?.isForMainFrame == true) failLoad()
                                }
                                override fun onReceivedHttpError(view: WebView?,request: WebResourceRequest?,errorResponse: WebResourceResponse?) {
                                    if (view != null && view === webView && request?.isForMainFrame == true) failLoad()
                                }
                            }
                            webView=this
                            loadUrl(link)
                        }
                    },modifier=Modifier.fillMaxSize().alpha(if(failed) 0f else 1f))
                    if(failed) {
                        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.surface) {
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp,Alignment.CenterVertically),horizontalAlignment=Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.room_link_error),style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("room_link_error"))
                                Text(stringResource(R.string.room_link_error_hint))
                                Button(onClick = ::retry, enabled = validLink, modifier = Modifier.testTag("room_link_retry")) {
                                    Text(stringResource(R.string.room_link_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
