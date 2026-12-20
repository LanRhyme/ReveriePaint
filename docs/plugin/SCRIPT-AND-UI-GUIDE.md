# QuickJS 脚本与交互 UI 开发指南

> 覆盖范围: QuickJS 沙盒、声明式参数、21 种控件树 DSL (`PluginWidgetTree`)、沙盒 WebView HTML 宿主 (`PluginWebViewHost`)、工具落笔回调 (`PluginStrokeSession`)、跨插件总线、定时任务、手柄与内置快捷键

---

## 1. QuickJS 运行环境 (`script_js`)

- **沙盒资源配额**:
  - 宏脚本与控制台: 堆 `32 MiB`、栈 `1 MiB`、`eval` 超时 `5000 ms`、`call` 超时 `10000 ms`
  - 控件树常驻面板/对话框 (`PluginSurfaceSandbox`) 与工具落笔会话 (`PluginStrokeSession`): 堆 `16 MiB`、栈 `1 MiB`
- **内置全局辅助对象**:
  - `host.invoke(method, argsObject) -> string`: 返回 JSON 字符串 `{"ok":bool,"value":...|"error":...}`，参数不可 JSON 序列化（如 `BigInt` / 循环引用）时会抛出 JS 异常，未显式 `return` 或返回 `undefined` 时 `value` 收口为 `null`
  - `host.log(...args)`: 写入 `PluginDiagnostics` 日志流（底层经内部 `__log` 通道）；在「脚本控制台」执行期间同步以 `[log] <msg>` 实时回显至控制台输出区
  - `console.log` / `console.info` / `console.warn` / `console.error`: `host.log` 的标准全局别名，同样写入 `PluginDiagnostics` 并实时回显到脚本控制台
  - `host.base64.encode(Uint8Array) -> string` / `host.base64.decode(string) -> Uint8Array`: 沙盒启动时注入的零依赖二进制编解码，专为 `pixels.read` / `pixels.write` / `wasm.run` / `workspace.*` / `file.*` 服务
- **入口函数**: 默认 `function main(params)`；若通过 `actions[]` / `tools[]` / `panels[]` / `dialogs[]` / `homeWidgets[]` / `jobs.afterScript` 触发，宿主按声明调用对应全局函数名，函数必须声明在全局作用域

```js
function invoke(method, args) {
  const res = JSON.parse(host.invoke(method, args || {}));
  if (!res.ok) throw new Error(res.error || "host invoke failed");
  return res.value;
}

function main(params) {
  const doc = invoke("document.info");
  console.log("canvas:", doc.width, "x", doc.height, "params:", JSON.stringify(params));
  return { ok: true };
}
```

### 1.1 脚本内按需调用 WASM (`wasm.run`)

`script_js` 插件可在申请 `document_meta` 权限后，通过 `wasm.run` 在纯内存预乘 RGBA8 缓冲上直接运行同包内的 `.wasm` 模块（无须注册为独立滤镜插件），常与 `pixels.read` / `pixels.write` 配合使用:

```js
const raw = invoke("pixels.read", { x: 0, y: 0, width: 256, height: 256 });
const out = invoke("wasm.run", {
  module: "wasm/invert.wasm",
  entry: "process",       // 可选，默认 "process"（支持 rv_alloc + process_buf 非零指针协议）
  width: raw.width,
  height: raw.height,
  data: raw.data,
  params: { strength: 1.0 },
  timeoutMs: 2000         // 可选，默认 2000，范围 100..4000 ms
});
invoke("pixels.write", { x: 0, y: 0, width: out.width, height: out.height, data: out.data });
```

### 1.2 大画布局部贴图 (`layers.stampImage`)

`pixels.write` 受文档总像素 `4M px` 上限约束，在 A4 300dpi、3K/4K 等大画布上即使只写一张 `1024×1024` 小图也会被拒。只需把一张 PNG/WebP 合成进目标图层时，改用 `layers.stampImage`（仅需 `layer_write` 权限，不限制画布总像素）:

```js
// data: PNG/WebP 原始字节的 Base64（例如由 Canvas.toDataURL 去掉 data URL 前缀）
const res = invoke("layers.stampImage", { index, x: 120, y: 80, data: pngBase64 });

// 或先用项目 workspace 暂存图片字节，再按 key 引用（workspace.put 需要 workspace 权限）
invoke("workspace.put", { key: "render/latest.png", data: pngBase64 });
const res2 = invoke("layers.stampImage", { index, x: 120, y: 80, workspace: "render/latest.png" });
```

