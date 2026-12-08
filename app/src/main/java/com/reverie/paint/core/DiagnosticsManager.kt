/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.reverie.paint.BuildConfig
import com.reverie.paint.MainActivity
import com.reverie.paint.R
import com.reverie.paint.core.stylus.FrontBufferProbe
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 全景系统运行诊断与混合日志提取器。
 * 动态抓取当前进程 Logcat（含 C++ 引擎 qWarning/qDebug 及 Kotlin 日志）、用户行为轨迹、
 * 设备与运行期画布状态快照，并自动进行敏感密码/凭据脱敏，确保用户分享日志时安全且完整。
 */
object DiagnosticsManager {
    private const val TAG = "DiagnosticsManager"
    private const val DEFAULT_LOGCAT_LINES = 500

    /**
     * 按设备品牌与当前适配器配置生成可读的手写笔型号摘要。
     */
    internal fun resolveStylusSummary(
        brand: String,
        manufacturer: String,
        oppoModel: String,
        oppoMode: String,
        huaweiModel: String,
        huaweiMode: String,
        honorModel: String,
        xiaomiModel: String,
        vivoModel: String,
        genericEnabled: Boolean,
    ): String {
        val tag = "$brand $manufacturer".lowercase(Locale.ROOT)
        return when {
            tag.contains("oppo") || tag.contains("oneplus") || tag.contains("realme") ->
                "OPPO/$oppoModel (mode=$oppoMode)"
            tag.contains("huawei") ->
                "Huawei/$huaweiModel (mode=$huaweiMode)"
            tag.contains("honor") ->
                "Honor/$honorModel"
            tag.contains("xiaomi") || tag.contains("redmi") || tag.contains("poco") ->
                "Xiaomi/$xiaomiModel"
            tag.contains("vivo") || tag.contains("iqoo") ->
                "vivo/$vivoModel"
            tag.contains("samsung") ->
                "Samsung/S-Pen (generic=$genericEnabled)"
            genericEnabled ->
                "Generic ($brand)"
            else ->
                "Standard ($brand)"
        }
    }

    /**
     * 对文本中的密码、Token 和私密凭据进行正则脱敏
     */
    fun sanitize(raw: String): String {
        var result = raw
        // 1. URL 嵌入认证密码: http://user:password@host
        result = Regex("""(?i)(https?://[^:/@\s]+:)([^@/\s]+)(@)""").replace(result) {
            "${it.groupValues[1]}[REDACTED]@"
        }
        // 2. Authorization 标头: Authorization: Bearer xxx / Basic xxx
        result = Regex("""(?i)(Authorization\s*[:=]\s*(?:Bearer|Basic)\s+)([^\s"';,]+)""").replace(result) {
            "${it.groupValues[1]}[REDACTED]"
        }
        // 3. 独立 Bearer / Basic 凭据
        result = Regex("""(?i)\b(Bearer|Basic)\s+([A-Za-z0-9+/=._-]{8,})""").replace(result) {
            "${it.groupValues[1]} [REDACTED]"
        }
        // 4. key=value 或 key: "value" 键值对中的敏感数据
        result = Regex("""(?i)("?(?:password|passwd|pwd|token|access_token|secret|api_key|app_secret)"?\s*[:=]\s*["']?)([^"'\s,;]{3,})(["']?)""").replace(result) {
            "${it.groupValues[1]}[REDACTED]${it.groupValues[3]}"
        }
        return result
    }

    private fun isHighFrequencyNoise(line: String): Boolean {
        // 笔刷存储已有独立 tail 专区，过滤 logcat 里的 materialize 刷屏以保护关键事件窗口
        return line.contains("ReverieBrush") && line.contains("materialize")
    }

