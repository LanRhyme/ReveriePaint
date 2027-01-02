/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.ui

import android.app.Activity
import android.os.Build
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewGroup.LayoutParams
import com.reverie.paint.core.PaintViewModel

/**
 * Android looks up pointer icons using the original, unmapped event. The hit child may be a
 * toolbar while the mapped pen is on the canvas. Resolve before Compose for that device only.
 * Returning null lets the window continue its normal lookup in the underlying content.
 */
internal fun Activity.installTabletPointerResolver(vm: PaintViewModel) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
    val resolver = object : View(this) {
        private val hidden = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setWillNotDraw(true)
        }

        override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? =
            if (vm.tabletManager?.hideSystemPointer(event, rootView) == true) hidden else null
    }
    addContentView(resolver, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
}
