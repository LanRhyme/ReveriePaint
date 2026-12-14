/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.reverie.paint.R
import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AnimationCelPlan
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.AnimationLayerOps
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.AudioClip
import com.reverie.paint.model.TimelineViewMode

/** 新建动画画布的默认帧率。 */
internal const val DEFAULT_ANIMATION_FPS = 12

/** 透光台对位目标帧 (前帧 / 后帧) */
enum class ShiftTraceTarget {
    PREV, NEXT
}

/** 透光台手势作用目标 (对齐参考帧 / 缩放平移画布视口) */
enum class ShiftTraceGestureMode {
    ALIGN_FRAME, MOVE_CANVAS
}

/** 洋葱皮衰减模式 (线性 / 平滑 / 恒定) */
enum class OnionDecayMode {
    LINEAR, SMOOTH, CONSTANT
}

/** 透光台单个参考帧的相对变换 */
data class ShiftTransform(
    val translation: Offset = Offset.Zero,
    val rotation: Float = 0f,
    val scale: Float = 1f,
)

/**
 * 动画 (帧 / 轨道 / 时间轴) 的 UI 状态镜像。
 *
 * 引擎侧真身在 Krita: 每条轨道 = 一个图层, 帧数据由该图层的
 * KisRasterKeyframeChannel 持有 (每个关键帧一份 KisPaintDevice, 共享瓦片)。
 * 这里只镜像 UI 需要读取的元信息, **不复制任何像素数据** (AGENTS.md §4 铁律 1)。
 *
 * 线程约束: 凡是要读引擎的同步动作 (syncAnimationFromNative) 必须在
 * reverie-render 线程执行, 即只能写在 runCore 的 op 块内。
 */
internal class AnimationState {
    /** 当前文档是否为动画文档 (任一轨道已启用动画) */
    var enabled by mutableStateOf(false)

    /** 时间轴面板是否展开 */
    var panelOpen by mutableStateOf(false)

    /** 当前帧号 (与引擎 currentTime 同步) */
    var currentTime by mutableIntStateOf(0)

    /** 内容总帧数 (末关键帧帧号 + 1) */
    var length by mutableIntStateOf(1)

    /** 帧率 */
    var framerate by mutableIntStateOf(DEFAULT_ANIMATION_FPS)

    /** 播放范围 (闭区间) */
    var playbackStart by mutableIntStateOf(0)

    var playbackEnd by mutableIntStateOf(0)

    /** 是否正在播放 */
    var isPlaying by mutableStateOf(false)

    /** 播放模式 (循环 / 往返 / 单次) */
    var playbackMode by mutableStateOf(AnimationPlaybackMode.LOOP)

    /** 兼容属性: true 表示非单次播放 */
    var loopPlayback: Boolean
        get() = playbackMode != AnimationPlaybackMode.ONCE
        set(v) {
            playbackMode = if (v) AnimationPlaybackMode.LOOP else AnimationPlaybackMode.ONCE
        }

    /** 往返播放方向 (+1 = 正向, -1 = 反向) */
    var playbackDirection: Int = 1

    /** 时间轴面板视图模式 (最小条 / 翻页本 / 多轨时间轴) */
    var timelineViewMode by mutableStateOf(TimelineViewMode.TIMELINE)

    /** 是否手动设置了自定义播放范围 (若为 false, 播放起止范围自动取时间轴已有关键帧范围) */
    var hasCustomPlaybackRange by mutableStateOf(false)

    /**
     * 时间轴上的选中轨道 (图层索引)。-1 表示跟随当前图层。
     * 动画里"轨道"就是图层, 不引入第二套层级。
     */
    var selectedTrack by mutableIntStateOf(-1)

    /** 时间轴上多选的帧号 */
    var selectedFrames by mutableStateOf<Set<Int>>(emptySet())

    /** 是否开启多选模式 */
    var isMultiSelectMode by mutableStateOf(false)

    /**
     * 时间轴视图: 每帧像素宽 (缩放)。
     * 默认 160px (即 UI 侧的最小帧宽): 帧格要容纳缩略图, 太小不可辨。
     * UI 侧限幅 160..400 (见 AnimationTimelinePanel)。
     */
    var frameWidthPx by mutableFloatStateOf(160f)

    var scrollPx by mutableFloatStateOf(0f)

    /**
     * 时间轴视图: 每轨道行高 (像素)。
     * 注: 轨道区的**实际**行高由帧宽与画布比例反推并限幅 (见 AnimationTimelinePanel),
     * 本值只作为"轨高"滑杆的持久化镜像与折叠区显示值, 不参与布局计算,
     * 以保证帧块恒为画布比例。
     */
    var trackHeightPx by mutableFloatStateOf(48f)

    /** 帧块内是否绘制缩略图 (对标参考插件的"预览缩略图开关") */
    var showThumbnails by mutableStateOf(true)

    /**
     * 工具栏"更多"折叠区是否展开 (帧宽 / 轨高 / 播放速度 / 掉帧)。
     * 默认收起, 让轨道区拿到更多纵向空间。
     */
    var toolbarExpanded by mutableStateOf(false)

    /** 时间轴轨道区的可见宽度 (px), UI 侧测量后写入, 供缩略图按需渲染用 */
    var viewportWidthPx by mutableFloatStateOf(0f)

    /** 播放速度倍率 (0.25x ~ 4.0x) */
    var playbackSpeed by mutableFloatStateOf(1f)

    /** 播放时掉帧 (只画关键帧位置, 跳过中间帧) */
    var dropFrames by mutableStateOf(false)

    /**
     * 帧缩略图: (图层索引, 帧号) -> 已渲染的 Bitmap。
     * 引擎侧按同样的 (图层, 帧号) 做二级缓存, 这里只持有已拷出的位图,
     * 由 thumbGen 变化整体失效。
     */
    var frameThumbs by mutableStateOf<Map<Long, Bitmap>>(emptyMap())

    /**
     * [frameThumbs] 对应的 ImageBitmap 包装缓存。
     *
     * 为什么需要: `Bitmap.asImageBitmap()` **每次调用都新建一个
     * AndroidImageBitmap 包装对象**。时间轴的绘制循环里每个帧槽都要 drawImage,
     * 手势期间每帧重画 —— 于是每秒产生成百上千个短命对象, 直接喂给 GC。
     * 这里按位图实例做一次包装并复用 (位图本身由 [frameThumbs] 持有,
     * 同一代的位图实例不变, 所以包装可以安全重用)。
     */
    var frameThumbImages by mutableStateOf<Map<Long, ImageBitmap>>(emptyMap())

    /** [frameThumbImages] 里每个包装对应的位图实例, 用于判断能否复用包装 */
    var frameThumbBitmapsForImages by mutableStateOf<Map<Long, Bitmap>>(emptyMap())

    /**
     * 帧缩略图代际 (来自引擎 keyframeThumbGen), 变化即整体重取
     */
    var thumbGen by mutableLongStateOf(0L)

    /**
     * animationAddKeyframe 的一次性落点 (-1 = 未新增)。
     *
     * 渲染线程写、主线程读; 用 @Volatile 保证可见性, 且刻意不做成 Compose state
     * (它只在一次调用的首尾被读写, 不应触发重组)。
     */
    @Volatile
    var pendingAddedFrame: Int = -1

    var deleteTrackRequest by mutableStateOf<TimelineDeleteRequest?>(null)

    /** 引擎真身汇报的空白关键帧集合: frameThumbKey(layerIndex, time) */
    var emptyKeyframes by mutableStateOf<Set<Long>>(emptySet())

    /** 每轨道独立洋葱皮覆盖模式: layerIndex -> mode (1=Pinned ON, -1=Pinned OFF, 缺省/0=Auto) */
    var layerOnionModes by mutableStateOf<Map<Int, Int>>(emptyMap())

    /**
     * 缩略图刷新触发器。笔画落笔 / 图层内容变化时自增 (而 revision 只在
     * 关键帧结构变化时自增), 让时间轴知道该重画帧块里的画面。
     */
    var thumbRevision by mutableIntStateOf(0)

    /** 正在拖动中的帧块 (图层索引, 起始帧号), 用于绘制拖拽高亮 */
    var draggingKeyframe by mutableStateOf<Pair<Int, Int>?>(null)

    /** 用户作画偏好，默认沿用落笔自动建帧；切换文档时不重置。 */
    var manualKeyframes by mutableStateOf(false)

    /** 时间轴左侧轨道头/图层列表宽度 (dp), 允许水平拖拽调整. 0f 表示跟随默认值 (横屏 104dp / 竖屏 64dp) */
    var trackHeaderWidthDp by mutableFloatStateOf(0f)

    /** 洋葱皮开关与前后帧数 */
    var onionSkin by mutableStateOf(false)

    var onionPrev by mutableIntStateOf(1)

    var onionNext by mutableIntStateOf(1)

    /** 最近帧不透明度上限 (0~255), 再远的帧线性衰减 */
    var onionOpacity by mutableIntStateOf(160)

    /** 着色强度 (0~100), 0 = 不着色 */
    var onionTint by mutableIntStateOf(30)

    /**
     * 过去帧 / 未来帧的着色色板 (ARGB)。用颜色区分时间方向, 这是动画作画的
     * 核心信息 —— 单色洋葱皮分不清"哪边是之前画的"。
     * 默认沿用 Krita 桌面习惯: 红=过去, 绿=未来。
     */
    var onionColorBackward by mutableStateOf(0xFFE0555A.toInt())

    var onionColorForward by mutableStateOf(0xFF4E9E6A.toInt())

    /** 洋葱皮是否开启“仅关键帧”模式 (跳过一拍多重复帧) */
    var onionKeyframesOnly by mutableStateOf(false)

    /** 洋葱皮衰减曲线模式 (线性 / 平滑 / 恒定) */
    var onionDecayMode by mutableStateOf(OnionDecayMode.LINEAR)

    /** 透光台对位 (Shift & Trace) 是否激活 */
    var shiftTraceActive by mutableStateOf(false)

    /** 透光台当前正在调整的参考帧 (前帧 / 后帧) */
    var shiftTraceTarget by mutableStateOf(ShiftTraceTarget.PREV)

    /** 透光台两指手势作用目标 (对齐参考帧 / 缩放平移画布视口) */
    var shiftTraceGestureMode by mutableStateOf(ShiftTraceGestureMode.ALIGN_FRAME)

    /** 前一参考帧的相对偏移与旋转 */
    var shiftTracePrevTransform by mutableStateOf(ShiftTransform())

    /** 后一参考帧的相对偏移与旋转 */
    var shiftTraceNextTransform by mutableStateOf(ShiftTransform())

    /** 前一参考帧的高清位图 (用于 Overlay 硬件加速渲染) */
    var shiftTracePrevBitmap by mutableStateOf<Bitmap?>(null)

    /** 后一参考帧的高清位图 (用于 Overlay 硬件加速渲染) */
    var shiftTraceNextBitmap by mutableStateOf<Bitmap?>(null)

    internal val storyboard = StoryboardState()

    /** 导入的音频资源名列表 (随 .revp assets 持久化, 播放动画时同步播放) */
    var audioAssets by mutableStateOf<List<String>>(emptyList())

    /** 音频片段位置 (起始帧/时长), 与 [audioAssets] 按名字对齐 */
    var audioClips by mutableStateOf<List<AudioClip>>(emptyList())

    /**
     * 本次会话里已被 [clearInheritedRevAssets] 清空、但键名仍留在引擎资源表中的资源。
     *
     * 引擎的 `m_revAssets` 是进程级单例, 置空字节后键名不会消失; 这些名字必须从音频
     * 列表里滤掉, 否则换文档后会显示上一份工程的音频。保存重开后空条目会被跳过。
     */
    var hiddenAssets by mutableStateOf<Set<String>>(emptySet())

    /** 轨道关键帧缓存: 图层索引 -> 升序帧号列表。
     * 仅用于时间轴绘制加速 (避免每帧逐轨道跨 JNI 查询), 引擎始终是真身。
     */
    var keyframeCache by mutableStateOf<Map<Int, List<Int>>>(emptyMap())

    /** 轨道各层末帧保持时长 (Hold Duration), 未记录时默认为 1 帧 */
    var lastFrameHold by mutableStateOf<Map<Int, Int>>(emptyMap())

    /** 关键帧色标映射: (图层, 帧号) -> 标签 (0=无, 1=原画/Key-橙红, 2=中割/Breakdown-群青, 3=草稿/Guide-青绿) */
    var keyframeTags by mutableStateOf<Map<Long, Int>>(emptyMap())

    /**
     * 动画背景层 id ([AnimationLayerOps.NO_LAYER] = 无)。
     *
     * 存 id 不存下标: id 是 KisNode 指针 (ReverieCore.h:83-88), 同一次运行内稳定,
     * 图层增删或重排后靠它反查当前下标; 下标自己会漂。
     * 存盘写的是解析出来的**下标**, 见 [AnimationLayerOps.encodeMarkerIndex]。
     */
    var backgroundLayerId by mutableLongStateOf(AnimationLayerOps.NO_LAYER)

    /** 动画前景层 id (同上)。 */
    var foregroundLayerId by mutableLongStateOf(AnimationLayerOps.NO_LAYER)

