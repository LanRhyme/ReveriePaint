/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushParams
import com.reverie.paint.core.KppHelper
import com.reverie.paint.core.PngChunks
import com.reverie.paint.model.PortableStampRecord
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * 统一导入管线（执行文档 W-08）：.kpp / .myb / .bundle / .zip（含根目录 kpp、嵌套 bundle）。
 *
 * - 每个导入预设分配 `imp:<uuid>`，显示名与 内置 ∪ 已有 ∪ 本批 撞名时改为 "名字 (包名)"、"名字 (包名) 2"…
 *   **绝不覆盖已有文件**（旧实现会直接覆盖同名内置笔刷）。
 * - 快照存原始字节；笔尖/纹理与已有同名但内容不同时改名为 `<包名>__<原名>`，
 *   并以 rawKeys 改写该批预设有效副本里的引用（快照不动，重置保留 rawKeys，见 [BrushEditSession.reset]）；内容相同则复用。
 * - v2 未激活时（开关关闭/启动失败）只按同样的规则落盘文件，不建快照。
 *
 * 纯 JVM 实现（不依赖 Android）；zip 的 manifest 标签解析也在这里（[parseManifestTags]）。
 */
object BrushImportPipeline {
    const val PROVENANCE_IMPORT = "import"
    const val MAX_DEPTH = 2
    private const val MYPAINT_ORDER_CONF_MAX_BYTES = 512 * 1024
    private const val MYPAINT_ICON_MAX_BYTES = 4 * 1024 * 1024
    /** 单文件导入的包名（撞名后缀用）；稳定 ASCII，不随界面语言变化。 */
    const val SINGLE_FILE_PACK = "Imported"

    /** [tag]：bundle 的 META-INF/manifest.xml 里该预设的标签（Krita bundle 的分组），无则 null */
    data class Incoming(val wantedName: String, val ext: String, val bytes: ByteArray, val pack: String, val tag: String? = null)

    data class Resource(val kind: String, val name: String, val bytes: ByteArray, val relPath: String = "")

    data class Parsed(
        val presets: List<Incoming>,
        val resources: List<Resource>,
        /** 跳过的条目（嵌套 .abr 等），只记日志 */
        val skipped: List<String>,
    )

    data class Imported(
        val name: String, val ext: String, val id: String?, val wantedName: String, val pack: String,
        val tag: String? = null, val inputProfile: String? = null,
    )

    data class Result(val imported: List<Imported>, val resourceRenames: Map<String, String>)

    // ------------------------------------------------------------------ 解析

    /** 预设文件名判断只有这一份：后缀取 [PRESET_EXTS] */
    fun isPreset(n: String) = PRESET_EXTS.any { n.endsWith(".$it", ignoreCase = true) }

    private fun isArchive(n: String) = BrushFileFormat.of(n) == BrushFileFormat.BUNDLE || n.endsWith(".zip", true)

    /**
     * 预设条目所属分组：根目录 / `paintoppresets/` 平铺 → ""（无分组），
     * `paintoppresets/<组>/...` → 组名（Krita bundle 允许用子目录给预设分组）。
     * 不在预设位置返回 null。
     */
    internal fun presetGroup(path: String, parent: String): String? {
        if (parent.isEmpty() || parent.equals("paintoppresets", true)) return ""
        val idx = path.indexOf("paintoppresets/", ignoreCase = true)
        if (idx < 0 || (idx > 0 && path[idx - 1] != '/')) return null
        val rel = path.substring(idx + "paintoppresets/".length)
        return if (rel.contains('/')) rel.substringBefore('/') else ""
    }

