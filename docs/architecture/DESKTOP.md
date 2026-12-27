# Windows 与 Linux 桌面端

桌面预览版面向 Windows x64 和 Linux x64。工程、工作区和界面部分通过 Kotlin Multiplatform 与 Android 共用。普通版使用 C++17 光栅后端，Linux x64 可选用 Krita 文档与笔刷引擎。Android 的 Krita、Qt、KF6、触笔和前缓冲路径继续独立构建。

## 使用

便携 ZIP 包含 Java 运行时。完整解压后，Windows 运行 `ReveriePaint.exe`，Linux 运行 `./ReveriePaint`。普通 ZIP 需要安装 Java 17 以上版本，运行解压目录下的 `bin/ReveriePaint.bat` 或 `bin/ReveriePaint`。Linux 需要图形桌面、支持 X11 或 XWayland 的显示服务、可用字体和系统图形运行库。

Linux 便携包可以手动加入当前用户的应用菜单。在解压目录执行 `./install-menu`，移动目录后重新执行。移除菜单项用 `./install-menu --remove`。菜单项保存在 `$XDG_DATA_HOME/applications/com.reverie.paint.Portable.desktop`，未设置时使用 `~/.local/share/applications`。此脚本不修改默认文件关联。Linux 安装目录请避开 Java 类路径分隔符 `:`。

安装目录可含空格。Windows 便携包内的 Java 要求安装路径可用系统代码页表示，且不能包含类路径分隔符 `;`。简体中文环境支持中文安装目录，西欧代码页下的中文目录可能会报找不到 `java.dll`。部分 JDK 在类路径包含表情等补充平面字符时会报 `Error decoding percent encoded characters`。遇到这些问题请将整个程序移到只含英文字母和数字的目录，例如 `C:\ReveriePaint`。作品文件名仍可使用中文或表情，Windows 的 .exe 和 .bat 启动器均通过 UTF-16 环境变量传递第一个作品路径，避免 Java 17 按系统代码页转换启动参数。

### 布局与面板

首次启动默认使用**专业工作区**。点顶栏齿轮，选择“工作区布局”，选好模式后点“应用”。文件、编辑、选区、图像和视图命令也在齿轮菜单中。桌面状态栏默认关闭，可以在布局窗口开启。如果隐藏了专业工作区的顶栏，底部会保留齿轮入口。

- **贴边布局**固定顶栏和侧栏，可切换左手布局。
- **自由悬浮模式**可分别调整顶栏、工具栏和滑块的位置，设置边距和缩放。多个栏放在同一位置时向内排列。
- **专业工作区**保留面板的停靠、标签组、浮窗和锁定状态。切换模式不会重置这些设置。专业工作区里的“浮动面板”预设仍允许面板重新停靠。

点击滑块旁的色块打开颜色面板，点击顶栏图层按钮打开图层面板。贴边和悬浮模式一次显示一个临时面板，再点对应按钮或按 Esc 可关闭。点已选中的画笔打开笔刷面板。工具栏末尾的菜单提供更多工具。

颜色面板底部可切换色轮、方块、和谐、色卡和滑块。点色轮左下角的“⋯”切换方形、三角形或圆形内圈。方形右下角可选择 HSV、v-HSV、HSL 或 HSY′，其他形状固定使用 HSV。双击方形内圈靠近角落的位置可吸附到白色、纯色或黑色。和谐页支持五种配色方式和 3D 光影。拖动光影球取色，点水滴用当前颜色替换固有色，点月亮或太阳调节阴影或主光色，长按恢复自动光照。点书签将三色存入色卡。滑块页可精确输入 HSV、RGB 和 CMYK 通道。空间足够时可切换记忆色与当前色板。

再次点击选中的图层进入图层设置。混合模式按类别列出桌面引擎支持的选项。图层行内横向拖动百分比可调不透明度，松手后提交一次。点百分比打开滑块，点混合模式名称切换混合方式。图层面板上方的图层叠放图标提供重命名和上下移动。

### 编辑

