# Host API 全量方法与权限手册

> 权威数据源: [PluginPermission.kt](../../document-core/src/commonMain/kotlin/com/reverie/paint/model/plugin/PluginPermission.kt)、[PluginMethodPermissions.kt](../../app/src/main/java/com/reverie/paint/model/PluginMethodPermissions.kt)、[PluginShortcutPolicy.kt](../../app/src/main/java/com/reverie/paint/model/PluginShortcutPolicy.kt)、`PaintViewModelPluginScript.kt` 及 `core/plugin/PluginHost*.kt`

---

## 1. 权限枚举与风险分级

高危权限（`HIGH`）安装后默认停用，启用前必须经用户确认弹窗显式授权；若覆盖升级导致新增或扩大高危权限，插件会自动停用待二次确认

| 权限值 (`wireName`) | 风险 | 覆盖能力与安全口径 |
|---|---|---|
| `document_meta` | `LOW` | 读取文档/工程列表只读元信息、视图态控制 (`zoom`/`rotation`/`mirror`/`pan`)、事件订阅、内置滤镜/笔刷列表查询、读取手柄轴、列举和分发内置动作（按动作追加权限）、定时重入脚本、按需调用包内 WASM 算子 (`wasm.run`) |
| `layer_read` | `LOW` | 读取图层树/详情/缩略图/包围盒、读取蒙版/文本/动画只读状态、读取图层像素 (`pixels.read`)、轮询笔迹、渲染画布叠加层 |
| `selection_read` | `LOW` | 读取选区状态与引擎命名选区列表 |
| `palette_read` | `LOW` | 读取色板列表与当前前景色 |
| `collab_read` | `LOW` | 读取茶绘房间成员、光标、图层归属与非破坏派生事件流 |
| `workspace` | `LOW` | 插件私有应用级 Blob 工作区 (`workspace.*`)，键经 SHA-256 散列落盘，跨插件与跨文档均安全隔离 |
| `layer_write` | `HIGH` | 图层增删改移组/合并/盖印/属性/蒙版/文本写、滤镜与调整层写回、像素写回、图层几何变换、渐变/图案填充、动画修改、笔刷态及 dab 级画笔写、撤销/重做 |
| `selection_write` | `HIGH` | 选区修改、魔棒/相似色按颜色选区、存储选区加载与删除 |
| `palette_write` | `HIGH` | 创建/重命名/删除用户色板，以及资源包色板/渐变/图案/笔刷导入 |
| `canvas_write` | `HIGH` | 画布调整大小、裁剪、整幅翻转，以及写入工程内嵌资产 (`asset.write`)；协同模式下受策略禁止 |
| `export` | `HIGH` | 保存工程 (`document.save`) 与发起导出 (`export.request` / `export.encode`)，目标路径始终由用户 SAF 确认，受协同保存策略门控 |
| `network` | `HIGH` | 发起 HTTP/HTTPS 网络请求与流式拉取 (`net.*`) |
| `brush_write` | `HIGH` | 新建/更新/删除/复制用户笔刷预设，注册自定义笔刷资源，写入当前笔刷引擎参数 |
| `stylus_write` | `HIGH` | 修改手写笔压感曲线、速度压感、预测、悬停光标、侧键映射与工具期手势屏蔽 (`gesture.*`) |
| `model_infer` | `HIGH` | 下载 `models.json` 声明的 ONNX 模型并执行端侧推理及写回 |
| `file_io` | `HIGH` | 拉起系统 SAF 选文件/选保存路径并读写内存字节 (`file.*`)，插件不可见 URI 与路径 |
| `plugin_bus` | `HIGH` | 跨插件消息总线发送与轮询 (`bus.emit` / `bus.poll`)，须同时在 manifest `bus` 字段声明主题白名单 |

---

## 2. 分发协议与通用错误码

### 2.1 调用方式

- **QuickJS**: `const res = JSON.parse(host.invoke(method, argsObject))`
- **WebView**: `const res = window.reverie.invoke(method, argsObject)` 或 `const res = await window.reverie.invokeAsync(method, argsObject)`
- **返回信封**: 成功 `{"ok": true, "value": ...}`，失败 `{"ok": false, "error": "..."}`
- 内部诊断通道 `__log` 由 `host.log(...)` 与 `console.{log,info,warn,error}` 使用，脚本不应直接 `host.invoke("__log")`

### 2.2 常见通用错误码

| 错误信息 | 含义 |
|---|---|
| `unknown plugin` | 调用方未绑定有效插件（如未绑定插件的控制台运行 `host.invoke`） |
| `permission denied: <perm>` | manifest 未声明或用户尚未授予该权限 |
| `unknown method: <name>` | 方法名不在白名单内 |
| `document changed during script run` / `document changed during plugin session` | 排队或执行期间发生文档切换/关闭 |
| `script run superseded` | 本次运行已被新运行或会话重置取代（工具落笔回调内所有 `host.invoke` 也会收到此错误） |
| `engine timeout` / `main thread timeout` | 宿主引擎线程或主线程等待超时 |
| `plugin filter session active` / `filter session active` / `transform preview active` | 与正在进行的滤镜/变换预览互斥 |
| `layer locked` / `collab readonly` / `save restricted in collab` | 图层锁定或协作房间只读/禁止保存策略拦截 |

---

## 3. 全量方法目录（按能力域）

> 说明: 参数中 `?` 表示可选；下表方法名与 `PluginMethodPermissions.kt` 保持 100% 严格一致，受单元测试 `PluginMethodPermissionsTest` 双向校验保护

