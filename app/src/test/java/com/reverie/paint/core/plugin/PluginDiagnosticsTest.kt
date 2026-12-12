/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginDiagnosticsTest.kt - 插件结构化日志行格式化单元测试 (引号/转义规则)
 */
package com.reverie.paint.core.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginDiagnosticsTest {

    private val tsPrefix = Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} """)

    /** 断言行首带时间戳前缀, 并返回时间戳之后的正文 */
    private fun body(event: String, vararg kv: Pair<String, Any?>): String {
        val line = PluginDiagnostics.format(event, kv.toList())
        val m = tsPrefix.find(line) ?: error("missing timestamp prefix in: $line")
        return line.substring(m.value.length)
    }

    @Test
    fun `format prefixes event with timestamp and keeps pair order`() {
        assertEquals("plugin_load", body("plugin_load"))
        assertEquals("ev z=1 a=2 m=3", body("ev", "z" to 1, "a" to 2, "m" to 3))
    }

    @Test
    fun `plain values are not quoted`() {
        assertEquals("ev a=1 b=true c=ok", body("ev", "a" to 1, "b" to true, "c" to "ok"))
    }

    @Test
    fun `values with spaces equals signs or quotes are quoted`() {
        assertEquals("ev a=\"x y\"", body("ev", "a" to "x y"))
        assertEquals("ev b=\"k=v\"", body("ev", "b" to "k=v"))
        // 内层双引号转义
        assertEquals("ev c=\"say \\\"hi\\\"\"", body("ev", "c" to "say \"hi\""))
        // 空格 + 引号组合
        assertEquals("ev d=\"a \\\"b\\\" c\"", body("ev", "d" to "a \"b\" c"))
    }

    @Test
    fun `null and empty values`() {
        assertEquals("ev a=null b=\"\"", body("ev", "a" to null, "b" to ""))
    }

    @Test
    fun `newlines and carriage returns are escaped onto a single line`() {
        val out = body("ev", "a" to "line1\nline2", "b" to "x\r\ny")
        // 不含空格/引号/等号时保持裸值, 换行已被替换成字面量 \n \r
        assertEquals("ev a=line1\\nline2 b=x\\r\\ny", out)
        assertTrue("raw newline leaked into log line", '\n' !in out)
        assertTrue("raw carriage return leaked into log line", '\r' !in out)
    }

    @Test
    fun `escaped newline value that also has a space gets quoted`() {
        assertEquals("ev c=\"x y\\nz\"", body("ev", "c" to "x y\nz"))
    }

    @Test
    fun `log without init does not throw`() {
        PluginDiagnostics.log("unit_test_event", "k" to "v")
    }
}
