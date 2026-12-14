/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginMethodPermissionsTest.kt - host.invoke 方法权限表 ↔ 源码门控 的双向一致性闸门
 *
 * 权限表 (model/PluginMethodPermissions.kt) 是说明性快照, 真正的门控在两处源码里:
 * - 分发层 core/PaintViewModelPluginScript.kt 的 `return when (method) { ... }`
 * - 各能力域 provider core/plugin/PluginHost*.kt 的 `internal val pluginXxxMethods = mapOf(...)`
 *
 * 本测试用正则 + 括号深度扫描把源码里的方法名与门控抽出来, 与表做双向比对:
 * 源码新增方法没进表 / 表里写了源码没有的方法 / 门控权限与表不符, 一律红。
 * 找不到源码时必须 fail (打印尝试过的路径), 绝不允许静默跳过。
 */
package com.reverie.paint.model

import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginPermissionRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginMethodPermissionsTest {

    private val dispatchRel = "com/reverie/paint/core/PaintViewModelPluginScript.kt"
    private val registryRel = "com/reverie/paint/core/plugin/PluginHostMethods.kt"
    private val jobSchedulerRel = "com/reverie/paint/core/plugin/JobScheduler.kt"
    private val providerDirRel = "com/reverie/paint/core/plugin"

    // ---------------------------------------------------------------- 源码定位 (失败必须报错)

    private fun sourceRoot(): File {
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
            if (File(candidate, dispatchRel).isFile) return candidate
        }
        throw AssertionError(
            "找不到插件源码根目录 (探测文件 $dispatchRel), 已尝试路径:\n" + tried.joinToString("\n"),
        )
    }

    private fun sourceFile(rel: String): Src {
        val root = sourceRoot()
        val file = File(root, rel)
        if (!file.isFile) {
            throw AssertionError("找不到源码文件 ${file.absolutePath} (源码根 ${root.absolutePath})")
        }
        return Src(file.absolutePath, file.readLines())
    }

    private fun providerFiles(): List<Src> {
        val dir = File(sourceRoot(), providerDirRel)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".kt") }?.sortedBy { it.name }
            ?: throw AssertionError("读不到 provider 目录 ${dir.absolutePath}")
        if (files.isEmpty()) throw AssertionError("provider 目录为空: ${dir.absolutePath}")
        return files.map { Src(it.absolutePath, it.readLines()) }
    }

    // ---------------------------------------------------------------- 源码扫描

    /** 单个 .kt 文件 + 每行括号深度 (跳过注释与字符串字面量, 深度回到基线即块结束) */
    private class Src(val path: String, val lines: List<String>) {
        val before = IntArray(lines.size)
        val after = IntArray(lines.size)
        val text: String get() = lines.joinToString("\n")

        init {
            var depth = 0
            val state = booleanArrayOf(false)
            for (i in lines.indices) {
                before[i] = depth
                depth += bracketDelta(lines[i], state)
                after[i] = depth
            }
        }

        /** 从 startLine 起算的块结束行 (含); 块未闭合直接报错 */
        fun blockEnd(startLine: Int): Int {
            val base = before[startLine]
            if (after[startLine] == base) return startLine
            var j = startLine + 1
            while (j < lines.size && after[j] > base) j++
            if (j >= lines.size || after[j] != base) {
                throw AssertionError("$path: 第 ${startLine + 1} 行起的块没有闭合")
            }
            return j
        }

        fun body(startLine: Int): List<String> = lines.subList(startLine, blockEnd(startLine) + 1)
    }

    private data class MethodGate(val name: String, val gates: List<String>, val origin: String)

    private data class DispatchScan(val methods: List<MethodGate>, val hasUnknownFallback: Boolean)

    private data class ProviderScan(
        val methods: List<MethodGate>,
        val declaredMaps: List<String>,
        val wiredMaps: List<String>,
    )

    private val branchRegex = Regex("""^\s*((?:"[^"]+"\s*,\s*)*"[^"]+")\s*->""")
    private val quotedRegex = Regex("\"([^\"]+)\"")
    private val entryRegex = Regex("""^\s*"([^"]+)"\s+to\s+(.+)$""")
    private val mapDeclRegex = Regex(
        """^(?:internal|private|public)\s+val\s+(plugin\w*Methods)""" +
            """\s*:\s*Map<String,\s*PluginHostHandler>\s*=\s*mapOf\(""",
    )
    private val fnRefRegex = Regex("""^::(\w+)""")
    private val fnDeclRegex = Regex("""^(?:(?:private|internal|public|inline)\s+)*fun\s+(\w+)\s*\(""")
    private val ctxCallRegex = Regex("""\b(\w+)\(ctx\)""")
    private val gateRegex = Regex("""(?:requirePerm|require|denied)\(\s*PluginPermission\.(\w+)\s*\)""")
    private val domainNameRegex = Regex("""^[a-z][a-z0-9]*(\.[A-Za-z0-9]+)+$""")

    private fun scanDispatch(): DispatchScan {
        val src = sourceFile(dispatchRel)
        val start = src.lines.indexOfFirst { it.trim() == "return when (method) {" }
        if (start < 0) throw AssertionError("${src.path}: 找不到 `return when (method) {`")
        val base = src.after[start]
        val methods = ArrayList<MethodGate>()
        var unknownFallback = false
        var i = start + 1
        while (i < src.lines.size) {
            if (src.after[i] < base) break
            if (src.before[i] != base) {
                i++
                continue
            }
            val line = src.lines[i]
            val trimmed = line.trim()
            if (trimmed.startsWith("else ->")) {
                if (trimmed.contains("unknown method")) unknownFallback = true
                i++
                continue
            }
            val m = branchRegex.find(line)
            if (m == null) {
                i++
                continue
            }
            val names = quotedRegex.findAll(m.groupValues[1]).map { it.groupValues[1] }.toList()
            if (names.isEmpty()) throw AssertionError("${src.path}:${i + 1} 分支方法名解析失败: $line")
            val body = src.body(i)
            val gates = gatesIn(body)
            val end = src.blockEnd(i)
            for (name in names) {
                methods += MethodGate(name, gates, "${src.path}:${i + 1}")
            }
            i = end + 1
        }
        if (methods.isEmpty()) throw AssertionError("${src.path}: 分发层 when 没有解析出任何方法分支")
        return DispatchScan(methods, unknownFallback)
    }

    private fun scanProviders(): ProviderScan {
        val files = providerFiles()
        val methods = ArrayList<MethodGate>()
        val declared = ArrayList<String>()
        for (src in files) {
            for (i in src.lines.indices) {
                val dm = mapDeclRegex.find(src.lines[i]) ?: continue
                declared += dm.groupValues[1]
                val base = src.after[i]
                var j = i + 1
                while (j < src.lines.size) {
                    if (src.after[j] < base) break
                    if (src.before[j] != base) {
                        j++
                        continue
                    }
                    val em = entryRegex.find(src.lines[j])
                    if (em == null) {
                        j++
                        continue
                    }
                    val name = em.groupValues[1]
                    val rest = em.groupValues[2].trim()
                    val end = src.blockEnd(j)
                    val gates = if (rest.startsWith("::")) {
                        val fn = fnRefRegex.find(rest)?.groupValues?.get(1)
                            ?: throw AssertionError("${src.path}:${j + 1} 方法 $name 的 :: 引用无法解析: $rest")
                        resolveFnGates(fn, files, emptySet())
                    } else {
                        gatesIn(src.lines.subList(j, end + 1))
                    }
                    methods += MethodGate(name, gates, "${src.path}:${j + 1}")
                    j = end + 1
                }
            }
        }
        if (methods.isEmpty()) throw AssertionError("provider 目录里没有解析出任何方法注册")
        val registry = sourceFile(registryRel)
        val wired = Regex("""putAll\((\w+)\)""").findAll(registry.text).map { it.groupValues[1] }.toList()
        return ProviderScan(methods, declared, wired)
    }

    /** 解析 `::fn` 注册的门控: 先看函数体自身, 没有就跟随 `xxx(ctx)` 包装函数 (如 withStylusWrite) */
    private fun resolveFnGates(name: String, files: List<Src>, seen: Set<String>): List<String> {
        for (src in files) {
            for (i in src.lines.indices) {
                val m = fnDeclRegex.find(src.lines[i]) ?: continue
                if (m.groupValues[1] != name) continue
                val body = src.body(i)
                val direct = gatesIn(body)
                if (direct.isNotEmpty()) return direct
                for (line in body) {
                    for (cand in ctxCallRegex.findAll(line).map { it.groupValues[1] }) {
                        if (cand == name || cand in seen) continue
                        val sub = resolveFnGates(cand, files, seen + name)
                        if (sub.isNotEmpty()) return sub
                    }
                }
                return emptyList()
            }
        }
        throw AssertionError("provider 源码里找不到函数声明 $name (已扫描 ${files.size} 个文件)")
    }

    private fun gatesIn(body: List<String>): List<String> {
        val out = ArrayList<String>()
        for (line in body) {
            for (m in gateRegex.findAll(line)) {
                val perm = m.groupValues[1]
                if (perm !in out) out += perm
            }
        }
        return out
    }

    // ---------------------------------------------------------------- 断言

    @Test
    fun `table entries are unique, non-blank and domain-prefixed`() {
        val names = PLUGIN_METHOD_PERMISSION_ENTRIES.map { it.first }
        val dups = names.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        assertTrue("方法名重复: $dups", dups.isEmpty())
        assertEquals("派生 Map 规模与 entries 不一致 (有重复键被折叠)", names.size, PLUGIN_METHOD_PERMISSIONS.size)
        assertTrue("存在空方法名", names.none { it.isBlank() })
        assertTrue("方法名含首尾空白: ${names.filter { it != it.trim() }}", names.all { it == it.trim() })

        // 历史扁平名只有 undo / redo 两个; 例外名单本身必须在表里, 否则会退化成"以后随便加扁平名"
        val legacy = setOf("undo", "redo")
        val bad = names.filter { it !in legacy && !domainNameRegex.matches(it) }
        assertTrue("方法名不符合小写域前缀命名: $bad", bad.isEmpty())
        assertTrue("扁平例外名单已失效 (表里没有 $legacy)", legacy.all { it in PLUGIN_METHOD_PERMISSIONS })
        assertTrue("表里出现宿主内部通道 (__ 前缀)", names.none { it.startsWith("__") })
    }

    @Test
    fun `every source method is in the table and the table has no phantom method`() {
        val dispatch = scanDispatch()
        val providers = scanProviders()
        val sourceNames = dispatch.methods.map { it.name } + providers.methods.map { it.name }
        val sourceSet = sourceNames.toSet()
        val duplicated = sourceNames.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertEquals("源码里方法名重复注册: $duplicated", sourceNames.size, sourceSet.size)

        val missing = sourceNames.filter { it !in PLUGIN_METHOD_PERMISSIONS }
        assertTrue("源码里有方法没进权限表: $missing", missing.isEmpty())
        val phantom = PLUGIN_METHOD_PERMISSIONS.keys.filter { it !in sourceSet }
        assertTrue("权限表里有源码不存在的方法: $phantom", phantom.isEmpty())

        val overlap = dispatch.methods.map { it.name }.toSet() intersect providers.methods.map { it.name }.toSet()
        assertTrue("方法同时注册在 provider 与分发层 (provider 先查, 分发层分支永远走不到): $overlap", overlap.isEmpty())
        assertTrue("分发层缺少 unknown method 兜底分支", dispatch.hasUnknownFallback)
    }

    @Test
    fun `table permission equals the source gate for every method`() {
        val all = scanDispatch().methods + scanProviders().methods
        for (method in all) {
            assertTrue(
                "${method.origin} 方法 ${method.name} 出现多个不同门控: ${method.gates}",
                method.gates.size <= 1,
            )
            val expected = method.gates.firstOrNull()?.let { PluginPermission.valueOf(it) }
            assertEquals(
                "${method.origin} 方法 ${method.name} 的门控与权限表不一致",
                expected,
                PLUGIN_METHOD_PERMISSIONS[method.name],
            )
        }
    }

    @Test
    fun `only delegating methods have no own permission`() {
        val nulls = PLUGIN_METHOD_PERMISSIONS.filterValues { it == null }.keys
        val expected = setOf(
            "panel.open", "panel.close", "panel.list", "panel.setBounds", "panel.getBounds",
            "dialog.open", "dialog.close", "ui.toast",
            "panel.setIcon", "panel.setStatus",
            "store.get", "store.set", "store.delete", "store.keys", "store.clear",
            "settings.get", "settings.set", "settings.getAll", "settings.reset",
            "jobs.after", "jobs.cancel",
        )
        assertEquals("无自身权限的方法集合漂移", expected, nulls)
    }

    @Test
    fun `jobs methods stay unschedulable and delegate to the target gate`() {
        val jobs = PLUGIN_METHOD_PERMISSIONS.filterKeys { it.startsWith("jobs.") }
        assertEquals(
            "jobs.* 方法集合漂移",
            setOf("jobs.after", "jobs.cancel", "jobs.afterScript"),
            jobs.keys,
        )
        // after / cancel 是纯转发 (到点仍按目标方法自身门控); afterScript 自身要求 document_meta,
        // 因为"后台自动执行插件代码"不该是零权限插件默认可用的隐式通道
        assertEquals("jobs.after 应无自身权限", null, jobs["jobs.after"])
        assertEquals("jobs.cancel 应无自身权限", null, jobs["jobs.cancel"])
        assertEquals(
            "jobs.afterScript 应要求 document_meta",
            PluginPermission.DOCUMENT_META,
            jobs["jobs.afterScript"],
        )
        val scheduler = sourceFile(jobSchedulerRel).text
        assertTrue("JobScheduler 必须禁排 jobs. 前缀", scheduler.contains("\"jobs.\""))
        assertTrue("JobScheduler 必须禁排 __ 前缀", scheduler.contains("\"__\""))
    }

    @Test
    fun `every provider map is wired into the host method registry`() {
        val providers = scanProviders()
        assertTrue("provider 目录里没有任何方法表声明", providers.declaredMaps.isNotEmpty())
        val missing = providers.declaredMaps.filter { it !in providers.wiredMaps }
        assertTrue("provider 方法表没被 PluginHostMethods 汇总: $missing", missing.isEmpty())
        val extra = providers.wiredMaps.filter { it !in providers.declaredMaps }
        assertTrue("PluginHostMethods 汇总了不存在的方法表: $extra", extra.isEmpty())
    }

    @Test
    fun `high risk permission set matches PluginPermission risk levels`() {
        val expected = setOf(
            PluginPermission.LAYER_WRITE,
            PluginPermission.SELECTION_WRITE,
            PluginPermission.PALETTE_WRITE,
            PluginPermission.CANVAS_WRITE,
            PluginPermission.EXPORT,
            PluginPermission.NETWORK,
            PluginPermission.BRUSH_WRITE,
            PluginPermission.STYLUS_WRITE,
            PluginPermission.MODEL_INFER,
            PluginPermission.FILE_IO,
            PluginPermission.PLUGIN_BUS,
        )
        assertEquals(
            "高危权限集合与 PluginPermission.isHighRisk 不一致",
            expected,
            PluginPermission.entries.filter { it.isHighRisk }.toSet(),
        )
        assertEquals(
            "高危集合必须恰好等于 risk == HIGH 的权限",
            expected,
            PluginPermission.entries.filter { it.risk == PluginPermissionRisk.HIGH }.toSet(),
        )
    }

    @Test
    fun `every permission is required by at least one method`() {
        val used = PLUGIN_METHOD_PERMISSIONS.values.filterNotNull().toSet()
        val unused = PluginPermission.entries.filter { it !in used }
        assertTrue("以下权限没有任何方法要求 (表或源码可能漏门控): $unused", unused.isEmpty())
    }

    @Test
    fun `internal log channel is early-returned before the registry and absent from the table`() {
        val src = sourceFile(dispatchRel)
        val logIdx = src.lines.indexOfFirst { it.contains("if (method == \"__log\")") }
        assertTrue("${src.path}: 找不到 __log 早退分支", logIdx >= 0)
        val registryIdx = src.lines.indexOfFirst { it.contains("PluginHostMethods.handlerFor(method)") }
        assertTrue("${src.path}: 找不到 provider 注册表查询", registryIdx >= 0)
        assertTrue("__log 早退必须发生在查 provider 注册表之前", logIdx < registryIdx)
        assertTrue("__log 不应进权限表", "__log" !in PLUGIN_METHOD_PERMISSIONS)
    }

    private companion object {
        /** 计算单行括号深度增量; state[0] 跨行维护块注释状态 */
        fun bracketDelta(line: String, state: BooleanArray): Int {
            var depth = 0
            var j = 0
            var inBlock = state[0]
            while (j < line.length) {
                val c = line[j]
                if (inBlock) {
                    if (c == '*' && j + 1 < line.length && line[j + 1] == '/') {
                        inBlock = false
                        j += 2
                    } else {
                        j++
                    }
                    continue
                }
                when {
                    c == '/' && j + 1 < line.length && line[j + 1] == '/' -> j = line.length
                    c == '/' && j + 1 < line.length && line[j + 1] == '*' -> {
                        inBlock = true
                        j += 2
                    }
                    c == '"' || c == '\'' -> {
                        val quote = c
                        j++
                        while (j < line.length) {
                            when {
                                line[j] == '\\' -> j += 2
                                line[j] == quote -> {
                                    j++
                                    break
                                }
                                else -> j++
                            }
                        }
                    }
                    c == '{' || c == '(' -> {
                        depth++
                        j++
                    }
                    c == '}' || c == ')' -> {
                        depth--
                        j++
                    }
                    else -> j++
                }
            }
            state[0] = inBlock
            return depth
        }
    }
}