    /**
     * 上次写进文档的标记下标。
     *
     * 只用来避免每次引擎同步都往 .revp 资源表里重复写一遍 (下标没变就不写)。
     * 纯记账值, UI 不读, 所以不是 Compose 状态。
     */
    internal var backgroundMarkerIndex: Int = -1
    internal var foregroundMarkerIndex: Int = -1

    /**
     * 背景层 / 前景层的**当前下标** (-1 = 无), 由引擎同步时解析后写入。
     *
     * 真身是 [backgroundLayerId] / [foregroundLayerId], 这里只是给 UI 用的镜像:
     * 时间轴要按行判断该画成"贯穿条"还是"帧格", 而 UI 线程不能查引擎 (铁律 2),
     * 所以下标必须在渲染线程解析好再交出来。
     */
    var backgroundLayerIndex by mutableIntStateOf(-1)
    var foregroundLayerIndex by mutableIntStateOf(-1)

    /**
     * 这份文档的动画标记是否已经探测过一遍。
     *
     * 引擎同步是每次帧操作后都要跑的, 而标记校验要读图层 id (每层一次 JNI)。
     * 没有任何标记、又已经探测过文档时, 整个校验必须能直接返回 ——
     * **没用到这个功能的人不该为它付任何开销**。重新打开工程时 [reset] 会清零。
     */
    internal var markerProbeDone: Boolean = false

    /** 临时透光状态 (长按洋葱皮图标触发) */
    var isTemporaryOnionSkin by mutableStateOf(false)

    /** 临时翻帧比对状态 (长按上一帧临时预览前一帧) */
    var isFlipPeeking by mutableStateOf(false)
    var flipOriginalTime by mutableIntStateOf(-1)

    /** 播放帧缓存 (RAM Playback Cache: 循环播放 JIT 缓存) */
    val playbackRamCache = HashMap<Int, Bitmap>()

    /** 播放代理帧尺寸 (长边 ≤ PROXY_LONG_EDGE); 播放开始时按文档尺寸计算 */
    var playbackProxyW = 0
    var playbackProxyH = 0

    /** 代理缓存对应的内容修订号; 与 [revision] 不一致时整体作废 (渲染线程读写) */
    var playbackCacheRev = -1

    /** 空闲预取代际令牌: 每次重新调度自增, 旧批次自行失效 */
    var prefetchGen = 0

    /** 代理渲染脏区回传 scratch (热路径零分配) */
    val proxyDirty = IntArray(4)

    /** 缩略图竞态重试集合: 引擎报有内容但渲染返回全透明 (笔画像素尚未落盘) 的帧 -> 已重试次数 */
    val thumbRetry = HashMap<Long, Int>()

    /** 引擎级帧剪贴板是否非空 (用于粘贴按钮可用性) */
    var hasFrameClipboard by mutableStateOf(false)

    /** 音频主时钟采样: 最近一次采样得到的音频对应帧号 (-1 = 无活跃音频) */
    var audioClockFrame = -1
    var audioClockAtMs = 0L
    /** 音频时钟采样器代际 (= playGen), 防止重复启动 */
    var audioClockGen = -1

    /** 曝光循环段 (cycle): 播放/导出按展开序列走帧; 持久化在 reverie.anim.cycles */
    var cycles by mutableStateOf<List<AnimationCycle>>(emptyList())
    internal var cyclesProbeDone = false

    /** 循环段展开后的播放序列; 空数组 = 无循环段, 走原逐帧步进 */
    var playbackSequence: IntArray = IntArray(0)
    var playbackIndex = 0

    /** 循环段对话框请求: [start, end] 基础帧区间; null = 不显示 */
    var cycleDialogRange by mutableStateOf<IntArray?>(null)

    /** 摄影机关键帧 (播放/导出级 animatics), 持久化在 reverie.anim.camera */
    var cameraKeys by mutableStateOf<List<CameraKey>>(emptyList())
    var cameraEnabled by mutableStateOf(false)
    /** 设置卡当前 tab: 0 播放与显示 / 1 洋葱皮与构图 / 2 图层与媒体 / 3 摄影机 */
    var settingsTab by mutableIntStateOf(0)
    internal var cameraProbeDone = false
    /** onDraw 摄影机插值 scratch (热路径零分配) */
    val drawCameraScratch = CameraKey(0)

    /** 多轨音频归一化波形振幅数据: assetName -> samples (0f ~ 1f) */
    var audioWaveforms by mutableStateOf<Map<String, List<Float>>>(emptyMap())

    /** 多轨音频本地缓存文件: assetName -> File */
    var cachedAudioFiles by mutableStateOf<Map<String, java.io.File>>(emptyMap())

    /** 正在后台抽取波形的音频资源名集合 (避免重复触发解码) */
    internal val extractingAudioWaveforms: MutableSet<String> =
        java.util.Collections.synchronizedSet(HashSet())

    /** 正在播放的音频播放器对应的资源名 (MediaPlayer -> assetName), 用于实时调整音量/静音 */
    internal val activeAudioPlayerNames = HashMap<android.media.MediaPlayer, String>()

    /** 已调度的音频启停延迟任务, 暂停/重同步时统一撤销 */
    internal val scheduledAudioRunnables = ArrayList<Runnable>()

    /** 音频播放同步代际令牌, 区分同一次播放内的循环重同步与旧回调 */
    internal var audioSyncGen: Int = 0

    /** 兼容单轨访问器 (如 PaintViewModelStoryboard 清理路径) */
    var audioWaveform: List<Float>
        get() = audioAssets.firstOrNull()?.let { audioWaveforms[it] }
            ?: audioWaveforms.values.firstOrNull().orEmpty()
        set(v) {
            if (v.isEmpty()) {
                audioWaveforms = emptyMap()
                extractingAudioWaveforms.clear()
            } else {
                val first = audioAssets.firstOrNull() ?: return
                audioWaveforms = audioWaveforms + (first to v)
            }
        }

    var cachedAudioFile: java.io.File?
        get() = audioAssets.firstOrNull()?.let { cachedAudioFiles[it] }
            ?: cachedAudioFiles.values.firstOrNull()
        set(v) {
            if (v == null) {
                cachedAudioFiles = emptyMap()
            } else {
                val first = audioAssets.firstOrNull() ?: return
                cachedAudioFiles = cachedAudioFiles + (first to v)
            }
        }

    /** 结构版本号: 关键帧增删改后自增, 驱动 Compose 重组 */
    var revision by mutableIntStateOf(0)

    /**
     * 播放代际令牌。暂停 / 跳转 / 停止时自增, 使已挂起的播放回调失效,
     * 避免"幽灵步进"继续推进时间轴 (与 PlaybackEngine.ReplaySession.stepGen 同一手法)。
     */
    var playGen = 0

    /** 「帧转图层」进度: 已完成的帧数 / 总帧数。0 表示没有在进行。 */
    var framesToLayersDone by mutableIntStateOf(0)
    var framesToLayersTotal by mutableIntStateOf(0)

    /**
     * 时间轴上处于折叠状态的图层组(按组名记)。
     *
     * 折叠展开只影响时间轴的行显示, 不动图层结构 —— 判定时按组名 + 结构推导,
     * 因为图层 id 在越界时会回退成 index+1, 拿不到互不相同的值。
     */
    var timelineCollapsedGroups by mutableStateOf<Set<String>>(emptySet())

    /** 重置动画状态为初始默认值 (新建静态画布或关闭工程时调用) */
    fun reset() {
        storyboard.reset()
        enabled = false
        panelOpen = false
        currentTime = 0
        length = 1
        framerate = DEFAULT_ANIMATION_FPS
        playbackStart = 0
        playbackEnd = 0
        isPlaying = false
        playbackMode = AnimationPlaybackMode.LOOP
        playbackDirection = 1
        timelineViewMode = TimelineViewMode.TIMELINE
        hasCustomPlaybackRange = false
        selectedTrack = -1
        selectedFrames = emptySet()
        isMultiSelectMode = false
        framesToLayersDone = 0
        framesToLayersTotal = 0
        timelineCollapsedGroups = emptySet()
        scrollPx = 0f
        frameThumbs = emptyMap()
        frameThumbImages = emptyMap()
        frameThumbBitmapsForImages = emptyMap()
        thumbGen = 0L
        pendingAddedFrame = -1
        deleteTrackRequest = null
        emptyKeyframes = emptySet()
        layerOnionModes = emptyMap()
        thumbRevision = 0
        draggingKeyframe = null
        onionSkin = false
        shiftTraceActive = false
        shiftTracePrevBitmap = null
        shiftTraceNextBitmap = null
        audioAssets = emptyList()
        audioClips = emptyList()
        hiddenAssets = emptySet()
        keyframeCache = emptyMap()
        lastFrameHold = emptyMap()
        keyframeTags = emptyMap()
        backgroundLayerId = AnimationLayerOps.NO_LAYER
        foregroundLayerId = AnimationLayerOps.NO_LAYER
        backgroundMarkerIndex = -1
        foregroundMarkerIndex = -1
        backgroundLayerIndex = -1
        foregroundLayerIndex = -1
        // 换文档了, 标记要重新从 .revp 资源里探测一遍 (否则新工程里已有的标记读不出来)
        markerProbeDone = false
        isTemporaryOnionSkin = false
        isFlipPeeking = false
        flipOriginalTime = -1
        playbackProxyW = 0
        playbackProxyH = 0
        playbackCacheRev = -1
        prefetchGen++
        thumbRetry.clear()
        hasFrameClipboard = false
        audioClockFrame = -1
        audioClockAtMs = 0L
        audioClockGen = -1
        cycles = emptyList()
        cyclesProbeDone = false
        playbackSequence = IntArray(0)
        playbackIndex = 0
        cycleDialogRange = null
        cameraKeys = emptyList()
        cameraEnabled = false
        settingsTab = 0
        cameraProbeDone = false
        audioWaveforms = emptyMap()
        cachedAudioFiles = emptyMap()
        extractingAudioWaveforms.clear()
        activeAudioPlayerNames.clear()
        scheduledAudioRunnables.clear()
        audioSyncGen++
        revision++
        playGen++
    }
}

// ============================================================
// 同步: 引擎 -> UI 状态镜像
// ============================================================

/**
 * 从引擎重新读取动画元信息。
 *
 * **单一写者**: 所有 `anim.*` 写入都排到 reverie-render 线程 (已在该线程时内联执行),
 * 主线程调用会被转投, 避免主线程与引擎线程并发写同一批快照字段造成交错。
 *
 * 已知遗留: 写入仍在渲染线程而非主线程 (彻底修需把本函数与四个子同步 + 关键帧缓存拆成
 * "引擎线程读 + 主线程写"两段, 其中图层标记同步是读改写引擎资产, 风险高且在播放热路径上,
 * 需真机回归)。音频资源那部分已单独拆分 (见 [syncAudioAssetsFromNative])。
 */
internal fun PaintViewModel.syncAnimationFromNative() {
    val h = renderHandler
    if (h != null && android.os.Looper.myLooper() !== h.looper) {
        h.post { syncAnimationFromNative() }
        return
    }
    anim.enabled = ReverieCoreBridge.animationEnabled()
    anim.currentTime = ReverieCoreBridge.animationCurrentTime()
    anim.length = maxOf(1, ReverieCoreBridge.animationLength())
    anim.framerate = ReverieCoreBridge.animationFramerate()

    val range = ReverieCoreBridge.animationPlaybackRange()
    if (range.size >= 2) {
        anim.playbackStart = range[0]
        anim.playbackEnd = range[1]
    }

    anim.keyframeCache = readKeyframeCache()

    // 读回关键帧色标与末帧持续帧数
    val tagsArr = ReverieCoreBridge.animationAllKeyframeTags()
    val tagsMap = HashMap<Long, Int>(tagsArr.size / 3)
    var ti = 0
    while (ti + 2 < tagsArr.size) {
        val l = tagsArr[ti]
        val t = tagsArr[ti + 1]
        val tag = tagsArr[ti + 2]
        tagsMap[frameThumbKey(l, t)] = tag
        ti += 3
    }
    anim.keyframeTags = tagsMap

    val holdsArr = ReverieCoreBridge.animationAllLastFrameHolds()
    val holdsMap = HashMap<Int, Int>(holdsArr.size / 2)
    var hi = 0
    while (hi + 1 < holdsArr.size) {
        holdsMap[holdsArr[hi]] = holdsArr[hi + 1]
        hi += 2
    }
    anim.lastFrameHold = holdsMap

    val emptyArr = ReverieCoreBridge.animationEmptyKeyframes()
    val emptySet = HashSet<Long>(emptyArr.size / 2)
    var ei = 0
    while (ei + 1 < emptyArr.size) {
        emptySet.add(frameThumbKey(emptyArr[ei], emptyArr[ei + 1]))
        ei += 2
    }
    anim.emptyKeyframes = emptySet

    val onionModesArr = ReverieCoreBridge.allLayerOnionSkinModes()
    val onionModesMap = HashMap<Int, Int>(onionModesArr.size / 2)
    var oi = 0
    while (oi + 1 < onionModesArr.size) {
        onionModesMap[onionModesArr[oi]] = onionModesArr[oi + 1]
        oi += 2
    }
    anim.layerOnionModes = onionModesMap

    if (!anim.hasCustomPlaybackRange) {
        val autoRange = AnimationPlaybackModel.computeAutoPlaybackRange(
            anim.keyframeCache,
            anim.lastFrameHold,
            anim.length,
        )
        anim.playbackStart = autoRange.first
        anim.playbackEnd = autoRange.last
    }

    syncAnimationLayerMarkers()
    syncStoryboardFromNative()
    syncAnimationCycles()
    syncAnimationCamera()
    // 加载/同步路径也催缩略图 (不依赖面板展开与 After 回调)
    mainHandler.post { refreshFrameThumbs() }

    anim.revision++
    if (anim.shiftTraceActive) {
        mainHandler.post { animationFetchShiftTraceBitmaps() }
    }
    schedulePlaybackPrefetch()
    // 洋葱皮开关与音频资源: 与引擎/文档保持一致 (打开动画项目后还原保存时的状态)。
    // 播放/透光台抑制期间，或当前层被单独置为 Pinned OFF (-1) 导致所有层暂时无洋葱皮时，
    // 不能把全局 anim.onionSkin 覆盖为 false，否则 UI 与 C++ m_onionSkinActive 会失步。
    val anyNativeOnion = ReverieCoreBridge.anyLayerOnionSkin()
    val curLayerPinnedOff = onionModesMap[ReverieCoreBridge.currentLayerIndex()] == -1
    if (!anim.isPlaying && !anim.shiftTraceActive && (anyNativeOnion || !curLayerPinnedOff)) {
        anim.onionSkin = anyNativeOnion
    }
    // 色板/强度也要还原: 它们存在 KisImageConfig (随工程持久化), 不回读的话
    // UI 会显示默认值而引擎用的是别的值, 用户一拖滑块就"跳色"
    val onionCfg = ReverieCoreBridge.onionSkinConfig()
    if (onionCfg.size >= 3) {
        anim.onionColorBackward = onionCfg[0]
        anim.onionColorForward = onionCfg[1]
        // Krita 侧是 0~255, UI 是百分比
        anim.onionTint = (onionCfg[2] * 100 + 127) / 255
    }
    /**
     * 取 .revp 里的音频资源。
     *
     * 必须滤掉前景/背景标记资源 (键名带 `reverie.anim.` 前缀): 它们不是音频,
     * 而 QMap 按名排序, `reverie.anim.bg` 会排在多数音频文件名之前被 [assets].first()
     * 取走, 把真正的音频顶掉。
     */
    syncAudioAssetsFromNative()
}

