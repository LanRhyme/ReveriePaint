# Windows 与 Linux 桌面端移植计划

目标是同一套 Kotlin Multiplatform 代码服务 Android 与桌面，桌面先交付 Windows x64 和 Linux x64。用户能在独立窗口画图、调整专业工作区、保存分层作品并在另一端继续编辑。Android 的现有画笔、工程和签名流程保持兼容。

## 从现有实现出发

- [工作区模型](../../workspace-core/src/commonMain/kotlin/com/reverie/paint/model/workspace/) 已有 Android 和 desktop JVM 目标，支持单画布、拖拽停靠、标签、浮窗和布局锁定。沿用 [手势契约](../architecture/STUDIO-WORKSPACE.md)。
- RevoUI 是现有 CMP 组件库。Maven Central 的 [0.1.1 多平台元数据](https://repo.maven.apache.org/maven2/io/github/reverienook/revo-ui/0.1.1/revo-ui-0.1.1.module) 同时发布了 Android 与 desktop JVM 变体。共用主题、图标按钮、滑块、调色板、菜单、对话框，通用控件改动留在 RevoUI。保留 `revoUiPath` 联调入口。
- [StudioContent](../../app/src/main/java/com/reverie/paint/ui/painting/workspace/StudioContent.kt) 的面板直接接收 Android 的 `PaintViewModel`。[窗口](../../app/src/main/java/com/reverie/paint/core/WindowHost.kt)、[视口](../../app/src/main/java/com/reverie/paint/core/CanvasViewHost.kt) 和 [渲染线程](../../app/src/main/java/com/reverie/paint/core/PaintViewModelRenderThread.kt) 有平台依赖。按具体操作提取状态和回调，避免让共享模块依赖 Activity、Context、Android Bitmap 或平台文件选择器。
- Android 的 [JNI](../../app/src/main/java/com/reverie/paint/core/ReverieCoreBridge.kt) 和 [CMake](../../app/src/main/cpp/CMakeLists.txt) 使用 NDK、Android Qt、Krita 与 KF6。仓库提供的两套 ARM 动态库不能直接在 x64 桌面加载。[核心库 C 接口](../../app/src/main/cpp/reverie_core.h) 目前提供只读快照，写入和渲染仍需专门接入。

## 绘画界面复用

首次启动时两端共用布局引导，桌面预选专业工作区。普通启动先进入主页，画廊、设置、新建和绘画页都复用 Android 组件。专业工作区是桌面绘画的默认模式。三种布局的选择与预览、栏位排列、三种色轮、方块、五种和谐配色、3D 光影球、通道滑块、色卡网格、图层行、设置与像素层操作、混合模式列表、笔刷分类栏、译名与搜索、预设行、笔刷工作台、试画板控件、笔刷编辑器标签和基础参数组由两端共用。颜色模型转换放在 `:document-core`，交互和绘制放在 `:studio-ui`。宿主提供状态、回调和平台相关内容，桌面只显示引擎支持的模式和笔刷参数。后续继续提取 Android 的图层蒙版、非像素图层和高级笔刷编辑能力，保留平台输入和文件选择。

## 模块与数据流

| 模块 | 负责 | 不引入 |
|---|---|---|
| `:workspace-core` | KMP 布局树、命中与拖拽、坐标变换、光标锚定缩放、布局编解码 | 具体窗口、绘图 API |
| `:document-core` | KMP 笔刷分类、笔画与液化参数、绘画辅助几何、OKLCH 转换和色板量化、快捷键、清单编解码与静态工程兼容规则 | 窗口、原生引擎与持久化状态 |
| `:studio-ui` | CMP 主页、画廊、设置、新建、工作区、工具、颜色、图层与笔刷面板，RevoUI 主题与中英文资源 | 直接文件读写、平台 ViewModel、JNI |
| `:app` | Android 宿主、触笔、系统权限、前缓冲和现有引擎 | 桌面运行库 |
| `:desktop` | Windows/Linux 共用 JVM 入口、窗口与快捷键、文件对话框、用户偏好、Skia 显示、串行引擎队列 | Android 资源 API 和运行时 |
| 桌面 C++ / JNI | 权威文档、笔画、图层、合成、撤销栈、像素读写 | Compose 状态和窗口 |

窗口输入先扣除画布在工作区的偏移，再按缩放、旋转和平移逆变换到文档坐标。工具参数留在 UI，落笔后冻结本笔参数。移动点批量入队，抬笔必须提交尾点。失焦、取消或切换文档时收口手势。布局以 dp 保存，显示与输入采用相同原点和密度。拖动只更新预览，松手才提交，取消不改原布局。

每个进程保持一份引擎。文档操作和渲染走同一工作线程，界面只接收可显示的帧、只读图层列表和操作结果。旧会话回调不能覆盖新文档。分离写入与显示缓冲，保证 Skia 读取期间数据不会被覆盖。按 [会话规则](../architecture/VIEWMODEL-STATE.md) 处理未保存标记、撤销回退和失败恢复。

## 交付顺序和验收

1. **共享基础与工作区**。保留旧包名和版本化布局 JSON，Android 与桌面跑同一套几何、视口和停靠测试。桌面提供可调整窗口、面板停靠/浮动/合并、锁定/恢复和持久化。切换分辨率后画布仍可用。
2. **可绘制的首版**。桌面先用独立、可替换的 C++17 光栅后端实现有限画布，明确标示能力。验证新建、连续笔画、橡皮、取色、填充、图层显隐/重排/不透明度、撤销重做、滚轮缩放和空格平移。画笔参数和文档状态分开，JNI 只搬运数据。保留 Android 的 Krita 实现。
3. **文件互通**。PNG、JPEG 用于导入导出，OpenRaster 保留图层。按 Android 实际格式验证静态普通像素层 `.revp`。遇到动画、特殊混合、未知元数据等不能保真的内容，拒绝打开或仅允许另存安全副本。覆盖前检查未保存状态，解码失败保留当前作品，写入失败保留原文件。用透明度、中文和非 BMP 文件名、损坏包及解压上限测试往返。
4. **平台验收**。分别检查 Linux 的 ELF 依赖、Windows 的 DLL 导入和 JVM/Skiko 架构。用相同输入脚本验证图像、撤销与文件往返。Linux 实测窗口和键鼠，Windows 需在系统上验证启动、高 DPI、中文路径和笔设备，交叉编译只证明能生成目标程序。
5. **完整 Krita 接入**。Linux x64 的[可选构建](../architecture/DESKTOP.md)已使用 KisImage、KisPaintLayer 和 KisPaintDevice 管理 RGB8 像素层与合成，使用 KisPainter、Krita 笔刷插件和 Android 资源池绘制 KPP、MyPaint 预设。分组、填充、克隆、预设蒙版和部分动态参数已接入。后续继续迁移其他节点和间接绘制。复用 `ReverieCore::touchStrokeMoveBatchInternal`、`beginTileFrame`、`renderTileToBuffer` 与工程 I/O。桌面以带容量和步长检查的直接缓冲替代 Android Bitmap，校验预乘通道、脏区和笔画时序。用同一预设和轨迹对比 Android 实际输出后再切换默认后端。
6. **高阶能力**。依次验证手写笔压感/倾斜和快捷键配置、复杂图层与滤镜、无限画布、动画与回放、插件沙盒、协同和备份。每项按引擎能力开放入口，未实现的操作不得静默丢失数据。平台权限与安全边界单独审核。

## 当前进度

| 阶段 | 已完成 | 仍需验证或补齐 |
|---|---|---|
| 共享基础 | 两个宿主和三个共享模块间保持单向依赖。工作区与视口算法、停靠控件、快捷操作网格和笔刷条在 Android 与桌面复用 | Android 设备的触笔与停靠回归 |
| 应用导航 | 首次布局引导、主页、画集、设置（含作者档案和快照策略）、新建页及模板库采用共享布局与控件。桌面按本机文件索引加载预览、保存画集归属 | 资讯源、协同与平台服务 |
| 新建与统计 | Android 与桌面共用像素与印刷单位换算、DPI 范围、格式化、空闲计时逻辑和创作统计页。桌面支持预设、透明底、作品信息、跨格式分辨率和统计数据保存 | 非正方形像素和小数 DPI |
| 绘画 | 桌面 C++17 后端，分块渲染、图层与历史、矩形选区、图层与选区仿射变换、贴图、形状、绘画辅助线和对称绘制、渐变、滤镜、混色盘与液化。复用原有变换吸附和预览尺寸算法、颜料、混色、液化、速度模拟压感、曲线与渐变映射查找表、ABR 采样解码及笔画平滑代码。Linux Krita 版支持 RGB8 像素图层、264 个 KPP 和 7 个 MyPaint 预设、蒙版笔刷与动态曲线。笔刷库五种视图、混合模式、防抖、纹理、涂抹、蒙版参数、压感曲线和色板编辑共用 Android 控件。两种桌面后端支持分组、跨组拖放、批量删除、填充层、克隆层、剪切蒙版和继承透明度 | 硬件压感、滤镜图层和间接绘制 |
| 互通 | ORA 和静态 REVP 的保存与导入，PNG/JPEG 导出，受限分层 PSD 的导入和新副本导出，最近作品与崩溃恢复，导入图片为图层、PNG、GBR 和 ABR 采样笔尖导入，GIMP 灰阶笔尖导出、色板和渐变读写与图片提色 | 用 Android 实机产生的真实工程双向验证。当前 Qt 读写模拟仅覆盖已知清单和像素约定 |
| 导航和动画 | Android 与桌面共用导航几何、帧步进、洋葱皮邻帧与衰减算法及部分导出规则。桌面支持逐层翻帧、单帧绘制、前后帧着色参考、动画预览和 GIF 或 PNG 序列导出 | Android 关键帧动画工程与音轨 |
| 运行与分发 | 两个 x64 目标的普通及便携包、Windows 程序图标、可选 Linux 菜单入口，JNI 描述符与依赖检查，Linux 实际窗口，独立 Wine 环境的 Windows JVM 测试与启动器中文路径开窗验证 | 原生 Windows 的高 DPI、输入设备、文件选择器和剪贴板 |
| 后续 | 桌面能独立绘画，启动不依赖 Android 原生库 | Windows Krita 运行库、其余节点和笔刷编辑参数、关键帧动画、无限画布、插件和协同等仍需专门移植 |

实际入口、命令与功能边界见[桌面端使用与构建](../architecture/DESKTOP.md)。

## 回归范围

共享逻辑运行 `:workspace-core:desktopTest`、`:workspace-core:testAndroidHostTest`。界面和平台集成检查桌面测试、两端打包、Android 的 `:app:compileDebugKotlin`、`:app:testDebugUnitTest`、`:app:lintDebug` 与 `:app:assembleDebug`。执行架构、文案、JNI 和原生符号检查。实际验证记录与待办分开列出，桌面构建不改 Android 预编译目录或发布工作流。
