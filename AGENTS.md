# AGENTS.md — ReveriePaint 开发规范

> 本文档面向人类开发者与 AI 编码代理, 修改代码前请先阅读本文件, 遵守其中的架构约束、编码规范与变更工作流

## 1. 项目简介

ReveriePaint 是基于 **Krita 核心引擎** 的 Android 原生绘画应用:

```
Kotlin/Compose UI ──JNI── C++ ReverieCore ── Krita libs (KisImage/KisPainter/KisPaintOp)
```

| 项 | 值 |
|---|---|
| 包名 | `com.reverie.paint` |
| 语言 | Kotlin 2.4.21 + C++17 (NDK 25.2) |
| UI | Jetpack Compose (Material3, BOM 2026.05.00) + RevoUI, 无 XML 布局 |
| 构建 | Gradle 9.5 + AGP 9.x (内置 Kotlin 支持, 无需 kotlin-android 插件) |
| 工具链 | JDK 17, compileSdk 36, targetSdk 33, minSdk 23 |
| ABI | arm64-v8a (默认主架构深度调优) + armeabi-v7a (Release 独立分包) |
| Krita 源码 | `~/Projects/krita-source` (分支 `reverie-android`), 补丁位于 `patches/krita/` |
| 许可 | GPL-3.0-or-later + [ReveriePaint Plugin Exception](LICENSE-PLUGIN-EXCEPTION) (C++ 文件必须带 SPDX 头) |

## 2. 构建与验证命令

### 构建模式

- **预编译模式 (默认)**: 使用 `third_party/android-native-libs` 内置动态库, 不编译 C++, 克隆后先执行 `./scripts/copy_jni_libs.sh`, 然后 `./gradlew assembleDebug` 即可
- **buildNative 模式 (开发者)**: 重新编译 C++, 需要本地 Qt for Android 6.6.3 + Krita 源码 + KF6, 执行 `./scripts/build_native.sh` 或 `./gradlew assembleDebug -PbuildNative`
- **Krita 源码修改与重新编译**: 实现新特性、扩展底层能力或修补引擎缺陷/断言闪退时, 均允许直接修改 Krita 源码, 重新编译并使用 NDK `llvm-strip` 剥离符号后同步至预编译闭包 (详见 §7)

### RevoUI 依赖与联调

| 用途 | 命令 | 预期来源 |
|---|---|---|
| 日常开发、CI、发版 | `./gradlew :app:compileDebugKotlin` | Maven Central 的 `io.github.reverienook:revo-ui`，版本固定在 `app/build.gradle.kts` |
| 跨仓联调 | `./gradlew -PrevoUiPath=../RevoUI :app:compileDebugKotlin` | Gradle 组合构建中的 `:revo-ui` 模块 |

