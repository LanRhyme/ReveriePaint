/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.KppHelper
import org.json.JSONObject
import java.io.File

/**
 * 有效预设 = 不可变快照 + 稀疏覆盖（执行文档 W-04）。
 *
 * - 无覆盖时原样返回快照字节，遇到旧版空 PatternMD5 仅在有效副本修复，保留不可变快照。
 * - `.myb` 没有 XML 映射（NEEDS_EVIDENCE），P0 只能原样回退，LIVE 控件由 [BrushApply] 补调 setter。
 * - [materialize] 写 `paintoppresets/<name>.<ext>`，先写 .tmp 再 rename；字节未变时不写。
 */
object EffectivePresetBuilder {

    // 旧版有效文件可能包含会使后续参数失效的空 PatternMD5，启动时重建一次。
    private const val BUILD_VERSION = 2
    private const val STAMPS_FILE = "effective_stamps.json"
    private val stampLock = Any()
    private var stampStoreFile: File? = null
    private val stamps = HashMap<String, String>()
    private var stampsDirty = false

    fun open(storeRoot: File) {
        synchronized(stampLock) {
            stampStoreFile = File(storeRoot, STAMPS_FILE)
            stamps.clear()
            stampsDirty = false
            val f = stampStoreFile ?: return
            if (!f.exists()) return
            runCatching {
                val obj = JSONObject(f.readText())
                for (k in obj.keys()) {
                    stamps[k] = obj.optString(k, "")
                }
            }
        }
    }

    fun resetForTest() {
        synchronized(stampLock) {
            stampStoreFile = null
            stamps.clear()
            stampsDirty = false
        }
    }

    private fun overridesDigest(o: BrushOverrideStore.Overrides): String {
        val sb = StringBuilder()
        o.controls.keys.sorted().forEach { k ->
            sb.append(k).append('=').append(o.controls[k]).append(';')
        }
        sb.append('|')
        o.rawKeys.keys.sorted().forEach { k ->
            sb.append(k).append('=').append(o.rawKeys[k]).append(';')
        }
        return BrushDiagnostics.md5(sb.toString().toByteArray())
    }

    private fun computeStamp(
        snap: File,
        o: BrushOverrideStore.Overrides,
        thumb: File?,
        target: File,
        resources: ResourceStore?,
    ): String {
        val resFile = resources?.indexFile
        val resLen = if (resFile != null && resFile.exists()) resFile.length() else -1L
        val resTime = if (resFile != null && resFile.exists()) resFile.lastModified() else -1L
        val thumbLen = if (thumb != null && thumb.exists()) thumb.length() else -1L
        val thumbTime = if (thumb != null && thumb.exists()) thumb.lastModified() else -1L
        return "$BUILD_VERSION:${snap.length()}:${snap.lastModified()}:${overridesDigest(o)}:" +
            "$thumbLen:$thumbTime:$resLen:$resTime:${target.length()}:${target.lastModified()}"
    }

    private fun persistStampsLocked() {
        val f = stampStoreFile ?: return
        if (!stampsDirty) return
        val obj = JSONObject()
        for ((k, v) in stamps) obj.put(k, v)
        runCatching { AtomicFiles.writeTextAsync(f, obj.toString()) }
        stampsDirty = false
    }

    /**
     * [md5] 只在真正构建出字节时计算；快检命中（目标文件与快照 size+mtime 都一致）时为空串，
     * 调用方不要把空串当成有效校验和（诊断日志里也会显示空）。
     */
    data class Result(val id: String, val file: File, val written: Boolean, val md5: String, val buildMs: Long)

    /** 覆盖中会写进 kpp 的控件（LIVE + REBUILD），按 [ControlId] 解析；未知键忽略并记日志 */
    fun kppControls(o: BrushOverrideStore.Overrides): Map<ControlId, Any> {
        val out = LinkedHashMap<ControlId, Any>()
        for ((k, v) in o.controls) {
            val id = ControlId.fromKey(k)
            if (id == null) {
                BrushDiagnostics.log("override_unknown_key", "key" to k)
                continue
            }
            if (id.klass != ControlClass.APP_ONLY) out[id] = v
        }
        return out
    }

