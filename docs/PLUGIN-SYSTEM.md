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
             └─ RESOURCE_PACK → PluginPalettePack / PluginGradientPack / PluginPatternPack
                                (色板 reverie-palette JSON / GIMP .gpl + 渐变 + 图案清单)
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
- `type`: `filter_shader` / `script_js` / `pixel_wasm` / `resource_pack`; 主入口字段分别为 `shader` / `script` / `wasm` / `palette`,
  必填且必须真实存在于包内; `resource_pack` 例外: `palette` / `gradient` / `pattern` / `brushes` 至少其一即可 (见 §2.5)。
- `version` / `minAppVersion`: `x.y.z[-prerelease]`; 安装时按 `VersionComparator` 校验兼容性; 可选 `maxAppVersion` (相同 semver 格式), 给出时要求 `appVersion <= maxAppVersion`
- `schemaVersion`: 可选, 缺省 1 且必须为 1 (其它值 → `UNSUPPORTED_SCHEMA`); `apiVersion` 可选, 缺省 `1` (`CURRENT_API_VERSION = 1`), 越界拒绝
- `name`: 必填非空, ≤100 字符; `author` (≤100 字符) / `description` (≤2000 字符) / `license` (≤64 字符) / `homepage` (≤256 字符, 非空须 `http://` 或 `https://`) / `category` (≤64 字符) / `tags` (≤8 条非空 ≤32 字符, 去重) / `permissions` (缺省空集) 均可选
- `permissions`: 见 §4; 出现未知权限名 → 整个 manifest 拒绝 (fail-closed)
- `i18n`: ≤16 个语言标签, 标签须匹配 `^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*$`
- `actions[]` / `tools[]` / `panels[]` / `dialogs[]`: 仅 `script_js` 可声明 `tools`/`panels`/`dialogs` (每类 ≤8 条, 非脚本类型声明即整份 manifest 拒绝); `actions[]` **不做类型门控** (任何类型都可声明, 但只有 `script_js` 运行时才会执行, 其它类型声明的 actions 不会注册任何入口); 四者均支持可选 `description` (≤200 字符) 与可选 `shortcut` (≤64 可打印 ASCII 推荐快捷键); `tools[]` 支持独立 `params` 文件; `panels[]` 允许 `width` `160..420` / `height` `120..480`, `dialogs[]` 允许 `width` `220..460` / `height` `140..480`
- 所有路径字段 (含顶层与 `tools`/`panels`/`dialogs` 的 `icon`/`params`/`html`) 必须通过 `PluginPathGuard.isSafeRelativePath` (禁绝对路径/`..`/反斜杠/控制字符), 长度 ≤256 字符, 安装期校验包内存在性与 `params` Schema
- `manifest.json` / `params.json` 文本各 ≤64 KiB; `readme` 文档 ≤128 KiB; 图标文件 ≤1 MiB (超限不加载图标)
- 可选 `params.json` / `icon.png` / `readme` (`README.md`, 简单 Markdown 文档, 可在 `i18n/<locale>.json` 用 `"readme"` 覆盖) / `i18n/<locale>.json`; 声明了就必须存在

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
- `label` ≤100 字符, 缺省回落 `key`; `select` 选项 1~64 条, `value` 非空 ≤64 字符且**同一个 select 内**不重复 (不同控件的选项 `value` 允许相同; 选项 `label` 缺省回落 `value`)。
- `float` / `int` 要求 `min < max` (`int` 的 `step` ≥1, `float` 的 `step` ≥0); `point2d` 允许 `min == max` (仅 `min > max` 被拒)。
- 数值步进网格自 `min` 起算 (`min + k*step`), 越界钳制; `select` 默认值必须在选项内; `color` 仅 `#RRGGBB` / `#AARRGGBB`。
- 用户调整值以 `PluginParamValueCodec` 线格式持久化于 prefs `plugin_params_<id>`, 读取时按 schema 重新规范化。
- `point2d` 归一化坐标 **y 轴向下** (与画布纹理坐标一致)。

### 2.2 Shader Uniform 约定 (`filter_shader`)

宿主提供固定顶点着色器 (全屏 quad, `vTexCoord` 顶向下归一化), 插件只写 fragment shader:

| Uniform | 类型 | 含义 |
|---|---|---|
| `uInput` | sampler2D | 源图层像素, **预乘 (premultiplied) RGBA** |
| `uResolution` | vec2 | 文档尺寸 (px) |
| `uTime` | float | 会话时间 (静态滤镜恒 0) |
| `uSeed` | float | 会话随机种子 0~1 |
| `u<key>` | float | float/int/toggle/select(选项索引) 参数 |
| `u<key>` | vec4 | color 参数 (归一化直通 RGBA) |
| `u<key>` | vec2 | point2d 参数 |

输出 `gl_FragColor` 亦为**预乘 RGBA**; 选区混合/投影刷新由宿主完成, 插件无需关心。
**预乘约定**: 源与输出都是预乘值, 半透明像素的 `rgb ≤ a`。要按直通色调色必须先 `src.rgb / src.a` 还原、算完再乘回输出 alpha,
否则会算出 `rgb > a` 的非法预乘值 (引擎合成时出现亮边); `plugin-samples/sample-tint-filter/shaders/main.frag` 是可直接抄的范式。
**方向约定**: 纹理 t=0 = 画布顶行, 回读行 0 = 画布顶行 (宿主不做翻转), `vTexCoord` 与 point2d 参数 (y 轴向下) 均顶向下;
host 单测以垂直渐变源锁定该方向不被镜像。多选图层时逐层 read/render/write, 不会跨层覆盖。
参数 uniform 先按 `u<key>` 原样解析, 缺失时回落首字母大写的 `u<Key>` (兼容旧式命名), 两种写法都没有时按 key 记一次诊断日志。
宿主按**裸字节**上传/回读 (`copyPixelsToBuffer` → `glTexImage2D` → `glReadPixels`), 不经 Bitmap 语义通道, 因此不会发生通道序或预乘状态的二次改写。
单次渲染像素预算 16M px, fragment shader 源码上限 256 KiB; 编译/链接失败仅隔离该插件 (管理页与滤镜入口显示错误), 不影响内置滤镜。

### 2.3 WASM 像素协议 (`pixel_wasm`)

