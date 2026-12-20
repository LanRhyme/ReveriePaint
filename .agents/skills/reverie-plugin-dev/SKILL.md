---
name: reverie-plugin-dev
description: 设计、脚手架生成、校验并打包 ReveriePaint `.revplugin` 插件（支持 QuickJS 脚本宏/工具/悬浮面板/对话框/WebView HTML、GLES Fragment Shader 滤镜、WASM 像素处理与色板/渐变/图案/笔刷资源包）
---

# ReveriePaint 插件开发指南

当需要为 ReveriePaint 新建、修改、校验或打包 `.revplugin` 插件时，遵循本 Skill 流程

## 1. 先查权威文档与范例（按需读取）

在设计或编码前，按插件形态查阅 [docs/plugin/](../../../docs/plugin/README.md):

- **总览与架构约束**: [docs/plugin/README.md](../../../docs/plugin/README.md)
- **包规范、Manifest 与 `params.json` 字段**: [docs/plugin/MANIFEST-AND-PACKAGING.md](../../../docs/plugin/MANIFEST-AND-PACKAGING.md)
- **全量 Host API 方法与权限表**: [docs/plugin/HOST-API-REFERENCE.md](../../../docs/plugin/HOST-API-REFERENCE.md)
- **QuickJS 脚本、33 种控件树、WebView HTML、落笔回调、总线与定时任务**: [docs/plugin/SCRIPT-AND-UI-GUIDE.md](../../../docs/plugin/SCRIPT-AND-UI-GUIDE.md)
- **Shader、WASM、资源包规范与测试**: [docs/plugin/SHADER-WASM-AND-ASSETS.md](../../../docs/plugin/SHADER-WASM-AND-ASSETS.md)
- **许可例外、商业与资源包边界及安全合规政策**: [docs/plugin/PLUGIN-POLICY.md](../../../docs/plugin/PLUGIN-POLICY.md)
- **可直接参考的官方示例**: [plugin-samples/](../../../plugin-samples/)（含 `selftest` 全能力自测插件）

---

## 2. 技术选型与权限最小化

| 需求场景 | 推荐 `type` | UI / 入口形态 |
|---|---|---|
| 图层/选区/笔刷/导出/动画自动化、文件交互、网络或 AI 推理 | `script_js` | 主入口 / `actions[]` 多动作 / `tools[]` 工具 / `panels[]` 面板 / `dialogs[]` 对话框 / `homeWidgets[]` 主页小组件 |
| 实时 GPU 图像滤镜（调色、卷积、光学特效） | `filter_shader` | `shaders/main.frag` + `params.json` |
| CPU 密集像素算法（C/C++/Rust/Zig 编译产物） | `pixel_wasm` | `wasm/main.wasm` + `params.json` |
| 色板、渐变、图案、`.kpp`/`.abr` 笔刷合集分发 | `resource_pack` | `palette` / `gradient` / `pattern` / `brushes` + `palette_write` 权限 |

交互 UI 形态优先级（仅 `script_js` 支持）:
1. 仅参数滑杆/选色/点选 → 用声明式 `params.json`（零代码自动匹配莫兰迪风格）
2. 需要实时状态反馈、列表、缩略图、自绘交互画布 → 用 **扩展控件树 DSL**
3. 需要复杂排布、HTML Canvas2D 或自定义视图 → 用 **沙盒 WebView HTML**（自动注入 `--rv-*` CSS 变量与 `window.reverie` 桥）

**最小权限原则**: 仅声明实际用到的方法所对应的 `permissions`；避免无谓申请 `HIGH` 风险权限导致用户弹窗警觉

---

## 3. 独立插件仓库规范（Submodule 标准布局）与初始化 / 校验 / 打包

### 3.1 仓库布局铁律（必读）

- **禁止在 ReveriePaint 客户端源码仓库内直接新建第三方插件**: `plugin-samples/` 仅用于官方内置样例
- **标准独立插件仓库结构**: 新建独立目录并 `git init`，将 ReveriePaint 官方仓库以**浅克隆 + 稀疏检出 Git Submodule** 挂载到 `vendor/reverie-paint/`，插件本体源码放在 `plugin/` 子目录，`pack.sh` 只打包 `plugin/`，彻底杜绝子模块与工程文件被误打进 `.revplugin`（注：`git submodule add --depth 1` 首次克隆仍会传输最新提交的全量对象，稀疏检出仅裁剪本地工作区；如需进一步压缩下载体积可加 `--filter=blob:none`）：

