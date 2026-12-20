# ReveriePaint 插件系统总览与安全架构

> 本文档面向 **插件作者** 与 **引擎维护者**，系统说明 ReveriePaint `.revplugin` 插件架构、安全边界、线程与撤销模型，以及宿主 UI 挂载规范
> 如需使用 AI 编码助手从零搭建、校验并打包插件，请配合仓库内 Skill [reverie-plugin-dev](../../.agents/skills/reverie-plugin-dev/SKILL.md)

## 文档导航

| 文档 | 内容定位 |
|---|---|
| [README.md](./README.md) | 总体架构、安全红线、线程与撤销模型、UI 入口概览（本篇） |
| [MANIFEST-AND-PACKAGING.md](./MANIFEST-AND-PACKAGING.md) | `.revplugin` 包规范、`manifest.json`、`params.json`、`models.json`、`i18n` 与压缩炸弹预算 |
| [HOST-API-REFERENCE.md](./HOST-API-REFERENCE.md) | 权限枚举与 `host.invoke` 方法表，包括手柄轴、内置快捷键、动作权限与协同限制 |
| [SCRIPT-AND-UI-GUIDE.md](./SCRIPT-AND-UI-GUIDE.md) | QuickJS 脚本开发、21 种控件树 DSL、沙盒 WebView HTML 桥、工具落笔回调、总线与异步任务、手柄映射示例 |
| [SHADER-WASM-AND-ASSETS.md](./SHADER-WASM-AND-ASSETS.md) | `filter_shader` GLES 着色器、`pixel_wasm` wasm3 协议、`resource_pack` 资源包与调试验证 |
| [PLUGIN-MARKET.md](./PLUGIN-MARKET.md) | 官方插件市场 `ReverieNook/ReveriePaint-Plugins` 索引架构、两段式安全安装与投稿流程 |
| [PLUGIN-POLICY.md](./PLUGIN-POLICY.md) | 插件许可例外、商业/资源包边界、安全合规规范与官方分发准入要求 |

---

## 1. 总体架构

```text
.revplugin (ZIP)
   └─ PluginRepository  安全解压 / 路径校验 / 注册表 (filesDir/plugins/<id>/)
        └─ PaintViewModelPlugin*  启停 / 授权 / 参数镜像 / 生命周期 (prefs 持久化)
             ├─ filter_shader  → PluginShaderRuntime (独立 EGL pbuffer + GLES2 线程)
             ├─ pixel_wasm     → PluginWasmRuntime  (wasm3 纯解释器 + 独立工作线程 + 主线程看门狗)
             ├─ script_js      → PluginScriptRuntime / PluginSurfaceSandbox / PluginStrokeSession (quickjs-ng)
             │                   └─ WebView 沙盒 UI (PluginWebViewHost + window.reverie 桥)
             └─ resource_pack  → PluginPalettePack / PluginGradientPack / PluginPatternPack / 笔刷导入管线
```

### 核心代码分层

- `app/src/main/java/com/reverie/paint/model/plugin/`（纯 Kotlin，可跑 JVM 单测，无 Android 依赖）:
  `PluginManifest`、`PluginParamSchema`、`PluginWidgetTree`、`PluginPermission`、`PluginPathGuard`、`PluginModelPack`、`PluginPalettePack`、`PluginGradientPack`、`PluginPatternPack`、`PluginMethodPermissions`
- `app/src/main/java/com/reverie/paint/core/plugin/` 与 `core/PaintViewModelPlugin*.kt`（运行时管理、沙盒宿主、能力域 Provider）:
  `PluginRepository`、`PluginScriptRuntime`、`PluginSurfaceSandbox`、`PluginStrokeSession`、`PluginShaderRuntime`、`PluginWasmRuntime`、`PluginHostMethods` 及 `PluginHost*.kt`
- `app/src/main/java/com/reverie/paint/ui/painting/plugin/`（Compose UI 宿主）:
  `PluginManagerDialog`、`PluginDetailDialog`、`PluginToolPanel`、`PluginFilterPanel`、`PluginPanelHost`、`PluginDialogHost`、`PluginWidgetRenderer`、`PluginWidgetCanvasView`、`PluginWebViewHost`、`PluginCanvasOverlay`、`PluginConsoleDialog`、`PluginExportHost`
- `app/src/main/cpp/`（C++ 原生沙盒与像素桥）:
  `ReverieCorePlugin.h`、`ReverieCorePlugin.cpp`、`ReverieCorePluginJs.cpp`、`ReverieCorePluginWasm.cpp`、`ReverieCoreFilterPlugins.cpp`、`reverie_jni_plugin.cpp`

---

## 2. 安全模型与架构铁律