模块必须导出 `memory` 与 `process(w:i32, h:i32, paramsOffset:i32, paramsLen:i32) -> i32`:
宿主把预乘 RGBA 像素写入 memory 偏移 0, params JSON 紧随其后; 模块**原地**处理像素, 返回 0 = 成功。
模块初始内存通常仅 1~2 页 (64KB/页), 宿主按所需字节自动 `ResizeMemory` 扩容 (总页数语义),
上限 64 MiB; 模块文件上限 16 MiB; 像素预算 16M px, 超预算会话开始即优雅拒绝 (不分配全尺寸位图)。
**C 作者注意**: 线性地址 0 在 C 语义里是空指针 (UB), 访问像素缓冲必须经 `volatile` 指针,
否则 `-O2` 会把存储整段优化删除 (函数体只剩 `return 0`)。示例见 `plugin-samples/sample-wasm-invert/wasm/main.c`, 编译:

```bash
clang --target=wasm32 -O2 -nostdlib -Wl,--no-entry \
      -Wl,--export=process -Wl,--export-memory -o main.wasm main.c
```

### 2.4 脚本入口 (`script_js`)

入口约定 `function main(params)`, `params` 为声明式表单用户值对象。宿主可指定其他入口函数名
(单插件多动作, 由动作发起方在运行前设置入口, 发起时取快照并立即清空, 早退路径不残留上一个动作的入口), 未指定时一律调用 `main`。唯一对外通道:

- `host.invoke(method, argsObject) -> string`: 返回 JSON 信封字符串 `{"ok":bool,"value":…|"error":…}`, 脚本侧须自行 `JSON.parse` 后再取值。
- `host.log(...)`: 写入插件运行日志 (底层走内部方法 `__log`, 脚本不应直接 `host.invoke("__log")`)。
- `host.base64.encode(Uint8Array) -> string` / `host.base64.decode(string) -> Uint8Array`: 由宿主前置脚本在沙盒启动时注入
  (2s eval 超时, 失败只记日志不阻断插件), 只服务 `pixels.read` / `pixels.write` 的二进制通道, 不触碰任何全局符号; 控制台沙盒同样可用。

白名单方法 (权限见 §4):

| 方法 | 参数 | 权限 |
|---|---|---|
| `document.info` | — | `document_meta` |
| `layers.list` | — | `layer_read` |
| `layers.info` | `{index}` | `layer_read` |
| `selection.info` | — | `selection_read` |
| `palettes.list` | — | `palette_read` |
| `colors.current` | — | `palette_read` |
| `layers.create` | `{name?}` | `layer_write` |
| `layers.rename` | `{index, name}` | `layer_write` |
| `layers.remove` | `{index}` | `layer_write` |
| `layers.setVisible` | `{index, visible}` | `layer_write` |
| `layers.setOpacity` | `{index, opacity}` | `layer_write` |
| `layers.mergeDown` | `{index}` | `layer_write` |
| `layers.duplicate` | `{index}` | `layer_write` |
| `layers.move` | `{index, toIndex}` | `layer_write` |
| `layers.group` | `{indices[], name?}` | `layer_write` |
| `layers.setActive` | `{index}` | `layer_write` |
| `selection.selectAll` / `selection.clear` / `selection.invert` | — | `selection_write` |
| `selection.fromLayer` | `{index, mode?}` | `selection_write` |
| `selection.feather` / `selection.grow` / `selection.shrink` / `selection.smooth` | `{radius\|px}` | `selection_write` |
| `selection.save` | `{name?}` | `selection_write` |
| `selection.list` | — | `selection_read` |
| `selection.load` | `{index, mode?}` | `selection_write` |
| `selection.delete` | `{index}` | `selection_write` |
| `layers.setBlendMode` | `{index, mode}` | `layer_write` |
| `layers.setAlphaLocked` / `layers.setClipped` | `{index, value}` | `layer_write` |
| `layers.setLocked` | `{index, value}` | `layer_write` |
| `layers.setColorLabel` | `{index, label}` | `layer_write` |
| `palettes.create` | `{name?, colors[]}` | `palette_write` |
| `palettes.rename` | `{id, name}` | `palette_write` |
| `palettes.delete` | `{id}` | `palette_write` |
| `filter.apply` | `{filterId (0..3), indices?}` | `layer_write` |
| `canvas.resize` | `{width, height}` | `canvas_write` |
| `canvas.crop` | `{x, y, width, height}` | `canvas_write` |
| `canvas.flip` | `{axis}` | `canvas_write` |
| `pixels.read` | `{index?, x?, y?, width?, height?}` | `layer_read` |
| `pixels.write` | `{index?, x, y, width, height, data}` | `layer_write` |
| `layers.flip` | `{index?, axis}` | `layer_write` |
| `layers.transform` | `{index?, scaleX?, scaleY?, shearX?, shearY?, rotationDeg?, translateX?, translateY?, originX?, originY?}` | `layer_write` |
| `layers.fill` | `{index?, color}` | `layer_write` |
| `undo` / `redo` | — | `layer_write` |
| `document.save` | — | `export` |
| `export.request` | `{format}` | `export` |
| `brush.setSize` | `{size}` | `layer_write` |
| `brush.setOpacity` | `{opacity}` | `layer_write` |
| `brush.setFlow` | `{flow}` | `layer_write` |
| `brush.setColor` | `{color}` | `layer_write` |
| `brush.selectPreset` | `{id\|name}` | `layer_write` |
| `canvas.zoomTo` | `{zoom}` | `document_meta` |
| `canvas.setRotation` | `{deg}` | `document_meta` |
| `canvas.setMirror` | `{mirror}` | `document_meta` |
| `store.get` | `{key}` | 无需权限 (插件私有) |
| `store.set` | `{key, value}` | 无需权限 (插件私有) |
| `events.poll` | `{since?}` | `document_meta` |
| `events.latest` | — | `document_meta` |

语义说明:

