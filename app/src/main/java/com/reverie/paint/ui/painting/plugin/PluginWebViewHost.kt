/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWebViewHost.kt - 沙盒化插件 WebView 宿主 (HTML/CSS/Canvas2D + 莫兰迪主题注入 + 白名单宿主桥)
 *
 * 安全隔离:
 * - 按插件 ID 派生独立虚拟本地源 https://<sanitized>-<shortHash>.plugin.reverie.local/<relativePath>,
 *   shouldInterceptRequest 仅读取 plugin.dir 内经 PluginPathGuard + canonicalPath 复核的本地文件;
 *   一切外部 URL、其它插件源与跳转全部拦截拒绝
 * - 禁用 domStorage / file:// / content:// / geolocation / database; HTML 响应附加严格 CSP 与 nosniff;
 *   WebChromeClient 拒绝全部 JS 弹窗/权限/定位请求并将 console 转发到诊断日志
 * - 注入 --rv-* 莫兰迪主题 CSS 变量与 window.reverie.{invoke, invokeAsync, log} 桥接 (真正异步派发至 IO)
 * - 折叠/关闭时 DisposableEffect 立即取消协程并销毁 WebView 释放内存
 */
package com.reverie.paint.ui.painting.plugin

import android.annotation.SuppressLint
import android.graphics.Bitmap as AndroidBitmap
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.invokePluginHostFromWebView
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.core.plugin.PluginPointerTracker
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.core.pluginUpgradeRevision
import com.reverie.paint.model.plugin.PluginPackageLimits
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

private const val PLUGIN_WEB_HOST_SUFFIX = "plugin.reverie.local"
private const val PLUGIN_WEB_LABEL_MAX = 63
private const val PLUGIN_WEB_HASH_HEX_LEN = 16
private const val JS_BRIDGE_NAME = "_ReverieNative"
private const val MAX_WEB_SELECT_PAYLOAD_CHARS = 262_144
private const val MAX_WEB_COLOR_PAYLOAD_CHARS = 4_096

private const val PLUGIN_HTML_CSP =
    "default-src 'self' 'unsafe-inline' data: blob:; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self';"

private val HTML_SECURITY_HEADERS = mapOf(
    "Content-Security-Policy" to PLUGIN_HTML_CSP,
    "X-Content-Type-Options" to "nosniff",
)

private val ASSET_SECURITY_HEADERS = mapOf(
    "X-Content-Type-Options" to "nosniff",
)

private val NON_DNS_LABEL_CHARS = Regex("[^a-z0-9]+")

/** 为每个插件 ID 派生确定性虚拟主机名 (<sanitized>-<shortHash>.plugin.reverie.local, 首标签 ≤63 合法 DNS) */
internal fun buildPluginWebHost(pluginId: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(pluginId.toByteArray(Charsets.UTF_8))
    val hash = buildString(PLUGIN_WEB_HASH_HEX_LEN) {
        val hex = "0123456789abcdef"
        for (i in 0 until PLUGIN_WEB_HASH_HEX_LEN / 2) {
            val b = digest[i].toInt() and 0xFF
            append(hex[b ushr 4])
            append(hex[b and 0x0F])
        }
    }
    val maxSanitized = PLUGIN_WEB_LABEL_MAX - 1 - PLUGIN_WEB_HASH_HEX_LEN
    val sanitized = pluginId
        .lowercase(Locale.US)
        .replace(NON_DNS_LABEL_CHARS, "-")
        .trim('-')
        .take(maxSanitized)
        .trimEnd('-')
        .ifEmpty { "p" }
    return "$sanitized-$hash.$PLUGIN_WEB_HOST_SUFFIX"
}

