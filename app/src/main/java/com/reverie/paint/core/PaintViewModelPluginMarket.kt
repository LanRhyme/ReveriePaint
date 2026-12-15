/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginMarket.kt - 插件市场域 ViewModel partial
 *
 * 负责拉取市场索引、按 locale 展示、版本更新比对、远端 README/图片加载与两段式安全下载安装
 */
package com.reverie.paint.core

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.viewModelScope
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginMarketRepository
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.model.plugin.MarketPluginEntry
import com.reverie.paint.model.plugin.PluginMarketCatalog
import com.reverie.paint.model.plugin.PluginMarketUrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val PREF_PLUGIN_MARKET_SOURCE_URL = "plugin_market_source_url"

// ---------------------------------------------------------------- 状态镜像

internal var PaintViewModel.pluginMarketOpen: Boolean by mutableStateOf(false)
internal var PaintViewModel.pluginMarketSourceUrl: String by mutableStateOf(PluginMarketRepository.OFFICIAL_MARKET_INDEX_URL)
internal var PaintViewModel.pluginMarketCatalog: PluginMarketCatalog? by mutableStateOf(null)
internal var PaintViewModel.pluginMarketLoading: Boolean by mutableStateOf(false)
internal var PaintViewModel.pluginMarketError: String? by mutableStateOf(null)
private var marketSourceLoaded: Boolean = false

internal var PaintViewModel.pluginMarketDownloadingId: String? by mutableStateOf(null)
internal var PaintViewModel.pluginMarketDownloadBytes: Long by mutableLongStateOf(0L)
internal var PaintViewModel.pluginMarketDownloadTotalBytes: Long by mutableLongStateOf(-1L)

internal var PaintViewModel.pluginMarketInstallPrompt: MarketPluginEntry? by mutableStateOf(null)
internal var PaintViewModel.pluginMarketConfirmReadme: String? by mutableStateOf(null)
internal var PaintViewModel.pluginMarketConfirmReadmeLoading: Boolean by mutableStateOf(false)

internal var PaintViewModel.pluginMarketReadmeTarget: MarketPluginEntry? by mutableStateOf(null)
internal var PaintViewModel.pluginMarketReadmeText: String? by mutableStateOf(null)
internal var PaintViewModel.pluginMarketReadmeLoading: Boolean by mutableStateOf(false)
internal var PaintViewModel.pluginMarketReadmeError: String? by mutableStateOf(null)

internal var PaintViewModel.pluginMarketImages: Map<String, Bitmap> by mutableStateOf(emptyMap())

private val marketInflightImages = HashSet<String>()
private var marketCatalogReqSeq = 0L
private var marketReadmeReqSeq = 0L
private var marketConfirmReadmeReqSeq = 0L
private var marketTargetPluginId: String? = null
private val marketActiveCall = AtomicReference<Call?>(null)
private val marketDownloadCancelled = AtomicBoolean(false)

internal fun PaintViewModel.currentAppLocaleTag(): String {
    if (!isAppContextReady()) return Locale.getDefault().toLanguageTag()
    val locale = ConfigurationCompat.getLocales(appContext.resources.configuration)[0] ?: Locale.getDefault()
    return locale.toLanguageTag()
}

internal fun PaintViewModel.currentAppVersionForPlugins(): String =
    BuildConfig.VERSION_NAME.substringBefore('-')

internal fun PaintViewModel.ensurePluginMarketSourceLoaded() {
    if (!isAppContextReady() || marketSourceLoaded) return
    marketSourceLoaded = true
    val saved = prefs.getString(PREF_PLUGIN_MARKET_SOURCE_URL, null)
    pluginMarketSourceUrl = saved?.let { PluginMarketUrlValidator.normalizeOrNull(it) }
        ?: PluginMarketRepository.OFFICIAL_MARKET_INDEX_URL
}

