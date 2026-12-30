// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import org.jcodec.common.Codec
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Restrict the child JVM to a known decoder and a fixed budget. */
internal enum class TimelineCodec(
    val entry: Class<*>, val heapMb: Int, val timeoutSeconds: Long, val stallSeconds: Long,
) {
    VIDEO(TimelineVideoWorker::class.java, 384, 300, 30),
    AUDIO(TimelineAudioWorker::class.java, 96, 90, 15),
}

/** No shell, executable discovery, user filenames in arguments, full application classpath or native dependencies. */
private fun TimelineCodec.launch(source: File?, arguments: IntArray): Process {
    val windows = File.separatorChar == '\\'
    val launcher = File(System.getProperty("java.home"), if (windows) "bin/java.exe" else "bin/java")
    val scratch = File(System.getProperty("java.io.tmpdir"))
    supported(launcher.isFile && scratch.isDirectory)
    val locations = listOf(entry, Unit::class.java, Codec::class.java).map { type ->
        val url = type.protectionDomain.codeSource?.location ?: fail(FileError.FEATURES)
        supported(url.protocol == "file")
        File(url.toURI()).absolutePath.also { supported(File.pathSeparatorChar !in it && '*' !in it) }
    }
    val classpath = locations.distinct().joinToString(File.pathSeparator)
    val command = ProcessBuilder(
        launcher.absolutePath, "-Xmx${heapMb}m", "-XX:MaxDirectMemorySize=32m", "-XX:ActiveProcessorCount=1",
        "-XX:+UseSerialGC", "-XX:-UsePerfData", "-XX:-HeapDumpOnOutOfMemoryError", "-XX:-CreateCoredumpOnCrash",
        "-XX:ErrorFile=" + if (windows) "NUL" else "/dev/null", "-Djava.awt.headless=true",
        "-cp", classpath, entry.name, *arguments.map(Int::toString).toTypedArray(),
    )
    for (key in listOf("CLASSPATH", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
        command.environment().remove(key)
    }
    return try {
        if (source != null) command.redirectInput(source)
        command.directory(scratch).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    } catch (_: IOException) {
        fail(FileError.FEATURES)
    }
}

internal fun <T> TimelineCodec.decode(
    arguments: IntArray, checkActive: () -> Unit, source: File? = null, receive: (TimelineCodecPipe) -> T,
): T {
    checkActive()
    val process = launch(source, arguments)
    try {
        return TimelineCodecPipe(this, process, checkActive).use { pipe ->
            val result = receive(pipe)
            valid(pipe.number() == 0 && pipe.read { read() } == -1)
            valid(process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0)
            result
        }
    } finally {
        if (process.isAlive) {
            process.destroyForcibly()
            try {
                process.waitFor(2, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}

/** Only pipe IO blocks off-thread. The caller keeps control of cancellation and frame transfers. */
internal class TimelineCodecPipe(
    private val codec: TimelineCodec, private val process: Process, private val checkActive: () -> Unit,
) : AutoCloseable {
    private val input = DataInputStream(process.inputStream.buffered())
    private val worker = Executors.newSingleThreadExecutor { job ->
        Thread(job, "ReveriePaint-codec-pipe").apply { isDaemon = true }
    }
    private val start = System.nanoTime()

    fun number(): Int {
        val number = read { readInt() }
        return when (number) {
            TimelineVideoWorker.LIMIT -> fail(FileError.LIMIT)
            TimelineVideoWorker.UNSUPPORTED -> fail(FileError.FEATURES)
            else -> number.also { valid(it >= 0) }
        }
    }

    /** The child consumes the complete input before writing any samples. Never block both sides of the pipe. */
    fun send(bytes: ByteArray) = await { process.outputStream.use { it.write(bytes) } }

    fun <T> read(action: DataInputStream.() -> T): T = await { input.action() }

    private fun <T> await(action: () -> T): T {
        val future = worker.submit(Callable { action() })
        val reading = System.nanoTime()
        while (true) {
            checkActive()
            if (System.nanoTime() - start > TimeUnit.SECONDS.toNanos(codec.timeoutSeconds)) fail(FileError.LIMIT)
            try {
                return future.get(100, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (System.nanoTime() - reading > TimeUnit.SECONDS.toNanos(codec.stallSeconds)) fail(FileError.LIMIT)
            } catch (_: ExecutionException) {
                fail(FileError.DAMAGED)
            }
        }
    }

    override fun close() {
        if (process.isAlive) process.destroyForcibly()
        worker.shutdownNow()
        input.close()
    }
}
