/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginMethodPermissions.kt - host.invoke 方法 → 权限门控全表 (纯 Kotlin, 无 Android 依赖)
 *
 * 背景: 权限门控原本散在两处 —— 分发层 (core/PaintViewModelPluginScript.kt 的大 when) 与
 * 各能力域 provider (core/plugin/PluginHost*.kt 的方法表)。错一个就是越权, 而没有任何测试能发现,
 * 因此把"方法名 → 该方法自身要求的权限"集中成一张可被单测穷举核对的表。
 *
 * 语义 (与源码门控一一对应, 改动任一侧必须同步另一侧):
 * - value = 该方法**自身**在入口处 require 的权限; 未授权时宿主返回 permission denied。
 * - value = null = 该方法**不额外要求权限**, 由它转发的目标自行门控:
 *   - jobs.after / jobs.cancel: 定时重入/取消本插件自己的任务, 到点重入时仍按目标方法自身的权限
 *     与协同门控校验 (插件已停用/卸载则不派发); jobs.* 另被 JobScheduler 禁止再排。
 *   - panel.open / dialog.open: 只是让宿主打开插件自己声明的控件树/参数面板, 不新增任何能力。
 *   - store.get / store.set: 插件私有 KV (键/值/总量三重配额), 不触碰文档与用户数据。
 *
 * 不在本表内: 宿主内部诊断通道 `__log` (分发层在查 provider 注册表**之前**早退, 无权限门控,
 * 且 JobScheduler 禁止排 `__` 前缀的方法), 由 PluginMethodPermissionsTest 单独断言其存在与缺席。
 *
 * 本表是**说明性快照**, 不参与运行时分发: 真正的门控仍以源码为准, 由
 * PluginMethodPermissionsTest 做"源码 ↔ 表"双向一致性扫描 (漏方法/多方法/门控不符都会红)。
 */
package com.reverie.paint.model

import com.reverie.paint.model.plugin.PluginPermission

/**
 * 表的声明式来源 (保留重复项, 让单测能断言"方法名唯一"; 派生出的 Map 会静默折叠重复键)。
 */