- **输入**: Base64 PNG/WebP (`data`) 或本插件 `workspace` key（`workspace`），二者只能传一个；单张最长边 `<= 2048 px`、编码 `<= 16 MiB`。只限制贴图自身尺寸，不限制文档总像素
- **放置**: `x`/`y` 为文档坐标且缺省为 `0`；允许贴图部分出画，按画布边界裁剪；`index` 缺省当前图层
- **写入语义**: 按 Alpha 叠加到目标图层，不按选区裁剪；复用引擎 `stampBitmap` 形成单步撤销；返回 `{index, x, y, width, height}`；蒙版、锁定、组、背景层与调整层会被拒绝
- **线程与会话**: 解码和 workspace 读取在工作线程进行，必须在非主线程调用（WebView 请走 `window.reverie.invokeAsync`）；滤镜会话、变换预览、实时容差填充、落笔过程与协同不可编辑图层会被拒绝

---

## 2. 控件树 DSL (`PluginWidgetTree`)

当 `panels[]` 或 `dialogs[]` 未声明 `html` 且未声明 `params` 时，以及 `homeWidgets[]` 未声明 `html` 时，宿主在 `PluginSurfaceSandbox` 内保留 `16 MiB` 常驻 QuickJS 实例并按无状态重入协议渲染控件树:

- **入参 `ctx`**: `{ "surface": "panel" | "dialog" | "home_widget", "id": "<panelOrDialogId | widgetId>", "action": string | null, "value": any, "state": object }`（点击对话框「确定」按钮时下发 `action = "__confirm__"`；主页小组件的 `surface` 为 `"home_widget"`，`id` 为小组件 id）
- **返回值**: `{ "tree": { "title"?: string, "width"?: number, "items": [...] }, "state"?: object }`
- **严格校验**: 控件树校验采用 fail-closed，数值不自动钳制、缺失 `label` 不回落，任何违规直接整树报错

### 2.1 结构上限

| 限制项 | 上限 | 说明 |
|---|---|---|
| 整树 JSON 字节 | `512 KiB` | 含自绘 `canvas` 内联像素 |
| 常规节点总数 | `64` | `list` 内部项单独记账 |
| 嵌套深度 | `4` | 顶层 `items` 为第 `1` 层 |
| `tree.width` | `160..360` | dp |
| `id` | `<= 64` | ASCII 标识符，全树唯一 |
| `title` / `label` | `<= 60` / `<= 100` | 字符数 |
| `text` / `input` / `badge` / `valueText` | `500` / `200` / `100` / `40` | 字符数上限 |
| `select` 选项 / `tabs` / `swatches` | `1..16` / `2..6` / `1..24` | 控件树 `select` 上限为 `16` 条 |

### 2.2 全部 33 种节点类型

1. **容器类 (6 种)**:
   - `section`: `{ "type": "section", "label": "Section", "items": [...] }`（`items` 必须非空）
   - `row`: `{ "type": "row", "gap"?: 6, "equal"?: true, "items": [...] }`
   - `column`: `{ "type": "column", "gap"?: 6, "items": [...] }`
   - `grid`: `{ "type": "grid", "columns": 2, "gap"?: 6, "items": [...] }`
   - `card`: `{ "type": "card", "title"?: "Title", "items": [...] }`
   - `collapsible`: `{ "type": "collapsible", "id"?: "adv", "title": "Advanced", "expanded"?: false, "items": [...] }`（给出 `id` 时展开/收起同步通知脚本）
