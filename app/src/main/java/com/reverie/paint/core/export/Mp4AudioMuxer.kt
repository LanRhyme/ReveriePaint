/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.export

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.util.Log
import com.reverie.paint.model.AudioClip
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sign
import kotlin.math.tanh

/** 参与 MP4 混音封装的单个音频源与其时间轴元数据 */
internal data class AudioMuxInput(
    val file: File,
    val clip: AudioClip,
)

/**
 * 将无声 MP4 视频轨与时间轴上的多条音频片段解码、重采样、混音并重新封装为带 AAC 音轨的 MP4。
 * 任何环节失败都会安全清理临时产物并返回 false, 调用方可无缝回退到原始无声视频。
 */
internal object Mp4AudioMuxer {
    private const val TAG = "RP_Mp4AudioMuxer"
    private const val SAMPLE_RATE = 44_100
    private const val CHANNEL_COUNT = 2
    private const val AAC_BIT_RATE = 128_000
    private const val CODEC_TIMEOUT_US = 10_000L
    private const val MAX_MIX_FLOATS = 64_000_000L
    private const val MAX_EMPTY_OUTPUT_LOOPS = 200
    private const val MAX_VIDEO_SAMPLE_BYTES = 8 * 1024 * 1024

    fun mux(
        videoOnlyMp4: File,
        audioInputs: List<AudioMuxInput>,
        exportStartFrame: Int,
        singleLoopFrameCount: Int,
        totalExportedFrames: Int,
        fps: Int,
        outputMp4: File,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        if (isCancelled()) return false
        if (!videoOnlyMp4.exists() || videoOnlyMp4.length() <= 0L) return false
        if (fps <= 0 || singleLoopFrameCount <= 0 || totalExportedFrames <= 0) return false

        val activeInputs = audioInputs.filter { input ->
            !input.clip.muted &&
                input.clip.volume > 0f &&
                input.clip.durationFrames > 0 &&
                input.file.exists() &&
                input.file.length() > 0L
        }
        if (activeInputs.isEmpty()) return false

        val totalSampleFrames = ceil(totalExportedFrames.toDouble() / fps.toDouble() * SAMPLE_RATE)
            .toInt()
            .coerceAtLeast(1)
        val mixFloatCount = totalSampleFrames.toLong() * CHANNEL_COUNT.toLong()
        if (mixFloatCount <= 0L || mixFloatCount > MAX_MIX_FLOATS) {
            Log.w(TAG, "Audio mix buffer too large: $mixFloatCount floats")
            return false
        }

        val mixBuffer = try {
            FloatArray(mixFloatCount.toInt())
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM allocating mix buffer", oom)
            return false
        }

        val exportEndFrame = exportStartFrame + singleLoopFrameCount
        var hasMixedAudio = false

        for (input in activeInputs) {
            if (isCancelled()) return false
            val clip = input.clip
            val clipStart = clip.startFrame
            val clipEnd = clip.startFrame + clip.durationFrames
            val overlapStart = maxOf(clipStart, exportStartFrame)
            val overlapEnd = minOf(clipEnd, exportEndFrame)
            if (overlapEnd <= overlapStart) continue

            val destRelFrames = overlapStart - exportStartFrame
            val srcRelFrames = clip.trimOffsetFrames + (overlapStart - clipStart)
            val overlapFrames = overlapEnd - overlapStart

            val srcStartSample = ((srcRelFrames.toDouble() / fps.toDouble()) * SAMPLE_RATE)
                .toLong()
                .coerceAtLeast(0L)
            val copySampleFrames = ceil((overlapFrames.toDouble() / fps.toDouble()) * SAMPLE_RATE)
                .toInt()
                .coerceAtLeast(0)
            if (copySampleFrames <= 0) continue

            val slice = FloatArray(copySampleFrames * CHANNEL_COUNT)
            val decodedFrames = decodeSliceTo44100Stereo(
                audioFile = input.file,
                srcStartSample = srcStartSample,
                destSlice = slice,
                requestedFrames = copySampleFrames,
                isCancelled = isCancelled,
            )
            if (isCancelled()) return false
            if (decodedFrames <= 0) continue

            val vol = clip.volume.coerceIn(0f, 1f)
            var loopIdx = 0
            while (loopIdx * singleLoopFrameCount < totalExportedFrames) {
                val loopStartExportFrame = loopIdx * singleLoopFrameCount
                val loopDestStartSample =
                    (((loopStartExportFrame + destRelFrames).toDouble() / fps.toDouble()) * SAMPLE_RATE).toInt()
                val loopMaxEndSample = minOf(
                    totalSampleFrames,
                    ceil(((loopStartExportFrame + singleLoopFrameCount).toDouble() / fps.toDouble()) * SAMPLE_RATE)
                        .toInt(),
                )
                val maxWritable = (loopMaxEndSample - loopDestStartSample).coerceAtLeast(0)
                val count = minOf(decodedFrames, maxWritable)
                for (s in 0 until count) {
                    val dstOffset = (loopDestStartSample + s) * CHANNEL_COUNT
                    val srcOffset = s * CHANNEL_COUNT
                    if (dstOffset >= 0 && dstOffset + 1 < mixBuffer.size) {
                        mixBuffer[dstOffset] += slice[srcOffset] * vol
                        mixBuffer[dstOffset + 1] += slice[srcOffset + 1] * vol
                    }
                }
                loopIdx++
            }
            hasMixedAudio = true
        }

        if (!hasMixedAudio || isCancelled()) return false
        return encodeAacAndMux(
            videoOnlyMp4 = videoOnlyMp4,
            mixBuffer = mixBuffer,
            totalSampleFrames = totalSampleFrames,
            outputMp4 = outputMp4,
            isCancelled = isCancelled,
        )
    }