internal fun PaintViewModel.openPluginMarket(targetPluginId: String? = null) {
    ensurePluginMarketSourceLoaded()
    marketTargetPluginId = targetPluginId?.trim()?.takeIf { it.isNotEmpty() }
    pluginMarketOpen = true
    val target = marketTargetPluginId
    if (pluginMarketCatalog != null) {
        if (target != null) {
            findMarketEntry(target)?.let { entry ->
                marketTargetPluginId = null
                requestInstallMarketPlugin(entry)
            }
        }
    } else if (!pluginMarketLoading) {
        refreshPluginMarket()
    }
}

internal fun PaintViewModel.ensurePluginMarketCatalogLoaded() {
    ensurePluginMarketSourceLoaded()
    if (pluginMarketCatalog == null && !pluginMarketLoading) {
        refreshPluginMarket()
    }
}

internal fun PaintViewModel.refreshPluginMarket() {
    if (!isAppContextReady()) return
    ensurePluginMarketSourceLoaded()
    val seq = ++marketCatalogReqSeq
    val targetUrl = pluginMarketSourceUrl
    pluginMarketLoading = true
    pluginMarketError = null
    viewModelScope.launch(Dispatchers.IO) {
        val result = PluginMarketRepository.fetchCatalog(targetUrl)
        withContext(Dispatchers.Main) {
            if (seq != marketCatalogReqSeq) return@withContext
            pluginMarketLoading = false
            result.onSuccess { cat ->
                pluginMarketCatalog = cat
                pluginMarketError = null
                val target = marketTargetPluginId
                if (target != null && pluginMarketOpen) {
                    marketTargetPluginId = null
                    findMarketEntry(target)?.let { entry ->
                        requestInstallMarketPlugin(entry)
                    }
                }
            }.onFailure { err ->
                pluginMarketError = err.message ?: err.javaClass.simpleName
            }
        }
    }
}

internal fun PaintViewModel.setPluginMarketSourceUrl(rawUrl: String): Boolean {
    ensurePluginMarketSourceLoaded()
    val trimmed = rawUrl.trim()
    val nextUrl = if (trimmed.isEmpty()) {
        PluginMarketRepository.OFFICIAL_MARKET_INDEX_URL
    } else {
        PluginMarketUrlValidator.normalizeOrNull(trimmed) ?: return false
    }
    pluginMarketSourceUrl = nextUrl
    if (isAppContextReady()) {
        prefs.edit().putString(PREF_PLUGIN_MARKET_SOURCE_URL, nextUrl).apply()
    }
    pluginMarketCatalog = null
    refreshPluginMarket()
    return true
}

internal fun PaintViewModel.findMarketEntry(pluginId: String): MarketPluginEntry? =
    pluginMarketCatalog?.plugins?.firstOrNull { it.id == pluginId }

internal fun PaintViewModel.loadMarketImage(url: String?) {
    val clean = url?.let { PluginMarketUrlValidator.normalizeOrNull(it) } ?: return
    if (pluginMarketImages.containsKey(clean) || !marketInflightImages.add(clean)) return
    viewModelScope.launch(Dispatchers.IO) {
        val bmp = PluginMarketRepository.fetchBitmap(clean)
        withContext(Dispatchers.Main) {
            marketInflightImages.remove(clean)
            if (bmp != null) {
                pluginMarketImages = pluginMarketImages + (clean to bmp)
            }
        }
    }
}

internal fun PaintViewModel.openMarketPluginReadme(entry: MarketPluginEntry) {
    val url = entry.localizedReadmeUrl(currentAppLocaleTag()) ?: return
    val seq = ++marketReadmeReqSeq
    pluginMarketReadmeTarget = entry
    pluginMarketReadmeText = null
    pluginMarketReadmeError = null
    pluginMarketReadmeLoading = true
    viewModelScope.launch(Dispatchers.IO) {
        val res = PluginMarketRepository.fetchText(url)
        withContext(Dispatchers.Main) {
            if (seq != marketReadmeReqSeq) return@withContext
            pluginMarketReadmeLoading = false
            res.onSuccess { text ->
                pluginMarketReadmeText = text
            }.onFailure { err ->
                pluginMarketReadmeError = err.message ?: err.javaClass.simpleName
            }
        }
    }
}