### 3.1 文档、事件与视口 (`document.*`, `events.*`, `canvas.*`, `view.*`, `tool.*`)

| 方法 | 权限 | 关键参数 | 返回值与语义说明 |
|---|---|---|---|
| `document.info` | `document_meta` | — | `{width, height, name, layerCount, currentLayer, hasSelection}` |
| `document.list` | `document_meta` | — | 当前文档只读元数据与工程数量（不暴露绝对路径） |
| `document.save` | `export` | — | 复用手动保存异步落盘 `.revp`；受 `isCollabFullSaveRestricted()` 限制 |
| `export.request` | `export` | `{format}` | 支持 `png/jpg/jpeg/webp/kra/psd`，在绘画页挂载 SAF 确认宿主并拦截协同禁用或重复未确认请求 |
| `export.encode` | `export` | `{format}` | 同上语义并额外校验拒绝未支持的 `quality/loop/frameRange` 等动画参数，返回 `{format, mime, pending}` |
| `events.poll` | `document_meta` | `{since?, max?}` | 拉取 `seq > since`（默认 `0`、上限 `64`）事件列表，基线不低于本运行 `eventFloor`，`document.*` 不暴露文件名 |
| `events.latest` | `document_meta` | — | `{seq}`，便于脚本记录基线 |
| `gamepad.axes.get` | `document_meta` | — | 读取最近活动手柄的轴快照，回中后为零 |
| `gamepad.axes.poll` | `document_meta` | `{since?, max?}` | 分页读取增量，返回 `{events, seq, current, dropped}` |
| `shortcut.list` | `document_meta` | — | 按内置快捷键设置顺序返回 `{items, count}`，不包含用户的按键绑定 |
| `shortcut.run` | `document_meta` 加动作权限 | `{id, repeating?}` | 主线程分发一次内置动作，返回 `{id, dispatched:true}` |
| `pointer.current` | `document_meta` | — | 零分配快照返回当前笔尖/指针坐标与悬停/压感态 `{active, phase, hovering, canvasX, canvasY, screenX, screenY, viewportX, viewportY, pressure, tilt, orientation, toolType, primaryButton, secondaryButton, seq}` |
| `pointer.poll` | `document_meta` | `{since?, max?}` | 拉取环形追踪队列中增量指针样本（`32ms` 节流，支持 `up`/`down`/`exit` 边沿直通） |
| `canvas.resize` | `canvas_write` | `{width, height}` | `1..16384` px；协同下拒绝 |
| `canvas.crop` | `canvas_write` | `{x, y, width, height}` | 须完全落在文档范围内；协同下拒绝 |
| `canvas.flip` | `canvas_write` | `{axis?}` | `"horizontal"` \| `"vertical"`；协同下拒绝 |
| `canvas.zoomTo` | `document_meta` | `{zoom}` | `0.05..64` 倍相对适配倍率，视图锁定或手势进行中拒绝 |
| `canvas.setRotation` | `document_meta` | `{deg\|rotation}` | `-360..360` 度，以视图中心为锚旋转 |
| `canvas.setMirror` | `document_meta` | `{mirror}` | 水平视图镜像翻转开关（幂等） |
| `canvas.setPan` | `document_meta` | `{x, y}` 或相对平移 | 调整视图平移偏移 |
| `view.holdRotate` | `document_meta` | `{active}` | 置位/释放临时旋转视图保持态（停用/切文档/授权变更自动收回） |
| `view.holdPan` | `document_meta` | `{active}` | 置位/释放临时抓手平移视图保持态 |
| `view.get` | `document_meta` | — | 读取当前视口快照 `{zoom, rotationDeg, mirror, panX, panY, width, height}` |
| `tool.current` | `document_meta` | — | 返回当前激活的宿主工具状态 `{tool, isEraser, isPluginTool, pluginToolId?}` |
| `tool.list` | `document_meta` | — | 枚举可切换的内建工具（`{id, group}`）、本插件自己声明的工具（`{id, name, hasStroke}`）与当前快照 |
| `tool.select` | `document_meta` | `{tool?, pluginToolId?, eraserMode?}` | 切换内建工具、激活本插件声明的工具或开关画笔橡皮模式（文本层保护/快速形状编辑/落笔期间拒绝） |
| `tool.options.get` | `document_meta` | `{section?}` | 读取非笔刷工具选项与防抖设置（`stabilizer` / `fill` / `encloseFill` / `selection` / `gradient` / `shapes` / `liquify` / `picker` / `measure`） |
| `tool.options.set` | `layer_write` | `{section?, ...}` 或 `{stabilizer?, fill?, ...}` | 修改并持久化防抖、填充、圈涂、选区、渐变、形状、液化、取色器或标尺等工具选项，并触发 `tool.options.changed` |
| `guide.get` | `document_meta` | — | 读取绘图参考线与对称/透视/辅助绘制完整配置（`visible`, `mode`, `assistedDrawing`, `symmetry*`, `grid*`, `perspective*`, `fisheye*`） |
| `guide.set` | `layer_write` | `{visible?, mode?, assistedDrawing?, ...}` | 更新参考线显示、对称轴数/旋转/模式、网格尺寸与透视参数，并触发 `guide.changed` |