    /**
     * 解码音频文件并流式线性重采样至 44100Hz 立体声浮点切片, 只保留 `[srcStartSample, srcStartSample + requestedFrames)`。
     * 返回实际写入 [destSlice] 的立体声采样帧数。
     */
    private fun decodeSliceTo44100Stereo(
        audioFile: File,
        srcStartSample: Long,
        destSlice: FloatArray,
        requestedFrames: Int,
        isCancelled: () -> Boolean,
    ): Int {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val srcEndSample = srcStartSample + requestedFrames.toLong()
        var outSampleIdx = 0L
        var srcFrameIdx = 0L
        var prevL = 0f
        var prevR = 0f

        try {
            extractor.setDataSource(audioFile.absolutePath)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return 0

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return 0
            var srcSampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
            var srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            var pcmEncoding = readPcmEncoding(format)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEOS = false
            var sawOutputEOS = false
            var emptyOutputLoops = 0

            while (!sawOutputEOS && outSampleIdx < srcEndSample) {
                if (isCancelled()) return 0

                if (!sawInputEOS) {
                    val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                sawInputEOS = true
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (sawInputEOS) {
                            emptyOutputLoops++
                            if (emptyOutputLoops >= MAX_EMPTY_OUTPUT_LOOPS) break
                        }
                    }

                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        emptyOutputLoops = 0
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        pcmEncoding = readPcmEncoding(outFmt)
                    }

                    outIdx >= 0 -> {
                        emptyOutputLoops = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)

                            val bytesPerSample = when (pcmEncoding) {
                                AudioFormat.ENCODING_PCM_FLOAT -> 4
                                AudioFormat.ENCODING_PCM_8BIT -> 1
                                else -> 2
                            }
                            val frameBytes = bytesPerSample * srcChannels
                            val frameCount = bufferInfo.size / frameBytes

                            for (f in 0 until frameCount) {
                                val curL = readNormalizedSample(outBuf, pcmEncoding)
                                val curR = if (srcChannels >= 2) {
                                    readNormalizedSample(outBuf, pcmEncoding)
                                } else {
                                    curL
                                }
                                for (extraCh in 2 until srcChannels) {
                                    skipSample(outBuf, bytesPerSample)
                                }

                                while (outSampleIdx < srcEndSample) {
                                    val srcPos =
                                        outSampleIdx.toDouble() * srcSampleRate.toDouble() / SAMPLE_RATE.toDouble()
                                    if (srcPos > srcFrameIdx.toDouble()) break

                                    val outL: Float
                                    val outR: Float
                                    if (srcFrameIdx == 0L) {
                                        outL = curL
                                        outR = curR
                                    } else {
                                        val frac = (srcPos - (srcFrameIdx - 1L).toDouble())
                                            .coerceIn(0.0, 1.0)
                                            .toFloat()
                                        outL = prevL + (curL - prevL) * frac
                                        outR = prevR + (curR - prevR) * frac
                                    }

                                    if (outSampleIdx >= srcStartSample) {
                                        val dstIdx = ((outSampleIdx - srcStartSample) * CHANNEL_COUNT).toInt()
                                        if (dstIdx >= 0 && dstIdx + 1 < destSlice.size) {
                                            destSlice[dstIdx] = outL
                                            destSlice[dstIdx + 1] = outR
                                        }
                                    }
                                    outSampleIdx++
                                }

                                prevL = curL
                                prevR = curR
                                srcFrameIdx++
                                if (outSampleIdx >= srcEndSample) break
                            }
                        }

                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEOS = true
                        }
                    }
                }
            }

            return (outSampleIdx - srcStartSample)
                .coerceIn(0L, requestedFrames.toLong())
                .toInt()
        } catch (e: Throwable) {
            Log.e(TAG, "Failed decoding audio clip ${audioFile.name}", e)
            return 0
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun readPcmEncoding(format: MediaFormat): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            return format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        }
        return AudioFormat.ENCODING_PCM_16BIT
    }

    private fun readNormalizedSample(buf: ByteBuffer, encoding: Int): Float = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT -> buf.float.let { if (it.isFinite()) it else 0f }
        AudioFormat.ENCODING_PCM_8BIT -> ((buf.get().toInt() and 0xFF) - 128) / 128f
        else -> buf.short.toFloat() / 32768f
    }

    private fun skipSample(buf: ByteBuffer, bytesPerSample: Int) {
        buf.position((buf.position() + bytesPerSample).coerceAtMost(buf.limit()))
    }

    /** 软限幅映射至 16-bit PCM: |x| <= 0.9 线性保真, 超出部分平滑饱和至 ±1.0 */
    private fun softClampToShort(sample: Float): Short {
        if (!sample.isFinite()) return 0
        val absVal = abs(sample)
        val limited = if (absVal <= 0.9f) {
            sample
        } else {
            val excess = (absVal - 0.9f) / 0.1f
            sign(sample) * (0.9f + 0.1f * tanh(excess.toDouble()).toFloat())
        }
        return (limited * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    private fun encodeAacAndMux(
        videoOnlyMp4: File,
        mixBuffer: FloatArray,
        totalSampleFrames: Int,
        outputMp4: File,
        isCancelled: () -> Boolean,
    ): Boolean {
        val videoExtractor = MediaExtractor()
        var aacCodec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var success = false

        try {
            videoExtractor.setDataSource(videoOnlyMp4.absolutePath)
            var srcVideoTrack = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val format = videoExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    srcVideoTrack = i
                    videoFormat = format
                    break
                }
            }
            if (srcVideoTrack < 0 || videoFormat == null) return false
            videoExtractor.selectTrack(srcVideoTrack)

            val aacFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                SAMPLE_RATE,
                CHANNEL_COUNT,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            aacCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aacCodec.configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aacCodec.start()

            outputMp4.parentFile?.mkdirs()
            if (outputMp4.exists()) outputMp4.delete()

            muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            }
            val muxerVideoTrack = muxer.addTrack(videoFormat)
            var muxerAudioTrack = -1
            var videoCopied = false

            val bufferInfo = MediaCodec.BufferInfo()
            var inputFrameCursor = 0
            var sawInputEOS = false
            var sawOutputEOS = false
            var emptyOutputLoops = 0
            var lastAudioPtsUs = -1L

            while (!sawOutputEOS) {
                if (isCancelled()) return false

                if (!sawInputEOS) {
                    val inIdx = aacCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = aacCodec.getInputBuffer(inIdx)
                        if (inBuf == null) {
                            aacCodec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                        } else if (inputFrameCursor >= totalSampleFrames) {
                            sawInputEOS = true
                            val eosPtsUs = (inputFrameCursor.toLong() * 1_000_000L) / SAMPLE_RATE.toLong()
                            aacCodec.queueInputBuffer(inIdx, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            inBuf.clear()
                            inBuf.order(ByteOrder.LITTLE_ENDIAN)
                            val maxFramesInBuf = (inBuf.capacity() / (CHANNEL_COUNT * 2)).coerceAtLeast(1)
                            val framesToWrite = minOf(maxFramesInBuf, totalSampleFrames - inputFrameCursor)
                            val ptsUs = (inputFrameCursor.toLong() * 1_000_000L) / SAMPLE_RATE.toLong()
                            val baseIdx = inputFrameCursor * CHANNEL_COUNT
                            val sampleCount = framesToWrite * CHANNEL_COUNT
                            for (i in 0 until sampleCount) {
                                inBuf.putShort(softClampToShort(mixBuffer[baseIdx + i]))
                            }
                            aacCodec.queueInputBuffer(inIdx, 0, framesToWrite * CHANNEL_COUNT * 2, ptsUs, 0)
                            inputFrameCursor += framesToWrite
                        }
                    }
                }

                val outIdx = aacCodec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (sawInputEOS) {
                            emptyOutputLoops++
                            if (emptyOutputLoops >= MAX_EMPTY_OUTPUT_LOOPS) break
                        }
                    }

                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        emptyOutputLoops = 0
                        if (!muxerStarted) {
                            muxerAudioTrack = muxer.addTrack(aacCodec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                            if (!videoCopied) {
                                if (!copyVideoTrack(videoExtractor, videoFormat, muxer, muxerVideoTrack, isCancelled)) {
                                    return false
                                }
                                videoCopied = true
                            }
                        }
                    }

                    outIdx >= 0 -> {
                        emptyOutputLoops = 0
                        val outBuf = aacCodec.getOutputBuffer(outIdx)
                        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (!isConfig && bufferInfo.size > 0 && outBuf != null && muxerStarted && muxerAudioTrack >= 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val rawPtsUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L)
                            val safePtsUs = if (lastAudioPtsUs >= 0L && rawPtsUs < lastAudioPtsUs) {
                                lastAudioPtsUs
                            } else {
                                rawPtsUs
                            }
                            lastAudioPtsUs = safePtsUs
                            bufferInfo.presentationTimeUs = safePtsUs
                            bufferInfo.flags = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                            muxer.writeSampleData(muxerAudioTrack, outBuf, bufferInfo)
                        }
                        aacCodec.releaseOutputBuffer(outIdx, false)
                        if (isEos) sawOutputEOS = true
                    }
                }
            }

            if (muxerStarted && videoCopied && !isCancelled()) {
                muxer.stop()
                muxerStarted = false
                success = outputMp4.exists() && outputMp4.length() > 0L
            }
            return success
        } catch (e: Throwable) {
            Log.e(TAG, "AAC encode & MP4 mux failed", e)
            return false
        } finally {
            runCatching { aacCodec?.stop() }
            runCatching { aacCodec?.release() }
            runCatching { videoExtractor.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            if (!success) {
                runCatching { outputMp4.delete() }
            }
        }
    }

    private fun copyVideoTrack(
        videoExtractor: MediaExtractor,
        videoFormat: MediaFormat,
        muxer: MediaMuxer,
        muxerVideoTrack: Int,
        isCancelled: () -> Boolean,
    ): Boolean {
        var capacity = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(256 * 1024, MAX_VIDEO_SAMPLE_BYTES)
        } else {
            1024 * 1024
        }
        var sampleBuf = ByteBuffer.allocateDirect(capacity)
        val info = MediaCodec.BufferInfo()
        var lastVideoPtsUs = -1L

        while (true) {
            if (isCancelled()) return false
            sampleBuf.clear()
            val sampleSize = try {
                videoExtractor.readSampleData(sampleBuf, 0)
            } catch (e: IllegalArgumentException) {
                if (capacity >= MAX_VIDEO_SAMPLE_BYTES) throw e
                capacity = (capacity * 2).coerceAtMost(MAX_VIDEO_SAMPLE_BYTES)
                sampleBuf = ByteBuffer.allocateDirect(capacity)
                videoExtractor.readSampleData(sampleBuf, 0)
            }
            if (sampleSize < 0) break

            val rawPtsUs = videoExtractor.sampleTime.coerceAtLeast(0L)
            val safePtsUs = if (lastVideoPtsUs >= 0L && rawPtsUs < lastVideoPtsUs) lastVideoPtsUs else rawPtsUs
            lastVideoPtsUs = safePtsUs

            val extractorFlags = videoExtractor.sampleFlags
            var muxFlags = 0
            if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                muxFlags = muxFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
            }

            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = safePtsUs
            info.flags = muxFlags

            sampleBuf.position(0)
            sampleBuf.limit(sampleSize)
            muxer.writeSampleData(muxerVideoTrack, sampleBuf, info)
            if (!videoExtractor.advance()) break
        }
        return true
    }
}