```text
my-reverie-plugin/
├─ .gitmodules                    # -> vendor/reverie-paint
├─ .gitignore                     # 忽略 dist/、*.revplugin、.DS_Store
├─ README.md                      # 仓库说明与子模块拉取步骤
├─ pack.sh                        # 调用 vendor/reverie-paint 内的 pack_plugin.py 打包 plugin/
├─ vendor/reverie-paint/          # git submodule（浅克隆 + 稀疏检出）
├─ rust/ | zig/                   # (可选) pixel_wasm --lang rust/zig 的源码工程（不打入包）
├─ plugin/                        # 真正打入 .revplugin 根目录的源码
│  ├─ manifest.json
│  ├─ params.json                 # (可选)
│  ├─ i18n/zh-CN.json
│  ├─ README.md
│  └─ scripts/ | shaders/ | wasm/ | ui/ | palettes/
└─ dist/                          # 打包输出目录（不入 git）
```

### 3.2 创建独立插件仓库与初始化脚手架

```bash
mkdir -p my-reverie-plugin && cd my-reverie-plugin && git init

# 1. 添加官方仓库为浅克隆子模块（若主干暂未合并插件 Skill，自动切至 feat/plugin-system）
git submodule add --depth 1 https://github.com/LanRhyme/ReveriePaint.git vendor/reverie-paint
if [ ! -f vendor/reverie-paint/.agents/skills/reverie-plugin-dev/SKILL.md ]; then
  git -C vendor/reverie-paint fetch --depth 1 origin feat/plugin-system
  git -C vendor/reverie-paint checkout -B feat/plugin-system origin/feat/plugin-system
fi

# 2. 开启稀疏检出，仅拉取 Skill、文档、官方样例与权限/模型契约（跳过原生 .so）
git -C vendor/reverie-paint sparse-checkout set --no-cone \
  .agents/skills docs/plugin plugin-samples \
  app/src/main/java/com/reverie/paint/model/plugin \
  app/src/main/java/com/reverie/paint/model/PluginMethodPermissions.kt \
  app/src/main/java/com/reverie/paint/model/PluginShortcutPolicy.kt \
  app/src/main/java/com/reverie/paint/model/ShortcutCatalog.kt

# 3. 使用 Skill 脚本初始化统一项目布局（plugin/ + pack.sh + .gitignore + README.md）
python3 vendor/reverie-paint/.agents/skills/reverie-plugin-dev/scripts/pack_plugin.py \
  --init . \
  --type script_js \
  --id org.example.myplugin \
  --name "My Plugin"
```

可选 `--type`: `script_js`、`filter_shader`、`pixel_wasm`、`resource_pack`；如需裸包目录可传 `--layout raw`

当 `--type pixel_wasm` 时可通过 `--lang {c,rust,zig}`（默认 `c`）选择语言骨架，其它类型会忽略该参数:

```bash
# C（默认）：生成 plugin/wasm/main.c，pack.sh 自动检测 clang 编译
python3 vendor/reverie-paint/.agents/skills/reverie-plugin-dev/scripts/pack_plugin.py \
  --init . --type pixel_wasm --lang c --id org.example.wasmc --name "Wasm C"

# Rust：生成 rust/ (no_std cdylib)，pack.sh 自动编译 wasm32-unknown-unknown 并拷贝至 plugin/wasm/main.wasm
python3 vendor/reverie-paint/.agents/skills/reverie-plugin-dev/scripts/pack_plugin.py \
  --init . --type pixel_wasm --lang rust --id org.example.wasmrs --name "Wasm Rust"

# Zig：生成 zig/ (build.zig + main.zig)，pack.sh 自动调用 zig build-exe 输出 plugin/wasm/main.wasm
python3 vendor/reverie-paint/.agents/skills/reverie-plugin-dev/scripts/pack_plugin.py \
  --init . --type pixel_wasm --lang zig --id org.example.wasmzig --name "Wasm Zig"
```

### 3.3 静态校验与打包 `.revplugin`
```bash
# 从项目根目录自动识别 plugin/ 并静态校验
python3 vendor/reverie-paint/.agents/skills/reverie-plugin-dev/scripts/pack_plugin.py --check .

# 校验并打包至 ./dist/<plugin_id>.revplugin（或直接运行 ./pack.sh）
./pack.sh
```

