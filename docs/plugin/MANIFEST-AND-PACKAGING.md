# 插件包结构、Manifest 与声明式参数规范

> 对应校验实现: [PluginManifest.kt](../../document-core/src/jvmSharedMain/kotlin/com/reverie/paint/model/plugin/PluginManifest.kt)、[PluginPathGuard.kt](../../document-core/src/commonMain/kotlin/com/reverie/paint/model/plugin/PluginPathGuard.kt)、[PluginParamSchema.kt](../../app/src/main/java/com/reverie/paint/model/plugin/PluginParamSchema.kt)、[PluginModelPack.kt](../../app/src/main/java/com/reverie/paint/model/plugin/PluginModelPack.kt)

---

## 1. `.revplugin` 打包规范与安装安全预算

`.revplugin` 为标准 ZIP 压缩包，根目录下必须包含 `manifest.json`，所有资源均以包内相对路径引用

### 1.1 解压与读取硬上限 (`PluginPackageLimits`)

| 预算项 | 上限值 | 说明 |
|---|---|---|
| 条目总数 (`MAX_ENTRIES`) | `512` | 含目录与文件条目 |
| 单条目解压后大小 (`MAX_ENTRY_BYTES`) | `32 MiB` | 安装期按实际写出字节实时记账 |
| 整包解压后总大小 (`MAX_TOTAL_BYTES`) | `64 MiB` | 超出即终止安装 |
| 压缩膨胀比 (`MAX_COMPRESSION_RATIO`) | `100x` | 实际写出 > 声明 `compressedSize * 100` 判为压缩炸弹 |
| 相对路径最大长度 (`MAX_PATH_LENGTH`) | `256` 字符 | — |
| `manifest.json` / `params.json` / 资源清单文本 | `64 KiB` | — |
| `README.md` (`MAX_README_BYTES`) | `128 KiB` | — |
| 图标 (`MAX_ICON_BYTES`) | `1 MiB` | 超限不加载图标 |
| 脚本源码 / Shader 源码运行时读取 | `256 KiB` | — |
| WASM 模块运行时读取 | `16 MiB` | — |

### 1.2 路径守卫 (`PluginPathGuard`) 与 Zip Slip 双防线

