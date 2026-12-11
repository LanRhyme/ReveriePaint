/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * NetHttpClient.kt - 插件网络出口 (java.net.HttpURLConnection, 不带 Cookie 的最小客户端)
 *
 * 安全边界:
 * - 协议白名单: 仅 http/https; file/content/jar 等在 openConnection 之前就拒绝
 * - 重定向: 手动跟随, 最多 3 跳, 每一跳重新校验协议白名单与 URL 长度
 * - 请求头: 数量/名称/值长度上限, 禁 CRLF 注入; Cookie/Host/Connection/Content-Length 等一律禁止
 * - 全局 CookieHandler 存在时直接 fail-closed (HttpURLConnection 会自动附带 Cookie)
 * - 响应体硬上限: 超出即截断并标记 truncated, 不再继续读
 * - 全程不抛未捕获异常 (插件工作线程的未捕获异常会杀进程)
 */
package com.reverie.paint.core.plugin

import android.util.Base64
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.CookieHandler
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 网络能力硬上限 (全部不可被插件参数突破, 参数只能在此范围内取值) */
/** 跨主机重定向时必须丢弃的凭证类请求头 (否则插件设的凭证会泄露给跳转目标) */
private val SENSITIVE_HEADERS = setOf(
    "authorization",
    "proxy-authorization",
    "www-authenticate",
    "x-api-key",
    "api-key",
)

internal object NetLimits {
    const val DEFAULT_TIMEOUT_MS = 10_000
    const val MIN_TIMEOUT_MS = 1_000
    const val MAX_TIMEOUT_MS = 30_000

    /** net.fetch / net.request 响应体默认与最大上限 */
    const val DEFAULT_MAX_BYTES = 4L * 1024 * 1024
    const val MIN_MAX_BYTES = 1_024L
    const val MAX_MAX_BYTES = 32L * 1024 * 1024

    const val MAX_REDIRECTS = 3
    const val MAX_HEADERS = 32
    const val MAX_HEADER_NAME = 128
    const val MAX_HEADER_VALUE = 4096
    const val MAX_RESPONSE_HEADERS = 64
    const val MAX_URL_LENGTH = 4096
    const val MAX_REQUEST_BODY_BYTES = 8L * 1024 * 1024

    /** 流式分块大小 (每块 ≤ 64 KiB) */
    const val CHUNK_BYTES = 64 * 1024

    /** net.result 单次读取上限 */
    const val MAX_RESULT_BYTES = 1L * 1024 * 1024
}

/** 一次已校验的网络请求 (参数解析后不可变) */
internal class NetRequest(
    val url: String,
    val method: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray?,
    val timeoutMs: Int,
    val maxBytes: Long,
)

/** 一次请求的结果; error != null 表示失败, cancelled 表示被外部取消 */
internal class NetOutcome(
    val status: Int = 0,
    val headers: JSONObject = JSONObject(),
    val bodyBytes: ByteArray? = null,
    val bytes: Long = 0L,
    val truncated: Boolean = false,
    val finalUrl: String = "",
    val error: String? = null,
    val cancelled: Boolean = false,
) {
    companion object {
        fun failure(message: String): NetOutcome = NetOutcome(error = message)
        fun cancelledOutcome(message: String = "request cancelled"): NetOutcome =
            NetOutcome(error = message, cancelled = true)
    }
}

/** 参数解析: 返回 (request, errorMessage), 二者必有其一为 null */
internal object NetRequestParser {

    private val ALLOWED_METHODS = setOf("GET", "POST", "PUT", "DELETE", "HEAD", "OPTIONS")

    /** 插件不得自设的请求头: Cookie 一律禁止, 其余由 HttpURLConnection 托管 (伪造会破坏协议语义) */
    private val BLOCKED_HEADERS = setOf(
        "cookie",
        "set-cookie",
        "host",
        "connection",
        "content-length",
        "transfer-encoding",
        "upgrade",
    )

    fun parse(args: JSONObject, defaultMaxBytes: Long, hardMaxBytes: Long = NetLimits.MAX_MAX_BYTES): Pair<NetRequest?, String?> {
        val url = args.optString("url", "").trim()
        if (url.isEmpty()) return null to "url required"
        if (url.length > NetLimits.MAX_URL_LENGTH) return null to "url too long"
        if (url.any { it.code < 0x20 || it.code == 0x7f }) return null to "url contains control characters"
        val scheme = url.substringBefore(':', "").lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            return null to "unsupported url scheme (http/https only)"
        }

