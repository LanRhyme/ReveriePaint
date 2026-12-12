/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginModelPackTest.kt - 模型清单解析 / ONNX 字节嗅探 / 下载地址闸门的单元测试 (纯 JVM)
 *
 * protobuf 载荷全部用 [Proto] 现拼真实线格式字节, 不 mock 被测逻辑。
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress

class PluginModelPackTest {

    // ------------------------------------------------------------------
    // protobuf 线格式构造器
    // ------------------------------------------------------------------

    private class Proto {
        private val out = ByteArrayOutputStream()

        fun varint(value: Long) {
            var v = value
            while (true) {
                val chunk = (v and 0x7F).toInt()
                v = v ushr 7
                if (v == 0L) {
                    out.write(chunk)
                    return
                }
                out.write(chunk or 0x80)
            }
        }

        fun tag(field: Int, wire: Int) = varint((field.toLong() shl 3) or wire.toLong())

        /** varint 字段 (wire type 0) */
        fun varintField(field: Int, value: Long) {
            tag(field, 0)
            varint(value)
        }

        /** length-delimited 字段 (wire type 2) */
        fun bytesField(field: Int, payload: ByteArray) {
            tag(field, 2)
            varint(payload.size.toLong())
            out.write(payload)
        }

        fun stringField(field: Int, value: String) = bytesField(field, value.toByteArray(Charsets.UTF_8))

        fun messageField(field: Int, build: Proto.() -> Unit) =
            bytesField(field, Proto().apply(build).toByteArray())

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    // ------------------------------------------------------------------
    // ONNX 片段
    // ------------------------------------------------------------------

    /** 干净的 TensorProto: dims / data_type / name / raw_data */
    private fun plainTensor(): ByteArray = Proto().apply {
        varintField(1, 1) // dims
        varintField(2, 1) // data_type = FLOAT
        stringField(8, "w")
        bytesField(9, ByteArray(8)) // raw_data
    }.toByteArray()

    /** 带 external_data (field 13) 的 TensorProto */
    private fun externalTensor(): ByteArray = Proto().apply {
        stringField(8, "w")
        messageField(13) {
            stringField(1, "location")
            stringField(2, "../secret.bin")
        }
    }.toByteArray()

    /** data_location = EXTERNAL (field 14 == 1) 的 TensorProto */
    private fun externalLocationTensor(): ByteArray = Proto().apply {
        stringField(8, "w")
        varintField(14, 1)
    }.toByteArray()

    private fun plainGraph(build: Proto.() -> Unit): ByteArray = Proto().apply {
        stringField(2, "graph")
        bytesField(5, plainTensor())
        build()
    }.toByteArray()

    private fun node(build: Proto.() -> Unit): ByteArray = Proto().apply {
        stringField(1, "x") // input
        stringField(2, "y") // output
        stringField(4, "Conv") // op_type
        build()
    }.toByteArray()

    private fun attribute(build: Proto.() -> Unit): ByteArray = Proto().apply {
        stringField(1, "attr")
        varintField(20, 4) // type = TENSOR
        build()
    }.toByteArray()

    private fun model(graph: ByteArray = plainGraph {}): ByteArray = Proto().apply {
        varintField(1, 8) // ir_version
        stringField(2, "unit-test") // producer_name
        bytesField(7, graph)
    }.toByteArray()

    /** 顶层已有合法 graph 的模型, 额外字段 (training_info / functions / metadata_props) 追加在后面 */
    private fun modelWithExtra(build: Proto.() -> Unit): ByteArray = Proto().apply {
        varintField(1, 8)
        stringField(2, "unit-test")
        bytesField(7, plainGraph {})
        build()
    }.toByteArray()

    /** 把一个子图包成 node → attribute → g 的 Constant 子图 */
    private fun constantNode(sub: ByteArray): ByteArray =
        node { bytesField(5, attribute { bytesField(6, sub) }) }

    // ------------------------------------------------------------------
    // OnnxModelProbe
    // ------------------------------------------------------------------

    @Test
    fun `accepts a well formed model`() {
        assertNull(OnnxModelProbe.inspect(model()))
    }

    @Test
    fun `accepts a shallow constant subgraph`() {
        val g = plainGraph { bytesField(1, constantNode(plainGraph {})) }
        assertNull(OnnxModelProbe.inspect(model(g)))
    }

