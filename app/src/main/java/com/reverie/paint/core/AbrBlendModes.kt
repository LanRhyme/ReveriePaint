/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.core.brushstore.BrushDiagnostics
import com.reverie.paint.document.AbrBlendMapping

/** Keep Android's diagnostics and import policy while sharing the Photoshop blend tables. */
internal object AbrBlendModes {
    typealias Context = AbrBlendMapping.Context
    typealias Policy = AbrBlendMapping.Policy
    typealias Mapped = AbrBlendMapping.Mapped

    val mapping = AbrBlendMapping { event, context, code, from, to ->
        if (from == null) {
            BrushDiagnostics.log(event, "ctx" to context, "code" to code, "to" to to)
        } else {
            BrushDiagnostics.log(event, "ctx" to context, "code" to code, "from" to from, "to" to to)
        }
    }

    fun brush(code: String?): Mapped = mapping.brush(code)
    fun dual(code: String?, policy: Policy = Policy.COMPAT_SAFE): Mapped = mapping.dual(code, policy)
    fun texture(code: String?, policy: Policy = Policy.COMPAT_SAFE): Mapped = mapping.texture(code, policy)
    fun exactCodes(ctx: Context): Set<String> = mapping.exactCodes(ctx)
}
