// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.perf

import android.util.Log
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge as Core
import com.reverie.paint.core.runCore
import com.reverie.paint.model.LayerCollabPermission
import com.reverie.paint.model.LayerMaskType
import java.io.File

/** ReplayVerifyReceiver --es newcanvas 1 --es layerhistory host|member|solo. Disposable canvas only. */
internal object CollabLayerVerify {
    fun run(vm: PaintViewModel, out: File, role: String) {
        vm.runCore {
            val report = File(out, "layerhistory.txt")
            val result = runCatching {
                check(Core.docWidth() == 64 && Core.docHeight() == 64 && Core.layerCount() == 2)
                check(!Core.collabIsActive() && role in setOf("solo", "host", "member"))
                report.writeText("$role\n")
                val base = Core.layerUuid(1)
                Core.setBrushOpacity(1.0)
                Core.setBrushColor("#ee1144")
                Core.fillLayer(1)
                Core.setLayerOpacity(1, 0.5)
                val opacity = Core.layerOpacity(1)
                Core.addLayer("Upper")
                val upper = Core.layerUuid(2)
                val config = """{"forceRelay":true,"stunServers":["127.0.0.1"],"stunServersV6":["::1"]}"""
                if (role != "solo") {
                    check(Core.collabStartSession("history-test", role, role, "host", config, out.absolutePath))
                }
                try {
                    Scenario(report, role, base, upper).verify(opacity)
                } finally {
                    if (role != "solo") Core.collabStopSession()
                }
            }
            report.appendText(result.exceptionOrNull()?.let(Log::getStackTraceString) ?: "done")
        }
    }

