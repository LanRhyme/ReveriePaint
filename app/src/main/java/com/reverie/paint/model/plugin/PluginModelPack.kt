/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginModelPack.kt - 插件 ONNX 模型清单解析 (reverie-models JSON) 与模型字节嗅探 (纯 Kotlin, 可单测)
 *
 * v1 只支持"运行时下载": 模型本体**不进插件包** (包内单条目上限 32MiB / 整包 64MiB, 而现成的
 * Depth Anything 一类模型普遍 35MB+), 包内只放一份 reverie-models 清单, 每个条目声明
 * name / url / sha256 / sizeBytes 与输入输出签名。宿主按清单下载、校验、落盘到
 * filesDir/plugin_models/<pluginId>/<name>, 插件**没有任何**"按路径 / URI 取模型"的入口。
 *
 * 三重卡口 (与 PluginPatternPack + PluginHostFill.loadPatternPng 同口径):
 *  1. 条目数 / 名称 / URL / 张量签名 / 字节数全部有硬上限, 任一越界整份清单作废 (fail-closed)
 *  2. name 只放行 [A-Za-z0-9._-] 且首字符为字母数字 ⇒ 落盘文件名不可能穿越目录, 也不可能是隐藏文件
 *  3. 下载到的字节必须过 [OnnxModelProbe]: protobuf magic + 必须含 graph + **不得引用 external data**
 *     (external-data 模型会让 ORT 解析器按模型内声明的相对路径读写任意文件, 故一律拒绝)
 */
package com.reverie.paint.model.plugin

import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** 单个输入/输出张量声明 (v1 只支持 float32) */
data class PluginModelIo(
    val name: String,
    val dtype: String,
    val shape: List<Long>,
)

/** 一条模型声明 (全部字段已校验并规范化) */
data class PluginModelEntry(
    val name: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val inputs: List<PluginModelIo>,
    val outputs: List<PluginModelIo>,
    /** 输入归一化均值 (3 通道); 缺省全 0 */
    val mean: List<Float>,
    /** 输入归一化标准差 (3 通道, 必须 > 0); 缺省全 1 */
    val std: List<Float>,
    /** 输出取值口径: unit(钳到 0..1) / signed(-1..1 映射到 0..1) / minmax(全区域线性拉伸) */
    val outputMode: String,
)

object PluginModelPack {

    const val FORMAT = "reverie-models"

    /** 包内约定的清单文件名 (manifest.json 不改, 清单按约定路径发现) */
    const val MANIFEST_FILE_NAME = "models.json"

    /** 单个插件最多声明的模型数 */
    const val MAX_MODELS = 8

    /** 模型名字符上限 */
    const val MAX_NAME_LENGTH = 64

    /** 下载 URL 字符上限 */
    const val MAX_URL_LENGTH = 2048

    /** 单个模型的输入/输出个数上限 (v1 推理只接受恰好 1 入 1 出, 这里是清单层硬上限) */
    const val MAX_IO = 4

    const val MAX_IO_NAME_LENGTH = 128

    /** 张量最大阶数 (NCHW 只需 4, 留余量) */
    const val MAX_RANK = 8

    /** 单个模型文件字节硬上限 (128 MiB); 真正可用上限还要过堆预算与 session 预算 */
    const val MAX_MODEL_BYTES = 128L * 1024 * 1024

    const val SHA256_HEX_LENGTH = 64

    const val DEFAULT_OUTPUT_MODE = "unit"

    val OUTPUT_MODES = setOf("unit", "signed", "minmax")

    /** v1 只认 float32 输入/输出 (宿主只构造 float32 张量) */
    val ALLOWED_DTYPES = setOf("float32")

    private val NAME_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    /** 模型名同时就是落盘文件名: 只放行字母数字与 . _ -, 首字符必须是字母数字 (挡掉 ".." / 隐藏文件) */
    fun isValidModelName(name: String): Boolean =
        name.length in 1..MAX_NAME_LENGTH && NAME_REGEX.matches(name)

    /** 只放行 http/https, 长度受限, 不含控制字符与空白 (URL 里带空白多半是拼接事故) */
    fun isValidUrl(url: String): Boolean {
        if (url.isEmpty() || url.length > MAX_URL_LENGTH) return false
        if (url.any { it.code <= 0x20 || it.code == 0x7f }) return false
        val scheme = url.substringBefore(':', "").lowercase(Locale.US)
        return scheme == "http" || scheme == "https"
    }

    /** 小写十六进制 sha256 */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()

