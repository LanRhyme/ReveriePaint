/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.model.InitialBrush
import com.reverie.paint.core.brushstore.ReverieBrushArchive
import com.reverie.paint.core.brushstore.BrushAssetManifest
import com.reverie.paint.core.brushstore.BrushImportPipeline
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.core.brushstore.ResourceStore
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile
import kotlin.coroutines.resume

private const val PENDING_BRUSH_LOAD = "pending_imported_brush_load"

private const val PRIMING_BRUSH_LOAD = "priming_imported_brush_load"

// Cold starts must have a durable marker before readback or JNI, even for an immediate native abort.
// Only call on Dispatchers.IO. Priming and the full list can finish in either order.
private fun PaintViewModel.markBrushRestore(key: String, id: String) {
    if (BrushIdentity.isImported(id) && !prefs.edit().putString(key, id).commit()) {
        android.util.Log.w("ReveriePaint", "Could not persist brush recovery marker")
    }
}

internal fun PaintViewModel.beginImportedBrushLoad(id: String) {
    if (BrushIdentity.isImported(id) && prefs.getString(PENDING_BRUSH_LOAD, null) != id) {
        prefs.edit().putString(PENDING_BRUSH_LOAD, id).apply()
    }
}

internal fun PaintViewModel.finishImportedBrushLoad(id: String) {
    if (BrushIdentity.isImported(id) && prefs.getString(PENDING_BRUSH_LOAD, null) == id) {
        prefs.edit().remove(PENDING_BRUSH_LOAD).apply()
    }
}

private fun PaintViewModel.recoverInterruptedBrushLoad() {
    if (checkedInterruptedBrushLoad) return
    checkedInterruptedBrushLoad = true
    for (key in listOf(PENDING_BRUSH_LOAD, PRIMING_BRUSH_LOAD)) {
        val pending = prefs.getString(key, null) ?: continue
        val recovered = ToolPresetMemory.recoverInterruptedLoad(toolBrushStates, pending)
        if (recovered !== toolBrushStates) {
            toolBrushStates = recovered
            persistToolBrushStates()
        }
        prefs.edit().remove(key).apply()
    }
}

internal fun PaintViewModel.needsBuiltInBrushSync(): Boolean {
    if (!appContextReady) return false
    val lastInstalledHash = prefs.getString("brush_assets_installed_hash", null)
    if (lastInstalledHash != com.reverie.paint.BuildConfig.BUILTIN_BRUSH_ASSETS_HASH) return true
    val dir = ResourceDirs.presets(appContext.filesDir)
    val brushDir = ResourceDirs.tips(appContext.filesDir)
    val patternDir = ResourceDirs.patterns(appContext.filesDir)
    if (!dir.isDirectory || !brushDir.isDirectory || !patternDir.isDirectory) return true
    val presetCount = dir.list()?.size ?: 0
    val brushCount = brushDir.list()?.size ?: 0
    return presetCount < 100 || brushCount < 100
}

private fun PaintViewModel.computeNativeBrushCacheBudgetMb(): Int {
    return try {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val totalGb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
        when {
            info.totalMem <= 0L -> 48
            totalGb <= 4.5 -> 32
            totalGb <= 8.5 -> 48
            else -> 64
        }
    } catch (_: Throwable) {
        48
    }
}

/**
 * 正常冷启动进入画布时，若预设全列表仍在后台索引中，先按上次记录的工具与 presetId
 * 在渲染线程索引笔尖/纹理目录并加载这一支预设，用户可立即落笔绘画。
 */