2. **基础组件与扩展组件 (24 种)**:
   - `text`: `{ "type": "text", "label": "Key", "value": "Val" }`
   - `button`: `{ "type": "button", "id": "go", "label": "Apply", "style"?: "default" | "primary" | "danger" }`
   - `slider`: `{ "type": "slider", "id": "s", "label": "Opacity", "value": 0.5, "min": 0, "max": 1, "step": 0.05 }`（`value` 必须严格在 `[min, max]` 内）
   - `toggle`: `{ "type": "toggle", "id": "t", "label": "Enable", "value": false }`
   - `select`: `{ "type": "select", "id": "sel", "label": "Mode", "value": 0, "options": ["A", "B"] }`（`value` 为下标）
   - `color`: `{ "type": "color", "id": "c", "label": "Tint", "value": "#FF8A65" }`
   - `spacer` / `divider`: `{ "type": "spacer" }` / `{ "type": "divider" }`
   - `input`: `{ "type": "input", "id": "in", "label": "Name", "value": "", "placeholder"?: "..." }`（聚焦自动挂 `TextInputGuard` 防快捷键误删图层）
   - `progress`: `{ "type": "progress", "label": "Progress", "value": 0.5, "valueText"?: "50%" }`（`value ∈ [0, 1]`）
   - `badge`: `{ "type": "badge", "label": "Status", "value": "Ready", "tone"?: "neutral" | "accent" | "warning" | "error" }`
   - `tabs`: `{ "type": "tabs", "id": "tab", "options": ["A", "B"], "value": 0 }`
   - `swatches`: `{ "type": "swatches", "id": "sw", "label"?: "Colors", "colors": ["#FF0000"], "selected"?: 0, "columns"?: 6 }`
   - `stepper`: `{ "type": "stepper", "id": "st", "label": "Count", "value": 4, "min": 1, "max": 10, "step"?: 1, "unit"?: "px" }`
   - `range_slider`: `{ "type": "range_slider", "id": "rs", "label": "Range", "low": 0.2, "high": 0.8, "min": 0, "max": 1, "step"?: 0.05, "unit"?: "%" }`（松手回传 `{ low, high }`）
   - `chips`: `{ "type": "chips", "id": "ch", "label"?: "Tags", "options": ["A", "B"], "selected": [0], "multi"?: true }`（回传选中下标数组）
   - `dropdown`: `{ "type": "dropdown", "id": "dd", "label": "Blend", "options": ["..."], "value": 0 }`（最多 `32` 项，弹出莫兰迪下拉菜单）
   - `callout`: `{ "type": "callout", "title"?: "Tip", "text": "...", "tone"?: "info" | "success" | "warning" | "error" }`
   - `stat`: `{ "type": "stat", "label": "FPS", "value": "120", "delta"?: "+5%", "tone"?: "neutral" | "accent" | "success" | "warning" | "error" }`
   - `kv`: `{ "type": "kv", "items": [{ "key": "Engine", "value": "Krita" }] }`（`1..16` 条）
   - `textarea`: `{ "type": "textarea", "id": "ta", "label": "Notes", "value": "", "placeholder"?: "...", "lines"?: 3, "maxLength"?: 500 }`
   - `icon_button`: `{ "type": "icon_button", "id": "ib", "icon": "brush" | "pkg:icons/a.png", "label"?: "...", "style"?: "default" | "primary" | "danger", "active"?: false }`
   - `curve`: `{ "type": "curve", "id": "cv", "label"?: "Curve", "points": [[0,0],[1,1]], "height"?: 120 }`（交互编辑 `2..12` 个控制点，点空处新增、双击中间点删除）
   - `angle`: `{ "type": "angle", "id": "ag", "label": "Angle", "value": 90, "step"?: 1 }`（圆形角度旋钮 `0..360°`）
3. **自绘交互画布 `canvas`**:
   - 字段: `{ "type": "canvas", "id"?: "pad", "label"?: "...", "width"?: 220, "height": 120, "background"?: "#1E1E1E", "commands"?: [...], "pixelWidth"?: 64, "pixelHeight"?: 64, "pixelsBase64"?: "...", "liveDrag"?: false }`
   - 矢量指令上限 `128` 条，支持 7 种指令（逻辑 dp 坐标）: `rect`、`circle`、`line`、`path`（`<= 64` 点）、`arc`、`gradientRect`、`text`（`<= 64` 字符）
   - 像素缓冲最大边长 `256`、总像素 `<= 65536`（`RGBA8888`）
   - 给出 `id` 时响应点击与拖拽，回传 `{ "phase": "tap" | "move" | "end", "x": 0..1, "y": 0..1 }`
4. **位图原语 `image`**:
   - 字段: `{ "type": "image", "label"?: "...", "width"?: 160, "height": 120, "fit"?: "contain" | "cover" | "fill", "radius"?: 8, "source": ... }`
   - 边长 `16..360 dp`，圆角 `<= 24 dp`，`source` 三选一且严禁外部路径:
     - `{ "type": "workspace", "key": "...", "rev"?: "v1" }`（推荐大图，替换同 key 须更新 `rev` 刷新缓存）
     - `{ "type": "package", "path": "assets/preview.png", "rev"?: "v1" }`
     - `{ "type": "inline", "dataBase64": "..." }`（解码后 `<= 64 KiB`）