/**
 * 音频资源同步: JNI 读与磁盘写放引擎线程 (不碰 Compose 状态), 镜像更新回主线程
 */
private fun PaintViewModel.syncAudioAssetsFromNative() {
    val hidden = anim.hiddenAssets.toSet()
    val cachedSnapshot = anim.cachedAudioFiles.toMap()
    val framerate = anim.framerate
    val h = renderHandler ?: return
    h.post {
        val assets = AnimationLayerOps.audioAssetsOf(ReverieCoreBridge.revAssetNames().toList())
            .filterNot { it in hidden }
        val clips = loadAudioClipsOnRenderThread()
        val updatedFiles = HashMap<String, java.io.File>(cachedSnapshot)
        val extracted = ArrayList<Pair<String, java.io.File>>()
        if (assets.isNotEmpty()) {
            updatedFiles.keys.retainAll(assets.toSet())
            val dir = java.io.File(appContext.cacheDir, "anim_audio").apply { mkdirs() }
            for (assetName in assets) {
                val f = java.io.File(dir, assetName.replace('/', '_'))
                if (!f.exists() || f.length() == 0L) {
                    val bytes = runCatching { ReverieCoreBridge.revAssetBytes(assetName) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        runCatching { f.writeBytes(bytes) }
                    }
                }
                if (f.exists() && f.length() > 0L) {
                    updatedFiles[assetName] = f
                    extracted.add(assetName to f)
                }
            }
        }
        mainHandler.post {
            anim.audioAssets = assets
            anim.audioClips = AnimationAudioClips.reconcile(clips, assets, framerate)
            if (assets.isEmpty()) {
                if (anim.cachedAudioFiles.isNotEmpty()) anim.cachedAudioFiles = emptyMap()
                if (anim.audioWaveforms.isNotEmpty()) anim.audioWaveforms = emptyMap()
                return@post
            }
            val assetSet = assets.toSet()
            anim.cachedAudioFiles = updatedFiles
            if (anim.audioWaveforms.keys.any { it !in assetSet }) {
                anim.audioWaveforms = anim.audioWaveforms.filterKeys { it in assetSet }
            }
            for ((assetName, f) in extracted) {
                if (assetName !in anim.audioWaveforms && anim.extractingAudioWaveforms.add(assetName)) {
                    AudioWaveformExtractor.extractWaveform(f, targetSamples = 240) { samples ->
                        anim.extractingAudioWaveforms.remove(assetName)
                        if (assetName in anim.audioAssets) {
                            anim.audioWaveforms = anim.audioWaveforms + (assetName to samples)
                        }
                    }
                }
            }
        }
    }
}

/** Must be called on the render thread. */
internal fun PaintViewModel.loadAudioClipsOnRenderThread(): List<AudioClip> =
    ReverieCoreBridge.revAssetBytes(AnimationAudioClips.ASSET)
        ?.decodeToString()
        ?.let(AnimationAudioClips::decode)
        .orEmpty()

/** Must be called on the render thread. */
internal fun PaintViewModel.saveAudioClipsOnRenderThread(clips: List<AudioClip>) {
    anim.audioClips = clips
    ReverieCoreBridge.storeRevAsset(AnimationAudioClips.ASSET, AnimationAudioClips.encode(clips))
}

/** 逐轨道读取关键帧位置, 组成绘制缓存。必须在 reverie-render 线程调用。 */
private fun PaintViewModel.readKeyframeCache(): Map<Int, List<Int>> {
    val map = HashMap<Int, List<Int>>()
    val count = ReverieCoreBridge.layerCount()
    for (i in 0 until count) {
        if (!ReverieCoreBridge.layerAnimated(i)) continue
        map[i] = ReverieCoreBridge.keyframeTimes(i).toList()
    }
    return map
}

/**
 * 新建动画画布后的引擎侧初始化: 为最上面的可动画图层开启动画通道, 并设置帧率。
 *
 * 必须在 reverie-render 线程调用。Krita 在创建通道时会自动补一个 frame 0,
 * 因此轨道不会处于"零帧"状态; 索引 0 是背景层, 不参与动画。
 */
internal fun PaintViewModel.nativeInitAnimation(fps: Int = DEFAULT_ANIMATION_FPS) {
    for (i in ReverieCoreBridge.layerCount() - 1 downTo 1) {
        if (ReverieCoreBridge.layerAnimatable(i)) {
            ReverieCoreBridge.enableLayerAnimation(i)
            break
        }
    }
    ReverieCoreBridge.setAnimationFramerate(fps)
}

// ============================================================
// 时间轴: 时间跳转与播放范围
// ============================================================

/** 跳转到指定帧。默认不记录撤销 (与桌面 Krita 的时间轴行为一致)。 */
internal fun PaintViewModel.animationSeek(
    time: Int,
    recordUndo: Boolean = false,
) {
    val t = time.coerceAtLeast(0)
    runCore(
        after = {
            val prevTime = anim.currentTime
            anim.currentTime = t
            if (prevTime != t) {
                com.reverie.paint.core.plugin.PluginEvents.postThrottled("animation.frameChanged", t.toString(), 80L)
            }
            if (!anim.isMultiSelectMode) {
                anim.selectedFrames = emptySet()
            }
            if (anim.shiftTraceActive) {
                animationFetchShiftTraceBitmaps()
            }
            schedulePlaybackPrefetch()
        },
    ) {
        ReverieCoreBridge.setAnimationCurrentTime(t, recordUndo)
        // 切帧时丢弃洋葱皮缓存。
        //
        // 为什么是这里而不是落笔时: 洋葱皮缓存存的是"当前帧看到的邻帧叠影"。
        // 在 A 帧落笔只改了 A, 当前视图的洋葱皮(来自邻帧)没变, 落笔时丢缓存
        // 等于白白重合成一遍 —— 那是逐帧作画里最贵的一步。真正需要重算的时刻
        // 是"视线移到另一帧", 因为那一帧的洋葱皮里才包含刚被改过的 A。
        //
        // 播放时跳过: 播放态下不需要洋葱皮, 而这里每帧都会被调用, 不跳会把
        // 播放拖到掉帧 (曾经踩过)。C++ 侧只 reset 缓存不重算 extent。
        if (!anim.isPlaying) ReverieCoreBridge.flushOnionSkinCaches()
    }
}

/** 时间轴拖动擦音: 查找覆盖 [frame] 的首个未静音音频片段并触发短促发声预览。 */
internal fun PaintViewModel.scrubAudioAtFrame(frame: Int) {
    if (anim.isPlaying || frame < 0) return
    val fps = anim.framerate.coerceAtLeast(1)
    val clip = anim.audioClips.firstOrNull { clip ->
        !clip.muted &&
            clip.volume > 0f &&
            frame in clip.startFrame until (clip.startFrame + clip.durationFrames)
    } ?: return
    val file = anim.cachedAudioFiles[clip.name] ?: return
    val offsetMs = ((frame - clip.startFrame + clip.trimOffsetFrames).coerceAtLeast(0)) * 1000L / fps
    AudioWaveformExtractor.scrub(appContext, file, offsetMs, clip.volume)
}

/** 上一帧 / 下一帧 (跳过无内容的帧位置, 落在最近的关键帧上) */
internal fun PaintViewModel.animationStepFrame(delta: Int) {
    if (delta == 0) return
    runCore(
        after = { syncAnimationFromNativeAfter() },
    ) {
        // 图层解析必须在渲染线程完成: selectedTrackIndex() 会回退到引擎查
        // 当前图层, 在 UI 线程读引擎违反铁律 2, 且并发下可能拿到过期索引
        val layer = selectedTrackIndex()
        if (layer < 0) return@runCore
        val cur = ReverieCoreBridge.animationCurrentTime()
        val target =
            if (delta > 0) {
                ReverieCoreBridge.nextKeyframeTime(layer, cur).takeIf { it >= 0 } ?: (cur + 1)
            } else {
                ReverieCoreBridge.previousKeyframeTime(layer, cur).takeIf { it >= 0 } ?: (cur - 1)
            }
        ReverieCoreBridge.setAnimationCurrentTime(target.coerceAtLeast(0), false)
        // 与 animationSeek 同理: 视线换帧了, 该帧的洋葱皮要重算
        ReverieCoreBridge.flushOnionSkinCaches()
    }
}

internal fun PaintViewModel.animationSetFramerate(fps: Int) {
    val v = fps.coerceIn(1, 240)
    runCore(after = { anim.framerate = v }) {
        ReverieCoreBridge.setAnimationFramerate(v)
    }
}

internal fun PaintViewModel.animationSetPlaybackRange(
    start: Int,
    end: Int,
) {
    val s = start.coerceAtLeast(0)
    val e = maxOf(end, s)
    runCore(
        after = {
            anim.hasCustomPlaybackRange = true
            anim.playbackStart = s
            anim.playbackEnd = e
        },
    ) {
        ReverieCoreBridge.setAnimationPlaybackRange(s, e)
    }
}

/** 恢复自动播放范围 (依据各轨道关键帧及末帧保持时长自动计算)。 */
internal fun PaintViewModel.animationResetAutoPlaybackRange() {
    anim.hasCustomPlaybackRange = false
    val autoRange = AnimationPlaybackModel.computeAutoPlaybackRange(
        anim.keyframeCache,
        anim.lastFrameHold,
        anim.length,
    )
    val s = autoRange.first
    val e = autoRange.last
    anim.playbackStart = s
    anim.playbackEnd = e
    runCore(after = {}) {
        ReverieCoreBridge.setAnimationPlaybackRange(s, e)
    }
}

/** 切换单条轨道的独立洋葱皮覆盖模式 (0=Auto, 1=Pinned ON, -1=Pinned OFF)。 */
internal fun PaintViewModel.animationToggleLayerOnionMode(layerIndex: Int) {
    if (layerIndex < 0) return
    val curMode = anim.layerOnionModes[layerIndex] ?: 0
    val isCurLayer = (layerIndex == currentLayerIndex)
    val nextMode: Int
    if (!anim.onionSkin) {
        anim.onionSkin = true
        nextMode = if (isCurLayer) 0 else 1
        animationApplyOnionSkin()
    } else {
        nextMode = when (curMode) {
            1 -> -1
            -1 -> 0
            else -> if (isCurLayer) -1 else 1
        }
    }
    anim.layerOnionModes = if (nextMode == 0) {
        anim.layerOnionModes - layerIndex
    } else {
        anim.layerOnionModes + (layerIndex to nextMode)
    }
    runCore(after = {}) {
        ReverieCoreBridge.setLayerOnionSkinMode(layerIndex, nextMode)
        syncAnimationFromNative()
    }
}

// ============================================================
// 洋葱皮
// ============================================================

/** 洋葱皮: 任何参数变化都经此统一入口下发引擎 (全局配置 + 逐图层开关)。 */
internal fun PaintViewModel.selectedTrackIndex(): Int {
    val selected = anim.selectedTrack
    return if (selected >= 0) selected else ReverieCoreBridge.currentLayerIndex()
}