internal fun PaintViewModel.closeMarketPluginReadme() {
    marketReadmeReqSeq++
    pluginMarketReadmeTarget = null
    pluginMarketReadmeText = null
    pluginMarketReadmeError = null
    pluginMarketReadmeLoading = false
}

internal fun PaintViewModel.requestInstallMarketPlugin(entry: MarketPluginEntry) {
    if (pluginMarketDownloadingId != null || pluginImportBusy) return
    val seq = ++marketConfirmReadmeReqSeq
    pluginMarketInstallPrompt = entry
    pluginMarketConfirmReadme = null
    val readmeUrl = entry.localizedReadmeUrl(currentAppLocaleTag())
    if (readmeUrl == null) {
        pluginMarketConfirmReadmeLoading = false
        return
    }
    pluginMarketConfirmReadmeLoading = true
    viewModelScope.launch(Dispatchers.IO) {
        val res = PluginMarketRepository.fetchText(readmeUrl)
        withContext(Dispatchers.Main) {
            if (seq != marketConfirmReadmeReqSeq || pluginMarketInstallPrompt?.id != entry.id) return@withContext
            pluginMarketConfirmReadmeLoading = false
            pluginMarketConfirmReadme = res.getOrNull()
        }
    }
}

internal fun PaintViewModel.dismissMarketInstallPrompt() {
    marketConfirmReadmeReqSeq++
    pluginMarketInstallPrompt = null
    pluginMarketConfirmReadme = null
    pluginMarketConfirmReadmeLoading = false
}

internal fun PaintViewModel.confirmInstallMarketPlugin(entry: MarketPluginEntry) {
    if (!isAppContextReady() || pluginMarketDownloadingId != null || pluginImportBusy) return
    dismissMarketInstallPrompt()
    marketDownloadCancelled.set(false)
    pluginMarketDownloadingId = entry.id
    pluginMarketDownloadBytes = 0L
    pluginMarketDownloadTotalBytes = -1L
    pluginImportBusy = true

    val appVersion = currentAppVersionForPlugins()
    val confirmedPermissions = entry.permissions

    viewModelScope.launch(Dispatchers.IO) {
        PluginDiagnostics.init(appContext.filesDir)
        val dlResult = PluginMarketRepository.downloadToTempFile(
            context = appContext,
            url = entry.downloadUrl,
            callSlot = marketActiveCall,
        ) { downloaded, total ->
            viewModelScope.launch(Dispatchers.Main) {
                if (pluginMarketDownloadingId == entry.id) {
                    pluginMarketDownloadBytes = downloaded
                    pluginMarketDownloadTotalBytes = total
                }
            }
        }

        val tempFile = dlResult.getOrNull()
        if (tempFile == null) {
            val err = dlResult.exceptionOrNull()
            val cancelled = marketDownloadCancelled.get()
            withContext(Dispatchers.Main) {
                pluginMarketDownloadingId = null
                pluginMarketDownloadBytes = 0L
                pluginMarketDownloadTotalBytes = -1L
                pluginImportBusy = false
                if (!cancelled) {
                    val detail = err?.message ?: err?.javaClass?.simpleName ?: "download"
                    showActionToast(R.string.plugin_market_download_failed, null, detail)
                }
            }
            return@launch
        }

        val installResult = try {
            PluginRepository.installFromFile(
                context = appContext,
                prefs = prefs,
                archiveFile = tempFile,
                appVersion = appVersion,
                preconfirmedPermissions = confirmedPermissions,
            )
        } finally {
            tempFile.delete()
        }

        val list = PluginRepository.scan(appContext, prefs)
        val icons = loadPluginIcons(list)
        val texts = loadPluginTexts(list)
        withContext(Dispatchers.Main) {
            pluginRefreshSeq++
            pluginMarketDownloadingId = null
            pluginMarketDownloadBytes = 0L
            pluginMarketDownloadTotalBytes = -1L
            pluginImportBusy = false
            applyInstalledPluginResult(installResult, list, icons, texts)
        }
    }
}

internal fun PaintViewModel.cancelMarketDownload() {
    marketDownloadCancelled.set(true)
    marketActiveCall.get()?.cancel()
}