5. **虚拟化列表 `list`**:
   - 字段: `{ "type": "list", "label"?: "...", "height": 200, "gap"?: 6, "items": [ { "key"?: "row1", "nodes": [...] } ] }`
   - 视口高度 `60..480 dp`，单个列表最多 `200` 项，单项内最多 `12` 节点，整树所有列表合计 `<= 1600` 节点（项内禁止嵌套 `list`）
6. **顶层折叠状态 `collapsedStatus` 与 `panel.setStatus`**:
   - 控件树顶层支持可选 `collapsedStatus: { text?, subText?, badge?, color?, progress?, progressColor? }`
   - 浮动面板收起且带有 `text` 时自动伸展为 `46dp` 高紧凑状态胶囊（最长 `160dp`）；无 `text` 时维持 `46dp` 圆球并可叠加角标、色点与外圈进度环
   - HTML 与参数面板也可通过 `panel.setStatus` 随时更新收起态状态，并通过 `panel.setIcon` 动态修改工具栏/浮球图标

---

## 3. 沙盒 WebView HTML 宿主 (`PluginWebViewHost`)

当 `panels[]` 或 `dialogs[]` 在 manifest 中声明 `"html": "ui/index.html"` 时启用完整 WebView 界面:

- **源与安全策略**:
  - 宿主按 `pluginId` 生成确定性虚拟源 `https://<sanitized>-<hash16>.plugin.reverie.local/<path>`
  - `domStorageEnabled = false`（`localStorage` / `sessionStorage` 不可用）、禁用外部 HTTP/HTTPS 导航与跳转，所有资源必须位于本插件包目录内，持久化请调用 `store.*` KV 接口
  - 拦截并吞掉原生 `alert` / `confirm` / `prompt` 弹窗，请在 HTML 页面内部自绘 Toast 反馈
  - HTML 响应强制下发 `X-Content-Type-Options: nosniff` 与严格 CSP：`default-src 'self' 'unsafe-inline' data: blob:; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self';`（禁止外链字体、CDN 与跨域 `fetch`）
  - 聚焦时自动挂载 `TextInputGuard`，折叠/关闭/覆盖升级时销毁实例并回收内存；运行期面板最大高度会按 `min(declaredHeight, hostHeightDp - 96)` 夹取，页面应设置 `overflow-y: auto` 适配小屏
- **自动注入样式变量 (`--rv-*`)**:
  - `--rv-bg` / `--rv-panel` / `--rv-panel-hi` / `--rv-text` / `--rv-sub-text` / `--rv-accent` / `--rv-accent-hi` / `--rv-on-accent` / `--rv-hairline` / `--rv-warning` / `--rv-error` / `--rv-radius-panel` / `--rv-radius-card`
  - 注意颜色变量为 `rgba(...)`、圆角变量带 `px` 单位，请直接在 CSS 中用 `var(--rv-*)` 引用，不要当作十六进制色值拆解
  - 宿主主题切换时实时更新 CSS 变量并触发 `window` 上的 `"reverie-theme-change"` 自定义事件
- **自动注入桥接对象 (`window.reverie`)**:
  - `window.reverie.invoke(method, argsObject)` — 同步调用（返回已解析的 `{ok, value|error}` 对象）；受全局互斥锁限制（超 `2s` 返回 `host busy`）且与宏脚本/控制台互斥
  - `window.reverie.invokeAsync(method, argsObject)` — 在 IO 协程异步执行的 `Promise<{ok, value|error}>`，强烈建议在面板轮询与常规交互中优先使用并做好 `ok === false` 静默降级
  - `window.reverie.on(type, handler)` / `window.reverie.off(type, handler)` — 订阅宿主推送事件（需具备 `document_meta` 权限），支持精确事件名、`*` 全事件以及 `"pointer"` 实时指针推送（按约 `32ms` 增量节流），`on()` 返回取消订阅函数
- `window.reverie.closePanel()` — 从 WebView 内主动关闭当前宿主浮动面板（主页小组件没有可关闭的浮动面板，调用为空操作）
- `window.reverie.log(...args)` — 转发至 `PluginDiagnostics`（单条截断 `500` 字符）

### 3.1 主页小组件 (`homeWidgets[]`)

`script_js` 插件可在 `manifest.json` 声明 `homeWidgets[]`，宿主将其注册为画室主页的可自定义卡片:

