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
| 语言 | Kotlin 2.4 + C++17 (NDK 25.2) |
| UI | Jetpack Compose (Material3, BOM 2026.05.00), 无 XML 布局 |
| 构建 | Gradle 9.5 + AGP 9.x (内置 Kotlin 支持, 无需 kotlin-android 插件) |
| 工具链 | JDK 17, compileSdk 36, targetSdk 33, minSdk 23 |
| ABI | arm64-v8a (默认主架构深度调优) + armeabi-v7a (Release 独立分包) |
| Krita 源码 | `~/Projects/krita-source` (分支 `reverie-android`), 补丁位于 `patches/krita/` |
| 许可 | GPL-3.0 (C++ 文件必须带 SPDX 头) |

## 2. 构建与验证命令

### 构建模式

- **预编译模式 (默认)**: 使用 `third_party/android-native-libs` 内置动态库, 不编译 C++, 克隆后先执行 `./scripts/copy_jni_libs.sh`, 然后 `./gradlew assembleDebug` 即可
- **buildNative 模式 (开发者)**: 重新编译 C++, 需要本地 Qt for Android 6.6.3 + Krita 源码 + KF6, 执行 `./scripts/build_native.sh` 或 `./gradlew assembleDebug -PbuildNative`
- **Krita 源码修改与重新编译**: 实现新特性、扩展底层能力或修补引擎缺陷/断言闪退时, 均允许直接修改 Krita 源码, 重新编译并使用 NDK `llvm-strip` 剥离符号后同步至预编译闭包 (详见 §7)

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
./scripts/build_native.sh --abi armeabi-v7a     # 重编 32 位 C++ 并刷新 32 位预编译闭包 + 自动跑符号门禁
```

**改动 Kotlin 代码后至少运行 `compileDebugKotlin`; 改动 `model/` 或纯逻辑代码后运行 `testDebugUnitTest`; 新增/删除 `ReverieCoreBridge.kt` 的 `external fun` 或改 C++ 后必须跑 `check_jni_symbols.sh` 并刷新对应 ABI 的预编译库 (否则装出来的包一调用新方法就 UnsatisfiedLinkError); 刷新/替换任何预编译 `.so` 后还必须跑 `check_native_symbols.sh`——它查的是 .so 之间的 C/C++ 依赖, 确保闭包符号完整无缺失 (见 `docs/INCIDENT-1.6.2-CRASHES.md`)**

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
│   └── RecordingEvents.kt   #   事件编解码 (零分配热路径)
├── model/                   # 纯 Kotlin 数据模型 (无 Android 依赖, 可单测)
└── ui/
    ├── theme/               # 莫兰迪主题 (Morandi 色板 + 语义色)
    ├── home/                # 主页: 最近项目/新建入口/设置子页
    ├── create/              # 创建画布页 (尺寸预设/背景色)
    ├── components/          # 跨页面复用的通用组件
    ├── dialog/              # 全局对话框 (赞助/贡献者)
    ├── replay/              # 回放页
    └── painting/            # 绘画页 (按职责分子包)
        ├── PaintingPage.kt  #   页面编排根 (唯一由 MainActivity 直接引用的入口)
        ├── TopBar.kt / PaintingDialogs.kt / ToolbarCustomizeDialog.kt
        ├── ExportTabPage.kt / ReferenceWindow.kt
        ├── canvas/          #   CanvasView 手势绘画 / CanvasOverlay / 变换状态
        │                    #   CanvasTouchView.kt 只留类状态与 View 回调;
        │                    #   同域实现在 CanvasTouchView{TouchDispatch,ToolGesture,
        │                    #   Render,Assist,ShapeGesture,Stylus,Liquify,Panel,
        │                    #   FrontBuffer,Transform,Cursor}.kt (扩展函数)
        ├── layers/          #   图层树/图层详情/滤镜页/曲线图/渐变编辑器
        ├── brush/           #   笔刷面板 + 笔刷工坊 (BrushStudio)
        └── panels/          #   工具栏/工具属性面板/取色器/设置面板/选区浮窗

app/src/debug/              # debug 专属源集: 仅开发/量测用的代码与文案
                            #   java/.../perf/PerfHud.kt (性能标尺 HUD + 设置入口)
                            #   res/values{,-zh-rCN}/strings.xml (这些文案不进正式包)
app/src/release/            # release 专属源集: 上述功能的同签名空实现 (正式包里不存在)
                            #   见 docs/RENDER-OPTIMIZATION.md §6.2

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
docs/       # 中文开发文档; PROGRESS.md 为推进日志, 完成里程碑时更新
patches/    # Krita 补丁集 (patches/krita/*.patch 与维护说明 README.md)
scripts/    # build_native.sh (完整构建) / copy_jni_libs.sh (预编译库拷贝)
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
- **UI 文案统一使用 strings.xml 国际化资源管理** (`stringResource(R.string.*)`), 严禁在 Compose 中硬编码中文字符串字面量; 平时日常编写代码时只需维护英文默认兜底 (`values/strings.xml`) 与简体中文 (`values-zh-rCN/strings.xml`), 中文文案尽量少用句号; 日语 (`values-ja/`)、繁体中文 (`values-zh-rTW/`) 与猫猫语 (`values-cat/`) 三种扩展语言只在每次大版本更新发版前或用户明确指示时进行全量增量补全, 平时日常开发无需频繁同步; 主题色一律引用 `ui/theme` 的 Morandi 语义色, 禁止散落硬编码颜色
- 状态管理: ViewModel 用 `mutableStateOf/mutableIntStateOf/...` + `by` 委托; 高频数值 (缩放%/旋转°) 用专用 `mutable*StateOf` 重载避免装箱
- 偏好读写统一走 `PaintViewModel.prefs` 访问器, 不要在任何地方再写 `getSharedPreferences("paint_prefs", ...)` 字面量 (文件名原先散落 180 处, 拼错一处即静默丢设置); 只有接收 `Context` 形参的工具函数可以直接 `context.getSharedPreferences(...)`
- ViewModel 过大时按域拆分为同包扩展文件 (如 `PaintViewModelBrush.kt`), 保持类名不变, 不要为拆分而引入新接口层
- Composable 命名 PascalCase, 普通函数 camelCase; 一个功能族一个文件是允许的 (如 `ToolPanels.kt` 收纳多个小面板), 但单文件超过 ~2000 行时应拆分
- import 禁止保留通配符以外的无用导入; 允许 `import com.reverie.paint.core.*` 这类同模块通配 (现状惯例)
- 协程: UI 侧用 `viewModelScope`; 引擎线程通信走 Handler (与现有 `HandlerThread` 模式一致), 不要混用两套线程模型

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
   - **第一轮 (机械验证)**: 按改动范围运行 §2 命令 — 至少 `compileDebugKotlin`; 改 `model/` 或纯逻辑加跑 `testDebugUnitTest`; 大范围改动加跑 `lintDebug` 与 `assembleDebug`; 动过 JNI 边界 (`external fun` / `reverie_jni_*.cpp`) 必须加跑 `check_jni_symbols.sh`, arm64 与 armv7 都要绿; 动过 Krita 源码或更新预编译库必须额外跑 `check_native_symbols.sh`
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

## 11. 文档规范

- `docs/PROGRESS.md`: 完成里程碑/大特性时更新勾选项与日期
- 研究结论、实验记录写入 `docs/<TOPIC>.md` (如 `FILTER-LAYER-RESEARCH.md`), 回滚实验时必须在文档记录发现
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
- **更新 GitHub Release 正文**: CI 完成创建 release 后, 运行 `./scripts/build_release_notes.sh vX.Y.Z > /tmp/release_notes_vX.Y.Z.md` 生成包含 `## English` 与 `## 简体中文` 的双语正文, 再执行 `gh release edit vX.Y.Z --notes-file /tmp/release_notes_vX.Y.Z.md` 补充完整更新说明 (自动触发 MirrorChyan 镜像与日志同步)
- **结果汇总汇报**: 向用户提供新版本号、Release 链接与 APK 产物大小
