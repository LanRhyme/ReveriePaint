/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginParamSchemaTest.kt - 声明式参数控件模型/校验/编解码单元测试
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginParamSchemaTest {

    private val fullJson = """
        {"params":[
          {"key":"amount","type":"float","label":"Amount","default":0.5,"min":0.0,"max":1.0,"step":0.05},
          {"key":"radius","type":"int","label":"Radius","default":4,"min":1,"max":64,"step":2},
          {"key":"invert","type":"toggle","label":"Invert","default":true},
          {"key":"tint","type":"color","label":"Tint","default":"#FF8040"},
          {"key":"mode","type":"select","label":"Mode","default":"soft",
           "options":[{"value":"soft","label":"Soft"},{"value":"hard","label":"Hard"}]},
          {"key":"center","type":"point2d","label":"Center","default":[0.25,0.75]}
        ]}
    """.trimIndent()

    private fun ok(json: String): PluginParamSchema {
        val r = PluginParamSchema.parse(json)
        assertTrue("expected Ok but got $r", r is PluginParamSchemaResult.Ok)
        return (r as PluginParamSchemaResult.Ok).schema
    }

    private fun errCode(json: String): PluginParamErrorCode {
        val r = PluginParamSchema.parse(json)
        assertTrue("expected Err but got $r", r is PluginParamSchemaResult.Err)
        return (r as PluginParamSchemaResult.Err).code
    }

    @Test
    fun `parses all six control types`() {
        val s = ok(fullJson)
        assertEquals(6, s.params.size)
        assertTrue(s.byKey["amount"] is PluginParamDef.FloatSlider)
        assertTrue(s.byKey["radius"] is PluginParamDef.IntSlider)
        assertTrue(s.byKey["invert"] is PluginParamDef.Toggle)
        assertTrue(s.byKey["tint"] is PluginParamDef.Color)
        assertTrue(s.byKey["mode"] is PluginParamDef.Select)
        assertTrue(s.byKey["center"] is PluginParamDef.Point2D)
        val color = s.byKey["tint"] as PluginParamDef.Color
        assertEquals(0xFFFF8040.toInt(), color.defaultArgb)
        val point = s.byKey["center"] as PluginParamDef.Point2D
        assertEquals(0.25f, point.defaultX, 1e-6f)
        assertEquals(0.75f, point.defaultY, 1e-6f)
    }

    @Test
    fun `default values cover every key`() {
        val defaults = ok(fullJson).defaultValues()
        assertEquals(PluginParamValue.FloatVal(0.5f), defaults["amount"])
        assertEquals(PluginParamValue.IntVal(4), defaults["radius"])
        assertEquals(PluginParamValue.BoolVal(true), defaults["invert"])
        assertEquals(PluginParamValue.SelectVal("soft"), defaults["mode"])
    }

    @Test
    fun `float coercion clamps and snaps to step`() {
        val s = ok(fullJson)
        val def = s.byKey["amount"]!!
        assertEquals(PluginParamValue.FloatVal(1.0f), def.coerce(PluginParamValue.FloatVal(9f)))
        assertEquals(PluginParamValue.FloatVal(0.0f), def.coerce(PluginParamValue.FloatVal(-3f)))
        // 0.53 吸附到 0.05 步进 → 0.55
        val snapped = def.coerce(PluginParamValue.FloatVal(0.53f)) as PluginParamValue.FloatVal
        assertEquals(0.55f, snapped.value, 1e-5f)
        // 类型不符回落默认
        assertEquals(def.defaultValue(), def.coerce(PluginParamValue.BoolVal(true)))
    }

    @Test
    fun `int coercion clamps and snaps`() {
        val def = ok(fullJson).byKey["radius"]!!
        // 步进网格从 min=1 起以 2 递增 (1,3,...,63), 钳制到 max=64 后吸附回网格 → 63
        assertEquals(PluginParamValue.IntVal(63), def.coerce(PluginParamValue.IntVal(999)))
        assertEquals(PluginParamValue.IntVal(1), def.coerce(PluginParamValue.IntVal(-5)))
        // step=2 从 min=1 起: 8 → 7
        assertEquals(PluginParamValue.IntVal(7), def.coerce(PluginParamValue.IntVal(8)))
        assertEquals(PluginParamValue.IntVal(5), def.coerce(PluginParamValue.FloatVal(4.6f)))
    }

    @Test
    fun `select coercion falls back on unknown option`() {
        val def = ok(fullJson).byKey["mode"]!!
        assertEquals(PluginParamValue.SelectVal("hard"), def.coerce(PluginParamValue.SelectVal("hard")))
        assertEquals(PluginParamValue.SelectVal("soft"), def.coerce(PluginParamValue.SelectVal("nope")))
    }

    @Test
    fun `point coercion clamps both axes`() {
        val def = ok(fullJson).byKey["center"]!!
        val v = def.coerce(PluginParamValue.PointVal(2f, -1f)) as PluginParamValue.PointVal
        assertEquals(1f, v.x, 1e-6f)
        assertEquals(0f, v.y, 1e-6f)
    }

    @Test
    fun `schema coerce drops unknown keys and fills missing`() {
        val s = ok(fullJson)
        val result = s.coerce(mapOf("amount" to PluginParamValue.FloatVal(2f), "ghost" to PluginParamValue.IntVal(1)))
        assertEquals(6, result.size)
        assertEquals(PluginParamValue.FloatVal(1f), result["amount"])
        assertEquals(PluginParamValue.IntVal(4), result["radius"])
        assertTrue("ghost" !in result)
    }

    @Test
    fun `rejects invalid json and structure`() {
        assertEquals(PluginParamErrorCode.INVALID_JSON, errCode("{"))
        assertEquals(PluginParamErrorCode.INVALID_STRUCTURE, errCode("{}"))
        assertEquals(PluginParamErrorCode.INVALID_STRUCTURE, errCode("""{"params":{}}"""))
        assertEquals(PluginParamErrorCode.INVALID_STRUCTURE, errCode("""{"params":[3]}"""))
    }

    @Test
    fun `rejects bad keys duplicates and unknown types`() {
        assertEquals(PluginParamErrorCode.INVALID_KEY, errCode("""{"params":[{"key":"2bad","type":"toggle"}]}"""))
        assertEquals(
            PluginParamErrorCode.DUPLICATE_KEY,
            errCode("""{"params":[{"key":"a","type":"toggle"},{"key":"a","type":"float"}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.UNKNOWN_TYPE,
            errCode("""{"params":[{"key":"a","type":"webview"}]}"""),
        )
    }

    @Test
    fun `rejects invalid ranges defaults options colors and points`() {
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"float","min":1,"max":0}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"int","min":5,"max":5}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_OPTIONS,
            errCode("""{"params":[{"key":"a","type":"select","options":[]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_OPTIONS,
            errCode("""{"params":[{"key":"a","type":"select","options":[{"value":"x"},{"value":"x"}]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_DEFAULT,
            errCode("""{"params":[{"key":"a","type":"select","default":"z","options":[{"value":"x"}]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_COLOR,
            errCode("""{"params":[{"key":"a","type":"color","default":"red"}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_POINT,
            errCode("""{"params":[{"key":"a","type":"point2d","default":[0.5]}]}"""),
        )
    }

    @Test
    fun `too many params rejected`() {
        val arr = (0 until PluginParamSchema.MAX_PARAMS + 1).joinToString(",") {
            """{"key":"p$it","type":"toggle"}"""
        }
        assertEquals(PluginParamErrorCode.TOO_MANY_PARAMS, errCode("""{"params":[$arr]}"""))
    }

    @Test
    fun `label falls back to key and empty schema is valid`() {
        val s = ok("""{"params":[{"key":"solo","type":"toggle"}]}""")
        assertEquals("solo", s.params[0].label)
        assertTrue(PluginParamSchema.parse("""{"params":[]}""") is PluginParamSchemaResult.Ok)
    }

    @Test
    fun `value codec json roundtrip`() {
        val s = ok(fullJson)
        val values = mapOf(
            "amount" to PluginParamValue.FloatVal(0.3f),
            "radius" to PluginParamValue.IntVal(9),
            "invert" to PluginParamValue.BoolVal(false),
            "tint" to PluginParamValue.ColorVal(0x11223344),
            "mode" to PluginParamValue.SelectVal("hard"),
            "center" to PluginParamValue.PointVal(0.1f, 0.9f),
        )
        val json = PluginParamValueCodec.toJson(values)
        val restored = PluginParamValueCodec.fromJson(json, s)
        assertEquals(0.3f, (restored["amount"] as PluginParamValue.FloatVal).value, 1e-6f)
        // radius=9 在 step=2/min=1 网格上吸附到 9
        assertEquals(PluginParamValue.IntVal(9), restored["radius"])
        assertEquals(PluginParamValue.BoolVal(false), restored["invert"])
        assertEquals(PluginParamValue.ColorVal(0x11223344), restored["tint"])
        assertEquals(PluginParamValue.SelectVal("hard"), restored["mode"])
        assertEquals(PluginParamValue.PointVal(0.1f, 0.9f), restored["center"])
    }

    @Test
    fun `value codec tolerates corrupt json and unknown keys`() {
        val s = ok(fullJson)
        assertEquals(s.defaultValues(), PluginParamValueCodec.fromJson("garbage", s))
        val restored = PluginParamValueCodec.fromJson("""{"ghost":1,"amount":"notnum"}""", s)
        assertEquals(s.defaultValues(), restored)
    }

    @Test
    fun `hex color parser handles both formats and rejects junk`() {
        assertEquals(0xFF102030.toInt(), parseHexColor("#102030"))
        assertEquals(0x11223344, parseHexColor("#11223344"))
        assertEquals(0xFFABCDEF.toInt(), parseHexColor("#abcdef"))
        assertEquals(null, parseHexColor("102030"))
        assertEquals(null, parseHexColor("#12345"))
        assertEquals(null, parseHexColor("#GGGGGG"))
        assertEquals("#FF102030", PluginParamValueCodec.formatHexColor(0xFF102030.toInt()))
    }

    @Test
    fun `float without positive step is clamped but not snapped`() {
        val def = ok("""{"params":[{"key":"a","type":"float","min":0,"max":1,"step":0}]}""").byKey["a"]!!
        // step<=0 → 只钳制不吸附
        val v = def.coerce(PluginParamValue.FloatVal(0.537f)) as PluginParamValue.FloatVal
        assertEquals(0.537f, v.value, 1e-6f)
        assertEquals(PluginParamValue.FloatVal(1f), def.coerce(PluginParamValue.FloatVal(9f)))
        assertEquals(PluginParamValue.FloatVal(0f), def.coerce(PluginParamValue.FloatVal(-9f)))
        // 缺省 step 同样是 0 (不吸附)
        val noStep = ok("""{"params":[{"key":"b","type":"float","min":0,"max":1}]}""").byKey["b"]!!
        val raw = noStep.coerce(PluginParamValue.FloatVal(0.537f)) as PluginParamValue.FloatVal
        assertEquals(0.537f, raw.value, 1e-6f)
        // 负步进在解析期就被拒
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"float","min":0,"max":1,"step":-0.1}]}"""),
        )
    }

    @Test
    fun `int step below one is rejected as invalid range`() {
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"int","min":0,"max":10,"step":0}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"int","min":0,"max":10,"step":-2}]}"""),
        )
        // 小数 step 被截断为 0 后同样非法
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"int","min":0,"max":10,"step":0.5}]}"""),
        )
        // step=1 合法且不吸附
        val def = ok("""{"params":[{"key":"a","type":"int","min":0,"max":10,"step":1}]}""").byKey["a"]!!
        assertEquals(PluginParamValue.IntVal(7), def.coerce(PluginParamValue.IntVal(7)))
    }

    @Test
    fun `option count and option value length limits are enforced`() {
        val atLimit = (0 until PluginParamSchema.MAX_OPTIONS).joinToString(",") { """{"value":"v$it"}""" }
        assertTrue(
            PluginParamSchema.parse("""{"params":[{"key":"a","type":"select","options":[$atLimit]}]}""")
                is PluginParamSchemaResult.Ok,
        )
        val tooMany = (0..PluginParamSchema.MAX_OPTIONS).joinToString(",") { """{"value":"v$it"}""" }
        assertEquals(
            PluginParamErrorCode.INVALID_OPTIONS,
            errCode("""{"params":[{"key":"a","type":"select","options":[$tooMany]}]}"""),
        )
        val longValue = "v".repeat(PluginParamSchema.MAX_OPTION_VALUE_LENGTH + 1)
        assertEquals(
            PluginParamErrorCode.INVALID_OPTIONS,
            errCode("""{"params":[{"key":"a","type":"select","options":[{"value":"$longValue"}]}]}"""),
        )
        val maxValue = "v".repeat(PluginParamSchema.MAX_OPTION_VALUE_LENGTH)
        assertTrue(
            PluginParamSchema.parse("""{"params":[{"key":"a","type":"select","options":[{"value":"$maxValue"}]}]}""")
                is PluginParamSchemaResult.Ok,
        )
    }

    @Test
    fun `param label longer than limit is rejected`() {
        val longLabel = "L".repeat(PluginParamSchema.MAX_LABEL_LENGTH + 1)
        assertEquals(
            PluginParamErrorCode.INVALID_STRUCTURE,
            errCode("""{"params":[{"key":"a","type":"toggle","label":"$longLabel"}]}"""),
        )
        val maxLabel = "L".repeat(PluginParamSchema.MAX_LABEL_LENGTH)
        assertEquals(
            maxLabel,
            ok("""{"params":[{"key":"a","type":"toggle","label":"$maxLabel"}]}""").params[0].label,
        )
    }

    @Test
    fun `point2d min and max arrays must hold exactly two finite numbers`() {
        assertEquals(
            PluginParamErrorCode.INVALID_POINT,
            errCode("""{"params":[{"key":"a","type":"point2d","min":[0],"max":[1,1]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_POINT,
            errCode("""{"params":[{"key":"a","type":"point2d","min":[0,0],"max":[1]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_POINT,
            errCode("""{"params":[{"key":"a","type":"point2d","min":[0,0,0],"max":[1,1]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_POINT,
            errCode("""{"params":[{"key":"a","type":"point2d","min":[],"max":[1,1]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_POINT,
            errCode("""{"params":[{"key":"a","type":"point2d","min":["a","b"],"max":[1,1]}]}"""),
        )
        // min > max (任一轴) 判为区间非法
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"point2d","min":[1,1],"max":[0,0]}]}"""),
        )
        assertEquals(
            PluginParamErrorCode.INVALID_RANGE,
            errCode("""{"params":[{"key":"a","type":"point2d","min":[0,1],"max":[1,0]}]}"""),
        )
    }

    @Test
    fun `value codec rejects type mismatches and falls back to defaults`() {
        val toggle = ok("""{"params":[{"key":"flag","type":"toggle","default":false}]}""")
        // 字符串 "true" 不是 Boolean → 回落默认 false
        assertEquals(
            PluginParamValue.BoolVal(false),
            PluginParamValueCodec.fromJson("""{"flag":"true"}""", toggle)["flag"],
        )
        // 数字同样不是 Boolean
        assertEquals(
            PluginParamValue.BoolVal(false),
            PluginParamValueCodec.fromJson("""{"flag":1}""", toggle)["flag"],
        )
        // 真布尔正常解码
        assertEquals(
            PluginParamValue.BoolVal(true),
            PluginParamValueCodec.fromJson("""{"flag":true}""", toggle)["flag"],
        )

        val s = ok(fullJson)
        // point2d 数组长度为 3 → 丢弃并回落默认
        assertEquals(
            PluginParamValue.PointVal(0.25f, 0.75f),
            PluginParamValueCodec.fromJson("""{"center":[0.1,0.2,0.3]}""", s)["center"],
        )
        // point2d 不是数组 → 回落默认
        assertEquals(
            PluginParamValue.PointVal(0.25f, 0.75f),
            PluginParamValueCodec.fromJson("""{"center":{"x":1,"y":2}}""", s)["center"],
        )
        // 长度为 2 时正常解码
        assertEquals(
            PluginParamValue.PointVal(0.1f, 0.9f),
            PluginParamValueCodec.fromJson("""{"center":[0.1,0.9]}""", s)["center"],
        )
    }
}