internal fun PaintViewModel.primeActiveBrushForCanvasEntry() {
    if (!appContextReady || brushPresetsLoaded || activeBrushPrimed || isUpdatingBuiltInBrushes) return
    activeBrushPrimed = true
    val savedToolId = runCatching { prefs().getString("current_tool_id", "brush") }.getOrNull()?.ifBlank { "brush" } ?: "brush"
    val state = toolBrushStates[savedToolId]
    val targetPresetId = state?.presetId.orEmpty()
    val savedMemory = if (targetPresetId.isNotEmpty()) state?.paramMemory?.get(targetPresetId) else null
    val budgetMb = computeNativeBrushCacheBudgetMb()

    viewModelScope.launch(Dispatchers.IO) {
        val dir = ResourceDirs.presets(appContext.filesDir)
        val brushDir = ResourceDirs.tips(appContext.filesDir)
        val patternDir = ResourceDirs.patterns(appContext.filesDir)
        if (!dir.isDirectory) return@launch

        if (!BrushIdentity.isOpen()) {
            BrushStoreBootstrap.openStores(BrushStoreBootstrap.storeRoot(appContext.filesDir))
        }
        val entryFile = targetPresetId.takeIf { it.isNotEmpty() }
            ?.let { BrushIdentity.entry(it) }
            ?.let { File(dir, "${it.name}.${it.ext}").takeIf { f -> f.isFile } }
        val fallbackName = if (savedToolId == "eraser") {
            listOf("a)_Eraser_Circle", "Eraser_circle")
        } else {
            InitialBrush.candidates
        }
        val fallbackFile = entryFile ?: fallbackName.asSequence()
            .flatMap { stem -> BrushImportPipeline.PRESET_EXTS.asSequence().map { ext -> File(dir, "$stem.$ext") } }
            .firstOrNull { it.isFile }
            ?: dir.listFiles()?.firstOrNull { it.isFile && BrushImportPipeline.isPreset(it.name) }
            ?: return@launch

        val mode = when (savedToolId) {
            "brush" -> 0
            "eraser" -> 1
            "smudge" -> 3
            else -> -1
        }
        val primedId = targetPresetId.takeIf { entryFile != null }.orEmpty()
        markBrushRestore(PRIMING_BRUSH_LOAD, primedId)
        runCore(render = false, after = {
            if (BrushIdentity.isImported(primedId)) prefs.edit().remove(PRIMING_BRUSH_LOAD).apply()
        }) {
            if (!nativeBrushBudgetConfigured) {
                ReverieCoreBridge.setBrushCacheBudgetMb(budgetMb)
                nativeBrushBudgetConfigured = true
            }
            ReverieCoreBridge.loadBrushResources(brushDir.absolutePath)
            if (patternDir.exists()) {
                runCatching { ReverieCoreBridge.loadPatternResources(patternDir.absolutePath) }
            }
            val loaded = ReverieCoreBridge.loadBrushPresetFile(fallbackFile.absolutePath)
            if (mode >= 0) {
                ReverieCoreBridge.setToolMode(mode)
            }
            if (loaded && savedMemory != null && savedMemory.size >= 3) {
                ReverieCoreBridge.setBrushSize(savedMemory[0])
                ReverieCoreBridge.setBrushOpacity(savedMemory[1].coerceIn(0.0, 1.0))
                ReverieCoreBridge.setBrushFlow(savedMemory[2].coerceIn(0.0, 1.0))
            }
        }
    }
}

internal fun PaintViewModel.getBuiltInBrushNames(): Set<String> {
    cachedBuiltInNames?.let { return it }
    val names = try {
        appContext.assets.list("paintoppresets")
            ?.filter { BrushImportPipeline.isPreset(it) }
            ?.map { it.substringBeforeLast('.') }?.toSet() ?: emptySet()
    } catch (_: Throwable) {
        emptySet()
    }
    if (names.isNotEmpty()) {
        cachedBuiltInNames = names
    }
    return names
}

internal fun PaintViewModel.loadBrushPresets(force: Boolean = false) {
    if (brushPresetsLoaded && brushPresets.isNotEmpty() && !force) return
    if (isBrushPresetsLoading && !force) return
    isBrushPresetsLoading = true
    if (force) activeBrushPrimed = false
    val needsSync = needsBuiltInBrushSync()
    isUpdatingBuiltInBrushes = needsSync
    loadToolOptions()
    loadViewSettings()
    loadShortcuts()
    loadToolBrushStates()
    recoverInterruptedBrushLoad()
    val savedTool = prefs().getString("current_tool_id", "brush") ?: "brush"
    val restoreId = toolBrushStates[savedTool]?.presetId.orEmpty()

    var lastProgressPostMs = 0L
    val onProgress: (Int, Int) -> Unit = { done, total ->
        val now = SystemClock.uptimeMillis()
        if (total > 0 && (done >= total || now - lastProgressPostMs >= 50L)) {
            lastProgressPostMs = now
            viewModelScope.launch(Dispatchers.Main) {
                if (isBlockingLoading && isUpdatingBuiltInBrushes) {
                    blockingLoadingMessage = getString(R.string.brush_presets_updating_progress, done, total)
                }
            }
        }
    }

    // 把 assets 笔刷预设与笔刷资源的增量同步放到 IO 线程，完成后回主线程建立 UI 列表。
    viewModelScope.launch {
        try {
            val dirs = withContext(Dispatchers.IO) {
                com.reverie.paint.core.brushstore.BrushDiagnostics.init(appContext.filesDir)
                BrushStrokePreviewCache.init(appContext.filesDir)
                val d = copyBundledBrushAssets(if (needsSync) onProgress else null)
                bootstrapBrushStore(d.first)
                markBrushRestore(PENDING_BRUSH_LOAD, restoreId)
                d
            }
            loadBrushPresetsAfterAssets(dirs.first, dirs.second, restoreId)
        } catch (t: Throwable) {
            android.util.Log.e("ReveriePaint", "loadBrushPresets IO failed", t)
            isBrushPresetsLoading = false
            isUpdatingBuiltInBrushes = false
            brushPresetsLoaded = false
            if (currentPage == Page.PAINTING && isBlockingLoading &&
                (blockingLoadingMessage == getString(R.string.brush_presets_loading) ||
                    blockingLoadingMessage.startsWith(getString(R.string.brush_presets_updating).removeSuffix("...")))
            ) {
                isBlockingLoading = false
            }
        }
    }
}

