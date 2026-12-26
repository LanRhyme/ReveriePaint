# Windows 与 Linux 桌面端

桌面预览版面向 Windows x64 和 Linux x64。工程、工作区和界面部分通过 Kotlin Multiplatform 与 Android 共用。桌面使用 C++17 光栅后端，状态栏显示“桌面光栅”。Android 的 Krita、Qt、KF6、触笔和前缓冲路径继续独立构建。

## 使用

便携 ZIP 包含 Java 运行时。完整解压后，Windows 运行 `ReveriePaint.exe`，Linux 运行 `./ReveriePaint`。普通 ZIP 需要安装 Java 17 以上版本，运行解压目录下的 `bin/ReveriePaint.bat` 或 `bin/ReveriePaint`。Linux 需要图形桌面、支持 X11 或 XWayland 的显示服务、可用字体和系统图形运行库。

安装目录可含空格。Windows 便携包内的 Java 要求安装路径可用系统代码页表示。简体中文环境支持中文安装目录，西欧代码页下的中文目录可能会报找不到 `java.dll`。部分 JDK 在类路径包含表情等补充平面字符时会报 `Error decoding percent encoded characters`。遇到这些问题请将整个程序移到只含英文字母和数字的目录，例如 `C:\ReveriePaint`。作品文件名仍可使用中文或表情，Windows 便携版启动器按 UTF-16 传递作品路径。

- 选择“文件 → 打开”或向窗口拖入一份作品，也可以在程序路径后附带文件路径。默认新建 1600 × 1100 的白底画布，新建对话框可调整尺寸或使用透明底。
- 画布内滚轮以光标为中心缩放，按空格拖动或中键拖动平移。Alt 点击或右键取色。键盘 `[` 与 `]` 调整笔径，`X` 交换前后景色，`B` 画笔、`E` 橡皮、`F` 填充、`I` 取色、`H` 平移。防抖、收笔和压感平滑复用 Android 的滤波算法。
- 桌面 AWT 输入把笔设备当成鼠标，默认满压，不提供硬件压感或倾斜。可以在笔刷面板启用“速度模拟压感”。画笔和橡皮会随移动速度改变粗细和浓度，快速划动时收细。模拟按屏幕上的移动距离计算，按下时固定缩放和影响程度。
- 在笔刷面板点“自定义笔尖”可导入形状、重命名、旋转和调整间距。选中的笔尖用于画笔和橡皮，支持选区、对称与压感平滑。点击任一内置笔刷可切回。间距为笔径的 5%–200%，高分度对称配合大笔径和小间距会增加绘制时间。
- `S` 框选，`V` 移动选区内的像素，`Ctrl+A` 全选，`Ctrl+D` 取消选择。剪贴板操作读取当前层，粘贴到选区左上角，无选区时居中。剪贴板不保存多图层结构。视图镜像与旋转只影响显示，图像菜单中的旋转与裁剪修改作品。
- “图像 → 图像大小”可等比或分别调整宽高。平滑模式用面积加权缩小、线性插值放大。像素画可选最近邻。“画布大小”保留像素大小，用水平和垂直锚点决定补透明边或裁切的位置。两种操作都影响隐藏和锁定的图层，可整步撤销。
- “文件 → 导入图片为图层”将 PNG 或 JPEG 居中放到当前层上方。默认仅缩小放不下的图片。选择原始大小会裁掉画布外的像素。导入会清除选区，撤销可还原。
- “视图 → 导航器”和参考图共用面板。点击缩略图定位，拖动可见范围平移，滚轮缩放。可见范围随主画布旋转和镜像变化。布局锁定且面板已隐藏时，使用临时对话框。
- 工作区可停靠、合并标签、浮动、缩放和锁定。拖动时按 Shift 临时关闭吸附，Esc 取消。预设可切换标准、画布优先、左手和浮窗布局。工具栏隐藏后可从底部恢复。可以导入或导出工作区 JSON，导入会忽略暂不支持的面板。按 F1 或点击状态栏键盘按钮，可为工具和命令各设置两个快捷键。按键冲突时可明确转移，点击“应用”生效。Space、Esc 和系统组合键保留给手势与系统。
- “视图 → 绘画辅助线”实时预览网格、等距、单点透视和对称。开启方向辅助后，画笔、橡皮和直线随起笔方向锁定。开启同步绘制后，这三种工具以及矩形、椭圆可以按垂直、水平、旋转或万花筒对称绘制。整组副本一次撤销。高分度与大笔径组合较慢。三分法、中心线、黄金分割、对角线、安全框和地平线可以叠加，辅助线不会出现在导出图片中。
- 点击色板的设置按钮管理自定义色板。内置色板复制后可编辑。可导入和导出 UTF-8 的 GIMP 色板 `.gpl`，或从 PNG、JPEG 中提取最多 30 种颜色。每份色板最多 256 色，最多 128 份自定义色板。色板只保留 RGB，最近颜色保留 16 种。
- `G` 线性渐变，`Shift+G` 径向渐变。选中渐变后从底部或颜色面板的设置按钮打开渐变编辑器。另有角度、对称和菱形渐变。可选前景到背景、前景到透明，或编辑自定义色标。支持反转、循环和镜像。角度渐变固定一圈，忽略重复设置。按下时冻结渐变及整体不透明度，单击或回到起点不会着色。
- 可在渐变编辑器导入、导出 GIMP/Krita 渐变文件 `.ggr`。桌面与 Android 一样，只按各段端点建立线性色标。曲线、中点、插值空间、动态端点及跳变可能变化。文件仅记录原始色带，形状、反转、重复与工具不透明度单独保存在本机。为兼容 GIMP，导出会在缺失的 0% 和 100% 位置补同色端点，补齐后需满足 2–64 个色标且间距至少为 0.02%。
- `W` 液化。状态栏设置按钮可切换推动、膨胀、收缩、顺时针、逆时针、向左推和向右推。工具栏滑块控制液化直径与强度，硬度在设置中调整。镜像视图中的左右和旋转方向跟随屏幕。液化按单层、选区和透明度锁工作，单击可膨胀、收缩和旋转。大笔径对 CPU 负载较高。
- 工作区菜单中可打开 OKLCH 面板和混色盘。前者支持切片、恒明度色轮和数值滑块。混色盘使用独立的 384 × 256 颜料区，可铺色、涂抹、取色和撤销。混出的颜色可以拿到作品中使用，混色盘内容不随作品保存。
- `Ctrl+Shift+O` 查看最近作品。缩略图只读取工程内的预览图或缩小的原图，PSD 仅显示尺寸。移除列表条目不会删除文件。完整图层和格式在打开时校验。
- `Ctrl+S` 保存分层工程，`Ctrl+Shift+S` 另存，`Ctrl+Shift+E` 导出。打开、关闭和新建前先等待引擎提交正在结束的笔画，作品有修改时提供保存、放弃和取消。保存取消或失败会保留当前作品。