- `document.info` 返回 `width` / `height` / `name` / `layerCount` / `currentLayer` / `hasSelection`。
- `layers.duplicate` 在源层上方复制并设副本为当前层 (背景层 index 0 不可复制); 走 VM 异步包装, `ok` 仅表示已发起。
- `layers.move` 的 `index` / `toIndex` 均为扁平图层索引且必须 >0 (背景层不可移动/不可作落点); 锁定层、蒙版、组子树回环由引擎拒绝。
- `layers.group` 新建图层组并把 `indices` 指定图层移入, 返回 `{index}` 为组索引; 锁定层显式拒绝, 建组+入组合并为单步撤销。
- `layers.setActive` 仅切换当前层 (影响后续绘制落点), 不改内容、无撤销语义。
- `selection.fromLayer` 按图层 alpha 建选区, `mode`: 0 替换 / 1 相加 / 2 相减 / 3 相交 (默认 0)。
- `selection.feather/grow/shrink/smooth` 参数 1..250 px (≤0 报错, 超上限按 250 钳制), 走 VM 动作包装刷新蚂蚁线镜像; `selection.save` 存当前选区为命名选区, 返回 `{index, id}` (`index` 为引擎存量索引, `id` 为引擎 UUID), 无活动选区报错;
  引擎存量选区已达 16 条时拒绝 (`stored selection limit reached (16)`, 存储选区是整幅克隆, 防脚本循环调用撑爆内存)。
- `filter.apply` 的 `filterId` 只接受 0..3 (灰度/反相/模糊/锐化), 越界直接报错 (引擎 switch 之外会推一个空撤销步); `indices` 与 `layers.group` 的 `indices` 单次最多 64 个 (`too many indices (max 64)`)。
- `layers.setBlendMode` 的 `mode` 为混合模式 opId (与图层面板一致); `setAlphaLocked/setClipped` 单步撤销 + 镜像同步; 三者的布尔参数除 `value` 外还兼容别名 `locked` / `clipped`。
- `undo` / `redo` 单步历史回滚, 无可回滚步时报错; 变换预览期间拒绝; 协同期间走引擎协同撤销语义。
- `document.save` 复用手动保存路径异步落盘当前工程 (`.revp`), `ok` 仅表示已发起, 失败经 UI 提示; 协同保存策略受限时拒绝。
- `layers.info` 返回单层只读详情 `name` / `visible` / `locked` / `opacity` / `blendMode` / `alphaLocked` / `clipped` / `colorLabel`; 索引越界报错。
- `layers.setLocked` / `layers.setColorLabel` 复用 VM setter (图层镜像同步), 门控与图层面板一致: 背景层不可锁 (读引擎真身, 不依赖可能滞后的主线程镜像)、蒙版图层无颜色标签 (无 nodeType JNI, 只能读镜像并要求镜像与引擎层数一致, 不一致报 `layer mirror out of sync, retry`)、协同下他人图层不可改锁/改属性 (失败一律报错而不是静默 `ok`, 且不弹 UI 提示), 均不入撤销栈; `label` 取 0..8 (0 = 无标签)。
- `palettes.rename` / `palettes.delete` 只作用于用户色板 (`userPalettes`): 内置色板 id 报 `unknown palette`; 两者都在主线程改镜像并落盘, 不入撤销栈。
- **存储选区** (≈Krita 选区存储): `selection.save` 返回 `{index, id}` (`index` 为引擎存量索引, `id` 为引擎 UUID), 受引擎存量上限 16 约束 (与 UI 共享同一份存量, 存量检查与保存在同一次引擎往返内完成);  `selection.list` 返回 `{count, total, items:[{index,id,name}]}` (`count` 为过滤后的条数, `total` 为引擎存量总数, `index` 一律是引擎原始索引; 变换工具的临时暂存选区对脚本不可见);
  `selection.load` 的 `mode` 取 0..3 (替换/相加/相减/相交, 缺省 0), `selection.delete` 按 `index` 删除; 两者的索引校验、暂存过滤与引擎执行都在同一次引擎往返内完成 (无 TOCTOU),
  `ok` 反映引擎真实结果 (越界或命中暂存项报 `stored selection index out of range`, 引擎拒绝报 `stored selection operation rejected by engine`); 镜像刷新走主线程且不弹提示 (脚本是无人值守调用);
  两者都**不** notify 图层变更 (选区不属于图层内容, 不标脏文档、不拉起自动保存/延时摄影/缩略图重刷), 轮廓与叠加位图在引擎线程一并捕获以保证同源。
- **笔刷态归 `layer_write`**: `brush.*` 改的是后续绘制的落墨参数 (尺寸/不透明度/流量/颜色/预设), 与图层写同风险级, 不放行低风险权限。
  `setSize` 要求 `size>0` 并按当前画布/笔刷上下限夹取; `setOpacity` / `setFlow` 要求 0..1; `setColor` 只接受 `#RRGGBB` (蒙版编辑态自动去饱和为灰度);
  `selectPreset` 先按稳定 id 匹配、回落显示名, 走 VM 异步加载包装 (防抖 + 互斥队列), `ok` 仅表示已发起。
  全部复用既有 VM setter, 状态镜像/工具记忆/持久化与 UI 滑块一致, 不进撤销栈。
- **视图态归 `document_meta` (低风险)**: `canvas.zoomTo` / `canvas.setRotation` / `canvas.setMirror` 只改显示,
  不动像素、文档尺寸、撤销栈与录制, 故不归 `layer_write` / `canvas_write`。
  `zoom` 是相对适配比例的倍率 (与手势/快捷操作同源), 分发层校验范围 0.05..64 (越界报 `zoom must be in 0.05..64`),
  写入侧 `applyPluginViewport` 再按 0.02..128 钳制 (两道边界不一致时以分发层的 0.05..64 为准); `deg` 范围 -360..360 (兼容别名 `rotation`); `mirror` 为水平视图翻转 (等价视图翻转开关, 幂等)。
  缩放/旋转以视图中心为锚补偿平移, 经既有 `applyViewTransform` 非手势入口写入 (不触碰手势采样与 `pointerInput` key);
  视图锁定、绘画/多指手势进行中或画布视图尚未建立时拒绝。
- `store.get` / `store.set` 为**插件私有 KV** (≈Krita `Document.readSetting/writeSetting` 的私有子集), 无需额外权限:
  pluginId 由沙盒注入不可伪造, 各插件只能读写自己的空间。落 prefs 键 `plugin_store_<pluginId>` (JSONObject);
  `key` ≤64 字符, `value` 为字符串且 ≤8KB, 单插件序列化后 ≤64KB, 超限报错; 读-改-写统一在主线程串行。
  `store.get` 返回 `{value}`, 键不存在时为 `null`。