    /**
     * [thumb] 非空时用它当 PNG 底（kpp 就是 PNG 加 preset 块，旧更新缩略图同理）；
     * 为 null 且没有修改或兼容性修复时，返回同一个 snapshot 实例。
     */
    fun build(snapshot: ByteArray, ext: String, o: BrushOverrideStore.Overrides, thumb: ByteArray? = null): ByteArray {
        val controls = kppControls(o)
        if (!ext.equals("kpp", ignoreCase = true)) return snapshot
        val xml = KppHelper.readPresetXml(snapshot, stripEmbeddedResources = false) ?: return snapshot
        // rawKeys 是"修正过的快照"（导入时的资源改名等，W-08），先写；控件覆盖叠在其上，
        // 这样改笔尖柔边等会重写 brush_definition 的控件不会把改名后的 filename 冲掉。
        var x = KppXml.fixEmptyPatternMd5(xml)
        for ((k, v) in o.rawKeys) x = KppXml.set(x, k, v)
        if (controls.isNotEmpty()) {
            // 基线读取用去掉内嵌资源的 XML（值相同，扫描量小几个数量级）
            var readXml = KppHelper.readPresetXml(snapshot, stripEmbeddedResources = true) ?: xml
            for ((k, v) in o.rawKeys) readXml = KppXml.set(readXml, k, v)
            val base = PresetPropertyMap.readParams(readXml)
            val eff = PresetPropertyMap.applyToParams(base, controls)
            x = PresetPropertyMap.applyToXml(x, controls, eff)
        }
        if (thumb != null) return KppHelper.replacePresetXml(thumb, x)
        if (x == xml) return snapshot
        return KppHelper.replacePresetXml(snapshot, x)
    }

    // 只有随应用发布的原始快照可以跳过格式兼容修复。备份恢复也可替换内置预设的快照。
    private fun isFactoryCopy(
        id: String,
        snap: File?,
        overrides: BrushOverrideStore.Overrides,
        hasThumb: Boolean,
    ): Boolean = !hasThumb && overrides.isEmpty() && BrushIdentity.isBuiltin(id) &&
        snap != null && snap.parentFile != PresetSnapshotStore.restoredDir(id)

    /** 按 id 生成有效字节；没有快照返回 null */
    fun buildFor(
        id: String,
        resources: ResourceStore? = BrushStoreBootstrap.resourceStore,
        overrides: BrushOverrideStore.Overrides = BrushOverrideStore.get(id),
    ): ByteArray? {
        val snap = PresetSnapshotStore.snapshotFile(id) ?: return null
        val snapshot = snap.readBytes()
        val thumb = BrushThumbStore.get(id)
        val built = if (isFactoryCopy(id, snap, overrides, thumb != null)) {
            snapshot
        } else {
            build(snapshot, snap.extension, overrides, thumb)
        }
        if (resources != null && snap.extension.equals("kpp", ignoreCase = true)) {
            return TipFilenameHeal.apply(built, resources.dirFor(ResourceStore.Kind.TIP), resources)
        }
        return built
    }

    fun targetFile(presetDir: File, e: BrushIdentity.Entry): File = File(presetDir, "${e.name}.${e.ext}")

    fun materialize(
        id: String,
        presetDir: File,
        resources: ResourceStore? = BrushStoreBootstrap.resourceStore,
        isBatchBootstrap: Boolean = false,
    ): Result? {
        val entry = BrushIdentity.entry(id) ?: return null
        return materializeEntry(entry, presetDir, BrushOverrideStore.get(id), resources, isBatchBootstrap)
    }