- 选择“文件 → 打开”或向窗口拖入一份作品，也可以在程序路径后附带文件路径。默认新建 1600 × 1100 像素、300 DPI 的白底画布。`Ctrl+N` 可选 A4、美国信纸、正方形、全高清等预设，也可自定义宽高、方向和透明底。
- 画布内滚轮以光标为中心缩放，按空格拖动或中键拖动平移。Alt 点击或右键取色。键盘 `[` 与 `]` 调整笔径，`X` 交换前后景色，`B` 画笔、`E` 橡皮、`F` 填充、`I` 取色、`H` 平移。防抖、收笔和压感平滑复用 Android 的滤波算法。
- 桌面 AWT 输入把笔设备当成鼠标，默认满压，不提供硬件压感或倾斜。可以在笔刷面板启用“速度模拟压感”。画笔和橡皮会随移动速度改变粗细和浓度，快速划动时收细。模拟按屏幕上的移动距离计算，按下时固定缩放和影响程度。
- 笔刷编辑器在窄面板顶部显示标签，宽面板改用左侧栏。点击参数值可精确输入。Linux 的 Krita 版默认显示笔刷库，单击切换，重复单击进入编辑器。也可用“编辑笔刷 → 笔尖外形 → Krita 自动笔刷”选择圆形、矩形或高斯笔尖，调整硬度、长宽比、旋转角度和间距。
- 在笔刷面板点“自定义笔尖”可导入形状、重命名、旋转和调整间距。选中的笔尖用于画笔和橡皮，支持选区、对称与压感平滑。点击任一内置笔刷可切回。间距为笔径的 5%–200%，高分度对称配合大笔径和小间距会增加绘制时间。
- `S` 框选，`V` 移动选区内的像素，`Ctrl+A` 全选，`Ctrl+D` 取消选择。剪贴板操作读取当前层，粘贴到选区左上角，无选区时居中。剪贴板不保存多图层结构。视图镜像与旋转只影响显示，图像菜单中的旋转与裁剪修改作品。
- `Ctrl+T` 打开“编辑 → 变换”。有矩形选区时只变换当前层的选中区域，否则变换整个当前层。拖动预览平移，拖动角点缩放，拖动圆点旋转。可输入文档像素偏移、缩放百分比和角度，切换等比、镜像、平滑或最近邻采样。吸附可以对齐二维网格或 45° 轴线与画布中线，旋转吸附以 15° 为一步。
- 变换以选区或画布中心为原点，先缩放和镜像，再顺时针旋转，最后平移。超出画布的部分会裁掉，整个区域移出时无法应用。已有选区会跟随变换后的矩形外框，撤销可恢复原始像素和选区。开始变换前需要解除图层锁与透明度锁。
- `Ctrl+M` 打开“图像 → 色彩调整”，可编辑 RGB 主曲线与各通道曲线，设置渐变映射、色阶、曝光度、色调分离、阈值、色彩平衡或色温与色调。渐变映射使用当前渐变色带，可在调整面板中反转。缩略图显示合成结果，支持与原图比较。点“应用”后仅修改当前层选区内的像素，没有选区时修改全层。每次调整可整步撤销，不创建调整图层。
- “图像 → 图像大小”可等比或分别调整宽高。平滑模式用面积加权缩小、线性插值放大。像素画可选最近邻。“画布大小”保留像素大小，用水平和垂直锚点决定补透明边或裁切的位置。两种操作都影响隐藏和锁定的图层，可整步撤销。
- “文件 → 导入图片为图层”将 PNG 或 JPEG 居中放到当前层上方。默认仅缩小放不下的图片。选择原始大小会裁掉画布外的像素。导入会清除选区，撤销可还原。
- “视图 → 导航器”和参考图共用面板。点击缩略图定位，拖动可见范围平移，滚轮缩放。可见范围随主画布旋转和镜像变化。布局锁定且面板已隐藏时，使用临时对话框。
- 专业工作区可停靠、合并标签、浮动、缩放和锁定。拖动时按 Shift 临时关闭吸附，Esc 取消。预设可切换标准、画布优先、左手和浮窗布局。工具栏隐藏后可从底部恢复。可以导入或导出工作区 JSON，导入会忽略暂不支持的面板。按 F1 或点击状态栏键盘按钮，可为工具和命令各设置两个快捷键。按键冲突时可明确转移，点击“应用”生效。Space、Esc 和系统组合键保留给手势与系统。
- “视图 → 绘画辅助线”实时预览网格、等距、单点透视和对称。开启方向辅助后，画笔、橡皮和直线随起笔方向锁定。开启同步绘制后，这三种工具以及矩形、椭圆可以按垂直、水平、旋转或万花筒对称绘制。整组副本一次撤销。高分度与大笔径组合较慢。三分法、中心线、黄金分割、对角线、安全框和地平线可以叠加，辅助线不会出现在导出图片中。
- 点击色板的设置按钮管理自定义色板。内置色板复制后可编辑。可导入和导出 UTF-8 的 GIMP 色板 `.gpl`，或从 PNG、JPEG 中提取最多 30 种颜色。每份色板最多 256 色，最多 128 份自定义色板。色板只保留 RGB，最近颜色保留 16 种。
- `G` 线性渐变，`Shift+G` 径向渐变。选中渐变后从底部或颜色面板的设置按钮打开渐变编辑器。另有角度、对称和菱形渐变。可选前景到背景、前景到透明，或编辑自定义色标。支持反转、循环和镜像。角度渐变固定一圈，忽略重复设置。按下时冻结渐变及整体不透明度，单击或回到起点不会着色。
- 可在渐变编辑器导入、导出 GIMP/Krita 渐变文件 `.ggr`。桌面与 Android 一样，只按各段端点建立线性色标。曲线、中点、插值空间、动态端点及跳变可能变化。文件仅记录原始色带，形状、反转、重复与工具不透明度单独保存在本机。为兼容 GIMP，导出会在缺失的 0% 和 100% 位置补同色端点，补齐后需满足 2–64 个色标且间距至少为 0.02%。
- `W` 液化。画布底部的设置按钮可切换推动、膨胀、收缩、顺时针、逆时针、向左推和向右推。工具栏滑块控制液化直径与强度，硬度在设置中调整。镜像视图中的左右和旋转方向跟随屏幕。液化按单层、选区和透明度锁工作，单击可膨胀、收缩和旋转。大笔径对 CPU 负载较高。
- 工作区菜单中可打开 OKLCH 面板和混色盘。前者支持切片、恒明度色轮和数值滑块。混色盘使用独立的 384 × 256 颜料区，可铺色、涂抹、取色和撤销。混出的颜色可以拿到作品中使用，混色盘内容不随作品保存。
- `Ctrl+Shift+O` 查看最近作品。缩略图只读取工程内的预览图或缩小的原图，PSD 仅显示尺寸。移除列表条目不会删除文件。完整图层和格式在打开时校验。
- `Ctrl+S` 保存分层工程，`Ctrl+Shift+S` 另存，`Ctrl+Shift+E` 导出。打开、关闭和新建前先等待引擎提交正在结束的笔画，作品有修改时提供保存、放弃和取消。保存取消或失败会保留当前作品。

