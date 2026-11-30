package conectate.com.presentation.gaming

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import conectate.com.data.gaming.PlayMatchApiException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayInputStream

private const val gameHost = "appassets.androidplatform.net"
private const val gamePage = "/board-games.html"
private val contentTypes = mapOf(
    gamePage to "text/html",
    "/board-games.css" to "text/css",
    "/board-center.css" to "text/css",
    "/board-cover-atlas.webp" to "image/webp",
    "/board-strategy-atlas.webp" to "image/webp",
    "/board-games.js" to "text/javascript",
    "/board-online.js" to "text/javascript",
    "/board-match.js" to "text/javascript",
    "/board-bot.js" to "text/javascript",
    "/board-rules.js" to "text/javascript",
    "/chess-1.4.0.js" to "text/javascript",
)

private fun permittedOrigin(uri: Uri): Boolean =
    uri.scheme == "https" && uri.encodedAuthority == gameHost

private data class BoardLocation(val resumeId: String?, val invitationId: String?)

private fun closeBoardChannel(view: WebView) {
    val port = view.tag as? WebMessagePort
    view.tag = null
    runCatching { port?.close() }
}

@Composable
internal fun BoardGamesScreen(
    onBack: () -> Unit,
    request: suspend (method: String, path: String, body: String) -> Result<String>,
    resumeRoomId: String? = null,
    invitationRoomId: String? = null,
    onOpenOpponent: (roomId: String, userId: String) -> Unit = { _, _ -> },
) {
    var location by remember { mutableStateOf(BoardLocation(resumeRoomId, invitationRoomId)) }
    var rendererLost by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(PlayMatchColors.Background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, if (invitationRoomId != null) "Volver" else "Volver a Juegos", tint = PlayMatchColors.White)
            }
            Text("Juegos", color = PlayMatchColors.White, style = MaterialTheme.typography.titleMedium)
        }
        val body = Modifier.fillMaxWidth().weight(1f)
        if (rendererLost) {
            Box(body.padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Se cerró el tablero", color = PlayMatchColors.White, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        when {
                            location.resumeId != null -> "Vuelve a abrir el tablero para recuperar tu partida en línea."
                            location.invitationId != null -> "Vuelve a abrir el tablero para ver la invitación."
                            else -> "Si estabas jugando en este dispositivo, tendrás que empezar otra partida."
                        },
                        color = PlayMatchColors.SecondaryText,
                    )
                    Button(onClick = { rendererLost = false }) { Text("Volver a abrir el tablero") }
                }
            }
        } else {
            BoardGamesWebView(
                modifier = body,
                location = location,
                request = request,
                onLocation = { location = it },
                onRendererLost = { rendererLost = true },
                onOpenOpponent = onOpenOpponent,
            )
        }
    }
}

@Composable
@SuppressLint("SetJavaScriptEnabled")
private fun BoardGamesWebView(
    modifier: Modifier,
    location: BoardLocation,
    request: suspend (method: String, path: String, body: String) -> Result<String>,
    onLocation: (BoardLocation) -> Unit,
    onRendererLost: () -> Unit,
    onOpenOpponent: (roomId: String, userId: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentRequest = rememberUpdatedState(request)
    val openOpponent = rememberUpdatedState(onOpenOpponent)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    private var rendererAvailable = true

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        rendererAvailable = false
                        closeBoardChannel(view)
                        (view.parent as? ViewGroup)?.removeView(view)
                        onRendererLost()
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        if (!rendererAvailable) return
                        val uri = Uri.parse(url)
                        if (!permittedOrigin(uri) || uri.path != gamePage) return
                        closeBoardChannel(view)
                        val ports = view.createWebMessageChannel()
                        view.tag = ports[0]
                        var activeRoomId: String? = null
                        var allowedOpponents = emptySet<String>()
                        ports[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                                if (view.tag !== port) return
                                val envelope = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return
                                val action = envelope.optString("action")
                                if (action == "location") {
                                    onLocation(
                                        BoardLocation(
                                            envelope.optString("resumeId").takeIf(boardRoomId::matches),
                                            envelope.optString("invitationId").takeIf(boardRoomId::matches),
                                        )
                                    )
                                    return
                                }
                                if (action == "profile") {
                                    val roomId = envelope.optString("roomId")
                                    val userId = envelope.optString("opponentId")
                                    if (roomId == activeRoomId && userId in allowedOpponents) {
                                        openOpponent.value(roomId, userId)
                                    }
                                    return
                                }
                                val id = envelope.optInt("id")
                                val method = envelope.optString("method")
                                val path = envelope.optString("path")
                                val body = envelope.optJSONObject("body")?.toString() ?: "{}"
                                if (id <= 0 || path.length > 90) return
                                scope.launch {
                                    if (view.tag !== port) return@launch
                                    val response = JSONObject().put("id", id)
                                    currentRequest.value(method, path, body).fold(
                                        onSuccess = { payload ->
                                            val room = runCatching { JSONObject(payload).optJSONObject("room") }.getOrNull()
                                            if (room != null) {
                                                activeRoomId = room.optString("id")
                                                val ownSeat = room.optInt("seat", -1)
                                                val players = room.optJSONArray("players")
                                                allowedOpponents = if (players == null || ownSeat < 0 || room.optString("status") == "closed") emptySet() else buildSet {
                                                    for (index in 0 until players.length()) {
                                                        val player = players.optJSONObject(index) ?: continue
                                                        val playerId = player.optString("id")
                                                        if (player.optInt("seat", -1) != ownSeat && playerId.isNotBlank()) add(playerId)
                                                    }
                                                }
                                            }
                                            response.put("payload", payload)
                                        },
                                        onFailure = { response.put("error", (it as? PlayMatchApiException)?.code ?: "BOARD_UNAVAILABLE") },
                                    )
                                    if (view.tag === port) {
                                        runCatching { port.postMessage(WebMessage(response.toString())) }
                                    }
                                }
                            }
                        })
                        view.postWebMessage(WebMessage("novvin-board", arrayOf(ports[1])), Uri.parse("https://$gameHost"))
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !permittedOrigin(request.url) || request.url.path != gamePage

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val path = request.url.path
                        val mime = if (permittedOrigin(request.url)) contentTypes[path] else null
                        return if (request.method == "GET" && path != null && mime != null) {
                            WebResourceResponse(
                                mime, if (mime.startsWith("image/")) null else "UTF-8", 200, "OK",
                                mapOf("Content-Security-Policy" to
                                    "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; worker-src 'self'; connect-src 'none'"),
                                context.assets.open(path.removePrefix("/")),
                            )
                        } else {
                            WebResourceResponse(
                                "text/plain", "UTF-8", 403, "Forbidden", emptyMap(),
                                ByteArrayInputStream(ByteArray(0)),
                            )
                        }
                    }
                }
                val page = Uri.parse("https://$gameHost$gamePage").buildUpon().appendQueryParameter("mode", "android")
                if (location.resumeId != null) page.appendQueryParameter("resume", location.resumeId)
                else if (location.invitationId != null) page.appendQueryParameter("invite", location.invitationId)
                loadUrl(page.build().toString())
            }
        },
        onRelease = { webView ->
            closeBoardChannel(webView)
            webView.destroy()
        },
    )
}