- 所有路径必须非空、`<= 256` 字符
- 禁止以 `/`、`\`、`~` 或 Windows 盘符（`C:` 等）开头
- 禁止反斜杠 `\`、ASCII 控制字符（`< 0x20` 或 `0x7F`）
- 任一路径段不得为 `.`、`..`、空段，也不得以 `.` 或空格结尾
- 解压落盘前复核 `File.canonicalPath` 严格落在目标插件目录前缀之内，存在重复条目时拒绝整包

---

## 2. `manifest.json` 完整字段参考

```json
{
  "schemaVersion": 1,
  "apiVersion": 1,
  "id": "org.example.studio",
  "name": "Example Studio",
  "version": "1.0.0",
  "minAppVersion": "1.12.0",
  "maxAppVersion": "2.0.0",
  "type": "script_js",
  "author": "Author",
  "description": "Plugin summary",
  "license": "GPL-3.0",
  "homepage": "https://example.com",
  "category": "Utility",
  "tags": ["macro", "ui"],
  "permissions": ["document_meta", "layer_read", "layer_write"],
  "script": "scripts/main.js",
  "params": "params.json",
  "icon": "icon.png",
  "readme": "README.md",
  "i18n": {
    "zh-CN": "i18n/zh-CN.json"
  },
  "bus": {
    "publish": ["org.example.state"],
    "subscribe": ["org.other.signal"]
  },
  "actions": [
    { "id": "runStep", "name": "Run Step", "entry": "runStep", "description": "Execute step", "shortcut": "Ctrl+Shift+P", "mode": "tap", "stylus": true },
    { "id": "holdTool", "name": "Hold Action", "entry": "onHoldStart", "mode": "hold", "onRelease": "onHoldEnd", "shortcut": "H" }
  ],
  "tools": [
    {
      "id": "inkHelper",
      "name": "Ink Helper",
      "icon": "icons/tool.png",
      "entry": "onToolRun",
      "params": "tool_params.json",
      "shortcut": "Alt+I",
      "holdTemporary": true,
      "stylus": true,
      "stroke": { "onStart": "onStrokeStart", "onMove": "onStrokeMove", "onEnd": "onStrokeEnd", "intervalMs": 16 }
    }
  ],
  "panels": [
    { "id": "mainPanel", "name": "Studio Panel", "html": "ui/panel.html", "width": 260, "height": 320, "holdMode": false, "stylus": true }
  ],
  "dialogs": [
    { "id": "exportDlg", "name": "Settings", "entry": "renderDialog", "width": 320, "height": 280, "stylus": false }
  ],
  "homeWidgets": [
    { "id": "palette", "name": "Home Palette", "description": "Quick swatches", "entry": "homePalette", "icon": "icons/palette.png" },
    { "id": "note", "name": "Quick Note", "html": "ui/note.html", "height": 180 }
  ],
  "listeners": [
    { "event": "tool.changed", "entry": "onToolChanged", "throttleMs": 120 }
  ]
}
```

### 2.1 顶层字段约束

| 字段 | 必填 | 类型 / 约束 |
|---|---|---|
| `schemaVersion` | 可选 | 缺省 `1`，当前仅支持 `1`（否则 `UNSUPPORTED_SCHEMA`） |
| `apiVersion` | 可选 | 缺省 `1`，范围 `1..1`（否则 `UNSUPPORTED_API_VERSION`） |
| `id` | 是 | `3..128` 字符，首字符为小写字母或数字，仅允许 `[a-z0-9._-]`，禁连续点与首尾点 |
| `name` | 是 | trim 后非空，`<= 100` 字符 |
| `version` | 是 | Semver 格式 `^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$` |
| `minAppVersion` | 是 | Semver 格式，安装时校验 `appVersion >= minAppVersion` |
| `maxAppVersion` | 否 | Semver 格式，给出时校验 `appVersion <= maxAppVersion` |
| `type` | 是 | `filter_shader` / `script_js` / `pixel_wasm` / `resource_pack` |
| `author` | 否 | `<= 100` 字符 |
| `description` | 否 | `<= 2000` 字符 |
| `license` | 否 | `<= 64` 字符，建议填 SPDX 标识（如 `MIT` / `GPL-3.0-or-later` / `Proprietary`），许可与商业边界见 [PLUGIN-POLICY.md](./PLUGIN-POLICY.md) |
| `homepage` | 否 | `<= 256` 字符，非空时仅允许 `http://` 或 `https://` |
| `category` | 否 | `<= 64` 字符 |
| `tags` | 否 | 字符串数组，`<= 8` 条，每条非空 `<= 32` 字符并自动去重 |
| `permissions` | 否 | 权限线名称数组，见 [HOST-API-REFERENCE.md](./HOST-API-REFERENCE.md)，含未知权限名直接拒绝整包 |
| `icon` / `readme` / `params` | 否 | 安全相对路径，声明则必须在包内存在 |
| `i18n` | 否 | `{locale: path}` 映射，最多 `16` 个条目，`locale` 匹配 `^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*$` |

### 2.2 按插件类型的入口字段要求

| `type` | 必填入口字段 | 说明 |
|---|---|---|
| `filter_shader` | `shader` | Fragment Shader 相对路径（如 `shaders/main.frag`），可附带 `params` |
| `pixel_wasm` | `wasm` | WASM 模块相对路径（如 `wasm/main.wasm`），可附带 `params` |
| `script_js` | `script` | QuickJS 脚本相对路径（如 `scripts/main.js`），可附带 `params`、`actions`、`tools`、`panels`、`dialogs`、`homeWidgets`、`bus`、`models.json` |
| `resource_pack` | 以下至少其一 | `palette` / `gradient` / `pattern` / `brushes`（`.kpp` / `.abr` 数组，上限 `32` 条） |

> 非 `script_js` 类型若声明 `tools`、`panels`、`dialogs` 或 `homeWidgets` 会直接导致整份 `manifest.json` 被拒绝

### 2.3 `actions` / `tools` / `panels` / `dialogs` / `homeWidgets` 子声明规范

五类条目均最多声明 `8` 条，共享同一套可选说明与快捷键字段（`homeWidgets` 不使用 `shortcut` / `stylus`）:

- `id`: 必填，ASCII 标识符（`^[A-Za-z_][A-Za-z0-9_]{0,63}$`），在同数组内唯一
- `name`: 必填，非空且 `<= 100` 字符
- `entry`: `tools` 必填，`actions`/`panels`/`dialogs` 可选（缺省 `main`；若 `panels`/`dialogs` 声明了 `html` 则可省略 `entry`）
- `description`: 可选，`<= 200` 字符
- `shortcut`: 可选，`<= 64` 字符，仅限可打印 ASCII（`0x20..0x7E`）
- `icon` / `params`: 安全相对路径，声明即校验存在性与 `PluginParamSchema`
- `stylus`: 可选布尔值（缺省 `true`），控制该条目是否展示在手写笔侧键/隔空手势绑定器列表中
- `actions[].mode` / `onRelease`: `mode` 可选 `"tap"`（默认）或 `"hold"`（按住触发）；仅当 `mode == "hold"` 时允许指定 `onRelease` 回调入口，松开按键/笔键或窗口失焦时自动触发收尾并传入 `heldMs` 与 `pointer`
- `tools[].holdTemporary`: 可选布尔值（缺省 `false`），启用后支持长按快捷键临时切到该工具、松开后自动切回原工具
- `tools[].stroke`: 可选对象 `{ "onStart", "onMove", "onEnd", "intervalMs"? }`
  - 三个回调函数名均必填且须为 ASCII 标识符
  - `intervalMs` 缺省 `32`，合法范围 `1..32`（`ms`）
