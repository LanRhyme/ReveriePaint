/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * Data models shared across the painting UI.
 * The complete Krita built-in tool set, grouped the way Krita's toolbox
 * groups them. Brush-family tools (BRUSH / ERASER / SMUDGE) reuse the brush
 * panel; the rest carry their own tool-option panel.
 */
enum class ToolGroup {
    BRUSH,
    FILL,
    SHAPES,
    SELECTION,
    TRANSFORM,
    VIEW,
    OTHER,
}

enum class Tool(
    val id: String,
    val group: ToolGroup,
) {
    // Brush family: share the brush panel (Krita's FreehandBrush tools)
    BRUSH("brush", ToolGroup.BRUSH),
    ERASER("eraser", ToolGroup.BRUSH),
    SMUDGE("smudge", ToolGroup.BRUSH),

    // Fill family
    FILL("fill", ToolGroup.FILL),
    ENCLOSE_FILL("enclose_fill", ToolGroup.FILL),
    GRADIENT("gradient", ToolGroup.FILL),

    // Shape tools (Krita's shape tools)
    SHAPES("shapes", ToolGroup.SHAPES),

    // Selection tools (Krita's selection tools)
    SELECT_RECT("select_rect", ToolGroup.SELECTION),
    SELECT_ELLIPSE("select_ellipse", ToolGroup.SELECTION),
    SELECT_POLYGON("select_polygon", ToolGroup.SELECTION),
    LASSO("lasso", ToolGroup.SELECTION),
    MAGICWAND("magicwand", ToolGroup.SELECTION),
    SELECT_SIMILAR("select_similar", ToolGroup.SELECTION),

    // Transform tools
    TRANSFORM("transform", ToolGroup.TRANSFORM),
    CROP("crop", ToolGroup.TRANSFORM),

    // Other tools
    PICKER("picker", ToolGroup.OTHER),
    TEXT("text", ToolGroup.OTHER),
    LIQUIFY("liquify", ToolGroup.OTHER),
    MEASURE("measure", ToolGroup.OTHER),
    PAN("pan", ToolGroup.VIEW),
    ZOOM("zoom", ToolGroup.VIEW),
    REFERENCE("reference", ToolGroup.VIEW),
    MIXING_PALETTE("mixing_palette", ToolGroup.VIEW),
    SHORTCUT("shortcut", ToolGroup.VIEW),
    QUICK_BRUSH("quick_brush", ToolGroup.VIEW),
    QUICK_COLOR("quick_color", ToolGroup.VIEW),
    QUICK_OKLCH("quick_oklch", ToolGroup.VIEW),
    QUICK_LAYER("quick_layer", ToolGroup.VIEW),
    DRAWING_GUIDE("drawing_guide", ToolGroup.OTHER),
    SYMMETRY("symmetry", ToolGroup.OTHER),
    PERSPECTIVE("perspective", ToolGroup.OTHER),
    PANEL("panel", ToolGroup.OTHER),
    PLUGIN("plugin", ToolGroup.OTHER),
    ;

    companion object {
        fun fromId(id: String): Tool = entries.find { it.id == id } ?: BRUSH
        fun fromIdOrNull(id: String): Tool? = entries.find { it.id == id }

        /** Built-in toolbar entries, including unpinned tools. Guides share one entry, plugins have their own. */
        internal val toolbarEntries: List<Tool> by lazy {
            entries.filter { it != SYMMETRY && it != PERSPECTIVE && it != PLUGIN }
        }

        /** Built-in tools that can be switched directly via toolId (excludes view toggles & guide popups). */
        val switchableBuiltIn: List<Tool> by lazy {
            entries.filter { tool ->
                tool != PLUGIN &&
                    tool.group != ToolGroup.VIEW &&
                    tool != DRAWING_GUIDE &&
                    tool != SYMMETRY &&
                    tool != PERSPECTIVE
            }
        }
    }
}

/**
 * 绘画主界面上按下系统返回键/返回手势时的兜底行为。
 *
 * 仅在 BackHandler 链把所有浮层 (面板 / 对话框 / 变换 / 工具切换) 都消费完之后才生效,
 * 因此这三个值只描述"画布处于干净状态时按返回"的结果:
 * - [NONE] 无行为: 忽略返回, 防止误触退出画布 (历史默认)
 * - [OPEN_SETTINGS] 弹出设置面板
 * - [EXIT] 退出画布 (有未保存修改时仍走保存确认流程)
 *
 * `id` 用于 SharedPreferences 持久化, 非法/历史脏值由 [fromId] 回退到 [NONE]。
 */
enum class BackKeyAction(
    val id: String,
) {
    NONE("none"),
    OPEN_SETTINGS("open_settings"),
    EXIT("exit"),
    ;

    companion object {
        fun fromId(id: String?): BackKeyAction = entries.find { it.id == id } ?: NONE
    }
}

/**
 * 界面动效速度档位：
 * - [NORMAL]: 标准 (1.0x / ~200ms)，保持莫兰迪柔和微动效
 * - [FAST]: 极速 (0.45x / ~90ms)，面板展开收起在 0.1s 以内，保障极速绘画心流
 * - [OFF]: 关闭 (0x / 瞬时)，彻底消除等待与重绘开销
 */
