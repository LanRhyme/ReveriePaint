/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPermission.kt - 插件细粒度权限枚举与风险分级 (纯 Kotlin, 无 Android 依赖)
 */
package com.reverie.paint.model.plugin

/**
 * 权限风险等级: HIGH 级权限在安装/首次启用时必须经用户显式确认
 */
enum class PluginPermissionRisk {
    LOW,
    HIGH,
}

/**
 * 插件可声明的细粒度权限
 *
 * 默认全部拒绝: 沙盒 Host API 只放行 manifest 中显式声明且用户已确认的权限
 */
enum class PluginPermission(
    val wireName: String,
    val risk: PluginPermissionRisk,
) {
    /** 读取文档元数据 (宽高/DPI/名称) */
    DOCUMENT_META("document_meta", PluginPermissionRisk.LOW),

    /** 读取图层树元数据与图层像素 */
    LAYER_READ("layer_read", PluginPermissionRisk.LOW),

    /** 新建/重命名/分组/合并/删除图层, 提交滤镜与像素写回 */
    LAYER_WRITE("layer_write", PluginPermissionRisk.HIGH),

    /** 读取选区状态与掩码 */
    SELECTION_READ("selection_read", PluginPermissionRisk.LOW),

    /** 修改选区 (全选/反选/羽化/形状选区等) */
    SELECTION_WRITE("selection_write", PluginPermissionRisk.HIGH),

    /** 读取色板列表与颜色 */
    PALETTE_READ("palette_read", PluginPermissionRisk.LOW),

    /** 写入色板 (资源包渐变/图案导入亦复用此权限, 见 docs/PLUGIN-SYSTEM.md §2.5) */
    PALETTE_WRITE("palette_write", PluginPermissionRisk.HIGH),

    /** 修改画布尺寸/裁剪 (协同期间被策略禁止) */
    CANVAS_WRITE("canvas_write", PluginPermissionRisk.HIGH),

    /** 触发导出 (必须经用户 SAF 确认目标位置) */
    EXPORT("export", PluginPermissionRisk.HIGH),

    /** 网络访问 (默认无网络; 声明后仍需用户确认) */
    NETWORK("network", PluginPermissionRisk.HIGH),

    /** 读取协同房间只读视图 (在线成员/光标/图层归属/事件), 不含任何写操作 */
    COLLAB_READ("collab_read", PluginPermissionRisk.LOW),

    /** 新建/修改/删除笔刷预设 (只影响用户笔刷库, 不动内置出厂预设) */
    BRUSH_WRITE("brush_write", PluginPermissionRisk.HIGH),

    /** 读写手写笔/数位板行为设置 (压感曲线/倾角/侧键映射等) */
    STYLUS_WRITE("stylus_write", PluginPermissionRisk.HIGH),

    /**
     * 运行 ONNX 端侧推理 (model.*)。
     *
     * 高危: 宿主会按插件包内 reverie-models 清单声明的 URL 下载模型到应用私有目录并在本机执行,
     * 推理结果可经 model.apply 一次性写回图层。模型本体不进插件包, 插件传不了任意路径/张量。
     */
    MODEL_INFER("model_infer", PluginPermissionRisk.HIGH),

    /**
     * 让用户用系统文件选择器选文件 / 选保存位置, 并读写这些字节 (file.*)。
     *
     * 高危: 目标位置永远由用户在 SAF 确认; 插件拿不到 URI, 也拿不到任何文件系统能力。
     * 它是"字节进 / 字节出"的通用通道 —— 解析什么格式、怎么转换全在插件侧。
     */
    FILE_IO("file_io", PluginPermissionRisk.HIGH),

    /** 插件私有的应用级 blob 工作区 (workspace.*): 暂存 / 缓存 / 中间产物, 与文档无关, 插件之间互相不可见 */
    WORKSPACE("workspace", PluginPermissionRisk.LOW),

    /**
     * 跨插件消息总线 (bus.emit / bus.poll)。
     *
     * 高危: 这是插件之间**唯一的共享通道** —— 一条消息发出去, 任何声明订阅该主题的插件都能读到字节。
     * 宿主只做"投递字节 + 订阅主题", 不理解也不校验内容语义; 主题还必须在 manifest 的
     * bus.publish / bus.subscribe 里显式声明 (权限与主题声明两者都要), 未声明的一律拒绝。
     */
    PLUGIN_BUS("plugin_bus", PluginPermissionRisk.HIGH),
    ;

    val isHighRisk: Boolean get() = risk == PluginPermissionRisk.HIGH

    companion object {
        private val byWire = entries.associateBy { it.wireName }

        fun fromWire(value: String): PluginPermission? = byWire[value.trim().lowercase()]

        /**
         * 解析权限声明列表; 出现未知权限名时返回 null (fail-closed, 拒绝整个 manifest)
         */
        fun parseSet(values: List<String>): Set<PluginPermission>? {
            val result = linkedSetOf<PluginPermission>()
            for (v in values) {
                val p = fromWire(v) ?: return null
                result.add(p)
            }
            return result
        }
    }
}