1. **禁止动态加载不可控原生/字节码**: 不加载第三方 `.dex`、`.apk` 或未受控 `.so`，插件不能自绘任意 Compose UI
2. **沙盒解释器静态链入**: `quickjs-ng`（MIT）与 `wasm3`（MIT）静态编译进 `libreverie_core.so`，不新增闭包 `.so`，无 Android 14+ 动态代码加载和 `W^X` 问题，QuickJS 不链接 `quickjs-libc`，无 OS 文件系统或子进程能力
3. **默认全拒绝（Fail-Closed）与高危人工确认**:
   - 插件声明未知字段（如 `bus` 未知键、`models.json` 未知键）、未知权限名或越界值时，整份清单直接拒绝
   - 含高危权限的插件安装后默认停用，必须经用户权限确认弹窗显式同意；覆盖升级时若权限集扩大或敏感度变化，由 `PluginUpgradeAuth` 强制回落停用并待重新确认
4. **文档真身与路径隔离**:
   - 所有文档读写真身在 C++ 引擎线程，插件永远拿不到用户文件系统真实路径与 SAF `Uri`
   - SAF 导出（`export.*`）与通用文件字节通道（`file.*`）仅中转内存字节，真实位置始终由用户经系统选择器确认
   - 插件私有存储（`store.*` / `workspace.*`）按宿主认定的 `pluginId` 严格分域（`workspace` 键先经 SHA-256 散列落盘），跨插件零共享，唯一的跨插件通信通道为显式声明 `plugin_bus` 权限与主题白名单的 `bus.*`
5. **严禁污染热路径**: 任何插件能力严禁挂钩 `MotionEvent` 采样、`RecordingEvents` 或 8ms 笔画提交热路径；工具落笔回调 `PluginStrokeSession` 跑在独立派发线程与 `STROKE_CALLBACK_TOKEN` 下，落笔线程零阻塞且回调内禁止 `host.invoke`

---

## 3. 线程模型、代际守卫与撤销语义

### 3.1 线程拓扑

| 线程 | 职责 | 说明 |
|---|---|---|
| `UI Main` | Compose 渲染、触摸分发、`mainSync`/`mainRead`、看门狗定时器 | 绝不直跑重型引擎任务；`PluginWasmRuntime` 看门狗挂在主线程 Looper 防工作线程死循环堵死自身 |
| `reverie-render` | Krita 文档读写、`pixels.read`/`pixels.write`、滤镜预览与提交 | 引擎唯一写者；C++ 插件滤镜桥 `pluginShaderReadSource` / `pluginShaderWritePreview` 仅在此线程调用 |
| `reverie-plugin-gl` | Shader 离屏 EGL pbuffer + GLES2 渲染 | 与 `reverie-render` 经有界 latch 交接 |
| `reverie-plugin-wasm` | wasm3 纯解释器执行 | 无指令 fuel，4s 看门狗超时后隔离模块并回调 `onDone(null)` |
| `reverie-plugin-js` | `PluginScriptRuntime` 单次宏脚本执行 | 与 `PluginSurfaceSandbox` / `PluginStrokeSession` 各自持有独立线程与 JSContext 互斥锁 |
| `reverie-plugin-stroke-dispatch` | 工具落笔回调常驻 JS 会话 | `runToken` 锁死为哨兵值，阻断所有 `host.invoke` |
| `NetExecutors` | `net.*`、`model.*`、`file.*` 与定时重入队列派发 | 后台异步作业经专用 `jobDispatchLock` 与独立 `jobCallActive` 进入分发层 |

### 3.2 三重守卫与等待预算

- **运行令牌 (`pluginScriptRunSeq`)**: 每次脚本/控制台/控件树运行递增，Host API 同步桥在进入目标线程闭包前与闭包内复核令牌，被新运行取代时返回 `script run superseded`
- **文档代际 (`pluginDocGeneration`)**: 新建、切换文档或返回主页时递增并重置运行时会话，排队中的异步写入自动失效并返回 `document changed during script run`（`PluginHostGesture` 手势屏蔽与文档无关，切换文档时不清空）
- **授权纪元 (`authEpoch`)**: 启停、授权变更或包覆盖升级时递增，立即中止已在途的多段操作与后台定时器（打开插件列表但未发生状态变更的扫描刷新不会触发递增）
- **同步桥超时预算**:
  - 常规 Host API 引擎等待: `2500 ms` / 主线程等待: `1500 ms`
  - 像素与几何类操作（`pixels.*` / `layers.stampImage` / `layers.flip` / `layers.transform` 等）引擎等待放宽至 `8000 ms`
  - JS 沙盒默认 `eval 5000 ms` / `call 10000 ms` / QuickJS 堆上限 `32 MiB`（常驻面板与落笔会话为 `16 MiB`）、栈上限 `1 MiB`