## 尺寸、分辨率与绘画统计

新建画布可以按像素、毫米、厘米或英寸输入尺寸。像素模式下修改分辨率，宽高像素保持不变。物理单位模式下修改分辨率，画布按指定的印刷尺寸重新计算像素。切换单位保留原始精度，预览显示实际像素和取整后的印刷尺寸。新建时单边 8–8192 像素，总面积不超过 16,777,216 像素。分辨率为 72–1200 的整数。例如 A4 在 300 DPI 时是 2480 × 3508 像素，在 600 DPI 时超出总面积限制。

“文件 → 作品信息”显示当前像素与印刷尺寸、DPI、图层数、创建时间、笔画数和累计绘画时长。菜单较长时可滚动查看。绘画和其他文档修改会启动计时，停止操作一分钟后暂停。计数按提交后改变文档的笔画增加，取消不计，撤销不回减。单独改变统计值不会把画布标记为未保存。

- REVP、ORA 与恢复副本保留上述工程数值。ORA 使用标准 `xres`、`yres` 分辨率字段和 ReveriePaint 扩展属性，其他应用可能忽略扩展属性。
- 静态 PNG 读写 `pHYs`，JPEG 读写 JFIF 密度，导入时不读取 EXIF 分辨率。像素每米或每厘米的数值换算为最接近的整数 DPI。PSD 使用 1005 分辨率资源，允许与整数差一个 16.16 定点数的最低有效位，兼容 ImageMagick 写出的微小误差。
- 只使用横纵相同且在支持范围内的分辨率，缺失或不支持时按 300 DPI 打开。对图片执行“导入图片为图层”不会改变当前工程的 DPI。静态图片导出不附带绘画时间和笔画数。