- **声明字段**: `id`（ASCII 标识符）、`name`、`description?`、`icon?`、`entry`（控件树入口）与 `html`（沙盒 HTML 入口）至少给出其一；给出 `html` 时可附带 `height`（`96..480 dp`，内容区高度）；单插件最多 8 个
- **添加与布局**: 用户在主页右上角「编辑布局」中从「已隐藏卡片」托盘添加，小组件与内建卡片一起拖拽排序、隐藏并持久化到 `home_card_layout`；最多同时展示 4 个插件小组件
- **控件树入口**: 宿主以 `{ surface: "home_widget", id: "<widgetId>", action, value, state }` 调用 `entry`，脚本返回 `{ tree, state }`（控件树结构、上限与交互回传规则同面板）。卡片宽度由主页栏宽决定，`tree.width` 被忽略；`tree.title` 可选（卡片标题由宿主显示 `homeWidgets[].name`）
- **HTML 入口**: 复用与面板相同的沙盒 WebView、CSP、`--rv-*` 主题变量与 `window.reverie` 桥接，页面填满声明高度的内容区；进入编辑布局时暂停加载，完成后重新载入
- **刷新与生命周期**: 卡片右上角刷新按钮对控件树重新调用入口（`action = null`），对 HTML 重新载入 WebView；只有滚动进入视口的小组件才保留常驻沙盒，滚出视口会销毁沙盒并保留控件树缓存、HTML WebView 同步卸载，隐藏或离开主页则完全清理；编辑布局时 HTML WebView 也会暂停加载；插件停用/卸载同步隐藏并清理，覆盖升级自动刷新
- **运行上下文**: 主页没有打开的画布文档，`document.*` / `layers.*` / `pixels.*` 等文档接口可能失败或返回空，请优先使用 `store.*` / `settings.*` / `palette.*` / `net.*` 等应用级接口并始终检查返回值的 `ok`。权限校验与其它 `script_js` 入口完全一致

```json
{
  "id": "palette",
  "name": "Home Palette",
  "description": "Quick swatches on the home page",
  "entry": "homePalette"
}
```

```js
function homePalette(ctx) {
  var state = ctx.state || {};
  if (typeof state.swatch !== "number") state.swatch = 0;
  if (ctx.action === "pick" && typeof ctx.value === "number") state.swatch = ctx.value;
  var colors = ["#6D8A96", "#A68A7B", "#8E9E82", "#B58D8D"];
  return {
    state: state,
    tree: {
      items: [
        { type: "swatches", id: "pick", colors: colors, selected: state.swatch, columns: 4 },
        { type: "text", label: "Selected", value: colors[state.swatch] }
      ]
    }
  };
}
```

---

## 4. 工具落笔回调 (`PluginStrokeSession`)

`script_js` 插件在 `manifest.tools[]` 中为工具配置 `stroke: { onStart, onMove, onEnd, intervalMs? }` 后，用户使用该工具在画布落笔时宿主会在独立派发线程异步调用对应函数

### 4.1 铁律与能力边界

1. **绝不阻塞落笔线程**: 宿主拷贝轨迹点并投递队列后立即继续渲染与笔刷计算
2. **禁止 `host.invoke`**: 会话的运行令牌被锁为 `STROKE_CALLBACK_TOKEN`，回调内任何 `host.invoke` 调用都会直接被拒并返回 `script run superseded`
3. **连续失败断路**: 单次超时或抛错仅丢弃本次参数补丁；连续失败达上限后自动断开工具并销毁会话，但已落到画布的墨迹完整保留

### 4.2 `ctx` 入参与返回值白名单

- 宿主直接将实时文档像素坐标、压感、`phase` 与快照注入 `ctx.snapshot`（仅包含确实取到的分组: `doc`、`view`、`brush`、`selection`，未取到的分组整组缺席）
- 回调可返回 `null` / `undefined`（保持原状）或以下白名单字段对象:
  - `size`: 实时调制笔刷尺寸
  - `opacity`: 实时调制不透明度 (`0..1`)
  - `flow`: 实时调制流量 (`0..1`)
  - `secondaryColor`: 副色（`#RRGGBB`）
  - `overlay`: 直接在**回调专用叠加层**渲染即时矢量辅助图形（需插件已具备 `layer_read` 权限，抬笔或断开自动清空，不覆盖 `overlay.set` 宿主层）

---

## 5. 跨插件总线与定时任务 (`bus.*`, `jobs.*`)

