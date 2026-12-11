/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginFilterCatalogTest.kt - 插件可见内置滤镜目录的一致性单测
 *
 * 目录的 slot 语义以引擎 p 槽为准 (ReverieCoreFilterKernels.cpp 的 reverieApplyScalarKernel,
 * 也就是 ui/painting/layers/LayerFilterPreview.kt 的 adjustParamsOf 喂给引擎的那套 p1..p4),
 * **不是** UI 滑块序。单测不能 import UI, 因此在下面内联一份 p 槽期望映射, 引擎内核或
 * adjustParamsOf 变更时必须同步本表与 PluginFilterCatalog.kt。
 */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginFilterCatalogTest {

    /**
     * adjustParamsOf 逐 id 下发的 p 槽语义 (按 p1..p4 顺序写 key);
     * 缺席的 id = adjustParamsOf 返回 null 的 LUT 型 (13 曲线 / 30 渐变映射)。
     */
    private val expectedPSlots: Map<Int, List<String>> = mapOf(
        0 to listOf("hue", "saturation", "value", "contrast"),
        1 to listOf("cyanRed", "magentaGreen", "yellowBlue"),
        2 to listOf("radius"),
        3 to listOf("angle", "distance"),
        4 to listOf("strength"),
        5 to listOf("blockSize"),
        6 to listOf("amount"),
        7 to listOf("threshold", "invertLineColor"),
        8 to listOf("strength", "mode"),
        9 to listOf("depth", "angle", "preserveColor"),
        10 to listOf("amount"),
        11 to listOf("offset"),
        12 to listOf("amount"),
        14 to listOf("inBlack", "inWhite", "gamma"),
        15 to listOf("temperature", "tint"),
        16 to listOf("threshold"),
        17 to listOf("levels"),
        18 to listOf("threshold", "radius", "intensity"),
        19 to listOf("angle", "distance", "radius", "opacity"),
        20 to listOf("invert"),
        21 to listOf("radius"),
        22 to listOf("amount", "centerX", "centerY"),
        23 to listOf("dotSize"),
        24 to listOf("exposure", "gamma"),
        25 to listOf("strength", "radius", "hueMode"),
        26 to listOf("radius"),
        27 to listOf("shadowBoost", "highlightReduce"),
        28 to listOf("vibrance"),
        29 to listOf("targetColor", "tolerance", "smoothness"),
        31 to listOf("amplitude", "frequency"),
        32 to listOf("angle", "radius"),
        33 to listOf("radius", "threshold"),
        34 to listOf("spacing", "intensity"),
        35 to listOf("hue", "saturation", "lightness", "contrast"),
    )

    /** adjustParamsOf 返回 null (走专用 LUT 通道) 的 id */
    private val lutOnlyIds = setOf(13, 30)

    private val knownCategories = setOf("color", "blur", "enhance", "artistic", "map", "distort")

    private fun metaOf(id: Int): PluginFilterMeta =
        PLUGIN_FILTER_CATALOG.firstOrNull { it.id == id }
            ?: error("目录缺 filter $id")

    @Test
    fun `catalog covers every registered filter id`() {
        // C++ registerReverieRegistryFilters 注册 reverie-f0..35
        val ids = PLUGIN_FILTER_CATALOG.map { it.id }.sorted()
        assertEquals((0..PLUGIN_FILTER_ID_MAX).toList(), ids)
    }

    @Test
    fun `every filter has a name and a known category`() {
        for (meta in PLUGIN_FILTER_CATALOG) {
            assertTrue("filter ${meta.id} 缺名称资源", meta.nameRes != 0)
            assertTrue("filter ${meta.id} 分类未知: ${meta.categoryId}", meta.categoryId in knownCategories)
        }
    }

    @Test
    fun `param slots are 0-based contiguous with sane ranges`() {
        for (meta in PLUGIN_FILTER_CATALOG) {
            val slots = meta.params.map { it.slot }
            assertEquals("filter ${meta.id} 参数槽位必须从 0 连续", (0 until meta.params.size).toList(), slots)
            val keys = meta.params.map { it.key }
            assertTrue("filter ${meta.id} 参数 key 为空", keys.none { it.isBlank() })
            assertEquals("filter ${meta.id} 参数 key 重复", keys.size, keys.toSet().size)
            for (p in meta.params) {
                assertTrue("filter ${meta.id} 槽 ${p.slot} 范围非法", p.min < p.max)
                assertTrue("filter ${meta.id} 槽 ${p.slot} 范围非有限", p.min.isFinite() && p.max.isFinite())
                // 引擎附加槽 (UI 滑块表里没有) 允许 nameRes = 0, 但必须给稳定 key 兜底显示
                assertTrue(
                    "filter ${meta.id} 槽 ${p.slot} 既无名称资源也无 key",
                    p.nameRes != 0 || p.key.isNotBlank(),
                )
            }
        }
    }

    @Test
    fun `filters without sliders either expose no params or require a LUT`() {
        for (meta in PLUGIN_FILTER_CATALOG) {
            if (!meta.hasSliders) {
                assertTrue(
                    "filter ${meta.id} 标为无滑块却带标量参数 (只有 LUT 型允许登记标量槽)",
                    meta.params.isEmpty() || meta.requiresLut,
                )
            }
            if (meta.hasSliders) {
                assertFalse("filter ${meta.id} 有滑块却要求 LUT", meta.requiresLut)
                assertTrue("filter ${meta.id} 有滑块却没有参数槽", meta.params.isNotEmpty())
            }
        }
    }

    @Test
    fun `only curves and gradient map require a LUT`() {
        val lutIds = PLUGIN_FILTER_CATALOG.filter { it.requiresLut }.map { it.id }.toSet()
        assertEquals("LUT 型 id 集合漂移", lutOnlyIds, lutIds)
        assertEquals("曲线 LUT 字节数", PLUGIN_CURVES_LUT_BYTES, metaOf(13).lutBytes)
        assertEquals("渐变映射 LUT 字节数", PLUGIN_GRADIENT_MAP_LUT_BYTES, metaOf(30).lutBytes)
        for (meta in PLUGIN_FILTER_CATALOG) {
            if (!meta.requiresLut) {
                assertEquals("filter ${meta.id} 非 LUT 型却声明 lutBytes", 0, meta.lutBytes)
            }
        }
        // 30 没有标量内核 (走 default 空操作), 绝不能让人以为带参数就能生效
        assertTrue("渐变映射不应登记标量槽", metaOf(30).params.isEmpty())
        // 13 的标量内核只是三点近似, 仍登记 4 个槽供 adjust.get 回读对照
        assertEquals(listOf("shadow", "midtone", "highlight", "channel"), metaOf(13).params.map { it.key })
    }

    @Test
    fun `catalog slots are aligned with the engine p slots fed by adjustParamsOf`() {
        for (id in 0..PLUGIN_FILTER_ID_MAX) {
            val meta = metaOf(id)
            val expected = expectedPSlots[id]
            if (expected == null) {
                assertTrue("filter $id 应为 LUT 型 (adjustParamsOf 返回 null)", id in lutOnlyIds)
                assertTrue("filter $id 缺 requiresLut 标记", meta.requiresLut)
                continue
            }
            assertFalse("filter $id 不应要求 LUT", meta.requiresLut)
            assertEquals(
                "filter $id 的 p 槽顺序/个数与 adjustParamsOf 不一致 (引擎 p1..p4 = 期望列表)",
                expected,
                meta.params.map { it.key },
            )
            // slot 就是引擎第几个 p, 必须等于下标
            assertEquals(expected.indices.toList(), meta.params.map { it.slot })
        }
    }

    @Test
    fun `previously drifted slots keep the engine order and kernel ranges`() {
        // 辉光: 引擎 p1=阈值 / p2=半径 / p3=强度 (旧目录按滑块序写成 强度/半径/阈值)
        assertEquals(listOf("threshold", "radius", "intensity"), metaOf(18).params.map { it.key })
        // 投影: 引擎 p1=角度 / p2=距离 / p3=半径 / p4=不透明度 (旧目录缺 p4 且顺序错)
        assertEquals(listOf("angle", "distance", "radius", "opacity"), metaOf(19).params.map { it.key })
        // 投影不透明度吃 0..1 比例, 单位不是百分数
        val shadowOpacity = metaOf(19).params[3]
        assertEquals(0f, shadowOpacity.min, 0f)
        assertEquals(1f, shadowOpacity.max, 0f)
        assertEquals("ratio", shadowOpacity.unit)
        // 颜色转透明度: 引擎 p1 是目标色 (旧目录从 p2 的容差起整体错一位)
        assertEquals(listOf("targetColor", "tolerance", "smoothness"), metaOf(29).params.map { it.key })
        assertEquals(16777215f, metaOf(29).params[0].max, 0f)

        // 值域以内核 qBound 为准 (UI 滑块上限更宽, 会被内核夹回)
        assertEquals(2f to 64f, metaOf(5).params[0].min to metaOf(5).params[0].max) // qBound(2, int(p1), 64)
        assertEquals(0.5f to 10f, metaOf(8).params[0].min to metaOf(8).params[0].max) // qBound(0.5, p1, 10)
        assertEquals(1f to 40f, metaOf(11).params[0].min to metaOf(11).params[0].max) // qBound(1, int(p1), 40)
        assertEquals(1f to 5f, metaOf(21).params[0].min to metaOf(21).params[0].max) // qBound(1, int(p1), 5)
        assertEquals(1f to 30f, metaOf(26).params[0].min to metaOf(26).params[0].max) // qBound(1, int(p1), 30)
        assertEquals(1f to 6f, metaOf(33).params[0].min to metaOf(33).params[0].max) // qBound(1, int(p1), 6)
        // 旋涡半径内核 qBound(10, p2, 500) (内核注释写 300, 以代码为准)
        assertEquals(10f to 500f, metaOf(32).params[1].min to metaOf(32).params[1].max)
        // 色阶 gamma 内核注释 0.1..5.0 (UI 滑块 3.0)
        assertEquals(0.1f to 5f, metaOf(14).params[2].min to metaOf(14).params[2].max)
    }

    // ---------------------------------------------------------------- 源码扫描闸门 (防目录漂移)

    private val filterPreviewRel = "com/reverie/paint/ui/painting/layers/LayerFilterPreview.kt"

    /** adjustParamsOf 单个分支: 分支 id + AdjustParams 的 type 参数 + p1..p4 的原始表达式 */
    private data class AdjustBranch(val id: Int, val typeArg: Int, val pArgs: List<String>, val line: Int)

    /** 定位源码根目录; 找不到必须 fail 并打印尝试过的路径 (不允许静默跳过) */
    private fun filterPreviewRoot(): File {
        val candidates = LinkedHashSet<File>()
        candidates += File("src/main/java")
        candidates += File("app/src/main/java")
        var dir: File? = File(".").absoluteFile
        var hops = 0
        while (dir != null && hops < 8) {
            candidates += File(dir, "src/main/java")
            candidates += File(dir, "app/src/main/java")
            dir = dir.parentFile
            hops++
        }
        val tried = candidates.map { it.absolutePath }
        for (candidate in candidates) {
            if (File(candidate, filterPreviewRel).isFile) return candidate
        }
        throw AssertionError(
            "找不到滤镜预览源码根目录 (探测文件 $filterPreviewRel), 已尝试路径:\n" + tried.joinToString("\n"),
        )
    }

    /** 按顶层逗号切分参数 (跳过括号内的逗号, 如 if (...) 1.0 else 0.0) */
    private fun splitTopLevelArgs(raw: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var depth = 0
        for (ch in raw) {
            when {
                ch == '(' || ch == '[' -> {
                    depth++
                    cur.append(ch)
                }
                ch == ')' || ch == ']' -> {
                    depth--
                    cur.append(ch)
                }
                ch == ',' && depth == 0 -> {
                    out += cur.toString()
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
        }
        out += cur.toString()
        return out
    }

    /** 字面量 0 / 0.0 视为"该 p 槽未写入"; 其余表达式 (含 0.5 这类常量) 视为写入 */
    private fun isZeroLiteral(arg: String): Boolean = Regex("""^0(\.0+)?$""").matches(arg.trim())

    /** 扫描 adjustParamsOf 的全部分支; 返回 (分支列表, 是否存在 else -> return null) */
    private fun scanAdjustParamsOf(): Pair<List<AdjustBranch>, Boolean> {
        val file = File(filterPreviewRoot(), filterPreviewRel)
        val lines = file.readLines()
        val start = lines.indexOfFirst { it.startsWith("internal fun adjustParamsOf(") }
        if (start < 0) throw AssertionError("${file.absolutePath}: 找不到 adjustParamsOf 定义")
        val end = (start + 1 until lines.size).firstOrNull { lines[it] == "}" }
            ?: throw AssertionError("${file.absolutePath}: adjustParamsOf 没有闭合")
        val branchRegex = Regex("""^\s*(\d+)\s*->\s*AdjustParams\((.*)\)\s*$""")
        val branches = ArrayList<AdjustBranch>()
        var hasElseNull = false
        for (i in start..end) {
            val line = lines[i]
            if (line.contains("else -> return null")) hasElseNull = true
            val m = branchRegex.find(line) ?: continue
            val id = m.groupValues[1].toInt()
            val args = splitTopLevelArgs(m.groupValues[2])
            if (args.size != 5) {
                throw AssertionError("${file.absolutePath}:${i + 1} AdjustParams 必须是 (type, p1..p4): $line")
            }
            val typeArg = args[0].trim().toIntOrNull()
                ?: throw AssertionError("${file.absolutePath}:${i + 1} AdjustParams 第一个参数不是字面量 id: $line")
            branches += AdjustBranch(id, typeArg, args.drop(1), i + 1)
        }
        if (branches.isEmpty()) {
            throw AssertionError("${file.absolutePath}: adjustParamsOf 没有解析出任何分支 (格式变了? 闸门必须显式失败)")
        }
        return branches to hasElseNull
    }

    @Test
    fun `adjustParamsOf writes exactly as many p slots as the catalog declares`() {
        val (branches, hasElseNull) = scanAdjustParamsOf()
        assertTrue("adjustParamsOf 必须保留 else -> return null (LUT 型走专用通道)", hasElseNull)

        val byId = branches.associateBy { it.id }
        assertEquals("adjustParamsOf 分支 id 重复: ${branches.map { it.id }}", branches.size, byId.size)

        val catalogIds = (0..PLUGIN_FILTER_ID_MAX).toSet()
        val unknown = byId.keys - catalogIds
        assertTrue("adjustParamsOf 出现目录外的 filter id: $unknown", unknown.isEmpty())

        // 没有分支的 id = adjustParamsOf 返回 null 的 LUT 型, 目录必须标 requiresLut
        val lutIds = catalogIds - byId.keys
        for (id in lutIds) {
            val meta = metaOf(id)
            assertTrue("filter $id 在 adjustParamsOf 里没有分支, 目录必须标 requiresLut", meta.requiresLut)
            // LUT 型允许登记标量槽 (供 adjust.get 回读对照), 但槽位必须从 0 连续
            assertEquals(
                "LUT 型 filter $id 的标量槽必须从 0 连续",
                (0 until meta.params.size).toList(),
                meta.params.map { it.slot },
            )
        }

        for ((id, branch) in byId) {
            val meta = metaOf(id)
            assertEquals(
                "filter $id 的 AdjustParams type 参数必须等于分支 id (第 ${branch.line} 行)",
                id,
                branch.typeArg,
            )
            assertFalse("filter $id 有 adjustParamsOf 分支却标了 requiresLut", meta.requiresLut)
            val occupied = branch.pArgs.mapIndexedNotNull { idx, arg ->
                if (isZeroLiteral(arg)) null else idx + 1
            }
            assertEquals(
                "filter $id 的 adjustParamsOf 实际写入 p 槽 $occupied (非 0.0), " +
                    "与目录 params.size=${meta.params.size} 不一致 (第 ${branch.line} 行)",
                meta.params.size,
                occupied.size,
            )
            assertEquals(
                "filter $id 的 p 槽必须从 p1 起连续写入, 不允许空洞: $occupied",
                (1..occupied.size).toList(),
                occupied,
            )
        }
    }
}
