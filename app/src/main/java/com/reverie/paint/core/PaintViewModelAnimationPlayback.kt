/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.AudioClip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal fun PaintViewModel.animationPlay() {
    if (anim.isPlaying) return
    val start = playbackStartFrame()
    val end = playbackEndFrame()
    if (start >= end) {
        showActionToast(R.string.toast_single_frame, R.drawable.ic_repeat_none)
        return
    }
    AudioWaveformExtractor.stopScrub()
    anim.playbackDirection = 1
    // 若当前播放头在已有帧块范围外或正好在末尾, 从起点开始播放
    val initialFrame =
        if (anim.currentTime >= end || anim.currentTime < start) {
            anim.currentTime = start
            animationSeek(start)
            start
        } else {
            anim.currentTime
        }
    anim.isPlaying = true
    anim.playGen++
    val gen = anim.playGen
    startAnimAudio(initialFrame)
    renderHandler?.post {
        // 播放时不显示洋葱皮: 与引擎同线程串行下发, 保证第一帧渲染前生效;
        // 暂停/停止经 animationPause 投递还原。
        ReverieCoreBridge.setOnionSkinSuppressed(true)
        // 播放期间画布看整图 displayBitmap (帧缓存也按整图存), 瓦片网格整体让位。
        clearDisplayTileGrid()
        val intervalNanos = 1_000_000_000L / anim.framerate.coerceIn(1, 240)
        val firstDeadlineNanos = System.nanoTime() + intervalNanos
        renderHandler?.postDelayed(
            { animationStep(gen, firstDeadlineNanos) },
            intervalNanos / 1_000_000L,
        )
    }
}