        val method = args.optString("method", "GET").trim().uppercase(Locale.US)
        if (method !in ALLOWED_METHODS) {
            return null to "unsupported method (GET/POST/PUT/DELETE/HEAD/OPTIONS)"
        }

        val headers = ArrayList<Pair<String, String>>()
        val headerObj = args.optJSONObject("headers")
        if (headerObj != null) {
            val keys = headerObj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                if (headers.size >= NetLimits.MAX_HEADERS) {
                    return null to "too many headers (max ${NetLimits.MAX_HEADERS})"
                }
                if (name.isEmpty() || name.length > NetLimits.MAX_HEADER_NAME) {
                    return null to "invalid header name"
                }
                if (name.any { it.code < 0x21 || it.code == 0x7f }) return null to "invalid header name"
                val lower = name.lowercase(Locale.US)
                if (lower in BLOCKED_HEADERS) return null to "header not allowed: $lower"
                val raw = headerObj.opt(name)
                val value = if (raw is String) raw else raw?.toString() ?: ""
                if (value.length > NetLimits.MAX_HEADER_VALUE) return null to "header value too long"
                if (value.any { (it.code < 0x20 && it != '\t') || it.code == 0x7f }) {
                    return null to "invalid header value"
                }
                headers.add(name to value)
            }
        }

        var body: ByteArray? = null
        if (args.has("body") && !args.isNull("body")) {
            val raw = args.optString("body", "")
            val encoding = args.optString("bodyEncoding", "utf8").lowercase(Locale.US)
            val decoded: ByteArray = when (encoding) {
                "utf8" -> raw.toByteArray(Charsets.UTF_8)
                "base64" -> try {
                    Base64.decode(raw, Base64.DEFAULT)
                } catch (_: Exception) {
                    return null to "invalid base64 body"
                }
                else -> return null to "unsupported bodyEncoding (utf8/base64)"
            }
            if (decoded.size > NetLimits.MAX_REQUEST_BODY_BYTES) return null to "request body too large"
            // HttpURLConnection 对 GET/HEAD 开 doOutput 会把方法悄悄改成 POST: 直接拒绝
            if (method == "GET" || method == "HEAD") return null to "body not allowed for $method"
            body = decoded
        }

        val timeoutMs = args.optLong("timeoutMs", NetLimits.DEFAULT_TIMEOUT_MS.toLong())
            .coerceIn(NetLimits.MIN_TIMEOUT_MS.toLong(), NetLimits.MAX_TIMEOUT_MS.toLong())
            .toInt()
        val maxBytes = args.optLong("maxBytes", defaultMaxBytes)
            .coerceIn(NetLimits.MIN_MAX_BYTES, minOf(NetLimits.MAX_MAX_BYTES, hardMaxBytes))

        return NetRequest(url, method, headers, body, timeoutMs, maxBytes) to null
    }
}

/** 网络与后台派发用的有界线程池 (全部 daemon, 不阻止进程退出) */
internal object NetExecutors {
    val http: ExecutorService = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "reverie-plugin-net").apply { isDaemon = true }
    }

    /** 定时任务到点后的宿主 API 重入: 单线程串行, 避免与并发脚本运行交错 */
    val dispatch: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reverie-plugin-job").apply { isDaemon = true }
    }

    /**
     * 取消/清理路径的落盘回收 (删 .bin / 删插件目录 / 清扫残留)。
     * 主线程上的取消 (停用/卸载/切文档/升级) 绝不能同步删文件, 统一挪到这条单线程;
     * 与 http 池隔离, 免得 4 条请求把回收任务饿死。
     */
    val cleanup: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reverie-plugin-netclean").apply { isDaemon = true }
    }
}

/** 并发闸门: 在途网络请求总数上限 (同步 fetch 与异步 job 共用) */
internal object NetGate {
    private const val MAX_CONCURRENT = 4
    private val semaphore = Semaphore(MAX_CONCURRENT)

    fun tryAcquire(): Boolean = semaphore.tryAcquire()