- `events.poll` 返回 `{seq, events:[{seq,type,detail}]}`, 拉取 `seq > since` 的粗粒度事件 (`since` 缺省 0, 单次最多 64 条; 缓冲 256 条, 溢出丢最旧); 已接入非热路径事件: `document.opened` / `document.saved` / `document.closed` / `layers.changed` / `layer.activeChanged` / `filter.committed` / `selection.changed` / `brush.changed` / `color.changed`
  `since` 会被抬高到本次运行的事件下限 (运行开始前的会话历史对本次脚本不可见, WebView 面板以挂载时捕获的 `sessionEventFloor` 为基线), `document.*` 事件的 `detail` 一律置空 (文件名不外泄);
  返回的 `seq` 已兜住本批最大序号, 可直接作下一轮 `since`, 拉取期间新到的事件不会丢失, `events.latest` 返回 `{seq}` 供脚本建立基线
- **像素级读写** (≈Krita `Node.pixelData` / `setPixelData` 的区域子集):
  `pixels.read` 默认取当前层与整幅文档区域, 返回 `{width, height, format:"rgba8_premul", data:<base64>}`, 像素为**预乘** RGBA8、行优先、原点在画布左上 (与 shader 插件 `uInput` 约定一致, `rgb ≤ a`);
  `pixels.write` 把 base64 预乘 RGBA8 区域写回图层 (区域须显式给出, `data` 字节数必须恰为 `width*height*4`, 长度不符直接报错), 走滤镜三步协议落成**单步撤销**,
  存在选区时只写选区内、区域外像素保持不变, 任何失败路径回滚备份;
  两者单次区域 ≤1M px (1024×1024), 且文档总像素须 ≤4M px (2048×2048, 超限直接拒绝, 避免整幅位图 + 缓冲双份分配 OOM); `index` 缺省为当前层, `pixels.write` 另需目标层协同可编辑。
- **图层几何** (≈Krita `Node.flipNode` / `scaleNode` / `rotateNode` / `shearNode` / `moveNode`): `layers.flip` 的 `axis` 取 `"horizontal"` | `"vertical"` (缺省 horizontal, 大小写不敏感), 走引擎自带撤销事务;
  `layers.transform` 接受 `scaleX/scaleY` (缺省 1, 不得为 0)、`shearX/shearY` (0)、`rotationDeg` (0)、`translateX/translateY` (0)、`originX/originY` (缺省 -1), 全部须为有限值;
  `|scaleX|,|scaleY|,|shearX|,|shearY|` ≤64, `|rotationDeg|` ≤36000, `|translateX|,|translateY|` ≤1e6, 越界报 `transform magnitude too large`;
  轴心在 `originX` 与 `originY` 同时 ≥0 时取显式原点, 否则取目标内容并集中心 (有选区时钳制到选区); 引擎自带单步复合撤销, 目标为空或选区内无像素时返回 `{"ok":true,"value":false}` 表示这次变换没写出任何像素;
  `layers.fill` 只接受不透明 `#rrggbb`, 走引擎填充层换色 (仅填充层生效, 非填充层返回 false)。三者均要求目标层协同可编辑。
- **画布几何** (≈Krita `Document.crop` / flip): `canvas.crop` 的区域必须完整落在文档内 (`x,y ≥0`, `width,height >0`, `x+width ≤ 文档宽`, `y+height ≤ 文档高`), 否则报 `crop region out of document bounds`,
  与 `canvas.resize` 同样在协同期间拒绝 (`canvas crop disabled in collab`); `canvas.flip` 的 `axis` 同 `layers.flip`, 同样在协同期间拒绝 (`canvas flip disabled in collab`); `canvas.resize` 的宽高上限 16384 (`invalid size`)。
- **像素/几何会话门**: 插件滤镜会话、内置滤镜会话或变换预览在途时, 上述像素与几何方法一律拒绝
  (`plugin filter session active` / `filter session active` / `transform preview active`), 不与在途引擎状态叠加。
- 写操作在引擎线程串行执行并包裹单步撤销 (VM/JNI 自带撤销命令的操作不重复包宏); `canvas.resize` / `canvas.crop` / `canvas.flip` 协同期间拒绝; `export.request` 仅发起请求, 最终由用户 SAF 确认目标。
- 同步桥预算: 常规 Host API 引擎线程等待 2500 ms、主线程等待 1500 ms, 像素/几何操作放宽到 8000 ms;
  等待失败返回 `engine timeout` / `main thread timeout`, 若排队期间文档代际已变则统一返回 `document changed during script run` (闭包内复核代际, 不落到新文档),
  若本次运行已被新运行或会话重置取代则返回 `script run superseded` (闭包内复核运行令牌, 过期运行的排队写操作一律丢弃)。
- 所有写方法受运行令牌与文档代际守卫 (脚本运行期间切换/关闭文档后拒绝落写) 与协同逐层门控约束; 失败统一返回 `{"ok":false,"error":…}`。

### 2.5 资源包 (`resource_pack`)

`palette` / `gradient` / `pattern` / `brushes` 四个资源字段**至少声明其一**
(主入口仍优先取 `palette`, 其次 `gradient` / `pattern`, 最后 `brushes` 首条), 声明的文件必须真实存在于包内。
四类导入统一复用 `palette_write` 权限 (不新增权限枚举), 且四类导入都要求插件处于**已启用**状态。
资源清单文本读取上限 64 KiB (与 `manifest.json` / `params.json` 同一预算)。

- **色板** `palette`: 指向 reverie-palette JSON (`{"palettes":[{"name","colors":["#RRGGBB"]}]}`) 或 GIMP `.gpl` 文本;
  每包 ≤16 个色板, 每色板 ≤256 色, `name` ≤100 字符; 管理页「导入色板」写入用户色板。
- **渐变** `gradient`: 指向 reverie-gradients JSON:

  ```json
  { "format": "reverie-gradients", "gradients": [
    { "name": "Dusk", "stops": [
      { "pos": 0.0, "color": "#2C0B38" }, { "pos": 0.5, "color": "#B82E55" }, { "pos": 1.0, "color": "#FFF6A5" } ] }
  ] }
  ```

  每条 `stops` 2~16 个, `pos` 取值 0..1 且严格递增; `color` 支持 `#RRGGBB` / `#AARRGGBB`;
  `name` ≤100 字符, 每包 ≤32 条。管理页「导入渐变」经 `GradientPresetManager` 写入用户渐变预设 (渐变选择器自定义页可见)。
