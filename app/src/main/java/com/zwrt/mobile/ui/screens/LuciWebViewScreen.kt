package com.zwrt.mobile.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.zwrt.mobile.model.ActiveChannel
import com.zwrt.mobile.model.LuciSsoTicket
import com.zwrt.mobile.net.HttpEndpoint
import com.zwrt.mobile.net.LuciLocalBridge
import com.zwrt.mobile.net.RouterSessionEngine
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.LocalZwrtPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LuciWebViewSubScreen(
    vm: ZwrtViewModel,
    title: String,
    luciPath: String,
    webPort: Int = 0,
    initialStandalone: Boolean = false,
    standalonePath: String = "/"
) {
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf(0) }
    var errorMsg by remember { mutableStateOf("") }
    var pendingLoadUrl by remember { mutableStateOf("") }
    var lastLoadedUrl by remember { mutableStateOf("") }
    var showingStandalone by remember { mutableStateOf(initialStandalone && webPort > 0) }
    var activeLuciPort by remember { mutableStateOf(80) }
    var activeLuciHttps by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val routerLanIp = remember(vm.overview.lanIp, vm.activeProfile.lanUrl) {
        vm.overview.lanIp.ifBlank {
            HttpEndpoint.parse(vm.activeProfile.lanUrl)?.host.orEmpty()
        }
    }
    val routerZtIp = vm.activeProfile.ztRouterIp

    fun buildExternalBrowserUrl(): String {
        val host = routerLanIp.ifBlank { "10.0.0.1" }
        return if (showingStandalone && webPort > 0) {
            val cleanSp = if (standalonePath.startsWith("/")) standalonePath else "/$standalonePath"
            "http://$host:$webPort$cleanSp"
        } else {
            val normPath = if (luciPath.startsWith("/")) luciPath else "/$luciPath"
            val scheme = if (activeLuciHttps) "https" else "http"
            val isDefault = (activeLuciHttps && activeLuciPort == 443) || (!activeLuciHttps && activeLuciPort == 80)
            val portPart = if (isDefault) "" else ":$activeLuciPort"
            "$scheme://$host$portPart$normPath"
        }
    }

    suspend fun loadLuciPage() {
        loading = true
        progress = 15
        errorMsg = ""
        showingStandalone = false
        try {
            val sso = runCatching { ZwrtApiClient.fetchLuciSso(vm.activeProfile) }
                .getOrElse { LuciSsoTicket() }
            val normPath = when {
                luciPath.isBlank() -> "/cgi-bin/luci/admin/status/overview"
                luciPath.startsWith("/") -> luciPath
                else -> "/$luciPath"
            }

            activeLuciPort = sso.luciPort
            activeLuciHttps = sso.luciHttps
            val localPort = withContext(Dispatchers.IO) {
                LuciLocalBridge.ensureLuciPort(vm.activeProfile, sso.luciPort, sso.luciHttps)
            }
            val origin = "http://127.0.0.1:$localPort"
            val url = "$origin$normPath"

            // Set SSO cookie ONLY through CookieManager (no duplicate extraHeaders Cookie) so
            // initial navigation, async /ubus RPCs, and redirects all share one consistent cookie jar.
            if (sso.sid.isNotBlank()) {
                commitLuciCookieSync(origin, sso.cookieName, sso.sid)
            }
            lastLoadedUrl = ""
            pendingLoadUrl = url
        } catch (e: Exception) {
            errorMsg = "无法打开 LuCI 页面: ${e.message ?: e.javaClass.simpleName}"
            loading = false
        }
    }

    suspend fun loadStandalonePort(port: Int, pathAndQuery: String = "/") {
        loading = true
        progress = 15
        errorMsg = ""
        showingStandalone = true
        try {
            val localPort = withContext(Dispatchers.IO) {
                LuciLocalBridge.ensureAutoServicePort(vm.activeProfile, port)
            }
            val cleanPath = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
            lastLoadedUrl = ""
            pendingLoadUrl = "http://127.0.0.1:$localPort$cleanPath"
        } catch (e: Exception) {
            errorMsg = "无法连接端口 :$port (${e.message ?: e.javaClass.simpleName})"
            loading = false
        }
    }

    LaunchedEffect(luciPath, webPort, initialStandalone, vm.activeProfile.id) {
        if (initialStandalone && webPort > 0) {
            loadStandalonePort(webPort, standalonePath)
        } else {
            loadLuciPage()
        }
    }

    LaunchedEffect(webViewRef, pendingLoadUrl) {
        val wv = webViewRef
        val url = pendingLoadUrl
        if (wv != null && url.isNotBlank() && url != lastLoadedUrl) {
            lastLoadedUrl = url
            wv.loadUrl(url)
        }
    }

    DisposableEffect(Unit) {
        RouterSessionEngine.setBackgroundPollPaused(true)
        onDispose {
            RouterSessionEngine.setBackgroundPollPaused(false)
            runCatching { webViewRef?.stopLoading() }
            runCatching { webViewRef?.destroy() }
            webViewRef = null
        }
    }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            vm.closeSub()
        }
    }

    fun needsRouterPortBridge(rawUri: Uri): Boolean {
        val host = rawUri.host ?: return false
        val targetPort = rawUri.port.takeIf { it in 1..65535 } ?: if (rawUri.scheme == "https") 443 else 80
        // Never re-intercept URLs already targeting one of our local bridge ports
        if ((host == "127.0.0.1" || host == "localhost") && LuciLocalBridge.isLocalBridgePort(targetPort)) {
            return false
        }
        return host == "127.0.0.1" ||
            host == "localhost" ||
            (routerLanIp.isNotBlank() && host == routerLanIp) ||
            (routerZtIp.isNotBlank() && host == routerZtIp)
    }

    fun mapRouterPortUrl(rawUri: Uri): String {
        val isHttps = rawUri.scheme.equals("https", ignoreCase = true)
        val targetPort = rawUri.port.takeIf { it in 1..65535 } ?: if (isHttps) 443 else 80
        val localPort = if (targetPort == activeLuciPort && isHttps == activeLuciHttps) {
            LuciLocalBridge.ensureLuciPort(vm.activeProfile, activeLuciPort, activeLuciHttps)
        } else {
            LuciLocalBridge.ensureAutoServicePort(vm.activeProfile, targetPort)
        }
        val path = rawUri.encodedPath.orEmpty().ifBlank { "/" }
        val query = rawUri.encodedQuery?.let { "?$it" }.orEmpty()
        val frag = rawUri.encodedFragment?.let { "#$it" }.orEmpty()
        return "http://127.0.0.1:$localPort$path$query$frag"
    }

    val channelSubtitle = remember(showingStandalone, webPort, vm.activeChannel, loading) {
        val mode = if (showingStandalone && webPort > 0) "独立后台 :$webPort" else "LuCI 免密直连"
        val via = when (vm.activeChannel) {
            ActiveChannel.ZEROTIER -> if (loading) "压缩通道加载中 · 内置ZeroTier" else "压缩通道 · 内置ZeroTier"
            ActiveChannel.REMOTE -> if (loading) "压缩通道加载中 · 异地通道" else "压缩通道 · 异地通道"
            else -> vm.activeChannel.label
        }
        "$mode · $via"
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        Surface(color = p.card, shadowElevation = 1.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = {
                    val wv = webViewRef
                    if (wv != null && wv.canGoBack()) wv.goBack() else vm.closeSub()
                }) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "返回", tint = p.text)
                }

                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(
                        text = title.ifBlank { "LuCI 插件" },
                        color = p.text,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = channelSubtitle,
                        color = p.sub,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (webPort > 0) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (showingStandalone) p.cardAlt else p.brand,
                            border = BorderStroke(1.dp, p.brand),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    scope.launch {
                                        if (showingStandalone) loadLuciPage() else loadStandalonePort(webPort, standalonePath)
                                    }
                                }
                        ) {
                            Text(
                                text = if (showingStandalone) "回LuCI" else ":$webPort",
                                color = if (showingStandalone) p.brand else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            errorMsg = ""
                            loading = true
                            progress = 20
                            webViewRef?.reload() ?: scope.launch {
                                if (showingStandalone && webPort > 0) loadStandalonePort(webPort, standalonePath) else loadLuciPage()
                            }
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.text, modifier = Modifier.size(19.dp))
                    }

                    if (vm.activeChannel == ActiveChannel.LAN) {
                        IconButton(
                            onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(buildExternalBrowserUrl())))
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, contentDescription = "浏览器打开", tint = p.brand, modifier = Modifier.size(19.dp))
                        }
                    }

                    IconButton(
                        onClick = { vm.closeSub() },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = p.sub, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }

        if (loading || progress in 1..99) {
            LinearProgressIndicator(
                progress = { (progress.coerceIn(10, 100) / 100f) },
                color = p.brand,
                trackColor = p.mutedBg,
                modifier = Modifier.fillMaxWidth().height(2.5.dp)
            )
        }

        if (errorMsg.isNotBlank()) {
            Surface(
                color = p.errBg,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(errorMsg, color = p.err, fontSize = 12.5.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    if (showingStandalone && webPort > 0) loadStandalonePort(webPort, standalonePath) else loadLuciPage()
                                }
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("重试加载", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.setSupportMultipleWindows(false)
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                if (newProgress >= 100) loading = false
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url ?: return false
                                if ((u.scheme == "http" || u.scheme == "https") && needsRouterPortBridge(u)) {
                                    scope.launch {
                                        val mapped = withContext(Dispatchers.IO) { mapRouterPortUrl(u) }
                                        val pNum = u.port
                                        if (webPort > 0 && pNum == webPort) showingStandalone = true
                                        errorMsg = ""
                                        lastLoadedUrl = mapped
                                        pendingLoadUrl = mapped
                                        view?.loadUrl(mapped)
                                    }
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                progress = 100
                                // Trigger clean Android 16 hardware layer repaint after async DOM layout
                                view?.postInvalidateOnAnimation()
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    loading = false
                                    val desc = error?.description?.toString().orEmpty()
                                    val code = error?.errorCode ?: 0
                                    errorMsg = "页面加载失败 ($code: ${desc.ifBlank { "连接中断" }})"
                                }
                            }

                            @SuppressLint("WebViewClientOnReceivedSslError")
                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?
                            ) {
                                val host = Uri.parse(error?.url.orEmpty()).host.orEmpty()
                                if (host == "127.0.0.1" || host == "localhost" || host == routerLanIp || host == routerZtIp) {
                                    handler?.proceed()
                                } else {
                                    handler?.cancel()
                                }
                            }
                        }

                        webViewRef = this
                    }
                },
                update = { wv ->
                    webViewRef = wv
                }
            )
        }
    }
}

private suspend fun commitLuciCookieSync(origin: String, cookieName: String, sid: String) {
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    suspendCancellableCoroutine<Unit> { cont ->
        cm.removeSessionCookies {
            cm.setCookie(origin, "$cookieName=$sid; Path=/") {
                cm.flush()
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }
}