## 格式与限制

| 格式 | 处理 |
|---|---|
| PNG / JPEG | 导入单图层，PNG 可保留透明度，JPEG 导入识别 EXIF 方向，导出铺白底。图片导出不会将工程标记为已保存。 |
| Photoshop `.psd` | 导入有图层的 PSD v1 RGB8，允许 Raw 或 RLE / PackBits 压缩，要求普通像素层在画布内。ICC、分组、蒙版、效果、剪贴、文字、调整层、智能对象和未知资源会使导入失败。导出使用新文件名，写入未压缩的 RGB8 分层副本。 |
| OpenRaster `.ora` | 静态 RGB8 像素层栈。透明度锁通过 XML 扩展保存，其他软件可能忽略此属性。 |
| ReveriePaint `.revp` | 支持兼容的静态像素层，写入 Android 所需的隐藏底纸和活动层索引。编辑带额外元数据的导入副本需要另存。 |

### PSD 交换

通过“文件 → 导出图像”选择 `.psd`。桌面端不会覆盖已有内容的 PSD，导出也不会将当前作品标记为已保存。用 `Ctrl+S` 保存工程时，请选择 ORA 或受支持的 REVP。导出会写入每个图层的完整画布和一份合成图，文件可能较大，最多 384 MiB。

导出包含 Unicode 图层名称、显隐、顺序、不透明度、九种混合模式、当前层、整层锁和透明度锁。其他应用可能忽略部分属性。例如 GIMP 3.0.4 可读回透明度锁，但忽略整层锁。合成预览按白色衬底写入颜色和单独的透明度通道，读取时可能有舍入误差。分层数据保留原始 RGBA。

### 自定义笔尖

- PNG 有非完全不透明的像素时读取 Alpha 通道，否则按黑色着色、白色透明转换。支持 8 位灰阶，暂不导入 16 位 PNG。
- GIMP GBR v1 支持灰阶，v2 支持灰阶或 RGBA。彩色笔尖只取 Alpha。导出为 v2 灰阶，间距取整到百分之一，文件不含旋转角度。
- Photoshop ABR 支持 v1、v2 和 v6–10 子版本 1、2 中的采样笔尖。复用 Android 的 8/16 位原始数据与 PackBits 解码，跳过纹理和动态预设。现代格式使用 25% 初始间距。仅含计算笔刷的文件无法导入。
- 自定义笔尖总数最多 64 个。单个源蒙版不超过 16,777,216 像素，整份 ABR 不超过 134,217,728 个采样像素。超过 512 像素的长边会等比缩小。文件损坏、蒙版为空或超出容量时整批取消，原笔尖库保持不变。

### 图层动画

从“文件 → 预览图层动画”直接播放，也可从工作区菜单打开“图层动画”面板，按从下到上的顺序选择和编辑帧。每个可见图层提供一帧，隐藏图层跳过。可勾选“底层作为固定背景”，让每帧都叠加在同一底层上。仅在底层可见且还有其他可见图层时提供该选项。