/** 暂停播放 (自增代际令牌使挂起的步进失效) */
internal fun PaintViewModel.animationPause() {
    if (!anim.isPlaying) return
    anim.isPlaying = false
    anim.playGen++
    stopAnimAudio()
    // 恢复洋葱皮并重新渲染当前静止帧, 然后释放 RAM 缓存
    renderHandler?.post {
        ReverieCoreBridge.setOnionSkinSuppressed(false)
        doRender()
        for ((_, bmp) in anim.playbackRamCache) {
            if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
        anim.playbackRamCache.clear()
    }
}

/**
 * 离开绘画页时停止动画播放 (循环步进链 + 导入音频的播放器)。
 *
 * [animationStep] 是挂在 reverie-render 线程上的自续定时链, 默认循环播放;
 * 页面退出不停止的话, 用户停留在主页/回放页时仍会按帧率持续做全量投影渲染,
 * 并让导入音频的 MediaPlayer 一直循环播放 —— 系统会把这种"持续出帧 + 常驻
 * 媒体会话"判为应用在静音播放视频, 直接表现为回放播完后耗电仍居高不下
 * (动画帧还会覆盖回放画布)。幂等, 可安全重复调用。
 */
internal fun PaintViewModel.stopAnimationPlaybackForPageExit() {
    if (anim.isPlaying) animationPause()
    stopAnimAudio()
    AudioWaveformExtractor.stopScrub()
}

/** 清理循环播放帧 RAM 缓存 (释放位图堆内存) */
internal fun PaintViewModel.clearPlaybackRamCache() {
    val bmpsToRecycle: List<Bitmap>
    synchronized(anim.playbackRamCache) {
        if (anim.playbackRamCache.isEmpty()) return
        bmpsToRecycle = anim.playbackRamCache.values.toList()
        anim.playbackRamCache.clear()
    }
    renderHandler?.post {
        displayBitmap = frontBuffer
        for (bmp in bmpsToRecycle) {
            if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }
}

/**
 * 彻底重置动画状态镜像与运行时资源 (新建画布、加载非动画工程或退出到画廊时调用)。
 * 保证静态画布 100% 不继承任何动画状态与时间轴展开标记。
 */
internal fun PaintViewModel.resetAnimationState() {
    stopAnimationPlaybackForPageExit()
    clearPlaybackRamCache()
    anim.reset()
}

// ============================================================
// 动画音频: 导入的资源在播放时按片段范围/裁剪偏移/音量同步播放, 暂停/停止即停
// ============================================================

private fun PaintViewModel.cancelScheduledAudioRunnables() {
    for (runnable in anim.scheduledAudioRunnables) {
        mainHandler.removeCallbacks(runnable)
    }
    anim.scheduledAudioRunnables.clear()
}

/** 按各音频条的时间位置播放。引擎资源只在渲染线程读取, 文件写入放 IO 线程。 */
private fun PaintViewModel.startAnimAudio(startFrame: Int = anim.currentTime) {
    resyncAnimAudioForFrame(startFrame, anim.playGen)
}

/** 在给定帧号处重新同步全部未静音音轨 (用于首次起播、循环回绕与往返切回正向)。 */
internal fun PaintViewModel.resyncAnimAudioForFrame(frame: Int, generation: Int) {
    stopAnimAudio()
    if (!anim.isPlaying || generation != anim.playGen) return
    val activeClips = anim.audioClips.filter { !it.muted && it.volume > 0f }
    if (activeClips.isEmpty()) return

    val syncGen = anim.audioSyncGen
    val fps = anim.framerate.coerceIn(1, 240)
    val cachedPairs = activeClips.mapNotNull { clip ->
        val file = anim.cachedAudioFiles[clip.name]
        if (file != null && file.exists() && file.length() > 0L) clip to file else null
    }
    if (cachedPairs.size == activeClips.size) {
        launchAnimAudioPlayers(cachedPairs, frame, generation, syncGen, fps)
        return
    }

    val payloads = mutableListOf<Pair<AudioClip, ByteArray>>()
    // ReverieCoreBridge 只在引擎渲染线程调用, 不能从 UI 线程读取资源。
    renderHandler?.post {
        for (clip in activeClips) {
            val bytes = runCatching { ReverieCoreBridge.revAssetBytes(clip.name) }
                .getOrNull()?.takeIf { it.isNotEmpty() } ?: continue
            payloads += clip to bytes
        }
        viewModelScope.launch(Dispatchers.IO) {
            val dir = java.io.File(appContext.cacheDir, "anim_audio").apply { mkdirs() }
            val files = payloads.mapNotNull { (clip, bytes) ->
                runCatching {
                    clip to java.io.File(dir, clip.name.replace('/', '_')).apply { writeBytes(bytes) }
                }.getOrNull()
            }
            mainHandler.post {
                if (!anim.isPlaying || generation != anim.playGen || syncGen != anim.audioSyncGen) return@post
                if (files.isNotEmpty()) {
                    val updated = HashMap<String, java.io.File>(anim.cachedAudioFiles)
                    for ((clip, file) in files) {
                        updated[clip.name] = file
                    }
                    anim.cachedAudioFiles = updated
                }
                launchAnimAudioPlayers(files, anim.currentTime, generation, syncGen, fps)
            }
        }
    }
}

private fun PaintViewModel.launchAnimAudioPlayers(
    files: List<Pair<AudioClip, java.io.File>>,
    startFrame: Int,
    generation: Int,
    syncGen: Int,
    fps: Int,
) {
    if (!anim.isPlaying || generation != anim.playGen || syncGen != anim.audioSyncGen) return
    if (anim.playbackMode == AnimationPlaybackMode.PING_PONG && anim.playbackDirection < 0) return

    for ((clip, file) in files) {
        if (clip.muted || clip.volume <= 0f) continue
        if (startFrame >= clip.startFrame + clip.durationFrames) continue
        runCatching {
            val player = android.media.MediaPlayer()
            player.setDataSource(file.absolutePath)
            player.isLooping = false
            val initialVol = clip.volume.coerceIn(0f, 1f)
            player.setVolume(initialVol, initialVol)
            animAudioPlayers.add(player)
            anim.activeAudioPlayerNames[player] = clip.name
            player.setOnPreparedListener { prepared ->
                if (!anim.isPlaying || generation != anim.playGen || syncGen != anim.audioSyncGen ||
                    !animAudioPlayers.contains(prepared)
                ) {
                    animAudioPlayers.remove(prepared)
                    anim.activeAudioPlayerNames.remove(prepared)
                    runCatching { prepared.release() }
                    return@setOnPreparedListener
                }
                if (anim.playbackMode == AnimationPlaybackMode.PING_PONG && anim.playbackDirection < 0) {
                    return@setOnPreparedListener
                }
                val liveClip = anim.audioClips.firstOrNull { it.name == clip.name } ?: clip
                if (liveClip.muted || liveClip.volume <= 0f) {
                    animAudioPlayers.remove(prepared)
                    anim.activeAudioPlayerNames.remove(prepared)
                    runCatching { prepared.release() }
                    return@setOnPreparedListener
                }
                val liveVol = liveClip.volume.coerceIn(0f, 1f)
                prepared.setVolume(liveVol, liveVol)

                val currentFrame = anim.currentTime
                val clipEndFrame = liveClip.startFrame + liveClip.durationFrames
                if (currentFrame >= clipEndFrame) {
                    animAudioPlayers.remove(prepared)
                    anim.activeAudioPlayerNames.remove(prepared)
                    runCatching { prepared.release() }
                    return@setOnPreparedListener
                }

                val scheduleStop: (Long) -> Unit = { playDurationMs ->
                    val stopRunnable = Runnable {
                        if (syncGen == anim.audioSyncGen && animAudioPlayers.contains(prepared)) {
                            runCatching { if (prepared.isPlaying) prepared.pause() }
                        }
                    }
                    anim.scheduledAudioRunnables.add(stopRunnable)
                    mainHandler.postDelayed(stopRunnable, playDurationMs.coerceAtLeast(1L))
                }

                if (currentFrame >= liveClip.startFrame) {
                    val offsetFrames = (currentFrame - liveClip.startFrame + liveClip.trimOffsetFrames).coerceAtLeast(0)
                    val offsetMs = offsetFrames * 1000L / fps
                    val remainingMs = (clipEndFrame - currentFrame) * 1000L / fps
                    prepared.seekTo(offsetMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    prepared.start()
                    scheduleStop(remainingMs)
                } else {
                    val delayMs = (liveClip.startFrame - currentFrame) * 1000L / fps
                    val trimOffsetMs = liveClip.trimOffsetFrames.coerceAtLeast(0) * 1000L / fps
                    val playDurationMs = liveClip.durationFrames.coerceAtLeast(1) * 1000L / fps
                    val startRunnable = Runnable {
                        if (anim.isPlaying && generation == anim.playGen && syncGen == anim.audioSyncGen &&
                            animAudioPlayers.contains(prepared) &&
                            !(anim.playbackMode == AnimationPlaybackMode.PING_PONG && anim.playbackDirection < 0)
                        ) {
                            runCatching {
                                if (trimOffsetMs > 0L) {
                                    prepared.seekTo(trimOffsetMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                                }
                                prepared.start()
                                scheduleStop(playDurationMs)
                            }
                        }
                    }
                    anim.scheduledAudioRunnables.add(startRunnable)
                    mainHandler.postDelayed(startRunnable, delayMs)
                }
            }
            player.setOnErrorListener { failed, _, _ ->
                animAudioPlayers.remove(failed)
                anim.activeAudioPlayerNames.remove(failed)
                runCatching { failed.release() }
                true
            }
            player.prepareAsync()
        }
    }
}

/** 往返反向播放时暂停当前活跃音频播放器并撤销待触发回调。 */
private fun PaintViewModel.pauseAnimAudioPlayers() {
    anim.audioSyncGen++
    cancelScheduledAudioRunnables()
    for (mp in animAudioPlayers) {
        runCatching { if (mp.isPlaying) mp.pause() }
    }
}

/** 播放期间实时同步单条音轨的静音或音量变更。 */
internal fun PaintViewModel.updateLiveAudioPlayerState(name: String) {
    if (!anim.isPlaying) return
    val clip = anim.audioClips.firstOrNull { it.name == name }
    val matching = animAudioPlayers.filter { anim.activeAudioPlayerNames[it] == name }
    if (clip == null || clip.muted || clip.volume <= 0f) {
        for (mp in matching) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
            animAudioPlayers.remove(mp)
            anim.activeAudioPlayerNames.remove(mp)
        }
    } else if (matching.isNotEmpty()) {
        val vol = clip.volume.coerceIn(0f, 1f)
        for (mp in matching) {
            runCatching { mp.setVolume(vol, vol) }
        }
    } else if (!(anim.playbackMode == AnimationPlaybackMode.PING_PONG && anim.playbackDirection < 0)) {
        resyncAnimAudioForFrame(anim.currentTime, anim.playGen)
    }
}

/** 停止动画音频播放并释放播放器 */
private fun PaintViewModel.stopAnimAudio() {
    anim.audioSyncGen++
    cancelScheduledAudioRunnables()
    for (mp in animAudioPlayers) {
        runCatching { if (mp.isPlaying) mp.stop() }
        runCatching { mp.release() }
    }
    animAudioPlayers.clear()
    anim.activeAudioPlayerNames.clear()
}

internal fun PaintViewModel.animationTogglePlay() {
    if (anim.isPlaying) animationPause() else animationPlay()
}

/** 设置播放模式 (循环 / 往返 / 单次) */
internal fun PaintViewModel.animationSetPlaybackMode(mode: AnimationPlaybackMode) {
    val prevDirection = anim.playbackDirection
    anim.playbackMode = mode
    if (mode != AnimationPlaybackMode.PING_PONG) {
        anim.playbackDirection = 1
        if (anim.isPlaying && prevDirection < 0) {
            resyncAnimAudioForFrame(anim.currentTime, anim.playGen)
        }
    }
}

/** 循环切换播放模式: 循环 -> 往返 -> 单次 -> 循环 */
internal fun PaintViewModel.animationCyclePlaybackMode() {
    val next = when (anim.playbackMode) {
        AnimationPlaybackMode.LOOP -> AnimationPlaybackMode.PING_PONG
        AnimationPlaybackMode.PING_PONG -> AnimationPlaybackMode.ONCE
        AnimationPlaybackMode.ONCE -> AnimationPlaybackMode.LOOP
    }
    animationSetPlaybackMode(next)
    val (strRes, iconRes) = when (next) {
        AnimationPlaybackMode.LOOP -> R.string.anim_loop to R.drawable.ic_repeat_loop
        AnimationPlaybackMode.PING_PONG -> R.string.anim_ping_pong to R.drawable.ic_repeat_mirror
        AnimationPlaybackMode.ONCE -> R.string.anim_single_play to R.drawable.ic_repeat_none
    }
    showActionToast(strRes, iconRes)
}

/** 切换播放模式 (兼容旧入口, 委托给三态模式循环切换) */
internal fun PaintViewModel.animationToggleLoop() {
    animationCyclePlaybackMode()
}

/** 播放时跳回起点并停止 */
internal fun PaintViewModel.animationStop() {
    animationPause()
    animationSeek(playbackStartFrame())
}

// ============================================================
// 播放驱动: 步进逻辑与代际令牌机制
// ============================================================

/**
 * 实际用于播放的起始帧号: 优先用范围勾选时的起点, 否则自动取时间轴已有关键帧起点。
 */
internal fun PaintViewModel.playbackStartFrame(): Int {
    if (anim.hasCustomPlaybackRange && anim.playbackEnd >= anim.playbackStart) return anim.playbackStart
    return AnimationPlaybackModel.computeAutoPlaybackRange(
        anim.keyframeCache,
        anim.lastFrameHold,
        anim.length,
    ).first
}

/**
 * 实际用于播放的结束帧号 (闭区间端点):
 * 优先用范围勾选时的终点; 若未设置, 取各轨道关键帧终点 (含末帧 hold)。
 */
internal fun PaintViewModel.playbackEndFrame(): Int {
    if (anim.hasCustomPlaybackRange && anim.playbackEnd >= anim.playbackStart) return anim.playbackEnd
    return AnimationPlaybackModel.computeAutoPlaybackRange(
        anim.keyframeCache,
        anim.lastFrameHold,
        anim.length,
    ).last
}

/** 单步播放。运行在 reverie-render 线程上 (由 animationPlay 投递)。 */
private fun PaintViewModel.animationStep(gen: Int, targetDeadlineNanos: Long) {
    if (gen != anim.playGen || !anim.isPlaying) return
    // 兜底: 步进链只能在绘画页运行。离开绘画页的路径都会显式停播, 这里再挡
    // 一次, 保证页面外的异常路径也不会残留按帧率渲染的"静音视频"式活动。
    if (currentPage != Page.PAINTING) {
        mainHandler.post { animationPause() }
        return
    }

    val start = playbackStartFrame()
    val end = playbackEndFrame()
    val cur = anim.currentTime
    val prevDirection = anim.playbackDirection
    val step = AnimationPlaybackModel.stepPlaybackFrame(
        current = cur,
        start = start,
        end = end,
        mode = anim.playbackMode,
        direction = prevDirection,
    )
    anim.playbackDirection = step.nextDirection
    if (step.shouldStop) {
        mainHandler.post { animationPause() }
        return
    }
    val next = step.nextFrame

    if (anim.playbackMode == AnimationPlaybackMode.PING_PONG && step.nextDirection < 0 && prevDirection >= 0) {
        mainHandler.post {
            if (anim.isPlaying && gen == anim.playGen) {
                pauseAnimAudioPlayers()
            }
        }
    } else if (step.wrapped) {
        mainHandler.post {
            if (anim.isPlaying && gen == anim.playGen) {
                resyncAnimAudioForFrame(next, gen)
            }
        }
    }

    ReverieCoreBridge.setAnimationCurrentTime(next, false)
    anim.currentTime = next

    val cachedBmp = anim.playbackRamCache[next]
    if (cachedBmp != null && !cachedBmp.isRecycled && cachedBmp.width == renderW && cachedBmp.height == renderH) {
        displayBitmap = cachedBmp
        val tv = com.reverie.paint.ui.painting.canvas.CanvasTouchView.activeTouchView
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN) {
            tv?.postInvalidateOnAnimation()
        } else {
            tv?.postInvalidate()
        }
    } else {
        doRender()
        // 覆盖同一帧号的旧缓存 (尺寸可能已变), 但不能回收正在显示的那张
        val stale = anim.playbackRamCache[next]
        if (stale != null && stale !== displayBitmap && !stale.isRecycled) {
            stale.recycle()
        }
        val front = frontBuffer
        if (front != null && !front.isRecycled) {
            val copy = front.copy(Bitmap.Config.ARGB_8888, false)
            if (copy != null) {
                anim.playbackRamCache[next] = copy
                // 按字节预算 (堆的 1/16, 上限 256MB) + 最远优先淘汰。原先写死
                // "最多 120 帧": 4096 画幅下单帧 64MB, 120 帧就是 7.7GB, 必然
                // 触顶甚至 OOM —— 大画幅播放发热/卡顿的元凶之一。
                trimPlaybackRamCache(next)
            }
        }
    }

    if (anim.playbackMode == AnimationPlaybackMode.ONCE && next >= end) {
        // 单次播放到达终点: 渲染完此最后一帧后停在最后一帧并暂停
        mainHandler.post { animationPause() }
        return
    }

    // 按纳秒绝对截止时间步进 (如 24fps = 41.67ms), 消除 1000/fps 整数截断与
    // Handler 唤醒抖动的累积漂移; 若首轮重帧超时则从当前时刻重新锚定, 避免突发连跳帧。
    val intervalNanos = 1_000_000_000L / anim.framerate.coerceIn(1, 240)
    val nowNanos = System.nanoTime()
    val nextDeadlineNanos = (targetDeadlineNanos + intervalNanos).coerceAtLeast(nowNanos)
    val delayMs = (nextDeadlineNanos - nowNanos) / 1_000_000L
    renderHandler?.postDelayed({ animationStep(gen, nextDeadlineNanos) }, delayMs)
}

// ============================================================
// 辅助
// ============================================================

/**
 * runCore 的 after 回调里用的同步入口。
 *
 * after 运行在主线程, 不能读引擎 (铁律 2), 所以这里只做状态收尾;
 * 真正的引擎读取由紧接着的下一次 runCore 完成。实践中的做法是:
 * 变更类操作统一用 after = { syncAnimationFromNativeAfter() },
 * 该函数把同步动作重新投回渲染线程。
 */
