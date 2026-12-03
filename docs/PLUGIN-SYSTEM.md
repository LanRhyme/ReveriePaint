# ReveriePaint 插件系统 (Plugin System)

> 面向插件作者与维护者的规范文档。架构铁律见根目录 `AGENTS.md`。
> 代码入口: `model/plugin/` (纯模型) → `core/plugin/` + `PaintViewModelPlugin*.kt` (运行时/编排) → `ui/painting/plugin/` (宿主 UI) → `app/src/main/cpp/ReverieCorePlugin.cpp` (引擎像素桥 + 沙盒)。

## 1. 总体架构

```
.revplugin (ZIP)
   └─ PluginRepository  安全解压/校验/注册表 (filesDir/plugins/<id>/)
        └─ PaintViewModelPlugins  启停/权限/参数镜像 (prefs 持久化)
             ├─ FILTER_SHADER → PluginShaderRuntime (独立 EGL pbuffer + GLES2)
             ├─ PIXEL_WASM    → PluginWasmRuntime  (wasm3 纯解释器, 专用工作线程)
             ├─ SCRIPT_JS     → PluginScriptRuntime (quickjs-ng, 内存/栈/超时上限)
             └─ RESOURCE_PACK → PluginPalettePack  (reverie-palette JSON / GIMP .gpl)
```

- **禁止外部代码直连危险边界**: 不加载第三方 `.dex`/`.apk`/未受控 `.so`; 插件不能自绘 Compose UI, 参数面板由宿主按 `params.json` 声明式渲染 (莫兰迪风格)。
- **依赖单向**: `ui/ → core/ → model/`; `model/plugin` 纯 Kotlin 可 JVM 单测。
- **文档真身在 C++**: 所有像素写回经引擎线程 (`runCore`), 预览/提交复用滤镜三步协议, 提交为单步 Krita 撤销。
- **沙盒解释器静态链入** `libreverie_core.so` (quickjs-ng MIT / wasm3 MIT, 见 `third_party/*-src/LICENSE`), 闭包不新增 `.so`, 无 Android 14+ 动态代码加载问题, 无 JIT / W^X 问题。

## 2. `.revplugin` 包规范

标准 ZIP, 根目录必须有 `manifest.json`:

```json
{
  "schemaVersion": 1,
  "id": "org.example.myfilter",
  "name": "My Filter",
  "version": "1.0.0",
  "minAppVersion": "1.12.0",
  "type": "filter_shader",
  "author": "Someone",
  "description": "…",
  "permissions": ["layer_read", "layer_write"],
  "shader": "shaders/main.frag",
  "params": "params.json",
  "icon": "icon.png",
  "i18n": { "zh-CN": "i18n/zh-CN.json" }
}
```

- `id`: 仅小写字母/数字/点/短横线/下划线, 3~128 字符, 首字符字母数字, 禁连续点与首尾点。
- `type`: `filter_shader` / `script_js` / `pixel_wasm` / `resource_pack`; 主入口字段分别为 `shader` / `script` / `wasm` / `palette`, 必填且必须真实存在于包内。
- `version` / `minAppVersion`: `x.y.z[-prerelease]`; 安装时按 `VersionComparator` 校验兼容性。
- `permissions`: 见 §4; 出现未知权限名 → 整个 manifest 拒绝 (fail-closed)。
- 所有路径字段必须通过 `PluginPathGuard.isSafeRelativePath` (禁绝对路径/`..`/反斜杠/控制字符)。
- 可选 `params.json` / `icon.png` / `i18n/<locale>.json`; 声明了就必须存在。

### 2.1 `params.json` 声明式控件

```json
{ "params": [
  { "key": "amount", "type": "float", "label": "Amount", "default": 0.5, "min": 0, "max": 1, "step": 0.01 },
  { "key": "radius", "type": "int",   "label": "Radius", "default": 4, "min": 1, "max": 64, "step": 2 },
  { "key": "invert", "type": "toggle","label": "Invert", "default": false },
  { "key": "tint",   "type": "color", "label": "Tint",   "default": "#FF8A65" },
  { "key": "mode",   "type": "select","label": "Mode",   "default": "soft",
    "options": [ { "value": "soft", "label": "Soft" }, { "value": "hard", "label": "Hard" } ] },
  { "key": "center", "type": "point2d","label": "Center","default": [0.5, 0.5], "min": [0,0], "max": [1,1] }
] }
```

- `key` 必须为 ASCII 标识符 (≤64), 全表唯一; 最多 64 个控件。
- 数值步进网格自 `min` 起算 (`min + k*step`), 越界钳制; `select` 默认值必须在选项内; `color` 仅 `#RRGGBB` / `#AARRGGBB`。
- 用户调整值以 `PluginParamValueCodec` 线格式持久化于 prefs `plugin_params_<id>`, 读取时按 schema 重新规范化。
- `point2d` 归一化坐标 **y 轴向下** (与画布纹理坐标一致)。

