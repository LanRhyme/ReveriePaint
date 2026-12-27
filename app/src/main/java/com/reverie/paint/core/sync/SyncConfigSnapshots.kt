/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.sync

import com.reverie.paint.model.sync.SyncException
import com.reverie.paint.model.sync.SyncClient
import com.reverie.paint.core.backup.BackupCategory

/**
 * WebDAV 结构化配置与元数据快照同步（preferences / palettes / shortcuts / brush_identity / overrides / groups 等）。
 *
 * 与 [SyncEngine] 的文件同步互补：
 * - 通过一次 `list("config")` 获取远端 ETag/版本，结合 `manifest` 判断本地/远端变更；
 * - 所有可按 ID 合并的数据在下载后均走智能合并，避免跨设备互相覆写。
 */
internal object SyncConfigSnapshots {

    enum class Mode { UPLOAD, RESTORE, TWO_WAY }

    data class SnapshotItem(
        val category: BackupCategory,
        val remotePath: String,
        val readLocalBytes: () -> ByteArray?,
        /** 把远端下载到的快照合入本地（返回 true 表示本地状态有实际变更）。 */
        val applyRemoteBytes: (ByteArray) -> Boolean,
    )

    data class Outcome(
        val uploaded: Int,
        val downloaded: Int,
        val updated: Int,
        val skipped: Int,
        val failed: Int,
        val bytes: Long,
        val appliedCategories: Set<BackupCategory>,
        val errors: List<String>,
        val manifest: Map<String, ManifestEntry>,
    )

    fun sync(
        client: SyncClient,
        items: List<SnapshotItem>,
        manifest: Map<String, ManifestEntry>,
        mode: Mode,
    ): Outcome {
        if (items.isEmpty()) {
            return Outcome(0, 0, 0, 0, 0, 0L, emptySet(), emptyList(), manifest)
        }

        val remoteMap = try {
            client.list("config").filter { !it.isDirectory }.associateBy { it.path }
        } catch (e: SyncException) {
            if (e.kind == SyncException.Kind.NOT_FOUND) emptyMap() else throw e
        }

        val newManifest = LinkedHashMap(manifest)
        val appliedCategories = LinkedHashSet<BackupCategory>()
        val errors = ArrayList<String>()
        var uploaded = 0
        var downloaded = 0
        var updated = 0
        var skipped = 0
        var bytes = 0L
        var configDirCreated = remoteMap.isNotEmpty()

        fun ensureConfigDir() {
            if (!configDirCreated) {
                runCatching { client.mkdir("config") }
                configDirCreated = true
            }
        }

        fun uploadBytes(path: String, data: ByteArray, hash: String) {
            ensureConfigDir()
            client.putText(path, String(data, Charsets.UTF_8))
            val newToken = runCatching {
                client.stat(path)?.let { SyncEngine.versionToken(it) } ?: ""
            }.getOrDefault("")
            newManifest[path] = ManifestEntry(hash, newToken)
            uploaded++
            bytes += data.size.toLong()
        }

        for (item in items) {
            try {
                val localBytes = item.readLocalBytes()
                val localHash = localBytes?.let { SyncEngine.sha256(it) }
                val recorded = newManifest[item.remotePath]
                val remoteEntry = remoteMap[item.remotePath]
                val remoteToken = remoteEntry?.let { SyncEngine.versionToken(it) }

                val localChanged = localHash != null && (recorded == null || localHash != recorded.hash)
                val remoteChanged = remoteEntry != null && (
                    recorded == null ||
                        recorded.token.isEmpty() ||
                        remoteToken != recorded.token
                    )

                when (mode) {
                    Mode.UPLOAD -> {
                        if (localBytes == null || localHash == null) {
                            skipped++
                            continue
                        }
                        if (remoteEntry == null) {
                            uploadBytes(item.remotePath, localBytes, localHash)
                        } else if (!localChanged && !remoteChanged) {
                            skipped++
                        } else if (remoteChanged) {
                            val remoteBytes = client.getText(item.remotePath).toByteArray(Charsets.UTF_8)
                            val remoteHash = SyncEngine.sha256(remoteBytes)
                            val changedLocal = item.applyRemoteBytes(remoteBytes)
                            if (changedLocal) appliedCategories.add(item.category)
                            val mergedLocal = item.readLocalBytes()
                            val mergedHash = mergedLocal?.let { SyncEngine.sha256(it) }
                            if (mergedLocal != null && mergedHash != null && mergedHash != remoteHash) {
                                uploadBytes(item.remotePath, mergedLocal, mergedHash)
                            } else {
                                newManifest[item.remotePath] = ManifestEntry(remoteHash, remoteToken ?: "")
                                skipped++
                            }
                        } else {
                            uploadBytes(item.remotePath, localBytes, localHash)
                        }
                    }

                    Mode.RESTORE -> {
                        if (remoteEntry == null) {
                            skipped++
                            continue
                        }
                        if (!remoteChanged && recorded != null && localHash == recorded.hash) {
                            skipped++
                            continue
                        }
                        val remoteBytes = client.getText(item.remotePath).toByteArray(Charsets.UTF_8)
                        val remoteHash = SyncEngine.sha256(remoteBytes)
                        bytes += remoteBytes.size.toLong()
                        val changedLocal = item.applyRemoteBytes(remoteBytes)
                        if (changedLocal) appliedCategories.add(item.category)
                        if (localBytes == null) downloaded++ else updated++
                        val afterHash = item.readLocalBytes()?.let { SyncEngine.sha256(it) } ?: remoteHash
                        newManifest[item.remotePath] = ManifestEntry(afterHash, remoteToken ?: "")
                    }

                    Mode.TWO_WAY -> {
                        if (remoteEntry == null) {
                            if (localBytes != null && localHash != null) {
                                uploadBytes(item.remotePath, localBytes, localHash)
                            } else {
                                skipped++
                            }
                        } else if (!localChanged && !remoteChanged) {
                            skipped++
                        } else if (remoteChanged) {
                            val remoteBytes = client.getText(item.remotePath).toByteArray(Charsets.UTF_8)
                            val remoteHash = SyncEngine.sha256(remoteBytes)
                            bytes += remoteBytes.size.toLong()
                            val changedLocal = item.applyRemoteBytes(remoteBytes)
                            if (changedLocal) appliedCategories.add(item.category)
                            if (localBytes == null) downloaded++ else updated++
                            val mergedLocal = item.readLocalBytes()
                            val mergedHash = mergedLocal?.let { SyncEngine.sha256(it) }
                            if (mergedLocal != null && mergedHash != null && mergedHash != remoteHash) {
                                uploadBytes(item.remotePath, mergedLocal, mergedHash)
                            } else {
                                newManifest[item.remotePath] = ManifestEntry(remoteHash, remoteToken ?: "")
                            }
                        } else if (localBytes != null && localHash != null) {
                            uploadBytes(item.remotePath, localBytes, localHash)
                        } else {
                            skipped++
                        }
                    }
                }
            } catch (e: Exception) {
                errors.add("${item.remotePath}: ${e.message ?: e.javaClass.simpleName}")
            }
        }

        return Outcome(
            uploaded = uploaded,
            downloaded = downloaded,
            updated = updated,
            skipped = skipped,
            failed = errors.size,
            bytes = bytes,
            appliedCategories = appliedCategories,
            errors = errors,
            manifest = newManifest,
        )
    }
}