private class PluginWebNativeBridge(
    private val vm: PaintViewModel,
    private val pluginId: String,
    private val docGen: Int,
    private val sessionEventFloor: Long,
    private val scope: CoroutineScope,
    private val onOpenSelect: (WebSelectRequest) -> Unit,
    private val onOpenColorPicker: (WebColorPickerRequest) -> Unit,
    private val onClosePanel: () -> Unit,
    private val onSubscriptionsChanged: (Set<String>) -> Unit,
) {
    @Volatile
    var webView: WebView? = null

    @Volatile
    var disposed: Boolean = false

    @Volatile
    var subscribedTypes: Set<String> = emptySet()

    fun attachTo(target: WebView) {
        webView = target
        target.addJavascriptInterface(this, JS_BRIDGE_NAME)
    }

    fun dispose() {
        disposed = true
        webView = null
        scope.cancel()
    }

    @JavascriptInterface
    fun invoke(method: String, argsJson: String?): String {
        if (disposed) return PluginHostBridge.error("webview disposed")
        return vm.invokePluginHostFromWebView(
            pluginId = pluginId,
            docGen = docGen,
            method = method,
            argsJson = argsJson ?: "{}",
            eventFloor = sessionEventFloor,
        )
    }

    @JavascriptInterface
    fun invokeAsync(callId: Int, method: String, argsJson: String?) {
        if (disposed) return
        val safeArgs = argsJson ?: "{}"
        scope.launch(Dispatchers.IO) {
            if (disposed) return@launch
            val raw = vm.invokePluginHostFromWebView(
                pluginId = pluginId,
                docGen = docGen,
                method = method,
                argsJson = safeArgs,
                eventFloor = sessionEventFloor,
            )
            if (disposed) return@launch
            val wv = webView ?: return@launch
            val script = "window.__reverieResolveAsync && window.__reverieResolveAsync($callId, ${JSONObject.quote(raw)})"
            wv.post {
                if (!disposed) {
                    wv.evaluateJavascript(script, null)
                }
            }
        }
    }

    @JavascriptInterface
    fun log(message: String?) {
        if (disposed) return
        val text = message.orEmpty().take(500)
        if (text.isNotEmpty()) {
            PluginDiagnostics.log("webview.log", "id" to pluginId, "msg" to text)
        }
    }

    @JavascriptInterface
    fun openSelect(payloadJson: String?) {
        if (disposed || payloadJson == null || payloadJson.length > MAX_WEB_SELECT_PAYLOAD_CHARS) return
        val req = parseWebSelectRequest(payloadJson) ?: return
        val wv = webView ?: return
        wv.post {
            if (!disposed) {
                onOpenSelect(req)
            }
        }
    }

    @JavascriptInterface
    fun openColorPicker(payloadJson: String?) {
        if (disposed || payloadJson == null || payloadJson.length > MAX_WEB_COLOR_PAYLOAD_CHARS) return
        val req = parseWebColorPickerRequest(payloadJson) ?: return
        val wv = webView ?: return
        wv.post {
            if (!disposed) {
                onOpenColorPicker(req)
            }
        }
    }

    @JavascriptInterface
    fun closePanel() {
        if (disposed) return
        val wv = webView ?: return
        wv.post {
            if (!disposed) {
                onClosePanel()
            }
        }
    }

    @JavascriptInterface
    fun setSubscriptions(typesJson: String?) {
        if (disposed) return
        val next = try {
            val arr = JSONArray(typesJson ?: "[]")
            buildSet {
                for (i in 0 until arr.length()) {
                    val t = arr.optString(i, "").trim()
                    if (t.isNotEmpty()) add(t)
                }
            }
        } catch (_: Throwable) {
            emptySet()
        }
        subscribedTypes = next
        val wv = webView ?: return
        wv.post {
            if (!disposed) {
                onSubscriptionsChanged(next)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PluginWebViewHost(
    vm: PaintViewModel,
    plugin: InstalledPlugin,
    htmlPath: String,
    modifier: Modifier = Modifier,
    onClosePanel: (() -> Unit)? = null,
) {
    val latestOnClosePanel by rememberUpdatedState(onClosePanel)
    val colors = Theme.current
    val corners = Theme.corners
    val docGen = vm.pluginDocGeneration
    val isDark = colors.bg.luminance() < 0.5f

    val themeCssVars = remember(colors, corners, isDark) {
        buildThemeCssText(
            isDark = isDark,
            bg = colors.bg,
            panel = colors.panel,
            panelHi = colors.panelHi,
            text = colors.text,
            subText = colors.subText,
            accent = colors.accent,
            accentHi = colors.accentHi,
            onAccent = colors.onAccent,
            hairline = colors.hairline,
            warning = colors.warning,
            error = colors.error,
            radiusPanelDp = corners.panel.value,
            radiusCardDp = corners.card.value,
        )
    }
    val latestThemeCssVars by rememberUpdatedState(themeCssVars)

    val safeEntry = remember(htmlPath) { PluginPathGuard.normalize(htmlPath) }
    if (safeEntry == null) return

    val pluginHost = remember(plugin.id) { buildPluginWebHost(plugin.id) }
    val entryUrl = "https://$pluginHost/$safeEntry"
    val pluginDirCanonical = remember(plugin.dir) { runCatching { plugin.dir.canonicalPath }.getOrNull() }

    key(plugin.id, htmlPath, docGen, plugin.storedVersion, plugin.installedAt, vm.pluginUpgradeRevision) {
        val sessionEventFloor = remember { PluginEvents.latestSeq() }
        var webViewRef by remember { mutableStateOf<WebView?>(null) }
        var webViewFocused by remember { mutableStateOf(false) }
        var webViewSizePx by remember { mutableStateOf(IntSize.Zero) }
        var selectExpanded by remember { mutableStateOf(false) }
        var displayedSelect by remember { mutableStateOf<WebSelectRequest?>(null) }
        var activeColorPicker by remember { mutableStateOf<WebColorPickerRequest?>(null) }
        var loadError by remember { mutableStateOf<String?>(null) }
        var subscriptions by remember { mutableStateOf<Set<String>>(emptySet()) }
        val hasDocMetaPerm = PluginPermission.DOCUMENT_META in plugin.granted
        val bridge: PluginWebNativeBridge = remember {
            PluginWebNativeBridge(
                vm = vm,
                pluginId = plugin.id,
                docGen = docGen,
                sessionEventFloor = sessionEventFloor,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                onOpenSelect = { req ->
                    displayedSelect = req
                    selectExpanded = true
                },
                onOpenColorPicker = { req ->
                    activeColorPicker = req
                },
                onClosePanel = { latestOnClosePanel?.invoke() },
                onSubscriptionsChanged = { next -> subscriptions = next },
            )
        }

        if (webViewFocused) {
            TextInputGuard(vm)
        }

        LaunchedEffect(webViewRef, themeCssVars) {
            val wv = webViewRef ?: return@LaunchedEffect
            wv.evaluateJavascript(buildThemeApplyJs(themeCssVars), null)
        }

        LaunchedEffect(webViewRef, subscriptions, hasDocMetaPerm) {
            val wv = webViewRef ?: return@LaunchedEffect
            if (!hasDocMetaPerm || ("pointer" !in subscriptions && "*" !in subscriptions)) return@LaunchedEffect
            var lastPointerSeq = -1L
            val density = if (vm.isAppContextReady()) {
                vm.appContext.resources.displayMetrics.density.coerceAtLeast(0.5f)
            } else {
                1f
            }
            while (!bridge.disposed) {
                val curSeq = PluginPointerTracker.latestSeq()
                if (curSeq != lastPointerSeq) {
                    lastPointerSeq = curSeq
                    val payload = PluginPointerTracker.snapshot(
                        density = density,
                        hostWidthPx = vm.floatingHostWidthPx,
                        hostHeightPx = vm.floatingHostHeightPx,
                    )
                    wv.evaluateJavascript(
                        "window.__reverieDispatchEvent && window.__reverieDispatchEvent(\"pointer\", $payload)",
                        null,
                    )
                }
                delay(32)
            }
        }

        DisposableEffect(hasDocMetaPerm) {
            val unsubEvents = if (hasDocMetaPerm) {
                PluginEvents.addListener { event ->
                    val subs = bridge.subscribedTypes
                    if (!bridge.disposed && (event.type in subs || "*" in subs)) {
                        val wv = webViewRef
                        if (wv != null) {
                            val payload = JSONObject()
                                .put("type", event.type)
                                .put("detail", event.detail)
                                .put("seq", event.seq)
                            val script = "window.__reverieDispatchEvent && window.__reverieDispatchEvent(${JSONObject.quote(event.type)}, $payload)"
                            wv.post {
                                if (!bridge.disposed) {
                                    wv.evaluateJavascript(script, null)
                                }
                            }
                        }
                    }
                }
            } else {
                null
            }
            onDispose {
                unsubEvents?.invoke()
                webViewFocused = false
                selectExpanded = false
                displayedSelect = null
                activeColorPicker = null
                bridge.dispose()
                webViewRef?.let { wv ->
                    wv.onFocusChangeListener = null
                    wv.stopLoading()
                    wv.removeJavascriptInterface(JS_BRIDGE_NAME)
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
                webViewRef = null
            }
        }

        Box(modifier = modifier.onSizeChanged { webViewSizePx = it }) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS
                        setOnFocusChangeListener { _, hasFocus -> webViewFocused = hasFocus }

                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = false
                            @Suppress("DEPRECATION")
                            databaseEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            @Suppress("DEPRECATION")
                            allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            allowUniversalAccessFromFileURLs = false
                            setGeolocationEnabled(false)
                            setSupportZoom(false)
                            builtInZoomControls = false
                            displayZoomControls = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            loadsImagesAutomatically = true
                        }

                        bridge.attachTo(this)

                        webChromeClient = object : WebChromeClient() {
                            override fun onJsAlert(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                result: JsResult?,
                            ): Boolean {
                                result?.cancel()
                                return true
                            }

                            override fun onJsConfirm(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                result: JsResult?,
                            ): Boolean {
                                result?.cancel()
                                return true
                            }

                            override fun onJsPrompt(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                defaultValue: String?,
                                result: JsPromptResult?,
                            ): Boolean {
                                result?.cancel()
                                return true
                            }

                            override fun onJsBeforeUnload(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                result: JsResult?,
                            ): Boolean {
                                result?.cancel()
                                return true
                            }

                            override fun onPermissionRequest(request: PermissionRequest?) {
                                request?.deny()
                            }

                            override fun onGeolocationPermissionsShowPrompt(
                                origin: String?,
                                callback: GeolocationPermissions.Callback?,
                            ) {
                                callback?.invoke(origin, false, false)
                            }

                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                val msg = consoleMessage?.message()?.take(500).orEmpty()
                                if (msg.isNotEmpty()) {
                                    PluginDiagnostics.log(
                                        "webview.console",
                                        "id" to plugin.id,
                                        "level" to (consoleMessage?.messageLevel()?.name ?: "LOG"),
                                        "msg" to msg,
                                    )
                                }
                                return true
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse {
                                val url = request?.url ?: return emptyResponse(403, "Forbidden")
                                if (url.scheme != "https" || url.host != pluginHost) {
                                    return emptyResponse(403, "Forbidden")
                                }
                                val rawRel = url.path?.trimStart('/').orEmpty()
                                val rel = PluginPathGuard.normalize(rawRel) ?: return emptyResponse(403, "Forbidden")
                                val rootCanonical = pluginDirCanonical ?: return emptyResponse(404, "Not Found")
                                val file = File(plugin.dir, rel)
                                val fileCanonical = runCatching { file.canonicalPath }.getOrNull()
                                    ?: return emptyResponse(404, "Not Found")
                                if (!fileCanonical.startsWith("$rootCanonical${File.separator}") || !file.isFile) {
                                    return emptyResponse(404, "Not Found")
                                }
                                if (file.length() > PluginPackageLimits.MAX_ENTRY_BYTES) {
                                    return emptyResponse(413, "Payload Too Large")
                                }
                                val mime = mimeTypeFor(rel)
                                if (rel == safeEntry && mime == "text/html") {
                                    val htmlText = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                                        ?: return emptyResponse(500, "Read Error")
                                    val injected = injectPreludeIntoHtml(htmlText, latestThemeCssVars)
                                    return WebResourceResponse(
                                        "text/html",
                                        "utf-8",
                                        200,
                                        "OK",
                                        HTML_SECURITY_HEADERS,
                                        ByteArrayInputStream(injected.toByteArray(Charsets.UTF_8)),
                                    )
                                }
                                val stream = runCatching { FileInputStream(file) }.getOrNull()
                                    ?: return emptyResponse(500, "Read Error")
                                val headers = if (mime == "text/html") HTML_SECURITY_HEADERS else ASSET_SECURITY_HEADERS
                                return WebResourceResponse(mime, "utf-8", 200, "OK", headers, stream)
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: AndroidBitmap?) {
                                if (url == entryUrl) {
                                    loadError = null
                                    selectExpanded = false
                                    displayedSelect = null
                                    activeColorPicker = null
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript(buildThemeApplyJs(latestThemeCssVars), null)
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                if (request?.isForMainFrame == true) {
                                    val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                    loadError = desc ?: "Load error (${error?.errorCode ?: -1})"
                                    PluginDiagnostics.log(
                                        "webview.error",
                                        "id" to plugin.id,
                                        "code" to (error?.errorCode ?: -1),
                                        "msg" to (desc ?: ""),
                                    )
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?,
                            ) {
                                if (request?.isForMainFrame == true) {
                                    val status = errorResponse?.statusCode ?: 500
                                    val reason = errorResponse?.reasonPhrase?.takeIf { it.isNotBlank() } ?: "HTTP $status"
                                    loadError = "$status $reason"
                                    PluginDiagnostics.log(
                                        "webview.httpError",
                                        "id" to plugin.id,
                                        "status" to status,
                                        "msg" to reason,
                                    )
                                }
                            }
                        }

                        webViewRef = this
                        loadUrl(entryUrl)
                    }
                },
                update = { wv ->
                    if (wv.url != entryUrl && wv.url != "about:blank") {
                        wv.loadUrl(entryUrl)
                    }
                },
            )

            val err = loadError
            if (err != null) {
                val blockInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.panel)
                        .clickable(interactionSource = blockInteraction, indication = null) {}
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.plugin_webview_load_failed),
                            color = colors.error,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = err,
                            color = colors.subText,
                            fontSize = 11.5.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        ReTextButton(
                            text = stringResource(R.string.plugin_surface_retry),
                            onClick = {
                                loadError = null
                                webViewRef?.loadUrl(entryUrl)
                            },
                            primary = true,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            PluginWebSelectOverlay(
                request = displayedSelect,
                expanded = selectExpanded,
                hostSizePx = webViewSizePx,
                onSelectSingle = { reqId, optIdx ->
                    selectExpanded = false
                    webViewRef?.evaluateJavascript(
                        "window.__reverieCommitSelect && window.__reverieCommitSelect($reqId, $optIdx)",
                        null,
                    )
                },
                onSelectMultiple = { reqId, indices ->
                    selectExpanded = false
                    val arr = JSONArray(indices).toString()
                    webViewRef?.evaluateJavascript(
                        "window.__reverieCommitMultiSelect && window.__reverieCommitMultiSelect($reqId, $arr)",
                        null,
                    )
                },
                onDismiss = { reqId ->
                    selectExpanded = false
                    webViewRef?.evaluateJavascript(
                        "window.__reverieCancelSelect && window.__reverieCancelSelect($reqId)",
                        null,
                    )
                },
            )

            PluginWebColorPickerOverlay(
                vm = vm,
                request = activeColorPicker,
                onSelectColor = { reqId, color ->
                    activeColorPicker = null
                    val hex = JSONObject.quote(colorToHtmlHex(color))
                    webViewRef?.evaluateJavascript(
                        "window.__reverieCommitColor && window.__reverieCommitColor($reqId, $hex)",
                        null,
                    )
                },
                onDismiss = { reqId ->
                    activeColorPicker = null
                    webViewRef?.evaluateJavascript(
                        "window.__reverieCancelColor && window.__reverieCancelColor($reqId)",
                        null,
                    )
                },
            )
        }
    }
}

private fun emptyResponse(code: Int, reason: String): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", code, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

private fun mimeTypeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase(Locale.US)) {
    "html", "htm" -> "text/html"
    "js", "mjs" -> "application/javascript"
    "css" -> "text/css"
    "json" -> "application/json"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "woff2" -> "font/woff2"
    "woff" -> "font/woff"
    "txt" -> "text/plain"
    else -> "application/octet-stream"
}

private fun colorToCssRgba(color: Color): String {
    val argb = color.toArgb()
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    val a = ((argb ushr 24) and 0xFF) / 255.0
    return if (a >= 0.999) {
        String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    } else {
        String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", r, g, b, a)
    }
}

private fun buildThemeCssText(
    isDark: Boolean,
    bg: Color,
    panel: Color,
    panelHi: Color,
    text: Color,
    subText: Color,
    accent: Color,
    accentHi: Color,
    onAccent: Color,
    hairline: Color,
    warning: Color,
    error: Color,
    radiusPanelDp: Float,
    radiusCardDp: Float,
): String = buildString {
    append("color-scheme: ").append(if (isDark) "dark" else "light").append("; ")
    append("--rv-bg: ").append(colorToCssRgba(bg)).append("; ")
    append("--rv-panel: ").append(colorToCssRgba(panel)).append("; ")
    append("--rv-panel-hi: ").append(colorToCssRgba(panelHi)).append("; ")
    append("--rv-text: ").append(colorToCssRgba(text)).append("; ")
    append("--rv-sub-text: ").append(colorToCssRgba(subText)).append("; ")
    append("--rv-accent: ").append(colorToCssRgba(accent)).append("; ")
    append("--rv-accent-hi: ").append(colorToCssRgba(accentHi)).append("; ")
    append("--rv-on-accent: ").append(colorToCssRgba(onAccent)).append("; ")
    append("--rv-hairline: ").append(colorToCssRgba(hairline)).append("; ")
    append("--rv-warning: ").append(colorToCssRgba(warning)).append("; ")
    append("--rv-error: ").append(colorToCssRgba(error)).append("; ")
    append("--rv-radius-panel: ").append(String.format(Locale.US, "%.1fpx", radiusPanelDp)).append("; ")
    append("--rv-radius-card: ").append(String.format(Locale.US, "%.1fpx", radiusCardDp)).append("; ")
}

private fun buildThemeApplyJs(cssVars: String): String {
    val quoted = JSONObject.quote(cssVars)
    return """
        (function(){
          if (typeof window.__reverieApplyTheme === "function") {
            window.__reverieApplyTheme($quoted);
          } else if (document && document.documentElement) {
            var old = document.getElementById("__reverie_theme_vars");
            if (old) old.textContent = ":root{" + $quoted + "}";
          }
        })();
    """.trimIndent()
}

private fun injectPreludeIntoHtml(html: String, initialCssVars: String): String {
    val quotedCss = JSONObject.quote(initialCssVars)
    val prelude = """
        <style id="__reverie_theme_vars">:root{$initialCssVars} html,body{margin:0;padding:0;background:transparent;color:var(--rv-text);font-family:sans-serif;-webkit-tap-highlight-color:transparent;}</style>
        <script>
        (function(){
          var __pending = Object.create(null);
          var __nextCallId = 1;
          window.__reverieResolveAsync = function(callId, raw) {
            var resolve = __pending[callId];
            if (!resolve) return;
            delete __pending[callId];
            try {
              resolve(JSON.parse(raw));
            } catch (e) {
              resolve({ ok: false, error: "bad bridge response" });
            }
          };
          var __listeners = Object.create(null);
          function __syncSubs() {
            try {
              var keys = [];
              for (var k in __listeners) {
                if (__listeners[k] && __listeners[k].length > 0) keys.push(k);
              }
              $JS_BRIDGE_NAME.setSubscriptions(JSON.stringify(keys));
            } catch (_) {}
          }
          window.__reverieDispatchEvent = function(type, payload) {
            var exact = __listeners[type];
            if (exact) {
              for (var i = 0; i < exact.length; i++) {
                try { exact[i](payload); } catch (_) {}
              }
            }
            var star = __listeners["*"];
            if (star) {
              for (var j = 0; j < star.length; j++) {
                try { star[j](payload); } catch (_) {}
              }
            }
          };
          if (!window.reverie) {
            window.reverie = {
              invoke: function(method, args) {
                var raw = $JS_BRIDGE_NAME.invoke(String(method || ""), JSON.stringify(args == null ? {} : args));
                try { return JSON.parse(raw); } catch (e) { return { ok: false, error: "bad bridge response" }; }
              },
              invokeAsync: function(method, args) {
                return new Promise(function(resolve) {
                  var id = __nextCallId++;
                  if (__nextCallId > 2147483640) __nextCallId = 1;
                  __pending[id] = resolve;
                  try {
                    $JS_BRIDGE_NAME.invokeAsync(id, String(method || ""), JSON.stringify(args == null ? {} : args));
                  } catch (e) {
                    delete __pending[id];
                    resolve({ ok: false, error: "bridge unavailable" });
                  }
                });
              },
              on: function(type, fn) {
                var key = String(type || "").trim();
                if (!key || typeof fn !== "function") return function(){};
                var arr = __listeners[key] || (__listeners[key] = []);
                if (arr.indexOf(fn) < 0) arr.push(fn);
                __syncSubs();
                return function() { window.reverie.off(key, fn); };
              },
              off: function(type, fn) {
                var key = String(type || "").trim();
                var arr = __listeners[key];
                if (!arr) return;
                if (typeof fn !== "function") {
                  delete __listeners[key];
                } else {
                  var idx = arr.indexOf(fn);
                  if (idx >= 0) arr.splice(idx, 1);
                  if (arr.length === 0) delete __listeners[key];
                }
                __syncSubs();
              },
              log: function() {
                var parts = [];
                for (var i = 0; i < arguments.length; i++) {
                  var a = arguments[i];
                  parts.push(typeof a === "string" ? a : JSON.stringify(a));
                }
                $JS_BRIDGE_NAME.log(parts.join(" "));
              },
              closePanel: function() {
                try { $JS_BRIDGE_NAME.closePanel(); } catch (_) {}
              }
            };
          }
          window.__reverieApplyTheme = function(css) {
            var el = document.getElementById("__reverie_theme_vars");
            if (el) el.textContent = ":root{" + css + "} html,body{margin:0;padding:0;background:transparent;color:var(--rv-text);font-family:sans-serif;-webkit-tap-highlight-color:transparent;}";
            try { window.dispatchEvent(new CustomEvent("reverie-theme-change")); } catch (_) {}
          };
          if (document.documentElement) {
            var styleEl = document.getElementById("__reverie_theme_vars");
            if (styleEl && styleEl.textContent.indexOf("--rv-text") < 0) {
              window.__reverieApplyTheme($quotedCss);
            }
          }
        })();
        </script>
    """.trimIndent()
    val fullPrelude = "$prelude\n${buildWebViewWidgetStyleTag()}\n${buildWebViewWidgetScriptTag(JS_BRIDGE_NAME)}"

    val headRegex = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    val headMatch = headRegex.find(html)
    if (headMatch != null) {
        val idx = headMatch.range.last + 1
        return html.substring(0, idx) + fullPrelude + html.substring(idx)
    }
    val htmlRegex = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    val htmlMatch = htmlRegex.find(html)
    if (htmlMatch != null) {
        val idx = htmlMatch.range.last + 1
        return html.substring(0, idx) + "<head>$fullPrelude</head>" + html.substring(idx)
    }
    return fullPrelude + html
}