### 2.2 Shader Uniform 约定 (`filter_shader`)

宿主提供固定顶点着色器 (全屏 quad, `vTexCoord` 顶向下归一化), 插件只写 fragment shader:

| Uniform | 类型 | 含义 |
|---|---|---|
| `uInput` | sampler2D | 源图层像素, **直通 (非预乘) RGBA** |
| `uResolution` | vec2 | 文档尺寸 (px) |
| `uTime` | float | 会话时间 (静态滤镜恒 0) |
| `uSeed` | float | 会话随机种子 0~1 |
| `u<key>` | float | float/int/toggle/select(选项索引) 参数 |
| `u<key>` | vec4 | color 参数 (归一化直通 RGBA) |
| `u<key>` | vec2 | point2d 参数 |

输出 `gl_FragColor` 亦为**直通 RGBA**; 选区混合/预乘转换/投影刷新全部由宿主完成, 插件无需关心。
**方向约定**: 纹理 t=0 = 画布顶行, 回读行 0 = 画布顶行 (宿主不做翻转), `vTexCoord`/`uCenter` 均顶向下;
host 单测以垂直渐变源锁定该方向不被镜像。多选图层时逐层 read/render/write, 不会跨层覆盖。
单次渲染像素预算 16M px; 编译/链接失败仅隔离该插件 (管理页与滤镜入口显示错误), 不影响内置滤镜。

### 2.3 WASM 像素协议 (`pixel_wasm`)

模块必须导出 `memory` 与 `process(w:i32, h:i32, paramsOffset:i32, paramsLen:i32) -> i32`:
宿主把直通 RGBA 像素写入 memory 偏移 0, params JSON 紧随其后; 模块**原地**处理像素, 返回 0 = 成功。
模块初始内存通常仅 1~2 页 (64KB/页), 宿主按所需字节自动 `ResizeMemory` 扩容 (总页数语义),
上限 64 MiB; 像素预算 16M px, 超预算会话开始即优雅拒绝 (不分配全尺寸位图)。
**C 作者注意**: 线性地址 0 在 C 语义里是空指针 (UB), 访问像素缓冲必须经 `volatile` 指针,
否则 `-O2` 会把存储整段优化删除 (函数体只剩 `return 0`)。示例见 `plugin-samples/sample-wasm-invert/wasm/main.c`, 编译:

```bash
clang --target=wasm32 -O2 -nostdlib -Wl,--no-entry \
      -Wl,--export=process -Wl,--export-memory -o main.wasm main.c
```

### 2.4 脚本入口 (`script_js`)

入口约定 `function main(params)`, `params` 为声明式表单用户值对象。唯一对外通道:

- `host.invoke(method, argsObject) -> string`: 返回 JSON 信封 `{"ok":bool,"value":…|"error":…}` (需 `JSON.parse`)。
- `host.log(...)`: 写入插件运行日志。

白名单方法 (权限见 §4): `document.info` / `layers.list` / `selection.info` / `palettes.list` / `colors.current` /
`layers.create` / `layers.rename` / `layers.remove` / `layers.setVisible` / `layers.setOpacity` / `layers.mergeDown` /
`selection.selectAll` / `selection.clear` / `selection.invert` / `palettes.create` / `filter.apply` / `canvas.resize` / `export.request`。
写操作在引擎线程串行执行并包裹单步撤销; `canvas.resize` 协同期间拒绝; `export.request` 仅发起请求, 最终由用户 SAF 确认目标。

### 2.5 资源包 (`resource_pack`)

`palette` 指向 reverie-palette JSON (`{"palettes":[{"name","colors":["#RRGGBB"]}]}`) 或 GIMP `.gpl` 文本;
管理页「导入色板」写入用户色板 (需 `palette_write` 授权)。

### 2.6 i18n

`i18n/<locale>.json`: `{"name","description","params":{key:label},"options":{key:{value:label}}}`;
按完整语言标签 → 语言前缀匹配, 无匹配回落 manifest/params 英文原文。

## 3. 安装与安全边界

- 四重解压预算: 条目 ≤512 / 单条目 ≤32 MiB / 总量 ≤64 MiB / 压缩比 ≤100 (防压缩炸弹)。
- Zip Slip 双防线: 条目名 `PluginPathGuard` 校验 + 落盘前 `canonicalPath` 前缀复核; 重复条目拒绝。
- 安装不执行包内任何代码; 同 id 覆盖升级时权限集变化 → 强制停用待重新确认。
- 高危权限 (`layer_write`/`selection_write`/`palette_write`/`canvas_write`/`export`/`network`) 安装后默认停用, 必须经权限确认对话框显式授权。
- QuickJS: 内存上限 32 MiB / 栈 1 MiB / eval 5s / call 10s 中断超时; 不链接 quickjs-libc (无文件系统/OS 能力)。
- WASM: 像素预算 + 内存上限; **wasm3 无指令 fuel 机制**, 死循环模块会占住其专用工作线程 (宿主 UI/引擎不受影响), Kotlin 看门狗 (4s) 超时先隔离回调防预览卡死, 泄漏线程为已文档化限制; 源位图回收排队到工作线程在途渲染之后。
- `network` 权限为预留枚举: 当前沙盒**不提供**任何网络调用方法 (默认无网络)。
- 严禁任何插件机制挂钩笔画热路径 (`MotionEvent` 采样 / `RecordingEvents` / 8ms 提交)。

