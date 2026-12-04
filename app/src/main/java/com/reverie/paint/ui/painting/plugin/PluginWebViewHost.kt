/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWebViewHost.kt - 沙盒化插件 WebView 宿主 (HTML/CSS/Canvas2D + 莫兰迪主题注入 + 白名单宿主桥)
 *
 * 安全隔离:
 * - 虚拟本地源 https://plugin.reverie.local/<relativePath>, shouldInterceptRequest 仅读取 plugin.dir 内经
 *   PluginPathGuard + canonicalPath 复核的本地文件; 一切外部 URL 与跳转全部拦截拒绝
 * - 禁用 file:// / content:// / geolocation / database; 透明背景透出莫兰迪毛玻璃
 * - 注入 --rv-* 莫兰迪主题 CSS 变量与 window.reverie.{invoke, invokeAsync, log} 桥接
 * - 折叠/关闭时 DisposableEffect 立即销毁 WebView 释放内存
 */
package com.reverie.paint.ui.painting.plugin

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.invokePluginHostFromWebView
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.model.plugin.PluginPackageLimits
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.ui.theme.Theme
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale

private const val PLUGIN_WEB_HOST = "plugin.reverie.local"
private const val PLUGIN_WEB_ORIGIN = "https://$PLUGIN_WEB_HOST"
private const val JS_BRIDGE_NAME = "_ReverieNative"

private class PluginWebNativeBridge(
    private val vm: PaintViewModel,
    private val pluginId: String,
    private val docGen: Int,
) {
    @JavascriptInterface
    fun invoke(method: String, argsJson: String?): String =
        vm.invokePluginHostFromWebView(pluginId, docGen, method, argsJson ?: "{}")

    @JavascriptInterface
    fun log(message: String?) {
        val text = message.orEmpty().take(500)
        if (text.isNotEmpty()) {
            PluginDiagnostics.log("webview.log", "id" to pluginId, "msg" to text)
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
) {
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

    var webViewRef by remember(plugin.id, htmlPath, docGen) { mutableStateOf<WebView?>(null) }

    LaunchedEffect(webViewRef, themeCssVars) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.evaluateJavascript(buildThemeApplyJs(themeCssVars), null)
    }

    DisposableEffect(plugin.id, htmlPath, docGen) {
        onDispose {
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.removeJavascriptInterface(JS_BRIDGE_NAME)
                wv.loadUrl("about:blank")
                wv.destroy()
            }
            webViewRef = null
        }
    }

    val safeEntry = remember(htmlPath) { PluginPathGuard.normalize(htmlPath) }
    if (safeEntry == null) return

    val entryUrl = "$PLUGIN_WEB_ORIGIN/$safeEntry"
    val pluginDirCanonical = remember(plugin.dir) { runCatching { plugin.dir.canonicalPath }.getOrNull() }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(AndroidColor.TRANSPARENT)
                overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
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

                addJavascriptInterface(PluginWebNativeBridge(vm, plugin.id, docGen), JS_BRIDGE_NAME)

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse {
                        val url = request?.url ?: return emptyResponse(403, "Forbidden")
                        if (url.scheme != "https" || url.host != PLUGIN_WEB_HOST) {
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
                            val injected = injectPreludeIntoHtml(htmlText, themeCssVars)
                            return WebResourceResponse(
                                "text/html",
                                "utf-8",
                                ByteArrayInputStream(injected.toByteArray(Charsets.UTF_8)),
                            )
                        }
                        val stream = runCatching { FileInputStream(file) }.getOrNull()
                            ?: return emptyResponse(500, "Read Error")
                        return WebResourceResponse(mime, "utf-8", stream)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        view?.evaluateJavascript(buildThemeApplyJs(themeCssVars), null)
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
          if (!window.reverie) {
            window.reverie = {
              invoke: function(method, args) {
                var raw = $JS_BRIDGE_NAME.invoke(String(method || ""), JSON.stringify(args == null ? {} : args));
                try { return JSON.parse(raw); } catch (e) { return { ok: false, error: "bad bridge response" }; }
              },
              invokeAsync: function(method, args) {
                return new Promise(function(resolve) {
                  setTimeout(function() {
                    resolve(window.reverie.invoke(method, args));
                  }, 0);
                });
              },
              log: function() {
                var parts = [];
                for (var i = 0; i < arguments.length; i++) {
                  var a = arguments[i];
                  parts.push(typeof a === "string" ? a : JSON.stringify(a));
                }
                $JS_BRIDGE_NAME.log(parts.join(" "));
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

    val headRegex = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    val headMatch = headRegex.find(html)
    if (headMatch != null) {
        val idx = headMatch.range.last + 1
        return html.substring(0, idx) + prelude + html.substring(idx)
    }
    val htmlRegex = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    val htmlMatch = htmlRegex.find(html)
    if (htmlMatch != null) {
        val idx = htmlMatch.range.last + 1
        return html.substring(0, idx) + "<head>$prelude</head>" + html.substring(idx)
    }
    return prelude + html
}