- `panels[]`: 支持 `html` 相对路径及可选声明初始宽高 `width` (`160..420`)、`height` (`120..480`)（运行时可通过 `panel.setBounds` 扩展调整到 `120..560` x `96..640 dp`）；支持 `holdMode: true` + `holdAnchor` (`"cursor" | "center" | "last"`) 按住呼出、松开自动收起/关闭
- `dialogs[]`: 支持 `html` 相对路径及可选 `width` (`220..460`)、`height` (`140..480`)
- `homeWidgets[]`: 声明主页小组件，`entry` 与 `html` 至少给出其一（`html` 优先），`html` 可附带 `height` (`96..480`，控件树形态自适应内容高度)；`icon` 用作卡片与托盘图标；小组件键为 `plugin:<pluginId>:<widgetId>`

### 2.6 `listeners` 后台粗粒度事件监听

`script_js` 插件可在 `manifest.json` 顶层声明 `"listeners": [ ... ]`（需具备 `document_meta` 权限，最多 `16` 条）:

手柄插件可声明 `{"event":"gamepad.axes.changed","entry":"onAxes","throttleMs":50}`。
启用此监听后，绘画窗口会接管摇杆移动以避免同时触发系统合成的方向键。实体按键仍使用原有快捷键。
通知是读取提示，轴值从 `gamepad.axes.get` 或 `gamepad.axes.poll` 获取。按住时可能没有新通知，连发前请重新读取当前状态。

- 每条对象仅允许 `{ "event", "entry", "throttleMs"? }`:
  - `event`: 须属于宿主事件白名单（`document.*`、`layers.changed`、`layer.activeChanged`、`selection.changed`、`brush.changed`、`brush.sizeChanged`、`brush.opacityChanged`、`brush.flowChanged`、`color.changed`、`tool.changed`、`tool.options.changed`、`guide.changed`、`gamepad.axes.changed`、`viewport.changed`、`history.changed`、`filter.committed`、`stylus.changed`、`stylus.button`、`animation.frameChanged`、`canvas.resized`、`panel.opened`、`panel.closed`、`panel.collapsed`、`panel.boundsChanged`、`shortcut.down`、`shortcut.up`）
  - `entry`: ASCII 标识符，宿主在空闲时异步调用并传入 `{ event, detail, seq, pointer }`
  - `throttleMs`: 可选整数，范围 `50..5000 ms`（缺省 `120 ms`），沙盒忙碌时静默跳过，绝不阻塞触摸与绘制热路径

### 2.4 `bus` 跨插件消息总线白名单

- 仅当 `permissions` 包含 `plugin_bus` 时才允许声明 `bus` 对象
- `bus` 仅允许 `publish` 与 `subscribe` 两个键，出现任何未知键即整包拒绝（fail-closed）
- 主题格式白名单: `^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$`，长度 `<= 64`，不做 `trim`，禁止通配符 `*`、大写与空白
- `publish` 与 `subscribe` 每项最多 `32` 个去重主题，两者互相独立，互不推导

### 2.5 `settings` 独立持久化设置页

插件可在 `manifest.json` 顶层声明 `"settings": { ... }`，宿主会在插件详情对话框中自动挂载「设置」标签页:

- `params` / `entry` / `html` 三者至少声明其一（`entry` 与 `html` 仅限 `script_js` 插件）
- `params`: 声明式参数表单文件路径（安全相对路径），宿主自动渲染表单、持久化到独立设置键并自带「恢复默认」按钮
- `entry`: QuickJS 控件树入口名，交互时以 `surface == "settings"` 重入调用，适合配合 `settings.*` 接口读写自定义配置
- `html` / `height`: 沙盒 WebView HTML 入口与可选高度（`140..480 dp`），页面内可通过 `window.reverie.invokeAsync('settings.*')` 读写持久化设置
- 出现 `params`、`entry`、`html`、`height` 以外的未知键或非法路径时整包拒绝（`INVALID_SETTINGS`）