    /** Build before publishing new overrides or registering imported presets. */
    internal fun materializeEntry(
        e: BrushIdentity.Entry,
        presetDir: File,
        overrides: BrushOverrideStore.Overrides,
        resources: ResourceStore? = BrushStoreBootstrap.resourceStore,
        isBatchBootstrap: Boolean = false,
    ): Result? {
        val id = e.id
        val t0 = System.nanoTime()
        val target = targetFile(presetDir, e)
        val snap = PresetSnapshotStore.snapshotFile(id)
        val thumbFile = BrushThumbStore.thumbFile(id)
        val hasThumb = thumbFile?.exists() == true

        // 快检 1: 未改动的内置预设可直接按快照检查。导入快照可能需要兼容性修复，走版本化快检。
        val copyBuiltin = isFactoryCopy(id, snap, overrides, hasThumb)
        if (copyBuiltin && snap != null && snap.exists() && target.exists()) {
            val sLen = snap.length()
            val tLen = target.length()
            val sTime = snap.lastModified()
            val tTime = target.lastModified()
            if (sLen > 0 && sLen == tLen && sTime == tTime) {
                val ms = (System.nanoTime() - t0) / 1_000_000
                if (!isBatchBootstrap) {
                    BrushDiagnostics.d("materialize", "id" to id, "name" to e.name, "written" to false, "fast" to true, "ms" to ms)
                }
                return Result(id, target, false, "", ms)
            }
        }

        // 快检 2: 比对版本、输入与目标文件指纹，未变化时跳过 XML 重建与 MD5
        if (!copyBuiltin && snap != null && snap.exists() && target.exists()) {
            val curStamp = computeStamp(snap, overrides, thumbFile, target, resources)
            val recorded = synchronized(stampLock) { stamps[id] }
            if (recorded == curStamp) {
                val ms = (System.nanoTime() - t0) / 1_000_000
                if (!isBatchBootstrap) {
                    BrushDiagnostics.d("materialize", "id" to id, "name" to e.name, "written" to false, "fast" to true, "ms" to ms)
                }
                return Result(id, target, false, "", ms)
            }
        }

        val bytes = try {
            buildFor(id, resources, overrides)
        } catch (t: Throwable) {
            BrushDiagnostics.log("build_failed", "id" to id, "err" to t.toString())
            null
        } ?: return null

        val same = target.exists() && target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)
        if (!same) AtomicFiles.write(target, bytes)

        // 内置快照同步时间戳，使后续启动直接命中快检
        if (copyBuiltin && snap != null && snap.exists()) {
            if (!target.setLastModified(snap.lastModified())) {
                // 个别文件系统拒绝改 mtime：下次启动会退回全量比较（只是慢，结果仍然正确）
                BrushDiagnostics.log("mtime_sync_failed", "id" to id, "file" to target.name)
            }
            synchronized(stampLock) {
                if (stamps.remove(id) != null) stampsDirty = true
                if (!isBatchBootstrap) persistStampsLocked()
            }
        } else if (snap != null && snap.exists() && target.exists()) {
            val newStamp = computeStamp(snap, overrides, thumbFile, target, resources)
            synchronized(stampLock) {
                if (stamps[id] != newStamp) {
                    stamps[id] = newStamp
                    stampsDirty = true
                }
                if (!isBatchBootstrap) persistStampsLocked()
            }
        }

        val ms = (System.nanoTime() - t0) / 1_000_000
        val md5 = BrushDiagnostics.md5(bytes)
        val written = !same

        if (written || ms > 100) {
            BrushDiagnostics.log("materialize", "id" to id, "name" to e.name, "written" to written, "md5" to md5, "ms" to ms)
        } else if (!isBatchBootstrap) {
            BrushDiagnostics.d("materialize", "id" to id, "name" to e.name, "written" to false, "md5" to md5, "ms" to ms)
        }

        return Result(id, target, written, md5, ms)
    }

    internal fun finishBatch() = synchronized(stampLock) { persistStampsLocked() }

    fun materializeAll(presetDir: File): List<Result> {
        val results = BrushIdentity.all().mapNotNull { materialize(it.id, presetDir, isBatchBootstrap = true) }
        finishBatch()
        return results
    }
}