/**
 * 画布宽高比 (宽/高)。
 *
 * 帧格按此比例绘制, 让缩略图格与画布同形 —— 画世界 Pro 的帧格是
 * "画布缩略框"而不是任意长宽比的方块。直接派生自 [coreW]/[coreH],
 * 不额外维护一份需要同步的状态。
 */
internal val PaintViewModel.canvasAspect: Float
    get() = if (coreH > 0) coreW.toFloat() / coreH.toFloat() else 1f

// ============================================================
// 轨道: 开启动画
// ============================================================

/** 为指定图层(轨道)开启动画。幂等: 已开启时只刷新缓存。 */
internal fun PaintViewModel.animationEnableTrack(layerIndex: Int) {
    if (layerIndex < 0) return
    runCore(after = { syncAnimationFromNativeAfter() }) {
        if (!ReverieCoreBridge.layerAnimatable(layerIndex)) return@runCore
        ReverieCoreBridge.enableLayerAnimation(layerIndex)
    }
}

// ============================================================
// 帧: 增 / 删 / 复制 / 移动 / 一拍N
// ============================================================

/**
 * 在当前帧位置插入一个关键帧。
 *
 * 当前帧已有帧时自动落到"下一个空位"(TVPaint / 参考插件里点空帧格再作画
 * 的等价效果) —— Krita 建通道时会自动补 frame 0, 所以若不做这一步,
 * 光标停在 0 时点"空白/重复"永远是空操作, 用户会以为按钮坏了。
 *
 * @param duplicate true = 复制前一帧内容 (逐帧作画最高频操作), false = 空白帧
 */
internal fun PaintViewModel.animationAddKeyframe(
    layerIndex: Int = -1,
    duplicate: Boolean = false,
) {
    animationPause()
    var changed = false
    runCore(
        after = {
            // 落点变化时把播放头跟过去, 让用户立刻看到新帧
            val placed = anim.pendingAddedFrame
            if (placed >= 0) {
                anim.currentTime = placed
                showActionToast(getString(R.string.anim_toast_frame_created, placed + 1))
            }
            if (changed) notifyLayerChanged() else syncAnimationFromNativeAfter()
        },
    ) {
        // 图层解析放在渲染线程: 见 selectedTrackIndex 的线程约束说明。
        // 这里若返回 -1 说明当前图层不可动画, 直接静默退出 (UI 侧会看到按钮无反应,
        // 但不会崩溃); 正常情况下背景层之外至少有一个可动画图层。
        val layer = if (layerIndex >= 0) layerIndex else selectedTrackIndex()
        if (layer < 0) return@runCore
        anim.pendingAddedFrame = -1
        if (!ReverieCoreBridge.layerAnimatable(layer)) return@runCore
        if (!ReverieCoreBridge.layerAnimated(layer)) {
            ReverieCoreBridge.enableLayerAnimation(layer)
        }
        // 从当前时间起找第一个没有关键帧的位置, 上限 512 帧防止病态循环
        var time = ReverieCoreBridge.animationCurrentTime().coerceAtLeast(0)
        val copySource = ReverieCoreBridge.keyframeTimes(layer).lastOrNull { it <= time }
        var guard = 0
        while (ReverieCoreBridge.hasKeyframe(layer, time) && guard < 512) {
            time++
            guard++
        }
        val storyboard = anim.storyboard.cues.isNotEmpty()
        if (storyboard && !isStoryboardTrackOnRenderThread(layer)) {
            prepareAnimationCel(layer, time)
        }
        val ok =
            if (duplicate && storyboard && copySource != null) {
                ReverieCoreBridge.copyKeyframe(layer, copySource, time)
            } else if (duplicate) {
                ReverieCoreBridge.addDuplicateKeyframe(layer, time)
            } else {
                ReverieCoreBridge.addKeyframe(layer, time)
            }
        if (ok) {
            changed = true
            // 引擎播放头立刻跟到新帧 (不等 after/sync): 新帧可能落在
            // currentTime 之后 ("当前帧已有帧时自动落到下一个空位"), 引擎
            // 时间不动的话 UI 当前帧与引擎 currentTime 分叉 —— 设备的写入
            // 目标帧是 activeKeyframeAt(currentTime) 动态求值的
            // (kis_paint_device.cc Private::currentFrameId), 落笔会画进旧帧;
            // 而迟到的时间切换若落在笔画事务中途, 会触发
            // KisTransactionData::endTransaction 的"时间不得中途变更"断言,
            // 整笔丢弃 (用户看到"创建帧后第一次落笔画不上")。在这里同步切好,
            // 引擎与 UI 从此一致, 后续不会再有中途切时间。
            ReverieCoreBridge.setAnimationCurrentTime(time, false)
            anim.pendingAddedFrame = time
        }
    }
}

/**
 * 自动模式下，落笔前保证当前轨道在当前帧有关键帧，没有就补一个空白帧。
 *
 * 这是"在空白区域作画自动建帧"的引擎侧实现: 时间轴里一格没有关键帧时,
 * 该格显示的是前一帧的 hold 画面 (Krita 的曝光语义), 用户在那格里下笔若
 * 不做处理, 墨迹会直接烙在**被 hold 的那一帧**上, 从而污染前面所有帧 ——
 * 自动模式必须在笔尖落下前先把帧"分"出来；手动模式由用户明确选择编辑
 * 整段曝光，只有点击新建空白帧或复制帧时才拆分。
 *
 * **必须在 reverie-render 线程调用** (内部走 JNI 查询 + selectedTrackIndex 回退)。
 * 调用方把它内联在自己的 `runCore` 块里、排在 `touchStrokeStart` **之前** ——
 * 同一次投递内顺序执行, 既保证建帧先于落笔, 又省掉额外的 handler 往返。
 *
 * 只在**当前帧确实没有关键帧**且轨道已开启动画时动作, 否则完全零开销,
 * 静态绘画 / 已有帧上作画的路径不受任何影响。
 *
 * @return true 表示本次真的新建了关键帧
 */
internal fun PaintViewModel.ensureKeyframeForPaintOnRenderThread(): Boolean {
    if (anim.isPlaying) return false
    // The engine's current layer is the paint target; a stale timeline selection must not edit another layer.
    val layer = ReverieCoreBridge.currentLayerIndex()
    val curTime = ReverieCoreBridge.animationCurrentTime().coerceAtLeast(0)
    if (anim.storyboard.cues.isNotEmpty() && !isStoryboardTrackOnRenderThread(layer)) {
        val changed = prepareAnimationCel(layer, curTime, preserveDrawing = true)
        if (changed) syncAnimationFromNative()
        val key = frameThumbKey(layer, curTime)
        if (key in anim.emptyKeyframes) {
            anim.emptyKeyframes = anim.emptyKeyframes - key
        }
        return changed
    }
    if (layer < 0) return false
    // 轨道没开动画 = 用户没把这一层当动画层用, 不擅自开启
    if (!ReverieCoreBridge.layerAnimated(layer)) return false
    val key = frameThumbKey(layer, curTime)
    if (key in anim.emptyKeyframes) {
        anim.emptyKeyframes = anim.emptyKeyframes - key
    }
    if (anim.manualKeyframes) return false
    if (isStoryboardTrackOnRenderThread(layer)) return false
    if (ReverieCoreBridge.hasKeyframe(layer, curTime)) return false
    if (!ReverieCoreBridge.addKeyframe(layer, curTime)) return false

    // 局部补缓存而不是全量重读:
    //  - keyframeCache 是时间轴绘制用的缓存, 新增一个帧号只需把该轨道这一项
    //    按序插进去 (缓存本身不要求有序, 但保持有序可让绘制少一次排序);
    //  - length / revision 也只需按已知信息推进, 无需问引擎。
    val prev = anim.keyframeCache[layer].orEmpty()
    if (curTime !in prev) {
        anim.keyframeCache = anim.keyframeCache + (layer to (prev + curTime).sorted())
    }
    if (curTime + 1 > anim.length) anim.length = curTime + 1
    anim.revision++
    anim.thumbRevision++
    return true
}

/**
 * 在 [layerIndex] 轨道的 [fromTime] 起新建空白帧 (时间轴长按菜单 / 尾部快捷添加)。
 *
 * @param exactSlot true 时直接落在 [fromTime] (若该处无关键帧); false 时向后查找首个空位。
 */
internal fun PaintViewModel.animationAddBlankKeyframeAt(
    layerIndex: Int,
    fromTime: Int,
    exactSlot: Boolean = false,
) {
    if (layerIndex < 0) return
    runCore(after = { syncAnimationFromNativeAfter() }) {
        if (!ReverieCoreBridge.layerAnimatable(layerIndex)) return@runCore
        if (!ReverieCoreBridge.layerAnimated(layerIndex)) {
            ReverieCoreBridge.enableLayerAnimation(layerIndex)
        }
        var time = fromTime.coerceAtLeast(0)
        if (exactSlot) {
            if (ReverieCoreBridge.hasKeyframe(layerIndex, time)) return@runCore
        } else {
            var guard = 0
            while (ReverieCoreBridge.hasKeyframe(layerIndex, time) && guard < 512) {
                time++
                guard++
            }
        }
        if (anim.storyboard.cues.isNotEmpty() && !isStoryboardTrackOnRenderThread(layerIndex)) {
            prepareAnimationCel(layerIndex, time)
        }
        if (ReverieCoreBridge.addKeyframe(layerIndex, time)) {
            ReverieCoreBridge.setAnimationCurrentTime(time, false)
            anim.pendingAddedFrame = time
        }
    }
}

/**
 * 清空指定帧格的内容，保留空白关键帧以阻断前一帧曝光；不删除关键帧本身或图层/字幕时间点。
 */
internal fun PaintViewModel.animationClearKeyframe(layerIndex: Int = -1, time: Int = -1) {
    animationPause()
    val index = if (layerIndex >= 0) layerIndex else currentLayerIndex
    val id = layers.getOrNull(index)?.id ?: return
    val generation = anim.storyboard.generation
    if (transientTransformSelectionPending || canUndoTransformSelection || canRedoTransformSelection) {
        discardTransientTransformSelection()
    }
    var changed = false
    runCore(after = {
        if (generation == anim.storyboard.generation) {
            notifyLayerChanged(pixelChanged = changed, contentChanged = changed)
        }
    }) {
        if (generation != anim.storyboard.generation) return@runCore
        val layer = (1 until ReverieCoreBridge.layerCount()).firstOrNull {
            ReverieCoreBridge.layerId(it) == id
        } ?: return@runCore
        // Resolve default time after earlier queued seeks, so tap-then-clear targets the tapped cel.
        val t = if (time >= 0) time else ReverieCoreBridge.animationCurrentTime()
        changed = prepareAnimationCel(layer, t, erase = true)
        syncAnimationFromNative()
    }
}

/**
 * 真正删除关键帧 (非仅清空画面):
 * - 若为字幕分镜主轨或轨道仅剩 1 帧，安全降级为清空画面的空白关键帧。
 * - 否则在单步撤销宏内真正移除目标关键帧；若删除的是末帧且末帧保持时长 > 1 则重置为 1，
 *   并在当前播放头停在已删末帧之后时回退到新的末帧。
 */
internal fun PaintViewModel.animationRemoveKeyframe(layerIndex: Int = -1, time: Int = -1) {
    animationPause()
    val index = if (layerIndex >= 0) layerIndex else currentLayerIndex
    val id = layers.getOrNull(index)?.id ?: return
    val generation = anim.storyboard.generation
    if (transientTransformSelectionPending || canUndoTransformSelection || canRedoTransformSelection) {
        discardTransientTransformSelection()
    }
    var changed = false
    runCore(after = {
        if (generation == anim.storyboard.generation) {
            notifyLayerChanged(pixelChanged = changed, contentChanged = changed)
        }
    }) {
        if (generation != anim.storyboard.generation) return@runCore
        val layer = (1 until ReverieCoreBridge.layerCount()).firstOrNull {
            ReverieCoreBridge.layerId(it) == id
        } ?: return@runCore
        if (!ReverieCoreBridge.layerAnimatable(layer) || ReverieCoreBridge.layerLocked(layer)) return@runCore
        val t = if (time >= 0) time else ReverieCoreBridge.animationCurrentTime()
        if (isStoryboardTrackOnRenderThread(layer) || ReverieCoreBridge.keyframeCount(layer) <= 1) {
            changed = prepareAnimationCel(layer, t, erase = true)
            syncAnimationFromNative()
            return@runCore
        }
        val times = ReverieCoreBridge.keyframeTimes(layer)
        val targetT = if (t in times) t else times.lastOrNull { it <= t } ?: return@runCore
        val wasLast = (targetT == times.last())
        ReverieCoreBridge.beginUndoMacro(appContext.getString(R.string.timeline_delete_frame))
        try {
            if (ReverieCoreBridge.removeKeyframe(layer, targetT)) {
                changed = true
                if (wasLast && ReverieCoreBridge.animationLastFrameHold(layer) > 1) {
                    ReverieCoreBridge.animationSetLastFrameHold(layer, 1, true)
                }
            }
        } finally {
            ReverieCoreBridge.endUndoMacro()
        }
        if (changed && !anim.isPlaying) {
            ReverieCoreBridge.flushOnionSkinCaches()
        }
        syncAnimationFromNative()
        if (changed && wasLast && anim.currentTime >= targetT) {
            val remainingTimes = anim.keyframeCache[layer].orEmpty()
            val newSeekTime = remainingTimes.lastOrNull() ?: maxOf(0, anim.length - 1)
            ReverieCoreBridge.setAnimationCurrentTime(newSeekTime, false)
            if (!anim.isPlaying) ReverieCoreBridge.flushOnionSkinCaches()
            anim.currentTime = newSeekTime
        }
    }
}

