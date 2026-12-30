// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.files.TimelineVideoWorker as Worker
import org.jcodec.containers.mp4.demuxer.MP4Demuxer
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.roundToInt

/** No shell, executable discovery, user filenames in arguments, full application classpath or native dependencies. */
private fun launchVideoReader(source: FileVersion, fps: Int, limit: Int): Process {
    val bytes = source.sizeBytes ?: fail(FileError.CHANGED)
    if (bytes > Worker.MAX_BYTES) fail(FileError.LIMIT)
    val windows = File.separatorChar == '\\'
    val launcher = File(System.getProperty("java.home"), if (windows) "bin/java.exe" else "bin/java")
    val scratch = File(System.getProperty("java.io.tmpdir"))
    supported(launcher.isFile && scratch.isDirectory)
    val locations = listOf(Worker::class.java, Unit::class.java, MP4Demuxer::class.java).map { type ->
        val url = type.protectionDomain.codeSource?.location ?: fail(FileError.FEATURES)
        supported(url.protocol == "file")
        File(url.toURI()).absolutePath.also { supported(File.pathSeparatorChar !in it && '*' !in it) }
    }
    val classpath = locations.distinct().joinToString(File.pathSeparator)
    val command = ProcessBuilder(
        launcher.absolutePath, "-Xmx384m", "-XX:MaxDirectMemorySize=32m", "-XX:ActiveProcessorCount=1",
        "-XX:+UseSerialGC", "-XX:-UsePerfData", "-XX:-HeapDumpOnOutOfMemoryError", "-XX:-CreateCoredumpOnCrash",
        "-XX:ErrorFile=" + if (windows) "NUL" else "/dev/null", "-Djava.awt.headless=true",
        "-cp", classpath, Worker::class.java.name, bytes.toString(), fps.toString(), limit.toString(),
    )
    for (key in listOf("CLASSPATH", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
        command.environment().remove(key)
    }
    return try {
        command.directory(scratch).redirectInput(source.path.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    } catch (_: IOException) {
        fail(FileError.FEATURES)
    }
}

internal fun decodeTimelineVideo(source: FileVersion, output: TimelineMediaSink) {
    val limit = minOf(output.maxFrames, Worker.MAX_FRAMES)
    output.task.checkActive()
    source.checkCurrent()
    val process = launchVideoReader(source, minOf(60, output.fps), limit)
    try {
        VideoPipe(process, output.task).use { pipe ->
            val count = pipe.number()
            if (count > limit) fail(FileError.LIMIT)
            output.begin(count)
            val width = pipe.number()
            val height = pipe.number()
            val turns = pipe.number()
            valid(turns in 0..3)
            if (width !in 1..Worker.MAX_SIDE || height !in 1..Worker.MAX_SIDE ||
                width.toLong() * height > Worker.MAX_PIXELS
            ) fail(FileError.LIMIT)
            checkCanvas(width, height)
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val rgb = ByteArray(width * height * 3)
            val pixels = (image.raster.dataBuffer as DataBufferInt).data
            var remaining = count
            while (remaining > 0) {
                val copies = pipe.number()
                valid(copies in 1..remaining)
                pipe.read { readFully(rgb) }
                var i = 0
                for (p in pixels.indices) {
                    val red = rgb[i++] + 128
                    val green = rgb[i++] + 128
                    val blue = rgb[i++] + 128
                    pixels[p] = (red shl 16) or (green shl 8) or blue
                }
                output.placeVideo(image, turns)
                repeat(copies) { output.send() }
                remaining -= copies
            }
            valid(pipe.number() == 0 && pipe.read { read() } == -1)
            valid(process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0)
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

/** Only the pipe read blocks off-thread. All cancellation checks and frame transfers stay on the caller's lane. */
private class VideoPipe(private val process: Process, private val task: TimelineTask) : AutoCloseable {
    private val input = DataInputStream(process.inputStream.buffered())
    private val reader = Executors.newSingleThreadExecutor { job ->
        Thread(job, "ReveriePaint-video-reader").apply { isDaemon = true }
    }
    private val start = System.nanoTime()

    fun number(): Int {
        val number = read { readInt() }
        return when (number) {
            Worker.LIMIT -> fail(FileError.LIMIT)
            Worker.UNSUPPORTED -> fail(FileError.FEATURES)
            else -> number.also { valid(it >= 0) }
        }
    }

    fun <T> read(action: DataInputStream.() -> T): T {
        val future = reader.submit(Callable { input.action() })
        val reading = System.nanoTime()
        while (true) {
            task.checkActive()
            if (System.nanoTime() - start > TimeUnit.MINUTES.toNanos(5)) fail(FileError.LIMIT)
            try {
                return future.get(100, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (System.nanoTime() - reading > TimeUnit.SECONDS.toNanos(30)) fail(FileError.LIMIT)
            } catch (_: ExecutionException) {
                fail(FileError.DAMAGED)
            }
        }
    }

    override fun close() {
        if (process.isAlive) process.destroyForcibly()
        reader.shutdownNow()
        input.close()
    }
}

private fun TimelineMediaSink.placeVideo(source: BufferedImage, turns: Int) {
    val swap = turns % 2 != 0
    val w = if (swap) source.height else source.width
    val h = if (swap) source.width else source.height
    val scale = minOf(width.toDouble() / w, height.toDouble() / h)
    val drawW = (w * scale).roundToInt().coerceIn(1, width)
    val drawH = (h * scale).roundToInt().coerceIn(1, height)
    val g = canvas.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.translate((width - drawW) / 2, (height - drawH) / 2)
        when (turns) {
            1 -> g.translate(drawW, 0)
            2 -> g.translate(drawW, drawH)
            3 -> g.translate(0, drawH)
        }
        g.rotate(turns * Math.PI / 2)
        if (swap) g.drawImage(source, 0, 0, drawH, drawW, null)
        else g.drawImage(source, 0, 0, drawW, drawH, null)
    } finally {
        g.dispose()
    }
}
