/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.tablet

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.reverie.paint.model.MutableTabletHidFrame
import com.reverie.paint.model.ParsedDigitizerLayout
import com.reverie.paint.model.TabletVendorFamily
import com.reverie.paint.model.TabletVendorRegistry
import com.reverie.paint.model.HidReportDescriptorParser
import com.reverie.paint.model.UcLogicDeviceBounds

/**
 * USB Host 独占直连数位板会话:
 * 通过 `UsbManager.claimInterface(iface, true)` 卸载系统内核 HID 驱动,
 * 直接在高优先级后台线程解码中断 IN 端点笔触与按键, 免 Root 绕过 Android 15+ 悬停吞触控拦截。
 */
internal class UsbTabletHostSession(
    context: Context,
    private val onStateChanged: () -> Unit,
    private val onFrame: (MutableTabletHidFrame) -> Unit,
) {
    companion object {
        private const val TAG = "ReverieUsbTablet"
        private const val ACTION_USB_PERMISSION = "com.reverie.paint.USB_TABLET_PERMISSION"
        private const val RING_SIZE = 32
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val usbManager: UsbManager? = try {
        appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
    } catch (_: Throwable) {
        null
    }

    @Volatile
    var isStreaming: Boolean = false
        private set

    @Volatile
    var activeAspectRatio: Float = 1.6f
        private set

    @Volatile
    var activeDeviceName: String? = null
        private set

    @Volatile
    var lastStatusDetail: String? = null
        private set

    private var activeDevice: UsbDevice? = null
    private var connection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var readerThread: Thread? = null
    @Volatile
    private var running = false
    private var receiverRegistered = false

    // 预分配环形缓冲区: reader 线程写入, mainHandler 消费, 全程零堆分配
    private val ring = Array(RING_SIZE) { MutableTabletHidFrame() }
    private val ringLock = Any()
    private var ringHead = 0
    private var ringTail = 0
    private var ringCount = 0
    private var drainScheduled = false

    private val drainRunnable = Runnable {
        while (true) {
            val frame: MutableTabletHidFrame? = synchronized(ringLock) {
                drainScheduled = false
                if (ringCount <= 0) {
                    null
                } else {
                    val item = ring[ringHead]
                    ringHead = (ringHead + 1) % RING_SIZE
                    ringCount--
                    item
                }
            }
            if (frame == null) break
            onFrame(frame)
            val more = synchronized(ringLock) {
                if (ringCount > 0 && !drainScheduled) {
                    drainScheduled = true
                    true
                } else {
                    false
                }
            }
            if (!more) break
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val dev = usbDeviceExtra(intent)
                    if (granted && dev != null) {
                        start(dev)
                    } else {
                        lastStatusDetail = "usb_permission_denied"
                    }
                    onStateChanged()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    onStateChanged()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val dev = usbDeviceExtra(intent)
                    if (dev == null || dev.deviceId == activeDevice?.deviceId) {
                        stop()
                    }
                    onStateChanged()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun usbDeviceExtra(intent: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(usbReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(usbReceiver, filter)
            }
            receiverRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register USB receiver: ${t.message}")
        }
    }

    fun unregisterReceiver() {
        if (!receiverRegistered) return
        try {
            appContext.unregisterReceiver(usbReceiver)
        } catch (_: Throwable) {}
        receiverRegistered = false
    }

    fun requestPermission(device: UsbDevice) {
        val mgr = usbManager ?: return
        if (mgr.hasPermission(device)) {
            start(device)
            return
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName)
        val pi = PendingIntent.getBroadcast(appContext, 0, intent, flags)
        try {
            mgr.requestPermission(device, pi)
        } catch (t: Throwable) {
            Log.w(TAG, "requestPermission failed: ${t.message}")
        }
    }

    @Synchronized
    fun start(device: UsbDevice): Boolean {
        val mgr = usbManager ?: return false
        if (!mgr.hasPermission(device)) return false
        if (running && activeDevice?.deviceId == device.deviceId) return true
        stop()

        val conn = try {
            mgr.openDevice(device)
        } catch (t: Throwable) {
            Log.w(TAG, "openDevice failed: ${t.message}")
            null
        } ?: return false

        val candidate = findBestPenInterfaceAndEndpoint(device)
        if (candidate == null) {
            conn.close()
            lastStatusDetail = "no_hid_endpoint"
            onStateChanged()
            return false
        }

        val (iface, endpoint) = candidate
        if (!conn.claimInterface(iface, true)) {
            conn.close()
            lastStatusDetail = "claim_failed"
            onStateChanged()
            return false
        }

        val vendorFamily = TabletVendorRegistry.classifyVendor(
            device.vendorId,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) device.productName else null,
        )
        val hidDescriptor = readHidReportDescriptor(conn, iface.id)
        val parsedLayout = hidDescriptor?.let { HidReportDescriptorParser.parsePenLayout(it) }
        val vendorBounds = probeVendorBounds(conn, vendorFamily) ?: UcLogicDeviceBounds(
            maxX = parsedLayout?.x?.logicalMax ?: 32767,
            maxY = parsedLayout?.y?.logicalMax ?: 32767,
            maxPressure = parsedLayout?.pressure?.logicalMax ?: 8191,
        )
        if (parsedLayout == null && vendorFamily == TabletVendorFamily.UGEE_XPPEN) {
            tryEnableUgeePenMode(conn, iface.id)
        }

        activeAspectRatio = parsedLayout?.aspectRatio ?: vendorBounds.aspectRatio
        activeDevice = device
        connection = conn
        claimedInterface = iface
        activeDeviceName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            device.productName?.trim()?.takeIf { it.isNotEmpty() } ?: vendorFamily.displayName
        } else {
            vendorFamily.displayName
        }
        running = true
        isStreaming = true
        lastStatusDetail = if (parsedLayout != null) "hid_descriptor" else "vendor_${vendorFamily.name.lowercase()}"

        val t = Thread({
            runReaderLoop(conn, endpoint, parsedLayout, vendorFamily, vendorBounds)
        }, "ReverieUsbTablet")
        readerThread = t
        t.start()
        Log.i(TAG, "Started USB direct tablet session: ${activeDeviceName}, mode=$lastStatusDetail, aspect=$activeAspectRatio")
        onStateChanged()
        return true
    }

    @Synchronized
    fun stop() {
        running = false
        isStreaming = false
        val t = readerThread
        readerThread = null
        val conn = connection
        val iface = claimedInterface
        connection = null
        claimedInterface = null
        activeDevice = null
        activeDeviceName = null
        if (conn != null) {
            try {
                if (iface != null) conn.releaseInterface(iface)
            } catch (_: Throwable) {}
            try {
                conn.close()
            } catch (_: Throwable) {}
        }
        t?.interrupt()
        synchronized(ringLock) {
            ringHead = 0
            ringTail = 0
            ringCount = 0
            drainScheduled = false
        }
        mainHandler.removeCallbacks(drainRunnable)
        onStateChanged()
    }

    private fun runReaderLoop(
        conn: UsbDeviceConnection,
        endpoint: UsbEndpoint,
        parsedLayout: ParsedDigitizerLayout?,
        vendorFamily: TabletVendorFamily,
        vendorBounds: UcLogicDeviceBounds,
    ) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        } catch (_: Throwable) {}

        val pktSize = endpoint.maxPacketSize.coerceIn(8, 64)
        val buf = ByteArray(pktSize)
        val scratch = MutableTabletHidFrame()
        var consecutiveErrors = 0

        while (running) {
            val read = try {
                conn.bulkTransfer(endpoint, buf, pktSize, 40)
            } catch (_: Throwable) {
                -1
            }
            if (!running) break
            if (read < 0) {
                // 超时 (-1) 在无笔靠近时属正常空闲; 仅在设备拔出导致连续报错时检查
                consecutiveErrors++
                if (consecutiveErrors > 500) {
                    // 无数据持续 20s 保持继续等待而不误退出
                    consecutiveErrors = 0
                }
                continue
            }
            consecutiveErrors = 0
            if (read == 0) continue

            val decoded = if (parsedLayout != null) {
                parsedLayout.decode(buf, read, scratch)
            } else {
                TabletVendorRegistry.decodeVendorFallbackReport(
                    family = vendorFamily,
                    report = buf,
                    length = read,
                    bounds = vendorBounds,
                    out = scratch,
                )
            }
            if (decoded) {
                enqueueFrame(scratch)
            }
        }
    }

    private fun enqueueFrame(src: MutableTabletHidFrame) {
        val shouldPost = synchronized(ringLock) {
            if (ringCount >= RING_SIZE) {
                // 满队列时丢弃最老的纯移动悬停帧, 保留最新点位
                ringHead = (ringHead + 1) % RING_SIZE
                ringCount--
            }
            val dst = ring[ringTail]
            dst.hasPenData = src.hasPenData
            dst.inRange = src.inRange
            dst.tipDown = src.tipDown
            dst.eraser = src.eraser
            dst.button1 = src.button1
            dst.button2 = src.button2
            dst.button3 = src.button3
            dst.nx = src.nx
            dst.ny = src.ny
            dst.pressure = src.pressure
            dst.tiltXDeg = src.tiltXDeg
            dst.tiltYDeg = src.tiltYDeg
            dst.padButtonIndex = src.padButtonIndex
            ringTail = (ringTail + 1) % RING_SIZE
            ringCount++
            if (!drainScheduled) {
                drainScheduled = true
                true
            } else {
                false
            }
        }
        if (shouldPost) {
            mainHandler.post(drainRunnable)
        }
    }

    private fun findBestPenInterfaceAndEndpoint(device: UsbDevice): Pair<UsbInterface, UsbEndpoint>? {
        var fallback: Pair<UsbInterface, UsbEndpoint>? = null
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass != UsbConstants.USB_CLASS_HID) continue
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.direction == UsbConstants.USB_DIR_IN && ep.type == UsbConstants.USB_ENDPOINT_XFER_INT) {
                    // 优先选取 protocol == 0 (非标准鼠标/键盘接口) 的大包数位板端点
                    if (iface.interfaceProtocol == 0 && ep.maxPacketSize >= 8) {
                        return iface to ep
                    }
                    if (fallback == null) fallback = iface to ep
                }
            }
        }
        return fallback
    }

    private fun readHidReportDescriptor(conn: UsbDeviceConnection, interfaceId: Int): ByteArray? {
        val buf = ByteArray(512)
        val n = try {
            conn.controlTransfer(0x81, 0x06, 0x2200, interfaceId, buf, buf.size, 300)
        } catch (_: Throwable) {
            -1
        }
        return if (n > 8) buf.copyOf(n) else null
    }

    private fun probeVendorBounds(conn: UsbDeviceConnection, family: TabletVendorFamily): UcLogicDeviceBounds? {
        if (family != TabletVendorFamily.UGEE_XPPEN && family != TabletVendorFamily.HUION_UCLOGIC) return null
        val buf = ByteArray(64)
        for (idx in intArrayOf(0x64, 0xC8)) {
            val n = try {
                conn.controlTransfer(0x80, 0x06, 0x0300 or idx, 0x0409, buf, buf.size, 250)
            } catch (_: Throwable) {
                -1
            }
            if (n >= 12) {
                val payload = ByteArray((n - 2) / 2)
                for (k in payload.indices) {
                    payload[k] = buf[2 + k * 2]
                }
                TabletVendorRegistry.parseUcLogicParams(payload)?.let { return it }
            }
        }
        return null
    }

    private fun tryEnableUgeePenMode(conn: UsbDeviceConnection, interfaceId: Int) {
        try {
            val cmd = byteArrayOf(0x02, 0xB0.toByte(), 0x04)
            conn.controlTransfer(0x21, 0x09, 0x0202, interfaceId, cmd, cmd.size, 200)
        } catch (_: Throwable) {}
    }
}