/**
 * 推挤删除关键帧 (Ripple Delete):
 * 删除 [time] 处关键帧并将后续所有关键帧整体左移填补空隙 (单步撤销宏)。
 * 若为字幕分镜主轨或轨道仅剩 1 帧，安全降级为清空画面。
 */
internal fun PaintViewModel.animationRippleDeleteKeyframe(layerIndex: Int, time: Int) {
    if (layerIndex < 0 || time < 0) return
    animationPause()
    val id = layers.getOrNull(layerIndex)?.id ?: return
    val generation = anim.storyboard.generation
    if (transientTransformSelectionPending || canUndoTransformSelection || canRedoTransformSelection) {
        discardTransientTransformSelection()
    }
    var changed = false
    runCore(after = {
        if (generation == anim.storyboard.generation) {
            notifyLayerChanged(pixelChanged = changed, contentChanged = changed)
        }
    }) {
        if (generation != anim.storyboard.generation) return@runCore
        val layer = (1 until ReverieCoreBridge.layerCount()).firstOrNull {
            ReverieCoreBridge.layerId(it) == id
        } ?: return@runCore
        if (!ReverieCoreBridge.layerAnimatable(layer) || ReverieCoreBridge.layerLocked(layer)) return@runCore
        if (isStoryboardTrackOnRenderThread(layer) || ReverieCoreBridge.keyframeCount(layer) <= 1) {
            changed = prepareAnimationCel(layer, time, erase = true)
            syncAnimationFromNative()
            return@runCore
        }
        val times = ReverieCoreBridge.keyframeTimes(layer).toList()
        val targetT = if (time in times) time else times.lastOrNull { it <= time } ?: return@runCore
        val wasLast = (targetT == times.last())
        val lastHold = ReverieCoreBridge.animationLastFrameHold(layer).coerceAtLeast(1)
        val plan = AnimationCelPlan.computeRippleDeletePlan(times, targetT, lastHold) ?: return@runCore
        ReverieCoreBridge.beginUndoMacro(appContext.getString(R.string.anim_ripple_delete_frame))
        try {
            if (ReverieCoreBridge.removeKeyframe(layer, targetT)) {
                changed = true
                val moves = plan.remainingOldTimes.indices.filter {
                    plan.remainingOldTimes[it] != plan.remainingNewTimes[it]
                }
                if (moves.isNotEmpty()) {
                    val maxT = maxOf((plan.remainingOldTimes + plan.remainingNewTimes).maxOrNull() ?: 0, 1000)
                    val parkingBase = maxT + 10000
                    for (idx in moves) {
                        ReverieCoreBridge.moveKeyframe(layer, plan.remainingOldTimes[idx], parkingBase + idx)
                    }
                    for (idx in moves) {
                        ReverieCoreBridge.moveKeyframe(layer, parkingBase + idx, plan.remainingNewTimes[idx])
                    }
                }
                if (plan.newLastHold != lastHold) {
                    ReverieCoreBridge.animationSetLastFrameHold(layer, plan.newLastHold, true)
                }
            }
        } finally {
            ReverieCoreBridge.endUndoMacro()
        }
        if (changed && !anim.isPlaying) {
            ReverieCoreBridge.flushOnionSkinCaches()
        }
        syncAnimationFromNative()
        if (changed) {
            val remainingTimes = anim.keyframeCache[layer].orEmpty()
            val maxValid = maxOf(0, anim.length - 1)
            val clampedTime = when {
                wasLast && anim.currentTime >= targetT -> remainingTimes.lastOrNull() ?: maxValid
                anim.currentTime > maxValid -> maxValid
                else -> anim.currentTime
            }
            if (clampedTime != anim.currentTime) {
                ReverieCoreBridge.setAnimationCurrentTime(clampedTime, false)
                if (!anim.isPlaying) ReverieCoreBridge.flushOnionSkinCaches()
                anim.currentTime = clampedTime
            }
        }
    }
}

/**
 * 把 [fromTime] 处的帧复制到 [toTime]; [fromTime] < 0 时用引擎当前帧。
 *
 * @param share false = 独立深拷贝副本 (默认, 兼顾编辑独立性与底层 COW 瓦片共享), true = 共享像素克隆帧
 */
internal fun PaintViewModel.animationCopyCurrentFrameTo(
    toTime: Int,
    layerIndex: Int = -1,
    share: Boolean = false,
    fromTime: Int = -1,
) {
    runCore(after = { syncAnimationFromNativeAfter() }) {
        val layer = if (layerIndex >= 0) layerIndex else selectedTrackIndex()
        if (layer < 0) return@runCore
        val from = if (fromTime >= 0) fromTime else ReverieCoreBridge.animationCurrentTime()
        if (from == toTime || toTime < 0 || !ReverieCoreBridge.hasKeyframe(layer, from)) return@runCore
        if (anim.storyboard.cues.isNotEmpty() && !isStoryboardTrackOnRenderThread(layer)) {
            prepareAnimationCel(layer, toTime)
        }
        if (share && anim.storyboard.cues.isEmpty()) {
            ReverieCoreBridge.cloneKeyframe(layer, from, toTime)
        } else {
            ReverieCoreBridge.copyKeyframe(layer, from, toTime)
        }
    }
}

/** 拷入引擎级帧剪贴板 (脱离源帧/源轨道生命周期, 支持跨轨道与剪切后粘贴) */
internal fun PaintViewModel.animationCopyKeyframeToClipboard(
    layerIndex: Int,
    time: Int,
) {
    var ok = false
    runCore(after = {
        if (ok) anim.hasFrameClipboard = true
    }) {
        val layer = if (layerIndex >= 0) layerIndex else selectedTrackIndex()
        if (layer < 0 || time < 0) return@runCore
        ok = ReverieCoreBridge.copyKeyframeToClipboard(layer, time)
    }
}

/** 剪切帧到引擎剪贴板 (单条串行投递保证先拷贝再删除, 末帧或分镜轨道自动清空内容) */
internal fun PaintViewModel.animationCutKeyframeToClipboard(
    layerIndex: Int,
    time: Int,
) {
    var hasClip = false
    runCore(after = {
        if (hasClip) anim.hasFrameClipboard = true
        syncAnimationFromNativeAfter()
    }) {
        val layer = if (layerIndex >= 0) layerIndex else selectedTrackIndex()
        if (layer < 0 || time < 0) return@runCore
        hasClip = ReverieCoreBridge.copyKeyframeToClipboard(layer, time)
        if (!hasClip) return@runCore
        val removed = if (!isStoryboardTrackOnRenderThread(layer) && ReverieCoreBridge.keyframeCount(layer) > 1) {
            ReverieCoreBridge.removeKeyframe(layer, time)
        } else {
            prepareAnimationCel(layer, time, erase = true)
        }
        if (removed && !anim.isPlaying) {
            ReverieCoreBridge.flushOnionSkinCaches()
        }
        syncAnimationFromNative()
    }
}

/** 从引擎级帧剪贴板粘贴独立副本到指定轨道的 [toTime] */
internal fun PaintViewModel.animationPasteKeyframeFromClipboard(
    layerIndex: Int,
    toTime: Int,
) {
    if (toTime < 0) return
    runCore(after = { syncAnimationFromNativeAfter() }) {
        val layer = if (layerIndex >= 0) layerIndex else selectedTrackIndex()
        if (layer < 0) return@runCore
        if (anim.storyboard.cues.isNotEmpty() && !isStoryboardTrackOnRenderThread(layer)) {
            prepareAnimationCel(layer, toTime)
        }
        ReverieCoreBridge.pasteKeyframeFromClipboard(layer, toTime)
    }
}

/** 把轨道上的一个关键帧从 [fromTime] 移动到 [toTime] (拖拽落位) */
internal fun PaintViewModel.animationMoveKeyframe(
    layerIndex: Int,
    fromTime: Int,
    toTime: Int,
) {
    if (layerIndex < 0 || fromTime == toTime) return
    runCore(after = { syncAnimationFromNativeAfter() }) {
        ReverieCoreBridge.moveKeyframe(layerIndex, fromTime, toTime)
    }
}

/** 一拍 N: 整条轨道重排, 首帧原位, 后续每 duration 帧一个。单步撤销。 */
internal fun PaintViewModel.animationSetTrackDuration(
    layerIndex: Int,
    duration: Int,
) {
    if (layerIndex < 0 || duration < 1) return
    runCore(after = { syncAnimationFromNativeAfter() }) {
        ReverieCoreBridge.setAllKeyframesDuration(layerIndex, duration)
    }
}

/**
 * 一拍 N (选中帧版): 只重排选中的帧, 区间内未选中的帧按原间距整体后移。
 * 选中范围为时间轴上多选的帧号集合。
 */
internal fun PaintViewModel.animationSetSelectedDuration(
    layerIndex: Int,
    duration: Int,
) {
    val selected = anim.selectedFrames
    if (layerIndex < 0 || duration < 1 || selected.isEmpty()) return
    val times = selected.toIntArray()
    runCore(after = { syncAnimationFromNativeAfter() }) {
        ReverieCoreBridge.setSelectedKeyframesDuration(layerIndex, times, duration)
    }
}

// ============================================================
// 多选与推挤 (Ripple) 批处理
// ============================================================

/** 切换单帧的多选选中状态 */
internal fun PaintViewModel.animationToggleFrameSelection(time: Int) {
    val cur = anim.selectedFrames
    anim.selectedFrames = if (cur.contains(time)) cur - time else cur + time
}

/** 全选当前轨道的所有关键帧 */
internal fun PaintViewModel.animationSelectAllFrames(layerIndex: Int = selectedTrackIndex()) {
    val times = anim.keyframeCache[layerIndex].orEmpty()
    anim.selectedFrames = times.toSet()
}

/** 清空当前多选选区 */
internal fun PaintViewModel.animationClearSelectedFrames() {
    anim.selectedFrames = emptySet()
}

/** 反选当前轨道的所有关键帧 */
internal fun PaintViewModel.animationInvertSelectedFrames(layerIndex: Int = selectedTrackIndex()) {
    val all = anim.keyframeCache[layerIndex].orEmpty().toSet()
    anim.selectedFrames = all - anim.selectedFrames
}

/**
 * 事务性重排一组关键帧, 采用全局停放区两阶段搬移保证不发生自覆盖或碰撞丢失,
 * 并以 [macroName] 打包为一个单步撤销。
 */
internal fun PaintViewModel.rearrangeKeyframesMacro(
    layerIndex: Int,
    oldTimes: List<Int>,
    newTimes: List<Int>,
    macroName: String = getString(R.string.undo_action_rearrange_keyframes),
    landingTime: Int? = null,
    after: () -> Unit = {},
) {
    if (layerIndex < 0 || oldTimes.size != newTimes.size || oldTimes.isEmpty()) return
    val moves = oldTimes.indices.filter { oldTimes[it] != newTimes[it] }
    if (moves.isEmpty()) {
        if (landingTime != null) {
            anim.currentTime = landingTime
            runCore(render = true, after = after) {
                ReverieCoreBridge.setAnimationCurrentTime(landingTime, false)
                if (!anim.isPlaying) ReverieCoreBridge.flushOnionSkinCaches()
                syncAnimationFromNative()
            }
        } else {
            after()
        }
        return
    }

    runCore(after = after) {
        ReverieCoreBridge.beginUndoMacro(macroName)
        try {
            val maxT = maxOf((oldTimes + newTimes).maxOrNull() ?: 0, 1000)
            val parkingBase = maxT + 10000

            // Phase 1: 将待移动帧移入停放区 (原槽位腾空)
            for (idx in moves) {
                ReverieCoreBridge.moveKeyframe(layerIndex, oldTimes[idx], parkingBase + idx)
            }
            // Phase 2: 将停放区的帧搬入新位置 (目标槽位此时均为空槽)
            for (idx in moves) {
                ReverieCoreBridge.moveKeyframe(layerIndex, parkingBase + idx, newTimes[idx])
            }
        } finally {
            ReverieCoreBridge.endUndoMacro()
        }
        if (landingTime != null) {
            ReverieCoreBridge.setAnimationCurrentTime(landingTime, false)
            if (!anim.isPlaying) ReverieCoreBridge.flushOnionSkinCaches()
        }
        syncAnimationFromNative()
    }
}

/**
 * 推挤调整单帧曝光时长 (Hold 长度):
 * 当前帧从 [frameTime] 起持续 [newSpan] 帧, 其后所有关键帧顺延推挤 (Ripple)。
 */