## 格式与限制

| 格式 | 处理 |
|---|---|
| PNG / JPEG | 导入单图层，PNG 可保留透明度，JPEG 导入识别 EXIF 方向，导出铺白底。图片导出不会将工程标记为已保存。 |
| Photoshop `.psd` | 仅导入有图层的 PSD v1 RGB8，允许 Raw 或 RLE / PackBits 压缩，要求普通像素层在画布内。ICC、分组、蒙版、效果、剪贴、文字、调整层、智能对象和未知资源会使导入失败。不能保存为 PSD。 |
| OpenRaster `.ora` | 静态 RGB8 像素层栈。透明度锁通过 XML 扩展保存，其他软件可能忽略此属性。 |
| ReveriePaint `.revp` | 支持兼容的静态像素层，写入 Android 所需的隐藏底纸和活动层索引。编辑带额外元数据的导入副本需要另存。 |

### 自定义笔尖

- PNG 有非完全不透明的像素时读取 Alpha 通道，否则按黑色着色、白色透明转换。支持 8 位灰阶，暂不导入 16 位 PNG。
- GIMP GBR v1 支持灰阶，v2 支持灰阶或 RGBA。彩色笔尖只取 Alpha。导出为 v2 灰阶，间距取整到百分之一，文件不含旋转角度。
- Photoshop ABR 支持 v1、v2 和 v6–10 子版本 1、2 中的采样笔尖。复用 Android 的 8/16 位原始数据与 PackBits 解码，跳过纹理和动态预设。现代格式使用 25% 初始间距。仅含计算笔刷的文件无法导入。
- 自定义笔尖总数最多 64 个。单个源蒙版不超过 16,777,216 像素，整份 ABR 不超过 134,217,728 个采样像素。超过 512 像素的长边会等比缩小。文件损坏、蒙版为空或超出容量时整批取消，原笔尖库保持不变。

### 图层动画

从“文件 → 预览图层动画”直接播放，也可从工作区菜单打开“图层动画”面板，按从下到上的顺序选择和编辑帧。每个可见图层提供一帧，隐藏图层跳过。可勾选“底层作为固定背景”，让每帧都叠加在同一底层上。仅在底层可见且还有其他可见图层时提供该选项。

