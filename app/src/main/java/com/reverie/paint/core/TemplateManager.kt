/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.reverie.paint.R
import com.reverie.paint.document.RevpManifest
import com.reverie.paint.model.CanvasTemplate
import com.reverie.paint.model.TemplateCatalog
import com.reverie.paint.model.TemplateCategories
import com.reverie.paint.model.TemplateEdit
import com.reverie.paint.model.Project
import com.reverie.paint.model.toJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

/**
 * 模板工程管理器 (负责模板的持久化、元数据管理、导入解析以及基于模板创建工程)。
 */
object TemplateManager {
    private const val META_FILE_NAME = "templates_meta.json"
    const val CATEGORY_ALL = TemplateCategories.ALL
    const val CATEGORY_UNCATEGORIZED = TemplateCategories.UNCATEGORIZED

    fun getTemplatesDir(context: Context): File {
        val dir = File(context.filesDir, "templates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getMetaFile(context: Context): File {
        return File(getTemplatesDir(context), META_FILE_NAME)
    }

    /** 读取所有分类标签与模板列表 */
    fun loadTemplateData(context: Context): Pair<List<String>, List<CanvasTemplate>> {
        val catalog = catalog(context)
        return catalog.categories to catalog.templates
    }

    @Synchronized
    private fun readCatalog(context: Context): TemplateCatalog? {
        val metaFile = getMetaFile(context)
        if (!metaFile.exists() && !File(metaFile.path + ".bak").exists()) return TemplateCatalog()

        return try {
            val text = android.util.AtomicFile(metaFile).readFully().decodeToString()
            val json = JSONObject(text)
            val categoriesJson = json.optJSONArray("categories")
            val categories = mutableListOf<String>()
            if (categoriesJson != null) {
                for (i in 0 until categoriesJson.length()) {
                    val cat = categoriesJson.optString(i).trim()
                    if (TemplateCategories.valid(cat) && !categories.contains(cat)) {
                        categories.add(cat)
                    }
                }
            }
            if (!categories.contains(CATEGORY_UNCATEGORIZED)) {
                categories.add(CATEGORY_UNCATEGORIZED)
            }

            val templatesJson = json.optJSONArray("templates")
            val templates = mutableListOf<CanvasTemplate>()
            var metaNeedsUpdate = false
            if (templatesJson != null) {
                for (i in 0 until templatesJson.length()) {
                    val obj = templatesJson.optJSONObject(i) ?: continue
                    val filePath = obj.optString("filePath")
                    if (filePath.isNotEmpty() && File(filePath).exists()) {
                        val file = File(filePath)
                        val actualExt = if (file.exists()) {
                            sniffFileFormat(file) ?: file.extension.lowercase()
                        } else {
                            file.extension.lowercase()
                        }
                        var previewPath = obj.optString("previewPath", "")
                        if (previewPath.isEmpty() || !File(previewPath).exists()) {
                            val candidateThumb = File(getTemplatesDir(context), "${file.nameWithoutExtension}_thumb.png")
                            if (candidateThumb.exists() && candidateThumb.length() > 0) {
                                previewPath = candidateThumb.absolutePath
                                metaNeedsUpdate = true
                            } else if (actualExt == "revp" || actualExt == "kra") {
                                try {
                                    ZipFile(file).use { zf ->
                                        val entry = zf.getEntry("thumbnail.png")
                                            ?: zf.getEntry("preview.png")
                                            ?: zf.getEntry("mergedimage.png")
                                        if (entry != null) {
                                            zf.getInputStream(entry).use { input ->
                                                FileOutputStream(candidateThumb).use { output ->
                                                    input.copyTo(output)
                                                }
                                            }
                                            if (candidateThumb.exists() && candidateThumb.length() > 0) {
                                                previewPath = candidateThumb.absolutePath
                                                metaNeedsUpdate = true
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    android.util.Log.w("TemplateManager", "Failed to extract thumbnail in loadTemplateData", e)
                                }
                            } else if (actualExt == "psd") {
                                if (PsdMetadataReader.extractThumbnail(file, candidateThumb)) {
                                    previewPath = candidateThumb.absolutePath
                                    metaNeedsUpdate = true
                                }
                            }
                        }
                        var w = obj.optInt("width", 1080)
                        var h = obj.optInt("height", 1920)
                        var dpi = obj.optInt("dpi", 300)
                        var layerCount = obj.optInt("layerCount", 1)
                        if (actualExt == "psd" && (w == 1080 && h == 1920)) {
                            val psdMeta = PsdMetadataReader.readMetadata(file)
                            if (psdMeta != null && (psdMeta.width != 1080 || psdMeta.height != 1920 || psdMeta.layerCount > 1)) {
                                w = psdMeta.width
                                h = psdMeta.height
                                dpi = psdMeta.dpi
                                layerCount = psdMeta.layerCount
                                metaNeedsUpdate = true
                            }
                        }
                        templates.add(
                            CanvasTemplate(
                                id = obj.optString("id", UUID.randomUUID().toString()),
                                name = obj.optString("name", context.getString(R.string.template_default_name)),
                                category = obj.optString("category", CATEGORY_UNCATEGORIZED),
                                filePath = filePath,
                                previewPath = previewPath,
                                width = w,
                                height = h,
                                dpi = dpi,
                                layerCount = layerCount,
                                description = obj.optString("description", ""),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                                isAnimation = obj.optBoolean("isAnimation", false),
                            )
                        )
                    }
                }
            }
            if (metaNeedsUpdate) {
                saveTemplateData(context, categories, templates)
            }
            TemplateCatalog(categories, templates)
        } catch (e: Exception) {
            android.util.Log.e("TemplateManager", "Failed to parse template metadata", e)
            null
        }
    }

    /** 保存分类标签与模板列表元数据 */
    @Synchronized
    fun saveTemplateData(context: Context, categories: List<String>, templates: List<CanvasTemplate>): Boolean {
        try {
            val json = JSONObject()
            val categoriesJson = JSONArray()
            categories.filter { it != CATEGORY_ALL }.forEach { categoriesJson.put(it) }
            json.put("categories", categoriesJson)

            val templatesJson = JSONArray()
            for (t in templates) {
                val obj = JSONObject().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("category", t.category)
                    put("filePath", t.filePath)
                    put("previewPath", t.previewPath)
                    put("width", t.width)
                    put("height", t.height)
                    put("dpi", t.dpi)
                    put("layerCount", t.layerCount)
                    put("description", t.description)
                    put("createdAt", t.createdAt)
                    put("isAnimation", t.isAnimation)
                }
                templatesJson.put(obj)
            }
            json.put("templates", templatesJson)

            val metaFile = android.util.AtomicFile(getMetaFile(context))
            val output = metaFile.startWrite()
            try {
                output.write(json.toString(2).toByteArray())
                metaFile.finishWrite(output)
                return true
            } catch (e: Exception) {
                metaFile.failWrite(output)
                throw e
            }
        } catch (e: Exception) {
            android.util.Log.e("TemplateManager", "Failed to save template metadata", e)
            return false
        }
    }

    fun catalog(context: Context): TemplateCatalog = readCatalog(context) ?: TemplateCatalog()

    @Synchronized
    private fun addTemplate(context: Context, template: CanvasTemplate): CanvasTemplate? {
        val next = readCatalog(context)?.adding(template)
        if (next != null && saveTemplateData(context, next.categories, next.templates)) return template
        File(template.filePath).delete()
        if (template.previewPath.isNotEmpty()) File(template.previewPath).delete()
        return null
    }

    /** 将当前画布保存为模板 */
    suspend fun saveCurrentAsTemplate(
        context: Context,
        vm: PaintViewModel,
        name: String,
        category: String,
        description: String,
    ): CanvasTemplate? = withContext(Dispatchers.IO) {
        val dir = getTemplatesDir(context)
        val id = UUID.randomUUID().toString()
        val templateFile = File(dir, "$id.revp")
        val thumbFile = File(dir, "${id}_thumb.png")

        // 1. 生成并保存缩略图
        val snapBitmap = vm.displayBitmap
        if (snapBitmap != null && !snapBitmap.isRecycled) {
            try {
                FileOutputStream(thumbFile).use { out ->
                    snapBitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
                }
            } catch (e: Exception) {
                android.util.Log.w("TemplateManager", "Failed to write template thumb", e)
            }
        }

        // 2. 将当前引擎中图层与文档数据保存为 .revp
        val extraJson = JSONObject().apply {
            put("width", vm.docWidth)
            put("height", vm.docHeight)
            put("dpi", vm.docDpi)
            put("name", name)
            put("isTemplate", true)
            put("layer_comps", vm.layerComps.toJson())
            put("description", description)
        }.toString()

        val saved = kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { cont ->
            vm.runCore(render = false, after = {
                cont.resume(templateFile.exists()) { _, _, _ -> }
            }) {
                ReverieCoreBridge.saveRevp(templateFile.absolutePath, extraJson, ByteArray(0))
            }
        }
        if (!saved || !templateFile.exists()) {
            thumbFile.delete()
            return@withContext null
        }

        // 3. 从新生成的 revp 归档中提取缩略图/预览图
        if (!thumbFile.exists() || thumbFile.length() == 0L) {
            try {
                ZipFile(templateFile).use { zip ->
                    val thumbEntry = zip.getEntry("thumbnail.png")
                        ?: zip.getEntry("preview.png")
                        ?: zip.getEntry("mergedimage.png")
                    if (thumbEntry != null) {
                        zip.getInputStream(thumbEntry).use { input ->
                            FileOutputStream(thumbFile).use { output -> input.copyTo(output) }
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("TemplateManager", "Failed to extract thumb from template", e)
            }
        }

        val template = CanvasTemplate(
            id = id,
            name = name,
            category = category.takeIf(TemplateCategories::valid) ?: CATEGORY_UNCATEGORIZED,
            filePath = templateFile.absolutePath,
            previewPath = if (thumbFile.exists()) thumbFile.absolutePath else "",
            width = vm.docWidth,
            height = vm.docHeight,
            dpi = vm.docDpi,
            layerCount = vm.layers.size.coerceAtLeast(1),
            description = description,
            createdAt = System.currentTimeMillis(),
            isAnimation = vm.anim.enabled,
        )

        addTemplate(context, template)
    }

    /** 导入外部 .revp / .kra / .psd 文件作为模板 */
    suspend fun importExternalTemplate(
        context: Context,
        uri: Uri,
        targetCategory: String,
        customName: String? = null,
        vm: PaintViewModel? = null,
    ): CanvasTemplate? = withContext(Dispatchers.IO) {
        try {
            val contentResolver = context.contentResolver
            val originalName = ImageImportHelper.getFileName(context, uri) ?: "imported_template"
            val nameExt = originalName.substringAfterLast('.', "").lowercase()
            val templateName = customName?.takeIf { it.isNotBlank() } ?: originalName.substringBeforeLast('.')

            val dir = getTemplatesDir(context)
            val id = UUID.randomUUID().toString()
            var templateFile = File(dir, "$id.tmp")
            val thumbFile = File(dir, "${id}_thumb.png")

            // 复制文件到 templates 目录
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(templateFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext null

            // 以文件头魔数与容器结构为准判定真实格式，避免系统 SAF 丢失扩展名时误判为 revp
            val sniffed = sniffFileFormat(templateFile)
            val supportedExts = setOf("revp", "kra", "psd")
            val ext = when {
                sniffed in supportedExts -> sniffed!!
                nameExt in supportedExts -> nameExt
                else -> {
                    try { templateFile.delete() } catch (_: Exception) {}
                    return@withContext null
                }
            }
            if (templateFile.extension.lowercase() != ext) {
                val renamed = File(dir, "$id.$ext")
                if (!templateFile.renameTo(renamed)) {
                    templateFile.delete()
                    return@withContext null
                }
                templateFile = renamed
            }

            var w = 1080
            var h = 1920
            var dpi = 300
            var layerCount = 1
            var isAnimation = false

            // 若是 revp 或 kra，尝试提取 meta.json 与缩略图
            if (ext == "revp" || ext == "kra") {
                try {
                    val zip = ZipFile(templateFile)
                    zip.use { zf ->
                        val manifest = RevpManifest.read(zf)
                        if (manifest != null) {
                            w = manifest.width
                            h = manifest.height
                            dpi = manifest.dpi
                            layerCount = manifest.layerCount
                            isAnimation = manifest.isAnimation
                        }
                        val thumbEntry = zf.getEntry("thumbnail.png")
                            ?: zf.getEntry("preview.png")
                            ?: zf.getEntry("mergedimage.png")
                        if (thumbEntry != null) {
                            zf.getInputStream(thumbEntry).use { input ->
                                FileOutputStream(thumbFile).use { output -> input.copyTo(output) }
                            }
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("TemplateManager", "Failed to parse zip template meta", e)
                }
            } else if (ext == "psd") {
                val psdMeta = PsdMetadataReader.readMetadata(templateFile)
                if (psdMeta != null) {
                    w = psdMeta.width
                    h = psdMeta.height
                    dpi = psdMeta.dpi
                    layerCount = psdMeta.layerCount
                }
                PsdMetadataReader.extractThumbnail(templateFile, thumbFile)

                if (vm != null) {
                    val revpFile = File(dir, "$id.revp")
                    val converted = vm.convertViaCore(templateFile, revpFile, templateName, "psd")
                    if (converted && revpFile.exists() && revpFile.length() > 0L) {
                        try { templateFile.delete() } catch (_: Exception) {}
                        templateFile = revpFile
                        if (!thumbFile.exists() || thumbFile.length() == 0L) {
                            try {
                                ZipFile(revpFile).use { zf ->
                                    val thumbEntry = zf.getEntry("thumbnail.png")
                                        ?: zf.getEntry("preview.png")
                                        ?: zf.getEntry("mergedimage.png")
                                    if (thumbEntry != null) {
                                        zf.getInputStream(thumbEntry).use { input ->
                                            FileOutputStream(thumbFile).use { output -> input.copyTo(output) }
                                        }
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }
            }

            val template = CanvasTemplate(
                id = id,
                name = templateName,
                category = targetCategory.takeIf(TemplateCategories::valid) ?: CATEGORY_UNCATEGORIZED,
                filePath = templateFile.absolutePath,
                previewPath = if (thumbFile.exists()) thumbFile.absolutePath else "",
                width = w,
                height = h,
                dpi = dpi,
                layerCount = layerCount,
                description = "",
                createdAt = System.currentTimeMillis(),
                isAnimation = isAnimation,
            )

            addTemplate(context, template)
        } catch (e: Exception) {
            android.util.Log.e("TemplateManager", "Failed to import external template", e)
            null
        }
    }

    /** 基于模板创建全新项目工程 */
    suspend fun createProjectFromTemplate(
        context: Context,
        vm: PaintViewModel,
        template: CanvasTemplate,
    ): Project? = withContext(Dispatchers.IO) {
        val srcFile = File(template.filePath)
        if (!srcFile.exists()) return@withContext null

        val targetDir = vm.currentFolder?.let { File(it.filePath) }?.takeIf { it.exists() && it.isDirectory }
            ?: vm.projectDir()
        if (!targetDir.exists()) targetDir.mkdirs()

        val timeTag = SimpleDateFormat("MMdd_HHmm", Locale.getDefault()).format(Date())
        val baseName = template.name.replace('/', '_').replace('\\', '_').replace('\u0000', '_')
        var targetName = "${baseName}_$timeTag"
        val actualFormat = sniffFileFormat(srcFile) ?: srcFile.extension.lowercase()
        val isPsd = actualFormat == "psd"
        val targetExt = if (isPsd) "revp" else actualFormat.ifBlank { srcFile.extension }
        var targetFile = File(targetDir, "$targetName.$targetExt")
        var counter = 1
        while (targetFile.exists()) {
            targetName = "${baseName}_${timeTag}_$counter"
            targetFile = File(targetDir, "$targetName.$targetExt")
            counter++
        }

        var projectCreated = false
        if (isPsd) {
            val converted = vm.convertViaCore(srcFile, targetFile, targetName, "psd")
            if (converted && targetFile.exists() && targetFile.length() > 0L) {
                projectCreated = true
            }
        }
        if (!projectCreated) {
            targetFile = File(targetDir, "$targetName.${srcFile.extension}")
            try {
                srcFile.copyTo(targetFile, overwrite = false)
                projectCreated = true
            } catch (e: Exception) {
                android.util.Log.e("TemplateManager", "Failed to copy template to project", e)
                return@withContext null
            }
        }

        Project(
            name = targetName,
            width = template.width,
            height = template.height,
            dpi = template.dpi,
            filePath = targetFile.absolutePath,
            previewPath = template.previewPath,
            layerCount = template.layerCount,
            lastModified = targetFile.lastModified(),
            isAnimation = template.isAnimation,
        )
    }

    /** Publish the updated index first. A failed index write must never delete backing files. */
    @Synchronized
    fun edit(context: Context, change: TemplateEdit): TemplateCatalog? {
        val old = readCatalog(context) ?: return null
        val next = old.edited(change)
        if (next == old) return old
        if (!saveTemplateData(context, next.categories, next.templates)) return null
        if (change is TemplateEdit.Delete) {
            val dir = getTemplatesDir(context).canonicalFile
            old.templates.filter { it.id in change.ids }.forEach { template ->
                for (path in listOf(template.filePath, template.previewPath)) {
                    if (path.isBlank()) continue
                    runCatching {
                        val file = File(path)
                        if (file.canonicalFile.parentFile == dir) file.delete()
                    }
                }
            }
        }
        return next
    }

    fun deleteTemplate(context: Context, id: String) = batchDeleteTemplates(context, setOf(id))

    fun batchDeleteTemplates(context: Context, ids: Set<String>) {
        edit(context, TemplateEdit.Delete(ids))
    }

    fun renameTemplate(context: Context, id: String, newName: String) {
        edit(context, TemplateEdit.Rename(id, newName))
    }

    fun moveTemplateCategory(context: Context, id: String, newCategory: String) =
        batchMoveTemplates(context, setOf(id), newCategory)

    fun batchMoveTemplates(context: Context, ids: Set<String>, newCategory: String) {
        edit(context, TemplateEdit.Move(ids, newCategory))
    }

    fun addCategory(context: Context, categoryName: String) {
        edit(context, TemplateEdit.AddCategory(categoryName))
    }

    fun renameCategory(context: Context, oldName: String, newName: String) {
        edit(context, TemplateEdit.RenameCategory(oldName, newName))
    }

    fun deleteCategory(context: Context, categoryName: String) {
        edit(context, TemplateEdit.DeleteCategory(categoryName))
    }
}