已接入的 `events.poll` / `listeners` 事件类型（均需声明 `document_meta` 权限）: `document.opened`、`document.saved`、`document.closed`、`layers.changed`、`layer.activeChanged`、`filter.committed`、`selection.changed`、`brush.changed`、`brush.sizeChanged`、`brush.opacityChanged`、`brush.flowChanged`、`color.changed`、`tool.changed`、`tool.options.changed`、`guide.changed`、`gamepad.axes.changed`、`viewport.changed`、`history.changed`、`stylus.changed`、`stylus.button`、`animation.frameChanged`、`canvas.resized`、`panel.opened`、`panel.closed`、`panel.collapsed`、`panel.boundsChanged`、`shortcut.down`、`shortcut.up`

---

#### 手柄轴与通知

仅绘画页前台窗口采样。只有启用了 `gamepad.axes.changed` 监听的插件会接管模拟摇杆移动。单独轮询轴值时，系统仍可能把未消费的摇杆移动转换成方向键。
快照包含 `seq`、`timeMs`（设备启动后的事件毫秒数）、`deviceId`（临时编号）、`neutral`、
`leftX`、`leftY`、`rightX`、`rightY`（左右摇杆，范围 `-1..1`，向上和向左为负）、
`leftTrigger` 和 `rightTrigger`（扳机，范围 `0..1`）。未上报的轴为零。未采样、失焦或断开时
`deviceId` 为 `-1`。多设备共用同一事件流，`current` 是最近活动设备的快照。
`neutral` 只表示所有轴恰好为零，请插件自行设置死区和回中阈值。