- 在时间轴切换“全部图层”“当前帧”或“洋葱皮”。按 `,` 跳到上一帧，按 `.` 跳到下一帧，跳过隐藏层和固定背景，到达首尾后停止。已自定义这两个键时保留原绑定。可在 F1 设置中调整，也可以从“视图”菜单翻帧。
- 当前帧模式仅显示正在绘制的帧和可选的固定背景。洋葱皮在当前帧下方叠加参考帧，默认前帧偏红、后帧偏绿。点击时间轴的设置按钮可以分别选择前后 0–10 帧、不透明度、着色强度与线性、平滑或恒定衰减。画布和导航器同步更新，取色忽略参考帧。
- 选中固定背景或隐藏层时，画布暂时显示全部可见图层。点选时间轴上的帧后恢复。关闭时间轴后仍可点击画布底部的帧模式按钮返回全部图层。新建或打开作品时默认显示全部图层，保留本机的洋葱皮参数。
- 帧显示不改变图层可见性、撤销历史和保存状态。保存工程和导出静态图片仍按正常图层堆叠处理。动画预览与导出只合成每帧和可选的固定背景，均不包含参考帧。
- 播放速度为 1–30 帧/秒，支持单次、循环和往返。往返模式不重复端点。预览使用有总像素上限的独立位图，生成时界面会短暂等待。
- 动画 GIF 以白色填充透明区域，长边不超过 1280 像素。每帧最多 256 色，延迟以百分之一秒为单位。ZIP 序列以 `0001.png` 开始编号，保留像素尺寸和透明度，没有帧率元数据。
- 保存 ORA 或静态 REVP 会保留图层。播放偏好保存在本机。桌面目前不读取或写入 Android 的关键帧、音轨或摄像机动画数据。

### 分层工程

支持正常、变暗、正片叠底、变亮、滤色、叠加、强光、差值和排除混合。桌面不保证与 Krita 所有色彩管理和半透明像素的取整结果一致。打开前校验双清单、图层类型、混合属性、图像尺寸及归档条目。若归档或条目含 ZIP 注释，需另存副本。覆盖工程前检查原图层是否能正常解码。无法安全还原的工程会被拒绝，打开失败保留当前文档。分层写入在目标目录生成临时文件，完成并同步后原子替换。文件系统不支持原子替换时可能无法保存。

桌面会记录打开或保存工程时的文件标识、长度和修改时间。如果另一个程序更新了同一工程，保存时会提示改用其他文件名。编码过程中还会在替换文件前重新检查目标。原文件已被删除时，可以在原位置重新保存。部分文件系统不提供文件标识，保留原大小和修改时间的外部更改可能无法识别。多窗口同时编辑同一作品时建议各自另存副本。

### 与 Android 交换作品

桌面在 `.revp` 底部加入一张单独的隐藏白纸。保留的 UUID 只标记这个兼容层。Android 回存后，桌面同时检查唯一性、位置、图层属性、活动层、像素格式和整幅白色像素，避免每次往返多一层。旧版 Android 工程中没有标记的图层不会仅凭名称或颜色被丢弃。

桌面导入时读取兼容的 DPI、创建时间、绘画耗时和笔画数，另存静态副本时延续这些数值。副本会重新分配普通图层 UUID，不复制作者资料、原设备路径和图层色标。Android 保存路径可能舍入低透明度的 RGB、丢弃全透明像素的隐藏颜色或替换空图层名。重要作品请保留原件。

桌面上限为单边 8192 像素、总面积 16,777,216 像素、128 个图层，所有图层合计 67,108,864 像素。文件读写还受可用堆内存和格式附加层限制。高级笔刷动态编辑、分组、非像素图层、关键帧动画工程、无限画布、插件和协同需使用 Android 版。

## 偏好与恢复

布局模式、各栏位置、工作区、颜色面板标签、最近打开的文件路径、窗口尺寸、主题、颜色、辅助线和笔刷参数保存在本机 `settings.properties`。自定义色板和笔尖分别保存在同目录的 `palettes.properties` 与 `tips.dat`。桌面进程通过 `palettes.lock` 和 `tips.lock` 协调写入。两个窗口分别新增内容时会保留两份，同一色板或笔尖有不同修改时会分别保存两个版本。合并后超出数量限制、文件损坏或目录不可写时，退出前会提示保存失败，可以取消关闭并先导出需要保留的色板或笔尖。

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

