# Windows 与 Linux 桌面端

桌面预览版面向 Windows x64 和 Linux x64。工程、工作区和界面部分通过 Kotlin Multiplatform 与 Android 共用。桌面使用 C++17 光栅后端，状态栏显示“桌面光栅”。Android 的 Krita、Qt、KF6、触笔和前缓冲路径继续独立构建。

## 使用

便携 ZIP 包含 Java 运行时。完整解压后，Windows 运行 `ReveriePaint.exe`，Linux 运行 `./ReveriePaint`。普通 ZIP 需要安装 Java 17 以上版本，运行解压目录下的 `bin/ReveriePaint.bat` 或 `bin/ReveriePaint`。Linux 需要图形桌面、支持 X11 或 XWayland 的显示服务、可用字体和系统图形运行库。安装目录支持中文和空格。部分 JDK 在类路径包含表情等补充平面字符时无法启动，遇到 `Error decoding percent encoded characters` 请移动整个安装目录。作品可使用中文或表情文件名。

- 选择“文件 → 打开”或向窗口拖入一份作品，也可以在程序路径后附带文件路径。默认新建 1600 × 1100 的白底画布，新建对话框可调整尺寸或使用透明底。
- 画布内滚轮以光标为中心缩放，按空格拖动或中键拖动平移。Alt 点击或右键取色。键盘 `[` 与 `]` 调整笔径，`X` 交换前后景色，`B` 画笔、`E` 橡皮、`F` 填充、`I` 取色、`H` 平移。输入设备能报告压力时使用采样压力，普通鼠标采用满压。
- `S` 框选，`V` 移动选区内的像素，`Ctrl+A` 全选，`Ctrl+D` 取消选择。剪贴板操作读取当前层，粘贴到选区左上角，无选区时居中。剪贴板不保存多图层结构。视图镜像与旋转只影响显示，图像菜单中的旋转与裁剪修改作品。
- 工作区可停靠、合并标签、浮动、缩放和锁定。拖动时按 Shift 临时关闭吸附，Esc 取消。预设可切换标准、画布优先、左手和浮窗布局。工具栏隐藏后可从底部恢复。可以导入或导出工作区 JSON，导入会忽略暂不支持的面板。F1 查看快捷键。
- `Ctrl+S` 保存分层工程，`Ctrl+Shift+S` 另存，`Ctrl+Shift+E` 导出。打开、关闭和新建前先等待引擎提交正在结束的笔画，作品有修改时提供保存、放弃和取消。保存取消或失败会保留当前作品。

## 格式与限制

| 格式 | 处理 |
|---|---|
| PNG / JPEG | 导入单图层，PNG 可保留透明度，JPEG 导入识别 EXIF 方向，导出铺白底。图片导出不会将工程标记为已保存。 |
| OpenRaster `.ora` | 静态 RGB8 像素层栈。透明度锁通过 XML 扩展保存，其他软件可能忽略此属性。 |
| ReveriePaint `.revp` | 支持兼容的静态像素层，写入 Android 所需的隐藏底纸和活动层索引。编辑带额外元数据的导入副本需要另存。 |

支持正常、变暗、正片叠底、变亮、滤色、叠加、强光、差值和排除混合。桌面不保证与 Krita 所有色彩管理和半透明像素的取整结果一致。打开前校验双清单、图层类型、混合属性、图像尺寸及归档条目。无法安全还原的工程会被拒绝，打开失败保留当前文档。分层写入在目标目录生成临时文件，完成并同步后原子替换。文件系统不支持原子替换时可能无法保存。

桌面上限为单边 8192 像素、总面积 16,777,216 像素、128 个图层，所有图层合计 67,108,864 像素。文件读写还受可用堆内存和格式附加层限制。复杂 Krita 笔刷、分组、非像素图层、动画、无限画布、插件和协同需使用 Android 版。请为重要作品保留原始副本。

## 偏好与恢复

工作区、最近打开的文件路径、窗口尺寸、主题、颜色和笔刷参数保存在本机 `settings.properties`。有未保存修改时，桌面端每分钟检查一次恢复副本，在笔画间隙写入 ORA。崩溃可能丢失从最近一次成功写入以来的操作。下次普通启动会提示恢复，也可从文件菜单查看。恢复后应另存为新工程。正常保存或确认放弃后清理对应副本。并发实例使用独立文件锁，扫描时跳过仍在编辑的会话。

| 系统 | 偏好目录 | 恢复目录 |
|---|---|---|
| Windows | `%APPDATA%\ReveriePaint` | `%LOCALAPPDATA%\ReveriePaint\recovery` |
| Linux | `$XDG_CONFIG_HOME/ReveriePaint` | `$XDG_STATE_HOME/ReveriePaint/recovery` |

Linux 未设置环境变量时分别回退到 `~/.config` 和 `~/.local/state`。

## 构建

从仓库根目录执行。使用包含 JNI 头文件的 JDK 17、CMake 3.22 以上、Ninja 和 C++17 编译器。Linux 使用 GCC 或 Clang。Windows 使用 LLVM-MinGW 的 Clang，将其 bin 目录放入 PATH。颜料混合代码使用向量扩展，MSVC 的 cl.exe 不支持。Android 应用的构建另需 Android SDK 36，桌面打包无需 Android ARM 库和 NDK。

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

- `:workspace-core` 的 commonMain 包含工作区几何、布局状态和视口变换。Android 和桌面 JVM 在 jvmSharedMain 共用版本化 JSON 读写。
- `:document-core` 在 commonMain 定义工程结构，在 jvmSharedMain 提供清单字段、兼容键、归档校验与编码。Android 列表、模板、打开和近期小组件使用共享清单。仅桌面静态导入器施加桌面能力限制。桌面 XML 解析器禁用外部实体。
- `:studio-ui` 的 CMP 组件使用 RevoUI。两个宿主共用标签、分隔和缩放控件。Android 保留手势、原生视图和遮挡计算的宿主逻辑。桌面输入使用画布局部物理像素，共用视口逆变换。脏区瓦片按内部边界硬裁剪，避免分数缩放时露出棋盘格。
- `:desktop` 负责窗口、文件选择、快捷键、显示和串行引擎队列。C++ 拥有文档、笔画、像素和撤销历史。按笔冻结参数，合并移动采样，约每 8 ms 提交一批，抬笔时提交尾点。展示使用只读的 Skia 位图，和 JNI 传输缓存分离。JNI 接口集中在 `desktop/core/ReverieCoreBridge.kt` 与 `reverie_jni_desktop.cpp`。

```bash
./gradlew :workspace-core:desktopTest :document-core:desktopTest :studio-ui:desktopTest :desktop:test
./gradlew :workspace-core:testAndroidHostTest :document-core:testAndroidHostTest :studio-ui:testAndroidHostTest
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main linux
# 生成 Linux 和 Windows 两端库后
./scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main
```

原生检查脚本在 Linux 上使用 Python 3、JDK 的 javap 及 GNU 或 LLVM objdump。检查编译后 JVM 描述符、C++ JNI 签名、导出、架构和依赖，不加载目标 DLL。Android 预编译验证仍按 [AGENTS.md](../../AGENTS.md) 执行。更多背景见[移植计划](../plans/DESKTOP-KMP.md)。