---

## 4. 开发期必避陷阱（高频 Bug 清单）

1. **Shader 预乘 Alpha**: `uInput` 与 `gl_FragColor` 均为**预乘** RGBA（`rgb <= a`），调色/反相须先 `rgb / max(a, 1e-5)` 还原，算完乘回 `a`，否则半透明边缘出现白/黑亮边
2. **Shader 坐标系**: `vTexCoord` 与 `point2d` 参数均为**顶向下**，不要重复上下翻转；参数 Uniform 名为 `u<key>`
3. **WASM 地址 `0` 优化消除**: 宿主将像素写在线性内存偏移 `0`，C 编译器会把对地址 `0` 的普通解引用优化掉，必须用 `volatile uint8_t *` 读写像素
4. **QuickJS `host.invoke` 解析与参数**: 返回值是 JSON **字符串**，脚本内必须 `JSON.parse(host.invoke(...))`；传入 `BigInt` 或循环引用对象会抛出 JS 异常
5. **工具落笔回调 (`tools[].stroke`) 禁 `host.invoke`**: 落笔回调运行在哨兵令牌下，任何 `host.invoke` 都会立即被拒返回 `script run superseded`；文档/视图/笔刷态只读 `ctx.snapshot`，辅助图形直接返回 `overlay` 字段
6. **控件树与 `params.json` 差异**:
   - `params.json` 中 `select` 最多 `64` 项，选项为 `{value, label}` 对象
   - 控件树 DSL 中 `select` 最多 `16` 项，选项为字符串数组，`value` 是整数下标；数值超 `[min, max]` 或缺失必填 `label` 会触发整树拒绝，不做隐式修正
   - 大图走 `image` 节点时优先使用 `workspace` / `package` 引用而非 `inline`（`inline` 上限 `64 KiB`），且更新同 key 位图时必须变更 `rev` 刷新缓存
7. **文本与路径规范**: 包内所有路径禁止 `..`、`.`、反斜杠、空格结尾或超 `256` 字符；`i18n/<locale>.json` 随包翻译名称、参数与菜单项
8. **色彩与事件 API 约定**:
   - `colors.current` 返回 `{ "foreground": "#RRGGBB" }` 对象，而不是裸字符串
   - 纯调色板 / 选色面板插件修改前景色请优先调用 `colors.set`（`palette_write` 权限），避免无谓申请 `brush.setColor` 的 `layer_write` 高敏感图层权限；两者色值均须严格匹配 `^#[0-9a-fA-F]{6}$`
   - `events.poll` / `events.latest` 属于 `document_meta` 权限，仅申请 `palette_read` 时请用 `colors.current` 定时轮询替代事件订阅
9. **WebView 沙盒约束**:
   - `domStorageEnabled = false`（`localStorage` / `sessionStorage` 不可用），且关闭面板会销毁 WebView，持久化请使用 `store.*` KV
   - `alert` / `confirm` / `prompt` 会被宿主拦截吞掉，请用页内 DOM Toast 反馈
   - 同步 `window.reverie.invoke` 与宏/控制台共享全局互斥锁（超时返回 `host busy`），轮询或高频操作请一律使用 `invokeAsync` 并对瞬时失败静默容错
   - 运行期面板最大高度会被夹取至 `(hostHeightDp - 80)`，页面布局须允许 `overflow-y: auto`；支持通过 `panel.open` 锚点定位、`panel.setBounds` 实时调整宽高与坐标，以及 `window.reverie.on(type, fn)` 订阅画布事件与 `"pointer"` 实时指针位置
   - CSP 策略锁定 `default-src 'self' 'unsafe-inline' data: blob:; connect-src 'self';`（禁止外链字体、CDN 与跨域 `fetch`），宿主注入的 `--rv-*` 颜色变量为 `rgba(...)`、圆角带 `px` 单位，直接通过 `var(--rv-*)` 使用，勿按十六进制解析