/**
 * 启动时初始化笔刷存储（快照 + 覆盖）。
 * 失败时 [com.reverie.paint.core.brushstore.BrushStoreBootstrap.readOnly] 为 true，VM 进入只读兜底。
 */
private fun PaintViewModel.bootstrapBrushStore(presetDir: File) {
    val ctx = appContext
    val stamp = com.reverie.paint.BuildConfig.BUILTIN_BRUSH_ASSETS_HASH
    com.reverie.paint.core.brushstore.BrushStoreBootstrap.run(
        filesDir = ctx.filesDir,
        presetDir = presetDir,
        installStamp = stamp,
        readAssets = {
            val am = ctx.assets
            (am.list("paintoppresets") ?: emptyArray())
                .filter { com.reverie.paint.core.brushstore.BrushStoreBootstrap.isFactoryPreset(it) }
                .associateWith { n -> am.open("paintoppresets/$n").use { it.readBytes() } }
        },
        migrate = {
            migrateLegacyBrushParams(presetDir).also {
                toolBrushStates = com.reverie.paint.core.brushstore.ToolMemoryMigration.run(toolBrushStates) {
                    toolBrushStates = it
                    persistToolBrushStates()
                }
            }
        },
    )
}

/** W-07：首次进入时把旧 legacyParams 迁成覆盖；成功后写 schema，之后直接返回 true */
private fun PaintViewModel.migrateLegacyBrushParams(presetDir: File): Boolean {
    val ctx = appContext
    val fromSchema = com.reverie.paint.core.brushstore.LegacyBrushParamsMigrator.migratedSchema(ctx)
    if (fromSchema >= com.reverie.paint.core.brushstore.LegacyBrushParamsMigrator.CURRENT_SCHEMA) return true
    val legacy = loadBrushParams()
    val raw = prefs().getString("brush_params", null)
    val ts = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
    com.reverie.paint.core.brushstore.LegacyBrushParamsMigrator.run(
        com.reverie.paint.core.brushstore.BrushStoreBootstrap.storeRoot(ctx.filesDir),
        presetDir,
        legacy,
        raw,
        ts,
        fromSchema = fromSchema,
    )
    com.reverie.paint.core.brushstore.LegacyBrushParamsMigrator.setMigratedSchema(ctx, com.reverie.paint.core.brushstore.LegacyBrushParamsMigrator.CURRENT_SCHEMA)
    return true
}

/**
 * assets -> filesDir 的增量同步：
 * - 同版本快路径直接返回；
 * - 升级或首次安装时读取构建期生成的 `brush_factory_manifest.json`，仅提取新增或 MD5 变更的笔尖/纹理并批量登记一次。
 */
