// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.junit.Assume.assumeTrue

class DesktopNativeLibraryTest {
    private val directory = Files.createTempDirectory("Reverie native cache ")
    private val base = directory.resolve("桌面 & [工作区] #1 🎨")
    private val fixture = byteArrayOf(1, 2, 3, -1, 0)
    private fun install(bytes: ByteArray = fixture) = DesktopNativeLibrary.cacheWindowsLibrary(base, bytes)

    @AfterTest
    fun cleanUp() {
        // Do not descend into test links.
        Files.walk(directory).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }

    @Test
    fun selectsLocalAppDataOrTheUserSpecificFallback() {
        assertEquals(base, DesktopNativeLibrary.localAppData(base.toString(), "unused", Charsets.UTF_8))
        for (value in listOf(null, "", "  ")) {
            assertEquals(
                base.resolve("AppData/Local"),
                DesktopNativeLibrary.localAppData(value, base.toString(), Charsets.UTF_8),
            )
        }
        assertFailsWith<IOException> { DesktopNativeLibrary.cacheWindowsLibrary(Path.of("relative"), fixture) }
        assertFailsWith<IOException> { DesktopNativeLibrary.cacheWindowsLibrary(base.resolve(".."), fixture) }
        assertFailsWith<IOException> { install(ByteArray(0)) }
    }

    @Test
    fun choosesAnEncodableProfileForOlderWindowsLoaders() {
        val encoding = charset("windows-1252")
        val home = directory.root.resolve("Private Profile")
        val configured = home.resolve("Données & [Área] #1")
        assertEquals(configured, DesktopNativeLibrary.localAppData(configured.toString(), base.toString(), encoding))
        val fallback = DesktopNativeLibrary.localAppData(base.toString(), home.toString(), encoding)
        assertEquals(home.resolve("AppData/Local"), fallback)
        val error = assertFailsWith<IOException> {
            DesktopNativeLibrary.localAppData(base.toString(), base.toString(), encoding)
        }
        assertContains(error.message.orEmpty(), "LOCALAPPDATA")
    }

    @Test
    fun repeatedLoadsReuseTheExactVersionAndKeepOtherVersions() {
        val first = install()
        assertEquals("reverie_desktop.dll", first.fileName.toString())
        assertEquals(base.resolve("ReveriePaint/native"), first.parent.parent)
        assertTrue(first.parent.fileName.toString().matches(Regex("[0-9a-f]{64}")))
        val time = FileTime.fromMillis(1_700_000_000_000L)
        Files.setLastModifiedTime(first, time)
        assertEquals(first, install(fixture.copyOf()))
        assertEquals(time, Files.getLastModifiedTime(first))
        val second = install(fixture.reversedArray())
        assertNotEquals(first.parent, second.parent)
        assertContentEquals(fixture, Files.readAllBytes(first))
        assertContentEquals(fixture.reversedArray(), Files.readAllBytes(second))
    }

    @Test
    fun refusesAnAlteredCacheEntryEvenIfTheFileSizeMatches() {
        val path = install()
        val altered = fixture.reversedArray()
        Files.write(path, altered)
        assertFailsWith<IOException> { install() }
        assertContentEquals(altered, Files.readAllBytes(path))
        Files.write(path, byteArrayOf(1))
        assertFailsWith<IOException> { install() }
        assertContentEquals(byteArrayOf(1), Files.readAllBytes(path))
    }

    @Test
    fun parallelInstancesPublishOnlyOneCompleteEntry() {
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val results = List(24) {
                pool.submit<Path> {
                    start.await()
                    install().also { assertContentEquals(fixture, Files.readAllBytes(it)) }
                }
            }
            start.countDown()
            val only = results.map { it.get(20, TimeUnit.SECONDS) }.distinct().single()
            Files.list(only.parent.parent).use { assertEquals(listOf(only.parent), it.toList()) }
        } finally {
            pool.shutdownNow()
            pool.awaitTermination(10, TimeUnit.SECONDS)
        }
    }

    @Test
    fun refusesRegularFilesInTheCacheDirectoryPath() {
        Files.write(base, fixture)
        assertFailsWith<IOException> { install() }
        assertContentEquals(fixture, Files.readAllBytes(base))
    }

    @Test
    fun rejectsSymlinksToDirectoriesAndIdenticalLibraryBytes() {
        val elsewhere = Files.createDirectory(directory.resolve("elsewhere"))
        try {
            Files.createSymbolicLink(base, elsewhere)
        } catch (error: IOException) {
            // Windows without Developer Mode can deny creating symlinks.
            if (!System.getProperty("os.name").startsWith("Windows")) throw error
        }
        assumeTrue(Files.isSymbolicLink(base))
        assertFailsWith<IOException> { install() }
        assertFalse(Files.exists(elsewhere.resolve("ReveriePaint")))
        Files.delete(base)
        val target = install()
        val other = Files.write(elsewhere.resolve("other.dll"), fixture)
        Files.delete(target)
        Files.createSymbolicLink(target, other)
        assertFailsWith<IOException> { install() }
        assertContentEquals(fixture, Files.readAllBytes(other))
    }
}
