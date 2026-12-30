// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.ArtworkBackupPlan
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.TimelineCancelled
import com.reverie.paint.desktop.files.TimelineTask
import com.reverie.paint.desktop.files.inspectArtworkBackup
import com.reverie.paint.desktop.files.planArtworkBackup
import com.reverie.paint.desktop.files.restoreArtworkBackup
import com.reverie.paint.desktop.files.writeArtworkBackup
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.ArtworkBackupActions
import com.reverie.paint.studio.home.ArtworkBackupDialog
import com.reverie.paint.studio.home.ArtworkBackupRequest
import com.reverie.paint.studio.home.ArtworkBackupStep
import com.reverie.paint.studio.resources.*
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor
import javax.swing.JFileChooser

/** Neither picker updates the gallery, the last document directory or the scheduled settings backup. */
internal class DesktopArtworkBackupPicker(private val controller: DesktopController) {
    val actions = ArtworkBackupActions(::select)
    private val worker get() = controller.session.artworkBackups
    private val available get() = controller.settingsActive && !controller.state.busy

    private fun select(request: ArtworkBackupRequest) {
        if (!available || actions.dialog != null) return
        controller.showFileDialog({
            val owner = controller.owner
            val start = controller.prefs.directory
            val title = request.sourceTitle
            if (request.extracting) {
                assetChooser(owner, start, title, listOf("revpbak"), save = false)?.let(::listOf)
            } else {
                chooseAssetFiles(owner, start, title, listOf("revp"))
            }
        }) { files ->
            worker.run(actions, ArtworkBackupStep.Inspect, { task ->
                if (request.extracting) inspectArtworkBackup(files.single(), task)
                else planArtworkBackup(files, task)
            }) { plan -> chooseDestination(request, files, plan) }
        }
    }

    private fun chooseDestination(request: ArtworkBackupRequest, sources: List<File>, plan: ArtworkBackupPlan) {
        if (!available) return
        controller.showFileDialog({
            val owner = controller.owner
            val start = sources.first().parentFile
            if (request.extracting) {
                JFileChooser(start).apply {
                    dialogTitle = request.destinationTitle
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    isAcceptAllFileFilterUsed = false
                }.let { if (it.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) it.selectedFile else null }
            } else {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
                assetChooser(
                    owner, start, request.destinationTitle, listOf("revpbak"), save = true,
                    suggestedName = "ReveriePaint_Artwork_$stamp.revpbak",
                )
            }
        }) { destination ->
            val extracting = request.extracting
            val step = if (extracting) ArtworkBackupStep.Extract else ArtworkBackupStep.Export
            val target = if (extracting) destination.resolve("ReveriePaint") else destination
            val summary = ArtworkBackupDialog.Summary(
                extracting, sources.map { it.absolutePath }, target.absolutePath,
                plan.files, plan.bytes, plan.autosaves,
            )
            lateinit var review: ArtworkBackupDialog.Summary
            review = summary.copy(confirm = {
                if (available && actions.dialog === review) {
                    worker.run(actions, step, { task ->
                        if (extracting) restoreArtworkBackup(plan, destination, task)
                        else {
                            writeArtworkBackup(plan, destination, task)
                            destination
                        }
                    }) { file -> actions.dialog = summary.copy(destination = file.absolutePath, sources = emptyList()) }
                }
            })
            actions.dialog = review
        }
    }
}

/** Validation uses the engine worker, without installing a document or resetting the active undo history. */
internal class DesktopArtworkBackupWorker(
    private val state: StudioState,
    private val worker: Executor,
    private val publish: (() -> Unit) -> Unit,
    private val available: () -> Boolean,
) {
    private var active: ArtworkBackupDialog.Progress? = null

    fun cancel() {
        active?.cancel()
    }

    fun <T : Any> run(
        actions: ArtworkBackupActions, step: ArtworkBackupStep, operation: (TimelineTask) -> T, done: (T) -> Unit,
    ) {
        if (active != null || state.busy || !available()) return
        lateinit var progress: ArtworkBackupDialog.Progress
        val task = TimelineTask { completed, total ->
            publish {
                if (total > 0 && actions.dialog === progress) {
                    progress.fraction = (completed.toFloat() / total).coerceIn(0f, 1f)
                }
            }
        }
        progress = ArtworkBackupDialog.Progress(step, task::cancel)
        active = progress
        actions.dialog = progress
        state.busy = true
        worker.execute {
            val result: Result<T> = try {
                task.checkActive()
                Result.success(operation(task))
            } catch (failure: Exception) {
                Result.failure(failure)
            } catch (failure: LinkageError) {
                Result.failure(failure)
            } catch (failure: OutOfMemoryError) {
                // A decoder may exhaust the heap even when the compressed file fits.
                Result.failure(FileFailure(FileError.LIMIT, failure))
            }
            publish {
                active = null
                state.busy = false
                actions.dialog = null
                result.fold(
                    onSuccess = {
                        // Never hide a committed file if cancellation arrived after publication.
                        if (step != ArtworkBackupStep.Inspect || !progress.cancelling) done(it)
                    },
                    onFailure = { failure ->
                        val cancelled = generateSequence(failure) { it.cause }.take(8).any {
                            it is TimelineCancelled || it is CancellationException
                        }
                        if (!cancelled) actions.dialog = ArtworkBackupDialog.Failure(artworkBackupError(failure))
                    },
                )
            }
        }
    }
}

private fun artworkBackupError(failure: Throwable) = when ((failure as? FileFailure)?.issue) {
    FileError.LIMIT, FileError.REVP_LIMIT -> Res.string.artwork_backup_too_large
    FileError.CHANGED, FileError.SAVE_COPY -> Res.string.artwork_backup_changed
    FileError.WRITE -> Res.string.artwork_backup_write_error
    else -> if (failure is LinkageError) Res.string.engine_failure else Res.string.artwork_backup_invalid
}
