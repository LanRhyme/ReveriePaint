// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import android.graphics.Bitmap
import com.reverie.paint.model.InfiniteExportArea
import java.io.File

private fun readContentBounds(): InfiniteExportArea? {
    val r = ReverieCoreBridge.infiniteContentBounds() ?: return null
    if (r.size != 4) return null
    return InfiniteExportArea(r[0], r[1], r[2], r[3], followContent = true).takeIf { it.valid }
}

internal fun PaintViewModel.requestInfiniteContentArea(onResult: (InfiniteExportArea?) -> Unit) {
    val document = documentTasks
    var result: InfiniteExportArea? = null
    runCore(render = false, after = {
        if (document === documentTasks && isInfiniteCanvas) onResult(result)
    }) {
        if (document === documentTasks && coreInfinite) result = readContentBounds()
    }
}

/** 引擎线程串行读取同一画面，不改变当前视口、显示缓冲或文档尺寸。 */
internal fun PaintViewModel.writeInfinitePng(area: InfiniteExportArea, file: File, embedAuthor: Boolean): Boolean {
    if (!area.valid || !coreInfinite || isCollabFullSaveRestricted()) return false
    var tile: Bitmap? = null
    return try {
        // The room can change while the system file picker is open. Resolve default bounds
        // in the same engine task as the export, after committing any text or 3D changes.
        val source = if (area.followContent) readContentBounds() ?: return false else area
        val width = source.outputWidth
        val rowsPerStrip = minOf(source.outputHeight, InfinitePngWriter.ROWS)
        val bitmap = Bitmap.createBitmap(width, rowsPerStrip, Bitmap.Config.ARGB_8888)
        tile = bitmap
        file.outputStream().buffered().use { out ->
            InfinitePngWriter.write(source, out, authorProfile.takeIf { embedAuthor }) { top, rows, pixels ->
                check(
                    ReverieCoreBridge.renderInfiniteStrip(
                        bitmap, source.x, source.y, source.width, source.height, source.outputHeight, top,
                    ),
                )
                bitmap.getPixels(pixels, 0, width, 0, 0, width, rows)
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