- `revoUiPath` 指向 [RevoUI](https://github.com/ReverieNook/RevoUI) 仓库根目录，接受绝对路径或相对本仓库根目录的路径，移除该属性即可恢复发布版
- 路径无效时先纠正路径，禁止静默回退、提交机器路径或通过 `mavenLocal()` 覆盖发布版
- 用 `./gradlew :app:dependencyInsight --configuration debugRuntimeClasspath --dependency io.github.reverienook` 核对来源，联调时加同一参数，发布版应解析到 `revo-ui-android`，只有公共 JAR 时检查 Maven Central 的 `.module` 元数据
- 根目录统一指定 Kotlin 和 Compose 编译器版本，应用继续使用 AGP 内置 Kotlin，升级组件库时检查元数据兼容性

`0.1.0-alpha01` 的 Maven 构建通过 `app/src/revoAlpha01/kotlin` 适配圆形设置色块、图标分段栏和面板过渡，并保留原笔刷和图层曲线画布

源码模式通过 `app/src/revoSource/kotlin` 将两处画布接入 `RevoCurveEditor`，插值、通道和预览仍由应用管理，升级到包含这些组件的发布版后将源码适配移入 `main`，移除兼容源集及其注册

### 常用命令

```bash
./gradlew :app:compileDebugKotlin    # 只编译 Kotlin (最快验证, 改代码后必跑)
./gradlew :app:testDebugUnitTest     # 运行 JVM 单元测试
./gradlew :app:lintDebug             # Android Lint
./gradlew assembleDebug              # 完整 Debug APK
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease -PappIdSuffix=.beta   # 测试分发: 独立包名 com.reverie.paint.beta 的 release 包 (与正式版同装互不影响)
./scripts/check_jni_symbols.sh       # JNI 符号门禁: 每个 ABI 的预编译 .so 必须覆盖 Kotlin 全部 external fun
./scripts/check_native_symbols.sh    # 闭包 ABI 门禁: .so 之间的未定义符号必须能在闭包或 Android 平台库里解析 (改/刷新预编译库后必跑)
./scripts/check_architecture.sh      # 架构门禁: ui→core→model 单向依赖 / JNI 边界封装 / C++ SPDX 头 / 禁用进程中止 API (CI 也在跑)
./scripts/check_i18n.sh              # i18n 门禁: 非 ui/ Kotlin 无 CJK 字面量 (白名单见 scripts/i18n_cjk_whitelist.txt) / 双语文案键与占位符一致 / 新增持久化 key snake_case
./scripts/refresh-prebuilt-jni.sh    # 把最新原生构建产物 strip 后刷新到预编译库 (third_party + jniLibs)
./scripts/check_krita_sync.sh        # Krita 上游同步门禁: 3-way 合并预演, 判断冲突是否落在 patches/krita/hooks.txt 预期文件
./scripts/build_release_notes.sh vX.Y.Z   # 生成含 ## English / ## 简体中文 的双语 release 正文 (CI 发版时自动调用)
./scripts/build_native.sh --abi armeabi-v7a     # 重编 32 位 C++ 并刷新 32 位预编译闭包 + 自动跑符号门禁
```

**CI 门禁顺序** (`.github/workflows/development.yml`, PR 与 main 都会跑): 拷贝原生库 → JNI 符号覆盖 → 架构门禁 → i18n 门禁 → `testDebugUnitTest` → `lintDebug` → `assembleDebug`。**新增的 lint error (不在 `lint-baseline.xml`) 会直接让 CI 失败**, 所以改 UI/资源后要本地跑 `lintDebug`。

**改动 Kotlin 代码后至少运行 `compileDebugKotlin`; 改动 `model/` 或纯逻辑代码后运行 `testDebugUnitTest`; 新增/删除 `ReverieCoreBridge.kt` 的 `external fun` 或改 C++ 后必须跑 `check_jni_symbols.sh` 并刷新对应 ABI 的预编译库 (否则装出来的包一调用新方法就 UnsatisfiedLinkError); 刷新/替换任何预编译 `.so` 后还必须跑 `check_native_symbols.sh`——它查的是 .so 之间的 C/C++ 依赖, 确保闭包符号完整无缺失 (见 `docs/incidents/INCIDENT-1.6.2-CRASHES.md`)**

## 3. 目录结构

```
app/src/main/java/com/reverie/paint/     # 正式(与 debug 共用)代码
├── MainActivity.kt          # 应用入口 + 页面路由 (Page.HOME/CREATE/PAINTING/REPLAY)
├── core/                    # 引擎桥接层 (不含 Compose UI)
│   ├── ReverieCoreBridge.kt #   JNI 外部函数声明 (唯一 JNI 边界)
│   ├── PaintViewModel.kt    #   主 ViewModel (UI 状态 + 引擎调用)
│   ├── PaintViewModel{Brush,Layers,Tools,Filters,Projects,Shortcuts,
│   │                  Adjustment,Animation,AnimationExport,Memory}.kt
│   │                        #   ViewModel 扩展文件 (同包同类的 partial 模式)
│   │   PaintViewModel{Computed,RenderThread,InputConfig,UiConfig,SettingsPersist,
│   │                  StylusSettings,QuickWindows,Session,Profile,Palette,
│   │                  BrushPanelState,AutoSaveTimer,ReferenceWindow}.kt
│   │                        #   同模式按域细分; 实例状态仍在 PaintViewModel.kt
│   ├── PaintRecorder.kt     #   绘制过程录制 (紧凑二进制事件流)
│   ├── PlaybackEngine.kt    #   回放会话与渲染线程
│   ├── RecordingEvents.kt   #   事件编解码 (零分配热路径)
│   └── 子包: brushstore/ (笔刷持久化与预设快照) / stylus/ + tablet/ (多品牌手写笔与数位板)
│            / collab/ (协同信令) / sync/ + backup/ (WebDAV 同步与本地备份) / export/ (导出编码)
│            / gl3d/ / telemetry/ (崩溃与 ANR 上报)
├── model/                   # 纯 Kotlin 数据模型 (无 Android 依赖, 可单测)
│                            #   含纯逻辑编解码 (如 GradientGgrCodec 的 .ggr 读写), 应配单测
└── ui/
    ├── theme/               # Morandi 色板、语义色、圆角与 PaintRevoTheme.kt 适配
    ├── home/                # 主页: 最近项目/新建入口/设置子页 (含 stylus/ 各品牌校准页)
    ├── create/              # 创建画布页 (尺寸预设/背景色) + 模板工程
    ├── components/          # 跨页面复用的通用组件: Re 系列 (ReComponents/ReDialogs/ReDropdown)
    │                        #   + Liquid 交互 (Liquid.kt) + 液态分段栏 (LiquidSegmentedBar.kt) + transition/
    ├── dialog/              # 全局对话框 (更新/崩溃恢复/变更日志/诊断/外部笔刷导入等)
    ├── widget/              # Android 桌面 Glance 小组件 (创作统计/最近画作)
    ├── replay/              # 回放页
    └── painting/            # 绘画页 (按职责分子包)
        ├── PaintingPage.kt  #   页面编排根 (唯一由 MainActivity 直接引用的入口)
        ├── TopBar.kt / PaintingDialogs.kt / ToolbarCustomizeDialog.kt / TextInputGuard.kt
        ├── ExportTabPage.kt / ReferenceWindow.kt / CountdownTimerWindow.kt
        ├── PaintingQuickWindows.kt   #   悬浮快捷窗口宿主 (QuickAction/QuickBrush/QuickColor 等)
        ├── canvas/          #   CanvasView 手势绘画 / CanvasOverlay / 变换状态
        │                    #   CanvasTouchView.kt 只留类状态与 View 回调;
        │                    #   同域实现在 CanvasTouchView{TouchDispatch,ToolGesture,
        │                    #   Render,Assist,ShapeGesture,Stylus,Liquify,Panel,
        │                    #   FrontBuffer,Transform,Cursor}.kt (扩展函数)
        ├── layers/          #   图层树/图层详情/滤镜页/曲线图/渐变编辑器
        ├── brush/           #   笔刷面板 + 笔刷工坊 (BrushStudio)
        ├── panels/          #   工具栏/工具属性面板/取色器/设置面板/选区浮窗
        ├── animation/       #   时间轴/X-sheet/镜头关键帧/音频轨
        ├── collab/          #   协同茶绘 HUD/房间面板/远端光标
        └── quick{action,brush,color,layer,oklch}/   #   各悬浮快捷窗口实现

app/src/debug/              # debug 专属源集: 仅开发/量测用的代码与文案
                            #   java/.../perf/PerfHud.kt (性能标尺 HUD + 设置入口)
                            #   res/values{,-zh-rCN}/strings.xml (这些文案不进正式包)
app/src/release/            # release 专属源集: 上述功能的同签名空实现 (正式包里不存在)
                            #   见 docs/architecture/RENDER-OPTIMIZATION.md §6.2

app/src/main/cpp/            # C++ 引擎 (按域拆分, 与 Kotlin 一一对应)
├── ReverieCore.h            #   引擎主头文件 (SPDX GPL-3.0 必需)
├── ReverieCoreInternal.h    #   内部共享声明
├── ReverieCore{Stroke,Brush,Layers,LayerOps,Filters,FilterPreview,
│   FilterKernels,FilterPlugins,FilterPreviewFx,FilterRegistry,
│   Selection,SelectionTools,SelectionLasso,Transform,Render,IO,
│   Document,MiscTools,Adjustment,Animation,Inbetween,Generators,
│   UndoStore}.cpp           #   按域拆分的实现
├── reverie_jni_common.h     #   JNI 公共工具 (异常/位图/字符串转换)
├── reverie_jni_{core,brush,layers,filters,io,selection,tools,animation}.cpp
└── CMakeLists.txt           #   链接 Krita/Qt/KF6

其他目录:
docs/       # 分类技术与社区文档 (总索引 docs/README.md; 插件体系 docs/plugin/)
.agents/skills/  # 仓库内置 AI Skill (如插件制作 reverie-plugin-dev/SKILL.md)
patches/    # Krita 补丁集 (patches/krita/*.patch 与维护说明 README.md)
scripts/    # 构建与门禁 (build_native.sh / copy_jni_libs.sh / refresh-prebuilt-jni.sh /
            #   check_{jni_symbols,native_symbols,architecture,krita_sync}.sh / build_release_notes.sh)
            #   + 诊断与回放工具 (symbolize_crash.sh / archive_symbols.sh / replay-*.py / perf-*.py)
third_party/android-native-libs{,-armeabi-v7a}/  # 预编译动态库闭包 (按 ABI 各一套, 已 strip)
art/        # 图标素材
```

### 新文件放置规则

- 新增**工具属性面板** → `ui/painting/panels/`
- 新增**图层相关 UI** → `ui/painting/layers/`
- 新增**画布渲染/手势/覆盖层** → `ui/painting/canvas/`
- 新增**纯数据模型/枚举** → `model/`
- 新增**JNI 方法**: Kotlin 侧加到 `ReverieCoreBridge.kt`, C++ 实现加到对应域的 `reverie_jni_*.cpp` (没有对应域就新建 `reverie_jni_<域>.cpp` 并加入 CMakeLists)

## 4. 架构铁律 (违反会导致卡顿/崩溃回归)

1. **文档真身在 C++**: 所有文档操作 (笔画/图层/撤销/渲染) 通过 JNI 进入 ReverieCore, Kotlin 侧只持有 UI 状态镜像 (`PaintViewModel` 的 `mutableStateOf` 字段), 不要在 Kotlin 侧复制像素数据
2. **引擎调用禁止上 UI 线程**: Krita 投影重组合在真机上耗时 5ms+, 会阻塞触摸分发导致笔画成段, 所有文档操作走专用 HandlerThread (见 `PaintViewModel` 头注释)
3. **双缓冲渲染**: 写像素的线程与 Compose 读取的 Bitmap 必须是两个对象 (front/back buffer), 新增渲染路径必须维持此模式
   - **例外条款 (512 显示瓦片路径)**: 瓦片位图采用 COW (写时复制) 与就地写结合的状态机 (`PublishedTiles.drawnByView` + 3 级多帧冷却队列), 仅当瓦片自换入后从未被 `onDraw` 读取 (保持 `TILE_UNDRAWN`, 绝不在任何 DisplayList 里) 时允许通过原子 CAS 状态机原地写入; 一旦被 `onDraw` 消费标记为 `TILE_DRAWN`, 必须从后备池取新位图 (COW), 换下的旧位图强制经历 2~3 帧冷却窗口, 确保 HWUI RenderThread 消费完毕后才允许被重写复用 (详见 `DisplayTileState.kt`)
4. **热路径零分配**: 笔画事件批处理、`RecordingEvents` 编解码、JNI 笔画提交路径上禁止每帧创建对象/字符串; 触摸采样以 ~8ms 批量 flush
5. **手势处理不 key 在视口状态上**: `pointerInput` 不能以 zoom/pan/rotation 为 key, 否则手势第一帧后被取消 (见 `CanvasView` 头注释的历史教训)
6. **单实例引擎**: `g_core` 全局唯一, UI 单窗口假设; JNI 方法不做重入防护, 调用时序由 ViewModel 保证
7. **Qt 无 GUI 运行**: 引擎是软件渲染, 首次使用时惰性创建 `QCoreApplication`; 禁止引入任何 QWidget 依赖

## 5. 解耦与健壮性要求

新增或修改功能时, 把"对其他部分的影响降到最小"当作硬性要求:

- **依赖单向**: `ui/ → core/ → model/`, 禁止反向依赖; JNI 边界 (`ReverieCoreBridge.kt` ↔ `reverie_jni_*.cpp`) 是唯一跨语言契约, 改任何一侧必须同步另一侧并全文检索签名引用
- **先查波及面再动手**: 修改共享代码 (`PaintViewModel*`、`ui/theme`、`ui/components`、`ReverieCore.h`、`ReverieCoreInternal.h`、`reverie_jni_common.h`) 前, 必须先搜索全部调用点, 列出可能受影响的功能清单, 再决定改动方式
- **扩而不改**: 给既有能力加可选行为时, 优先新增带默认值的参数/方法或新建扩展文件 (ViewModel partial 模式), 不改变既有签名与调用方; 能加新函数就不要在既有热路径上堆分支
- **单一职责**: 新功能优先作为独立单元 (独立 Composable / 独立域文件 / 独立扩展文件) 插入, 不塞进已有的大函数; 单文件超限时按 §6 的拆分规则处理
- **C++ 域隔离**: 跨域复用走 `ReverieCoreInternal.h` 的声明接口, 不直接 include 其他域的实现细节; JNI 层只做参数搬运
- **健壮性底线**: 新代码必须处理边界输入 (空图层/空选区/0 尺寸/越界坐标), JNI 调用点检查返回值与异常; 失败时保持 UI 状态一致 (回滚状态镜像), 不允许半更新

## 6. Kotlin / Compose 编码规范

- 缩进 4 空格, 行宽 ≤120 (见 `.editorconfig`)
- **UI 文案** 在 `values/strings.xml` 和 `values-zh-rCN/strings.xml` 同步维护英文与简体中文，保持占位符一致，Compose 中禁止硬编码中文，中文文案尽量少用句号
- **扩展语言** 日语 (`values-ja/`)、繁体中文 (`values-zh-rTW/`) 和猫猫语 (`values-cat/`) 在大版本发版前或用户明确要求时补全
- 状态管理: ViewModel 用 `mutableStateOf/mutableIntStateOf/...` + `by` 委托; 高频数值 (缩放%/旋转°) 用专用 `mutable*StateOf` 重载避免装箱
- 偏好读写统一走 `PaintViewModel.prefs` 访问器, 不要在任何地方再写 `getSharedPreferences("paint_prefs", ...)` 字面量 (文件名原先散落 180 处, 拼错一处即静默丢设置); 只有接收 `Context` 形参的工具函数可以直接 `context.getSharedPreferences(...)`
- ViewModel 过大时按域拆分为同包扩展文件 (如 `PaintViewModelBrush.kt`), 保持类名不变, 不要为拆分而引入新接口层
- Composable 命名 PascalCase, 普通函数 camelCase; 一个功能族一个文件是允许的 (如 `ToolPanels.kt` 收纳多个小面板), 但单文件超过 ~2000 行时应拆分
- import 禁止保留通配符以外的无用导入; 允许 `import com.reverie.paint.core.*` 这类同模块通配 (现状惯例)
- 协程: UI 侧用 `viewModelScope`; 引擎线程通信走 Handler (与现有 `HandlerThread` 模式一致), 不要混用两套线程模型

### UI 统一性规范 (新增/改动 UI 必读)

保持既有视觉和交互，复用现有控件，禁止在页面手绘同款或复制组件库源码

设置目录和子页在 `SettingsPageContent` 统一接入 `PaintRevoTheme(vm)`，子页复用 `ui/home/PaintSettings.kt` 的页面骨架、分组与输入保护

绘画页齿轮面板的画布、导出和设置标签在 `SettingsPanel` 共用一次主题适配，保留绘画页的文字行高。内部容器使用 `settingsPanelContainerColor()`，浅色跟随设置分组，深色可通过 `darkAlpha` 保留原透明度

绘画顶栏、快捷操作编辑器和绘画提示弹窗在各自入口使用 `PaintingRevoTheme(vm)` 保留紧凑行高，悬浮布局设置沿用设置页主题。顶栏资源图标用 `PaintingIconButton`，文字图标通过 `CustomIconGlyph` 按图标框适配，避免放大悬浮栏后重复缩放

| 范围 | 组件与职责 |
|---|---|
| RevoUI 通用控件 | 在 `ui/` 引用 `top.reverienook.revo.ui`，优先复用库内控件与动效，通用外观或交互变更在独立仓库实现 |
| 应用主题适配 | 在已迁移子树入口调用一次 `PaintRevoTheme(vm)`，沿用现有主题偏好、系统取色和动态更新，避免影响相邻旧页面 |
| 应用页面 | 持有文案、路由、搜索、能力判断、文件选择和 ViewModel 回调，画布背景、网格及阴影保留在应用主题中 |
| 未迁移区域 | 继续使用 `ui/components` 的 `ReTextButton`、`ReIconButton`、`ReChip`、`ReSectionTitle`、`ReTextInput`、`ReDialogSurface`、`ReConfirmDialog`、`ReMenuItem`、`ReDropdownMenu`、`ReSlider`、`ReSwitch` 与 `LiquidSegmentedBar` |

- **颜色和圆角** 在迁移区域使用 `RevoTheme.colors` 和 `RevoTheme.corners`，旧区域使用 `Theme.current` / `Morandi` 和 `Theme.corners`，禁止散落硬编码主题色
- **形状** 按语义选用 `xs/sm/md/lg/card/panel/dialog` 并直接传给 `RoundedCornerShape`，不要用 `Theme.cornerShape(6.dp)` 等字面量，胶囊保持全圆角
- **避免二次计算** 将 `Theme.current.accent` 传给 `RevoStyle.primary`，将 `Theme.corners.card` 传给 `radius`，不要重复取色、缩放或给浅色控件底色叠加透明度
- **设置页** 内嵌输入框用 `Modifier.settingsInputGuard(vm)`，保留 `SettingsScrollContainer`、分组标题、`settingsAnchor` 与 `SettingsFocus` 高亮，用搜索索引的标题定位，折叠行可回退到分组标题
- **设置控件** 静态分组用 `RevoSettingGroup`，需要展开动画时用 `RevoSettingCard` 控制首尾圆角，开关只绑定一次，滑块按业务范围传 `valueRange`，分段选择保留原持久化值
- **文案取用**: Composable 体内一律 `stringResource(R.string.*)`; 启动器回调 / `onClick` 等非 Composable 作用域需要文案时, 先在体内解析成变量再引用 —— 直接 `context.getString(...)` 会触发 lint `LocalContextGetResourceValueCall`, 而 CI 的 `lintDebug` 会因此失败
- **面板形态**: 绘画页新增面板是工具式开关 (不是常驻弹窗); 工具属性面板用内置胶囊且必须可关闭
- **可达性**: 折叠/展开行里的动作要有可见指示; 关键动作 (保存/删除等) 在条目任何状态下都要可达, 不要只藏在长按或下拉里
- **文本输入必须屏蔽画布快捷键**: 内嵌在画布同一焦点树里的输入框 (浮窗/面板内, 非 Dialog/Popup) 聚焦期间要挂 `TextInputGuard(vm)` —— 否则 `layer_delete` 默认绑定的 Backspace/Delete 会误触发 (曾导致误删图层)。用 `Modifier.onFocusChanged` 跟踪焦点 + `if (focused) TextInputGuard(vm)`; Dialog/Popup 窗口内的输入框不需要 (事件到不了画布根节点与 `MainActivity.dispatchKeyEvent`)
- **动效** 迁移区域走 `RevoTheme.motion`，旧区域走 `Motion`，都要尊重 `UiAnimationSpeed.OFF`，关闭后用 `EnterTransition.None` / `snapTo`

## 7. C++ 与 Krita 引擎编码规范

### ReverieCore C++ 规范

- 每个新 `.h/.cpp` 文件顶部必须有 `SPDX-License-Identifier: GPL-3.0-or-later` 注释头
- 编译选项 `-fno-operator-names` 已全局开启 (Krita 头文件把 `and/or/xor` 当标识符), 不要依赖这些关键字
- 文件按域拆分: 新功能优先加到既有域文件; 只有独立域才新建 `ReverieCore<域>.cpp` 并同步更新 `ReverieCoreInternal.h`
- 命名: 类/函数 Krita 风格 (camelCase 方法, `m_` 成员前缀); JNI 函数命名 `Java_com_reverie_paint_core_ReverieCoreBridge_<name>`
- JNI 边界统一使用 `reverie_jni_common.h` 的工具函数做字符串/位图/异常转换; JNI 层只做参数搬运, 业务逻辑放 ReverieCore
- JNI 字符串一律走 `reverie_jni_common.h` 的 `reverieJstringToStd` / `reverieStdToJstring` / `reverieQStringToJstring` (UTF-16 路径); **禁止** `GetStringUTFChars` / `NewStringUTF` —— 它们是 modified UTF-8, 会把补充平面字符 (emoji 等图层名/笔刷名/路径) 拆成 CESU-8 代理对而损坏
- 内存: JNI 返回的 Bitmap 由 Kotlin 侧复用 (双缓冲), C++ 侧不长期持有 Android Bitmap 引用

### Krita 引擎源码修改与补丁管理规范

**必要时允许且提倡修改 Krita 源码**:
无论是**实现新功能与架构扩展** (如剪切蒙版、新笔刷引擎、移动端静态注册、特定图层混合模式或渲染钩子), 还是**修复底层硬缺陷** (如断言闪退、`qFatal` 触发 abort、Swap 槽位耗尽、Memento 历史身份错位或多线程并发问题), 只要上层包装无法优雅达成, 均允许且提倡直接修改 Krita 源码

修改与更新工作流如下:
1. **源码定位与修改**: Krita 源码仓库位于 `~/Projects/krita-source` (跟踪 `reverie-android` 分支), 在该仓库内实施代码修改并进行 Git 提交
2. **导出并同步补丁**: 在 Krita 仓库使用 `git format-patch` 导出新补丁至本项目 `patches/krita/<序号>-<描述>.patch`, 同时更新 `patches/krita/README.md` 中的补丁清单
3. **双架构重编译**: 针对改动的 Krita 库 (如 `libkritaimage.so` 等), 必须同时在 `build-android` (arm64-v8a) 与 `build-android-armv7` (armeabi-v7a) 两个构建目录下使用 `ninja <目标>` 完成编译
4. **强制 Strip 剥离符号 (铁律)**: 编译产物未经 strip 时单文件可达 100MB+ (会直接触发 GitHub push 拒收拒绝推送), 必须使用 NDK 的 `llvm-strip` (`~/Android/Sdk/ndk/25.2.9519653/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip`) 对编译产物进行 strip, 将体积压缩至数 MB
5. **覆盖动态库闭包**: 将 strip 后的 64 位库同步覆盖至 `third_party/android-native-libs/` 与 `app/src/main/jniLibs/arm64-v8a/`, 32 位库同步覆盖至 `third_party/android-native-libs-armeabi-v7a/` 与 `app/src/main/jniLibs/armeabi-v7a/`
6. **运行闭包符号门禁**: 执行 `./scripts/check_native_symbols.sh` 与 `./scripts/check_jni_symbols.sh`, 确保 64 位与 32 位全部预编译库依赖闭包完整无悬垂符号

## 8. 测试规范

- 单元测试位于 `app/src/test/java/`, 仅覆盖**纯 Kotlin 逻辑** (`model/`、编解码、几何计算等), 不引入 Android 框架依赖
- 测试框架 JUnit4, 用反引号方法名描述行为 (见 `PaintModelsTest`)
- C++ 引擎逻辑暂无自动化测试; 涉及引擎的修复需在真机手动回归并在 commit message 中注明验证结果
- 新增可纯测的逻辑 (坐标变换、事件编解码、LUT 计算等) 应补对应单元测试

## 9. 变更工作流与回归自检

每次新增或修改功能, 必须完整走一遍以下流程:

1. **改动前 — 影响评估**: 定位目标域 → 全文搜索调用点 → 按 §5 列出"可能受影响的功能清单"; 同时核对 §4 铁律是否触及 (线程模型/双缓冲/零分配/手势 key)
2. **改动中 — 最小 diff**: 只改与目标相关的代码, 不顺手重构无关部分; 保持每个中间步骤可编译
3. **改动后 — 两轮自检**:
   - **第一轮 (机械验证)**: 按改动范围运行 §2 命令 — 至少 `compileDebugKotlin`; 改 `model/` 或纯逻辑加跑 `testDebugUnitTest`; 改 UI/资源加跑 `lintDebug` (新增 lint error 会直接挂 CI); 改依赖方向加跑 `check_architecture.sh`; 大范围改动加跑 `assembleDebug`; 动过 JNI 边界 (`external fun` / `reverie_jni_*.cpp`) 必须加跑 `check_jni_symbols.sh`, arm64 与 armv7 都要绿; 动过 Krita 源码或更新预编译库必须额外跑 `check_native_symbols.sh`
   - **RevoUI 接入或升级** 用默认发布版跑编译、单测、Lint 和打包，有本地源码时再按 §2 切换验证，提交前确认默认模式不依赖未发布 API
   - **主题与设置页** 核对深浅色、跟随系统、动态取色与手选切换、关闭动画、窄屏返回、双栏搜索定位和折叠项，区分已实测的路径与仅做代码审查的路径
   - **第二轮 (回归审查)**: 对照第 1 步的影响清单, 逐一重新检查每个调用方行为是否被破坏; 重点确认新代码未违反 §4 铁律, 发现问题必须修复后重跑第一轮
   - **引擎/C++ 改动**: 额外真机手动回归受影响路径 (笔画/图层/撤销/滤镜等), 结果写入 commit body
4. **收尾**: 按需更新 §11 文档; commit 信息按 §10 规范注明验证方式

## 10. Git 提交规范

Conventional Commits, **中文描述**, 格式:

```
<type>(<scope>): <subject>
```

- type: `feat` / `fix` / `refactor` / `perf` / `docs` / `build` / `revert`
- scope 用小写域名, 可多域: `brush` `layer(s)` `render` `stroke` `filter` `selection` `ui` `jni` `transform` `roundmarker` 等
- subject 一句话说明行为结果而非过程; 修复类提交在 body 里写清根因与验证方式
- 示例: `fix(roundmarker): 圆头笔刷边缘像素改用 COMPOSITE_OVER 混合替代裸 memcpy, 消除笔画交叉处的白边`

## 11. 文档与 Skill 规范

- `docs/README.md` 为总索引: 新增或迁移文档需同步维护对应分类目录 (`community` / `plugin` / `architecture` / `canvas` / `animation` / `stylus` / `collab-sync` / `incidents` / `plans`)
- 插件相关开发与打包请遵循 `docs/plugin/` 规范与仓库 Skill `.agents/skills/reverie-plugin-dev/SKILL.md`
- 研究结论、实验记录按归属主题写入对应子目录 (如 `docs/canvas/FILTER-LAYER-RESEARCH.md`), 回滚实验时必须在文档记录发现
- README.md 面向用户/构建者, 保持构建说明与脚本行为同步 (改了构建流程必须同步 README)

## 12. 安全与机密

- `local.properties` 含签名/赞助 API token, 已被 .gitignore 排除, **严禁提交或复制其内容到其他文件**
- 机密注入顺序: gradle property → 环境变量 → local.properties (见 `app/build.gradle.kts`); CI 通过 GitHub Secrets 写入
- 发布签名当前复用 debug 签名 (release buildType), 变更前需与维护者确认

## 13. 版本发布与更新自动化规范 (Release Workflow)

当用户发出“提更新”、“发布新版本”、“发版”、“发布 release”等意图指令时, AI 代理须执行标准自动化发布流水线:

### 1. 意图与版本号决策
- 用户未指定目标版本号: 默认修订号递增 (即 `Z + 1`, 例如 `1.3.3` -> `1.3.4`), 同时 `versionCode` 严格递增 (`versionCode + 1`)
- 用户显式指定目标版本号 (如“发布 1.4.0”): 采用用户指定版本号, `versionCode` 递增 1

### 2. 工作区与机械检查 (门禁)
- **严格检查工作区干净状态**: 执行 `git status`, 若存在未提交的修改或未跟踪文件, 必须立即暂停发布流程并列出未提交文件, 严禁私自打包或夹带未经验证的代码
- **机械自检必须全绿**: 运行 `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest`, 验证通过后方可推进

### 3. 多语言本地化增量补全 (大版本发版门禁)
- **同步扩展语言**: 检查并对比 `values/strings.xml` 与 `values-zh-rCN/strings.xml`, 对日语 (`values-ja/strings.xml`)、繁体中文 (`values-zh-rTW/strings.xml`) 与猫猫语 (`values-cat/strings.xml`) 进行全量增量补全, 确保大版本发版时多语言覆盖无缺失

### 4. 版本号与更新日志撰写
- **更新版本配置**: 修改 `app/build.gradle.kts` 中的 `versionCode` 与 `versionName`
- **解析 Git 历史与 PR 关联**:
  - 执行 `git log <last_tag>..HEAD --oneline` 提取自上个正式 tag 以来的全量提交
  - **识别 PR 编号**: 匹配形如 `Merge pull request #<num>` 的合并提交, 或 commit 标题末尾的 `(#<num>)`
  - **查询 PR 贡献者 Handle**: 对涉及的 PR 编号执行 `gh pr view <num> --json author --jq .author.login` 获取作者 GitHub 用户名
- **生成结构化双语日志并写入 CHANGELOG**:
  - 分别在 [CHANGELOG.md](CHANGELOG.md)（英文）与 [CHANGELOG_ZH.md](CHANGELOG_ZH.md)（简体中文）顶部插入 `## [vX.Y.Z] - YYYY-MM-DD`
  - 英文使用 `### Features`、`### Bug Fixes`、`### Improvements` 分类; 中文使用 `### 新增特性 (Features)`、`### 缺陷修复 (Bug Fixes)`、`### 体验优化与调整` 分类
  - **面向用户、简洁直白**: 每条用一句话说清用户能感知到的变化, 严禁出现类名/函数名/文件名或技术黑话 (如 `GC`、`JNI`、`Lint`、`Compose`、`errno`、`mtime` 等); 工程或性能优化类提交统一改写为实际体感描述 (如"提升冷启动速度"、"减少内存占用")
  - **同版本功能与修复去重**: 在同一版本内新实现的功能及其后续修复提交, 只保留实现该功能的日志条目, 不单独列出对该新功能的修复 (若修复来自社区 PR, 可将署名合并到对应功能条目末尾)
  - **PR 贡献者行内署名**: 凡是通过 Pull Request 引入的条目 (包含维护者与社区贡献者), 须在条目末尾追加 `(by @<username> in #<num>)` (示例: `- **WebDAV 同步**: 支持通过 WebDAV 协议进行云端备份与还原 (by @ChinsaaWei in #16)`)
  - 严禁使用句号与任何表情符号 (emoji), 保持极简清晰
- **提交版本变更**: 执行 `git add app/build.gradle.kts CHANGELOG.md CHANGELOG_ZH.md && git commit -m "chore(release): 发布 X.Y.Z 版本并更新变更日志"`

### 5. 标签与远程推送
- **打附注标签**: `git tag -a vX.Y.Z -m "Release vX.Y.Z"`
- **推送主分支与标签**: 先 `git push origin main`, 后 `git push origin vX.Y.Z` (触发 GitHub Actions `release.yml` 构建流水线)

### 6. CI 监控与 Release 同步
- **监控 CI 构建**: 后台监控 GitHub Actions 运行状态 (`release.yml`), 等待编译与打包完成
- **Release 正文由 CI 自动写入, 不要手动编辑**: `release.yml` 在创建 release 前会运行 `./scripts/build_release_notes.sh <tag>` 生成含 `## English` 与 `## 简体中文` 的双语正文, 并以 `body_path` 交给 `softprops/action-gh-release`; 因此 **AI 不需要再执行 `gh release edit` 补正文**, 只需确认 release 正文里两段标题都在。仅当 CI 生成的正文缺失或需要人工补充说明时, 才手动 `gh release edit vX.Y.Z --notes-file <文件>`
- **Discord 公告自动发送**: `discord-announce.yml` 会在 release 就绪后自动推送中英双语亮点 (未配置 `DISCORD_WEBHOOK_URL` 时跳过), 无需人工干预
- **MirrorChyan 同步**: 仍由 `release.yml` 的后续步骤触发, 无需手动操作
- **结果汇总汇报**: 向用户提供新版本号、Release 链接与 APK 产物大小

## 14. GitHub 协作与 CI 约定

- **对外可见动作先确认**: 未经用户明确指示, 不要在 issue / PR 下发表评论, 不要关闭 issue, 不要删除贡献者分支。提交信息里的 `Closes #N` 会在推送后自动关闭 issue, 未经确认时用 `Refs #N`
- **PR 合并方式**: 统一用 merge commit (`gh pr merge <N> --merge`), 不 squash / rebase, 保留贡献者提交历史
- **CI 与仓库设置属于共享配置**: 改 `.github/workflows/*`、仓库 Actions 策略、分支保护、secrets 之前先说明再执行
- **`pull_request_target` 需要事件策略放行**: GitHub 自 2026-12-02 起对公开仓库默认禁止 `pull_request_target` 触发 Actions; 被拦截的运行表现为 `startup_failure` + `gh run view` 提示 "This run likely failed because of a workflow file issue" (措辞误导, 实际是策略拦截, 浏览器里的运行页才有真实原因)。依赖该触发器的工作流要在 Settings → Actions → Policies 放行; 事件策略是**白名单**, 必须把该工作流用到的其它事件 (例如 `issues`) 一并放行, 否则会被一起停掉
- **CI 门禁**: PR 与 main 都会跑 `development.yml` (拷贝原生库 → JNI 符号覆盖 → 架构门禁 → i18n 门禁 → 单测 → `lintDebug` → `assembleDebug`); 合并前确认这些检查是绿的, 若红在 main 既有问题上则先修 main