internal fun PaintViewModel.animationRippleResizeFrame(
    layerIndex: Int,
    frameTime: Int,
    newSpan: Int,
    onDone: () -> Unit = {},
) {
    if (layerIndex < 0 || newSpan < 1) {
        onDone()
        return
    }
    val times = anim.keyframeCache[layerIndex].orEmpty()
    val idx = times.indexOf(frameTime)
    if (idx < 0) {
        onDone()
        return
    }

    val curSpan = if (idx + 1 < times.size) times[idx + 1] - times[idx] else (anim.lastFrameHold[layerIndex] ?: 1)
    val delta = newSpan - curSpan
    if (delta == 0) {
        onDone()
        return
    }

    if (idx + 1 < times.size) {
        val newTimes = times.toMutableList()
        for (i in (idx + 1) until times.size) {
            newTimes[i] = times[i] + delta
        }
        rearrangeKeyframesMacro(layerIndex, times, newTimes, getString(R.string.undo_action_adjust_exposure), after = onDone)
    } else {
        // 末帧曝光扩展: 更新引擎侧保持时长, 记录单步撤销
        runCore(after = {
            if (frameTime + newSpan > anim.length) {
                anim.length = frameTime + newSpan
            }
            syncAnimationFromNativeAfter()
            onDone()
        }) {
            ReverieCoreBridge.animationSetLastFrameHold(layerIndex, newSpan, true)
        }
    }
}

/**
 * 单帧拖拽推挤插入 (Ripple Insert):
 * 将 [fromTime] 处的关键帧插入到 [targetSlot] 槽位, 其余帧保持原曝光时长并向两侧动态顺延避让。
 */
internal fun PaintViewModel.animationRippleMoveFrame(
    layerIndex: Int,
    fromTime: Int,
    targetSlot: Int,
    onDone: () -> Unit = {},
) {
    if (layerIndex < 0 || targetSlot < 0) {
        onDone()
        return
    }
    val times = anim.keyframeCache[layerIndex].orEmpty()
    val fromIdx = times.indexOf(fromTime)
    if (fromIdx < 0 || times.size <= 1) {
        onDone()
        return
    }

    val lastHold = anim.lastFrameHold[layerIndex] ?: 1
    val reorder = com.reverie.paint.model.TimelineReorderHelper.computeReorderedTimes(
        times = times,
        fromTime = fromTime,
        targetSlot = targetSlot,
        lastHold = lastHold,
    ) ?: run {
        onDone()
        return
    }

    // 在搬移前将既有的缩略图映射预填充至重排后的新槽位, 防止引擎异步重新渲染期间缩略图出现空白闪烁
    val oldImages = anim.frameThumbImages
    if (oldImages.isNotEmpty()) {
        val newImages = HashMap(oldImages)
        for (i in reorder.oldTimes.indices) {
            val oldK = frameThumbKey(layerIndex, reorder.oldTimes[i])
            val newK = frameThumbKey(layerIndex, reorder.newTimes[i])
            oldImages[oldK]?.let { newImages[newK] = it }
        }
        anim.frameThumbImages = newImages
    }

    // 更新末尾帧保持时长映射并确保总动画长度不被意外截断
    anim.lastFrameHold = anim.lastFrameHold + (layerIndex to reorder.newLastHold)
    val maxEnd = (reorder.newTimes.lastOrNull() ?: 0) + reorder.newLastHold
    if (maxEnd > anim.length) {
        anim.length = maxEnd
    }

    rearrangeKeyframesMacro(
        layerIndex = layerIndex,
        oldTimes = reorder.oldTimes,
        newTimes = reorder.newTimes,
        macroName = getString(R.string.undo_action_shift_frames),
        landingTime = reorder.landingTime,
    ) {
        anim.currentTime = reorder.landingTime
        onDone()
    }
}

/** 批量左右平移选中的关键帧 */
internal fun PaintViewModel.animationBatchShiftSelected(
    layerIndex: Int,
    delta: Int,
) {
    val selected = anim.selectedFrames
    if (layerIndex < 0 || delta == 0 || selected.isEmpty()) return
    val times = anim.keyframeCache[layerIndex].orEmpty()
    if (times.isEmpty()) return

    val minSel = selected.minOrNull() ?: 0
    if (minSel + delta < 0) return

    val newTimes = times.toMutableList()
    if (delta > 0) {
        for (i in times.indices.reversed()) {
            if (selected.contains(times[i])) {
                newTimes[i] = times[i] + delta
            }
        }
        for (i in 1 until newTimes.size) {
            if (newTimes[i] <= newTimes[i - 1]) {
                newTimes[i] = newTimes[i - 1] + 1
            }
        }
    } else {
        for (i in times.indices) {
            if (selected.contains(times[i])) {
                newTimes[i] = (times[i] + delta).coerceAtLeast(0)
            }
        }
        for (i in newTimes.indices.reversed()) {
            if (i > 0 && newTimes[i - 1] >= newTimes[i]) {
                newTimes[i - 1] = (newTimes[i] - 1).coerceAtLeast(0)
            }
        }
        for (i in 1 until newTimes.size) {
            if (newTimes[i] <= newTimes[i - 1]) {
                newTimes[i] = newTimes[i - 1] + 1
            }
        }
    }

    val updatedSelected = selected.mapNotNull { oldT ->
        val idx = times.indexOf(oldT)
        if (idx in newTimes.indices) newTimes[idx] else null
    }.toSet()

    rearrangeKeyframesMacro(layerIndex, times, newTimes, getString(R.string.undo_action_batch_shift_frames)) {
        anim.selectedFrames = updatedSelected
    }
}

/** 批量真正删除选中的关键帧 (单步撤销宏; 若全选则保留最早一帧并清空其内容) */
internal fun PaintViewModel.animationBatchDeleteSelected(
    layerIndex: Int,
) {
    val selected = anim.selectedFrames
    if (layerIndex < 0 || selected.isEmpty()) return
    animationPause()
    val id = layers.getOrNull(layerIndex)?.id ?: return
    val generation = anim.storyboard.generation
    if (transientTransformSelectionPending || canUndoTransformSelection || canRedoTransformSelection) {
        discardTransientTransformSelection()
    }
    var changed = false
    runCore(after = {
        if (generation == anim.storyboard.generation) {
            anim.selectedFrames = emptySet()
            notifyLayerChanged(pixelChanged = changed, contentChanged = changed)
        }
    }) {
        if (generation != anim.storyboard.generation) return@runCore
        val layer = (1 until ReverieCoreBridge.layerCount()).firstOrNull {
            ReverieCoreBridge.layerId(it) == id
        } ?: return@runCore
        if (!ReverieCoreBridge.layerAnimatable(layer) || ReverieCoreBridge.layerLocked(layer)) return@runCore
        ReverieCoreBridge.beginUndoMacro(appContext.getString(R.string.timeline_delete_frame))
        try {
            if (isStoryboardTrackOnRenderThread(layer)) {
                for (t in selected.sortedDescending()) {
                    changed = prepareAnimationCel(layer, t, erase = true) || changed
                }
            } else {
                val times = ReverieCoreBridge.keyframeTimes(layer).toList()
                val targets = selected.filter { it in times }.sorted()
                if (targets.isNotEmpty()) {
                    val deletesAll = targets.size >= times.size
                    val toRemove = if (deletesAll) targets.drop(1) else targets
                    val toClearEarliest = if (deletesAll) targets.first() else -1
                    val removedLast = times.last() in toRemove
                    for (t in toRemove.asReversed()) {
                        if (ReverieCoreBridge.removeKeyframe(layer, t)) {
                            changed = true
                        }
                    }
                    if (removedLast && ReverieCoreBridge.animationLastFrameHold(layer) > 1) {
                        ReverieCoreBridge.animationSetLastFrameHold(layer, 1, true)
                    }
                    if (toClearEarliest >= 0) {
                        changed = prepareAnimationCel(layer, toClearEarliest, erase = true) || changed
                    }
                }
            }
        } finally {
            ReverieCoreBridge.endUndoMacro()
        }
        if (changed && !anim.isPlaying) {
            ReverieCoreBridge.flushOnionSkinCaches()
        }
        syncAnimationFromNative()
        if (changed) {
            val maxValid = maxOf(0, anim.length - 1)
            if (anim.currentTime > maxValid) {
                val remainingTimes = anim.keyframeCache[layer].orEmpty()
                val clampedTime = remainingTimes.lastOrNull() ?: maxValid
                ReverieCoreBridge.setAnimationCurrentTime(clampedTime, false)
                if (!anim.isPlaying) ReverieCoreBridge.flushOnionSkinCaches()
                anim.currentTime = clampedTime
            }
        }
    }
}

/** 批量复制选中的关键帧 (紧接在其后追加并推挤后续帧) */
internal fun PaintViewModel.animationBatchDuplicateSelected(
    layerIndex: Int,
) {
    val selected = anim.selectedFrames.sorted()
    if (layerIndex < 0 || selected.isEmpty()) return
    val times = anim.keyframeCache[layerIndex].orEmpty()
    if (times.isEmpty()) return

    val lastSelected = selected.last()
    val count = selected.size
    val lastSelectedIdx = times.indexOf(lastSelected)
    val spanAfter = if (lastSelectedIdx >= 0 && lastSelectedIdx + 1 < times.size) {
        times[lastSelectedIdx + 1] - times[lastSelectedIdx]
    } else 1

    val insertBase = lastSelected + spanAfter
    val totalSpan = (insertBase - selected.first()).coerceAtLeast(count)

    runCore(after = {
        syncAnimationFromNativeAfter()
        val newSelected = (0 until count).map { insertBase + (selected[it] - selected.first()) }.toSet()
        anim.selectedFrames = newSelected
    }) {
        ReverieCoreBridge.beginUndoMacro(getString(R.string.undo_action_batch_copy_keyframes))
        try {
            // 先将 insertBase 之后的所有原关键帧向后推挤 totalSpan 格
            for (t in times.filter { it >= insertBase }.reversed()) {
                ReverieCoreBridge.moveKeyframe(layerIndex, t, t + totalSpan)
            }
            // 逐个复制选中的帧
            for (t in selected) {
                val offset = t - selected.first()
                ReverieCoreBridge.copyKeyframe(layerIndex, t, insertBase + offset)
            }
        } finally {
            ReverieCoreBridge.endUndoMacro()
        }
    }
}

/** 批量调整选中帧的曝光时长 (每个选中帧增加/减少 delta 帧, 整体顺延推挤) */
internal fun PaintViewModel.animationBatchAdjustExposure(
    layerIndex: Int,
    delta: Int,
) {
    val selected = anim.selectedFrames.sorted()
    if (layerIndex < 0 || delta == 0 || selected.isEmpty()) return
    val times = anim.keyframeCache[layerIndex].orEmpty()
    if (times.isEmpty()) return

    val newTimes = times.toMutableList()
    var cumulativeShift = 0
    val lastHold = anim.lastFrameHold[layerIndex] ?: 1

    for (i in times.indices) {
        val t = times[i]
        newTimes[i] = (times[i] + cumulativeShift).coerceAtLeast(if (i > 0) newTimes[i - 1] + 1 else 0)
        if (selected.contains(t)) {
            val curSpan = if (i + 1 < times.size) times[i + 1] - times[i] else lastHold
            val finalSpan = (curSpan + delta).coerceAtLeast(1)
            val diff = finalSpan - curSpan
            cumulativeShift += diff
        }
    }

    val lastSelected = selected.lastOrNull()
    val isLastSelected = lastSelected == times.lastOrNull()
    val updatedHold = if (isLastSelected) (lastHold + delta).coerceAtLeast(1) else lastHold

    rearrangeKeyframesMacro(layerIndex, times, newTimes, getString(R.string.undo_action_batch_adjust_exposure)) {
        if (updatedHold != lastHold) {
            anim.lastFrameHold = anim.lastFrameHold + (layerIndex to updatedHold)
            runCore {
                ReverieCoreBridge.animationSetLastFrameHold(layerIndex, updatedHold, true)
            }
        }
        val updatedSelected = selected.mapNotNull { oldT ->
            val idx = times.indexOf(oldT)
            if (idx in newTimes.indices) newTimes[idx] else null
        }.toSet()
        anim.selectedFrames = updatedSelected
    }
}

/** 设置关键帧色标 (0=无, 1=原画/Key-橙红, 2=中割/Breakdown-群青, 3=草稿/Guide-青绿) */
internal fun PaintViewModel.animationSetKeyframeTag(
    layerIndex: Int,
    time: Int,
    tag: Int,
) {
    if (layerIndex < 0 || time < 0) return
    val key = frameThumbKey(layerIndex, time)
    val old = anim.keyframeTags
    anim.keyframeTags = if (tag == 0) old - key else old + (key to tag)
    runCore(after = { syncAnimationFromNativeAfter() }) {
        ReverieCoreBridge.animationSetKeyframeTag(layerIndex, time, tag)
    }
}

