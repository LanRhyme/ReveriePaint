/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.model.Project
import com.reverie.paint.model.ProjectRenameError
import java.io.File

internal fun PaintViewModel.parentAlbum(): File {
    val albums = ProjectAlbums(projectDir())
    return currentFolder?.let { albums.parent(it.filePath) } ?: albums.root
}

internal fun PaintViewModel.exitAlbum() {
    val parent = parentAlbum()
    val albums = ProjectAlbums(projectDir())
    currentFolder = if (parent == albums.root) null else albums.folder(parent)
    refreshProjects()
}

internal fun PaintViewModel.createFolder(name: String): ProjectRenameError? {
    val albums = ProjectAlbums(projectDir())
    val parent = albums.directory(currentFolder?.filePath) ?: return ProjectRenameError.SOURCE_MISSING
    return albums.create(parent, name).also { if (it == null) refreshProjects() }
}

internal fun PaintViewModel.createStackWithProjects(name: String, projects: List<Project>): Boolean {
    val albums = ProjectAlbums(projectDir())
    val parent = albums.directory(currentFolder?.filePath) ?: return false
    if (albums.create(parent, name) != null) return false
    return moveProjectsToFolder(projects, parent.resolve(name.trim()))
}

internal fun PaintViewModel.projectRelocated(project: Project, source: File, target: File) {
    referenceStore.move(source, target)
    ProjectAlbums(projectDir()).updateCovers(source, target)
    // Timelapse keys include every parent. Renaming by a single folder name affects unrelated albums.
    val files = if (project.isFolder) project.items else listOf(project)
    for (item in files) {
        val old = File(item.filePath)
        val dest = if (project.isFolder) target.resolve(old.relativeTo(source)) else target
        renameTimelapseData(old, dest)
        for (path in listOf(old, dest)) {
            projectLibrary.metadata.remove(path.absolutePath)
            dropProjectThumbCache(path)
        }
    }
}

internal fun PaintViewModel.moveProjectsToFolder(projects: List<Project>, destination: File): Boolean {
    val albums = ProjectAlbums(projectDir())
    var success = true
    for (project in projects) {
        val source = File(project.filePath)
        val target = albums.move(source, destination)
        if (target == null) {
            success = false
            continue
        }
        projectRelocated(project, source, target)
    }
    refreshProjects()
    return success
}

internal fun PaintViewModel.setFolderCover(folder: Project, coverProject: Project) {
    if (!folder.isFolder || coverProject.isFolder) return
    val dir = ProjectAlbums(projectDir()).directory(folder.filePath) ?: return
    val file = File(coverProject.filePath)
    if (!file.isFile || !file.canonicalFile.startsWith(dir.canonicalFile)) return
    dir.resolve(".cover").writeText(file.relativeTo(dir).invariantSeparatorsPath)
    refreshProjects()
}

internal fun PaintViewModel.clearFolderCover(folder: Project) {
    if (!folder.isFolder) return
    File(folder.filePath, ".cover").delete()
    refreshProjects()
}

internal fun PaintViewModel.dropProjectThumbCache(file: File) {
    projectThumbnail(appContext.cacheDir, file).delete()
}
