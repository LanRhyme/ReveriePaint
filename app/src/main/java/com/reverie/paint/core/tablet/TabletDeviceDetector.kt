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
import com.reverie.paint.model.TabletInputNode
import com.reverie.paint.model.TabletInputs
import com.reverie.paint.model.TabletVendorFamily
import com.reverie.paint.model.TabletVendorRegistry

/** 当前外接数位板硬件与能力快照。 */
internal data class ConnectedTabletSnapshot(
    val connected: Boolean,
    val displayName: String?,
    val vendorId: Int?,
    val productId: Int?,
    val vendorFamily: TabletVendorFamily,
    val inputs: TabletInputs,
    val aspectRatio: Float,
    val motionMinX: Float,
    val motionMaxX: Float,
    val motionMinY: Float,
    val motionMaxY: Float,
    val usbDevice: UsbDevice?,
    val hasUsbPermission: Boolean,
) {
    val inputDeviceId: Int? get() = inputs.primary?.id
    val isMotionEventSource: Boolean get() = inputs.primary != null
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

    private fun inputNode(dev: InputDevice, usb: UsbDevice?): TabletInputNode? {
        if (dev.id <= 0 || dev.isVirtual) return null
        val pen = dev.supportsSource(InputDevice.SOURCE_STYLUS) ||
            dev.supportsSource(InputDevice.SOURCE_BLUETOOTH_STYLUS)
        val mouse = dev.supportsSource(InputDevice.SOURCE_MOUSE)
        if (!pen && !mouse) return null
        val paired = usb != null && dev.vendorId > 0 &&
            dev.vendorId == usb.vendorId && dev.productId == usb.productId
        val external = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            dev.isExternal
        } else {
            isLikelyExternalTabletName(dev.name)
        }
        if (!paired && !external) return null
        if (!pen && !paired && !TabletVendorRegistry.isKnownTabletVendor(dev.vendorId)) return null
        val absolute = dev.getMotionRange(MotionEvent.AXIS_X) != null &&
            dev.getMotionRange(MotionEvent.AXIS_Y) != null
        return TabletInputNode(dev.id, dev.vendorId, dev.productId, pen, mouse, absolute)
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

        val nodes = ArrayList<TabletInputNode>()
        if (inputManager != null) {
            for (id in inputManager.inputDeviceIds) {
                val dev = runCatching { inputManager.getInputDevice(id) }.getOrNull() ?: continue
                val node = inputNode(dev, matchedUsb) ?: continue
                nodes.add(node)
            }
        }
        val inputs = TabletInputs(nodes, matchedUsb?.vendorId ?: 0, matchedUsb?.productId ?: 0)
        val matchedInput = inputs.primary?.let { runCatching { inputManager?.getInputDevice(it.id) }.getOrNull() }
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
            inputs = inputs,
            aspectRatio = aspect,
            motionMinX = minX,
            motionMaxX = maxX,
            motionMinY = minY,
            motionMaxY = maxY,
            usbDevice = matchedUsb,
            hasUsbPermission = hasUsbPermission,
        )
    }

    fun collectDiagnosticsSummary(context: Context): String {
        val sb = StringBuilder()
        val snap = inspect(context)
        sb.append("Detected: connected=${snap.connected}, name=${snap.displayName}, ")
        sb.append("vid=${snap.vendorId?.let { "0x%04X".format(it) } ?: "null"}, ")
        sb.append("pid=${snap.productId?.let { "0x%04X".format(it) } ?: "null"}, ")
        sb.append("family=${snap.vendorFamily}, inputId=${snap.inputDeviceId}, ")
        sb.append("x=${snap.motionMinX}..${snap.motionMaxX}, y=${snap.motionMinY}..${snap.motionMaxY}, ")
        sb.append("hasUsbPerm=${snap.hasUsbPermission}\n")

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