## 4. 权限枚举

| 权限 | 风险 | 覆盖能力 |
|---|---|---|
| `document_meta` | 低 | 文档宽高/名称 |
| `layer_read` | 低 | 图层树元数据 |
| `layer_write` | 高 | 建/改/删/合并图层, 滤镜与像素写回 |
| `selection_read` | 低 | 选区状态 |
| `selection_write` | 高 | 选区操作 |
| `palette_read` | 低 | 色板/当前色 |
| `palette_write` | 高 | 写入色板 |
| `canvas_write` | 高 | 画布尺寸 (协同禁止) |
| `export` | 高 | 发起导出 (SAF 确认) |
| `network` | 高 | 预留, 当前无能力 |

## 5. 线程与撤销模型

- 引擎线程 `reverie-render`: 所有文档读写 (`runCore`/`runLayerCore`); 插件像素桥 `pluginShaderReadSource`/`pluginShaderWritePreview` 只在此线程调用。
- 插件线程: `reverie-plugin-gl` (EGL) / `reverie-plugin-js` (QuickJS) / `reverie-plugin-wasm` (wasm3), 各自串行, 与引擎经有界 latch 交接。
- 滤镜会话: `beginFilterPreviewMulti` 备份 → 预览写回 (latest-state-wins 串行管线) → `commitFilterMulti` 单步撤销 / `cancelFilterMulti` 回滚; 协同逐层门控 (`ensureCollabEditTargetsEditable` + C++ `collabCanEditLayerIndex` 兜底)。
- 脚本写操作: `beginUndoMacro`/`endUndoMacro` 包裹 + `syncLayersFromNative` 镜像同步。
- 文档切换/新建/回主页/`onCleared` 均调用 `resetPluginRuntimeState()` 清理会话与运行时。

## 6. 入口与 UI

- 主页设置 → 工具组 → 「插件管理」子页; 绘画页设置面板 → 高级 → 「插件管理」对话框。
- 滤镜页一级分类末尾「插件滤镜」→ 选择器 → 底部声明式参数会话面板 (预览开关/重置/放弃/应用)。
- **工具注册**: 启用且已授权 `layer_write` 的脚本插件注册为工具 `Tool.PLUGIN` (工具栏/全部工具/自定义栏自动纳入),
  选中后底部「插件工具」面板提供插件选择 + 声明式参数 + 运行; 宏工具**不属于绘制工具集合**, 选中不落笔。
  工具面板登记 `UiPanelSlot.PLUGIN_TOOL_PANEL`, 滤镜会话面板登记 `PLUGIN_FILTER_PANEL`, 均接入避让三件套。
- 快捷操作窗: 启用的脚本插件注册为动态动作 `plugin:<id>` (编辑对话框可用池可见); 「插件小窗」快捷动作打开常驻悬浮窗
  (登记 `UiPanelSlot.PLUGIN_WINDOW`, 接入避让三件套 + 横竖屏记忆)。
- 运行日志: 管理页「运行日志」(`PluginDiagnostics`, 512KB 滚动, 可进诊断报告)。
- **会话互斥**: 插件滤镜会话与内置滤镜会话共用引擎 `m_filterBackups` 备份表, 二者互斥 ——
  内置会话进行中拒绝开启插件会话; 开启内置会话时先回滚插件预览 (引擎队列 FIFO 保序)。

## 7. 示例与验证

- 示例包源: `plugin-samples/`; 打包: `./scripts/make_plugin_samples.sh` (同时生成 Zip Slip/压缩炸弹/坏 manifest 等恶意测试包于 `dist/malicious/`, 不入库)。
- 机械门禁: `compileDebugKotlin` / `testDebugUnitTest` (model/plugin 单测) / `lintDebug`; 动 C++ 或 Bridge 后双 ABI 重编 + `check_jni_symbols.sh` + `check_native_symbols.sh`。
- 沙盒 host 单测: `./scripts/test_plugin_sandbox.sh` (g++/gcc 直编 quickjs+wasm3, 不依赖 NDK):
  覆盖 sample-wasm-invert 1080x1920 真实尺寸内存扩容、像素预算、QuickJS host 桥往返、中断超时、内存上限。
- **已知环境限制**: 开发机 Waydroid 为 x86_64 + ARM 翻译, 本应用 (arm64 重型 Krita 引擎) 启动长期停留闪屏/ANR, 无法完成 UI 真机验收; 真机回归需在 ARM 设备执行 (见 PR 说明)。