    private class Scenario(
        private val report: File,
        private val role: String,
        private val base: String,
        private val upper: String,
    ) {
        fun verify(opacity: Double) {
            if (role != "solo") verifyMergePermissions()
            verifyMergeAndMove(opacity)
            Core.addLayer("Third")
            val third = Core.layerUuid(3)
            Core.undo()
            check(Core.layerCount() == 3)
            Core.redo()
            check(Core.layerUuid(3) == third)
            if (role != "solo") verifyMultiMoveAndCut(third)
            verifyCopyAndDelete()
            val group = verifyGroup()
            verifyMaskAndMoveToTop(group, third)
            if (role != "solo") verifyBatchDeleteAndRemoteDrawing(group, third)
        }

        private fun pixel(i: Int): String? {
            Core.setCurrentLayer(i)
            return Core.pickColorAt(32, 32, true)
        }

        private fun record(label: String) {
            val order = (1 until Core.layerCount()).map { Core.layerName(it) }
            report.appendText("$label $order ${Core.undoCount()}/${Core.redoCount()}\n")
        }

        private fun verifyMergePermissions() {
            val permission = Core.layerCollabPermission(2)
            Core.addLayer("Source")
            val source = Core.layerUuid(3)
            Core.setBrushColor("#2244ee")
            Core.fillLayer(3)
            check(Core.addMaskToLayer(3, LayerMaskType.TRANSPARENCY))
            val mask = Core.layerUuid(4)
            val count = Core.undoCount()
            Core.setLayerCollabPermission(2, LayerCollabPermission.LOCKED.code)
            check(!Core.mergeDown(3))
            check(Core.undoCount() == count && Core.layerIndexByUuid(mask) == 4)
            Core.setLayerCollabPermission(2, permission)
            Core.setLayerLocked(4, true)
            check(!Core.mergeDown(3))
            check(Core.undoCount() == count && Core.layerIndexByUuid(mask) == 4)
            Core.setLayerLocked(4, false)
            check(Core.mergeDown(3))
            check(Core.undoCount() == count + 1 && pixel(2) == "#2244ee")
            Core.setLayerCollabPermission(2, LayerCollabPermission.LOCKED.code)
            Core.undo()
            check(Core.undoCount() == count + 1 && Core.layerCount() == 3 && pixel(2) == "#2244ee")
            Core.setLayerCollabPermission(2, permission)
            Core.undo()
            check(Core.layerUuid(3) == source && Core.layerUuid(4) == mask && pixel(2) == null)
            Core.setLayerLocked(2, true)
            Core.redo()
            check(Core.undoCount() == count && Core.layerUuid(4) == mask && pixel(2) == null)
            Core.setLayerLocked(2, false)
            Core.redo()
            check(Core.layerCount() == 3 && pixel(2) == "#2244ee")
            repeat(4) { Core.undo() }
            check(Core.undoCount() == 0 && Core.layerUuid(2) == upper && pixel(2) == null)
            record("merge permissions")
        }

        private fun verifyMergeAndMove(opacity: Double) {
            Core.setBrushColor("#2244ee")
            Core.fillLayer(2)
            val before = Core.undoCount()
            record("paint")
            check(Core.mergeDown(2))
            record("merge")
            check(Core.layerCount() == 2 && Core.undoCount() == before + 1)
            Core.undo()
            record("undo merge")
            check(Core.layerCount() == 3 && Core.layerUuid(2) == upper && Core.layerUuid(1) == base)
            check(Core.layerOpacity(1) == opacity && pixel(1) == "#ee1144" && pixel(2) == "#2244ee")
            Core.undo()
            check(pixel(2) == null)
            Core.redo()
            Core.redo()
            check(Core.layerCount() == 2 && pixel(1) == "#2244ee" && Core.layerOpacity(1) == 1.0)
            Core.undo()
            check(Core.moveLayerRelative(2, 1, false))
            record("move")
            check(Core.layerUuid(1) == upper && Core.redoCount() == 0)
            Core.undo()
            check(Core.layerUuid(2) == upper && pixel(2) == "#2244ee")
            Core.redo()
            check(Core.layerUuid(1) == upper)
            Core.undo()
        }

        private fun verifyMultiMoveAndCut(third: String) {
            val initial = listOf(base, upper, third)
            fun ids() = (1 until Core.layerCount()).map { Core.layerUuid(it) }
            check(Core.moveLayersRelative(intArrayOf(1, 2), 3, true))
            val moved = listOf(third, base, upper)
            check(ids() == moved)
            Core.undo()
            check(ids() == initial)
            Core.redo()
            check(ids() == moved)
            Core.undo()
            Core.setCurrentLayer(2)
            Core.moveLayerContent(40, 0)
            check(pixel(2) == null)
            Core.undo()
            check(pixel(2) == "#2244ee")
            Core.redo()
            check(pixel(2) == null)
            Core.undo()
            Core.selectAll()
            val cut = Core.copySelectionToNewLayer(true)
            check(cut == 3 && pixel(2) == null && pixel(cut) == "#2244ee")
            Core.undo()
            check(ids() == initial && pixel(2) == "#2244ee")
            Core.redo()
            check(pixel(2) == null && pixel(cut) == "#2244ee")
            Core.undo()
            Core.clearSelection()
            Core.setCurrentLayer(3)
            val beforeAdd = Core.undoCount()
            Core.beginUndoMacro("Add and fill")
            try {
                Core.addLayer("Filled")
                Core.fillLayer(4)
            } finally {
                Core.endUndoMacro()
            }
            check(Core.undoCount() == beforeAdd + 1 && pixel(4) == "#2244ee")
            Core.undo()
            check(ids() == initial)
            Core.redo()
            check(pixel(4) == "#2244ee")
            Core.undo()
            record("multi move, translate and cut")
        }

        private fun verifyCopyAndDelete() {
            val copy = Core.copyLayer(2)
            val copyId = Core.layerUuid(copy)
            check(copyId != upper && pixel(copy) == "#2244ee")
            Core.undo()
            check(Core.layerIndexByUuid(copyId) == -1)
            Core.redo()
            check(pixel(Core.layerIndexByUuid(copyId)) == "#2244ee")
            Core.removeLayer(Core.layerIndexByUuid(copyId))
            Core.undo()
            check(pixel(Core.layerIndexByUuid(copyId)) == "#2244ee")
            Core.redo()
            check(Core.layerIndexByUuid(copyId) == -1)
            record("copy and delete")
        }

        private fun verifyGroup(): String {
            Core.setCurrentLayer(3)
            val count = Core.undoCount()
            Core.beginUndoMacro("Group selection")
            val group = try {
                val i = Core.addGroupLayer("Group")
                val id = Core.layerUuid(i)
                check(Core.moveLayersToGroup(intArrayOf(1, 2), i))
                id
            } finally {
                Core.endUndoMacro()
            }
            record("group")
            check(Core.undoCount() == count + 1)
            Core.undo()
            check(Core.layerCount() == 4 && Core.layerUuid(1) == base && Core.layerUuid(2) == upper)
            Core.redo()
            check(Core.layerDepth(Core.layerIndexByUuid(upper)) == 1)
            Core.removeLayer(Core.layerIndexByUuid(group))
            check(Core.layerCount() == 2)
            Core.undo()
            record("restore group")
            check(Core.layerDepth(Core.layerIndexByUuid(base)) == 1)
            check(pixel(Core.layerIndexByUuid(upper)) == "#2244ee")
            check(Core.flattenGroup(Core.layerIndexByUuid(group)))
            Core.undo()
            check(Core.layerIndexByUuid(group) > 0 && pixel(Core.layerIndexByUuid(upper)) == "#2244ee")
            Core.redo()
            check(Core.layerIndexByUuid(group) == -1)
            Core.undo()
            return group
        }

        private fun verifyMaskAndMoveToTop(group: String, third: String) {
            val host = Core.layerIndexByUuid(upper)
            check(Core.addMaskToLayer(host, LayerMaskType.TRANSPARENCY))
            val mask = Core.layerUuid(host + 1)
            Core.undo()
            check(Core.layerIndexByUuid(mask) == -1)
            Core.redo()
            check(Core.layerIndexByUuid(mask) == host + 1)
            Core.removeMask(host)
            Core.undo()
            check(Core.layerIndexByUuid(mask) == host + 1)
            record("mask")
            if (role != "solo") {
                check(Core.invertMask(host + 1))
                check(pixel(host + 1) == "#000000")
                val beforeApply = Core.undoCount()
                check(Core.applyMask(host))
                check(Core.undoCount() == beforeApply + 1 && pixel(host) == null)
                Core.undo()
                check(Core.layerUuid(host + 1) == mask && pixel(host) == "#2244ee")
                check(pixel(host + 1) == "#000000")
                Core.redo()
                check(Core.layerIndexByUuid(mask) < 0 && pixel(host) == null)
                Core.undo()
                Core.undo()
                check(pixel(host + 1) == "#ffffff")
                val groupIndex = Core.layerIndexByUuid(group)
                check(Core.moveLayerRelative(groupIndex, Core.layerIndexByUuid(third), false))
                check(Core.moveLayerAbove(Core.layerIndexByUuid(group), -1))
                check(Core.layerUuid(1) == third && Core.layerIndexByUuid(mask) > 0)
                Core.undo()
                check(Core.layerUuid(1) == group && Core.layerIndexByUuid(mask) > 0)
                Core.redo()
                check(Core.layerUuid(1) == third && Core.layerIndexByUuid(mask) > 0)
                record("top")
            }
        }

        private fun verifyBatchDeleteAndRemoteDrawing(group: String, third: String) {
            Core.setCurrentLayer(1)
            Core.addLayer("Empty")
            val empty = Core.layerUuid(2)
            check(Core.mergeDown(2))
            Core.undo()
            check(Core.layerUuid(2) == empty && pixel(2) == null)
            val start = Core.undoCount()
            Core.beginUndoMacro("Delete selection")
            try {
                Core.removeLayer(2)
                Core.removeLayer(1)
            } finally {
                Core.endUndoMacro()
            }
            check(Core.undoCount() == start + 1 && Core.layerUuid(1) == group)
            Core.undo()
            check(Core.layerUuid(1) == third && Core.layerUuid(2) == empty)
            Core.redo()
            check(Core.layerUuid(1) == group)
            Core.undo()
            record("empty merge and delete selection")
            Core.setCurrentLayer(2)
            Core.addLayer("Shared")
            val shared = Core.layerUuid(3)
            Core.setLayerCollabPermission(3, 0)
            check(Core.layerOwnerPeerId(3) == role && Core.layerCollabPermission(3) == 0)
            val brushes = 0 until Core.brushPresetCount()
            check(Core.loadBrushPreset(brushes.first { "Basic-2_Opacity" in Core.brushPresetName(it) }))
            val points = floatArrayOf(8f, 32f, 32f, 32f, 56f, 32f)
            val green = 0xff00ff00.toInt()
            check(Core.collabTestSimulateRemoteStroke("peer", shared, green, 16f, points, true))
            val remote = pixel(3)
            check(remote != null && Core.undoCount() == start)
            Core.undo()
            check(Core.layerIndexByUuid(empty) == -1 && pixel(Core.layerIndexByUuid(shared)) == remote)
            Core.redo()
            check(Core.layerUuid(2) == empty && pixel(Core.layerIndexByUuid(shared)) == remote)
            Core.removeLayer(Core.layerIndexByUuid(shared))
            Core.undo()
            check(Core.redoCount() == 1 && pixel(Core.layerIndexByUuid(shared)) == remote)
            val red = 0xffff0000.toInt()
            check(Core.collabTestSimulateRemoteStroke("peer", shared, red, 16f, points, true))
            check(Core.redoCount() == 0 && pixel(Core.layerIndexByUuid(shared)) != remote)
            record("protect remote drawing")
        }
    }
}