private fun PaintViewModel.copyBundledBrushAssets(
    onProgress: ((done: Int, total: Int) -> Unit)? = null,
): Pair<File, File> {
    val dir = ResourceDirs.presets(appContext.filesDir)
    val brushDir = ResourceDirs.tips(appContext.filesDir)
    val patternDir = ResourceDirs.patterns(appContext.filesDir)
    val lastInstalledHash = prefs.getString("brush_assets_installed_hash", null)
    val isHashMatched = lastInstalledHash == com.reverie.paint.BuildConfig.BUILTIN_BRUSH_ASSETS_HASH
    val lastInstalledVersion = prefs.getInt("brush_assets_installed_version", -1)
    val isVersionMatched = isHashMatched || (lastInstalledVersion == com.reverie.paint.BuildConfig.VERSION_CODE)

    val storeRoot = BrushStoreBootstrap.storeRoot(appContext.filesDir)
    val factoryResFile = File(storeRoot, com.reverie.paint.core.backup.BrushBackupMerge.FACTORY_RESOURCES_FILE)

    // 若当前版本已拷贝过资源且目标目录健全，秒级快速返回
    if (isVersionMatched && dir.exists() && brushDir.exists() && patternDir.exists() && factoryResFile.exists()) {
        val presetCount = dir.list()?.size ?: 0
        val brushCount = brushDir.list()?.size ?: 0
        if (presetCount >= 100 && brushCount >= 100) {
            return dir to brushDir
        }
    }

    if (!dir.exists()) dir.mkdirs()
    if (!brushDir.exists()) brushDir.mkdirs()
    if (!patternDir.exists()) patternDir.mkdirs()

    val assets = appContext.assets
    val currentManifest = runCatching {
        assets.open(BrushAssetManifest.ASSET_FILE_NAME).bufferedReader().use {
            BrushAssetManifest.parse(it.readText())
        }
    }.getOrNull()

    val installedManifestFile = File(storeRoot, BrushAssetManifest.INSTALLED_FILE_NAME)
    val prevManifest = if (installedManifestFile.isFile) {
        runCatching { BrushAssetManifest.parse(installedManifestFile.readText()) }.getOrNull()
    } else null

    val rStore = BrushStoreBootstrap.resourceStore(appContext.filesDir)

    if (currentManifest != null) {
        if (!factoryResFile.exists() || !isVersionMatched) {
            runCatching {
                val presetNames = currentManifest.paintoppresets.keys.filter {
                    BrushImportPipeline.isPreset(it)
                }
                com.reverie.paint.core.backup.BrushBackupMerge.saveFactoryResources(
                    appContext.filesDir,
                    currentManifest.brushes.keys.toList(),
                    currentManifest.patterns.keys.toList(),
                    presetNames,
                )
            }
        }

        val tipDiff = BrushAssetManifest.diffSection(prevManifest?.brushes, currentManifest.brushes)
        val patDiff = BrushAssetManifest.diffSection(prevManifest?.patterns, currentManifest.patterns)
        val batch = ArrayList<ResourceStore.BatchEntry>()

        val tipDelta = tipDiff.addedOrChanged.toHashSet()
        for ((name, md5) in currentManifest.brushes) {
            if (name in tipDelta || !rStore.isRegisteredAndIntact(ResourceStore.Kind.TIP, name, md5)) {
                batch.add(ResourceStore.BatchEntry(ResourceStore.Kind.TIP, name, md5))
            }
        }
        val patDelta = patDiff.addedOrChanged.toHashSet()
        for ((name, md5) in currentManifest.patterns) {
            if (name in patDelta || !rStore.isRegisteredAndIntact(ResourceStore.Kind.PATTERN, name, md5)) {
                batch.add(ResourceStore.BatchEntry(ResourceStore.Kind.PATTERN, name, md5))
            }
        }

        if (batch.isNotEmpty()) {
            try {
                rStore.registerBatch(
                    entries = batch,
                    readBytes = { entry ->
                        val folder = if (entry.kind == ResourceStore.Kind.TIP) "brushes" else "patterns"
                        assets.open("$folder/${entry.fileName}").use { it.readBytes() }
                    },
                    onProgress = onProgress,
                )
            } catch (e: Exception) {
                android.util.Log.e("ReveriePaint", "incremental resource copy failed", e)
            }
        }

        runCatching {
            storeRoot.mkdirs()
            com.reverie.paint.core.brushstore.AtomicFiles.writeText(
                installedManifestFile,
                BrushAssetManifest.toJson(currentManifest),
            )
        }
    } else {
        // 兜底: 若未找到构建清单，退回目录扫描并用 registerBatch 一次落盘 resources.json
        val brushAssetNames = assets.list("brushes") ?: emptyArray()
        val patternAssetNames = assets.list("patterns") ?: emptyArray()
        if (!factoryResFile.exists() || !isVersionMatched) {
            runCatching {
                val presetNames = assets.list("paintoppresets")?.filter {
                    BrushImportPipeline.isPreset(it)
                } ?: emptyList()
                com.reverie.paint.core.backup.BrushBackupMerge.saveFactoryResources(
                    appContext.filesDir,
                    brushAssetNames.toList(),
                    patternAssetNames.toList(),
                    presetNames,
                )
            }
        }
        val batch = ArrayList<ResourceStore.BatchEntry>(brushAssetNames.size + patternAssetNames.size)
        for (name in brushAssetNames) batch.add(ResourceStore.BatchEntry(ResourceStore.Kind.TIP, name))
        for (name in patternAssetNames) batch.add(ResourceStore.BatchEntry(ResourceStore.Kind.PATTERN, name))
        try {
            rStore.registerBatch(
                entries = batch,
                readBytes = { entry ->
                    val folder = if (entry.kind == ResourceStore.Kind.TIP) "brushes" else "patterns"
                    assets.open("$folder/${entry.fileName}").use { it.readBytes() }
                },
                onProgress = onProgress,
            )
        } catch (e: Exception) {
            android.util.Log.e("ReveriePaint", "fallback batch resource copy failed", e)
        }
    }

    try {
        prefs.edit()
            .putString("brush_assets_installed_hash", com.reverie.paint.BuildConfig.BUILTIN_BRUSH_ASSETS_HASH)
            .putInt("brush_assets_installed_version", com.reverie.paint.BuildConfig.VERSION_CODE)
            .apply()
    } catch (_: Exception) {
    }
    return dir to brushDir
}

