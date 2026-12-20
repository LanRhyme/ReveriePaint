/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.perf

import android.util.Log
import androidx.core.graphics.createBitmap
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge as Core
import com.reverie.paint.core.runCore
import com.reverie.paint.model.LayerMaskType
import java.io.File

/**
 * ReplayVerifyReceiver 加 --es path x --es newcanvas 1 --es clearverify 1 --es out <dir>。
 * 只在新建的小画布运行，成功时 <dir>/clear.txt 内容为 done。
 */
internal object ClearLayerVerify {
    fun run(vm: PaintViewModel, out: File) {
        vm.runCore {
            val result = runCatching {
                check(Core.docWidth() == 64 && Core.docHeight() == 64)
                val layer = Core.currentLayerIndex()
                fun pixel() = Core.pickColorAt(32, 32, true)
                Core.setBrushColor("#ee1144")
                Core.setBrushOpacity(1.0)
                Core.fillLayer(layer)
                check(pixel() == "#ee1144")
                val count = Core.undoCount()
                val preview = createBitmap(Core.docWidth(), Core.docHeight())
                // 移动预览会临时移走像素，复制预览保留像素。两者都占用该层事务。
                for (copyOnly in listOf(false, true)) {
                    check(Core.startTransformPreviewLayersEx(intArrayOf(layer), preview, copyOnly))
                    try {
                        check(!Core.clearLayer(layer))
                        check(Core.undoCount() == count)
                    } finally {
                        Core.cancelTransformPreview()
                    }
                    check(pixel() == "#ee1144")
                }
                check(Core.clearLayer(layer))
                check(!Core.clearLayer(layer))
                check(pixel() == null && Core.undoCount() == count + 1)
                Core.undo()
                check(pixel() == "#ee1144")
                Core.redo()
                check(pixel() == null)
                check(!Core.clearLayer(layer))
                Core.undo()
                Core.undo()
                check(pixel() == null)
                check(!Core.clearLayer(layer))
                check(Core.redoCount() == 2)
                Core.redo()
                check(pixel() == "#ee1144")

                check(Core.addMaskToLayer(layer, LayerMaskType.TRANSPARENCY))
                val mask = layer + 1
                Core.setCurrentLayer(mask)
                Core.clearLayerToTransparent(mask)
                check(pixel() == "#000000")
                check(Core.clearLayer(mask))
                check(!Core.clearLayer(mask))
                check(pixel() == "#ffffff")
                Core.undo()
                check(pixel() == "#000000")
                Core.redo()
                check(pixel() == "#ffffff")
            }
            File(out, "clear.txt").writeText(result.exceptionOrNull()?.let(Log::getStackTraceString) ?: "done")
        }
    }
}