- `since` 默认 0，传入上一页的 `seq`，只取该序号之后的数据。`max` 默认 64，限制为 1 到 128。每次变化记一个样本，保留最近 128 个。
- `current` 始终反映最新状态，可能比本页最后一条事件更新。若 `dropped` 为真，游标已过期或缓冲发生覆盖，应取消连发并从 `current.seq` 重新同步。切换工程后清空缓冲并从 0 开始。
- `gamepad.axes.changed` 每 50 毫秒最多提示一次。事件总线序号和轴样本序号各自独立。沙盒忙时可能跳过通知，连发期间每次都要重读快照，读取失败立即停止。详见[脚本示例](./SCRIPT-AND-UI-GUIDE.md#6-手柄与内置快捷键)。

#### 内置动作与授权

`shortcut.list` 的每一项包含稳定的 `id`、本地化的 `name`、分类 ID `category` 和本地化的 `categoryName`，
以及 `repeat`（`none`、`fast`、`slow`）、`intervalMs`（0、50、200）、完整的 `permissions` 和当前插件是否已获得这些权限的 `granted`。
请保存 ID，显示时重新读取目录。动作数量随版本变化。授权状态不代表当前画布一定支持该动作。

- `shortcut.run` 仅接受目录中的内置 ID，拒绝动态 `plugin_sc:*`、按键字符串及任意 UI 命令。它不会模拟按键、改写绑定或调用其他插件入口。
- 基础权限是 `document_meta`。例如 `zoom_100` 只需此权限，`brush_size_inc` 和 `layer_delete` 还需 `layer_write`，`select_all` 需 `selection_write`，`cut` 同时需要两项写权限，`canvas_resize` 需 `canvas_write`，`save_document` 需 `export`。切换选区组合或采样模式会写入工具选项，需同时具备 `selection_write` 与 `layer_write`。其他动作按目录逐项授权。
- 首次触发省略 `repeating`。按住连发时传 `true`，遵守用户的自动重复开关与目录间隔。禁止连发时返回 `repeat disabled`，过快时返回 `repeat throttled`。宿主不会自动排队或启动循环。
- `dispatched:true` 表示动作已交给原生处理流程。保存、滤镜和界面动作可能异步完成或因当前图层状态不可用而提示。工具按单次切换处理。`filter_compare` 仅在滤镜对比可用时触发，500 毫秒后自动松开。
- 落笔、变换、文本输入、快捷键录制、画布调整、失焦或协同受限时可能拒绝执行。错误走标准 `{ok:false,error}` 信封。遇到拒绝请停止，避免延迟重放删除等写操作。

---

### 3.2 图层查询与编辑 (`layers.*`, `mask.*`, `text.*`, `asset.*`)

`layer.activeChanged` 在引擎切层并同步面板数据后发出。`detail` 是该次选中图层的十进制索引字符串，
与 `document.info.currentLayer` 和 `layers.*` 的 `index` 使用同一套引擎索引。背景为 `0`，
组、被折叠的子层和蒙版各自占用索引。面板只调整显示顺序，插件无需按行号换算或反转索引。
事件到达异步监听器时，用户可能已经再次切层。需要操作最新活动层时，请读取 `layers.list` 中
`current` 为 `true` 的条目。

`layers.list` 和 `layers.tree` 每次调用都从引擎独立取快照。需要层级和当前图层时，单次调用 `layers.tree` 即可。增删或重排后下标可能改变，请在同一文档内用 `uuid` 关联图层，切换文档后重新查询。独显期间，`list.visible` 表示图层自身开关，`tree` 中的 `visible` 表示独显效果。

| 方法 | 权限 | 关键参数 | 返回值与语义说明 |
|---|---|---|---|
| `layers.list` | `layer_read` | — | 扁平图层数组，含 `index/uuid/name/current/visible/locked/opacity` |
| `layers.info` | `layer_read` | `{index}` | 单层详情: `name/visible/locked/opacity/blendMode/alphaLocked/clipped/colorLabel` |
| `layers.tree` | `layer_read` | — | `{layers: [...]}`，含 `index/uuid/name/current/parentIndex/childIndices` 及图层标志 |
| `layers.thumbnail` | `layer_read` | `{index, maxEdge?}` | 单层缩略图 base64 |
| `layers.bounds` | `layer_read` | `{index}` | 单层有效像素包围盒 `{x, y, width, height, empty}` |
| `layers.extras.struct` | `layer_read` | `{index}` | 补充结构信息（节点类型、直通组/穿透标志、UUID 等） |
| `layers.extras.findByUuid` | `layer_read` | `{uuid}` | 按稳定 UUID 反查扁平图层索引与结构信息 |
| `layers.create` | `layer_write` | `{name?}` | 新建普通绘制图层并设为当前层 |
| `layers.rename` | `layer_write` | `{index, name}` | 重命名图层 |
| `layers.remove` | `layer_write` | `{index}` | 删除图层（背景层等不可删层由引擎拒绝） |
| `layers.setVisible` | `layer_write` | `{index, visible}` | 设置可见性 |
| `layers.setOpacity` | `layer_write` | `{index, opacity}` | 设置不透明度（`0..255` 或 `0..1` 按宿主口径解析） |
| `layers.mergeDown` | `layer_write` | `{index}` | 向下合并图层 |
| `layers.duplicate` | `layer_write` | `{index}` | 在源层上方复制并激活（背景层 `0` 不可复制） |
| `layers.move` | `layer_write` | `{index, toIndex}` | 移动平面索引（均须 `> 0`，防环与锁定校验） |
| `layers.moveIntoGroup` | `layer_write` | `{index, groupIndex}` | 将图层移入目标组图层 |
| `layers.extras.moveOut` | `layer_write` | `{index}` | 将图层从所属组移出至父级 |
| `layers.group` | `layer_write` | `{indices[], name?}` | 新建组并移入最多 `64` 个目标层（单步撤销） |
| `layers.setActive` | `layer_write` | `{index}` | 切换活动图层（不入撤销栈） |
| `layers.setBlendMode` | `layer_write` | `{index, mode}` | 设置混合模式 `opId` |
| `layers.setAlphaLocked` | `layer_write` | `{index, value\|locked}` | Alpha 锁定开关 |
| `layers.setClipped` | `layer_write` | `{index, value\|clipped}` | 剪切蒙版开关 |
| `layers.setLocked` | `layer_write` | `{index, value\|locked}` | 图层锁定开关（不入撤销栈，背景层与协同他人层拒绝） |
| `layers.setColorLabel` | `layer_write` | `{index, label}` | 颜色标签 `0..8`（蒙版无颜色标签，不入撤销栈） |
| `layers.setProps` | `layer_write` | `{index, props}` 或 `{indices, props}` | 按引擎索引写入图层属性并回读校验，成功的索引记入 `applied`，失败的图层回滚并记入 `rejected` |
| `layers.extras.setAlphaInherited` | `layer_write` | `{index, value}` | 组内 Alpha 继承开关 |
| `layers.extras.setPassThrough` | `layer_write` | `{index, value}` | 图层组穿透模式开关 |
| `layers.extras.stamp` | `layer_write` | `{name?}` | 可见图层盖印为新图层（合并可见投影） |
| `layers.stampImage` | `layer_write` | `{data? \| workspace?, index?, x?, y?}` | 把 PNG/WebP（Base64 的 `data` 或本插件 `workspace` key，二选一）原位合成到目标图层（`index` 缺省当前层）；单张最长边 `<= 2048` 且编码 `<= 16 MiB`，不限制画布总像素；按画布边界裁剪、不按选区裁剪，单步撤销；返回 `{index, x, y, width, height}` |
| `layers.flip` | `layer_write` | `{index?, axis?}` | 图层水平/垂直翻转 |
| `layers.transform` | `layer_write` | `{index?, scaleX?, scaleY?, shearX?, shearY?, rotationDeg?, translateX?, translateY?, originX?, originY?}` | 仿射变换（`|scale|/|shear| <= 64`、`|rotationDeg| <= 36000`、`|translate| <= 1e6`，`originX/Y < 0` 时自动取内容中心） |
| `layers.fill` | `layer_write` | `{index?, color}` | 仅针对填充层替换 `#RRGGBB` 填充色 |
| `mask.add` / `remove` / `invert` / `apply` | `layer_write` | `{index?}` | 添加/移除/反相/应用选区/透明蒙版 |
| `mask.status` | `layer_read` | `{index?}` | 查询指定层是否绑定蒙版及状态 |
| `text.get` | `layer_read` | `{index?}` | 读取文本图层内容、字号、字体、颜色等参数 |
| `text.set` | `layer_write` | `{index?, text, ...}` | 创建或更新文本图层属性并重渲染 |
| `asset.list` / `asset.read` | `document_meta` | `{key?}` | 读写工程内嵌资产，键强制隔离在 `reverie.anim.plugin.<pluginId>.*` |
| `asset.write` | `canvas_write` | `{key, data}` | 写入 `.revp` 工程内嵌动画/插件资产（协同受限拒绝） |
| `undo` / `redo` | `layer_write` | — | 单步历史回滚/重做，无可操作步时报错 |

---

### 3.3 像素读写、填充、滤镜、调整层与变形 (`pixels.*`, `fill.*`, `filter.*`, `adjust.*`, `transform.*`)

| 方法 | 权限 | 关键参数 | 返回值与语义说明 |
|---|---|---|---|
| `pixels.read` | `layer_read` | `{index?, x?, y?, width?, height?}` | 返回 `{width, height, format: "rgba8_premul", data}`（Base64 预乘 RGBA8）；单区 `<= 1M px`，文档总像素须 `<= 4M px` |
| `pixels.write` | `layer_write` | `{index?, x, y, width, height, data}` | 写入预乘 RGBA8 Base64（长度必须等于 `width * height * 4`），走滤镜三步协议成单步撤销，有选区时自动按选区裁切 |
| `wasm.run` | `document_meta` | `{module, entry?, width, height, data, params?, timeoutMs?}` | 加载本插件包内相对 `.wasm` 模块（`<= 16 MiB`，默认入口 `"process"`）处理 caller 提供的 Base64 预乘 RGBA8 缓冲；`width/height` 须为 `1..4096` 且总像素 `<= 4M px`、`params <= 64 KiB`、`timeoutMs` 默认 `2000` 夹取 `100..4000`；返回 `{width, height, format: "rgba8_premul", data}`，纯内存计算不直接触碰文档与图层 |
| `fill.patterns` | `layer_read` | — | 列出本插件 `manifest.pattern` 声明的图案条目（不可见宿主与他包文件） |
| `fill.gradient` | `layer_write` | `{index?, stops, x1, y1, x2, y2, ...}` | 在目标图层绘制渐变填充 |
| `fill.pattern` | `layer_write` | `{index?, pattern, ...}` | 使用本包内声明图案填充目标图层或选区 |
| `filter.apply` | `layer_write` | `{filterId (0..3), indices?}` | 快速内置基础滤镜（0 灰度 / 1 反相 / 2 模糊 / 3 锐化），`indices <= 64` |
| `filters.list` | `document_meta` | — | 列出全部 36 个内置引擎滤镜（`reverie-f0..35`）与 `p1..p4` 参数元信息、`requiresLut` 标记 |
| `filter.applyType` | `layer_write` | `{indices?, type, p1?, p2?, p3?, p4?}` | 应用通用引擎滤镜，`requiresLut` 类型（曲线/渐变映射）请改走 `filter.curves` / `adjust.*` |
| `filter.curves` | `layer_write` | `{indices?, r, g, b}` | 应用曲线滤镜，各通道为 `256` 字节 Base64 LUT |
| `adjust.create` | `layer_write` | `{filterType, params?, lut?}` | 创建非破坏调整层；LUT 仅接受 `768B`（曲线）或 `1024B`（渐变映射） |
| `adjust.get` | `layer_read` | `{index}` | 读取调整层当前参数与配置 |
| `adjust.set` | `layer_write` | `{index, params?, lut?}` | 修改调整层（由宿主自动抓取撤销前基线） |
| `transform.perspective` | `layer_write` | `{index?, corners...}` | 透视变换并提交单步撤销 |
| `transform.warp` | `layer_write` | `{index?, grid...}` | 网格变形，网格点数 `4..256` |

---

### 3.4 选区 (`selection.*`)

| 方法 | 权限 | 关键参数 | 返回值与语义说明 |
|---|---|---|---|
| `selection.info` | `selection_read` | — | 返回活动选区是否存在与包围盒信息 |
| `selection.list` | `selection_read` | — | `{count, total, items: [{index, id, name}]}`，过滤变换工具内部暂存项 |
| `selection.selectAll` / `clear` / `invert` | `selection_write` | — | 全选 / 清除选区 / 反选 |
| `selection.fromLayer` | `selection_write` | `{index, mode?}` | 按图层 Alpha 建选区，`mode`: `0` 替换 / `1` 相加 / `2` 相减 / `3` 相交 |
| `selection.feather` / `grow` / `shrink` / `smooth` | `selection_write` | `{radius\|px}` | `1..250` 像素并刷新蚂蚁线镜像 |
| `selection.color.contiguous` / `selection.color.similar` | `selection_write` | `{x, y, tolerance?, mode?}` | 魔棒（连通域）与相似色选区 |
| `selection.save` | `selection_write` | `{name?}` | 将当前选区存为命名选区，受引擎 `16` 条存储上限约束，返回 `{index, id}` |
| `selection.load` / `selection.delete` | `selection_write` | `{index, mode?}` | 在引擎侧同一次往返校验索引与暂存过滤并执行，不标脏图层文档 |
| `selection.copy` / `selection.cut` / `selection.paste` | `selection_write` / `layer_write` | `{name?}` | 复制或剪切当前选区到文档剪贴板，或将剪贴板内容粘贴为新图层并返回 `{index}` |

---

### 3.5 色板、笔刷、笔迹绘制与手写笔 (`palettes.*`, `colors.*`, `brush.*`, `stroke.*`, `stylus.*`, `gesture.*`)

| 方法 | 权限 | 关键参数 | 返回值与语义说明 |
|---|---|---|---|
| `palettes.list` | `palette_read` | — | 返回全部色板条目 |
| `colors.current` / `colors.recent` | `palette_read` | — | 查询当前前景色 `{"foreground": "#RRGGBB"}` 或最近使用颜色列表 `{"colors": [...]}` |
| `colors.set` | `palette_write` | `{color}` | 修改当前画布前景色，色值须严格匹配 `^#[0-9a-fA-F]{6}$`（供纯调色板插件使用，无需申请 `layer_write`） |
| `palettes.create` | `palette_write` | `{name?, colors[]}` | 创建用户色板；`colors[]` 每项须匹配 `^#[0-9a-fA-F]{6}$`、宿主自动规范化去重（上限 `256` 色），成功返回 `{"id", "name", "count"}` |
| `palettes.rename` / `delete` | `palette_write` | `{id, name?}` | 仅可修改用户色板（`userPalettes`），内置色板返回 `unknown palette` |
| `palettes.addColor` / `removeColor` | `palette_write` | `{id, color}` / `{id, index}` | 向指定用户色板追加 `#RRGGBB` 色块或按索引移除颜色，返回 `{id, count}` |
| `brush.setSize` / `setOpacity` / `setFlow` / `setColor` | `layer_write` | 对应数值 / `#RRGGBB` | 修改当前激活笔刷状态镜像并同步 UI 滑块（`setColor` 严格要求 `^#[0-9a-fA-F]{6}$`，蒙版模式下自动去饱和）；不入撤销栈 |
| `brush.selectPreset` | `layer_write` | `{id\|name}` | 按稳定 ID 或名称异步切换用户/内置预设 |
| `brush.presets.list` / `get` | `document_meta` | `{id?}` | 查询所有内置与用户笔刷预设 |
| `brush.presets.create` / `update` / `delete` / `duplicate` | `brush_write` | 预设 ID 与配置 | 仅作用于用户笔刷库，内置出厂预设只读 |
| `brush.engine.get` | `document_meta` | — | 读取当前笔刷引擎实时参数快照 |
| `brush.engine.set` | `brush_write` | 参数键值对 | 修改当前笔刷引擎实时参数 |
| `brush.engine.outline` | `document_meta` | — | 获取当前笔刷笔尖轮廓点/位图轮廓数据 |
| `brush.engine.secondaryColor` | `brush_write` | `{color}` | 修改笔刷引擎副色 |
| `brush.resource.register` | `brush_write` | `{data, type, name?}` | 经 `ResourceStore.register` 内容寻址注册笔尖/图案字节 |
| `brush.resource.list` | `document_meta` | — | 列出已注册内容寻址资源 |
| `brush.preset.import` / `export` | `brush_write` / `document_meta` | KPP 字节与元数据 | 导入（经畸形回读校验防 1px 废笔）或导出笔刷预设字节 |
| `stroke.latest` / `stroke.poll` | `layer_read` | `{since?}` | 旁路 256 容量环形缓冲，约 `32 ms` 节流，换文档自动清零 `seq` |
| `stroke.draw.begin` / `add` / `end` / `cancel` / `path` | `layer_write` | dab 点序列 `{x, y, pressure?, tiltX?, tiltY?, ...}` | 使用当前引擎笔刷逐点真实落墨，一笔合并为一个撤销步，与用户手写笔迹互斥 |
| `stylus.settings.get` | `document_meta` | — | 读取压感曲线、速度压感、预测、悬停光标、反馈与 7 品牌侧键映射 |
| `stylus.setPressureCurve` | `stylus_write` | `{preset?, points?}` | 曲线 `2..6` 点，x 升序首尾钉 `0/1`；传 `points` 自动归为自定义 preset `4`，切回预设仅传 `preset` |
| `stylus.setSpeedPressure` / `setPrediction` / `setFeedback` / `setCursor` / `setPenMode` / `setButton` | `stylus_write` | 对应设置项 | 写入设置并返回写入后的真实快照 |
| `gesture.suppress` / `unsuppress` / `suppressed` | `stylus_write` | `{tool?, trigger?, action?}` | 按工具屏蔽长按吸色等全局手势（仅在武装期拦截，各插件隔离记账，停用/卸载/升级自动清空本插件条目） |

---

### 3.6 动画、茶绘只读、画布叠加层与面板入口 (`animation.*`, `collab.*`, `overlay.*`, `panel.open`, `dialog.open`)

| 方法 | 权限 | 关键参数 | 返回值与语义说明 |
|---|---|---|---|
| `animation.info` / `animation.keyframes.list` / `animation.onionSkin.get` | `layer_read` | — | 读取帧率、总帧数、关键帧与洋葱皮引擎状态 |
| `animation.tracks.list` / `animation.exposure.list` / `animation.storyboard.get` / `animation.audio.list` / `animation.camera.list` / `animation.cycles.list` | `layer_read` | — | 只读查询动画轨道、曝光、SRT 分镜、音频、摄影机关键帧与循环段 |
| `animation.setFps` / `setCurrentTime` / `setPlaybackRange` / `setLength` | `layer_write` | 帧率 / 时间 / 范围 | 播放中或落笔中拒绝 |
| `animation.keyframe.add` / `remove` / `move` / `copy` | `layer_write` | 图层与帧索引 | 动画关键帧编辑（播放/落笔/分镜保护期拒绝） |
| `animation.onionSkin.set` | `layer_write` | 洋葱皮参数 | 修改洋葱皮配置 |
| `collab.state` / `layers` / `cursors` / `events` | `collab_read` | `{since?}` | 协同茶绘只读房间状态、图层归属、远端光标与非破坏事件流 |
| `overlay.set` / `overlay.clear` / `overlay.get` | `layer_read` | `{commands?, width?, height?, pixelsBase64?, clear?}` | 在画布上方渲染矢量/像素叠加层（文档坐标、跟随视口变换，最多 `128` 指令、`33 ms` 节流） |
| `panel.open` / `dialog.open` | 无（自开自声明入口） | `{id, anchor?, x?, y?, unit?, offsetX?, offsetY?, width?, height?, collapsed?, persist?}` | 打开自声明面板或对话框；`panel.open` 支持在 `cursor`（笔尖旁）/`center`/四角或自定义 `dp`/`ratio`/`px` 坐标处以指定尺寸打开 |
| `panel.close` / `dialog.close` | 无（自关自声明入口） | `{id?}` | 主动关闭本插件已打开的指定浮动面板或对话框（`dialog.close` 仅关闭当前插件自己的对话框并返回 `{closed}`） |
| `panel.list` | 无 | — | 枚举本插件声明的所有浮动面板及实时开闭/折叠/几何快照 `{panels: [...]}` |
| `ui.toast` | 无 | `{message}` | 在画布顶部弹出莫兰迪轻提示（限 `<= 120` 字符，适合快捷键/笔身按键/手势静默反馈） |
| `panel.setBounds` / `panel.getBounds` | 无（自改自查自声明面板） | `{id, width?, height?, anchor?, x?, y?, unit?, offsetX?, offsetY?, collapsed?, persist?, reset?}` | 运行期随时实时修改或读取面板宽高（`120..560` x `96..640 dp`）、位置与折叠态，返回 `{id, open, collapsed, width, height, x, y, viewportWidth, viewportHeight}` |
| `panel.setIcon` | 无（`workspace` 源需 `workspace`） | `{id, path?, workspace?, base64?, commands?, size?, background?, persist?, reset?}` | 动态修改插件在工具栏/折叠球展示的浮动面板图标（支持矢量绘制指令、`persist: true` 持久化或 `reset: true` 还原默认） |
| `panel.setStatus` | 无（自改自声明面板） | `{id, text?, subText?, badge?, color?, progress?, progressColor?, clear?}` | 设置浮动面板收起态圆球/自适应胶囊显示的状态文字、角标、指示色与环形进度 |

> `panel.*` / `dialog.*` 仅作用于 `panels[]` / `dialogs[]` 声明的浮动面板与对话框；`homeWidgets[]` 没有运行期开闭/尺寸接口，其渲染与刷新由主页卡片宿主管理（用户点击卡片刷新按钮时，宿主会以 `action = null` 重新调用控件树入口，对 HTML 小组件则重载 WebView）

---

### 3.7 网络、定时任务、私有存储、独立设置、工作区、文件字节通道、端侧推理与总线

| 方法 | 权限 | 关键参数 | 返回值与语义说明 |
|---|---|---|---|
| `store.get` / `store.set` | 无 | `{key, value?}` | 插件私有字符串 KV（`key <= 64B`、`value <= 8KB`、单插件总 serialized `<= 64KB`），存 prefs `plugin_store_<pluginId>` |
| `store.delete` / `store.keys` / `store.clear` | 无 | `{key}` / — / — | 按插件隔离管理私有 KV: `delete` 返回 `{deleted: bool}`、`keys` 返回已排序 `{keys: [...]}`、`clear` 清空并返回 `{cleared: int}` |
| `settings.get` / `set` / `getAll` / `reset` | 无 | `{key, value?}` | 插件独立持久化设置存储（`plugin_settings_<pluginId>`，支持 JSON 类型与 `settings.params` 默认表自动融合，变更后立即刷新详情设置页） |
| `workspace.put` / `get` / `list` / `delete` | `workspace` | `{key, data?}` | 插件私有应用级 Blob（Key 经 SHA-256 散列存文件，支持在 Widget `image` 中以 `{workspace, rev}` 引用） |
| `file.pick` / `file.read` / `file.save` / `file.cancel` | `file_io` | MIME / 文件名 / Base64 字节 | 宿主托管 SAF 选择与字节流转，插件全程拿不到文件系统路径与 URI |
| `net.fetch` | `network` | `{url, method?, headers?, body?}` | 同步有界 HTTP/HTTPS（超时 `<= 5s`、响应 `<= 4 MiB`、主线程调用直接拒绝） |
| `net.request` / `stream` / `result` / `cancel` | `network` | `{url, jobId?, offset?, ...}` | 异步网络任务，响应落 `plugin_net/<id>/<job>.bin`（上限 `32 MiB`、超时 `<= 30s`、禁 Cookie、最多 `3` 跳重定向、每插件并发 `<= 4` / 全局 `<= 12`） |
| `jobs.after` / `jobs.cancel` | 无（到点按目标权限门控） | `{delayMs, method, args?}` | 延迟 `<= 10 分钟` 触发单次宿主调用，每插件最多 `8` 个，禁止排 `jobs.*` 或 `__*` |
| `jobs.afterScript` | `document_meta` | `{delayMs, entry, args?}` | 延迟 `<= 10 分钟` 在新沙盒重入执行 manifest 中已声明的脚本入口 |
| `model.list` / `fetch` / `infer` / `result` / `cancel` / `apply` | `model_infer` | `{name, jobId?, input?...}` | 仅按 `models.json` 名称下载校验并运行 ONNX `float32` 推理，`model.apply` 将结果写回目标图层 |
| `bus.emit` / `bus.poll` | `plugin_bus` | `{topic, payload}` / `{since?}` | 向 `manifest.bus` 白名单主题广播或拉取消息，发送方 `from` 由宿主强制注入 `pluginId` |

#### 大文件选择与读取

- `file.pick({multiple: true})` 一次最多选择 16 个文件，单文件和整批均无固定字节上限。宿主分块暂存到应用私有目录，实际容量取决于设备可用空间。暂存期间会检查剩余空间，低于 16 MiB 时停止写入，单次传输超时为 30 分钟
- 用 `file.read({jobId, index, offset, maxBytes})` 查询进度并分段取回 Base64 数据。等到 `state` 为 `ready` 再处理数据，按 `nextOffset` 继续，直到 `eof` 为真。偏移量按原始字节计算，请勿用位运算截断为 32 位。每次默认读取 64 KiB，最多 1 MiB
- 原样另存大文件可调用 `file.save({jobId, index, name})`。直接传 `data` 时仍有 32 MiB 的解码后大小限制。等读取和另存都结束后，调用 `file.cancel({jobId})` 释放选取文件的暂存
- 每个插件最多保留 4 个文件作业，空闲暂存的预算为 256 MiB。新建作业时，宿主会按创建顺序清理超出预算的旧作业，跳过正在执行的作业和另存所需的源文件。选取超过 256 MiB 的文件后，建议先读完或用该 `jobId` 另存，再发起其他选取请求

---

### 3.8 `tool.options.*` 与 `guide.*` 参数键清单

`tool.options.set` 同时支持 `{ "section": "fill", "tolerance": 24 }` 单分段写法与 `{ "fill": {...}, "stabilizer": {...} }` 多分段批量写法:

| 分段 (`section`) | 可读写键及说明 |
|---|---|
| `stabilizer` | `type` (`0` 关闭 / `1` 基础 / `2` 加权 / `3` 动态笔刷 / `4` 稳定器 / `5` 像素完美)、`amount` (`0..1`)、`distanceMin` (`1..300`)、`distanceMax` (`1..300`)、`distanceLocked` (`bool`)、`smoothPressure` (`bool`)、`scalableDistance` (`bool`)、`tailAggressiveness` (`0..1`)、`weightedSpeed` (加权模式达到最小距离的速度，`0.1..10` px/ms)、`mass` 和 `drag` (动态笔刷，`0..1`)、`samples` (稳定器，`1..300` 整数)、`delay` (延迟半径，`0..100` 屏幕像素)、`finishCurve` 和 `stabilizeSensors` (`bool`) |
| `fill` | `tolerance` (`1..100`)、`sampleLayers` (`0` 当前层 / `1` 全部图层)、`expand` (`-32..64`)、`feather` (`0..32`)、`closeGap` (`0..32`)、`opacity` (`0..1`)、`compositeOp` (`"normal"` / `"multiply"` / `"screen"` / `"overlay"` / `"darken"` / `"lighten"` / `"difference"`) |
| `encloseFill` | `tolerance` (`1..100`)、`sampleLayers` (`0..1`)、`expand` (`-16..32`)、`feather` (`0..32`)、`closeGap` (`0..32`)、`regionMode` (`"all"` / `"transparent"` / `"specific_color"` / `"except_specific_color"` 或 `0..3`)、`includeContour` (`bool`)、`erase` (`bool`)、`specificColor` (`#RRGGBB` / `#AARRGGBB`) |
| `selection` | `mode` (`0` 替换 / `1` 相加 / `2` 相减 / `3` 相交)、`lassoSubMode` (`0` 自由 / `1` 折线 / `2` 混合)、`tolerance` (`1..100`)、`sampleLayers` (`0..1`)、`feather` (`0..32`)、`closeGap` (`0..32`)、`expand` (`-64..64`)、`smooth` (`0..32`) |
| `gradient` | `type` (`0` 线性 / `1` 径向 / `2` 角度)、`repeat` (`0` 无 / `1` 重复 / `2` 往返)、`reverse` (`bool`) |
| `shapes` | `strokeWidth` (`0.5..200`)、`fillMode` (`0` 描边 / `1` 填充 / `2` 描边+填充)、`keepAspect` (`bool`) |
| `liquify` | `mode` (`0..6`)、`brushSize` (`8..1000`)、`strength` (`0.05..1`)、`hardness` (`0..1`) |
| `picker` | `sampleLayers` (`0..1`) |
| `measure` | `strokeWidth` (`0.5..20`) |

`guide.get` / `guide.set` 支持字段: `visible` (`bool`)、`mode` (`"off"` / `"grid_2d"` / `"isometric"` / `"perspective"` / `"symmetry"`)、`assistedDrawing` (`bool`)、`opacity` (`0.05..1`)、`colorHex` (`#RRGGBB`)、`gridSize` (`4..512`)、`gridOffsetX` / `gridOffsetY` (`0..1`)、`gridRotationDeg` (`0..180`)、`symmetryType` (`"vertical"` / `"horizontal"` / `"rotational"` / `"kaleidoscope"`)、`symmetryCenterX` / `symmetryCenterY` (`0.01..0.99`)、`symmetryRotationDeg` (`-360..360`)、`symmetryRayCount` (`2..36`)、`symmetryRotational` (`bool`)、`perspectiveRayCount` (`6..36`)、`perspective3d` (`bool`)、`perspectiveYawDeg` (`-180..180`)、`perspectivePitchDeg` (`-85..85`)、`perspectiveRollDeg` (`-90..90`)、`perspectiveFovDeg` (`20..110`)、`perspectiveShowGround` / `perspectiveShowCube` / `perspectiveFisheye` (`bool`)、`perspectiveGridDensity` (`4..24`)、`fisheyeCenterX` / `fisheyeCenterY` / `fisheyeRadius` (`0.05..0.95`)