/** 自动中割 (Auto In-betweening): 在两帧之间依据 Chamfer 距离场生成中间帧 */
internal fun PaintViewModel.animationGenerateInbetween(
    layerIndex: Int,
    timeA: Int,
    timeB: Int = -1,
    targetTime: Int = -1,
    t: Float = 0.5f,
    onDone: (Boolean) -> Unit = {},
) {
    val times = anim.keyframeCache[layerIndex].orEmpty()
    val curIdx = times.indexOf(timeA)
    val actualB = if (timeB >= 0) timeB else {
        if (curIdx in times.indices && curIdx + 1 < times.size) times[curIdx + 1] else -1
    }
    if (layerIndex < 0 || timeA < 0 || actualB < 0 || timeA == actualB) {
        onDone(false)
        return
    }

    if (actualB == timeA + 1 && targetTime < 0) {
        // 两关键帧紧邻: 自动推挤后方关键帧 1 帧以插入中割帧
        val curHold = if (curIdx in times.indices && curIdx + 1 < times.size) times[curIdx + 1] - times[curIdx] else (anim.lastFrameHold[layerIndex] ?: 1)
        animationRippleResizeFrame(layerIndex, timeA, curHold + 1) {
            val updatedTimes = anim.keyframeCache[layerIndex].orEmpty()
            val newCurIdx = updatedTimes.indexOf(timeA)
            val newB = if (newCurIdx in updatedTimes.indices && newCurIdx + 1 < updatedTimes.size) updatedTimes[newCurIdx + 1] else timeA + 2
            val mid = (timeA + newB) / 2
            runCore(after = {
                syncAnimationFromNativeAfter()
                animationSeek(mid)
                onDone(true)
            }) {
                ReverieCoreBridge.animationGenerateInbetween(layerIndex, timeA, newB, mid, t)
            }
        }
        return
    }

    val actualTarget = if (targetTime >= 0) targetTime else (timeA + actualB) / 2
    runCore(after = {
        syncAnimationFromNativeAfter()
        animationSeek(actualTarget)
        onDone(true)
    }) {
        ReverieCoreBridge.animationGenerateInbetween(layerIndex, timeA, actualB, actualTarget, t)
    }
}

// ============================================================
// 播放
// ============================================================

/**
 * 开始循环播放。
 *
 * 不走 runCore: 播放是连续的热路径, 每帧经 runCore 会额外绕一次主线程投递
 * (engine -> scheduleRender -> mainHandler), 在 24fps 下必然掉帧。
 * 这里直接投到 reverie-render 线程, 保持引擎调用不上 UI 线程 (铁律 2)。
 */
internal fun PaintViewModel.syncAnimationFromNativeAfter() {
    // syncAnimationFromNative 内部已保证单一写者 (非渲染线程调用会自行转投)
    syncAnimationFromNative()
    // 缩略图刷新不依赖时间轴面板是否展开: 内容同步后主动催一次
    mainHandler.post { refreshFrameThumbs() }
}

// ============================================================
// 前景 / 背景帧: 图层级的"动画豁免"
//
// 引擎侧**没有任何像素操作**。Krita 的 hold 语义下, 一个没有多关键帧的图层本就
// 从第 0 帧一直持续到无穷 —— 也就是说"常驻所有帧"这个效果引擎里本来就成立。
// 这里要做的只有三件事: 把它挪到正确的位置、记下标记、把下标写进文档资源。
// ============================================================

/** 当前所有图层的 id, 下标与 vm.layers 对齐。只能在 reverie-render 线程调用。 */
private fun currentLayerIds(): List<Long> =
    (0 until ReverieCoreBridge.layerCount()).map { ReverieCoreBridge.layerId(it) }

/** 把标记下标写进 .revp 资源 (随工程持久化)。 */
private fun storeLayerMarker(
    asset: String,
    index: Int,
) {
    ReverieCoreBridge.storeRevAsset(asset, AnimationLayerOps.encodeMarkerIndex(index).toByteArray())
}

/**
 * 清除标记。
 *
 * 必须写**空数组**而不是写 -1: 存进去的是十进制文本, 写 -1 会被
 * [AnimationLayerOps.encodeMarkerIndex] 夹成 0, 回读时就成了"第 0 层是背景",
 * 反而凭空造出一个标记。
 */
private fun clearLayerMarker(asset: String) {
    ReverieCoreBridge.storeRevAsset(asset, ByteArray(0))
}

/** 读回标记下标; 无标记或内容损坏时返回 -1。 */
private fun readLayerMarker(asset: String): Int =
    runCatching {
        AnimationLayerOps.decodeMarkerIndex(ReverieCoreBridge.revAssetBytes(asset)?.decodeToString())
    }.getOrDefault(-1)

/**
 * 标记层还必须是个"单帧层"。
 *
 * 帧数为 0 的是从没开过动画的静态层 —— 它天然跨所有帧显示, 正是最标准的背景层, 必须放行
 * (引擎侧 keyframeCount 对没有关键帧通道的层返回 0)。帧数为 1 也放行。
 * 超过 1 就是会动的动画层了, 那种层还在时间轴上画成一条贯穿的带就是骗人的。
 *
 * 设置时已经拦过一道 (animationSetLayerMarker), 这里是兜底 —— 帧的增删有太多入口
 * (帧菜单、批量栏、自动中割、导入序列), 防线放在同步这一层才不用一个个去堵。
 */
private fun PaintViewModel.markerLayerStillHolds(layerIndex: Int): Boolean =
    layerIndex >= 0 && ReverieCoreBridge.keyframeCount(layerIndex) <= 1

/**
 * 前景/背景标记的校验与回读, 在每次引擎状态同步后调用 (reverie-render 线程)。
 *
 * 维持一条不变量: **文档资源里有标记 ⟺ 内存里有标记**。
 * 设置时写、取消时清空, 两者始终同进同退, 于是回读可以做成无状态的 ——
 * 内存里没有而文档里有, 就说明是刚打开工程; 内存里有而图层已不在, 就两边一起清。
 *
 * 回读时把文档里的**下标**换算成 layerId: 下标会随图层增删重排漂移, id 不会
 * (同一次运行内), 所以内存里一律用 id 定位, 只在读写文档时换算成下标。
 */
private fun PaintViewModel.syncAnimationLayerMarkers() {
    // 快速通道: 没有任何标记、这份文档也已经探测过, 就一次 JNI 都不发。
    // 本函数挂在每次引擎同步之后, 不加这道闸的话, 没用前景/背景帧的人
    // 每次帧操作都要多付"图层数"次 JNI (currentLayerIds) —— 白给的负担。
    val hasMarker = anim.backgroundLayerId != AnimationLayerOps.NO_LAYER ||
        anim.foregroundLayerId != AnimationLayerOps.NO_LAYER
    if (!hasMarker && anim.markerProbeDone) return

    val ids = currentLayerIds()

    // ---- 背景 ----
    run {
        val cur = anim.backgroundLayerId
        val idx = AnimationLayerOps.indexOfLayerId(ids, cur)
        var resolved: Long = AnimationLayerOps.NO_LAYER
        when {
            // 图层还在: 把文档里的下标刷新成当前值 (重排/增删后下标会漂)
            idx >= 0 && markerLayerStillHolds(idx) -> {
                resolved = cur
                if (idx != anim.backgroundMarkerIndex) {
                    storeLayerMarker(AnimationLayerOps.ASSET_BACKGROUND, idx)
                    anim.backgroundMarkerIndex = idx
                }
            }
            // 图层还在, 但已经不是单帧层了: 常驻语义失效, 摘掉标记
            idx >= 0 -> {
                anim.backgroundMarkerIndex = -1
                clearLayerMarker(AnimationLayerOps.ASSET_BACKGROUND)
            }
            // 图层被删了: 两边一起清, 不留孤儿标记
            cur != AnimationLayerOps.NO_LAYER -> {
                anim.backgroundMarkerIndex = -1
                clearLayerMarker(AnimationLayerOps.ASSET_BACKGROUND)
            }
            // 内存里没有: 尝试从文档回读 (打开工程后首次同步会走到这里)
            else -> {
                val saved = readLayerMarker(AnimationLayerOps.ASSET_BACKGROUND)
                val id = AnimationLayerOps.layerIdAt(ids, saved)
                if (id != AnimationLayerOps.NO_LAYER) {
                    resolved = id
                    anim.backgroundMarkerIndex = saved
                } else if (saved >= 0) {
                    // 存的下标已经越界 (图层被删过): 清掉, 否则每次同步都白查一遍
                    clearLayerMarker(AnimationLayerOps.ASSET_BACKGROUND)
                }
            }
        }
        anim.backgroundLayerId = resolved
        anim.backgroundLayerIndex = AnimationLayerOps.indexOfLayerId(ids, resolved)
    }

    // ---- 前景 ----
    run {
        val cur = anim.foregroundLayerId
        val idx = AnimationLayerOps.indexOfLayerId(ids, cur)
        var resolved: Long = AnimationLayerOps.NO_LAYER
        when {
            idx >= 0 && markerLayerStillHolds(idx) -> {
                resolved = cur
                if (idx != anim.foregroundMarkerIndex) {
                    storeLayerMarker(AnimationLayerOps.ASSET_FOREGROUND, idx)
                    anim.foregroundMarkerIndex = idx
                }
            }
            // 同上: 多帧了就不再是常驻层
            idx >= 0 -> {
                anim.foregroundMarkerIndex = -1
                clearLayerMarker(AnimationLayerOps.ASSET_FOREGROUND)
            }
            cur != AnimationLayerOps.NO_LAYER -> {
                anim.foregroundMarkerIndex = -1
                clearLayerMarker(AnimationLayerOps.ASSET_FOREGROUND)
            }
            else -> {
                val saved = readLayerMarker(AnimationLayerOps.ASSET_FOREGROUND)
                val id = AnimationLayerOps.layerIdAt(ids, saved)
                if (id != AnimationLayerOps.NO_LAYER) {
                    resolved = id
                    anim.foregroundMarkerIndex = saved
                } else if (saved >= 0) {
                    clearLayerMarker(AnimationLayerOps.ASSET_FOREGROUND)
                }
            }
        }
        anim.foregroundLayerId = resolved
        anim.foregroundLayerIndex = AnimationLayerOps.indexOfLayerId(ids, resolved)
    }

    // 探测过了: 之后再同步, 只要仍然没有标记就可以直接返回
    anim.markerProbeDone = true
}

/**
 * 把 [layerIndex] 设为动画背景 ([toFront] = false) 或前景 ([toFront] = true)。
 *
 * 位置规则来自引擎: 图层下标 0 是 Krita 的不可移动背景层, 所以
 * "最底"只能表达成"移到索引 0 之上" (moveLayerAbove(idx, 0)),
 * "最顶"是 moveLayerAbove(idx, -1)。
 */
internal fun PaintViewModel.animationSetLayerMarker(
    layerIndex: Int,
    toFront: Boolean,
) {
    if (layerIndex < 0) return
    var toastRes = 0
    runCore(
        after = {
            if (toastRes != 0) showActionToast(toastRes)
            syncAnimationFromNativeAfter()
        },
    ) {
        val ids = currentLayerIds()
        val id = AnimationLayerOps.layerIdAt(ids, layerIndex)
        if (id == AnimationLayerOps.NO_LAYER) {
            toastRes = R.string.anim_marker_toast_gone
            return@runCore
        }
        if (ReverieCoreBridge.layerLocked(layerIndex)) {
            toastRes = R.string.anim_marker_toast_locked
            return@runCore
        }
        // 常驻层的语义是"跨所有帧显示同一份内容", 所以它必须是单帧层。
        // 多帧层在播放时会动, 若还把它在时间轴上画成一条贯穿的带, 就是骗人的。
        if (ReverieCoreBridge.keyframeCount(layerIndex) > 1) {
            toastRes = R.string.anim_marker_toast_multi_frame
            return@runCore
        }
        // 同一层不能既是背景又是前景: 撞了就先把另一侧摘掉
        val conflicting = if (toFront) anim.backgroundLayerId else anim.foregroundLayerId
        if (conflicting == id) {
            if (toFront) {
                anim.backgroundLayerId = AnimationLayerOps.NO_LAYER
                anim.backgroundMarkerIndex = -1
                anim.backgroundLayerIndex = -1
                clearLayerMarker(AnimationLayerOps.ASSET_BACKGROUND)
            } else {
                anim.foregroundLayerId = AnimationLayerOps.NO_LAYER
                anim.foregroundMarkerIndex = -1
                anim.foregroundLayerIndex = -1
                clearLayerMarker(AnimationLayerOps.ASSET_FOREGROUND)
            }
        }
        // 摆位置。索引 0 自己移不动, 但它本来就在最底, 不需要移;
        // layerIndex == 1 也已经贴在背景层上方, 同样不必移。
        // 移动失败就不能继续记标记 —— 位置没到位却显示成常驻层, 那是假的。
        if (layerIndex > 0) {
            val moved = when {
                toFront -> ReverieCoreBridge.moveLayerAbove(layerIndex, -1)
                layerIndex > 1 -> ReverieCoreBridge.moveLayerAbove(layerIndex, 0)
                else -> true
            }
            if (!moved) {
                toastRes = R.string.anim_marker_toast_move_failed
                return@runCore
            }
        }
        // 移动会改变下标, 所以重新解析一次再记; 记 id 不记下标。
        val newIds = currentLayerIds()
        val newIndex = AnimationLayerOps.indexOfLayerId(newIds, id)
        if (toFront) {
            anim.foregroundLayerId = id
            anim.foregroundLayerIndex = newIndex
            if (newIndex >= 0) {
                storeLayerMarker(AnimationLayerOps.ASSET_FOREGROUND, newIndex)
                anim.foregroundMarkerIndex = newIndex
            }
            toastRes = R.string.anim_marker_toast_foreground
        } else {
            anim.backgroundLayerId = id
            anim.backgroundLayerIndex = newIndex
            if (newIndex >= 0) {
                storeLayerMarker(AnimationLayerOps.ASSET_BACKGROUND, newIndex)
                anim.backgroundMarkerIndex = newIndex
            }
            toastRes = R.string.anim_marker_toast_background
        }
    }
}