### 3.3 撤销与会话互斥

- **滤镜插件会话**: 走引擎 `beginFilterPreviewMulti` → 预览写回（latest-state-wins）→ `commitFilterMulti`（压入单步撤销）或 `cancelFilterMulti`（回滚备份），与内置滤镜共享 `m_filterBackups` 备份表且严格互斥
- **脚本写操作**: 变更像素/图层结构的操作包在单步撤销宏内（`beginUndoMacro`/`endUndoMacro`），并调用 `syncLayersFromNative` 同步 UI 状态镜像；协同画布下按 `ensureCollabEditTargetsEditable` 与 C++ `collabCanEditLayerIndex` 逐层拒绝不可编辑图层
- **视口/UI 状态类**: `canvas.zoomTo` / `setRotation` / `setMirror`、`layers.setActive`、`layers.setLocked`、`layers.setColorLabel`、`brush.*` 与调色板 CRUD 不进入文档撤销栈

---

## 4. 宿主 UI 入口与交互集成

- **插件管理、插件市场与详情**:
  - 主页设置 → 工具组 → 「插件管理」子页；绘画页设置 → 高级 → 「插件管理」对话框
  - 顶部「插件市场」按钮弹出 `PluginMarketDialog`（对接 `ReverieNook/ReveriePaint-Plugins` `index.json`，支持自定义源、README 预览、兼容校验、两段式确认与进度条下载安装）
  - 卡片点击打开「插件详情对话框」，分栏展示元信息、`README.md` Markdown 文档、动作与独立持久化「设置」标签页及权限列表
  - 批量「全部启用」支持高危权限插件队列式顺序确认，低风险插件立即启用
- **插件滤镜**: 滤镜页一级分类末尾「插件滤镜」，支持 `params.json` 参数实时预览、重置、取消与确认应用
- **独立工具 (`tools[]`)**: 仅已启用且授权的 `script_js` 插件可声明独立工具；激活后底部渲染同款玻璃胶囊 `ToolFloatPanel`，支持独立参数文件与可选实时落笔回调 `stroke`
- **悬浮面板 (`panels[]`) 与对话框 (`dialogs[]`)**:
  - 悬浮面板最多同时打开两个，占用 `UiPanelSlot.PLUGIN_PANEL_A/B`，接入孔径保护、运笔 50% 避让与可折叠 46dp 悬浮球
  - 内容支持三种形态（按优先级）: ① `html`（沙盒 WebView） ② `params`（声明式参数表单） ③ 脚本控件树（16 MiB 常驻沙盒 `PluginSurfaceSandbox` + 21 种控件节点 + 输入聚焦自动挂载 `TextInputGuard` 防快捷键误删图层）
- **主页小组件 (`homeWidgets[]`)**:
  - `script_js` 插件最多声明 8 个主页小组件；内容支持控件树入口 `entry`（`surface == "home_widget"`）或沙盒 WebView `html`（固定 `height`），HTML 优先
  - 小组件与内建主页卡片共用 `home_card_layout` 布局（键 `plugin:<pluginId>:<widgetId>`），在主页「编辑布局」的「已隐藏卡片」托盘中添加，支持与内建卡片一起自由拖拽排序与隐藏；同时可见的插件小组件上限 4 个
  - 只有滚动进入视口的小组件才保留常驻沙盒；滚出视口会销毁沙盒并保留控件树缓存以稳定布局高度，HTML 小组件的 WebView 同时卸载，隐藏/离开主页则完全清理，插件停用/卸载同步隐藏并清理，覆盖升级自动刷新控件树或重载 WebView
  - 主页没有打开的文档，小组件入口只应依赖 `store.*` / `settings.*` / `palette.*` / `net.*` 等应用级能力；文档相关 `host.invoke` 可能失败或无效，须检查 `ok` 字段并做好降级
- **快捷操作与全局快捷键**: 所有启用插件的入口、动作、工具、面板、对话框及滤镜会自动注册进 `ShortcutCatalog`（`plugin_sc:<kind>:<pluginId>[:<itemId>]`）与 `QuickActionCatalog`（`plugin:<pluginId>...`），支持 manifest 内建议快捷键（低优先级兜底，不覆盖内置或用户自定义绑定）
- **脚本控制台与运行日志**: 管理页内置脚本控制台（64 KiB 输入 / 64 KiB 滚动输出，可绑定已启用脚本插件继承权限）与 `PluginDiagnostics` 运行日志（512 KiB 滚动缓冲，支持一键导出进诊断报告）