/** [loadBrushPresets] 的后续流程 (依赖 assets 已就位, 在主线程执行) */
private fun PaintViewModel.loadBrushPresetsAfterAssets(
    dir: File,
    brushDir: File,
    restoreId: String,
) {
    // Restore persisted user brush groups and custom order
    loadBrushGroups()
    loadCategoryOrder()
    // 分组 / 排序 / 常用 / 最近 / 快捷栏顺序按 id 存；旧名字键在这里（identity 已就绪后）一次性迁移
    loadBrushIdPrefs()
    // Build the list on the render thread (JNI reads), but assign the
    // Compose state on the MAIN thread: mutableStateOf written from the
    // render HandlerThread is not reliably visible to composition.
    val list = ArrayList<BrushPresetInfo>()
    val budgetMb = computeNativeBrushCacheBudgetMb()
    runCore(after = {
        try {
            android.util.Log.d("ReveriePaint", "loadBrushPresets assign=${list.size}")
            // Re-apply the persisted user order (same policy as reloadBrushPresets)
            val rank = brushOrder.withIndex().associate { it.value to it.index }
            val ordered =
                if (rank.isEmpty()) list.toList()
                else list.toList().sortedBy { rank[it.id] ?: (rank.size + it.index) }
            cachedToolPresetSizes.clear()
            com.reverie.paint.core.brushstore.BrushApply.invalidateNativeMetaCache()
            brushPresets = ordered
            brushPresetsLoaded = true
            if (ordered.isNotEmpty()) {
                val savedToolId = prefs().getString("current_tool_id", "brush") ?: "brush"
                if (activeBrushPrimed && currentPage == Page.PAINTING) {
                    val activeId = toolBrushStates[currentToolId]?.presetId
                    val activeMatch = activeId?.let { id -> ordered.firstOrNull { it.id == id } }
                    if (activeMatch != null) {
                        brushPresetIndex = activeMatch.index
                        if (isInfiniteCanvas) {
                            // Priming loads only the native preset. Bind its remembered size without
                            // recording a user selection, changing the tool slot or toggling eraser mode.
                            if (isPresetLoading) queuedPresetIndex = activeMatch.index
                            else dispatchPresetLoad(activeMatch.index)
                        }
                    } else if (brushPresetIndex < 0) {
                        applyTool(savedToolId, force = true)
                    }
                } else {
                    applyTool(savedToolId, force = true)
                }
            }
            if (currentPage == Page.PAINTING && isBlockingLoading &&
                (blockingLoadingMessage == getString(R.string.brush_presets_loading) ||
                    blockingLoadingMessage.startsWith(getString(R.string.brush_presets_updating).removeSuffix("...")))
            ) {
                isBlockingLoading = false
                frontBufferQuietUntilMs = FrontBufferQuiet.onDocumentLoaded(
                    SystemClock.uptimeMillis(),
                    PaintViewModel.NEW_CANVAS_FRONT_BUFFER_QUIET_MS,
                )
            }
            // A deleted preset, a primed canvas or a non-drawing tool may skip dispatchPresetLoad.
            if (!isPresetLoading || ordered.none { it.index == brushPresetIndex && it.id == restoreId }) {
                finishImportedBrushLoad(restoreId)
            }
        } finally {
            isBrushPresetsLoading = false
            isUpdatingBuiltInBrushes = false
        }
    }) {
        try {
            android.util.Log.d("ReveriePaint", "loadBrushPresets runCore start")
            if (!nativeBrushBudgetConfigured) {
                ReverieCoreBridge.setBrushCacheBudgetMb(budgetMb)
                nativeBrushBudgetConfigured = true
            }
            val nrb = ReverieCoreBridge.loadBrushResources(brushDir.absolutePath)
            android.util.Log.d("ReveriePaint", "loadBrushResources count=$nrb")
            val patternDir = ResourceDirs.patterns(appContext.filesDir)
            if (patternDir.exists()) {
                try {
                    ReverieCoreBridge.loadPatternResources(patternDir.absolutePath)
                } catch (_: Throwable) {
                }
            }
            val n = ReverieCoreBridge.loadBrushPresetsFromDir(dir.absolutePath)
            android.util.Log.d("ReveriePaint", "loadBrushPresets count=$n")
            val builtInNames = getBuiltInBrushNames()
            val groupsSnapshot = userBrushGroups
            list.clear()
            list.addAll(scanNativePresets(n, builtInNames, groupsSnapshot))
            android.util.Log.d("ReveriePaint", "loadBrushPresets list=${list.size}")
        } catch (t: Throwable) {
            android.util.Log.e("ReveriePaint", "loadBrushPresets runCore op failed", t)
        }
    }
}

/**
 * 引擎刚加载完预设表后，把它读成 UI 列表的唯一入口（启动加载与 reloadBrushPresets 共用）。
 * 只索引 id/名字/磁盘路径，不再在扫描期通过 JNI 全量读取缩略图字节。
 */
