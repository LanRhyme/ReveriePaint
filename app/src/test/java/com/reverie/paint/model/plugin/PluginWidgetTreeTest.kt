/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetTreeTest.kt - 插件受限控件树协议解析/校验单元测试
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginWidgetTreeTest {

    private val fullJson = """
        {
          "title": "反色滤镜",
          "items": [
            {"type":"section","label":"基础","items":[
              {"type":"text","label":"说明","value":"任意文本"},
              {"type":"button","id":"invert","label":"反色"}
            ]},
            {"type":"slider","id":"amount","label":"强度","value":0.5,"min":0.0,"max":1.0,"step":0.05},
            {"type":"toggle","id":"keepAlpha","label":"保留透明","value":true},
            {"type":"select","id":"mode","label":"模式","value":0,"options":["正常","正片叠底"]},
            {"type":"color","id":"tint","label":"色调","value":"#FF8A65"},
            {"type":"spacer"}
          ]
        }
    """.trimIndent()

    private fun ok(json: String): PluginWidgetTree {
        val r = PluginWidgetTreeParser.parse(json)
        assertTrue("expected Ok but got $r", r is PluginWidgetTreeResult.Ok)
        return (r as PluginWidgetTreeResult.Ok).tree
    }

    private fun errCode(json: String): PluginWidgetTreeError {
        val r = PluginWidgetTreeParser.parse(json)
        assertTrue("expected Err but got $r", r is PluginWidgetTreeResult.Err)
        return (r as PluginWidgetTreeResult.Err).code
    }

    /** 构造 depth 层嵌套 section, 最内层放一个 spacer */
    private fun nestedJson(depth: Int): String {
        var inner = """{"type":"spacer"}"""
        repeat(depth) { inner = """{"type":"section","label":"L$it","items":[$inner]}""" }
        return """{"items":[$inner]}"""
    }

    // ---------- 正例 ----------

    @Test
    fun `parses all eight node types`() {
        val tree = ok(fullJson)
        assertEquals("反色滤镜", tree.title)
        assertEquals(6, tree.items.size)

        val section = tree.items[0] as PluginWidgetSection
        assertEquals("基础", section.label)
        assertEquals(2, section.items.size)
        val text = section.items[0] as PluginWidgetText
        assertEquals("说明", text.label)
        assertEquals("任意文本", text.value)
        val button = section.items[1] as PluginWidgetButton
        assertEquals("invert", button.id)
        assertEquals("反色", button.label)

        val slider = tree.items[1] as PluginWidgetSlider
        assertEquals("amount", slider.id)
        assertEquals(0.5, slider.value, 1e-9)
        assertEquals(0.0, slider.min, 1e-9)
        assertEquals(1.0, slider.max, 1e-9)
        assertEquals(0.05, slider.step, 1e-9)

        val toggle = tree.items[2] as PluginWidgetToggle
        assertEquals("keepAlpha", toggle.id)
        assertTrue(toggle.value)

        val select = tree.items[3] as PluginWidgetSelect
        assertEquals("mode", select.id)
        assertEquals(0, select.value)
        assertEquals(listOf("正常", "正片叠底"), select.options)

        val color = tree.items[4] as PluginWidgetColor
        assertEquals("tint", color.id)
        assertEquals("#FF8A65", color.value)

        assertSame(PluginWidgetSpacer, tree.items[5])
    }

    @Test
    fun `title is optional`() {
        assertNull(ok("""{"items":[]}""").title)
    }

    @Test
    fun `title of exactly 60 chars is accepted`() {
        val title = "t".repeat(60)
        assertEquals(title, ok("""{"title":"$title","items":[]}""").title)
    }

    @Test
    fun `empty top level items array is accepted`() {
        assertTrue(ok("""{"items":[]}""").items.isEmpty())
    }

    @Test
    fun `unknown extra fields are ignored`() {
        val tree = ok("""{"items":[{"type":"spacer","foo":1}],"bar":"x"}""")
        assertEquals(1, tree.items.size)
    }

    @Test
    fun `label of exactly 100 chars is accepted`() {
        val label = "L".repeat(100)
        val tree = ok("""{"items":[{"type":"text","label":"$label","value":"v"}]}""")
        assertEquals(label, (tree.items[0] as PluginWidgetText).label)
    }

    @Test
    fun `text value of exactly 500 chars is accepted`() {
        val value = "v".repeat(500)
        val tree = ok("""{"items":[{"type":"text","label":"l","value":"$value"}]}""")
        assertEquals(value, (tree.items[0] as PluginWidgetText).value)
    }

    @Test
    fun `slider value at both bounds is accepted`() {
        val low = ok("""{"items":[{"type":"slider","id":"a","label":"l","value":0,"min":0,"max":1,"step":0.1}]}""")
        assertEquals(0.0, (low.items[0] as PluginWidgetSlider).value, 1e-9)
        val high = ok("""{"items":[{"type":"slider","id":"a","label":"l","value":1,"min":0,"max":1,"step":0.1}]}""")
        assertEquals(1.0, (high.items[0] as PluginWidgetSlider).value, 1e-9)
    }

    @Test
    fun `select with 16 options and last index is accepted`() {
        val options = (0 until 16).joinToString(",") { "\"opt$it\"" }
        val tree = ok("""{"items":[{"type":"select","id":"s","label":"l","value":15,"options":[$options]}]}""")
        val select = tree.items[0] as PluginWidgetSelect
        assertEquals(16, select.options.size)
        assertEquals(15, select.value)
    }

    @Test
    fun `spacer needs no label and may carry one`() {
        assertSame(PluginWidgetSpacer, ok("""{"items":[{"type":"spacer"}]}""").items[0])
        assertSame(PluginWidgetSpacer, ok("""{"items":[{"type":"spacer","label":"间隙"}]}""").items[0])
    }

    @Test
    fun `nesting of exactly four levels is accepted`() {
        val tree = ok(nestedJson(3))
        var node = tree.items[0]
        repeat(3) { node = (node as PluginWidgetSection).items[0] }
        assertSame(PluginWidgetSpacer, node)
    }

    @Test
    fun `exactly 64 nodes including nested ones are accepted`() {
        val children = (0 until 63).joinToString(",") { """{"type":"spacer"}""" }
        val json = """{"items":[{"type":"section","label":"l","items":[$children]}]}"""
        assertEquals(1, ok(json).items.size)
    }

    // ---------- 顶层结构 ----------

    @Test
    fun `root must be an object`() {
        assertEquals(PluginWidgetTreeError.NOT_OBJECT, errCode("""[{"type":"spacer"}]"""))
        assertEquals(PluginWidgetTreeError.NOT_OBJECT, errCode(""""text""""))
        assertEquals(PluginWidgetTreeError.NOT_OBJECT, errCode("123"))
        assertEquals(PluginWidgetTreeError.NOT_OBJECT, errCode("null"))
    }

    @Test
    fun `malformed json is rejected`() {
        assertEquals(PluginWidgetTreeError.INVALID_JSON, errCode("""{"items":["""))
        assertEquals(PluginWidgetTreeError.INVALID_JSON, errCode("""{"items":[1,2"""))
        assertEquals(PluginWidgetTreeError.INVALID_JSON, errCode("""{"items":[]"""))
        // 裸文本不是合法 JSON 值, tokener 会当成字符串根节点, 归入 NOT_OBJECT
        assertEquals(PluginWidgetTreeError.NOT_OBJECT, errCode("not json at all"))
    }

    @Test
    fun `title must be a string of at most 60 chars`() {
        assertEquals(PluginWidgetTreeError.BAD_TITLE, errCode("""{"title":123,"items":[]}"""))
        assertEquals(PluginWidgetTreeError.BAD_TITLE, errCode("""{"title":"${"t".repeat(61)}","items":[]}"""))
    }

    @Test
    fun `items must be an array`() {
        assertEquals(PluginWidgetTreeError.BAD_ITEMS, errCode("{}"))
        assertEquals(PluginWidgetTreeError.BAD_ITEMS, errCode("""{"items":{}}"""))
        assertEquals(PluginWidgetTreeError.BAD_ITEMS, errCode("""{"items":"x"}"""))
    }

    @Test
    fun `every node must be an object`() {
        assertEquals(PluginWidgetTreeError.BAD_NODE, errCode("""{"items":[1]}"""))
        assertEquals(PluginWidgetTreeError.BAD_NODE, errCode("""{"items":["spacer"]}"""))
        assertEquals(PluginWidgetTreeError.BAD_NODE, errCode("""{"items":[null]}"""))
    }

    // ---------- 规模 ----------

    @Test
    fun `more than 64 nodes is rejected`() {
        val nodes = (0 until 65).joinToString(",") { """{"type":"spacer"}""" }
        assertEquals(PluginWidgetTreeError.TOO_MANY_NODES, errCode("""{"items":[$nodes]}"""))
    }

    @Test
    fun `nested nodes count towards the 64 limit`() {
        val children = (0 until 64).joinToString(",") { """{"type":"spacer"}""" }
        val json = """{"items":[{"type":"section","label":"l","items":[$children]}]}"""
        assertEquals(PluginWidgetTreeError.TOO_MANY_NODES, errCode(json))
    }

    @Test
    fun `nesting deeper than four levels is rejected`() {
        assertEquals(PluginWidgetTreeError.TOO_DEEP, errCode(nestedJson(4)))
    }

    // ---------- type ----------

    @Test
    fun `unknown or missing type is rejected`() {
        assertEquals(PluginWidgetTreeError.UNKNOWN_TYPE, errCode("""{"items":[{"type":"video","label":"l"}]}"""))
        assertEquals(PluginWidgetTreeError.UNKNOWN_TYPE, errCode("""{"items":[{"label":"l"}]}"""))
        assertEquals(PluginWidgetTreeError.UNKNOWN_TYPE, errCode("""{"items":[{"type":7,"label":"l"}]}"""))
        assertEquals(PluginWidgetTreeError.UNKNOWN_TYPE, errCode("""{"items":[{"type":"Slider","id":"a","label":"l"}]}"""))
    }

    // ---------- id ----------

    @Test
    fun `id is required for value bearing controls`() {
        assertEquals(PluginWidgetTreeError.BAD_ID, errCode("""{"items":[{"type":"button","label":"l"}]}"""))
        assertEquals(
            PluginWidgetTreeError.BAD_ID,
            errCode("""{"items":[{"type":"toggle","label":"l","value":true}]}"""),
        )
    }

    @Test
    fun `id must be an ascii identifier`() {
        assertEquals(
            PluginWidgetTreeError.BAD_ID,
            errCode("""{"items":[{"type":"button","id":"反色","label":"l"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_ID,
            errCode("""{"items":[{"type":"button","id":"1st","label":"l"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_ID,
            errCode("""{"items":[{"type":"button","id":"a-b","label":"l"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_ID,
            errCode("""{"items":[{"type":"button","id":12,"label":"l"}]}"""),
        )
    }

    @Test
    fun `id longer than 64 chars is rejected`() {
        val id = "a".repeat(65)
        assertEquals(
            PluginWidgetTreeError.BAD_ID,
            errCode("""{"items":[{"type":"button","id":"$id","label":"l"}]}"""),
        )
    }

    @Test
    fun `ids must be unique across the whole tree`() {
        val json = """
            {"items":[
              {"type":"button","id":"dup","label":"l"},
              {"type":"section","label":"s","items":[{"type":"button","id":"dup","label":"l"}]}
            ]}
        """.trimIndent()
        assertEquals(PluginWidgetTreeError.DUPLICATE_ID, errCode(json))
    }

    // ---------- label ----------

    @Test
    fun `label is required for non spacer nodes`() {
        assertEquals(PluginWidgetTreeError.BAD_LABEL, errCode("""{"items":[{"type":"text","value":"v"}]}"""))
        assertEquals(
            PluginWidgetTreeError.BAD_LABEL,
            errCode("""{"items":[{"type":"section","items":[{"type":"spacer"}]}]}"""),
        )
    }

    @Test
    fun `label must be a non blank string`() {
        assertEquals(
            PluginWidgetTreeError.BAD_LABEL,
            errCode("""{"items":[{"type":"text","label":"","value":"v"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_LABEL,
            errCode("""{"items":[{"type":"text","label":"   ","value":"v"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_LABEL,
            errCode("""{"items":[{"type":"text","label":42,"value":"v"}]}"""),
        )
    }

    @Test
    fun `label longer than 100 chars is rejected`() {
        val label = "L".repeat(101)
        assertEquals(
            PluginWidgetTreeError.BAD_LABEL,
            errCode("""{"items":[{"type":"text","label":"$label","value":"v"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_LABEL,
            errCode("""{"items":[{"type":"spacer","label":"$label"}]}"""),
        )
    }

    // ---------- slider ----------

    @Test
    fun `slider requires min less than max`() {
        assertEquals(
            PluginWidgetTreeError.BAD_RANGE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":0.5,"min":1,"max":1,"step":0.1}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_RANGE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":0.5,"min":2,"max":1,"step":0.1}]}"""),
        )
    }

    @Test
    fun `slider step must be positive`() {
        assertEquals(
            PluginWidgetTreeError.BAD_RANGE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":0.5,"min":0,"max":1,"step":0}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_RANGE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":0.5,"min":0,"max":1,"step":-0.1}]}"""),
        )
    }

    @Test
    fun `slider value out of range is an error not clamped`() {
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":1.5,"min":0,"max":1,"step":0.1}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":-0.1,"min":0,"max":1,"step":0.1}]}"""),
        )
    }

    @Test
    fun `slider numeric fields must be numbers`() {
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":"0.5","min":0,"max":1,"step":0.1}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":0.5,"max":1,"step":0.1}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"slider","id":"a","label":"l","value":true,"min":0,"max":1,"step":0.1}]}"""),
        )
    }

    // ---------- toggle ----------

    @Test
    fun `toggle value must be a boolean`() {
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"toggle","id":"a","label":"l","value":1}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"toggle","id":"a","label":"l","value":"true"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"toggle","id":"a","label":"l"}]}"""),
        )
    }

    // ---------- select ----------

    @Test
    fun `select options must be an array of 1 to 16 entries`() {
        assertEquals(
            PluginWidgetTreeError.BAD_OPTIONS,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_OPTIONS,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0,"options":"x"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_OPTIONS,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0,"options":[]}]}"""),
        )
        val seventeen = (0 until 17).joinToString(",") { "\"o$it\"" }
        assertEquals(
            PluginWidgetTreeError.BAD_OPTIONS,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0,"options":[$seventeen]}]}"""),
        )
    }

    @Test
    fun `select options must be non blank strings of at most 60 chars`() {
        assertEquals(
            PluginWidgetTreeError.BAD_OPTIONS,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0,"options":[""]}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_OPTIONS,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0,"options":[1]}]}"""),
        )
        val long = "o".repeat(61)
        assertEquals(
            PluginWidgetTreeError.BAD_OPTIONS,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0,"options":["$long"]}]}"""),
        )
    }

    @Test
    fun `select value must be an in range integer index`() {
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":2,"options":["x","y"]}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":-1,"options":["x","y"]}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":0.5,"options":["x","y"]}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"select","id":"a","label":"l","value":"0","options":["x","y"]}]}"""),
        )
    }

    // ---------- color ----------

    @Test
    fun `color value must match six hex digits`() {
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"color","id":"a","label":"l","value":"#FFF"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"color","id":"a","label":"l","value":"FF8A65"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"color","id":"a","label":"l","value":"#GGGGGG"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"color","id":"a","label":"l","value":"#FF8A650"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"color","id":"a","label":"l","value":16750053}]}"""),
        )
    }

    @Test
    fun `lowercase hex color is accepted`() {
        val tree = ok("""{"items":[{"type":"color","id":"a","label":"l","value":"#ff8a65"}]}""")
        assertEquals("#ff8a65", (tree.items[0] as PluginWidgetColor).value)
    }

    // ---------- text ----------

    @Test
    fun `text value longer than 500 chars is rejected`() {
        val value = "v".repeat(501)
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"text","label":"l","value":"$value"}]}"""),
        )
    }

    @Test
    fun `text value must be a string`() {
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"text","label":"l","value":12}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_VALUE,
            errCode("""{"items":[{"type":"text","label":"l"}]}"""),
        )
    }

    // ---------- section ----------

    @Test
    fun `section items must be a non empty array`() {
        assertEquals(
            PluginWidgetTreeError.BAD_SECTION,
            errCode("""{"items":[{"type":"section","label":"l"}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_SECTION,
            errCode("""{"items":[{"type":"section","label":"l","items":[]}]}"""),
        )
        assertEquals(
            PluginWidgetTreeError.BAD_SECTION,
            errCode("""{"items":[{"type":"section","label":"l","items":{}}]}"""),
        )
    }

    // ---------- 扩展布局与组件 (Track A) ----------

    @Test
    fun `parses extended layouts widgets and canvas`() {
        val rgba1x1 = "AAAA" // 3 bytes -> invalid for 1x1 (needs 4)
        assertEquals(
            PluginWidgetTreeError.BAD_CANVAS,
            errCode("""{"items":[{"type":"canvas","height":60,"pixelWidth":1,"pixelHeight":1,"pixelsBase64":"$rgba1x1"}]}"""),
        )
        val valid1x1 = "/wAA/w==" // 4 bytes RGBA in base64 (8 chars with "==" padding -> 4 bytes)
        val json = """
            {
              "title": "扩展面板",
              "width": 240,
              "items": [
                {"type":"tabs","id":"tab","options":["基础","高级"],"value":1},
                {"type":"divider"},
                {"type":"card","title":"分组","items":[
                  {"type":"input","id":"name","label":"名称","value":"草稿","placeholder":"输入名称"},
                  {"type":"progress","label":"进度","value":0.4,"valueText":"40%"},
                  {"type":"badge","label":"状态","value":"就绪","tone":"warning"}
                ]},
                {"type":"row","gap":8,"equal":true,"items":[
                  {"type":"button","id":"cancel","label":"重置","style":"danger"},
                  {"type":"button","id":"apply","label":"应用","style":"primary"}
                ]},
                {"type":"grid","columns":2,"gap":4,"items":[
                  {"type":"text","label":"A","value":"1"},
                  {"type":"text","label":"B","value":"2"}
                ]},
                {"type":"column","gap":4,"items":[
                  {"type":"swatches","id":"sw","label":"色卡","colors":["#FF0000","#00FF00","#0000FF"],"selected":1,"columns":3}
                ]},
                {"type":"canvas","id":"pad","label":"画板","width":200,"height":100,"background":"#1E1E22","liveDrag":true,
                 "pixelWidth":1,"pixelHeight":1,"pixelsBase64":"/wAA/w==",
                 "commands":[
                   {"type":"rect","x":2,"y":2,"w":20,"h":10,"color":"#FF8A65","fill":true,"radius":4},
                   {"type":"circle","cx":30,"cy":30,"r":8,"color":"#FFFFFFFF","fill":false,"strokeWidth":2},
                   {"type":"line","x1":0,"y1":0,"x2":50,"y2":50,"color":"#88AABB"},
                   {"type":"path","points":[[0,0],[10,20],[20,10]],"color":"#AABBCC","closed":true},
                   {"type":"arc","cx":60,"cy":40,"r":12,"startAngle":0,"sweepAngle":180,"color":"#CCDDEE"},
                   {"type":"gradientRect","x":10,"y":60,"w":80,"h":20,"colors":["#112233","#445566"],"angle":90,"radius":6},
                   {"type":"text","x":12,"y":18,"text":"Hi","color":"#FFFFFF","size":12,"align":"center"}
                 ]}
              ]
            }
        """.trimIndent()
        val tree = ok(json)
        assertEquals(240, tree.width)
        assertEquals(7, tree.items.size)
        val tabs = tree.items[0] as PluginWidgetTabs
        assertEquals(1, tabs.value)
        assertSame(PluginWidgetDivider, tree.items[1])
        val card = tree.items[2] as PluginWidgetCard
        assertEquals("分组", card.title)
        assertEquals(3, card.items.size)
        val row = tree.items[3] as PluginWidgetRow
        assertEquals("danger", (row.items[0] as PluginWidgetButton).style)
        assertEquals("primary", (row.items[1] as PluginWidgetButton).style)
        val grid = tree.items[4] as PluginWidgetGrid
        assertEquals(2, grid.columns)
        val col = tree.items[5] as PluginWidgetColumn
        val sw = col.items[0] as PluginWidgetSwatches
        assertEquals(1, sw.selected)
        val canvas = tree.items[6] as PluginWidgetCanvas
        assertEquals(7, canvas.commands.size)
        assertTrue(canvas.liveDrag)
        assertEquals("/wAA/w==", canvas.pixelsBase64)
        assertEquals(valid1x1, canvas.pixelsBase64)
    }

    @Test
    fun `rejects invalid layout width grid columns and canvas bounds`() {
        assertEquals(160, ok("""{"width":160,"items":[]}""").width)
        assertEquals(420, ok("""{"width":420,"items":[]}""").width)
        assertEquals(PluginWidgetTreeError.BAD_LAYOUT, errCode("""{"width":159,"items":[]}"""))
        assertEquals(PluginWidgetTreeError.BAD_LAYOUT, errCode("""{"width":421,"items":[]}"""))
        assertEquals(PluginWidgetTreeError.BAD_LAYOUT, errCode("""{"width":100,"items":[]}"""))
        assertEquals(PluginWidgetTreeError.BAD_LAYOUT, errCode("""{"width":180.5,"items":[]}"""))
        assertEquals(PluginWidgetTreeError.BAD_LAYOUT, errCode("""{"items":[{"type":"grid","columns":1,"items":[{"type":"spacer"}]}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_LAYOUT, errCode("""{"items":[{"type":"row","items":[]}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"button","id":"b","label":"B","style":"ghost"}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"progress","label":"P","value":1.5}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"badge","label":"B","value":"ok","tone":"fatal"}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_OPTIONS, errCode("""{"items":[{"type":"tabs","id":"t","options":["onlyOne"],"value":0}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"swatches","id":"s","colors":["#FFF"]}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_CANVAS, errCode("""{"items":[{"type":"canvas","height":10}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_CANVAS, errCode("""{"items":[{"type":"canvas","height":60,"pixelWidth":1,"pixelHeight":1,"pixelsBase64":"bad!"}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_CANVAS, errCode("""{"items":[{"type":"canvas","height":60,"commands":[{"type":"path","points":[[0,0]],"color":"#FFFFFF"}]}]}"""))
    }

    @Test
    fun `rejects tree json over the size limit`() {
        // 上限按字符数卡 (MAX_TREE_JSON_BYTES = 512 KiB); 构造一个刚好超限的合法结构
        val padding = "x".repeat(PluginWidgetTreeParser.MAX_TREE_JSON_BYTES)
        val json = """{"title":"t","items":[{"type":"text","label":"L","value":"$padding"}]}"""
        assertTrue(json.length > PluginWidgetTreeParser.MAX_TREE_JSON_BYTES)
        assertEquals(PluginWidgetTreeError.INVALID_JSON, errCode(json))
    }

    @Test
    fun `parses all 12 extended widget types and collapsedStatus`() {
        val json = """
            {
              "title": "Extended Studio",
              "collapsedStatus": {
                "text": "42%",
                "subText": "Running",
                "badge": "AI",
                "color": "#4CAF50",
                "progress": 0.42,
                "progressColor": "#81C784"
              },
              "items": [
                {"type":"stepper","id":"st","label":"Count","value":4,"min":1,"max":10,"step":1,"unit":"px"},
                {"type":"range_slider","id":"rs","label":"Range","low":0.2,"high":0.8,"min":0,"max":1,"step":0.05,"unit":"%"},
                {"type":"chips","id":"ch","label":"Tags","options":["Ink","Wash","Noise"],"selected":[0,2],"multi":true},
                {"type":"dropdown","id":"dd","label":"Blend","options":["Normal","Multiply","Screen"],"value":1},
                {"type":"collapsible","id":"cl","title":"Advanced","expanded":true,"items":[
                  {"type":"callout","title":"Tip","text":"Check pressure curve","tone":"info"},
                  {"type":"stat","label":"FPS","value":"120","delta":"+5%","tone":"accent"},
                  {"type":"kv","items":[{"key":"Engine","value":"Krita"},{"key":"Depth","value":"8bit"}]}
                ]},
                {"type":"textarea","id":"ta","label":"Notes","value":"hello","placeholder":"Write...","lines":4,"maxLength":800},
                {"type":"icon_button","id":"ib","icon":"pkg:icons/wand.png","label":"Wand","style":"primary","active":true},
                {"type":"curve","id":"cv","label":"Tone","points":[[0,0],[0.5,0.75],[1,1]],"height":140},
                {"type":"angle","id":"ag","label":"Angle","value":135,"step":5}
              ]
            }
        """.trimIndent()

        val tree = ok(json)
        assertEquals("42%", tree.collapsedStatus?.text)
        assertEquals("Running", tree.collapsedStatus?.subText)
        assertEquals("AI", tree.collapsedStatus?.badge)
        assertEquals("#4CAF50", tree.collapsedStatus?.color)
        assertEquals(0.42f, tree.collapsedStatus?.progress ?: -1f, 0.001f)
        assertEquals(9, tree.items.size)

        val stepper = tree.items[0] as PluginWidgetStepper
        assertEquals("px", stepper.unit)
        val range = tree.items[1] as PluginWidgetRangeSlider
        assertEquals(0.2, range.low, 0.001)
        assertEquals(0.8, range.high, 0.001)
        val chips = tree.items[2] as PluginWidgetChips
        assertEquals(listOf(0, 2), chips.selected)
        val dd = tree.items[3] as PluginWidgetDropdown
        assertEquals(1, dd.value)
        val coll = tree.items[4] as PluginWidgetCollapsible
        assertEquals(true, coll.expanded)
        assertEquals(3, coll.items.size)
        assertEquals("info", (coll.items[0] as PluginWidgetCallout).tone)
        assertEquals("120", (coll.items[1] as PluginWidgetStat).value)
        assertEquals(2, (coll.items[2] as PluginWidgetKv).items.size)
        val ta = tree.items[5] as PluginWidgetTextarea
        assertEquals(4, ta.lines)
        val ib = tree.items[6] as PluginWidgetIconButton
        assertEquals("pkg:icons/wand.png", ib.icon)
        assertTrue(ib.active)
        val cv = tree.items[7] as PluginWidgetCurve
        assertEquals(3, cv.points.size)
        val ag = tree.items[8] as PluginWidgetAngle
        assertEquals(135.0, ag.value, 0.001)
    }

    @Test
    fun `rejects invalid extended widgets and collapsedStatus`() {
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"collapsedStatus":{"progress":1.5},"items":[]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"stepper","id":"s","label":"S","value":12,"min":0,"max":10}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"range_slider","id":"r","label":"R","low":0.8,"high":0.2,"min":0,"max":1}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"chips","id":"c","options":["A","B"],"selected":[0,1],"multi":false}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"icon_button","id":"i","icon":"pkg:../evil.png"}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"curve","id":"cv","points":[[0,0],[0.5,0.5],[0.4,0.8]]}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_VALUE, errCode("""{"items":[{"type":"angle","id":"a","label":"A","value":365}]}"""))
        assertEquals(PluginWidgetTreeError.BAD_LAYOUT, errCode("""{"items":[{"type":"collapsible","title":"Empty","items":[]}]}"""))
    }
}