- 播放速度为 1–30 帧/秒，支持单次、循环和往返。往返模式不重复端点。预览使用有总像素上限的独立位图，生成时界面会短暂等待。
- 动画 GIF 以白色填充透明区域，长边不超过 1280 像素。每帧最多 256 色，延迟以百分之一秒为单位。ZIP 序列以 `0001.png` 开始编号，保留像素尺寸和透明度，没有帧率元数据。
- 保存 ORA 或静态 REVP 会保留图层。播放偏好保存在本机。桌面目前不读取或写入 Android 的关键帧、音轨或摄像机动画数据。

### 分层工程

支持正常、变暗、正片叠底、变亮、滤色、叠加、强光、差值和排除混合。桌面不保证与 Krita 所有色彩管理和半透明像素的取整结果一致。打开前校验双清单、图层类型、混合属性、图像尺寸及归档条目。若归档或条目含 ZIP 注释，需另存副本。覆盖工程前检查原图层是否能正常解码。无法安全还原的工程会被拒绝，打开失败保留当前文档。分层写入在目标目录生成临时文件，完成并同步后原子替换。文件系统不支持原子替换时可能无法保存。

桌面会记录打开或保存工程时的文件标识、长度和修改时间。如果另一个程序更新了同一工程，保存时会提示改用其他文件名。编码过程中还会在替换文件前重新检查目标。原文件已被删除时，可以在原位置重新保存。部分文件系统不提供文件标识，保留原大小和修改时间的外部更改可能无法识别。多窗口同时编辑同一作品时建议各自另存副本。

### 与 Android 交换作品

桌面在 `.revp` 底部加入一张单独的隐藏白纸。保留的 UUID 只标记这个兼容层。Android 回存后，桌面同时检查唯一性、位置、图层属性、活动层、像素格式和整幅白色像素，避免每次往返多一层。旧版 Android 工程中没有标记的图层不会仅凭名称或颜色被丢弃。

静态副本会重新分配普通图层 UUID，作者、DPI、创建时间、绘画耗时和色标等信息可能重置。Android 保存路径可能舍入低透明度的 RGB、丢弃全透明像素的隐藏颜色或替换空图层名。重要作品请保留原件。

桌面上限为单边 8192 像素、总面积 16,777,216 像素、128 个图层，所有图层合计 67,108,864 像素。文件读写还受可用堆内存和格式附加层限制。复杂 Krita 笔刷、分组、非像素图层、关键帧动画工程、无限画布、插件和协同需使用 Android 版。

## 偏好与恢复

工作区、最近打开的文件路径、窗口尺寸、主题、颜色、辅助线和笔刷参数保存在本机 `settings.properties`。自定义色板和笔尖分别保存在同目录的 `palettes.properties` 与 `tips.dat`。桌面进程通过 `palettes.lock` 和 `tips.lock` 协调写入。两个窗口分别新增内容时会保留两份，同一色板或笔尖有不同修改时会分别保存两个版本。合并后超出数量限制、文件损坏或目录不可写时，退出前会提示保存失败，可以取消关闭并先导出需要保留的色板或笔尖。

有未保存修改时，桌面端每分钟检查一次恢复副本，在笔画间隙写入 ORA。崩溃可能丢失从最近一次成功写入以来的操作。下次普通启动会提示恢复，也可从文件菜单查看。恢复后应另存为新工程。正常保存或确认放弃后清理对应副本。并发实例使用独立文件锁，扫描时跳过仍在编辑的会话。

| 系统 | 偏好目录 | 恢复目录 |
|---|---|---|
| Windows | `%APPDATA%\ReveriePaint` | `%LOCALAPPDATA%\ReveriePaint\recovery` |
| Linux | `$XDG_CONFIG_HOME/ReveriePaint` | `$XDG_STATE_HOME/ReveriePaint/recovery` |

Linux 未设置环境变量时分别回退到 `~/.config` 和 `~/.local/state`。Windows 的桌面 DLL 按内容版本缓存在 `%LOCALAPPDATA%\ReveriePaint\native`。缓存会校验文件内容，多个实例可以共用同一版本。完全退出后可删除该缓存。旧版 Windows JDK 要求 DLL 路径可用本机代码页表示。如配置目录无法表示，程序会尝试当前用户的 `AppData\Local`，两处均不支持时请为本进程设置可编码的用户私有目录。

## 构建

