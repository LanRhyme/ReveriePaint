/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginModelPack.kt - 插件 ONNX 模型清单解析 (reverie-models JSON) 与模型字节嗅探 (纯 Kotlin, 可单测)
 *
 * v1 只支持"运行时下载": 模型本体**不进插件包** (包内单条目上限 32MiB / 整包 64MiB, 而现成的
 * Depth Anything 一类模型普遍 35MB+), 包内只放一份 reverie-models 清单, 每个条目声明
 * name / url / sha256 / sizeBytes 与输入输出签名。宿主按清单下载、校验、落盘到
 * filesDir/plugin_models/<pluginId>/<name>, 插件**没有任何**"按路径 / URI 取模型"的入口。
 *
 * 卡口 (与 PluginPatternPack + PluginHostFill.loadPatternPng 同口径):
 *  1. 条目数 / 名称 / URL / 张量签名 / 字节数全部有硬上限, 任一越界整份清单作废 (fail-closed);
 *     **出现任何未知键同样作废** (未知键可能是将来才被宿主认的语义, 不猜)
 *  2. name 只放行 [A-Za-z0-9._-] 且首字符为字母数字 ⇒ 落盘文件名不可能穿越目录, 也不可能是隐藏文件
 *  3. url 只放行 **https + 纯 DNS 主机名** (拒绝 http 明文 / 凭据段 / IP 字面量), 下载层再对每一跳
 *     解析出的真实地址做公网复核 (见 [ModelHostGuard])
 *  4. 下载到的字节必须过 [OnnxModelProbe]: protobuf magic + 必须含 graph + **不得引用 external data**
 *     (external-data 模型会让 ORT 解析器按模型内声明的相对路径读写任意文件, 故一律拒绝)
 */
package com.reverie.paint.model.plugin

