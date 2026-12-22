# AGENTS.md — ReveriePaint 开发规范

先读 §4 的架构约束，再按任务查表，跨领域改动合并执行各项检查

| 要做的事 | 从哪里开始 |
|---|---|
| 定位代码、规划改动 | §3 模块边界，§5 依赖与影响范围 |
| 构建、联调、安装测试包 | §2 命令与检查表，§12 签名 |
| 调整界面、面板、快捷键 | §6 Compose 与 RevoUI，§9 回归场景 |
| 修改引擎、JNI 或 Krita | §7 双架构构建，§8 测试 |
| 提交、协作、发布 | §10–12 提交与安全，§13 正式发版，§14 GitHub 协作 |

## 1. 项目简介

ReveriePaint 是基于 Krita 引擎的 Android 绘画应用，工作区布局逻辑由 Kotlin Multiplatform 模块共享

```text
:app   Compose UI → PaintViewModel → ReverieCoreBridge → JNI → ReverieCore → Krita
:app   → :workspace-core   Android 与 desktop JVM 共用的布局模型和算法
```

- 应用包名 `com.reverie.paint`，JDK 17，compileSdk 36，targetSdk 33，minSdk 23，C++17，NDK 25.2
- 界面使用 Jetpack Compose、Material 3 和 RevoUI，应用使用 AGP 内置 Kotlin，无需添加 `kotlin-android`
- 工具链与依赖版本以 [Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties)、[根构建脚本](build.gradle.kts)、[应用构建脚本](app/build.gradle.kts) 和 [共享模块配置](workspace-core/build.gradle.kts) 为准
- 许可为 GPL-3.0-or-later，插件例外范围见 [ReveriePaint Plugin Exception](LICENSE-PLUGIN-EXCEPTION)

## 2. 构建与验证命令

### 从仓库根目录构建

首次克隆或切换了预编译库后，先同步 `third_party` 中的动态库，再构建应用

```bash
./scripts/copy_jni_libs.sh
./gradlew :app:assembleDebug
```

复制脚本会先清空目标 ABI 下的旧 `.so`，本地重编产物先按 §7 刷新到预编译目录，默认构建不编译 C++

| 用途 | 命令 | 产物 |
|---|---|---|
| 本地调试 | `./gradlew :app:assembleDebug` | 默认 arm64-v8a，未指定后缀时与正式版同包名 |
| 独立 Beta 测试 | `./gradlew :app:assembleRelease -PappIdSuffix=.beta` | `com.reverie.paint.beta`，版本名带 `-test` |
| 本地验证双架构分包 | `./gradlew assembleRelease -PenableAbiSplits=true` | arm64-v8a 和 armeabi-v7a 各一个 APK，签名见 §12 |

安装前用 `adb devices -l` 核对目标设备，用 `aapt2 dump badging` 核对 APK 包名、版本和 ABI，按用户指定的渠道安装

覆盖安装用 `adb -s <序列号> install -r <APK路径>`，签名冲突时先核对已装版本与目标包，禁止擅自卸载正式版或清除数据

### 按改动范围选择检查

| 改动范围 | 必做检查 |
|---|---|
| 仅文档 | `git diff --check`，检查相对链接、路径和命令与实际配置一致 |
| Kotlin | `./gradlew :app:compileDebugKotlin` |
| 应用模型、纯逻辑、编解码 | `./gradlew :app:testDebugUnitTest`，新增逻辑补测试 |
| 共享工作区算法 | `./gradlew :workspace-core:desktopTest :workspace-core:testAndroidHostTest`，同时检查应用侧适配并执行 `./gradlew :app:testDebugUnitTest` |
| UI 或资源 | `./gradlew :app:lintDebug`，新增且未纳入基线的错误会阻断 CI |
| 文案、持久化键 | `./scripts/check_i18n.sh`，用 `I18N_BASE_REF` 指定本次改动前的提交，确认新增键检查没有跳过 |
| 模块依赖、JNI 边界、ViewModel 状态归属 | `./scripts/check_architecture.sh` |
| C++、JNI、Krita 或预编译库 | 按 §7 更新双 ABI，运行 `./scripts/check_jni_symbols.sh` 和 `./scripts/check_native_symbols.sh`，按 §8 真机回归 |
| 大范围改动 | `./gradlew :app:assembleDebug` |
| RevoUI 接入或升级 | 默认依赖跑编译、应用单测、Lint 和 Debug 打包，有本地源码时再联调，提交前确认默认构建可独立通过 |

