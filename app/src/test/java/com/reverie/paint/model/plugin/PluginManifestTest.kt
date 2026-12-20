/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginManifestTest.kt - manifest.json 解析校验与版本兼容性单元测试
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginManifestTest {

    private fun manifestJson(
        id: String = "com.example.blur",
        type: String = "filter_shader",
        extra: String = "",
    ) = """
        {
          "schemaVersion": 1,
          "id": "$id",
          "name": "Blur Plus",
          "version": "1.0.0",
          "minAppVersion": "1.12.0",
          "type": "$type",
          "author": "Tester",
          "description": "A test filter",
          "permissions": ["layer_read", "layer_write"],
          "shader": "shaders/main.frag",
          "script": "scripts/main.js",
          "wasm": "wasm/main.wasm",
          "palette": "palette/colors.json",
          "params": "params.json",
          "icon": "icon.png"$extra
        }
    """.trimIndent()

    private fun ok(json: String): PluginManifest {
        val r = PluginManifest.parse(json)
        assertTrue("expected Ok but got $r", r is PluginManifestResult.Ok)
        return (r as PluginManifestResult.Ok).manifest
    }

    private fun errCode(json: String): PluginManifestErrorCode {
        val r = PluginManifest.parse(json)
        assertTrue("expected Err but got $r", r is PluginManifestResult.Err)
        return (r as PluginManifestResult.Err).code
    }

    @Test
    fun `parses valid manifest with all fields`() {
        val m = ok(manifestJson())
        assertEquals("com.example.blur", m.id)
        assertEquals("Blur Plus", m.name)
        assertEquals(PluginType.FILTER_SHADER, m.type)
        assertEquals("shaders/main.frag", m.shaderPath)
        assertEquals("params.json", m.paramsPath)
        assertEquals(
            setOf(PluginPermission.LAYER_READ, PluginPermission.LAYER_WRITE),
            m.permissions,
        )
        assertEquals(setOf(PluginPermission.LAYER_WRITE), m.highRiskPermissions)
        assertEquals("shaders/main.frag", m.primaryEntryPath())
    }

    @Test
    fun `rejects invalid json`() {
        assertEquals(PluginManifestErrorCode.INVALID_JSON, errCode("not json"))
        assertEquals(PluginManifestErrorCode.INVALID_JSON, errCode(""))
    }

    @Test
    fun `rejects unsupported schema version`() {
        assertEquals(
            PluginManifestErrorCode.UNSUPPORTED_SCHEMA,
            errCode(manifestJson().replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")),
        )
    }

    @Test
    fun `rejects malformed plugin id`() {
        assertEquals(PluginManifestErrorCode.INVALID_ID, errCode(manifestJson(id = "Bad ID")))
        assertEquals(PluginManifestErrorCode.INVALID_ID, errCode(manifestJson(id = "../evil")))
        assertEquals(PluginManifestErrorCode.INVALID_ID, errCode(manifestJson(id = "ab")))
    }

    @Test
    fun `rejects missing name and malformed versions`() {
        assertEquals(
            PluginManifestErrorCode.MISSING_FIELD,
            errCode(manifestJson().replace("\"name\": \"Blur Plus\"", "\"name\": \"\"")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_VERSION,
            errCode(manifestJson().replace("\"version\": \"1.0.0\"", "\"version\": \"1.0\"")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_VERSION,
            errCode(manifestJson().replace("\"minAppVersion\": \"1.12.0\"", "\"minAppVersion\": \"latest\"")),
        )
    }

    @Test
    fun `rejects unknown type and unknown permission fail closed`() {
        assertEquals(PluginManifestErrorCode.UNKNOWN_TYPE, errCode(manifestJson(type = "native_so")))
        assertEquals(
            PluginManifestErrorCode.UNKNOWN_PERMISSION,
            errCode(manifestJson().replace("\"layer_read\"", "\"arbitrary_code\"")),
        )
    }

    @Test
    fun `each type requires its primary entry`() {
        val base = manifestJson()
        assertEquals(
            PluginManifestErrorCode.MISSING_ENTRY,
            errCode(base.replace("\"shader\": \"shaders/main.frag\",", "")),
        )
        assertEquals(
            PluginManifestErrorCode.MISSING_ENTRY,
            errCode(base.replace("\"type\": \"filter_shader\"", "\"type\": \"script_js\"")
                .replace("\"script\": \"scripts/main.js\",", "")),
        )
        assertEquals(
            PluginManifestErrorCode.MISSING_ENTRY,
            errCode(base.replace("\"type\": \"filter_shader\"", "\"type\": \"pixel_wasm\"")
                .replace("\"wasm\": \"wasm/main.wasm\",", "")),
        )
        assertEquals(
            PluginManifestErrorCode.MISSING_ENTRY,
            errCode(base.replace("\"type\": \"filter_shader\"", "\"type\": \"resource_pack\"")
                .replace("\"palette\": \"palette/colors.json\",", "")),
        )
    }

    private fun resourcePackJson(entries: String = "") = """
        {"schemaVersion":1,"id":"org.x.pack","name":"Pack","version":"1.0.0","minAppVersion":"1.0.0",
         "type":"resource_pack","permissions":["palette_write"]$entries}
    """.trimIndent()

    @Test
    fun `resource pack accepts gradient or pattern as sole entry`() {
        val g = ok(resourcePackJson(""", "gradient": "gradients.json""""))
        assertNull(g.palettePath)
        assertEquals("gradients.json", g.gradientPath)
        assertEquals("gradients.json", g.primaryEntryPath())
        val p = ok(resourcePackJson(""", "pattern": "patterns.json""""))
        assertNull(p.palettePath)
        assertEquals("patterns.json", p.patternPath)
        assertEquals("patterns.json", p.primaryEntryPath())
        val all = ok(resourcePackJson(""", "palette": "p.json", "gradient": "g.json", "pattern": "t.json""""))
        assertEquals("p.json", all.primaryEntryPath())
    }

    @Test
    fun `resource pack without any resource entry is rejected`() {
        assertEquals(PluginManifestErrorCode.MISSING_ENTRY, errCode(resourcePackJson()))
    }

    @Test
    fun `resource pack accepts brushes as sole entry`() {
        val m = ok(resourcePackJson(""", "brushes": ["brushes/only.kpp"]"""))
        assertNull(m.palettePath)
        assertNull(m.gradientPath)
        assertNull(m.patternPath)
        assertEquals(listOf("brushes/only.kpp"), m.brushes)
        assertEquals("brushes/only.kpp", m.primaryEntryPath())
        // 四类资源并存时主入口仍优先 palette
        val all = ok(
            resourcePackJson(
                """, "palette": "p.json", "gradient": "g.json", "pattern": "t.json", "brushes": ["b.kpp"]"""
            )
        )
        assertEquals("p.json", all.primaryEntryPath())
    }

    @Test
    fun `parses brush paths and rejects unsafe or unsupported ones`() {
        val m = ok(resourcePackJson(""", "brushes": ["brushes/a.kpp", "brushes/b.ABR"]"""))
        assertEquals(listOf("brushes/a.kpp", "brushes/b.ABR"), m.brushes)
        assertEquals(
            PluginManifestErrorCode.INVALID_BRUSHES,
            errCode(resourcePackJson(""", "brushes": ["../evil.kpp"]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_BRUSHES,
            errCode(resourcePackJson(""", "brushes": ["/abs/a.kpp"]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_BRUSHES,
            errCode(resourcePackJson(""", "brushes": ["brushes/a.png"]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_BRUSHES,
            errCode(resourcePackJson(""", "brushes": ["brushes/a.kpp", "brushes/a.kpp"]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_BRUSHES,
            errCode(resourcePackJson(""", "brushes": "brushes/a.kpp"""")),
        )
        val tooMany = (1..PluginManifest.MAX_BRUSH_ENTRIES + 1).joinToString(",") { "\"brushes/b$it.kpp\"" }
        assertEquals(
            PluginManifestErrorCode.INVALID_BRUSHES,
            errCode(resourcePackJson(""", "brushes": [$tooMany]""")),
        )
        assertTrue(ok(resourcePackJson(""", "palette": "p.json"""")).brushes.isEmpty())
    }

    @Test
    fun `parses actions with default entry`() {
        val m = ok(
            manifestJson(
                type = "script_js",
                extra = """, "actions": [{"id":"run","name":"Run"},{"id":"alt","name":"Alt","entry":"secondary"}]""",
            )
        )
        assertEquals(2, m.actions.size)
        assertEquals("run", m.actions[0].id)
        assertEquals(PluginManifest.DEFAULT_SCRIPT_ENTRY, m.actions[0].entry)
        assertEquals("secondary", m.actions[1].entry)
        assertEquals("Alt", m.actions[1].name)
        // 主入口不受动作声明影响
        assertEquals("scripts/main.js", m.primaryEntryPath())
    }

    @Test
    fun `absent or empty actions keeps single entry behavior`() {
        assertTrue(ok(manifestJson()).actions.isEmpty())
        assertTrue(ok(manifestJson(extra = """, "actions": []""")).actions.isEmpty())
    }

    @Test
    fun `rejects malformed actions fail closed`() {
        fun code(actions: String) = errCode(manifestJson(extra = """, "actions": $actions"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""[{"id":"bad id","name":"X"}]"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""[{"id":"../x","name":"X"}]"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""[{"id":"ok","name":""}]"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""[{"id":"a","name":"A"},{"id":"a","name":"B"}]"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""[{"id":"a","name":"A","entry":"not-an-entry"}]"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""[{"id":"a","name":"A","entry":""}]"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""["notAnObject"]"""))
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code(""""notAnArray""""))
        val tooMany = (1..PluginManifest.MAX_ACTIONS + 1).joinToString(",") { """{"id":"a$it","name":"A$it"}""" }
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("[$tooMany]"))
        val longName = "n".repeat(PluginManifest.MAX_NAME_LENGTH + 1)
        assertEquals(PluginManifestErrorCode.INVALID_ACTIONS, code("""[{"id":"a","name":"$longName"}]"""))
    }

    @Test
    fun `parses gradient and pattern paths and rejects unsafe ones`() {
        val m = ok(manifestJson(extra = """, "gradient": "gradients.json", "pattern": "patterns.json""""))
        assertEquals("gradients.json", m.gradientPath)
        assertEquals("patterns.json", m.patternPath)
        assertEquals(
            PluginManifestErrorCode.UNSAFE_PATH,
            errCode(manifestJson(extra = """, "gradient": "../evil.json"""")),
        )
        assertEquals(
            PluginManifestErrorCode.UNSAFE_PATH,
            errCode(manifestJson(extra = """, "pattern": "/abs/patterns.json"""")),
        )
    }

    @Test
    fun `rejects unsafe entry paths`() {
        assertEquals(
            PluginManifestErrorCode.UNSAFE_PATH,
            errCode(manifestJson().replace("\"shaders/main.frag\"", "\"../../evil.frag\"")),
        )
        assertEquals(
            PluginManifestErrorCode.UNSAFE_PATH,
            errCode(manifestJson().replace("\"params.json\"", "\"/absolute/params.json\"")),
        )
    }

    @Test
    fun `optional fields may be absent`() {
        val json = """
            {"id":"org.x.min","name":"Min","version":"0.1.0","minAppVersion":"1.0.0",
             "type":"script_js","script":"main.js"}
        """.trimIndent()
        val m = ok(json)
        assertNull(m.paramsPath)
        assertNull(m.iconPath)
        assertTrue(m.permissions.isEmpty())
        assertTrue(m.i18n.isEmpty())
        assertEquals("main.js", m.primaryEntryPath())
    }

    @Test
    fun `parses i18n map and rejects malformed locale or path`() {
        val m = ok(manifestJson(extra = """, "i18n": {"zh-CN": "i18n/zh-CN.json", "ja": "i18n/ja.json"}"""))
        assertEquals("i18n/zh-CN.json", m.i18n["zh-CN"])
        assertEquals(
            PluginManifestErrorCode.INVALID_I18N,
            errCode(manifestJson(extra = """, "i18n": {"zh CN": "i18n/a.json"}""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_I18N,
            errCode(manifestJson(extra = """, "i18n": {"ja": "../evil.json"}""")),
        )
    }

    @Test
    fun `version compatibility uses semver ordering`() {
        val m = ok(manifestJson())
        assertTrue(m.isCompatibleWith("1.12.0"))
        assertTrue(m.isCompatibleWith("1.12.1"))
        assertTrue(m.isCompatibleWith("2.0.0"))
        assertFalse(m.isCompatibleWith("1.11.9"))
        assertFalse(m.isCompatibleWith("1.12.0-beta1"))
    }

    @Test
    fun `type wire names are case insensitive`() {
        assertEquals(PluginType.SCRIPT_JS, PluginType.fromWire("SCRIPT_JS"))
        assertEquals(PluginType.PIXEL_WASM, PluginType.fromWire(" pixel_wasm "))
        assertNull(PluginType.fromWire("dex"))
    }

    @Test
    fun `overlong text fields are rejected`() {
        val longName = "n".repeat(PluginManifest.MAX_NAME_LENGTH + 1)
        assertEquals(
            PluginManifestErrorCode.FIELD_TOO_LONG,
            errCode(manifestJson().replace("\"name\": \"Blur Plus\"", "\"name\": \"$longName\"")),
        )
    }

    @Test
    fun `permissions must be an array of non empty known names`() {
        val original = "\"permissions\": [\"layer_read\", \"layer_write\"]"
        fun code(perms: String) = errCode(manifestJson().replace(original, "\"permissions\": $perms"))
        // 非数组一律按未知权限拒绝 (fail closed)
        assertEquals(PluginManifestErrorCode.UNKNOWN_PERMISSION, code("\"layer_read\""))
        assertEquals(PluginManifestErrorCode.UNKNOWN_PERMISSION, code("{\"a\":\"b\"}"))
        assertEquals(PluginManifestErrorCode.UNKNOWN_PERMISSION, code("3"))
        assertEquals(PluginManifestErrorCode.UNKNOWN_PERMISSION, code("null"))
        // 空字符串元素整份拒绝
        assertEquals(PluginManifestErrorCode.UNKNOWN_PERMISSION, code("[\"layer_read\", \"\"]"))
        assertEquals(PluginManifestErrorCode.UNKNOWN_PERMISSION, code("[\"\"]"))
        // 合法数组仍然通过
        val m = ok(manifestJson().replace(original, "\"permissions\": [\"layer_read\"]"))
        assertEquals(setOf(PluginPermission.LAYER_READ), m.permissions)
    }

    @Test
    fun `i18n entry count limit is enforced`() {
        fun entries(n: Int) = (0 until n).joinToString(",") { i ->
            val tag = "l" + ('a' + (i / 26)) + ('a' + (i % 26))
            "\"$tag\":\"i18n/$tag.json\""
        }
        val atLimit = ok(manifestJson(extra = """, "i18n": {${entries(PluginManifest.MAX_I18N_ENTRIES)}}"""))
        assertEquals(PluginManifest.MAX_I18N_ENTRIES, atLimit.i18n.size)
        assertEquals(
            PluginManifestErrorCode.INVALID_I18N,
            errCode(manifestJson(extra = """, "i18n": {${entries(PluginManifest.MAX_I18N_ENTRIES + 1)}}""")),
        )
    }

    @Test
    fun `manifest text over the json budget is rejected before parsing`() {
        val padded = manifestJson() + " ".repeat(PluginPackageLimits.MAX_JSON_BYTES.toInt())
        val r = PluginManifest.parse(padded)
        assertTrue("expected Err but got $r", r is PluginManifestResult.Err)
        val err = r as PluginManifestResult.Err
        assertEquals(PluginManifestErrorCode.FIELD_TOO_LONG, err.code)
        assertEquals("manifest.json", err.detail)
        // 未超上限的原文照常解析
        assertTrue(PluginManifest.parse(manifestJson()) is PluginManifestResult.Ok)
    }

    @Test
    fun `absent schema version defaults to current`() {
        val m = ok(manifestJson().replace("\"schemaVersion\": 1,", ""))
        assertEquals(1, m.schemaVersion)
        assertEquals(PluginManifest.CURRENT_SCHEMA_VERSION, m.schemaVersion)
    }

    private fun scriptJson(extra: String = "") = manifestJson(type = "script_js", extra = extra)

    /** 同一份声明分别喂给 tools / panels / dialogs, 断言三者的错误码 */
    private fun assertRejectedByAllKinds(declarations: String) {
        assertEquals(
            listOf(
                PluginManifestErrorCode.INVALID_TOOLS,
                PluginManifestErrorCode.INVALID_PANELS,
                PluginManifestErrorCode.INVALID_DIALOGS,
            ),
            listOf("tools", "panels", "dialogs").map { field ->
                errCode(scriptJson(""", "$field": $declarations"""))
            },
        )
    }

    private fun declarations(count: Int) =
        (1..count).joinToString(",") { """{"id":"d$it","name":"D$it","entry":"e$it"}""" }

    @Test
    fun `parses tool panel and dialog declarations`() {
        val m = ok(
            scriptJson(
                """,
                  "tools": [{"id":"invert","name":"反色","icon":"icons/invert.png","entry":"main"}],
                  "panels": [{"id":"colors","name":"我的色板","icon":"icons/colors.png","entry":"panel_colors","params":"panel_colors.params.json"}],
                  "dialogs": [{"id":"settings","name":"设置","entry":"dialog_settings","params":"settings.params.json"}]
                """
            )
        )
        val tool = m.tools.single()
        assertEquals("invert", tool.id)
        assertEquals("反色", tool.name)
        assertEquals("icons/invert.png", tool.iconPath)
        assertEquals("main", tool.entry)
        val panel = m.panels.single()
        assertEquals("colors", panel.id)
        assertEquals("我的色板", panel.name)
        assertEquals("icons/colors.png", panel.iconPath)
        assertEquals("panel_colors", panel.entry)
        assertEquals("panel_colors.params.json", panel.paramsPath)
        val dialog = m.dialogs.single()
        assertEquals("settings", dialog.id)
        assertEquals("设置", dialog.name)
        assertNull(dialog.iconPath)
        assertEquals("dialog_settings", dialog.entry)
        assertEquals("settings.params.json", dialog.paramsPath)
        // 主入口不受声明影响
        assertEquals("scripts/main.js", m.primaryEntryPath())
    }

    @Test
    fun `absent or empty declarations keep empty lists`() {
        val absent = ok(scriptJson())
        assertTrue(absent.tools.isEmpty())
        assertTrue(absent.panels.isEmpty())
        assertTrue(absent.dialogs.isEmpty())
        val empty = ok(scriptJson(""", "tools": [], "panels": [], "dialogs": []"""))
        assertTrue(empty.tools.isEmpty())
        assertTrue(empty.panels.isEmpty())
        assertTrue(empty.dialogs.isEmpty())
        // 显式 null 的可选路径视为未给出
        val nullPaths = ok(scriptJson(""", "tools": [{"id":"a","name":"A","entry":"e","icon":null}]"""))
        assertNull(nullPaths.tools.single().iconPath)
    }

    @Test
    fun `rejects more than eight declarations per kind`() {
        val atLimit = ok(scriptJson(""", "tools": [${declarations(PluginManifest.MAX_TOOLS)}]"""))
        assertEquals(PluginManifest.MAX_TOOLS, atLimit.tools.size)
        assertRejectedByAllKinds("[${declarations(PluginManifest.MAX_TOOLS + 1)}]")
        assertEquals(
            PluginManifestErrorCode.INVALID_TOOLS,
            errCode(scriptJson(""", "tools": [${declarations(PluginManifest.MAX_TOOLS + 1)}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [${declarations(PluginManifest.MAX_PANELS + 1)}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(scriptJson(""", "dialogs": [${declarations(PluginManifest.MAX_DIALOGS + 1)}]""")),
        )
    }

    @Test
    fun `rejects duplicate ids within a kind but allows the same id across kinds`() {
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e"},{"id":"a","name":"B","entry":"e"}]""")
        val m = ok(
            scriptJson(
                """,
                  "tools": [{"id":"dup","name":"T","entry":"e"}],
                  "panels": [{"id":"dup","name":"P","entry":"e"}],
                  "dialogs": [{"id":"dup","name":"D","entry":"e"}]
                """
            )
        )
        assertEquals(1, m.tools.size)
        assertEquals(1, m.panels.size)
        assertEquals(1, m.dialogs.size)
    }

    @Test
    fun `rejects non ascii or overlong declaration id and entry`() {
        assertRejectedByAllKinds("""[{"id":"反色","name":"X","entry":"main"}]""")
        assertRejectedByAllKinds("""[{"id":"bad id","name":"X","entry":"main"}]""")
        assertRejectedByAllKinds("""[{"id":"../x","name":"X","entry":"main"}]""")
        assertRejectedByAllKinds("""[{"id":"1abc","name":"X","entry":"main"}]""")
        assertRejectedByAllKinds("""[{"id":"${"i".repeat(65)}","name":"X","entry":"main"}]""")
        assertRejectedByAllKinds("""[{"id":"ok","name":"X","entry":"入口"}]""")
        assertRejectedByAllKinds("""[{"id":"ok","name":"X","entry":"not-an-entry"}]""")
        assertRejectedByAllKinds("""[{"id":"ok","name":"X","entry":""}]""")
        assertRejectedByAllKinds("""[{"id":"ok","name":"X","entry":"${"e".repeat(65)}"}]""")
        // entry 必填, 不像 actions 那样兜底为 main
        assertRejectedByAllKinds("""[{"id":"ok","name":"X"}]""")
    }

    @Test
    fun `rejects empty or overlong declaration name`() {
        assertRejectedByAllKinds("""[{"id":"a","name":"","entry":"e"}]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"   ","entry":"e"}]""")
        assertRejectedByAllKinds("""[{"id":"a","entry":"e"}]""")
        val longName = "n".repeat(PluginManifest.MAX_NAME_LENGTH + 1)
        assertRejectedByAllKinds("""[{"id":"a","name":"$longName","entry":"e"}]""")
        // 恰好等于上限仍可通过
        val atLimit = ok(scriptJson(""", "tools": [{"id":"a","name":"${"n".repeat(PluginManifest.MAX_NAME_LENGTH)}","entry":"e"}]"""))
        assertEquals(PluginManifest.MAX_NAME_LENGTH, atLimit.tools.single().name.length)
    }

    @Test
    fun `rejects unsafe declaration icon and params paths`() {
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","icon":"../evil.png"}]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","icon":"/abs/icon.png"}]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","icon":""}]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","icon":"icons\\evil.png"}]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","params":"../evil.params.json"}]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","params":"/abs/params.json"}]""")
        // 安全路径照常解析
        val m = ok(scriptJson(""", "panels": [{"id":"a","name":"A","entry":"e","params":"p/params.json"}]"""))
        assertEquals("p/params.json", m.panels.single().paramsPath)
    }

    @Test
    fun `rejects malformed declaration containers fail closed`() {
        assertRejectedByAllKinds(""""notAnArray"""")
        assertRejectedByAllKinds("""["notAnObject"]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e"}, 3]""")
        assertRejectedByAllKinds("""null""")
    }

    @Test
    fun `rejects declarations from non script_js plugins`() {
        val tool = """[{"id":"a","name":"A","entry":"e"}]"""
        assertEquals(
            PluginManifestErrorCode.INVALID_TOOLS,
            errCode(manifestJson(extra = """, "tools": $tool""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(manifestJson(extra = """, "panels": $tool""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(manifestJson(extra = """, "dialogs": $tool""")),
        )
        // 空数组同样属于"声明了", 非脚本插件一律拒绝
        assertEquals(
            PluginManifestErrorCode.INVALID_TOOLS,
            errCode(manifestJson(extra = """, "tools": []""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(resourcePackJson(""", "panels": []""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(resourcePackJson(""", "dialogs": [{"id":"a","name":"A","entry":"e"}]""")),
        )
        // 未声明时其它类型不受影响
        assertTrue(ok(manifestJson()).tools.isEmpty())
    }

    @Test
    fun `parses html panel and dialog with optional entry and bounds`() {
        val m = ok(
            scriptJson(
                """,
                  "panels": [{"id":"pad","name":"HTML色盘","html":"ui/pad.html","width":240,"height":260}],
                  "dialogs": [{"id":"dlg","name":"HTML弹窗","html":"ui/dlg.html","width":360,"height":320}]
                """
            )
        )
        val panel = m.panels.single()
        assertEquals("ui/pad.html", panel.htmlPath)
        assertEquals("", panel.entry)
        assertEquals(240, panel.width)
        assertEquals(260, panel.height)
        val dialog = m.dialogs.single()
        assertEquals("ui/dlg.html", dialog.htmlPath)
        assertEquals(360, dialog.width)
        assertEquals(320, dialog.height)

        // 不安全路径 / 越界尺寸 / tool 声明 html 一律拒绝
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [{"id":"p","name":"P","html":"../evil.html"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [{"id":"p","name":"P","html":"ui/p.html","width":120}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(scriptJson(""", "dialogs": [{"id":"d","name":"D","html":"ui/d.html","height":600}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_TOOLS,
            errCode(scriptJson(""", "tools": [{"id":"t","name":"T","entry":"main","html":"ui/t.html"}]""")),
        )
    }

    @Test
    fun `parses home widget declarations with tree and html forms`() {
        val m = ok(
            scriptJson(
                """,
                  "homeWidgets": [
                    {"id":"palette","name":"Home Palette","description":"Quick swatches","icon":"icons/widget.png","entry":"homePalette"},
                    {"id":"htmlNote","name":"HTML Note","html":"ui/note.html","height":220}
                  ]
                """
            )
        )
        assertTrue(m.panels.isEmpty())
        assertEquals(2, m.homeWidgets.size)
        val treeWidget = m.homeWidgets[0]
        assertEquals("palette", treeWidget.id)
        assertEquals("Home Palette", treeWidget.name)
        assertEquals("homePalette", treeWidget.entry)
        assertEquals("icons/widget.png", treeWidget.iconPath)
        assertNull(treeWidget.htmlPath)
        val htmlWidget = m.homeWidgets[1]
        assertEquals("htmlNote", htmlWidget.id)
        assertEquals("ui/note.html", htmlWidget.htmlPath)
        assertEquals("", htmlWidget.entry)
        assertEquals(220, htmlWidget.height)
    }

    @Test
    fun `home widgets fail closed on invalid declarations`() {
        assertEquals(
            PluginManifestErrorCode.INVALID_HOME_WIDGETS,
            errCode(scriptJson(""", "homeWidgets": [{"id":"w","name":"W"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_HOME_WIDGETS,
            errCode(scriptJson(""", "homeWidgets": [{"id":"w","name":"W","entry":"bad entry"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_HOME_WIDGETS,
            errCode(scriptJson(""", "homeWidgets": [{"id":"w","name":"W","entry":"e","html":"../evil.html"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_HOME_WIDGETS,
            errCode(scriptJson(""", "homeWidgets": [{"id":"w","name":"W","html":"ui/w.html","height":60}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_HOME_WIDGETS,
            errCode(
                scriptJson(
                    """, "homeWidgets": [{"id":"w","name":"W","entry":"e"},{"id":"w","name":"W2","entry":"e2"}]"""
                )
            ),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_HOME_WIDGETS,
            errCode(scriptJson(""", "homeWidgets": [${declarations(PluginManifest.MAX_HOME_WIDGETS + 1)}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_HOME_WIDGETS,
            errCode(manifestJson(extra = """, "homeWidgets": [{"id":"w","name":"W","entry":"e"}]""")),
        )
    }

    @Test
    fun `parses optional metadata fields and defaults`() {
        val defaults = ok(manifestJson())
        assertEquals("", defaults.license)
        assertEquals("", defaults.homepage)
        assertEquals("", defaults.category)
        assertTrue(defaults.tags.isEmpty())
        assertNull(defaults.maxAppVersion)
        assertEquals(PluginManifest.CURRENT_API_VERSION, defaults.apiVersion)

        val full = ok(
            manifestJson(
                extra = """,
                  "license": "GPL-3.0-or-later",
                  "homepage": "https://example.com/blur",
                  "category": "filters",
                  "tags": ["blur", "color", "blur", "  fx  "],
                  "maxAppVersion": "2.0.0",
                  "apiVersion": 1
                """
            )
        )
        assertEquals("GPL-3.0-or-later", full.license)
        assertEquals("https://example.com/blur", full.homepage)
        assertEquals("filters", full.category)
        assertEquals(listOf("blur", "color", "fx"), full.tags)
        assertEquals("2.0.0", full.maxAppVersion)
        assertEquals(1, full.apiVersion)

        val httpHome = ok(manifestJson(extra = """, "homepage": "http://example.org" """))
        assertEquals("http://example.org", httpHome.homepage)

        val explicitNulls = ok(
            manifestJson(
                extra = """, "license": null, "homepage": null, "category": null, "tags": null, "maxAppVersion": null, "apiVersion": null"""
            )
        )
        assertEquals("", explicitNulls.license)
        assertEquals("", explicitNulls.homepage)
        assertEquals("", explicitNulls.category)
        assertTrue(explicitNulls.tags.isEmpty())
        assertNull(explicitNulls.maxAppVersion)
        assertEquals(PluginManifest.CURRENT_API_VERSION, explicitNulls.apiVersion)
    }

    @Test
    fun `rejects invalid metadata fields and unsupported api version`() {
        val longLicense = "L".repeat(PluginManifest.MAX_LICENSE_LENGTH + 1)
        assertEquals(
            PluginManifestErrorCode.FIELD_TOO_LONG,
            errCode(manifestJson(extra = """, "license": "$longLicense" """)),
        )
        val longHomepage = "https://example.com/" + "a".repeat(PluginManifest.MAX_HOMEPAGE_LENGTH)
        assertEquals(
            PluginManifestErrorCode.FIELD_TOO_LONG,
            errCode(manifestJson(extra = """, "homepage": "$longHomepage" """)),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "homepage": "javascript:alert(1)" """)),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "homepage": "ftp://example.com/a" """)),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "homepage": "example.com" """)),
        )
        val longCategory = "c".repeat(PluginManifest.MAX_CATEGORY_LENGTH + 1)
        assertEquals(
            PluginManifestErrorCode.FIELD_TOO_LONG,
            errCode(manifestJson(extra = """, "category": "$longCategory" """)),
        )
        val tooManyTags = (1..PluginManifest.MAX_TAGS + 1).joinToString(",") { "\"t$it\"" }
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "tags": [$tooManyTags]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "tags": ["ok", "   "]""")),
        )
        val longTag = "t".repeat(PluginManifest.MAX_TAG_LENGTH + 1)
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "tags": ["$longTag"]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "tags": "notArray" """)),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_METADATA,
            errCode(manifestJson(extra = """, "tags": [123]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_VERSION,
            errCode(manifestJson(extra = """, "maxAppVersion": "2.0" """)),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_VERSION,
            errCode(manifestJson(extra = """, "maxAppVersion": "" """)),
        )
        assertEquals(
            PluginManifestErrorCode.UNSUPPORTED_API_VERSION,
            errCode(manifestJson(extra = """, "apiVersion": 0""")),
        )
        assertEquals(
            PluginManifestErrorCode.UNSUPPORTED_API_VERSION,
            errCode(manifestJson(extra = """, "apiVersion": 2""")),
        )
        assertEquals(
            PluginManifestErrorCode.UNSUPPORTED_API_VERSION,
            errCode(manifestJson(extra = """, "apiVersion": 1.5""")),
        )
        assertEquals(
            PluginManifestErrorCode.UNSUPPORTED_API_VERSION,
            errCode(manifestJson(extra = """, "apiVersion": "1" """)),
        )
    }

    @Test
    fun `version compatibility enforces maxAppVersion when present`() {
        val m = ok(manifestJson(extra = """, "maxAppVersion": "2.0.0" """))
        assertTrue(m.isCompatibleWith("1.12.0"))
        assertTrue(m.isCompatibleWith("1.15.3"))
        assertTrue(m.isCompatibleWith("2.0.0-beta1"))
        assertTrue(m.isCompatibleWith("2.0.0"))
        assertFalse(m.isCompatibleWith("1.11.9"))
        assertFalse(m.isCompatibleWith("2.0.1"))
        assertFalse(m.isCompatibleWith("3.0.0"))
    }

    @Test
    fun `parses description shortcut and tool paramsPath on actions tools panels dialogs`() {
        val m = ok(
            scriptJson(
                """,
                  "actions": [{"id":"run","name":"Run","description":"Run macro","shortcut":"Ctrl+Shift+R"}],
                  "tools": [{"id":"t1","name":"Tool 1","entry":"tool_main","params":"tool.params.json","description":"Custom tool","shortcut":"Alt+T"}],
                  "panels": [{"id":"p1","name":"Panel 1","entry":"panel_main","description":"Custom panel","shortcut":"Ctrl+Alt+P"}],
                  "dialogs": [{"id":"d1","name":"Dialog 1","entry":"dialog_main","description":"Custom dialog","shortcut":"Ctrl+Alt+D"}]
                """
            )
        )
        val action = m.actions.single()
        assertEquals("Run macro", action.description)
        assertEquals("Ctrl+Shift+R", action.shortcut)

        val tool = m.tools.single()
        assertEquals("tool.params.json", tool.paramsPath)
        assertEquals("Custom tool", tool.description)
        assertEquals("Alt+T", tool.shortcut)

        val panel = m.panels.single()
        assertEquals("Custom panel", panel.description)
        assertEquals("Ctrl+Alt+P", panel.shortcut)

        val dialog = m.dialogs.single()
        assertEquals("Custom dialog", dialog.description)
        assertEquals("Ctrl+Alt+D", dialog.shortcut)

        val overlongDesc = "d".repeat(PluginManifest.MAX_ITEM_DESCRIPTION_LENGTH + 1)
        assertEquals(
            PluginManifestErrorCode.INVALID_ACTIONS,
            errCode(scriptJson(""", "actions": [{"id":"a","name":"A","description":"$overlongDesc"}]""")),
        )
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","description":"$overlongDesc"}]""")
        assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","description":123}]""")

        val overlongShortcut = "K".repeat(PluginManifest.MAX_SHORTCUT_LENGTH + 1)
        val badShortcuts = listOf(
            "\"\"",
            "\"   \"",
            "\"$overlongShortcut\"",
            "\"Ctrl+\\nA\"",
            "\"Ctrl+\\tA\"",
            "\"Ctrl+\\u007fA\"",
            "\"Ctrl+画\"",
            "123",
        )
        for (bad in badShortcuts) {
            assertEquals(
                PluginManifestErrorCode.INVALID_ACTIONS,
                errCode(scriptJson(""", "actions": [{"id":"a","name":"A","shortcut":$bad}]""")),
            )
            assertRejectedByAllKinds("""[{"id":"a","name":"A","entry":"e","shortcut":$bad}]""")
        }
    }

    @Test
    fun `validates panel and dialog dimensions against range constants`() {
        assertEquals(160..420, PluginManifest.PANEL_WIDTH_RANGE)
        assertEquals(120..480, PluginManifest.PANEL_HEIGHT_RANGE)
        assertEquals(220..460, PluginManifest.DIALOG_WIDTH_RANGE)
        assertEquals(140..480, PluginManifest.DIALOG_HEIGHT_RANGE)

        // 边界值均通过
        val minOk = ok(
            scriptJson(
                """,
                  "panels": [{"id":"p","name":"P","html":"ui/p.html","width":160,"height":120}],
                  "dialogs": [{"id":"d","name":"D","html":"ui/d.html","width":220,"height":140}]
                """
            )
        )
        assertEquals(160, minOk.panels.single().width)
        assertEquals(120, minOk.panels.single().height)
        assertEquals(220, minOk.dialogs.single().width)
        assertEquals(140, minOk.dialogs.single().height)

        val maxOk = ok(
            scriptJson(
                """,
                  "panels": [{"id":"p","name":"P","html":"ui/p.html","width":420,"height":480}],
                  "dialogs": [{"id":"d","name":"D","html":"ui/d.html","width":460,"height":480}]
                """
            )
        )
        assertEquals(420, maxOk.panels.single().width)
        assertEquals(480, maxOk.panels.single().height)
        assertEquals(460, maxOk.dialogs.single().width)
        assertEquals(480, maxOk.dialogs.single().height)

        // panel 与 dialog 各自独有边界
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [{"id":"p","name":"P","html":"ui/p.html","width":159}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [{"id":"p","name":"P","html":"ui/p.html","width":421}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [{"id":"p","name":"P","html":"ui/p.html","height":119}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [{"id":"p","name":"P","html":"ui/p.html","height":481}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(scriptJson(""", "dialogs": [{"id":"d","name":"D","html":"ui/d.html","width":219}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(scriptJson(""", "dialogs": [{"id":"d","name":"D","html":"ui/d.html","width":461}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(scriptJson(""", "dialogs": [{"id":"d","name":"D","html":"ui/d.html","height":139}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_DIALOGS,
            errCode(scriptJson(""", "dialogs": [{"id":"d","name":"D","html":"ui/d.html","height":481}]""")),
        )
    }

    @Test
    fun `parses and validates optional readme path`() {
        val m = ok(manifestJson(extra = """, "readme": "docs/README.md""""))
        assertEquals("docs/README.md", m.readmePath)

        val nullReadme = ok(manifestJson(extra = """, "readme": null"""))
        assertNull(nullReadme.readmePath)

        assertEquals(
            PluginManifestErrorCode.UNSAFE_PATH,
            errCode(manifestJson(extra = """, "readme": "../secret.md"""")),
        )
        assertEquals(
            PluginManifestErrorCode.UNSAFE_PATH,
            errCode(manifestJson(extra = """, "readme": 123""")),
        )
    }

    @Test
    fun `parses and validates optional persistent settings panel`() {
        val mParams = ok(scriptJson(""", "settings": {"params": "settings.json"}"""))
        assertEquals("settings.json", mParams.settings?.paramsPath)
        assertNull(mParams.settings?.entry)
        assertNull(mParams.settings?.htmlPath)

        val mEntry = ok(scriptJson(""", "settings": {"entry": "renderSettings"}"""))
        assertEquals("renderSettings", mEntry.settings?.entry)

        val mHtml = ok(scriptJson(""", "settings": {"html": "ui/settings.html", "height": 360}"""))
        assertEquals("ui/settings.html", mHtml.settings?.htmlPath)
        assertEquals(360, mHtml.settings?.height)

        // resource_pack / shader 允许声明纯声明式 params 设置页，但拒绝 entry / html
        val mRes = ok(resourcePackJson(""", "palette": "p.rvpal", "settings": {"params": "settings.json"}"""))
        assertEquals("settings.json", mRes.settings?.paramsPath)
        assertEquals(
            PluginManifestErrorCode.INVALID_SETTINGS,
            errCode(resourcePackJson(""", "palette": "p.rvpal", "settings": {"html": "ui/s.html"}""")),
        )

        // fail-closed: 空对象、未知键、越界高度、不安全路径一律拒绝
        assertEquals(PluginManifestErrorCode.INVALID_SETTINGS, errCode(scriptJson(""", "settings": {}""")))
        assertEquals(PluginManifestErrorCode.INVALID_SETTINGS, errCode(scriptJson(""", "settings": {"params": "s.json", "unknown": 1}""")))
        assertEquals(PluginManifestErrorCode.INVALID_SETTINGS, errCode(scriptJson(""", "settings": {"html": "ui/s.html", "height": 139}""")))
        assertEquals(PluginManifestErrorCode.INVALID_SETTINGS, errCode(scriptJson(""", "settings": {"html": "ui/s.html", "height": 481}""")))
        assertEquals(PluginManifestErrorCode.INVALID_SETTINGS, errCode(scriptJson(""", "settings": {"params": "../s.json"}""")))
    }

    @Test
    fun `parses hold actions tools panels stylus opt-out and background listeners`() {
        val m = ok(
            scriptJson(
                """,
                  "actions": [
                    {"id":"hold_act","name":"Hold Action","entry":"onHoldStart","mode":"hold","onRelease":"onHoldEnd","shortcut":"H","stylus":true},
                    {"id":"hidden_stylus","name":"Tap Only","stylus":false}
                  ],
                  "tools": [{"id":"t_temp","name":"Temp Tool","entry":"toolRun","holdTemporary":true,"stylus":false}],
                  "panels": [{"id":"p_hold","name":"Hold Panel","entry":"panelRender","holdMode":true,"holdAnchor":"cursor","stylus":true}],
                  "dialogs": [{"id":"d1","name":"Dialog 1","entry":"dlgRender","stylus":false}],
                  "listeners": [{"event":"tool.changed","entry":"onToolChanged","throttleMs":150}]
                """
            ).replace("\"permissions\": [\"layer_read\", \"layer_write\"]", "\"permissions\": [\"document_meta\", \"layer_read\", \"layer_write\"]")
        )
        val holdAct = m.actions[0]
        assertEquals(PluginManifest.ACTION_MODE_HOLD, holdAct.mode)
        assertEquals("onHoldEnd", holdAct.onRelease)
        assertTrue(holdAct.stylus)
        assertFalse(m.actions[1].stylus)

        assertTrue(m.tools.single().holdTemporary)
        assertFalse(m.tools.single().stylus)

        assertTrue(m.panels.single().holdMode)
        assertEquals("cursor", m.panels.single().holdAnchor)
        assertTrue(m.panels.single().stylus)

        assertFalse(m.dialogs.single().stylus)

        assertEquals(1, m.listeners.size)
        assertEquals("tool.changed", m.listeners[0].event)
        assertEquals("onToolChanged", m.listeners[0].entry)
        assertEquals(150, m.listeners[0].throttleMs)

        // fail-closed: onRelease without hold / unknown action mode / holdAnchor without holdMode / bad listener event or missing permission
        assertEquals(
            PluginManifestErrorCode.INVALID_ACTIONS,
            errCode(scriptJson(""", "actions": [{"id":"a","name":"A","mode":"tap","onRelease":"rel"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_ACTIONS,
            errCode(scriptJson(""", "actions": [{"id":"a","name":"A","mode":"double"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_PANELS,
            errCode(scriptJson(""", "panels": [{"id":"p","name":"P","entry":"e","holdAnchor":"cursor"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_LISTENERS,
            errCode(scriptJson(""", "listeners": [{"event":"unknown.evt","entry":"fn"}]""")),
        )
        assertEquals(
            PluginManifestErrorCode.INVALID_LISTENERS,
            errCode(scriptJson(""", "listeners": [{"event":"tool.changed","entry":"fn","throttleMs":10}]""")),
        )
        val withoutDocMeta = """
            {
              "schemaVersion": 1,
              "id": "com.example.nolisten",
              "name": "No Perm",
              "version": "1.0.0",
              "minAppVersion": "1.12.0",
              "type": "script_js",
              "permissions": [],
              "script": "scripts/main.js",
              "listeners": [{"event":"tool.changed","entry":"onToolChanged"}]
            }
        """.trimIndent()
        assertEquals(PluginManifestErrorCode.INVALID_LISTENERS, errCode(withoutDocMeta))

        val extraListeners = ok(
            scriptJson(
                """
                  ,
                  "listeners": [
                    {"event":"tool.options.changed","entry":"onOptsChanged"},
                    {"event":"guide.changed","entry":"onGuideChanged"},
                    {"event":"gamepad.axes.changed","entry":"onAxes","throttleMs":50}
                  ]
                """
            ).replace("\"permissions\": [\"layer_read\", \"layer_write\"]", "\"permissions\": [\"document_meta\", \"layer_read\", \"layer_write\"]")
        )
        assertEquals(
            listOf("tool.options.changed", "guide.changed", "gamepad.axes.changed"),
            extraListeners.listeners.map { it.event },
        )
    }
}