产物位于 `desktop/build/distributions`。普通包和带 `-portable` 后缀的便携包分别生成。后者要求提供对应系统、x64 架构的可分发完整 JRE 17 以上目录，保留运行时的许可证和声明。构建任务读取 `release` 校验系统与架构，不会自行下载 JRE。Windows 便携版只查找解压目录下的 `runtime\bin\javaw.exe`。普通版使用 `JAVA_HOME` 下的 Java，未设置时从 `PATH` 查找。交叉构建无法代替 Windows 实机对高 DPI、触笔、剪贴板和文件对话框的验证。

### Linux x64 的 Krita 文档与笔刷

可选参数 `desktopKritaBuild` 指向从本仓库根目录解析的 Linux x64 Krita 构建目录。使用[项目的 Krita 源码和补丁](../../patches/krita/README.md)，开启 Qt 6 和 MyPaint 支持。保留匹配的源码、`CMakeCache.txt`、生成头文件和 `bin` 下的库及符号链接。避免混用不同版本的 Qt、Krita 或 OpenEXR 产物。编译 JNI 需要 Qt 6 Core、Gui、Xml，KF6 I18n、Config、CoreAddons，Eigen 3、Imath 和 Boost 开发文件。打包需要 Python 3、GNU binutils 和 patchelf。

```bash
ninja -C ../krita-source/build-desktop \
    kritadefaultpaintops kritacolorsmudgepaintop kritaroundmarkerpaintop kritaspraypaintop \
    kritasketchpaintop kritahairypaintop kritacurvepaintop kritaexperimentpaintop kritagridpaintop \
    kritaparticlepaintop kritahatchingpaintop kritadeformpaintop kritatangentnormalpaintop \
    kritafilterop kritablurfilter kritaunsharpfilter krita_colorspaces_extensions kritamypaintop
./gradlew -PdesktopKritaBuild=../krita-source/build-desktop :desktop:test :desktop:distZip
./scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main \
    desktop/build/native/linux-x64-krita/out/libreverie_desktop.so
```

解压 `desktop/build/distributions/ReveriePaint-linux-x64-krita.zip` 后启动 `bin/ReveriePaint`。打包脚本从 JNI 和绘画插件递归收集带版本的 Krita 库，只在副本上剥离符号并改写搜索路径。启动时提取到专用临时目录，插件只从该目录加载。目标机仍须安装 Java 17 以上和 ABI 兼容的 Qt 6、KF6、libmypaint 等系统库。省略该属性即可构建普通版，Windows 目前仅支持普通版。

- 引擎线程创建 `QCoreApplication`。RGB8 图层和历史快照使用 `KisPaintDevice` 写时复制，`KisImage` 和 `KisPaintLayer` 负责文档投影。实时笔迹、调色预览和逐帧显示复用同一组 RGB8 合成操作。半透明通道取整可能与普通版略有差异。
- 笔刷库读取 Android 资源，支持 264 个 KPP 和 7 个 MyPaint 预设。按分类、最近使用或收藏筛选，再次点击当前预设可编辑参数。重启恢复所选预设及参数。资源池与 Android 共用，按需解码笔尖与纹理。笔画走 `KisPainter` 和对应的绘画插件，取消时丢弃临时设备，抬笔后整笔撤销。
- 现有桌面输入缺少克隆源和真实倾斜数据，暂未列出两个克隆预设和 `Block_tilt`。旧版 Dyna 引擎未注册，也未列出。复合蒙版、间接绘制、笔锋动态和 Android 处理链仍可能有差异。画布大小、图层类型和工程格式限制仍适用，不提供 Krita 原生 KRA 读写。

## 架构与回归

