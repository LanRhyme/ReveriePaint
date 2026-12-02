/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.tablet

import android.content.Context
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import com.reverie.paint.model.TabletVendorFamily
import com.reverie.paint.model.TabletVendorRegistry

/** 当前外接数位板硬件与能力快照。 */
internal data class ConnectedTabletSnapshot(
    val connected: Boolean,
    val displayName: String?,
    val vendorId: Int?,
    val productId: Int?,
    val vendorFamily: TabletVendorFamily,
    val inputDeviceId: Int?,
    val aspectRatio: Float,
    val motionMinX: Float,
    val motionMaxX: Float,
    val motionMinY: Float,
    val motionMaxY: Float,
    val usbDevice: UsbDevice?,
    val hasUsbPermission: Boolean,
) {
    val isMotionEventSource: Boolean get() = inputDeviceId != null
    val hasMotionBounds: Boolean get() = motionMaxX > motionMinX && motionMaxY > motionMinY
}

internal object TabletDeviceDetector {

    private val externalTabletKeywords = arrayOf(
        "tablet", "ugee", "xp-pen", "xppen", "huion", "wacom",
        "gaomon", "veikk", "bosto", "parblo", "artisul", "hanvon", "xencelabs",
    )

    fun isLikelyExternalTabletName(name: String?): Boolean {
        val lower = name?.lowercase() ?: return false
        return externalTabletKeywords.any { lower.contains(it) }
    }

