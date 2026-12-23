// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import android.graphics.Bitmap
import com.reverie.paint.model.InfiniteExportArea
import java.io.File

/** 引擎线程串行读取同一画面，不改变当前视口、显示缓冲或文档尺寸。 */
internal fun PaintViewModel.writeInfinitePng(area: InfiniteExportArea, file: File, embedAuthor: Boolean): Boolean {
    if (!area.valid || !coreInfinite || isCollabFullSaveRestricted()) return false
    val width = minOf(area.width, 1024)
    var tile: Bitmap? = null
    return try {
        val bitmap = Bitmap.createBitmap(width, InfinitePngWriter.ROWS, Bitmap.Config.ARGB_8888)
        tile = bitmap
        file.outputStream().buffered().use { out ->
            InfinitePngWriter.write(area, out, authorProfile.takeIf { embedAuthor }) { y, rows, pixels ->
                for (x in 0 until area.width step width) {
                    check(ReverieCoreBridge.renderInfiniteTileToBuffer(bitmap, area.x + x, y, 1))
                    bitmap.getPixels(pixels, x, area.width, 0, 0, minOf(width, area.width - x), rows)
                }
            }
        }
        true
    } catch (t: Throwable) {
        file.delete()
        android.util.Log.e("InfiniteExport", "Unable to export PNG", t)
        false
    } finally {
        tile?.recycle()
    }
}
