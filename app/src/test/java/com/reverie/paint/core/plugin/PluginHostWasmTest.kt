/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostWasmTest.kt - wasm.run 参数校验、路径沙盒与边界条件单元测试
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.model.PLUGIN_METHOD_PERMISSIONS
import com.reverie.paint.model.plugin.PluginManifest
import com.reverie.paint.model.plugin.PluginManifestResult
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.Base64

class PluginHostWasmTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val pluginId = "com.example.hybrid"

    private fun makePlugin(dir: File = tempFolder.newFolder("plugin")): InstalledPlugin {
        val manifestJson = """
            {
              "id": "$pluginId",
              "name": "Hybrid",
              "version": "1.0.0",
              "minAppVersion": "1.0.0",
              "type": "script_js",
              "author": "Test",
              "description": "Test",
              "script": "main.js",
              "permissions": ["document_meta"]
            }
        """.trimIndent()
        val parsed = PluginManifest.parse(manifestJson) as PluginManifestResult.Ok
        return InstalledPlugin(
            id = pluginId,
            manifest = parsed.manifest,
            dir = dir,
            enabled = true,
            granted = setOf(PluginPermission.DOCUMENT_META),
            installedAt = 1L,
            storedVersion = "1.0.0",
            loadError = null,
        )
    }

    private fun runWithJvmBase64(
        plugin: InstalledPlugin?,
        args: JSONObject,
        executor: WasmBytesExecutor,
    ): JSONObject {
        val raw = executeWasmRun(
            pluginId = pluginId,
            plugin = plugin,
            args = args,
            decodeBase64 = { Base64.getMimeDecoder().decode(it) },
            encodeBase64 = { Base64.getEncoder().encodeToString(it) },
            executor = executor,
        )
        return JSONObject(raw)
    }

    private fun writeWasm(dir: File, rel: String, bytes: ByteArray = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00)): File {
        val f = File(dir, rel)
        f.parentFile?.mkdirs()
        f.writeBytes(bytes)
        return f
    }

    @Test
    fun `wasm_run is registered in PluginHostMethods and permission table`() {
        assertTrue(PluginHostMethods.handlerFor("wasm.run") != null)
        assertEquals(PluginPermission.DOCUMENT_META, PLUGIN_METHOD_PERMISSIONS["wasm.run"])
    }

    @Test
    fun `happy path decodes base64, invokes executor with defaults, and encodes output`() {
        val plugin = makePlugin()
        val expectedWasm = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00)
        writeWasm(plugin.dir, "wasm/invert.wasm", expectedWasm)

        val inputPixels = byteArrayOf(
            10, 20, 30, 40,
            50, 60, 70, 80,
        )
        val b64 = Base64.getEncoder().encodeToString(inputPixels)
        var capturedPluginId = ""
        var capturedEntry = ""
        var capturedW = -1
        var capturedH = -1
        var capturedParams = ""
        var capturedMaxPixels = -1L
        var capturedTimeout = -1L
        var capturedWasm = byteArrayOf()

        val resp = runWithJvmBase64(
            plugin,
            JSONObject()
                .put("module", "wasm/invert.wasm")
                .put("width", 2)
                .put("height", 1)
                .put("data", b64),
            executor = { pId, wasm, entry, rgba, w, h, params, maxPx, timeout ->
                capturedPluginId = pId
                capturedWasm = wasm
                capturedEntry = entry
                capturedW = w
                capturedH = h
                capturedParams = params
                capturedMaxPixels = maxPx
                capturedTimeout = timeout
                for (i in rgba.indices) rgba[i] = (rgba[i].toInt() xor 0xFF).toByte()
                ""
            },
        )

        assertTrue(resp.getBoolean("ok"))
        assertEquals(pluginId, capturedPluginId)
        assertArrayEquals(expectedWasm, capturedWasm)
        assertEquals("process", capturedEntry)
        assertEquals(2, capturedW)
        assertEquals(1, capturedH)
        assertEquals("{}", capturedParams)
        assertEquals(WASM_RUN_MAX_PIXELS, capturedMaxPixels)
        assertEquals(WASM_RUN_DEFAULT_TIMEOUT_MS, capturedTimeout)

        val value = resp.getJSONObject("value")
        assertEquals(2, value.getInt("width"))
        assertEquals(1, value.getInt("height"))
        assertEquals("rgba8_premul", value.getString("format"))
        val outBytes = Base64.getDecoder().decode(value.getString("data"))
        assertArrayEquals(
            inputPixels.map { (it.toInt() xor 0xFF).toByte() }.toByteArray(),
            outBytes,
        )
    }

    @Test
    fun `clamps timeoutMs to 100 to 4000 and forwards custom entry and params`() {
        val plugin = makePlugin()
        writeWasm(plugin.dir, "fx.wasm")
        val pixels = ByteArray(4)
        val b64 = Base64.getEncoder().encodeToString(pixels)

        var seenTimeout = -1L
        var seenEntry = ""
        var seenParams = ""
        val executor = WasmBytesExecutor { _, _, entry, _, _, _, params, _, timeout ->
            seenEntry = entry
            seenParams = params
            seenTimeout = timeout
            ""
        }

        val lowResp = runWithJvmBase64(
            plugin,
            JSONObject()
                .put("module", "fx.wasm")
                .put("entry", "custom_entry")
                .put("width", 1)
                .put("height", 1)
                .put("data", b64)
                .put("params", JSONObject().put("gain", 1.5))
                .put("timeoutMs", 5),
            executor = executor,
        )
        assertTrue(lowResp.getBoolean("ok"))
        assertEquals("custom_entry", seenEntry)
        assertEquals(100L, seenTimeout)
        assertEquals(1.5, JSONObject(seenParams).getDouble("gain"), 1e-6)

        val highResp = runWithJvmBase64(
            plugin,
            JSONObject()
                .put("module", "fx.wasm")
                .put("width", 1)
                .put("height", 1)
                .put("data", b64)
                .put("timeoutMs", 99_999),
            executor = executor,
        )
        assertTrue(highResp.getBoolean("ok"))
        assertEquals(4000L, seenTimeout)
    }

    @Test
    fun `rejects unsafe paths, non-wasm extension, missing file, and symlink escapes`() {
        val plugin = makePlugin()
        val outside = tempFolder.newFile("secret.wasm").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        writeWasm(plugin.dir, "wasm/ok.txt")

        val b64 = Base64.getEncoder().encodeToString(ByteArray(4))
        val noop = WasmBytesExecutor { _, _, _, _, _, _, _, _, _ -> "" }

        for (badPath in listOf("", "../secret.wasm", "/abs.wasm", "wasm/ok.txt", "wasm/missing.wasm")) {
            val resp = runWithJvmBase64(
                plugin,
                JSONObject()
                    .put("module", badPath)
                    .put("width", 1)
                    .put("height", 1)
                    .put("data", b64),
                executor = noop,
            )
            assertFalse("expected rejection for $badPath", resp.getBoolean("ok"))
        }

        // 符号链接逃逸校验: 包内 symlink 指向包外 .wasm 必须被 canonicalPath 拦截
        val link = File(plugin.dir, "escape.wasm").toPath()
        try {
            Files.createSymbolicLink(link, outside.toPath())
            val resp = runWithJvmBase64(
                plugin,
                JSONObject()
                    .put("module", "escape.wasm")
                    .put("width", 1)
                    .put("height", 1)
                    .put("data", b64),
                executor = noop,
            )
            assertFalse(resp.getBoolean("ok"))
            assertTrue(resp.getString("error").contains("escapes"))
        } catch (_: UnsupportedOperationException) {
            // 文件系统不支持符号链接时跳过该子断言
        }
    }

    @Test
    fun `rejects invalid entry, dimensions, pixel budget, params, and base64 length`() {
        val plugin = makePlugin()
        writeWasm(plugin.dir, "op.wasm")
        val b64_4 = Base64.getEncoder().encodeToString(ByteArray(4))
        val noop = WasmBytesExecutor { _, _, _, _, _, _, _, _, _ -> "" }

        // 非法 entry
        val badEntry = runWithJvmBase64(
            plugin,
            JSONObject()
                .put("module", "op.wasm")
                .put("entry", "123-bad")
                .put("width", 1)
                .put("height", 1)
                .put("data", b64_4),
            executor = noop,
        )
        assertFalse(badEntry.getBoolean("ok"))

        // 维度超限 (>4096) 与总像素超限 (4096 * 4096 > 4_000_000)
        val overDim = runWithJvmBase64(
            plugin,
            JSONObject().put("module", "op.wasm").put("width", 4097).put("height", 1).put("data", b64_4),
            executor = noop,
        )
        assertFalse(overDim.getBoolean("ok"))

        val overPixels = runWithJvmBase64(
            plugin,
            JSONObject().put("module", "op.wasm").put("width", 4000).put("height", 2000).put("data", b64_4),
            executor = noop,
        )
        assertFalse(overPixels.getBoolean("ok"))

        // 小数维度
        val floatDim = runWithJvmBase64(
            plugin,
            JSONObject().put("module", "op.wasm").put("width", 1.5).put("height", 1).put("data", b64_4),
            executor = noop,
        )
        assertFalse(floatDim.getBoolean("ok"))

        // data 字节数不等于 width*height*4
        val badLen = runWithJvmBase64(
            plugin,
            JSONObject().put("module", "op.wasm").put("width", 2).put("height", 2).put("data", b64_4),
            executor = noop,
        )
        assertFalse(badLen.getBoolean("ok"))

        // params 非对象 / 超 64 KiB
        val arrayParams = runWithJvmBase64(
            plugin,
            JSONObject()
                .put("module", "op.wasm")
                .put("width", 1)
                .put("height", 1)
                .put("data", b64_4)
                .put("params", JSONArray().put(1)),
            executor = noop,
        )
        assertFalse(arrayParams.getBoolean("ok"))

        val hugeParams = runWithJvmBase64(
            plugin,
            JSONObject()
                .put("module", "op.wasm")
                .put("width", 1)
                .put("height", 1)
                .put("data", b64_4)
                .put("params", JSONObject().put("blob", "a".repeat(70 * 1024))),
            executor = noop,
        )
        assertFalse(hugeParams.getBoolean("ok"))
    }

    @Test
    fun `propagates native wasm error without returning stale output`() {
        val plugin = makePlugin()
        writeWasm(plugin.dir, "loop.wasm")
        val b64 = Base64.getEncoder().encodeToString(ByteArray(4))

        val resp = runWithJvmBase64(
            plugin,
            JSONObject()
                .put("module", "loop.wasm")
                .put("width", 1)
                .put("height", 1)
                .put("data", b64),
            executor = { _, _, _, _, _, _, _, _, _ -> "wasm timed out" },
        )
        assertFalse(resp.getBoolean("ok"))
        assertEquals("wasm timed out", resp.getString("error"))
    }
}