- **跨插件总线 (`bus.*`)**:
  - 必须在 `manifest.json` 同时申请 `plugin_bus` 权限并在 `bus.publish` / `bus.subscribe` 中列出精确主题（如 `"org.demo.palette.updated"`）
  - `bus.emit({ topic, payload })` 自动绑定不可伪造的发送方 `from = pluginId`
  - `bus.poll({ since? })` 仅返回当前插件声明订阅主题下 `seq > since` 的消息
- **定时任务 (`jobs.*`)**:
  - `jobs.after({ delayMs, method, args })` 与 `jobs.afterScript({ delayMs, entry, args })` 支持最大 `10` 分钟延时，每插件最多同时存在 `8` 个挂起任务
  - 插件停用、覆盖升级、卸载或切换文档时自动按 `pluginId` 取消全部在途定时器与网络任务
  - 定时触发时仍重新校验 `authEpoch`、`docGen`、权限集与当前是否忙碌，不构成越权绕过路径

## 6. 手柄与内置快捷键

数字按键继续使用 `actions[].shortcut`。模拟摇杆由 `gamepad.axes.*` 读取，插件可以把任意一侧的摇杆映射到已授权的内置动作。
`shortcut.list` 返回本地化目录。展示 `name` 和 `categoryName`，存储 `id`，用 `granted` 和 `permissions` 提示缺少的权限。
接口字段及错误见[Host API 手册](./HOST-API-REFERENCE.md#内置动作与授权)。

### 6.1 无常驻面板的 QuickJS 插件

下面的例子每次向上拨左摇杆把视图缩放至 100%。合并以下字段到 `script_js` 插件的 manifest 中。

```json
{
  "permissions": ["document_meta"],
  "listeners": [
    {"event": "gamepad.axes.changed", "entry": "onAxes", "throttleMs": 50}
  ]
}
```

每次回调使用独立沙盒。用插件私有 KV 记住游标与方向，利用两个阈值防止摇杆在死区边缘反复触发。

```js
function onAxes() {
  const read = (method, args) => JSON.parse(host.invoke(method, args))
  const saved = read("store.get", {key: "stick"})
  if (!saved.ok) return {}
  const state = saved.value.value ? JSON.parse(saved.value.value) : {seq: 0, held: false}
  const batch = read("gamepad.axes.poll", {since: state.seq, max: 128})
  if (!batch.ok) return {}
  const {events, current, dropped} = batch.value
  let fire = false
  if (dropped) {
    state.held = current.leftY < -0.35
  } else {
    for (const sample of events) {
      if (sample.leftY >= -0.35) state.held = false
      if (!state.held && sample.leftY < -0.65) {
        state.held = true
        fire = true
      }
    }
  }
  state.seq = current.seq
  const written = read("store.set", {key: "stick", value: JSON.stringify(state)})
  if (written.ok && fire) read("shortcut.run", {id: "zoom_100"})
  return {}
}
```

通知只是读取提示。短拨和回中可能落在同一批样本中，不能只读取最后一个值判断是否曾拨动。
如需区分多个手柄，请按 `deviceId` 分别保存方向状态。切换文档时重置保存在插件存储中的游标和按住状态。

### 6.2 WebView 面板中按住连发

下面的示例需要 `document_meta` 和 `layer_write`。面板打开期间，左摇杆上下调笔刷大小，偏移越大间隔越短。
只在处理完一次请求后再安排下一次，避免异步请求堆积。面板销毁时随 WebView 停止。
若插件还声明了轴监听，请避免在两处执行相同动作。

```js
let direction = 0
let waitForCenter = false
async function step() {
  let delay = 80
  try {
    const res = await window.reverie.invokeAsync("gamepad.axes.get", {})
    if (!res.ok || document.hidden) {
      waitForCenter = true
      return
    }
    const y = res.value.leftY
    const next = Math.abs(y) < 0.4 ? 0 : Math.sign(y)
    if (next === 0) waitForCenter = false
    if (waitForCenter) return
    if (next !== 0) {
      const repeating = direction === next
      const id = next < 0 ? "brush_size_inc" : "brush_size_dec"
      const result = await window.reverie.invokeAsync("shortcut.run", {id, repeating})
      if (!result.ok && result.error !== "repeat throttled") {
        // 遇到禁止连发、权限不足或画布忙时，等摇杆回中后再开始
        waitForCenter = true
        return
      }
      delay = repeating ? Math.round(50 + 160 * (1 - Math.abs(y))) : 300
    }
    direction = next
  } catch {
    waitForCenter = true
  } finally {
    setTimeout(step, delay)
  }
}
step()
```