- **图案** `pattern`: 指向 reverie-patterns 清单 (manifest 式, PNG 本体不由解析器解码):

  ```json
  { "format": "reverie-patterns", "patterns": [ { "name": "Paper", "file": "patterns/paper.png" } ] }
  ```

  `file` 必须通过 `PluginPathGuard.isSafeRelativePath` 且以 `.png` 结尾 (大小写不敏感), `name` ≤100 字符, 每包 ≤32 条。
  管理页「导入图案」由宿主解码规范化 (边长 ≤2048px / PNG ≤16MB) 后经既有图案库管线登记落盘 (`patterns/`, 内容寻址去重)。
- **笔刷** `brushes`: 字符串数组, 指向包内 `.kpp` / `.abr` 笔刷文件 (扩展名大小写不敏感), 每包 ≤32 条;
  每条经 `PluginPathGuard` 路径守卫校验, 重复路径拒绝, 安装时与其他声明路径一样做包内存在性检查。

  ```json
  { "brushes": ["brushes/ink.kpp", "brushes/sketch.abr"] }
  ```

  管理页「导入笔刷」在 IO 线程读包内字节 → 暂存 `cacheDir` (保留原文件名, 同名条目各自隔离子目录) →
  复用既有笔刷导入链路 (`importBrushesFromUris` → `BrushImportPipeline` / ABR 转换: 撞名改名、绝不覆盖内置、建快照),
  分组名取插件名, 完成后主线程提示导入数量并清理暂存目录。权限同样复用 `palette_write`。

### 2.6 i18n

`i18n/<locale>.json`: `{"name","description","params":{key:label},"options":{key:{value:label}},"actions":{id:label},"tools":{id:label},"panels":{id:label},"dialogs":{id:label}}`;
按完整语言标签 → 语言前缀匹配, 无匹配回落 manifest/params 英文原文

### 2.7 扩展 Host API 能力域

方法注册表 (`PluginHostMethods`) 先于分发层内置 `when` 生效: 各能力域在自己的 provider 文件里声明
`internal val pluginXxxMethods: Map<String, PluginHostHandler>`, handler 拿到只读上下文
(`PluginHostContext`: 快照 / 参数 / 授权集) 后自行做权限门控、引擎往返与错误信封。
**写操作必须复核权限与协同门控, 并且不得在工作线程直读 Compose 快照状态** (用 `ctx.snap` 或 `ctx.mainRead { }`)。

| 域 | 方法 | 权限 | 说明 |
|---|---|---|---|
| 内置滤镜 | `filters.list` | `document_meta` | 36 个滤镜 (`reverie-f0..35`) 的 id / 名称 / 分类; 每个参数槽给引擎 p 槽序号、稳定机器名 `key`、范围与单位; `requiresLut` / `lutBytes` 标出曲线(13, 768B) 与渐变映射(30, 1024B) |
| 内置滤镜 | `filter.applyType` | `layer_write` | `{indices?, type, p1..p4}` 三步协议包单步撤销; `requiresLut` 的 id 直接报错 (走 `filter.curves` / `adjust.*`); 索引 ≤64 且去重, 不可编辑图层显式拒绝 |
| 内置滤镜 | `filter.curves` | `layer_write` | `{indices?, r, g, b}` 各 256 字节 base64 曲线 LUT |
| 调整图层 | `adjust.create` / `adjust.get` / `adjust.set` | `layer_write` / `layer_read` / `layer_write` | 非破坏调整层; `lut` 仅接受 768B (曲线) 或 1024B (渐变映射); `adjust.set` 的撤销基线由宿主在同一次引擎往返里抓当前配置, 插件传入的 `orig` 被忽略 |
| 笔画事件 | `stroke.latest` / `stroke.poll` | `layer_read` | 旁路环形缓冲 (零分配、32ms 节流、容量 256); 起笔/移动/抬笔 (取消的笔画也发结束); 换文档时缓冲清空且 `seq` 归零 (插件保存的 `since` 需按 `latest` 变小视为重置); **不挂钩笔画提交热路径** |
| 画布叠加层 | `overlay.set` / `overlay.clear` / `overlay.get` | `layer_read` | 复用控件树 `canvas` 指令协议 (≤128 条指令、像素块 ≤256×256、整包 ≤512 KiB); 文档像素坐标, 跟随视图变换, 不写引擎像素、不拦触摸; 全局限频 33ms (超频返回错误), `clear:true` 先清空再写入 |
| 网络 | `net.fetch` | `network` | 同步有界: 超时 ≤5s、响应体 ≤4 MiB (整包进内存), 主线程调用直接拒绝; 更大响应走 `net.request` |
| 网络 | `net.request` / `net.stream` / `net.result` / `net.cancel` | `network` | 异步作业: 响应体落文件, `net.result` 按 offset 分段读; 完成发 `net.done`, 流式按进度发 `net.chunk` |
| 后台任务 | `jobs.after` / `jobs.cancel` | 无 (到点按目标方法自身门控) | `delayMs ≤ 10 分钟`, 每插件 ≤8 个; 宿主忙时有界重试 |
| 笔刷预设 | `brush.presets.list` / `get` | `document_meta` | 含内置与用户预设 |
| 笔刷预设 | `brush.presets.create` / `update` / `delete` / `duplicate` | `brush_write` | 只动用户笔刷库; 内置出厂预设只读; 新建/复制**不会**切走用户当前笔刷; `delete` 返回 `{id, pending:true}` (真正删除在 IO) |
| 动画 | `animation.info` / `keyframes.list` / `onionSkin.get` | `layer_read` | 全部读引擎真身 |
| 动画 | `animation.setFps` / `setCurrentTime` / `setPlaybackRange` / `keyframe.add` / `keyframe.remove` | `layer_write` | 播放中/落笔中/分镜轨/末帧关键帧一律拒绝 |
| 变换 | `transform.perspective` / `transform.warp` | `layer_write` | 引擎自带单步撤销; 网格点数 4..256 |
| 选区 | `selection.color.contiguous` / `selection.color.similar` | `selection_write` | 按颜色选区 (魔棒 / 相似色), 坐标越界报错 |
| 导出 | `export.encode` | `export` | 仅 `{format}`; 质量/循环/帧范围等参数化导出需 UI 配合, 传入会明确报错而非静默丢弃 |
| 手写笔 | `stylus.settings.get` | `document_meta` | 压感/速度压感/预测/笔模式/光标/反馈/7 品牌侧键映射快照 |
| 手写笔 | `stylus.setPressureCurve` / `setSpeedPressure` / `setPrediction` / `setFeedback` / `setCursor` / `setPenMode` / `setButton` | `stylus_write` | 复用设置页同一写入路径; 曲线 2..6 点、x 升序、首尾钉 0/1; **传了 `points` 会把曲线归成"自定义"(preset 4), 想回到某个预设只传 `preset` 即可**; 返回值是写入后的真实快照, 建议写完回读确认 |
| 文档 | `document.list` | `document_meta` | 只返回当前文档元数据与工程数量 (与 `events.poll` 抹掉文档名的隐私口径一致), 不返回绝对路径 |

