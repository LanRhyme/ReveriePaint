/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.core.brushstore.BrushDiagnostics
import com.reverie.paint.core.brushstore.BrushFileFormat
import com.reverie.paint.core.brushstore.BrushGroupIdMigration
import com.reverie.paint.core.brushstore.BrushIdPrefs
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushImportPipeline
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.core.brushstore.ResourceStore
import com.reverie.paint.model.BrushReorderLogic
import java.io.IOException
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import java.io.File
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

    internal fun PaintViewModel.prefs() =
        appContext.getSharedPreferences("brush_groups", android.content.Context.MODE_PRIVATE)

    internal fun PaintViewModel.brushIdKvGroups() = BrushIdPrefs.SharedPrefsKv(prefs())
    internal fun PaintViewModel.brushIdKvMain() =
        BrushIdPrefs.SharedPrefsKv(prefs)

    /** 名字 → id 的一次性迁移（幂等）。identity 没打开时不能迁：全部会被当成对不上。 */
    internal fun PaintViewModel.migrateBrushPrefsToIds() {
        if (!appContextReady || !BrushIdentity.isOpen()) return
        val g = brushIdKvGroups(); val m = brushIdKvMain()
        if (!BrushIdPrefs.needsMigration(g, m)) return
        BrushIdPrefs.migrate(g, m, BrushIdPrefs.resolverFor(ResourceDirs.presets(appContext.filesDir)))
    }

    /** 分组/排序/常用/最近/快捷栏顺序：迁移后从 id 键读取（只此一处）。 */
    private var _abrBlendPolicy = androidx.compose.runtime.mutableStateOf(AbrBlendModes.Policy.COMPAT_SAFE)
    private var _abrBlendPolicyLoaded = false

    internal var PaintViewModel.abrBlendPolicy: AbrBlendModes.Policy
        get() {
            if (!_abrBlendPolicyLoaded) {
                loadAbrBlendPolicy()
            }
            return _abrBlendPolicy.value
        }
        set(value) {
            _abrBlendPolicy.value = value
            try {
                prefs
                    .edit()
                    .putString("abr_blend_policy", value.name)
                    .apply()
            } catch (e: Exception) {
                android.util.Log.e("ReveriePaint", "save abr_blend_policy failed", e)
            }
        }

    internal fun PaintViewModel.loadAbrBlendPolicy() {
        if (_abrBlendPolicyLoaded || !appContextReady) return
        _abrBlendPolicyLoaded = true
        val saved = prefs
            .getString("abr_blend_policy", null)
        if (saved != null) {
            runCatching { AbrBlendModes.Policy.valueOf(saved) }.getOrNull()?.let {
                _abrBlendPolicy.value = it
            }
        }
    }

    internal fun PaintViewModel.loadBrushIdPrefs() {
        migrateBrushPrefsToIds()
        migrateBrushGroupIds()
        val s = BrushIdPrefs.load(brushIdKvGroups(), brushIdKvMain())
        // 备份恢复/旧数据兜底：读到内存的组值一律归一成稳定 id（未知自定义名原样保留）
        userBrushGroups = s.groups.mapValues { canonicalBrushGroupId(it.value) }
            .filterValues { it.isNotBlank() && it !in BrushGroupIds.PINNED }
        brushOrder = s.order
        favoriteBrushIds = s.favorites
        recentBrushIds = s.recents
        quickBrushOrder = s.quick
        brushIdPrefsLoaded = true
    }

    /** 旧中文分组键 → 稳定 ASCII id 的一次性迁移（幂等，带版本号）。 */
    internal fun PaintViewModel.migrateBrushGroupIds() {
        if (!appContextReady) return
        val groupsKv = brushIdKvGroups()
        if (!BrushGroupIdMigration.needsMigration(groupsKv)) return
        BrushGroupIdMigration.migrate(
            groupsKv = groupsKv,
            mainKv = BrushIdPrefs.SharedPrefsKv(prefs),
        )
    }

    internal fun PaintViewModel.loadBrushGroups() {
        val customsJson = prefs().getString("custom_groups", null)
        customBrushGroups = if (customsJson != null) {
            runCatching {
                val arr = org.json.JSONArray(customsJson)
                (0 until arr.length()).map { canonicalBrushGroupId(arr.getString(it)) }.filter {
                    it.isNotBlank() && !isGenericBrushGroupName(it) && it !in BrushGroupIds.BUILT_IN
                }.distinct()
            }.getOrDefault(emptyList())
        } else emptyList()
    }

    internal fun PaintViewModel.saveBrushGroups() {
        try {
            val cust = org.json.JSONArray()
            for (g in customBrushGroups) cust.put(canonicalBrushGroupId(g))
            prefs().edit()
                .putString(
                    BrushIdPrefs.GROUPS_IDS,
                    BrushIdPrefs.encodeGroups(userBrushGroups.mapValues { canonicalBrushGroupId(it.value) }),
                )
                .putString("custom_groups", cust.toString())
                .apply()
        } catch (e: Exception) {
            android.util.Log.e("ReveriePaint", "saveBrushGroups failed", e)
        }
    }

    /** UI 的拖拽/选择/菜单状态按显示名暂存；落到偏好前在这里一次性换成 id。 */
    internal fun PaintViewModel.presetIdOf(name: String): String? = brushPresets.firstOrNull { it.name == name }?.id

    /** Create a new user brush group. Returns false if the name exists. */
    internal fun PaintViewModel.createBrushGroup(name: String): Boolean {
        val n = canonicalBrushGroupId(name.trim())
        if (n.isEmpty()) return false
        // 内置分类的 id 与历史显示名都不允许再被创建成用户分组（否则 id 语义会冲突）
        if (customBrushGroups.contains(n) || n in BrushGroupIds.BUILT_IN) return false
        customBrushGroups = customBrushGroups + n
        saveBrushGroups()
        return true
    }

    /** Move a preset into a group (or back to its inferred group). */
    internal fun PaintViewModel.moveBrushToGroup(presetName: String, group: String) {
        val id = presetIdOf(presetName) ?: return
        val target = canonicalBrushGroupId(group.trim())
        if (target.isBlank() || target in BrushGroupIds.PINNED) return
        userBrushGroups = userBrushGroups + (id to target)
        saveBrushGroups()
        // Refresh the displayed group of this preset
        brushPresets = brushPresets.map {
            if (it.id == id) it.copy(group = target) else it
        }
    }

    internal fun PaintViewModel.saveBrushOrder() {
        try {
            val arr = org.json.JSONArray()
            for (n in brushOrder) arr.put(n)
            prefs().edit().putString(BrushIdPrefs.ORDER_IDS, arr.toString()).apply()
        } catch (e: Exception) {
            android.util.Log.e("ReveriePaint", "saveBrushOrder failed", e)
        }
    }

    /** Move a preset up/down within its current list position. */
    internal fun PaintViewModel.moveBrushUp(presetName: String) {
        reorderBrush(presetName, -1)
    }

    internal fun PaintViewModel.moveBrushDown(presetName: String) {
        reorderBrush(presetName, 1)
    }

    internal fun PaintViewModel.reorderBrush(presetName: String, delta: Int) {
        val cur = brushPresets
        val idx = cur.indexOfFirst { it.name == presetName }
        val to = idx + delta
        if (idx < 0 || to < 0 || to >= cur.size) return
        val newList = cur.toMutableList()
        val t = newList[idx]
        newList[idx] = newList[to]
        newList[to] = t
        brushPresets = newList
        brushOrder = newList.map { it.id }
        saveBrushOrder()
    }

    /** 拖拽直接指定位置重排序 */
    internal fun PaintViewModel.reorderBrushPresets(fromIndex: Int, toIndex: Int) {
        if (fromIndex == toIndex || fromIndex !in brushPresets.indices || toIndex !in brushPresets.indices) return
        val newList = brushPresets.toMutableList()
        val item = newList.removeAt(fromIndex)
        newList.add(toIndex, item)
        brushPresets = newList
        brushOrder = newList.map { it.id }
        saveBrushOrder()
    }

    internal fun PaintViewModel.reorderBrushInView(fromName: String, toName: String) {
        if (fromName == toName) return
        val curList = brushPresets.toMutableList()
        val fromIdx = curList.indexOfFirst { it.name == fromName }
        val toIdx = curList.indexOfFirst { it.name == toName }
        if (fromIdx < 0 || toIdx < 0) return
        val item = curList.removeAt(fromIdx)
        curList.add(toIdx, item)
        brushPresets = curList
        brushOrder = curList.map { it.id }
        saveBrushOrder()
    }

    internal fun PaintViewModel.commitBrushOrderFromView(
        draggedName: String,
        reorderedViewNames: List<String>,
    ) {
        val newList = BrushReorderLogic.commitMovedItemByKey(
            fullItems = brushPresets,
            draggedKey = draggedName,
            reorderedSubsetKeys = reorderedViewNames,
            keySelector = { it.name },
        )
        if (newList === brushPresets) return
        brushPresets = newList
        brushOrder = newList.map { it.id }
        saveBrushOrder()
    }

    internal fun PaintViewModel.saveCategoryOrder() {
        try {
            val arr = org.json.JSONArray()
            for (c in categoryOrder) arr.put(c)
            prefs().edit().putString("category_order", arr.toString()).apply()
        } catch (e: Exception) {
        }
    }

    internal fun PaintViewModel.loadCategoryOrder() {
        try {
            val raw = prefs().getString("category_order", null) ?: return
            val arr = org.json.JSONArray(raw)
            categoryOrder = (0 until arr.length())
                .map { canonicalBrushGroupId(arr.getString(it)) }
                .filter { it !in BrushGroupIds.PINNED }
                .distinct()
        } catch (e: Exception) {
        }
    }

    internal fun PaintViewModel.reorderCategory(from: Int, to: Int, allCategories: List<String>) {
        val list = allCategories.toMutableList()
        if (from == to || from !in list.indices || to !in list.indices) return
        val item = list.removeAt(from)
        list.add(to, item)
        categoryOrder = list.filter { it !in BrushGroupIds.PINNED }
        saveCategoryOrder()
    }

    internal fun PaintViewModel.reorderCategoryByName(fromCat: String, toCat: String, allCategories: List<String>) {
        if (fromCat == toCat) return
        if (fromCat in BrushGroupIds.PINNED || toCat in BrushGroupIds.PINNED) return
        val list = allCategories.toMutableList()
        val fromIdx = list.indexOf(fromCat)
        val toIdx = list.indexOf(toCat)
        if (fromIdx < 0 || toIdx < 0) return
        val item = list.removeAt(fromIdx)
        list.add(toIdx, item)
        categoryOrder = list.filter { it !in BrushGroupIds.PINNED }
        saveCategoryOrder()
    }

    internal fun PaintViewModel.commitCategoryOrder(allCategories: List<String>) {
        val newOrder = allCategories.filter { it !in BrushGroupIds.PINNED }
        if (newOrder == categoryOrder) return
        categoryOrder = newOrder
        saveCategoryOrder()
    }

    internal fun PaintViewModel.moveCategoryUp(cat: String, allCategories: List<String>) {
        if (cat in BrushGroupIds.PINNED) return
        val idx = allCategories.indexOf(cat)
        val minIdx = allCategories.indexOfFirst { it !in BrushGroupIds.PINNED }
        if (idx > minIdx && minIdx >= 0) {
            reorderCategory(idx, idx - 1, allCategories)
        }
    }

    internal fun PaintViewModel.moveCategoryDown(cat: String, allCategories: List<String>) {
        if (cat in BrushGroupIds.PINNED) return
        val idx = allCategories.indexOf(cat)
        if (idx >= 0 && idx < allCategories.size - 1) {
            reorderCategory(idx, idx + 1, allCategories)
        }
    }

    internal fun PaintViewModel.renameBrushGroup(oldName: String, newName: String): Boolean {
        if (isBuiltInGroup(oldName)) return false
        val clean = newName.trim().ifEmpty { return false }
        if (canonicalBrushGroupId(clean) in BrushGroupIds.BUILT_IN) return false
        if (clean == oldName) return true
        if (customBrushGroups.contains(oldName)) {
            customBrushGroups = customBrushGroups.map { if (it == oldName) clean else it }
        }
        userBrushGroups = userBrushGroups.mapValues { if (it.value == oldName) clean else it.value }
        saveBrushGroups()
        if (categoryOrder.contains(oldName)) {
            categoryOrder = categoryOrder.map { if (it == oldName) clean else it }
            saveCategoryOrder()
        }
        reloadBrushPresets()
        return true
    }

    internal fun PaintViewModel.persistToolBrushStates() {
        try {
            val json = org.json.JSONArray()
            for ((id, s) in toolBrushStates) {
                val o = org.json.JSONObject()
                o.put("id", id)
                o.put("pid", s.presetId)
                o.put("c", s.category)
                o.put("csi", s.categoryScrollIndex)
                o.put("cso", s.categoryScrollOffset)
                o.put("psi", s.presetScrollIndex)
                o.put("pso", s.presetScrollOffset)
                if (s.paramMemory.isNotEmpty()) {
                    val pmi = org.json.JSONArray()
                    for ((k, v) in s.paramMemory) {
                        if (v.size >= 3) {
                            pmi.put(org.json.JSONArray().apply {
                                put(k); put(v[0]); put(v[1]); put(v[2])
                            })
                        }
                    }
                    o.put("pmi", pmi)
                }
                json.put(o)
            }
            prefs().edit().putString("tool_brush_states", json.toString()).apply()
        } catch (_: Exception) {
        }
    }

    internal fun PaintViewModel.savePinnedTools(tools: List<com.reverie.paint.model.Tool>) {
        pinnedTools = tools
        try {
            val ids = tools.map { it.id }.joinToString(",")
            prefs().edit().putString("pinned_tools", ids).apply()
        } catch (_: Exception) {
        }
    }

    internal fun PaintViewModel.loadPinnedTools() {
        try {
            val pinned = prefs().getString("pinned_tools", null)
            if (pinned != null) {
                val ids = pinned.split(",").filter { it.isNotEmpty() }
                val loaded = ids.mapNotNull { id ->
                    when (id) {
                        "symmetry", "perspective", "drawing_guide" -> com.reverie.paint.model.Tool.DRAWING_GUIDE
                        "plugin" -> null // 废弃的统一 Tool.PLUGIN 入口, 清理旧持久化残留
                        else -> com.reverie.paint.model.Tool.fromIdOrNull(id)
                    }
                }.distinct()
                if (loaded.isNotEmpty()) pinnedTools = loaded
            }
            loadPinnedPluginEntries()
        } catch (_: Exception) {
        }
    }


    internal fun PaintViewModel.loadBrushParams(): Map<String, BrushParams> {
        val legacyParams = HashMap<String, BrushParams>()
        val resetLegacySoftness = !prefs().getBoolean("brush_softness_neutral_migrated", false)
        val resetLegacyFade = !prefs().getBoolean("brush_fade_solidity_migrated", false)
        val resetLegacyJitter = !prefs().getBoolean("brush_jitter_mix_migrated", false)
        val resetLegacySpacing = !prefs().getBoolean("brush_spacing_dotted_migrated_v4", false)
        val resetLegacyScatter = !prefs().getBoolean("brush_scatter_migrated_v1", false)
        try {
            val raw = prefs().getString("brush_params", null) ?: return legacyParams
            val json = org.json.JSONArray(raw)
            for (i in 0 until json.length()) {
                val o = json.getJSONObject(i)
                val name = o.getString("n")
                legacyParams[name] = LegacyBrushParamsCodec.decode(
                    o,
                    LegacyBrushParamsCodec.Heal(
                        softness = resetLegacySoftness,
                        fade = resetLegacyFade,
                        jitter = resetLegacyJitter,
                        spacing = resetLegacySpacing,
                        scatter = resetLegacyScatter,
                    ),
                )
            }
            if (resetLegacySoftness || resetLegacyFade || resetLegacyJitter || resetLegacySpacing || resetLegacyScatter) {
                prefs().edit().putBoolean("brush_softness_neutral_migrated", true).apply()
                prefs().edit().putBoolean("brush_fade_solidity_migrated", true).apply()
                prefs().edit().putBoolean("brush_jitter_mix_migrated", true).apply()
                prefs().edit().putBoolean("brush_spacing_dotted_migrated_v4", true).apply()
                prefs().edit().putBoolean("brush_scatter_migrated_v1", true).apply()
            }
        } catch (_: Exception) {
        }
        return legacyParams
    }

    internal fun PaintViewModel.loadToolBrushStates() {
        try {
            val raw = prefs().getString("tool_brush_states", null) ?: return
            val json = org.json.JSONArray(raw)
            val map = mutableMapOf<String, PaintViewModel.ToolBrushState>()
            for (i in 0 until json.length()) {
                val o = json.getJSONObject(i)
                val pmiJson = o.optJSONArray("pmi")
                val pmJson = o.optJSONArray("pm")
                var paramMemory: Map<String, List<Double>> = emptyMap()
                if (pmiJson != null) {
                    val m = mutableMapOf<String, List<Double>>()
                    for (j in 0 until pmiJson.length()) {
                        val e = pmiJson.optJSONArray(j) ?: continue
                        if (e.length() >= 4) {
                            m[e.optString(0)] = listOf(e.optDouble(1), e.optDouble(2), e.optDouble(3))
                        }
                    }
                    paramMemory = m
                } else if (pmJson != null) {
                    val m = mutableMapOf<String, List<Double>>()
                    for (j in 0 until pmJson.length()) {
                        val e = pmJson.optJSONArray(j) ?: continue
                        if (e.length() >= 4) {
                            val oldName = e.optString(0)
                            val id = com.reverie.paint.core.brushstore.BrushIdentity.idForName(oldName)
                            if (id != null) {
                                m[id] = listOf(e.optDouble(1), e.optDouble(2), e.optDouble(3))
                            }
                        }
                    }
                    paramMemory = m
                }
                var pid = o.optString("pid", "")
                val pn = o.optString("pn", "")
                if (pid.isBlank() && pn.isNotBlank()) {
                    pid = com.reverie.paint.core.brushstore.BrushIdentity.idForName(pn) ?: ""
                }
                map[o.getString("id")] = PaintViewModel.ToolBrushState(
                    presetIndex = o.optInt("pi", -1),
                    presetId = pid,
                    category = canonicalBrushGroupId(o.optString("c", BrushGroupIds.ALL)),
                    categoryScrollIndex = o.optInt("csi", 0),
                    categoryScrollOffset = o.optInt("cso", 0),
                    presetScrollIndex = o.optInt("psi", 0),
                    presetScrollOffset = o.optInt("pso", 0),
                    paramMemory = paramMemory
                )
            }
            toolBrushStates = map
            val curId = prefs().getString("current_tool_id", "brush") ?: "brush"
            val activeState = map[curId] ?: map["brush"]
            if (activeState != null) {
                brushPanelSelectedCategory = activeState.category
                brushCategoryScrollIndex = activeState.categoryScrollIndex
                brushCategoryScrollOffset = activeState.categoryScrollOffset
                brushPresetScrollIndex = activeState.presetScrollIndex
                brushPresetScrollOffset = activeState.presetScrollOffset
            }
        } catch (_: Exception) {
        }
        
        try {
            val savedToolId = prefs().getString("current_tool_id", "brush") ?: "brush"
            // 旧版本持久化的工具 id 可能已被移除, 回落到画笔而不是留一个查不到工具的幽灵 id
            currentToolId = if (com.reverie.paint.model.Tool.fromIdOrNull(savedToolId) != null) savedToolId else "brush"
        } catch (_: Exception) {
        }
    }

    /** Check if a brush preset has modified parameters */
    internal fun PaintViewModel.isBrushModified(id: String): Boolean {
        @Suppress("UNUSED_VARIABLE")
        val epoch = brushModifiedEpoch
        return brushInputProfiles[id]?.smoothing != null || BrushStoreVm.isModified(this, id) == true
    }

    /** Capture initial parameter snapshot when opening Brush Studio */
    internal fun PaintViewModel.captureBrushStudioSnapshot() {
        brushStudioInitial = null
        val preset = brushPresets.firstOrNull { it.index == brushPresetIndex } ?: return
        initialBrushSmoothing = brushInputProfiles[preset.id]?.smoothing
        brushStudioInitial = BrushStoreVm.captureStudio(preset.id, BrushStoreVm.VmFlushHost(this), toolBrushStates, memoryToolId())
        brushStudioInitialKppBytes = null
    }

    /** Check if the current brush has changes compared to the studio initial snapshot */
    internal fun PaintViewModel.hasBrushStudioChanges(): Boolean {
        @Suppress("UNUSED_VARIABLE")
        val epoch = brushModifiedEpoch
        @Suppress("UNUSED_VARIABLE")
        val liveParams = brushParams
        @Suppress("UNUSED_VARIABLE")
        val liveToolStates = toolBrushStates
        val preset = brushPresets.firstOrNull { it.index == brushPresetIndex } ?: return false
        val initial = brushStudioInitial ?: return false
        return (initial.presetId == preset.id && initialBrushSmoothing != brushInputProfiles[preset.id]?.smoothing) ||
            BrushStoreVm.studioChanged(preset.id, initial, liveToolStates)
    }

    /** Flush any pending debounced studio edits immediately before leaving or switching presets */
    internal fun PaintViewModel.flushBrushStudioChanges() {
        val preset = brushPresets.firstOrNull { it.index == brushPresetIndex }
        if (preset != null) {
            BrushStoreVm.flushNow(preset.id, this)
        } else {
            BrushStoreVm.flushAllPending()
        }
        persistToolBrushStates()
        persistBrushPanelState()
    }

    /** Revert parameters (overrides + this tool's size/opacity/flow memory) to the state when Brush Studio was entered */
    internal fun PaintViewModel.revertBrushStudioSnapshot(onComplete: (Boolean) -> Unit) {
        val id = brushPresets.firstOrNull { it.index == brushPresetIndex }?.id
        val initial = brushStudioInitial
        if (id == null || initial == null || initial.presetId != id) return onComplete(false)
        val states = toolBrushStates
        val smoothing = initialBrushSmoothing
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) { BrushStoreVm.revertStudio(id, initial, states) }
            if (restored == null) return@launch onComplete(false)
            setBrushSmoothing(id, smoothing)
            // A tool switch during I/O must not roll back any other brush's memory.
            toolBrushStates = if (toolBrushStates === states) restored else initial.restoreMemory(toolBrushStates)
            persistToolBrushStates()
            if (brushPresets.any { it.index == brushPresetIndex && it.id == id }) {
                brushDynamicOptions.clear()
                selectBrushPreset(brushPresetIndex)
            }
            onComplete(true)
        }
    }

    /** Reset a brush preset back to factory default parameters. */
    internal fun PaintViewModel.resetBrushPresetToDefault(presetId: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = BrushStoreVm.reset(this@resetBrushPresetToDefault, presetId)
            if (ok) setBrushSmoothing(presetId, null)
            onComplete(ok)
        }
    }

    /** Only the outline cursor and explicit plugin queries need a polygonized tip. */
    internal fun PaintViewModel.fetchBrushOutlinePolygons(
        deliver: ((List<FloatArray>?) -> Unit)? = null,
    ) {
        // 原生 currentBrushOutline 与 loadBrushPreset 没有共用的锁，预设在渲染线程上整体换掉：
        // 轮廓查询也只能在渲染线程（同一个单线程队列，和加载天然串行）。结果再回主线程。
        if (!BrushOutlineFetch.requested(cursorStyleMode, deliver != null)) return
        val render = renderHandler
        val postRender: ((() -> Unit) -> Unit)? = render?.let { h -> { op -> h.post { op() } } }
        BrushOutlineFetch.fetch(
            onRenderThread = render != null && android.os.Looper.myLooper() === render.looper,
            postRender = postRender,
            postMain = { op -> mainHandler.post { op() } },
            query = { ReverieCoreBridge.getCurrentBrushOutline() },
            apply = { polys ->
                if (cursorStyleMode == 6) brushOutlinePolygons = polys
                deliver?.invoke(polys)
            },
        )
    }

    internal fun resolvePresetSize(engineSize: Double, savedSize: Double?): Double {
        if (engineSize.isFinite() && engineSize > 1.0) return engineSize
        if (savedSize != null && savedSize.isFinite() && savedSize > 1.0) return savedSize
        return if (engineSize.isFinite()) engineSize else 20.0
    }

    internal fun PaintViewModel.selectBrushPreset(
        index: Int,
        recordToToolState: Boolean = true,
        immediate: Boolean = false,
        notifyToolSwitch: Boolean = true,
    ) {
        val wasEraser = isEraserMode
        if (isEraserMode) {
            setEraserModeInternal(false, showToast = false)
        }
        // brushPresetIndex and every native API are indexed by the NATIVE
        // preset table (filename-sorted). Resolve by BrushPresetInfo.index,
        // never by list position: the Compose list may be reordered by the
        // user's brushOrder and diverge from native indices.
        val prevPresetIndex = brushPresetIndex
        val preset = brushPresets.firstOrNull { it.index == index }
        if (preset != null) {
            recordRecentBrush(preset.id)
            recordBrushUsageStats(preset.name)
        }

        pendingKppReloadJob?.cancel()
        pendingKppReloadJob = null

        // 立即更新 UI 状态镜像, 让列表和滑块即时高亮响应
        brushPresetIndex = index
        // #136 A：重载预设表后的内部重选不是用户选笔，不能写工具槽，否则会把表里第 0 支笔
        // （或任何回退项）记进「橡皮」槽，下次切橡皮就变成那支笔
        if (recordToToolState) updateCurrentToolBrushState { it.copy(presetIndex = index) }

        if (preset == null) return
        // 用户实际切笔时给厂商触觉反馈 (Lenovo ZUI BRUSH_CHANGE); 初始化/重载保持静默
        if (notifyToolSwitch && recordToToolState && prevPresetIndex >= 0 && prevPresetIndex != index) {
            stylusDriver?.feedbackManager?.triggerToolSwitchFeedback()
        }
        if (prevPresetIndex != index || wasEraser) {
            com.reverie.paint.core.plugin.PluginEvents.post("brush.changed", preset.name)
        }

        // 防抖与互斥队列: 用户快速连续切笔时, 防抖拦截中间高频点击;
        // 若底层已在加载预设, 则将最新的预设索引排入互斥队列, 避免并发重叠调用 native loadBrushPreset 导致 Qt/Krita 崩溃
        presetSelectDebounceJob?.cancel()
        presetSelectDebounceJob = null

        if (isPresetLoading) {
            queuedPresetIndex = index
            return
        }

        if (immediate) {
            dispatchPresetLoad(index)
        } else {
            presetSelectDebounceJob = viewModelScope.launch {
                delay(65)
                dispatchPresetLoad(index)
            }
        }
    }

    internal fun PaintViewModel.dispatchPresetLoad(index: Int) {
        val targetPreset = brushPresets.firstOrNull { it.index == index }
        if (targetPreset == null) {
            isPresetLoading = false
            val queued = queuedPresetIndex
            if (queued != null) {
                queuedPresetIndex = null
                dispatchPresetLoad(queued)
            }
            return
        }
        isPresetLoading = true
        beginImportedBrushLoad(targetPreset.id)
        com.reverie.paint.core.brushstore.BrushApply.select(this, index, targetPreset) {
            finishImportedBrushLoad(targetPreset.id)
            isPresetLoading = false
            val queued = queuedPresetIndex
            if (queued != null) {
                queuedPresetIndex = null
                dispatchPresetLoad(queued)
            }
        }
    }

    /**
     * 还原临时覆盖（如物理橡皮末端 TOOL_TYPE_ERASER 或手写笔侧键长按临时擦除）结束后的引擎笔刷状态。
     * 若在临时覆盖期间切换了预设 ([reloadPreset] == true)，则完整重新加载原预设及其所有定制动力学与属性，
     * 避免笔刷引擎 (如 ColorSmudge) 被残留的橡皮预设 (如 PaintBrush) 污染覆写。
     */
    internal fun PaintViewModel.restoreCurrentBrushToNative(reloadPreset: Boolean = false) {
        com.reverie.paint.core.brushstore.BrushApply.restore(this, reloadPreset)
    }

    internal fun PaintViewModel.updateCurrentToolBrushState(updater: (PaintViewModel.ToolBrushState) -> PaintViewModel.ToolBrushState) {
        val t = com.reverie.paint.model.Tool.fromId(currentToolId)
        val targetToolId = if (t == com.reverie.paint.model.Tool.BRUSH ||
            t == com.reverie.paint.model.Tool.ERASER ||
            t == com.reverie.paint.model.Tool.SMUDGE
        ) {
            currentToolId
        } else {
            if (lastDrawingToolId.isNotBlank()) lastDrawingToolId else "brush"
        }
        val state = toolBrushStates[targetToolId] ?: PaintViewModel.ToolBrushState()
        val next = updater(state)
        val p = brushPresets.firstOrNull { it.index == next.presetIndex }
        val id = p?.id ?: next.presetId
        val synced = if (next.presetIndex != state.presetIndex || next.presetId.isBlank()) {
            next.copy(presetId = id)
        } else {
            next
        }
        toolBrushStates = toolBrushStates.toMutableMap().apply { put(targetToolId, synced) }
        schedulePersistToolBrushStates()
    }

    /** 大小/不透明度/流量记忆写入的工具槽：绘制类工具用自己，其余（吸管等临时工具）回落到最近的绘制类工具 */
    internal fun PaintViewModel.memoryToolId(): String {
        val t = com.reverie.paint.model.Tool.fromId(currentToolId)
        return if (t == com.reverie.paint.model.Tool.BRUSH ||
            t == com.reverie.paint.model.Tool.ERASER ||
            t == com.reverie.paint.model.Tool.SMUDGE
        ) {
            currentToolId
        } else {
            lastDrawingToolId
        }
    }

    /** Krita saved{Mode}Size 语义: 把当前 size/opacity/flow 快照进
     *  (当前工具 × 当前预设) 的记忆, 让每个工具各自记住自己的数值。 */
    internal fun PaintViewModel.rememberToolParamSnapshot() {
        // The highlighted preset can change before its parameters are loaded. Never copy the
        // previous brush's suspended size into the next slot during that interval.
        if (isInfiniteCanvas && (queuedPresetIndex != null || presetSelectDebounceJob?.isActive == true)) return
        val targetToolId = memoryToolId()
        val id = brushPresets.firstOrNull { it.index == brushPresetIndex }?.id ?: return
        val currentMap = toolBrushStates[targetToolId]
            ?: PaintViewModel.ToolBrushState(presetIndex = brushPresetIndex, presetId = id)
        toolBrushStates = toolBrushStates.toMutableMap().apply {
            put(
                targetToolId,
                currentMap.copy(
                    presetIndex = if (currentMap.presetIndex >= 0) currentMap.presetIndex else brushPresetIndex,
                    presetId = currentMap.presetId.ifBlank { id },
                    paramMemory = currentMap.paramMemory.toMutableMap().apply {
                        if (id.isNotBlank()) {
                            val requested = canvasBrushSizeMemory.requested(brushSize)
                            put(id, listOf(requested, brushOpacity, brushFlow))
                        }
                    }
                )
            )
        }
        schedulePersistToolBrushStates()
    }

    internal fun PaintViewModel.updateBrushPanelCategory(cat: String) {
        val canonical = canonicalBrushGroupId(cat)
        brushPanelSelectedCategory = canonical
        updateCurrentToolBrushState { it.copy(category = canonical) }
        persistBrushPanelState()
    }

    internal fun PaintViewModel.updateBrushSize(v: Double, commit: Boolean = true) {
        if (!v.isFinite()) return
        if (commit && isInfiniteCanvas) flushPendingPresetSelect()
        val minL = brushMinSizeLimit.coerceAtLeast(0.5)
        val maxL = effectiveBrushMaxSize.coerceAtLeast(minL)
        val clamped = v.coerceIn(minL, maxL)
        canvasBrushSizeMemory.clear()
        brushParams = brushParams.copy(size = clamped)
        if (commit) {
            rememberToolParamSnapshot()
        }
        enqueueLiveBrushUpdate(com.reverie.paint.core.brushstore.ControlId.SIZE, clamped)
        com.reverie.paint.core.plugin.PluginEvents.postThrottled(
            "brush.sizeChanged",
            String.format(java.util.Locale.US, "%.2f", clamped),
            80L,
        )
    }

    internal fun PaintViewModel.commitColorCompareBaseline() {
        colorCompareBaseline = brushColor
    }

    /** 当前层是否为透明度蒙版 (蒙版编辑态判定, 供灰度约束与 UI 提示共用)。 */
    internal fun PaintViewModel.currentLayerIsTransparencyMask(): Boolean {
        val l = layers.getOrNull(currentLayerIndex) ?: return false
        return l.nodeType == com.reverie.paint.model.LayerNodeType.TRANSPARENCY_MASK
    }

    /** 把 #RRGGBB 去饱和为灰度 (亮度权重与引擎 PixelAlpha::applyMaskModulation 一致)。 */
    private fun desaturateHexForMask(hex: String): String {
        return try {
            val c = android.graphics.Color.parseColor(hex)
            val gray = (android.graphics.Color.red(c) * 30 +
                android.graphics.Color.green(c) * 59 +
                android.graphics.Color.blue(c) * 11 + 50) / 100
            String.format(java.util.Locale.US, "#%02X%02X%02X", gray, gray, gray)
        } catch (_: Exception) {
            hex
        }
    }

    internal fun PaintViewModel.updateBrushColor(c: String, commitBaseline: Boolean = true) {
        // 蒙版编辑态: 笔刷色约束为灰度 (Procreate 行为)。引擎对 alpha8 蒙版按
        // gray*alpha 写色, 这里同步把 UI 色值去饱和, 让色板/画笔预览与实际落笔一致。
        val prev = brushColor
        val effective = if (currentLayerIsTransparencyMask()) desaturateHexForMask(c) else c
        brushColor = effective
        if (commitBaseline) {
            colorCompareBaseline = effective
        }
        if (colorPanelTab != 2) {
            colorSphereBaseHex = effective
        }
        if (isTypographyEditing) {
            typographyConfig = typographyConfig.copy(textColor = effective)
        }
        runCore(render = false) { ReverieCoreBridge.setBrushColor(effective) }
        if (isAppContextReady()) {
            prefs
                .edit().putString("brushColor", effective).apply()
        }
        if (effective != prev) {
            com.reverie.paint.core.plugin.PluginEvents.post("color.changed", effective)
        }
    }

    internal fun PaintViewModel.updateBrushSecondaryColor(c: String) {
        brushSecondaryColor = c
        if (isAppContextReady()) {
            prefs
                .edit().putString("brushSecondaryColor", c).apply()
        }
        runCore(render = false) { ReverieCoreBridge.setBrushSecondaryColor(c) }
    }

    /**
     * 次要色的**仅内存**落笔期变体 (插件落笔回调 A1 用, 见 core/plugin/PluginStrokeParamApply.kt)。
     *
     * 与 [updateBrushSecondaryColor] 是同一条生效路径 (引擎 `setBrushSecondaryColor`), 但有两处硬差异:
     *  - **不落盘**: 落笔回调最高 30Hz, `prefs.apply()` 每次都写 SharedPreferences 不可接受;
     *  - **不自己投递 runCore**: 必须在**渲染线程**直接调用 —— 它是裸 JNI, 与在途笔触共用同一条
     *    渲染 FIFO, 主线程调它会与渲染线程在途笔触数据竞争。
     *
     * 不产生撤销步 (只改引擎镜像变量与 paintop settings)。
     */
    internal fun PaintViewModel.updateBrushSecondaryColorLive(c: String) {
        brushSecondaryColor = c
        ReverieCoreBridge.setBrushSecondaryColor(c)
    }


    internal fun PaintViewModel.updateBrushOpacity(v: Double, commit: Boolean = true) {
        if (!v.isFinite()) return
        brushParams = brushParams.copy(opacity = v)
        if (commit) {
            rememberToolParamSnapshot()
        }
        enqueueLiveBrushUpdate(com.reverie.paint.core.brushstore.ControlId.OPACITY, v)
        com.reverie.paint.core.plugin.PluginEvents.postThrottled(
            "brush.opacityChanged",
            String.format(java.util.Locale.US, "%.3f", v),
            80L,
        )
    }

    /** Reload all brush presets from filesDir and update Compose state */
    internal fun PaintViewModel.reloadBrushPresets(selectName: String? = null) {
        val dir = ResourceDirs.presets(appContext.filesDir)
        val brushDir = ResourceDirs.tips(appContext.filesDir)
        val builtInNames = getBuiltInBrushNames()
        val list = ArrayList<BrushPresetInfo>()
        runCore(after = {
            // Every reload re-assigns native indices, so keep the selection
            // by NAME; re-apply the persisted user order (reorderBrush only
            // stores it — the native table stays filename-sorted). Names not
            // present in brushOrder keep their native order, appended after.
            val keepName = selectName
                ?: brushPresets.firstOrNull { it.index == brushPresetIndex }?.name
            val keepId = if (selectName == null) brushPresets.firstOrNull { it.index == brushPresetIndex }?.id else null
            val rank = brushOrder.withIndex().associate { it.value to it.index }
            val ordered =
                if (rank.isEmpty()) list.toList()
                else list.toList().sortedBy { rank[it.id] ?: (rank.size + it.index) }
            cachedToolPresetSizes.clear()
            com.reverie.paint.core.brushstore.BrushApply.invalidateNativeMetaCache()
            brushPresets = ordered
            brushPresetsLoaded = true
            if (ordered.isNotEmpty()) {
                // 选中的笔按 id 找回（重命名后 id 不变）；调用方只给了新名字时（创建/导入/改名）才按显示名找
                val target = keepId?.let { id -> ordered.firstOrNull { it.id == id } }
                    ?: keepName?.let { n -> ordered.firstOrNull { it.name == n } }
                when {
                    // 同一支笔、索引变了：正常重选，工具槽跟着刷新索引（名字不变）
                    target != null -> selectBrushPreset(target.index, notifyToolSwitch = false)
                    // 首次启动、本来就没有"上一个选择"：选第一支
                    keepName == null -> selectBrushPreset(ordered[0].index, notifyToolSwitch = false)
                    // 上一个选择已不存在（预设被删除）：给画布一支能画的笔，但不写工具槽。
                    // #136 A：这里以前无条件 selectBrushPreset(ordered[0])，会把"表里第 0 支笔"
                    // 记进当前工具槽——删完预设后切橡皮就变成那支笔。
                    else -> selectBrushPreset(
                        ordered[0].index,
                        recordToToolState = false,
                        notifyToolSwitch = false,
                    )
                }
            }
        }) {
            val patternDir = ResourceDirs.patterns(appContext.filesDir)
            if (patternDir.exists()) {
                ReverieCoreBridge.loadPatternResources(patternDir.absolutePath)
            }
            ReverieCoreBridge.loadBrushResources(brushDir.absolutePath)
            val n = ReverieCoreBridge.loadBrushPresetsFromDir(dir.absolutePath)
            val groupsSnapshot = userBrushGroups
            list.clear()
            list.addAll(scanNativePresets(n, builtInNames, groupsSnapshot))
        }
    }

    /** 复制指定笔刷 (复制出的笔刷不受内置作者锁定及不可删除限制) */
    internal fun PaintViewModel.duplicateBrushPreset(
        presetIndex: Int,
        newName: String? = null,
        // 复制后是否把新笔设为活动笔; 插件只想建一支笔时传 false, 不动用户正在用的笔
        select: Boolean = true,
    ): Boolean {
        if (com.reverie.paint.core.brushstore.BrushStoreBootstrap.readOnly) return false
        // Native-table index (BrushPresetInfo.index), not list position.
        val src = brushPresets.firstOrNull { it.index == presetIndex } ?: return false
        val dir = ResourceDirs.presets(appContext.filesDir)
        // W-08：复制名撞已有预设时加序号，不再覆盖（旧实现 copyTo(overwrite = true) 可覆盖内置）
        val cleanName = com.reverie.paint.core.brushstore.BrushImportPipeline.uniqueCopyName(
            newName?.trim()?.ifEmpty { null } ?: getString(R.string.common_copy_suffix, src.name),
            com.reverie.paint.core.brushstore.BrushImportPipeline.takenNames(dir),
        )
        val managedSrc = com.reverie.paint.core.brushstore.BrushStoreBootstrap.managedEntry(src.id)
            ?: return false
        // 快照 = 源快照，覆盖 = 源覆盖的拷贝（.kpp / .myb 同一条路）
        val srcAuthor = com.reverie.paint.core.brushstore.PresetReadback.withAppControls(
            com.reverie.paint.core.brushstore.PresetReadback.baseline(managedSrc.id),
            com.reverie.paint.core.brushstore.BrushOverrideStore.get(managedSrc.id).controls,
        ).author
        val newId = com.reverie.paint.core.brushstore.BrushImportPipeline.duplicate(
            managedSrc.id,
            cleanName,
            dir,
            author = if (src.isBuiltIn) getString(R.string.brush_author_krita_copy) else srcAuthor,
        ) ?: return false
        setBrushInput(newId, brushInputProfiles[src.id])
        // 副本跟随源笔所在分组：自建分组按映射；内置笔没有映射，用它当前显示的（推断）分组，
        // 避免用户给副本改名（newName）后按名字推断落到别的分组
        userBrushGroups = userBrushGroups + (newId to (userBrushGroups[src.id] ?: src.group))
        saveBrushGroups()
        reloadBrushPresets(selectName = if (select) cleanName else null)
        return true
    }

    /** 删除指定笔刷 (内置笔刷不可删除) */
    internal fun PaintViewModel.deleteBrushPreset(
        presetIndex: Int,
        onComplete: (Boolean) -> Unit = {},
    ): Boolean {
        if (com.reverie.paint.core.brushstore.BrushStoreBootstrap.readOnly) return false
        // Native-table index (BrushPresetInfo.index), not list position.
        val preset = brushPresets.firstOrNull { it.index == presetIndex } ?: return false
        if (preset.isBuiltIn) {
            return false // 内置笔刷禁止删除
        }
        viewModelScope.launch {
            val deleted = purgeBrushPresets(listOf(preset))
            if (deleted > 0) reloadBrushPresets()
            onComplete(deleted == 1)
        }
        return true
    }

    /**
     * 删除自定义笔刷的唯一实现（单个 / 批量 / 删组共用）：磁盘文件与库里的 identity+快照+覆盖+缩略图经
     * [com.reverie.paint.core.brushstore.BrushImportPipeline.delete]，再清按工具记忆、分组、收藏、最近、排序。调用方负责挡内置并 reload。
     */
    private suspend fun PaintViewModel.purgeBrushPresets(targets: List<BrushPresetInfo>): Int {
        if (targets.isEmpty()) return 0
        val dir = ResourceDirs.presets(appContext.filesDir)
        val ids = targets.map { it.id }
        val deletedIds = withContext(Dispatchers.IO) {
            ids.mapNotNull {
                com.reverie.paint.core.brushstore.BrushImportPipeline.delete(it, dir)
            }.toSet()
        }
        if (deletedIds.isEmpty()) return 0
        deletedIds.forEach { BrushStrokePreviewCache.invalidate(it) }
        removeBrushInputs(deletedIds)
        toolBrushStates = toolBrushStates.mapValues { (_, s) ->
            val next = if (s.presetId in deletedIds) s.copy(presetId = "", presetIndex = -1) else s
            next.copy(paramMemory = next.paramMemory - deletedIds)
        }
        userBrushGroups = userBrushGroups - deletedIds
        favoriteBrushIds = favoriteBrushIds - deletedIds
        recentBrushIds = recentBrushIds.filter { it !in deletedIds }
        quickBrushOrder = quickBrushOrder.filter { it !in deletedIds }
        brushOrder = brushOrder.filter { it !in deletedIds }
        withContext(Dispatchers.IO) {
            persistToolBrushStates()
            persistBrushPanelState()
            saveBrushOrder()
            saveBrushGroups()
        }
        return deletedIds.size
    }

    /**
     * 按需懒加载/离屏渲染笔刷 S 形笔迹预览：
     * 内存 LRU -> 磁盘 PNG -> C++ 引擎线程串行渲染（并发去重，不抢占实时落笔）。
     */
    internal suspend fun PaintViewModel.loadOrRenderBrushStrokePreview(
        presetIndex: Int,
        presetId: String,
    ): Bitmap? {
        if (presetId.isBlank() || presetIndex < 0) return null
        BrushStrokePreviewCache.getFast(presetId)?.let { return it }
        if (BrushStrokePreviewCache.isMarkedEmpty(presetId)) return null

        BrushStrokePreviewCache.init(appContext.filesDir)
        val fromDisk = withContext(Dispatchers.IO) {
            BrushStrokePreviewCache.loadFromDisk(presetId)
        }
        if (fromDisk != null) return fromDisk

        val created = kotlinx.coroutines.CompletableDeferred<Bitmap?>()
        val existing = strokePreviewInFlight.putIfAbsent(presetId, created)
        if (existing != null) {
            return existing.await()
        }

        try {
            val rendered: Bitmap? = strokePreviewMutex.withLock {
                BrushStrokePreviewCache.getFast(presetId)?.let { return@withLock it }
                if (BrushStrokePreviewCache.isMarkedEmpty(presetId)) return@withLock null
                while (activeStrokeToolOverride != null) {
                    delay(60L)
                }
                val bmp = Bitmap.createBitmap(
                    BrushStrokePreviewCache.PREVIEW_WIDTH,
                    BrushStrokePreviewCache.PREVIEW_HEIGHT,
                    Bitmap.Config.ARGB_8888,
                )
                val ok = kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { cont ->
                    runCore(render = false) {
                        val success = try {
                            ReverieCoreBridge.renderBrushStrokePreview(presetIndex, bmp)
                        } catch (_: Throwable) {
                            false
                        }
                        if (cont.isActive) {
                            cont.resumeWith(Result.success(success))
                        }
                    }
                }
                if (ok) {
                    BrushStrokePreviewCache.putMemory(presetId, bmp)
                    withContext(Dispatchers.IO) {
                        BrushStrokePreviewCache.saveToDisk(presetId, bmp)
                    }
                    bmp
                } else {
                    bmp.recycle()
                    BrushStrokePreviewCache.markEmpty(presetId)
                    null
                }
            }
            created.complete(rendered)
            return rendered
        } catch (t: Throwable) {
            created.complete(null)
            if (t is kotlinx.coroutines.CancellationException) throw t
            return null
        } finally {
            strokePreviewInFlight.remove(presetId, created)
        }
    }

    /** 删除笔刷组 (内置组不可删除)，支持联动物理删除组内所有自定义笔刷 */
    internal fun PaintViewModel.deleteBrushGroup(
        name: String,
        deletePresets: Boolean = true,
        onComplete: (Boolean) -> Unit = {},
    ) {
        if (BrushStoreBootstrap.readOnly || isBuiltInGroup(name)) return onComplete(false)
        val targets = if (deletePresets) brushPresets.filter { it.group == name && !it.isBuiltIn } else emptyList()
        viewModelScope.launch {
            val deleted = purgeBrushPresets(targets)
            // Keep the group accessible when some files could not be removed.
            if (deleted == targets.size) {
                userBrushGroups = userBrushGroups.filterValues { it != name }
                customBrushGroups = customBrushGroups.filter { it != name }
                categoryOrder = categoryOrder.filter { it != name }
                withContext(Dispatchers.IO) {
                    saveBrushGroups()
                    saveCategoryOrder()
                }
            }
            reloadBrushPresets()
            onComplete(deleted == targets.size)
        }
    }

    /** Batch deletion reports completed removals, excluding built-ins. */
    internal fun PaintViewModel.deleteBrushPresetsBatch(ids: Set<String>, onComplete: (Int) -> Unit) {
        if (BrushStoreBootstrap.readOnly) return onComplete(0)
        val targets = brushPresets.filter { it.id in ids && !it.isBuiltIn }
        viewModelScope.launch {
            val deleted = purgeBrushPresets(targets)
            if (deleted > 0) reloadBrushPresets()
            onComplete(deleted)
        }
    }

    /** 批量移动笔刷到指定分组 */
    internal fun PaintViewModel.moveBrushPresetsBatch(presetNames: List<String>, targetGroup: String) {
        val cleanGroup = canonicalBrushGroupId(targetGroup.trim())
        if (presetNames.isEmpty() || cleanGroup.isBlank() || cleanGroup in BrushGroupIds.PINNED) return
        var updated = userBrushGroups
        for (name in presetNames) {
            val id = presetIdOf(name) ?: continue
            updated = updated + (id to cleanGroup)
        }
        userBrushGroups = updated
        if (!customBrushGroups.contains(cleanGroup) && cleanGroup !in BUILT_IN_BRUSH_GROUPS) {
            customBrushGroups = customBrushGroups + cleanGroup
        }
        saveBrushGroups()
        reloadBrushPresets()
    }

    /** 创建全新自定义笔刷 (默认基于 b)_Basic-5_Size_default) */
    internal fun PaintViewModel.createNewBrushPreset(
        name: String,
        group: String = BrushGroupIds.CUSTOM,
        basePresetIndex: Int = -1,
        tipAsset: String = "",
        paintOpId: String = "defaultpaintop",
        author: String = getString(R.string.brush_author_original),
        authorLocked: Boolean = false,
        // 导入口自己统一重载一次；这里再重载会让同一支笔连载两次（v53）
        reload: Boolean = true,
        // 新建后是否把新笔设为活动笔; 插件路径传 false, 不动用户正在用的笔
        select: Boolean = true,
        spacing: Double? = null,
    ): Boolean {
        val created = createBrushPresetFiles(
            dir = ResourceDirs.presets(appContext.filesDir),
            name = name.trim().ifEmpty {
                getString(R.string.brush_default_name_custom, (System.currentTimeMillis() % 10000).toString())
            },
            basePresetId = newBrushBaseId(basePresetIndex),
            tipAsset = tipAsset,
            paintOpId = paintOpId,
            author = author,
            authorLocked = authorLocked,
            spacing = spacing,
        ) ?: return false
        assignCreatedBrush(created.id, group)
        if (reload) reloadBrushPresets(selectName = if (select) created.name else null)
        return true
    }

    internal fun PaintViewModel.newBrushBaseId(basePresetIndex: Int = -1): String? {
        val base = brushPresets.firstOrNull { it.index == basePresetIndex }
            ?: brushPresets.firstOrNull { it.name == "b)_Basic-5_Size_default" || it.name.contains("Basic-5_Size_default") }
            ?: brushPresets.firstOrNull { it.name == "b)_Basic-1" || it.name.contains("Basic-1") }
            ?: brushPresets.firstOrNull()
        return base?.id
    }

    /** Disk work only. Callers can run this off the main thread and publish the returned ID on success. */
    internal fun createBrushPresetFiles(
        dir: File,
        name: String,
        basePresetId: String?,
        tipAsset: String,
        author: String,
        paintOpId: String = "defaultpaintop",
        authorLocked: Boolean = false,
        spacing: Double? = null,
    ): BrushIdentity.Entry? {
        if (BrushStoreBootstrap.readOnly) return null
        if (!dir.exists()) dir.mkdirs()
        val cleanName = BrushImportPipeline.uniqueCopyName(name, BrushImportPipeline.takenNames(dir))
        val baseId = BrushImportPipeline.resolveBaseId(basePresetId) ?: return null
        val newId = BrushImportPipeline.create(
            baseId, cleanName, dir, tipAsset, paintOpId, author, authorLocked, spacing,
        ) ?: return null
        return BrushIdentity.entry(newId)
    }

    internal fun PaintViewModel.assignCreatedBrush(newId: String, group: String) {
        val targetGroup = canonicalBrushGroupId(group.trim()).ifBlank { BrushGroupIds.CUSTOM }
        userBrushGroups = userBrushGroups + (newId to targetGroup)
        if (!customBrushGroups.contains(targetGroup) && targetGroup !in BrushGroupIds.BUILT_IN &&
            targetGroup !in BrushGroupIds.PINNED
        ) {
            customBrushGroups = customBrushGroups + targetGroup
        }
        saveBrushGroups()
    }

    data class BrushImportResult(
        val success: Boolean,
        val presetName: String? = null,
        val groupName: String? = null,
        val count: Int = 1,
        val groupCount: Int = 1,
    )

    /** 画笔包超出内存/解析预算时的统一提示 (IO 线程调用, 内部切回主线程) */
    private suspend fun PaintViewModel.notifyImportTooLarge() {
        withContext(Dispatchers.Main) {
            showActionToast(R.string.brush_import_too_large)
        }
    }

    internal fun cleanupStaleImportTempFiles(cacheDir: File) {
        runCatching {
            val cutoff = System.currentTimeMillis() - 30L * 60L * 1000L
            cacheDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.startsWith("temp_import_") && f.lastModified() in 1 until cutoff) {
                    f.delete()
                }
            }
        }
    }

    /**
     * ABR 零拷贝数据源 RAII 模板：
     * 1. 快路径：若 Uri 对应本地常规文件 (S_ISREG)，直接通过 ParcelFileDescriptor 的
     *    FileChannel 执行 Mmap / PagedChannel 读取，0 磁盘拷贝、0 临时文件；
     * 2. 慢路径（云盘/管道流）：预检 cacheDir 可用空间后，以 64KB 缓冲分块流式落盘至临时文件，
     *    并在 finally 中严格按 [AbrSource.close (unmap) -> tempFile.delete()] 顺序闭环释放。
     */
    private inline fun <T> PaintViewModel.withZeroCopyAbrSource(
        uri: android.net.Uri,
        expectedSize: Long,
        block: (AbrSource) -> T,
    ): T? {
        val resolver = appContext.contentResolver

        // 0. 清理陈旧临时文件
        cleanupStaleImportTempFiles(appContext.cacheDir)

        // 1. 本地 FD 零落盘快路径 (Fast-Path)
        var fastPathSource: AbrSource? = null
        var pfdToClose: android.os.ParcelFileDescriptor? = null
        var fisToClose: java.io.FileInputStream? = null
        try {
            val pfd = resolver.openFileDescriptor(uri, "r")
            if (pfd != null) {
                pfdToClose = pfd
                val stat = android.system.Os.fstat(pfd.fileDescriptor)
                if (android.system.OsConstants.S_ISREG(stat.st_mode) && stat.st_size >= 4L) {
                    val fis = java.io.FileInputStream(pfd.fileDescriptor)
                    fisToClose = fis
                    // 4 字节预读探针：验证底层 FUSE / DocumentsProvider FD 真正支持 positional read / seekable
                    val probeBuf = java.nio.ByteBuffer.allocate(4)
                    val readBytes = fis.channel.read(probeBuf, 0L)
                    if (readBytes >= 4) {
                        fastPathSource = AbrSource.fromChannel(fis.channel)
                    } else {
                        // 假 regular FD 或损坏通道，安全释放并降级至 cacheDir 慢路径
                        runCatching { fis.close() }
                        fisToClose = null
                        pfd.close()
                        pfdToClose = null
                    }
                } else {
                    pfd.close()
                    pfdToClose = null
                }
            }
        } catch (_: Throwable) {
            runCatching { fisToClose?.close() }
            fisToClose = null
            runCatching { pfdToClose?.close() }
            pfdToClose = null
            fastPathSource = null
        }

        if (fastPathSource != null) {
            return try {
                fastPathSource.use { source ->
                    block(source)
                }
            } finally {
                runCatching { fisToClose?.close() }
                runCatching { pfdToClose?.close() }
            }
        }

        // 2. 兜底路径：流式写入 cacheDir 临时文件
        val safetyMarginBytes = 16L * 1024L * 1024L // 预留 16MB 安全余量
        if (expectedSize > 0L) {
            val usable = appContext.cacheDir.usableSpace
            if (usable < expectedSize + safetyMarginBytes) {
                throw IOException("ENOSPC: cacheDir usable=$usable, required=${expectedSize + safetyMarginBytes}")
            }
        } else {
            if (appContext.cacheDir.usableSpace < safetyMarginBytes) {
                throw IOException("ENOSPC: cacheDir exhausted")
            }
        }

        val tempAbr = File(
            appContext.cacheDir,
            "temp_import_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(8)}.abr",
        )
        return try {
            val input = resolver.openInputStream(uri) ?: return null
            input.use { inStream ->
                java.io.FileOutputStream(tempAbr).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    var bytesCopied = 0L
                    while (true) {
                        val read = inStream.read(buf)
                        if (read < 0) break
                        if (read == 0) continue
                        if (expectedSize <= 0L && (bytesCopied shr 24) != ((bytesCopied + read) shr 24)) {
                            if (appContext.cacheDir.usableSpace < safetyMarginBytes) {
                                throw IOException("ENOSPC: cacheDir exhausted during streaming")
                            }
                        }
                        fos.write(buf, 0, read)
                        bytesCopied += read
                    }
                    fos.fd.sync()
                }
            }
            if (!tempAbr.isFile || tempAbr.length() < 4L) return null

            AbrSource.fromFile(tempAbr).use { source ->
                block(source)
            }
        } finally {
            if (tempAbr.exists() && !tempAbr.delete()) {
                tempAbr.deleteOnExit()
            }
        }
    }

    internal suspend fun PaintViewModel.importSingleBrushInternal(
        file: BrushImportFile,
        targetGroup: String? = null,
    ): BrushImportResult {
        if (BrushStoreBootstrap.readOnly) return BrushImportResult(success = false)
        return try {
            val resolver = appContext.contentResolver
            val (uri, filename, fileSize) = file

            val presetDir = ResourceDirs.presets(appContext.filesDir)
            if (!presetDir.exists()) presetDir.mkdirs()
            val brushDir = ResourceDirs.tips(appContext.filesDir)
            if (!brushDir.exists()) brushDir.mkdirs()
            val patternDir = ResourceDirs.patterns(appContext.filesDir)
            if (!patternDir.exists()) patternDir.mkdirs()

            val chosenGroup = targetGroup?.trim()?.takeIf { it.isNotEmpty() }

            val format = file.format
            if (format == BrushFileFormat.PRESET) {
                @Suppress("DEPRECATION")
                if (fileSize > AbrParser.MAX_IMPORT_BYTES) {
                    notifyImportTooLarge()
                    return BrushImportResult(success = false)
                }
                // W-08：经统一管线落盘——撞名改名（绝不覆盖内置/已有）、建快照
                val stream = resolver.openInputStream(uri) ?: return BrushImportResult(success = false)
                val bytes = stream.use { readImportBytes(it, fileSize) }
                if (bytes == null) {
                    notifyImportTooLarge()
                    return BrushImportResult(success = false)
                }
                val imported = com.reverie.paint.core.brushstore.BrushImportPipeline
                    .importFile(filename, bytes, presetDir)
                    .imported.firstOrNull() ?: return BrushImportResult(success = false)
                val presetName = imported.name
                val group = canonicalBrushGroupId(chosenGroup ?: BrushGroupIds.IMPORTED)
                withContext(Dispatchers.Main) {
                    imported.id?.let { userBrushGroups = userBrushGroups + (it to group) }
                    if (!customBrushGroups.contains(group) && group !in BrushGroupIds.BUILT_IN &&
                        group !in BrushGroupIds.PINNED
                    ) {
                        customBrushGroups = customBrushGroups + group
                    }
                    saveBrushGroups()
                }
                BrushImportResult(success = true, presetName = presetName, groupName = group)
            } else if (format == BrushFileFormat.PHOTOSHOP) {
                val packBaseName = filename.substringBeforeLast(".").trim().ifBlank { "ABR" }
                val targetGroupName = canonicalBrushGroupId(chosenGroup ?: packBaseName)

                val safeGroupPrefix = packBaseName.replace(Regex("""[^\w\u4e00-\u9fa5]"""), "_")
                val tipFileNameMap = mutableMapOf<Int, String>()
                val tipUuidToFileName = mutableMapOf<String, String>()
                val tipShaMap = mutableMapOf<String, String>()
                val patternRefs = LinkedHashMap<String, ResourceStore.Ref>()
                var patternIdx = 0
                val resourceStore = BrushStoreBootstrap.resourceStore(appContext.filesDir)

                val parseResult = try {
                    withZeroCopyAbrSource(uri, expectedSize = fileSize) { source ->
                        AbrParser.parse(
                            source,
                            basePackName = targetGroupName,
                            onPatternDecoded = { pattern ->
                                runCatching {
                                    val idx = patternIdx++
                                    val token = pattern.uuid.ifBlank { idx.toString() }
                                        .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
                                        .ifBlank { idx.toString() }
                                    val ref = resourceStore.register(
                                        pattern.pngBytes,
                                        ResourceStore.Kind.PATTERN,
                                        "abr_pat_${safeGroupPrefix}_$token.png",
                                    )
                                    if (pattern.uuid.isNotEmpty()) patternRefs[pattern.uuid] = ref
                                }.onFailure { t ->
                                    BrushDiagnostics.log(
                                        "abr_pattern_register_failed",
                                        "uuid" to pattern.uuid,
                                        "err" to t.javaClass.simpleName,
                                    )
                                }
                            },
                            onTipDecoded = { decodedTip ->
                                // 1. Tip SHA-256 去重: 若该笔尖像素已在当前包存在，直接复用文件
                                val sha = decodedTip.sha256
                                val existingTipName = if (sha.isNotBlank()) tipShaMap[sha] else null
                                val tipFileName = if (existingTipName != null) {
                                    existingTipName
                                } else {
                                    val tipBytes = AbrParser.encodeTipPng(decodedTip)
                                    val registered = resourceStore.register(
                                        tipBytes,
                                        ResourceStore.Kind.TIP,
                                        "${safeGroupPrefix}_tip_${decodedTip.index}.png",
                                    )
                                    if (sha.isNotBlank()) tipShaMap[sha] = registered.file
                                    registered.file
                                }
                                tipFileNameMap[decodedTip.index] = tipFileName
                                tipUuidToFileName[decodedTip.uuid] = tipFileName
                            },
                        )
                    }
                } catch (e: IOException) {
                    BrushDiagnostics.log(
                        "import_io_error",
                        "file" to filename,
                        "msg" to e.message,
                    )
                    return BrushImportResult(success = false)
                }

                if (parseResult?.tooLarge == true) {
                    notifyImportTooLarge()
                    return BrushImportResult(success = false)
                }
                if (parseResult == null || (parseResult.tips.isEmpty() && parseResult.presets.isEmpty())) {
                    return BrushImportResult(success = false)
                }

                // 非流式旧调用路径兜底：若 parseResult.patterns 不为空，用 registerPatterns 补齐未流式注册的图案
                if (parseResult.patterns.isNotEmpty()) {
                    val fallback = AbrPresetConverter.registerPatterns(
                        parseResult.patterns,
                        resourceStore,
                        safeGroupPrefix,
                    )
                    for ((k, v) in fallback) {
                        if (k !in patternRefs) {
                            patternRefs[k] = v
                        }
                    }
                }

                val tipsByUuid = parseResult.tips.associateBy { it.uuid }
                val tipsByIndex = parseResult.tips.associateBy { it.index }

                // 2. Export preset .kpp files to filesDir/paintoppresets/
                val totalPresets = parseResult.presets.size
                withContext(Dispatchers.Main) {
                    brushImportProgress = Pair(0, totalPresets)
                }

                val importedPresetNames = mutableListOf<String>()
                val importedPresetIds = mutableListOf<String>()
                // W-08/W-09：撞名集合 = 内置 ∪ 已注册 ∪ 磁盘 .kpp/.myb，大小写不敏感
                val takenPresetNames = com.reverie.paint.core.brushstore.BrushImportPipeline.takenNames(presetDir)

                for ((idx, preset) in parseResult.presets.withIndex()) {
                    // Computed presets must NOT bind a sampled tip; see AbrParser.matchTipForPreset.
                    val matchedTip = AbrParser.matchTipForPreset(
                        preset, tipsByUuid, tipsByIndex, parseResult.tips,
                    )
                    val matchedTipFileName = (preset.tipUuid?.let { tipUuidToFileName[it] })
                        ?: (matchedTip?.let { tipFileNameMap[it.index] })
                        ?: ""

                    val rawName = abrPresetName(preset.name, targetGroupName, idx)
                    val safeName = rawName.replace(Regex("""[\\/:*?"<>|]"""), "_")
                    // 撞名规则只有一份：kpp / bundle 导入同款 uniqueDisplayName（"名字 (包名)"，仍撞再加序号）
                    val candidateName = com.reverie.paint.core.brushstore.BrushIdentity.uniqueDisplayName(safeName, packBaseName, takenPresetNames)
                    takenPresetNames += candidateName
                    importedPresetNames.add(candidateName)

                    val converted = AbrPresetConverter.convert(
                        preset, candidateName, matchedTip, matchedTipFileName, tipUuidToFileName, packBaseName,
                        patternRefs = patternRefs,
                        policy = abrBlendPolicy,
                    )
                    // W-09：快照 = 转换后的 kpp，source.json 带 abrParams + 转换器版本；重置回到 baseline
                    val baseline = com.reverie.paint.core.brushstore.PresetReadback.baselineJson(converted.bp)
                    val abrId = com.reverie.paint.core.brushstore.BrushImportPipeline.importAbr(
                        candidateName, converted.kppBytes, AbrPresetConverter.abrParamsJson(preset),
                        AbrPresetConverter.CONVERTER_VERSION, filename, presetDir, baseline,
                        blendPolicy = abrBlendPolicy.name,
                    )

                    importedPresetIds.add(abrId)
                    withContext(Dispatchers.Main) {
                        brushImportProgress = Pair(idx + 1, totalPresets)
                    }
                }

                // 3. Update groups and state
                var newCustomGroups = customBrushGroups
                if (!newCustomGroups.contains(targetGroupName) && targetGroupName !in BrushGroupIds.BUILT_IN &&
                    targetGroupName !in BrushGroupIds.PINNED
                ) {
                    newCustomGroups = newCustomGroups + targetGroupName
                }
                var newUserGroups = userBrushGroups
                for (pId in importedPresetIds) {
                    newUserGroups = newUserGroups + (pId to targetGroupName)
                }

                withContext(Dispatchers.Main) {
                    customBrushGroups = newCustomGroups
                    userBrushGroups = newUserGroups
                    saveBrushGroups()
                    brushImportProgress = null
                    // 不在这里重载：importBrushFromUri / importBrushesFromUris 拿到结果后统一重载一次
                }

                BrushImportResult(
                    success = true,
                    presetName = importedPresetNames.firstOrNull(),
                    groupName = targetGroupName,
                    count = importedPresetNames.size,
                )
            } else if (format == BrushFileFormat.PNG || format == BrushFileFormat.GIMP ||
                format == BrushFileFormat.GIMP_PIPE
            ) {
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return BrushImportResult(success = false)
                val registered = com.reverie.paint.core.brushstore.BrushStoreBootstrap.resourceStore(appContext.filesDir).register(
                    bytes,
                    com.reverie.paint.core.brushstore.ResourceStore.Kind.TIP,
                    filename,
                )
                // 撞名序号在这里定下来：返回/选中的名字必须是真正建出来的那个，不能是撞名前的原名（会选中旧笔刷）
                val presetName = com.reverie.paint.core.brushstore.BrushImportPipeline.uniqueCopyName(
                    filename.substringBeforeLast(".").trim().ifEmpty { getString(R.string.brush_default_name_imported) },
                    com.reverie.paint.core.brushstore.BrushImportPipeline.takenNames(presetDir),
                )
                val group = canonicalBrushGroupId(chosenGroup ?: BrushGroupIds.IMPORTED)
                val created = withContext(Dispatchers.Main) {
                    createNewBrushPreset(
                        name = presetName,
                        group = group,
                        tipAsset = registered.file,
                        author = getString(R.string.brush_author_external_share),
                        authorLocked = true,
                        reload = false,
                        // gbr/gih 头里的间距（Krita KisGbrBrush 加载时 setSpacing）；png 没有
                        spacing = com.reverie.paint.core.brushstore.GimpBrushHeader.spacing(bytes, filename),
                    )
                }
                BrushImportResult(success = created, presetName = presetName, groupName = group)
            } else if (format == BrushFileFormat.BUNDLE || format == BrushFileFormat.ZIP) {
                val defaultGroupName = chosenGroup ?: filename.substringBeforeLast(".")
                    .removeSuffix(".bundle")
                    .removeSuffix(".zip")
                    .trim()
                    .ifBlank { BrushGroupIds.IMPORTED }

                // 统一管线：manifest 标签、paintoppresets/ 与根目录的 .kpp/.myb、嵌套 bundle 都在 BrushImportPipeline 里解析；
                // 预设撞名改名、资源同名异内容改名并改写引用，绝不覆盖已有文件
                val tempArchive = File(appContext.cacheDir, "temp_import_${System.currentTimeMillis()}.bundle")
                val result = try {
                    val input = resolver.openInputStream(uri) ?: return BrushImportResult(success = false)
                    tempArchive.outputStream().buffered().use { out ->
                        input.buffered().use { it.copyTo(out, bufferSize = 64 * 1024) }
                    }
                    com.reverie.paint.core.brushstore.BrushImportPipeline.importArchive(
                        tempArchive, filename, presetDir, brushDir, patternDir,
                    )
                } catch (oom: OutOfMemoryError) {
                    com.reverie.paint.core.brushstore.BrushDiagnostics.log("import_oom", "file" to filename, "msg" to oom.message)
                    return BrushImportResult(success = false)
                } catch (e: Throwable) {
                    com.reverie.paint.core.brushstore.BrushDiagnostics.log("import_error", "file" to filename, "msg" to e.message)
                    return BrushImportResult(success = false)
                } finally {
                    tempArchive.delete()
                }
                val imported = result.imported
                if (imported.isNotEmpty()) {
                    val profiles = persistImportedBrushInputs(imported)
                    val groups = importedBrushGroups(imported, chosenGroup, defaultGroupName)
                    val distinctGroups = groups.toSet()
                    val assignments = imported.mapIndexedNotNull { i, brush ->
                        brush.id?.let { it to groups[i] }
                    }.toMap()
                    withContext(Dispatchers.Main) {
                        brushInputProfiles.putAll(profiles)
                        customBrushGroups = customBrushGroups + distinctGroups.filter {
                            it !in BrushGroupIds.BUILT_IN && it !in customBrushGroups
                        }
                        userBrushGroups = userBrushGroups + assignments
                        saveBrushGroups()
                    }

                    BrushImportResult(
                        success = true,
                        presetName = imported.first().name,
                        groupName = groups.first(),
                        count = imported.size,
                        groupCount = distinctGroups.size,
                    )
                } else {
                    BrushImportResult(success = false)
                }
            } else {
                BrushImportResult(success = false)
            }
        } catch (e: Exception) {
            android.util.Log.e("ReveriePaint", "importSingleBrushInternal failed", e)
            BrushImportResult(success = false)
        }
    }

    /**
     * ABR 预设的落盘名。
     *
     * Photoshop 给很多 ABR 包的笔刷名就是纯数字 ("1"、"2"、"3"…)，Krita 自己的
     * 资源名也是把包名拼在前面 (`brushes_by_mar_ka_d338ela_2`)。裸数字名有两个
     * 实际问题: 用户在笔刷列表里完全认不出这是哪个包; 再导入第二个同命名的包
     * 会走重名兜底变成 "1_2"、"2_2"，越导越乱。
     *
     * 所以纯数字名补包名前缀，自带描述的名字（"Round 10 Hardness 80%"）保持原样。
     */
    internal fun abrPresetName(rawName: String, packBaseName: String, index: Int): String {
        val trimmed = rawName.trim()
        if (trimmed.isBlank()) return "$packBaseName ${index + 1}"
        val hasLetter = trimmed.any { it.isLetter() }
        return if (hasLetter) trimmed else "${packBaseName}_$trimmed"
    }
