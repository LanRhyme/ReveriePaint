/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core.backup

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.reverie.paint.R
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex

internal enum class BackupFrequency(val days: Int) {
    OFF(0), DAILY(1), WEEKLY(7);

    companion object {
        fun fromDays(days: Int) = entries.firstOrNull { it.days == days } ?: OFF
    }
}

internal data class LocalBackupPlan(
    val tree: String = "",
    val label: String = "",
    val frequency: BackupFrequency = BackupFrequency.OFF,
    val lastSuccess: Long = 0L,
    val failed: Boolean = false,
) {
    // Changing the destination requires a fresh opt-in to background writes.
    fun withDirectory(uri: String, name: String): LocalBackupPlan =
        if (uri == tree) copy(label = name, failed = false) else LocalBackupPlan(uri, name)
}

/** Device-local only. A restored archive must never grant access or start a periodic export. */
internal object LocalBackupDirectory {
    private const val WORK_NAME = "local_archive_backup"
    private const val TREE = "tree_uri"
    private const val LABEL = "folder_name"
    private const val INTERVAL = "interval_days"
    private const val LAST_SUCCESS = "last_success"
    private const val FAILED = "last_failed"
    private const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    // Never take an archive while a restore or cloud sync is applying changes.
    val operation = Mutex()

    fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences("local_backup_plan", Context.MODE_PRIVATE)

    fun read(context: Context): LocalBackupPlan {
        val prefs = preferences(context)
        val tree = prefs.getString(TREE, "").orEmpty()
        if (tree.isEmpty()) return LocalBackupPlan()
        return LocalBackupPlan(
            tree, prefs.getString(LABEL, "").orEmpty(),
            BackupFrequency.fromDays(prefs.getInt(INTERVAL, 0)),
            prefs.getLong(LAST_SUCCESS, 0L), prefs.getBoolean(FAILED, false),
        )
    }

    private fun root(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun folderLabel(context: Context, tree: Uri): String {
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS)
        return context.contentResolver.query(root(tree), columns, null, null, null)?.use {
            check(it.moveToFirst())
            val flags = it.getLong(it.getColumnIndexOrThrow(Document.COLUMN_FLAGS))
            check(flags and Document.FLAG_DIR_SUPPORTS_CREATE.toLong() != 0L)
            val name = it.getString(it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME))
            val id = DocumentsContract.getTreeDocumentId(tree)
            if (tree.authority == "com.android.externalstorage.documents") {
                id.removePrefix("primary:").ifEmpty { name ?: id }
            } else name ?: id
        } ?: throw IOException("Cannot open backup folder")
    }

    fun choose(context: Context, tree: Uri?) {
        val old = read(context)
        val resolver = context.contentResolver
        val previous = old.tree.takeIf(String::isNotEmpty)?.toUri()
        val label = if (tree != null) folderLabel(context, tree) else ""
        if (tree != null) resolver.takePersistableUriPermission(tree, GRANTS)
        try {
            savePlan(context, old, old.withDirectory(tree?.toString().orEmpty(), label))
        } catch (e: Exception) {
            if (tree != null && tree != previous) runCatching { resolver.releasePersistableUriPermission(tree, GRANTS) }
            throw e
        }
        if (previous != null && previous != tree) {
            runCatching { resolver.releasePersistableUriPermission(previous, GRANTS) }
        }
    }

    fun setFrequency(context: Context, frequency: BackupFrequency) {
        val plan = read(context)
        if (plan.frequency == frequency) return
        if (frequency != BackupFrequency.OFF) {
            require(plan.tree.isNotEmpty())
            folderLabel(context, plan.tree.toUri())
        }
        savePlan(context, plan, plan.copy(frequency = frequency, failed = false))
    }

    // A plan change needs the commit result before we can release the old directory grant.
    private fun LocalBackupPlan.commitTo(editor: SharedPreferences.Editor): Boolean {
        editor.putString(TREE, tree)
        editor.putString(LABEL, label)
        editor.putInt(INTERVAL, frequency.days)
        editor.putLong(LAST_SUCCESS, lastSuccess)
        editor.putBoolean(FAILED, failed)
        return editor.commit()
    }

    private fun savePlan(context: Context, old: LocalBackupPlan, next: LocalBackupPlan) {
        val prefs = preferences(context)
        val reschedule = old.frequency != next.frequency
        if (reschedule) schedule(context, next.frequency)
        // commit() can update the in-memory values even when writing to disk failed.
        if (!next.commitTo(prefs.edit())) {
            old.commitTo(prefs.edit())
            if (reschedule) schedule(context, old.frequency)
            throw IOException("Could not save backup settings")
        }
    }

    // Called on IO. Await the enqueue result before displaying a new schedule.
    private fun schedule(context: Context, frequency: BackupFrequency) {
        val manager = WorkManager.getInstance(context)
        if (frequency == BackupFrequency.OFF) {
            manager.cancelUniqueWork(WORK_NAME).result.get()
            return
        }
        val days = frequency.days.toLong()
        val request = PeriodicWorkRequest.Builder(LocalArchiveWorker::class.java, days, TimeUnit.DAYS)
            .setInitialDelay(days, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build())
            .build()
        manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
            .result.get()
    }

    fun record(context: Context, success: Boolean) {
        // Persist the result on the worker thread before Android can reclaim the process.
        preferences(context).edit(commit = true) {
            putBoolean(FAILED, !success)
            if (success) putLong(LAST_SUCCESS, System.currentTimeMillis())
        }
    }

    fun fileName(automatic: Boolean, now: Date = Date()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(now)
        val prefix = if (automatic) "ReveriePaint_Auto_" else "ReveriePaint_Backup_"
        return "$prefix$stamp.revpbak"
    }

    /** A supplied URI belongs to the system Save As dialog. Only delete documents we created ourselves. */
    fun export(
        context: Context,
        categories: Set<BackupCategory>,
        destination: Uri? = null,
        automatic: Boolean = false,
        onProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
    ) {
        val resolver = context.contentResolver
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        val uri = destination ?: run {
            val plan = read(context)
            check(plan.tree.isNotEmpty())
            DocumentsContract.createDocument(
                resolver, root(plan.tree.toUri()), "application/octet-stream", fileName(automatic),
            ) ?: throw IOException(context.getString(R.string.backup_error_open_target))
        }
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException(context.getString(R.string.backup_error_open_target))
            output.use { LocalBackupEngine.createBackup(context, categories, it, version, onProgress) }
        } catch (e: Exception) {
            if (destination == null) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
    }
}

internal class LocalArchiveWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (!LocalBackupDirectory.operation.tryLock()) return Result.retry()
        try {
            val plan = LocalBackupDirectory.read(applicationContext)
            if (isStopped || plan.frequency == BackupFrequency.OFF) return Result.success()
            return try {
                LocalBackupDirectory.export(
                    applicationContext, BackupCategory.defaultExportSelection(), automatic = true,
                ) { _, _, _ ->
                    if (isStopped) throw IOException("Scheduled export stopped")
                }
                LocalBackupDirectory.record(applicationContext, true)
                Result.success()
            } catch (_: Exception) {
                if (!isStopped) LocalBackupDirectory.record(applicationContext, false)
                if (runAttemptCount < 2) Result.retry() else Result.failure()
            }
        } finally {
            LocalBackupDirectory.operation.unlock()
        }
    }
}