**明确不提供的能力** (查过代码确认无法安全暴露):
`document.new` / `open` / `close` (单窗口单实例引擎, 且会丢弃未保存改动)、液化一次性接口 (交互式会话 + 独占事务)、
洋葱皮写 (与 UI 推导状态失步)、关键帧移动/复制/剪贴板、笔型声明与笔尖校准写入、倾角全局设置、参数化导出。

## 3. 安装与安全边界

- 四重解压预算: 条目 ≤512 / 单条目 ≤32 MiB / 总量 ≤64 MiB / 压缩比 ≤100 (防压缩炸弹)。
  中央目录声明的 `size` / `compressedSize` 只做前置快速拒绝; **解压期按实际写出字节记账**: 单条目实际写出 ≤32 MiB 且不超过剩余总量预算 (总量 ≤64 MiB),
  实际写出字节 > 声明 `compressedSize` × 100 判为压缩炸弹 (声明 `compressedSize` 为 0 时只受单条目/总量约束) —— 声明值由攻击者控制, 声明 0 即可绕过总量与膨胀比。
- 读取预算: 脚本源码 ≤256 KiB / shader 源码 ≤256 KiB / wasm 模块 ≤16 MiB / JSON 与资源清单条目 ≤64 KiB / 图标 ≤1 MiB / 笔刷条目 ≤32 MiB; 超限读取按读取失败处理 (返回 null)。
- Zip Slip 双防线: 条目名 `PluginPathGuard` 校验 + 落盘前 `canonicalPath` 前缀复核; 重复条目拒绝。
- 安装不执行包内任何代码; 同 id 覆盖升级时立即销毁旧常驻沙盒与面板/工具/对话框缓存 (含 WebView 重载), 权限集变化 → 强制停用待重新确认; 卸载时同步清理 `plugin_store_<id>`、主入口与子面板/对话框/工具参数、工具栏固定项、面板位置/折叠态及插件快捷键绑定
- 高危权限 (`layer_write`/`selection_write`/`palette_write`/`canvas_write`/`export`/`network`/`brush_write`/`stylus_write`) 安装后默认停用, 必须经权限确认对话框显式授权。
- QuickJS: 内存上限 32 MiB / 栈 1 MiB / eval 5s / call 10s 中断超时; 不链接 quickjs-libc (无文件系统/OS 能力)。
- WASM: 像素预算 + 内存上限; **wasm3 无指令 fuel 机制**, 死循环模块会占住其专用工作线程 (宿主 UI/引擎不受影响), Kotlin 看门狗 (4s) 超时先隔离回调防预览卡死, 泄漏线程为已文档化限制; 源位图回收排队到工作线程在途渲染之后。
- `network` 权限对应 `net.*` 方法族 (见 §2.7): 协议白名单仅 http/https 且每跳复检、最多 3 跳; 不带 Cookie (全局 `CookieHandler` 存在即 fail-closed); 超时 ≤30s (同步 `net.fetch` ≤5s)、响应体 ≤32 MiB、请求头 ≤32 条; 每插件在途 ≤4 / 全局 ≤12; 响应体落 `filesDir/plugin_net/<id>/<job>.bin` 不驻内存; 插件停用/卸载/换文档即取消在途作业并清理。
- `brush_write` / `stylus_write` 分别覆盖用户笔刷库写操作与手写笔/数位板行为设置; 内置出厂笔刷一律不可改删。
- 严禁任何插件机制挂钩笔画热路径 (`MotionEvent` 采样 / `RecordingEvents` / 8ms 提交)。

## 4. 权限枚举

| 权限 | 风险 | 覆盖能力 |
|---|---|---|
| `document_meta` | 低 | 文档宽高/名称、视图态 (`canvas.zoomTo` / `setRotation` / `setMirror`)、事件拉取 (`events.poll` / `events.latest`) |
| `layer_read` | 低 | 图层树元数据与图层像素 (`pixels.read`) |
| `layer_write` | 高 | 建/改/删/合并图层, 滤镜与像素写回, 图层几何变换 |
| `selection_read` | 低 | 选区状态与存储选区列表 (`selection.info` / `selection.list`) |
| `selection_write` | 高 | 选区操作 |
| `palette_read` | 低 | 色板/当前色 |
| `palette_write` | 高 | 写入色板/渐变/图案/笔刷资源 (资源包四类导入统一复用此权限) |
| `canvas_write` | 高 | 画布尺寸/裁剪/翻转 (resize / crop / flip 协同禁止) |
| `export` | 高 | 发起导出 (SAF 确认) 与保存当前工程 (`document.save`) |
| `network` | 高 | `net.fetch` / `net.request` / `net.stream` / `net.result` / `net.cancel` |
| `brush_write` | 高 | 用户笔刷预设的建/改/删/复制 (`brush.presets.*`), 内置预设只读 |
| `stylus_write` | 高 | 手写笔与数位板行为设置 (`stylus.set*`) |

## 5. 线程与撤销模型