    /**
     * 解析 reverie-models JSON; 无效返回 null (调用方一律按"插件没有可用模型"处理)。
     *
     * {"format":"reverie-models","models":[{"name","url","sha256","sizeBytes",
     *   "inputs":[{"name","dtype","shape":[1,3,-1,-1]}],"outputs":[...],
     *   "mean":[0.485,0.456,0.406],"std":[0.229,0.224,0.225],"output":"unit"}]}
     *
     * - name 唯一且通过 [isValidModelName]
     * - url 必须是 http/https 且通过 [isValidUrl]
     * - sha256 必须是 64 位十六进制
     * - sizeBytes 必须落在 1..[MAX_MODEL_BYTES]
     * - inputs/outputs 可缺省 (空列表 = 未知, 由宿主在加载 session 时读真身); 每项 dtype 必须是 float32
     * - mean/std 可缺省 (0/0/0 与 1/1/1), 给了就必须是 3 个有限数且 std > 0
     * - output 缺省 "unit"
     */
    fun parse(text: String): List<PluginModelEntry>? {
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        if (root.optString("format", "") != FORMAT) return null
        val arr = root.optJSONArray("models") ?: return null
        if (arr.length() == 0 || arr.length() > MAX_MODELS) return null
        val seen = HashSet<String>()
        val out = ArrayList<PluginModelEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            val name = obj.optString("name", "").trim()
            if (!isValidModelName(name) || !seen.add(name)) return null
            val url = obj.optString("url", "").trim()
            if (!isValidUrl(url)) return null
            val sha = obj.optString("sha256", "").trim().lowercase(Locale.US)
            if (!SHA256_REGEX.matches(sha)) return null
            val size = obj.optLong("sizeBytes", 0L)
            if (size <= 0L || size > MAX_MODEL_BYTES) return null
            val inputs = parseIo(obj.optJSONArray("inputs")) ?: return null
            val outputs = parseIo(obj.optJSONArray("outputs")) ?: return null
            val mean = parseTriple(obj, "mean", 0f) ?: return null
            val std = parseTriple(obj, "std", 1f) ?: return null
            if (std.any { it <= 0f }) return null
            val mode = obj.optString("output", DEFAULT_OUTPUT_MODE).trim().lowercase(Locale.US)
            if (mode !in OUTPUT_MODES) return null
            out.add(PluginModelEntry(name, url, sha, size, inputs, outputs, mean, std, mode))
        }
        return out
    }

    private fun parseIo(arr: org.json.JSONArray?): List<PluginModelIo>? {
        if (arr == null) return emptyList()
        if (arr.length() > MAX_IO) return null
        val out = ArrayList<PluginModelIo>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            val name = obj.optString("name", "").trim()
            if (name.isEmpty() || name.length > MAX_IO_NAME_LENGTH) return null
            if (name.any { it.code < 0x20 || it.code == 0x7f }) return null
            val dtype = obj.optString("dtype", "").trim().lowercase(Locale.US)
            if (dtype !in ALLOWED_DTYPES) return null
            val shapeArr = obj.optJSONArray("shape") ?: return null
            if (shapeArr.length() == 0 || shapeArr.length() > MAX_RANK) return null
            val shape = ArrayList<Long>(shapeArr.length())
            for (k in 0 until shapeArr.length()) {
                val raw = shapeArr.opt(k)
                val dim = (raw as? Number)?.toLong() ?: return null
                // -1 表示动态维; 其余必须为正且有界 (挡掉 0 与天量维度)
                if (dim < -1L || dim == 0L || dim > MAX_DIMENSION) return null
                shape.add(dim)
            }
            out.add(PluginModelIo(name, dtype, shape))
        }
        return out
    }

    /** 单个维度上限 (1048576); 超过它的固定维度必然撑爆张量缓冲 */
    private const val MAX_DIMENSION = 1L shl 20

    private fun parseTriple(obj: JSONObject, key: String, default: Float): List<Float>? {
        if (!obj.has(key) || obj.isNull(key)) return listOf(default, default, default)
        val arr = obj.optJSONArray(key) ?: return null
        if (arr.length() != 3) return null
        val out = ArrayList<Float>(3)
        for (i in 0 until 3) {
            val raw = arr.opt(i)
            val v = (raw as? Number)?.toDouble() ?: return null
            if (!v.isFinite()) return null
            out.add(v.toFloat())
        }
        return out
    }
}

/**
 * ONNX 模型字节嗅探 (纯 protobuf 线格式扫描, 不引入任何 ONNX 依赖)。
 *
 * 只做两件事, 都是**拒绝型**检查:
 *  - magic: ModelProto 第一个字段必须是 ir_version (field 1 / wire type 0 ⇒ 首字节 0x08), 且必须含 graph
 *  - external data: 任意 TensorProto 出现 `external_data`(field 13) 或 `data_location == EXTERNAL`(field 14 == 1)
 *    即拒绝 —— 这类模型会让 ORT 在解析时按模型内声明的相对路径读写宿主任意文件
 *
 * 解析失败 (截断 / 非法线格式) 一律按拒绝处理 (fail-closed)。
 */
object OnnxModelProbe {

    /** ModelProto.ir_version 的 tag 字节 (field 1, wire type 0) */
    const val MAGIC_FIRST_BYTE: Byte = 0x08

    /** 最小可信长度: ir_version + 至少一个 graph 字段, 远小于 16 字节的必然不是模型 */
    const val MIN_BYTES = 16

    private const val MAX_DEPTH = 4
    private const val MAX_FIELDS_PER_MESSAGE = 200_000