internal val PLUGIN_METHOD_PERMISSION_ENTRIES: List<Pair<String, PluginPermission?>> = listOf(

    // ---------------------------------------------------------------- 分发层 when (PaintViewModelPluginScript.kt)
    // ---- 只读查询 ----
    "document.info" to PluginPermission.DOCUMENT_META,
    "layers.list" to PluginPermission.LAYER_READ,
    "selection.info" to PluginPermission.SELECTION_READ,
    "palettes.list" to PluginPermission.PALETTE_READ,
    "colors.current" to PluginPermission.PALETTE_READ,
    "layers.info" to PluginPermission.LAYER_READ,
    "selection.list" to PluginPermission.SELECTION_READ,
    "events.poll" to PluginPermission.DOCUMENT_META,
    "events.latest" to PluginPermission.DOCUMENT_META,

    // ---- 图层结构写 ----
    "layers.create" to PluginPermission.LAYER_WRITE,
    "layers.rename" to PluginPermission.LAYER_WRITE,
    "layers.remove" to PluginPermission.LAYER_WRITE,
    "layers.setVisible" to PluginPermission.LAYER_WRITE,
    "layers.setOpacity" to PluginPermission.LAYER_WRITE,
    "layers.mergeDown" to PluginPermission.LAYER_WRITE,
    "layers.duplicate" to PluginPermission.LAYER_WRITE,
    "layers.move" to PluginPermission.LAYER_WRITE,
    "layers.group" to PluginPermission.LAYER_WRITE,
    "layers.setActive" to PluginPermission.LAYER_WRITE,
    "layers.setBlendMode" to PluginPermission.LAYER_WRITE,
    "layers.setAlphaLocked" to PluginPermission.LAYER_WRITE,
    "layers.setClipped" to PluginPermission.LAYER_WRITE,
    "layers.setLocked" to PluginPermission.LAYER_WRITE,
    "layers.setColorLabel" to PluginPermission.LAYER_WRITE,
    "layers.flip" to PluginPermission.LAYER_WRITE,
    "layers.transform" to PluginPermission.LAYER_WRITE,
    "layers.fill" to PluginPermission.LAYER_WRITE,

    // ---- 选区写 ----
    "selection.selectAll" to PluginPermission.SELECTION_WRITE,
    "selection.clear" to PluginPermission.SELECTION_WRITE,
    "selection.invert" to PluginPermission.SELECTION_WRITE,
    "selection.fromLayer" to PluginPermission.SELECTION_WRITE,
    "selection.feather" to PluginPermission.SELECTION_WRITE,
    "selection.grow" to PluginPermission.SELECTION_WRITE,
    "selection.shrink" to PluginPermission.SELECTION_WRITE,
    "selection.smooth" to PluginPermission.SELECTION_WRITE,
    "selection.save" to PluginPermission.SELECTION_WRITE,
    "selection.load" to PluginPermission.SELECTION_WRITE,
    "selection.delete" to PluginPermission.SELECTION_WRITE,

    // ---- 色板写 ----
    "palettes.create" to PluginPermission.PALETTE_WRITE,
    "palettes.rename" to PluginPermission.PALETTE_WRITE,
    "palettes.delete" to PluginPermission.PALETTE_WRITE,
    "colors.set" to PluginPermission.PALETTE_WRITE,

    // ---- 像素/滤镜/历史 ----
    "filter.apply" to PluginPermission.LAYER_WRITE,
    "pixels.read" to PluginPermission.LAYER_READ,
    "pixels.write" to PluginPermission.LAYER_WRITE,
    "undo" to PluginPermission.LAYER_WRITE,
    "redo" to PluginPermission.LAYER_WRITE,

    // ---- 画布几何 (协同期间被策略禁止) / 视图态 ----
    "canvas.resize" to PluginPermission.CANVAS_WRITE,
    "canvas.crop" to PluginPermission.CANVAS_WRITE,
    "canvas.flip" to PluginPermission.CANVAS_WRITE,
    "canvas.zoomTo" to PluginPermission.DOCUMENT_META,
    "canvas.setRotation" to PluginPermission.DOCUMENT_META,
    "canvas.setMirror" to PluginPermission.DOCUMENT_META,
    "canvas.setPan" to PluginPermission.DOCUMENT_META,

    // ---- 笔刷态 (影响后续落墨, 归 layer_write) ----
    "brush.setSize" to PluginPermission.LAYER_WRITE,
    "brush.setOpacity" to PluginPermission.LAYER_WRITE,
    "brush.setFlow" to PluginPermission.LAYER_WRITE,
    "brush.setColor" to PluginPermission.LAYER_WRITE,
    "brush.selectPreset" to PluginPermission.LAYER_WRITE,

    // ---- 落盘/导出 (目标位置永远由用户在 SAF 确认) ----
    "document.save" to PluginPermission.EXPORT,
    "export.request" to PluginPermission.EXPORT,

    // ---- 无自身权限: 插件自开面板 / 私有 KV (不新增能力) ----
    "panel.open" to null,
    "dialog.open" to null,
    "store.get" to null,
    "store.set" to null,
    "store.delete" to null,
    "store.keys" to null,
    "store.clear" to null,

    // ---------------------------------------------------------------- provider: 持久化设置与面板动态图标/状态 ----
    // settings.*: 插件独立持久化设置键值与表单恢复 (仅插件自身命名空间, 无额外权限)
    // panel.setIcon / panel.setStatus: 更新插件自己声明的浮动面板图标/折叠状态 (读 workspace 时内部二次校验 WORKSPACE)
    "settings.get" to null,
    "settings.set" to null,
    "settings.getAll" to null,
    "settings.reset" to null,
    "panel.setIcon" to null,
    "panel.setStatus" to null,
    "panel.close" to null,
    "panel.list" to null,
    "panel.setBounds" to null,
    "panel.getBounds" to null,
    "dialog.close" to null,
    "ui.toast" to null,

    // ---------------------------------------------------------------- provider: 笔尖指针与追踪 (PluginHostPointer.kt) ----
    "pointer.current" to PluginPermission.DOCUMENT_META,
    "pointer.poll" to PluginPermission.DOCUMENT_META,
    "gamepad.axes.get" to PluginPermission.DOCUMENT_META,
    "gamepad.axes.poll" to PluginPermission.DOCUMENT_META,
    "shortcut.list" to PluginPermission.DOCUMENT_META,
    // Action-specific permissions are checked again in PluginShortcutPolicy.
    "shortcut.run" to PluginPermission.DOCUMENT_META,

    // ---------------------------------------------------------------- provider: 调整层与内置滤镜 (PluginHostAdjustment.kt)
    "filters.list" to PluginPermission.DOCUMENT_META,
    "filter.applyType" to PluginPermission.LAYER_WRITE,
    "filter.curves" to PluginPermission.LAYER_WRITE,
    "adjust.create" to PluginPermission.LAYER_WRITE,
    "adjust.get" to PluginPermission.LAYER_READ,
    "adjust.set" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 笔画事件 (PluginHostStroke.kt)
    "stroke.latest" to PluginPermission.LAYER_READ,
    "stroke.poll" to PluginPermission.LAYER_READ,

    // ---------------------------------------------------------------- provider: 画布叠加层 (PluginHostOverlay.kt)
    // 只在画布上方画矢量/像素块, 不写引擎像素, 故 LAYER_READ 即可
    "overlay.set" to PluginPermission.LAYER_READ,
    "overlay.clear" to PluginPermission.LAYER_READ,
    "overlay.get" to PluginPermission.LAYER_READ,

    // ---------------------------------------------------------------- provider: 笔刷预设 CRUD (PluginHostBrush.kt)
    "brush.presets.list" to PluginPermission.DOCUMENT_META,
    "brush.presets.get" to PluginPermission.DOCUMENT_META,
    "brush.presets.create" to PluginPermission.BRUSH_WRITE,
    "brush.presets.update" to PluginPermission.BRUSH_WRITE,
    "brush.presets.delete" to PluginPermission.BRUSH_WRITE,
    "brush.presets.duplicate" to PluginPermission.BRUSH_WRITE,

    // ---------------------------------------------------------------- provider: 当前笔刷引擎实时参数 (PluginHostBrushEngine.kt)
    "brush.engine.get" to PluginPermission.DOCUMENT_META,
    "brush.engine.set" to PluginPermission.BRUSH_WRITE,
    "brush.engine.outline" to PluginPermission.DOCUMENT_META,
    "brush.engine.secondaryColor" to PluginPermission.BRUSH_WRITE,

    // ---------------------------------------------------------------- provider: 动画时间轴 (PluginHostAnimation.kt)
    "animation.info" to PluginPermission.LAYER_READ,
    "animation.setFps" to PluginPermission.LAYER_WRITE,
    "animation.setCurrentTime" to PluginPermission.LAYER_WRITE,
    "animation.setPlaybackRange" to PluginPermission.LAYER_WRITE,
    "animation.setLength" to PluginPermission.LAYER_WRITE,
    "animation.keyframes.list" to PluginPermission.LAYER_READ,
    "animation.keyframe.add" to PluginPermission.LAYER_WRITE,
    "animation.keyframe.remove" to PluginPermission.LAYER_WRITE,
    "animation.onionSkin.get" to PluginPermission.LAYER_READ,
    "animation.tracks.list" to PluginPermission.LAYER_READ,
    "animation.exposure.list" to PluginPermission.LAYER_READ,
    "animation.storyboard.get" to PluginPermission.LAYER_READ,
    "animation.audio.list" to PluginPermission.LAYER_READ,
    "animation.camera.list" to PluginPermission.LAYER_READ,
    "animation.cycles.list" to PluginPermission.LAYER_READ,
    "animation.keyframe.move" to PluginPermission.LAYER_WRITE,
    "animation.keyframe.copy" to PluginPermission.LAYER_WRITE,
    "animation.onionSkin.set" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 变换与按颜色选区 (PluginHostTransform.kt)
    "transform.perspective" to PluginPermission.LAYER_WRITE,
    "transform.warp" to PluginPermission.LAYER_WRITE,
    "selection.color.contiguous" to PluginPermission.SELECTION_WRITE,
    "selection.color.similar" to PluginPermission.SELECTION_WRITE,

    // ---------------------------------------------------------------- provider: 导出编码器 (PluginHostExport.kt)
    "export.encode" to PluginPermission.EXPORT,

    // ---------------------------------------------------------------- provider: 网络与后台任务 (PluginHostNet.kt)
    "net.fetch" to PluginPermission.NETWORK,
    "net.request" to PluginPermission.NETWORK,
    "net.stream" to PluginPermission.NETWORK,
    "net.result" to PluginPermission.NETWORK,
    "net.cancel" to PluginPermission.NETWORK,
    // 定时重入/取消本插件自己的任务: 到点仍按目标方法自身的权限与协同门控校验
    "jobs.after" to null,
    "jobs.cancel" to null,
    // 定时重入插件**自己的脚本入口** (新沙盒执行 manifest 已声明的入口); 入口内 host.invoke 仍按各方法自身门控
    "jobs.afterScript" to PluginPermission.DOCUMENT_META,

    // ---------------------------------------------------------------- provider: 手写笔设置 (PluginHostStylus*.kt)
    "stylus.settings.get" to PluginPermission.DOCUMENT_META,
    "stylus.setPressureCurve" to PluginPermission.STYLUS_WRITE,
    "stylus.setSpeedPressure" to PluginPermission.STYLUS_WRITE,
    "stylus.setPrediction" to PluginPermission.STYLUS_WRITE,
    "stylus.setFeedback" to PluginPermission.STYLUS_WRITE,
    "stylus.setCursor" to PluginPermission.STYLUS_WRITE,
    "stylus.setPenMode" to PluginPermission.STYLUS_WRITE,
    "stylus.setButton" to PluginPermission.STYLUS_WRITE,

    // ---------------------------------------------------------------- provider: 多文档只读 (PluginHostDocument.kt)
    "document.list" to PluginPermission.DOCUMENT_META,

    // ---------------------------------------------------------------- provider: 文本图层 (PluginHostText.kt)
    "text.get" to PluginPermission.LAYER_READ,
    "text.set" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 协同只读视图 (PluginHostCollab.kt)
    // 全部只读: 不含任何写操作; 事件流是宿主侧非破坏性派生流, 不触碰引擎的排空式出站队列
    "collab.state" to PluginPermission.COLLAB_READ,
    "collab.layers" to PluginPermission.COLLAB_READ,
    "collab.cursors" to PluginPermission.COLLAB_READ,
    "collab.events" to PluginPermission.COLLAB_READ,

    // ---------------------------------------------------------------- provider: 渐变与图案填充 (PluginHostFill.kt)
    // 图案只认插件自己包内、manifest.pattern 清单显式声明的 .png; 宿主图案库与包外文件均不可达
    "fill.gradient" to PluginPermission.LAYER_WRITE,
    "fill.pattern" to PluginPermission.LAYER_WRITE,
    "fill.patterns" to PluginPermission.LAYER_READ,

    // ---------------------------------------------------------------- provider: 图层蒙版 (PluginHostMask.kt)
    "mask.add" to PluginPermission.LAYER_WRITE,
    "mask.remove" to PluginPermission.LAYER_WRITE,
    "mask.invert" to PluginPermission.LAYER_WRITE,
    "mask.apply" to PluginPermission.LAYER_WRITE,
    "mask.status" to PluginPermission.LAYER_READ,

    // ---------------------------------------------------------------- provider: 图层补充能力 (PluginHostLayerExtras.kt)
    "layers.extras.struct" to PluginPermission.LAYER_READ,
    "layers.extras.findByUuid" to PluginPermission.LAYER_READ,
    "layers.extras.setAlphaInherited" to PluginPermission.LAYER_WRITE,
    "layers.extras.setPassThrough" to PluginPermission.LAYER_WRITE,
    "layers.extras.moveOut" to PluginPermission.LAYER_WRITE,
    "layers.extras.stamp" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 大画布局部贴图 (PluginHostLayerStamp.kt)
    "layers.stampImage" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 工程内嵌资产 (PluginHostAsset.kt)
    // 键强制落在 reverie.anim.plugin.<pluginId>.* 命名空间, 插件互相不可见, 也碰不到用户音频/动画标记
    "asset.list" to PluginPermission.DOCUMENT_META,
    "asset.read" to PluginPermission.DOCUMENT_META,
    "asset.write" to PluginPermission.CANVAS_WRITE,

    // ---------------------------------------------------------------- provider: 插件 dab 级笔迹 (PluginHostStrokeDraw.kt)
    // 插件给出每个墨点的文档像素坐标, 引擎用当前笔刷逐点落墨; 一笔 = 一个撤销步, 与用户笔迹互斥
    "stroke.draw.begin" to PluginPermission.LAYER_WRITE,
    "stroke.draw.add" to PluginPermission.LAYER_WRITE,
    "stroke.draw.end" to PluginPermission.LAYER_WRITE,
    "stroke.draw.cancel" to PluginPermission.LAYER_WRITE,
    "stroke.draw.path" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 视图保持态与视图态快照 (PluginHostView.kt)
    // 只写宿主既有的旋转/抓手保持态标志与只读视图态, 不碰像素/文档/撤销, 与 canvas.zoomTo 同风险归 document_meta
    "view.holdRotate" to PluginPermission.DOCUMENT_META,
    "view.holdPan" to PluginPermission.DOCUMENT_META,
    "view.get" to PluginPermission.DOCUMENT_META,

    // ---------------------------------------------------------------- provider: ONNX 模型管理 (PluginHostModel.kt)
    // 模型只按插件自己 models.json 清单里的 name 下载, 插件没有任何按路径/URI 取模型的入口;
    // 下载必须过 声明大小 / sha256 / protobuf magic + 含 graph / 不得引用 external data 四道卡口
    "model.list" to PluginPermission.MODEL_INFER,
    "model.fetch" to PluginPermission.MODEL_INFER,
    "model.infer" to PluginPermission.MODEL_INFER,
    "model.result" to PluginPermission.MODEL_INFER,
    "model.cancel" to PluginPermission.MODEL_INFER,
    "model.apply" to PluginPermission.MODEL_INFER,

    // ---------------------------------------------------------------- provider: 手势屏蔽与当前工具 (PluginHostGesture.kt)
    // 屏蔽只在**武装阶段**生效 (长按根本不 post longPressRunnable, 不打断在途笔画), 派发阶段只兜底其它触发器;
    // 不改默认绑定、不加任何设置项, 表为空时读路径零分配早退。条目按 pluginId 记账, 插件互相不可见
    "gesture.suppress" to PluginPermission.STYLUS_WRITE,
    "gesture.unsuppress" to PluginPermission.STYLUS_WRITE,
    "gesture.suppressed" to PluginPermission.STYLUS_WRITE,
    // 只读当前工具 id (主线程读 Compose 快照状态), 不含任何写操作
    "tool.current" to PluginPermission.DOCUMENT_META,
    "tool.list" to PluginPermission.DOCUMENT_META,
    "tool.select" to PluginPermission.DOCUMENT_META,

    // ---------------------------------------------------------------- provider: 非笔刷工具选项与辅助参考线 (PluginHostToolOptions.kt)
    "tool.options.get" to PluginPermission.DOCUMENT_META,
    "tool.options.set" to PluginPermission.LAYER_WRITE,
    "guide.get" to PluginPermission.DOCUMENT_META,
    "guide.set" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 色板与剪贴板扩展 (PluginHostExtras.kt)
    "palettes.addColor" to PluginPermission.PALETTE_WRITE,
    "palettes.removeColor" to PluginPermission.PALETTE_WRITE,
    "colors.recent" to PluginPermission.PALETTE_READ,
    "selection.copy" to PluginPermission.SELECTION_WRITE,
    "selection.cut" to PluginPermission.SELECTION_WRITE,
    "selection.paste" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 图层只读查询 (PluginHostLayerQuery.kt)
    // 一次返回整棵图层树 (含 parent/children 与全部标志), 图层缩略图与内容包围盒
    "layers.tree" to PluginPermission.LAYER_READ,
    "layers.thumbnail" to PluginPermission.LAYER_READ,
    "layers.bounds" to PluginPermission.LAYER_READ,

    // ---------------------------------------------------------------- provider: 图层批量属性与入组 (PluginHostLayerBatch.kt)
    // 每个属性写完都做引擎回读复核, 不符即回滚并进 rejected (修掉既有"void setter 无条件 ok(true)"的假成功)
    "layers.setProps" to PluginPermission.LAYER_WRITE,
    "layers.moveIntoGroup" to PluginPermission.LAYER_WRITE,

    // ---------------------------------------------------------------- provider: 插件私有工作区 (PluginHostWorkspace.kt)
    // 应用级 blob 存储, 与文档无关; key 过 sha256 才落盘, 插件参数影响不到路径; 插件之间互相不可见
    "workspace.put" to PluginPermission.WORKSPACE,
    "workspace.get" to PluginPermission.WORKSPACE,
    "workspace.list" to PluginPermission.WORKSPACE,
    "workspace.delete" to PluginPermission.WORKSPACE,

    // ---------------------------------------------------------------- provider: 通用文件字节通道 (PluginHostFile.kt)
    // 目标位置永远由用户在 SAF 确认; 插件拿不到 URI / 路径 / 持久权限, 只拿到宿主中转的字节。
    // 宿主不关心格式 —— 解析与转换全在插件侧。
    "file.pick" to PluginPermission.FILE_IO,
    "file.read" to PluginPermission.FILE_IO,
    "file.save" to PluginPermission.FILE_IO,
    "file.cancel" to PluginPermission.FILE_IO,

    // ---------------------------------------------------------------- provider: 笔刷资源与预设字节原语 (PluginHostBrushImport.kt)
    // 资源只经内容寻址 ref 绑定 (brush.resource.register -> ResourceStore.register), 插件没有传
    // "笔尖文件名"的入口; 批量一次 commit + 一次 reload + 一次 identity 扫描; 畸形 kpp 在
    // materialize 后回读复核不过即整条回滚 (引擎本身对内容不做校验, 畸形 kpp 会静默退化成 1px 废笔)
    "brush.resource.register" to PluginPermission.BRUSH_WRITE,
    "brush.resource.list" to PluginPermission.DOCUMENT_META,
    "brush.preset.import" to PluginPermission.BRUSH_WRITE,
    "brush.preset.export" to PluginPermission.DOCUMENT_META,

    // ---------------------------------------------------------------- provider: 跨插件消息总线 (PluginHostBus.kt)
    // 只投递字节 + 订阅主题, 不理解内容语义; 主题必须在 manifest 的 bus.publish / bus.subscribe 里
    // 显式声明, 未声明一律拒绝; from 恒为宿主认定的 pluginId, 插件无法伪造发送方
    "bus.emit" to PluginPermission.PLUGIN_BUS,
    "bus.poll" to PluginPermission.PLUGIN_BUS,

    // ---------------------------------------------------------------- provider: 脚本内按需 WASM 计算 (PluginHostWasm.kt)
    // 纯内存像素运算 (只处理调用方传入的 base64 RGBA 字节 + 插件自身包内 .wasm 模块), 不直接读写文档/图层
    "wasm.run" to PluginPermission.DOCUMENT_META,
)

/**
 * host.invoke 方法 → 该方法自身要求的权限 (null = 无自身权限, 由转发的目标自门控)。
 *
 * 由 [PLUGIN_METHOD_PERMISSION_ENTRIES] 派生; 重复键会被静默折叠, 唯一性由单测在 entries 上断言。
 */
internal val PLUGIN_METHOD_PERMISSIONS: Map<String, PluginPermission?> =
    PLUGIN_METHOD_PERMISSION_ENTRIES.toMap()