import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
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

    /** 摘要必须是**小写**十六进制: 大小写两种写法是同一个摘要, 不给混淆空间 */
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    /** DNS 标签: 字母数字开头结尾, 中间允许连字符, 单标签 ≤ 63 */
    private val HOST_LABEL_REGEX = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")

    /** 根对象允许的键; 出现任何其它键整份清单作废 */
    private val ROOT_KEYS = setOf("format", "models")

    /** 条目对象允许的键 */
    private val ENTRY_KEYS = setOf(
        "name", "url", "sha256", "sizeBytes", "inputs", "outputs", "mean", "std", "output",
    )

    /** 张量签名对象允许的键 */
    private val IO_KEYS = setOf("name", "dtype", "shape")

    /** 模型名同时就是落盘文件名: 只放行字母数字与 . _ -, 首字符必须是字母数字 (挡掉 ".." / 隐藏文件) */
    fun isValidModelName(name: String): Boolean =
        name.length in 1..MAX_NAME_LENGTH && NAME_REGEX.matches(name)

    /**
     * 只放行 **https + 纯 DNS 主机名**, 长度受限, 不含控制字符与空白 (URL 里带空白多半是拼接事故)。
     *
     * 拒绝:
     *  - http 明文 (应用 manifest 开了 usesCleartextTraffic, 明文下载等于把模型暴露给链路中间人)
     *  - 凭据段 `user:pass@host` (host 解析有歧义, 是 SSRF 与钓鱼的常见载体)
     *  - IP 字面量 (含 IPv6 方括号写法): 清单层不做解析, 无法判断它是不是内网/回环/云元数据地址,
     *    干脆一律不接受; 真正的地址复核在下载层对每一跳做 (见 [ModelHostGuard])
     *  - 末段全数字的"类 IP"主机名 (十进制 2130706433 / 八进制 0177.0.0.1 / 缩写 127.1 都会被
     *    InetAddress 当成 IP 解析, 而它们在清单层无从判断 ⇒ 拒绝)
     */
    fun isValidUrl(url: String): Boolean {
        if (url.isEmpty() || url.length > MAX_URL_LENGTH) return false
        if (url.any { it.code <= 0x20 || it.code == 0x7f }) return false
        val schemeEnd = url.indexOf(':')
        if (schemeEnd <= 0) return false
        if (!url.substring(0, schemeEnd).equals("https", ignoreCase = true)) return false
        val rest = url.substring(schemeEnd + 1)
        if (!rest.startsWith("//")) return false
        val authority = rest.substring(2).takeWhile { it != '/' && it != '?' && it != '#' }
        if (authority.isEmpty()) return false
        if (authority.contains('@') || authority.contains('\\')) return false
        if (authority.startsWith('[')) return false
        val portAt = authority.indexOf(':')
        val host = if (portAt < 0) authority else authority.substring(0, portAt)
        if (portAt >= 0 && !isValidPort(authority.substring(portAt + 1))) return false
        return isValidDnsHost(host)
    }

    private fun isValidPort(port: String): Boolean {
        if (port.isEmpty() || port.length > 5 || !port.all { it in '0'..'9' }) return false
        val v = port.toIntOrNull() ?: return false
        return v in 1..65535
    }

    private fun isValidDnsHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        val labels = host.split('.')
        // 单标签主机名 (intranet-server / localhost) 一律不接受: 它们只会解析到本机或内网
        if (labels.size < 2) return false
        if (labels.any { !HOST_LABEL_REGEX.matches(it) }) return false
        if (labels.last().all { it in '0'..'9' }) return false
        return true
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
     * - 根 / 条目 / 张量签名对象出现任何未知键 ⇒ 整份清单作废 (fail-closed)
     * - name 唯一且通过 [isValidModelName]
     * - url 必须通过 [isValidUrl] (https + DNS 主机名)
     * - sha256 必须是 64 位**小写**十六进制
     * - sizeBytes 必须落在 1..[MAX_MODEL_BYTES], 且必须是整数 (不接受小数 / 字符串 / 布尔)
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
        if (!hasOnlyKeys(root, ROOT_KEYS)) return null
        if (strictString(root, "format") != FORMAT) return null
        val arr = root.optJSONArray("models") ?: return null
        if (arr.length() == 0 || arr.length() > MAX_MODELS) return null
        val seen = HashSet<String>()
        val out = ArrayList<PluginModelEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            if (!hasOnlyKeys(obj, ENTRY_KEYS)) return null
            val name = strictString(obj, "name")?.trim() ?: return null
            if (!isValidModelName(name) || !seen.add(name)) return null
            val url = strictString(obj, "url")?.trim() ?: return null
            if (!isValidUrl(url)) return null
            val sha = strictString(obj, "sha256")?.trim() ?: return null
            if (!SHA256_REGEX.matches(sha)) return null
            val size = strictIntegral(obj, "sizeBytes") ?: return null
            if (size <= 0L || size > MAX_MODEL_BYTES) return null
            val inputs = parseIo(obj.optJSONArray("inputs")) ?: return null
            val outputs = parseIo(obj.optJSONArray("outputs")) ?: return null
            val mean = parseTriple(obj, "mean", 0f) ?: return null
            val std = parseTriple(obj, "std", 1f) ?: return null
            if (std.any { it <= 0f }) return null
            val mode = if (obj.has("output")) {
                strictString(obj, "output")?.trim()?.lowercase(Locale.US) ?: return null
            } else {
                DEFAULT_OUTPUT_MODE
            }
            if (mode !in OUTPUT_MODES) return null
            out.add(PluginModelEntry(name, url, sha, size, inputs, outputs, mean, std, mode))
        }
        return out
    }

    /** 未知键即作废: 不猜"这个键大概是安全的" */
    private fun hasOnlyKeys(obj: JSONObject, allowed: Set<String>): Boolean {
        val keys = obj.keys()
        while (keys.hasNext()) {
            if (keys.next() !in allowed) return false
        }
        return true
    }

    /** 只认 JSON 字符串: org.json 的 optString 会把数字/布尔 toString 成字符串, 那会让类型检查形同虚设 */
    private fun strictString(obj: JSONObject, key: String): String? {
        val raw = obj.opt(key) ?: return null
        return raw as? String
    }

    /** 只认整数 Number (拒绝小数 / 字符串 / 布尔 / JSONObject.NULL) */
    private fun strictIntegral(obj: JSONObject, key: String): Long? {
        val raw = obj.opt(key) ?: return null
        val number = raw as? Number ?: return null
        val d = number.toDouble()
        if (!d.isFinite() || d != Math.floor(d)) return null
        if (d > MAX_SAFE_DOUBLE || d < -MAX_SAFE_DOUBLE) return null
        return d.toLong()
    }

    private const val MAX_SAFE_DOUBLE = 9007199254740992.0

    private fun parseIo(arr: org.json.JSONArray?): List<PluginModelIo>? {
        if (arr == null) return emptyList()
        if (arr.length() > MAX_IO) return null
        val out = ArrayList<PluginModelIo>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return null
            if (!hasOnlyKeys(obj, IO_KEYS)) return null
            val name = strictString(obj, "name")?.trim() ?: return null
            if (name.isEmpty() || name.length > MAX_IO_NAME_LENGTH) return null
            if (name.any { it.code < 0x20 || it.code == 0x7f }) return null
            val dtype = strictString(obj, "dtype")?.trim()?.lowercase(Locale.US) ?: return null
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
 * 模型下载的主机闸门 (纯 JVM, 可单测; 真正的连接在 PluginHostModel 里, 这里只做判定)。
 *
 * 清单层只保证"https + DNS 主机名", 但 DNS 名字完全可能指向 127.0.0.1 / 10.0.0.1 /
 * 169.254.169.254 (云元数据) ⇒ 必须对**解析出来的真实地址**复核, 且必须在连接前做
 * (只校验字面 host 挡不住 DNS 重绑定: 第一次解析返回公网 IP 骗过检查, 连接时再解析成内网)。
 */
object ModelHostGuard {

    /** 下载前复核: 返回 null 放行, 否则是可直接回给脚本的拒绝原因 */
    fun checkUrl(url: String): String? {
        if (!PluginModelPack.isValidUrl(url)) return "model url must be an https URL with a DNS host name"
        val host = hostOf(url) ?: return "model url host is invalid"
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (_: Throwable) {
            return "cannot resolve model host"
        }
        if (addresses.isEmpty()) return "cannot resolve model host"
        for (address in addresses) {
            if (!isPublicAddress(address)) return "model host resolves to a non-public address"
        }
        return null
    }

    /** 取 URL 的主机名 (不含端口; IPv6 字面量去掉方括号) */
    fun hostOf(url: String): String? = try {
        URI(url).host?.takeIf { it.isNotEmpty() }
    } catch (_: Throwable) {
        null
    }

    /**
     * 是否是可以直连的公网地址。
     *
     * 拒绝: 未指定地址 / 回环 / 链路本地 (含 169.254.0.0/16 与云元数据 169.254.169.254) /
     * 站点本地 (10/8, 172.16/12, 192.168/16) / 组播 / CGNAT 100.64/10 / 文档与保留段 /
     * IPv6 的 ULA fc00::/7 与一切非 2000::/3 全球单播段 (含 6to4 2002::/16 与 Teredo 2001::/32,
     * 它们内嵌 v4 地址可被用来绕行)。
     */
    fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) {
            return false
        }
        val raw = address.address
        return when (raw.size) {
            4 -> isPublicIpv4(
                raw[0].toInt() and 0xFF,
                raw[1].toInt() and 0xFF,
                raw[2].toInt() and 0xFF,
                raw[3].toInt() and 0xFF,
            )
            16 -> isPublicIpv6(raw)
            else -> false
        }
    }

    fun isPublicIpv4(b0: Int, b1: Int, b2: Int, b3: Int): Boolean {
        if (b0 == 0) return false // 0.0.0.0/8 "本网络"
        if (b0 == 10) return false // 10.0.0.0/8
        if (b0 == 127) return false // 127.0.0.0/8 回环
        if (b0 == 169 && b1 == 254) return false // 169.254.0.0/16 链路本地 (含云元数据)
        if (b0 == 172 && b1 in 16..31) return false // 172.16.0.0/12
        if (b0 == 192 && b1 == 168) return false // 192.168.0.0/16
        if (b0 == 192 && b1 == 0 && b2 == 0) return false // 192.0.0.0/24
        if (b0 == 192 && b1 == 0 && b2 == 2) return false // 192.0.2.0/24 文档段
        if (b0 == 192 && b1 == 88 && b2 == 99) return false // 192.88.99.0/24 6to4 中继
        if (b0 == 100 && b1 in 64..127) return false // 100.64.0.0/10 CGNAT
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return false // 198.18.0.0/15 基准测试
        if (b0 == 198 && b1 == 51 && b2 == 100) return false // 198.51.100.0/24 文档段
        if (b0 == 203 && b1 == 0 && b2 == 113) return false // 203.0.113.0/24 文档段
        if (b0 >= 224) return false // 224.0.0.0/4 组播 + 240.0.0.0/4 保留 + 255.255.255.255
        return true
    }

    private fun isPublicIpv6(raw: ByteArray): Boolean {
        val embedded = embeddedIpv4(raw)
        if (embedded != null) {
            return isPublicIpv4(
                embedded[0].toInt() and 0xFF,
                embedded[1].toInt() and 0xFF,
                embedded[2].toInt() and 0xFF,
                embedded[3].toInt() and 0xFF,
            )
        }
        val b0 = raw[0].toInt() and 0xFF
        val b1 = raw[1].toInt() and 0xFF
        val b2 = raw[2].toInt() and 0xFF
        val b3 = raw[3].toInt() and 0xFF
        // 只放行 2000::/3 全球单播 (::1 / :: / fc00::/7 ULA / fe80::/10 链路本地 / ff00::/8 组播
        // / NAT64 64:ff9b::/96 全部落在这个范围外)
        if (b0 and 0xE0 != 0x20) return false
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return false // 2001:db8::/32 文档段
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return false // 2001::/32 Teredo
        if (b0 == 0x20 && b1 == 0x02) return false // 2002::/16 6to4 (内嵌 v4)
        return true
    }

    /** IPv4-mapped (::ffff:a.b.c.d) 与 IPv4-compatible (::a.b.c.d) 里内嵌的 v4 地址 */
    private fun embeddedIpv4(raw: ByteArray): ByteArray? {
        for (i in 0 until 10) {
            if (raw[i].toInt() != 0) return null
        }
        val b10 = raw[10].toInt() and 0xFF
        val b11 = raw[11].toInt() and 0xFF
        if (b10 == 0xFF && b11 == 0xFF) return raw.copyOfRange(12, 16)
        if (b10 == 0 && b11 == 0) {
            val tail = raw.copyOfRange(12, 16)
            return if (tail.any { it.toInt() != 0 }) tail else null
        }
        return null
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
 * 扫描策略是**白名单式**的:
 *  - 每个消息只认 onnx.proto 里已知的字段号, 其中可能携带 TensorProto / 子图的字段一律下降扫描,
 *    其余字段 (标量 / 字符串 / 字节 / ValueInfo / TypeProto / OperatorSetId) 跳过;
 *  - **出现任何不认识的字段号即整体拒绝** —— 这样"扫描器自己漏写了某个载体"的后果是拒绝而不是放行;
 *  - 嵌套深度超限同样**拒绝** (fail-closed): 超深意味着下面还有我们没看过的结构;
 *  - 单消息字段数 / 整份模型字段数与消息数都有硬上限, 防止 64MB 恶意文件把 CPU 打满。
 *
 * 解析失败 (截断 / 非法线格式) 一律按拒绝处理 (fail-closed)。
 */
object OnnxModelProbe {

    /** ModelProto.ir_version 的 tag 字节 (field 1, wire type 0) */
    const val MAGIC_FIRST_BYTE: Byte = 0x08

    /** 最小可信长度: ir_version + 至少一个 graph 字段, 远小于 16 字节的必然不是模型 */
    const val MIN_BYTES = 16

    /** 子图嵌套深度上限; 超过即拒绝 (不是放行) */
    const val MAX_DEPTH = 8

    /** 单个消息的字段数上限 */
    private const val MAX_FIELDS_PER_MESSAGE = 200_000

    /** 整份模型的字段总数上限 (CPU DoS 闸门) */
    private const val MAX_TOTAL_FIELDS = 4_000_000

    /** 整份模型的子消息总数上限 (CPU DoS 闸门) */
    private const val MAX_TOTAL_MESSAGES = 1_000_000

    private const val EXTERNAL_REASON =
        "external-data ONNX models are not supported (they make the parser read arbitrary files)"

    // ---- 各消息里"绝不可能携带 TensorProto / 子图"的字段号 (其余字段要么下降扫描, 要么直接拒绝) ----

    // ModelProto: producer_name / producer_version / domain / model_version / doc_string / opset_import
    private val MODEL_SAFE_FIELDS = setOf(1, 2, 3, 4, 5, 6, 8)

    // GraphProto: name / doc_string / input / output / value_info (ValueInfoProto 不含 TensorProto)
    private val GRAPH_SAFE_FIELDS = setOf(2, 10, 11, 12, 13)

    // NodeProto: input / output / name / op_type / doc_string / domain / overload
    private val NODE_SAFE_FIELDS = setOf(1, 2, 3, 4, 6, 7, 13)

    // AttributeProto: name / f / i / s / floats / ints / strings / doc_string / tp / type_protos / type / ref_attr_name
    private val ATTRIBUTE_SAFE_FIELDS = setOf(1, 2, 3, 4, 7, 8, 9, 13, 14, 15, 20, 21)

    // TensorProto: dims / data_type / segment / *_data / name / raw_data / doc_string
    private val TENSOR_SAFE_FIELDS = setOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)

    // SparseTensorProto: dims
    private val SPARSE_SAFE_FIELDS = setOf(3)

    // FunctionProto: name / input / output / attribute(是字符串列表) / doc_string / opset_import / domain / value_info / overload
    private val FUNCTION_SAFE_FIELDS = setOf(1, 4, 5, 6, 8, 9, 10, 12, 13)

    // StringStringEntryProto: key / value
    private val STRING_STRING_SAFE_FIELDS = setOf(1, 2)

    /** 返回 null 表示通过; 非 null 是可直接回给脚本的拒绝原因 */
    fun inspect(bytes: ByteArray): String? {
        if (bytes.size < MIN_BYTES) return "model file too small to be an ONNX model"
        if (bytes[0] != MAGIC_FIRST_BYTE) return "not an ONNX model (bad protobuf magic)"
        var sawGraph = false
        try {
            val budget = Budget()
            val r = WireReader(bytes, 0, bytes.size)
            var fields = 0
            while (!r.eof()) {
                if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX model has too many fields"
                budget.field()?.let { return it }
                val key = r.varint()
                val field = (key ushr 3).toInt()
                val wire = (key and 0x7L).toInt()
                if (field <= 0) return "invalid protobuf field number"
                when {
                    // ir_version
                    field == 1 && wire == 0 -> r.varint()
                    // graph
                    field == 7 -> {
                        if (wire != 2) return "malformed ONNX ModelProto.graph"
                        scanGraph(r.sub(r.length()), 0, budget)?.let { return it }
                        sawGraph = true
                    }
                    // training_info
                    field == 20 -> {
                        if (wire != 2) return "malformed ONNX ModelProto.training_info"
                        scanTrainingInfo(r.sub(r.length()), 0, budget)?.let { return it }
                    }
                    // functions
                    field == 25 -> {
                        if (wire != 2) return "malformed ONNX ModelProto.functions"
                        scanFunction(r.sub(r.length()), 0, budget)?.let { return it }
                    }
                    // metadata_props (StringStringEntryProto)
                    field == 14 -> {
                        if (wire != 2) return "malformed ONNX ModelProto.metadata_props"
                        scanStringStringEntry(r.sub(r.length()), budget)?.let { return it }
                    }
                    field in MODEL_SAFE_FIELDS -> r.skip(wire)
                    else -> return "unsupported ONNX ModelProto field $field"
                }
            }
        } catch (t: Throwable) {
            return "corrupt ONNX protobuf: ${t.javaClass.simpleName}"
        }
        return if (sawGraph) null else "ONNX model has no graph"
    }

    private fun scanGraph(r: WireReader, depth: Int, budget: Budget): String? {
        if (depth > MAX_DEPTH) return "ONNX model nests deeper than $MAX_DEPTH levels"
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX graph has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when {
                // node
                field == 1 -> {
                    if (wire != 2) return "malformed ONNX GraphProto.node"
                    scanNode(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                // initializer
                field == 5 -> {
                    if (wire != 2) return "malformed ONNX GraphProto.initializer"
                    scanTensor(r.sub(r.length()), budget)?.let { return it }
                }
                // quantization_annotation (TensorAnnotation; 内含的 StringStringEntryProto 也要看)
                field == 14 -> {
                    if (wire != 2) return "malformed ONNX GraphProto.quantization_annotation"
                    scanTensorAnnotation(r.sub(r.length()), budget)?.let { return it }
                }
                // sparse_initializer
                field == 15 -> {
                    if (wire != 2) return "malformed ONNX GraphProto.sparse_initializer"
                    scanSparse(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                // metadata_props
                field == 16 -> {
                    if (wire != 2) return "malformed ONNX GraphProto.metadata_props"
                    scanStringStringEntry(r.sub(r.length()), budget)?.let { return it }
                }
                field in GRAPH_SAFE_FIELDS -> r.skip(wire)
                else -> return "unsupported ONNX GraphProto field $field"
            }
        }
        return null
    }

    private fun scanNode(r: WireReader, depth: Int, budget: Budget): String? {
        if (depth > MAX_DEPTH) return "ONNX model nests deeper than $MAX_DEPTH levels"
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX node has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when {
                // attribute
                field == 5 -> {
                    if (wire != 2) return "malformed ONNX NodeProto.attribute"
                    scanAttribute(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                // metadata_props
                field == 9 -> {
                    if (wire != 2) return "malformed ONNX NodeProto.metadata_props"
                    scanStringStringEntry(r.sub(r.length()), budget)?.let { return it }
                }
                field in NODE_SAFE_FIELDS -> r.skip(wire)
                else -> return "unsupported ONNX NodeProto field $field"
            }
        }
        return null
    }

    private fun scanAttribute(r: WireReader, depth: Int, budget: Budget): String? {
        if (depth > MAX_DEPTH) return "ONNX model nests deeper than $MAX_DEPTH levels"
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX attribute has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when {
                // t (TensorProto)
                field == 5 -> {
                    if (wire != 2) return "malformed ONNX AttributeProto.t"
                    scanTensor(r.sub(r.length()), budget)?.let { return it }
                }
                // g (GraphProto; Constant / 控制流算子折叠出来的子图)
                field == 6 -> {
                    if (wire != 2) return "malformed ONNX AttributeProto.g"
                    scanGraph(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                // tensors (repeated TensorProto)
                field == 10 -> {
                    if (wire != 2) return "malformed ONNX AttributeProto.tensors"
                    scanTensor(r.sub(r.length()), budget)?.let { return it }
                }
                // graphs (repeated GraphProto)
                field == 11 -> {
                    if (wire != 2) return "malformed ONNX AttributeProto.graphs"
                    scanGraph(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                // sparse_tensor
                field == 22 -> {
                    if (wire != 2) return "malformed ONNX AttributeProto.sparse_tensor"
                    scanSparse(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                // sparse_tensors
                field == 23 -> {
                    if (wire != 2) return "malformed ONNX AttributeProto.sparse_tensors"
                    scanSparse(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                field in ATTRIBUTE_SAFE_FIELDS -> r.skip(wire)
                else -> return "unsupported ONNX AttributeProto field $field"
            }
        }
        return null
    }

    private fun scanTrainingInfo(r: WireReader, depth: Int, budget: Budget): String? {
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX training info has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when (field) {
                // initialization / algorithm 都是 GraphProto
                1, 2 -> {
                    if (wire != 2) return "malformed ONNX TrainingInfoProto field $field"
                    scanGraph(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                else -> return "unsupported ONNX TrainingInfoProto field $field"
            }
        }
        return null
    }

    private fun scanFunction(r: WireReader, depth: Int, budget: Budget): String? {
        if (depth > MAX_DEPTH) return "ONNX model nests deeper than $MAX_DEPTH levels"
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX function has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when {
                // node
                field == 7 -> {
                    if (wire != 2) return "malformed ONNX FunctionProto.node"
                    scanNode(r.sub(r.length()), depth + 1, budget)?.let { return it }
                }
                // metadata_props
                field == 11 -> {
                    if (wire != 2) return "malformed ONNX FunctionProto.metadata_props"
                    scanStringStringEntry(r.sub(r.length()), budget)?.let { return it }
                }
                field in FUNCTION_SAFE_FIELDS -> r.skip(wire)
                else -> return "unsupported ONNX FunctionProto field $field"
            }
        }
        return null
    }

    private fun scanTensorAnnotation(r: WireReader, budget: Budget): String? {
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX tensor annotation has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when (field) {
                // tensor_name
                1 -> r.skip(wire)
                // quant_parameter_tensor_names (repeated StringStringEntryProto)
                2 -> {
                    if (wire != 2) return "malformed ONNX TensorAnnotation.quant_parameter_tensor_names"
                    scanStringStringEntry(r.sub(r.length()), budget)?.let { return it }
                }
                else -> return "unsupported ONNX TensorAnnotation field $field"
            }
        }
        return null
    }

    private fun scanStringStringEntry(r: WireReader, budget: Budget): String? {
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX string entry has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            if (field in STRING_STRING_SAFE_FIELDS) {
                r.skip(wire)
            } else {
                return "unsupported ONNX StringStringEntryProto field $field"
            }
        }
        return null
    }

    private fun scanSparse(r: WireReader, depth: Int, budget: Budget): String? {
        if (depth > MAX_DEPTH) return "ONNX model nests deeper than $MAX_DEPTH levels"
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX sparse tensor has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when {
                // values / indices 都是 TensorProto
                field == 1 || field == 2 -> {
                    if (wire != 2) return "malformed ONNX SparseTensorProto field $field"
                    scanTensor(r.sub(r.length()), budget)?.let { return it }
                }
                field in SPARSE_SAFE_FIELDS -> r.skip(wire)
                else -> return "unsupported ONNX SparseTensorProto field $field"
            }
        }
        return null
    }

    private fun scanTensor(r: WireReader, budget: Budget): String? {
        budget.message()?.let { return it }
        var fields = 0
        while (!r.eof()) {
            if (++fields > MAX_FIELDS_PER_MESSAGE) return "ONNX tensor has too many fields"
            budget.field()?.let { return it }
            val key = r.varint()
            val field = (key ushr 3).toInt()
            val wire = (key and 0x7L).toInt()
            if (field <= 0) return "invalid protobuf field number"
            when {
                // external_data (repeated StringStringEntryProto)
                field == 13 -> {
                    if (wire != 2) return "malformed ONNX TensorProto.external_data"
                    return EXTERNAL_REASON
                }
                // data_location (enum, EXTERNAL == 1)
                field == 14 -> {
                    if (wire != 0) return "malformed ONNX TensorProto.data_location"
                    if (r.varint() == 1L) return EXTERNAL_REASON
                }
                // metadata_props
                field == 16 -> {
                    if (wire != 2) return "malformed ONNX TensorProto.metadata_props"
                    scanStringStringEntry(r.sub(r.length()), budget)?.let { return it }
                }
                field in TENSOR_SAFE_FIELDS -> r.skip(wire)
                else -> return "unsupported ONNX TensorProto field $field"
            }
        }
        return null
    }

    /** 整份模型的扫描预算: 字段与子消息总数超限即拒绝 (防止 64MB 恶意文件跑千万次循环) */
    private class Budget {
        private var fields = 0
        private var messages = 0

        fun field(): String? =
            if (++fields > MAX_TOTAL_FIELDS) "ONNX model has too many fields in total" else null

        fun message(): String? =
            if (++messages > MAX_TOTAL_MESSAGES) "ONNX model has too many messages in total" else null
    }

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