enum class UiAnimationSpeed(
    val id: String,
) {
    NORMAL("normal"),
    FAST("fast"),
    OFF("off"),
    ;

    companion object {
        fun fromId(id: String?): UiAnimationSpeed = entries.find { it.id == id } ?: NORMAL
    }
}

/** 套索操作模式: 0: 自由描画, 1: 折线, 2: 自由描画与折线 (多次操作) */
object LassoSubMode {
    const val FREEHAND = 0
    const val POLYLINE = 1
    const val HYBRID = 2
}

/** 蒙版类型定义 (对齐 ReverieCore::MaskType) */
object LayerMaskType {
    const val TRANSPARENCY = 0
    const val FILTER = 1
    const val TRANSFORM = 2
    const val SELECTION = 3
}

// Matches reverie::ink::Action.
enum class VectorInkMode(val id: Int) {
    DRAW(0), TRIM(1), JOIN(2), WIDEN(3), NARROW(4), ERASE(5)
}

/** 图层节点类型定义 (对齐 ReverieCore::NodeType) */
object LayerNodeType {
    const val PAINT = 0
    const val GROUP = 1
    const val FILL = 2
    const val ADJUSTMENT = 3
    const val VECTOR = 4
    const val CLONE = 5
    const val STROKE = 6
    const val TRANSPARENCY_MASK = 10
    const val FILTER_MASK = 11
    const val TRANSFORM_MASK = 12
    const val SELECTION_MASK = 13

    fun isMask(nodeType: Int): Boolean = nodeType in 10..13
}

/** Brush preset: name + default size + softness-ish hint */
data class BrushPreset(
    val name: String,
    val size: Double,
)

/** A saved project or stack (画集) entry */
data class Project(
    val name: String,
    val width: Int = 0,
    val height: Int = 0,
    val dpi: Int = 300,
    val filePath: String = "",
    val previewPath: String = "",
    val strokeCount: Int = 0,
    val elapsedSeconds: Long = 0L,
    val createdTime: Long = 0L,
    val lastModified: Long = 0L,
    val layerCount: Int = 1,
    val selectedLayerIndex: Int = -1,
    val colorMode: String = "RGB 8-bit",
    val fileSize: Long = 0L,
    val isFolder: Boolean = false,
    val folderPath: String = "",
    val items: List<Project> = emptyList(),
    /** Whether the project file embeds a drawing-process recording (回放可用). */
    val hasRecording: Boolean = false,
    /** Whether this project is an auto-saved recovery draft (自动保存草稿 / 异常退出恢复). */
    val isAutoSaved: Boolean = false,
    /** Associated master project file path if this is an autosave draft */
    val masterFilePath: String = "",
    /** Whether the project is an animation canvas (含动画时间轴, meta.layers[].animated) */
    val isAnimation: Boolean = false,
    /** Whether this project is the chosen cover artwork for its parent folder */
    val isFolderCover: Boolean = false,
    /** Whether this artwork originated from / participated in P2P collaborative painting */
    val isCollab: Boolean = false,
    val collabRoomCode: String = "",
    val isInfiniteCanvas: Boolean = false,
) {
    /** Infinite preview pixels describe the ink, while width and height describe the initial frame. */
    internal val fitsPreview: Boolean
        get() = if (isFolder) items.firstOrNull()?.isInfiniteCanvas == true else isInfiniteCanvas

    internal fun previewAspect(previewWidth: Int?, previewHeight: Int?, fallback: Float = 1f): Float {
        if (fitsPreview) {
            if (previewWidth == null || previewHeight == null) return fallback
            if (previewWidth <= 0 || previewHeight <= 0) return fallback
            return previewWidth.toFloat() / previewHeight
        }
        return if (width > 0 && height > 0) width.toFloat() / height else fallback
    }
}

/** A canvas size preset for the create page */
data class CanvasPreset(
    val name: String,
    val width: Int,
    val height: Int,
)

/** A snapshot in the persistent recent auto-save history */
data class AutoSaveSnapshot(
    val id: String,
    val fileName: String,
    val displayName: String,
    val masterPath: String,
    val timestamp: Long,
    val strokeCount: Int,
    val layerCount: Int,
    val fileSize: Long,
    val thumbPath: String,
    val isEmergency: Boolean = false,
)

/**
 * 圈涂 (Enclose and Fill) 区域过滤模式, 映射 Krita 的 KisEncloseAndFillPainter::RegionSelectionMethod
 */
enum class EncloseFillRegionMode(
    val id: Int,
    val methodValue: Int,
) {
    ALL(0, 0), // SelectAllRegions (默认: 仅参考最外层闭合线条，忽略内层线条直接填充整块区域)
    TRANSPARENT(1, 2), // SelectRegionsFilledWithTransparent (仅透明区域: 细分参考内层线条)
    SPECIFIC_COLOR(2, 1), // SelectRegionsFilledWithSpecificColor (特定颜色)
    EXCEPT_SPECIFIC_COLOR(3, 4); // SelectAllRegionsExceptFilledWithSpecificColor (排除特定颜色)

    companion object {
        fun fromId(id: Int): EncloseFillRegionMode = entries.find { it.id == id } ?: ALL
    }
}
