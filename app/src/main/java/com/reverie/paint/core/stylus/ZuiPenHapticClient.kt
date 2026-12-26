/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

import android.content.Context
import android.graphics.Rect
import java.lang.reflect.Method

/**
 * Pure-reflection client for the Lenovo ZUI pen haptic system service (`zui_pen_haptic`).
 *
 * The service is exposed as `android.app.haptic.ZuiPenHapticManager` on ZUI ROMs. ReveriePaint
 * intentionally does not compile against that hidden framework class and never ships a stub in
 * its namespace; all calls are resolved reflectively and degrade to no-ops when the service is
 * absent, incomplete or blocked by platform hidden-API restrictions.
 *
 * Only stroke start/stop and explicit tool-action transitions should call into this client.
 * Never invoke it on the per-move drawing hot path.
 */
class ZuiPenHapticClient private constructor(
    private val service: Any?,
) {

    constructor(context: Context) : this(resolveService(context))

    private val readyMethod: Method? = findMethod("isHapticReady")
    private val continuousMethod: Method? = findMethod(
        "setHapticContinuousParams",
        Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!,
    )
    private val impactMethod: Method? = findMethod(
        "setHapticImpactParams",
        Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!,
    )
    private val stopMethod: Method? = findMethod(
        "stopHaptic",
        Int::class.javaPrimitiveType!!,
    )
    private val useHapticMethod: Method? = findMethod(
        "setUseHaptic",
        Boolean::class.javaPrimitiveType!!,
    )
    private val eraserRectMethod: Method? = findMethod(
        "setEraserRect",
        List::class.java,
        List::class.java,
    )

    /** True when the system service responded and at least the core continuous/strobe API exists. */
    val isAvailable: Boolean
        get() = service != null && readyMethod != null && continuousMethod != null && stopMethod != null

    /** Query the service's live readiness state (Bluetooth pen connected, system switch enabled...). */
    fun isHapticReady(): Boolean {
        val target = service ?: return false
        val method = readyMethod ?: return false
        return try {
            method.invoke(target) as? Boolean ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Start or update continuous writing haptics for the given Lenovo continuous-haptic id.
     * @param typeId one of [LenovoPenHapticType.id]
     * @param levelId ZUI haptic level 1..5 (default [LEVEL_FIRMLY])
     * @param friction true maps to FrictionSetting.ENABLE (1), false to DISABLE (0)
     */
    fun startContinuous(
        typeId: Int,
        levelId: Int = LEVEL_FIRMLY,
        friction: Boolean = true,
    ): Boolean {
        val target = service ?: return false
        val method = continuousMethod ?: return false
        val level = levelId.coerceIn(LEVEL_LIGHTLY, LEVEL_INTENSELY)
        val frictionValue = if (friction) FRICTION_ENABLED else FRICTION_DISABLED
        return try {
            method.invoke(target, typeId, level, frictionValue) as? Boolean ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /** Stop any active continuous haptic. Safe to call repeatedly. */
    fun stopContinuous(): Boolean {
        val target = service ?: return false
        val method = stopMethod ?: return false
        return try {
            method.invoke(target, 0) as? Boolean ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Trigger a single impact haptic.
     * @param impactId one of `IMPACT_*` constants
     * @param times repeat count in 1..10
     * @param cutoffMs cutoff time in 0..300 ms
     */
    fun triggerImpact(
        impactId: Int,
        levelId: Int = LEVEL_FIRMLY,
        times: Int = 1,
        cutoffMs: Int = 0,
    ): Boolean {
        if (times !in MIN_HAPTIC_TIMES..MAX_HAPTIC_TIMES) return false
        if (cutoffMs !in MIN_CUTOFF_TIME..MAX_CUTOFF_TIME) return false
        val target = service ?: return false
        val method = impactMethod ?: return false
        val level = levelId.coerceIn(LEVEL_LIGHTLY, LEVEL_INTENSELY)
        return try {
            method.invoke(target, impactId, level, times, cutoffMs) as? Boolean ?: false
        } catch (_: Throwable) {
            false
        }
    }

    /** Enroll or remove this app from the ZUI system haptic package allow-list. */
    fun setUseHaptic(enabled: Boolean) {
        val target = service ?: return
        val method = useHapticMethod ?: return
        try {
            method.invoke(target, enabled)
        } catch (_: Throwable) {
        }
    }

    /**
     * Report screen-space eraser region (active list) and masked UI region (floating toolbars etc.).
     * No-op when the ROM version does not expose `setEraserRect`.
     */
    fun setEraserRect(active: List<Rect>, masked: List<Rect>) {
        val target = service ?: return
        val method = eraserRectMethod ?: return
        try {
            method.invoke(target, active, masked)
        } catch (_: Throwable) {
        }
    }

    private fun findMethod(name: String, vararg paramTypes: Class<*>): Method? {
        val target = service ?: return null
        val type = target.javaClass
        val publicMethod = try {
            type.getMethod(name, *paramTypes)
        } catch (_: Throwable) {
            null
        }
        val resolved = publicMethod ?: findDeclaredMethod(type, name, paramTypes)
        if (resolved != null) {
            runCatching { resolved.isAccessible = true }
        }
        return resolved
    }

    private fun findDeclaredMethod(
        type: Class<*>?,
        name: String,
        paramTypes: Array<out Class<*>>,
        visited: MutableSet<Class<*>> = HashSet(),
    ): Method? {
        if (type == null || !visited.add(type)) return null
        try {
            return type.getDeclaredMethod(name, *paramTypes)
        } catch (_: Throwable) {
            // 继续沿父类与接口查找; 某些 ROM 的服务实现类不公开。
        }
        findDeclaredMethod(type.superclass, name, paramTypes, visited)?.let { return it }
        for (iface in type.interfaces) {
            findDeclaredMethod(iface, name, paramTypes, visited)?.let { return it }
        }
        return null
    }

    companion object {
        const val SERVICE_NAME = "zui_pen_haptic"

        private fun resolveService(context: Context): Any? = try {
            context.applicationContext.getSystemService(SERVICE_NAME)
        } catch (_: Throwable) {
            null
        }

        /** Test-only factory allowing a fake system service without an Android Context. */
        internal fun forTestService(service: Any?): ZuiPenHapticClient = ZuiPenHapticClient(service)

        const val LEVEL_LIGHTLY = 1
        const val LEVEL_SOFTLY = 2
        const val LEVEL_FIRMLY = 3
        const val LEVEL_STRONGLY = 4
        const val LEVEL_INTENSELY = 5

        const val FRICTION_DISABLED = 0
        const val FRICTION_ENABLED = 1

        const val IMPACT_STOP = 0
        const val IMPACT_CLICK = 1
        const val IMPACT_BLE = 2
        const val IMPACT_HAPTIC_ENABLE = 3
        const val IMPACT_BRUSH_CHANGE = 4
        const val IMPACT_TEXT_BOX_FOCUS = 5
        const val IMPACT_RECOGNITION_FINISH = 6
        const val IMPACT_PRESS = 7

        const val MIN_HAPTIC_TIMES = 1
        const val MAX_HAPTIC_TIMES = 10
        const val MIN_CUTOFF_TIME = 0
        const val MAX_CUTOFF_TIME = 300

        /** Mirrors ZUI `Settings.Global["pen_haptic_level"]`; falls back to FIRMLY outside 1..5. */
        fun levelFromSystemSetting(value: Int): Int {
            return if (value in LEVEL_LIGHTLY..LEVEL_INTENSELY) value else LEVEL_FIRMLY
        }
    }
}
