// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Stable identifiers used by templates_meta.json, independent of the current display language. */
object TemplateCategories {
    const val ALL = "全部"
    const val UNCATEGORIZED = "未分类"
    const val COMICS = "漫画"
    const val ILLUSTRATION = "插画"
    const val PAPER = "纸纹"
    val defaults = listOf(COMICS, ILLUSTRATION, PAPER, UNCATEGORIZED)

    fun valid(name: String) = name.isNotBlank() && name != ALL
}

sealed interface TemplateEdit {
    data class AddCategory(val name: String) : TemplateEdit
    data class RenameCategory(val from: String, val to: String) : TemplateEdit
    data class DeleteCategory(val name: String) : TemplateEdit
    data class Rename(val id: String, val name: String) : TemplateEdit
    data class Move(val ids: Set<String>, val category: String) : TemplateEdit
    data class Delete(val ids: Set<String>) : TemplateEdit
}

/** File contents and index commits remain the host's responsibility. */
data class TemplateCatalog(
    val categories: List<String> = TemplateCategories.defaults,
    val templates: List<CanvasTemplate> = emptyList(),
) {
    fun filtered(category: String, search: String): List<CanvasTemplate> {
        val query = search.trim()
        return templates.filter {
            (category == TemplateCategories.ALL || it.category == category) &&
                it.name.contains(query, ignoreCase = true)
        }
    }

    private fun including(name: String) = if (name in categories) categories else categories + name

    fun adding(template: CanvasTemplate): TemplateCatalog {
        require(TemplateCategories.valid(template.category))
        require(template.id.isNotBlank() && templates.none { it.id == template.id })
        return copy(categories = including(template.category), templates = listOf(template) + templates)
    }

    fun edited(edit: TemplateEdit): TemplateCatalog {
        fun editable(category: String) = category != TemplateCategories.UNCATEGORIZED && category in categories
        return when (edit) {
            is TemplateEdit.AddCategory -> {
                val name = edit.name.trim()
                if (!TemplateCategories.valid(name)) this else copy(categories = including(name))
            }
            is TemplateEdit.RenameCategory -> {
                val name = edit.to.trim()
                if (!editable(edit.from) || !TemplateCategories.valid(name) || name in categories) return this
                copy(
                    categories = categories.map { if (it == edit.from) name else it },
                    templates = templates.map { if (it.category == edit.from) it.copy(category = name) else it },
                )
            }
            is TemplateEdit.DeleteCategory -> {
                if (!editable(edit.name)) return this
                copy(
                    categories = categories - edit.name,
                    templates = templates.map {
                        if (it.category == edit.name) it.copy(category = TemplateCategories.UNCATEGORIZED) else it
                    },
                )
            }
            is TemplateEdit.Rename -> {
                val name = edit.name.trim()
                if (name.isEmpty()) return this
                copy(templates = templates.map { if (it.id == edit.id) it.copy(name = name) else it })
            }
            is TemplateEdit.Move -> {
                val name = edit.category.trim()
                if (!TemplateCategories.valid(name) || templates.none { it.id in edit.ids }) return this
                copy(
                    categories = including(name),
                    templates = templates.map { if (it.id in edit.ids) it.copy(category = name) else it },
                )
            }
            is TemplateEdit.Delete -> copy(templates = templates.filterNot { it.id in edit.ids })
        }
    }
}