    /**
     * 动态抓取当前进程最近的 Logcat 输出
     */
    fun captureProcessLogcat(maxLines: Int = DEFAULT_LOGCAT_LINES): List<String> {
        val pid = Process.myPid()
        val deque = ArrayDeque<String>(maxLines)
        var process: java.lang.Process? = null
        try {
            // Android 4.1+ 支持 --pid 参数限定抓取本进程日志
            val cmd = arrayOf("logcat", "-d", "-v", "time", "--pid", pid.toString())
            process = Runtime.getRuntime().exec(cmd)
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (!isHighFrequencyNoise(line)) {
                        if (deque.size >= maxLines) {
                            deque.pollFirst()
                        }
                        deque.addLast(line)
                    }
                    line = reader.readLine()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to capture logcat with --pid, falling back", t)
            try {
                // 兼容兜底: 无 --pid 时读取全部并按当前 pid 过滤
                val fallbackCmd = arrayOf("logcat", "-d", "-v", "time")
                process = Runtime.getRuntime().exec(fallbackCmd)
                val pidStr = pid.toString()
                BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        if (line.contains(pidStr) && !isHighFrequencyNoise(line)) {
                            if (deque.size >= maxLines) {
                                deque.pollFirst()
                            }
                            deque.addLast(line)
                        }
                        line = reader.readLine()
                    }
                }
            } catch (fallbackEx: Throwable) {
                Log.e(TAG, "Logcat capture failed completely", fallbackEx)
                deque.addLast("Logcat capture failed: ${fallbackEx.message}")
            }
        } finally {
            process?.destroy()
        }
        return deque.toList()
    }

    /**
     * 生成全景诊断报告文本
     */
    fun generateDiagnosticsReport(context: Context): String {
        val sb = StringBuilder()
        val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        val timestamp = timeFormat.format(Date())

        sb.append("===================================================\n")
        sb.append("         ReveriePaint Full Diagnostics Report      \n")
        sb.append("===================================================\n")
        sb.append("Time: $timestamp\n")
        sb.append("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        sb.append("Build Type: ${if (BuildConfig.DEBUG) "Debug" else "Release"}\n")

        // 1. 设备与系统
        sb.append("\n--- [Device & OS Info] ---\n")
        sb.append("Brand: ${Build.BRAND}\n")
        sb.append("Manufacturer: ${Build.MANUFACTURER}\n")
        sb.append("Model: ${Build.MODEL}\n")
        sb.append("Device: ${Build.DEVICE}\n")
        sb.append("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        sb.append("Fingerprint: ${Build.FINGERPRINT}\n")

        // 2. 内存状态
        sb.append("\n--- [Memory State] ---\n")
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val memInfo = ActivityManager.MemoryInfo()
                am.getMemoryInfo(memInfo)
                sb.append("Total RAM: ${memInfo.totalMem / (1024 * 1024)} MB\n")
                sb.append("Available RAM: ${memInfo.availMem / (1024 * 1024)} MB\n")
                sb.append("Low Memory Warning: ${memInfo.lowMemory}\n")
                sb.append("Threshold: ${memInfo.threshold / (1024 * 1024)} MB\n")
            }
        } catch (_: Throwable) {}
        val runtime = Runtime.getRuntime()
        sb.append("JVM Heap: Allocated=${(runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)} MB, ")
        sb.append("Total=${runtime.totalMemory() / (1024 * 1024)} MB, Max=${runtime.maxMemory() / (1024 * 1024)} MB\n")
        sb.append("Native Heap: Allocated=${Debug.getNativeHeapAllocatedSize() / (1024 * 1024)} MB, ")
        sb.append("Free=${Debug.getNativeHeapFreeSize() / (1024 * 1024)} MB\n")

        // 3. 画布与运行期状态
        sb.append("\n--- [Active Canvas & Context] ---\n")
        val vm = MainActivity.currentViewModel
        if (vm != null) {
            sb.append("Current Page: ${vm.currentPage}\n")
            sb.append("Document: ${vm.docName} (${vm.docWidth} x ${vm.docHeight}, DPI: ${vm.docDpi})\n")
            sb.append("Layers Count: ${vm.layers.size}, Active Layer: ${vm.currentLayerIndex}\n")
            sb.append("Active Tool: ${vm.currentToolId}\n")
            sb.append("Color Mode: ${vm.colorMode}\n")
            sb.append("Total Strokes: ${vm.totalStrokes}, Elapsed: ${vm.elapsedSeconds}s\n")
            val stylusSummary = resolveStylusSummary(
                brand = Build.BRAND ?: "",
                manufacturer = Build.MANUFACTURER ?: "",
                oppoModel = vm.oppoPencilModel.name,
                oppoMode = vm.oppoPencilModelMode,
                huaweiModel = vm.huaweiPencilModel.name,
                huaweiMode = vm.huaweiPencilModelMode,
                honorModel = vm.honorPencilModel.name,
                xiaomiModel = vm.xiaomiPencilModel.name,
                vivoModel = vm.vivoPencilModel.name,
                genericEnabled = vm.genericStylusEnabled,
            )
            sb.append("Stylus Model: $stylusSummary\n")
        } else {
            sb.append("ViewModel: Not attached or in background\n")
        }

        // 3.5 渲染延迟与前缓冲配置
        sb.append("\n--- [Latency & Render Config] ---\n")
        val refreshSummary = runCatching {
            val act = MainActivity.activityInstance
            val disp = if (act != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) act.display else null
            if (disp != null) {
                val maxHz = disp.supportedModes.maxOfOrNull { it.refreshRate } ?: disp.refreshRate
                String.format(Locale.US, "%.1fHz (max=%.1fHz)", disp.refreshRate, maxHz)
            } else {
                "unavailable"
            }
        }.getOrDefault("unavailable")
        sb.append("Display Refresh: $refreshSummary\n")
        if (vm != null) {
            val activePreset = vm.brushPresets.firstOrNull { it.index == vm.brushPresetIndex }
            sb.append(
                "Render Schedule: ${vm.renderScheduleMode}, CanvasRenderSize: ${vm.renderW}x${vm.renderH}, " +
                    "DisplayTiles: active=${vm.displayTiles.drawable() != null}, " +
                    "oomTripped=${vm.displayTilesUnavailableForDoc}\n"
            )
            sb.append(
                "Prediction: frontBuffer=${vm.frontBufferPredictionEnabled}, " +
                    "stylusOEM=${vm.stylusStrokePredictionEnabled}, " +
                    "lastE2e=${vm.lastE2ePipelineMs}ms, effectiveDelay=${vm.effectivePipelineDelayMs}ms\n"
            )
            sb.append(
                "Smoothing: type=${vm.strokeSmoothingType}, stabilizer=${vm.strokeStabilizer}, " +
                    "streamline=${vm.brushStreamline}, weighted=[${vm.strokeSmoothnessDistanceMin}, " +
                    "${vm.strokeSmoothnessDistanceMax}], smoothP=${vm.strokeSmoothPressure}, " +
                    "scalable=${vm.strokeScalableDistance}\n"
            )
            sb.append(
                "Active Brush: index=${vm.brushPresetIndex}, name=${activePreset?.name ?: "none"}, " +
                    "id=${activePreset?.id ?: "none"}, paintOp=${vm.brushPaintOpId}, " +
                    "size=${vm.brushSize}, opacity=${vm.brushOpacity}, flow=${vm.brushFlow}, " +
                    "spacing=${vm.brushSpacing}, scatter=${vm.brushScatter}, " +
                    "masking=${vm.brushMaskingEnabled}(sp=${vm.brushMaskingSpacing}), " +
                    "texture=${vm.brushTextureEnabled}, tip=${vm.brushTipAsset.ifEmpty { "computed" }}, " +
                    "predTier=${vm.effectivePredictionTier}\n"
            )
        }
        sb.append(
            "FrontBuffer Probe: ${FrontBufferProbe.getDiagnosticSummary()}, " +
                "preserved=${FrontBufferProbe.preservedContentState()}, " +
                "holdAllowed=${FrontBufferProbe.realInkHoldAllowed()}\n"
        )
        sb.append(
            "FrontBuffer Flags: holeMode=${FrontBufferFeatureFlags.holeMode}, " +
                "strict=${FrontBufferFeatureFlags.strict}, " +
                "maxInkAreaPx=${FrontBufferFeatureFlags.maxInkAreaPx}, " +
                "readyGate=${FrontBufferFeatureFlags.readyGate}\n"
        )

        // 3.6 运笔延迟与真墨生命周期内存遥测
        sb.append("\n--- [Stroke Latency & FrontBuffer Telemetry] ---\n")
        sb.append(StrokeLatencyDiag.formatForDiagnostics())

        // 3.7 多人茶绘与 EasyTier 网络遥测
        if (vm != null && (vm.collab.isActive || vm.collab.roomCode.isNotEmpty())) {
            val nd = vm.collab.networkDiag
            sb.append("\n--- [Collab P2P / EasyTier Telemetry] ---\n")
            sb.append(
                "Room: ${vm.collab.roomCode}, Role: ${vm.collab.role}, Phase: ${vm.collab.phase}, " +
                    "SelfPeer: ${vm.collab.selfPeerId}, HostPeer: ${vm.collab.hostPeerId}\n"
            )
            sb.append(
                "EasyTier: running=${nd.easytierRunning}, ready=${nd.ready}, " +
                    "selfVip=${nd.selfVirtualIp}, hostVip=${nd.hostVirtualIp}, " +
                    "udpNat=${nd.selfNatType} (diff=${nd.natDifficultyLevel}), tcpNat=${nd.tcpNatType}, " +
                    "publicIps=${nd.publicIps.joinToString(",")}, err=${nd.errorMsg ?: "none"}\n"
            )
            for (p in vm.collab.peers) {
                val rd = nd.peerRoutes[p.peerId]
                sb.append(
                    "  Peer ${p.peerId} (${p.name}): role=${p.role}, p2p=${p.connectedP2P}, " +
                        "vip=${p.virtualIp}, route=${rd?.routeMode ?: p.routeMode}, " +
                        "proto=${rd?.tunnelProto ?: p.tunnelProto}, rtt=${rd?.latencyMs ?: p.latencyMs}ms, " +
                        "loss=${rd?.lossRate ?: 0f}, nat=${rd?.natType ?: p.natType}, " +
                        "rx=${rd?.rxBytes ?: 0L}, tx=${rd?.txBytes ?: 0L}\n"
                )
            }
        }

        // 4. 用户行为轨迹 (Breadcrumbs)
        sb.append("\n--- [User Action Breadcrumbs (Last 100)] ---\n")
        val crumbs = Breadcrumbs.dump()
        if (crumbs.isEmpty()) {
            sb.append("(No breadcrumb records available)\n")
        } else {
            crumbs.forEach { crumb ->
                sb.append(crumb).append("\n")
            }
        }

        // 5. 最近进程 Logcat
        sb.append("\n--- [Recent Process Logcat (Last 500 Lines, Sanitized)] ---\n")
        val logs = captureProcessLogcat(DEFAULT_LOGCAT_LINES)
        if (logs.isEmpty()) {
            sb.append("(No process logcat entries captured)\n")
        } else {
            logs.forEach { rawLine ->
                sb.append(sanitize(rawLine)).append("\n")
            }
        }

        // 6. 最近一次崩溃日志 (如有)
        val latestCrash = CrashHandler.getLatestCrashLog(context)
        if (!latestCrash.isNullOrBlank()) {
            sb.append("\n--- [Recent Crash Record (Sanitized)] ---\n")
            sb.append(sanitize(latestCrash)).append("\n")
        }

        // 6.5 最近保存失败记录 (如有，重启不丢失)
        val saveFailures = SaveFailureRecorder.formatForDiagnostics(context)
        sb.append(saveFailures)

        // 6.6 外接数位板 / USB HID 诊断
        sb.append("\n--- [External Graphics Tablet / USB HID] ---\n")
        val prefs = try {
            context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        } catch (_: Throwable) {
            null
        }
        if (prefs != null) {
            val enabled = prefs.getBoolean("tabletAdapterEnabled", false)
            val driverMode = prefs.getString("tabletDriverMode", "SYSTEM_MOTION")
            val rotMode = prefs.getString("tabletRotationMode", "DEG_0")
            val scopeMode = prefs.getString("tabletMappingScope", "FULL_WINDOW")
            val aspectMode = prefs.getString("tabletAspectMode", "STRETCH_FILL")
            sb.append("Prefs: enabled=$enabled, driver=$driverMode, rot=$rotMode, scope=$scopeMode, aspect=$aspectMode\n")
        }
        sb.append(com.reverie.paint.core.tablet.TabletDeviceDetector.collectDiagnosticsSummary(context))

        // 7. 笔刷存储日志尾部 (brush_diag/brush.log)
        val brushLog = com.reverie.paint.core.brushstore.BrushDiagnostics.tail()
        if (brushLog.isNotBlank()) {
            sb.append("\n--- [Brush Store Log Tail (Sanitized)] ---\n")
            sb.append(sanitize(brushLog)).append("\n")
        }

        sb.append("\n===================================================\n")
        return sb.toString()
    }

    /**
     * 将诊断日志保存到系统的 Downloads/ReveriePaint_Diagnostics 目录
     */
    fun exportReportToDownloads(context: Context, content: String): String? {
        val fileName = "reverie_diag_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.txt"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ReveriePaint_Diagnostics")
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                "Download/ReveriePaint_Diagnostics/$fileName"
            } else {
                val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = File(downloadDir, "ReveriePaint_Diagnostics")
                if (!targetDir.exists()) targetDir.mkdirs()
                val targetFile = File(targetDir, fileName)
                targetFile.writeText(content)
                targetFile.absolutePath
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to export diagnostics to Downloads", e)
            null
        }
    }

    /**
     * 复制诊断报告到剪贴板
     */
    fun copyReportToClipboard(context: Context, content: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("ReveriePaint Diagnostics", content))
        Toast.makeText(context, R.string.settings_export_log_toast, Toast.LENGTH_SHORT).show()
    }

    /**
     * 调用系统分享面板以文件形式分享诊断报告
     */
    fun shareReport(context: Context, content: String, title: String? = null) {
        try {
            val cacheDir = File(context.cacheDir, "diagnostics").apply { if (!exists()) mkdirs() }
            val fileName = "reverie_diag_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.txt"
            val file = File(cacheDir, fileName)
            file.writeText(content)

            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.diagnostics_share_subject))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooserTitle = title ?: context.getString(R.string.diagnostics_share_title)
            val chooser = Intent.createChooser(intent, chooserTitle).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to share diagnostics report as file", e)
        }
    }
}