    /** 返回 null 表示通过; 非 null 是可直接回给脚本的拒绝原因 */
    fun inspect(bytes: ByteArray): String? {
        if (bytes.size < MIN_BYTES) return "model file too small to be an ONNX model"
        if (bytes[0] != MAGIC_FIRST_BYTE) return "not an ONNX model (bad protobuf magic)"
        var sawGraph = false
        try {
            val r = WireReader(bytes, 0, bytes.size)
            while (!r.eof()) {
                val key = r.varint()
                val field = (key ushr 3).toInt()
                val wire = (key and 0x7L).toInt()
                if (field <= 0) return "invalid protobuf field number"
                when {
                    field == 1 && wire == 0 -> r.varint()
                    field == 7 && wire == 2 -> {
                        val reason = scanGraph(r.sub(r.length()), 0)
                        if (reason != null) return reason
                        sawGraph = true
                    }
                    else -> r.skip(wire)
                }
            }
        } catch (t: Throwable) {
            return "corrupt ONNX protobuf: ${t.javaClass.simpleName}"
        }
        return if (sawGraph) null else "ONNX model has no graph"
    }

    private fun scanGraph(r: WireReader, depth: Int): String? {
        if (depth > MAX_DEPTH) return null
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX graph has too many fields"
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            when {
                // node
                field == 1 && wire == 2 -> {
                    val reason = scanNode(r.sub(r.length()), depth + 1)
                    if (reason != null) return reason
                }
                // initializer
                field == 5 && wire == 2 -> {
                    val reason = scanTensor(r.sub(r.length()))
                    if (reason != null) return reason
                }
                // sparse_initializer
                field == 15 && wire == 2 -> {
                    val reason = scanSparse(r.sub(r.length()))
                    if (reason != null) return reason
                }
                else -> r.skip(wire)
            }
        }
        return null
    }

    private fun scanNode(r: WireReader, depth: Int): String? {
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX node has too many fields"
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            when {
                // attribute
                field == 5 && wire == 2 -> {
                    val reason = scanAttribute(r.sub(r.length()), depth)
                    if (reason != null) return reason
                }
                else -> r.skip(wire)
            }
        }
        return null
    }

    private fun scanAttribute(r: WireReader, depth: Int): String? {
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX attribute has too many fields"
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            when {
                // t (TensorProto)
                field == 5 && wire == 2 -> {
                    val reason = scanTensor(r.sub(r.length()))
                    if (reason != null) return reason
                }
                // tensors (repeated TensorProto)
                field == 10 && wire == 2 -> {
                    val reason = scanTensor(r.sub(r.length()))
                    if (reason != null) return reason
                }
                // graphs (repeated GraphProto, Constant 折叠出来的子图)
                field == 11 && wire == 2 -> {
                    val reason = scanGraph(r.sub(r.length()), depth + 1)
                    if (reason != null) return reason
                }
                else -> r.skip(wire)
            }
        }
        return null
    }

    private fun scanSparse(r: WireReader): String? {
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX sparse tensor has too many fields"
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            when {
                // values / indices 都是 TensorProto
                (field == 1 || field == 2) && wire == 2 -> {
                    val reason = scanTensor(r.sub(r.length()))
                    if (reason != null) return reason
                }
                else -> r.skip(wire)
            }
        }
        return null
    }

    private fun scanTensor(r: WireReader): String? {
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX tensor has too many fields"
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            when {
                // external_data (repeated StringStringEntryProto)
                field == 13 && wire == 2 -> return EXTERNAL_REASON
                // data_location (enum, EXTERNAL == 1)
                field == 14 && wire == 0 -> if (r.varint() == 1L) return EXTERNAL_REASON
                else -> r.skip(wire)
            }
        }
        return null
    }

    private const val EXTERNAL_REASON =
        "external-data ONNX models are not supported (they make the parser read arbitrary files)"

    /** 只做前向扫描的 protobuf 线格式读取器; 任何越界/非法编码都抛异常 (调用方转成拒绝原因) */
    private class WireReader(private val buf: ByteArray, private var pos: Int, private val end: Int) {

        fun eof(): Boolean = pos >= end

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= end) throw IllegalStateException("truncated varint")
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 63) throw IllegalStateException("varint overflow")
            }
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> advance(8)
                2 -> advance(length())
                5 -> advance(4)
                // 3/4 (start/end group): ONNX 不使用分组编码, 直接判非法
                else -> throw IllegalStateException("unsupported wire type $wire")
            }
        }

        fun length(): Int {
            val len = varint()
            if (len < 0L || len > (end - pos).toLong()) throw IllegalStateException("bad length")
            return len.toInt()
        }

        fun advance(n: Int) {
            if (n < 0 || pos + n > end) throw IllegalStateException("truncated field")
            pos += n
        }

        /** 取出一个 length-delimited 子消息的独立读取器, 并把外层游标推过它 */
        fun sub(len: Int): WireReader {
            if (len < 0 || pos + len > end) throw IllegalStateException("truncated message")
            val child = WireReader(buf, pos, pos + len)
            pos += len
            return child
        }
    }
}