[开发 CI](.github/workflows/development.yml) 在面向 main、master、develop 的推送和 PR 上执行，亦支持手动触发

依次复制原生库、检查 JNI 符号、架构与 i18n、运行应用单测、Lint、构建 Debug APK

共享模块两端测试和原生库依赖检查需按上表单独执行，`check_i18n.sh` 不覆盖扩展语言的完整性，大版本发版另按 §13 核对

### RevoUI 依赖与联调

- 日常、CI 和发版使用 Maven Central 的 `io.github.reverienook:revo-ui`，版本在 `app/build.gradle.kts`，两种模式共用 `main` 源集
- 本地使用与发布版兼容的 [RevoUI](https://github.com/ReverieNook/RevoUI) 检出目录，运行 `./gradlew -PrevoUiPath=../RevoUI :app:compileDebugKotlin`
- [settings.gradle.kts](settings.gradle.kts) 将依赖替换为组合构建的 `:revo-ui`，路径可为绝对路径或相对本仓库根目录的路径，移除属性恢复发布版
- 路径无效时纠正路径，禁止静默回退、提交机器路径或使用 `mavenLocal()` 覆盖发布版
- 用 `./gradlew :app:dependencyInsight --configuration debugRuntimeClasspath --dependency io.github.reverienook` 核对来源，联调时加同一属性
- 发布版应解析到 `revo-ui-android`，若只解析到公共 JAR，检查 Maven Central 的 `.module` 元数据和 Kotlin 兼容性

## 3. 代码定位与模块边界

下表的 Kotlin 路径相对 `app/src/main/java/com/reverie/paint/`

| 任务 | 入口与职责 |
|---|---|
| 启动、页面路由、全局快捷键 | `MainActivity.kt`，主页、创建和回放分别在 `ui/home/`、`ui/create/`、`ui/replay/` |
| 应用状态与引擎调度 | `core/PaintViewModel.kt` 持有实例状态，`core/PaintViewModel*.kt` 按笔刷、图层、工具、渲染等领域拆分扩展函数 |
| 纯模型、枚举、编解码 | `model/`，不引入 Android 运行时，工作区共享规则见下表 |
| 绘制录制与回放 | `core/PaintRecorder.kt`、`core/RecordingEvents.kt`、`core/PlaybackEngine.kt` |
| 笔刷、手写笔与数位板 | `core/brushstore/`、`core/stylus/`、`core/tablet/`，校准页在 `ui/home/stylus/` |
| 协同、同步、备份、导出 | `core/collab/`、`core/sync/`、`core/backup/`、`core/export/` |
| 主题、通用适配、全局弹窗 | `ui/theme/`、`ui/components/`、`ui/dialog/`，桌面小组件在 `ui/widget/` |
| 绘画页与快捷浮窗 | `ui/painting/PaintingPage.kt` 编排页面，`TopBar.kt`、`PaintingQuickWindows.kt` 和各 `quick*/` 子包处理原入口 |
| 画布渲染、手势、覆盖层 | `ui/painting/canvas/`，`CanvasTouchView.kt` 保留状态和 View 回调，触控、变换、渲染等放在同域扩展文件 |
| 工具、图层、笔刷、时间轴 | `ui/painting/` 下分别放入 `panels/`、`layers/`、`brush/`、`animation/`，协同界面放入 `collab/` |
| 矢量墨迹 | `core/PaintViewModelVector.kt`、`ui/painting/canvas/CanvasTouchViewVector.kt` 和 `ui/painting/panels/VectorInkPanel.kt`，引擎见 [矢量墨迹文档](docs/canvas/VECTOR-INK.md) |

### 专业工作区与 KMP

| 位置 | 修改范围 |
|---|---|
| [共享模块](workspace-core/src/commonMain/kotlin/com/reverie/paint/model/workspace/) | `Workspace.kt` 布局树，`WorkspaceGeometry.kt` 尺寸与命中，`DockDrag.kt` 拖拽与落点，仅依赖 Kotlin 标准库 |
| `model/workspace/` | `WorkspaceCodec` 兼容已有布局 JSON，`WorkspaceWindows` 管理窗口状态，`WorkspacePreview` 提供预览 |
| `core/PaintViewModelWorkspace.kt` | 模式切换、稳定布局与偏好持久化，`StudioWindowFlag` 对接原有快捷窗口开关 |
| `ui/painting/workspace/` | `StudioWorkspace`、`StudioFrame`、`StudioDrag` 处理展示和输入，`StudioContent` 复用已有面板内容与业务回调 |

共享模块面向 Android 和 desktop JVM，桌面目标用于共享逻辑与测试，当前应用宿主仍在 `:app`

跨平台布局算法放到 `commonMain`，Android 输入事件、Compose 状态、偏好和 JNI 留在应用端

### 其他源码与资源

- `app/src/debug/` 存放性能测量工具及专属文案，`app/src/release/` 提供同签名空实现，见 [渲染优化](docs/architecture/RENDER-OPTIMIZATION.md)
- `app/src/main/cpp/` 存放 `ReverieCore*.cpp`、`VectorInk*.cpp`、`reverie_jni_*.cpp` 及 `CMakeLists.txt`，新增 JNI 方法按 §7 接入
- `third_party/android-native-libs/` 和 `third_party/android-native-libs-armeabi-v7a/` 分别保存 64 位和 32 位预编译库，Krita 补丁在 `patches/krita/`

## 4. 架构约束

1. **文档状态** 笔画、图层、撤销和渲染交由 C++ ReverieCore 管理，Kotlin 只维护 UI 状态镜像，不另存文档像素
2. **引擎线程** 所有文档操作走专用 HandlerThread，禁止在 UI 线程调用引擎，避免投影重组阻塞触控
3. **双缓冲** 写入和展示必须使用不同的 Bitmap，新增渲染路径也要遵守
   - 512 显示瓦片按 `DisplayTileState.kt` 的 `PublishedTiles.drawnByView` 状态机处理
   - 仅当换入后从未被 `onDraw` 读取且不在任何 DisplayList 中，才可用 CAS 将 `TILE_UNDRAWN` 切到 `TILE_WRITING` 并原地写入
   - `TILE_DRAWN` 必须从后备池取新位图写时复制，旧位图经过三级冷却队列，留足 HWUI 消费所需的 2–3 帧后才可复用
4. **热路径零分配** 笔画批处理、`RecordingEvents` 编解码和 JNI 笔画提交时禁止逐帧创建对象或字符串，触摸采样约每 8 ms 批量提交
5. **手势连续性** 禁止把缩放、平移、旋转等视口状态作为 `pointerInput` 的 key，避免手势中途取消
6. **单实例引擎** 全局只有一个 `g_core`，UI 使用单窗口，JNI 不做重入防护，调用时序由 ViewModel 保证
7. **Qt 无 GUI 运行** 软件渲染引擎首次使用时惰性创建 `QCoreApplication`，禁止引入 QWidget 依赖
8. **输入预测** 禁止重新引入系统 `MotionPredictor` 及对应 Jetpack 依赖，部分设备缺失预测模型会导致 [原生进程直接退出](docs/incidents/INCIDENT-1.11.4-MOTIONPREDICTOR-ABORT.md)

## 5. 解耦与健壮性要求

- **依赖单向** `ui/ → core/ → model/`，禁止反向依赖，JNI 边界 (`ReverieCoreBridge.kt` ↔ `reverie_jni_*.cpp`) 是唯一跨语言契约，改任何一侧必须同步另一侧并全文检索签名引用
- **先查波及面再动手** 修改共享代码 (`:workspace-core`、`PaintViewModel*`、`ui/theme`、`ui/components`、`ReverieCore.h`、`ReverieCoreInternal.h`、`reverie_jni_common.h`) 前，必须先搜索全部调用点，列出可能受影响的功能清单，再决定改动方式
- **扩而不改** 给既有能力加可选行为时，优先新增带默认值的参数/方法或新建扩展文件 (ViewModel partial 模式)，不改变既有签名与调用方，能加新函数就不要在既有热路径上堆分支
- **单一职责** 新功能优先作为独立单元 (独立 Composable / 独立域文件 / 独立扩展文件) 插入，不塞进已有的大函数，单文件超限时按 §6 的拆分规则处理
- **C++ 域隔离** 跨域复用走 `ReverieCoreInternal.h` 的声明接口，不直接 include 其他域的实现细节，JNI 层只做参数搬运
- **健壮性底线** 新代码必须处理边界输入 (空图层/空选区/0 尺寸/越界坐标)，JNI 调用点检查返回值与异常，失败时保持 UI 状态一致 (回滚状态镜像)，不允许半更新

## 6. Kotlin 与 Compose 编码规范

- 缩进 4 空格，行宽 ≤120 (见 `.editorconfig`)
- **UI 文案** 在 `values/strings.xml` 和 `values-zh-rCN/strings.xml` 同步维护英文与简体中文，保持占位符一致，Compose 中禁止硬编码中文，中文文案尽量少用句号
- **扩展语言** 日语 (`values-ja/`)、繁体中文 (`values-zh-rTW/`) 和猫猫语 (`values-cat/`) 在大版本发版前或用户明确要求时补全
- ViewModel 用 `mutableStateOf/mutableIntStateOf/...` + `by` 委托，高频数值 (缩放%/旋转°) 用专用 `mutable*StateOf` 重载避免装箱
- 可变状态归属 ViewModel 实例，禁止在扩展文件顶层保存可变字段或使用带状态的扩展属性委托，避免不同实例共享状态
- 新增持久化键用 `snake_case`，统一通过 `PaintViewModel.prefs` 读写，禁止重复硬编码 `paint_prefs`，仅接收 `Context` 的工具函数可直接调用 `context.getSharedPreferences(...)`
- ViewModel 过大时按域拆分为同包扩展文件 (如 `PaintViewModelBrush.kt`)，保持类名不变，不要为拆分而引入新接口层
- Composable 命名 PascalCase，普通函数 camelCase，一个功能族一个文件是允许的 (如 `ToolPanels.kt` 收纳多个小面板)，但单文件超过 ~2000 行时应拆分
- import 禁止保留通配符以外的无用导入，允许 `import com.reverie.paint.core.*` 这类同模块通配 (现状惯例)
- ViewModel 中的 UI 任务用 `viewModelScope`，引擎线程通信沿用 Handler 和 HandlerThread

### Compose 与 RevoUI

保持既有视觉和交互，复用现有控件，禁止在页面手绘同款或复制组件库源码

设置目录和子页在 `SettingsPageContent` 统一接入 `PaintRevoTheme(vm)`，子页复用 `ui/home/PaintSettings.kt` 的页面骨架、分组与输入保护

绘画页齿轮面板的画布、导出和设置标签在 `SettingsPanel` 共用一次主题适配，保留绘画页的文字行高，内部容器使用 `settingsPanelContainerColor()`，浅色跟随设置分组，深色可通过 `darkAlpha` 保留原透明度

绘画顶栏、快捷操作编辑器和绘画提示弹窗在各自入口使用 `PaintingRevoTheme(vm)` 保留紧凑行高，悬浮布局设置沿用设置页主题，顶栏资源图标用 `PaintingIconButton`，文字图标通过 `CustomIconGlyph` 按图标框适配，避免放大悬浮栏后重复缩放

| 范围 | 组件与职责 |
|---|---|
| RevoUI 通用控件 | 在 `ui/` 引用 `top.reverienook.revo.ui`，优先复用库内控件与动效，通用外观或交互变更在独立仓库实现 |
| 应用主题适配 | `MainActivity` 在窗口根节点提供 `PaintRevoTheme`，沿用主题偏好、系统取色和动态更新，保留绘画页行高 |
| 应用页面 | 持有文案、路由、搜索、能力判断、文件选择和 ViewModel 回调，画布背景、网格及阴影保留在应用主题中 |
| 曲线编辑 | 笔刷和图层使用 `RevoCurveEditor`，插值、通道和预览由应用管理 |
| 工具栏滑块 | `PaintQuickSlider` 使用 `RevoQuickSlider`，大小映射、笔刷预览和常用预设由应用提供 |

- **颜色和圆角** 通用控件用 `RevoTheme.colors` 和 `RevoTheme.corners`，绘画专用色仍由应用主题提供，禁止散落硬编码主题色
- **形状** 按语义选用 `xs/sm/md/lg/card/panel/dialog` 并直接传给 `RoundedCornerShape`，不要用 `Theme.cornerShape(6.dp)` 等字面量，胶囊保持全圆角
- **避免二次计算** 将 `Theme.current.accent` 传给 `RevoStyle.primary`，将 `Theme.corners.card` 传给 `radius`，不要重复取色、缩放或给浅色控件底色叠加透明度
- **设置页** 内嵌输入框用 `Modifier.settingsInputGuard(vm)`，保留 `SettingsScrollContainer`、分组标题、`settingsAnchor` 与 `SettingsFocus` 高亮，用搜索索引的标题定位，折叠行可回退到分组标题
- **设置控件** 静态分组用 `RevoSettingGroup`，需要展开动画时用 `RevoSettingCard` 控制首尾圆角，开关只绑定一次，滑块按业务范围传 `valueRange`，分段选择保留原持久化值
- **文案取用** 在 Composable 内用 `stringResource(R.string.*)`，回调引用预先解析的变量，避免 `context.getString(...)` 触发 `LocalContextGetResourceValueCall`
- **面板形态** 绘画页新增面板沿用工具式开关，工具属性面板用内置胶囊且必须可关闭
- **可达性** 折叠/展开行里的动作要有可见指示，关键动作 (保存/删除等) 在条目任何状态下都要可达，不要只藏在长按或下拉里
- **输入保护** 与画布共享焦点树的浮窗或面板输入框用 `Modifier.onFocusChanged` 跟踪焦点，聚焦时挂 `TextInputGuard(vm)`，避免 Backspace 或 Delete 误删图层，独立 Dialog 和 Popup 无需重复挂载
- **动效** 通用控件用 `RevoTheme.motion`，应用转场沿用 `Motion`，都要尊重 `UiAnimationSpeed.OFF`，关闭后用 `EnterTransition.None` / `snapTo`

### 工作区与布局选择

- 保持 `ATTACHED` 贴边、`FLOATING` 自由悬浮、`STUDIO` 专业工作区相互独立，专业模式的切换和重置不得覆盖旧模式的栏位、缩放和快捷配置
- `WorkspaceSetupDialog` 的预览跟随真实布局，`WorkspaceSetupStage` 由历史偏好和完成标记决定，升级用户可保留原设置
- 布局选择按引导修订记录一次，普通发版不改 `workspace_setup_completed_v2`，不绑定 `versionCode`，避免每次更新重新弹出
- 画布始终保留一份，其他面板最多一份，`PaintingPage` 持有同一个画布，拖动只显示预览，松手提交，取消不写入，导入失败保留原布局
- 专业模式沿用原按钮和快捷键，额外面板首次浮出，再次打开恢复位置或标签组，避免同时挂载旧浮窗和专业面板
- 将指针和面板边界换算到同一原点和单位后交给共享模块，布局保存工作区 dp，画布局部坐标与根坐标换算要计入画布原点
- 手势、停靠优先级和桌面接入见 [专业工作区](docs/architecture/STUDIO-WORKSPACE.md)

## 7. C++ 与 Krita 引擎编码规范

### ReverieCore C++ 规范

- 每个新 `.h/.cpp` 文件顶部必须有 `SPDX-License-Identifier: GPL-3.0-or-later` 注释头
- 编译选项 `-fno-operator-names` 已全局开启 (Krita 头文件把 `and/or/xor` 当标识符)，不要依赖这些关键字
- 文件按域拆分，新功能优先加到既有域文件，只有独立域才新建 `ReverieCore<域>.cpp` 并同步更新 `ReverieCoreInternal.h`
- 类与函数沿用 Krita 风格 (camelCase 方法，`m_` 成员前缀)，JNI 函数命名 `Java_com_reverie_paint_core_ReverieCoreBridge_<name>`
- JNI 边界统一使用 `reverie_jni_common.h` 的工具函数做字符串/位图/异常转换，JNI 层只做参数搬运，业务逻辑放 ReverieCore
- JNI 字符串一律走 `reverie_jni_common.h` 的 `reverieJstringToStd` / `reverieStdToJstring` / `reverieQStringToJstring` (UTF-16 路径)，**禁止** `GetStringUTFChars` / `NewStringUTF` —— 它们是 modified UTF-8，会把补充平面字符 (emoji 等图层名/笔刷名/路径) 拆成 CESU-8 代理对而损坏
- JNI 返回的 Bitmap 由 Kotlin 侧复用 (双缓冲)，C++ 侧不长期持有 Android Bitmap 引用

### 应用原生库与 JNI

- Kotlin 的 `external fun` 只放在 `core/ReverieCoreBridge.kt`，C++ 实现放入对应的 `reverie_jni_*.cpp`，新文件加入 `CMakeLists.txt`
- 用本地 Qt for Android 6.6.3、Krita 源码和 KF6 构建，普通预编译构建无法验证刚改过的 C++
- `libreverie_jni.so` 与 `libreverie_core.so` 成对刷新，只替换其中一个可能通过符号检查却仍执行旧逻辑

```bash
# arm64-v8a，完整构建并刷新两个库
./scripts/build_native.sh
./scripts/refresh-prebuilt-jni.sh

# armeabi-v7a，重建并收集 32 位依赖
./scripts/build_native.sh --abi armeabi-v7a

# 两个 ABI 都刷新完成后，重新同步打包目录并检查
./scripts/copy_jni_libs.sh
./scripts/check_jni_symbols.sh
./scripts/check_native_symbols.sh
```

- 仅编译 arm64 也可用 `./gradlew assembleDebug -PbuildNative`，若有多份构建产物，用 `RV_OBJ_DIR` 明确指定本次刷新来源
- 检查 JNI 声明覆盖与动态库间未解析的符号，核对两套 ABI 均通过，避免 [原生依赖缺失引发启动崩溃](docs/incidents/INCIDENT-1.6.2-CRASHES.md)
- 提交时核对 `third_party` 中已跟踪的两套产物与源码一致，勿只更新本地 `jniLibs`

### Krita 引擎源码修改与补丁管理规范

上层无法妥善处理的新能力、断言崩溃或底层缺陷，允许直接修改 Krita 源码，使用 `./scripts/check_krita_sync.sh` 预演上游合并并核对 `patches/krita/hooks.txt`

1. **源码定位与修改** Krita 源码仓库位于 `~/Projects/krita-source` (跟踪 `reverie-android` 分支)，在该仓库内实施代码修改并进行 Git 提交
2. **导出并同步补丁** 在 Krita 仓库使用 `git format-patch` 导出新补丁至本项目 `patches/krita/<序号>-<描述>.patch`，同时更新 `patches/krita/README.md` 中的补丁清单
3. **双架构重编译** 针对改动的 Krita 库 (如 `libkritaimage.so` 等)，必须同时在 `build-android` (arm64-v8a) 与 `build-android-armv7` (armeabi-v7a) 两个构建目录下使用 `ninja <目标>` 完成编译
4. **剥离符号** 两套产物都必须用 NDK 的 `llvm-strip --strip-unneeded` 处理，禁止提交未剥离符号的大型动态库，工具位于 `$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/`
5. **覆盖动态库闭包** 将 strip 后的 64 位库同步覆盖至 `third_party/android-native-libs/` 与 `app/src/main/jniLibs/arm64-v8a/`，32 位库同步覆盖至 `third_party/android-native-libs-armeabi-v7a/` 与 `app/src/main/jniLibs/armeabi-v7a/`
6. **运行闭包符号门禁** 执行 `./scripts/check_native_symbols.sh` 与 `./scripts/check_jni_symbols.sh`，确保 64 位与 32 位全部预编译库依赖闭包完整无悬垂符号

## 8. 测试规范

- 应用纯 Kotlin 测试放在 `app/src/test/java/`，使用 JUnit4，反引号方法名描述行为，不引入 Android 框架依赖
- 共享工作区测试放在 `workspace-core/src/commonTest/kotlin/`，使用 `kotlin.test`，覆盖 Android Host 和 desktop JVM
- 坐标转换、编解码、LUT、停靠和状态迁移等可独立验证的逻辑要补测试，修复缺陷时覆盖触发条件与边界情况
- [原生测试](tests/native/) 覆盖部分 C++ 逻辑，矢量测试见 [VectorInk](docs/canvas/VECTOR-INK.md)，液化和插件可查 `scripts/test_liquify_*.sh` 和 `scripts/test_plugin_sandbox.sh`
- 引擎改动仍须真机回归受影响的笔画、图层、撤销、滤镜等路径，在提交正文注明设备、场景和结果

## 9. 变更工作流与回归自检

1. **动手前** 检查工作区，全文检索调用点，按 §5 列出受影响功能，核对 §4 中的线程、缓冲、分配和手势约束
2. **实现时** 只修改相关代码，保留用户已有改动，保持中间步骤可编译
3. **第一轮验证** 按 §2 合并适用检查，记录失败与跳过项
4. **第二轮审查** 对照影响清单逐个检查调用方和边界条件，修复后重跑相关检查
5. **收尾** 核对 `git diff --check` 和变更文件，按需更新文档，区分已实测、仅代码审查和未验证的路径

按本次影响范围选取回归场景

| 涉及区域 | 重点检查 |
|---|---|
| 主题与设置 | 深浅色、跟随系统、动态取色与手选切换、禁用动效、窄屏返回、双栏搜索与折叠定位 |
| 布局选择 | 新装、旧用户保留原设置或应用新布局、再次启动不重复弹出，预览与实际布局一致 |
| 专业工作区 | 拖动与取消、Shift 暂停吸附、分割与插入标签、浮窗缩放、工具与滑块换行、关闭再开、切换三种布局与重启恢复 |
| 画布与输入 | 画布偏移后的落笔、取色与悬停，输入框屏蔽快捷键，组合键分次松开、焦点丢失与手势取消 |
| 原生库 | 用刷新后的预编译模式重打包，核对目标 ABI，在真机触发改动过的 JNI 路径 |

## 10. Git 提交规范

遵循 Conventional Commits，使用中文描述

```
<type>(<scope>): <subject>
```

- 类型可选 `feat` / `fix` / `refactor` / `perf` / `docs` / `build` / `revert`，正式发版按 §13 使用 `chore(release)`
- scope 用小写领域名，可包含多个领域，如 `brush` `layer(s)` `render` `stroke` `filter` `selection` `ui` `jni` `transform` `roundmarker` 等
- 标题用一句话说明行为结果，正文注明验证方式，修复类提交同时写清根因
- 示例为 `fix(roundmarker): 圆头笔刷边缘像素改用 COMPOSITE_OVER 混合替代裸 memcpy, 消除笔画交叉处的白边`

## 11. 文档与 Skill 规范

- 以 [文档索引](docs/README.md) 为入口，新增或迁移文档需同步维护对应分类目录 (`community` / `plugin` / `architecture` / `canvas` / `animation` / `stylus` / `collab-sync` / `incidents` / `plans`)
- 插件相关开发与打包请遵循 [插件文档](docs/plugin/) 与仓库 Skill [reverie-plugin-dev](.agents/skills/reverie-plugin-dev/SKILL.md)
- 研究结论、实验记录按归属主题写入对应子目录 (如 `docs/canvas/FILTER-LAYER-RESEARCH.md`)，回滚实验时必须在文档记录发现
- README.md 面向用户/构建者，保持构建说明与脚本行为同步 (改了构建流程必须同步 README)

## 12. 安全与机密

- `local.properties` 可能包含签名凭据和 API 令牌，禁止提交、复制内容或输出到日志，CI 从 GitHub Secrets 注入
- 按 [应用构建脚本](app/build.gradle.kts) 区分配置来源，赞助 API 优先读取 Gradle 属性，其次环境变量和本地配置，签名优先读取环境变量，其次 Gradle 属性和本地配置
- Release 构建仅在密钥库存在、路径和签名参数齐全时使用发布签名，缺少配置时会回退到 Debug 签名
- 本地构建成功不能证明具备正式签名，正式分发以发布工作流生成的 APK 为准，必要时用 `apksigner verify --print-certs <APK路径>` 核对签名和上一版证书，变更签名前先与维护者确认

## 13. 正式发布流程

用户明确要求「提更新」「发布新版本」「发版」或「发布 Release」时执行本节，单独提交、推送、打测试包或安装 Beta 不触发正式发布

### 准备与版本号

1. 先执行 `git status --short --branch`，若有未提交或未跟踪文件，立即暂停并列出文件，不擅自清理、暂存或打包
2. 用户指定版本时采用指定值，否则递增修订号，`versionCode` 在现有值上加 1，以下 `X.Y.Z` 均替换为目标版本
3. 核对当前分支为 `main`，检查 `git ls-remote origin refs/heads/main refs/tags/vX.Y.Z` 和本地标签，确认发布范围与目标版本无冲突
4. 执行 `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest`，通过后再继续

### 多语言与变更日志

- 大版本对照 `app/src/main/res/` 下的 `values` 与 `values-zh-rCN`，补齐 `values-ja`、`values-zh-rTW`、`values-cat` 的增量文案，检查键、格式占位符及复数形式
- 在 `app/build.gradle.kts` 更新 `versionName` 与 `versionCode`
- 用 `git log <上个正式标签>..HEAD --oneline` 查看完整历史，识别 `Merge pull request #N` 和标题末尾的 `(#N)`，用 `gh pr view <编号> --json author --jq .author.login` 核实作者
- 两份日志顶部插入 `## [vX.Y.Z] - YYYY-MM-DD`，日期、条目和署名一一对应

| 文件 | 三级标题 |
|---|---|
| [CHANGELOG.md](CHANGELOG.md) | `Features`、`Bug Fixes`、`Improvements` |
| [CHANGELOG_ZH.md](CHANGELOG_ZH.md) | `新增特性 (Features)`、`缺陷修复 (Bug Fixes)`、`体验优化与调整` |

- 每条用一句话描述用户能感知的变化，不写类名、函数名、文件名、工程术语、句号或表情符号
- 同版新增功能与后续修复合并为一条，所有经 PR 引入的条目均在行尾署名 `(by @<username> in #<num>)`，包含维护者及合并到功能条目中的贡献

### 验证、提交与推送

1. 按 §2 检查本次发布改动，运行 `./scripts/build_release_notes.sh vX.Y.Z`，确认 `## English` 与 `## 简体中文` 均有完整正文
2. 检查差异，若有翻译变更，将涉及的语言文件一并暂存或按 §10 单独提交，避免漏交或夹带无关文件
3. 按顺序执行以下命令，每步成功后再继续，打标签前确认工作区干净，推送 `main` 成功后再推送附注标签

```bash
set -e
git add app/build.gradle.kts CHANGELOG.md CHANGELOG_ZH.md
git diff --cached --check
git commit -m "chore(release): 发布 X.Y.Z 版本并更新变更日志"
git status --short --branch
test -z "$(git status --porcelain)"
git tag -a vX.Y.Z -m "Release vX.Y.Z"
git push origin main
git push origin vX.Y.Z
```

推送中断时先检查远端分支、标签及对应提交，避免重复发布或强制移动已有标签

### 发布结果核验

- 按标签和提交定位 [Release Build](.github/workflows/release.yml)，用 `gh run watch <运行编号> --exit-status` 等待完成，区分主分支的 Development Build
- 用 `gh release view vX.Y.Z --json url,isDraft,isPrerelease,body,assets` 确认正式发布、双语正文和两个架构的 APK 均已上传，记录实际附件大小
- 工作流调用 `scripts/build_release_notes.sh` 并用 `body_path` 写入正文，只有正文缺失或明确需要补充时才手动编辑
- [Discord 公告](.github/workflows/discord-announce.yml) 等待 Release 就绪后自动发送，未配置 Webhook 时跳过，MirrorChyan 包与日志由发布工作流分别触发
- 核对各工作流实际结果，不重复发公告或上传，向用户报告版本、Release 链接和各 APK 大小，明确失败或未完成项

## 14. GitHub 协作与 CI 约定

- 未经用户明确指示，不在 issue 或 PR 下发表评论，不关闭 issue，不删除贡献者分支，提交引用用 `Refs #N`，避免 `Closes #N` 自动关闭
- 合并统一使用 `gh pr merge <编号> --merge` 保留贡献历史，不 squash 或 rebase，合并前确认 §2 的开发 CI 通过，若是 main 已有问题则先修复 main
- 工作流、Actions 策略、分支保护和 Secrets 属于共享配置，修改前先说明影响并确认
- 遇到 `pull_request_target` 的 `startup_failure`，先在 Actions 运行页查看实际原因，若受事件策略限制，检查 Settings → Actions → Policies 的允许列表是否覆盖该工作流的全部事件，包括 `issues` 等其他触发器