- 引擎线程 `reverie-render`: 所有文档读写 (`runCore`/`runLayerCore`); 插件像素桥 `pluginShaderReadSource`/`pluginShaderWritePreview` 只在此线程调用。
- 插件线程: `reverie-plugin-gl` (EGL) / `reverie-plugin-js` (QuickJS) / `reverie-plugin-wasm` (wasm3), 各自串行, 与引擎经有界 latch 交接。
- 滤镜会话: `beginFilterPreviewMulti` 备份 → 预览写回 (latest-state-wins 串行管线) → `commitFilterMulti` 单步撤销 / `cancelFilterMulti` 回滚; 协同逐层门控 (`ensureCollabEditTargetsEditable` + C++ `collabCanEditLayerIndex` 兜底)。
- 脚本写操作: `beginUndoMacro`/`endUndoMacro` 包裹 + `syncLayersFromNative` 镜像同步。
- 脚本 Host API 同步桥: 引擎线程有界等待默认 2500 ms, 主线程有界等待默认 1500 ms, 像素/几何操作放宽到 8000 ms;
  超时返回 `engine timeout` / `main thread timeout`, 排队期间文档代际已变则统一返回 `document changed during script run`,
  本次运行已被新运行或会话重置取代则返回 `script run superseded` (闭包内复核运行令牌, 过期运行的排队写操作直接丢弃)。
  JS 运行时侧: 创建等待 3s, `eval` / `call` 等待 `timeoutMs + 2000` ms, 超时返回 `script host wait timed out`。
- 文档切换/新建/回主页/`onCleared` 均调用 `resetPluginRuntimeState()` 清理会话与运行时。

## 6. 入口与 UI

- 主页设置 → 工具组 → 「插件管理」子页; 绘画页设置面板 → 高级 → 「插件管理」对话框; 点击插件卡片打开「插件详情对话框」(分页签展示概览与 `readme` Markdown 文档、可执行操作与权限明细)
- 滤镜页一级分类末尾「插件滤镜」→ 选择器 → 底部声明式参数会话面板 (预览开关/重置/放弃/应用)。
- **工具注册**: 启用且已授权 `layer_write` 的脚本插件, 按 manifest 的 `tools[]` **每一条注册成一个独立工具**
  (全部工具面板「插件工具」分区与「自定义工具栏」均单独列出, 可固定到主工具栏)
  选中后底部「插件工具」使用与内置工具同款的紧凑玻璃胶囊 (`ToolFloatPanel`), 主行包含图标、工具名、参数折叠开关、运行与关闭按钮, 支持工具级独立 `params` 文件 (参数按 `tool:<pluginId>:<toolId>` 落 prefs),
  宏工具**不属于绘制工具集合**, 选中不落笔 (`currentToolId` 恒为 `Tool.PLUGIN`, 具体由 `activePluginToolKey` 记录)
  未声明 `tools[]` 的脚本插件不再出现在工具列表里 (旧的统一 `Tool.PLUGIN` 入口已取消)
- **悬浮面板与对话框**: 启用脚本插件按 manifest 的 `panels[]` / `dialogs[]` 声明悬浮面板 (最多同时打开两个, 各占 `UiPanelSlot.PLUGIN_PANEL_A/B`, 参与孔径保护与 50% 运笔避让, 顶部居中拖动手柄 + 可折叠成 46dp 悬浮小球 + 横竖屏尺寸变化实时夹取) 与对话框
  支持三种内容形态 (`panels[]` 宽高 `160..420` / `120..480`, `dialogs[]` 宽高 `220..460` / `140..480`, 对话框支持标题图标):
  1. **声明式参数**: 声明了 `params` 时渲染紧凑参数列表 + 重置/运行, 参数按 `panel:<pluginId>:<panelId>` 或 `dialog:<pluginId>:<dialogId>` 独立落 prefs
  2. **扩展控件树 + 常驻 QuickJS 沙盒**: 未声明 `html` 与 `params` 时走 `{surface:"panel"|"dialog", id, action, value, state}` 协议;
     打开面板/对话框期间保留 16MiB 轻量常驻 QuickJS 沙盒 (`PluginSurfaceSandbox`), 按 key 有界队列合流刷新与拖拽交互 (`Refresh` 忙碌时不丢失), 输入框 `input` 聚焦期间挂载 `TextInputGuard` 屏蔽画布快捷键, 关闭/停用/卸载/切文档即刻销毁
     控件树支持顶层可选 `width` (`160..360`) 及 19 种节点:
     - 布局容器: `section` / `row` / `column` / `grid` / `card`
     - 组件: `text` / `button` (`default`/`primary`/`danger`) / `slider` / `toggle` / `select` / `color` / `spacer` / `divider` / `input` / `progress` / `badge` / `tabs` / `swatches`
     - 自绘交互画布 `canvas`: 支持 7 种矢量指令 (`rect`/`circle`/`line`/`path`/`arc`/`gradientRect`/`text`, 最多 128 条) 与 RGBA8888 像素缓冲 (`pixelWidth`/`pixelHeight`/`pixelsBase64`, ≤256×256), 支持点击 `tap` 与拖拽 `move`/`end` (`liveDrag`) 回调
     上限: 节点 ≤64、深度 ≤4、`id` ASCII ≤64 且全树唯一、`label` ≤100; 整树 JSON 文本 ≤512 KiB; 校验失败整树拒绝
     逐节点上限: `title` ≤60 / `text` ≤500 / `input` ≤200 / `badge` ≤100 / `valueText` ≤40 / `select` 选项 1..16 (每项 ≤60) / `tabs` 2..6 (每项 ≤30) / `swatches` 1..24 / `path` ≤64 / `canvas` 文本 ≤64
     (注意与 `params.json` 的 `select` 1..64 条不同: 控件树的 `select` 只允许 1..16 条)
  3. **沙盒 WebView HTML UI**: `panels[]` 或 `dialogs[]` 声明 `html` 时 (可省略 `entry`), 按插件 ID 派生独立虚拟本地源 `https://<sanitized>-<hash>.plugin.reverie.local/`,
     关闭 `domStorage` 消除跨插件存储互通, HTML 响应头强制 CSP + `nosniff`, 加固 `WebChromeClient` 拦截弹窗/权限/定位并将 `console` 写入诊断日志, 拦截一切外部请求与跳转, 聚焦期间挂载 `TextInputGuard` 屏蔽画布快捷键,
     自动注入当前莫兰迪主题 CSS 变量 (`--rv-bg` / `--rv-panel` / `--rv-panel-hi` / `--rv-text` / `--rv-sub-text` / `--rv-accent` / `--rv-hairline` 等) 与 `window.reverie.{invoke, invokeAsync, log}` 白名单宿主桥 (`invokeAsync` 派发至 IO 协程真异步回传, 不覆盖事件下限), 折叠/关闭/覆盖升级即刻销毁重建
  脚本侧入口: `host.invoke("panel.open", {id})` / `host.invoke("dialog.open", {id})` 可主动打开自己的面板/对话框 (Compose 状态在主线程挂载, 宿主内部转投)
  工具面板登记 `UiPanelSlot.PLUGIN_TOOL_PANEL`, 滤镜会话面板登记 `PLUGIN_FILTER_PANEL`, 均接入避让三件套