- `:workspace-core` 的 commonMain 包含工作区几何、布局状态、视口变换和导航器投影。Android 和桌面 JVM 在 jvmSharedMain 共用版本化 JSON 读写。
- `:document-core` 在 commonMain 定义工程结构、笔刷分类规则、笔画滤波、速度模拟压感、渐变色标、辅助线几何、颜色模型转换、和谐配色、光影球采样、OKLCH 转换、液化参数、动画播放步进、洋葱皮邻帧选择与衰减、导出规则和快捷键方案，在 jvmSharedMain 提供分层 PSD 读写、ABR 采样解码、GGR 编解码、调色板量化、清单字段、兼容键、归档校验与编码。Android 列表、模板、打开和近期小组件使用共享清单。仅桌面静态导入器施加桌面能力限制。桌面 XML 解析器禁用外部实体。
- `:studio-ui` 的 CMP 组件使用 RevoUI。两个宿主共用模式选择与预览、顶栏和侧栏排列、停靠面板缩放、颜色面板骨架与标签、三种色轮、方块、和谐色轮、3D 光影球、通道滑块、记忆色与色卡网格、图层操作分组、行布局、缩略图边框、不透明度、图层设置与像素层操作、混合模式列表、笔刷分类栏与预设列表行、笔刷编辑器标签、基础参数组和角度盘。同时供 Android 原生资源和共享控件使用的矢量图标维护在 [painting-res](../../studio-ui/src/commonMain/painting-res/drawable/) 中，Android 页面仍可通过 `R.drawable` 访问。只供共享控件使用的图标放入 [Compose 资源目录](../../studio-ui/src/commonMain/composeResources/drawable/)。工作区标签、分隔和缩放控件、快捷操作网格与笔刷条、Steffen 曲线和渐变映射查找表也由两端共用。Android 保留手势、原生视图和遮挡计算的宿主逻辑。桌面输入使用画布局部物理像素，共用视口逆变换。脏区瓦片按内部边界硬裁剪，避免分数缩放时露出棋盘格。
- `:desktop` 负责窗口、文件选择、快捷键、显示和串行引擎队列。C++ 拥有文档、笔画、像素和撤销历史。按笔冻结参数，合并移动采样，约每 8 ms 提交一批，抬笔时提交尾点。展示使用只读的 Skia 位图，和 JNI 传输缓存分离。主画布和导航器录制命令时借用瓦片，替换时释放旧位图句柄，显式快照继续保留引用。事件线程忙时只排队一帧笔画预览，后续脏区合并至下一次绘制。JNI 接口集中在 `desktop/core/ReverieCoreBridge.kt` 与 `reverie_jni_*.cpp`。混色盘直接编译 Android 现有的 `ReverieCoreMixingPalette.cpp`，桌面液化使用相同的逆位移场与双三次采样头文件。色彩调整与仿射变换共用预览队列和原生合成逻辑，复用 Android 的变换吸附算法与预览尺寸策略，长边上限取 512。预览由引擎按目标像素中心采样，在合成前计算效果，不消耗画布脏区。

逐帧绘制沿用同一份文档和瓦片。共享的 [OnionSkin](../../document-core/src/commonMain/kotlin/com/reverie/paint/model/OnionSkin.kt) 只处理升序帧号与不透明度。Android 传入关键帧时间，桌面由 [FrameDisplay](../../studio-ui/src/commonMain/kotlin/com/reverie/paint/studio/StudioFrameDisplay.kt) 从播放序列取得可见层索引。桌面引擎按显示模式、活动层、背景、参考层与颜色区分合成缓存。切换显示或读取完整作品时重新合成，同一视图的连续笔画只更新脏区。

```bash
./gradlew :workspace-core:desktopTest :document-core:desktopTest :studio-ui:desktopTest :desktop:test
./gradlew :workspace-core:testAndroidHostTest :document-core:testAndroidHostTest :studio-ui:testAndroidHostTest
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main linux
# 在临时目录检查菜单安装、启动和移除，有 desktop-file-validate 和 gio 时额外校验启动参数
python3 -B scripts/test_desktop_menu.py
# 生成 Linux 和 Windows 两端库后
./scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main
```

在 Windows 上分别从普通包和便携包所在目录以外的位置启动，传入一份带空格、中文和表情的 ORA 相对路径。核对窗口标题、画面和退出状态，再不带参数启动，确认显示未命名画布。

原生检查脚本在 Linux 上使用 Python 3、JDK 的 javap 及 GNU 或 LLVM objdump。检查编译后 JVM 描述符、C++ JNI 签名、导出、架构和依赖，不加载目标 DLL。Android 预编译验证仍按 [AGENTS.md](../../AGENTS.md) 执行。更多背景见[移植计划](../plans/DESKTOP-KMP.md)。