10. **工具切换/属性调节、按住快捷键、笔身按键与后台监听 (`listeners[]`)**:
   - `actions[].mode = "hold"` 支持按下执行 `entry`、松开执行 `onRelease`（透传 `heldMs` 与 `pointer`），`panels[].holdMode = true` 支持按住弹窗、松开恢复，`tools[].holdTemporary = true` 支持临时切回原工具
   - `tool.list` / `tool.select` 支持枚举内建工具与本插件工具并切换工具或画笔橡皮模式，`tool.changed` 同步覆盖插件工具间切换与橡皮模式切换；`tool.options.get` / `tool.options.set` 可读写防抖、填充、圈涂、选区、渐变、形状、液化、取色器与标尺选项，`guide.get` / `guide.set` 可读写辅助参考线与对称/透视配置，`ui.toast` 可弹出莫兰迪轻提示
   - 插件声明的动作/工具/面板/对话框默认同步至各品牌手写笔侧键与 S Pen 隔空手势选择列表，可用 `"stylus": false` 单独隐藏
   - `manifest.json` 的 `settings` 挂载于插件详情「设置」标签页（搭配 `settings.*` API）；`listeners[]` 需 `document_meta` 权限并按 `throttleMs` 异步节流回调（含 `tool.changed`、`tool.options.changed`、`guide.changed` 等）
11. **主页小组件 (`homeWidgets[]`)**:
    - 仅 `script_js` 可声明，单插件最多 `8` 个；`entry`（控件树，`ctx.surface == "home_widget"`，`ctx.id == widgetId`，返回 `{tree, state}`）与 `html`（沙盒 WebView，可配 `height: 96..480`）至少给出其一，`html` 优先
    - 用户从主页「编辑布局」的隐藏卡片托盘添加；小组件与内建主页卡片共用拖拽/显隐布局，最多同时展示 `4` 个插件小组件
    - 主页没有打开的文档，小组件入口应只使用 `store.*` / `settings.*` / `palette.*` / `net.*` 等应用级接口并检查 `ok`；可见时才驻留沙盒，隐藏/离开主页立即回收

---

### 4.1 手柄和快捷键插件

- 先查[内置动作授权表与手柄轴字段](../../../docs/plugin/HOST-API-REFERENCE.md#内置动作与授权)和[QuickJS 与 WebView 示例](../../../docs/plugin/SCRIPT-AND-UI-GUIDE.md#6-手柄与内置快捷键)
- 区分输入和输出。用 `actions[].shortcut` 接收数字按键，用 `gamepad.axes.get` 读最近快照、`gamepad.axes.poll({since,max})` 读变化。上述轴接口、`shortcut.list` 和 `shortcut.run` 均需 `document_meta`
- 无常驻面板时，可在 `listeners[]` 声明 `{"event":"gamepad.axes.changed","entry":"onAxes","throttleMs":50}`。这会接管绘画窗口的模拟摇杆输入。通知可能被跳过，勿用事件总线序号作为轴游标。逐页使用返回的 `seq`，若 `dropped` 为真，从 `current.seq` 重新同步
- 死区、方向切换和重复节奏由插件决定。短拨要处理同一批中的拨出和回中。每次连发前重读最新轴值，失焦、断开、回中或调用失败立即停止，切换文档后忘记旧游标。不要在落笔回调里调用 Host API
- 输出选择器由 `shortcut.list` 动态填充。持久化 `id`，显示本地化 `categoryName` 和 `name`，禁用 `granted:false` 的选项。按 `permissions` 最小化声明权限，例子中 `zoom_100` 只需 `document_meta`，`brush_size_inc` 还需要 `layer_write`。不要硬编码数量、改绑键盘或使用 `plugin_sc:*` 作为输出
- QuickJS 调用写成 `JSON.parse(host.invoke("shortcut.run", {id: "zoom_100"}))`。首次触发省略 `repeating`，后续按 `intervalMs` 传 `repeating:true`，`repeat:"none"` 只执行一次。检查 `ok`，`dispatched:true` 仅表示已分发。旧宿主返回 `unknown method` 时禁用相应选项，不要在未知结果时重试写操作

## 5. 宿主与真机验证清单

- 若插件需随仓库内测或验证模型兼容，运行纯 Kotlin 单测确认无回归:
  `./gradlew :app:testDebugUnitTest --tests "com.reverie.paint.model.Plugin*" --tests "com.reverie.paint.model.plugin.*"`
- 安装测试: 把生成的 `.revplugin` 导入 ReveriePaint「插件管理」，若插件含高危权限记得点同意授权并启用
- 调试排障: 利用「脚本控制台」绑定插件验证单条 `host.invoke` 调用，并在管理页「运行日志」查看 `PluginDiagnostics` 输出