    /**
     * 解析 bundle/zip：`paintoppresets/`（含分组子目录）或根目录下的 .kpp/.myb、`brushes/`、`patterns/` 资源；
     * MyPaint 笔刷包允许 .myb 位于任意子目录, 并按根目录/浅层 `order.conf` 的 `Group:` 建立分组标签；
     * 嵌套 .bundle/.zip 递归（深度 ≤ [MAX_DEPTH]）。`_prev.png` 等其它条目忽略。
     */
    fun parseArchive(bytes: ByteArray, pack: String, depth: Int = 0): Parsed {
        val presets = ArrayList<Incoming>()
        val resources = ArrayList<Resource>()
        val skipped = ArrayList<String>()
        val own = ArrayList<Int>() // 本层预设在 presets 里的下标（manifest 可能排在预设之后）
        var tags: Map<String, String> = emptyMap()
        var orderConf: MyPaintOrderConf.Parsed? = null
        var orderDir = ""
        var orderDepth = Int.MAX_VALUE
        val mybIndices = ArrayList<Pair<String, Int>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
            var e: ZipEntry? = zin.nextEntry
            while (e != null) {
                val path = e.name.replace('\\', '/')
                if (!e.isDirectory && !path.contains("../") && !path.startsWith("__MACOSX/")) {
                    val file = path.substringAfterLast('/')
                    val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
                    val group = presetGroup(path, parent)
                    val isMyb = file.endsWith(".myb", true)
                    val brushIdx = path.indexOf("brushes/", ignoreCase = true)
                    val isResourceFile = !isPreset(file) && !file.endsWith("_prev.png", true)
                    val isBrush = isResourceFile && (brushIdx == 0 || (brushIdx > 0 && path[brushIdx - 1] == '/'))
                    val patIdx = path.indexOf("patterns/", ignoreCase = true)
                    val isPattern = isResourceFile && (patIdx == 0 || (patIdx > 0 && path[patIdx - 1] == '/'))
                    when {
                        file.isBlank() || file.startsWith(".") -> Unit
                        path.equals(MANIFEST_PATH, true) -> tags = parseManifestTags(zin.readBytes())
                        file.equals(MyPaintOrderConf.FILE_NAME, true) -> {
                            val entryDepth = path.count { it == '/' }
                            if (entryDepth < orderDepth) {
                                val parsed = runCatching { MyPaintOrderConf.parse(zin.readBytes()) }.getOrNull()
                                if (parsed != null) {
                                    orderConf = parsed
                                    orderDir = path.substringBeforeLast('/', "")
                                    orderDepth = entryDepth
                                }
                            }
                        }
                        (isPreset(file) && group != null) || isMyb -> {
                            val idx = presets.size
                            own += idx
                            val raw = zin.readBytes()
                            val clean = if (file.endsWith(".kpp", true)) KppHelper.stripKpp(raw) else raw
                            presets += Incoming(
                                file.substringBeforeLast('.'),
                                file.substringAfterLast('.').lowercase(),
                                clean,
                                pack,
                                group?.ifEmpty { null },
                            )
                            if (isMyb) mybIndices += path to idx
                        }
                        isBrush -> {
                            val relPath = path.substring(brushIdx + 8)
                            resources += Resource("brushes", file, zin.readBytes(), relPath)
                        }
                        isPattern -> {
                            val relPath = path.substring(patIdx + 9)
                            resources += Resource("patterns", file, zin.readBytes(), relPath)
                        }
                        isArchive(file) && depth < MAX_DEPTH -> {
                            val nested = parseArchive(zin.readBytes(), pack, depth + 1)
                            presets += nested.presets
                            resources += nested.resources
                            skipped += nested.skipped
                        }
                        file.endsWith(".abr", true) || isArchive(file) -> skipped += path
                        else -> Unit
                    }
                }
                e = zin.nextEntry
            }
        }
        for ((path, idx) in mybIndices) {
            val group = myPaintGroupForPath(path, orderDir, orderConf)
            if (group != null) presets[idx] = presets[idx].copy(tag = group)
        }
        for (i in own) presets[i] = presets[i].let { it.copy(tag = tags[it.wantedName] ?: it.tag) }
        return Parsed(presets, resources, skipped)
    }

    private fun myPaintGroupForPath(
        path: String,
        orderDir: String,
        orderConf: MyPaintOrderConf.Parsed?,
    ): String? {
        val conf = orderConf ?: return null
        val clean = path.replace('\\', '/')
        val relative = if (orderDir.isNotEmpty() && clean.startsWith("$orderDir/")) {
            clean.removePrefix("$orderDir/")
        } else {
            clean
        }
        return conf.groupFor(relative) ?: if (relative != clean) conf.groupFor(clean) else null
    }

    private fun myPaintIconEntry(entriesByPath: Map<String, ZipEntry>, mybPath: String): ZipEntry? {
        val stem = mybPath.substringBeforeLast('.')
        for (suffix in listOf("_prev.png", ".png")) {
            entriesByPath[(stem + suffix).lowercase()]?.let { return it }
        }
        return null
    }

    private fun File.matchesBytes(bytes: ByteArray): Boolean {
        if (length() != bytes.size.toLong()) return false
        return inputStream().use { input ->
            val buf = ByteArray(minOf(bytes.size, 64 * 1024))
            var offset = 0
            while (offset < bytes.size) {
                val count = input.read(buf, 0, minOf(buf.size, bytes.size - offset))
                if (count < 0) return false
                for (i in 0 until count) if (buf[i] != bytes[offset++]) return false
            }
            input.read() == -1
        }
    }

    // ZipFile supplies the uncompressed size. Avoid growing a second copy for large tips and presets.
    private fun ZipFile.readBrushEntry(entry: ZipEntry): ByteArray {
        val size = entry.size
        if (size !in 0..minOf(Int.MAX_VALUE.toLong(), Runtime.getRuntime().maxMemory() / 2)) {
            throw java.io.IOException("Invalid brush entry size: $size")
        }
        return DataInputStream(getInputStream(entry)).use { input ->
            val bytes = ByteArray(size.toInt())
            input.readFully(bytes)
            if (input.read() != -1) throw java.io.IOException("Brush entry exceeds its declared size")
            bytes
        }
    }

    /** 读 zip 条目前先按声明大小与流式累计双重封顶, 防异常压缩包把图标/配置读成超大内存 */
    private fun readZipEntryAtMost(
        zip: ZipFile,
        entry: ZipEntry,
        maxBytes: Int,
    ): ByteArray? {
        return try {
            if (entry.size > maxBytes) return null
            val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024).coerceAtLeast(8192))
            zip.getInputStream(entry).use { input ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
            }
            out.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }

    const val MANIFEST_PATH = "META-INF/manifest.xml"

    /**
     * Krita bundle 的 manifest（KisResourceBundle，OpenDocument manifest 形式）：
     * `file-entry[full-path]` 下的 `tag`。返回 预设名(无扩展名) → 标签；同一条目多个标签取最后一个
     * （与旧的内联解析一致，一个预设在本应用里只属于一个分组）。
     * 解析失败返回空——标签丢了不应让整包导入失败。DOCTYPE 一律拒绝（防 XXE）。
     */
    internal fun parseManifestTags(bytes: ByteArray): Map<String, String> = runCatching {
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.isExpandEntityReferences = false }
        val doc = f.newDocumentBuilder().apply { setEntityResolver { _, _ -> org.xml.sax.InputSource(java.io.StringReader("")) } }
            .parse(ByteArrayInputStream(bytes))
        val out = LinkedHashMap<String, String>()
        val entries = doc.getElementsByTagName("*")
        for (i in 0 until entries.length) {
            val el = entries.item(i) as org.w3c.dom.Element
            if (!el.tagName.substringAfterLast(':').equals("file-entry", true)) continue
            val path = el.getAttribute("manifest:full-path").ifEmpty { el.getAttribute("full-path") }
            val name = path.substringAfterLast('/').substringBeforeLast('.')
            if (name.isBlank()) continue
            val tagEls = el.getElementsByTagName("*")
            var bestTag: String? = null
            for (j in 0 until tagEls.length) {
                val t = tagEls.item(j) as org.w3c.dom.Element
                if (t.tagName.substringAfterLast(':').equals("tag", true)) {
                    val raw = t.textContent?.trim()?.takeIf { it.isNotBlank() } ?: continue
                    val isGeneric = com.reverie.paint.core.isGenericBrushGroupName(raw)
                    if (!isGeneric) {
                        bestTag = raw
                    } else if (bestTag == null) {
                        bestTag = raw
                    }
                }
            }
            if (bestTag != null) {
                out[name] = bestTag
            }
        }
        out
    }.getOrDefault(emptyMap())

    // ------------------------------------------------------------------ 命名

    /** 内置 ∪ 已注册 ∪ 磁盘上已有的预设名 */
    fun takenNames(presetDir: File): MutableSet<String> {
        val out = HashSet<String>()
        BrushIdentity.all().forEach { out += it.name }
        presetDir.listFiles()?.forEach { f -> if (f.isFile && isPreset(f.name)) out += f.nameWithoutExtension }
        return out
    }

    /** 复制/新建用：撞名时 "名字 2"、"名字 3"… */
    fun uniqueCopyName(base: String, taken: Set<String>): String {
        val lower = taken.mapTo(HashSet()) { it.lowercase() }
        val stem = presetFileStem(base)
        if (stem.lowercase() !in lower) return stem
        var n = 2
        while (true) {
            val candidate = presetVariant(stem, null, n++)
            if (candidate.lowercase() !in lower) return candidate
        }
    }

    private fun safePack(pack: String): String =
        pack.substringBeforeLast('.').replace(Regex("""[^\w\u4e00-\u9fa5-]"""), "_").ifBlank { "import" }

    // ------------------------------------------------------------------ 资源

    /**
     * 写入笔尖/纹理。目标已存在且内容不同 → 改名 `<包名>__<原名>`（仍冲突则加序号）；内容相同 → 复用。
     * 返回 原名 → 新名（只含改了名的）。
     */
    fun installResources(resources: List<Resource>, brushDir: File, patternDir: File, pack: String): Map<String, String> {
        val root = BrushStoreBootstrap.storeRootDir ?: File(brushDir.parentFile ?: brushDir, BrushStoreBootstrap.STORE_DIR)
        val store = BrushStoreBootstrap.resourceStore ?: ResourceStore(root, brushDir, patternDir)
        return installResources(resources, store, pack, store::register)
    }

    private fun installResources(
        resources: List<Resource>,
        store: ResourceStore,
        pack: String,
        register: (ByteArray, ResourceStore.Kind, String) -> ResourceStore.Ref,
    ): Map<String, String> {
        val renames = LinkedHashMap<String, String>()
        for (r in resources) {
            val kind = if (r.kind == "patterns") ResourceStore.Kind.PATTERN else ResourceStore.Kind.TIP
            val existing = File(store.dirFor(kind), r.name)
            val preferredName = if (existing.exists() && !existing.matchesBytes(r.bytes)) {
                resourceAlias(safePack(pack), r.name)
            } else {
                r.name
            }
            val ref = register(r.bytes, kind, preferredName)
            if (ref.file != r.name) {
                renames[r.name] = ref.file
                BrushDiagnostics.log("import_resource_renamed", "kind" to r.kind, "from" to r.name, "to" to ref.file)
            } else {
                BrushDiagnostics.log("import_resource_reuse", "kind" to r.kind, "name" to r.name)
            }
            if (r.relPath.isNotEmpty() && r.relPath != r.name) {
                renames[r.relPath] = ref.file
                BrushDiagnostics.log("import_resource_rel_mapped", "kind" to r.kind, "rel" to r.relPath, "to" to ref.file)
            }
        }
        return renames
    }

    // ------------------------------------------------------------------ 单文件 kpp 内嵌资源

    private val ASCII = Charsets.US_ASCII
    private val RESOURCE_OPEN = "<resource".toByteArray(ASCII)
    private val RESOURCE_CLOSE = "</resource>".toByteArray(ASCII)
    private val RESOURCES_OPEN = "<resources".toByteArray(ASCII)
    private val RESOURCES_CLOSE = "</resources>".toByteArray(ASCII)
    private val TAG_END = ">".toByteArray(ASCII)
    private val CDATA_OPEN = "<![CDATA[".toByteArray(ASCII)
    private val CDATA_CLOSE = "]]>".toByteArray(ASCII)

    private val embeddedAttrRes = HashMap<String, Regex>()

    private fun resourceAttr(attrs: String, attr: String): String =
        embeddedAttrRes.getOrPut(attr) { Regex("""\b$attr\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE) }
            .find(attrs)?.groupValues?.getOrNull(1)?.trim().orEmpty()

    private fun idxOf(hay: ByteArray, from: Int, needle: ByteArray): Int {
        if (needle.isEmpty() || from < 0) return -1
        val last = hay.size - needle.size
        if (from > last) return -1
        outer@ for (i in from..last) {
            for (j in needle.indices) {
                if (hay[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun Byte.isAsciiLetter(): Boolean =
        this in 'a'.toByte()..'z'.toByte() || this in 'A'.toByte()..'Z'.toByte()

    private fun isAsciiSpace(b: Byte): Boolean =
        b == 0x20.toByte() || b == 0x09.toByte() || b == 0x0A.toByte() || b == 0x0D.toByte()

    /** 解码 [from,from+len) 的资源 body：ASCII 去空白、可选 CDATA 包裹后直接对字节子区间 base64 解码（MIME 容错换行）；非法/空返回 null */
    private fun decodeResourceBody(payload: ByteArray, from: Int, len: Int): ByteArray? {
        var s = from
        var e = from + len
        while (s < e && isAsciiSpace(payload[s])) s++
        while (e > s && isAsciiSpace(payload[e - 1])) e--
        if (e - s >= CDATA_OPEN.size + CDATA_CLOSE.size) {
            var isCdata = true
            for (j in CDATA_OPEN.indices) if (payload[s + j] != CDATA_OPEN[j]) { isCdata = false; break }
            if (isCdata) {
                for (j in CDATA_CLOSE.indices) if (payload[e - CDATA_CLOSE.size + j] != CDATA_CLOSE[j]) { isCdata = false; break }
            }
            if (isCdata) {
                s += CDATA_OPEN.size
                e -= CDATA_CLOSE.size
            }
        }
        if (e <= s) return null
        // Kotlin stdlib 的 Mime 解码 (跳过字母表外字符), 避免 java.util.Base64 的 API 26 门槛 (minSdk 23);
        // 直接解码原数组的区间，避免大笔尖同时保留 Base64 副本和字符串。
        return runCatching {
            kotlin.io.encoding.Base64.Mime.decode(payload, s, e)
        }.getOrNull()
    }

    /**
     * 解码单文件 .kpp 里内嵌的 brushes/patterns 资源（Krita 5.0+ `<resources><resource type=.. md5sum=..
     * filename=..><![CDATA[base64]]></resource></resources>`，键位与真机 inkP 20 证据一致）。
     * 与 [parseArchive] 的 zip 资源同构，落盘走 [installResources] 同一套。
     *
     * 有界解析：大内嵌载荷（KppHelper.kt 记载有 ~24MB 级内嵌笔尖）只在 preset 载荷字节上定位
     * `<resources>` 段并按 `<resource` 块增量提取（扫描方式参照 KppHelper.stripEmbeddedResourcePayloads），
     * 只有开标签转成 String 供属性解析，base64 直接对字节子区间解码——整段载荷全程不进 String、
     * 不做全文正则。CDATA 包裹与换行分隔的 base64 都可；无 `<resources>` 段时退回全载荷扫描
     * （与旧全文正则语义一致）。未知 type / 空 body / base64 非法的条目跳过。
     */
    fun parseEmbeddedResources(bytes: ByteArray): List<Resource> {
        val payload = PngChunks.readText(bytes, "preset") ?: return emptyList()
        val segStart = idxOf(payload, 0, RESOURCES_OPEN)
        val segEnd = if (segStart >= 0) idxOf(payload, segStart, RESOURCES_CLOSE) else -1
        // `<resource` 是 `<resources` 的前缀：后随 ASCII 字母说明命中的是别的标签，跳过继续找
        val end = if (segEnd >= 0) segEnd else payload.size
        val out = ArrayList<Resource>()
        var i = if (segStart >= 0) segStart else 0
        while (true) {
            i = idxOf(payload, i, RESOURCE_OPEN)
            if (i < 0 || i >= end) break
            val after = i + RESOURCE_OPEN.size
            if (after < payload.size && payload[after].isAsciiLetter()) { i = after; continue }
            val tagEnd = idxOf(payload, i, TAG_END)
            if (tagEnd < 0) break
            val close = idxOf(payload, tagEnd + 1, RESOURCE_CLOSE)
            if (close < 0 || close >= end) break
            // 开标签体量小（只有属性），转 String 做属性提取是有界的
            val attrs = String(payload, i, tagEnd - i, ASCII)
            i = close + RESOURCE_CLOSE.size

            val type = resourceAttr(attrs, "type")
            val filename = resourceAttr(attrs, "filename").ifBlank { resourceAttr(attrs, "name") }
            val kind = when (type) {
                "brushes" -> "brushes"
                "patterns" -> "patterns"
                else -> {
                    if (filename.isNotBlank()) BrushDiagnostics.log("import_embedded_skipped", "type" to type, "name" to filename)
                    continue
                }
            }
            if (filename.isBlank()) continue
            // type/filename 过滤之后才解码：未知类型的大 body 不做无谓 base64 解码
            val decoded = decodeResourceBody(payload, tagEnd + 1, close - (tagEnd + 1))
            if (decoded == null || decoded.isEmpty()) {
                BrushDiagnostics.log("import_embedded_decode_failed", "type" to kind, "name" to filename)
                continue
            }
            out += Resource(kind, filename, decoded)
        }
        return out
    }

    /** 该预设引用了被改名资源时，返回改写引用所需的 rawKeys（不引用则为空） */
    fun rewriteRefs(xml: String, renames: Map<String, String>): Map<String, String> {
        if (renames.isEmpty()) return emptyMap()
        val raw = LinkedHashMap<String, String>()
        val tip = KppXml.brushAttr(xml, "filename")
        val newTip = tip?.let { renames[it] }
        if (newTip != null) {
            KppXml.mainBrushDef(KppXml.setBrushAttr(xml, "filename", newTip))?.let { raw[KppXml.BRUSH_DEF] = it }
            if (KppXml.get(xml, "requiredBrushFile") == tip) raw["requiredBrushFile"] = newTip
            KppXml.get(xml, "requiredBrushFilesList")?.let { l ->
                val parts = l.split(',', ';').map { it.trim() }
                if (tip in parts) raw["requiredBrushFilesList"] = l.replace(tip, newTip)
            }
        }
        val maskDef = KppXml.get(xml, KppXml.MASK_BRUSH_DEF)
        if (maskDef != null) {
            val maskTip = KppXml.tagAttr(maskDef, "Brush", "filename")
            val newMaskTip = maskTip?.let { renames[it] }
            if (newMaskTip != null) {
                raw[KppXml.MASK_BRUSH_DEF] = KppXml.setTagAttr(maskDef, "Brush", "filename", newMaskTip)
            }
        }
        val patFile = KppXml.get(xml, "Texture/Pattern/PatternFileName")
        val patName = KppXml.get(xml, "Texture/Pattern/Name")
        // 真实 kpp 的 PatternFileName 常是作者机器上的绝对路径（/home/…/patterns/x.png），按文件名匹配
        val newPat = (patFile?.substringAfterLast('/')?.substringAfterLast('\\')?.let { renames[it] })
            ?: (patFile?.let { renames[it] })
            ?: (patName?.let { renames[it] })
        if (newPat != null) {
            val refKeys = PresetPropertyMap.patternRefKeys(ResourceStore.Ref(md5 = "", file = newPat, kind = ResourceStore.Kind.PATTERN))
            for ((k, v) in refKeys) {
                if (KppXml.get(xml, k) != null) raw[k] = v
            }
        }
        return raw
    }

    // ------------------------------------------------------------------ 提交

    /**
     * 落盘一批预设：每个预设（.kpp / .myb）都建快照 + identity，kpp 需要时带 rawKeys 覆盖，最后 materialize。
     */
    fun commit(presets: List<Incoming>, renames: Map<String, String>, presetDir: File): List<Imported> {
        if (BrushStoreBootstrap.readOnly) return emptyList()
        presetDir.mkdirs()
        val names = BrushIdentity.DisplayNames(takenNames(presetDir))
        val out = ArrayList<Imported>()
        for (p in presets) {
            val name = names.reserve(p.wantedName, p.pack)
            val isKpp = p.ext.equals("kpp", true)
            val xml = if (isKpp) KppHelper.readPresetXml(p.bytes, stripEmbeddedResources = true) else null
            val readable = if (isKpp) xml != null else isReadablePreset(p.ext, p.bytes)
            if (!readable) {
                BrushDiagnostics.log("import_skipped", "name" to p.wantedName, "reason" to "unreadable")
                continue
            }
            val raw = if (xml != null) rewriteRefs(xml, renames) else emptyMap()
            val id = BrushIdentity.newImportedId()
            PresetSnapshotStore.putImported(
                id, p.ext, p.bytes,
                JSONObject().put("provenance", PROVENANCE_IMPORT).put("pack", p.pack)
                    .put("file", "${p.wantedName}.${p.ext}").put("md5", BrushDiagnostics.md5(p.bytes)),
            )
            BrushIdentity.register(BrushIdentity.Entry(id, name, p.ext, BrushIdentity.Kind.IMPORTED, p.pack))
            if (raw.isNotEmpty()) BrushOverrideStore.replace(id, BrushOverrideStore.Overrides(rawKeys = raw))
            EffectivePresetBuilder.materialize(id, presetDir)
            out += Imported(name, p.ext, id, p.wantedName, p.pack, p.tag)
            BrushDiagnostics.log(
                "import", "name" to name, "wanted" to p.wantedName, "pack" to p.pack, "id" to id,
                "renamed" to (name != p.wantedName), "rawKeys" to raw.size,
            )
        }
        return out
    }

    /** 单文件 .kpp/.myb。kpp 内嵌 `<resources>` 资源先按 bundle 导入同一套落盘 ResourceStore（撞名改名），
     *  再剥离内嵌载荷建快照（与 parseArchive 一致），引用改名经 rawKeys 回写有效副本 */
    fun importFile(fileName: String, bytes: ByteArray, presetDir: File): Result {
        // 单文件没有"包"：撞名后缀用 "(导入)"；原文件名记在 source.json 的 file 里
        val inc = Incoming(fileName.substringBeforeLast('.'), fileName.substringAfterLast('.').lowercase(), bytes, SINGLE_FILE_PACK)
        if (!inc.ext.equals("kpp", true)) return Result(commit(listOf(inc), emptyMap(), presetDir), emptyMap())
        val embedded = runCatching { parseEmbeddedResources(bytes) }
            .getOrElse {
                BrushDiagnostics.log("import_embedded_parse_failed", "name" to inc.wantedName, "err" to it.toString())
                emptyList()
            }
        if (embedded.isEmpty()) return Result(commit(listOf(inc), emptyMap(), presetDir), emptyMap())
        // 与 importArchive 相同的目录推导（presetDir 即 filesDir/paintoppresets）；
        // BrushStoreBootstrap 已初始化时 installResources 直接用全局 resourceStore
        val filesDir = presetDir.parentFile ?: presetDir
        val renames = installResources(embedded, ResourceDirs.tips(filesDir), ResourceDirs.patterns(filesDir), SINGLE_FILE_PACK)
        val clean = KppHelper.stripKpp(bytes)
        val imported = commit(listOf(inc.copy(bytes = clean)), renames, presetDir)
        return Result(imported, renames)
    }

    /** .bundle/.zip */
    fun importArchive(
        archiveFile: File,
        fileName: String = archiveFile.name,
        presetDir: File,
        brushDir: File,
        patternDir: File,
        depth: Int = 0,
    ): Result {
        val root = BrushStoreBootstrap.storeRootDir ?: File(brushDir.parentFile ?: brushDir, BrushStoreBootstrap.STORE_DIR)
        val store = BrushStoreBootstrap.resourceStore ?: ResourceStore(root, brushDir, patternDir)
        return store.ImportBatch().use { batch ->
            importArchiveEntries(archiveFile, fileName, presetDir, store, batch, depth)
        }
    }

    private fun importArchiveEntries(
        archiveFile: File,
        fileName: String,
        presetDir: File,
        store: ResourceStore,
        batch: ResourceStore.ImportBatch,
        depth: Int,
    ): Result {
        val renames = LinkedHashMap<String, String>()
        val imported = ArrayList<Imported>()
        val skipped = ArrayList<String>()

        var tags: Map<String, String> = emptyMap()
        val nestedFiles = ArrayList<Pair<String, File>>()
        var orderConf: MyPaintOrderConf.Parsed? = null
        var orderDir = ""
        var orderDepth = Int.MAX_VALUE
        val entriesByPath = HashMap<String, ZipEntry>()
        val entries = ArrayList<BrushIdentity.Entry>()
        val changes = LinkedHashMap<String, BrushOverrideStore.Overrides>()

        try {
            ZipFile(archiveFile).use { zip ->
                val manifest = zip.getEntry(ReverieBrushArchive.PATH)
                val native = if (manifest != null || fileName.endsWith(".${ReverieBrushArchive.EXT}", true)) {
                    val entry = requireNotNull(manifest)
                    val bytes = requireNotNull(readZipEntryAtMost(zip, entry, ReverieBrushArchive.MAX_BYTES))
                    val settings = ReverieBrushArchive.decode(bytes)
                    // Reject incomplete manifests before installing resources or registering any presets.
                    val paths = mutableSetOf<String>()
                    for (item in zip.entries()) {
                        if (item.isDirectory || !isPreset(item.name)) continue
                        val path = item.name.replace('\\', '/')
                        val name = path.removePrefix("paintoppresets/")
                        require(name != path && '/' !in name && paths.add(path))
                        require(name.substringBeforeLast('.').isNotBlank())
                        settings.getJSONObject(path).getJSONObject("controls")
                    }
                    require(paths.isNotEmpty() && paths.size == settings.length())
                    settings
                } else null
                val metadata = zip.getEntry(BrushMetadata.PATH)?.let {
                    readZipEntryAtMost(zip, it, BrushMetadata.MAX_BYTES)?.let(BrushMetadata::decode)
                }.orEmpty()
                val manifestEntry = zip.getEntry(MANIFEST_PATH)
                    ?: zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/').equals(MANIFEST_PATH, true) }
                if (manifestEntry != null) {
                    tags = parseManifestTags(zip.readBrushEntry(manifestEntry))
                }

                val entries1 = zip.entries()
                while (entries1.hasMoreElements()) {
                    val e = entries1.nextElement()
                    val path = e.name.replace('\\', '/')
                    if (e.isDirectory || path.contains("../") || path.startsWith("__MACOSX/")) continue
                    val file = path.substringAfterLast('/')
                    if (file.isBlank() || file.startsWith(".")) continue
                    val pathKey = path.lowercase()
                    if (!entriesByPath.containsKey(pathKey)) {
                        entriesByPath[pathKey] = e
                    }
                    if (file.equals(MyPaintOrderConf.FILE_NAME, true)) {
                        val entryDepth = path.count { it == '/' }
                        if (entryDepth < orderDepth) {
                            val confBytes = readZipEntryAtMost(zip, e, MYPAINT_ORDER_CONF_MAX_BYTES)
                            if (confBytes != null) {
                                val parsed = runCatching { MyPaintOrderConf.parse(confBytes) }.getOrNull()
                                if (parsed != null) {
                                    orderConf = parsed
                                    orderDir = path.substringBeforeLast('/', "")
                                    orderDepth = entryDepth
                                }
                            }
                        }
                    }

                    val brushIdx = path.indexOf("brushes/", ignoreCase = true)
                    val isResourceFile = !isPreset(file) && !file.endsWith("_prev.png", true)
                    val isBrush = isResourceFile && (brushIdx == 0 || (brushIdx > 0 && path[brushIdx - 1] == '/'))
                    val patIdx = path.indexOf("patterns/", ignoreCase = true)
                    val isPattern = isResourceFile && (patIdx == 0 || (patIdx > 0 && path[patIdx - 1] == '/'))

                    when {
                        isBrush || isPattern -> {
                            val kind = if (isPattern) ResourceStore.Kind.PATTERN else ResourceStore.Kind.TIP
                            val prefixLen = if (isPattern) patIdx + 9 else brushIdx + 8
                            val relPath = path.substring(prefixLen)
                            val rBytes = zip.readBrushEntry(e)
                            val existingFile = File(store.dirFor(kind), file)
                            val preferredName = if (existingFile.exists() && !existingFile.matchesBytes(rBytes)) {
                                resourceAlias(safePack(fileName), file)
                            } else {
                                file
                            }
                            val ref = batch.register(rBytes, kind, preferredName)
                            if (ref.file != file) {
                                renames[file] = ref.file
                                BrushDiagnostics.log("import_resource_renamed", "kind" to kind.name.lowercase(), "from" to file, "to" to ref.file)
                            } else {
                                BrushDiagnostics.log("import_resource_reuse", "kind" to kind.name.lowercase(), "name" to file)
                            }
                            if (relPath.isNotEmpty() && relPath != file) {
                                renames[relPath] = ref.file
                                BrushDiagnostics.log("import_resource_rel_mapped", "kind" to kind.name.lowercase(), "rel" to relPath, "to" to ref.file)
                            }
                        }
                        isArchive(file) && depth < MAX_DEPTH -> {
                            val tempNested = File.createTempFile("nested_bundle_", ".tmp")
                            zip.getInputStream(e).use { input ->
                                tempNested.outputStream().buffered().use { out ->
                                    input.copyTo(out, bufferSize = 64 * 1024)
                                }
                            }
                            nestedFiles += file to tempNested
                        }
                        file.endsWith(".abr", true) || isArchive(file) -> skipped += path
                        else -> Unit
                    }
                }

                for ((nestedName, tempFile) in nestedFiles) {
                    try {
                        val nestedResult = importArchiveEntries(
                            tempFile, nestedName, presetDir, store, batch, depth + 1,
                        )
                        renames.putAll(nestedResult.resourceRenames)
                        imported.addAll(nestedResult.imported)
                    } finally {
                        tempFile.delete()
                    }
                }
                nestedFiles.clear()

                if (!BrushStoreBootstrap.readOnly) {
                    presetDir.mkdirs()
                    val names = BrushIdentity.DisplayNames(takenNames(presetDir))
                    val entries2 = zip.entries()
                    while (entries2.hasMoreElements()) {
                        val e = entries2.nextElement()
                        val path = e.name.replace('\\', '/')
                        if (e.isDirectory || path.contains("../") || path.startsWith("__MACOSX/")) continue
                        val file = path.substringAfterLast('/')
                        val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
                        // A named preset such as ".Pencil.kpp" is valid when declared in the native manifest.
                        if (file.isBlank() || (file.startsWith(".") && native?.has(path) != true)) continue
                        val pathGroup = presetGroup(path, parent)
                        val isMyb = file.endsWith(".myb", true)
                        val allowedGroup = if (isMyb) (pathGroup ?: "") else pathGroup

                        if (isPreset(file) && allowedGroup != null) {
                            val wantedName = file.substringBeforeLast('.')
                            val ext = file.substringAfterLast('.').lowercase()
                            val rawBytes = zip.readBrushEntry(e)
                            if (ext == "kpp") {
                                val embedded = runCatching { parseEmbeddedResources(rawBytes) }
                                    .getOrElse {
                                        BrushDiagnostics.log(
                                            "import_embedded_parse_failed",
                                            "name" to wantedName,
                                            "err" to it.toString(),
                                        )
                                        emptyList()
                                    }
                                if (embedded.isNotEmpty()) {
                                    renames.putAll(installResources(embedded, store, fileName, batch::register))
                                }
                            }
                            val cleanBytes = if (ext == "kpp") KppHelper.stripKpp(rawBytes) else rawBytes
                            val pathTag = pathGroup?.takeIf { it.isNotEmpty() }
                            val tag = if (isMyb) {
                                myPaintGroupForPath(path, orderDir, orderConf) ?: tags[wantedName] ?: pathTag
                            } else {
                                tags[wantedName] ?: pathTag
                            }

                            val name = names.reserve(wantedName, fileName)
                            val isKpp = ext == "kpp"
                            val xml = if (isKpp) KppHelper.readPresetXml(cleanBytes, stripEmbeddedResources = true) else null
                            val readable = if (isKpp) xml != null else isReadablePreset(ext, cleanBytes)
                            if (!readable) {
                                BrushDiagnostics.log("import_skipped", "name" to wantedName, "reason" to "unreadable")
                                continue
                            }
                            val raw = if (xml != null) rewriteRefs(xml, renames) else emptyMap()
                            val id = BrushIdentity.newImportedId()
                            val settings = native?.getJSONObject(path)
                            PresetSnapshotStore.putImported(
                                id, ext, cleanBytes,
                                JSONObject().put("provenance", PROVENANCE_IMPORT).put("pack", fileName)
                                    .put("file", "$wantedName.$ext").put("md5", BrushDiagnostics.md5(cleanBytes))
                                    .apply {
                                        if (settings != null) {
                                            put("appBaseline", ReverieBrushArchive.baseline(settings))
                                            put("reverieBrush", true)
                                            if (xml != null) rememberStamp(settings, cleanBytes, xml)
                                        }
                                    },
                            )
                            val entry = BrushIdentity.Entry(id, name, ext, BrushIdentity.Kind.IMPORTED, fileName)
                            val overrides = BrushOverrideStore.Overrides(
                                controls = metadata[path]?.controls().orEmpty(),
                                rawKeys = raw,
                            )
                            val result = try {
                                EffectivePresetBuilder.materializeEntry(
                                    entry, presetDir, overrides, store, isBatchBootstrap = true,
                                )
                            } catch (e: java.io.IOException) {
                                BrushDiagnostics.log("import_write_failed", "name" to name, "err" to e.toString())
                                null
                            }
                            if (result == null) {
                                PresetSnapshotStore.removeImported(id)
                                skipped += path
                                continue
                            }
                            entries += entry
                            if (!overrides.isEmpty()) changes[id] = overrides
                            if (isMyb) {
                                val sidecar = File(presetDir, "${name}_prev.png")
                                sidecar.delete()
                                val iconEntry = myPaintIconEntry(entriesByPath, path)
                                val iconBytes = if (iconEntry != null) {
                                    readZipEntryAtMost(zip, iconEntry, MYPAINT_ICON_MAX_BYTES)
                                } else {
                                    null
                                }
                                if (iconBytes != null && MyPaintOrderConf.isPng(iconBytes)) {
                                    try {
                                        sidecar.writeBytes(iconBytes)
                                        BrushDiagnostics.log("import_icon", "name" to name, "bytes" to iconBytes.size)
                                    } catch (t: Throwable) {
                                        BrushDiagnostics.log(
                                            "import_icon_failed",
                                            "name" to name,
                                            "err" to t.javaClass.simpleName,
                                        )
                                    }
                                }
                            }
                            imported += Imported(
                                name, ext, id, wantedName, fileName, tag, settings?.optJSONObject("input")?.toString(),
                            )
                            BrushDiagnostics.log(
                                "import", "name" to name, "wanted" to wantedName, "pack" to fileName, "id" to id,
                                "renamed" to (name != wantedName), "rawKeys" to raw.size,
                            )
                        }
                    }
                }
            }
        } finally {
            // Keep successfully written presets consistent even if a later ZIP entry fails.
            BrushOverrideStore.replaceAll(changes)
            BrushIdentity.registerAll(entries)
            EffectivePresetBuilder.finishBatch()
            for ((_, f) in nestedFiles) {
                f.delete()
            }
        }

        skipped.forEach { BrushDiagnostics.log("import_entry_skipped", "pack" to fileName, "entry" to it) }
        return Result(imported, renames)
    }

    fun importArchive(fileName: String, bytes: ByteArray, presetDir: File, brushDir: File, patternDir: File): Result {
        val temp = File.createTempFile("reverie_import_", ".tmp")
        return try {
            temp.writeBytes(bytes)
            importArchive(temp, fileName, presetDir, brushDir, patternDir)
        } finally {
            temp.delete()
        }
    }

    const val PROVENANCE_ABR = "abr"

    /**
     * ABR 转换结果入库（W-09）：快照 = 转换后的 kpp 字节；source.json 记 abrParams（AbrParser 原始结构）与
     * 转换器版本。覆盖为空，所以重置后字节 == 导入时。[name] 由调用方保证唯一。
     * [blendPolicy] 持久化导入时的混合模式策略（AbrBlendModes.Policy.name，Round3-B）：
     * 版本漂移刷新按它回放，缺省/缺键时按 COMPAT_SAFE。
     */
    fun importAbr(
        name: String,
        kppBytes: ByteArray,
        abrParams: JSONObject,
        converterVersion: Int,
        pack: String,
        presetDir: File,
        appBaseline: JSONObject = JSONObject(),
        blendPolicy: String = "",
    ): String {
        val invalid = name.isBlank() || name.any { it == '/' || it == '\\' || it.isISOControl() }
        if (BrushStoreBootstrap.readOnly || invalid) {
            throw IOException("Invalid ABR destination")
        }
        val xml = KppHelper.readPresetXml(kppBytes, stripEmbeddedResources = true)
        if (xml == null || KppXml.paintOpId(xml).isNullOrBlank()) throw IOException("Invalid ABR preset")
        val id = BrushIdentity.newImportedId()
        val source = JSONObject().put("provenance", PROVENANCE_ABR).put("pack", pack).put("file", "$name.kpp")
            .put("md5", BrushDiagnostics.md5(kppBytes))
            .put("abrConverterVersion", converterVersion).put("abrParams", abrParams)
            .put("appBaseline", appBaseline)
        if (blendPolicy.isNotBlank()) source.put("abrBlendPolicy", blendPolicy)
        val entry = BrushIdentity.Entry(id, name, "kpp", BrushIdentity.Kind.IMPORTED, pack)
        val target = EffectivePresetBuilder.targetFile(presetDir, entry)
        val pending = File(presetDir, "${target.name}.tmp")
        presetDir.mkdirs()
        // Reserve a new target before materializing. Never roll back a pre-existing file or snapshot.
        if (pending.exists() || PresetSnapshotStore.importedDir(id).exists() || !target.createNewFile()) {
            throw IOException("ABR destination already exists")
        }
        try {
            PresetSnapshotStore.putImported(id, "kpp", kppBytes, source)
            val result = EffectivePresetBuilder.materializeEntry(entry, presetDir, BrushOverrideStore.Overrides())
            if (result == null || target.length() == 0L || !BrushIdentity.registerIfFree(entry)) {
                throw IOException("Could not install ABR preset")
            }
        } catch (t: Throwable) {
            pending.delete()
            target.delete()
            PresetSnapshotStore.removeImported(id)
            throw t
        }
        BrushDiagnostics.log("import_abr", "name" to name, "id" to id, "pack" to pack, "converter" to converterVersion)
        return id
    }

    /**
     * App 自己落盘的新 kpp（新建 / ABR 转换 / 图片笔尖）纳入 v2：当前文件即快照（provenance=[provenance]）。
     * 已有 identity 或非 kpp 时不做事；返回 id。
     */
    fun adoptFile(name: String, presetDir: File, provenance: String, pack: String = "", ext: String? = null): String? {
        val known = BrushIdentity.entryForName(name)
        // 已登记且有快照：什么都不做。已登记的导入笔却没有快照（跨设备备份恢复只带了 identity 与预设文件）：
        // 沿用原 id 补一份快照，常用/分组才继续指着这支笔，且它之后可编辑、可重置
        if (known != null && (known.kind != BrushIdentity.Kind.IMPORTED || PresetSnapshotStore.has(known.id))) return known.id
        val f = if (ext != null) File(presetDir, "$name.$ext")
        else PRESET_EXTS.map { File(presetDir, "$name.$it") }.firstOrNull { it.isFile } ?: return null
        if (!f.isFile) return known?.id
        val fext = f.extension.lowercase()
        val bytes = f.readBytes()
        if (!isReadablePreset(fext, bytes)) return known?.id
        val id = known?.id ?: BrushIdentity.newImportedId()
        PresetSnapshotStore.putImported(
            id, fext, bytes,
            JSONObject().put("provenance", provenance).put("pack", pack).put("file", f.name).put("md5", BrushDiagnostics.md5(bytes)),
        )
        BrushIdentity.register(BrushIdentity.Entry(id, name, fext, BrushIdentity.Kind.IMPORTED, known?.pack?.ifEmpty { pack } ?: pack))
        BrushDiagnostics.log("adopt", "name" to name, "id" to id, "provenance" to provenance, "ext" to fext)
        return id
    }

    /** 库里管理的预设扩展名：kpp（Krita）与 myb（MyPaint，引擎内转换） */
    val PRESET_EXTS = listOf("kpp", "myb")

    /** kpp 要能读出 preset XML；myb 要是 JSON 对象；其他扩展名不收 */
    fun isReadablePreset(ext: String, bytes: ByteArray): Boolean = when (ext.lowercase()) {
        "kpp" -> KppHelper.readPresetXml(bytes, stripEmbeddedResources = true) != null
        "myb" -> runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.isSuccess
        else -> false
    }

    const val DEFAULT_BUILTIN_BASE_NAME = "b)_Basic-5_Size_Opacity"

    /**
     * 新建笔刷的基底：给定 id 是有快照的 kpp 就用它（.myb 不能当 kpp 基底），否则退回默认内置基底；都没有返回 null。
     * 只认 id——磁盘文件 → id 的对应在启动 reconcile（[BrushStoreBootstrap]）里做一次，不在这里按名字再查。
     */
    fun resolveBaseId(baseId: String?): String? {
        if (!baseId.isNullOrEmpty() && BrushIdentity.entry(baseId)?.ext.equals("kpp", ignoreCase = true) && PresetSnapshotStore.has(baseId)) return baseId
        val fallback = BrushIdentity.builtinId(DEFAULT_BUILTIN_BASE_NAME)
        if (PresetSnapshotStore.has(fallback)) {
            BrushDiagnostics.log("base_fallback", "wanted" to (baseId ?: ""), "used" to fallback)
            return fallback
        }
        return null
    }

    private fun JSONObject.rememberStamp(settings: JSONObject, bytes: ByteArray, xml: String) {
        if (bytes.size > PortableStampRecord.MAX_PRESET_BYTES) return
        val stamp = PortableStampRecord.decode(settings.optJSONObject("stamp")) ?: return
        if (KppHelper.mainTipFilename(xml) != stamp.tip || PortableStampRecord.hash(bytes) != stamp.presetDigest) return
        put("stamp", stamp.toJson())
    }

    private fun JSONObject.inheritAppBaseline(id: String) {
        val source = PresetSnapshotStore.source(id) ?: return
        source.optJSONObject("appBaseline")?.let { put("appBaseline", it) }
        source.optJSONObject("stamp")?.let { put("stamp", it) }
        // A native brush can deliberately disable pressure even if its KPP contains pressure sensors.
        if (source.optBoolean("reverieBrush")) put("reverieBrush", true)
    }

    /** 复制：新快照 = 源快照，覆盖 = 源覆盖的拷贝；返回新 id */
    fun duplicate(srcId: String, newName: String, presetDir: File, author: String? = null): String? {
        if (BrushStoreBootstrap.readOnly) return null
        val src = BrushIdentity.entry(srcId) ?: return null
        val snap = PresetSnapshotStore.read(srcId) ?: return null
        val id = BrushIdentity.newImportedId()
        PresetSnapshotStore.putImported(
            id, src.ext, snap,
            JSONObject().put("provenance", "duplicate").put("from", srcId).put("pack", src.pack).put("md5", BrushDiagnostics.md5(snap))
                .also { j ->
                    j.inheritAppBaseline(srcId)
                },
        )
        BrushIdentity.register(BrushIdentity.Entry(id, newName, src.ext, BrushIdentity.Kind.IMPORTED, src.pack))
        BrushOverrideStore.copy(srcId, id)
        if (author != null) {
            val cur = BrushOverrideStore.get(id)
            val updated = cur.controls + mapOf(
                ControlId.AUTHOR.key to author,
                ControlId.AUTHOR_LOCKED.key to false,
            )
            BrushOverrideStore.replace(id, cur.copy(controls = updated))
        }
        BrushThumbStore.copy(srcId, id)
        EffectivePresetBuilder.materialize(id, presetDir)
        BrushDiagnostics.log("duplicate", "from" to srcId, "id" to id, "name" to newName)
        return id
    }

    /**
     * 新建预设（从基准预设派生）：
     * 1. 读 baseId 的 snapshot 与 entry，ext 不是 kpp 时返回 null。
     * 2. 新 snapshot 字节：若指定 tipAsset 或 paintOpId，改写进 snapshot（本体属性，reset 不清）；
     * 3. 注册新 imported identity 与快照；
     * 4. 设置 AUTHOR / AUTHOR_LOCKED 元数据 controls；
     * 5. materialize 并返回新 id。
     */
    fun create(
        baseId: String,
        newName: String,
        presetDir: File,
        tipAsset: String = "",
        paintOpId: String = "",
        author: String = "ReveriePaint",
        authorLocked: Boolean = false,
        /** 笔尖文件自带间距（gbr/gih 头）；null = 沿用基底预设 */
        spacing: Double? = null,
    ): String? {
        if (BrushStoreBootstrap.readOnly) return null
        val src = BrushIdentity.entry(baseId) ?: return null
        if (!src.ext.equals("kpp", ignoreCase = true)) return null
        val snap = PresetSnapshotStore.read(baseId) ?: return null

        var bytes = snap
        val controls = mutableMapOf<ControlId, Any>()
        if (spacing != null) controls[ControlId.SPACING] = spacing
        if (tipAsset.isNotEmpty()) {
            controls[ControlId.TIP_ASSET] = tipAsset
        }
        if (paintOpId.isNotEmpty() && paintOpId != "defaultpaintop") {
            controls[ControlId.PAINTOP_ID] = paintOpId
        }
        if (controls.isNotEmpty()) {
            val xml = KppHelper.readPresetXml(snap, stripEmbeddedResources = false) ?: return null
            val strippedXml = KppHelper.readPresetXml(snap, stripEmbeddedResources = true) ?: xml
            val base = PresetPropertyMap.readParams(strippedXml)
            val eff = PresetPropertyMap.applyToParams(base, controls)
            val x = PresetPropertyMap.applyToXml(xml, controls, eff)
            bytes = if (x == xml) snap else KppHelper.replacePresetXml(snap, x)
        }

        val id = BrushIdentity.newImportedId()
        val md5 = BrushDiagnostics.md5(bytes)
        val sourceJson = JSONObject()
            .put("provenance", "create")
            .put("from", baseId)
            .put("pack", src.pack)
            .put("md5", md5)
            .also { j ->
                j.inheritAppBaseline(baseId)
            }
        PresetSnapshotStore.putImported(id, "kpp", bytes, sourceJson)
        BrushIdentity.register(BrushIdentity.Entry(id, newName, "kpp", BrushIdentity.Kind.IMPORTED, src.pack))
        BrushOverrideStore.replace(
            id,
            BrushOverrideStore.Overrides(
                controls = mapOf(
                    ControlId.AUTHOR.key to author,
                    ControlId.AUTHOR_LOCKED.key to authorLocked,
                ),
            ),
        )
        EffectivePresetBuilder.materialize(id, presetDir)
        BrushDiagnostics.log("create", "from" to baseId, "id" to id, "name" to newName)
        return id
    }

    /**
     * 删除一个导入/复制的预设：磁盘上的有效文件（kpp 或 myb）与 `_prev.png` 旧缩略图、identity、快照、覆盖、缩略图一起删。
     * 返回被删预设的 id；没有 identity 的 id、内置预设都返回 null 且什么也不删（启动 reconcile 保证磁盘上的预设都有 identity）。
     */
    fun delete(id: String, presetDir: File): String? = BrushEditSession.locked {
        if (BrushStoreBootstrap.readOnly) return@locked null
        val e = BrushIdentity.entry(id) ?: return@locked null
        if (e.kind == BrushIdentity.Kind.BUILTIN) return@locked null
        val preset = EffectivePresetBuilder.targetFile(presetDir, e)
        val preview = File(presetDir, "${e.name}_prev.png")
        try {
            // Keep the identity, snapshot and overrides if the active file cannot be removed.
            if (!preset.isFile || !preset.delete()) return@locked null
            if (preview.isFile && !preview.delete()) {
                BrushDiagnostics.log("delete_preview_failed", "id" to id)
            }
            forget(id)
            id
        } catch (e: Exception) {
            BrushDiagnostics.log("delete_failed", "id" to id, "error" to e.toString())
            null
        }
    }

    /**
     * 重命名：只改 identity 的显示名，有效文件按新名重写后删旧文件。新名撞已有预设（任意扩展名）时返回 false。
     */
    fun rename(id: String, newName: String, presetDir: File): Boolean {
        if (BrushStoreBootstrap.readOnly) return false
        val e = BrushIdentity.entry(id) ?: return false
        val oldName = e.name
        if (takenNames(presetDir).any { it.equals(newName, ignoreCase = true) }) return false
        val oldFile = EffectivePresetBuilder.targetFile(presetDir, e)
        if (!BrushIdentity.rename(e.id, newName)) return false
        if (EffectivePresetBuilder.materialize(e.id, presetDir) == null) {
            BrushIdentity.rename(e.id, oldName)
            return false
        }
        oldFile.delete()
        File(presetDir, "${oldName}_prev.png").delete()
        return true
    }

    fun forget(id: String) {
        val e = BrushIdentity.entry(id) ?: return
        if (e.kind != BrushIdentity.Kind.IMPORTED) return
        BrushOverrideStore.clear(e.id)
        BrushThumbStore.delete(e.id)
        com.reverie.paint.core.BrushThumbCache.invalidate(e.id)
        BrushIdentity.remove(e.id)
        PresetSnapshotStore.removeImported(e.id)
        BrushDiagnostics.log("forget", "name" to e.name, "id" to e.id)
    }

    // ------------------------------------------------------------------ 插件批量导入（只增不改既有语义）

    /** 插件导入的来源标记（与 import / abr / create 区分，只用于溯源与诊断） */
    const val PROVENANCE_PLUGIN = "plugin"

    /** 插件给的预设名上限（超长直接拒绝，不静默截断——截断后撞名规则会给出一个插件认不出的名字） */
    private const val PLUGIN_NAME_MAX = 96

    /**
     * 插件批量导入的单条预设。
     *
     * 资源**只能**经 [ResourceStore.Ref] 绑定（由 `brush.resource.register` 内容寻址产生），
     * 这里没有任何接受“笔尖文件名 / 纹理名”字符串的字段：插件传字符串当笔尖名的路径不存在。
     */
    data class PluginIncoming(
        val wantedName: String,
        val ext: String,
        val bytes: ByteArray,
        val pack: String,
        val tipRefs: List<ResourceStore.Ref> = emptyList(),
        val patternRefs: List<ResourceStore.Ref> = emptyList(),
    )

    /** 单条结果：[id] 非空 = 已入库；[reason] 非空 = 该条**整体回滚**，不留半提交状态 */
    data class PluginOutcome(
        val index: Int,
        val id: String?,
        val name: String?,
        val renamed: Boolean,
        val reason: String?,
    )

    /**
     * 插件批量导入入口（不依赖 baseId，与既有 [commit] / [importFile] / [importAbr] 并列）。
     *
     * - 整批共用**一次** [takenNames]（一次 identity 扫描 + 一次目录列举）与同一份撞名集合，
     *   调用方在整批结束后**只重载一次**预设表（既有单条入口每条 reload 一次，N 支笔是 O(N²)）。
     * - 覆盖防护完全沿用既有那套：[takenNames] + [BrushIdentity.uniqueDisplayName]（撞名加包名与序号，
     *   从不覆盖已有文件 / 内置预设）。
     * - 每条三段式：纯校验（不写任何东西）→ 提交（快照 + identity + rawKeys + materialize）
     *   → **materialize 后回读复核**；复核不过的条目整体回滚（删有效文件 / identity / 快照 / 覆盖 / 缩略图），
     *   只把该条记进 [PluginOutcome.reason]，不影响同批其它条目。
     */
    fun commitPluginBatch(
        items: List<PluginIncoming>,
        presetDir: File,
        store: ResourceStore,
    ): List<PluginOutcome> {
        if (BrushStoreBootstrap.readOnly) {
            return items.mapIndexed { i, _ -> PluginOutcome(i, null, null, false, "brush store is read-only") }
        }
        presetDir.mkdirs()
        val taken = takenNames(presetDir)
        return items.mapIndexed { index, item -> commitPluginItem(index, item, presetDir, store, taken) }
    }

    private fun commitPluginItem(
        index: Int,
        item: PluginIncoming,
        presetDir: File,
        store: ResourceStore,
        taken: MutableSet<String>,
    ): PluginOutcome {
        // ---- 阶段 1：纯校验，任何一项不过都不写盘
        val problem = validatePluginItem(item, store)
        if (problem != null) {
            BrushDiagnostics.log(
                "plugin_import_rejected",
                "index" to index,
                "name" to item.wantedName,
                "reason" to problem,
            )
            return PluginOutcome(index, null, null, false, problem)
        }

        val ext = item.ext.lowercase()
        val isKpp = ext == "kpp"
        val xml = if (isKpp) KppHelper.readPresetXml(item.bytes, stripEmbeddedResources = true) else null
        val renames = if (isKpp) installPluginEmbedded(item.bytes, presetDir, item.pack) else emptyMap()
        val raw = if (xml != null) pluginRawKeys(item, xml, renames) else emptyMap()
        val name = BrushIdentity.uniqueDisplayName(item.wantedName, item.pack, taken)
        val id = BrushIdentity.newImportedId()

        // ---- 阶段 2：提交
        return try {
            val snapshotBytes = if (isKpp) KppHelper.stripKpp(item.bytes) else item.bytes
            PresetSnapshotStore.putImported(
                id,
                ext,
                snapshotBytes,
                JSONObject()
                    .put("provenance", PROVENANCE_PLUGIN)
                    .put("pack", item.pack)
                    .put("file", "${item.wantedName}.$ext")
                    .put("md5", BrushDiagnostics.md5(snapshotBytes)),
            )
            BrushIdentity.register(BrushIdentity.Entry(id, name, ext, BrushIdentity.Kind.IMPORTED, item.pack))
            if (raw.isNotEmpty()) BrushOverrideStore.replace(id, BrushOverrideStore.Overrides(rawKeys = raw))
            val res = EffectivePresetBuilder.materialize(id, presetDir, store)
                ?: return rollbackPluginItem(index, id, name, ext, presetDir, "preset could not be materialized")
            // ---- 阶段 3：materialize 后回读复核（畸形 kpp 引擎不报错，只会静默退化成 1px 废笔）
            val effective = runCatching { if (res.file.isFile) res.file.readBytes() else null }.getOrNull()
                ?: return rollbackPluginItem(index, id, name, ext, presetDir, "materialized preset file is missing")
            val verify = verifyPluginEffective(ext, effective, store)
            if (verify != null) return rollbackPluginItem(index, id, name, ext, presetDir, verify)
            taken += name
            BrushDiagnostics.log(
                "plugin_import",
                "index" to index,
                "id" to id,
                "name" to name,
                "wanted" to item.wantedName,
                "renamed" to (name != item.wantedName),
                "rawKeys" to raw.size,
            )
            PluginOutcome(index, id, name, name != item.wantedName, null)
        } catch (t: Throwable) {
            rollbackPluginItem(index, id, name, ext, presetDir, "import failed: ${t.javaClass.simpleName}")
        }
    }

    /** 单条整体回滚：有效文件 / 旧缩略图 / 覆盖 / 缩略图 / identity / 快照一并清掉（不留半提交状态） */
    private fun rollbackPluginItem(
        index: Int,
        id: String,
        name: String,
        ext: String,
        presetDir: File,
        reason: String,
    ): PluginOutcome {
        runCatching {
            File(presetDir, "$name.$ext").delete()
            File(presetDir, "${name}_prev.png").delete()
            BrushOverrideStore.clear(id)
            BrushThumbStore.delete(id)
            BrushIdentity.remove(id)
            PresetSnapshotStore.removeImported(id)
        }.onFailure {
            BrushDiagnostics.log("plugin_import_rollback_failed", "id" to id, "err" to it.javaClass.simpleName)
        }
        BrushDiagnostics.log("plugin_import_failed", "index" to index, "name" to name, "reason" to reason)
        return PluginOutcome(index, null, null, false, reason)
    }

    /** 纯校验：名字 / 扩展名 / 可读性 / paintopid / 资源 ref 是否仍在内容寻址索引里且文件在盘 */
    private fun validatePluginItem(item: PluginIncoming, store: ResourceStore): String? {
        val name = item.wantedName
        if (name.isBlank()) return "name required"
        if (name.length > PLUGIN_NAME_MAX) return "name too long (max $PLUGIN_NAME_MAX)"
        if (name.any { it == '/' || it == '\\' || it.code < 0x20 || it.code == 0x7f }) {
            return "name contains illegal characters"
        }
        if (!PRESET_EXTS.any { it.equals(item.ext, ignoreCase = true) }) {
            return "unsupported ext: ${item.ext} (kpp / myb only)"
        }
        if (item.bytes.isEmpty()) return "preset bytes are empty"
        // 宿主侧唯一的畸形门：kpp 必须能读出 preset 文本块、myb 必须是 JSON
        if (!isReadablePreset(item.ext, item.bytes)) {
            return "preset bytes are not readable (kpp needs a preset text chunk, myb must be JSON)"
        }
        if (!item.ext.equals("kpp", ignoreCase = true)) {
            return if (item.tipRefs.isEmpty() && item.patternRefs.isEmpty()) {
                null
            } else {
                "myb presets cannot bind resources"
            }
        }
        val xml = KppHelper.readPresetXml(item.bytes, stripEmbeddedResources = true)
            ?: return "preset has no preset text chunk"
        // paintopid 缺失 → KisPaintOpPreset::load 查不到工厂直接 setValid(false)，导入成功但笔是废的
        if (KppXml.paintOpId(xml).isNullOrBlank()) return "preset has no paintopid"
        if (item.tipRefs.size > 2) return "at most two tip refs (main brush + masking brush)"
        if (item.patternRefs.size > 1) return "at most one pattern ref"
        if (item.tipRefs.size == 2 && KppXml.get(xml, KppXml.MASK_BRUSH_DEF) == null) {
            return "second tip ref needs a masking brush in the preset"
        }
        for (ref in item.tipRefs) pluginRefProblem(ref, ResourceStore.Kind.TIP, store)?.let { return it }
        for (ref in item.patternRefs) pluginRefProblem(ref, ResourceStore.Kind.PATTERN, store)?.let { return it }
        return null
    }

    /** ref 必须是内容寻址索引里**当前**那条，且磁盘文件在；插件伪造的任意文件名在这里一律被拒 */
    private fun pluginRefProblem(ref: ResourceStore.Ref, kind: ResourceStore.Kind, store: ResourceStore): String? {
        if (ref.kind != kind) return "resource kind mismatch (expected ${kind.dirName})"
        val live = store.resolve(ref.md5, kind) ?: return "resource is not registered: ${ref.md5}"
        if (live.file != ref.file) return "resource was renamed on disk: ${ref.md5}"
        val f = store.fileFor(live)
        if (!f.isFile || f.length() <= 0L) return "resource file is missing: ${live.file}"
        return null
    }

    /** kpp 内嵌 `<resources>` 走既有 [installResources]（内容寻址 + 撞名改名），失败只记日志不炸整条 */
    private fun installPluginEmbedded(bytes: ByteArray, presetDir: File, pack: String): Map<String, String> {
        val embedded = runCatching { parseEmbeddedResources(bytes) }
            .getOrElse {
                BrushDiagnostics.log("plugin_import_embedded_parse_failed", "err" to it.javaClass.simpleName)
                emptyList()
            }
        if (embedded.isEmpty()) return emptyMap()
        val filesDir = presetDir.parentFile ?: presetDir
        return runCatching {
            installResources(embedded, ResourceDirs.tips(filesDir), ResourceDirs.patterns(filesDir), pack)
        }.getOrElse {
            BrushDiagnostics.log("plugin_import_embedded_install_failed", "err" to it.javaClass.simpleName)
            emptyMap()
        }
    }

    /** rawKeys：内嵌资源改名（既有 [rewriteRefs]）+ 显式 ref 绑定（后写，插件明确绑定的资源优先） */
    private fun pluginRawKeys(
        item: PluginIncoming,
        xml: String,
        renames: Map<String, String>,
    ): Map<String, String> {
        val raw = LinkedHashMap<String, String>()
        if (renames.isNotEmpty()) raw.putAll(rewriteRefs(xml, renames))
        if (item.tipRefs.isEmpty() && item.patternRefs.isEmpty()) return raw
        val eff = PresetPropertyMap.readParams(xml)
        item.tipRefs.firstOrNull()?.let { raw.putAll(pluginTipRawKeys(xml, it, eff)) }
        item.tipRefs.getOrNull(1)?.let { raw.putAll(pluginMaskTipRawKeys(xml, it)) }
        item.patternRefs.firstOrNull()?.let { ref ->
            val bound = PresetPropertyMap.writeTexturePattern(xml, ref)
            for ((k, v) in PresetPropertyMap.patternRefKeys(ref)) {
                if (KppXml.get(bound, k) != null) raw[k] = v
            }
        }
        return raw
    }

    /**
     * 主笔尖绑定到已登记 ref：文件名**与 md5sum 一起写**（Krita `KisPredefinedBrushFactory` 用
     * `bestMatch(md5sum, filename)` 找资源，只写 filename 会退化成 1px 默认笔尖）。
     * 原定义已是文件笔尖时只改 filename/md5sum（其余属性逐字保留）；原定义是自动笔尖时走既有
     * [PresetPropertyMap.writeTipAsset]（它负责 type/scale/width/height/spacing），再补 md5sum。
     */
    private fun pluginTipRawKeys(xml: String, ref: ResourceStore.Ref, eff: BrushParams): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val old = KppXml.brushAttr(xml, "filename").orEmpty()
        val oldBare = old.substringAfterLast('/').substringAfterLast('\\')
        val type = KppXml.brushAttr(xml, "type")
        val bound = if (KppXml.mainBrushDef(xml) != null && !type.isNullOrBlank() && type != "auto_brush") {
            var x = KppXml.setBrushAttr(xml, "filename", ref.file)
            x = KppXml.setBrushAttr(x, "md5sum", ref.md5)
            val req = KppXml.get(x, "requiredBrushFile")
            if (req != null && (req == old || (oldBare.isNotEmpty() && req == oldBare))) {
                x = KppXml.set(x, "requiredBrushFile", ref.file)
            }
            val list = KppXml.get(x, "requiredBrushFilesList")
            if (list != null) {
                var next = replaceListToken(list, old, ref.file) ?: list
                if (oldBare.isNotEmpty() && oldBare != old) {
                    next = replaceListToken(next, oldBare, ref.file) ?: next
                }
                if (next != list) x = KppXml.set(x, "requiredBrushFilesList", next)
            }
            x
        } else {
            var x = PresetPropertyMap.writeTipAsset(xml, ref.file, eff)
            x = KppXml.setBrushAttr(x, "md5sum", ref.md5)
            x
        }
        KppXml.mainBrushDef(bound)?.let { out[KppXml.BRUSH_DEF] = it }
        KppXml.get(bound, "requiredBrushFile")?.let { out["requiredBrushFile"] = it }
        KppXml.get(bound, "requiredBrushFilesList")?.let { out["requiredBrushFilesList"] = it }
        return out
    }

    /** 副（遮罩）笔尖绑定：只改 Brush 元素的 filename + md5sum */
    private fun pluginMaskTipRawKeys(xml: String, ref: ResourceStore.Ref): Map<String, String> {
        val def = KppXml.get(xml, KppXml.MASK_BRUSH_DEF) ?: return emptyMap()
        var d = KppXml.setTagAttr(def, "Brush", "filename", ref.file)
        d = KppXml.setTagAttr(d, "Brush", "md5sum", ref.md5)
        return mapOf(KppXml.MASK_BRUSH_DEF to d)
    }

    /** 逗号/分号分隔列表里把整项等于 [old] 的那一项换成 [newName]（分隔符与空白保留）；没有命中返回 null */
    private fun replaceListToken(list: String, old: String, newName: String): String? {
        if (old.isBlank()) return null
        var hit = false
        val out = StringBuilder(list.length + newName.length)
        var i = 0
        while (i < list.length) {
            val start = i
            while (i < list.length && list[i] != ',' && list[i] != ';') i++
            val token = list.substring(start, i)
            if (token.trim() == old) {
                hit = true
                val lead = token.takeWhile { it.isWhitespace() }
                val trail = token.takeLastWhile { it.isWhitespace() }.let { if (it.length == token.length) "" else it }
                out.append(lead).append(newName).append(trail)
            } else {
                out.append(token)
            }
            if (i < list.length) {
                out.append(list[i])
                i++
            }
        }
        return if (hit) out.toString() else null
    }

    /**
     * materialize 之后的回读复核：有效文件必须仍然可读，且**引用的笔尖 / 纹理真的在盘上**
     * （引擎 `loadBrushPresetsFromDir` 只按文件名枚举、不看内容，缺资源不报错只会静默退化成 1px 废笔）。
     */
    private fun verifyPluginEffective(ext: String, bytes: ByteArray, store: ResourceStore): String? {
        if (bytes.isEmpty()) return "materialized preset is empty"
        if (!isReadablePreset(ext, bytes)) return "materialized preset is unreadable"
        if (!ext.equals("kpp", ignoreCase = true)) return null
        val xml = KppHelper.readPresetXml(bytes, stripEmbeddedResources = true)
            ?: return "materialized preset has no preset text chunk"
        if (KppXml.paintOpId(xml).isNullOrBlank()) return "materialized preset has no paintopid"
        val type = KppXml.brushAttr(xml, "type")
        if (KppXml.mainBrushDef(xml) != null && !type.isNullOrBlank() && type != "auto_brush") {
            val fn = KppXml.brushAttr(xml, "filename")
            if (fn.isNullOrBlank()) return "brush tip filename is missing"
            pluginTipProblem(fn, KppXml.brushAttr(xml, "md5sum"), store)?.let { return it }
        }
        val maskDef = KppXml.get(xml, KppXml.MASK_BRUSH_DEF)
        if (maskDef != null) {
            val maskType = KppXml.tagAttr(maskDef, "Brush", "type")
            if (!maskType.isNullOrBlank() && maskType != "auto_brush") {
                val fn = KppXml.tagAttr(maskDef, "Brush", "filename")
                if (fn.isNullOrBlank()) return "masking brush tip filename is missing"
                pluginTipProblem(fn, KppXml.tagAttr(maskDef, "Brush", "md5sum"), store)?.let { return it }
            }
        }
        val pattern = KppXml.get(xml, "Texture/Pattern/PatternFileName")
        if (!pattern.isNullOrBlank()) {
            pluginPatternProblem(pattern, KppXml.get(xml, "Texture/Pattern/PatternMD5Sum"), store)?.let { return it }
        }
        return null
    }

    private fun pluginTipProblem(filename: String, md5: String?, store: ResourceStore): String? {
        val bare = filename.substringAfterLast('/').substringAfterLast('\\').trim()
        if (bare.isEmpty()) return "brush tip filename is invalid"
        if (File(store.dirFor(ResourceStore.Kind.TIP), bare).isFile) {
            val ref = store.resolveByName(bare, ResourceStore.Kind.TIP)
            if (ref != null && !md5.isNullOrBlank() && !ref.md5.equals(md5, ignoreCase = true)) {
                return "brush tip md5 does not match the registered resource: $bare"
            }
            return null
        }
        if (!md5.isNullOrBlank()) {
            val ref = store.resolve(md5, ResourceStore.Kind.TIP)
            if (ref != null && store.fileFor(ref).isFile) return null
        }
        return "brush tip file not found: $bare"
    }

    private fun pluginPatternProblem(filename: String, md5: String?, store: ResourceStore): String? {
        val bare = filename.substringAfterLast('/').substringAfterLast('\\').trim()
        if (bare.isEmpty()) return "texture pattern filename is invalid"
        if (File(store.dirFor(ResourceStore.Kind.PATTERN), bare).isFile) return null
        if (!md5.isNullOrBlank()) {
            val ref = store.resolve(md5, ResourceStore.Kind.PATTERN)
            if (ref != null && store.fileFor(ref).isFile) return null
        }
        return "texture pattern file not found: $bare"
    }
}
