/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PluginShortcutCatalogTest {

    @Before
    fun setUp() {
        setDynamicShortcutDefinitions(emptyList())
    }

    @After
    fun tearDown() {
        setDynamicShortcutDefinitions(emptyList())
    }

    private fun pluginDef(
        id: String,
        section: ShortcutSection = ShortcutSection.PLUGIN_ACTIONS,
        defaultKeys: List<String> = emptyList(),
        label: String = "Plugin Action",
    ): ShortcutDefinition = ShortcutDefinition(
        id = id,
        category = ShortcutCategory.PLUGINS,
        section = section,
        nameRes = section.titleRes,
        defaultKeys = defaultKeys,
        dynamicLabel = label,
    )

    // ---- 分类与小节 ----

    @Test
    fun `plugins category and all five plugin sections are registered cleanly`() {
        assertEquals(ShortcutCategory.PLUGINS, ShortcutCategory.fromId("plugins"))
        assertTrue(ShortcutCategory.PLUGINS.titleRes != 0)
        assertTrue(ShortcutCategory.PLUGINS.iconRes != 0)

        val pluginSections = listOf(
            ShortcutSection.PLUGIN_ACTIONS,
            ShortcutSection.PLUGIN_TOOLS,
            ShortcutSection.PLUGIN_PANELS,
            ShortcutSection.PLUGIN_DIALOGS,
            ShortcutSection.PLUGIN_FILTERS,
        )
        pluginSections.forEach { section ->
            assertEquals(ShortcutCategory.PLUGINS, section.category)
            assertTrue(section.titleRes != 0)
            assertEquals(section, ShortcutSection.fromId(section.id))
        }
    }

    // ---- 动态注册 / 过滤 / 去重 ----

    @Test
    fun `dynamic registry only accepts plugin prefix ids and deduplicates preserving order`() {
        val first = pluginDef("plugin_sc:action:demo", label = "First")
        val duplicate = pluginDef("plugin_sc:action:demo", label = "Duplicate")
        val panel = pluginDef("plugin_sc:panel:demo:main", ShortcutSection.PLUGIN_PANELS, label = "Panel")
        val invalidBuiltIn = pluginDef("undo", label = "Hijack")
        val invalidBarePrefix = pluginDef(PLUGIN_SHORTCUT_ID_PREFIX, label = "Bare")

        setDynamicShortcutDefinitions(listOf(invalidBuiltIn, first, invalidBarePrefix, duplicate, panel))

        val dynamic = dynamicShortcutDefinitions()
        assertEquals(listOf("plugin_sc:action:demo", "plugin_sc:panel:demo:main"), dynamic.map { it.id })
        assertEquals("First", dynamic.first().dynamicLabel)
        assertEquals(ALL_SHORTCUT_DEFINITIONS.size + 2, allShortcutDefinitions().size)

        assertEquals(first, findShortcutDefinition("plugin_sc:action:demo"))
        assertEquals(panel, findShortcutDefinition("plugin_sc:panel:demo:main"))
        // 内置动作不得被非法动态条目覆盖
        assertNull(findShortcutDefinition("undo")?.dynamicLabel)

        // 清空后恢复纯内置表
        setDynamicShortcutDefinitions(emptyList())
        assertTrue(dynamicShortcutDefinitions().isEmpty())
        assertEquals(ALL_SHORTCUT_DEFINITIONS.size, allShortcutDefinitions().size)
        assertNull(findShortcutDefinition("plugin_sc:action:demo"))
    }

    // ---- ID 组装与解析 ----

    @Test
    fun `plugin shortcut id helpers parse all five kinds and avoid plugin id prefix collision`() {
        val actionMain = pluginShortcutId(PLUGIN_SHORTCUT_KIND_ACTION, "com.demo.foo")
        val actionSub = pluginShortcutId(PLUGIN_SHORTCUT_KIND_ACTION, "com.demo.foo", "run_fast")
        val tool = pluginShortcutId(PLUGIN_SHORTCUT_KIND_TOOL, "com.demo.foo", "stamp")
        val panel = pluginShortcutId(PLUGIN_SHORTCUT_KIND_PANEL, "com.demo.foo", "inspector")
        val dialog = pluginShortcutId(PLUGIN_SHORTCUT_KIND_DIALOG, "com.demo.foo", "export")
        val filter = pluginShortcutId(PLUGIN_SHORTCUT_KIND_FILTER, "com.demo.foobar")

        assertEquals("plugin_sc:action:com.demo.foo", actionMain)
        assertEquals("plugin_sc:action:com.demo.foo:run_fast", actionSub)
        assertEquals("plugin_sc:tool:com.demo.foo:stamp", tool)
        assertEquals("plugin_sc:panel:com.demo.foo:inspector", panel)
        assertEquals("plugin_sc:dialog:com.demo.foo:export", dialog)
        assertEquals("plugin_sc:filter:com.demo.foobar", filter)

        assertEquals(PluginShortcutRef("action", "com.demo.foo", null), parsePluginShortcutId(actionMain))
        assertEquals(PluginShortcutRef("action", "com.demo.foo", "run_fast"), parsePluginShortcutId(actionSub))
        assertEquals(PluginShortcutRef("tool", "com.demo.foo", "stamp"), parsePluginShortcutId(tool))
        assertEquals(PluginShortcutRef("panel", "com.demo.foo", "inspector"), parsePluginShortcutId(panel))
        assertEquals(PluginShortcutRef("dialog", "com.demo.foo", "export"), parsePluginShortcutId(dialog))
        assertEquals(PluginShortcutRef("filter", "com.demo.foobar", null), parsePluginShortcutId(filter))

        assertNull(parsePluginShortcutId("undo"))
        assertNull(parsePluginShortcutId("plugin_sc:"))
        assertNull(parsePluginShortcutId("plugin_sc:action"))
        assertNull(parsePluginShortcutId("plugin_sc:action:"))
        assertNull(parsePluginShortcutId("plugin_sc:action:foo:"))
        assertNull(parsePluginShortcutId("plugin_sc:action:foo:bar:baz"))

        // 卸载清理时 "com.demo.foo" 不得误删 "com.demo.foobar"
        assertTrue(pluginShortcutBelongsToPlugin(actionMain, "com.demo.foo"))
        assertTrue(pluginShortcutBelongsToPlugin(panel, "com.demo.foo"))
        assertFalse(pluginShortcutBelongsToPlugin(filter, "com.demo.foo"))
        assertTrue(pluginShortcutBelongsToPlugin(filter, "com.demo.foobar"))
        assertFalse(pluginShortcutBelongsToPlugin("undo", "com.demo.foo"))
    }

    // ---- 冲突检测 ----

    @Test
    fun `conflict detection includes dynamic plugin definitions against built-ins and each other`() {
        val p1 = pluginDef(
            id = "plugin_sc:action:alpha",
            defaultKeys = listOf("F9"),
            label = "Alpha",
        )
        val p2 = pluginDef(
            id = "plugin_sc:panel:beta:dock",
            section = ShortcutSection.PLUGIN_PANELS,
            defaultKeys = emptyList(),
            label = "Beta · Dock",
        )
        setDynamicShortcutDefinitions(listOf(p1, p2))

        // 动态动作想绑 built-in 键 E → 报 tool_eraser 冲突
        val hitsBuiltIn = findShortcutConflicts(emptyMap(), p2.id, listOf("E"))
        assertEquals(listOf("tool_eraser"), hitsBuiltIn.map { it.id })

        // 内置动作想绑动态动作的 F9 → 报 p1 冲突
        val builtInHitsPlugin = findShortcutConflicts(emptyMap(), "tool_brush", listOf("F9"))
        assertEquals(listOf(p1.id), builtInHitsPlugin.map { it.id })

        // 动态动作与动态动作通过用户自定义撞键
        val bindings = mapOf(p2.id to listOf("F9"))
        val conflictingIds = findConflictingShortcutIds(bindings)
        assertTrue(p1.id in conflictingIds)
        assertTrue(p2.id in conflictingIds)
        assertFalse("undo" in conflictingIds)

        // resolveShortcutKeys 按 id 查动态条目
        assertEquals(listOf("F9"), resolveShortcutKeys(emptyMap(), p1.id))
        assertEquals(listOf("F9"), resolveShortcutKeys(bindings, p2.id))
    }

    // ---- 冷启动反序列化保留 ----

    @Test
    fun `decode preserves plugin shortcut bindings on cold start before plugins are scanned`() {
        // 动态注册表为空 (模拟冷启动尚未完成异步扫描)
        assertTrue(dynamicShortcutDefinitions().isEmpty())

        val saved = mapOf(
            "undo" to listOf("Z"),
            "plugin_sc:action:my.plugin" to listOf("LeftCtrl + Alt + P", "F9"),
            "plugin_sc:tool:my.plugin:stamp" to emptyList(),
            "plugin_sc:filter:my.shader" to listOf("F10"),
        )
        val encoded = encodeShortcutBindings(saved)
        val decoded = decodeShortcutBindings(encoded)

        assertEquals(saved, decoded)
    }

    @Test
    fun `decode drops unknown non-plugin ids while preserving valid plugin ids with dedup and key cap`() {
        val raw = """
            $SHORTCUT_SCHEME_HEADER
            unknown_legacy_action	Q
            plugin_sc:	F8
            plugin_sc:action:demo	Ctrl + Alt + P	LeftCtrl + Alt + P	F9	F10
        """.trimIndent()

        val decoded = decodeShortcutBindings(raw)
        assertNull(decoded["unknown_legacy_action"])
        assertNull(decoded["plugin_sc:"])
        assertEquals(listOf("Ctrl + Alt + P", "F9"), decoded["plugin_sc:action:demo"])
    }

    // ---- 插件推荐默认键仲裁 ----

    @Test
    fun `resolvePluginDefaultKeys rejects invalid built-in and occupied keys while accepting free ones`() {
        // 合法空闲键被采纳
        assertEquals(listOf("F9"), resolvePluginDefaultKeys("  F9  ", emptySet()))
        assertEquals(
            listOf("LeftCtrl + Alt + P"),
            resolvePluginDefaultKeys("LeftCtrl + Alt + P", emptySet()),
        )
        assertEquals(listOf("Button 1"), resolvePluginDefaultKeys("Button 1", emptySet()))

        // 非法或保留键被拒绝
        assertTrue(resolvePluginDefaultKeys(null, emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("   ", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys(NO_BINDING, emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("none", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("Ctrl", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("LeftCtrl + Shift", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("Ctrl + ", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("A + B", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("Space", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("Space(长按)", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("F9\nCtrl+Z", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("A".repeat(65), emptySet()).isEmpty())

        // 与内置默认冲突被拒绝 (含修饰键别名与顺序差异)
        assertTrue(resolvePluginDefaultKeys("B", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("Ctrl + Z", emptySet()).isEmpty())
        assertTrue(resolvePluginDefaultKeys("Shift + Ctrl + Z", emptySet()).isEmpty())

        // 与已占用键冲突被拒绝 (原始格式或规范化格式均识别)
        assertTrue(resolvePluginDefaultKeys("Ctrl + Alt + P", setOf("LeftCtrl + Alt + P")).isEmpty())
        assertTrue(resolvePluginDefaultKeys("Ctrl + Alt + P", setOf("CTRL+ALT+P")).isEmpty())
        assertTrue(resolvePluginDefaultKeys("F9", setOf("F9")).isEmpty())
    }

    // ---- 4 级按键匹配优先级 ----

    @Test
    fun `key dispatch prioritizes built-in custom then dynamic custom then built-in default then dynamic default`() {
        val pluginA = pluginDef(
            id = "plugin_sc:action:alpha",
            defaultKeys = listOf("F9"),
            label = "Alpha",
        )
        val pluginConflictBuiltIn = pluginDef(
            id = "plugin_sc:action:beta",
            defaultKeys = listOf("B"), // 故意构造与内置画笔 B 同键，验证内置默认优先
            label = "Beta",
        )
        setDynamicShortcutDefinitions(listOf(pluginA, pluginConflictBuiltIn))

        // 1. 内置默认 (B) 优先于动态默认 (B)
        assertEquals("tool_brush", findShortcutDefinitionForKey(emptyMap(), "B")?.id)

        // 2. 无竞争时命中动态默认 (F9)
        assertEquals(pluginA.id, findShortcutDefinitionForKey(emptyMap(), "F9")?.id)

        // 3. 动态自定义优先于内置默认 (用户显式把插件绑到 B)
        val dynamicCustomOverBuiltInDefault = mapOf(pluginA.id to listOf("B"))
        assertEquals(pluginA.id, findShortcutDefinitionForKey(dynamicCustomOverBuiltInDefault, "B")?.id)

        // 4. 内置自定义优先于动态自定义 (两者都被绑到 F9，内置自定义赢)
        val bothCustom = mapOf(
            "undo" to listOf("F9"),
            pluginA.id to listOf("F9"),
        )
        assertEquals("undo", findShortcutDefinitionForKey(bothCustom, "F9")?.id)

        // 5. 显式解绑内置默认后，动态默认/绑定不再被内置遮挡；显式解绑动态动作后不再命中其默认
        val builtInUnbound = mapOf("tool_brush" to emptyList<String>())
        assertEquals(pluginConflictBuiltIn.id, findShortcutDefinitionForKey(builtInUnbound, "B")?.id)

        val dynamicUnbound = mapOf(pluginA.id to emptyList<String>())
        assertNull(findShortcutDefinitionForKey(dynamicUnbound, "F9"))
    }

    // ---- 方案预设与重置行为 ----

    @Test
    fun `switching built-in presets preserves user plugin bindings while full reset clears all`() {
        val current = mapOf(
            "undo" to listOf("Q"),
            "plugin_sc:action:demo" to listOf("F9"),
            "plugin_sc:panel:demo:inspector" to emptyList(),
        )

        val afterPhotoshop = applyShortcutPresetPreservingPlugins(current, ShortcutPreset.PHOTOSHOP)
        // 内置自定义被替换为 Photoshop 方案
        assertNull(afterPhotoshop["undo"])
        assertEquals(listOf("G"), afterPhotoshop["tool_gradient"])
        // 插件自定义绑定与显式解绑均完好保留
        assertEquals(listOf("F9"), afterPhotoshop["plugin_sc:action:demo"])
        assertEquals(emptyList<String>(), afterPhotoshop["plugin_sc:panel:demo:inspector"])

        val afterOneHand = applyShortcutPresetPreservingPlugins(afterPhotoshop, ShortcutPreset.ONE_HAND)
        assertEquals(listOf("Z"), afterOneHand["undo"])
        assertEquals(listOf("F9"), afterOneHand["plugin_sc:action:demo"])
        assertEquals(emptyList<String>(), afterOneHand["plugin_sc:panel:demo:inspector"])

        val afterDefault = applyShortcutPresetPreservingPlugins(afterOneHand, ShortcutPreset.DEFAULT)
        assertEquals(
            mapOf(
                "plugin_sc:action:demo" to listOf("F9"),
                "plugin_sc:panel:demo:inspector" to emptyList(),
            ),
            afterDefault,
        )

        // 搜索同时支持 dynamicLabel
        val panel = pluginDef("plugin_sc:panel:demo:inspector", ShortcutSection.PLUGIN_PANELS, label = "Demo · 检查器")
        assertTrue(shortcutMatchesQuery(panel, panel.dynamicLabel!!, listOf("F9"), "检查"))
        assertTrue(shortcutMatchesQuery(panel, panel.dynamicLabel!!, listOf("F9"), "f9"))
        assertFalse(shortcutMatchesQuery(panel, panel.dynamicLabel!!, listOf("F9"), "模糊"))
    }

    @Test
    fun `QuickActionCatalog preserves plugin ids on cold start and resolves dynamic shortcuts`() {
        QuickActionCatalog.retainDynamic(emptySet())
        // isSupportedActionId 保持严格契约 (未注册时 false), 持久化恢复入口走 isPersistedActionIdAllowed
        assertFalse(QuickActionCatalog.isSupportedActionId("plugin:org.demo.p"))
        assertTrue(QuickActionCatalog.isPersistedActionIdAllowed("plugin:org.demo.p"))
        assertTrue(QuickActionCatalog.isPersistedActionIdAllowed("plugin:org.demo.p:tool:picker"))
        assertTrue(QuickActionCatalog.isPersistedActionIdAllowed("plugin:org.demo.p:panel:inspector"))
        assertTrue(QuickActionCatalog.isPersistedActionIdAllowed("plugin:org.demo.p:dialog:settings"))
        assertTrue(QuickActionCatalog.isPersistedActionIdAllowed("plugin_sc:action:org.demo.p"))
        assertFalse(QuickActionCatalog.isPersistedActionIdAllowed("unknown_action_id"))

        val dynTool = pluginDef(
            id = "plugin_sc:tool:org.demo.p:picker",
            section = ShortcutSection.PLUGIN_TOOLS,
            label = "Demo · Picker",
        )
        setDynamicShortcutDefinitions(listOf(dynTool))
        assertEquals(dynTool, QuickActionCatalog.resolveShortcut(dynTool.id))
        assertFalse(ShortcutCategory.PLUGINS in QuickActionCatalog.advancedCategories)
    }
}