internal fun PaintViewModel.scanNativePresets(
    n: Int,
    builtInNames: Set<String>,
    groups: Map<String, String> = userBrushGroups,
): List<BrushPresetInfo> =
    (0 until n).map { i ->
        val nm = ReverieCoreBridge.brushPresetName(i)
        val id = BrushStoreVm.idForScanned(nm)
        val isBuiltIn = builtInNames.contains(nm)
        BrushPresetInfo(
            index = i,
            id = id,
            name = nm,
            filePath = ReverieCoreBridge.brushPresetPath(i),
            group = groups[id] ?: if (isBuiltIn) inferBrushGroup(nm) else BrushGroupIds.IMPORTED,
            isBuiltIn = isBuiltIn,
        )
    }

// ---- User-defined brush groups ----------------------------------

/**
 * Import documents (revp, kra, psd, images) and convert them to .revp projects.
 */
fun PaintViewModel.importDocuments(
    uris: List<android.net.Uri>,
    context: android.content.Context,
) {
    if (uris.isEmpty()) return
    isBlockingLoading = true
    blockingLoadingMessage = getString(R.string.project_importing_progress)

    viewModelScope.launch(Dispatchers.IO) {
        val destDir = (currentFolder?.let { File(it.filePath) } ?: projectDir()).apply {
            if (!exists()) mkdirs()
        }
        val cacheDir = context.cacheDir.apply { if (!exists()) mkdirs() }
        var successCount = 0
        var lastImportedName = ""

        try {
            for ((index, uri) in uris.withIndex()) {
                if (uris.size > 1) {
                    withContext(Dispatchers.Main) {
                        blockingLoadingMessage = "${getString(R.string.project_importing_progress)} (${index + 1}/${uris.size})"
                    }
                }
                var tempFile: File? = null
                try {
                    val defaultName = getString(R.string.project_default_import_name)
                    val originalName = queryFileName(context, uri) ?: "${defaultName}_${System.currentTimeMillis() % 10000}"
                    val ext = originalName.substringAfterLast('.', "").lowercase()
                    val baseName = originalName.substringBeforeLast('.', originalName)
                    val safeName = ImageImportHelper.sanitizeFileName(originalName, defaultName)

                    val tmp = File.createTempFile("import_temp_", "_$safeName", cacheDir)
                    tempFile = tmp
                    openStreamSafely(context, uri)?.use { input ->
                        tmp.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }

                    if (!tmp.exists() || tmp.length() == 0L) {
                        continue
                    }

                    // Deduplicate project name in destDir
                    var candidateName = baseName.ifBlank { defaultName }
                    var targetFile = File(destDir, "$candidateName.revp")
                    var counter = 1
                    while (targetFile.exists()) {
                        candidateName = "$baseName ($counter)"
                        targetFile = File(destDir, "$candidateName.revp")
                        counter++
                    }

                    // Sniff real file header first so misnamed images (e.g. JPEG/WebP with .png ext)
                    // never fail Qt's extension-driven loader or 128MB QImageReader limit.
                    val sniffed = sniffFileFormat(tmp)
                    val resolvedExt = when {
                        sniffed in setOf("revp", "kra", "psd") -> sniffed!!
                        sniffed != null -> sniffed
                        ext in setOf("revp", "kra", "psd") -> ext
                        else -> ext
                    }

                    val success = when (resolvedExt) {
                        "revp" -> {
                            tmp.copyTo(targetFile, overwrite = true)
                            targetFile.exists() && targetFile.length() > 0
                        }
                        "kra" -> {
                            convertViaCore(tmp, targetFile, candidateName, format = "kra")
                        }
                        "psd" -> {
                            convertViaCore(tmp, targetFile, candidateName, format = "psd")
                        }
                        else -> {
                            val bmp = ImageImportHelper.decodeFileSafely(tmp)
                            if (bmp != null) {
                                convertBitmapViaCore(bmp, targetFile)
                            } else {
                                false
                            }
                        }
                    }

                    if (success) {
                        purgeTimelapseFrames(com.reverie.paint.model.Project(name = candidateName, filePath = targetFile.absolutePath))
                        successCount++
                        lastImportedName = candidateName
                    }
                } catch (t: Throwable) {
                    android.util.Log.e("RP_IMPORT", "Failed to import uri: $uri", t)
                } finally {
                    tempFile?.delete()
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                isBlockingLoading = false
                refreshProjects()
                if (successCount > 0) {
                    val msg = if (successCount == 1) {
                        getString(R.string.toast_project_import_single_success, lastImportedName)
                    } else {
                        getQuantityString(R.plurals.toast_project_import_multiple_success, successCount, successCount)
                    }
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(context, getString(R.string.toast_project_import_unsupported), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

internal suspend fun PaintViewModel.convertBitmapViaCore(
    bitmap: Bitmap,
    destFile: File,
): Boolean = suspendCancellableCoroutine { cont ->
    runCore(
        render = false,
        after = {
            cont.resume(destFile.exists() && destFile.length() > 0)
        },
    ) {
        try {
            if (ReverieCoreBridge.newDocument(bitmap.width, bitmap.height)) {
                val bgName = getString(R.string.layer_default_background)
                val layer1Name = getString(R.string.layer_default_paint_layer, 1)
                if (ReverieCoreBridge.layerCount() >= 2) {
                    ReverieCoreBridge.setLayerName(0, bgName)
                    ReverieCoreBridge.setLayerName(1, layer1Name)
                }
                val stampBmp = ImageImportHelper.swapRedAndBlueForStamp(bitmap)
                try {
                    ReverieCoreBridge.stampBitmap(0, 0, stampBmp)
                } finally {
                    stampBmp.recycle()
                }
                ReverieCoreBridge.clearUndoHistory()
                ReverieCoreBridge.setUndoLimit(maxUndoSteps)
                val extraJson = """
                {
                    "strokeCount": 0,
                    "elapsedSeconds": 0,
                    "createdTime": ${System.currentTimeMillis()},
                    "colorMode": "RGB 8-bit",
                    "layerCount": ${ReverieCoreBridge.layerCount()}
                }
                """.trimIndent()
                ReverieCoreBridge.saveRevp(destFile.absolutePath, extraJson, null)
            }
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
            ReverieCoreBridge.closeDocument()
            releaseReclaimableCaches(aggressive = true)
            System.gc()
        }
    }
}

internal suspend fun PaintViewModel.convertViaCore(
    srcFile: File,
    destFile: File,
    name: String,
    format: String,
): Boolean = suspendCancellableCoroutine { cont ->
    runCore(
        render = false,
        after = {
            cont.resume(destFile.exists() && destFile.length() > 0)
        },
    ) {
        try {
            val loaded = when (format) {
                "psd" -> ReverieCoreBridge.loadPsd(srcFile.absolutePath)
                "kra" -> ReverieCoreBridge.loadRevp(srcFile.absolutePath)
                else -> ReverieCoreBridge.loadPng(srcFile.absolutePath)
            }
            if (loaded) {
                ReverieCoreBridge.setUndoLimit(maxUndoSteps)
                val extraJson = """
                {
                    "strokeCount": 0,
                    "elapsedSeconds": 0,
                    "createdTime": ${System.currentTimeMillis()},
                    "colorMode": "RGB 8-bit",
                    "layerCount": ${ReverieCoreBridge.layerCount()}
                }
                """.trimIndent()
                ReverieCoreBridge.saveRevp(destFile.absolutePath, extraJson, null)
            }
        } finally {
            // 导入转换完成后立即释放 native 文档, 避免多图层超大工程驻留在 g_core 累积内存峰值
            ReverieCoreBridge.closeDocument()
            releaseReclaimableCaches(aggressive = true)
            System.gc()
        }
    }
}

/**
 * 根据文件头特征字与结构探测文件真实格式，防止系统 SAF 文件选择器丢扩展名时误判。
 */
internal fun sniffFileFormat(file: File): String? {
    if (!file.exists() || file.length() < 2L) return null
    try {
        file.inputStream().use { input ->
            val header = ByteArray(16)
            val read = input.read(header)
            val sniffed = ImageImportHelper.sniffFormatFromHeader(header, read) ?: return null
            if (sniffed == "zip") {
                try {
                    ZipFile(file).use { zip ->
                        if (zip.getEntry("meta.json") != null || zip.getEntry("layers.xml") != null) {
                            return "revp"
                        }
                        if (zip.getEntry("maindoc.xml") != null || zip.getEntry("mimetype") != null) {
                            return "kra"
                        }
                    }
                } catch (_: Exception) {}
                return "revp"
            }
            return sniffed
        }
    } catch (_: Exception) {}
    return null
}

internal fun openStreamSafely(context: android.content.Context, uri: android.net.Uri): java.io.InputStream? =
    ImageImportHelper.openInputStreamWithFallback(context, uri)

internal fun queryFileName(context: android.content.Context, uri: android.net.Uri): String? {
    if (uri.scheme == "content") {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1) {
                        return cursor.getString(idx)
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("RP_IMPORT", "queryFileName failed", e)
        }
    } else if (uri.scheme == "http" || uri.scheme == "https") {
        val raw = uri.path?.substringAfterLast('/')?.substringBefore('?')
        if (!raw.isNullOrBlank()) {
            return raw
        }
        return "web_image_${System.currentTimeMillis() % 10000}.jpg"
    }
    return uri.path?.substringAfterLast('/')
}

fun isBrushUri(context: android.content.Context, uri: android.net.Uri): Boolean {
    val name = queryFileName(context, uri) ?: uri.path ?: ""
    val ext = name.substringAfterLast('.', "").substringBefore('?').lowercase()
    if (ext in BrushImportPipeline.PRESET_EXTS ||
        ext in listOf(ReverieBrushArchive.EXT, "bundle", "abr", "gbr", "gih")
    ) return true
    if (ext == "zip") {
        try {
            openStreamSafely(context, uri)?.use { inStream ->
                java.util.zip.ZipInputStream(inStream).use { zipIn ->
                    var count = 0
                    while (count < 100) {
                        val entry = zipIn.nextEntry ?: break
                        val eName = entry.name
                        if (eName.contains("paintoppresets/") ||
                            eName.contains("brushes/") ||
                            com.reverie.paint.core.brushstore.BrushImportPipeline.isPreset(eName) ||
                            eName.endsWith(".gbr", ignoreCase = true) ||
                            eName.endsWith(".abr", ignoreCase = true) ||
                            eName.endsWith(".${ReverieBrushArchive.EXT}", ignoreCase = true) ||
                            eName.endsWith(".bundle", ignoreCase = true) ||
                            eName == "META-INF/manifest.xml"
                        ) {
                            return true
                        }
                        count++
                    }
                }
            }
        } catch (_: Exception) {}
    }
    val mime = try { context.contentResolver.getType(uri) } catch (_: Exception) { null }
    if (mime == ReverieBrushArchive.MIME) return true
    if (mime != null && (mime.contains("kpp") || mime.contains("myb") || mime.contains("bundle") || mime.contains("photoshop-brush") || mime.contains("paintoppreset"))) {
        return true
    }
    return false
}

fun isImageFile(context: android.content.Context, uri: android.net.Uri): Boolean {
    val name = queryFileName(context, uri) ?: uri.path ?: ""
    val ext = name.substringAfterLast('.', "").substringBefore('?').lowercase()
    if (ext in listOf("png", "jpg", "jpeg", "webp", "bmp", "gif", "heic", "heif", "avif")) return true
    if (uri.scheme == "http" || uri.scheme == "https") {
        if (uri.toString().contains("image", ignoreCase = true)) return true
    }
    val mime = try { context.contentResolver.getType(uri) } catch (e: Exception) { null }
    return mime?.startsWith("image/") == true
}

fun PaintViewModel.importImageUriToNewLayer(
    uri: android.net.Uri,
    context: android.content.Context,
    activateTransform: Boolean = false,
) {
    val session = documentTasks
    val appCtx = if (isAppContextReady()) appContext else context.applicationContext
    val defaultImportName = if (activateTransform) {
        getString(R.string.layer_default_import_image)
    } else {
        getString(R.string.project_default_import_image_name)
    }
    val fullName = queryFileName(appCtx, uri) ?: defaultImportName
    val layerName = fullName.substringBeforeLast('.', fullName).take(30).ifBlank { defaultImportName }
    viewModelScope.launch(Dispatchers.IO) {
        try {
            val bmp = ImageImportHelper.decodeUriSafely(appCtx, uri)
            if (bmp != null) {
                withContext(Dispatchers.Main) {
                    if (documentTasks !== session) {
                        bmp.recycle()
                        return@withContext
                    }
                    importImageToNewLayer(bmp, layerName = layerName) {
                        if (activateTransform) {
                            transformSession.importPending = true
                            applyTool(com.reverie.paint.model.Tool.TRANSFORM.id)
                        } else {
                            showActionToast(R.string.toast_project_inserted_layer, R.drawable.ic_check, layerName)
                        }
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    if (documentTasks !== session) return@withContext
                    val errRes = if (activateTransform) {
                        R.string.canvas_toast_image_load_failed
                    } else {
                        R.string.toast_project_decode_image_failed
                    }
                    android.widget.Toast.makeText(appCtx, getString(errRes), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        } catch (t: Throwable) {
            android.util.Log.e("RP_IMPORT", "importImageUriToNewLayer failed", t)
            withContext(Dispatchers.Main) {
                if (documentTasks !== session) return@withContext
                android.widget.Toast.makeText(
                    appCtx,
                    getString(R.string.toast_project_import_image_failed, t.localizedMessage ?: ""),
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
}

fun PaintViewModel.handleIncomingUris(
    uris: List<android.net.Uri>,
    context: android.content.Context,
) {
    if (uris.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
        val brushUris = mutableListOf<android.net.Uri>()
        val otherUris = mutableListOf<android.net.Uri>()
        for (u in uris) {
            if (isBrushUri(context, u)) {
                brushUris.add(u)
            } else {
                otherUris.add(u)
            }
        }

        withContext(Dispatchers.Main) {
            if (brushUris.isNotEmpty()) {
                pendingExternalBrushUris = brushUris
            }
            if (otherUris.isNotEmpty()) {
                if (currentPage == Page.PAINTING) {
                    if (otherUris.size == 1 && isImageFile(context, otherUris[0])) {
                        pendingExternalImageUri = otherUris[0]
                    } else {
                        importDocuments(otherUris, context)
                        showActionToast(R.string.toast_project_imported_to_gallery, R.drawable.ic_import)
                    }
                } else {
                    importDocuments(otherUris, context)
                }
            }
        }
    }
}