    fun release() {
        semaphore.release()
    }
}

internal object NetHttpClient {

    /**
     * 执行一次请求。
     *
     * @param sinkFile 非 null 时响应体写文件 (异步 job), 否则攒在内存 (同步 fetch)
     * @param onChunk 每落下一块 (≤64 KiB) 回调一次, 参数为累计字节数
     */
    fun execute(
        req: NetRequest,
        cancel: AtomicBoolean,
        connSlot: AtomicReference<HttpURLConnection?>,
        sinkFile: File?,
        onChunk: ((Long) -> Unit)?,
    ): NetOutcome {
        var method = req.method
        var body = req.body
        var current = req.url
        var redirects = 0
        var sink: OutputStream? = null
        try {
            // HttpURLConnection 会自动带上全局 CookieHandler 里的 Cookie: 存在即拒绝, 不做"尽力而为"
            if (CookieHandler.getDefault() != null) {
                return NetOutcome.failure("global cookie handler present; plugin network disabled")
            }
            if (sinkFile != null) {
                sinkFile.parentFile?.mkdirs()
                sink = FileOutputStream(sinkFile)
            }
            // 闭包内不能对被捕获的 var 做智能转换, 落一份 val 副本
            val fileSink: OutputStream? = sink
            val mem = if (sinkFile == null) ByteArrayOutputStream() else null
            val initialHost = try {
                URL(req.url).host
            } catch (_: Exception) {
                ""
            }

            while (true) {
                if (cancel.get()) return NetOutcome.cancelledOutcome()
                val url = try {
                    URL(current)
                } catch (_: Exception) {
                    return NetOutcome.failure("invalid url")
                }
                val protocol = url.protocol.lowercase(Locale.US)
                // 每一跳 (含重定向目标) 都重新过协议白名单, 且在 openConnection 之前
                if (protocol != "http" && protocol != "https") {
                    return NetOutcome.failure("unsupported url scheme (http/https only)")
                }
                if (url.host.isNullOrEmpty()) return NetOutcome.failure("url host required")

                val raw = try {
                    url.openConnection()
                } catch (e: Exception) {
                    return NetOutcome.failure("connect failed: ${e.javaClass.simpleName}")
                }
                if (raw !is HttpURLConnection) {
                    return NetOutcome.failure("unsupported connection type")
                }
                val conn = raw
                connSlot.set(conn)
                try {
                    conn.instanceFollowRedirects = false
                    val crossHost = !url.host.equals(initialHost, ignoreCase = true)
                    conn.useCaches = false
                    conn.connectTimeout = req.timeoutMs
                    conn.readTimeout = req.timeoutMs
                    conn.requestMethod = method
                    if (req.headers.none { it.first.equals("accept-encoding", ignoreCase = true) }) {
                        // 不主动要压缩: 避免宿主侧出现"声明长度与实际字节不一致"的截断误判
                        conn.setRequestProperty("Accept-Encoding", "identity")
                    }
                    for ((k, v) in req.headers) {
                        // 跨主机重定向不得带走凭证: 否则插件设的 Authorization 会泄露给跳转目标
                        if (crossHost && SENSITIVE_HEADERS.any { it.equals(k, ignoreCase = true) }) continue
                        conn.setRequestProperty(k, v)
                    }
                    // body 是会被重定向改写的 var, 落一份 val 副本供闭包内使用
                    val payload: ByteArray? = body
                    if (payload != null) {
                        conn.doOutput = true
                        conn.setFixedLengthStreamingMode(payload.size)
                        conn.outputStream.use { it.write(payload) }
                    }
                    if (cancel.get()) return NetOutcome.cancelledOutcome()

                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location")
                        if (!location.isNullOrBlank()) {
                            if (redirects >= NetLimits.MAX_REDIRECTS) {
                                return NetOutcome.failure("too many redirects (max ${NetLimits.MAX_REDIRECTS})")
                            }
                            val next = try {
                                URL(url, location)
                            } catch (_: Exception) {
                                return NetOutcome.failure("invalid redirect target")
                            }
                            val nextProtocol = next.protocol.lowercase(Locale.US)
                            if (nextProtocol != "http" && nextProtocol != "https") {
                                return NetOutcome.failure("redirect to unsupported url scheme")
                            }
                            if (next.toString().length > NetLimits.MAX_URL_LENGTH) {
                                return NetOutcome.failure("redirect url too long")
                            }
                            redirects++
                            // 303 以及 301/302 + POST 按 HTTP 语义降级为 GET 并丢弃请求体
                            if (code == 303 || ((code == 301 || code == 302) && method == "POST")) {
                                method = "GET"
                                body = null
                            }
                            current = next.toString()
                            continue
                        }
                        // 没有 Location 的 3xx: 当作最终响应原样返回
                    }

                    val headers = collectHeaders(conn)
                    val stream: InputStream? = try {
                        if (code >= 400) conn.errorStream else conn.inputStream
                    } catch (_: Exception) {
                        null
                    }
                    var total = 0L
                    var truncated = false
                    // 不用 use {}: 闭包内的 break 不能跳出外层循环 (inline lambda 也不允许跨边界 break)
                    val input: InputStream? = if (stream != null) BufferedInputStream(stream) else null
                    try {
                        if (input != null && method != "HEAD") {
                            val buf = ByteArray(NetLimits.CHUNK_BYTES)
                            while (true) {
                                if (cancel.get()) return NetOutcome.cancelledOutcome()
                                val n = input.read(buf)
                                if (n < 0) break
                                val room = req.maxBytes - total
                                if (room <= 0L) {
                                    truncated = true
                                    break
                                }
                                val take = if (n.toLong() > room) room.toInt() else n
                                if (fileSink != null) {
                                    fileSink.write(buf, 0, take)
                                } else {
                                    mem!!.write(buf, 0, take)
                                }
                                total += take
                                if (take < n) {
                                    truncated = true
                                    break
                                }
                                onChunk?.invoke(total)
                            }
                        }
                    } finally {
                        try {
                            input?.close()
                        } catch (_: Throwable) {
                        }
                    }
                    return NetOutcome(
                        status = code,
                        headers = headers,
                        bodyBytes = mem?.toByteArray(),
                        bytes = total,
                        truncated = truncated,
                        finalUrl = url.toString(),
                    )
                } finally {
                    connSlot.set(null)
                    try {
                        conn.disconnect()
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (t: Throwable) {
            if (cancel.get()) return NetOutcome.cancelledOutcome()
            return NetOutcome.failure("network error: ${t.javaClass.simpleName}")
        } finally {
            try {
                sink?.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun collectHeaders(conn: HttpURLConnection): JSONObject {
        val out = JSONObject()
        val fields = try {
            conn.headerFields
        } catch (_: Exception) {
            null
        } ?: return out
        var count = 0
        for (entry in fields.entries) {
            val name: String? = entry.key
            if (name.isNullOrEmpty()) continue
            val lower = name.lowercase(Locale.US)
            if (lower == "set-cookie") continue
            if (count >= NetLimits.MAX_RESPONSE_HEADERS) break
            val joined = try {
                entry.value?.joinToString(", ") ?: ""
            } catch (_: Exception) {
                ""
            }
            val capped = if (joined.length > NetLimits.MAX_HEADER_VALUE) {
                joined.substring(0, NetLimits.MAX_HEADER_VALUE)
            } else {
                joined
            }
            try {
                out.put(lower, capped)
            } catch (_: Exception) {
            }
            count++
        }
        return out
    }

    /** 按 Content-Type 判断响应体是否按文本返回 */
    fun isTextual(contentType: String): Boolean {
        val ct = contentType.lowercase(Locale.US)
        return ct.startsWith("text/") ||
            ct.contains("json") ||
            ct.contains("xml") ||
            ct.contains("javascript") ||
            ct.contains("x-www-form-urlencoded")
    }

    /** 严格 UTF-8 解码; 含非法序列返回 null (调用方回落 base64) */
    fun decodeUtf8(bytes: ByteArray): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    } catch (_: Throwable) {
        null
    }

    /** 返回 (encoding, body): 文本优先, 不可解码则 base64 */
    fun bodyField(bytes: ByteArray, textual: Boolean): Pair<String, String> {
        if (textual) {
            val text = decodeUtf8(bytes)
            if (text != null) return "utf8" to text
        }
        return "base64" to Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}
