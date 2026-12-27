// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.model.isBrushTipAsset
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.HexFormat

/** Windows holds loaded DLLs open until after the JVM's deleteOnExit hooks have run. */
internal object DesktopNativeLibrary {
    private const val NAME = "reverie_desktop"
    private const val WINDOWS_DLL = "reverie_desktop.dll"

    var presets: List<String> = emptyList()
        private set

    var maskTipDirectory: Path? = null
        private set
    var maskTips: List<String> = emptyList()
        private set

    // The headless resource pool probes this private directory for files added after indexing.
    var patternDirectory: Path? = null
        private set

    var patterns: List<String> = emptyList()
        private set

    fun load(owner: Class<*>) {
        owner.getResourceAsStream("/krita/portable-images.txt")?.bufferedReader()?.use {
            indexImages(it.readLines())
        }
        val filename = System.mapLibraryName(NAME)
        val source = owner.getResourceAsStream("/$filename")
        if (source == null) {
            System.loadLibrary(NAME)
            return
        }
        val library = source.use {
            if (filename == WINDOWS_DLL) {
                val encoding = Charset.forName(System.getProperty("native.encoding", Charset.defaultCharset().name()))
                val base = localAppData(System.getenv("LOCALAPPDATA"), System.getProperty("user.home"), encoding)
                cacheWindowsLibrary(base, it.readBytes())
            } else {
                val directory = Files.createTempDirectory("reverie-native-")
                directory.toFile().deleteOnExit()
                extractKrita(owner, directory)
                val file = directory.resolve(filename)
                file.toFile().deleteOnExit()
                Files.copy(it, file)
                file.toAbsolutePath()
            }
        }
        System.load(library.toString())
    }

    // An opt-in Linux bundle carries only the Krita closure, with $ORIGIN runpaths.
    // Keep Qt and KDE in the system. Never search the working directory for native libraries.
    private fun extractKrita(owner: Class<*>, directory: Path) {
        val manifest = owner.getResourceAsStream("/krita/krita-libraries.txt") ?: return
        val name = Regex("""libkrita\w+\.so(?:\.\d+)*""")
        manifest.bufferedReader().useLines { lines ->
            lines.forEach { entry ->
                require(name.matches(entry)) { "Invalid Krita library name" }
                val file = directory.resolve(entry)
                file.toFile().deleteOnExit()
                checkNotNull(owner.getResourceAsStream("/krita/$entry")) { "Missing $entry" }.use {
                    Files.copy(it, file)
                }
            }
        }
        val resources = checkNotNull(owner.getResourceAsStream("/krita/krita-resources.txt"))
        val entries = resources.bufferedReader().use { it.readLines() }
        val folders = setOf("paintops", "brushes", "patterns", "paintoppresets")
        folders.forEach { Files.createDirectory(directory.resolve(it)).toFile().deleteOnExit() }
        for (entry in entries) {
            val folder = entry.substringBefore('/')
            val file = directory.resolve(entry).normalize()
            require(folder in folders && file.parent == directory.resolve(folder))
            if (folder == "paintops") require(file.fileName.toString().matches(Regex("krita[_a-z]+[.]so")))
            file.toFile().deleteOnExit()
            checkNotNull(owner.getResourceAsStream("/krita/$entry")) { "Missing $entry" }.use {
                Files.copy(it, file)
            }
        }
        maskTipDirectory = directory.resolve("brushes")
        indexImages(entries)
        presets = entries.filter { it.startsWith("paintoppresets/") }.map { it.substringAfter('/') }
        patternDirectory = directory.resolve("patterns")
    }

    private fun indexImages(entries: List<String>) {
        maskTips = entries.filter { it.startsWith("brushes/") }.map { it.substringAfter('/') }
            .filter(::isBrushTipAsset).distinct().sorted()
        patterns = entries.filter { it.startsWith("patterns/") }.map { it.substringAfter('/') }
            .filter { name -> name.none { it.isISOControl() || it == '/' || it == '\\' } }
            .filter { it.endsWith(".pat") || it.endsWith(".png") }.distinct().sorted()
    }

    internal fun localAppData(configured: String?, home: String, encoding: Charset): Path {
        // System.load on Windows JDK 17 uses the native code page even when
        // java.nio.file can access the Unicode path and file.encoding is UTF-8.
        val encoder = encoding.newEncoder()
        if (!configured.isNullOrBlank() && encoder.canEncode(configured)) return Path.of(configured)
        if (encoder.canEncode(home)) {
            val fallback = Path.of(home, "AppData", "Local")
            if (fallback.isAbsolute) return fallback
        }
        throw IOException(
            "The Windows JVM uses ${encoding.name()} for DLL paths. " +
                "Set LOCALAPPDATA to an absolute, private directory with an ASCII path and restart ReveriePaint.",
        )
    }

    internal fun cacheWindowsLibrary(base: Path, bytes: ByteArray): Path {
        if (!base.isAbsolute || base.normalize() != base || bytes.isEmpty()) {
            throw IOException("Invalid native cache directory or empty library")
        }
        val cache = base.resolve("ReveriePaint").resolve("native")
        // Avoid createDirectories, which follows existing symbolic links and junctions.
        var parent = cache.root
        for (part in cache) {
            parent = parent.resolve(part)
            if (Files.notExists(parent, NOFOLLOW_LINKS)) {
                try {
                    Files.createDirectory(parent)
                } catch (_: FileAlreadyExistsException) {
                    // Another instance may have created this component. Check it below.
                }
            }
            checkDirectory(parent)
        }

        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        val version = cache.resolve(digest)
        if (Files.notExists(version, NOFOLLOW_LINKS)) publish(version, bytes)
        checkDirectory(version)
        val file = version.resolve(WINDOWS_DLL)
        val attrs = Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!attrs.isRegularFile || attrs.isSymbolicLink || attrs.isOther || attrs.size() != bytes.size.toLong() ||
            !Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(bytes.size + 1).contentEquals(bytes) }
        ) {
            throw IOException("Native cache entry at $file does not match the packaged library")
        }
        return file
    }

    private fun checkDirectory(path: Path) {
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!attrs.isDirectory || attrs.isSymbolicLink || attrs.isOther) {
            throw IOException("Unsafe native cache directory at $path")
        }
    }

    private fun publish(version: Path, bytes: ByteArray) {
        // Publish a complete directory on the same volume. Never replace a DLL
        // in use, including one owned by a different version or process.
        // Even with an explicit parent, createTempDirectory initializes the JVM
        // temp path. Avoid depending on its availability or its path encoding.
        val owner = "${ProcessHandle.current().pid()}-${Thread.currentThread().id}"
        val staging = Files.createDirectory(version.resolveSibling(".install-$owner-${System.nanoTime()}"))
        val library = staging.resolve(WINDOWS_DLL)
        var published = false
        try {
            Files.write(library, bytes, CREATE_NEW)
            try {
                Files.move(staging, version)
                published = true
            } catch (error: IOException) {
                // A concurrent publisher can win the rename. Its result still
                // has to pass the same directory and byte checks as our own.
                if (!Files.exists(version, NOFOLLOW_LINKS)) throw error
            }
        } finally {
            if (!published) {
                Files.deleteIfExists(library)
                Files.deleteIfExists(staging)
            }
        }
    }
}