---

## 3. `params.json` 声明式参数表单规范

```json
{
  "params": [
    { "key": "amount", "type": "float", "label": "Amount", "default": 0.5, "min": 0, "max": 1, "step": 0.01 },
    { "key": "radius", "type": "int",   "label": "Radius", "default": 4, "min": 1, "max": 64, "step": 2 },
    { "key": "invert", "type": "toggle","label": "Invert", "default": false },
    { "key": "tint",   "type": "color", "label": "Tint",   "default": "#FF8A65" },
    { "key": "mode",   "type": "select","label": "Mode",   "default": "soft",
      "options": [ { "value": "soft", "label": "Soft" }, { "value": "hard", "label": "Hard" } ] },
    { "key": "center", "type": "point2d","label": "Center","default": [0.5, 0.5], "min": [0, 0], "max": [1, 1] }
  ]
}
```

| 约束点 | 规则 |
|---|---|
| 控件数量 | 最多 `64` 个，`key` 为 ASCII 标识符（`<= 64`）且全表唯一 |
| `label` | `<= 100` 字符，缺省回落 `key` |
| `float` / `int` | 必须满足 `min < max`，`int.step >= 1`，`float.step >= 0`，步进自 `min` 起算并钳制 |
| `toggle` | `default` 为布尔值 |
| `color` | `#RRGGBB` 或 `#AARRGGBB` 十六进制字符串 |
| `select` | `options` `1..64` 条，每条 `{value, label?}` 的 `value` 非空 `<= 64` 字符且同一控件内不重复，`default` 必须命中选项之一 |
| `point2d` | `[x, y]` 浮点二元组，`min <= max`（允许 `min == max`），坐标系 `y` 轴向下（顶向下归一化） |
| 持久化键 | 主入口按 `plugin_params_<pluginId>`、工具按 `tool:<pluginId>:<toolId>`、面板按 `panel:<pluginId>:<panelId>`、对话框按 `dialog:<pluginId>:<dialogId>` 落 `prefs` |

---

## 4. `models.json` ONNX 模型清单约定 (`model.*`)

当脚本插件需要端侧推理时，在包根目录放置 `models.json`（不修改 `manifest.json`，宿主按约定路径自动发现）

```json
{
  "format": "reverie-models",
  "models": [
    {
      "name": "depth_small",
      "url": "https://cdn.example.com/models/depth.onnx",
      "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      "sizeBytes": 12345678,
      "inputs": [ { "name": "image", "dtype": "float32", "shape": [1, 3, 518, 518] } ],
      "outputs": [ { "name": "depth", "dtype": "float32", "shape": [1, 1, 518, 518] } ],
      "mean": [0.485, 0.456, 0.406],
      "std": [0.229, 0.224, 0.225],
      "outputMode": "minmax"
    }
  ]
}
```

- 顶层 `format` 必须为 `"reverie-models"`，出现任何未知键整份作废
- 最多 `8` 个模型，`name` 仅允许 `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`
- `url` 仅放行 `https://` + 纯 DNS 主机名（拒绝 `http`、URL 凭据与 IP 字面量），且下载每一跳复检非私网地址
- `sha256` 必须为 64 位小写十六进制，`sizeBytes <= 128 MiB`
- v1 输入/输出张量 `dtype` 仅支持 `float32`，模型文件下载后须通过 protobuf magic + 含 graph + 禁止 external data 四道嗅探

---

## 5. `i18n/<locale>.json` 本地化文件规范

```json
{
  "name": "本地化名称",
  "description": "本地化简介",
  "readme": "i18n/README.zh-CN.md",
  "params": {
    "amount": "强度"
  },
  "options": {
    "mode": {
      "soft": "柔和",
      "hard": "锐利"
    }
  },
  "actions": { "runStep": "执行步骤" },
  "tools": { "inkHelper": "勾线助手" },
  "panels": { "mainPanel": "工作室面板" },
  "dialogs": { "exportDlg": "导出设置" },
  "homeWidgets": { "palette": "主页色板" }
}
```

- 匹配顺序: 先精确匹配完整区域标签（如 `zh-CN` / `zh-Hans`），未命中再回落语言主标签（如 `zh`），最后回落 `manifest.json` / `params.json` 原文
- `readme` 字段若在本地化文件内覆盖，同样须通过 `PluginPathGuard` 与 `128 KiB` 大小上限校验
- `homeWidgets` 映射的小组件 id 与 `manifest.json` 中 `homeWidgets[].id` 一致，用于主页卡片标题与编辑托盘显示