从仓库根目录执行。使用包含 JNI 头文件的 JDK 17、CMake 3.22 以上、Ninja 和 C++17 编译器。Linux 使用 GCC 或 Clang。Windows 使用 LLVM-MinGW 的 Clang，将其 bin 目录放入 PATH。颜料混合代码使用向量扩展，MSVC 的 cl.exe 不支持。Android 应用的构建另需 Android SDK 36，桌面打包无需 Android SDK、NDK 或 Android ARM 库。

```bash
./gradlew :desktop:run
./gradlew :desktop:run --args='"/path/to/painting.ora"'
./gradlew :desktop:installDist :desktop:distZip
./gradlew :desktop:portableZip -PdesktopRuntime=/absolute/path/to/linux-x64-jre
```

Windows PowerShell 示例

```powershell
$env:CXX = "clang++"
.\gradlew.bat :desktop:run
.\gradlew.bat :desktop:distZip :desktop:portableZip "-PdesktopRuntime=C:\Tools\jre-17"
```

Linux 上交叉编译 Windows 包需提供解压好的 LLVM-MinGW 和 Windows JRE。此选项会更换目标 Skiko 和 JNI 库。Linux 本机运行和测试不要携带 `mingwHome`。

```bash
./gradlew -PmingwHome=/absolute/path/to/llvm-mingw \
    -PdesktopRuntime=/absolute/path/to/windows-x64-jre :desktop:distZip :desktop:portableZip
```

产物位于 `desktop/build/distributions`。普通包和带 `-portable` 后缀的便携包分别生成。后者要求提供对应系统、x64 架构的可分发完整 JRE 17 以上目录，保留运行时的许可证和声明。构建任务读取 `release` 校验系统与架构，不会自行下载 JRE。Windows 启动器只查找解压目录下的 `runtime\bin\javaw.exe`。交叉构建无法代替 Windows 实机对高 DPI、触笔、剪贴板和文件对话框的验证。

## 架构与回归

- `:workspace-core` 的 commonMain 包含工作区几何、布局状态、视口变换和导航器投影。Android 和桌面 JVM 在 jvmSharedMain 共用版本化 JSON 读写。
- `:document-core` 在 commonMain 定义工程结构、笔画滤波、速度模拟压感、渐变色标、辅助线几何、OKLCH 转换、液化参数、动画播放步进、导出规则和快捷键方案，在 jvmSharedMain 提供 ABR 采样解码、GGR 编解码、调色板量化、清单字段、兼容键、归档校验与编码。Android 列表、模板、打开和近期小组件使用共享清单。仅桌面静态导入器施加桌面能力限制。桌面 XML 解析器禁用外部实体。
- `:studio-ui` 的 CMP 组件使用 RevoUI。两个宿主共用标签、分隔和缩放控件、快捷操作网格与笔刷条。Android 保留手势、原生视图和遮挡计算的宿主逻辑。桌面输入使用画布局部物理像素，共用视口逆变换。脏区瓦片按内部边界硬裁剪，避免分数缩放时露出棋盘格。
- `:desktop` 负责窗口、文件选择、快捷键、显示和串行引擎队列。C++ 拥有文档、笔画、像素和撤销历史。按笔冻结参数，合并移动采样，约每 8 ms 提交一批，抬笔时提交尾点。展示使用只读的 Skia 位图，和 JNI 传输缓存分离。主画布和导航器录制命令时借用瓦片，替换时释放旧位图句柄，显式快照继续保留引用。事件线程忙时只排队一帧笔画预览，后续脏区合并至下一次绘制。JNI 接口集中在 `desktop/core/ReverieCoreBridge.kt` 与 `reverie_jni_*.cpp`。混色盘直接编译 Android 现有的 `ReverieCoreMixingPalette.cpp`，桌面液化使用相同的逆位移场与双三次采样头文件。

```bash
./gradlew :workspace-core:desktopTest :document-core:desktopTest :studio-ui:desktopTest :desktop:test
./gradlew :workspace-core:testAndroidHostTest :document-core:testAndroidHostTest :studio-ui:testAndroidHostTest
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main linux
# 生成 Linux 和 Windows 两端库后
./scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main
```

原生检查脚本在 Linux 上使用 Python 3、JDK 的 javap 及 GNU 或 LLVM objdump。检查编译后 JVM 描述符、C++ JNI 签名、导出、架构和依赖，不加载目标 DLL。Android 预编译验证仍按 [AGENTS.md](../../AGENTS.md) 执行。更多背景见[移植计划](../plans/DESKTOP-KMP.md)。