    fun isExternalTabletInputDevice(dev: InputDevice): Boolean {
        if (dev.isVirtual) return false
        val isExternal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) dev.isExternal else false
        val sources = dev.sources
        val hasStylus = (sources and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
            (sources and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS
        if (!hasStylus) return false
        if (dev.getMotionRange(MotionEvent.AXIS_X) == null || dev.getMotionRange(MotionEvent.AXIS_Y) == null) {
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return isExternal || (dev.vendorId > 0 && TabletVendorRegistry.isKnownTabletVendor(dev.vendorId))
        }
        return isLikelyExternalTabletName(dev.name)
    }

    fun isHidTabletUsbDevice(device: UsbDevice): Boolean {
        if (TabletVendorRegistry.isKnownTabletVendor(device.vendorId)) return true
        val prodName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            listOfNotNull(device.productName, device.manufacturerName).joinToString(" ")
        } else {
            ""
        }
        if (isLikelyExternalTabletName(prodName)) return true
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_HID &&
                iface.interfaceProtocol == 0 // 非标准鼠标(2)/键盘(1), 常见于数位板 Digitizer 接口
            ) {
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.direction == UsbConstants.USB_DIR_IN &&
                        ep.type == UsbConstants.USB_ENDPOINT_XFER_INT &&
                        ep.maxPacketSize >= 8
                    ) {
                        return isLikelyExternalTabletName(prodName)
                    }
                }
            }
        }
        return false
    }

    fun inspect(context: Context): ConnectedTabletSnapshot {
        val usbManager = try {
            context.getSystemService(Context.USB_SERVICE) as? UsbManager
        } catch (_: Throwable) {
            null
        }
        val inputManager = try {
            context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        } catch (_: Throwable) {
            null
        }

        var matchedInput: InputDevice? = null
        if (inputManager != null) {
            for (id in inputManager.inputDeviceIds) {
                val dev = try {
                    inputManager.getInputDevice(id)
                } catch (_: Throwable) {
                    null
                } ?: continue
                if (isExternalTabletInputDevice(dev)) {
                    matchedInput = dev
                    break
                }
            }
        }

        var matchedUsb: UsbDevice? = null
        var hasUsbPermission = false
        if (usbManager != null) {
            val devices = try {
                usbManager.deviceList.values
            } catch (_: Throwable) {
                emptyList()
            }
            matchedUsb = devices.firstOrNull { isHidTabletUsbDevice(it) }
            if (matchedUsb != null) {
                hasUsbPermission = try {
                    usbManager.hasPermission(matchedUsb)
                } catch (_: Throwable) {
                    false
                }
            }
        }

        val vendorId = matchedUsb?.vendorId ?: matchedInput?.vendorId?.takeIf { it > 0 }
        val productId = matchedUsb?.productId ?: matchedInput?.productId?.takeIf { it > 0 }
        val usbName = matchedUsb?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                it.productName?.trim()?.takeIf { n -> n.isNotEmpty() }
                    ?: it.manufacturerName?.trim()
            } else null
        }
        val inputName = matchedInput?.name?.trim()?.takeIf { it.isNotEmpty() }
        val displayName = TabletVendorRegistry.friendlyProductName(
            vendorId ?: 0,
            productId ?: 0,
            usbName ?: inputName,
        )

        val rx = matchedInput?.getMotionRange(MotionEvent.AXIS_X)
        val ry = matchedInput?.getMotionRange(MotionEvent.AXIS_Y)
        val minX = rx?.min ?: 0f
        val maxX = rx?.max ?: 0f
        val minY = ry?.min ?: 0f
        val maxY = ry?.max ?: 0f
        val spanX = (maxX - minX)
        val spanY = (maxY - minY)
        val aspect = if (spanX > 1f && spanY > 1f) {
            (spanX / spanY).coerceIn(0.25f, 4f)
        } else {
            1.6f
        }

        val family = TabletVendorRegistry.classifyVendor(vendorId ?: 0, displayName)
        return ConnectedTabletSnapshot(
            connected = matchedUsb != null || matchedInput != null,
            displayName = displayName,
            vendorId = vendorId,
            productId = productId,
            vendorFamily = family,
            inputDeviceId = matchedInput?.id,
            aspectRatio = aspect,
            motionMinX = minX,
            motionMaxX = maxX,
            motionMinY = minY,
            motionMaxY = maxY,
            usbDevice = matchedUsb,
            hasUsbPermission = hasUsbPermission,
        )
    }

    /** 热路径快速判定某 MotionEvent 是否来自外接数位板。 */
    fun isExternalTabletEvent(event: MotionEvent, cachedDeviceId: Int?): Boolean {
        val devId = event.deviceId
        if (devId <= 0) return false
        if (cachedDeviceId != null) {
            return devId == cachedDeviceId
        }
        val dev = event.device ?: return false
        return isExternalTabletInputDevice(dev)
    }

    fun collectDiagnosticsSummary(context: Context): String {
        val sb = StringBuilder()
        val snap = inspect(context)
        sb.append("Detected: connected=${snap.connected}, name=${snap.displayName}, ")
        sb.append("vid=${snap.vendorId?.let { "0x%04X".format(it) } ?: "null"}, ")
        sb.append("pid=${snap.productId?.let { "0x%04X".format(it) } ?: "null"}, ")
        sb.append("family=${snap.vendorFamily}, inputId=${snap.inputDeviceId}, ")
        sb.append("hasMotionBounds=${snap.hasMotionBounds}, hasUsbPerm=${snap.hasUsbPermission}\n")

        val inputManager = try {
            context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        } catch (_: Throwable) {
            null
        }
        if (inputManager != null) {
            for (id in inputManager.inputDeviceIds) {
                val dev = try {
                    inputManager.getInputDevice(id)
                } catch (_: Throwable) {
                    null
                } ?: continue
                val sources = dev.sources
                val hasStylus = (sources and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS ||
                    (sources and InputDevice.SOURCE_BLUETOOTH_STYLUS) == InputDevice.SOURCE_BLUETOOTH_STYLUS
                if (hasStylus || isLikelyExternalTabletName(dev.name)) {
                    val isExt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) dev.isExternal else null
                    sb.append("  Input[$id]: name='${dev.name}', vid=0x%04X, pid=0x%04X, external=$isExt, sources=0x%X\n".format(dev.vendorId, dev.productId, sources))
                }
            }
        }

        val usbManager = try {
            context.getSystemService(Context.USB_SERVICE) as? UsbManager
        } catch (_: Throwable) {
            null
        }
        if (usbManager != null) {
            val devs = try {
                usbManager.deviceList.values
            } catch (_: Throwable) {
                emptyList()
            }
            for (d in devs) {
                val perm = try {
                    usbManager.hasPermission(d)
                } catch (_: Throwable) {
                    false
                }
                val pName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) d.productName else null
                sb.append("  USB[${d.deviceName}]: name='$pName', vid=0x%04X, pid=0x%04X, perm=$perm, ifaces=${d.interfaceCount}\n".format(d.vendorId, d.productId))
                for (i in 0 until d.interfaceCount) {
                    val iface = d.getInterface(i)
                    if (iface.interfaceClass != UsbConstants.USB_CLASS_HID) continue
                    for (e in 0 until iface.endpointCount) {
                        val ep = iface.getEndpoint(e)
                        if (ep.direction == UsbConstants.USB_DIR_IN && ep.type == UsbConstants.USB_ENDPOINT_XFER_INT) {
                            sb.append("    HID iface=${iface.id} proto=${iface.interfaceProtocol} ep=0x%02X maxPkt=${ep.maxPacketSize}\n".format(ep.address))
                        }
                    }
                }
            }
        }
        return sb.toString()
    }
}