    @Test
    fun `rejects external data in graph initializer`() {
        val g = plainGraph { bytesField(5, externalTensor()) }
        assertNotNull(OnnxModelProbe.inspect(model(g)))
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(5, externalLocationTensor()) })))
    }

    @Test
    fun `rejects external data in sparse initializer`() {
        assertNotNull(
            OnnxModelProbe.inspect(model(plainGraph { messageField(15) { bytesField(1, externalTensor()) } })),
        )
        assertNotNull(
            OnnxModelProbe.inspect(model(plainGraph { messageField(15) { bytesField(2, externalTensor()) } })),
        )
    }

    @Test
    fun `rejects external data in node attribute tensor`() {
        // attribute.t
        val t = node { bytesField(5, attribute { bytesField(5, externalTensor()) }) }
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, t) })))
        // attribute.tensors
        val tensors = node { bytesField(5, attribute { bytesField(10, externalTensor()) }) }
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, tensors) })))
    }

    @Test
    fun `rejects external data inside attribute subgraph`() {
        // attribute.g → 子图 initializer
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, constantNode(plainGraph { bytesField(5, externalTensor()) })) })))
        // attribute.graphs
        val graphs = node { bytesField(5, attribute { bytesField(11, plainGraph { bytesField(5, externalTensor()) }) }) }
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, graphs) })))
        // attribute.g → 子图的 node → attribute.t
        val deep = plainGraph { bytesField(1, node { bytesField(5, attribute { bytesField(5, externalTensor()) }) }) }
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, constantNode(deep)) })))
    }

    @Test
    fun `rejects external data in attribute sparse tensors`() {
        val one = node { bytesField(5, attribute { messageField(22) { bytesField(1, externalTensor()) } }) }
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, one) })))
        val many = node { bytesField(5, attribute { messageField(23) { bytesField(2, externalTensor()) } }) }
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, many) })))
    }

    @Test
    fun `rejects external data in training info graphs`() {
        assertNotNull(
            OnnxModelProbe.inspect(
                modelWithExtra { messageField(20) { bytesField(1, plainGraph { bytesField(5, externalTensor()) }) } },
            ),
        )
        assertNotNull(
            OnnxModelProbe.inspect(
                modelWithExtra { messageField(20) { bytesField(2, plainGraph { bytesField(5, externalTensor()) }) } },
            ),
        )
    }

    @Test
    fun `rejects external data in model functions`() {
        // functions → node → attribute.t
        assertNotNull(
            OnnxModelProbe.inspect(
                modelWithExtra {
                    messageField(25) {
                        stringField(1, "fn")
                        bytesField(7, node { bytesField(5, attribute { bytesField(5, externalTensor()) }) })
                    }
                },
            ),
        )
        // functions → node → attribute.g → 子图 initializer
        assertNotNull(
            OnnxModelProbe.inspect(
                modelWithExtra {
                    messageField(25) {
                        stringField(1, "fn")
                        bytesField(7, constantNode(plainGraph { bytesField(5, externalTensor()) }))
                    }
                },
            ),
        )
    }

    @Test
    fun `scans quantization annotation carriers`() {
        // 正常 annotation 放行
        assertNull(
            OnnxModelProbe.inspect(
                model(
                    plainGraph {
                        messageField(14) {
                            stringField(1, "w")
                            messageField(2) {
                                stringField(1, "scale")
                                stringField(2, "w_scale")
                            }
                        }
                    },
                ),
            ),
        )
        // 往 quant_parameter_tensor_names 里塞 TensorProto 形状的载荷 ⇒ 白名单拒绝
        assertNotNull(
            OnnxModelProbe.inspect(model(plainGraph { messageField(14) { bytesField(2, externalTensor()) } })),
        )
        // annotation 里出现不认识的字段号 ⇒ 整体拒绝
        assertNotNull(
            OnnxModelProbe.inspect(model(plainGraph { messageField(14) { bytesField(5, externalTensor()) } })),
        )
    }

    @Test
    fun `rejects tensor payload smuggled through metadata props`() {
        assertNotNull(OnnxModelProbe.inspect(modelWithExtra { bytesField(14, externalTensor()) }))
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(16, externalTensor()) })))
        assertNotNull(
            OnnxModelProbe.inspect(model(plainGraph { bytesField(1, node { bytesField(9, externalTensor()) }) })),
        )
    }

    @Test
    fun `rejects models nested deeper than the limit`() {
        // 深度超限必须**拒绝** (fail-closed), 而不是"没问题"
        var inner = plainGraph {}
        repeat(OnnxModelProbe.MAX_DEPTH + 2) {
            inner = plainGraph { bytesField(1, constantNode(inner)) }
        }
        val reason = OnnxModelProbe.inspect(model(inner))
        assertNotNull(reason)
        assertTrue(reason!!.contains("nests deeper"))
    }

    @Test
    fun `rejects models without a graph`() {
        val bytes = Proto().apply {
            varintField(1, 8)
            stringField(2, "producer-without-graph")
        }.toByteArray()
        val reason = OnnxModelProbe.inspect(bytes)
        assertNotNull(reason)
        assertTrue(reason!!.contains("no graph"))
    }

    @Test
    fun `rejects too small files`() {
        assertNotNull(OnnxModelProbe.inspect(ByteArray(0)))
        assertNotNull(OnnxModelProbe.inspect(ByteArray(8)))
        assertNotNull(OnnxModelProbe.inspect(ByteArray(OnnxModelProbe.MIN_BYTES - 1)))
    }

    @Test
    fun `rejects bad protobuf magic`() {
        val bytes = model()
        bytes[0] = 0x0A
        assertNotNull(OnnxModelProbe.inspect(bytes))
    }

    @Test
    fun `rejects truncated protobuf`() {
        // ir_version 的 varint 没有终止位 ⇒ varint overflow
        val overflow = ByteArray(32) { if (it == 0) 0x08 else 0x80.toByte() }
        assertNotNull(OnnxModelProbe.inspect(overflow))
        // length-delimited 声明的长度超出剩余字节
        val truncated = byteArrayOf(0x08, 0x08, 0x3A, 0x7F) + ByteArray(4)
        assertNotNull(OnnxModelProbe.inspect(truncated))
        // 字段号 0 非法
        assertNotNull(OnnxModelProbe.inspect(byteArrayOf(0x08, 0x08, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D)))
    }

    @Test
    fun `rejects unknown fields instead of skipping them`() {
        assertNotNull(OnnxModelProbe.inspect(modelWithExtra { bytesField(30, byteArrayOf(1)) }))
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(42, byteArrayOf(1)) })))
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, node { bytesField(18, byteArrayOf(1)) }) })))
        assertNotNull(
            OnnxModelProbe.inspect(
                model(plainGraph { bytesField(1, node { bytesField(5, attribute { bytesField(31, byteArrayOf(1)) }) }) }),
            ),
        )
        assertNotNull(
            OnnxModelProbe.inspect(model(plainGraph { bytesField(5, Proto().apply { varintField(99, 1) }.toByteArray()) })),
        )
        assertNotNull(
            OnnxModelProbe.inspect(model(plainGraph { messageField(15) { varintField(9, 1) } })),
        )
    }

    @Test
    fun `rejects messages with too many fields`() {
        // 单消息字段数上限 (node 里塞 20 万个安全字段)
        val many = Proto().apply { repeat(200_001) { varintField(2, 1) } }.toByteArray()
        assertNotNull(OnnxModelProbe.inspect(model(plainGraph { bytesField(1, many) })))
    }

    @Test
    fun `rejects models with too many top level fields`() {
        val bytes = Proto().apply {
            varintField(1, 8)
            repeat(200_001) { varintField(2, 1) }
            bytesField(7, plainGraph {})
        }.toByteArray()
        assertNotNull(OnnxModelProbe.inspect(bytes))
    }

    // ------------------------------------------------------------------
    // PluginModelPack 清单
    // ------------------------------------------------------------------

    // 清单一律用转义字符串拼: 原始字符串里紧贴结尾的 " 会被 """ 吞掉, 会拼出非法 JSON 从而"假通过"
    private fun manifest(models: String): String = "{\"format\":\"reverie-models\",\"models\":[$models]}"

    private fun entry(
        name: String = "depth",
        url: String = "https://example.com/models/depth.onnx",
        sha256: String = "a".repeat(64),
        sizeBytes: String = "1048576",
        extra: String = "",
    ): String =
        "{\"name\":\"$name\",\"url\":\"$url\",\"sha256\":\"$sha256\",\"sizeBytes\":$sizeBytes" +
            (if (extra.isEmpty()) "" else ",$extra") + "}"

    @Test
    fun `parses a valid manifest and normalises fields`() {
        val text = manifest(
            "{\"name\":\"  depth  \",\"url\":\" https://example.com/a/b.onnx \"," +
                "\"sha256\":\"${"a".repeat(64)}\",\"sizeBytes\":1048576," +
                "\"inputs\":[{\"name\":\"x\",\"dtype\":\"FLOAT32\",\"shape\":[1,3,-1,-1]}]," +
                "\"outputs\":[{\"name\":\"y\",\"dtype\":\"float32\",\"shape\":[1,1,512,512]}]," +
                "\"mean\":[0.485,0.456,0.406],\"std\":[0.229,0.224,0.225],\"output\":\" MINMAX \"}",
        )
        val entries = PluginModelPack.parse(text)!!
        assertEquals(1, entries.size)
        val e = entries[0]
        assertEquals("depth", e.name)
        assertEquals("https://example.com/a/b.onnx", e.url)
        assertEquals("a".repeat(64), e.sha256)
        assertEquals(1048576L, e.sizeBytes)
        assertEquals("float32", e.inputs[0].dtype)
        assertEquals(listOf(1L, 3L, -1L, -1L), e.inputs[0].shape)
        assertEquals(listOf(1L, 1L, 512L, 512L), e.outputs[0].shape)
        assertEquals("minmax", e.outputMode)
        assertEquals(listOf(0.485f, 0.456f, 0.406f), e.mean)
        assertEquals(listOf(0.229f, 0.224f, 0.225f), e.std)
    }

    @Test
    fun `applies defaults for optional fields`() {
        val e = PluginModelPack.parse(manifest(entry()))!![0]
        assertTrue(e.inputs.isEmpty())
        assertTrue(e.outputs.isEmpty())
        assertEquals(listOf(0f, 0f, 0f), e.mean)
        assertEquals(listOf(1f, 1f, 1f), e.std)
        assertEquals("unit", e.outputMode)
    }

    @Test
    fun `rejects manifests with unknown keys`() {
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"signature\":\"x\""))))
        assertNull(PluginModelPack.parse("{\"format\":\"reverie-models\",\"models\":[${entry()}],\"note\":\"x\"}"))
        val io = "{\"name\":\"x\",\"dtype\":\"float32\",\"shape\":[1],\"extra\":1}"
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"inputs\":[$io]"))))
    }

    @Test
    fun `rejects invalid model names`() {
        assertNull(PluginModelPack.parse(manifest(entry(name = "../evil"))))
        assertNull(PluginModelPack.parse(manifest(entry(name = ".."))))
        assertNull(PluginModelPack.parse(manifest(entry(name = ".hidden"))))
        assertNull(PluginModelPack.parse(manifest(entry(name = "a/b"))))
        assertNull(PluginModelPack.parse(manifest(entry(name = ""))))
        assertNull(PluginModelPack.parse(manifest(entry(name = "n".repeat(PluginModelPack.MAX_NAME_LENGTH + 1)))))
        assertTrue(PluginModelPack.isValidModelName("depth.v2_x-1"))
    }

    @Test
    fun `rejects invalid urls`() {
        assertNull(PluginModelPack.parse(manifest(entry(url = "http://example.com/a.onnx"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "ftp://example.com/a.onnx"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://exa mple.com/a.onnx"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://" + "a".repeat(2100) + "/a.onnx"))))
        // 凭据段 / IP 字面量 / 单标签内网主机名 / 类 IP 写法
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://user:pass@example.com/a.onnx"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://127.0.0.1/a.onnx"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://169.254.169.254/latest/meta-data"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://[::1]/a.onnx"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://2130706433/a.onnx"))))
        assertNull(PluginModelPack.parse(manifest(entry(url = "https://intranet/a.onnx"))))

        assertTrue(PluginModelPack.isValidUrl("https://example.com/a.onnx"))
        assertTrue(PluginModelPack.isValidUrl("https://example.com:8443/a.onnx?x=1#f"))
        assertFalse(PluginModelPack.isValidUrl("http://example.com/a.onnx"))
        assertFalse(PluginModelPack.isValidUrl("https://example.com/a b.onnx"))
        assertFalse(PluginModelPack.isValidUrl("https://" + "a".repeat(2100)))
        assertFalse(PluginModelPack.isValidUrl("https://example.com:0/a.onnx"))
        assertFalse(PluginModelPack.isValidUrl(""))
    }

    @Test
    fun `rejects malformed digests`() {
        assertNull(PluginModelPack.parse(manifest(entry(sha256 = "A".repeat(64)))))
        assertNull(PluginModelPack.parse(manifest(entry(sha256 = "a".repeat(63)))))
        assertNull(PluginModelPack.parse(manifest(entry(sha256 = "a".repeat(65)))))
        assertNull(PluginModelPack.parse(manifest(entry(sha256 = "z".repeat(64)))))
        assertNull(PluginModelPack.parse(manifest(entry(sha256 = ""))))
    }

    @Test
    fun `rejects out of range sizes`() {
        assertNull(PluginModelPack.parse(manifest(entry(sizeBytes = "0"))))
        assertNull(PluginModelPack.parse(manifest(entry(sizeBytes = "-1"))))
        assertNull(PluginModelPack.parse(manifest(entry(sizeBytes = "${PluginModelPack.MAX_MODEL_BYTES + 1}"))))
        assertNull(PluginModelPack.parse(manifest(entry(sizeBytes = "1.5"))))
        assertNull(PluginModelPack.parse(manifest(entry(sizeBytes = "\"1024\""))))
        assertNull(PluginModelPack.parse(manifest(entry(sizeBytes = "true"))))
        assertEquals(
            PluginModelPack.MAX_MODEL_BYTES,
            PluginModelPack.parse(manifest(entry(sizeBytes = "${PluginModelPack.MAX_MODEL_BYTES}")))!![0].sizeBytes,
        )
    }

    @Test
    fun `rejects unsupported tensor signatures`() {
        fun io(json: String) =
            assertNull(PluginModelPack.parse(manifest(entry(extra = "\"inputs\":[$json]"))))
        io("{\"name\":\"x\",\"dtype\":\"float16\",\"shape\":[1,3]}")
        io("{\"name\":\"x\",\"dtype\":\"float32\",\"shape\":[]}")
        io("{\"name\":\"x\",\"dtype\":\"float32\",\"shape\":[1,0]}")
        io("{\"name\":\"x\",\"dtype\":\"float32\",\"shape\":[1,-2]}")
        io("{\"name\":\"x\",\"dtype\":\"float32\",\"shape\":[1,2097152]}")
        io("{\"name\":\"\",\"dtype\":\"float32\",\"shape\":[1]}")
        io("{\"name\":\"x\",\"dtype\":\"float32\"}")
        io("{\"name\":\"x\",\"dtype\":\"float32\",\"shape\":[\"1\"]}")
        // 输出个数上限
        val many = (1..PluginModelPack.MAX_IO + 1).joinToString(",") {
            "{\"name\":\"o$it\",\"dtype\":\"float32\",\"shape\":[1]}"
        }
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"outputs\":[$many]"))))
    }

    @Test
    fun `rejects invalid normalisation`() {
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"std\":[0.2,0.0,0.3]"))))
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"std\":[0.2,-0.1,0.3]"))))
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"std\":[0.2,0.2]"))))
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"mean\":[0.1,0.2,0.3,0.4]"))))
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"mean\":[0.1,0.2,\"x\"]"))))
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"output\":\"clamp\""))))
    }

    @Test
    fun `enforces model count and uniqueness`() {
        val ok = (0 until PluginModelPack.MAX_MODELS).joinToString(",") { entry(name = "m$it") }
        assertEquals(PluginModelPack.MAX_MODELS, PluginModelPack.parse(manifest(ok))!!.size)
        val tooMany = (0..PluginModelPack.MAX_MODELS).joinToString(",") { entry(name = "m$it") }
        assertNull(PluginModelPack.parse(manifest(tooMany)))
        assertNull(PluginModelPack.parse(manifest("${entry(name = "dup")},${entry(name = "dup")}")))
        assertNull(PluginModelPack.parse("{\"format\":\"reverie-models\",\"models\":[]}"))
    }

    @Test
    fun `rejects wrong format and malformed json`() {
        assertNull(PluginModelPack.parse("not json"))
        assertNull(PluginModelPack.parse("{}"))
        assertNull(PluginModelPack.parse("{\"format\":\"reverie-patterns\",\"models\":[${entry()}]}"))
        assertNull(PluginModelPack.parse("{\"models\":[${entry()}]}"))
    }

    @Test
    fun `rejects wrong json types`() {
        assertNull(
            PluginModelPack.parse(
                manifest(
                    "{\"name\":123,\"url\":\"https://example.com/a.onnx\"," +
                        "\"sha256\":\"${"a".repeat(64)}\",\"sizeBytes\":1024}",
                ),
            ),
        )
        assertNull(
            PluginModelPack.parse(
                manifest(
                    "{\"name\":\"a\",\"url\":\"https://example.com/a.onnx\"," +
                        "\"sha256\":\"${"a".repeat(64)}\",\"sizeBytes\":\"1024\"}",
                ),
            ),
        )
        assertNull(PluginModelPack.parse(manifest(entry(extra = "\"output\":1"))))
    }

    // ------------------------------------------------------------------
    // ModelHostGuard
    // ------------------------------------------------------------------

    @Test
    fun `blocks non public ipv4 addresses`() {
        fun v4(a: Int, b: Int, c: Int, d: Int) =
            InetAddress.getByAddress(byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte()))

        assertFalse(ModelHostGuard.isPublicAddress(v4(127, 0, 0, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(10, 1, 2, 3)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(172, 16, 0, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(172, 31, 255, 255)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(192, 168, 1, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(169, 254, 169, 254)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(100, 64, 0, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(192, 0, 2, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(198, 18, 0, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(203, 0, 113, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(0, 0, 0, 0)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(224, 0, 0, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(240, 0, 0, 1)))
        assertFalse(ModelHostGuard.isPublicAddress(v4(255, 255, 255, 255)))

        assertTrue(ModelHostGuard.isPublicAddress(v4(8, 8, 8, 8)))
        assertTrue(ModelHostGuard.isPublicAddress(v4(172, 32, 0, 1)))
        assertTrue(ModelHostGuard.isPublicAddress(v4(192, 169, 0, 1)))
        assertTrue(ModelHostGuard.isPublicAddress(v4(93, 184, 216, 34)))
    }

    @Test
    fun `blocks non public ipv6 addresses`() {
        // 字面量解析不触网
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("::")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("fc00::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("fd12:3456::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("fe80::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("ff02::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("2001:db8::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("2002::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("2001::1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("::ffff:127.0.0.1")))
        assertFalse(ModelHostGuard.isPublicAddress(InetAddress.getByName("::ffff:10.0.0.1")))

        assertTrue(ModelHostGuard.isPublicAddress(InetAddress.getByName("2606:4700:4700::1111")))
        assertTrue(ModelHostGuard.isPublicAddress(InetAddress.getByName("2001:4860:4860::8888")))
    }

    @Test
    fun `checkUrl refuses unsafe urls before resolving`() {
        assertNotNull(ModelHostGuard.checkUrl("http://example.com/a.onnx"))
        assertNotNull(ModelHostGuard.checkUrl("https://127.0.0.1/a.onnx"))
        assertNotNull(ModelHostGuard.checkUrl("https://169.254.169.254/latest/meta-data"))
        assertNotNull(ModelHostGuard.checkUrl("https://[::1]/a.onnx"))
        assertNotNull(ModelHostGuard.checkUrl("https://user@example.com/a.onnx"))
        assertNotNull(ModelHostGuard.checkUrl("https://intranet/a.onnx"))
        assertNotNull(ModelHostGuard.checkUrl("not a url"))
    }

    @Test
    fun `extracts the host from urls`() {
        assertEquals("example.com", ModelHostGuard.hostOf("https://example.com:8443/a/b?x=1"))
        assertEquals("example.com", ModelHostGuard.hostOf("https://example.com"))
    }
}