/** 取消动画背景 ([toFront] = false) 或前景 ([toFront] = true) 标记。只清标记, 不动图层位置。 */
internal fun PaintViewModel.animationClearLayerMarker(toFront: Boolean) {
    runCore(
        after = {
            showActionToast(R.string.anim_marker_toast_cleared)
            syncAnimationFromNativeAfter()
        },
    ) {
        if (toFront) {
            anim.foregroundLayerId = AnimationLayerOps.NO_LAYER
            anim.foregroundMarkerIndex = -1
            anim.foregroundLayerIndex = -1
            clearLayerMarker(AnimationLayerOps.ASSET_FOREGROUND)
        } else {
            anim.backgroundLayerId = AnimationLayerOps.NO_LAYER
            anim.backgroundMarkerIndex = -1
            anim.backgroundLayerIndex = -1
            clearLayerMarker(AnimationLayerOps.ASSET_BACKGROUND)
        }
    }
}

// ============================================================
// 帧缩略图: 时间轴帧块内的画面预览
// ============================================================

/**
 * 帧缩略图位图尺寸 (px), **7:5** 与帧格固定比例一致 —— 引擎侧
 * KeepAspectRatio 后正好铺满位图, UI 侧按位图比例画进帧格不变形。
 * 单张 RGBA8888 约 80KB, 512 张上限 ≈ 41MB, 仍在可控范围。
 */
internal const val FRAME_THUMB_W = 168
internal const val FRAME_THUMB_H = 120

/** 帧缩略图缓存上限 (张)。超出时丢弃最旧的, 避免长时间作画后 OOM。 */
private const val MAX_FRAME_THUMBS = 512

/** 缩略图竞态重试次数上限 (达到上限后接受当前结果, 防止死循环)。 */
private const val MAX_THUMB_RETRIES = 4

/** (图层, 帧号) -> 缓存键 */
internal fun frameThumbKey(
    layerIndex: Int,
    time: Int,
): Long = (layerIndex.toLong() shl 32) or (time.toLong() and 0xFFFFFFFFL)

/**
 * 把时间轴当前可见的帧渲染成缩略图。
 *
 * 在 reverie-render 线程上批量完成 (一次投递渲染多帧, 避免逐帧跨线程往返);
 * 渲染出的 Bitmap 通过 mainHandler 交回 UI 状态。引擎侧另有按 (图层, 帧号)
 * 的二级缓存, 所以重复请求同一帧几乎零成本。
 *
 * 代际号 [AnimationState.thumbGen] 与引擎 keyframeThumbGen() 对齐: 代际变化
 * (笔画落笔 / 关键帧增删改) 时既有的位图全部作废, 需要重取; 代际未变时
 * 屏幕外的旧位图保留, 这样就地平移不会反复重渲染。
 */
/** 16x16 网格采样判断位图是否全透明 (竞态检测用, 非热路径) */
private fun isBitmapTransparent(bmp: Bitmap): Boolean {
    val w = bmp.width
    val h = bmp.height
    for (gy in 0 until 16) {
        for (gx in 0 until 16) {
            val x = (gx * w) / 16
            val y = (gy * h) / 16
            if ((bmp.getPixel(x, y) ushr 24) > 8) return false
        }
    }
    return true
}

internal fun PaintViewModel.refreshFrameThumbs() {
    if (!anim.enabled || (!anim.showThumbnails && anim.storyboard.cues.isEmpty())) return
    // 调用频率是重点排查对象: 手势期间如果这个函数每秒被调上百次, 说明
    // 视口参数又漏进了某个 effect 的 key (2026-09-15 踩过这个坑)
    PerfTrace.tick("thumbs.refreshCalls", 1000L)

    if (PerfTrace.enabled) {
        android.util.Log.d(
            "ReveriePerf",
            "thumbs.enter enabled=${anim.enabled} show=${anim.showThumbnails} cache=${anim.keyframeCache.size} mode=${anim.timelineViewMode}",
        )
    }
    val cache = anim.keyframeCache
    // 关键帧缓存还没建立 (面板刚打开 / 首次同步尚未落地) 时,
    // 先催一次引擎同步再退出。LaunchedEffect 会在 revision 自增后重跑。
    if (cache.isEmpty()) {
        syncAnimationFromNative()
        return
    }

    val fw = anim.frameWidthPx
    if (fw <= 0f) return
    val scroll = anim.scrollPx
    val viewportPx = anim.viewportWidthPx

    // 可见帧范围多留一屏余量, 小幅平移不必重新渲染。
    // 网格视图里帧格是无间隙等距排列 (节距 = frameW, 左缘锚点), 与
    // AnimationTimelinePanel 的绘制公式保持一致, 否则首尾会少取帧。
    val step = fw
    val firstFrame: Int
    val lastFrame: Int
    if (anim.timelineViewMode == TimelineViewMode.TIMELINE && viewportPx > 0f) {
        val margin = viewportPx * 0.5f
        firstFrame = ((scroll - margin) / step).toInt().coerceAtLeast(0)
        lastFrame = ((scroll + viewportPx + margin) / step).toInt().coerceAtLeast(firstFrame)
    } else {
        // 翻书/摄影表不写多轨视口参数: 以播放头为中心取窗口, 否则首块缩略图永远不渲染
        firstFrame = (anim.currentTime - 6).coerceAtLeast(0)
        lastFrame = anim.currentTime + 14
    }

    // 引擎代际在渲染线程读一次, 决定既有位图能否复用
    val currentGen = anim.thumbGen
    val existing = anim.frameThumbs
    val emptySnapshot = anim.emptyKeyframes
    val retrySnapshot = HashMap<Long, Int>()
    for ((k, tries) in anim.thumbRetry) {
        val li = (k ushr 32).toInt()
        val t = (k and 0xFFFFFFFFL).toInt()
        if (cache[li]?.contains(t) == true) {
            retrySnapshot[k] = tries
        }
    }
    val retryAdd = HashMap<Long, Int>()
    val retryDone = HashSet<Long>()

    // 收集可见范围内的所有 (图层, 帧); 是否需要真正渲染留到渲染线程按代际判断
    val visible = ArrayList<Pair<Int, Int>>()
    for ((layerIndex, times) in cache) {
        val prior = times.lastOrNull { it <= firstFrame }
        if (prior != null && prior !in firstFrame..lastFrame) {
            visible.add(layerIndex to prior)
        }
        for (t in times) {
            if (t < firstFrame || t > lastFrame) continue
            visible.add(layerIndex to t)
        }
    }
    // 保底: 小项目 (<=64 关键帧) 全量入列, 任何一格都不受视口窗口数学影响;
    // 大项目仍走窗口 + 每轨首帧/播放头活动帧保底
    val totalKeys = cache.values.sumOf { it.size }
    if (totalKeys <= 64) {
        visible.clear()
        for ((layerIndex, times) in cache) {
            for (t in times) visible.add(layerIndex to t)
        }
    } else {
        for ((layerIndex, times) in cache) {
            times.firstOrNull()?.let { visible.add(layerIndex to it) }
            val active = times.lastOrNull { it <= anim.currentTime }
            if (active != null) visible.add(layerIndex to active)
        }
    }
    for (k in retrySnapshot.keys) {
        visible.add((k ushr 32).toInt() to (k and 0xFFFFFFFFL).toInt())
    }
    if (visible.isEmpty()) return

    runCore(after = {}) {
        val gen = ReverieCoreBridge.keyframeThumbGen()
        val sameGen = gen == currentGen
        // 取走"精准失效"脏帧 (落笔 / 帧增删改 / 复制)。这些高频路径不再
        // bump 全局代际, 所以代际一致时除了脏帧之外全部照常复用 ——
        // 旧实现里每抬一笔就把所有图层所有帧的缩略图全部重渲染一遍。
        val dirtyArr = ReverieCoreBridge.takeDirtyKeyframeThumbs()
        val dirty = HashSet<Long>(dirtyArr.size / 2)
        var di = 0
        while (di + 1 < dirtyArr.size) {
            dirty.add(frameThumbKey(dirtyArr[di], dirtyArr[di + 1]))
            di += 2
        }
        val merged = HashMap<Long, Bitmap>(existing)
        var rendered = 0
        var failed = 0
        // 脏帧内容已变: 先把 UI 侧旧位图剔掉。在可见范围内的脏帧由下面的
        // 循环重渲染; 不在范围内的 (用户滚走了) 也要保证滚回来时不命中
        // stale 旧图 —— 引擎缓存条目已被 dirtyKeyframeThumb 删除, 这里
        // 丢掉 UI 侧副本后, 下次进入视口自然走渲染。
        if (dirty.isNotEmpty()) merged.keys.removeAll(dirty)
        for ((layerIndex, time) in visible) {
            val key = frameThumbKey(layerIndex, time)
            if (key in retryAdd || key in retryDone) continue
            // 代际一致且不是脏帧时沿用旧位图, 只在内容变了以后重画
            if (sameGen && key !in dirty && key !in retrySnapshot && merged[key]?.isRecycled == false) continue
            val bmp = Bitmap.createBitmap(FRAME_THUMB_W, FRAME_THUMB_H, Bitmap.Config.ARGB_8888)
            if (ReverieCoreBridge.renderKeyframeThumb(layerIndex, time, bmp)) {
                if (PerfTrace.enabled) {
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    val nz = px.count { (it ushr 24) > 8 }
                    android.util.Log.d("ReveriePerf", "thumb layer=$layerIndex time=$time nonzero=$nz")
                }
                val hasContent = key !in emptySnapshot
                if (hasContent && isBitmapTransparent(bmp)) {
                    val prevTries = retrySnapshot[key] ?: 0
                    if (prevTries < MAX_THUMB_RETRIES) {
                        // 竞态: 笔画像素尚未落盘 → 不缓存透明结果, 进重试集合延迟重刷
                        retryAdd[key] = prevTries + 1
                        bmp.recycle()
                        failed++
                    } else {
                        // 达到重试上限: 接受当前结果并退出重试, 避免死循环
                        retryDone.add(key)
                        merged[key] = bmp
                        rendered++
                    }
                } else {
                    retryDone.add(key)
                    merged[key] = bmp
                    rendered++
                }
            } else {
                failed++
                bmp.recycle()
            }
        }
        // 代际未变、没有新渲染、也没有脏帧剔留: 无需回写, 避免无谓重组
        // (dirty 非空时 merged 已被修改, 必须回写让 UI 侧丢掉旧位图)
        if (sameGen && rendered == 0 && dirty.isEmpty() && retryAdd.isEmpty() && retryDone.isEmpty()) return@runCore

        val snapshot =
            if (merged.size <= MAX_FRAME_THUMBS) {
                merged
            } else {
                // 超限时只保留当前视图范围内的, 丢弃平移过去的旧帧。
                // **必须 recycle 被丢弃的位图**: ARGB_8888 的 168x120 一张约
                // 80KB, 不回收的话平移浏览长动画会持续吃掉几十 MB 堆,
                // 直到 GC 介入才回收 —— 表现为"用一会儿就卡一下"。
                // 回收前排掉还在新快照里被引用的那些 (同一 key 的位图可能同时
                // 出现在 merged 和 keep 里)。
                val keep = HashMap<Long, Bitmap>()
                for ((layerIndex, time) in visible) {
                    val k = frameThumbKey(layerIndex, time)
                    merged[k]?.let { keep[k] = it }
                }
                for ((k, bmp) in merged) {
                    if (!keep.containsKey(k) && !bmp.isRecycled) {
                        bmp.recycle()
                    }
                }
                keep
            }
        // 位图 -> ImageBitmap 包装在这里一次性建好。
        //
        // 为什么不在绘制里现包: `Bitmap.asImageBitmap()` 每次调用都新建一个
        // AndroidImageBitmap 包装对象, 而绘制循环每个帧槽都要 drawImage、
        // 手势期间还每帧重画 —— 等于每秒产生成百上千个短命对象喂给 GC。
        //
        // 复用判据必须是**位图实例同一** (用 identity 比较), 只看 key 会错:
        // 同一 (图层, 帧号) 重新渲染后会换成新 Bitmap 实例, 沿用旧包装就会
        // 画到那张已废弃的旧图上。
        val prevByKey = anim.frameThumbImages
        val prevBitmaps = anim.frameThumbBitmapsForImages
        val images = HashMap<Long, ImageBitmap>(snapshot.size)
        val bitmapsForImages = HashMap<Long, Bitmap>(snapshot.size)
        for ((k, bmp) in snapshot) {
            val cached = prevByKey[k]
            val sameBitmap = prevBitmaps[k] === bmp
            images[k] = if (cached != null && sameBitmap) cached else bmp.asImageBitmap()
            bitmapsForImages[k] = bmp
        }
        mainHandler.post {
            anim.thumbRetry.keys.retainAll(retrySnapshot.keys)
            anim.thumbRetry.putAll(retryAdd)
            anim.thumbRetry.keys.removeAll(retryDone)
            val maxTries = anim.thumbRetry.values.maxOrNull() ?: 0
            if (maxTries > 0) {
                val delayMs = when {
                    maxTries <= 1 -> 120L
                    maxTries == 2 -> 250L
                    else -> 500L
                }
                mainHandler.postDelayed({ refreshFrameThumbs() }, delayMs)
            }
            anim.thumbGen = gen
            anim.frameThumbs = snapshot
            anim.frameThumbImages = images
            anim.frameThumbBitmapsForImages = bitmapsForImages
        }
    }
}