- **全局快捷键与快捷操作窗**:
  - 全部已启用插件的动作、工具、面板、对话框与像素滤镜动态注册进 `ShortcutCatalog` (`ShortcutCategory.PLUGINS`, 下分 5 个小节), 键名以 `plugin_sc:<kind>:<pluginId>[:<itemId>]` 持久化, 冷启动先保留绑定直至异步扫描完成
  - 按键匹配按 4 级优先级执行 (内置自定义 > 插件自定义 > 内置默认 > 插件建议默认), 切换内置快捷键方案时保留用户插件绑定, 插件可在条目 `shortcut` 中声明不冲突的推荐快捷键
  - 快捷操作悬浮窗 (`QuickActionCatalog`) 全量覆盖脚本主入口、动作、工具、面板、对话框及像素滤镜, 冷启动同样保留已固定条目; 管理页与插件快捷小窗 (`UiPanelSlot.PLUGIN_WINDOW`) 均按资源包实际声明项展示导入按钮
    快捷动作 id 形态 (必须带 `plugin:` 前缀, 否则解析直接失败):
    `plugin:<pluginId>` (脚本主入口 / 滤镜会话) · `plugin:<pluginId>:<actionId>` · `plugin:<pluginId>:tool:<toolId>` · `plugin:<pluginId>:panel:<panelId>` · `plugin:<pluginId>:dialog:<dialogId>`
    (面板 key / prefs 命名空间用的是 `panel:<pluginId>:<panelId>`, 与快捷动作 id 不是同一套, 勿混用)
- **单插件多动作** (≈Krita `Extension.createAction`): `script_js` 可在 manifest 声明可选 `actions`:

  ```json
  { "actions": [
    { "id": "createLayer", "name": "Create layer", "entry": "main" },
    { "id": "createNotes", "name": "Create notes layer", "entry": "secondary" }
  ] }
  ```

  ≤8 条; `id` / `entry` 必须为 ASCII 标识符 (≤64), `id` 全表唯一, `name` 非空且 ≤100 字符, `entry` 缺省 `main`
  (脚本内对应的全局函数名); 任一条不合法 → 整份 manifest 拒绝 (`INVALID_ACTIONS`)。
  启用后每个动作注册为动态快捷动作 `plugin:<pluginId>:<actionId>` (标题「插件名 · 动作名」),
  触发时把该动作的 `entry` 交给脚本域再执行插件; 无 `actions` 声明时仍是 `plugin:<pluginId>` 跑 `main`。
  管理页脚本详情按声明列出动作按钮; 停用/卸载时整插件与逐动作两种 id 一并从动态目录回收。
- **脚本控制台** (≈Krita Scripter 子集): 管理页「脚本控制台」→ 多行代码输入 + 运行 + 滚动等宽输出 (显示上限 64KB)。
  与脚本插件共用 QuickJS 白名单沙盒与同一预算 (内存 32MiB / 栈 1MiB / eval 5s / call 10s);
  输入先在全局作用域 eval (函数声明落全局并捕获完成值), 若定义了 `main` 则 call `main({})`,
  否则把 eval 完成值 `JSON.stringify` 后输出; 异常与超时按原文追加进输出区。
  控制台可绑定一个已启用的脚本插件, `host.invoke` 的权限集与文档代际守卫**沿用该插件** (不新增任何绕过通道);
  未绑定时仅纯 JS 可用, 沙盒标识为 `console` 查不到任何插件, `host.invoke` 一律 fail-closed 拒绝 (`unknown plugin`)。
  运行前经 `beginPluginRun()` 在主线程自增运行令牌并对齐文档代际快照与事件下限 (与脚本插件同一入口), 因此控制台的令牌/代际守卫与事件可见范围与脚本插件完全一致, 绑定后即可直接调用宿主 API。
  输入上限 64KB (超限只提示不执行), 输出区滚动保留最近 64KB。
- 运行日志: 管理页「运行日志」(`PluginDiagnostics`, 512KB 滚动, 可进诊断报告)。
- **会话互斥**: 插件滤镜会话与内置滤镜会话共用引擎 `m_filterBackups` 备份表, 二者互斥 ——
  内置会话进行中拒绝开启插件会话; 开启内置会话时先回滚插件预览 (引擎队列 FIFO 保序)。

## 7. 示例与验证

- 示例包源: `plugin-samples/` (含 `sample-tint-filter` / `sample-palette` / `sample-layer-macro` / `sample-pixel-macro` / `sample-wasm-invert` / `sample-ui-studio`); 打包: `./scripts/make_plugin_samples.sh` (同时生成 Zip Slip/压缩炸弹/坏 manifest 等恶意测试包于 `dist/malicious/`, 不入库)
- 机械门禁: `compileDebugKotlin` / `testDebugUnitTest` (model/plugin 单测) / `lintDebug`; 动 C++ 或 Bridge 后双 ABI 重编 + `check_jni_symbols.sh` + `check_native_symbols.sh`。
- 沙盒 host 单测: `./scripts/test_plugin_sandbox.sh` (g++/gcc 直编 quickjs+wasm3, 不依赖 NDK):
  覆盖 sample-wasm-invert 1080x1920 真实尺寸内存扩容、像素预算、QuickJS host 桥往返、中断超时、内存上限。
- **已知环境限制**: 开发机 Waydroid 为 x86_64 + ARM 翻译, 本应用 (arm64 重型 Krita 引擎) 启动长期停留闪屏/ANR, 无法完成 UI 真机验收; 真机回归需在 ARM 设备执行 (见 PR 说明)。