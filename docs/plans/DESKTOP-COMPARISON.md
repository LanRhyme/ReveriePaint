# Android 与桌面端逐页对照

桌面目标为 Windows x64 和 Linux x64，默认专业工作区。下表按 Android 可见入口查到桌面控件、状态和执行端。回归栏列出相关测试和复查步骤，实测范围见文末。能进入子页不代表其中所有行为均已验证。

路径简写如下，Kotlin 文件省略扩展名。

- A 对应 `app/src/main/java/com/reverie/paint/`
- S 对应 `studio-ui/src/commonMain/kotlin/com/reverie/paint/studio/`
- D 对应 `desktop/src/main/kotlin/com/reverie/paint/desktop/`
- W 对应 `workspace-core/src/commonMain/kotlin/com/reverie/paint/model/workspace/`

## 主页、画廊和新建画布

| 入口 | Android 与桌面代码入口 | 共用组件与操作 | 主要缺口或差异 | 建议验证 |
|---|---|---|---|---|
| 启动与底栏 | A ui/home/HomePage、HomeBottomBar，D DesktopHome | S home/HomeTabs、HomeNavigation，切换画室、画廊、设置及新建 | 桌面按 homeEntry 区分启动页与返回根目录。搜索保留底栏，多选使用共享进出动效。窄窗改紧凑底栏。画室、画廊与新建页使用 RevoUI 连续圆角，圆形和胶囊保留原形状。Android 另有节日与赞助浮层 | 分别设置默认画廊和隐藏画室，重启，缩到窄窗后切页 |
| 画室首页与作品 | A ui/home/StudioHomeContent，D DesktopHome，S home/HomeDashboard | HomeDashboardLayout、EaselSpotlightCard，切换最近作品、继续绘画、卡片排序和显隐、打开作者资料 | 两端共用去重和修改时间排序，保留最近 10 件。桌面按内置卡片集排版，未接插件卡和笔迹回放 | 新建、保存、返回，切换两张作品，隐藏及恢复卡片，重启核对 |
| 画室快捷入口 | A ui/home/StudioHomeContent，S home/HomeCardsLaunch、HomeDashboard | QuickCanvasCard，直建固定尺寸或动画、打开模板与自定义尺寸、恢复副本 | Android 可直建无限画布，另有协作、3D 画册。桌面相应快捷卡为画廊、设置、恢复 | 直建动画后看时间轴，模板入口应直接显示模板页 |
| 画室内容卡 | A ui/home/StudioHomeContent、StudioHomeExtraCards，D DesktopNews、DesktopHome | S home/ 下的 DailyQuoteTile、StudioNews、HomeActivityCard、ColorInspirationCard、常用笔刷和里程碑。可复制、取色、存色板、打开统计 | 桌面动态卡接更新日志。Android 另接插件市场和手动检查更新。热力图无 Android 节日小游戏 | 空画廊和有作品时各试取色。进入统计和更新日志后返回 |
| 画廊列表与导入 | A ui/home/HomePage、GalleryHeader，D DesktopGalleryImport、DesktopPreferences、DesktopGalleryThumbnails，S home/GalleryPage | GalleryGrid、GalleryEmptyState、GalleryHeader。搜索、排序、卡片密度与信息、刷新、恢复、多文件导入 | 桌面索引用户打开、保存、导入的文件，最多 2048 项。画集、封面和最近 8 件作品收在独立的版本化索引中。满载后原条目保持不变。主页拖入时显示遮罩，作品加入画廊，笔刷走独立导入。忙碌或有弹窗时拦截拖入。支持批次校验与取消，不扫描所在目录 | 混入损坏和重复文件，核对结果、取消与重启。搜索后 Esc |
| 画廊单项与画集 | A ui/home/HomePage，S home/GalleryItemMenu、GalleryFolders、GalleryDrag、GalleryCardTilt、GalleryCardMotion，D DesktopGalleryFiles、DesktopGalleryFolders | 右键或长按、打开、改名、建立副本、移动、拖入画集、封面、详情与复制路径。S GalleryFolderTransition 共享画集转场。从卡片或菜单打开画集保留搜索，返回先退出搜索，再退出画集。切往设置再回来保留滚动位置 | 桌面画集为虚拟组织，移除只改索引。作品改名时异步检查文件名和磁盘冲突，检查中或报错时禁用确认，提交时复查。改名和副本实际写入磁盘。Android 另有长按确认删除、回放和 3D 画册 | DesktopGalleryFilesTest、GalleryFolderFeedbackSceneTest。搜索后进入画集，验证两次返回。预检后创建同名文件，再提交改名，核对原件与同名文件。画集改名后重启核对封面，移除作品后核对原文件 |
| 画廊批量操作 | A ui/home/HomePage 的 onShare、core/PaintViewModelProjects.shareProjectFiles，S home/GalleryPage、GalleryFolderActions | GallerySelectionActions。全选、滑选、移动、建立副本、移除。Ctrl 单击增减、Shift 连选，可组合追加。选择模式下支持鼠标、手指或笔滑选 | Android 分享选中的原文件。桌面用「复制文件」把原文件列表交给系统剪贴板。混选时复制与副本仅处理显式选中的作品，不展开画集；仅选画集时禁用这两项 | 选两项跨目录复制，核对文件管理器粘贴、混选过滤、过期文件和剪贴板不可用 |
| 新建与尺寸 | A ui/create/CreatePage，D DesktopHome.CreateProjectPage，S create/CanvasCreationPage | CanvasCreateHeader、CanvasCreationTabs、CanvasCreationBody、CanvasDimensionsCard、纸张预览、单位与 DPI、方向切换、存取预设及大图提醒。切换尺寸预设保留物理单位，显示值舍入不改变底层尺寸 | 桌面普通画布边长至多 8192，按 JVM 可用堆上限和系统内存计算面积与图层数，可存 64 个预设。窄窗下按钮可从自定义回预设，Esc 逐级关闭数字输入、预设弹窗或模板操作，再返回上一级 | 调整尺寸，依次用 Esc 关输入浮窗、回预设、退出。保存及删除预设弹窗分别取消 |
| 新建选项与图像 | A ui/create/CreatePage，D DesktopHome.createCanvas、finishCreating，S create/CanvasOptions | 颜料混合、动画开关、按图像初始化。导入只继承真实混色选项。桌面另有透明底。新建动画直接打开时间轴，绘画层从第一个关键帧开始 | Android 可选无限画布和协作建房。桌面支持 PNG、JPEG、静态 WebP 和桌面版导出的 TIFF，作为无原保存目标的新文档打开 | 透明与不透明动画各建一份，看底纸固定。从图像新建后确认保存不覆盖原图 |
| 模板 | A ui/create/TemplateComponents，S create/TemplateBrowser，D DesktopTemplates、DesktopTemplateStore | 搜索、分类、批量选择与编辑、导入、按模板创建，导入完成后用 RevoSnackbarHost 显示实际名称或失败提示。从画布保存模板成功后显示提示 | Android 走系统分享。桌面导出到所选目录，使用自身模板库和可读取格式 | DesktopTemplateStoreTest、DesktopSessionTest。保留搜索词导入不匹配的模板，核对提示和清空搜索后的名称。取消、失败及保存成功分别检查 |

## 三种布局、面板和工具

| 入口 | 组件及可操作范围 | Android 与桌面差异 | 回归依据及建议验证 |
|---|---|---|---|
| 切换布局 | A ui/painting/PaintingPage、S StudioWorkspace、StudioLayouts，沿用 W WorkspaceMode。切换贴边、悬浮、专业时保留原画布和专业布局树 | 桌面默认专业，另有状态栏。桌面的“悬浮”专业预设仍属专业布局，与自由悬浮模式分开 | StudioLayoutsSceneTest、DesktopPreferencesTest。锁定专业布局，再切两种模式，重启核对 |
| 贴边 | A ui/painting/TopBar、panels/ToolRail、S PaintingRails、PaintingPanelPlacement，工具和滑块按左右手互换，画笔、颜色、图层从所属栏弹出 | 在布局选项中开启面板固定与自由平移，可同时固定三个面板，未固定时点击画布先收起面板 | PaintingPopupSceneTest。左右手分别点面板内外，确认未固定时不误落笔 |
| 自由悬浮 | A ui/painting/FloatingLayoutConfigDialog、S PaintingFloatingLayout、StudioFloatingLayout，W WorkspacePreview。三栏可选边和对齐位置，同槽叠放，比例、间距和顶栏动作可编辑 | Android 可加入插件和更多快捷动作。桌面顶栏只接受 S PaintingToolbar 的 topBarButtons，重复或不支持的 ID 会过滤。面板固定与贴边共用 | StudioFloatingLayoutSceneTest、WorkspacePreviewTest。三栏挤在同槽，缩小窗口后打开颜色面板 |
| 专业工作区 | A ui/painting/workspace/StudioWorkspace、StudioDrag，S DockWorkspace、DockInteraction，W Workspace、WorkspaceGeometry、DockDrag。拖动、停靠、合并标签、浮窗缩放、锁定、恢复 | A ui/painting/workspace/StudioContent 还有插件窗。S StudioControls 的 studioPanels 未接插件窗，D DesktopPreferences.forDesktop 在导入时过滤。锁定时可临时打开隐藏的画笔等编辑器 | DockWorkspaceSceneTest、DockDragTest。按 Shift 浮出，拖动中 Esc 或失焦，核对原位置和单画布 |
| 快捷面板 | A ui/painting/PaintingQuickWindows、workspace/StudioContent，S StudioWorkspace、StudioQuickActions。快捷操作、画笔、颜色、OKLCH、图层、混色、参考和时间轴 | 桌面非专业模式的扩展窗共用同一弹层，专业模式可分组。参考面板共用多图相册和导航器，桌面只列出作品缓存及手动选入的图片。时间轴按帧图层工作 | StudioQuickPanelsSceneTest、StudioNavigatorSceneTest、DesktopReferenceAlbumTest、StudioTimelineSceneTest。缩到窄窗切换多个面板，检查焦点和关闭 |
| 全部工具与固定栏 | A ui/painting/panels/AllToolsPanel、ToolbarCustomizeDialog，S PaintingAllTools、PaintingToolbarCustomizer、StudioAllTools。分组、排序、显隐、重选画笔呼出笔刷库 | 两端提供混合涂抹，默认固定画笔、橡皮擦、涂抹、填充和套索。桌面按 StudioTool 和附加动作枚举，形状及两种渐变可独立选，文字支持快捷键 T，未列出插件工具 | StudioAllToolsSceneTest、PaintingToolsTest。移空固定栏后从更多恢复，拖动时取消再完成 |
| 测量 | A MeasurePanel、S PaintingMeasure 共享面板、28 dp 端点命中和反色线条。拖动创建，靠近端点可调整，面板可清除或设置线宽 | 屏幕旋转、镜像不改变文档读数。测量不参与保存与撤销 | StudioMeasureTest、StudioAllToolsSceneTest、DesktopSessionTest |
| 选区 → 选色与擦除 | A CanvasOverlay、PaintViewModelSelection，S StudioCanvas、StudioSelectionPanel，D DesktopSession。释放显示白环，空选区擦除提示 | 静态 REVP 读取两类 Android 变换暂存蒙版，仅把用户选区写入副本 | StudioCanvasTest、DesktopSessionTest、StoredSelectionArchiveTest、StoredSelectionFilesTest |
| 选区 → 全选和保存 | A `PaintViewModelShortcutActions`、`PaintViewModelSelection`、`ReverieCore::selectShape`。S `SelectionDrag` 以整数端点距离计算矩形和椭圆，D `DesktopSession` 复用图层选区与保存路径。矩形和椭圆拖动途中可切换组合方式。Ctrl+A 按图层透明度替换选区。「全选画布」「以图层创建选区」「保存当前选区」均可单独绑定 | 从图层创建会遵循选区面板的组合方式，Ctrl+A 始终替换。普通版不对调整图层提供按内容选择 | SelectionDragTest、StudioShortcutsTest、DesktopSessionTest、DesktopLayerPropertiesTest |
| 选区 → 边缘和多段套索 | A `PaintViewModelShortcutActions`、`PaintViewModelSelection`，S `StudioKeyboard`、`LassoDraft`，D `DesktopSelectionTools.cpp`。扩展与收缩每次 4 px，可连发。平滑沿用选区面板半径，未设置时取 4 px。羽化固定 8 px。套索可撤点、完成或取消 | 这七项默认不绑定。快捷键从当前蒙版累加，平滑执行先开后闭，单次操作可撤销。面板滑块按原始蒙版重算。桌面还可按 Enter 完成、Esc 取消。草稿期间收起文档撤回条。多边形浮点预览共用 PaintingLassoOverlay 的顶点与虚线 | StudioCanvasTest、SelectionOptionsTest、LassoDraftTest、DesktopSelectionCoverageTest、DesktopSessionTest、StudioKeySceneTest |
| 选区 → 撤销与反选 | A `ReverieCoreSelection.cpp`、`PaintViewModelShortcutActions`，D `DesktopRaster::commitSelection`、`DesktopRaster::invertSelection`。按操作先后撤销和重做，反选以 128 为界。无选区时快捷键反选整张画布 | 临时选区操作不更改作品修订号。保存选区到历史会改变工程，重新载入只改变当前选区。预览未确认不入栈 | DesktopSelectionCoverageTest、DesktopSelectionModesTest、DesktopStoredSelectionTest、LayerTransformTest、DesktopSessionTest |
| 选区 → 复制和剪切 | A `SelectionToolbar`、`PaintViewModelTransform`，S `PaintingSelectionToolbar`、`StudioCanvasTransform`，D `DesktopController`、`DesktopTransform`。四项均进入画布变换，当前层确认后清选区，新层单独记录建层和变换 | 透明度锁定时可复制到新层，剪切仍禁用。锁定的普通绘画层仅支持只读复制到新层，要求源层可见、父级可编辑。变换仅作用于新层 | `StudioLayerTreeTest`、`MultiLayerTransformTest`、`DesktopSessionTest`、`DesktopSelectionModesTest`。检查软选区、套索空洞、多层重叠、组内插层、空像素拒绝、取消与分步撤销 |
| 修饰键与按住拖动 | A ShortcutControls 与 S StudioShortcutEditor 共用 ShortcutDragOptions、ShortcutDragSource 和五种语言的文案。两端用 document-core 的 ShortcutDragState 处理六组按键、工具继承和笔画边界 | 桌面 F1 先暂存，应用后本机保存。R 默认绕视口中心旋转，Q 临时调用 StudioQuickColor。保留 Shift 加中键的独立桌面旋转。系统按键和触控笔仍需逐端实测 | SharedShortcutDragStateTest、StudioDragInputTest、StudioShortcutDragSceneTest、CanvasHoldRotationTest、DesktopPreferencesTest |
| 渐变浮条和手柄 | A ToolPanels、CanvasOverlaySections、CanvasTouchViewShapeGesture 和 S StudioGradientPanel、StudioCanvas 共用 PaintingGradientPanel、drawPaintingGradientHandles 和 GradientHandleGeometry。D DesktopSession 预览和确认 | 桌面有 Enter、Esc 和撤销入口，窄窗固定确认和取消。两端共用混合菜单和防断层开关。桌面预览直接合成到目标图层投影，Android 使用画布覆盖层 | StudioGradientPanelSceneTest、StudioGradientSceneTest、PaintingGradientHandlesTest |
| 主副色与动态渐变 | A QuickColorWindow、QuickOklchWindow 和 S StudioQuickColor、StudioOklch 共用 PaintingQuickColorSwap、PaintingOklchSwap。X 交换，D 恢复黑白，支持自定义按键。D DesktopPreferences 与 DesktopSettingsBackup 保存副色 | 动态渐变随当前配色更新至确认。可选 Krita 预设的渐变笔尖、纹理及试画区混色需要带引擎复测 | StudioColorSwapSceneTest、DesktopSettingsBackupTest |
| 快捷颜色窗口 | A QuickColorWindow 与 S StudioQuickColor 共用 PaintingQuickColorPage、PaintingColorTabs、PaintingColorFieldPicker、PaintingSwatchGrid 和模型色转换。色卡数据来自各自的色板库 | 桌面按 Q 随指针弹出，支持落笔自动收起。贴边和自由悬浮布局共用 RevoPanelTransition，常驻窗开关、折叠与横竖位置可重启恢复和备份。关闭跟随后优先沿用常驻位置，专业工作区居中。桌面限制整窗可见。两端都可交换独立主副色 | RailQuickColorSceneTest、QuickColorWindowSceneTest、QuickColorPlacementTest、StudioQuickColorPageTest、StudioQuickPanelsSceneTest、StudioPaletteSceneTest、StudioCanvasTest、DesktopSettingsBackupTest |
| 拖动调笔径 | A CanvasShortcutTouch 与 S StudioKeyboard 共用 document-core 的 shortcutBrushSize。三种布局共用 StudioCanvas 输入和 StudioToolPreview 的画布中心预览 | 默认 Ctrl+Alt，可按工具覆盖。Esc 可撤回本次调径。桌面笔径上限仍为 512 px | StudioSizeDragTest、StudioCanvasTest、StudioToolPreviewTest |
| 视图 → 旋转与导航器 | A ShortcutCatalog、ReferenceWindow，S StudioViewport、StudioNavigator，D DesktopController。区分 90° 整转、15° 微调和回正。框内拖视图，框外拖预览 | 保留桌面滚轮缩放与 4、6 微调。双指缩放和旋转只改变预览。参考图和导航器分别按作品恢复缩放、平移和旋转，允许旋转和显示视口框是全局偏好。专业布局保留停靠状态 | StudioShortcutRotationTest、DesktopShortcutBehaviorTest、StudioNavigatorSceneTest、DesktopReferenceStoreTest。重启核对两页视图。双指输入仍需实体触屏复核 |
| 笔刷 → 切换预设、旋转和固定不透明度 | A PaintViewModelShortcutActions、PaintViewModelExtendedShortcuts，S StudioBrushShortcuts、StudioShortcuts、StudioKeyboard，D DesktopSession。普通版循环内置笔刷与图章，有 KPP 库时按完整目录切换 | StudioBrushShortcutsTest、StudioShortcutSchemesTest、StudioBrushCursorRenderTest。验证改键、逐帧键冲突、按住连发、蒙版笔尖与图章角度、工具参数隔离、实窗绘制后重开 |
| 画布大小、图像大小与网格快捷键 | A PaintViewModelShortcutActions，S StudioShortcuts、StudioResize、StudioPixelGrid，D DesktopController。Android 的 `canvas_adjust` 保持像素大小并按锚点扩裁，`canvas_resize` 对图像重采样。读取旧桌面 ID，导出用 Android ID | StudioShortcutSchemesTest、DesktopSessionTest。验证两个对话框、锁定视图、网格显隐及未提交草稿 |
| 绘图辅助 → 对称、透视与显隐 | A PaintViewModelExtendedShortcuts 与 S PaintingGuideContent、StudioGuides 共用 DrawingGuideConfig.withMode。开关辅助线不改变辅助吸附，打开模式时返回空间参考线页 | DrawingGuideModeTest、StudioQuickShapeSettingsTest、DesktopSessionTest。核对原有灭点、3D 透视、隐藏参考线后的镜像笔画与一步撤销 |
| 快捷缩放与视图复位 | A CanvasTouchView、PaintViewModelShortcutActions，W ShortcutZoom，S StudioCanvas、StudioKeyboard、StudioViewport，D DesktopController。指针锚点、连按、离开和失焦回退、视图锁定在三种布局一致，导航器和工具栏按钮仍居中缩放 | A 普通画布 zoom_100 使用相对适配倍率，桌面 Ctrl+1 维持像素 1∶1。桌面适配即时完成 | StudioShortcutZoomTest、StudioViewCommandsTest、StudioCanvasTest、StudioNavigatorSceneTest，三种布局实窗复测见文末 |
| 工具参数与画布输入 | A ui/painting/panels/、canvas/，S StudioSelectionPanel、StudioSamplingPanels、StudioShapes、StudioCanvas、StudioKeys，D DesktopController、DesktopSession。选区、取色、桶填、圈涂、形状与笔刷均接实际操作 | 桌面 Esc 优先处理拖动、笔画、套索、弹层或全屏，再退回画笔。手势页可选无行为、弹出菜单或返回。桌面以 Esc 对应返回，未接系统返回手势。笔接管与多指操作依赖宿主提供可识别的输入 | PaintingPanelSceneTest、StudioKeySceneTest、DesktopSessionTest。工具属性改动后落笔，取消并核对撤销和原选区 |

## 一级设置

A `ui/home/SettingsPage` 与 S `home/HomeSettings` 共用 `SettingsShell`、搜索匹配和定位。D `DesktopHome.DesktopSettings` 注入统计、备份、运行环境和资源包，使 6 个常驻页和 4 个条件页均可达。首页设置与画布上方的设置共用此宿主。窄窗逐级返回，宽窗左右分栏。桌面自建搜索索引，不能由目录齐全推断搜索词也齐全。

| 子页 | 桌面操作及实际落点 | Android 差异或限制 | 相关测试 |
|---|---|---|---|
| 通用 | 语言、默认页、返回首页前询问保存、自动保存间隔和副本数、提示、恢复历史、渲染调度、撤销上限。D `DesktopController.guard`、`DesktopSession`、`DesktopStrokePreview`、`Main` | 关闭询问会先保存再返回首页。自动保存写恢复副本。S SettingsTimelapse 支持延时摄影开关、质量、长边上限、间隔和帧数上限，默认关闭 | SettingsLanguageSceneTest、DesktopSessionTest、DesktopStrokePreviewTest |
| 主题 | 明暗/跟随系统、对比度、风格、强调色、画布底色、壁纸导入/清除/透明度/模糊/缩放/蒙版、底栏毛玻璃、动画速度、三组动态背景及作品取色。S `SettingsAppearance`，D `DesktopAppearance`、`DesktopHomeShader` | 系统取色、节日特效未接。底栏和画廊顶部胶囊按 RevoUI 能力启用模糊，不支持时胶囊改用半透明底色，动态背景有慢帧监测，未移植移动端电量策略 | SettingsNavigationSceneTest、DesktopAppearanceTest、DesktopWallpaperTest、DesktopHomeShaderTest |
| 主题 → 开启波纹 | D `DesktopCanvasStage` 在画廊与工作区之间调用 RevoUI 0.1.3 `RevoWaveReveal`。画廊和画室传入卡片坐标，新建页从窗口高度 85% 处展开，快捷创建不播放进入波纹。返回先截取画布，再释放文档。画廊网格保留，隐藏时暂停背景动效及文件扫描。等待首帧时共用 Android 的 `WaveFront.gathering` 和粒子绘制，画廊聚光首次绘制满 600 ms 显示 `WaveLoadingHint`，重试重新计时 | A `DistortionWaveHost` 使用 AGSL，桌面由 RevoUI 的 SkSL 管线绘制。着色器不可用时库内降级。默认版用淡出衔接。延续蓄力时钟、按触点偏移扫屏和新建跳过最短蓄力仅在本地联调版可用。返回画廊时按作品路径读取当前网格的测量结果。卡片不可见时沿用原位置，原位置也越界时回落中心。关闭波纹时保留普通转场，关闭全部动效时直接切换 | DesktopCanvasWaveTest、DesktopGalleryScanTest、DesktopSessionTest、GallerySceneTest、HomeDashboardSceneTest |
| 界面与布局 | 贴边、网格、界面/字体/绘画缩放、圆角、透明度、滑块、图层行高、继承透明度、选区遮罩、状态栏、撤销提示与历史条、布局预设和快捷键。S `LayoutPreferences`、`StudioWorkspace` | 专业、贴边、悬浮分别保留。窗口短边不足 600 dp 时切换到悬浮需确认，取消保留原布局。悬浮配置仅该模式生效，其余模式搜索定位到选择项。左手选项限贴边。贴边和悬浮模式可固定与拖动绘画面板 | StudioFloatingLayoutSceneTest、StudioLayoutsSceneTest、DesktopLayoutsTest |
| 手写笔与按键 | 笔模式、单指平移、速度模拟及强度、仅对手指生效、全局曲线预设与自定义、压感平滑、七种光标样式。取色放大镜和偏移在画布颜色设置，试笔读取全局模拟开关。画布与试画区共用当前窗口压感源。真实笔尖轮廓不可用或超出预算时退回黑环 | Linux X11 读取 XI2 压力轴并跟踪设备变动，Windows 可切换自动、WinTab、Windows Ink，试笔区单独检测原始压感。未匹配到压感包时普通鼠标原始压力为 100%。实体数位笔和原生 Windows 待验。带留白的笔尖轮廓与落印边缘可能不齐。未接笔杆倾斜、笔尖校准、厂商及音量键、手写音效或预测 | SettingsPressureCurveSceneTest、SettingsTabletPressureSceneTest、SettingsCursorSceneTest、StudioBrushCursorRenderTest、DesktopTabletTest、StrokeSamplesTest。DesktopTabletWindowProbe 使用注入压感 |
| 隐私与高级 | 清除已载入的参考图，开发者选项显示系统/引擎、预览诊断并复制或保存、开关性能标尺。D `DesktopDiagnostics`、`DesktopPerformanceHud` | 不删除原图。标尺默认关，显示瓦片渲染帧率、耗时及 JVM 堆，不等于屏幕刷新率或原生内存。Android 遥测、缓存和调试实验另有边界 | SettingsStorageSceneTest、DesktopTileMeterTest、DesktopSessionTest |
| 作者档案 | 启用、创建/切换/管理预设、资料、联系方式、版权模板和清空。D `DesktopPreferences`、`DesktopSession`、`files/AuthorMetadata` | 工程、PNG 与 JPEG 按格式保留署名，JPEG 不写完整联系方式。便携设置备份排除作者联系方式 | SettingsAuthorSceneTest、AuthorMetadataTest |
| 创作统计 | 共用 `CreationStatisticsContent`。D `DesktopCreationStats` 汇总创作时长、笔画、热图、画幅、笔刷及导出，支持重置 | 无 Android 桌面小组件 | SettingsStatisticsSceneTest、DesktopCreationStatsTest |
| 同步与备份 | 本地选择目录、计划/立即备份、清除计划、导出、检查后选择恢复。WebDAV 连接/测试、选择分类、确认上传/恢复/双向交换。D `DesktopLocalBackups`、`DesktopSettingsBackup`、`DesktopSettingsSync` | 设置备份涵盖布局、快捷键与手写笔、色板三类。可在本机单独备份或提取作品原件。凭据限挂载会话，未提供全量作品云同步、自动云备份、仅 Wi-Fi 或信任自签名选项 | DesktopLocalBackupsTest、DesktopSettingsBackupTest、SettingsCloudSceneTest、WebDavSettingsTest |
| 插件管理 | 导入/替换确认、搜索、详情、授权、单个/批量启停、卸载、复制色板、应用渐变。S `SettingsPlugins`，D `DesktopPluginActions` | 限声明式资源包。无脚本、WASM、着色器运行环境、市场或插件快捷键注册 | DesktopResourcePacksTest、SettingsStorageSceneTest |
| 关于 | 版本、按平台手动检查 GitHub 正式版、项目链接、贡献者、赞助外链、离线更新日志、许可证、免责声明、诊断。S `SettingsAbout`、`SettingsLicenses` | 不自动安装更新。未接赞助榜。打开外链依赖系统浏览器 | SettingsAboutSceneTest、DesktopReleaseTest、DesktopReleaseFeedTest、SettingsStorageSceneTest |

## 绘画页及独立编辑器

Android 入口为 A `ui/painting/panels/SettingsPanel`、`SettingsTabPage`、`ShortcutSettingsPage` 和 `ui/painting/brush/BrushStudioPage`。桌面由 D `Main` 注入 `DesktopGear` 与笔刷工作台，S `StudioGear`、`StudioGearPages` 调用 `DesktopController.execute` 或引擎队列。

| 入口 | 桌面已接操作 | 剩余差异 | 相关测试 |
|---|---|---|---|
| 驻笔与编辑 | A ui/painting/canvas/QuickShapeEditor 和 panels/QuickShapeTopBar，S PaintingQuickShapeBar，D DesktopShapeReplay。共用顶部提示、变换操作、控制点、识别和插值算法 | 桌面由串行引擎队列重绘，原生暂存手绘，提交时补齐最后一帧。鼠标支持 Shift，实际多指输入仍取决于平台 | StudioQuickShapeTest、PaintingPanelSceneTest、DesktopSessionTest |
| 绘图辅助 | A ui/painting/panels/DrawingGuidePanel、canvas/CanvasGuidesOverlay 和 CanvasTouchViewAssist，S PaintingGuideContent、PaintingDrawingGuides、PaintingGuideHandles。共用侧边浮窗内容、网格、对称、普通透视、3D 和鱼眼几何 | 桌面按文档宽高保存灭点相对位置，画布外可保留。3D 仅显示。构图线入口在时间轴，桌面浮窗无 Android 背景模糊 | StudioGuideHandlesTest、DesktopGuidePreferencesTest、BufferedGuideStrokeTest、FisheyeStrokeTest |
| 齿轮 → 画布 | 信息、时长、笔数、图层数、JVM 堆，保存/另存、最近自动保存快照、导图为层、盖印、尺寸、滤镜。水平/垂直翻转轻点镜像视图，长按翻转整份作品并清除该轴视图镜像，锁定视图时仍可操作 | 内存详情能释放可重建缓存，包括画廊缩略图，另有清空历史确认。用量只计 JVM 堆 | StudioGearSceneTest、StudioViewportTest、DesktopSessionTest、DesktopTransparencyMaskTest |
| 齿轮 → 导出 | PNG、JPEG、无损 WebP、TIFF、满足图层条件时 PSD、KRA，保存模板。可独立成帧时进入动画预览并导出 GIF、PNG 序列 ZIP、MP4、动画 WebP。D `files/DocumentFiles`、`AnimationFiles` | ORA/REVP 走工程保存。延时摄影可回放和导出 MP4、GIF、PNG 序列。无系统相册分享和无限画布选区导出 | DesktopGearTest、StudioGearSceneTest、DesktopSessionTest |
| 齿轮 → 设置 | 笔模式、模拟压感与强度精确输入、全局笔画平滑与解除预设覆盖，颜料混合切换（D `DesktopSession` 更新文档元数据和引擎状态），进入视图、颜色与手势子页，跳转手写笔、主题、快捷键、插件、更多设置 | 高级设置可重播七步引导，键鼠提示与 Android 触摸手势分开 | StudioGearSceneTest、StudioOnboardingTest、HomeSettingsSceneTest |
| 新手功能引导 | A `PaintingPage`、`OnboardingSpotlight` 与 S `PaintingOnboardingSpotlight`、`PaintingOnboardingCards`。共用遮罩、弹簧动画、卡片避让、滑块编辑和五套文案。专业工作区在引导期间临时显示贴边工具栏，退出后还原 | D `DesktopPreferences` 分开保存首次布局选择和引导完成状态。旧配置已选布局但缺少引导记录时，默认不强制重播。方向键前后翻页，Enter 前进或完成，Esc 跳过 | PaintingOnboardingSpotlightTest、StudioOnboardingTest、DesktopPreferencesTest |
| 设置 → 视图与显示 | S `StudioGearView` 使用共用返回栏和开关，直达全局布局，切换快捷滑块的不透明度与流量，修改滑块样式、图层标题、撤销提示和滑动撤销条。S `StudioCanvas` 读取放大插值和像素网格，沿用 Android `CanvasDecorGeometry` 的缩小采样及旋转裁剪。放大插值默认关，像素网格默认开，4 倍起渐显至 8 倍，与背景格独立 | 不修改作品或导出像素。已接旋转开关与吸附，贴边和自由悬浮可直接设置面板固定，与布局设置同步。S PaintingLayerFlash 共用切层提示，桌面预览长边上限 512，Android 为 2048。运笔靠近固定面板会淡至半透明，专业停靠布局保持原样。默认笔径上限取画布长边的一半并受桌面 512 px 限制，和视图缩放无关。自定义笔尖的独立笔径、纸纹和双重画笔参数见下表 | StudioGearSceneTest、StudioCanvasTest、CanvasDecorGeometryTest、DesktopSettingsBackupTest |
| 设置 → 颜色设置 | S `PaintingLongPressEyedropper` 控制长按取色与五档灵敏度，`PaintingLoupeSettings` 设置取色镜、偏移。色轮内圈与色方共用 `PaintingColorFieldPicker`，按下时保存原色，双半圆同时显示原色和实时色，外圈不触发。默认开启，开关随本地偏好和设置备份保存 | 鼠标和单指可长按取色。主画布始终检查手写笔长按开关，参考图与导航器仅在笔模式下检查。没有匹配压感包时无法区分笔与鼠标。桌面显示五档实际延迟，Android 标签与实际延迟不同 | StudioGearSceneTest、StudioLongPressSettingsSceneTest、StudioNavigatorSceneTest、StudioColorComparisonSceneTest、ColorCompareBubbleGeometryTest、DesktopAppearanceTest |
| 设置 → 手势 | 滚轮/触控板缩放灵敏度 25–200%，画布与导航器均响应小数滚动和多格合并事件，默认单格 1.2 倍。中键平移，Shift + 中键横拖绕按下点旋转。与视图页共用旋转开关和 0–30° 直角吸附，默认 1°，复用 Android `RotationSnapGesture`。共用 11 行手势和动作选择器，保存 9 项多指映射。可设笔模式单指平移、返回键行为及恢复默认值 | Linux XInput 2.2 直接触屏和 Windows WM_POINTER 接入多指输入，设备或场景入口不可用时沿用 AWT。触控板依赖系统滚动量。未接系统返回手势，桌面使用 Esc。按钮微调旋转为 15° | StudioGearSceneTest、StudioMultiTapSceneTest、StudioPenOnlySceneTest、RotationSnapGestureTest、DesktopTouchWindowProbe。实窗多指使用注入触点，仍需验证实体设备、焦点切换和鼠标重复输入 |
| 工具 → 多层液化 | A PaintViewModelTools、ReverieCoreMiscTools，S StudioLayerTree，D DesktopSession、DesktopLiquify | 活动层与多选层按分支展开。灰度蒙版和画层共用位移场，逐层保护透明度，取消和撤销作用于整笔 | StudioLiquifyTargetsTest、DesktopMultiLiquifyTest、DesktopSessionTest |
| 工具栏快捷滑块 | S `StudioSliders` 与 Android 的 `PaintQuickSlider` 共用 RevoQuickSlider 和 `PaintingQuickSliderTooltip`。常规布局按所选模式显示 O 或 F，三列并排显示 S、O、F。填充和渐变保留工具自己的不透明度 | 点按打开共用微调面板，拖动连续调整。桌面液化、形状等工具保留专属参数 | StudioFlowSliderTest、StudioGearSceneTest、StudioShortcutsTest、DesktopPreferencesTest |
| 轨道 → 微调 | S `PaintingSliderFineTunePopup`、`PaintingQuickSliderValue`、`StudioQuickSlider`。按大小分段步进，流量和不透明度每次增减一个百分点，数值框支持键盘。全局和笔刷独立九槽均支持点按调用、长按清空、空槽存入和存入当前 | 桌面普通笔尖、导入印章和非笔刷工具使用全局槽位。已加载的笔刷库预设可切换独立槽位，首次修改前继承全局。Android 独有背景模糊 | StudioSliderInteractionTest、PaintingQuickSliderValueTest、StudioQuickSliderTest、StudioSliderSlotsTest、DesktopBrushCatalogTest、DesktopBrushExchangeTest |
| 笔刷工作台 | S `StudioBrushEditor.editorTabs` 常驻通用、笔尖、笔画。预设增加动态、预设页，颜色、纹理、遮罩依引擎能力显示。通用页可独立调节笔径、不透明度和流量。原生栅格模式另接纹理和遮罩。D `DesktopSession`、`DesktopRasterSurface` | Android 列出八个标签。桌面按已有字段开放编辑，动态曲线的方向是运笔方向，不代表笔杆倾斜 | StudioPresetEditsTest、DesktopBrushFlowTest、PresetDynamicsTest、DesktopBrushSurfaceTest、KritaBrushStrokeTest |
| 笔刷管理与试画 | 有预设库时可新建、复制、导入、导出单项/组、改缩略图、重置、回退。工作台两个复制入口均直接激活同组副本，重名自动编号，保留当前参数页和素材。D `DesktopBrushActions` 和 `DesktopScratchpad` 接试色、背景、展开/收起、撤销、清除、生成缩略图，试画独立于作品 | 重命名和删除限可编辑副本。无预设库时不显示库操作，支持的外部包和可调传感器有限 | StudioBrushLibraryTest、StudioBrushDuplicateTest、DesktopBrushExchangeTest、PaintingScratchpadSceneTest、DesktopSessionTest |
| 快捷键 | 布局页、齿轮、默认 F1 均到 `ShortcutsDialog`。搜索/按键反查、筛选、双键位录制/清除、冲突转移、预设、文本方案导入导出、重置、应用或取消、临时工具阈值与连发。增加与减少流量均默认未绑定，每次变动 10 个百分点。S `StudioShortcuts`、`StudioKeyboard`、`StudioKeys` | 录制与分发采用相同 Ctrl/Shift 支持表，Alt/Meta 不可绑定。空格、取色、拖动、滚轮是说明行。编辑框、绘画和弹窗限制分发，未接插件命令 | StudioKeySceneTest、StudioShortcutSchemesTest、DesktopShortcutBehaviorTest |

## 打开、保存、恢复与导出

| 场景 | Android 行为 | 桌面实际路径与差异 | 回归入口与建议验证 |
|---|---|---|---|
| 打开作品、从图像新建 | A core/PaintViewModelProjects.loadProject 识别 REVP、KRA、PSD 等，参考图随本地路径绑定 | S PaintingToolbar、D DesktopController.open、DesktopSession.open、files/DocumentFiles.load。支持 ORA、REVP、PNG、JPEG、BMP、单帧 GIF、静态 WebP、桌面版导出的 TIFF、分层 PSD（绘画层、隔离组、受限的穿透组、普通像素蒙版）和静态 KRA（绘画层、无偏移的克隆层、单透明度蒙版、多个局部选区、隔离组和穿透组），先解码再安装。REVP 导入支持灰阶加透明度、彩色和半透明蒙版，转换后只可另存副本。只有可安全写回的工程获得保存目标。图像或模板新建独立文稿 | files/DocumentFilesTest、KraImportTest、DesktopSessionTest。打开损坏文件后核对原文稿，打开图片保存时检查原文件未变 |
| 画布导入图像 | A core/ImageImportHelper 解码，PaintViewModelLayers 放置图层 | S StudioGear、ImportLayerDialog 与 D DesktopSession.importLayer。导入框与两端实际放置共用 document-core 的 imageLayerPlacement。PNG、JPEG、BMP、单帧 GIF、静态 WebP 及桌面导出的 TIFF 可按画布适配或裁切，保留当前文稿目标 | ImageLayerPlacementTest、DesktopSessionTest.importLayerFitsOrClipsWithoutChangingTheSaveTarget，核对适配与裁切的结果、撤销和保存 |
| 保存、另存为 | A core/PaintViewModelProjects.saveProject 写 REVP，检查空间并记录失败阶段 | D DesktopController.save、DesktopSession.save、files/ProjectArchive。静态 REVP 可写隔离组、穿透组及其中的绘画、滤镜、填充和克隆层。桌面版保留克隆来源，Android v1 按独立像素层读入。普通绘画层、纯色和已绘制填充层、图层组可各带一个直属透明度蒙版，写出时要求不透明灰阶。Android v1 无法推断原扩边底色时使用成对的桌面扩展字段，并提示兼容限制。REVP 可保留局部选区的图层归属，Android v1 将它们读作全局选区。图层清单和内嵌图案分别计量。编码时发现不可保真的蒙版或超限的内嵌图案，可从提示直接另存 ORA。取消保留当前文档，另存成功后继续待处理的关闭或打开操作。Android 原档只读，桌面自产工程通过校验后可原位保存。导入源、恢复源及模板源受保护 | DesktopSaveOraTest、files/DocumentFilesTest、files/AuthorMetadataTest、files/RevpMaskImportTest、files/RevpMaskExportTest。核对另存、覆盖、外部修改和失败后原件字节。Android 真机交叉重开待验 |
| 未保存就返回或退出 | A ui/painting/PaintingPage、core/PaintViewModelProjects 在离开时处理保存或放弃 | D DesktopController.guard、Main 的 SavePrompt。等待工作线程收尾，改动后提示，关闭返回提示时先保存再回主页，保存失败留在画布 | DesktopSessionTest。抬笔即退出、取消另存、模拟无权限、确认失败后仍可另存 |
| 自动保存与恢复 | A core/PaintViewModelAutoSaveTimer 按间隔、笔画量和空闲时长触发，AutoSaveHistoryManager 管历史，ui/dialog 下有崩溃恢复与最近快照，可还原原作或副本 | 共享 AutoSaveTiming 决定定时和提前保存。D DesktopAutoSave 每秒检查有修改的画布，DesktopSession 避开绘画与快速形状编辑，files/RecoveryStore 按会话持锁写 ORA，RecoveryDialog 展示历史。启动时提示最近的非空遗留草稿。画廊历史可恢复为独立文稿或确认删除。当前画布的快照按生成次序倒排，可另存为新 ORA 或动画 REVP 加入画廊并打开。暂不支持覆盖原作或查看其他活跃会话的历史 | AutoSaveTimingTest、DesktopAutoSaveTest、StudioAutoSaveTest、files/RecoveryStoreTest、DesktopSessionTest。双会话隔离、旧副本被替换、恢复另存失败后核对副本仍在 |
| 静态导出 | A ui/painting/ExportTabPage、core/PaintViewModelProjects.exportDocument 支持图片、工程、KRA 和系统图库。无限画布有区域导出 | S StudioGear、D files/DocumentFiles.export、PsdExport。文件选择器输出 PNG、JPEG、WebP、TIFF 及限定 PSD、KRA，导出不更新文稿目标或清除未保存标记。PSD 和 KRA 拒绝非空目标和不支持的结构。PSD 可保留隔离组、受限的穿透组、绘画层或隔离组上的单个普通像素蒙版及七种色标。KRA 可保留隔离组的透明度蒙版、局部选区和克隆层的来源关联，有全局选区时仍禁用。WebP 支持静态 VP8、VP8L 和 VP8X，TIFF 读回仅支持共用写入器的单页未压缩 RGBA8 布局 | files/FlatExportTest、PsdExportTest、PsdTreeImportTest、KraExportTest、ImageDpiTest。核对透明、白底、DPI、作者和导出后退出提示 |
| 图层翻帧和预览 | A PaintViewModelShortcutActions、PaintViewModelExtendedShortcuts 与 PaintViewModelAnimationPlayback，按时间定位关键帧 | S StudioFlipbook、StudioFrameDisplay、StudioTimeline，D DesktopSession。共用播放模式顺序，按可见图层定位，预览独立于当前画层。多轨工程可编辑关键帧、撤销并保存 REVP，编辑摄影机关键帧，按真实曝光和取景导出动画 | StudioFlipbookTest、StudioPlaybackKeysTest、DesktopSessionTest。检查固定背景、隐藏层、暂停定位、单次播放、关闭预览后继续绘画 |
| 动画素材和前后景 | A PaintViewModelAnimationMedia、AnimationLayerOps。S StudioTimelineMedia、StudioTimelineEditor。D files/TimelineMedia、files/TimelineVideoWorker | 按当前格导入静态序列、GIF、动画 WebP 与单视频流 H.264 MP4。独立解码、整体撤销，前后景标记跟随图层 | DesktopTimelineMediaTest、DesktopTimelineVideoTest。对比独立解码、导入失败、帧时序和重开 |
| 矢量图层 | A CanvasTouchViewVector、VectorInkPanel 和 ReverieCoreVector。S StudioVectorInk，D DesktopVectorStroke、DesktopInkEdits，document-core 的 ink | 画线、擦除、擦到交点、连线和线宽调整，选区拆分与整页旋转，REVP 原生笔迹和 ORA 扩展。对称画线和 Krita 原生预设尚未接入 | DesktopVectorStrokeTest、DesktopVectorSessionTest、DesktopInkEditsTest、DesktopVectorPageTest、VectorInkArchiveTest |
| 漫画分格 | A PaintViewModelPanels。document-core 的 PanelModels 和 PanelMetadata。S StudioPanelDialog | 网格、任意直线拆分、角点、圆角与裁剪，分格组内独立绘画，原稿、边框、蒙版与元数据一起撤销，REVP 和 ORA 互开 | DesktopPanelsTest、DesktopPanelGeometryTest、PanelModelsTest、StudioPanelDraftTest |
| 分镜和轨道删除 | A PaintViewModelStoryboard、PaintViewModelLayers。document-core 的 SrtStoryboard 和 RasterStoryboard。S StudioStoryboardControls、StudioTrackDeletion | 导入 SRT/TXT、编辑和拆分字幕、隔离镜头绘画、移除当前曝光或确认删除整轨、REVP 往返、两种 A4 PDF | DesktopTimelineStoryboardTest、DesktopTimelineCelsTest、DesktopTimelineStoryboardPdfTest、StudioStoryboardSceneTest、StudioTrackDeletionSceneTest |
| 延时摄影 | A PaintViewModelTimelapse、TimelapseStorage、TimelapseExport。D DesktopTimelapseRecorder、DesktopTimelapseStore、DesktopTimelapseViewer。S StudioTimelapseDialog、SettingsTimelapse | 本机保存按作品版本关联的画面，回放、抽帧、清空、区间与水印导出。未实现跨设备笔触事件回放 | DesktopTimelapseStoreTest、DesktopTimelapseExportTest、StudioTimelapseSceneTest。另存、重启、查首尾帧并独立解码 |
| 视图与对位 | S StudioTimelineViews、StudioTimelineXSheet、StudioTimelineFlipbookBar、StudioShiftTrace | 多轨、翻书和摄影表共用播放头，前后参考帧独立对位 | 检查轨道切换、缩略图、分组及拖动参考画面后原画不变 |
| 轨道分组 | S StudioTimelineGroups、StudioTimelineXSheet | 多轨与摄影表按稳定的图层组 ID 折叠或展开，折叠与画布面板的图层树互相独立 | StudioTimelineGroupsSceneTest。核对重名、嵌套、文档替换、播放和帧转图层 |
| 动画工程保存与恢复 | D AnimationAssets、RevpAnimationProject | 在创建动画前检查隐藏层的蒙版与生成器图案，动画编辑副本按桌面 PNG 编码复核图案容量 | AnimationTransferTest。核对只有运动轨的工程重开、覆盖、导出和恢复，超出编辑上限的源工程仍可预览 |
| 图层运动 | S StudioMotionEditor、StudioMotionCurve，D DesktopMotionProjection，document-core 的 AnimationMotionModel | 图层与组按变换键合成，支持锚点、内置与自定义曲线、撤销和 REVP 往返 | 检查子层与组叠加、播放、保存和删除键后原稿不变 |
| 动画音轨 | S StudioTimelineAudio，D TimelineAudioMix、DesktopAudioPlayer，document-core 的 RevpAudio | 导入、波形、定位、裁切、音量、静音、混音与工程保存 | 检查无输出设备、跨端重开、往返静音及 WAV 和 MOV 的音频一致性 |
| 动画导出 | A core/PaintViewModelAnimationExport，S StudioAnimationExport，D DesktopController.exportFrames、files/AnimationFiles | 按范围和缩放输出 GIF、PNG ZIP、无声 H.264 MP4、动画 WebP，有音轨时还可导出 MOV 或 WAV | 检查顺序、帧时长、底色与透明、抖动、带声选区及写入失败时保留原文件 |
| 本地备份 | A core/backup/LocalBackupEngine 与画布快照分开 | D DesktopLocalBackups 与 DesktopSettingsBackup 备份偏好、色板和快捷键。D DesktopArtworkBackup、J ArtworkArchive 另行打包已保存的 REVP，可从含作品和自动保存副本的 v1 备份提取原件至新目录 | ArtworkArchiveTest、ArtworkBackupTest、SettingsArtworkBackupSceneTest。核对同名、损坏、取消和目标冲突 |

### 写入时的文件保护

D DesktopController 在文件选择器返回时记录目标是否存在、目录项标识、大小和修改时间。D files/DocumentFiles 在编码前核验该版本，在同目录写临时文件并刷盘，再次核对后原子替换。D files/RecoveryStore 只覆盖本会话已发布且版本匹配的单份快照。版本检查不读取文件内容，也不锁定外部程序，无法识别所有元数据相同的改写。

已验证的回归包括选择后同名文件出现、覆盖确认期间换入另一份有效工程、编码中目标改变、单份恢复文件被换掉，以及由多份历史缩减到一份时目标已被占用。对应 DesktopSessionTest、files/DocumentFilesTest、ExportDestinationTest 和 RecoveryStoreTest。这些路径通过 Kotlin 与原生引擎测试核对。

## 纹理、蒙版笔尖和图层

| 入口 | 普通桌面版与 Android 共用的部分 | 验证与边界 |
|---|---|---|
| 主页拖入 ABR、笔尖外形 → 自定义笔尖 → 导入 ABR 画笔 | A AbrParser 和 D DesktopAbrImport 复用 document-core 的 ABR 样本、描述符、图案与双笔尖映射。D DesktopStampStore 和 S StudioStamps 按笔尖保存初始笔径、散布、压力、颜色动态、纹理和副笔尖。S StudioBrushPackPicker 支持工作台多选与首页超额选择。可选 Krita 版保存副本默认值及调整 | AbrPresetReaderTest、DesktopAbrCatalogTest、DesktopAbrSurfaceTest、DesktopStampPressureTest、StudioBrushPackPickerSceneTest。倾斜、涂抹和混合器仍有差异 |
| 自定义笔尖 → 交换笔刷包 | S StudioStampBatch 支持按 ID 选择当前、部分或全部，批量删除需二次确认。D DesktopStampStore 检查多窗口冲突并在写入后更新界面。D DesktopBundleCatalog 按包和原序号定位，按需读取。D DesktopStampKpp 和 Android 共用 PNG 文本与 KPP 参数处理。自动关联主副笔尖和纹理 | DesktopStampAutosaveTest、DesktopStampBundleTest、DesktopStampKppTest、PngTextLimitsTest、StudioStampBundleSceneTest。普通版只接收带桌面笔尖记录的 `.revquill`，Android 可读包内像素 KPP |
| 笔刷工作台 → 素材导入和筛选 | A PaintViewModelBrushIO、ImageImportHelper、BrushStudioTabs、BrushStudioTips，S PaintingPatternGrid，D BrushImage、WebpReader、DesktopBrushAssets、TipFiles。素材导入后保留分类，支持 16 位 PNG 和 JPEG，按方向信息校正。自定义笔尖、双重画笔副笔尖及纹理支持多选导入，共用静态 WebP、静态 GIF 和未压缩 BMP 读取逻辑，拒绝动画或损坏输入并保留原素材。两种笔尖共用灰阶 SVG 和 ABR 采样笔尖解码。纹理与副笔尖同名时按内容区分。纹理与笔尖分别复用已解码的预览 | BrushAssetPreviewsTest、BrushTextureSceneTest、BrushWebpTest、DesktopBrushBatchTest、AbrTipFilesTest、DesktopBrushGifTest、DesktopBrushAssetLabelsTest、DesktopBrushBitmapTest、DesktopHighDepthBrushPngTest、DesktopBrushAssetsTest、TipFilesTest、PaintingPanelSceneTest.textureAndBothTipPickersKeepTheirCategoryWhenImportChangesTheSelection |
| 笔刷工作台 → 纹理 | S PaintingBrushSurface、StudioRasterSurface，D DesktopPatterns、DesktopRasterSurface。用同一批纹理资源，另可导入 PNG、JPEG、BMP、静态 WebP、静态 GIF、PAT。支持 16 种纹理混合模式、软纹理、「深度随压感变化」及最小深度。设置与画布、试画板相连 | DesktopTextureBlendTest、DesktopTextureColorTest、DesktopTexturePressureTest、DesktopBrushSurfaceTest、DesktopPatternsTest、DesktopRasterSurfaceTest。导入条纹后放大试画，退出重进核对缩略图和实际纹理。PaintingPanelSceneTest 覆盖纹理和副笔尖选择器的成功、重复、失败与取消反馈 |
| 笔刷工作台 → 自定义主笔尖散布 | A BrushStudioTabs，S StudioStamps、PaintingBrushScatter，D DesktopStamp、DesktopStampStore、DesktopScratchpad | 强度与轴向逐笔尖保存，画布、试画板、撤回和重置分开验证。副笔尖独立设置 | StudioStampsTest、StudioStampSceneTest、DesktopMaskScatterTest、DesktopStampStoreTest |
| 笔刷工作台 → 遮罩 | S PaintingMaskTips、D DesktopMaskTips。可给双重画笔更换副笔尖，支持导入 PNG、JPEG、BMP、静态 WebP、静态 GIF、受限静态灰度 SVG、静态 GBR、ABR 采样笔尖和一维 GIH。用 PaintingMaskParameters 调整自动笔尖硬度、散布强度、轴向以及水平和垂直随机翻转。图片笔尖保留原蒙版并禁用柔和度。普通版含 118 个内置纹理、153 个静态和 101 个动态副笔尖 | DesktopSvgTipTest、DesktopGbrMaskTipTest、DesktopRasterSurfaceTest、DesktopMaskScatterTest。分别选用中空圆和角形，在试画板撤销、换回圆环、落笔到作品后重开。DesktopGihMaskTipTest 和 DesktopMaskPipeTest 覆盖动态副笔尖。SVG 不支持彩色、变换、描边、外部引用或脚本。KPP 预设仍取决于 Krita 版 |
| 变换 → 多选图层与嵌套组 | A PaintingPage、PaintViewModel.editTargetLayers、ReverieCore::contentBounds，S StudioLayerTree、TransformFrame、StudioTransformDialog，D DesktopTransform。当前层与滑选行合并去重，按非透明像素的联合范围和选区求交，共用中心缩放、旋转、平移和镜像。确认只生成一步历史 | StudioLayerTreeTest、StudioTransformTest、MultiLayerTransformTest、DesktopSessionTest、StudioCanvasTransformSceneTest。桌面和 Android 共用浮条按钮、拖动、手柄和缩放算法。模式菜单支持标准、自由、透视、扭曲和操控变形，前两种可数值输入。StudioPerspectiveTest、DesktopPerspectiveTest 验证角点与投影。StudioMeshTest、DesktopMeshTransformTest、StudioPuppetTest、DesktopPuppetTransformTest 覆盖两类网格、图钉和撤销 |
| 快捷键 → 滤镜 | A ShortcutCatalog、PaintViewModelShortcutActions、PaintingPage，S StudioShortcuts、StudioCanvasFilter、PaintingFilterLibrary，D DesktopSession。6 个分类、36 个单项、最近滤镜重调与重复应用、按住对比和重置可分别绑定。颜料层支持多选和递归展开组，按选区应用，整批可一次撤销。单选未锁定的滤镜层或展开组后唯一可调目标为滤镜层时，即使该层隐藏也可编辑参数，保留原焦点 | 混合多选只改可编辑的像素，不改调整节点。像素操作跳过隐藏和锁定分支。StudioLayerTreeTest、DesktopAdjustmentLayerTest、StudioFilterShortcutsTest、StudioFilterGestureSceneTest、DesktopSessionTest |
| 图层 → 落笔提示 | A CanvasTouchViewToolGesture、PaintingPage，S StudioLayerTree、StudioHistory、PaintingActionToast，D DesktopSession。落笔时提示组、滤镜层、锁定或隐藏，提示自行消失，不阻塞下一笔 | 桌面附加蒙版与宿主共用行，禁用蒙版提示隐藏，锁定蒙版提示锁定。透明度锁下尝试擦除提示 Alpha 锁定。StudioLayerTreeTest、DesktopSessionTest |
| 图层 → 描边图层 | A LayerListView、ReverieCoreLayerIO，S StudioLayerStroke 与 PaintingLayerMenu，D DesktopStrokePreview、DesktopLayerStroke。支持绘制、调节颜色和粗细、位置、不透明度及显式栅格化。REVP 和 ORA 保存可编辑参数。 | StudioLayerStrokeSceneTest、DesktopStrokeLayerSessionTest、LayerStrokeArchiveTest。带动画键的图层不能直接栅格化描边。多选时优先显示批量命令。 |
| 图层 → 添加或调整滤镜 | A FilterAdjustHUD、PaintingPage、CanvasTouchViewTouchDispatch，S PaintingLayerFilter、StudioCanvasFilter、StudioFilterEditor、StudioFilterGesture，D DesktopController。36 种内置滤镜共享参数，添加图层和调整参数分两次提交。原画布可按住对比、横拖调参、改变视口和取消预览，保留选区轮廓、选区外斜纹、像素网格及辅助线。颜料层按羽化遮罩混合，调整层保留原合成范围，随 ORA 重开可继续修改参数 | StudioCanvasFilterSceneTest、StudioFilterGestureSceneTest、DesktopPixelFilterTest、DesktopSpatialFiltersTest。额外用 Android C++ 内核在 Linux 对照新增的 18 个滤镜。测试适配了 Qt 类型和通道顺序，未覆盖 Android 的显示链路 |
| 图层 → 切换图层、排序和编组快捷键 | A PaintViewModelShortcutActions，S StudioLayerTree、StudioLayers、StudioKeyboard，D DesktopSession。上下切换走文档索引，排序按同级分支。支持多选编组、移出组、合并组 | StudioLayerTreeTest、StudioModifiersTest、DesktopSessionTest。检查组与子层顺序、锁定、蒙版焦点、保留选区及合并后撤销。快捷键创建空组与快捷窗口相同，忽略图层面板的折叠状态 |
| 图层 → 图层复合 | A LayerCompsDialog、PaintViewModelLayerComps、ReverieCoreLayerComps，S LayerComps、PaintingLayerMenu、StudioLayerComps，D DesktopLayerComps、DesktopProjectStats、LayerCompsArchive。共享捕获与新增图层逻辑，支持缩略图、替换、重命名、删除、单步应用、模板与恢复 | StudioLayerCompPreview、LayerCompExport 支持翻页、单张 PNG 和编号 ZIP 导出。可独立切换透明度蒙版，局部选区仍有限制。DesktopMaskCompTest、LayerCompMaskMigrationTest、LayerCompsArchiveTest、DesktopLayerCompTest、DesktopSessionTest、StudioLayerCompsSceneTest |
| 图层 → 局部选区蒙版 | A LayerListView、ReverieCoreLayerOps，S PaintingLayerMenu、StudioSavedSelections、PaintingSavedSelectionsPopup，D DesktopStoredSelection、DesktopSavedSelections。图层菜单或快捷键保存选区，按当前宿主筛选、载入、覆盖、改名和删除 | 复用选区历史显示，REVP 用物理行号关联图层，ORA 和恢复副本用图层源路径或组上记录的附属选区路径。KRA 可读写绘画层、隔离组和穿透组下的像素 selectionmask。Android REVP 中相应的独立节点可导入，桌面另存后按选区历史和图层编号保存。RevpMaskArchiveTest、DesktopStoredSelectionTest、StoredSelectionFilesTest、StoredSelectionArchiveTest、DesktopSessionTest |
| 图层 → 显隐、锁定、独显、盖印与透明度蒙版快捷键 | A PaintViewModelShortcutActions，S StudioLayerTree、StudioShortcuts，D DesktopSession、DesktopLayerActions。默认 Ctrl+H 切换图层或当前蒙版。可绑定锁定、锁定透明度、独显、盖印及蒙版的添加、反相、删除 | StudioShortcutsTest、StudioLayerTreeTest、DesktopSessionTest、DesktopSoloProjectionTest、StudioLayerSoloSceneTest。独显按稳定 ID 保留目标、祖先和子树，可检查原像素或灰度蒙版。核对旧方案改键、已锁定或排队切换的目标、撤销后蒙版和选区、盖印后保存重开。局部选区见上行 |
| 图层 → 蒙版锁定和命名 | A LayerListView、LayerRow、LayerDetailPanel，S StudioLayers、PaintingMaskOperations，D DesktopEdits、OpenRaster。双击行名修改宿主，详情和菜单可修改选中蒙版。普通绘画层、纯色和已绘制填充层、独立图案生成器均可添加蒙版。选中蒙版时只对蒙版落笔，禁用宿主换色与换图案 | 桌面运行时蒙版附在宿主上。ORA 和恢复副本用扩展字段保留正在编辑的蒙版，静态 REVP 按 Android 子节点读写，限制见保存一栏。RevpMaskImportTest、StudioPatternLayerSceneTest、RevpMaskArchiveTest、StudioLayerMaskSceneTest、DesktopMaskAttributesTest、DesktopSessionTest、ProjectArchiveCodecTest |
| 图层 → 背景设置 | A LayerDetailPanel、ReverieCoreLayers，S StudioLayerColor、PaintingLayerBackgroundColor，D DesktopRaster。按背景标记识别，保留改色，禁用改名、混合与不透明度编辑 | 混合像素背景无法安全改色时不显示色块。DesktopLayerPropertiesTest、PaintingPanelSceneTest.backgroundPickerUsesTheProtectedPaperColorAndConfirmsOnceFromTheQuickPanel |
| 图层 → 多选下的蒙版菜单 | A LayerRow、S StudioLayerSwipe、PaintingLayerDrawer。左滑时优先识别当前行选中的蒙版。未选中蒙版时仍按宿主行处理 | 桌面蒙版与宿主共用一行，名称和锁定状态分别保存。PaintingPanelSceneTest.multiSelectionKeepsMaskDrawerActionsSeparateFromDeletingTheSelectedLayers |
| 图层 → 不透明度 | A LayerRow、LayerDetailPanel、PaintViewModelLayers，S LayerOpacityChip、StudioLayerOpacity、PaintingLayerOpacity，D DesktopOpacityPreview、DesktopTiles、DesktopRaster。行内横拖每 40 ms 最多预览一次，滤镜行只更新数字。详情滑杆每 50 ms 最多预览一次。背景层不允许拖动。选中蒙版后单独调整其不透明度，不改宿主数值或蒙版灰度 | 点按弹出滑杆，Esc 取消。保留原始 8 位数值。蒙版节点不透明度不额外乘入宿主，仍待 Android 真机和 Krita 后端核对。StudioLayerOpacityTest、StudioLayerOpacitySceneTest、DesktopSessionTest、DesktopOpacityProjectionTest |
| 滤镜图层 → 渐变映射 → 我的色卡 | A LayerGradientEditor 和 S StudioFilterEditor、StudioToneDialog 共用 PaintingGradientSwatches。D DesktopGradientMapStore 与 Android 使用相同的 GradientMapSwatchCodec。保存、导入、导出、点选与删除独立于填充渐变 | StudioGradientSwatchSceneTest、GradientMapSwatchCodecTest、DesktopGradientMapStoreTest、DesktopSessionTest、GradientFilesTest。桌面严格校验 GGR，不覆盖损坏的色卡库 |
| 图层 → 栅格化滤镜图层 | S StudioLayers、D DesktopSession、DesktopLayerTree。菜单与详情复用 RevoConfirmDialog，快捷键直接执行。根据组和剪切范围逐层写入，一步撤销。保留颜料层的蒙版和选区，填充层保留实际写回的像素与换色能力 | StudioRasterizeSceneTest、DesktopRasterizeAdjustmentTest、DesktopSessionTest。检查确认期间图层树变化、待执行命令、嵌套组、剪切链、映射、空图层和透明度。高斯模糊的实窗、文件及主分支算法对照见文末 |
| 图层 → 混合 | 共用 document-core 的 LayerBlend 标识，普通版支持 27 种。D 中的原生合成器对接 ORA 的合成运算 | DesktopLayerBlendTest。对照 Krita RGB8 头文件计算新增的 18 种混合。PSD 只导出有等价模式的组合，不能据此推断各应用的 PSD 渲染一致 |

## 本次窗口实测范围

2026-12-28，应用代码对应 `e9e9d491`。下列操作在 Linux Xvfb 上运行普通桌面程序，输入来自鼠标、键盘和文件选择器。通过截图、独立解码的文件与系统剪贴板读回结果核对。开发过程中逐项实测，最后另用两份便携包重复绘画和导出。前文其余条目的操作建议仍需逐项复查。

- 主页与画廊选中两个不同目录中的同名文件，复制后从另一个进程读到两个完整路径。窄窗在新建预设、尺寸页和弹窗中用 Esc 逐级返回。
- 在专业工作区切换布局，800 × 540 窗口的三组操作按钮都完整可见。贴边模式移动并固定颜色面板，自由悬浮模式固定图层面板。分别在外部画布落笔再撤销，采样区恢复原值。
- 在绘画设置切换像素网格、放大插值和颜色对比气泡，进入再退出子页，核对设置列表滚动位置。Shift + 中键旋转后转回原位，画布比对区无差异。关闭旋转后相同组合改为平移。
- 只切换真实混色并保存，检查 ORA 混色标识已写入且图层像素未变，重开后开关仍启用。测试另存或导出时，在确认覆盖前从外部替换目标，程序拒绝覆盖并保留外部内容。
- 导入条纹纹理，先后使用圆环和角形副笔尖试画。换回圆环完成作品，重开绘制。新建高斯模糊图层，从 8 调至 16 像素，对照原图后应用，连续撤销两次再重做两次。保存后重开确认图层仍能编辑，半径为 16。
- 图层混合改为擦除后，合成图有 37,115 个像素变为非完全不透明。改动前后分别导出无损 WebP 和 TIFF，独立解码与各自的 ORA 合成图比对，含透明区域的 RGBA 差异为零。TIFF 的横纵分辨率均为 300 DPI。

本轮 Android 验证限于源代码对照、共享模块和应用宿主测试、原生符号检查、调试包构建。Windows 运行环境为 Wine64。仍需用 Android 实机和原生 Windows 复查逐页画面、系统对话框、硬件笔压、触控和高频输入。双端数据见[桌面移植计划](DESKTOP-KMP.md)。

## 2026-12-28 追加实测

`f644b40f` 的 Linux 四模块通过 1,139 项。Android 三模块宿主测试通过 284 项，应用测试通过 3,137 项、跳过 33 项，调试包构建通过。另用 Wine64 复跑 Windows 包的 596 项桌面宿主测试。

| 路径 | 实际操作与结果 |
|---|---|
| Windows 与 Linux x64 便携包 | 使用各自包内 JRE 17，打开上一轮导出的透明 WebP，导入 1440 × 960 TIFF 为图层，撤销、重做并保存 ORA。五个阶段的 426 × 284 画布区逐像素一致。两份工程的各层 RGBA 与源图完全一致，合成图也相同。源文件未修改。Linux 还测了反向打开和导入 |
| 当前快照 | Linux 窗口分两次落笔，间隔一分钟。核对两份历史的缩略图和时间，另存较早一份，选择打开副本并在未保存提示中保存原作品。副本与第一次快照字节相同，原作品的各层及合成图与第二次快照一致 |
| 切层提示 | Linux 实窗开启图层切换内容闪现，在底纸和绘画层之间切换，采集 11 帧。强调色覆盖圆环笔迹，淡出后 426 × 284 画布区恢复原像素，开关随偏好保存 |
| 画廊 | 先导入五份作品，在七项中 Ctrl 单选、Shift 连选、点击标题移除一项、Ctrl + Shift 追加到六项，Esc 返回普通模式。实体触摸及手写笔仍待测 |
| 文件框焦点 | 无窗口管理器的 Xvfb 关闭 Swing 文件框后出现过窗口失焦。加入 XFCE 窗口管理器后，在 800 × 540 画布上连续三次按 Ctrl + O 正常打开 TIFF 和两个 ORA，三次焦点均回到画布 |
| 设置导航 | `3f678724` 修复窄窗进入详情后目录滚动丢失。回归测试复现 240 回落到 0，修复后保持 240。Linux 实窗从作者档案、同步与备份、插件管理等页返回时原入口仍在相同位置 |

## 2026-12-28 测量、面板与笔径

`ac14ea5b` 的 Linux 四模块共通过 1,152 项，Android 三个共享模块通过 289 项宿主测试，应用通过 3,137 项、跳过 33 项。另在 Wine64 下使用包内 Windows JRE 17 复跑 600 项桌面模块测试。以下是两种便携包和 Linux 开发构建的实窗操作。Windows 仍需原生系统复测。

| 环境 | 结果 |
|---|---|
| Linux 和 Windows 包 | 重跑 WebP 打开、TIFF 导入、撤销、重做和保存。五阶段画布区域差异均为 0，两层 RGBA 各自与源图一致，两个 ORA 的合成结果一致 |
| Linux 和 Windows 包 | 从全部工具选择测量，拖出斜线 620 px、−22.6°，再移动端点至 728 px、0°。两次读数一致，标签字体和边界有差异。加粗、镜像、旋转再复位清除，两端 600 × 400 验证区域都回到原像素，原文件逐字节未改 |
| Linux 开发构建 | 悬浮布局固定图层面板，同一笔两次靠近，面板内同一像素的 RGB 从 (40,41,47) 变到 (147,147,150)，移远、抬笔均还原。撤销后退出没有改动原文件 |
| Linux 开发构建 | 按 310 px 设置打开 32 × 32 PNG，上限降至 16 px。缩放后关闭再开启跟随开关，光标和画布截图的检查区域完全相同。换回 1440 × 960 ORA 后光标恢复到约 92 屏幕像素，退出后保存的请求值仍为 310 px |

## 2026-12-28 主分支交互复核

对照 Android 主分支 `dae49a3b`，桌面应用代码和测试截至 `67ebe0c8`。Android 侧沿用原生引擎和平台桥接。以下截图与输入回归都在隔离环境中使用临时文件，未访问用户的作品库。

| 核对对象 | 修正及复查方式 |
|---|---|
| 首启 → 主页 → 画廊 | 两端共用布局、背景开关及慢帧建议。Linux 在软件渲染下显示建议关闭，确认后保留专业工作区与背景选项。编辑主页时 Esc 先结束编辑。画廊搜索时由底栏进入新建并返回。 |
| 画集和滚动 | 14 件样本，11 件属于同一画集。首次分批读取时将新出现的首行保持在顶部。进入画集、多选、Esc 退出、滚动、切到设置再返回，前后 800 × 540 窗口像素一致。返回画廊根目录也与首次加载完成时相同。继续按 Esc 返回主页。 |
| 画廊回归 | `DesktopGalleryScanTest` 的手动渲染曾与卡片入场延时死锁。滚动断言改为关闭入场动画，强制重跑三次再运行完整测试。`GallerySceneTest` 另查三档动效及快速返回。 |
| 速创形状 | 开启默认画笔，沿折线驻笔，抬笔后用顶部编辑操作移动直线端点。轻点空白确认，撤销一次还原画布，重做恢复所改直线。另一笔按 Esc 保留手绘，和同轨迹直接抬笔的检查区域相同。 |
| 绘图辅助 | 浮窗即时切换普通透视、3D 与鱼眼，在画布外放置灭点，调轨道、球心、半径、网格和对称轴。关闭后无笔迹残留。驻笔延时从 450 ms 改到 650 ms，Esc 关闭、再次打开仍是 650 ms。 |
| 色轮 | Windows 测试字体缺少 U+22EF，菜单入口显示为方框。改为共用三点绘制，保留文字描述和形状菜单。 |
| 资源 | `PaintingPluralTest` 检出猫语缺失对称轴数量。生成任务同时扫描 composeResources 和 painting-res，取该语言唯一的 other 规则。 |

Linux 桌面四模块共 1,373 项，Android 三个共享模块共 471 项宿主测试。应用宿主测试 2,977 项通过、33 项跳过。Wine64 用包内 JRE 17 运行桌面模块 620 项。以上数字按测试框架统计，普通版没有加载完整 Krita 运行库，依赖该运行库的用例可提前返回。两端桌面各 106 个 JNI 导出、Android 双 ABI 各 430 个 JNI 符号与动态库依赖闭包通过检查。未运行 lint。

仍需在 Android 真机和原生 Windows 上核对相同语言、缩放、字体、笔输入及窗口尺寸。软件渲染环境中，Windows 色轮菜单标记比 Linux 高 1 px。800 × 540 驻笔流程取 [78, 504) × [162, 446) 区域，候选栏两次显示时首行各有 9 个像素不同。其余 12 个状态一致，含编辑、确认、撤销、重做和保留手绘。Linux 和 Wine64 的对照不能证明 Android 整页一致。平台差异与未接入口见上表。

**退出复查**。两端便携包的 16 个辅助线截图在 [77, 395) × [103, 447) 检查区域内一致。Windows 包在 Wine64 下有一次完成辅助线操作后退出异常。线程栈在 `DesktopPreferences.save` 调用 `Properties.store` 时进入 JRE 时区名称加载，随后 `jvm.dll` 报访问冲突。那次设置没有写入。相同包用独立样本重跑，窗口正常关闭，配置读回 650 ms。两次源 ORA 内容都未改变。根因未确认，需在原生 Windows 上复验。

### RevoUI 画布转场和内存操作复测

对照主分支 `dae49a3b` 的 `DistortionWaveHost` 及 RevoUI 0.1.1 的 `RevoWaveReveal`、`WaveProgram.desktop`。桌面代码基准为 `1a3939d6`。主分支按 Android API 级别选择 AGSL 或 Compose 路径。桌面使用组件提供的着色器、快照和正反向时序。组件在开始切换时读取卡片位置，转场中不再实时跟踪位置。加载成功后才启动组件，慢加载提示在等待期间独立显示。均衡档使用库内粒子数量。

- Linux 和 Wine64 使用中文界面、软件渲染和相同的七份 ORA 样本。950 × 620 窗口先打开右上角作品，返回后打开左上角作品，将窗口缩到 820 × 620 再返回。缩小后波纹下方仍能看到画廊，未重新播放卡片级联。两次 Wine64 复测都正常退出，设置中保留最后一件作品和窗口尺寸。样本字节未改动。
- 开图检查区域为 [90, 642) × [160, 526)，缩窗返回为 [32, 787) × [114, 212)。首次流程与 Linux 一致，第二次仅第二件作品点击位置附近 [121, 135) × [160, 174) 有 100 个像素不同。未将异步采样的动画帧视为同一时刻。
- 齿轮 → 画布 → 运行内存详情 → 立即释放缓存，提示与堆用量同步。传输缓冲、笔刷预览和已解码素材在引擎线程释放。JVM 回收时机不固定，不能用堆用量差推断已释放字节数。内存弹窗 [282, 668) × [300, 419) 有 3,920 个像素不同，两端文字栅格和纵向间距仍有差异。
- 退出保存使用不含时间戳的属性格式。过渡版本在 Wine64 两次缩窗后保存成功，但退出时在 `AWT-Windows` 事件循环异常。另一次测试在首屏 Skiko 段落绘制时异常。取消 Compose 主动结束进程并接入 RevoUI 后，最终 Windows 包在 Wine64 的两次开图缩窗、一次内存操作和一次辅助线流程均以 0 退出。辅助线的 16 个画布检查区域与 Linux 一致，驻笔延时在两端都写入 650 ms。这些复测不能确定旧异常的根因。
- Linux 四模块共 1,378 项通过。Android 共享宿主 471 项、应用 2,977 项通过，另跳过 33 项，调试包构建通过。Windows 便携包在 Wine64 通过 625 项桌面测试。以上未覆盖原生 Windows、Android 真机或完整 Krita 运行库。

### 画布翻转复测

- 对照主分支 `dae49a3b` 的 `CanvasTabPage`、`PaintViewModelLayers` 和 `ReverieCoreLayerOps`。三种布局共用 `CanvasActionTile`、`PaintingActionToast` 和五套翻转文案。关闭撤销提示后仍显示翻转提示。
- 测试覆盖隐藏层、锁定背景、禁用蒙版、克隆层、局部选区和未结束的笔画。整图翻转在引擎线程一次提交，保留选区、平移和另一轴镜像。撤销恢复文档像素，不重新启用该轴的视图镜像。
- Linux 软件渲染，1440 × 960 双层 ORA，2120 × 1029 工作区窗口，开启贴边适配。以 ORA 内的 `mergedimage.png` 和其水平、垂直镜像为基准，在 1∶1 下排除外沿 12 像素，原图、垂直视图镜像、两个方向整图翻转、两次撤销共六次对照均无像素差异。
- Linux 950 × 620 窗口，画布检查区 [90, 642) × [160, 526)。垂直视图镜像与整图翻转的缩小显示在图案边缘有 1,822 个像素不同，灰度差最大 9。两次撤销后均与打开时一致。
- Windows x64 便携包在 Wine64 复跑 950 × 620 流程。以上六个状态的同一画布检查区均与 Linux 逐像素一致。轻点不产生修改标记，长按后标题出现星号，撤销后消失。两端关闭后 ORA 文件均与原样本逐字节一致。
- Linux 四模块 1,382 项通过，Wine64 桌面 628 项通过，两端各 107 个 JNI 接口和动态库依赖检查通过。Android 共享宿主 471 项通过，应用 2,977 项通过、33 项跳过，Debug 打包和双 ABI 符号检查通过。未在原生 Windows、Android 真机或完整 Krita 运行库下复测。

### 画廊混选、长按取色与设置转场复测

对照主分支 `dae49a3b` 的 `HomePage`、`PaintViewModelProjects`、`SettingsTabPage`、`CanvasTouchViewTouchDispatch` 和 `CanvasTouchViewTransform`。使用中文界面、软件渲染和 950 × 620 内容区，在 Linux 与 Wine64 的 Windows x64 便携包操作相同样本。

- **画廊**　建立四件 ORA 作品，将 Sketch0 放入 Books。依次选择 Books 和 Sketch1，复制文件后保持两项选中。读取系统剪贴板的文件列表，确认只有 Sketch1.ora。建立副本后退出多选，磁盘仅新增一份与 Sketch1 字节相同的副本。两端在进入画廊、仅选画集、混选和完成副本四个状态下，卡片缩略图区域 [0, 950) × [82, 258) 均逐像素一致，文字及底部操作栏有差异。
- **路径恢复**　Windows 首测使用正斜杠路径，原实现未将原始字符串与系统解析后的路径对应，导致画集为空。改用保留原始槽位的已解析文件后，同配置复测通过。Linux 还以 `Drafts/../Sketch0.ora` 验证成员与封面，退出后均指向重排后的同一文件。
- **取色**　用 1440 × 960 双层 ORA，画布检查区 [90, 642) × [160, 526)。按住并按 Esc 取消，再长按 (350, 430)，拖至 (530, 380) 松开。两端前景色都从黑色变为白色，标题没有修改标记。取消和取色后与原图均无像素差。长按和拖动两帧各有 433 个像素不同，集中在“全部图层”文字区域。
- **设置与落笔**　齿轮 → 设置 → 颜色设置，选第 5 档，关闭长按并返回。按住 (295, 267) 后松开，标题出现修改标记，画布检查区有 22 个像素改变，撤销后恢复原图。两端退出后均保存了关闭状态与第 5 档，ORA 样本逐字节未变。颜色设置区域 [598, 922) × [106, 588) 的默认、第 5 档和关闭状态分别有 15,332、15,338、15,650 个像素不同，仍需复查字体及布局。
- **时长标签**　Android 主分支的五档标签为 600、520、450、380、320 ms。手势代码实际采用 520、450、380、310、240 ms。共用输入判定后保留 Android 的原标签，桌面显示实际时长。控件和取色成功提示共用五套文案。
- **自动化验证**　Linux 四模块 1,387 项通过，Wine64 桌面 631 项通过。Android 共享宿主 471 项和应用 2,977 项通过，另跳过 33 项，Debug 打包通过。桌面双平台各 107 个 JNI 接口及依赖、架构与国际化检查通过。未跑 lint、原生 Windows、Android 真机或完整 Krita 运行库。场景测试将多选操作和入场动效分开，避免手动帧时钟与延迟动画并发。真实窗口保留动效。

### 快捷滑块与笔刷流量复测

- **主分支**　按 `dae49a3b` 的 `SettingsTabPage`、`ToolRail`、`PaintQuickSlider` 对照。快捷滑块选择、面板固定开关和带动效的拖动提示由 Android 与桌面共用。快捷滑块在视图设置里先列流量，默认勾选不透明度。
- **便携引擎**　流量控制单次笔印的覆盖率，不透明度限制整笔的最大覆盖率。低流量时内置笔尖按笔径的 10% 等距采样，间距至少 0.5 px。导入印章保留自己的间距。满流量沿用原路径，Krita 预设使用自己的流量。没有对照完整 Krita 库的像素。
- **首轮实窗**　Linux 和 Windows x64 便携包（Wine64）均用 950 × 620 内容区、1440 × 960 双层 ORA、黑色 42 px 笔刷、100% 不透明度。视图显示选择流量后从 (20, 489) 拖到 (20, 578)，在 (310, 380) 点画。字体度量令两端竖向轨道长分别为 130 和 134 px，流量为 29.23% 和 28.36%，白底上点画中心灰度分别为 180 和 183，画布检查区 [90, 642) × [160, 526) 有 212 个像素不同。
- **同坐标复测**　S `PaintingQuickSliderGroup` 为 10 sp 的标签预留随字体缩放的 10 × 15 sp 空间。重复上述操作，两端 `quick_slider=1`、`portable_brush_flow=0.29457366`、`opacity=1.0`。点画改变 230 个像素，中心灰度均为 180。退出、重启后再点画，与前一笔完全相同。拖到零后点画不产生修改标志或像素差，拖到满流量后点画中心为黑色。每次撤销后检查区都恢复原图，源文件逐字节未变。
- **对照范围**　两端各取 15 帧。打开、拖动、松手、落笔、撤销、重开和极值等 13 帧的画布检查区均逐像素一致。另两帧检查设置区 [598, 922) × [106, 588)，选择流量前后分别有 31,718 和 31,731 个像素不同。可见文字渲染、换行和下方旋转卡片位置差异。拖动时左下角 [0, 105) × [465, 620) 的数值提示与轨道区有 1,170 个像素不同。
- **回归**　Linux 四模块 1,399 项、Windows x64 包 Wine64 桌面 637 项、Android 共享宿主 473 项及应用 2,977 项通过，另跳过 33 项。跨设备笔刷恢复测试补齐异步落盘等待后单独复跑 30 轮共 120 项通过。Android Debug 打包、双平台各 108 个 JNI 接口与依赖、架构和国际化检查通过。未跑 lint、原生 Windows 或 Android 真机。

### 快捷滑块微调、槽位及键盘复测

- **测试条件**　对照 Android 主分支 `dae49a3b` 的 `ToolRail`、`PaintQuickSlider` 和 `PaintViewModelBrushInput`。Linux x64 与 Windows x64 便携包（Wine64）各开两次实际窗口，使用 950 × 620 内容区、1440 × 960 双层 ORA、黑色 42 px 笔刷、37% 流量和 100% 不透明度，分别取 23 帧。
- **键盘焦点**　首测在数字键盘按 4 会触发窗口的逆时针旋转。窗口现在先检查编辑状态，保留按键释放处理。点按 (21, 539) 未改值，步进至 38%，打开键盘按 4 和 Esc 后回到 38% 面板。两端取消前后 [58, 281) × [310, 620) 区域均无像素差。再次输入 45.5 并按 Enter，仅确认本次输入。
- **槽位与落笔**　长按首格 850 ms 清空，点空格存入当前流量。按 Android 的槽位精度保留到归一化小数点后两位，原值 0.455 存为 0.46。选 75% 再点首格，返回 46%。关闭面板，在 (310, 380) 点画后撤销。两端均改变 230 个像素，点画中心灰度 138，撤销后与原图一致，样本文件逐字节未变。
- **重启**　再次打开流量面板与退出前最后一次调用槽位的面板区域逐像素一致。笔径键盘输入 12.5 px，点右箭头变为 13 px。关闭后按 4，画布检查区 [90, 642) × [160, 526) 改变 31,745 个像素，按 6 恢复。两端保存的笔径为 13，流量为 0.46，不透明度为 1，第一流量槽为 0.46。
- **差异**　两端打开、关闭、落笔、撤销、旋转和复位的画布检查区逐像素一致。微调区 [48, 438) × [220, 620) 的流量初始面板相差 7,211 个像素，输入小数时相差 21,205 个像素。可见字体、按键位置与面板高度差异。未验证原生 Windows、Android 真机或完整 Krita 库中的独立笔刷切换。笔刷槽位继承、清空、复制、删除、保存、清单交换另有自动化测试。
- **验证**　Linux 四模块 1,415 项、Wine64 桌面 640 项、Android 共享宿主 484 项和应用 2,974 项通过，另跳过 33 项。原 Android 的 3 项数字输入测试已迁往共享模块。Debug 打包、架构与国际化检查通过，未跑 lint。

### 绘画页七步引导复测

- 对照主分支 `dae49a3b` 的 `PaintingPage` 和 `OnboardingSpotlight`。桌面在工作区完成首次布局后显示引导，Android 保留等待沉浸式系统栏及工具栏入场的逻辑。两端的第三、五步使用实际视图分组及图层面板的边界。桌面第六步说明键鼠输入。
- Linux x64 和 Windows x64 便携包（Wine64），软件渲染。用 950 × 620 窗口打开同一份 1440 × 960 双层 ORA。首屏点击画布并按 4，前后整帧不变。第二步把滑块从 175 dp 经典线条改为 156 dp 胶囊圆钮。第三步退回第二步再前进，两步各自前后整帧一致。第五步核对图层高亮，第七步完成并恢复专业工作区。
- 从齿轮设置重播，窗口缩至 800 × 540 后按 Esc 跳过。恢复原尺寸，在 (310, 380) 点画，撤销后重启。两端均保留滑块样式和专业布局，不强制再次展示。再重播，用 Enter 和方向键到末步，点「前往界面与布局设置」可直接进入对应子页。
- 两端各 24 帧。完成、跳过、落笔、撤销、重启时分别对照 [90, 642) × [160, 526) 画布区，跨平台差异均为 0 像素。各自落笔改变 24 个像素，撤销后还原。两端 ORA 原文件字节未变。字体、图标边缘与设置背景等整窗渲染存在差异，未做原生 Windows 或 Android 真机验收。
- Linux 四模块 1422 项、Wine64 桌面 641 项、Android 共享模块宿主 487 项通过。应用单测通过 2974 项、跳过 33 项。Kotlin 增量缓存报错后重编 studio-ui 宿主测试任务，复跑和 Debug 构建通过。架构和国际化检查通过，按要求暂缓 lint。

### 选区快捷键与矩形拖动复测

- 对照 `dae49a3b` 的 `PaintViewModelShortcutActions`、`PaintViewModelSelection` 和 `ReverieCoreSelectionTools.cpp`。原桌面版把 Ctrl+A 映射到整张画布，矩形端点还多计一个像素。现在 Ctrl+A 替换为当前图层内容，不受加减选模式影响。测试配置另把 `select_all_canvas`、`layer_to_selection`、`selection_save` 分别绑定到 F6、F7、F8，发布默认均未绑定。
- 在 950 × 620 窗口中打开同一份 1440 × 960 两层 ORA 的副本，顶层含 18 个圆环。按 Ctrl+A，在窗口 (310, 380) 落笔。按 F6 在同一点重试并撤销。Ctrl+D 取消，F7 按图层创建，F8 保存，Ctrl+D 取消，Ctrl+S 写回副本。
- 重新开窗并按 M，从「存储选区」载入「选区 1」。切回笔刷，在上述位置重试。取消后按 M，从 (172, 210) 拖至 (262, 296)，F8 保存为第二个选区，再次保存 ORA。
- Linux x64 与 Windows x64 便携包（Wine64）各 21 帧。初次按内容选择和重新载入后，选区外落笔均无像素改变。全画布选区下该笔改变 24 个像素，撤销还原。选区工具激活时，选区外遮罩的动态斜纹有相位差，历史弹窗有文字渲染差异。未将动态帧当作静态像素基准。
- 独立解码两个 ORA，原顶层像素均未改变。`selections/selection_000.png` 与原始顶层 Alpha 通道逐字节相同，非零像素 37,115 个，含半透明像素 25,045 个。第二张蒙版范围是文档 [220, 452) × [133, 355)，两个系统各得到 51,504 个全选像素。端点按画布缩放和偏移映射到文档，分别取整后求差。
- Linux 四模块共 1425 项通过，Windows 便携包在 Wine64 通过 642 项桌面测试。Android 共享模块宿主测试 489 项通过，应用单测通过 2974 项、跳过 33 项。Debug 打包、架构、i18n 和差异检查通过。未跑 lint，未做原生 Windows 或 Android 真机验证。
- **待查的退出异常**　Windows 包首次跑完按内容全选和保存，关闭窗口时发生一次 `EXCEPTION_ACCESS_VIOLATION`，Java 栈顶是 `AWT-Windows` 线程的 `sun.awt.windows.WToolkit.eventLoop`。该次保存的文件可重开，蒙版通过上述比对。用同一包完成重开与二次保存，另换干净测试配置从头复跑第一段，两次退出码均为 0。现有信息无法确定是 Wine、JRE 还是应用引起，尚需原生 Windows 复现。

### 选区边缘调整与套索快捷键复测

- 在隔离配置中将 F2–F5 分别绑定到扩展、收缩、平滑和羽化。F6、F7、F9 分别撤回套索上一个点、完成和取消。F8 保存选区，F10 进入多边形工具。用上节相同窗口和原始 ORA 副本，重复相同的矩形拖动。
- 连按两次扩展，收缩一次，再平滑、羽化。Ctrl+Z 和 Ctrl+Shift+Z 分别撤销和重做羽化。直到存入选区历史之前，文稿标题保持未修改。保存选区并写回 ORA，取消当前选区。
- 多边形依次点击 (176, 220)、(340, 220)、(340, 360)。撤掉第三点，当时两点时禁用完成。后续按主分支改为可结束短草稿，详见文末的套索草稿复测。改点 (251, 376)，完成并保存，写回文稿。重复前两个顶点后取消，重启应用并检查选区历史。
- 将主分支 `dae49a3b` 的 `ReverieCoreInternal.h` 中 `chamferDist`、`dilateMaskFast`、`erodeMaskFast` 和 `featherMask` 取出，在 Linux 上用等价的标准库类型替代 Qt 容器和基础数值工具，以 double 表示 qreal。用文档坐标 [220, 452) × [133, 355) 初始化蒙版。扩展两次、收缩一次、先开后闭各用 4 px 半径，最后羽化 8 px。这项核对只覆盖算法，不包含 Android 的手势输入与显示。
- 两端保存的第一张蒙版均与主分支参考值逐字节一致。1,382,400 个像素中，47,908 个完全选中，15,040 个部分选中。第二张为三角形，覆盖 84,822 个像素。动态斜纹、虚线和文字不作为蒙版相同的依据。
- Linux x64 与 Windows x64 便携包（Wine64）各 22 帧。重开后历史均显示两项，三角形蒙版逐字节相同，两个原图层内容均与输入一致。取消草稿后与开始多边形操作前的画布区域相同。Linux 四模块 1430 项、Wine64 桌面 646 项、Android 共享模块宿主 489 项通过。应用单测通过 2974 项、跳过 33 项。Debug 构建、109 项桌面 JNI 签名和双端导出及依赖检查、架构与 i18n 通过。暂缓 lint。

### Windows 窗口关闭对照

- 复查上节的退出异常，JVM 报告中可见 `DestroyJavaVM`、`ToolkitShutdown` 和 `AWT-Shutdown`。当时没有绘画引擎线程记录。仅凭该报告无法归因，本轮未改变关闭顺序。
- 使用 Windows 便携包内的 Temurin 17，在隔离 Wine64 虚拟显示器中交替启动最小 Swing 窗口和正式 `ReveriePaint.exe`，各三轮。正式程序通过启动器命令行打开同一 ORA 副本，按标题核对文稿窗口。两类窗口均确认归属打包的 `javaw.exe` 后发送 `WM_CLOSE`，等待 Java 进程结束并检查退出码。程序内未注入 Robot，未调用强退。
- 两类窗口六次退出码均为 0，ORA 字节未改变。此前一次异常仍待跟踪。以上未覆盖原生 Windows、Android 真机及硬件加速渲染。

### 选区与笔画撤销顺序复测

- 打开原始双图层 ORA 副本，文档 1440 × 960，窗口客户区 950 × 620。在 (310, 380) 点画，按 M 从 (172, 210) 框选到 (262, 296)。连续按两次 Ctrl+Z，先移除框选再撤销笔画。两次 Ctrl+Shift+Z 先恢复笔画再恢复框选。Ctrl+D 取消后撤销三次，依次恢复框选、仅保留笔画、恢复原图。标题星号随笔画修改变化。
- 无选区时按 Ctrl+Shift+I 全画布反选，取消后重新框选相同区域。F5 羽化 8 px，反选再撤销，F8 存储软边选区。再次反选并存储第二项，Ctrl+S 写回。重开后从「存储选区」依次载入两项，各自撤销、重做。最后取消选区，全程核对文稿修改标记。
- 使用上节相同的主分支参考算法和矩形坐标，仅执行羽化。以 128 为阈值校验第二张蒙版，灰度 0–127 反选为 255，128–255 反选为 0。动态斜纹与虚线不用于判断软边覆盖值。
- Linux x64 和 Windows x64 便携包（Wine64）各记录 30 帧。两端点画在画布取样区域内各改变 24 个像素。撤销框选后该区域与点画后逐像素相同，撤销笔画后恢复原图。两端各自解码的两个原图层均与输入一致。软边蒙版逐字节匹配参考值，14,528 个像素部分选中。反选蒙版所有像素符合阈值规则，1,331,016 个像素完全选中。
- Linux 四模块 1436 项、Wine64 桌面 652 项、Android 共享模块宿主 489 项通过。应用单测通过 2974 项、跳过 33 项。Debug 构建、109 项桌面 JNI 签名与双端导出及依赖检查、架构与 i18n 通过。暂缓 lint。未验证原生 Windows、Android 真机或硬件加速渲染。

### 静态副笔尖与灰度导入复测

- 在 Android 主分支 `PaintViewModelBrushIO.kt` 核对笔尖资源的文件类型。桌面副笔尖选择器现可导入单帧 GBR。静态 GBR 支持 v1、v2 灰度和 v2 RGBA，宽高上限均为 2048。校验标题、版本、帧长度、非空覆盖与尺寸，拒绝截断和多帧拼接。导入的图像沿用 PNG 规范化、内容去重、重开与备份恢复流程。独立印章沿用 512 像素上限与源间距。此处没有新增动态 GIH 导入。
- 灰阶 PNG 经 Java 默认颜色转换会把存储值 128 提亮至 188。用 0、64、128、192、255 的 8 位灰阶 PNG 与等值 RGB PNG 分别导入为纹理和副笔尖。检查去重、重新打开素材库、缩略图读取、覆盖度及画布落笔。纹理强度 100% 时笔印透明通道依次为 0、64、128、192、255，作为不带透明通道的副笔尖时覆盖度依次为 255、191、127、63、0。另用灰度带透明度的 PNG 对照等值 RGBA。
- 以上新素材用自动测试直接调用导入路径，未通过系统文件选择框逐一导入。原文件需重新导入才能替换此前已转亮的本地副本。

### 滤镜预览画布长按对比复测

- 对照主分支 `CanvasTouchViewTouchDispatch.kt`。按住 300 毫秒显示原图，移动超过 8 dp 则退出对比并按水平位移调节参数，松开或失焦时结束对比。无滑块的曲线、渐变映射及亮度映射也能对比。桌面按预览区域宽度计算位移比例，暂未验证多点触控和手写笔。
- 打开含高斯模糊图层的三图层 ORA，画布 1440 × 960，窗口客户区 950 × 620。进入图层设置，点「调整滤镜参数」。半径初值 16 px。短按预览，随后在 (426, 284) 长按并松手。再次长按，向右拖 75 px 后松手，半径预览变为 24 px。在 (505, 320) 长按对照后松手，点「放弃」。
- Linux x64 与 Windows x64 便携包（Wine64）各 12 帧。预览区域 [108, 842) × [96, 510)，工作区画布区域 [90, 642) × [160, 508)。对应帧取样区差异均为 0 像素，不包含文字与 HUD。原图与 16 px 预览相差 36,418 像素，24 px 与 16 px 预览相差 48,707 像素。三次对比的原图相同。放弃后画布恢复，ORA 与输入逐字节一致。
- Linux 四模块 1444 项，Wine64 桌面 657 项，Android 共享模块宿主 489 项通过。应用单测 2974 项通过，33 项跳过。Debug 构建、桌面 JNI 和两端运行依赖、Android 双 ABI 符号、架构与 i18n 检查通过。按要求暂缓 lint。未覆盖原生 Windows、Android 真机及硬件加速渲染。
- 早期定位坐标的 Linux 测试窗口与安装目录刷新同时运行，曾遇到 JAR 读取失败。安装完成后检查两份 JAR 和便携包完整性，重新启动应用，未复现该异常。上述窗口数据均在安装完成后重新采集。

### 纹理与副笔尖文件选择器实测

- 对照主分支 `BrushStudioPage.kt` 的导入反馈与 `BrushStudioScratchpad.kt` 的清空时机。桌面使用 `PaintingActionToast` 在当前选择器上方提示结果，取消不提示，重复导入刷新提示。切换参数或笔尖时清空试画板，避免用新参数重绘旧笔迹。
- 以 950 × 620 客户区、默认专业布局打开双图层 ORA，64 px 黑色圆笔，纹理强度和缩放均为 100%，副笔尖尺寸 100%，间距 110%。用 Robot 点击面板和画布，在实际打开的 Swing 文件选择器中检查扩展名过滤并调用选择、确认或取消。
- 先取消一次，再导入 40 × 16 的 8 位灰阶 PNG。每列色块宽 8 像素，灰阶依次为 0、64、128、192、255。重复导入同一个文件。通过「双重画笔」导入 32 × 32 灰阶 GBR v2 圆环，试画后导入只有头部的截断 GBR。核对错误提示和原笔尖。再导入同尺寸折角，试画后在库中选回圆环。
- 返回画布，从 (142, 364) 横划到 (569, 364)，撤销、重做并保存。重新启动后在同一位置再次划线，撤销，回到工作台核对纹理和副笔尖。将持久化的 PNG 像素、GBR 载荷、选择记录和 ORA 两个原始图层分别核对。两次运行的时长等元数据不要求相同。
- Linux 和 Windows x64 便携包（Wine64）各取 29 帧。两端素材库各有一张纹理、两个副笔尖。纹理原始亮度和两张 GBR 蒙版覆盖度逐字节匹配，重启后仍选择圆环和五档灰阶纹理。保存时上层的透明度变化范围为 [113, 1231) × [499, 561)，共 29,698 个像素。底层不变，两端解码后两层像素均相同。画布取样区域 [90, 642) × [160, 508) 的对应帧差异均为 0 像素。
- Windows 第一次运行时，首次打开专业工作区笔刷面板后、文件选择之前，Temurin 17 的 `AWT-EventQueue-0` 在 `jvm.dll` 内出现访问冲突。Java 栈包含 `StudioBrushEditor` 布局。保留崩溃日志后，用同一便携包和独立配置重试，导入和重启阶段均正常结束。仍需原生 Windows 复查，不能由此确定根因。
- 最初试画板标题在两端因字体度量出现高度差，画布原点纵坐标分别为 113、115 像素。固定窗口区域 [582, 913) × [155, 472) 比对时，圆环、折角两帧分别有 16,986、16,976 个像素不同，其中包含错位的棋盘格。

### 16 位素材、JPEG 笔尖和导入筛选

- 对照 `dae49a3b` 的 `PaintViewModelBrushIO.kt`、`ImageImportHelper.kt`。桌面单独导入 PNG 或 JPEG 时，在解码前按 2 的幂采样到长边不超过 2048 像素，普通版自定义印章再按覆盖面积平均到 512 像素以内。桌面限制源图单边不超过 8192 像素。ImageIO 的奇数边采样向上取整，平台解码器、取样位置、设备内存预算与 Android 可能不同。工程和选区 PNG 不允许通过此途径降位深。
- 纹理测试图为 40 × 16 灰阶 PNG，原始样本为 0、16384、32768、49344、65535。使用 16 位灰阶带 Alpha 的圆环和 16 位 RGBA 折角作为蒙版副笔尖，尺寸均为 32 × 32。用 8 位等效纹理复测去重，用损坏的 PNG 验证错误提示及选择保留。单测另覆盖透明色键在舍入前匹配、低 Alpha 颜色、空蒙版、错误扩展名、图像尺寸、归档与重载。
- 专业工作区 950 × 620，先在“自定义”分类取消并重新导入纹理。在“内置”分类导入圆环，当前列表保持内置，切到“自定义”查看。试画后改成折角，再切回圆环，返回画布划线，撤销、重做、保存并重开。普通版自定义主笔尖另从“笔尖外形”导入 64 × 64 灰阶 JPEG 折角，检查覆盖度、试画与保存。
- Linux x64 使用隔离 Xvfb 显示和 xfwm4 窗口管理器，无窗口管理器时文件框关闭后的首次分类点击曾只恢复焦点。带窗口管理器时主窗口已获焦，首次点击生效。另一次重开后按住笔尖触发长按取色，后续测试将移动前停留缩短到 70 ms，避免与取色手势混淆。
- JPEG 测试用 64 × 64 灰阶折角。Linux 与 Wine64 下 Windows x64 便携包都储存了与 JPEG 原始灰阶反相逐字节一致的 4096 个覆盖度样本。12 对截图中，画布取样 [90, 642) × [160, 508) 和试画板 [582, 913) × [155, 472) 在对应步骤逐像素相同，完整工作台窗口包含字体和控件差异。上下两层 ORA 解码结果分别一致，底层未改变，绘画层 Alpha 改变 54,689 个像素，撤销回到起点。
- 16 位素材在 Linux 和 Wine64 下的 Windows x64 便携包均跑通导入、替换和重开。持久化纹理、两支副笔尖的 PNG 与此前等效的 8 位灰阶纹理和 GBR 对照组归一化后逐字节一致。每份 ORA 的绘画层与对照组解码后相同，Alpha 改变 29,698 个像素。重开后在同处落笔有变化，撤销后回到保存时的画面。
- 33 对截图中，标为画布的步骤取样 [90, 642) × [160, 508)，两端逐像素相同。圆环和折角试画在 [582, 913) × [155, 472) 也一致。换回圆环后试画板均已清空，提示文字位置 [691, 811) × [338, 351) 相差 868 个像素。包含菜单、文字和反馈动画的全窗口截图仍有差异。
- 16 位素材的 Windows 包复测曾遇两次异常。首次进入笔刷面板时 JVM 抛出 `NoSuchMethodError`，指向 `PaintingBrushEditorLayout`。核对两包内的 `studio-ui-desktop.jar` 字节一致。第二次启动成功，取消后再次打开纹理文件选择框时测试超时。两次均保留失败日志，未计入成功截图。用同一便携包和两份全新测试目录连续完成两轮导入、替换、保存与重开。复测增加了线程记录，两轮保存图层、试画和画布取样均一致，未再出现这两种异常。原因仍未确定，尚无原生 Windows 和 Android 真机验证。

### 试画板坐标复测

- 共享 `PaintingScratchpad` 标题的两行文字预留至少 32 sp，并继续允许大字体撑开。默认字号下，紧凑面板试画区到面板上沿的距离为 54 dp，切换引擎说明不改变起点。用 `PaintingScratchpadSceneTest` 检查，另复测撤销、清空、背景和试画颜色。
- 复用各端从文件选择器导入的三份素材和相同笔刷设置，重新打开输入 ORA 的副本。在试画板从 (634, 222) 横划到 (893, 222)，换折角后在 y = 347 重复横划，撤销试画，换回圆环再在 y = 222 重画。最后返回作品并退出。复测全程不向作品落笔。
- 两端试画区起点均为 y = 115。按上一节相同的固定区域对照，圆环、折角、撤销后重画的圆环三帧差异均为 0 像素，返回作品后主画布取样也一致。空白试画板的提示文字仍有 868 个像素不同。两个 ORA 副本均与输入逐字节一致。上述数字不代表整窗或原生 Windows 已一致。
- 使用 Linux x64 与 Windows x64 便携包（Wine64）软件渲染。Linux 四模块 1446 项、Wine64 桌面 658 项、Android 共享模块宿主 489 项通过。应用单测通过 2974 项、跳过 33 项。Debug 构建、109 项桌面 JNI 与双端动态依赖、架构及 i18n 检查通过。暂缓 lint，未验证原生 Windows 和 Android 真机。

### 滤镜图层栅格化复测

- 对照主分支 `dae49a3b` 的 `ReverieCoreLayerOps.cpp` 和 `PaintViewModelShortcutActions.kt`。菜单与详情先确认，快捷键默认未绑定，绑定后直接执行。桌面以背景标志识别纸张，透明作品的第一个普通颜料层也能接收效果。桌面额外保护锁定分支和最后一层。
- 用含白底、黑色圆环和 16 px 高斯模糊滤镜的 1440 × 960 ORA。客户区 950 × 620，打开更多图层菜单，向下滚动至栅格化，取消。再次打开并确认，撤销，按自定义的 F6，撤销、重做、保存，再启动并重开。
- Linux x64 与 Windows x64 便携包（Wine64）软件渲染各取 11 帧。固定区域 [90, 642) × [160, 508) 除确认框覆盖帧外均无跨端像素差异。确认框的文字和高度有差异，含遮罩及阴影的取样区相差 13,014 像素。各端两次撤销和取消都恢复初始画面，按键、重做、保存和重开均与菜单确认结果相同。
- 两份 ORA 中滤镜节点已移除，颜料层选中，锁定的白底像素未变。与输入相比，颜料层有 111,010 个像素的透明度发生变化。单独编译主分支高斯模糊的水平和垂直内核，按半径 9 各执行三次，循环改为串行。解码两份颜料层后均与计算结果逐字节相同。
- 实时滤镜模糊合成图，栅格化先模糊透明图层再叠加白底。分次取整造成两者有 137,480 个原尺寸像素不同，单通道最大差值为 6，缩放后的窗口取样区相差 21,104 像素。按这两种顺序独立计算，分别与输入和输出 ORA 的合成图逐像素一致。该例不能代表全部滤镜或 Android 真机渲染。
- Linux 四模块 1,459 项、Wine64 桌面 668 项、Android 共享宿主 490 项通过。应用单测通过 2,974 项、跳过 33 项。Debug 打包、两端各 109 项桌面 JNI 与动态依赖、Android JNI 与依赖、架构及 i18n 检查通过。暂缓 lint，未验证原生 Windows 和 Android 真机。

### 新建页与一键开画的光效复测

- 对照主分支 `dae49a3b` 中 `CreatePage` 的 `tryCreateCanvas(null)`、`DistortionWaveHost` 与画室 `StudioHomeContent`。新建页的矩形光源为 120 × 48 dp，中心在窗口宽度 50%、高度 85% 处。转场圆角使用 RevoUI 桌面默认的 32 dp，与 Android 没有硬件圆角时一致。画室「一键开画」直接进入工作区。画廊仍使用作品卡片位置。
- `DesktopCanvasWaveTest` 检查密度 1 和 1.5 的边界、下方先于中心显露的中间帧、快捷创建的第一帧及关闭、返回。实窗采用中文、默认专业布局、800 × 540 客户区。点底部加号，按默认 1440 × 960 预设创建。Linux 与 Wine64 各取 110 帧，在 (400, 459) 附近观察到矩形光晕，底部先显露网格。采样间隔不均，未采到完整扫过过程。
- 返回画室后下滚五格。两个环境的滚动距离与文字度量不同，头像按钮中心约在 y = 392 与 350。首次在 Wine64 沿用 Linux 坐标，实际新建了手机壁纸。调整位置后第一次复测的截屏线程在初始化 `ImageIO` 时发生 `jvm.dll` 访问冲突，发生在第一张截图写出前。已留存崩溃日志。
- 用同一便携包和独立配置重试，正常完成并退出。两端各取 65 帧核对一键开画的方形画布，取样区 [126, 402) × [152, 378) 从主页直接变为白色，未观察到进入波纹。最终取样 [60, 530) × [90, 485)，新建页进入的画布差异为 0，快捷创建差异为 200 个像素，全部位于两个点击位置的画笔光标内，各占 100 个像素。
- 主分支在创建前开始蓄力，画布就绪后可立即展开。此次复测时，桌面在文档准备好后才开始蓄力。后续修正见下一节。画廊按卡片边界扩散，未跟随抬手位置偏移中心。软件渲染的异步截图无法确认真机动画节奏和流畅度。
- Linux 四模块 1,461 项、Wine64 桌面 670 项、Android 共享宿主 490 项通过，应用单测通过 2,974 项、跳过 33 项。Debug 打包、两端各 109 项 JNI 与依赖、架构和 i18n 检查通过。暂缓 lint，未覆盖 Android 真机、原生 Windows 和硬件渲染。

### 慢加载时的光效衔接

- 主分支 `dae49a3b` 的 `DistortionWaveHost` 在读入工程和新建画布期间就开始蓄力。桌面复用相同的 `WaveFront.gathering`、调色、粒子和 Compose 绘制，采用卡片或新建页的光源位置。读取失败、重复点击、禁用动效及节能模式由会话和场景测试检查。快捷创建跳过此阶段。
- 文档完成加载后，RevoUI 还要截取画廊并挂载工作区。之前在文档就绪时就开始淡出，可能会先露出静止的画廊。现在保留最后一次蓄力画面到工作区挂载，等待期间的指针拦截和加载提示随文档就绪解除。叠层不进入截屏，不延迟首帧。RevoUI 仍自行处理展开和返回，库内蓄力时长、快照模糊和 Android 的着色器路径仍有差异。
- 中文、专业布局、950 × 620 客户区。将七份 ORA 排在画廊中，点 (827, 157) 打开右上角的 Sketch3。作品为 1440 × 960，含背景和 28 个颜料层，读入后直接返回，全程不落笔。分别检查卡片上沿 [698, 948) × [57, 101)、加载提示 [390, 560) × [542, 584)、远处缩略图 [15, 230) × [105, 262) 和工作区画布 [90, 642) × [160, 508)。
- 将卡片上沿与打开前画面对照，超过 500 个像素变化时记为已亮起，远处缩略图超过 500 个像素变化时记为开始展开。两者之间，上沿变化不足 300 个像素的帧另行复查。调整前 Linux 和 Wine64 各采 70 帧，分别出现 1 帧和 10 帧完全回到原卡片。调整后分别采 70 和 95 帧，均未再次采到上沿变暗的帧。两端画布取样一致，返回画廊时 [0, 950) × [60, 530) 与各自打开前一致，两个 ORA 副本均与输入逐字节相同。采样间隔不均，不能据此判断实际帧率。
- 软件渲染下 Linux 四模块通过 1,463 项，Windows x64 便携包（Wine64）桌面 672 项。Android 共享宿主 490 项、应用单测 2,974 项通过，应用另跳过 33 项。Debug 打包、双端 109 项桌面 JNI 与依赖、架构、i18n 检查通过。暂缓 lint，未验证原生 Windows、Android 真机和硬件渲染。

### 键盘缩放、实际像素与适配画布

- 对照 `dae49a3b` 中 `CanvasTouchView` 的悬停、按下和抬笔处理，`PaintViewModelShortcutActions` 的 `zoom_in`、`zoom_out` 以及 `PaintingPage` 的视图命令。共享 `ShortcutZoom` 使用画布局部坐标。连续按键沿用首个锚点，离开画布后重新按键以中心为锚点。切换文档、丢失焦点、取消或改变视口尺寸会清除锚点。通过模型测试检查抬笔后 1,500 毫秒的有效期，场景测试覆盖鼠标事件。AWT 仍会把实物笔当作鼠标。
- 画布和导航器测试包含悬停、移出、重新进入、锁定、中键平移、按键连发、旋转和双轴镜像。一次整组运行中，像素网格测试在放大到 8 倍以上后取不到网格，单跑通过。改为同线程处理场景效果，并在取样前推进一帧，保留原来的像素断言。定向 34 项连续三次通过。
- 用同一份 1440 × 960 双层 ORA，在专业、贴边、悬浮三种布局分别启动 950 × 620 窗口。将鼠标停在 (230, 210)，按 Ctrl+减号。用测试绑定 F6 锁定后尝试放大和适配，解锁，移回原点放大，再移出窗口缩小。适配后用测试绑定 F7 水平镜像，在 (585, 333) 缩小，按 6 顺时针旋转 15°。按 Ctrl+1 显示实际像素，再按 Ctrl+0 适配并取消镜像。
- 以第一次适配时的纸张边界为基准，将各边到锚点的距离除以 1.2，比较指针缩小、居中缩小、镜像下缩小的实测边界。另从 ORA 的合成图出发，按镜像、缩放、平移和旋转做逆映射，检查实际像素视图中亮度低于 128 的图案位置。仅检查纸张内侧，避开边界阴影和工具栏。
- Linux 与 Wine64 下 Windows x64 便携包均使用软件渲染。专业布局取 [60, 675) × [110, 600)，贴边和悬浮取 [67, 915) × [110, 600)，避开短暂的镜像提示。三种布局共 33 对截图，取样区逐像素相同。六份 ORA 退出后均与输入逐字节相同。纸张边界与计算值最大偏差 0.84 像素以内。缩小并旋转时，深色图案与最近邻投影的交并比为 0.89610 或 0.89751，切换为实际像素后均为 1。
- 本轮桌面 JVM 测试通过 1,472 项，其中 Windows 包另跑桌面应用 672 项。Android 共享模块宿主测试通过 497 项，应用单测通过 2,974 项、跳过 33 项。两端桌面包和 Android Debug 构建成功。未覆盖原生 Windows、实体笔和 Android 真机画面对照，暂缓 lint。桌面 Ctrl+1 保留实际像素语义，主分支常规百分比基于适配比例。桌面适配仍是即时复位。

### 横拖调笔径与预览

- 依据 `dae49a3b` 的 `CanvasShortcutTouch`、`ShortcutDragState`、`PaintViewModelBrush`。Android 和桌面共用 `shortcutBrushSize`，以按下时可用的普通笔径乘以横向位移（dp）除以 120 后的指数。每次从按下点计算，经过限值后反向拖回仍可恢复原始大小。移动刷新圆形预览，抬起保留最后一次移动的值。失焦或取消时恢复用户请求的原值，包括暂时被画布尺寸限制的部分。Esc 是桌面额外的取消入口。
- 模型及 Compose 场景覆盖 1 倍和 2 倍显示密度、1.5 倍下到达上下限后拖回、同一手势释放修饰键、Esc、焦点清理入口、Alt 单独取色、下一笔和撤销状态。另以两倍画布倍率检查形状、液化工具下的普通笔径圆，以及拖动后使用原工具滑块时的圆。
- 测试窗口 950 × 620，打开 1440 × 960 双层 ORA，黑色圆笔 48 px。先按 Alt 再按 Ctrl，从 (300, 200) 按下，到 (420, 200) 后松开 Ctrl。保持按下依次移至 (180, 240)、(300, 245)、(420, 185)，按 Esc，移动再抬起。再按 Ctrl 和 Alt，从 (300, 215) 拖至 (360, 215)，松开两个键，继续拖到 (420, 215) 再松手。将光标移到 (245, 240) 核对笔径，移出画布后退出。
- Wine64 下用 Windows Java Robot 同时发送按键和鼠标，最初两轮都画出笔画并触发文档变更断言，未保存。记录 AWT 事件，发现两键按下后，主键按下前已收到两键释放，`MOUSE_PRESSED` 仅有主键掩码 1024。将修饰键改由隔离 Xvfb 的 XTest 发送，鼠标与 Esc 继续由 Windows Robot 操作，同一便携包收到主键、Ctrl、Alt 合并掩码 1664。验证松 Ctrl 后拖动掩码为 1536，两键都松开后为 1024。未在应用内模拟按键状态或放宽文档检查。原生 Windows 输入链路待独立验证。
- Linux 和 Wine64 下 Windows x64 便携包同为软件渲染。沿用快捷缩放的取样区，三种布局各 11 对截图，33 对取样区逐像素一致。右拖 120 dp、左拖 120 dp、回到起点、右拖 60 dp，预览含描边的实测宽度专业布局为 56、14、24、36 px，贴边和悬浮布局均为 80、16、32、50 px。Esc 后、正常抬起并等待预览消失后和光标移出后，取样区均与打开时相同。六份配置仍为黑色画笔，笔径均为 130.47752 px，六份 ORA 与输入逐字节相同。
- 桌面 JVM 通过 1,478 项，Windows 便携包另跑 672 项。Android 共享模块宿主通过 499 项，应用通过 2,974 项、跳过 33 项。Android Debug 和两端桌面包构建通过，架构、翻译和 JNI 检查通过。暂缓 lint。未验证 Android 真机、原生 Windows 或实体笔。

### 图层不透明度实时预览

- 对照 Android 主分支 `dae49a3b` 的图层行、详情页和撤销流程。行内横向拖动复用 `layerOpacityScrubPercent`，200 dp 对应 100 个百分点。滑杆复用 RevoUI。只预览当前文档的当前手势，换文档、换行、失焦和 Esc 取消后忽略这次手势后续的移动及抬起。松手提交一次，回到起始百分比保留原始字节，例如显示同为 50% 的 127 和 128。
- 桌面在引擎线程用共享像素的图层描述副本渲染预览，和已提交的画面分开。只保留一个渲染请求和最新的等待请求。取消时直接恢复已提交的画面。渲染出的过期瓦片不发布，提交时保留预览直到正式画面可用。新增 `beginOpacityTiles`，复用普通合成、洋葱皮和空间滤镜的全尺寸瓦片路径。只改桌面 JNI，Android 原生库未更换。
- 测试覆盖带蒙版的正片叠底、从不透明度零开始的高斯模糊跨瓦片边缘、洋葱皮、取色、历史记录与后续笔画。以透明画布上的黑点连续请求多个不透明度，确认只显示有效请求、Esc 后迟到的预览不能覆盖原图、确认后一步撤销从 53 恢复到 127。界面测试还覆盖失焦、手势中移除控件、弹出滑杆和手动输入百分比。
- 实窗为 950 × 620，使用 1440 × 960 的两份 ORA。普通画笔样本在专业、贴边、悬浮布局依次从 (772, 446)、(738, 127)、(730, 150) 向左拖动 50 和 150 个窗口像素，按 Esc 后继续移动并抬起。再向左拖 100 像素后回到起点。最后左拖 120 像素并松手，撤销、重做、再次撤销。专业面板缩放后终值为 31%，其余两个布局为 40%。专业布局另测图层详情和点按百分比后的弹出滑杆。
- 专业布局取样范围 [90, 583) × [159, 530)，贴边、悬浮均为 [84, 606) × [89, 550)，避开面板及阴影。以白底上原来为纯黑的点作为独立参照，专业布局 1,542 个点，贴边和悬浮各 2,473 个点。31% 对应不透明度 79，显示灰度 176。40% 对应不透明度 102，显示灰度 153。
- 高斯模糊样本在专业布局的行内从 (801, 446) 拖至 (715, 446)，确认数字改变、画布不动，松手后更新。撤销后打开图层设置，从 (934, 494) 经 (818, 494) 拖到 (701, 494)，检查中间状态和滤镜不透明度为零时的清晰笔画。Esc 取消后再拖至零并确认。两端均有 20,647 个像素相对起点发生变化，预览、松手后与重做后的取样区完全相同。
- Linux x64 与 Wine64 下 Windows x64 便携包均使用软件渲染，普通样本含专业 24 对、贴边与悬浮各 12 对，滤镜样本 13 对。共 61 对画布取样区逐像素相同。所有预览、取消、拖回原值和撤销至打开时均未出现未保存标记，确认与重做后出现该标记。退出前恢复到原版本，八份 ORA 均与输入逐字节一致。
- 桌面 JVM 通过 1,494 项，Windows 包另跑 679 项。Android 共享模块宿主通过 504 项，应用通过 2,974 项、跳过 33 项。两端桌面包和 Android Debug 构建通过。桌面 110 个 JNI 接口、现有 Android 双 ABI 符号与依赖、架构及翻译检查通过。未验证可选 Linux Krita 构建、原生 Windows 和 Android 真机，按计划暂缓 lint。

### 蒙版名称、独立锁定和背景设置

- 对照 `dae49a3b` 的 `LayerListView.kt`、`LayerRow.kt`、`LayerDetailPanel.kt` 及 `ReverieCoreLayers.cpp`。成对缩略图共用宿主行名，双击名称始终修改宿主。选中蒙版后，工具栏锁和详情改名操作指向蒙版。宿主或父组锁仍保护蒙版像素，蒙版自身的锁不阻止在可编辑宿主上绘画。
- 用下节同一份无锁定、名称扩展的三层 ORA，专业工作区 950 × 620。点 (776, 438) 的蒙版缩略图和 (929, 395) 的锁，在画布 (270, 308) 到 (390, 308) 试画。确认不可编辑提示，再点蒙版缩略图进入详情。核对反转、应用、清空不可用，通过“重命名”输入 `mask`。返回列表，撤销两次、重做两次后保存测试副本。
- 退出后另起进程，用刚保存的文件检查蒙版锁和名称，取消改名。选回宿主，从 (207, 311) 向右画到 (360, 311)，撤销后打开背景设置。确认只有白色色块、色值和取色入口。透明画布的普通底层及宿主双击改名分别由原生、Compose 场景测试覆盖。
- Linux x64 和 Wine64 下 Windows x64 便携包均使用软件渲染。两个输出的 `stack.xml` 相对输入只在首层增加 `reverie:mask-locked="true"` 和 `reverie:mask-name="mask"` 两个图层属性，宿主名仍为“线稿”。三层及蒙版的 1440 × 960 图像解码为 RGBA 后分别与原件逐像素相同。重开试画并撤销后文件字节不变。
- 对照 25 对实窗截图。画布取样 [60, 675) × [110, 552)，避开底部提示。无弹窗的 21 对均逐像素一致。锁定后尝试绘画并关闭提示，画布未改变。宿主落笔在两端均改变 942 个像素，撤销回到初始画面。不可编辑提示与三次改名弹窗遮住画布时，两端取样差异依次为 5,836、1,698、1,475 和 1,475 像素。右侧图层面板 [690, 950) × [380, 616) 每对相差 885 至 3,620 像素，可见字体和缩略图边缘渲染差异。
- 核对桌面 JNI 的 111 项声明、编译描述符及两端导出。Android 对照基于源码、共享组件与单测，尚未进行真机画面对照。

### 多选时移除蒙版

- 对照 `dae49a3b` 的 `LayerRow.kt`。原桌面逻辑在多选时跳过蒙版菜单，左滑后出现整层操作，删除会转入批量删除确认。新增的界面回归测试在修复前找不到“反转蒙版”。修复后验证同一图层的两种状态，选中蒙版时删除只发出一次 `RemoveMask`。选中宿主并多选时仍显示普通操作，确认删除后才发出 `DeleteBranches`。
- 实窗用 950 × 620 专业布局，三层 1440 × 960 测试 ORA 从上到下为带蒙版的线稿、不透明度 20% 的底稿与锁定的背景。选择 (776, 438) 的蒙版缩略图，把底稿行从 (805, 482) 右滑到 (914, 482)，再把线稿行从 (881, 440) 左滑到 (713, 440)。修复前只查看菜单并退出。修复后在隔离测试副本中点击 (932, 442) 删除蒙版，撤销、重做并保存。原始样本单独保留。
- Linux 修复前后对照，图层面板取样 [690, 950) × [380, 558)。打开、选择蒙版、多选三步逐像素相同，展开菜单后 732 个像素不同，操作从“复制、独显、删除”变为“反转蒙版、应用蒙版、删除”。画布取样 [60, 675) × [110, 600)。
- Linux x64 与 Wine64 下 Windows x64 便携包均使用软件渲染。移除蒙版前后，画布取样区均有 10,853 个像素不同。撤销回到起点，重做和保存后均与移除时相同。两份输出 ORA 的 `stack.xml` 均保留三层顺序及属性，仅移除线稿层的两个蒙版属性。压缩包不再含 `data/mask2.png`。逐层解码 1440 × 960 RGBA，三层各自与输入完全相同。
- 两端 8 对截图的画布取样区均逐像素相同。图层面板每对有 899 到 1,448 个不同像素，主要位于图层名称、百分比、操作文字及缩略图边缘。展开的窄菜单内“应用蒙版”存在省略显示，不能据此认定两端字体渲染与 Android 一致。
- 新增用例在修复前失败、修复后通过。全量桌面 JVM 通过 1,495 项，Windows 包另跑 679 项。Android 共享模块宿主通过 504 项，应用单测通过 2,974 项、跳过 33 项。两端桌面包、Android Debug、架构、翻译和桌面 JNI 检查通过。暂缓 lint，未验证原生 Windows、可选 Linux Krita 构建和 Android 真机。

### 修饰键、临时橡皮擦和指针色板

- 对照 `dae49a3b` 的 `ShortcutControls`、`ShortcutInput`、`CanvasShortcutTouch`、`CanvasTouchViewTouchDispatch` 和 `StudioFrame`。原桌面矩形工具默认占用 R，现由按住旋转使用。已有的普通绑定优先。F1 的修饰键页与 Android 共用，桌面保留确认应用和取消。
- Linux 与 Windows x64 便携包（Wine64，非原生 Windows）均使用软件渲染。专业工作区，中文，950 × 620，打开同一份分层 ORA。按住 R 绕视口中心转动，先松键再继续拖，抬起后按 R 轻点回正。按住 Q 在光标处选橙色，松开后绘画、撤销。F1 将画笔作用域的 R 改为橡皮擦，应用后按住 R 擦除，笔画中途松键，继续拖动，抬起并撤销。普通落笔仍用画笔，切到橡皮擦后 R 仍旋转。重启后重复擦除，在 F1 尝试改回继承全局后取消，回到画布再画一次验证。
- 对照 29 对实窗截图，画布取样区 [60, 675) × [80, 600)。19 对逐像素一致，包括旋转、松键后继续拖动、选色后绘画、三次擦除和各次撤销。三次擦除分别改变相同的 3,537 个像素，撤销后取样区与初始画面一致。两端 ORA 文件与原始样本逐字节相同。回正时 Wine 多出 282 个光标像素，均在点击中心 12 px 内，后续移开并关闭色板后无差异。其余 9 对有浮层遮挡，色板区域取样相差 6,478–6,546 像素，快捷键弹窗相差 15,595–19,385 像素。全窗口存在字体、侧栏和控件绘制差异。
- Wine 自动化首轮在点击前收到额外的 R 抬起，第二轮缺少 R 按下，均误落笔并触发文档状态断言。第三轮等待按下事件超时后终止。正式复测用带窗口管理器的隔离显示器，将指针移回画布，经 XTest 输入并确认窗口收到每次按下与释放，两次启动均通过。此结果未覆盖原生 Windows 焦点切换、系统组合键、数位笔或 Android 真机。
- 这轮修饰键复测使用旧版快捷色板，仅覆盖专业布局。后续四页和三种布局的复测见下节。

### 快捷颜色四页、设置和精确输入

- 对照 `dae49a3b` 的 `QuickColorWindow`、`PaintViewModelQuickWindows` 和 `CanvasTouchViewToolGesture`。旧的桌面临时色板只有明暗、色相和色卡。现在两端共用紧凑取色页、比较气泡、页签、滑块和色卡网格。快捷页签、跟随笔尖和落笔收起三个偏好随布局设置备份。精确输入的弹窗仍由宿主提供。
- Linux 和 Windows x64 便携包（Wine64）在 950 × 620 中文窗口、软件渲染下打开同一 ORA。专业工作区按 Q 选色，切换色轮、方块、色卡、滑块，保存 `#2AC7C7`，再用滑块选 `#5C9BD2`。关闭跟随并开启自动收起，在其他位置按 Q，检查面板居中。按住 Q 落笔时自动收起，改变 1,840 个画布像素，撤销后还原。
- 重启后核对两个开关和滑块页，取回刚保存的色卡。首测中松开 Q 会一起关闭数值输入框。修复后，两端均能点色相数值、松开 Q、键入 240 并确认，实际笔画像素为 `#2A2AC7`，改变 2,842 个画布像素。撤销、再次打开并取消输入后画布还原。两次笔画及撤销后的画布取样在两端逐像素一致，原始 ORA 未改写。
- 贴边和自由悬浮各测 9 对，含四页切换、在左下角再次呼出和松键关闭。Linux 首次悬浮测试启动时内容区尚未稳定，尺寸断言中止了该次测试。延长启动等待后按相同尺寸复测通过。两布局均使用 212 × 272 dp 临时面板，在窗口边缘保持页签可见。专业布局使用共享的 260 × 330 dp 停靠区域定位。
- 专业布局取样 [60, 675) × [80, 600)，贴边、悬浮取样 [70, 879) × [67, 569)。共 48 对实窗截图，15 对画布取样逐像素一致。其余 33 对显示快捷面板、菜单或对话框，相差 485–8,773 个像素。开启色卡页时贴边和悬浮各差 6,104 个像素，专业布局差 6,964 个像素。全窗口另有文字、图层和侧栏绘制差异。尚未验证原生 Windows 和 Android 真机。
- 该轮仍将上一颜色作为副色，后续独立配色复测见下节。桌面贴边和悬浮模式尚无可拖动折叠手柄，保留点击标题打开完整编辑器、菜单切换取色工具的入口。关闭跟随后桌面临时色板固定居中，未记忆 Android 手柄位置。

### 主副色与渐变复测

- 对照 Android 主分支的 `PaintViewModelQuickWindows.swapColors`、`PaintViewModelShortcutActions`、`GradientState.getEffectiveStops` 及 `ToolPanels` 的渐变来源。当前选色、比较气泡和副色分开。渐变来源顺序为前景到透明、前景到背景、自定义。自定义色标不跟随换色，该轮动态渐变使用当次按下的颜色，后续手柄迁移将配色更新延长到确认时。
- 使用中文专业布局、软件渲染和同一份 ORA 副本。按住 Q 选择 `#FF4500`，松开后按 X。再按住 Q 连选 `#0068B7`、`#009944`，核对侧栏主色、副色和工具栏主色。点击快捷窗口双色块两次，松开 Q 后点击停靠面板双色块两次。每次交换都核对颜色顺序。
- 按 Shift + G，从 (206, 318) 水平拖到 (501, 318)。撤销后按 X，沿同一路径复画并撤销。恢复原配色后重启，复画一次。按 D 恢复黑白，再画同一条渐变。分别在保存设置时检查两次启动的主副色，比较每次撤销后的画布及 ORA 文件内容。
- Linux x64 与 Windows x64 便携包（Wine64）各两次启动，共 27 对 950 × 620 截图。画布取样区 [90, 642) × [160, 508)，22 对完全一致。正反渐变各改变 192,096 个像素，重启后复画与首次一致。黑白渐变改变 144,116 个像素。四次撤销均还原，原始 ORA 未改写。余下 5 对有快捷面板覆盖，取样区相差 6,597–6,674 个像素。全窗口相差 11,507–21,404 个像素，包含文字、工具栏和侧栏。
- Windows 首测时内容区仍为 1272 × 796，尺寸断言中止。等窗口稳定后按目标尺寸复测。首次退出时脚本还尝试复制未创建的自定义色板文件，核对设置副本一致后在原配置继续重启测试。未覆盖原生 Windows、Android 真机及可选 Krita 引擎的笔画像素。

### 交互渐变手柄、预览和文档边界

- 对照 Android 主分支 `CanvasTouchViewShapeGesture`、`CanvasOverlaySections`、`GradientState`、`ToolPanels` 和 `PaintViewModelTools.commitActiveGradient`。点按按当前视图比例补出对角轴线。命中半径为 28 dp，依次判断内部色标、端点和中轴。两端按反向后的显示位置定位色标，取消拖动还原该色标。移除桌面颜色面板中重复的渐变来源选项，五种形状、颜色来源、反向、重复、独立不透明度和确认操作都在底部浮条。
- 渐变使用原生图层预览，松手保留手柄，确认取最后一次的端点、颜色和参数。点确定或按 Enter、切出渐变工具、在轴线以外另起渐变都会提交当前有效草稿。短按新建后允许调整，轴线缩短至 4 文档像素以内再点远处则放弃短轴线。预览中按 Esc 或撤销优先取消草稿。重新打开的文件不包含交互手柄。
- 专业工作区取两个独立配置，打开同一 ORA 副本。第一组从 (205, 307) 拖到 (495, 307)，松手后调整终点、平移中轴、按 X 交换主副色。分别测试键盘和浮条的确认、取消，切回画笔自动提交，再连续创建两条渐变，用两次撤销分别丢弃草稿及上一条已确认渐变。
- 第二组在测试偏好中载入红、绿、蓝三个色标，初始位置为 0%、25%、100%。沿相同轴线拖绿色色标，反向后再次拖动。展开属性调整不透明度，收起后确认并撤销。核对实际绿色峰值、两端颜色、确认前后的作品修改标记、撤销后的画布与源文件字节。
- 临时按住 Shift + G 后先松键或先松指针，都按绘制时的形状提交，再还原原工具和渐变类型。拖动中失焦先取消当前手势。用 Compose 场景覆盖焦点切换和临时工具，用桌面会话测试覆盖关闭时的未保存提示。
- 自动恢复到期时在同一引擎队列内暂时取消原生渐变，写入已确认图层并重建当前预览。测试实际解压恢复 ORA 的 `mergedimage.png`，核对先前笔画仍在、未确认区域透明。继续拖动、确认和撤销后，恢复版本仍与画布匹配。
- Linux x64 与 Windows x64 便携包（Wine64）均为 950 × 620 中文窗口、软件渲染。共 38 对截图。取样区 [90, 642) × [160, 508)，第一组 25 对全部相同，第二组 13 对中 11 对相同。展开属性期间的两帧分别差 1,029 和 1,024 个像素，差异全部在浮条的 [253, 532) × [474, 486)。收起浮条与确认后的像素均相同。两端绿色峰值的横坐标均依次为 277、321、377、429。保存的内部色标位置同为 0.2241379。同一滑块拖动显示 49%，Linux 和 Wine64 分别写入 0.4897357 和 0.4918584。两端原始 ORA 未改写。
- 全窗口相差 14,177–46,121 个像素，包括字体、侧栏及定时消息。最大差异出现在撤销第二条渐变草稿时，Linux 恰好显示了恢复副本提示。初期脚本在运行库替换或内容区尺寸不稳定时中断，还有一次未按属性展开后的新位置点击收起。最终待构建安装完成、作品已加载、内容区稳定后重新运行两组操作，排除上述失败样本。尚未验证原生 Windows 及 Android 真机。

### 渐变混合模式与防断层

- 应用代码 `9aef634e`。以 Android 主分支 `dae49a3b` 的 `ToolPanels`、`ToolFloatPanel` 和 `ReverieCoreRender.cpp` 为准。共用 `PaintingGradientPanel`、`PaintingToolFloatChip` 和五种语言文案。桌面在预乘色上加上 Bayer 偏移，再应用工具不透明度、图层混合和选区。设置只用于这次会话，不改变图层模式。
- Linux x64 和 Windows x64 便携包（Wine64）各用独立配置。950 × 620 中文专业工作区打开 560 × 373、单层纯色 #4D9AC9 的 ORA，预选线性渐变。按 Ctrl+1 后从 (205, 302) 拖到 (495, 302)，主色 #B96A3F，副色 #397ED4。展开浮条，在同一条渐变上从正片叠底依次切到加深，再选正常。按 Enter 确认并撤销。重新拖动、选正片叠底，关闭防断层，确认并撤销。
- 两端八种模式在左右两段取色得到八组不同结果。避开手柄与浮条，检查 [90, 642) × [160, 288) 的 70,656 个像素。正常模式确认后有 39,744 个像素变化，所有 RGB 通道逐个符合文档坐标的 4×4 偏移。关闭防断层前后预览一致，确认后的正片叠底与预览一致。两次撤销均还原底色，源文件字节未变。测试另覆盖半透明输入、透明锁、蒙版、软选区及重做。
- 20 对实窗截图的取样区中有 19 对完全相同。仅混合菜单打开时相差 688 个像素，全部位于菜单文字 [201, 253) × [193, 282)。全窗口相差 13,865–18,264 个像素，包含侧栏和字体。Android 预览采用覆盖层，桌面按目标图层混合，未用 Android 真机比对半透明插值与 Krita 色彩空间。原生 Windows 仍待复测。
- 同时运行构建和窗口测试时有一次轻点 Shift+G 后回到画笔，拖动写入笔画，测试在草稿修改标记断言处停止。该样本未计入以上比较，改用预选渐变隔离混合测试，并为按键延迟单独构造复现。

### 临时工具和松键延迟

- 修复 `b735612b`。Android 主分支 `PaintViewModelShortcuts` 用处理时刻的 uptime 差，按键期间已落笔或超过阈值就恢复原工具。桌面原先也按处理时刻计算，快捷键松开后在界面队列中的等待时间被计入了长按。桌面现在优先按同一按键的两个 AWT 事件时间戳计算。任意一端缺失、非正或时间倒退都使用原来的单调时钟，两种时钟不混算。缩放和按键连发的时钟不变。
- 950 × 620 中文专业工作区，默认阈值 280 毫秒。外部窗口测试在 G 松开事件送入 Compose 前等待 650 毫秒。先轻点 Shift+G，按 B 选画笔，再按住 Shift+G 并松手。修复前 Linux 和 Wine64 分别轻点 91、22 毫秒，界面到 780、694 毫秒才继续处理，两端错误恢复画笔。修复后分别轻点 22、24 毫秒，到 822、805 毫秒才继续处理，两端均保留渐变浮条。分别按住 1,646 和 1,734 毫秒后，两端均还原画笔。
- 比较修复前 1 对和修复后 5 对截图，画布 [90, 642) × [160, 508) 的 6 对画面完全相同，操作不改动作品。修复后，轻点松手与长按期间的浮条在每个平台内逐像素一致。另有 5 项测试覆盖阈值边界、异常时间、先松修饰键及笔画结束时恢复。Windows 便携包在 Wine64 中运行，未测试原生 Windows。

### 普通桌面副笔尖的随机翻转

- 代码 `9f2c43fc`。Android 主分支 `BrushStudioTabsExtra` 的双轴开关在 `PresetPropertyMap` 中共用一个 fuzzy 传感器。普通桌面复用 `PaintingBrushTipFlips`。每个副笔尖印点选择保持原方向或翻转启用的轴，双轴开启时同时翻转。蒙版原图和主笔尖不变。按本地笔画序号和印点序号生成决定，连续 64 点的整块中保留两种方向。对称分支共用同一次决定，裁剪和零压段保持步进，原地补压沿用前一方向。低层渲染器与 Krita 的随机序列不同。
- 使用非对称 3 × 2 透明 PNG 的六个不同 Alpha 值，逐个读取画布和试画板各 64 个笔印。分别验证关闭、仅 X、仅 Y、双轴、恢复、清缓存后旋转 180° 再开 X，点阵只允许对应方向。比较画布镜像分支、预览和提交，分别撤销试画与画布。偏好文件兼容缺键或无效字段，重置纹理不动蒙版。
- 实窗使用 950 × 620 中文专业工作区，载入此前由静态 GBR 导入的圆环与直角副笔尖，关闭纹理。工作台 → 双重画笔 → 更换掩膜笔尖，从 Halo 切为 Step。直径 24 px，大小比例 1，间距 125%。从 x=600 到 905 分别试画关闭、水平、双轴、垂直、关闭五条横线。参数变化时会清空旧试画，与主分支 `BrushStudioScratchpad` 的参数监听一致。撤销第五条后检查空白试画板，重新开启双轴再画。
- 返回画布，在原始像素倍率下从 (115, 303) 拖至 (603, 303)，撤销、重做再撤销。关闭应用后使用同一配置重新打开，检查自定义笔尖缩略图、两个开关和重启后的实际落笔。最初一次 Linux 虚拟窗口返回负边距，内容区不稳定，操作前即中止。后续按各自窗口装饰设置外框，以连续三次内容区读数稳定作为截图前提。
- Linux x64 和 Windows x64 便携包（Wine64）各记录 22 帧，原始 ORA 字节未变。工作台取 [580, 923) × [117, 565)，画布取 [90, 642) × [160, 508)。共 16 对取样区逐像素一致，包括全部已落笔的画面。5 对空试画板各有 868 个差异像素，全部在提示文字 [691, 811) × [338, 351)。另 1 对打开笔尖选择器时相差 13,792 个像素。全窗口相差 13,780–66,631 个像素。
- 按照各个直角印点内深色像素重心与外框中心的相对位置判定方向。试画板每笔 11 点，关闭时均为原方向，仅 X 时有 8 个水平翻转，仅 Y 时有 8 个垂直翻转，双轴时有 8 个同时翻转。画布 17 点，重做后逐像素还原，撤销后恢复底色。重启后两端均保留 Step 及双轴开启，重新试画 11 点并再次检测到两种朝向。次数只描述本次样本。
- 开发期间一次 Windows 构建结束后检测到 Kotlin 源码已增加两个翻转参数，旧包仍使用上轮描述符。该包仅用于快捷键复测。重新构建 Linux 和 Windows 包后，111 个桌面 JNI 源码签名、JVM 描述符及两端导出与运行依赖均通过。Linux 桌面和共享模块 1,601 项、Wine64 桌面 718 项、Android 宿主 520 项通过，应用 3,008 项中跳过 33 项，无失败。未覆盖原生 Windows、Android 真机及可选 Krita 运行库。

### 渐变映射的我的色卡与色彩调整

- 代码 `8656ae07`、`4c3d3630`。对照 Android 主分支 `dae49a3b` 的 LayerGradientEditor 和 GradientMapSwatchStore。共享色卡编解码、列表和命名弹窗。Android 保留原偏好键和输入法处理。桌面使用本机独立文件，覆盖前校验存储版本。
- Linux x64 与 Windows x64 便携包（Wine64）使用 950 × 620 中文专业工作区。打开黑白圆环测试 ORA，在滤镜图层的渐变映射中导入损坏文件，再导入 Sky.ggr。按文件内部名称得到 Lagoon，色标位置为 0、30%、100%。导入后预览未变。将原黑白渐变另存为 ink，选用 Lagoon，导出时两次建议 Lagoon.ggr，实际写到 Export.ggr。第二次取消覆盖。两端导出字节一致，解码后色标和颜色正确。
- 放弃编辑后重开，仍有两张色卡。点 Lagoon 并确认，撤销、重做再撤销。重启应用后两张色卡都保留，点选 Lagoon 后删除 ink，当前预览不变。源 ORA 与填充工具的绿红渐变均未改动。分别在 [120, 830) × [80, 270) 和 [90, 642) × [160, 508) 比较预览与画布，应用后分别变化 134,900 和 192,096 个像素，撤销和重做精确恢复对应画面。
- 以上 32 对截图中 29 对取样区逐像素相同。命名与输入两帧各差 596 个像素，覆盖提示差 11,034 个。全窗口相差 5,073–36,842 个像素。另将同一份色卡文件用于纯色 ORA，Ctrl+M → 渐变映射，检查初始预览 #887700，选择 Lagoon 后预览和确认均为 #77BBAA，撤销还原 #4D9AC9。8 对截图的预览 [90, 469) × [228, 488) 或画布取样完全相同，全窗口相差 13,865–36,281 个像素。像素滤镜复用相同编辑器，此轮未单独操作该入口。
- Linux 桌面和共享 1,617 项、Android 宿主 520 项通过，应用 3,008 项跳过 33 项，无失败。Windows 首轮创建符号链接返回成功但实际无目录项，独立探针复现。仅当 Windows 环境不支持时跳过该项，Linux 仍执行全部断言。复测 Wine64 桌面 728 项，通过 726 项，色卡库与原生库各跳过一项符号链接测试。Android Debug、双端打包、架构、翻译、JNI 和原生符号通过。未覆盖原生 Windows、Android 真机及可选 Krita 运行库。

### 副笔尖散布与轴向

- 代码 `1f28beef`。以主分支 `dae49a3b` 的 BrushStudioTabsExtra、BrushParams 和 PresetPropertyMap 为准。普通桌面复用 PaintingMaskParameters，散布默认 0%，默认双轴。按旋转缩放后包围盒的长边、设置强度与每个印点的随机值计算偏移上限。双轴分别取水平、垂直偏移，仅沿法线时依据原笔画的移动方向计算。首点按竖直方向，原地增压复用上个印点的法线与随机值。对称副本同步变换偏移。随机序列与 Krita 不同。
- DesktopMaskScatterTest 用 8 × 8 蒙版中心 2 × 2 的实心点测重心，检查 64 个印点的逐轴范围、分批、镜像、关闭恢复和撤销。另检查转向后原地补压、画布外印点散布回画布、无效参数不覆盖先前配置。设置覆盖损坏字段与旧版缺键。工作台场景覆盖输入 68%、更换笔尖和轴向、禁用重开、重置与撤回。
- 950 × 620 中文专业工作区。Linux x64 有两次虚拟窗口报告负边距，在交互前停止。稳定后与 Windows x64 便携包（Wine64）分别执行相同流程。关闭纹理，将圆环换成直角副笔尖，主笔径 32 px、副笔尖大小比例 0.5、间距 150%。先试画散布为零的横线，再点按散布滑杆，界面显示 25%，两端持久化值均为 0.24852072。双轴散布时 13 个印点在两个方向各有 5 个不同偏移。仅沿法线时横线的水平间距均为 24 px。竖线共 10 点，首点有默认法线，此后各点的垂直间距均为 24 px。
- 撤销竖线后逐像素还原先前的横线。再打开水平翻转，13 个印点中 9 个翻转。关闭翻转，返回画布绘制横线，21 个印点的水平间距均为 24 px。撤销、重做再撤销，重启后复查副笔尖、散布和轴向，再次试画。源 ORA 未变。
- 24 对窗口截图中，取样区有 17 对逐像素相同，含所有已落笔的画面。画布取 [90, 642) × [160, 508)，工作台取 [580, 923) × [117, 565)。空白试画板的 6 对各差 868 个像素，笔尖选择器一对相差 13,792 个像素。全窗口相差 13,780–70,417 个像素。
- Linux 桌面和共享 1,621 项、Android 宿主 520 项通过，应用 3,008 项中跳过 33 项。Wine64 桌面 732 项中通过 730 项，跳过两项符号链接测试。Debug、双端便携包、架构、翻译、JNI 和原生符号检查通过。未覆盖原生 Windows、Android 真机、数位笔及可选 Krita 运行库。

### 自动副笔尖的硬度和图片笔尖的禁用状态

- 代码 `9c94c09d`。主分支 `dae49a3b` 的 BrushStudioTabsExtra 使用 brushMaskingSoftness，默认值为 1，自动笔尖写入 MaskGenerator 的 hfade 和 vfade。普通桌面沿用 PaintingMaskParameters。自动笔尖显示「硬度 (Fade)」，文件笔尖显示「柔和度 (Softness)」及禁用说明。切换后即使数值输入延迟完成，也不能通过图片笔尖更改硬度。
- 普通桌面按形状和硬度缓存 256 × 256 的灰度蒙版。按笔尖中心至像素中心的距离确定衰减，圆形取半径平方，方形取轴向距离最大值。默认 100% 的边缘也有抗锯齿，取代旧版实心方块和硬圆的边界采样。文件笔尖的 Alpha 单独缓存。DesktopRasterSurfaceTest 在两种形状、三档硬度下逐个检查中心、轴向、对角线和边缘共 42 个样本，同时验证对称性、清缓存与文件笔尖回切。PaintingPanelSceneTest 用输入框修改为 37%，更换笔尖后点击禁用区域，再切回并撤回。
- 中文专业工作区，950 × 620。主笔径 60 px，副笔尖比例 0.75、间距 150%，纹理和散布关闭。从 (620, 261) 拖至 (906, 261)，分别试画圆形 100%、0%、50% 和方形 50%。换成 Step 图片笔尖，点击已禁用的读数和滑杆，再次试画。切回生成式笔尖，核对方形与 50%，再次试画并撤销。回到画布后从 (115, 303) 拖至 (603, 303)，撤销、重做、撤销，重启后再次试画。
- Linux x64 与 Windows x64 便携包（Wine64）各 24 帧。取首个印点 [595, 645) × [236, 286) 内蓝通道小于 120 的像素。圆形 0%、50%、100% 分别为 772、978、1,568 个，方形 50% 为 1,090 个，Step 为 981 个。两端全部相同。回切和重启后方形试画均逐像素还原。画布上各有 16,734 个像素变化，撤销和重做精确还原对应画面。两个系统的配置均保留方形、硬度 0.5 和空文件名，源 ORA 未变。
- 对比画布 [90, 642) × [160, 508) 或工作台 [580, 923) × [117, 565)，16 对取样区一致，包含全部落笔画面。7 对空试画板各有 868 个差异像素，打开选择器时有 13,208 个。全窗口相差 13,780–68,043 个像素。
- Linux 桌面和共享 1,622 项、Android 宿主 520 项通过，应用 3,008 项跳过 33 项。Wine64 桌面 733 项中通过 731 项，跳过两项符号链接测试。Debug、双端便携包、翻译、架构、JNI 和原生符号通过。未覆盖原生 Windows、Android 真机、数位笔及可选 Krita 运行库，未与 Krita 渲染逐像素对照。

### 自定义纹理的感压与最小深度

- 代码 `0b195e37`。主分支 `dae49a3b` 的 BrushStudioTabsExtra 与 PresetPropertyMap 使用负值关闭纹理深度感压。普通桌面复用 PaintingBrushTexture。关闭时保留原来的固定深度路径，开启时对主笔尖的每个采样点使用强度比例 `m + (1 - m) × p`，其中 m 是最小深度，p 是当前压力。强度作用于已缓存的纹理衰减量。先处理主笔尖，再按流量累积覆盖率，不对副笔尖二次施加纹理。因此低流量反复叠画可能与在整笔末尾加固定纹理的效果不同。
- DesktopTexturePressureTest 分别覆盖首点、沿线插值、低流量重叠、镜像、印章、蒙版、橡皮擦、缓存替换与失效、试画板、预览和撤销重做。初次橡皮用例在不透明背景上读取合成 Alpha，无法判断可编辑层的透明度。改为在透明背景上先绘制实色再擦除。DesktopRasterSurfaceTest 另检查自定义 PNG 的透明区域、半透明像素、纹理强度与下限组合。面板场景输入 37%，更换自定义素材、关闭、重新开启及复位，保留独立蒙版设置。
- 实窗在 950 × 620 中文专业工作区载入既有的 Etching 五阶灰度纹理。关闭速度模拟，将全局压力曲线两个端点的输出固定为 25%。主笔径 60 px、纹理缩放 300%、强度 100%，禁用蒙版。从 (620, 261) 拖至 (906, 261)。以相同坐标比较关闭感压、开启并调到 0%、50%、100%、再关闭、恢复 50% 和重启后试画。Linux 初次点在滑杆下方，读数一直为 0%，该轮未计入。重新对准滑杆后，逐项检查读数和笔迹。
- Linux x64 与 Windows x64 便携包（Wine64）各记录 21 帧。试画板取 y=261、x ∈ [640, 881) 的蓝通道，最小深度 0%、50%、100% 的平均值依次为 137.710、160.664、183.830，暗部最小值均为 118。关闭和 100% 的试画逐像素相同。恢复 50% 以及重启后再次试画，均复现原笔迹。滑杆在 y=475 扫描，三档滑块右端分别在 x=182、351、520。中间和满格时蓝通道为 255 的像素数在 Windows 比 Linux 少 4 个，集中在填充端点，设置文件的下限均为 0.5。
- 撤销试画后撤回空白。返回画布，以原始倍率从 (115, 303) 拖至 (603, 303)，撤销、重做再撤销。画布取样区 [90, 642) × [160, 508) 各变化 11,136 个像素，逐像素恢复对应画面。源 ORA 未变。工作台取试画区 [580, 923) × [117, 565)。共 16 对取样区完全相同，含所有落笔画面，另外 5 对空试画板各差 868 个像素。全窗口相差 13,780–42,146 个像素。
- Linux 桌面和共享 1,628 项、Android 宿主 520 项通过，应用 3,008 项跳过 33 项。Wine64 桌面 738 项通过 736 项，跳过两项符号链接测试。Debug、双端打包、架构、翻译、JNI 和原生符号通过。此轮使用普通版正片叠底纹理，未覆盖可选 Krita、原生 Windows、Android 真机或数位笔硬件输入。

### 自定义纹理的十六种混合模式和软纹理

- 代码 `96f04c5e`。对照主分支 `dae49a3b` 的 BrushStudioTabsExtra 和预设属性，普通桌面复用 PaintingBrushTexture 的模式列表和软纹理开关。14 种覆盖率模式在白底合成纹理后调整亮度、对比度和反相。亮度和渐变模式按纹理透明度改变笔色，渐变使用当前前景和背景色。开启感压时按新增覆盖量加权颜色强度，避免低流量重叠时整段笔画跳至最后一次压力。旧配置已启用纹理且尚未记录模式时迁移到正片叠底和软纹理。亮度方向、透明像素和部分低强度效果随之改变，旧作品已保存的像素不变。
- DesktopTextureBlendTest 检查 76 组固定样本。DesktopTextureColorTest 和 DesktopRasterSurfaceTest 覆盖透明度、明度与色相、背景色单独变更、感压、预览、落笔和撤销等路径。试画板最初的断言误将 Skiko 预乘 BGRA 当作 RGBA，改为按实际通道读取后重跑。PaintingPanelSceneTest 逐项选择 16 种模式、更换自定义图案并检查软纹理状态。
- 950 × 620 中文专业工作区，关闭速度模拟，将压力曲线设为恒定 25%。前景红、背景蓝，笔径 60 px，禁用蒙版，使用 Etching 五阶灰度纹理，缩放 300%。从 (620, 261) 拖至 (906, 261)，以 50% 强度试画全部模式，再比较软纹理、最小深度 0% 和 50%。关闭感压后切到渐变，将强度调至显示 100%（保存值 0.9970414），在画布上从 (115, 303) 拖至 (603, 303)，撤销、重做、再撤销。重启后复测渐变和低强度的两种 Photoshop 高度模式。
- Linux x64 和 Windows x64 便携包（Wine64）各 40 帧。取 y = 261，x 从 640 到 736 每隔 24 px 采样，检查红绿通道之差，允许 1 级舍入误差。两种 Photoshop 高度模式在 50% 时五点均饱和，降至约 13% 后分别为 [37, 0, 0, 165, 101] 和 [82, 40, 0, 165, 123]，试画区相差 4,622 个像素。正片叠底切换软纹理前后相差 6,692 个像素，最小深度从 0% 到 50% 相差 5,590 个像素。重启后渐变笔迹逐像素还原。两端画布各改变 11,136 个像素，撤销和重做均准确还原，源 ORA 未变。
- 对比画布 [90, 642) × [160, 508) 或试画区 [580, 923) × [117, 565)，33 对一致，包括全部落笔画面。5 对空试画板各差 868 个像素，模式列表上、下半部各差 972 和 2,621 个像素。全窗口相差 13,855–35,440 个像素。
- Linux 桌面与共享模块 1,638 项、Android 共享宿主 520 项通过，应用 3,008 项中跳过 33 项，其余通过。Wine64 桌面 747 项中通过 745 项，跳过两项符号链接测试。Debug、双端便携包、翻译、架构、JNI 和原生符号检查通过。暂缓 lint。未覆盖原生 Windows、Android 真机、数位笔和可选 Krita 运行库，不能据此认定与 Android 引擎逐像素一致。

### 缩窗后返回画廊时的作品位置

- 代码 `e3d2b8c9`，对照主分支 `dae49a3b` 的 DistortionWaveHost。Android 在返回过程中可继续读取卡片位置。桌面 RevoUI 0.1.1 的 RevoWaveReveal 在切换时读取一次源矩形，覆盖画廊时会测量网格，但不放置网格。最初读取卡片的 boundsInRoot，在缩窗回归测试里仍然得到上一列的位置。现按打开时的作品路径从 LazyGridState.layoutInfo 取可见项，计入两侧留白、顶部内容间距和滚动偏移，再裁切到可见区域。找不到作品时沿用旧矩形，旧矩形也越界才回落中心。转场中再次调整窗口时不会实时追踪。Android 从画廊直接点击时还会以抬手位置微调展开方向，RevoUI 0.1.1 传入矩形后只使用该矩形，尚有此差异。
- DesktopGalleryScanTest 在 RevoUI 保留画廊的情况下，点击 (827, 157)，让画布覆盖网格，宽度从 950 调到 800，确认第四件作品移到第二行第一列。返回后再点击预测矩形中心，对比实际打开的作品和整个卡片边界，另检查作品消失时的回退。DesktopSessionTest 检查失败、重复请求、重新打开和新建等情况下路径与坐标一起更新或清空。
- Linux 和 Wine64 的调整前后实窗各使用七份 ORA、中文专业布局。950 × 620 点第一行最右侧的 Sketch3，将客户区缩到 800 × 620 后点 (781, 20) 返回。每次连续采 64 帧，与当次返回后的静止画廊对比，任一通道相差超过 24 计为变化，变化超过 500 个像素的最后一帧用于判断区域。两端的渲染和采样时机不同，平均坐标不是着色器的精确原点，也不能用于推算帧率。
- 调整前 Linux 和 Wine64 的变化像素平均坐标分别为 (400, 319)、(400, 313)，左下 [0, 262) × [390, 550) 内均为 0 个。调整后分别为 (207, 426)、(181, 447)，左下分别有 36,192 和 40,010 个变化像素。与同平台旧包相比，打开前、缩窗后和返回后的静帧全窗口一致。Wine64 缩窗前的开画光效仍在窗口边缘，两次全窗口差 41,029 个像素，画布取样一致。新版两端首排预览、缩窗前后画布和返回后作品预览的取样区均一致，四帧全窗口各差 10,690、48,514、14,177 和 4,852 个像素。所有测试作品与原始样本相同。
- 旧 Windows 包在 Wine64 下第一次打开画廊时，Temurin 17 的 AWT 线程在加载类时于 jvm.dll 内发生访问冲突。第二次缩窗后的客户区仍为 950 × 620，触发尺寸断言。保留日志，两次都未计入。第三次和新版分别重申目标尺寸并检查实际客户区，均完成往返并正常退出。
- Linux 桌面和共享模块 1,639 项、Android 共享宿主 520 项通过，应用 3,008 项中跳过 33 项，其余通过。Windows x64 便携包在 Wine64 下复跑 748 项，通过 746 项，另外两项因符号链接不可用而跳过。Debug 和双端打包、架构、翻译、JNI 和原生符号检查通过。暂缓 lint，未验证原生 Windows、Android 真机和硬件渲染。

### 锁定视图下的水平与垂直翻转

- 代码 `d6f9cfd0`，对照主分支 `dae49a3b` 的 CanvasTabPage、PaintViewModelLayers、PaintViewModelShortcutActions 和 PaintingPage。锁定视图后仍可点按翻转按钮临时镜像，也可长按翻转画布内容。命令在没有文档和引擎繁忙时仍不可用。整图翻转完成后清除该轴的视图镜像，保留另一轴和锁定状态。
- StudioViewportTest 检查锁定且已平移、旋转的视图连续翻转两轴时，中心对应的画布坐标不动。StudioGearSceneTest 覆盖三种工作区的点按与长按。DesktopSessionTest 核对视图镜像不改变文档、长按翻转像素、撤销以及引擎忙碌期间的命令状态。
- 950 × 620 中文专业工作区打开 1440 × 960 双层 ORA。点 (351, 22) 锁定，按 Ctrl+1 再点顺时针旋转，检查原画布与锁图标。在齿轮面板点按水平翻转，再次打开面板检查高亮，长按同一按钮 980 毫秒后撤销。重复垂直方向的点按、长按与撤销，再重做、撤销。解除锁定，确认 Ctrl+1 恢复实际像素大小，最后用 Ctrl+0 重新适配。
- Linux x64 和 Windows x64 便携包（Wine64）各 17 帧。画布 [90, 642) × [160, 526) 在齿轮面板打开时取至 x = 585（不含）。两端 17 个对应取样区全部一致，全窗口相差 14,262–20,005 个像素。锁图标 [339, 363) × [10, 33) 开关前后相差 146 个像素，锁定期间各帧均保留高亮。锁定后缩放与旋转未改变画布，解除后切换实际像素有 11,339 个像素变化。
- 点按水平翻转与原图在 x = 366 处的镜像一致，垂直方向取原画面 [163, 527) 的行逆序，与翻转后 [162, 526) 的行一致。点按不出现修改标记，整图翻转后出现标记。按当前缩放比例，整图翻转和视图镜像在水平方向相差 2,097 个像素、最大通道差 12，垂直方向相差 1,822 个像素、最大通道差 9。两端读数相同。撤销、重做和最终重新适配均精确还原对应画面，源 ORA 字节不变。
- Linux 桌面及共享模块 1,640 项、Android 共享宿主 521 项通过。应用 3,008 项中通过 2,975 项，跳过 33 项。Wine64 桌面 748 项中通过 746 项，因符号链接不可用跳过 2 项。Debug、双端打包、架构、翻译、JNI 与原生符号检查通过。暂缓 lint，未覆盖原生 Windows、Android 真机和数位笔。

### 滤镜分类和单项快捷键

- 代码 `70b306c1e`。基准为主分支 `dae49a3b` 的 ShortcutCatalog、PaintViewModelShortcutActions、PaintingPage 和 FilterAdjustHUD。复用 PaintingFilterLibrary 与 StudioFilterEditor。快捷键设置支持 6 个分类和 36 个单项的原始动作 ID。Ctrl+U 进入 HSV，旧版已由用户绑定的 Ctrl+U 优先。Ctrl+M 和旧的 filter_curves 绑定直接进入曲线。综合色彩调整保留独立菜单和 desktop_tone 动作。反相默认不再分配 Ctrl+I，反相、去色和模糊在调节页确认后才生效。
- 滤镜库与单项按目标分流。可见且未锁定的颜料层走选区像素预览，滤镜图层走既有调整层的预览和参数替换。再次选择当前滤镜时沿用其强度、曲线或渐变数据，切换类型以新滤镜的默认值开始。保持图层名称，包括旧的自动名称。蒙版、组和背景不走这条路径，桌面还不支持 Android 的多目标与递归展开组。
- StudioFilterShortcutsTest 往返 42 个动作并验证默认键、冲突、映射参数与目标限制。StudioFilterGestureSceneTest 从分类返回库、选择高斯模糊和取消，直接进入反相并横拖强度，再分别取消和确认。DesktopSessionTest 通过按键请求真实引擎预览，检查取消、不提前改动、应用、撤销以及隐藏滤镜层后的底图。第一次测试编译遗漏 Compose 按键事件的实验 API 标记，补齐后定向测试通过。全量测试首次遇到旧断言，要求对调整层禁用滤镜库。已修改该断言，并保留对复制、综合调色、向下合并和动画的限制。
- 实窗使用中文专业布局，客户区 950 × 620，载入含 16 px 高斯模糊的三层 ORA。依次测试 Ctrl+U、Ctrl+M、F6 模糊分类、F8 高斯模糊和 F9 渐变映射。用 F7 预览反相，按住画布对比并松开，放弃后再次进入并确认，撤销、重做、保存。重启后再次检查反相，选中下方颜料层，从 (172, 210) 拖到 (340, 345) 建立矩形选区，按 F7 确认反相，清除选区后检查画面，再依次撤销清除选区和选区内滤镜。最后取消选区并关闭，第二轮不写回。
- Linux x64 与 Windows x64 便携包（Wine64）各 29 帧。画布 [90, 642) × [160, 508)，编辑器预览 [125, 830) × [110, 275)，选区有效时只对比内部 [178, 335) × [216, 340)。29 对取样区均逐像素一致，全窗口相差 4,575–44,502 个像素。两端保存前后的三张图层图像分别逐像素一致，保留名字、顺序和选中状态。调整参数从 02100000 变为 06640000。相对模糊样本，合成图有 1,382,391 个像素变化。以未加滤镜的同一圆环作品为基准，合成图的所有 RGB 通道与基准之和均为 255，Alpha 均为 255。
- Linux 第一次重启后直接比较带选区画面，发现选区外移动斜纹会产生大量额外差异。正式复测在应用后先取消选区再比较。两个环境均只有 2,252 个显示像素不同，变化范围为 x = 171–339、y = 255–278。按当前缩放倍率，左边缘比按下位置多 1 个显示像素。两次撤销恢复选区内的笔迹，清除选区后与重启时的画布一致。
- Windows 包在 Wine64 下首次进入测试窗口时，Temurin 17 的 AWT 线程在加载类时于 jvm.dll 内发生访问冲突，位置与上轮旧包一致。保留崩溃日志，首次未采到有效截图。同一包使用独立测试配置重试后完成操作与重启，两个进程正常退出。不能据此判定原生 Windows 表现。
- Linux 桌面和共享模块 1,646 项、Android 共享宿主 524 项通过。应用 3,008 项通过 2,975 项，跳过 33 项。Wine64 桌面 749 项通过 747 项，两项因符号链接不可用跳过。Debug、双端便携包、翻译、架构、JNI 与原生符号检查通过。暂缓 lint，未验证原生 Windows、Android 真机、数位笔与硬件渲染。

### 最近滤镜、按住对比与重置

- 代码 `943fe4c4e`。按主分支 `dae49a3b` 的 PaintingPage、FilterAdjustHUD、PaintViewModelShortcuts 和 ShortcutCatalog 接入四个默认未分配的动作。只在接受滤镜提交后保存参数，含曲线和渐变映射。创建默认滤镜层、取消、提交过期预览不替换记录。按键对比按物理键释放，数值输入期间暂停，离开焦点解除按住状态。
- 在 950 × 620 专业工作区使用临时绑定。F8 打开反相，拖至 80%，按住 F9 看原图，松键后预览与按下前一致。F5 回到 100%。再次调至 80% 并应用，撤销后 F6 重调读回 80%。重置草稿并放弃后，F7 直接应用 80%，结果与首次提交一致。
- 保存 ORA 后选下方颜料层，框选后先用 F6 预览并取消，再用 F7 重复应用。清除选区后画布仅 2,238 个显示像素变化，范围 x = 171–339、y = 255–278。撤销后画布恢复。重启打开该 ORA，F7 提示当前文档尚未应用滤镜，F8 仍读出图层本身的 80%。数值框中按 F5 不改参数，关闭后再按 F5 恢复 100%。
- 两个保存副本的三层名称与像素保持不变，调整参数从 02100000 变为 06500000。合成图相对模糊样本变化 1,382,372 个像素。与未加滤镜的基准按 80% 反相计算的各 RGB 通道误差最大为 1，Alpha 均为 255。
- Linux 与 Wine64 使用软件渲染，34 对截图中 32 对取样区完全一致。画布取 [90, 642) × [160, 508)，编辑器取 [125, 830) × [110, 275)，选区生效时取内部 [178, 335) × [216, 340)。数值框打开和框内按 F5 两对各差 836 个像素，位于框体上边及标题区域 x = 255–694、y = 213–269。关闭后预览一致。全窗口仍有字体和选区斜纹等差异。
- Linux 桌面和共享模块 1,651 项、Android 共享宿主 525 项通过。应用 3,008 项通过 2,975 项，跳过 33 项。Wine64 桌面 751 项通过 749 项，跳过两项符号链接测试。Debug、双端便携包、翻译、架构、JNI 与原生符号检查通过。按要求暂缓 lint，原生 Windows、Android 真机、数位笔和硬件渲染仍待验证。

### 三种布局的落笔提示

- 代码 `d73715a6a`。按 Android 主分支 `dae49a3b` 的 CanvasTouchViewToolGesture、PaintingPage 和 PaintingActionToast 对照。选层时不再常驻通用警告。尝试落笔时复用图层提示及图标，一秒后消失。连续触发更新计时，失败不写历史，也不再弹阻断式错误对话框。选区移动和其他引擎错误仍按原逻辑处理。
- Linux 首次同时启动三个虚拟显示环境，AWT 返回异常内容尺寸，脚本在落笔前停止。改为错开启动，只采用稳定的 950 × 620 内容区。首次撤销建组后点到不透明度数值，画布点击关闭了滑块。复测改点图层行空白处，检查高亮确实切回滤镜层后再落笔。
- Linux 与 Wine64 软件渲染共 30 对截图。专业工作区画布取 [90, 642) × [160, 508)，贴边与悬浮取 [90, 832) × [120, 554)，每对画布取样完全一致。滤镜层连续两次落笔均有提示，切回颜料层后第一笔改变 1,537 个显示像素，撤销恢复。三种布局的滤镜层提示区域均差 2,445 像素。专业工作区内锁定、隐藏、图层组提示各差 983、1,014、1,774 像素。两端提示外框边界相同，文字渲染仍有差异，关闭提示后该区域一致。
- Linux 桌面及共享模块 1,654 项通过，Android 共享宿主 527 项通过。应用 3,008 项通过 2,975 项，跳过 33 项。Wine64 桌面 752 项通过 750 项，跳过两项符号链接测试。Debug、双端便携包、翻译、架构、JNI 与原生符号检查通过。暂缓 lint，未验证原生 Windows、Android 真机、数位笔及硬件渲染。

### 多图层滤镜和嵌套组

- 代码 `50a2794c0`。按主分支 `dae49a3b` 的 PaintViewModelTools.editTargetLayers、PaintingPage、FilterAdjustHUD 和 PaintViewModelFilters 核对。StudioState 按图层 ID 保留勾选。把当前层和勾选层合并，沿桌面自底向上的图层顺序展开分支并去重。编辑器、滤镜分类和最近滤镜共用目标选择逻辑，重调时以当前目标为准。桌面维持可见性和父组锁定保护，Android 入口并无同样的隐藏判断。
- DesktopPixelFilter 逐层采样，空间滤镜复用一个源缓冲。预览经过蒙版、克隆和现有调整层合成。提交前检查所有目标，临时文档内逐层写时复制，最后一次提交。非法目标整批拒绝，空改动保留重做记录。另测 0–255 软选区、透明度锁、曲线、跨瓦片模糊与克隆。
- 两份 720 × 480 ORA，三层分别绘制红绿蓝色块，背景锁定。一份右滑 Green 选中 Red 和 Green，另一份选中 Colors 组，内含 Red 和 Inner 子组，Inner 内 Green 可写、Blue 锁定。用临时绑定 F5 预览高斯模糊后取消，F8 预览反相，F9 按住看原图。确认后一次撤销和一次重做，保存，再框选两层局部按 F7 重复应用。重启后多选清空，单层预览只改 Red，收起 Colors 组仍可同时处理两层。
- Linux 和 Wine64 各保存两份作品，逐层核对 Red 与 Green 的可见像素逐通道反相，透明度不变。Blue 和 Paper 的像素、组结构、选中与锁定标记保持原样。每份合成图均改变 111,412 个像素。清除矩形选区后对比保存时的画布，变化 24,944 个显示像素，x = 146–437，y = 223–321。
- 950 × 620 专业工作区软件渲染，右滑多选 20 对、嵌套组 21 对取样区全部一致。画布取 [90, 642) × [160, 508)，编辑器取 [125, 830) × [110, 510)，选区生效时只取内部 [160, 424) × [235, 314)。全窗口仍有字体与动态选区斜纹等差异。
- Linux 桌面和共享模块 1,662 项、Android 共享宿主 529 项通过。应用 3,008 项通过 2,975 项，跳过 33 项。Wine64 桌面 758 项通过 756 项，跳过两项符号链接测试。Android Debug、双端便携包、翻译、架构、桌面 113 项 JNI 接口、Android 双 ABI 原生符号检查通过。按要求暂缓 lint，原生 Windows、Android 真机、数位笔及硬件渲染待验证。

### 多图层变换与选区

- 代码 `666adb151`。按主分支 `dae49a3b` 的 PaintViewModelTools.editTargetLayers、PaintingPage、ReverieCoreSelectionTools.cpp 和 TransformPanel 对照。当前行与右滑勾选行合并，递归展开组，排除背景、不可写层和受保护的子树。单独编辑蒙版时保留宿主透明度锁。这批验证使用独立预览，后续的画布内变换记录见下节。
- 变换框按目标层非透明范围的并集和选区外框求交。无交集时回到选区，没有选区也没有可见像素时回到画布。所有目标和完整选区共用中心，预览不写历史，提交时检查引擎快照和边界。回归覆盖套索、软边选区、克隆、调整层、蒙版、跨瓦片采样、无效目标和像素变化后的过期提交。
- 用两份 720 × 480 ORA，分别右滑勾选 Red 与 Green、选择含 Inner 子组和锁定 Blue 的 Colors 组。Ctrl+T 显示 410 × 312 内容框，拖动右下角缩小、顺时针旋转 90°，回退旋转后取消。用 V 再次进入并水平镜像，确认后一次撤销、重做和保存。框选两层局部再进入变换，显示 374 × 127 交集，拖动平移并确认。撤销恢复完整选区及图层。重开后临时勾选清空，收起 Colors 组仍可再次镜像两个子层。
- 修正 `d81739e11`。950 × 620 专业工作区中，字体度量使预览容器的高度分别为 446 和 445 像素，取容器中心后使图像、手柄和按下坐标相差半像素。修正前两端缩放预览有 4,084 个取样像素不同。将绘制和事件换算共用的预览原点对齐到整数像素。镜像只改变手柄映射，四条边保持同一绘制顺序，解决负缩放和重开后正缩放在两个底角的 10 个像素差异。
- Linux 和 Windows 便携包（Wine64）各保存两份作品。逐层核对 Red 和 Green 在文档横坐标 [42, 452) 内的镜像结果，Blue、Paper、组结构、活动层和锁定标记均不变。每份合成图改变 111,584 个像素。选区平移并清除选区后对比保存时的画布，变化 21,588 个显示像素，x = 146–477，y = 223–359。
- 软件渲染下，右滑多选 24 对、嵌套组 26 对。修正前 19 对取样区有差异，修正后 50 对取样区逐像素一致。画布取 [90, 642) × [160, 508)，变换预览取 [83, 485) × [181, 449)，选区动画期间取内部 [200, 423) × [280, 308)。整窗仍有字体、按钮高度、动态选区斜纹等差异。
- Linux 桌面和共享模块 1,677 项、Android 共享宿主 533 项通过。应用 3,008 项通过 2,975 项，跳过 33 项。Wine64 桌面 769 项通过 767 项，跳过两项符号链接测试。Android Debug、双端便携包、翻译、架构、桌面 116 项 JNI 接口、Android 双 ABI 原生符号检查通过。按要求暂缓 lint。Linux 虚拟显示器几次启动报告异常窗口边距，几何检查在操作前中止，单独重启并确认客户区尺寸后重测。原生 Windows、Android 真机、数位笔及硬件渲染待验证。

### 画布内标准变换与底部浮条

- 代码 `148872166`、`3fb1d888a`、`435b53461`。对照主分支 `dae49a3b` 的 PaintingPage 和 TransformPanel。Android 与桌面共用 PaintingTransformTools、PaintingTransformFinishActions、PaintingTransformNudge、PaintingTransformFrame 和五语言资源。桌面在原画布上叠加编辑层，手柄和拖动复用视口的平移、缩放、旋转及镜像坐标。专业布局按停靠区裁剪，贴边和悬浮布局按画布实际位置与底栏间距定位。
- CanvasTransformFrameTest 和 StudioCanvasTransformSceneTest 覆盖视口投影、滚轮锚点、中键平移、拖动中异步发布、笔画隔离、失焦恢复、微调、弹窗取消与确认。DesktopSessionTest 验证方向键、Shift、Ctrl+Z、Esc、Enter、过期操作和选区历史。MultiLayerTransformTest 验证 1024 像素跨瓦片预览和上下限。原先 512 像素缩略图造成专业布局微调时未编辑的蓝层边缘也改变，720 × 480 样本右移十像素后的蓝层取样差异从 785 降为 0。超出 1024 的作品仍会缩小预览。
- 使用 950 × 620 窗口，打开含两层可写色块和锁定蓝层的嵌套组。Ctrl+T 进入变换，拖动、撤销、缩小、重置、开启吸附并旋转至 30° 后取消。用 V 再次进入，分别按 Shift+向右方向键和点按微调箭头再撤销。选「翻转 → 水平翻转」，打开数值弹窗并取消，确认浮条变换，撤销、重做、保存，再次进入并退出。
- Linux 与 Windows 便携包（Wine64）软件渲染各运行三种布局。每种布局 26 对，共 78 对取样区逐像素一致。专业画布取 [90, 642) × [160, 508)，另两种布局取 [70, 880) × [120, 508) 避开顶部恢复副本通知，翻转菜单弹出时下边界取 420。数值弹窗预览取 [83, 485) × [181, 449)。另保留整窗截图和差异计数，浮条文字、按钮和临时通知仍有差异。Linux 虚拟窗口边距异常的启动样本重跑，最终均核对窗口尺寸。
- 取红色色块直边估算吸附后的角度，三种布局均在 29.95° 至 30.00° 之间。6 份 ORA 逐层检查 Red 和 Green 在横坐标 [42, 452) 内的水平镜像结果，Blue、Paper、组结构和选中、锁定标志保持原样，每份合成图变化 111,584 个像素。
- 本批测试时桌面「标准」按钮直接打开数值弹窗，旋转后的下方手柄可能被浮条遮住。后续浮条拖动与模式菜单验证见下两节。未验证原生 Windows、Android 真机、数位笔和硬件渲染。
- Linux 桌面和共享模块 1,688 项、Android 共享宿主 538 项通过。应用 3,008 项通过 2,975 项，跳过 33 项。Wine64 桌面 771 项通过 769 项，跳过两项符号链接测试。Android Debug、双端便携包、翻译、架构、桌面 116 项 JNI 和 Android 双 ABI 符号检查通过。按要求暂缓 lint。

### 底部工具浮条的拖动、靠边与模糊

- 代码 `7103fbb96`、`f193a50cb`。对照主分支 `dae49a3b` 的 `ToolFloatPanel`、`FloatingEdgeAnchorEffect`、`FloatingWindowClamp` 和 `Glass.popupStyle`。Android 与桌面共用浮条拖动和靠边逻辑。桌面使用 RevoUI 弹出面板的模糊半径和噪点参数，场景测试验证开关、透明度和浮条外区域不受影响。
- Ctrl+T 进入嵌套组变换，吸附旋转 30°，从「完成」拖开浮条，窗口由 950 × 620 放大到 1070 × 700 再缩回。专业画布右侧停靠栏增宽 4 像素，浮条右移 116 像素，贴边与悬浮右移 120 像素。三种布局中浮条纵坐标均保持不变，缩回后位置复原。
- 拖动原先被遮住的右下角缩小选中内容。点按移位后的重置，把浮条推到右侧极限，再用露出的部分拖回并取消。48 dp 拖动范围包含 12 dp 内边距，测试密度下可见背景宽 36 像素。按 V 再次进入，拖动浮条后按 Shift+向右方向键，点按移位后的完成，撤销、重做、保存并重新进入。
- Linux 与 Windows 便携包（Wine64）软件渲染各运行三种布局，每种布局 21 对。专业画布取 [90, 642) × [223, 506)，贴边与悬浮取 [70, 880) × [223, 506)。放大时分别取 [94, 749) 或 [70, 1000) × [222, 590)。54 对取样区逐像素一致，另 9 对差异集中在浮条标签行，整窗还有面板字体和临时通知差异。六份 ORA 中 Red、Green 均精确向右移动 10 个像素，Blue、Paper、分组、选中和锁定状态未变，每份合成图变化 12,480 个像素。
- Linux 贴边布局初次启动时虚拟窗口上报无效尺寸，重新启动后尺寸正常。Wine64 贴边布局首次放大窗口时 Windows Temurin 17.0.21.1 的 C1 编译线程在 `jvm.dll` 中发生访问异常，同一包新目录重跑通过。保留崩溃日志，原因待查。未验证原生 Windows、Android 真机、数位笔及硬件渲染。
- Linux 和共享模块 1,694 项、Android 共享宿主 541 项通过。应用 3,008 项中通过 2,975 项，跳过 33 项。Wine64 桌面 771 项中通过 769 项，跳过两项符号链接测试。Android Debug、双端便携包、翻译、架构、桌面 116 项 JNI、Android 双 ABI 符号与依赖检查通过。按要求暂缓 lint。

### 自由变换与标准模式的角点比例

- 代码 `edbbf17e6`、`4b14aa73d`。对照主分支 `dae49a3b` 的 `TransformPanel`、`TransformState.reset` 和 `CanvasTouchViewToolGesture`。共用 `TransformMode`、五语图标文案、`PaintingToolBubbleDropdown` 与 `transformScaleFactors`。桌面在模式菜单末尾保留「数值输入」，透视、扭曲和操控变形尚未迁移。
- 修正标准模式拖动边柄后角点也跟着解锁的问题。画布缩放约束由变换模式决定，数值弹窗仍独立管理宽高联动。切换模式不改动预览、不插入撤销步骤。重置回到标准模式，清空本次草稿历史。
- 在 950 × 620 的三种布局中对 720 × 480 嵌套组操作。Ctrl+T 进入标准，选择自由，拖右下角把宽度缩至约 50%、高度缩至约 75%。切回标准继续缩小，分两次撤销。再拖右边柄至约 60% 宽，拖角点保持新比例。重置后再次选择自由并缩小，进入数值输入后取消，确认、撤销、重做、保存，再次进入并退出。
- Linux 与 Windows 便携包（Wine64）软件渲染各跑三种布局，每种 25 对。专业取 [90, 642) × [160, 508)，另两种布局取 [70, 880) × [120, 508)，模式菜单展开时下边界取 386。数值弹窗预览取 [83, 485) × [181, 449)。75 对取样区逐像素一致。另检查菜单展开与选中状态、角点和边柄的实测缩放、撤销和重置。整窗仍有字体与临时通知差异。Linux 贴边布局首次上报无效窗口尺寸，重新启动后通过。
- 逐层检查六份 ORA。每种布局两端的四个图层及合成图像素完全一致，组结构、选中状态、锁定蓝层和背景均保留。不同布局的适配缩放不同，拖动落点按屏幕像素取整。相对原图，专业合成图变化 78,922 个像素，贴边与悬浮各变化 78,824 个像素。
- Linux 与共享模块 1,697 项、Android 共享宿主 541 项通过。应用 3,008 项中通过 2,975 项，跳过 33 项。Wine64 桌面 771 项中通过 769 项，跳过两项符号链接测试。Android Debug、双端标准包与便携包、翻译、架构、桌面 116 项 JNI、Android 双 ABI 符号与依赖检查通过。未验证原生 Windows、Android 真机、数位笔及硬件渲染。按要求暂缓 lint。

### 选区复制和剪切后直接变换

- 代码 `a5b807237`、`64ffb9eb3`、`e48b6e025`。对照主分支 `dae49a3b` 的 `SelectionToolbar`、`PaintViewModelTransform` 和 `PaintingPage`。复用选区工具栏、画布变换浮条、手柄和通知。原层复制保留源像素，剪切移走源像素，取消保留原选区。到新层时先建层并清除旧多选，取消变换仍保留新层。单独选择移动工具仍可直接拖动。
- 选区模式按蒙版覆盖与像素不透明度共同确定变换框。空选区和套索空洞不会回退为整层。原层确认后连同解除选区一起记录历史。新层插入与变换各占一步。JNI 测试覆盖羽化、多层、半透明重叠、无位移、失效边界及撤销重做。会话测试覆盖过期回调、Esc 取消、重复按键、空像素、已有多选、套索和普通移动工具。
- 950 × 620 窗口打开 720 × 480 的四层作品，当前层为 Red。按 M 框选红层，复制到当前图层，拖动后按 Esc。再次复制并点完成后撤销。剪切到当前图层，拖动后按 Enter，再撤销。复制到新图层，按 Esc 并撤销建层。最后剪切到新层并移动，两次撤销、两次重做后保存 ORA。
- 首次实测发现 Compose 未替换 Android 的 `%d` 占位符。五语改用 `%1$d` 后重跑，核对真实保存的图层名为「选区 4」。六份作品中原层均从 [69, 143) × [169, 275) 剪下 7,844 个像素，新层不透明度总量等于这 7,844 个不透明像素。专业与另两种布局的水平移动分别为 128 和 187 个屏幕像素，对应文档亚像素位置不同，边缘透明度因此不同。各布局分别比较两端的五个图层和合成图。同一布局下五个图层和合成图均逐像素一致，各份合成图相对原作变化 15,794 个像素。
- Linux 与 Windows 便携包（Wine64）软件渲染，专业、贴边、悬浮各 26 对。专业画布取 [90, 642) × [165, 506)，另两种布局取 [70, 880) × [120, 506)，菜单打开时下边界取 348。68 对取样区一致，另 10 对仅出现在显示选区的步骤。活动选区外的斜纹和边界随时间变化，向内缩 4 像素后选框内部逐像素一致。整窗仍有文字和临时通知差异。
- 专业布局另取 16 对。在红层框住仅下方蓝层有内容的区域，原层复制和剪切到新层均显示空像素提示，不建层、不丢选区。再选取红色区域，在原层复制并从中心放大，确认后显示重合提示，撤销并取消选择后回到原图。两端各 16 张截图中 11 对取样区相同，其余 5 对仍为选区覆盖动画。原始文件字节不变。
- Linux 与共享模块 1,706 项、Android 共享宿主 542 项通过。应用 3,008 项中通过 2,975 项，跳过 33 项。Wine64 桌面 777 项中通过 775 项，跳过两项符号链接测试。Linux 回归中首页水彩背景动画测试一次读到相同画面，独立重复 20 次及完整桌面重跑均通过。保留失败报告，尚未确定原因。
- Android Debug、双端标准包与便携包、翻译、架构、桌面 116 项 JNI 描述符与导出、Android 双 ABI 符号和依赖检查通过。未验证原生 Windows、Android 真机、数位笔和硬件渲染。按要求暂缓 lint。

### 原画布上的滤镜预览与手势

- 代码 `9166227e3`、`7145d8afa`。按主分支 `dae49a3b` 的 PaintingPage、FilterAdjustHUD 与 CanvasTouchViewTouchDispatch 对照。滤镜层和像素操作共用画布编辑会话、玻璃效果、面板透明度、顶栏 18 dp 与底部浮栏避让。滤镜库、精确数值和渐变子窗口仍独立接收输入。
- 专业工作区以 720 × 480 四层 ORA 验证镜像、滚轮、中键平移与 Shift 加中键旋转。横拖反相强度到 82%，长按和按键各对比一次，Esc 放弃后继续在同一视口调整 HSV。展开和收起参数，应用色相 +85°，撤销后重调、重置并放弃，再重复应用并保存。
- 在 1440 × 960 三层 ORA 中从图层设置把高斯模糊半径调至 31 px。长按对比临时隐藏整个滤镜层。平移和缩放后放弃，再把同一层换成反相，撤销、重做、保存并重新进入调节。长边超过 1024 的预览会缩小，这份样例预览为 1024 × 682，应用时仍按文档原尺寸计算。
- 新增 Compose 场景验证预览发布时持续调值、视口锁与双指、失焦与 Esc、退出后落笔坐标、旋转后单瓦片与预览边缘。首次中键事件丢了 30 px，修正后发现连续旋转把 25° 累加为 40°。改用上一事件的坐标差后原断言通过。Linux 虚拟显示出现过异常客户区尺寸，操作前中止并重启，取稳定的 950 × 620 截图。
- Linux 和 Wine64 均按 950 × 620、软件渲染取样。专业工作区取 [75, 660) × [140, 526)，贴边和悬浮取 [90, 854) × [118, 506)。两种非专业布局各 11 对，覆盖反相调到 80%、长按对比、中键与滚轮、快捷键对比、取消和曲线入口。取消后逐字节核对测试作品未变。
- Wine64 首轮的 AWT 事件记录显示，Shift 在中键按下前已经释放。单次发送两格滚轮的缩放量也与 Linux 不同。隔离显示器上按住 Shift 并确认按下和释放，分两次各发一格滚轮后，67 对截图中 65 对取样区逐像素一致。另两对差异在展开的 HSV 参数（13,995 像素）与滤镜库边缘（222 像素）。整窗均有字体和控件渲染差异。两份保存作品各自的合成图在两端逐像素一致。
- 在每一端单独比较时，22° 旋转下的单图预览与分块画布在纸张上边缘有 13 个像素的裁剪差异。色相应用和重复应用均只改变 Red 层 55,706 个像素，透明度和其余三层不变。替换高斯模糊时图层参数从 `02100000` 变为 `06640000`，原有图层像素不变，合成图变化 1,382,391 个像素。超过预览上限的作品在精细笔触处可见缩采样差异。
- Linux 与共享模块 1,712 项、Android 共享宿主 542 项通过。应用 3,008 项中通过 2,975 项，跳过 33 项。Wine64 桌面 778 项中通过 776 项，跳过两项符号链接测试。Android Debug、双端标准包和便携包、翻译、架构、桌面 116 项 JNI 描述符与导出、Android 双 ABI 符号和依赖检查通过。未运行 lint。原生 Windows、Android 真机、数位笔与硬件渲染仍待验证。

### 动态蒙版笔尖

- 代码 `32169c8f1`、`0916c2551`、`d202eb72f`。对照主分支 `dae49a3b` 的 BrushStudioPage 和 PaintViewModelBrushIO。沿用双重画笔、副笔尖贴图库和导入反馈，普通桌面版可读取一维 GIH 的顺序、随机和压力选帧。独立印章与主笔尖的格式不变。
- 检查内置 102 个 GIH，共 733 个 GBR 帧，89 个随机、10 个顺序、3 个按压力选帧。`fairy-dust.gih` 声明四帧只有一帧，普通版排除该文件。其余 101 个逐个加载并落笔。包括 `A_bamboo-leaves.gih` 的序列长度大于帧数、`G_Sparks.gih` 的混合尺寸和 `RGBA anim 01.gih` 的全透明帧。
- 以 1440 × 960 双层 ORA 验证，专业布局，直径 64 px，副笔尖比例 100%，间距 110%。从圆环 GBR 换成三帧 GIH，故意截断另一文件后导入，检查错误提示、原选择和磁盘副本。试画板清除旧笔迹，原作品保持。画布落笔、撤销、重做、保存、重启，检查恢复后落笔与撤销。
- 三帧各含一个 18 × 6 的矩形，中心依次在上、中、下。顺序、随机和鼠标满压三组均为 16 个印点，各改变 8,512 个透明度像素。首帧透明样例的缩略图取第二帧，试画四个位置留下两个印点，保存图层留下十个印点，改变 5,320 个透明度像素。压力阈值另以合成输入验证。素材重启、内容去重和归档校验通过。当前机器未启用可选的 Linux Krita 后端，依赖该后端的完整 .revquill 往返用例提前返回。
- Linux 与 Windows 便携包（Wine64）软件渲染均用 950 × 620 窗口。58 对截图中，试画区 [582, 913) × [155, 472) 和画布区 [90, 642) × [160, 526) 共 37 对逐像素一致。其余 21 对取工作台和选择器全窗，存在字体、行距和控件位置差异。四组保存的 ORA 逐层核对，像素全部一致。首帧透明样例使用含预览修复的包，其余三组使用修复前的包。
- Wine64 首次在第二次导入时停在空白文件列表，185 秒超时。延长测试驱动中打开选择器后的等待并增加线程记录，新目录重跑通过，停顿原因未确认。Linux 和共享模块 1,729 项、Android 共享宿主 549 项通过。应用单测通过 2,975 项，跳过 33 项。Wine64 桌面 788 项中通过 786 项，符号链接条件跳过两项。Android Debug、双端便携包、翻译、架构、116 项桌面 JNI、Android 双 ABI 导出及依赖通过。暂缓 lint，未验证原生 Windows、Android 真机、数位笔或硬件渲染。

### 四点透视与嵌套图层

- 代码 `ee4b0fe44`、`543f63d39`。只读核对 GitHub main 仍为 `dae49a3b`。对照 TransformPanel、TransformState、CanvasTouchViewToolGesture、CanvasTransformOverlay 和 PaintingPage。共享模式菜单、主线图标和五语文案，四个 8 dp 圆柄取 18 dp 内最近的角。整体移动支持吸附，拖角点独立调整。原层复制隐藏透视，普通变换、剪切与新层可用。透视期间隐藏桌面仿射数值弹窗。
- 桌面限制凸四边形，拒绝无穷坐标、重边和交叉。旋转菜单也会转动透视的四个角，主线该菜单只改仿射角度。跨透视和仿射的草稿撤销会恢复对应控制框。标准与自由间仍保留当前模式。JNI 校验脚本补充 `FloatArray?` 到 `jfloatArray` 的映射，编译后的描述符仍逐项核对。
- 预览与提交共用逆投影。以四条边裁剪画布上的有效区域，在平滑模式下逐像素计算边缘覆盖。整像素平移保持选区形状。测试覆盖镜像绕序、软边与空洞、选区延伸过消失线、跨层剪切、过期目标拒绝、变换失焦和预览发布期间连续拖动。
- 950 × 620 软件渲染，三种布局各 22 对。打开 720 × 480 的嵌套图层组 ORA，依次拉动左上和右下角，整体平移、方向键微调、逐次撤销、重置、再次变形、确认、撤销、重做、保存并重新进入。独立用四角坐标求逆投影，避开颜色边缘核对 Red 和 Green 两层。专业布局各改变 26,388 和 20,105 个像素，检查 685,792 个稳定像素。贴边和悬浮各改变 26,202 和 19,901 个像素，检查 685,769 个稳定像素。各组独立核对均无偏差。Blue、Paper、分组和选中状态保持。
- Linux 与 Windows 便携包（Wine64）共 66 对截图。专业画布取 [90, 642) × [160, 508)，贴边和悬浮取 [70, 880) × [120, 508)。60 对取样区逐像素一致。6 对展开模式菜单的截图各有 984 个差异像素，整窗还有字体与控件渲染差异。三份保存作品的四层像素与合成图分别在两端完全一致。
- 专项测试 210 项通过。全量 Linux 和共享模块 1,744 项、Android 共享宿主 555 项通过。应用 3,008 项中通过 2,975 项，跳过 33 项。Wine64 桌面 795 项中通过 793 项，跳过两项符号链接用例。Android Debug 和两端便携包、翻译、架构、116 项桌面 JNI、Android 双 ABI 导出及依赖检查通过。按要求暂缓 lint。尚无原生 Windows、Android 真机、数位笔或硬件渲染对照。

### 变换框随底图亮度切换描边

- 对照 Android 主线 dae49a3b 的 TransformFrameContrast。桌面 98ae9cddf 复用 crosshairContrastMatrix，把画布网格、作品和预览录在同一显示列表，在框边重绘。场景测试覆盖镜像、旋转、透视、连续更新、2 倍密度及 1.5 倍密度的数值输入弹窗。
- 在专业、贴边和悬浮布局各打开同一份 720 × 480 分层 ORA。上边从左到右横跨深色、浅色、红、绿和透明棋盘格。对照未画框的截图，逐带测量 7 行像素内的覆盖量。两端依次呈白、黑、白、黑、白。1 倍密度下常态和松开为 1.001 至 1.005 像素，按住与下拖为 2.001 至 2.005 像素。另测旋转、撤销、数值输入、透视、提交、撤销重做、保存与重新进入。Linux 虚拟显示器在窗口尺寸未稳定时会报错，舍弃这些运行，仅采集内容区稳定为 950 × 620 的结果。
- Linux 与 Windows 便携包（Wine64）软件渲染共 69 对截图。专业取 [90, 642) × [160, 508)，贴边、悬浮取 [70, 880) × [120, 508)。60 对逐像素一致，6 对菜单各差 984 个像素，数值弹窗专业差 9,498 个像素，贴边和悬浮各差 21,514 个像素。平台字体和布局仍有差异。三组保存作品的各层和合成图两端一致。以独立逆投影验证 5 × 5 邻域同色的像素，专业检查 683,058 个，贴边和悬浮各 683,032 个，均无偏差。
- 106 项专项通过。全量 Linux 和共享模块 1,748 项、Android 共享宿主 555 项通过，应用通过 2,975 项，跳过 33 项。Wine64 桌面通过 793 项，因符号链接限制跳过 2 项。Android Debug、两端便携包、翻译、架构、116 项桌面 JNI 及 Android 双 ABI 导出和依赖检查通过。暂缓 lint，未验证原生 Windows、Android 真机和硬件渲染。

### 十六点网格扭曲

- 对照 Android 主线 dae49a3b 的 TransformState、TransformPanel 和 CanvasTransformOverlay。桌面 e126a8e9c 与 0b3c99b66 共用主线刚性移动最小二乘算法 MlsWarp、图标和五种语言文案。4 × 4 个控制点按原始像素外框排列，拖动内点或边点只移动当前点，在其他位置可整体移动。原层复制仍只提供标准、自由两种模式。
- 桌面把控制区域细分为 21 × 21 格，逐三角形反算选区与图层采样位置。软选区超出控制框的部分另加采样条带。预览和确认复用同一采样逻辑。Android 提交使用 Krita 的 KisWarpTransformWorker，桌面使用内建光栅引擎，折叠区按较晚绘制的三角形取样，边缘插值尚未与 Android 真机逐像素核对。
- 两端在三种布局各打开 720 × 480 的嵌套组 ORA。拖动第六和第十一个控制点，整体平移、微调、逐次撤销、重置，重新扭曲后确认、撤销、重做、保存和再次进入。用复数形式的刚性拟合独立计算网格，以重心坐标反算来源像素。视口按 CanvasFit 的 0.88 比例计算，不提前舍入宽度。专业布局 Red、Green 各改变 3,819 和 4,115 个像素，检查 685,917 个稳定像素。贴边和悬浮各改变 3,810 和 4,112 个像素，分别检查 685,915 个稳定像素。全部吻合。锁定的 Blue、Paper 和分组结构保持原样。
- 950 × 620 软件渲染，Linux 与 Windows 便携包（Wine64）共 66 对截图。专业取 [90, 642) × [160, 508)，贴边、悬浮取 [70, 880) × [120, 508)。60 对取样区逐像素一致，6 对模式菜单各差 1,174 个像素。窗口其余部分仍有字体和控件渲染差异。两端三份 ORA 的四层像素和合成图分别完全一致。Linux 首次贴边操作期间 Gradle 刷新安装目录，运行进程无法再加载 TransformDraft 的类。该次及窗口尺寸异常的运行均不采样。最终三组均在独立安装副本上重新执行。
- 228 项专项通过。Linux 和共享模块 1,762 项、Android 共享宿主 562 项通过，应用通过 2,975 项，跳过 33 项。Wine64 通过 799 项，因符号链接限制跳过 2 项。Android Debug、两端便携包、翻译、架构、116 项桌面 JNI、Android 双 ABI 导出与依赖检查通过。暂缓 lint，未验证原生 Windows、Android 真机和硬件渲染。

### 操控变形与图钉

- 对照 Android 主线 dae49a3b 的 TransformPanel、CanvasTouchViewToolGesture、CanvasTransformOverlay 和 ReverieCorePuppet。桌面 aaa53267e 与 0fdac3ecc 复用 PuppetWarpEngine、PuppetWarpGeometry、图钉模型与浮条控件。重载密度或移动图钉时，只有画面和网格属于同一次求解，才能在变形后的轮廓上再放图钉。选中的图钉可拖动、旋转、前移、后移、删除和撤销。
- 950 × 620 软件渲染，嵌套组 ORA 含两个可编辑的独立轮廓，一个锁定层和白底。三种布局均显示和隐藏网格、选高密度、在红色轮廓上放两个图钉、拖动第二钉、旋转、撤销、前移、后移、删除、恢复、提交、撤销重做、保存及再次进入。操作脚本按选中图钉后浮条的实际宽度定位，首次误按取消的校准记录未计入。
- 单独提取主线 dae49a3b 的 PuppetWarpEngine.h，仅用相同整数矩形接口替代 Qt 头依赖。在 Linux 以相同轮廓、密度 2、外扩 5 像素及图钉文档坐标执行 12 轮求解，用主线 rasterizeToBgra 输出参照。网格为 460 个顶点和 774 个三角形。专业布局画布视口中心为 (366, 344.5)，贴边与悬浮为 (475, 310)。专业布局 Red 图层改变 26,960 个像素，贴边、悬浮各改变 27,595 个。六份作品的 Red 透明度和可见颜色分别与参照完全一致。未放置图钉的 Green、锁定的 Blue、Paper、分组和选中状态保持原样。
- Linux 与 Windows 便携包（Wine64）共 66 对截图，专业取 [90, 642) × [160, 508)，贴边、悬浮取 [70, 880) × [120, 508)。60 对取样区逐像素一致，模式菜单三对各差 1,594 个像素，密度菜单三对各差 655 个像素。整窗有字体和控件渲染差异。三份保存作品两端逐层及合成像素分别一致。
- 本轮 245 项专项通过。最终全量 Linux 与共享模块 1,779 项、Android 共享宿主 570 项通过，应用通过 2,975 项，跳过 33 项。Wine64 通过 806 项，符号链接相关用例跳过 2 项。Android Debug、两端便携包、翻译、架构、116 项桌面 JNI、Android 双 ABI 导出与依赖检查通过。Android 使用预编译库，新增的矩形适配与复杂度上限仅在桌面启用。暂缓 lint。
- 桌面预览和提交都从静止网格求解 12 轮，Android 预览采用 6 轮、提交 12 轮。当前参照只验证这份作品的静止起算结果，未覆盖 Android 真机逐帧表现、原生 Windows、硬件渲染或手写笔。桌面至多支持 256 个图钉，轮廓采样点超过 8,192、顶点超过 4,096 或三角形超过 8,192 时不提供网格，极端重叠也可能拒绝变形。

### 混合涂抹与透明边缘

- 对照主线 dae49a3b 的 PaintViewModelTools、ToolRail、AllToolsPanel、ReverieCoreStroke 和 k)_Blender_Basic 预设。桌面 29a80d7b6 与 44d07dbca 接入独立的混合涂抹工具，沿用工具图标和快捷键 S。未自定义的固定工具与主线一致，已设置的顺序保留。再次点击涂抹会打开笔刷面板。普通画笔与内建涂抹分别记忆直径、不透明度和流量。切回画笔后保留画笔预设。
- 普通光栅版按主线预设的 10% 笔距、0.41 局部取样半径、半径一半的羽化和三组压感控制点近似计算。每个对称分支保留独立取色数据，透明度和颜色一起插值。单击不落色，拖动取样当前绘画层。另测取消、分批输入、流量和压力、透明度锁、选区、镜像、试画板与作品各自的撤销。启用可选 Krita 后才可加载原始 KPP。当前机器未启用该后端，未验证真实 KPP 的预设切换和笔触差异。
- 950 × 620，720 × 480 双层 ORA，画笔 22 像素，涂抹 72 像素，前景纯绿，关闭速度模拟。S 切换后先单击，再把红色拖到蓝色上，撤销重做。第二笔从红色拖向透明处，撤销重做、按 B 和 S 来回切换后保存。专业布局改变了 16,005 个像素，其中蓝色区域 6,715 个像素的红通道超过 40，透明区域 7,438 个像素产生覆盖。贴边和悬浮分别改变 15,973 个，对应的计数为 6,708 和 7,426。绘画层所有可见像素的绿色通道均未超过原图的最大值 79，底纸逐像素保持，退出后偏好仍分别记为 22 和 72。
- Linux 与 Windows 便携包（Wine64）三种布局共 39 对截图，专业取 [90, 642) × [160, 508)，贴边、悬浮取 [70, 880) × [120, 508)。39 对取样区逐像素一致。整窗受控件与字体影响，差异范围 77 至 14,268 像素。保存作品逐层及合成图的像素在两端分别完全一致。
- 326 项专项通过。全量初次执行时填充场景点击差值后仍为正常，独立运行 18 次未重现。a29b993ec 在读取弹出菜单坐标前推进场景时钟，保留指针输入和原断言，连续 36 次及全量复测通过。Linux 与共享模块 1,796 项、Android 共享宿主 574 项通过，应用通过 2,975 项，跳过 33 项。Wine64 通过 817 项，因符号链接限制跳过 2 项。Android Debug、两端便携包、翻译、架构、116 项桌面 JNI、Android 双 ABI 导出与依赖检查通过。暂缓 lint。原生 Windows、Android 真机、数位笔和硬件渲染待核对。

### 文字项、图层历史和重新打开

- 对照主线 dae49a3b 的 PaintViewModelTypography、PaintViewModelProjects、TextLayerHitPolicy、TypographySnap 和 TypographyEngine。75d961627 共用 21 个文字字段、命中范围、磁吸与项目编解码。fc645dca3 共用竖排分列和基线计算，扩展汉字及 emoji 的 UTF-16 代理对占一个字格。d0af617cc 把文字项和光栅投影纳入同一次图层提交。
- 桌面 REVP 按包含底纸的物理下标与名称绑定文字，兼容旧版单项格式。旧记录缺少下标时仅采用唯一匹配。Android 主线按名称查找时，同名层仍可能选错。本分支后续修复见下一节，真机跨端重开待验证。ORA 的 reverie:text-items 保存可编辑字段，其他读取器仍可使用各层 PNG。未知字段、重复 ID 和非法布局不进入桌面历史。每层至多 32 项，单项正文至多 4,096 个 UTF-16 单元。
- DesktopTextLayerTest 通过真实 JNI、DocumentFiles 和 RecoveryStore 在 2 × 2 透明画布写入同名图层，包含中英文、换行、补充平面字符和第二个旋转竖排对象。使用已知像素数组隔离字形绘制影响。关闭后分别打开 REVP、ORA 和恢复副本，核对内容与图层像素，再改一次并撤销。首次实测发现只有文字扩展时 ORA 命名空间落在图层上，触发另存保护。修正为根节点声明，补充纯文字扩展回归，原有未知属性保护保留。
- 另测同像素的文字变更、过时提交、复制分组后独立 ID、锁与蒙版、栅格化、清空最后一个文字项和逐次撤销重做。带可编辑文字的文档暂时限制全画布几何变更，文字层需要先栅格化再执行像素级变换和合并。当时只验证文档读写与历史，界面实测见下一节。
- Linux 与共享模块 1,823 项、Android 共享宿主 586 项通过，应用通过 2,975 项，跳过 33 项。Wine64 通过 821 项，两项符号链接用例跳过。Android Debug、两端便携包、翻译、架构、118 项桌面 JNI、Android 双 ABI 导出与依赖检查通过。暂缓 lint。这里验证的是文档读写与历史，未做文字界面截图对照。

### 文字输入、旋转与同层编辑

- 对照 Android dae49a3b 的 TypographyPanel、FontPickerDialog、TypographyEngine、PaintViewModelTypography 和 PaintViewModelProjects。S StudioTypographyPanel 和 StudioTextFontDialog 沿用 RevoUI 主题、原工具面板与五套语言资源。S StudioTypography、StudioTextGesture 和 StudioTextOverlay 负责选择、移动、缩放文字框、旋转与吸附。图层详情可继续编辑单项、追加、删除或栅格化。
- D DesktopTypography（8553b2284）以 Java2D 排版，共用竖排分列算法及内置霞鹜文楷。预览通过独立栈合成，不写实时图层。D DesktopFontStore（0b037748b）按文件内容标识导入字体。9b9f947e8 共用历史字体名映射，桌面只从本地目录解析 ID，不按外部作品给出的路径打开文件。换设备后缺少同一字体时保留投影，实际编辑会重新排版。
- Windows x64 便携包在 Wine64、Linux x64 在 Xvfb 下分别用 Robot 操作专业、贴边、悬浮布局，窗口 950 × 620，软件渲染。打开带底纸和 Ink 的 720 × 480 ORA，按 T 输入 kmp，Ctrl+Enter、撤销、重做，旋转后取消，拖动 50 × 60 窗口像素后确认并保存。在同层输入 ui，焦点仍在输入框时按 Ctrl+S。
- 共 45 组截图，专业画布取样 [91,642) × [160,452)，其余两种取 [75,880) × [118,422)。42 组取样区一致。差异出现在空文本提示，专业差 3,588 像素，贴边和悬浮各差 6,310。全窗口每组差 77 至 19,126 像素。六份作品的原图层均未改变，文字层各有 1,394 个可见像素，kmp 占 998，ui 占 396。按布局比较，除随机 ID 外文字项一致，文字层与合成图逐像素一致。
- 字体导入窗口测试在两端分别打开 Swing 文件选择器，依次提交错误扩展名、损坏的 TTF、有效的 DejaVu Sans Mono。脚本在选择器中设置测试文件并触发确认。前两步保留字体选择面板，最后选中导入的字体。11 组画布取样 [115,635) × [155,425) 中 6 组一致，差异出现在提示和字体面板。检查两份 ORA，均只保存基于内容的字体 ID，无外部路径，文字层各 1,257 个可见像素，文字层与合成图逐像素一致。
- Wine64 首次提交第二个测试文件时卡住，等待选择器显示稳定后重跑通过。贴边布局有一次 Windows JRE 在载入 BasicTextField 的类时崩溃，保留错误日志，未修改程序后再跑通过。两处仍需原生 Windows 复测。
- 653e9eeb7 修正系统字体回退。Wine64 包内 JRE 的逻辑等宽体对 kmp 返回三个字形 0，实际枚举的 DejaVu Sans Mono 能提供字形。桌面先检查逻辑字体能否显示基本拉丁字符，再按类别寻找可用的本机字体，保留内置字体兜底。
- 两端实窗输入 kmp，切到等宽体，Esc 关闭并重开后仍保持选中。切回内置字体，测试方向、字号、颜色的打开与退出，选从右到左竖排后确认、保存。21 组取样 [115,635) × [155,425) 中 8 组一致。等宽预览差 2,548 像素，提示及各弹窗差 248 至 36,649 像素。切回内置字体的画布、竖排预览、确认、保存均一致。解包两份 ORA，竖排方向正确，各 998 个可见文字像素，文字层和合成图逐像素一致。
- 仍有平台差异。Android 使用 StaticLayout 和 Bitmap，桌面直接在 Java2D 上旋转文字。系统字体、字距、长行换行、抗锯齿与输入法尚未做真机同屏对照。整图几何操作仍需要先栅格化文字。

### 纹理与蒙版笔尖的迟到回调和无损 WebP

- 素材导入在后台读取文件。此前等待时手选另一项或关窗，旧回调仍可能重新选中刚导入的素材。S PaintingPatternPicker 和 PaintingMaskTips 在关闭选择器或离开组合时取消旧回调对选择和提示的影响。已入库的素材仍保留。PaintingPanelSceneTest 用纹理、主笔尖、蒙版副笔尖分别验证关闭后重开、点选其他素材、乱序返回及忙时重复点击。
- D DesktopBrushAssets 复用 FlatImageReader，验证单块 VP8L 后按笔刷长边上限采样，再归一为 PNG。DesktopBrushAssetsTest 从作品导出实际 WebP，分别导入纹理和笔尖，移除测试源文件后重建素材库，核对低透明度颜色和副笔尖蒙版。3,000 × 16 样本采样至 1,500 × 8。拒绝 VP8X 和截断文件后原素材仍可恢复。扩展格式、有损和动画不在支持范围。

### 剪贴板、粘贴变换与动画帧显示

- 桌面代码 28cd91d45。对照 Android dae49a3b 的 PaintViewModelClipboard 和画布变换入口。D DesktopClipboard 仅在用户执行复制或剪切时替换系统图片。复制前裁去透明边缘，空白选区和禁止剪切的图层不覆盖原剪贴板。写入失败时不清图层。应用内保留坐标，其他应用能取标准图片。外部图片按选区或画布放置，优先保证放得下的图片在进入变换前不被裁掉。大于画布的方向仍会居中裁切。Android 使用文档内剪贴板。
- S StudioCanvasTransform 与 D DesktopSession 在普通绘画层先暂存独立像素，确认才合成，选区覆盖率只进入一次。Esc、切层和文档变更释放临时数据。锁定层等不可直接编辑的目标先在根级新增粘贴层，进入普通变换，取消保留该层。StudioActionToast 复用原有画布提示，仅在实际建层时显示新图层文案。
- StudioCanvasTransformSceneTest 覆盖未移动和回到初始位置时的画布渲染。DesktopClipboardTest、DesktopSessionTest 和 DesktopClipboardTransformTest 验证低透明度、羽化、右下角、跨文档、写入失败、取消、整步撤销重做、仿射、透视、网格和操控变形。DesktopTransformFrameProjectionTest 用不透明顶层遮住活动层，比对独显和洋葱皮模式的预览与提交结果，并验证不改变实时瓦片缓存。两条路径共用 FrameView 的图层顺序和着色计算。
- Linux 与 Wine64 各在独立窗口中画一笔，保存、剪切、再保存空层，原位粘贴后按 Esc，重新粘贴并按 12 次 Shift + →，确认、撤销、重做、保存。两端各取 13 帧，画布区域 [95,580) × [160,405) 逐像素一致，全窗口仍有 14,239 或 15,454 个像素不同。初始预览避开变换框和中心标记的笔迹取样与原稿一致。解包确认中间画层全透明，最终画层 2,729 个可见像素，与原稿整层右移 120 像素完全一致，纸层不变，两端画层和合成图一致。

### 自由加折线的首笔闭合

- 桌面代码 259b9caca。对照 Android dae49a3b 的 CanvasTouchViewToolGesture。此前 LassoDraft.release 在当前笔画计入已提交顶点之前调用 finish，首笔闭环传出空数组。已有至少三个顶点时保留原有轮廓，其余情况先记录本段再判断闭合。LassoDraftTest 新增六项，覆盖首笔、已有一到三个点、吸附边界、超出半径、取消与超限。
- 实窗使用 950 × 620 的中文专业布局，画布 720 × 480，预设套索子模式「自由＋折线」。按下 (205,240)，拖过 (403,240)、(403,365)、(205,365)，在 (208,242) 抬起。切到填充后点击 (285,280)，撤销、重做、取消选择并保存。Linux 修复前检查 ORA，整层 345,600 个像素全被涂蓝。修复后 Linux 与 Wine64 各填充 40,733 个像素，选区外透明，纸层不变。两端画层和合成图逐像素一致。
- 10 组截图，区域 [111,519) × [195,409) 有 8 组一致。拖动中相差 21,673 像素，刚闭合相差 13,878 像素，切换到填充、填色、撤销、重做、取消选择和保存时均一致。选区预览的动态纹理还需进一步核对。

### 本轮验证范围

- 28cd91d45 的 Linux 与共享模块 1,891 项、Android 共享宿主 601 项通过。应用通过 2,980 项，跳过 33 项。Windows x64 便携包在 Wine64 下通过 853 项，3 项因无法创建符号链接而跳过。启用 JNI 检查时，Windows JRE 的字体排版和 FreeType 调用有警告，保留原日志。
- Android Debug、Linux 和 Windows 普通包及便携包均构建成功。翻译、架构、122 项桌面 JNI 声明、编译描述符、导出及运行库检查通过。Android 两种 ABI 所需的 430 个 JNI 符号齐全，仍保留三个退役导出。原生依赖闭包检查通过。按要求暂缓 lint，未修改 CI。
- 文字、字体、剪贴板和套索共 100 组实窗对照，77 组画布取样一致。其余 23 组涉及空文字提示、字体、属性和颜色面板、选区预览。统计按各场景取样区计算，全窗口仍有差异。
- 窗口截图来自软件渲染。Windows 便携包由 Wine64 运行。Android 本轮限于主分支代码核对、共用模块、宿主测试和构建。以上结果不能说明原生 Windows 和 Android 真机已经匹配。

### 选区轮廓、组合遮罩与套索边缘

- 对照 dae49a3b 的 CanvasDecorDraw、CanvasOverlay、CanvasOverlaySections 和套索光栅化路径。18432d06b 让 Android 前缓冲与 Compose 桌面共用 16 × 16 黑白纹理定义、10 dp 周期、1.35 dp 线宽和确认时的两层闪光。正常速度轮廓周期 1,200 毫秒，闪光 360 毫秒。桌面关闭动画后保留静态轮廓。遮罩与流动边界分别控制，切到填充仍能看到选区。
- 相加、相减、相交预览保留旧轮廓，用互不重叠的裁切区域避免遮罩变深。魔棒与相似色直接使用已合并的预览。StudioCanvasTest 用可控时钟核对闪光消退、工具切换和关闭动画。首次测试在状态更新前读取上一帧，等下一绘制帧再取样后通过。
- 774c061ae 按行计算斜边覆盖率，保留像素中心未命中的细三角形。自交行使用八条子扫描线近似奇偶覆盖，可能与 Android 的 Qt 绘制有取整差异。直角多边形与圈涂种子保持硬边。DesktopSelectionShapeTest 覆盖反向、自交、软遮罩组合、复制、清除、历史和 8192 像素宽浅斜边。
- 在 Linux x64 与 Wine64 下的 Windows x64 便携包中操作 950 × 620 专业布局。用混合套索闭合，切换填充，点击内部，撤销重做，取消选择并保存。正常和关闭动画各 13 组，两端分别解包 ORA，绘画层各 40,816 个非透明像素，其中 166 个半透明。底纸未变，两个平台的绘画层、合成图逐像素一致。
- 画布取样 [111,519) × [195,409)。正常速度下，两次闭合后观察相差 28,516 / 35,410 个像素，切换到填充后相差 886 / 869 个。关闭动画后四个差值均为零。跨平台正常速度 4 组取样一致，关闭动画 12 组一致，仅松手瞬间相差 1,671 像素。全窗口仍有差异。
- Wine64 关闭动画首轮在 AWT 线程释放 Skiko 资源时发生访问异常，栈顶为 Managed._nInvokeFinalizer 与 SkiaLayer.update。保留错误日志，同一包用独立目录重跑通过。原因尚未确定，需原生 Windows 复核。

### 滤镜预览、剪贴链与涂抹编辑

- 08ebaef76 让新滤镜图层和盖印共用插入位置判断。基底上方和剪贴链中间插入时继承剪贴关系，最上方独立插入。DesktopAdjustmentLayerTest 对照预览、原图、提交、撤销和重做时的图层关系与像素。
- 992d72c33 将当前帧、固定背景、洋葱皮参数送入单层及多层像素滤镜预览。多层空间滤镜逐层完成采样后合成，参考色只参与显示。DesktopSessionTest、DesktopTransformFrameProjectionTest 覆盖原图对比、预览、应用、历史和无效参数。
- 73aa69bcb 在返回主页前记录尚未切换工具的涂抹预设。DesktopBrushSessionTest 在普通引擎下安装两张纹理和一个蒙版笔尖，替换后新建文档并重启会话，分别检查素材和设置。以模拟涂抹预设另测编辑归档。此项未运行桌面原生 Krita 预设库。

### 文字提示与纹理卡的透明区域

- 573f18cc9 让桌面空文字提示使用与文字层相同的 Java2D 排版、已选字体、方向和不透明度系数。位置与旋转在画布上处理，移动时不重复加载。超大提示回退到 Compose。提示不进入文字项或工程。
- 重跑上文专业、贴边、悬浮三布局的文字操作。Linux 使用 Xvfb，Windows x64 便携包在 Wine64 下运行，窗口均为 950 × 620。原先空文字提示有差异的三组取样已一致，45 组画布取样均相同。每份 ORA 有 kmp 与 ui 两条可编辑文字，文字层各 1,394 个可见像素。两端文字内容、位置、文字层像素和合成图一致。全窗口、其他字体和系统输入法另需核对。
- d0d1fc9c5 将 Android 纹理卡的 12 dp 棋盘底与圆角移入共享的 PaintingBrushTexture。BrushTextureSceneTest 在深浅主题下先后加载两张透明纹理，核对两个相邻格点和替换后的图案。素材选择网格、蒙版副笔尖卡各自已有背景，本次未改。
- 两档选区动画与三布局文字合计 71 组，61 组画布取样相同，整窗没有逐像素相同的组。截图是两个桌面运行环境之间的比较。

### 画廊顶栏和节能模式开画

- bc8ddfd91 对照 dae49a3b 的 HomePage。原来画廊顶栏跟着网格从同一侧滑入。现在两者共用淡入淡出进度，网格按切页方向移动，顶栏固定从左进出。GalleryTabSceneTest 在宽窄布局核对三档动效、搜索、选择、菜单、排序和返回。首次并行编译遇到桌面调用方和共用模块版本不一致，全部文件就绪后重新构建通过。
- 1959f60f1 对照 DistortionWaveHost 的开关判断，解除节能笔画调度对转场的额外限制。当时关闭波纹或关闭动画均直接切换，后续已补普通转场。使用发布版 RevoUI 0.1.1 的 RevoWaveReveal，未修改库或依赖版本。
- 两端开启节能调度，在 950 × 620 画廊从右上角打开 Sketch3，返回后再开再关。七份 ORA 文件保持原样，两个平台在打开前与返回后的首行缩略图 [40,910) × [126,236) 和打开后的画布中心 [90,642) × [160,480) 分别一致。较大范围 [26,924) × [96,536) 的稳定画廊相差 3,200 像素，画布页相差 13,271 像素。
- 再次打开与返回分别采集 46 张连续截图，加上三个稳定状态，共 95 组。每帧记录从松开鼠标到取帧完成的时间，未按相同动画相位配对。相对起点、终点均变化超过 2,000 像素的返回样本每端仅一张，未达到至少两张的连续性检查要求。Linux 两次返回的相邻取帧间隔达到 505 与 492 毫秒。确认能看见波纹，流畅度未通过验证。
- 首次精简测试驱动后沿用了旧的标题检查步骤，修正返回步骤后重新采集。Windows x64 在 Wine64 首次进入作品时出现 JRE 内部 symbol.cpp 引用计数错误，保留日志，换独立目录运行同一包通过。此问题和先前 Skiko 错误均需在原生环境排查。
- 主分支的 DistortionWaveHost 在加载和展开期间共用时钟。桌面等待时由 CanvasGathering 蓄力，文档就绪后 RevoWaveReveal 仍会重新蓄力，普通速度约 220 毫秒、快速约 100 毫秒。当前版本组件只传入卡片范围，点击边缘时没有 Android 的触点偏移。贴边与悬浮布局的工具栏分时入场也需继续核对。以上三项仍有差异。

### 增量验证结果

- 1959f60f1 的 Linux 桌面与共享模块 1,908 项通过，Android 共享宿主通过 601 项，应用通过 2,980 项、跳过 33 项。Android Debug、Linux 和 Windows 普通包及带运行时的便携包构建成功。
- Windows x64 便携包在 Wine64 下通过 864 项，字体、渐变映射与原生库目录的三项符号链接检查因运行环境限制跳过。保留 Windows JRE 的 JNI 警告与运行日志。
- 翻译、架构、122 项桌面 JNI 签名、编译描述符、双端导出和运行库检查通过。Android 两种 ABI 各 430 项 JNI 齐全，仍有三个退役导出。依赖闭包检查通过。按要求暂缓 lint，未改 CI。
- Linux 采用 Xvfb 和软件渲染。Wine64 下运行 Windows x64 包不能覆盖原生 Windows 的窗口管理、显卡、输入法及数位笔行为。Android 限于主分支代码核对、共享组件、宿主测试和应用构建。原生 Windows 与 Android 真机的逐页操作和画面对照仍缺失。

### 画廊触点、加载与清屏联调

- 对照主分支 dae49a3b 的 HomePage、DistortionWaveHost、PaintingPage 与 PaintingChromeMotion。1729d1daa 只在对应卡片处理这次点击时保留抬起的根坐标。GalleryOpenFocusSceneTest 覆盖有偏移的画廊、鼠标、触屏、笔、拖动、右键和无指针打开。DesktopSessionTest 检查加载、成功打开、返回、下次无焦点打开，避免把前一次触点带入新文档。
- 独立 RevoUI 分支 feat/canvas-wave-lifecycle 的 9ec60a8 保留原方法，新增 RevoWaveLaunch 重载。以同一帧时钟的起点接续蓄力。主线程仍等待画面就绪，超过蓄力时长后从扫屏起点开始，保留蓄力粒子相位。RevoWaveLaunchTest 用两倍像素密度验证卡片两端分别偏移卡宽和卡高的 15%，卡片与返回位置不变。CanvasWaveLaunchTest 在可控时钟下比较直接进入和预先蓄力 800 毫秒，后者从挂载到工具可见缩短超过 100 毫秒。
- de6b91640 让 Android 与桌面共享入场方向、缩放和弹簧。波前清屏后顶部、工具、浮动滑杆分别延迟 0、45、85 毫秒，快速动效延迟减半。贴边的滑杆跟随工具轨，专业工作区保持独立。禁用动效时直接显示。隐藏工具栏不接收点击。
- 首轮场景加载失败，JVM 报告 PaintingRailsKt 含非法匿名方法名。移除内联 key 里的提前返回，使用条件组合。再次测试发现离屏场景的绘制线程与延迟回调互相等锁，已保留线程记录并终止该测试进程。改为同一帧时钟的延迟动画后，工具栏、弹窗、渐变和全量共享界面回归通过。
- 当时的日常构建使用发布版 RevoUI 0.1.1，采用卡片中心与组件自身的蓄力计时。完整的触点、蓄力衔接、清屏通知和软件渲染优化要求通过 `-PrevoUiPath` 指向含新接口的源码检出，详见[桌面构建说明](../architecture/DESKTOP.md#构建)。两个仓库的分支均仅在本地提交。

### 软件渲染与实窗取帧

- 联调版 RevoUI ef256d1 在显式选用 Skiko 软件渲染时使用组件已有的 Canvas 光带、粒子和余辉。硬件端沿用 SkSL 折射与双级模糊。两种路径共用波前位置和运动参数，软件路径没有折射、色散和模糊。
- 使用 950 × 620 专业工作区，预先打开并返回一次。再点击同一卡片左上 (749,136)、右下 (898,222)，各自打开和返回。对两次开画和最后一次返回各采集 75 帧，以松手到取帧完成的时间标记，不能将样本数视为实际帧率。
- Linux x64 的 Xvfb 实测中，切换前两次打开及返回的最大相邻取帧间隔分别为 935、993、501 毫秒，切换后为 109、124、78 毫秒。返回期间与两端稳定画面均有明显差异的样本从 1 张增至 10 张。取帧会受同机负载影响。
- 这次的 Linux 与 Windows 软件渲染联调版各留存 230 张截图。Wine64 下两次打开与返回的最大相邻取帧间隔为 189、316、208 毫秒，返回期间有 11 张明显过渡画面。取样每隔两个像素比较与起终状态的差异，按面积估算超过 2,000 像素时记为明显变化。两个运行环境的序号相同并不代表动画相位相同。
- 七份测试 ORA 均未改写。三次稳定画廊的首排缩略图区 [40,910) × [126,236) 和两次稳定画布的中心 [90,642) × [160,480) 跨平台逐像素一致。相应整窗分别相差 10,690、14,177 个像素。未从截图推断触点偏移量，精确位置用输入回归与波前几何测试核对。

### 联调与兼容性回归

- 移除源码替换参数后重新构建发布版依赖路径。Linux 与共享模块通过 1,913 项，Android 共享宿主通过 601 项，应用通过 2,980 项、跳过 33 项。Android Debug 和 Linux 两种包均构建成功。仅含新接口的启动计时测试限定在联调版运行。
- 联调版应用为 1729d1daa，外部组件为 ef256d1。RevoUI 桌面 209 项、Android 宿主 66 项及 checkKotlinAbi 通过。检查两份便携包的压缩数据与组件 JAR，两个平台的 JAR 内容相同且均含 RevoWaveLaunch。
- 联调版 Linux 及共享模块通过 1,914 项，Android 共享宿主通过 601 项，应用通过 2,980 项、跳过 33 项。Android Debug、Linux 与 Windows x64 普通包及便携包构建成功。Windows x64 便携包在 Wine64 下通过 866 项，三项符号链接测试因环境限制跳过。
- 翻译、架构及两端 122 项桌面 JNI 声明、编译描述符、导出与依赖校验通过。Android 两个 ABI 的 430 项 JNI 及依赖闭包检查通过，保留三个退役导出。按要求暂缓 lint。

### 素材方向、笔尖替换与透明滤镜图层

以 Android 主分支 `dae49a3b` 的 PaintViewModelBrushIO、ImageImportHelper、BrushStudioTips、ReverieCoreRender 和 ReverieCoreFilterKernels 为参照。桌面代码截至 `5dead1156`，组件使用 RevoUI 本地联调版 `ef256d1`。Linux 及 Wine64 中的 Windows x64 便携包均使用中文、软件渲染、950 × 620 专业工作区。以隔离配置启动，实际操作窗口并通过文件选择器导入素材。以下两端均指这两种运行环境。

- **纹理与双重画笔**。将 15 × 9、不对称的 PNG 纹理设为 EXIF 方向 6，再导入已转正副本。库中只保留一张 9 × 15 图片。给同一张 45 × 32 角形副笔尖分别设置方向 6 和 8，导入第一支后试画，尝试用截断文件替换，再导入第二支并试画。损坏文件未改变选择，两支副笔尖分别朝向右下和左上。切回第一支，64 像素、间距 110%，落笔、撤销重做、保存并退出。重开时核对纹理和副笔尖标识、图像字节与第二次落笔。三张入库图的 RGBA 和独立按标记转正的结果相同。历史版本已丢弃方向的素材需要从原文件重新导入。
- **普通自定义笔尖**。选择单块 VP8L 无损 WebP 箭头，试画、落笔、撤销重做、保存并退出。重开再印一次，撤销后查看笔尖设置。独立读取笔尖库，宽高为 80 × 64，间距 25%，角度 0°。5,120 个蒙版字节均等于源图 Alpha，重开后仍选中该笔尖。不支持有损、扩展或动画 WebP。
- **滤镜图层**。隐藏背景，在透明图层上画红绿蓝圆形和细线。在高斯模糊图层设置里把不透明度从满值拖到 49%，拖到 0% 后按 Esc 取消，再拖到 49% 松手，撤销重做并保存。预览、松手和重开画面一致。重开后高斯参数仍为 16，不透明度为 125/255。检查 ORA 合成图，相对原画层有 70,512 个像素从全透明变为有覆盖，每个像素至少一个颜色通道达到 250，无纯黑边。
- **专项测试**。DesktopBrushPngOrientationTest 覆盖八个方向、大小端、像素块前后、重复块、CRC 错误与预览。BrushTextureSceneTest 核对缩略图首次失败后只重试一次，替换素材取消旧请求。DesktopOpacityProjectionTest 与 DocumentFilesTest 核对跨瓦片、预览、确认、历史、ORA 和栅格化。反相用例输入 `0x01010203`，不透明度 128/255，修复前为 `0x01808080`，按主分支计算为 `0x017f7f7f`。仅普通混合模式切换了计算路径。
- **画面对照**。共 75 组截图，前 59 组为素材与滤镜实操，后 16 组为指针移出复测（取样 [90,642) × [160,526)），画布取样 [99,624) × [173,485)，试画区取样 [584,907) × [168,460)。保存和重开的画布取样、三次试画的试画区、三份作品的颜料层与合成图均逐像素一致。纹理叠加角形副笔尖的一笔改变 12,200 个像素，单击箭头笔尖改变 1,045 个像素。工作台重开的纹理和副笔尖缩略图，Linux 取样左上角为 (178,169)，Wine64 取样左上角为 (178,170)，各自取 46 × 46 后逐像素相同。整窗保留文字、控件位置和动画的差异，不对截图做整体平移。Windows 包关闭笔尖对话框的一帧仍在淡出，下一步试画区一致。
- **仍有差异**。用无损 WebP 箭头落笔，直接把鼠标移到窗口外，Wine64 的笔刷圆环仍显示在最后落笔位置。首次及重开后各多 303 个差异像素，延迟约两秒再次取样仍在，经侧栏移出后差异归零。普通圆笔落笔和悬停后直接移出也可复现，分别差 261 和 337 个像素。两端的 SkiaLayer 均收到了 AWT `MOUSE_EXITED`。仅悬停显示受影响，保存的颜料层和合成图相同。
- **运行记录**。一次 Linux 自动化初始化时窗口尺寸尚未稳定，增加窗口尺寸复核后重跑成功。Wine64 首次运行在取消纹理导入后再次打开文件选择器时停住，隔离进程到时退出。同一包复跑时记录到 AWT 事件线程停在 Java2D 的 `D3DSurfaceData.initOps`，当时 Swing 正在绘制文件选择器按钮的图标，尚未选择文件。通过 `-Dsun.java2d.d3d=false` 单独关闭该路径后成功。修复版只在 Windows 的 Skiko 软件模式下给 Java2D 设置缺省值。实窗测试启动前确认参数未传入，进入主程序后再检查 Windows 为 `false`、Linux 未设置。DesktopDialogRenderingTest 覆盖 GPU 配置及显式覆盖。原生 Windows 仍须单独复核。
- **验证范围**。Linux 桌面与共享模块通过 1,921 项，Android 共享宿主通过 601 项，应用通过 2,980 项、跳过 33 项。Android Debug、Linux 与 Windows x64 普通包和便携包构建成功。Windows x64 包在 Wine64 下通过 871 项，三项符号链接测试因环境限制跳过。翻译、架构、两个桌面平台的 122 项 JNI 声明和导出、Android 两个 ABI 的 430 项 JNI 以及原生库依赖检查通过。原生 Windows、Android 真机、硬件加速及数位笔仍待复核，按要求暂缓 lint。

### 画布越界抬笔、临时调色盘和软件渲染

- 定位修复 0e0d9297d，窗口补绘 3cef5541e 与 d79067fec。对照 Android dae49a3b 的 CanvasTouchView、CanvasTouchViewTouchDispatch 与 PaintViewModelQuickWindows。两端的快捷缩放使用 ShortcutZoom，重复按键保持这次按下的锚点。桌面窗口额外处理鼠标捕获后移出、从侧栏返回和窗口外抬笔。仍将越界样本和最后释放坐标交给原笔画，光标、临时调色盘与下一次快捷缩放丢弃越界坐标。忙碌、事件已被消费或坐标无效时也清除调色盘锚点。
- **复现与修正**。Compose 场景宽 900，按下后拖到 940，在 960 抬起。修复前按 Q 收到锚点 960，修复后无锚点，调色盘使用默认位置。拖回 560 再抬起则以 560 定位。专业布局中同一路径实窗取样，修复前按 Q 把色轮挤到右侧，横向范围 [698,942)，修复后回到 [244,488)。画布内悬停在 (450,392) 时仍会跟随，横向范围 [328,572)。贴边和悬浮布局按各自默认位置验证。
- **定位 Windows 残影**。复用了上轮保留的四组旧包截图。在 Wine64 下，AWT 已收到 MOUSE_EXITED，Compose 清除了悬停位置，SkiaLayer 内部截图也已去掉圆环，外部截屏仍保留上一帧。按住 Q 和松开后各等待 1.1 秒，屏幕仍分别显示未打开和未收起的调色盘。诊断包额外调用一次 renderImmediately 后均能显示当前状态。仅立即重画、调用 Toolkit.sync 或延迟 32 毫秒均曾失败，延迟 80 毫秒时悬浮布局在并行构建期间仍有一次 332 像素的差异。
- **处理范围**。只在 Windows 绘画工作区挂接监听器。移出后延迟 180 毫秒补一帧。仅补这一帧时，悬浮布局首次按 Q 两次冷启动都未显示调色盘。诊断程序在首次按键后约 490 毫秒仍读到白色画布，再次提交后约 635 毫秒读到色轮。已处理的快捷键最多安排两次补绘，首次约 180 毫秒，第二次间隔 360 毫秒。按键重复不推迟首次任务，执行前核对窗口可见及 Skiko 软件后端。指针进入窗口、工作区关闭或离开时取消任务。没有合成鼠标事件，也没有更改长按或画笔捕获时间。该延时是对实测环境的补偿，不能据此断定原生 Windows 显卡行为或所有负载下的最坏延时。
- **实窗复测**。Linux Xvfb 与 Wine64 使用相同的 950 × 620 窗口、中文界面和软件渲染。三种布局分别操作落笔、移出、经工具栏移出、悬停、快速再入、越界抬笔、Q 临时调色盘、撤销、重做和拖回抬笔。另在专业布局导入无损 WebP 箭头，落笔、保存、重开，再次落笔并撤销。悬浮布局追加八轮悬停移出，偶数轮加一次落笔和撤销。132 组对照中 126 组用于验证最终更改，另 6 组为修正前的基准。Linux 的指针与笔尖截图取自 3cef5541e，Windows 的取自 d79067fec，两个版本之间的补绘调整仅在 Windows 生效。最终包有 119 组取样一致。试笔帧取 [584,907) × [168,460)，其余取 [207,608) × [287,474)。八次连续移出和四次撤销均复原，试画区以及 ORA 颜料层、合成图逐像素相同。贴边和悬浮布局各一帧的调色盘标题栏在取样范围内有 371 个像素差异，色轮位置相同，Wine64 下关闭符号显示为方框。另外五帧工作台控件及笔尖对话框过渡保留差异，整窗无一组完全一致。
- **运行记录**。一次 Linux 贴边布局测试未形成笔画，按下到首个拖动事件相隔 394 毫秒，超过长按取色默认阈值 380 毫秒。原操作复跑通过，最终把自动化的首段等待缩短到 68 毫秒，保留应用默认值。定位修复前的 Windows 调色盘对照帧通过诊断程序额外补绘，修复后的实窗只通过应用本身更新。
- **验证范围**。Linux 桌面与共享模块共通过 1,932 项，Android 共享宿主 601 项，应用 2,980 项通过、33 项跳过。Windows 便携包在 Wine64 下通过 879 项，三项符号链接用例因环境跳过。Android Debug、Linux 与 Windows x64 普通包及便携包构建成功。翻译、架构、双端 122 项桌面 JNI、Android 两个 ABI 各 430 项 JNI 和原生依赖通过。按要求暂缓 lint。未用原生 Windows、Android 真机、数位笔或硬件加速验证。

### 椭圆灰度遮罩和颜色选区手势

- **椭圆边缘**。3d7ee8d61 对照 Android dae49a3b 的 ReverieCoreSelectionTools。旧桌面路径只判断像素中心，生成二值掩码。新路径将四分之一椭圆细分，复用套索边缘的面积积分，再镜像得到整张灰度遮罩。保留椭圆类型。组合、复制、清除、存储及滤镜均从同一遮罩读覆盖率。
- **数值参考**。Linux 下用 Qt 5.15.15 的 QImage Alpha8、白色填充、无画笔、抗锯齿及整数 QRect 的 drawEllipse 生成 1,152 组数据。在 Linux 和 Wine64 运行的 Windows 包中分别通过 JNI 新建同尺寸作品，选中整幅椭圆，再保存选区并读回遮罩。包含 1 至 46 像素的所有宽不小于高的组合、最长 8,192 像素的窄条，以及正圆和长椭圆。2,842,867 个像素中 178,497 个覆盖值有差异，最大 5/255。两端汇总与另外七组较大或特殊尺寸的统计相同。该参考复用主分支的调用参数，不能替代 Android 真机。设备上 Qt 版本和绘制后端的差异仍需复核。
- **椭圆实窗**。专业布局、中文界面、关闭动画，720 × 480 作品。从 (205,240) 拖到 (403,365)，切到填充工具点 (285,280)，撤销、重做、取消选区并保存。检查 ORA 的透明颜料层，选区从 (152,105) 起宽 255、高 161。修复前没有部分覆盖像素，修复后为 808 个，Qt 参考为 798 个。对应区域与参考的最大差值从 156/255 降到 4/255，逐像素差值绝对值之和从 40,117 降至 775。
- **魔棒和选择相似色**。595dec983 对照 CanvasTouchViewToolGesture 的按下、调容差和抬起逻辑。原桌面在按下时启动选色，12 dp 只决定是否显示调节。现在沿用同一个阈值控制预览，最初坐标和原容差保留到开始拖动，轻点仍在抬起时提交，填充工具不变。测试也覆盖预览未执行就取消和已预览后撤销。
- **选色实窗**。两端打开同一份修复前保存的蓝色椭圆作品，避免抗锯齿变化干扰手势比较。在 (270,311) 选中蓝色，随后按住 (485,278)，水平移到 496、497 和 527，按 Esc 后抬起，再轻点外侧并取消选择。取样 [114,438) × [191,423)。原 Linux 版本仅按下就改变 75,081 和 74,937 个像素。修复后按下和移动 11 像素均无变化，达到 12 像素才更新，取消恢复原选区，轻点在抬起后改变选区。
- **对照范围**。最终包 29 组实窗画布取样全部一致，椭圆取 [135,512) × [185,442)，两项选色工具取上述范围。椭圆作品的颜料层和合成图逐像素一致，魔棒和选择相似色操作未改写源文件。整窗均有差异，保留工具栏文字、面板和提示的原始图像。没有把两种桌面运行环境之间的对照等同于与 Android 真机一致。

### 临时调色盘与辅助中心的关闭和落笔避让

对照 Android 主线 `dae49a3b` 的 PaintingPage、StudioWorkspace、DrawingGuidePanel、QuickColorWindow 和 UiPanelSlot。桌面使用 `dd847fb6a` 与 RevoUI 本地联调版 `ef256d1`。实窗均为中文、950 × 620、软件渲染、关闭动画，使用同一份 ORA 文件，在 Linux x64 和 Wine64 下的 Windows x64 便携包上操作。

- **关闭标记**。原先两个标题栏依赖字体提供 ✕，在本次 Wine64 环境下变成空心方框。改用现有的 `ic_x`，分别保持 22 dp 和 24 dp 的点击范围。场景测试对照共享图标的渲染像素，并点击图标外侧的留白。实窗检查修复前专业布局两组和修复后三种布局的关闭标记、关闭与重新打开。Android 保留主线字体方案。
- **落笔与抬笔**。开启面板避让，关闭临时调色盘的落笔自动收起。按住 Q 后点击关闭，再松 Q。重新按住 Q 从画布外露处向调色盘拖动，抬笔、松 Q 并撤销。贴边和悬浮布局中调色盘半透明，专业布局的嵌入式调色盘不变。三种布局都继续打开辅助中心，从画布拖至面板附近，抬笔后撤销，再点击关闭和重开。辅助中心在三个布局下均会避让，抬笔后恢复，关闭辅助中心不改参考线和快速形状配置。
- **齿轮与返回**。专业布局打开齿轮保留辅助中心。曾在桌面复现窗口预处理抢先关闭底层面板的现象。修复后第一次 Esc 关闭齿轮并显示原辅助中心，再次 Esc 收起辅助中心。贴边和悬浮布局打开齿轮会主动收起辅助中心和未固定的临时面板，保留已固定面板。这里参照的是 Android 系统返回时设置和辅助中心的先后关系，Android 硬件 Esc 单独走快捷键路径。
- **范围**。共 57 组，包括修复前的两组。两端的输入日志均确认第一次按住 Q 时先点关闭再松键，第二次在抬笔后才松键。Wine64 下直接用 Windows AWT Robot 持键时，鼠标移入窗口会额外出现一次 Q 松键，故在隔离 Xvfb 中通过 XTest 持键。对照保留字体、工具栏图标和悬停状态差异。两端均未改写原作品。 未验证原生 Windows、Android 真机、GPU 渲染或数位笔。

### 选区擦除、剪切与排队的编辑

对应 Android 主线 `dae49a3b` 的 PaintViewModelSelection 对目标图层、选区和编辑能力的复核。桌面代码截至 `7ce7e121b`。测试作品均为隔离副本。

- **排队操作**。在同一事件内先取消选区再清除或剪切，原实现可能在引擎端按无选区语义清空整个图层。切换活动图层后也可能擦错图层。同轮廓的两个半透明选区可具有不同覆盖率，单独比较轮廓无法避免误擦或错误地剪切到新图层。现在执行前核对目标图层、图层蒙版和界面已收到的选区快照。期间如果刷新了活动选区，旧操作会被拦截，需基于最新画面重新发起。
- **引擎用例**。新增六项，五项在各自修复前复现。包含取消选择后的撤销与重做、剪切时保护剪贴板、切换图层、覆盖率从 128 变为 64 的同轮廓选区、剪切到新图层和正常清除。对新选区主动执行擦除后，初始 alpha 为 128 的测试像素保留 96。撤销回原选区后再次擦除得到 64。
- **实窗与保存**。Linux 和 Wine64 下的 Windows 包分别打开 1440 × 960 的 ORA 副本。用椭圆圈住一排圆形笔迹的中段，按 Delete、撤销、重做、取消选区，再按 Delete 清除整层、撤销、保存。11 组实窗的 [100,620) × [205,400) 取样逐像素一致，整窗保留字体和控件差异。两端最终 ORA 的背景层、颜料层与合成图分别逐像素一致。相对源文件有 15,972 个颜料层像素改变，考虑抗锯齿边缘和坐标取整，变化都在椭圆向外放宽一个像素的范围内。局部擦除后保留 21,231 个非透明像素。排队竞态由引擎用例验证。
- **回归**。Linux 桌面及共享模块 1,941 项通过。Windows 包在 Wine64 中运行桌面测试 888 项，其中 885 项通过，3 项符号链接用例因环境限制跳过。Android 共享模块主机测试 601 项通过，应用单测 2,980 项通过、33 项跳过，Debug 构建成功。国际化、架构、桌面 122 项 JNI 签名和导出、Android 两个 ABI 的 JNI 符号及依赖检查通过。按本轮要求暂缓 lint。仍需在原生 Windows 和 Android 设备上操作对照。

### 选区历史、快捷键与选区版本

对照 Android 主线 `dae49a3b` 的 SavedSelectionsPopup、SelectionToolbar、PaintViewModelSelection、PaintViewModelTransform 与 ReverieCoreSelection。桌面代码为 `c832afc4b`、`d283c2870`，联调 RevoUI `ef256d1`。实窗使用专业布局、中文、950 × 620、软件渲染和关闭动画。

- **活动选区**。上一轮按快照对象判断选区有无替换，会拦截在同一选区内落笔后紧接的清除。只按轮廓判断又会放过覆盖率不同的选区。改为随最新画面发布引擎的选区版本。落笔和无关撤销保留版本，替换选区、修改基准、撤销或重做选区与换文档更新版本。未提交的预览不影响版本。存入、覆盖、合并、选区调整和像素操作在工作线程复核版本，按保存项编号执行的替换载入、重命名和删除无需依赖活动选区。新增六项引擎与会话回归，其中三项先在旧实现上复现。
- **空选区与焦点**。保存、覆盖和四种选区剪贴动作在没有活动选区时显示主线套索提示。Linux 实窗曾复现重命名按 Ctrl+A 后输入 q 变成「q选区 1」，画布同时选中图层笔迹，Esc 关闭两层面板。列表菜单可能晚于新对话框销毁，改为记录仍打开的子弹窗数。复测名称只剩 q，Esc 取消后名称不变，选区历史仍开启。单独在更多菜单按 Esc 也只退一层。
- **保存与回读**。两端分别在 1440 × 960 的 ORA 副本内建立椭圆选区，存入、保存作品、取消选择、尝试空选区覆盖、载入、反选、覆盖、撤销、重做、再次保存。每端两个文件中保存项编号和名称不变，背景、笔迹和合成图与源文件逐像素一致。第一次保存的蒙版有 1,422 个半透明边缘像素，第二次的每个像素均符合主线反选规则，原值大于 127 变为 0，其余变为 255。两个保存节点的蒙版在两端分别逐像素一致。
- **重开**。分别在新进程中使用各自的保存副本，取消重命名、载入、关闭历史、按 Delete 擦除、取消选择、撤销两次，再取消选择并打开和关闭剪贴菜单。擦除后椭圆外左侧笔迹消失，中间保留，撤销后取样区还原。重开副本字节未变化。38 组中的 36 组在 [111,606) × [185,332) 内逐像素一致。另两组的重命名框覆盖该区域，初次打开与输入 q 后分别相差 1,236、947 像素，包含文字和插入光标差异。整窗仍有字体和控件差异。
- **回归**。Linux 桌面和共享模块 1,948 项通过。Wine64 运行 Windows 便携包测试 894 项，891 项通过、3 项符号链接用例跳过。Android 共享模块主机测试 601 项通过，应用单测 2,980 项通过、33 项跳过，Debug 构建成功。架构、国际化、两端桌面 123 项 JNI 对账、Android 两个 ABI 的 JNI 符号和依赖检查通过。暂缓 lint，仍缺原生 Windows 和 Android 设备实测。

### 画布开场与另存后返回

对照 Android 主线 `dae49a3b`。CreatePage 从图片进入、TemplateComponents 载入模板、StudioHomeContent 快捷创建直接导航。标准新建经 tryCreateCanvas，画廊通过卡片触发过渡。MainActivity 的 AnimatedContent 区分普通导航和 DistortionWaveStage 接管的导航。PaintViewModelProjects 的 goHome 按当前工程重新判断返回目标。桌面修复对应 `335ed9b9e` 和 `7971eeccb`。

- **从图片和模板创建**。原先两者都按画廊作品处理，出现窗口中心聚光和展开。修复后保留加载期间的输入保护与慢读提示，不启动聚光。普通入场沿用主线 160 ms 淡入画布、180 ms 淡出旧页、220 ms 将旧页放大至 1.08 倍的参数，画布不缩放。快捷创建和仅关闭波纹也走普通入场。固定帧时钟验证三条路径的左上、中心和下部同步变色，画布只挂载一次。标准新建仍按窗口高度 85% 处的按钮展开，画廊打开仍由 RevoUI 从卡片位置展开。
- **返回画廊**。原先从模板另存后回到窗口中心，从已有作品另存会回到旧卡片。改为以成功保存的工程信息更新保留的网格，索引变化时多等一次布局。最新保存位置可见时收向对应卡片，未命中时回退到打开位置或中心。测试覆盖已有和新增目标、滚出视口、索引淘汰、导出、保存失败与换文档。仅导出图片不会切换工程目标。
- **实窗**。使用本地联调的 RevoUI `ef256d1`，正常动画、软件渲染、专业布局、950 × 620 中文窗口。Linux x64 和 Wine64 下的 Windows x64 便携包均以独立配置和副本操作。包含修复前模板、修复后模板、图片、画廊另存和标准新建共 36 组。每组流程都保存为新作品并回画廊。画廊从第四张卡片进入，按 Ctrl+Shift+S 另存，原文件字节未变。修复后四条路径均向第一张卡片收拢。两端进入工作区及保存后的 10 组稳定画面在 [118,620) × [190,430) 范围逐像素一致。两端对应的 ORA 合成图逐像素一致。模板保留两层，从 PNG 创建得到一层，合成图分别与源图一致。标准新建的画布为白色。
- **平台差异**。过渡截图是独立采样的对应阶段，不能据此推断逐帧同步或实际帧率。系统字体导致数字字重与预设卡片高度不同。相同窗口下首张预设从 y=64 开始，下一张在 Linux 从 y=147 开始，Wine64 从 y=150 开始。桌面关闭全部动画时直接切换。主线部分非波纹路径仍有普通过渡，这一轮桌面关闭波纹返回时尚未实现主页淡入和弹簧缩放，后续复测见下文。
- **验证范围**。已发布的 RevoUI 0.1.1 与本地联调版均通过转场和画廊专项测试。Linux 桌面及共享模块 1,951 项通过。Windows 包在 Wine64 运行 897 项，894 项通过，跳过 3 项符号链接用例。国际化、架构、桌面 123 项 JNI、Android 两个 ABI 的 JNI 和依赖检查通过。此次仅改桌面模块，未重新运行 Android 应用单测。仍缺原生 Windows、Android 设备和 GPU 上的对照。

### 周期细纹材质和蒙版副笔尖

Android 主线 `dae49a3b` 的 BrushStudioTips 在预览时按二的幂降低采样率。桌面旧版按长边除以 192 的整数步长抽点。对每三个像素只有一个不透明点的 576 × 576 PNG，步长 3 会完全漏掉线条或把线条显示为实色。

- **改动**。桌面 `977e43ef4` 在自定义静态 PNG 预览路径上按预乘透明度做面积缩小。解码时仍检查长边上限 2048，纹理与蒙版选择器共享最多两个并发预览任务。原文件、导入时的方向与采样策略、原尺寸绘制和 GIH 动态笔尖路径不变。这里实现的是细纹可见与透明度保真，未复刻 Android 的降采样算法。
- **用例**。旧版在第一列为蓝色时把三分之一覆盖率显示为全不透明。修复后用 576 × 96 透明图验证三个相位、透明红色无串色、两个素材库在导入和重新载入后的缩略图与原图。1 × 577 的极窄图缩小后也保留了首尾两端。
- **两端实窗**。中文、950 × 620、专业布局、软件渲染、RevoUI 联调版 `ef256d1`。Linux 和 Wine64 下 Windows 便携包分别导入棋盘纹理和圆形副笔尖，尝试导入损坏文件，再用十字副笔尖替换并切回圆形。三个 56 × 56 预览内，蓝色通道比红色高出 45 以上的像素原来都为 0，修复后两端分别为 1,350、1,716 和 1,106。选择器和两次试画取样在两端逐像素相同。工作台预览在 Wine64 中比 Linux 低 1 像素，将 [179,222) × [170,214) 取样区相应下移后内容一致。重复导入相同纹理仍只有一份，损坏文件未覆盖现有笔尖。
- **回读**。实测两次试画、落笔、撤销、重做和保存。新旧包在两个平台各自产出的背景层、笔迹层与合成图逐像素一致，每份作品相对原笔迹层有 43,638 个像素发生变化。新版另开进程重绘、撤销并复查纹理和副笔尖。本节使用正常退出后再打开的流程。意外中止的复测见下文「工作台异常中止与笔刷恢复」。
- **回归**。Linux 桌面和共享模块 1,953 项通过。Wine64 运行 Windows 包 899 项，896 项通过、3 项符号链接用例跳过。国际化、架构、桌面 123 项 JNI 和 Android 两个 ABI 的符号与依赖检查通过。仅修改桌面模块，未重新运行 Android 应用单测，暂缓 lint。未覆盖原生 Windows、Android 真机或 GPU。

### 色阶与曝光的伽马精度

对照 Android 主线 `dae49a3b` 的 FilterAdjustHUD、NumericValueInputDialog 和 ReverieCoreFilterKernels。桌面精度修改见 `24c391573`、`62415bca3`。实窗使用 RevoUI 联调版 `ef256d1`、中文、950 × 620 专业布局、软件渲染。以下 Windows 结果来自 Wine64。

- **复现**。旧桌面引擎的伽马步长是 0.02。在 1440 × 960 的旧版 ORA 中，画面上方是灰度 228，下方包含全部 256 档灰阶。选中原有的色阶图层，将 1.00 改为 0.11。旧版在两端都变成 0.12，工程编码为 `0e00ff06`，上方灰度变为 100。
- **编辑与保存**。新版沿用主线的 RevoUI 数字键盘和范围提示。先临时输入 2 并取消，再输入 0.11，按住画布比较原图，松开恢复，应用后撤销、重做并保存。重启读回 0.11，再改成 1.2345，面板显示 1.23，再点开仍是 1.2345。两次保存的编码分别为 `844c00ff`、`b03900ff`，上方灰度分别为 92、232。逐像素核对原图与合成图，并独立按色阶公式计算灰度表。
- **兼容边界**。对色阶和曝光的 57,002 个万分位值逐一验证编码回读。旧格式的全部有效步长保持原编码。新格式拒绝越界值、旧步长的非规范别名和异常长度。旧桌面版无法编辑含扩展值的滤镜图层。共享组件场景测试另覆盖曝光确认、放弃和 Esc，并用发布版 RevoUI 复测了滤镜输入。

### 工作台异常中止与笔刷恢复

对照 Android 主线 BrushStoreVm 和 BrushStudioPage，桌面改动见 `0591692e5`。素材导入时已保存副本，但旧版要正常关闭窗口才会写入选用的纹理和笔尖。

- **实窗方法**。在隔离配置下导入透明细纹材质、圆形副笔尖，尝试损坏的素材，再导入十字副笔尖。分别试画并从素材库切回圆形，在工作台内结束测试 JVM，跳过关闭窗口和退出钩子。再次启动、落笔、撤销和查看工作台。对比原素材与副本的字节，并核对测试前后作品文件未变。
- **两端结果**。Linux 和 Wine64 的 Windows 便携包均保留三份原始 PNG。旧包重开后丢失关联。新包在退出前分别写入纹理、圆形、十字和切回的圆形，重开后再换成十字并放弃本次修改，配置与工作台都回到圆形。缩短重启后起笔时的静止时间，避免一次实测中出现的长按吸色。两端重画笔迹均改变画布取样中的 6,879 个像素，取样区逐像素一致。面板仍有字形和控件位置差异。
- **时序**。工作台停止调整 120 毫秒后异步保存最新状态。返回时直接收集当前值，避免同一帧内最后一次修改丢失。测试覆盖撤回时已有写入正在进行、关闭失败后继续编辑、恢复初始值、清空副笔尖、普通笔和涂抹间切换、首次引导、损坏配置与多窗口冲突。
- **边界**。实测中断发生在写入完成之后。尚未提交的修改和两次文件替换之间的断电仍有丢失风险。工作台外的其他偏好继续沿用原有保存时机。

### 工作台逐层返回与输入后的最后一帧

对照 Android `dae49a3b` 的 BrushStudioPage 和素材对话框，桌面代码截至 `21bd7910b`。使用中文、950 × 620 专业布局和 RevoUI 联调版 `ef256d1`。Windows 便携包在 Wine64 下运行，两端均使用软件渲染。

- **Esc**。原先窗口先处理 Esc，打开纹理库时按一次会直接回到画布。现在复用新建页的弹层栈，最上层选择器或确认框优先处理。依次测试打开纹理库、返回、打开副笔尖库、返回、关闭蒙版笔刷、打开撤回对话框、取消撤回并保留修改，再次按键才退出工作台。共享场景测试另核对回调解绑。两端实窗中，笔尖库关闭后与之前的双重画笔面板、取消撤回后与修改过的面板、退出工作台后与原画布，三处取样区域均逐像素一致。
- **刷新**。修复刷新前的 Windows 包在按 Enter 确认伽马值 0.11 后，指针移出窗口且不再移动，等待约 3 秒仍可能保留半透明键盘。此时上方灰阶取样为 80，长按对比再松开才显示 92，存盘数据始终为 92。Windows 软件渲染现在监听编辑结束并复用现有延迟刷新。修复后保持鼠标在窗口外，0.11 和 1.2345 的预览分别显示灰度 92 和 232。上方 [125,608) × [175,377) 的 97,566 个取样像素在两端完全一致。数字键盘和文字周围仍有字体渲染差异。
- **截图与回归范围**。本轮新增 75 组实窗截图，其中伽马值与退场刷新 32 组、异常中止 29 组、工作台返回 14 组。保留修复前的画面。Linux 桌面和共享模块 1,968 项通过，Android 共享模块宿主测试 603 项通过，应用单测 2,980 项通过、33 项跳过。Windows 包在 Wine64 下 906 项通过，3 项符号链接用例跳过。国际化、架构、桌面 123 项 JNI 和 Android 两个 ABI 的符号与依赖检查通过。未跑 lint，本轮未重新打包 APK。未覆盖原生 Windows、Android 真机、GPU 和数位笔。

### 关闭波纹后的普通返回

对照 Android `dae49a3b` 的 MainActivity、DistortionWaveHost 和窗口主题，桌面代码截至 `ad6a0bcc3`。使用 RevoUI 联调版 `ef256d1`、中文专业布局、950 × 620 窗口和软件渲染。Windows x64 便携包在 Wine64 下运行。

- **只关闭波纹**。原先直接释放画布，首批卡片出现前曾只见画廊背景。现在画布用 180 ms 淡出，主页用 260 ms 淡入并从 1.08 倍回弹。仅主页缩放，半透明处露出 Android 窗口底色 `#141416`。普通返回保留卡片错峰入场，反向波纹仍跳过这段动效。
- **返回期间**。离场结束后再释放文档，切换时拦截点击。固定帧时钟覆盖常规与快速两档，检查边缘位移、绘画页卸载和页面透明度。两次在普通入场尚未结束时返回，每次只挂载和卸载画布各一次，同一时刻只有一份画廊布局。
- **实窗**。用七件作品连续两次打开右上角同一件再返回。两端各自对比，打开两次的画布与返回两次的画廊在稳定后分别为零像素差异。跨系统对比，稳定画布有 14,177 个像素不同，画廊有 10,690 个像素不同。普通返回期间采到画布和卡片同时可见的画面。开启波纹但关闭全部动画时，窗口直接切页，当时缩略图异步加载完成前能看到占位卡，后续补了窗口内缓存。两端独立采样，不能从截图推算帧率或证明与 Android 真机逐帧一致。
- **验证**。已核对本组 16 对截图及对照页导航。发布版 RevoUI 0.1.1 的转场与画廊扫描测试通过。联调版 Linux 桌面及共享模块共 1,970 项通过，Wine64 下 908 项通过，符号链接环境限制跳过 3 项。Android 编译和宿主测试任务通过，复用了未变更的测试结果。国际化、架构、桌面 123 项 JNI 和 Android 两套 ABI 的符号与依赖检查通过。未跑 lint、打包 APK 或实测原生 Windows、Android 真机和 GPU。

### 缩略图复用与保存后返回

对照 Android `dae49a3b` 的 GalleryCard、PaintViewModelProjects 和 DistortionWaveHost，桌面代码截至 `d8a4967a4`。使用 RevoUI 联调版 `ef256d1`、中文专业布局、950 × 620 窗口和软件渲染。Windows x64 便携包在 Wine64 下运行。

- **预览缓存**。桌面按文件路径、修改时间和长度复用最近 48 张缩略图，长边上限 384 像素。Android 的缩略图缓存按字节数淘汰，解码采样目标为 768 像素。桌面缓存未命中时仍异步读取。窗口关闭后不保留。外部程序替换同名同长度文件并保留修改时间时，需要点「刷新作品」。
- **未修改的作品**。关闭全部动画，连续两次打开右上角第四张卡片并返回。对每次采到的第一张画廊截图，在七张卡片内各取 177 × 125 像素与稳定画面对照。修复前两端两次都是七张占位卡，修复后两端两次均为七处零差异。另用固定帧时钟验证重新挂载首帧命中，无需二次解码，并覆盖同名刷新、容量淘汰和已离开卡片的迟到解码。
- **保存和重开**。第三次打开后画一条折线，按 Ctrl+S。原先关闭动画时，作品先出现在第四位，随后才跳到第一位。现在返回前使用刚写入的作品信息更新排序。两端首张画廊采样的第一行与稳定后完全一致。第一张卡片预览有 414 个像素变化，重开后画布采样区域与保存时一致。解码两个系统各自保存的 ORA 合成图，相对原图均有 13,625 个像素变化，两个输出之间像素差异为零。
- **反向波纹**。未修改时从右上角第四张卡片打开，光效收向右上角。保存后作品移至最前，光效随之收向左上角。截取相应阶段的画面进行对照，不能据此比较帧率或认定与真机逐帧同步。
- **Wine64 运行时异常**。开启波纹连续四次打开和返回时，前两次运行出现访问冲突。首次在第一张截图前，AWT 线程经过 Skia 的 ParagraphBuilder 和 Wine 的 `ntdll.dll` 堆分配。第二次在重开作品后的最后一次返回，测试截屏进行中，Temurin 17.0.21.1 的 VM 线程在 `jvm.dll` 内执行 GenCollectForAllocation。保留两份错误日志，尚未确定根因。同一便携包第三次运行完整通过，仍需在原生 Windows 复核。
- **验证**。本组 23 对截图与导航已核对。发布版 RevoUI 0.1.1 的画廊、预览与转场用例通过。联调版 Linux 桌面及共享模块 1,973 项通过，Wine64 下 911 项通过、3 项符号链接用例跳过。Android 编译和宿主测试任务通过，复用未变更的结果。国际化、架构、桌面 123 项 JNI 和 Android 两套 ABI 的符号与依赖检查通过。未跑 lint、打包 APK 或实测原生 Windows、Android 真机和 GPU。

### 贴边与自由悬浮布局的快捷颜色窗

对照 Android `dae49a3b` 的 QuickColorWindow、FloatingPillHandle 和 PaintViewModelQuickWindows，桌面代码截至 `3ffc6f02f`。Linux 与 Wine64 下的 Windows x64 包使用 RevoUI 联调版 `ef256d1`，中文，950 × 620，软件渲染。

- **手柄和主色球**。两个布局都用顶部短横条拖动，点按收起为 46 dp 主色球。点球展开时按顶边中点定位。采用同款 RevoPanelTransition 和工作区边缘锚点。桌面限制整窗可见，Android 允许部分藏边。按住 Q 从指针位置偏移 110 和 120 像素唤起临时窗，关闭跟随则居中。工具栏常驻窗独立保留位置和折叠状态，尚未像 Android 那样跨进程保存。专业工作区仍使用停靠和原有临时面板。
- **实窗**。两个布局各核对 18 对画面。拖动主色球，中心从 (300, 203) 移到 (487, 281)，展开后继续拖动手柄，第二次收起的中心为 (634, 207)。切到色方后松开 Q，再从左下角唤起并松开。工具栏常驻窗移位后折叠、展开，点关闭按钮再开，面板区域与移位完成时相同。每个平台各自对比，两次松开 Q、关闭按钮和 Esc 退出后与初始窗口均为零像素差异。跨平台全窗差异为 77 到 620 个像素。
- **释放缓存**。内存详情现在同步清空画廊缩略图索引。固定帧时钟测试确认，已显示的卡片连续四帧不重读，离开并重新挂载后重新解码。
- **前轮异常复测**。对上轮 `d8a4967a4` 同一 Windows 包追加四轮开画、返回、保存和重开。两轮测试启用 Serial GC，两轮移除该参数，均使用原隔离环境和内存上限。四轮全部通过，保存的 ORA 合成图与 Linux 对照均无像素差异。未改便携包的启动参数。未复现前轮的两次访问冲突，原因仍不明确。
- **验证**。发布版 RevoUI 0.1.1 的快捷颜色相关测试通过。联调版 Linux 桌面与共享模块 1,980 项通过，Wine64 下 912 项通过、3 项符号链接用例跳过。Android 共享模块宿主测试 603 项通过，应用单测 2,980 项通过、33 项跳过。国际化、架构、桌面 123 项 JNI 和 Android 两套 ABI 符号与依赖检查通过。未跑 lint、打包 APK 或实测原生 Windows、Android 真机、数位笔和 GPU。

### BMP 笔刷素材与多边形草稿中的选区历史

桌面代码截至 `392001d44`。Linux 和 Wine64 下的 Windows x64 便携包使用联调版 RevoUI `ef256d1`，专业布局、中文、950 × 620 和软件渲染。Linux 实窗加载的 62 个 JAR 与便携包逐个比对相同。

- **格式范围**。Android `dae49a3b` 的 PaintViewModelBrushIO 和 ImageImportHelper 交给系统解码普通图片，再以 PNG 注册纹理和副笔尖。桌面原来在文件列表里就排除了 BMP。现在自定义纹理、双重画笔副笔尖和普通自定义笔尖接受 40 字节 BITMAPINFOHEADER 的 24 位和 32 位 BI_RGB。32 位的第四字节不作为透明度。只影响笔刷素材入口。未支持索引色、压缩 BMP 或其他 DIB 头。
- **纹理与副笔尖实窗**。先取消再导入 24 位纹理，导入等效的自上而下存储的 32 位图后库内仍只有一张。选择圆环副笔尖，导入截断文件被拒绝并保留圆环。再换成折角、换回圆环，落笔、撤销、重做、保存。移走全部源图后重新启动，笔尖和纹理选择都保留。两端保存的颜料层各有 29,698 个像素的透明度变化，整层像素与先前 PNG 纹理和 GBR 圆环的对照相同。普通自定义笔尖本轮只测了解码及蒙版字节。
- **蒙版与试画区**。两次试画的 331 × 317 像素取样区跨端差异为零。重开后的副笔尖页两端全窗有 43,004 个像素不同，能观察到字体、行高和间距差异，不能据此认定布局已完全统一。DesktopBrushBitmapTest 另测非零行填充、负高度、通道顺序、奇数宽采样、越界、截断，以及删除源文件后的重新加载。
- **多边形与历史**。对照主分支 PaintingPage、PaintViewModelSelection。原先画到一半打开的历史面板仍能点，但会话层丢弃了所有操作。现在用当前文档快照和选区版本核对草稿，历史操作成功后保留顶点和可撤销的分段。换图、画布尺寸变化和失效回调不得接续。快捷键仍不能在草稿中误存或反选上一次的选区。
- **实窗与文件**。使用有两个已存选区的 ORA，切到多边形增加模式，先开历史再点三个顶点。将第一条改名为 `a1` 并载入，删除第二条，关闭面板。按 Enter 后矩形和三角形同时在选区内，撤销只保留矩形，重做恢复组合。两端保存的文件只含原第一条的标识与灰度蒙版，两个图层及合成图与原作逐像素相同。画面中的斜纹、虚线、输入光标和文字存在跨系统差异。
- **验证**。33 对导入截图、16 对选区截图和导航通过检查。发布版定向测试通过。联调版 Linux 桌面及共享模块通过 1,986 项，Wine64 通过 916 项，符号链接限制跳过 3 项。Android 共享模块宿主测试通过 605 项，应用单测通过 2,980 项、跳过 33 项。国际化、架构、两端 123 项桌面 JNI 和 Android 双 ABI 核对通过。未跑 lint、打包 APK 或实测原生 Windows、Android 真机、数位笔及 GPU。

### 快捷颜色窗收起过程与 RevoUI 0.1.2

- **圆角裁剪**。对照主分支 QuickColorWindow 和 PaintCornerShape。收起时直接用圆形裁剪，宽面板会先变成胶囊形。桌面 `0139fb21c` 改为固定 23 dp 的 RevoSmoothCornerShape。以洋红色底板检查面板内侧 18 像素的点，旧版在收起首帧已经露底。修复后检查开始收起、中途展开和最终收起。Linux 与 Wine64 下的 Windows 包都能在旧版本复现，修正后通过。两种布局的 36 对实窗截图也重新采集，关闭后各自回到初始画面。
- **联调包**。便携包取自 `0139fb21c` 和 RevoUI `ef256d1`，包含 RevoWaveLaunch。联调版 Linux 桌面和共享模块通过 1,987 项。Wine64 下桌面测试通过 916 项、3 项符号链接用例受限跳过，另有 11 项快捷颜色用例通过。截图索引包括 76 组、2,818 对画面，已检查导航。此前的 Wine64 访问冲突仍未确认根因。
- **主分支更新**。通过 GitHub 核对主分支从 `dae49a3b` 到 `a7c96e79` 的差异。新提交改动双语更新日志、版本和 RevoUI 依赖。桌面分支 `44f61e81c` 同步 Android 与共享 UI 的 Maven 依赖到 0.1.2，保留本分支的应用版本。发布版提供 RevoWaveReveal，未提供联调版的加载衔接接口。
- **窄窗复现**。SettingsStorageSceneTest 在 128 × 230 的纵向滚动容器放入带操作区的提示条和本地备份设置。Linux 与 Wine64 使用相同测试分别加载两版发布构件。0.1.1 在 AdaptiveActionRow 把无限高度减为 2,147,483,609，测量宽度 108 时抛出异常。0.1.2 能将操作区移到标题下方，滚到底部并触发恢复备份回调。测试没有执行真实的备份恢复。源码联调版的设置与快捷颜色定向测试也通过。
- **默认构建**。初次并行构建 APK 和跑应用单测时磁盘用尽，原生库合并失败，54 项测试失败。释放临时编译缓存并分开重跑后，Linux 桌面 918 项、共享桌面 1,069 项、Android 共享宿主 605 项、应用单测 2,980 项通过，应用跳过 33 项。Debug APK 通过完整性与签名检查，包名 `com.reverie.paint`，架构 arm64-v8a。国际化、架构、桌面 JNI 和 Android 双 ABI 检查通过。未运行 lint，未安装 APK，未实测原生 Windows、Android 真机、GPU 和数位笔。

### 快捷颜色窗跨会话恢复、选区顶点和素材预览

本轮对照 Android 主分支 `a7c96e79`。涉及的 Android 源码与本地参考 `dae49a3b` 相同。快捷颜色与素材实窗对照使用 `cf8615df7`，滚轮修复后的包为 `9ad0d20ee`，两端便携包使用联调版 RevoUI `ef256d1`。测试使用中文和软件渲染。Windows 包在 Wine64 下运行。

- **常驻窗与临时窗**。以前切图会连同普通浮层一起关闭常驻调色窗。按 PaintViewModelQuickWindows 改为共用 WorkspaceWindows 的常驻开关。布局备份读写 `quick_color_open`、`quick_color_collapsed`、`quick_color_anchor_land` 和 `quick_color_anchor_port`。方向按画布宿主宽高判断，横竖分别保存离最近两条边的像素边距。只改变窗口尺寸时可以借用另一方向的边距，不写入新方向。
- **连续三次启动**。贴边和悬浮布局分别使用一份独立配置。在 950 × 620 窗口打开常驻窗，拖动并收起后退出。第二次启动展开主色球，调整到 810 × 850，拖动竖窗，切回横窗，关闭后重开，再按 Esc 退出。第三次启动前关闭跟随指针，按住 Q 拖动临时窗并松开，再打开常驻窗并切换方向。两端分别复核了 11 对本端恢复画面，每种布局均逐像素一致。共记录 38 对跨端画面，贴边关闭或收起时相差 77 个像素、展开时 499 个，悬浮分别相差 95 和 517 个。
- **定位差异**。桌面把整个窗限定在可见区域。Android 也保存旧版绝对坐标字段，桌面只使用新边距字段。桌面跟随指针的临时窗默认展开，临时折叠和拖动都不会写回常驻窗。专业布局仍保留独立停靠与临时面板行为。
- **多边形预览和历史**。在专业布局画两笔，放大后点顶栏撤销，再按下第一个顶点。改动前 Linux 的文档撤回条覆盖顶点工具栏，点击 (305, 194) 时首点圆心是 (304, 188.5)。现在多边形保留浮点坐标，确认时再取整。Android 与桌面共用虚线、首点白心色环和后续黑边白心。多段套索仍用原有采样规则。开始草稿就撤下文档滑条并取消未完成的拖动目标。修复后两端圆心均为 (305, 194)。Linux 对照旧版、放大后撤销第三点再补回、确认、撤销、重做和保存，两层图像和三个选区逐像素一致。
- **工作台预览**。按 BrushStudioTips 的预览复用和 BrushStudioScratchpad 的 12 dp 网格对照。纹理网格与选中卡片共用主题底色。普通桌面蒙版用黑色前景，主分支的单通道 GBR 预览使用白色前景。为保留深色主题下的辨识度，桌面笔尖仍用中性底。主副笔尖共用预览，纹理单独存放。每类最多 128 张，按 RGBA 估算最多 12 MiB。重设素材映射或解码器会替换该类缓存，释放缓存后已显示的图片可继续使用。两端在 950 × 620 窗口分别跑了 33 步。重复导入相同纹理后仍只有一张，损坏文件被拒后圆环笔尖保留。换成折角后再换回，移走源文件重启。两次试画取样区跨端差异均为零，笔画改变的透明度像素数均为 29,698，整层与 PNG 和 GBR 基线相同。重启后的副笔尖和纹理页面全窗仍分别相差 43,000 和 30,863 个像素，包含字体和布局间距差异。
- **验证**。默认 RevoUI 0.1.2 下分别通过 109 个快捷颜色相关测试和 456 个撤回条与笔刷相关测试。加入浮点预览后又在默认依赖下复测了 82 个桌面与 20 个 Android 共享宿主测试，并编译应用。最终联调版在 Linux 上通过 2,006 个桌面和共享测试、608 个 Android 共享宿主测试，应用单测 2,980 项通过、33 项跳过。Linux 实窗的 62 个 JAR 和便携包一致。Wine64 的 `cf8615df7` 通过 919 个桌面测试和 81 个共享界面测试，符号链接受限跳过 3 项。`9ad0d20ee` 再次跑完全部 922 个桌面用例，919 个通过、同样 3 项跳过。
- **滚轮输入**。在 (332, 369) 一次发送 18 格。Linux 的 AWT 收到 18 次 −1，Wine64 收到一次 −18。旧实现把每条事件都限制在一格内。两端各自保存的画面层和旧选区相同，但新存的多边形有 64,510 个蒙版像素不同。旧 Windows 包改为间隔 125 毫秒逐格发送，选区从 64,101 个非零像素变为 409 个，与 Linux 相同。共享 CanvasScrollZoom 现按格数和灵敏度直接计算，保留触控板小数累计、光标锚点和最终缩放限制。修复后复测单次事件和逐格滚动的画布区域 [50, 682) × [70, 495)，单次跨端差异从 38,152 降到零，逐格差异仍为零。再按原顺序先进入多边形工具、再一次发送 18 格并创建选区。新版 Windows 包保留了 409 个选中像素，两层画面和三个选区均与 Linux 及旧版逐格滚动的结果相同。
- **未解决的异常**。在 Wine64 上用 `cf8615df7` 记录事件时，按 F10 切换工具后发生一次访问冲突，Temurin 17 报告的栈经过 Skia 的 PictureRecorder.finishRecordingAsPicture 与 `skiko-windows-x64.dll+0x62150`。相同输入在同一包重试通过，暂不能确定触发条件或归因于平台。仍需原生 Windows 对照。
- **检查范围**。国际化、架构、桌面两端各 123 个 JNI 导出和 Android 两套 ABI 的 JNI 与原生符号检查通过。按要求暂缓 lint。未验证原生 Windows、Android 真机、数位笔和 GPU 后端。

### 滤镜投影、全窗口调参与渐变色标

对照 Android 主分支 `a7c96e79`，相关源码与 `dae49a3b` 相同。使用 `1a6fded6f` 两份 x64 便携包及本地 RevoUI `ef256d1` 联调。Linux 和 Wine64 分别用独立配置启动，中文、软件渲染、窗口内容 950 × 620。

- **反相滤镜**。旧包 `9ad0d20ee` 在 Windows 兼容环境复现。反相层设为正片叠底，画布又对滤镜结果执行一次混合。在六色色条上栅格化，取样 [90,642) × [160,508) 有 159,732 个像素突变。6c139b9bf 按 ReverieCoreRender 的画布路径在普通、组内与剪贴成员处按不透明度替换投影。组和剪贴基底最终叠加仍使用各自的混合模式。
- **栅格化实测**。打开图层菜单先取消，再确认、撤销、按自定义 F6、再次撤销、重做、保存和重启重开，共 11 对画面。除菜单和确认框遮挡时，取样区在各步及跨端均无差异。解码两端 ORA，1440 × 960 的颜料层等于源色条逐通道反相，背景不变。这个单层样例不代表多层分开栅格化时一定保持外观。
- **滤镜工作区**。68ded682c 解除滤镜库对画布位置的依赖。专业布局切到遮挡画布的图层标签后，滤镜分类和直接快捷键均可进入。对照 PaintingPage，三种布局调参时让画布占满窗口。共享界面场景覆盖应用、放弃、镜像与视口还原。桌面退出时保留固定面板，Android 贴边或悬浮入口可能解除图层面板固定。
- **色标实测**。1a6fded6f 对照 LayerGradientEditor 的完整调色器入口。专业布局打开渐变映射，切换方块及色卡后取消。重进，输入 FF0000，确认后放弃滤镜。重复后应用、撤销、重做、保存，重开检查色标，共 33 对画面。两端在 [90,642) × [160,526) 各有 6,083 个像素从原画面改变，放弃和撤销均恢复。对应步骤的画布取样跨端一致。ORA 保留原画，仅映射的首个色标由黑改红。画笔主副色和填充渐变的配置不变。整窗仍有字体、控件高度和光标差异。桌面另保留色标透明度调节。
- **回归**。发布版 RevoUI 0.1.2 通过 264 项定向测试。联调版 Linux 桌面及共享模块通过 2,012 项，Android 共享宿主通过 608 项，应用单测通过 2,980 项、跳过 33 项。Wine64 桌面通过 922 项，3 项符号链接检查因环境限制跳过，另通过 48 项共享界面测试。Linux 实窗的 62 个 JAR 和便携包一致。两端便携包、架构、国际化和原生库检查通过。按要求暂缓 lint。
- **待核实**。滤镜本身作剪贴基底的取样、剪贴模糊的透明度在 Android 交互画布和原生 Krita 合成路径存在差异，不能由此次色条实验判定。未实测原生 Windows、Android 真机、数位笔或 GPU。

### 填充渐变预设、色标操作与剪贴滤镜

以 Android `a7c96e79` 的 GradientPickerDialog、GradientPresetManager 和 ReverieCoreRender 交互画布为参考。两端实窗使用 `8e74c29d8`，本地 RevoUI `ef256d1`、中文、950 × 620、软件渲染。Windows x64 包在 Wine64 运行。

- **色标与预设**。c4fec586b 提取八组经典填充渐变，32 枚色标及五套资源名称与原版一致。六组同名的滤镜渐变与填充渐变色值不同，保留两套数据。8e74c29d8 将填充弹窗调整到 360 dp，使用共享标题、操作、调色器和两列 38 dp 色带。桌面另保留右上角更多按钮，切换到精确数值、渲染方向、插件资源及 GGR 文件操作。调色器支持透明度。
- **实窗发现的问题**。初版选择第二枚色标时，百分比多出一位，右侧操作换行导致色带上移 18 像素。同一轨迹的下一次拖动落空。为操作栏两侧预留宽度，在场景测试检查调色前后轨道位置。另一次实测保存后返回了经典页。桌面宿主在写库期间移除了对话框，恢复时丢失内部状态。保存和删除期间保持对话框挂载，操作结束后核对所选色标及当前页。
- **剪贴滤镜**。dca4af7bc 以透明图像作为剪贴链起点，允许链内模糊改变覆盖度，保留非剪贴的继承透明度行为。用透明层上的黑色圆环和剪贴的高斯模糊层，半径 16。旧 Linux 包的滤镜开关在 [90,642) × [160,526) 取样区无差异。修复后开关相差 16,958 个像素，其中 10,885 个位置此前为白色。另用单行样例检查蒙版、精确 Alpha、反相和边缘滤镜作为剪贴基底、跨瓦片及组内合并。
- **画面对照**。剪贴模糊 5 对，填充渐变 27 对。两端打开同一测试作品，Shift+G 后点色带，选择深海幽蓝。点第二枚色标、取消调色，从 (430,169) 拖至 (476,169)，第二枚色标从 35% 移至约 50%。均匀分布并反转后，保存个人预设，改选日落暖金，再从自定义页套回。沿 (150,345) 到 (578,345) 拖动，按 Enter，撤销重做、保存重启，新增再删除第二份预设。两端各保留一份，四个色标的颜色及位置一致，绘制方向均未反转。预览、提交、撤销、重做、保存和重开各自的画布取样 [90,642) × [160,505) 跨端无差异。解码两份 ORA，背景、颜料层和合成图三个 1440 × 960 位图跨端逐像素相同。整窗仍有字体、图标和控件高度差异。
- **测试稳定性**。f69016601 在变更视口后先完成场景重绘，再采集基准帧。首次联调全量回归中，一项长按对比后拖动的测试在预览回调前读取了原图标志。b1fc6270c 等待同一异步回调完成，保留温度参数及原图层断言。复跑通过。
- **未解决的异常**。Wine64 首轮填充实测中，收到 Shift 按下后、收到 G 之前出现一次原生访问冲突，Temurin 17 的 AWT 事件线程经过 WinNTFileSystem.getBooleanAttributes 和类加载器，栈顶为 ntdll 的 RtlFreeHeap 与 unsafe_block_from_ptr。已留存该次崩溃报告。同包同脚本第二次完整通过，另起两个进程重测首次 Shift+G，打开工程、选择工具与打开编辑器这三步的整窗截图都与成功轮一致。无法确定原始故障原因，也不能断定与此前的 Skiko 访问冲突同源。
- **范围**。默认依赖下 221 项定向测试通过，调整色带位置后复测了渐变与画布滤镜场景。联调版 Linux 桌面和共享模块通过 2,024 项，Android 共享宿主通过 611 项，应用单测通过 2,980 项、跳过 33 项。Wine64 下桌面 927 项通过、3 项符号链接测试因环境限制跳过，另通过 61 项共享界面测试。Linux 的 62 个运行 JAR 与对应便携包一致。两端各 123 个桌面 JNI 导出、Android 两套 ABI 各 430 个 JNI 符号、依赖闭包、国际化和架构检查通过。暂缓 lint。未验证原生 Windows、Android 真机、数位笔、GPU 及可选 Linux Krita 后端。原生 Krita 强制刷新时的 PSD 合成图与交互画布在剪贴透明度方面仍需分开对照。

### 视图旋转、导航器、粘贴与变换暂存

Android 参照 `a7c96e79` 的 ShortcutCatalog、ReferenceWindow、PaintingPage、CanvasOverlay、PaintViewModelSelection 和 ReverieCoreIO。Linux x64、Windows x64 包来自 `aaec9f130` 和 RevoUI `ef256d1`，均在 950 × 620 中文专业工作区使用软件渲染。Windows 程序运行于 Wine64。

- **旋转和粘贴**。在 1440 × 960 ORA 上按 Shift+R、6、自定义的顺时针 90° 键、回正、4 和 6。含起点的七幅画布取样区 [50, 680) × [73, 505) 在两端逐像素相同。接着按 Ctrl+A、Ctrl+C、Ctrl+V，方向键微移，Esc 取消。另用 StudioTransformWorkspaceSceneTest 在锁定布局下让图层标签遮住画布，验证粘贴确认、变换取消、标签恢复和预览位置。
- **导航器**。按 Ctrl+1 放至实际像素，打开导航器。从框外 (109, 241) 拖到 (146, 229)，收起控制栏。从框内 (275, 227) 拖到 (295, 199)，再双击居中。检查主画布右侧 [475, 680) × [75, 610) 和预览内部 [75, 432) × [130, 350)。框外平移和双击只改变预览，控制栏收起后预览位置不变。点适配并关闭面板后，画布回到初始状态。
- **静态 REVP**。按 Android 存储协议在桌面样例中插入变换前、后两张临时灰度蒙版，夹在左侧矩形和右侧圆形之间。修复前打开报损坏。修复后历史只显示两项，按顺序载入可见两种轮廓。右侧圆形不含当前层墨迹，点擦除后出现空内容提示，原文件字节不变。文件测试另覆盖另存 REVP 和 ORA、重开逐字节核对蒙版、重复 ID、损坏掩码和未知保留名称。样例由程序构造，仍需 Android 设备实存工程交叉验证。
- **魔棒与相似色**。按 Ctrl+1 后，在 (482, 123) 取样黑色圆环，分别采集释放后和白环消失后的画面。魔棒只选连通部分，相似色跨越不相连的圆环。白环显示 450 毫秒，选区边界虚线按各自窗口的动画时钟绘制。
- **验证边界**。发布版 RevoUI 定向编译与回归通过。联调版 Linux 桌面和共享测试 2,036 项通过，Android 共享宿主 613 项通过，应用单测 2,980 项通过、33 项跳过。Wine64 桌面 931 项通过，三项符号链接用例因环境限制跳过，另通过 55 项共享界面测试。本轮 38 对截图中，上述画布取样区有 20 对逐像素相同。其他帧包含文字栅格化、选区虚线和斜纹动画差异。圆形选区擦除提示消退后，空白区两端的斜纹相位相差 5 个像素，在 [290, 329) × [325, 351) 补偿平移后相同。未验证原生 Windows、Android 真机、数位笔或 GPU。

### 跨作品切换与参考窗隔离

对照 Android `PaintViewModelReferences` 和 `ReferenceWindow`。两端均用相同内容、同为 1440 × 960 的两份 ORA，在专业工作区按 Ctrl+1，打开导航器，向右 37、向上 12 像素平移预览，点预览收起控制栏。按 Ctrl+O 打开第二份，再次打开导航器并切到实际像素。

- **复现和修复**。在各自平台内对比第一次打开导航器和第二份作品的相同视图，取样区 [68, 434) × [90, 401)。`aaec9f130` 的 Linux、Wine64 均有 57,368 个像素不同，第二份和第一份折叠后的画面完全一致。`7ba592ed3` 两端各为 0 个不同像素，缩略图居中、上下控制栏可见。保留前后共 13 对窗口记录。
- **状态边界**。新建、成功打开和返回首页会重建参考窗，旧参考图读取结果和错误不再发布到新作品。打开失败或保存当前作品时保留视图。StudioNavigatorSceneTest 验证同尺寸下的拖动重新绑定，DesktopSessionTest 验证切换成功和失败两条路径。尚未实现 Android 按工程恢复参考图和两页变换、导航器双指缩放及旋转。
- **素材预览回归**。第一次整组运行时，BrushAssetPreviewsTest 切回第一个纹理库后读到了第二个库的绿色。单跑旧用例 25 轮未复现。改为在绘制时记录本帧使用的库、笔尖类型和可见性，只采集目标请求的第一个绘制帧，仍断言像素及解码次数。新测试连跑 100 轮共 400 项通过，完整界面套件也通过。
- **实窗复跑**。新包重走前节 38 对画布与选区轨迹，取样区 20 对逐像素相同。透明底高斯模糊剪贴层的显示、隐藏、撤销、重做与再次撤销共 5 对画布取样一致。用 Wine64 切换作品的首次实窗流程完成后，JDK `sun.java2d.Disposer` 输出一次 `Exception while removing reference.`，进程正常退出。再次运行未复现，原因未确认。
- **自定义纹理与蒙版笔尖**。最终包再跑 29 对实窗记录。取消后导入 40 × 16 五阶灰度 PNG，重复导入仍只存一份。选圆环 GBR，导入截断的 GBR 后圆环仍在，再换折角、换回圆环。两张 32 × 32 笔尖的覆盖值与输入逐字节一致，两次试画的取样区 [582, 913) × [155, 472) 分别在两端逐像素相同。换回后试画板清空，空白提示文字在此区域内相差 868 像素。画布落笔改变 29,698 个透明度样本。撤销、重做、保存、重启、同处再画、再次撤销均通过。保存的 ORA 背景层、绘画层与合成图在两端逐像素一致。
- **回归范围**。联调版 Linux 及共享模块 2,038 项通过，Android 共享宿主 613 项通过，应用单测 2,980 项通过、33 项跳过。Wine64 桌面 932 项通过，3 项符号链接测试跳过，另通过 60 项共享界面测试。继续保留原生 Windows、Android 设备、数位笔和 GPU 的实测缺口。

### 参考窗的两页交互和作品缓存

对照 Android 主分支 `a7c96e79` 的 ReferenceWindow、PaintViewModelReferences 与 ProjectReferences。桌面验证版本 `50d5517b9`，联调 RevoUI `ef256d1`。Linux x64 和 Wine64 下的 Windows x64 便携包均使用软件渲染、中文、950 × 620 内容区和专业布局。用隔离的本机设置将导航器绑到 F5，选择参考图片绑到 F10。用实际窗口和文件选择器操作，复查时使用 1440 × 960 的圆环画作和 720 × 480 的红蓝色块参考图。

- **状态边界**。工作区的图片页、画布页共用去色、镜像、控制栏折叠，各自还原缩放、平移、旋转。允许旋转和显示视口框随全局设置。贴边、浮动布局按作品恢复参考面板开关，专业布局保留当前停靠状态。用会话测试检查从贴边布局到浮动布局，再到隐藏且锁定的专业布局。
- **移走原图再启动**。图片页滚轮放大、拖动、镜像、去色。画布页从框外 (109, 241) 拖至 (146, 229)，隐藏视口框，禁止旋转。回到图片页，关闭进程，移走原 PNG 再打开同一 ORA。比较预览区 [75, 435) × [130, 369)，两端各自的图片页和画布页与退出前均相差 0 像素。将画布预览回正后改变 17,453 个像素，图片页仍相差 0 像素。
- **跨平台画面**。选择导入、缩放、平移、翻转、去色、两页切换、视口框开关、重启和回正等 15 个无菜单步骤。Linux 和 Wine64 的上述预览区逐像素一致，完整窗口每步有 15,324 至 15,562 个像素不同，差异包括文字和控件渲染。这个比较不包含 Android 设备截图。
- **按下与松开取色**。点击取色按钮，按住 (167, 200) 和 (304, 200) 时保持原前景色，松开分别得到 RGB (234, 31, 72) 和 (34, 79, 224)。镜像后在 (304, 200) 取到红色。切到画布页，在 (248, 252) 长按，取色环按偏移落在圆环上，松开得到 (127, 127, 127)。两端结果一致。
- **清除后重开**。两端清除图片再退出，移走原图并冷启动，均回到空参考窗。各自退出前后，取样区相差 0 像素。两平台之间该区域有 994 个像素不同，集中在选择图片按钮的文字范围 [194, 314) × [242, 259)。两组操作都验证了 ORA 字节未变。对照页新增 37 对截图，含菜单和取色环。
- **未解决的停顿**。Wine64 取色实测首轮，Ctrl+1 收到两次按下，未收到释放。首次截图后超过一分钟无进展，AWT 事件线程累计用时 78 秒，终止该隔离进程。未取得此次停顿的调用栈。另一次虚拟显示器断开。保留日志，在独立测试驱动中加入停顿线程采样，使用相同便携包和按键时序复跑，Ctrl+1 和取色成功。还需用原生 Windows 复核，不能据此认定问题已解决。
- **隔离与清理**。覆盖另存、导出、同名重开、损坏缓存、改名、文件锁和隐私清理。新建、按模板创建和紧急恢复副本从空参考窗开始。桌面暂存每个作品的一张参考图，仍缺 Android 的多图相册。外部文件管理器改名不会迁移记录，清缓存时会一并移除旧记录。
- **回归范围**。默认依赖定向测试 55 项通过。联调 Linux 与共享模块 2,062 项通过，Android 共享宿主 613 项通过，应用单测 2,980 项通过、33 项跳过。Wine64 桌面 944 项通过，4 项符号链接用例跳过，另通过 71 项共享界面测试。Wine64 的 JDK 字体布局和 FreeType 本机调用出现 JNI 检查警告。原生 Windows、Android 真机、数位笔和硬件渲染仍待验收。

### 多图参考相册与旧缓存升级

核对 Android 主分支 `a7c96e79` 的 ReferenceAlbumPickerSheet、ReferenceWindow 和 PaintViewModelReferences。多图首测与旧缓存升级使用 `1b70bdb1b`，空窗样式修正及多图复测使用 `f612e6716`、联调 RevoUI `ef256d1`，中文专业工作区，950 × 620，软件渲染。Linux x64 和 Wine64 下的 Windows x64 均用窗口、系统文件选择器与隔离配置。Android 与桌面共用相册界面、排列算法、绘制与反向取色。Android 仍通过媒体库权限读取相册，桌面只列出作品已有副本和用户手动选入的文件。

- **多选和顺序**。用 F5 打开导航器，点“图片”，用“系统文件”同时选择圆环图和色块图。确认系统选择器后返回相册，取消先选的圆环图再选回，勾选序号和顶部缩略图跟随新顺序。确认后色块在上，圆环在下，保留原宽高比。
- **取色**。点击吸管，(217, 150) 为红色 RGB (234, 31, 72)，点击两图间隙 (254, 249) 后仍是红色。(292, 153) 取到蓝色 (34, 79, 224)，下图 (256, 328) 取到白色。共同水平镜像后在 (292, 153) 取到红色。两个平台结果一致。
- **确认与取消**。首轮在两端清空勾选后关闭弹窗，完整窗口均与打开相册前相差 0 像素。退出并移走原始 PNG，重开同一作品，图片顺序和镜像不变。取消第一张并确认后，窗口只显示圆环。再次清空并确认回到空参考窗。检查 ORA 逐字节未变。
- **旧缓存实测**。用 `50d5517b9` 的 Linux 版本写出的 RRF1 记录，在两个平台的独立配置中模拟升级。旧图源不在场，首次打开时图片预览与旧版相差 0 像素。切换水平镜像后差异为 47,728 像素，写出 RRF2 格式。再次启动后与关闭前相差 0 像素，打开相册看到原有单图。关闭未改动的作品不会再改写缓存。
- **空参考窗与截图**。发现原桌面入口使用高亮主按钮，改为与 Android 共用面板底色、8 dp 圆角基值、13 sp 字号和内边距。两端分别从“图片”页签和“添加图片”进入相册，两种入口在各自平台打开的窗口相差 0 像素。对照集含修正前的空窗，共 31 对截图。最终版本在排列、取色、镜像、取消、重启和单图保留等 11 个步骤中，预览区域 [75, 435) × [130, 369) 跨平台差异为 0 像素。空窗在按钮处仍有 426 个像素差异，文字渲染可见不同。保留完整窗口，不将预览区结果推及全界面。
- **回归范围**。修正按钮前，默认依赖 84 项定向测试通过，涵盖选择上限、累计解码预算、坏图、路径隔离、解码完成前的文件名、取消及延迟回调。最终联调版 Linux 和共享模块 2,083 项通过，Android 共享宿主 616 项通过，应用单测 2,980 项通过、33 项跳过。Wine64 在修正按钮前桌面 956 项通过，4 项符号链接测试跳过，另通过 79 项共享界面测试。最终包在 Wine64 定向复测 223 项桌面用例，另跳过 1 项符号链接测试。原生 Windows、Android 真机、GPU 和笔输入仍待实测。此轮未验证此前 Wine64 的 Ctrl+1 停顿是否已解决。
- **魔棒反馈测试**。最终包在 Wine64 首次跑 80 项共享界面测试时，StudioCanvasTest 的点按白圈断言失败，整组重跑通过。单独运行原测试 20 次失败 2 次。诊断时发现画布收到 (512, 320) 和松开事件，首帧仍为黑色，下一帧环上红色通道为 0.851。测试 `7e1767538` 先排空待绘帧再取样，增加落点与结束断言，保留原像素阈值和负向检查。未改应用绘制或 450 ms 时长。首次压力测试 20 次均通过，但外层脚本返回 1。随后共享界面 80 项、两次独立启动各 20 次重复均通过，Java 和外层脚本都返回 0。Linux 另跑 63 项相关测试通过。

### 静态 WebP 纹理与同名蒙版笔尖

对照 Android 主分支 `a7c96e79` 的 PaintViewModelBrushIO、ImageImportHelper、ResourceStore 和 BrushStudioTips。桌面验证使用 `c3cd28525` 的普通光栅版，联调 RevoUI `ef256d1`，软件渲染，中文深色专业工作区，内容区 950 × 620。Linux 使用安装目录运行，62 个 JAR 逐一与便携包比对。Windows x64 使用便携包内的 JVM 和 DLL，在 Wine64 隔离环境下操作，未在原生 Windows 或 Android 设备复测。

- **来源与方向**。以前选择器允许 WebP，读取时却要求与桌面无损导出一样只有一个 VP8L 块。现将工作台单帧素材与作品打开范围分开。BrushWebpTest 覆盖不透明 VP8、独立 ALPH 与 VP8、VP8X 内嵌 VP8L、方向 6、半透明覆盖值、截断及动画标记。选择器仍只将规范化的 PNG 交给纹理和静态图片蒙版库。
- **名称与选择**。先取消，再导入 Etching.webp，提示显示 Etching.png，重复导入 Copy.webp 只留一张。圆环 Halo.webp 试画后尝试截断图片，仍选中圆环。再从另一目录导入同名折角，按 EXIF 转正，参数页显示 Halo_5335375d.png。网格仍按主分支单行省略长名称。桌面重名后缀取已有 SHA-256 前 8 位，Android 使用 MD5 前 8 位，字符可能不同。旧库重名只在显示时区分，预设仍按原资源 ID 选取。
- **试画与落笔**。实窗对照共 35 对。圆环和折角的 331 × 317 试画取样区在两端均相差 0 像素。换回圆环后试画板清空，同端与最初空板相同，跨端 868 个差异像素均落在中央提示文字范围。两端在同一条轨迹落笔，作品中有 29,698 个像素的 Alpha 发生变化，保存的 ORA 中两张图层 PNG 逐字节相同。
- **撤销与重开**。撤销、重做、保存、移走 WebP 源文件后重开、同处再画并撤销，各阶段两端 552 × 348 的画布取样均相差 0 像素。确认重开后仍选中圆环和原纹理。副笔尖页全窗仍有 42,998 个像素不同，纹理页为 30,863 个，字体、行高和控件位置仍需在原生 Windows 上对照。
- **回归**。首次全量运行时，DesktopBrushPngOrientationTest 仍要求八张不同方向的同名图片都显示 Stencil。更新为逐条核对名称与重新载入的标签，保留原有蒙版、像素、缩略图和去重断言。复跑后 Linux 桌面及共享模块通过 2,090 项，Android 共享宿主通过 616 项，应用单测通过 2,980 项、跳过 33 项。默认依赖另测 51 项通过。Wine64 桌面通过 963 项，4 项因不支持符号链接而跳过，另通过 111 项共享界面及笔刷测试。Windows JVM 的字体栈仍有 JNI 检查警告。

### 羽化选区、像素滤镜与滤镜图层

核对主分支 `a7c96e79` 的 CanvasTouchViewRender、CanvasOverlay、CanvasOverlaySections、ReverieCoreFilterPreview 和 ReverieCoreInternal。普通光栅版使用 `2de9b575c`，联调 RevoUI `ef256d1`。专业布局、中文深色主题、950 × 620 内容区、关闭动画、软件渲染。Linux 用安装目录运行，62 个 JAR 与便携包逐一比对。Windows x64 使用便携包自带的 JVM 和 DLL，在 Wine64 下实测。

- **选区与辅助线**。旧版在打开滤镜库或进入全屏调参时跳过了画布覆盖层。改后保持活动选区轮廓，选择工具显示选区外斜纹，画笔只显示轮廓。像素网格和构图辅助线按开关显示，变换模式仍隐藏选区。StudioCanvasTest 分别模拟原图、替换预览、换工具、变换、退出和高倍缩放。Linux 新旧版共 9 对截图，均对同一画稿羽化后执行 8 px 高斯模糊。
- **羽化边缘**。取 1440 × 960 原始颜料层、未限定选区的全画布高斯模糊结果、存入工程的选区蒙版，在 Linux 上执行主分支原有的 `blendWithSelectionMask`，仅适配 Qt 和 Krita 的缓冲读写。共 32,840 个像素的覆盖率介于 1 和 254。旧版按笔画的预乘方式混合滤镜，1,400 个边缘像素的颜色不同，透明度和选区外像素一致。改为对直通通道逐个插值。此项单独核对选区混合，未对照 Android 设备的高斯内核与显示链路。
- **颜料层与调整层实窗**。两端颜料层各有 56,181 个像素改变，和上述选区函数的输出逐像素相同。另对有活动选区的高斯模糊图层从 16 px 横拖至 31 px，取消后重试，应用、撤销、重做、取消选择并保存。重开后参数为 31 px，合成图改变，两张原始画层不变。两组 ORA 在两端的颜料、背景、合成图和选区蒙版均逐像素一致。
- **显示差异**。44 对截图的固定画布取样区均相差 0 像素。普通布局取内容区内 [90,642) × [160,526)，全屏调参取 [72,878) × [60,525)。全窗口仍有差异，例如高斯模糊预览的颜料层为 5,409 个像素、调整层为 5,668 个，包含两端控件文字与字体栅格化差异。
- **引擎与回归**。透明渐变映射的全部 256 个选区覆盖率、反相调整层下两张颜料层的半选模糊在改动前均失败。修复后引擎定向 96 项、界面定向 70 项通过。联调版 Linux 桌面和共享模块通过 2,094 项，Android 共享宿主通过 616 项，应用单测通过 2,980 项、跳过 33 项。Wine64 桌面通过 965 项，跳过 4 项符号链接测试，另有 89 项画布、滤镜、变换及选区界面测试通过。Windows JVM 字体处理仍有 JNI 警告，原生 Windows、Android 真机与 GPU 渲染待核对。

### 双指接管与变换视图下的选区落笔

对照 Android 主分支的 CanvasTouchViewTouchDispatch 以及共享 CanvasViewTransform。桌面本地版本 `8b9b0e313`，实窗联调 RevoUI `ef256d1`，专业布局、中文、软件渲染，关闭动画。

- **问题和修复**。普通画布只跟随第一指，第二指按下后已经显示的红色试画像素仍然存在。现在普通画布与滤镜预览共用双指导航。接管前取消暂存笔画、选区预览和长按取色计时，快速形状的约束与编辑仍由原手势处理。两指中心平移，缩放和旋转围绕移动后的中心，锁定时只平移。换指、停顿或位置跳变时重新取基准。手写笔可直接接管。
- **合成输入**。StudioCanvasPinchTest 覆盖镜像旋转后的锚点、锁定、禁用旋转、单指短时补偿、长按与笔指切换。DesktopSessionTest 在原生画笔已显示红色后再加入第二指，检查原像素、未修改标记和撤销历史。镜像后将两指向量从 (200,0) 移到 (240,40)，剩余一指再平移 (−30,−40)，独立投影后试画和新建选区，验证内部着色、外部透明和取消预览保留旧选区。默认 RevoUI 下 92 项界面及 2 项会话定向测试通过。
- **实窗键鼠**。Linux x64 和 Wine64 下 Windows x64 包分别打开 1440 × 960 双层 ORA，顺时针转 90°、水平镜像，在 (366,345) 上滚 4 格。从 (282,248) 到 (441,428) 拉椭圆选区，用 80 px 画笔横划 y=321，再撤销、重做、取消选择、复位、保存并重开。反算文档椭圆包围框为 [615,839) × [386,584)。两端颜料层 RGBA 完全相同，变化的 15,442 个像素均与椭圆相交，笔迹中心误差不足 1 个文档像素。
- **对照与限制**。14 对 950 × 620 截图在 [90,642) × [160,526) 画布区逐像素一致。全窗口仍相差 14,262–15,660 个像素，包含文字及控件渲染差异。Linux 桌面和共享模块通过 2,103 项，Android 共享宿主通过 616 项，应用通过 2,980 项、跳过 33 项。Wine64 桌面通过 967 项、跳过 4 项符号链接测试，另有 96 项场景测试通过。实窗没有注入多指，独立触点依赖输入后端，仍需原生 Windows、Android 真机、触摸屏和数位板验证。

### 单指长按映射与按住旋转画布

对照 Android 主分支的 SettingsTabPage、GestureConfig、CanvasTouchView 及 CanvasTouchViewTouchDispatch。实窗版本 `fafee3ced`，联调 RevoUI `ef256d1`，中文、专业工作区、950 × 620、软件渲染，关闭动画。

- **共享界面**。Android 和桌面使用同一组映射行、选择弹窗、单选项和重置按钮，迁移五种语言的 8 个资源键。Android 保留原有绑定冲突说明。桌面接通吸管取色、按住旋转和禁用，颜色设置中的长按取色开关同步。旧配置关闭长按取色的用户仍为禁用。备份导入识别 Android 新旧方向的长按映射，无法识别的动作保留桌面当前值。桌面导出单独存动作，避免截断 Android 的完整手势表。
- **旋转**。在 (366,214) 按住鼠标左键 1.1 秒，移到 (486,344) 取基准角，经过 (451,430)，再移到 (366,464) 松开。以快捷键顺时针转 90° 的画面为对照。首次移动不旋转，随后复用按住 R 旋转的角度计算和直角吸附。长按后松开不触发轻点复位。重开同一作品再转一次，回设置恢复默认手势。
- **实窗**。Linux x64 和 Wine64 的 Windows x64 便携包各记录 22 帧。各端吸附 90°、松手、再次长按不动和重启后旋转，与本端快捷键对照全窗口相差 0 像素。恢复默认后取色开关开启，手势页与初始页边框相差 3 个像素。作品与测试前逐字节一致。跨平台 14 对无设置浮层截图的中央区域 [90,642) × [160,526) 相差 0 像素，8 对带设置浮层截图有文字行高、边框等差异。全部 22 对截图的全窗口分别相差 14,262–38,689 个像素。
- **运行风险**。Wine64 首次启动在第一张截图前发生访问冲突，AWT 事件线程从 SkiaLayer.update 经 Managed.close 进入 skiko-windows-x64.dll+0x614c1。相同便携包在另一份隔离配置下完成操作与重启。尚未排除原生 Windows 的运行时风险。
- **回归**。默认组件版首轮释放坐标跨过画布，Compose 在抬起前补发移动。场景改为同点释放，另在旋转模型直接验证不同释放坐标不会改变角度。多边形顶点截图有一次失败，定向复跑和全量均通过，未确认偶发原因。默认版定向界面及手势 84 项、偏好和备份 54 项通过。联调版 Linux 桌面与共享模块通过 2,110 项，Android 共享宿主通过 616 项、应用通过 2,980 项并跳过 33 项。Wine64 桌面通过 970 项，跳过 4 项符号链接测试，另有 108 项场景及手势测试通过。

### 点选图层与触点弹窗

对照 Android 主分支的 ReverieCoreLayers、CanvasShortcutTouch、PaintViewModelInputConfig 和 LayerHitPopup。实窗版本 `4bfd4a31c`，联调 RevoUI `ef256d1`，中文专业工作区、950 × 620、软件渲染，关闭动画。

- **共用界面**。Android 与桌面共用弹窗布局、定位、动效及五种语言的资源。桌面通过单指长按或快捷键查询，快捷键默认未分配。画布外按键后等待下一次点按，可用 Esc 取消。查询结果返回前若已取消、换文档或再次查询，丢弃旧结果。
- **命中规则**。触点附近 9 × 9 文档像素中，图层自身任一像素的 alpha 大于零即命中，按从上到下的顺序排列。跳过背景、组、调整层、隐藏分支及自身不透明度为零的图层。保留锁定层，忽略蒙版和剪贴效果。Android 通过精确边界决定是否补查临时笔迹，桌面在活动层采样范围无墨时补查临时笔迹。绘制中不开放查询。
- **操作**。Linux x64 及 Wine64 下的 Windows x64 包分别打开含重叠圆环和隐藏副本的 ORA。测试配置将长按绑定为点选图层，临时分配 F4。悬停 (367,267) 触发查询，只列出线稿和底稿。选择底稿后画布像素不变，图层面板切换。长按、松开及画布外按键再单击的弹窗，在各自平台全窗口逐像素相同。空白处显示未命中提示。切回线稿后顺时针旋转 90° 并水平镜像，改在 (443,343) 仍命中相同图层。Esc 退出还原原画面。重启后手势绑定保留，弹窗与初次查询相同，画稿文件字节未变。
- **对照**。两端各记录 20 帧。11 对无触点弹窗和设置浮层的截图，中央区域 [90,642) × [160,526) 相差 0 像素。6 对触点弹窗相差 552–1,221 像素，3 对设置浮层相差 2,596–16,649 像素。20 对全窗口相差 14,671–42,387 像素。两端字体和控件渲染仍有差异，未在原生 Windows 或 Android 真机进行逐帧对照。
- **回归**。Linux 桌面与共享模块通过 2,123 项，Android 共享宿主通过 616 项，应用通过 2,980 项、跳过 33 项。Wine64 桌面通过 977 项、跳过 4 项符号链接测试。114 项场景测试首轮有 1 项在镜像旋转后读不到多边形顶点。相同程序下，原单帧测试连续运行 30 次失败 3 次，改用已有双帧取样及同步调度后 30 次均通过，114 项复测通过。未改动生产绘制代码，尚无法排除第一帧显示延迟。

### 单指双击与首击笔迹回退

对照 Android 主分支的 CanvasTouchViewTouchDispatch、GestureConfig、SettingsTabPage 及 PaintViewModelInputConfig。版本 `6255af58b`，联调 RevoUI `ef256d1`。两端使用同一份多层圆环画稿、950 × 620 中文专业工作区、软件渲染，关闭动画。

- **识别范围**。画笔、橡皮、涂抹和液化中，单指按压小于 320 ms、释放偏移小于 16 dp，之后 40–350 ms 内再次在初始点 36 dp 范围内按下，使用第二次按下的位置。鼠标额外要求 AWT 原生左键点击计数依次为 1 和 2。手写笔、修饰键拖动、双指导航和工具专属手势不走这条路径。Compose 合成事件验证时间与距离边界、偏移、镜像、旋转、失焦和异步响应。
- **历史保护**。首击在抬起时照常提交。第二击回退前核对引擎队列中的文档身份和修订号。若首击没有改变像素，保留之前的历史。若中间有其他编辑或切换文档，旧请求失效。使用同一轮事件派发中的两次操作验证首击尚未发布时仍能回退，另外检查空白擦除、锁定图层、回调只消费一次及跨文档隔离。与主分支一致，撤回的第一击可以重做，最近使用颜色保留。
- **设置**。双击默认点选图层，可改为吸管取色、快速适应画布、重置画布旋转或禁用。主分支将手势的吸管动作派发为 `open_color`，桌面同样打开颜色面板。长按和双击可以绑定相同动作。复用映射行、操作选择框、重置提示和五语资源，兼容新旧 Android 备份格式。
- **实窗操作**。在 (367,267) 双击，按 Esc 后重做并撤销首击。悬停按 F4 对照，切到底稿后双击，切回线稿。顺时针旋转 90° 并水平镜像后在 (443,343) 再次双击。将双击改为重置旋转，确认镜像保留后关闭镜像。重启应用后再次验证重置旋转，再将双击改为快速适应画布，放大四格并旋转后双击。恢复默认手势，检查提示和再次点选。
- **结果**。Linux x64 和 Wine64 上的 Windows x64 包各完成 7 次原生鼠标双击，记录 31 对截图。各端双击与 F4 点选弹窗全窗逐像素相同。重做均恢复 816 个画布像素，笔迹中心 RGB 为 (185,106,63)。撤销后画布与初始状态一致，重做图标与最近使用颜色共改变 4,281 个像素。重开后只有最近使用颜色的 4,176 个像素不同。画稿始终与原 ORA 逐字节一致。
- **平台差异**。18 对无浮层截图在 [90,642) × [160,526) 中央取样区相差 0 像素。5 对触点弹窗相差 552–1,221 像素，8 对设置及选择框相差 2,795–13,605 像素。31 对全窗口差异为 14,671–51,792 像素，文字及控件渲染仍有差异。原生 Windows、Android 真机、数位笔与触摸屏未测。
- **回归**。默认组件定向通过 138 项。联调版 Linux 桌面与共享模块通过 2,135 项，Android 共享宿主通过 616 项，应用通过 2,980 项、跳过 33 项。Wine64 桌面通过 982 项、跳过 4 项符号链接测试，另有 121 项界面专项通过。Windows JVM 的 JNI 检查仍有字体引擎警告。124 个 JNI 签名、编译描述符与两端导出检查通过。

### 画布快捷菜单与自定义动作

- **主分支对照**。按 Android `GestureConfig.TRIGGER_SUPPORTED_ACTIONS` 中单指长按的顺序，在取色下面接入快捷菜单，保留默认取色。按 `CanvasEditMenu`、`CanvasEditMenuCustomizeDialog` 和 `QuickMenuLayout` 提取成共享界面，复用锚点弹窗、圆角按钮、分页、已选与添加两页、五语文案及图标。动作顺序独立于浮动快捷操作窗口。长按只处理画笔、橡皮、涂抹和液化。快捷键可自行绑定。
- **动作和平台差异**。默认剪切、复制、粘贴，另有 27 项可添加。Android 插件窗口在桌面隐藏，保留导入的位置。操作沿用文档命令、视口、工具切换和图层编辑入口。画笔橡皮模式在按下时确定，切换工具退出。便携版基础画笔仍使用圆形橡皮，Krita 预设和自动笔尖待原生构建验证。禁用触控只拦截画布上的独立触摸事件。
- **剪贴板**。Android 提示仅当前作品可用。桌面通过系统剪贴板跨画作传递图像，显示对应提示。打开菜单只查询格式，按图块扫描当前目标与选区重叠的非零透明度像素，命中即返回。剪切还要检查父层、遮罩、透明度锁和文字等限制。关闭、重开或切换文档后，旧查询结果不会更新新菜单。测试覆盖半透明边缘、跨图块、保护状态和剪贴板占用。
- **复测步骤**。中文专业工作区，950 × 620，关闭动画，软件渲染。独立用户预设长按与 F4 打开菜单，F7 水平翻转。使用上一节多层圆环 ORA。悬停 (367,267) 按 F4 打开再按关闭，同处长按后松手，Esc 关闭。复制后再开菜单，剪切并撤销。将复制上移，依次加纵向翻转、居中回正、放大、横向翻转并保存。执行第二页的横向翻转，再按 F7。重新打开第一页粘贴，向下拖动预览，Esc 放弃。重开画稿核对七项顺序，恢复默认并保存。
- **实窗结果**。Linux x64 和 Windows x64 便携包（Wine64）各完成两次启动。两端分别对比 F4 和长按、按住和松开、重置前的默认菜单和重置后的菜单，整窗均为 0 像素差。空剪贴板时粘贴禁用，复制后可用。剪切在画布取样区改变 4,474 个像素，撤销后为 0。横翻等于原画布逐行反转。粘贴预览移动前后相差 15,304 个像素，取消后与撤销剪切时整窗相同。重开保留七项，重置再保存后为默认三项。两份 ORA 均与原件逐字节一致。
- **跨平台对照**。32 对截图中，15 对无菜单或编辑弹窗的中央取样区（包括粘贴变换预览）没有差异。其余 17 对覆盖菜单或自定义弹窗，相差 1,657–6,498 像素。全窗差异范围 14,671–21,839 像素，文字与控件栅格化仍有差异。原生 Windows、Android 真机、数位笔、触屏和 GPU 未测。
- **回归**。默认依赖定向通过 98 项。RevoUI 源码联调时首次增量编译无法解析刚迁移的动作类型，清理 studio-ui 生成物后重测成功。Linux 初次探测在调整窗口大小时超时，重启隔离窗口后通过。联调版桌面与共享模块通过 2,155 项，Android 共享宿主通过 620 项，应用通过 2,980 项、跳过 33 项。Wine64 桌面通过 989 项、跳过 4 项符号链接测试，界面专项通过 130 项。Windows JVM 仍有字体引擎 JNI 警告。两平台 125 个 JNI 签名、编译描述符、导出和运行时依赖检查通过，各 62 个 JAR 与对应实测目录逐字节一致。

### 多指轻点、双击与全屏纯净模式

对照 Android 主分支 `a7c96e79`。实窗代码 `4afffa395`，联调 RevoUI `ef256d1`。

- **主分支依据**。从 Android `GestureConfig`、`TwoFingerGesturePolicy` 和 `ThreeFingerSwipe` 提取共享模型。触发器顺序和可选动作以 `PRIMARY_TRIGGERS`、`TRIGGER_SUPPORTED_ACTIONS` 和 `SettingsTabPage` 为准。手势页现有双指轻点及双击、三指轻点及双击、四指轻点、单指长按及双击七行。复用设置行和选择弹窗，迁移五语资源。轻点绑定优先于同指双击，点击灰显行提示先禁用轻点，保留暂停的双击选项。
- **持久化**。五项多指映射只写 `canvas_multi_finger_actions`，不以局部数据覆盖 Android 的完整手势表。读入兼容两种方向的 Android 映射。没有整表时识别旧双指撤销与三指重做开关，跳过当前选择列表不支持的组合。恢复默认同时恢复单指映射和桌面滚轮、旋转参数。
- **判定**。从第二指落下至全部抬起，双指轻点低于 360 ms。中心移动超过 6 dp、指距变化的一半或旋转弧长超过 3 dp 均取消，近距旋转半径下限 60 dp。三指从第三指按下计时，不超过 420 ms，每指移动不超过 10 dp。四指以上低于 550 ms，首指末位置距初始两指中心小于 36 dp。桌面另拦截四指中任一触点位移达到 36 dp 的跳变。双击按同指数组两次末指抬起间隔小于 350 ms 判定。Android 三指专用分支会先接管轻点，桌面在禁用三指轻点后也能执行用户指定的三指双击。
- **命令**。两指撤销、三指重做、四指切换纯净模式。手势与快捷键共用文档命令，先取消试画，再处理历史。换指、触点被消费、失焦、笔接管、禁用触控和明显移动都不能追加轻点。滤镜仍由预览手势处理。纯净模式按 `PaintingPage.isZenMode` 临时隐藏工作区和状态栏，原面板布局保留。按 `ShortcutCatalog` 的 `toggle_zen_mode` 绑定 Tab，桌面 Esc 可退出，F11 单独切换窗口全屏。
- **合成触点**。用 `CanvasMultiTapTest`、`StudioMultiTapSceneTest` 覆盖运动阈值、换指、冲突、修改绑定、重叠双击、橡皮切换、快捷菜单、视图和图层操作。用 `DesktopSessionTest` 在绘画引擎已有红色笔迹时输入双指、三指、四指触点，核对撤销、重做、试画像素、纯净模式与历史边界。用三种布局的场景测试核对视口坐标、面板固定和停靠树。
- **实窗步骤**。中文、950 × 620、软件渲染、关闭动画。专业、贴边、自由悬浮各开同一多层圆环画稿，按 Tab，用 80 px 画笔绘制，撤销、重做、再撤销，Tab 恢复。旋转 90° 并水平镜像，Tab 进入，Esc 退出。专业工作区另做手势设置、冲突提示和重新启动。将双指和三指轻点设为禁用，双击分别设为重置旋转和水平翻转，四指轻点设为锁定视口，恢复双指撤销。重启后再次禁用双指轻点，检查之前的双击选项，再恢复全部默认值。
- **实窗结果**。54 对截图中，33 对未覆盖设置或选择弹窗的中央取样区 [90,642) × [160,526) 逐像素相同。18 对纯净模式截图整窗相同。其余画布截图的整窗差异在专业工作区为 14,671 像素，贴边为 77 像素，自由悬浮为 95 像素。21 对设置与弹窗截图的整窗差异为 25,509–55,620 像素。
- **绘画与恢复**。两端三种布局中，纯净模式下绘制同一路径均改变 13,236 个像素。撤销后与落笔前、重做后与原笔迹、旋转镜像后进出纯净模式前后均为整窗 0 像素差异。恢复面板后与刚打开时相比，专业工作区因最近使用颜色和重做按钮相差 4,281 个像素，贴边和自由悬浮分别相差 105、124 个像素。六份 ORA 副本与原件逐字节一致。
- **重启与设置行位置**。两端从同一组预设启动，持久化的五项映射顺序和动作相同。重启后双指双击显示为禁用，再次关闭双指轻点，弹窗仍选中重置旋转。恢复默认后分别为撤销、禁用、重做、禁用、全屏。菜单滚动到底时，Linux 上「双指轻点」的亮字像素落在 y=241–253，Wine64 上落在 y=236–247。四指动作列表中「新建图层」文字起点分别为 y=425、432。相同坐标可以操作，中文字体、行高及控件渲染仍有差异。
- **回归**。默认依赖首次编译桌面新增按键测试时缺少 Compose 测试 API 的显式启用注解，补齐后定向通过 152 项。联调版桌面与共享模块通过 2,179 项，Android 共享宿主通过 623 项，应用通过 2,980 项、跳过 33 项。Wine64 桌面通过 993 项、跳过 4 项符号链接测试，界面专项通过 147 项。Windows JVM 仍有字体引擎 JNI 警告。125 个 JNI 签名、编译描述符、导出与运行时依赖检查通过。各 62 个 JAR 与对应实测目录逐字节一致。两端实窗使用键盘与鼠标，多指为合成输入。未测原生 Windows、Android 真机、触摸屏、数位笔和 GPU。

### 多指长按、连续历史、快速双捏和三指滑动调笔

- **对照代码**。主分支 `a7c96e79` 的 `SettingsTabPage`、`PaintViewModelInputConfig`、`CanvasTouchView` 和 `CanvasTouchViewTouchDispatch`。本地 `911dca78e` 与 `f2f178026` 共用映射页、十一行手势、五语文字和动作选择器。Android 保留系统截屏与笔模式提示，桌面保留滚轮和旋转设置。新格式存九项多指映射，旧版五项配置及 Android 备份可部分恢复。
- **优先级**。同指数量的轻点会暂停双击和长按。双指撤销按住 560 毫秒、三指重做按住 420 毫秒后执行第一步，再等 260 毫秒，之后每 120 毫秒重复。关掉轻点后，自定义长按在 420 毫秒执行，快捷菜单锚点为初始中心。连续历史在首指抬起时停止，空栈不再派发。三指调笔先于下滑，接管后不让余下两指缩放画布。液化调节受画布长边一半与桌面液化上限 1024 px 限制。
- **动作差异**。主分支在快速双捏分发前还会检查旧的适配画布开关，可能跳过重置旋转。已保存但灰显的长按也可能挡住连续历史。桌面按设置页的有效动作执行。两指初距须大于 130 dp，末距小于初距的 45%，用时 60 至 250 毫秒，平均收缩速度大于 0.60 dp/ms。只在最后一指离开后执行。禁用下滑或捏合不会回退到默认动作。
- **触点回归**。Compose 注入固定编号触点，检查速度与时间边界、换指、乱序、取消、禁用触摸、同一组触点的轻点和拖动互斥，以及调笔预览归属。真实桌面引擎分四笔绘制，双指按住退两笔并松开，等待 350 毫秒再读历史位置，三指按住重做至栈顶，检查原笔迹与第一指落点的像素。
- **实窗与画面**。Linux 与 Wine64 中的 Windows x64 使用相同的多层 ORA 和专业工作区，中文、950 × 620、软件渲染。用鼠标和键盘解除轻点冲突，绑定两种长按，重排快捷菜单，快速双捏选重置旋转，下滑选垂直翻转，关闭滑动调笔和连续历史，再重启。共 39 组截图。核对两端的九项配置，重启前后的菜单内容、双捏与下滑区域分别相差 0 像素。恢复默认手势重新开启连续历史，保留调笔开关和菜单顺序。两端退出设置后各自与初始全窗相差 0 像素，输入文件逐字节相同。
- **平台差异**。禁用双指和三指轻点并修改两项长按后，在同一位置向下滚动五格。以窗口内容区左上角为原点，取横坐标 618 到 679 内 RGB 三通道均大于 172 的亮字。「快速双捏」在 Linux 的 y 为 266 至 278，Wine64 为 255 至 267。「三指下滑」分别为 311 至 323 和 301 至 313。相同坐标可选中两端对应动作。尚未在原生 Windows、Android 真机、实体触摸屏或 GPU 上复核。
- **回归统计**。默认依赖定向通过 181 项。联调 RevoUI `ef256d1`，桌面和共享模块通过 2,200 项，Android 宿主通过 624 项，应用通过 2,980 项并跳过 33 项。Wine64 桌面通过 996 项，4 项符号链接用例不适用，另通过 170 项场景和手势测试。Windows JRE 字体布局和 FreeType 路径仍有 JNI 检查警告。两平台核对 125 个 JNI 接口与运行库依赖，压缩包各 62 个 JAR 与实测运行目录逐字节一致。未跑 lint。

### 主画布数位笔压力和鼠标回退

- **输入来源**。核对 Compose Desktop 1.11.1 的 `ComposeSceneMediator` 字节码，普通窗口将 AWT 事件标成鼠标，没有触点编号与硬件压力。Android 笔输入在画布中读取系统压力。桌面 `7a2b1decd` 与 `c80297905` 从当前窗口获取补充样本，由同一条画布输入路径提交。原生队列不创建笔画，不替代操作系统鼠标事件。
- **平台约束**。Linux 通过独立 XCB 连接订阅绘画窗口中带绝对压力轴的 XI2 从设备移动与释放事件，排除触摸板、模拟输入和其他窗口。Windows 从 System32 动态读取 WinTab，要求当前进程前台窗口、绝对屏幕映射和有效的压力轴。不满足条件就用 AWT 原有路径。没有添加全局监听或系统输入抓取。笔压包不包含多指触点。
- **场景和像素**。检查高密度采样、迟到包、重复坐标、悬停、抬笔和无效压力。第一帧或移动时识别笔压后，绕开鼠标长按与双击。同一笔缺一帧时保持上次压力。桌面引擎使用直径 80 px 的圆笔尖，以半压和普通鼠标各画一点。距中心 28 px 处，前者透明，后者有色。两次撤销后无笔迹，历史回到起点。合成包与鼠标操作分开验证，尚未测到真实设备的压力曲线。
- **复测入口**。分别用 C++17 编译 `desktop/src/test/cpp/DesktopTabletLinuxTest.cpp`（链接 `-ldl`）和 `DesktopTabletWindowsTest.cpp`（LLVM-MinGW 静态链接）。在隔离桌面上，将 `desktop/build/classes/kotlin/test` 和对应平台运行库加入类路径，运行 `com.reverie.paint.desktop.DesktopTabletWindowProbe --isolated-display`。此版本用 Robot 在自身窗口点两次。第一次提供匹配压力 0.375，第二次提供相距 100 个逻辑像素的样本，期望第二次恢复 1.0。请勿在使用中的桌面运行此项。
- **原生测试**。XI2 合成包覆盖设备类型、绝对压力、负坐标、稀疏轴、截断及悬停和释放。与系统 XCB 运行库对照结构偏移，常规编译、优化编译和 ASan/UBSan 通过。此处关闭 LeakSanitizer，环境缺少开发头，未验证系统头文件编译路径。WinTab 在 Wine64 验证 37 项合成映射，包括负屏幕原点、坐标越界、量程及无效布局。
- **实窗压力匹配**。Linux 与 Wine64 的 1 倍、2 倍缩放各开独立窗口。实际系统回报无可用压感设备，窗口句柄均有效。提供合成数据后，四组均为两次落笔、两次抬笔，压力分别为 0.375 与 1.0。Linux 2 倍下第一点回报 (159,129)，其他三组为 (160,130)，匹配半径可覆盖此取整差异。
- **无设备回退**。两平台各采集 17 张 950 × 620 实窗截图。相同的鼠标轨迹各改变 13,236 个像素，撤销、重做与重新打开后画稿一致。和接入前同平台的 9 个操作比较，全窗像素一致。中央取样区 [90,642) × [160,526) 在两平台间有 13 组完全相同，另 4 组快捷菜单相差 4,517 个像素。逐平台和既有菜单截图对照，这 4 组取样区均保持不变。
- **启动异常**。Linux 虚拟桌面前两次冷启动时，外框为 800 × 540，内容区却报 1,789 × 1,189，脚本未能调整到目标尺寸。此前其他批次也记录过此尺寸。将独立测试进程等待窗口管理器启动的时间从 1 秒改为 3 秒，下一次完成实窗与重启检查。尚未确定原因，没有变更应用的窗口尺寸策略。
- **构建**。默认依赖定向通过 97 项。RevoUI `ef256d1` 联调下，桌面和共享模块通过 2,209 项，Android 共享宿主通过 624 项，应用通过 2,980 项、跳过 33 项。Wine64 桌面通过 1,002 项、4 项符号链接用例不适用，另通过 173 项手势和画布等用例。核对两平台 128 个 JNI 接口与运行库依赖，各 62 个运行 JAR 与便携包逐字节一致。未运行 lint。

### 试画区域的数位笔输入

- **输入与生命周期**。在 `9738f3806` 中，主画布、笔刷工作台、全局压力曲线和笔刷动态曲线共用当前窗口的输入源。各区域按笔迹保留匹配结果，设置试笔区可根据原始输入重放速度模拟。主页的压力设置不依赖已打开的文档。Android 继续读取指针原生压力。
- **复测入口**。沿用上节实窗探针，现扩展为五次点击，覆盖两次主画布、叠加对话框、回到画布和仅有对话框。Linux 和 Wine64 各测 1 倍、2 倍缩放，四次都收到 0.375、1.0、0.625、0.25、0.75 五个值和五次抬笔，设备源打开与释放各两次。无设备时原生连接为空。压力来自合成包，独立弹窗复用画布测试输入分发，三个实际试画组件另用 Compose 场景验证。
- **画面复核**。`03f3db598` 修复深色描边散布页沿用黑色文字的问题。用同一份多层 ORA 及普通圆笔在两端各录 21 帧。950 × 620 软件渲染下，工作台有笔迹的 344 × 437 区域、曲线有笔迹的 289 × 115 区域和画布落笔及撤销的 552 × 366 区域跨端均无差异。设置试笔的同一列，速度模拟关、开、关时分别为 16、12、16 像素，关回后同端弹窗整帧一致。返回画布绘制改变取样区 11,171 像素，撤销归零。重开后试笔区为空，输入文件字节不变。
- **平台差异**。空白工作台和空白压力试笔区的差异局限在提示文字，分别为 868 和 1,775 像素。手写笔设置页全窗相差 122,231 像素，Wine64 上方设置卡片起点约低 5 像素，向下累积到压感平滑滑块约低 16 像素。仍需对照原生 Windows 的字体度量和行距。
- **回归**。默认依赖定向 158 项通过。动态曲线测试改用未合并语义节点定位提示，避免点中合并整个弹窗后的中心。悬停光标测试改用已有双帧采样，不追加鼠标移动。联调版 Linux 桌面与共享模块通过 2,218 项，Android 共享宿主通过 624 项，应用通过 2,980 项、跳过 33 项。Wine64 下 Windows 桌面套件通过 1,006 项、4 项符号链接用例跳过，另通过 181 项共享场景。两端各 62 个 JAR 与实测版本一致，核对 128 个 JNI 接口。尚缺原生 Windows、实体笔与 GPU 测试。

### 旧版单指触碰滑动菜单

- **基线与兼容**。Android 的 `CanvasTouchViewTouchDispatch.kt` 仍按 `getTrigger(QUICK_MENU)` 分发旧配置，当前设置仅展示 `PRIMARY_TRIGGERS` 十一项。桌面 `8054e4fbb` 沿用原存储字段，保留显式滑动绑定和禁用值，兼容动作在前的导入格式。重置后恢复默认配置。未解除三指下滑或另有单指长按绑定时，按完整触发器顺序确定优先级。
- **菜单交互**。`0b393e291` 让发起手势的画布在滑动期间保留触点，复用共享弹层、高亮、方向和动作逻辑。移动超过 48 dp 才高亮第一页的对应选项，抬起仍达 48 dp 且存在高亮才执行。忙碌或权限不足时不执行剪贴板动作。回缩保留菜单并恢复键盘焦点，加指或取消清掉高亮。九个 Compose 场景覆盖自定义首项、阈值、高密度、取消后的笔输入、默认及重复旧配置等。未增加设置行。
- **实窗复测**。在两端的隔离配置中写入 `canvas_multi_finger_actions=three_finger_swipe_down:none;quick_menu:single_finger_touch_slide` 与 `canvas_long_press_action=none`，重开均保留。Linux 使用安装目录，Wine64 使用上一批 Windows 运行库并优先加载本次编译的 JVM 类。F4 打开、关闭菜单后，鼠标绘制改变中央取样区 11,171 像素，长按画点改变 816 像素，分别撤销后归零。十二对截图中，十对没有菜单遮挡的 552 × 366 取样区完全一致，另两对菜单均相差 4,517 像素。触点通过 Compose 注入，真实桌面窗口仍需接入原生多点输入。
- **回归**。Linux 联调定向通过 163 项，完整桌面与共享模块通过 2,236 项，Android 共享宿主通过 626 项，应用通过 2,980 项、跳过 33 项。Wine64 定向通过 169 项。国际化和架构检查通过。

### 原生触点与鼠标兼容

- **平台入口**。`5869278e8` 在 Linux 复用数位笔的动态 XCB 加载与设备枚举。XInput 2.2 在目标窗口按已识别直接触屏的主设备订阅触摸，按来源排除触摸板。Windows 处理本进程窗口的 `WM_POINTER` 触摸消息，笔和鼠标仍交给原窗口过程。原生消息溢出或失去捕获时取消整组触点。为避免后续窗口过程转发到已卸载代码，Windows 在首次有效接入时将回调所在模块保留至进程结束。首次构建因静态导入 USER32 未通过依赖检查，改从已加载的系统模块查询函数，保持校验规则不变。
- **场景分发**。`5d5165360` 每 8 毫秒在 AWT 事件线程读取至多 64 条样本，保持触点编号、同帧其余手指及已抬起的手指。坐标为表面物理像素，保留原始时间间隔。复用整窗的 Compose 命中测试、按钮和画布手势。Compose Desktop 1.11.1 的 `ComposeSceneContext` 不提供指针分发，`WindowScene.java` 单独使用该版本 JVM 暴露的旧场景入口，升级时需复核。运行时缺少入口或没有设备则沿用 AWT。只在有设备时安装应用内事件队列过滤器，检查当前窗口首指与鼠标主键按下的时间和坐标。另一个位置的按下会先取消触摸，避免掌触打断正在进行的鼠标或笔输入。
- **复测入口**。按上方数位笔场景的方式将桌面测试类及运行库加入类路径，改用 `com.reverie.paint.desktop.DesktopTouchWindowProbe --isolated-display --duplicate`。仅在不带触屏的隔离桌面运行。Linux 和 Wine64 内的 Windows JRE 各测 1 倍和 2 倍缩放，逻辑尺寸为 440 × 300。通过合成触点进入实际窗口，配合 Robot 点击和同位置兼容鼠标事件。四次运行均收到两次按钮点击、六次正常收笔、五次取消和一次双指撤销，打开与关闭设备源各两次。覆盖未抬手时的主键接管、掌触、失焦重连与关闭窗口。没有连接真实触屏或实体笔。
- **画面对照**。增加焦点恢复测试前，沿用上一批手势配置及多层 ORA。两端各 12 帧和同平台上一批逐帧比对，中央 552 × 366 取样区均无差异。跨平台十对画布无差异，两对 F4 菜单各有 4,517 像素差异。Windows 使用既有运行库，优先加载本批 DLL 和 JVM 类。
- **测试范围**。`desktop/src/test/cpp` 中的 `DesktopTouchLinuxTest.cpp`、`DesktopTabletLinuxTest.cpp` 分别用 C++17 链接 `-ldl` 通过。LLVM-MinGW 编译 `DesktopTouchWindowsTest.cpp`，在 Wine64 加 `--window` 执行合成队列和隐藏子窗口测试，608 项断言通过。两平台 131 个 JNI 接口及依赖核对通过，Android 两套 ABI 的符号检查通过。默认依赖及本地 RevoUI 各通过 92 项定向。联调桌面与共享模块通过 2,242 项，Android 共享宿主 626 项、应用 2,980 项通过，33 项跳过，Android 任务沿用 Gradle 最新结果。Wine64 桌面套件通过 1,014 项，四项符号链接用例跳过，另通过 117 项共享场景。`-Xcheck:jni` 输出与上一批同类的 JDK 字体渲染警告。仍缺原生 Windows、真实触屏、XWayland 与 GPU 实测。

### 笔模式、单指平移与压感来源

- 对照主分支的 `StylusSettingsSubPage`、`SettingsTabPage`、`CanvasTouchViewTouchDispatch` 和 `PaintViewModelTools.shouldApplySpeedPressure`。`df9a2f251` 共用硬件压感检测和三个偏好项的备份恢复。`954077f87` 让单指平移避开绘制和选区操作，保留手势与笔接管。`702ae9f99` 共用两端的 RevoUI 开关、五种语言的资源，补齐搜索、绘画内设置和试压板。桌面保留鼠标模拟，未加入 Android 设备预测、厂商按键及笔尖校准。
- `StudioPenOnlySceneTest` 覆盖九个场景，包括手掌先落、真实绘制工具与非绘制工具、双指、长按、双击和滑动菜单。按上节运行窗口探针，Linux 和 Wine64 在 1 倍和 2 倍缩放下都将 40 个逻辑像素的单指拖动转为 40 和 80 个设备像素。关闭单指平移后反向拖动不会改变视口，两次操作均未新增笔画。触点为注入数据。
- 两端各取 22 帧。在 950 × 620 窗口打开同一 1440 × 960 多层 ORA，进入绘画设置，开启笔模式、关闭单指平移、开启速度模拟、关闭仅对手指生效。折叠再展开、保存后重开、恢复默认后三组同平台全窗对照均为零差异。鼠标落笔使中央 552 × 366 取样区改变 6607 个像素，撤销和重开后均恢复原稿。试压弹窗关再开模拟时 300 × 256 试画取样区恢复一致，但下层设置列表会随折叠缩短并改变滚动位置。此处全窗仍差 54628 和 52247 个像素。
- 在桌面测试类路径上以 `-Duser.language=zh -Duser.country=CN` 运行 `com.reverie.paint.studio.home.SettingsTextMetricsProbe`。950 × 2200 的长页场景中，Linux 和 Wine64 的 14sp 标题均使用 24sp 行高，实测各占 25 与 26 像素。压感平滑标题纵坐标为 1481 和 1519。改用 `LineHeightStyle.Trim.None` 后结果不变。950 × 620 实窗的手写笔设置首页跨平台差 110286 个像素，尚需对照原生 Windows 和 Android 的字体与换行。未按 Wine 的差值修改公共组件间距。
- 默认依赖 210 项定向通过。本地 RevoUI 联调桌面 2257 项、Android 宿主 626 项和应用 2980 项通过，应用另跳过 33 项。Windows 使用便携版 JRE、前一批 DLL 和本轮 Kotlin 类及资源，Wine64 通过 1018 项宿主及 100 项场景测试，另有 4 项符号链接测试跳过。未实测原生 Windows、实体数位笔或触屏。

### 手写笔长按取色和绘画中的精确压感输入

- 对照 Android 主分支的 `SettingsTabPage`、`CanvasTouchViewTouchDispatch`、`CanvasTouchView.longPressRunnable` 与 `ReferenceWindow`。`6383b052e` 复用数值输入组件，`5c4440b7c` 复用颜色设置中的长按开关与五种语言资源。主画布的笔取色始终受新开关控制，参考图和导航只在笔模式下检查。开启笔取色后，笔尖接触就绘制，命中长按才取消本笔并在原按下位置按偏移采样。按住旋转与取色开关独立。若按下和后续移动都匹配不到压感包，无法区分笔与普通鼠标。
- 主分支的五档灵敏度标签为 600、520、450、380、320 毫秒。桌面显示两端实际使用的 `eyedropperHoldMillis` 值，依次为 520、450、380、310、240 毫秒。保留 Android 原有标签，未修改手势时序。
- 在隔离显示器执行 `com.reverie.paint.desktop.DesktopTabletWindowProbe --isolated-display`。Linux 和 Wine64 的 1 倍、2 倍缩放均为六次按下、六次释放，注入 0.5 压感并保持时只取消一笔、采样一次。实体设备提供器均不可用。JNI 会话测试先画红色再用蓝笔长按，读回下方红色，一次撤销即可回到空白画布。另测微移、越过容差、首包迟到、笔尾橡皮、参考图与导航切换。
- 两端各 26 帧。950 × 620 中文专业工作区输入 37.95%，主行显示 37%，重启后精确输入仍显示 37.95%。输入 80 按 Esc，两端分别与各自编辑前全窗零差异。收起再展开长按设置同样零差异。关闭笔取色后，鼠标仍可长按采样。两端先后得到白色和 `#3F3F3F`。原稿中央 552 × 366 取样区在鼠标绘制后分别改变 6665、6620 个像素，撤销后均为零差异。未在原生 Windows、实体数位笔或 Android 真机上验证。
- 默认依赖和本地 RevoUI 两次定向各通过 214 项。联调桌面 2266 项、Android 宿主 626 项、应用 2980 项通过，另跳过 33 项。Wine64 使用便携运行库和本轮 JVM 类及资源，宿主 1020 项、界面 107 项通过，4 项符号链接检查跳过。

### 从已有作品新建、文件直开与快照交接

- 对照主分支 `a7c96e79` 的 `MainActivity`、`CreatePage`、`DistortionWaveHost` 和 `PaintViewModelProjects`。画廊入口调用 `openProjectFromGallery`，外部启动和恢复副本调用 `loadProject`。新建页保留 `tryCreateCanvas(null)` 使用的 120 × 48 dp 矩形，中心在窗口宽度的 50% 和高度的 85%。
- `071e37dbe` 修复快照交接。修改前，发布版组件的离屏测试中连续 12 帧在卡片区域各有 1,001 个非黑采样点，且一次点击落到了旧画廊。修改后检查光效持续变化和点击次数为零。快捷新建等待期间也拦截点击，加载时按 Esc 不再退出当前画集。五语创建提示取自主分支 Android 资源。
- `881d3c088` 将画布内 Ctrl+N 的新建页放到同一个转场容器中。以文档成功重建后的新标识区分同尺寸替换与取消。会话测试经过 JNI，覆盖创建失败、关闭错误后取消、同尺寸重新创建，确认先揭开靠近下方的画面。画布已有未保存修改时仍先经过原有保存确认。
- `acd1aa116` 将文件路径、恢复副本与画廊入口分开。显式的画廊操作在未测得卡片矩形时仍保留作品键，向窗口拖入单个文件、文件选择器和外部启动沿用普通淡入。发布版 RevoUI 0.1.2 的 20 项 Linux 定向测试通过。
- 在 Xvfb 下使用 950 × 620 专业工作区、正常动画和同一份 ORA。Linux JVM 和 Wine64 中的 Windows JVM 均使用软件渲染。按 Ctrl+N、Esc、Ctrl+N，点击 (798,584) 确认新建。五组均验证原作品与取消后的整窗逐像素相同，两次新建页逐像素相同，输入 ORA 的 SHA-256 未变。

| 平台及组件 | 18 次取样中的过渡画面 | 去重后 | 最大相邻取样间隔 |
| --- | ---: | ---: | ---: |
| Linux 改前 071e37dbe | 0 | 0 | 55 ms |
| Linux 0.1.2 | 3 | 3 | 713 ms |
| Windows JVM 0.1.2 | 3 | 1 | 142 ms |
| Linux 联调 ef256d1 | 12 | 12 | 139 ms |
| Windows JVM 联调 ef256d1 | 7 | 7 | 100 ms |

- 发布版组用 `881d3c088`，联调组用 `acd1aa116`。从松开按钮开始独立采样，RGB 任一通道差值超过 18 的像素占比相对新建页和稳定画布都高于 5% 时计入，含清屏后的余辉。记录时间包含截图开销，各组覆盖时长不同，不能据此计算帧率或比较总耗时。
- 首轮 Windows 联调在松开按钮 719 毫秒时，有一张截图与点击前的新建页完全相同，之前已有光效，下一张已展开。两端各追加四次连续新建，截取 [360,590) × [445,610)，每次取样后等待 14 毫秒。Linux 共 508 个样本，Windows JVM 共 511 个。将至少 30 个像素蓝色通道增量超过 18 作为开始，超过 13,500 个作为已展开。八轮均未再取到中间完全回到基准图的样本。仍需在原生 Windows 检查首次慢加载，尚未确定该帧的成因。
- 两个平台的稳定新建页相差 89,399 像素，第二张预设仍分别从 y=147 和 y=150 开始。稳定新画布整窗相差 14,262 像素，中心 [205,745) × [155,465) 相差 611 像素。
- 联调版 Linux 桌面和共享模块通过 2,268 项，Android 共享宿主通过 626 项，应用单元测试通过 2,980 项、跳过 33 项。Windows JVM 通过 1,022 项，4 项因符号链接条件跳过。Android 资源处理、编译、架构、i18n 和差异检查通过。暂缓 lint。未验证原生 Windows、实体 Android 或 GPU 渲染。

### 新建页字体回退、预设间距与尺寸面板

- `43808caa1` 对照主分支 `a7c96e79` 的 `CreatePage` 和 RevoUI 主题。普通预设的上下边距各 11 dp，缩略图 44 dp，两行文字相距 3 dp，卡片之间相隔 8 dp。中文版的标题与说明同为 24 sp 行高，改前 Skia 在 Linux 上分别量得 25、25 像素，在 Windows JVM 上为 27、26 像素。卡片高度随字体变化，偏移逐行累积。
- 桌面新建页以主题行高作为文字的最小空间，使用自然字形居中排版，较高字体可以扩展。保留原字号、字重、截断方式和控件交互。Android 直接使用共享控件时沿用原生段落度量。没有改变用户的字体偏好或安装系统字体。
- 在 `StudioCreateSceneTest` 用 1 倍显示密度及 85%、100%、130% 字号，1.5 倍密度及 100% 字号，2 倍密度及 130% 字号，逐组检查前三行的位置。选择 2K 正方形并改为 72 DPI 后再查起点，确认交给创建回调的尺寸为 2048 × 2048、分辨率为 72 DPI。
- 用同一份测试 ORA 和 RevoUI 联调组件 `ef256d1`，在 Xvfb 软件渲染的 Linux JVM 和 Wine64 下的 Windows JVM 实测。950 × 620 窗口按 Ctrl+N，依次点击 72 和 300 DPI，再选择 4K 正方形，按 Esc 取消。两端使用相同的点击坐标，分别检查 DPI 和预设的选中底色。六次取消均与各自原画面逐像素一致，输入文件的 SHA-256 未变。

| 字号 | 单张卡片高度 | 第一至第三张起点 | 纸张预览与尺寸面板起点 | 创建按钮起点 | 初始新建页整窗像素差异 |
| --- | ---: | --- | --- | ---: | ---: |
| 85% | 66 | 64、138、212 | 64、220 | 560 | 27,513 |
| 100% | 73 | 64、145、226 | 64、232 | 560 | 32,640 |
| 130% | 87 | 64、159、254 | 64、253 | 559 | 42,296 |

- 表内坐标从内容区顶部算起，单位为像素。在 x=81 和 x=812 取背景边界。三档字号的新建初始页、72 DPI 和选中 4K 共九对图，卡片及右侧面板边界均相同。缩略图区 [26,82) × [64,608) 逐像素相同。上轮默认字号相同区域有 13,258 个像素不同，整窗有 89,399 个像素不同。字形、字重和抗锯齿仍有平台差异。
- 在 810 × 850 窗口再次进入新建页，滚动前可见预设的起点和缩略图均一致。选项说明换行后，透明背景开关所在行在 Windows JVM 上分别比 Linux 低 3、4、7 像素。向下滚动四格，85% 字号的卡片位置相同，100% 与 130% 字号时首张完整卡片起点不同。仅凭单次取帧不能区分滚轮步长、滚动惯性和取样时刻。
- 联调构建的共享桌面套件 876 项、桌面定向 12 项、共享 Android 宿主 327 项、应用通过 2,980 项并跳过 33 项。中文环境另跑新建页 11 项，Linux 和 Windows JVM 均通过。Android 编译、架构、国际化和差异检查通过。暂缓 lint。未在原生 Windows、Android 真机及 GPU 后端验证。

### 新建页多行说明、DPI 输入和预设滚动

- `0f5e4fd1d` 对照 GitHub 主分支 Android 的 `CreatePage.kt`（文件版本 `6827d5c3`）与 `CanvasOptions.kt`。两个选项等高，标题和说明相隔 2 dp，说明为 11 sp、行高 15 sp。桌面沿用既有的透明背景开关，主分支这个位置只有混色与动画两项。
- 默认字号的中文混色说明换成两行后，Linux 原占 32 像素，Windows JVM 占 34 像素。桌面用同一字体和样式测量单行，扣除实际多出的行距并保留缩放后的小数。两行现均为 30 像素。130% 字号下，DPI 数值原占 31、32 像素，在这个输入框内按主题行高对齐。数字键盘和 Android 原生行高不变。
- 中文实窗使用 810 × 850 内容区、1 倍密度和软件渲染。Linux 使用 Xvfb，Windows x64 便携包在 Wine64 下加载本次编译的共享模块，联调 RevoUI `ef256d1`。以下单位为像素，起点取内容区左上角为原点，沿 x=676 测量。修正前按 Linux、Windows JVM 顺序排列，修正后两端相同。

| 字号 | 选项行原高度 | 修正后高度 | 透明背景原起点 | 修正后起点 | 修正后尺寸卡高度 |
|---|---|---|---|---|---|
| 85% | 56、59 | 55 | 564、567 | 563 | 264 |
| 100% | 78、82 | 76 | 610、614 | 608 | 276 |
| 130% | 94、100 | 93 | 675、682 | 674 | 304 |

- 从已有作品按 Ctrl+N，点击 300 打开 DPI 数字键盘，Esc 关闭，再选 72 DPI，分别点亮透明背景、真实混色和动画。六次实窗操作均逐步核对开关颜色和面板边界。关闭数字键盘后与打开前逐像素相同，再按 Esc 返回的画面与原画布逐像素相同。Windows 运行环境里的拉丁字母和数字仍较细，不能据此认定两端字形一致。
- 滚轮另在修正前的 `1b723cac3`、100% 字号下测试。指针放在 (130, 388)，一次下滚四格，回顶后每隔约 460 ms 下滚一格，共四格。一次四格时 Linux 收到四次 +1，Windows JVM 收到一次 +4，两端每格均为三个单位。每种节奏在本平台的最终截图相同，回顶后也与原图逐像素相同。首张完整卡片起点在 Linux 为 135，在 Windows JVM 为 109。Compose Foundation Desktop 1.11.1 的 `LinuxGnomeConfig` 和 `WindowsWinUIConfig` 换算方式不同，保留其平台行为。未测实体触摸板。
- 共享桌面 877 项、桌面定向 12 项、共享 Android 宿主 327 项通过，应用通过 2,980 项、跳过 33 项。中文环境两端各通过 12 项新建场景测试。五组密度与字号组合检查每行实际边界、完整末尾、无省略及最终创建参数。Android 编译、国际化、架构和差异检查通过，暂缓 lint。

### 新建页、笔刷工作室和布局设置的开关拖动

- `4b9965d99` 对照主分支 `CanvasOptions.kt` 和 `BrushStudioWidgets.kt`。此前桌面把 `null` 传给 RevoUI 的开关，只有外层处理点击。按住已关闭的真实混色滑块，右拖 20 像素，再拖回起点松手，两端都会误打开。复用 `RevoSwitch` 自带的按住、滑动和松手判断。整行保留点击操作以及一个键盘焦点和语义目标。相同处理覆盖笔刷的 `StudioSwitchItem`、布局设置与工作区锁定。
- 使用上节相同的双端实窗环境，默认字号，进入新建页。在 (546, 558) 按下，移至 (566, 558)，回到原处松手，再分别向右、向左拖动并松手，点击滑块、点击标题，最后拖动动画开关。新旧版本共记录四组各 11 张图。修正后两端都在右拖时显示开启色，拖回取消后仍关闭。后四次混色操作的结果依次为开、关、开、关。拖动动画开关不改变混色状态。
- `StudioSwitchGestureTest` 覆盖新建、笔刷和布局三种行，两种文字方向。检查拖回取消、正常拖动、滑块点击、行点击、语义操作和回调次数。蒙版笔尖工作台的场景测试在导入测试笔尖后，先拖回再松手，确认配置不变。再次拖动关闭，检查只改变蒙版开关。点标题重新启用，核对笔尖、翻转、间距、散布、混合和淡化参数，最后换回自动笔尖并恢复原有设置。这里使用测试导入回调，未调用系统文件选择器。
- 默认依赖 RevoUI 0.1.2 下共享桌面 880 项、桌面定向 11 项、共享 Android 宿主 327 项通过，应用通过 2,980 项、跳过 33 项。加强蒙版拖动断言后另跑相关 13 项通过。中文环境的 Linux 与 Windows JVM 各通过 37 项场景及 13 项定向检查，后者含重复的三项开关测试。Android 编译、国际化、架构和差异检查通过。暂缓 lint。仍需在原生 Windows、Android 真机、实体触屏和 GPU 上验证。

### 从文件选择器导入纹理、切换副笔尖再重开作品

- `4b9965d99` 实窗测试使用 Linux 的 Xvfb 与 Wine64 的 Windows 运行时、既有桌面原生库和本次共享 UI，软件渲染。窗口 950 × 620，中文界面。两端分别使用隔离配置和同一份测试工程副本。通过 AWT Robot 操作真实工作台，在应用打开的 Swing 文件选择器中取消或确认，未覆盖原生系统对话框。
- 首次选择纹理取消后，连续导入同一张 40 × 16 PNG。两端均只保存一张纹理，逐像素等于样本。选择圆环 GBR，在试画区落笔。将蒙版滑块从 (509, 89) 拖至 (489, 89)，按住时仅滑块外观变化。拖回起点并松手，设置和试画区域都与操作前完全相同。实际关闭后重新打开，设置区与原来相同，试画区恢复空白提示。
- 选取截断的 GBR 后出现错误提示，圆环仍选中。换成折角，试画，再换回圆环。两张 32 × 32 笔尖的透明通道与原始 GBR 数据逐字节相同。两次试画的笔迹在双端选定区域中逐像素相同。清空后的提示文字存在 868 个不同像素，全部位于 [691,811) × [338,351)。
- 返回画布绘制、撤销、重做和保存。重新启动应用并打开作品，再在原位置绘制和撤销，检查工作台仍选中圆环与纹理。两端的底图均未改变，笔迹层各改变 29,698 个像素，保存的图层 RGBA 完全一致。选取 [90,642) × [160,508) 作为画布对照区域，保存前后、重开及撤销第二笔后均与第一笔一致。整窗仍有字体差异。
- 首轮两端各有 35 张实窗截图，四次启动均记录操作完成，外层并行脚本退出码为 1，原因未确认。另用独立目录重跑，分别记录两个平台保存和重开的退出码，四个进程与外层脚本均返回 0。每端再次得到 35 张图。两轮工程中的两层像素完全一致。

### 多图层滤镜、选区快捷键和套索草稿

对照 Android 主分支 `a7c96e79` 的 FilterAdjustHUD、LayerFiltersPage、ReverieCoreFilterKernels、PaintingPage 与 PaintViewModelSelection。实窗用 RevoUI `ef256d1`、中文专业工作区、950 × 620 内容区、100% 缩放和软件渲染。Linux 与 Wine64 下的 Windows x64 便携包分别在隔离的 Xvfb 会话运行，Windows 加载本轮模块和重建的 DLL。

- `390971b1e` 空选区按保存快捷键提示「请先创建选区」。历史弹窗位于撤销滑条上方。360 × 540 场景测试点击重叠区时选中历史记录，关闭后同一位置才交给下方滑条。
- `58e2ad37f` 和 `96e0bd051` 打开红、绿、蓝三层和锁定纸张的 ORA，在红层上加选绿层。滤镜库显示两个图层。输入 a 后按 Esc 回到原库，再次按 Esc 返回工作区。两端各自比较进入搜索前后、开关滤镜库前后以及放弃所有预览前后的整帧截图，RGB 差异均为 0。参数按钮收起时最小宽度 84 dp，展开为 68 dp。正常动效使用 180 ms，快速和关闭跟随 RevoUI。另测 224 dp 窄窗换行后的应用和放弃按钮。
- `c27c44d4b` 撤销多边形顶点提示「撤销顶点」。折线套索按 Ctrl+Z 提示「撤销套索点」，面板撤销只更新计数。只剩一点时执行完成操作，两种草稿都清空，折线套索额外提示「选区至少需要3个点」。两端均可继续画三点选区并取消，文档标题未出现修改标志。草稿虚线和斜纹的相位未同步，三点选区完成后对照区域相同。混合模式按采样点数判断，一段手绘也能成区。

| 滤镜 | 实窗参数 | 对应 Android 内核值 |
| --- | ---: | ---: |
| 马赛克 | 80 px | 64 |
| 表面模糊 | 15 px | 6 |
| 油画 | 8 px | 5 |
| 散焦 | 50 px | 30 |
| 色散偏移 | 50 px | 40 |
| 反相、去色 | 0% | 100% |

- 主分支把反相、去色的零值当作默认满强度。两端反相时红层中心 RGB 从 (229, 53, 74) 变为 (26, 202, 181)，去色为 (108, 108, 108)，未选的蓝层仍为 (34, 82, 222)。参数在预览与渲染前按内核规则处理，ORA 保留编辑值。旧版桌面可能拒绝使用新范围的工程。
- 首轮在 x = 465 拖动时，长标题滤镜的滑条位置有差异，散焦在 Linux 显示 50 px，Windows 仍是 8 px。改用 x = 508 重测表面模糊、油画和散焦，确认两端均到达表中数值。七项预览在内容区 [100,630) × [170,500) 的 174,900 个像素 RGB 一致。窗口文字渲染和控件落点仍有差异。这些对照不覆盖 Android 真机、原生 Windows、GPU 或数位笔。
- 联调版 Linux 和 Wine64 各通过 82 项定向测试，覆盖像素预览、调整层、撤销、非法编码及 ORA 参数重开。三组场景各跑两端，共六份实窗测试文件都与原始 ORA 逐字节相同。
- Android 应用同时引用共享绘画资源。初次资源合并发现三条提示重复，`bc479047b` 核对五种语言后移除应用内重复项。使用默认 RevoUI 0.1.2 复查，Android 资源合并和编译通过。共享桌面测试通过 887 项，Android 宿主通过 329 项，应用单元测试通过 2,980 项、跳过 33 项。

### 滤镜数值输入、选区变换退出和浮板动效

本轮以 Android `a7c96e79` 的 FilterAdjustHUD、PaintingPage 和 PaintViewModelTransform 为参照。联调 RevoUI `ef256d1`，在 Linux 和 Wine64 下的 Windows x64 便携包内以 AWT Robot 操作，中文专业工作区、950 × 620 内容区、100% 缩放。Windows 使用本轮编译的模块。两端各通过 32 项定向回归，以下坐标以内容区左上角为原点。

- **编辑数值**。`13bb8b52e` 让数值框和画布拖动分别使用自己的参数索引。选中色阶图层的输入黑场，单独打开中间调 Gamma，输入 2 并取消，两端的整个参数页与打开前相同。向右拖 190 px，输入黑场从 0 到 51。确认 Gamma 为 1.2345，向左拖 190 px，黑场恢复 0，中间调仍显示 1.23。应用、撤销、重做、保存并重开，两端输入框均读回 1.2345。ORA 编码为 `b03900ff`，原始像素层不变，合成图与按 256 档灰度计算的伽马表逐像素一致。两端重做后与首次应用的整帧相同。
- **复制和剪切**。`859e9f65d` 仅在从选区快捷操作进入的变换结束时切回画笔。选中红色矩形内部后分别在原层、新层测试复制后取消和剪切后确认。原层取消保留选区，新层取消保留已创建的图层。两次确认剪切后 (168,334) 由红变白，(293,334) 由白变红。撤销变换及新层插入并保存，四层原图和合成图均与输入样本的 RGBA 完全一致。该批次未改动粘贴和普通 Ctrl+T，普通变换的验证见下一节。
- **选区浮板**。`e16cec11b` 按面板自身高度滑入、滑出并淡变。正常模式使用 RevoUI 入场弹簧和 200 ms 退场配置。关闭动效时直接显示或移除。面板退出后不再接受操作。修复前恢复偏移 (15, −60) 的场景测试中，第一次测量用了临时宽度，横向偏移变成 −56。改用画布实际约束后，在两端拖动将左上角从 (177,520) 移至 (124,459)。普通切换和快速 B、M 切换后都恢复原位，整帧与拖完时相同，回到画笔后与初始画面相同。
- **实窗采样**。每个系统分别采集正常和关闭动画下进入、退出各 42 帧。在选区浮板区域，正常模式捕获到不同的透明度和纵向位置，关闭模式只出现两种稳定画面。采样包含按键、软件渲染和屏幕读取耗时，且与其他构建任务并行，不能据此推算硬件帧率。Windows 本轮首次启动色阶用例时 Wine 输出一次 `Unhandled page fault`，该次仍完成操作、保存和退出，重开进程也成功。尚未在原生 Windows 或 Android 真机上复测。
- **完整回归**。默认 RevoUI 0.1.2 下，桌面应用 1,026 项、共享桌面 888 项、共享 Android 宿主 329 项通过，Android 应用 2,980 项通过、33 项跳过。Android 调试编译、架构和多语言检查通过。未运行 lint。

### 普通变换确认后的临时选区

对照 Android `a7c96e79` 的 PaintingPage、PaintViewModelTransform、PaintViewModelSelection、PaintViewModelHistory 和 PaintViewModelTools。引擎 `0aadaca23` 和交互 `75a8355bb` 在 Linux x64、Wine64 下的 Windows x64 便携包实测，均为软件渲染。中文专业工作区，窗口 950 × 620，四层 ORA 720 × 480，联调 RevoUI `ef256d1`。

- **普通变换**。M 选中红色层的一部分，Ctrl+T 右移 128 个窗口像素并确认。旧版仍显示选区外的斜纹和浮板。修复后切回画笔，隐藏选区，M 恢复新位置的轮廓。撤销恢复旧位置，重做再次隐藏，再按 M 还能找回。即便第一次已恢复或丢弃，桌面也保留每一步变换对应的前后蒙版，避免重做依赖已消费的副本。
- **取消与零位移**。Esc 回到画笔且保留原选区，重新进入后无位移确认会暂存，未增加撤销步骤。选择橡皮擦再按 M 不恢复。取消与零位移样本的所有图层和合成像素均未改变。临时蒙版不进入已保存选区列表或 ORA。
- **首笔与工程**。确认后在上方空白区画一笔，再按 M 没有旧斜纹。与只移动的工程对照，红色层与合成图各改变 7,181 个像素，范围 x=54–210、y=39–87，完全在变换区 y=169–274 之外。三个其他图层不变。四组操作各自保存的四层图像及合成图，两端 RGBA 逐像素一致。另测首笔取消、软边旋转、空白层、连续两次变换、切层与换文档。
- **验证**。两端共 94 张实窗截图。Wine64 定向 20 项通过。默认 RevoUI 0.1.2 下桌面应用 1,036 项、共享桌面 888 项、共享 Android 宿主 329 项通过，Android 应用 2,980 项通过、33 项跳过。Android 调试编译、架构、多语言、Android 两种 ABI 符号对账与依赖闭包检查通过。另核对 Linux 与 Windows 的两项新增 JNI 导出。未做原生 Windows、Android 真机、GPU 和数位笔验证。

### 失效笔尖与按住对比时重置滤镜

以 Android 主分支 `a7c96e79` 的 BrushStudioTips、FilterAdjustHUD 与 PaintingPage 为准。中文专业工作区，950 × 620，Linux x64 与 Wine64 上的 Windows x64 便携包，软件渲染，联调 RevoUI `ef256d1`。

- **缩略图**。`658732a0d` 让 Android 和桌面的笔尖使用同一白圆占位。保留缓存和主题棋盘格，纹理缺图仍用面板色方块。深浅主题覆盖空名称、加载中、读取失败、可用以及两种加载入口。
- **更换蒙版笔尖**。测试库包含 Halo、Step 两份自定义笔尖。打开笔刷面板后移走隔离目录中的 Halo 副本，进入笔刷工作台的双重画笔页，再展开笔尖贴图库。旧版副笔尖卡和网格都显示深色方块。新版两处均显示直径 24 dp 白圆，中心 24 × 24 区域包含 402 个纯白像素。选 Step 后出现阶梯图案，配置中保留启用蒙版和新文件标识。两端网格缩略图像素一致。Wine64 的副笔尖卡图标比 Linux 低 1 像素，沿纵轴对齐后，占位及新图案各自中心 40 × 40 像素相同。
- **反相强度**。`03959ad26` 保留按住状态并让拖动接续当前参数。F8 打开反相，拖到 60%，分别按住眼睛或长按画布，再按绑定到重置的 F5。旧版立即切回效果图，继续向左拖 95 像素得到 50%。修复后保持原图，松开眼睛才显示 100% 效果。从画布长按接着左拖得到 90%。两端在窗口 (174,302) 处的样本值都从原图 RGB (229,53,74) 变为 (46,187,170)。
- **滤镜图层**。打开 1440 × 960 ORA 的色阶图层，将输入黑场从 0 调到 51。长按画布并按 F5，数值归零，原图区域 [80,860) × [92,474) 的像素没有改变。继续右移 95 像素得到 25。取消并保存后，工程仍为原配置 `0e00ff32`。另用色温图层场景测试检查重置后的拖动和未提交草稿。
- **运行时差异**。首次复测新版笔尖时，Wine64 上的 Temurin 17.0.21.1 在打开笔刷面板时发生访问违规，栈顶位于 `jvm.dll+0x7acaab`，可见加载 RevoSlider 相关类的调用。此时还未移动测试素材。同一包重新启动后完成流程。保留为待排查项，尚未在原生 Windows 复核。

### 面板回归的线程与弹窗层级

- 首轮完整回归中，文字方向菜单未按预期展开。隔离复测 Linux 30 次、Wine64 10 次均成功，但下一轮完整测试中渐变面板的两个断言失败。两轮均记录 Compose 的 `recordModificationsOf` 与 `applyChanges` 并发错误。AWT 上的全局快照通知可能直接恢复原先使用 `Dispatchers.Unconfined` 的测试场景。测试修复 `82c1f9c35` 在每帧前后由场景线程处理排队的任务，保留原来的鼠标输入、时间步长与断言。
- 在简体中文环境中，文字图层、填充图层的颜色弹窗和底下的面板可能都显示「确定」。Wine64 初次运行面板测试时两项失败，Linux 切换到简体中文后也重现了填充颜色用例。测试现从顶层弹窗开始查找，避免将背景按钮的坐标用于前景弹窗。两项中文复测均通过。
- Wine64 最终合跑 119 项，无跳过或失败。笔尖和滤镜实窗合计 104 张截图。默认 RevoUI 0.1.2 下桌面应用 1,036 项、共享桌面 890 项、共享 Android 宿主 329 项通过，Android 应用 2,980 项通过、33 项跳过。最终共享桌面测试报告中未再发现上述并发异常。Android 调试编译、架构与多语言检查通过，本轮未运行 lint。

### 暂存选区的显式清除和两种橡皮

参照 Android 主分支 `a7c96e79` 的 `PaintViewModelTools`、`PaintViewModelBrush` 及 `AllToolsPanel`。使用中文专业工作区、950 × 620 窗口、720 × 480 的四层 ORA。Linux 和 Windows x64 包（Wine64）在软件渲染下分别用鼠标与键盘操作。以下像素数取自重新打开的 ORA 中 Red 层的 RGBA 数据。

- `c2b9fecd8` 修复 Ctrl+D 漏掉变换后暂存蒙版的问题。按 M 框选、Ctrl+T 平移，Enter 后按 Ctrl+D 再按 M。修复前，窗口 [370,414) × [181,220) 出现双色斜纹，修复后为纯色。撤销平移仍会随历史恢复原选区。重做后再次清除并切回选区，蒙版不再出现。修复前后保存的四层像素相同。
- 将画笔橡皮模式和上次工具临时绑定到 F5、F6。在画笔下按 F5 后点按，使用 Etching 纹理及 Step 蒙版，654 像素透明度降低。按 B 后下一次点按修改 650 像素，没有降低透明度。切到选区后再按 F5 有提示且不切换工具，F6 可返回画笔并切回选区。退出重启后再擦除和撤销，落笔区域恢复原貌。
- `aa1e2f4fb` 让 E、PageDown 和笔尾使用独立橡皮参数。PageDown 后连续缩小两次并降低一档不透明度，切回画笔。旧版普通笔也被改成 30.72 px、90%，两笔分别擦到 256 和 254 像素。新版普通笔维持 48 px、100%，独立圆橡皮和画笔橡皮分别擦到 796 和 654 像素。重启后再按 E 仍取 30.72 px、90%。工具面板覆盖三种布局，临时笔尾走输入测试，未接实体笔。
- `27cde9a1f` 在桌面光栅引擎中保留内置笔尖的覆盖形状。48 px 软笔按 F5 后点按，修复前 1,731 个像素完全透明，修复后只有中心 1 个，变化区透明度从 113 级增至 250 级。同一工程的独立圆橡皮前后均擦透 1,735 像素。额外对比六种笔尖在全流量和半流量下的正向绘制、擦除和撤销，覆盖镜像、取消和透明度锁定。
- 7 组共 188 张实窗截图。两端同一组保存后的四层像素和窗口 [86,646) × [158,531) 的画布区域一致。整窗并不完全相同，例如软笔首帧有 15,062 像素不同，选区运动中的斜纹也有相位差。完整 Krita 预设库、原生 Windows、Android 真机、GPU 和手写笔仍需实测。
- 联调 RevoUI `ef256d1` 的最后一轮定向测试在 Linux 通过 206 项，在 Wine64 通过 110 项。两端各 133 个桌面 JNI 符号与声明一致。默认 RevoUI 0.1.2 下桌面应用 1,046 项、共享桌面 899 项、共享 Android 宿主 329 项通过，Android 应用 2,980 项通过、33 项跳过。首次完整回归暴露快捷面板和滑条仍按共用参数断言，已分别设置初值并验证切回后保留各自的值。

### 同一预设的工具记忆与笔刷库滚动

对照 Android 主分支 `a7c96e79` 的 `BrushApply`、`ToolMemoryMigration`、`BrushStoreVm`、`PaintViewModelBrushPanelState` 和 `BrushPanel`。已核对 GitHub main 上这五个文件的内容标识。以下为 Linux x64 和 Windows x64 包（Wine64）在软件渲染下的实测。

- `1b8343208` 将尺寸、不透明度和流量从共享预设编辑中分离，按绘制工具和本地预设 ID 保存。显示名改变、切到同源副本或缩小画布都不改变记忆的归属。复制和导出保留共享笔刷属性及导入时的基础参数。恢复出厂会清除同一预设的三份工具记忆，撤销工作台改动只回到进入时的值。会话回归以同一个 Blender 预设分别设置 19、37、46 px，返回主页、重新建稿和重启后按相反顺序重选。
- 桌面 `brushes.properties` 有工具记录时写入 v3，保留 v1 和 v2 的读取及损坏文件保护。旧版程序不识别 v3。两端分别从 v1 的一条 67 px、75% 不透明度、35% 流量记录启动，迁移出三份记忆。便携包未加载完整 Krita 预设库，改动内置橡皮到 38.4 px、90% 后，重启前后的 v3 文件逐字节一致。720 × 480 测试工程中，独立橡皮和使用 Etching 纹理与 Step 蒙版的画笔橡皮分别降低了 1,220 和 654 个像素的透明度，第三笔撤销后落笔区恢复，两端四层像素一致。无原生预设库时，三工具的预设重选走共享状态测试。
- `91412017c` 在停止滚动和面板离开时记录位置，保存分类栏、分组下不同视图的列表和属性面板偏移。重开列表和网格的场景测试还覆盖搜索过滤与清空。窗口偏好最多保存 256 个分组与视图组合。用生产组件 `StudioPresetBrowser` 打开 440 × 520 独立窗口，填入 96 个测试名称，滚动后保持面板打开并保存偏好。在同一进程销毁窗口，重新创建窗口、配置和工作区状态。从归档 `03f3db598` 取出的旧版回到顶部。新版两轮复测都与各自滚动后的整窗截图逐像素相同。
- 每种视图均调用 8 次 `Robot.mouseWheel(3)`。复测中 Linux 收到 24 次单格事件，列表首项从零计为 33、偏移 30 px，网格为 30、偏移 72 px。Wine64 收到 8 次三格事件，列表为 34、偏移 30 px，网格为 30、偏移 116 px。两端总滚轮量相同，实际滚动距离仍有差异，保留系统输入行为。
- 联调 RevoUI `ef256d1` 最后一轮 Linux 定向 179 项、Wine64 155 项通过。默认 RevoUI 0.1.2 下桌面应用 1,056 项、共享桌面 903 项、共享 Android 宿主 330 项通过，Android 应用 2,980 项通过、33 项跳过。4 组共 70 张实窗截图。仍需在完整 Krita 库、原生 Windows、Android 真机和 GPU 后端复测。

### 保存中的滑块、退出确认、色相调整与羽化选区

对照 Android 主分支 `a7c96e79` 的 `PaintViewModelLayers`、`PaintingDialogs`、`LayerFilterPreview`、`ReverieCoreSelection` 和 `CanvasOverlaySections`。实窗使用专业布局、950 × 620 内容区、软件渲染和 RevoUI `ef256d1`。以下取样统一为画布内的 x = 92–621、y = 175–523，不包含窗口边框或工具栏。

- `b827bfa3c` 在写盘、弹出文件选择器和检查未保存状态前提交不透明度拖动的最后一次输入。按住 Red 图层行的百分比从 100% 调到 30%，不松手按 Ctrl+S。修复前两端 ORA 仍为 1.0，随后 Ctrl+Q 关闭了窗口，测试程序最后一次取图失败。修复后两端都写入 77/255，预览和保存后的画布一致，撤销一次恢复 100%。PNG 导出测试覆盖最后一次输入尚未触发预览的情况。
- `3ba12def3` 复用两端的绘画提示框及 RevoUI 按钮。继续拖动时按 Ctrl+Q，会提示保存。点不保存后短按 150 毫秒仍停留在确认页，继续编辑保留新值。Ctrl+N 再次触发确认，持续按住后进入新建，取消新建仍保留旧工程。Compose 关动效测试检查 576 毫秒未触发、随后只确认一次。桌面显示工程实际文件名，避免给 ORA 追加 REVP 后缀。
- `ba8653d30` 在调整图层上切换 HSV 和 HSL 时共享色相、饱和度、明度、对比度。用三层 ORA 把 HSV 的四项值预置为 70、61、43、54，切换到 HSL，确认、撤销、重做、保存、重启后反向切换。两端编码均从 `4f63d934` 变为 `6f63d934`，解码四项均保持原值。普通颜料层、多目标和其他滤镜不继承。
- `c69a13121` 共用 `SelectionOverlayPolicy` 的 210 万像素预算。桌面引擎按 255 减去选区覆盖率生成 A8 遮罩，按选区版本缓存。容差预览与已提交图像分离，硬边选区沿用矢量路径。在相同画布上从 (232,245) 拖到 (476,397)，对椭圆执行 8 px 羽化。与早期同流程截图相比，羽化前取样区一致，羽化后两端各变化 4,678 像素，均在椭圆归一半径 0.952–1.060 内。撤销羽化恢复原椭圆，重做和撤销取消选区均恢复羽化画面。第一次脚本在撤销保存选区后错误要求文档仍为干净状态，更新断言后完整复测。
- 默认 RevoUI 0.1.2 下六组测试通过 5,844 项。文档模块桌面 314、Android 宿主 248，共享界面桌面 908、Android 宿主 331，桌面应用 1,063、Android 应用 2,980，另有 Android 应用 33 项跳过。国际化、架构、Android 两个 ABI 符号检查通过。Linux 与 Windows x64 的桌面 JNI 均匹配 134 个入口。按要求暂缓 lint。
- Wine64 下 Windows 版定向 154 项通过。一次羽化复测在首张截图时发生 `jvm.dll+0x230c19` 访问异常，VM 线程正在执行 `CollectForMetadataAllocation`，同样操作重跑通过。保存后、继续编辑、HSV、HSL、椭圆、羽化与恢复选区这七张画布取样与 Linux 逐像素一致。仍需原生 Windows、Android 真机、GPU 和笔触验证，不能据此推断整窗或全平台一致。

### 形状工具的手柄、复制和提交

以 Android 主分支 `a7c96e79` 的 `ShapeToolPanel`、`CanvasTouchViewShapeGesture`、`CanvasOverlaySections`、`ShapeInk` 和 `PaintViewModelSelection` 为对照。先前的桌面常规形状在松手时直接提交。现在统一入口支持直线、矩形、圆角矩形、椭圆、正多边形、星形、折线、多边形和贝塞尔曲线，之前固定的具体形状和单独绑定仍可用。

- `e16ebe845` 按文档坐标分段传送形状，每段不超过 1,048,576 像素，全部成功后写入一条历史。短读、越界、矩形与羽化选区、锁定透明度和跨段撤销均有引擎测试。桌面继续按自身引擎的选区覆盖率及锁定规则合成，Android 仍由原有盖印路径处理。
- `a7bdf0c96` 把形状变换移入 document-core，手柄命中、旋转、参考点、节点、控制柄和取消拖动移入 studio-ui。Android 仍提供分格吸附与坐标比例，桌面尚未提供分格吸附。
- `d004e5103` 共用三套工作区的形状面板与入口，预览和最终写入采用同一份几何算法。复制先提交原件并在原位留下编辑副本。切换形状子类型保留编辑状态，离开工具或保存时提交。桌面记住最后形状类型与参考点，未确认的几何不会写入偏好。三种布局的入口和按钮由 Compose 场景测试覆盖。
- 专业工作区 950 × 620，软件渲染，RevoUI `ef256d1`。从四层 ORA 开始，打开统一入口，拖出矩形，原位复制、移动、确认，两次撤销恢复原画布。重做原件后创建三角形，撤回尾点并重新补点，确认，绘制折线再取消，拖出两个贝塞尔控制柄，Ctrl+S 保存，重启后重新打开。19 对截图在 x = 92–639、y = 160–513 的 RGB 取样区完全一致，两端保存的四个图层与合成图解码后 RGBA 相同。
- 首轮旋转时 Linux 的 Esc 同时取消了草稿，参考点菜单仍在。修复后，Esc 只关闭菜单，两端均保留旋转手柄。切换画笔提交后，撤销恢复初始画面，重做恢复保存画面。10 对截图里 9 对取样区一致，菜单打开时 Wine64 浮层上缘约高 3 px，取样区差异 10,280 像素。首次 Wine64 旋转测试尚未取图就在 AWT 清理阶段遇到 `skiko-windows-x64.dll+0x177b3a` 访问异常，完整重跑通过。尚未用原生 Windows、Android 真机、GPU 或笔和触屏复测。
- 默认依赖六组回归通过 5,882 项，另有 33 项 Android 单测跳过。菜单及保存修正后，默认依赖再跑 Android 编译及 369 项定向验证，本地 RevoUI 联调 Linux 160 项、Wine64 209 项通过。各批覆盖范围重叠。国际化、架构、Android 双 ABI 符号检查通过，桌面 Linux 和 Windows x64 均匹配 135 个 JNI 入口。按要求暂缓 lint。

### 静态 REVP 的滤镜图层

对照 Android 主分支 `a7c96e79` 的 `ReverieCoreIO.cpp`、`ReverieCoreLayerIO.cpp`、`LayerFilterPreview` 与 `AdjustmentLutEditor`。本轮使用主线文件结构构造测试稿，仍需 Android 真机双向保存验证。

- `63211e263` 对应 36 种内置滤镜的参数顺序与单位。REVP 的 `nodeType=3` 对应滤镜图层。与 ORA 不同，这一层没有 PNG，后续绘画层的编号不变。曲线与渐变映射按原始查找表校验 RVL1 控制点。旧版纯采样表仅在能逐字节重建时导入。
- `963a5b93d` 通过真实引擎保存并重开，检查选区蒙版、参考层、活动层、图层像素和合成结果。曲线可继续修改并撤销。额外的同编号 PNG 或冲突的清单不能替换当前文稿或覆盖原档。
- `0df2a1abd` 在专业工作区把 HSV 工程另存为 REVP，切回原稿再打开副本，应用 HSL、撤销、重做、覆盖并重新打开。另一份手工构造的 Android 工程以反相层为活动层，按 Ctrl+S 选择新文件后原档逐字节不变。副本保留强度 75、不透明度 128、色签 4、UUID 和隐藏层 `layer_003.png`。
- 本地 RevoUI 联调版，Linux 与 Wine64 下的 Windows x64 包，软件渲染，950 × 620。两组工程的图层 XML、所有图层 PNG、预览和缩略图逐字节相同。元数据只差修改时间或累计时长。18 对实窗截图中央 460 × 440 像素相同，全窗仍有差异，包括右侧色轮和滤镜标题宽度。Windows 包定向 81 项通过。原生 Windows 和硬件渲染待复核。
- 默认 RevoUI 0.1.2 六组回归合计 5,899 项通过，Android 应用另有 33 项跳过。共享文档桌面 332 项、Android 宿主 253 项，共享界面桌面 926 项、Android 宿主 340 项，桌面应用 1,073 项、Android 应用 2,975 项通过。国际化与架构检查通过。

### 发布版 RevoUI 的工具栏入场和慢读超时

对照 Android 主分支 `a7c96e79` 的 `DistortionWaveHost` 和 `PaintingPage`。使用 RevoUI 0.1.2、简体中文、950 × 620、Xvfb 和软件渲染，Linux 与 Wine64 下的 Windows x64 包分别点击画廊卡片 (827, 157)。每次取样 140 帧，重复帧共用原图。取帧耗时包含软件渲染与截图，不能代表 GPU 帧率。

- `6ecd188d1` 在 RevoUI 挂载画布后用共享 `WaveFront.sweeping` 估算工具栏的释放时机。0.1.2 没有清屏回调，快照和模糊准备时间不可见，慢帧仍可能有偏差。继续由组件绘制过渡。联调版仍直接使用组件回调。启动直开、普通淡入、关闭动效和缩放窗口时不会持续隐藏工具栏。
- `a5521c944` 仅在画廊打开作品时应用 18 秒上限。超时停止光效，保留文件读取、提示和输入保护，迟到的成功结果直接显示。用 Compose 场景时钟验证超时、点击拦截、返回、失败与换请求。
- 取中部 [100, 690) × [90, 410) 首次与最终画面相同的样本，比较右上 [730, 950) × [0, 55) 与最终画面。贴边布局改前 Linux、Wine64 顶栏区域分别仅差 40、0 像素，改后差 6,280、6,386 像素，悬浮布局改后两端均差 9,024 像素。回放可见画布先出现，随后顶栏和工具轨入场。贴边布局各自的最终画面与改前逐像素相同。跨平台贴边和悬浮最终整窗仍分别差 77 和 95 像素。
- 一次 Linux 贴边复测在松手约 500 毫秒时发生 SIGSEGV。AWT 事件线程的调用栈包含 `WaveStage.capture`、`GraphicsLayer.toImageBitmap` 与 `libskiko-linux-x64.so` 的 `skif::FilterResult::draw`。同一包同一路径随后连续三次通过，第一次重试用于上述对照。原因尚未确认，需继续复核快照稳定性。
- 默认构建六组回归合计 5,905 项通过，Android 应用另有 33 项跳过。桌面应用 1,079 项本轮重跑，其他五组由 Gradle 复用未变结果。联调组件 `ef256d1` 下桌面定向 38 项和共享界面 3 项通过，Wine64 默认构建定向 36 项通过。原生 Windows、Android 真机和 GPU 仍需验证。

### 画廊按压、画集拖放和菜单入场

对照 Android 主分支 `a7c96e79` 的 `HomePage`。两端现在共用 `GalleryCardMotion`、`GalleryCardTilt` 和卡片图层变换。按压缩略图时，触点相对中心的位置决定两个方向的倾角，单轴最多 5.5°。回弹沿用阻尼比 0.72、刚度 480。关闭动效时倾角为零。按压缩放、选中描边、托起、拖动源变暗和悬停画集扇开也使用主分支参数。

- `ceaeb80f6` 在普通浏览模式区分缩略图与标题。手指或笔短按传递触点，长按托起作品，原地松手调出菜单。提前滑动留给列表，跨卡加指取消。拖到现有画集可以归类，拖到另一件作品上停留 400 毫秒可合并。鼠标仍支持直接拖动、右键及多选修饰键。
- 开启入场波时，从菜单打开作品先等菜单退出两帧。重复触发只受理一次，切页或作品消失时取消。直接点作品、打开画集和关闭动效无需等待。场景测试覆盖触控、触笔和鼠标，实体触控与笔驱动仍需验证。
- 在 `68f5265fc` 上用联调组件 `ef256d1`、简体中文、950 × 620、Xvfb 软件渲染运行 Linux 和 Wine64 下的 Windows x64 程序。用鼠标右键点击 (827, 157)，选「打开作品」后每端采样 90 次，聚光时菜单已消失。最终画布跨平台整窗有 77 个像素不同。返回画廊按住缩略图左上方，卡片倾斜，长按出现菜单。按 Esc 退出后各自与初始画廊逐像素一致。拖动 Sketch3 至 Sketch4 后得到一个含两件作品的新画集。
- `06a9f609f` 共享扇开和图层变换后，两端续测从右侧把 Sketch2 拖入刚创建的画集。悬停时三层封面张开，松手后标记从两件变三件，进入画集确认有 Sketch4、Sketch3、Sketch2。初始画廊两排缩略图所在的整窗横带 [72, 255) 与 [355, 535) 均无差异，整窗相差 10,690 像素，集中在顶部、标题、信息文字及底栏。Wine64 的英文标题更细，需在原生 Windows 上复查。最终画布差异仍为左侧工具栏的 77 像素。
- 保持动画速度为标准，在主题设置中单独关闭「画布开启波纹特效」，两端各连续通过三轮右键菜单打开和返回。同平台每轮的最终画布都与开启波纹时逐像素相同，返回后与本轮初始画廊逐像素相同。未开启波纹时仍保留淡入淡出。
- 默认构建六组共 5,917 项通过，Android 应用 33 项跳过，无失败。重跑了共享界面桌面和 Android 宿主、Android 应用及桌面应用，文档核心两组沿用未变结果。联调定向测试在 Linux 上 71 项通过，Wine64 上 65 项通过。另通过国际化及架构检查。尚缺 Android 真机、原生 Windows、实体笔和 GPU 验证。

#### Linux 软件渲染的快照崩溃复查

在本轮画廊改动前，沿用上一节贴边布局和点击位置。同进程循环打开作品再返回，默认 RevoUI 0.1.2 和联调组件各完成四轮。另一次使用 0.1.2 关闭背景模糊，前三轮完成，第四轮打开时再次发生 SIGSEGV。此次位于 `SkCanvas::restore`，和上次一样经过 AWT 事件线程的 `WaveStage.capture`、`GraphicsLayer.toImageBitmap`、`RenderNode_nDrawInto`。关闭背景模糊无法规避。

前两次崩溃前约 20 毫秒有 GC 结束记录。隔离诊断进程在采到快照调用时尝试请求 GC，默认 JVM 和额外排除 `RenderNode.drawInto` 即时编译的进程各完成六轮。采样不能覆盖每次快照，结果不足以证明 GC 或编译优化是原因。应用未增加 GC 调用或改动 JVM 参数，崩溃仍待定位。

本轮共用画集动效后，联调组件在 Linux 首次通过右键菜单打开画布时，也在同一快照路径发生 SIGSEGV，原生栈位于 `SkCanvas::drawRect`。本次最后一条 GC 结束记录距崩溃约 12 毫秒。同一套程序第二次完整通过，上述拖入第三件作品的 Linux 截图取自第二次。Wine64 这轮直接通过。

### RevoUI 联调版的波纹快照生命周期

应用端 `79c6d620e`，独立 RevoUI 联调分支 `feat/canvas-wave-lifecycle` 上的 `80a5909`。此改动只在联调源码中，日常依赖 0.1.2 仍需跟踪。组件的公开 ABI、触点位置、波前时钟和渲染方式均未调整。

- **修改范围**。在当前桌面依赖中，`GraphicsLayer.toImageBitmap` 创建临时画布后把它传给图层回放。Skiko 0.144.6 的 `RenderNode.drawInto` 向原生方法传递两个指针，返回时只对节点显式设置可达性屏障。现有栈和 GC 时间不能确认是画布被提前释放。联调版为每次快照单独创建目标位图，使用 `SkiaCanvas.use` 把画布保留到回放结束，随后只释放画布。重放已经录制的像素坐标，不重新布局。Android 继续调用原有 `toImageBitmap`。
- **组件测试**。`WaveSnapshotTest` 在双倍密度、从右到左的布局下录制非正方形图层，检查透明区、裁剪、半透明叠色与原快照逐像素相同。改变尺寸后重录同一图层，释放场景后仍可读取第一张图。组件桌面 210 项、Android 宿主 66 项及 Kotlin ABI 检查通过。应用联调编译 Android，画廊及画布相关桌面测试 71 项通过。Wine64 定向测试 66 项通过，包含新增的快照测试。
- **窗口操作**。沿用 950 × 620、简体中文、Xvfb 和软件渲染。Linux 与 Wine64 分别完成六轮打开 Sketch3.ora 再返回，交替使用右键菜单和直接点击。每轮开画采样 90 次，首轮均可见菜单退场、卡片聚光、波前与工具栏入场。两端使用独立测试类路径优先加载联调 JAR，记录实际加载来源。
- **额外两组 Linux 复查**。第一组在隔离进程里每 6 毫秒尝试采样 AWT 调用栈，进入快照时请求 GC，直接点击开画六轮，记录到 11 次请求对应的 Full GC。采样无法保证覆盖每次快照。第二组直接使用组合构建的 `:desktop:installDist` 依赖目录，关闭背景模糊，波纹保持开启，再完成六轮交替开画。安装目录组件与两端测试加载的组件 SHA-256 一致。
- **结果**。24 轮均未复现崩溃。稳定后的画布与同平台 `ef256d1` 成功样本逐像素一致。返回画廊与同配置初始画面一致。关闭模糊时与上一节 0.1.2 的无模糊样本一致，与开启模糊的样本相差 11,895 像素，均位于底栏 [314, 578) × [558, 606)。不据此判定已排除间歇性故障。仍需在发布依赖、原生 Windows、Android 真机和 GPU 环境复测。

### 顶栏与多选操作栏的背景采样

`c8607798e` 对照 Android 主分支 `a7c96e79` 的 `HomePage`、`HomeBottomBar`、`GalleryHeader` 和 `GallerySelectionBottomBar`。两端共用停靠栏色调和滚动阈值。首项还在时需超过 16 个物理像素才加深顶端渐变。桌面端借助 RevoUI Dock 参数与描边，从静态壁纸、网格依次采样。标题、搜索框、画集返回按钮和多选操作栏不参与自身采样。关闭模糊后恢复面板底色的 94% 不透明度。

- 两倍密度场景核对 16、17 像素及首项变化。条纹场景验证细纹被柔化，大面积明暗仍可见，网格可覆盖壁纸，模糊关闭后恢复底色。
- 使用联调 RevoUI `80a5909`、950 × 620、简体中文和软件渲染。Linux 和 Wine64 分别实测修改前、修改后，以及有无静态壁纸和模糊开关的组合。比较滚动、选择、搜索及退出共八种画面。改动前后及相同背景切换模糊时，窗口中间 [80, 535) 行均无像素差异。无壁纸时，标题胶囊内 [60, 83) × [16, 20) 的 RGB 通道均值在两端均从 27.70 随白色缩略图滚入升至 115.68，关闭模糊时从 30.33 升至 39.42。
- 每组回到顶部与进入时逐像素相同。Wine64 首轮退出搜索后，无壁纸且关闭模糊、有壁纸且开启模糊两组，分别有 12,608 和 10,298 个像素不同，均位于最上方 71 行，最大通道差值分别为 8 和 10。另跑这两组，各补采五个时点，从第二个样本起均恢复一致，未确认首轮差异的根因。两端另实测开画、返回、合并、拖入第三件作品、进入和退出画集。最终画布与此前同平台的成功样本逐像素一致。
- 联调定向 73 项、Wine64 定向 67 项通过。国际化和架构检查通过。默认 RevoUI 0.1.2 的首轮全量回归在 `DesktopCanvasChromeTest.interruptingTheSweepRestoresTheRailsWithoutAnotherEntrance` 发生 SIGSEGV，调用栈位于 `DesktopWaveProgram.bind`、`RuntimeShaderBuilder.child`，区别于前述图层回放崩溃。单独重跑该类通过，原样重跑六组得到 5,919 项通过、33 项 Android 应用测试跳过。第二次仅桌面应用组重新执行。间歇性着色器崩溃仍需排查。

### 中断波纹时释放着色器

RevoUI 本地联调提交 `e336c4f` 包含上轮 `80a5909` 的快照修复。动画协程取消后，绘制方可能仍持有旧的叠加层快照。原实现会立即关闭原生着色器构建器，后续绘制仍可调用绑定接口。现在关闭操作先阻止新帧进入。如果正在绘制，由该帧在退出时释放资源，即使绑定抛错也只释放一次。此改动没有调整光效参数或入场节奏。

- 使用测试替身模拟关闭后重绘、绑定期间连续两次关闭、绑定期间关闭并抛错。原实现三项均失败，修改后均通过。没有用已释放的原生对象主动触发崩溃。上述结果能证明旧实现存在生命周期缺口，不能据此确定上一轮 SIGSEGV 的根因。
- 组件桌面测试 213 项、Android 宿主测试 66 项和 Kotlin ABI 检查通过。应用联调的画廊与画布定向测试 73 项通过，Android 调试版 Kotlin 编译和桌面安装目录构建通过。Wine64 用同一联调 JAR 跑组件与应用定向测试，共 74 项通过。
- Linux 单独在同一 JVM 重复执行 `DesktopCanvasChromeTest.interruptingTheSweepRestoresTheRailsWithoutAnotherEntrance`，60 次全部通过。离屏场景的 Skiko 配置为 OPENGL，允许使用波纹着色器。此项未测物理 GPU。
- 保持画廊顶栏改动 `c8607798e`，Linux 与 Wine64 下的 Windows x64 包均以软件渲染、简体中文、950 × 620 实测。从菜单和卡片直接打开同一作品各三次，分别返回画廊。两端共 32 张稳定帧与同平台 `80a5909` 对应状态的首组样本逐像素一致，12 次返回也均与各自初始画廊一致。若对照顶栏改动前的旧样本，画廊和菜单在 Linux、Wine64 分别有 17,483 和 17,492 个像素不同。稳定帧比较不覆盖动画中间帧的时间差。
- 默认依赖仍为 0.1.2，不包含上述保护。原生 Windows、Android 真机以及硬件渲染下的快速中断仍需复核。

### 压感试笔弹窗与设置页返回

对照 `origin/main` 的 `StylusSettingsSubPage` 和 `StylusPressureCurveEditor`。主分支从设置页修改速度模拟，曲线编辑器和帮助各自关闭。桌面在试笔区还可以直接切换全局速度模拟。沿用这项差异，不增加 Android 弹窗控件。

- **背景列表**。在 `d59b4b6ce` 打开试笔区，关掉模拟再打开。背景设置先收起两行，滚动已到末端时偏移被截短，随后展开无法恢复。场景测试测到列表最大滚动距离从 592 变为 768 像素。`2c01021c7` 让背景列表在弹窗存续时沿用打开时的显示状态。模拟开关仍即时更新试笔、全局偏好和下一笔的输入。
- **返回顺序**。仅应用滚动修复时，两端按 Esc 都会从试笔弹窗直接回到画布，测试脚本下一次点击在隔离副本上留下了笔迹。`978a843b6` 复用 `LocalPageDismiss`。嵌套帮助先于编辑器关闭，单独打开的帮助也先于设置页关闭。首轮测试在发出关闭请求后五帧就检查窗口数量，两个平台都还有退出中的弹窗。改为有上限地等待移除，同时验证没有退出设置且只少一层。
- **实窗**。Linux Xvfb 和 Wine64 中的 Windows x64 包，联调 RevoUI `e336c4f`，950 × 620，简体中文，专业工作区，软件渲染，关闭界面动效。初次 Wine64 脚本缺少当前 DLL 所在目录，Linux 脚本未写结束标记，修正脚本后重采基线。用同一份多层 ORA，鼠标试笔后关再开速度模拟。整窗差异从 54,628 和 52,247 个像素均降到 0。点击「完成」后与打开前相比，从 229,737 和 230,803 个像素均降到 0。两端在 x=635 的笔迹亮色高度依次为 12、18、12 像素。
- **保留设置变更**。再次打开，关闭模拟，进入帮助。第一次 Esc 后与打开帮助前整窗相同，第二次 Esc 回到设置。重开试笔仍为关闭。再打开模拟，点右上角关闭时，列表按新值展开，当前视野会改变。滚回底部与初始位置逐像素相同，退出设置与初始画布逐像素相同。
- **回归**。联调共享桌面 51 项、共享 Android 宿主 340 项、桌面应用 63 项通过。默认 RevoUI 0.1.2 复测设置和压感 51 项通过，两个配置的 Android 调试版 Kotlin 编译通过。Wine64 压感专项 9 项通过。国际化及架构检查通过。此次没有覆盖原生 Windows、Android 真机、实体数位笔及 GPU。

### 设置页的弹窗与窗口级 Esc

主分支的作者档案将预设菜单、管理窗口和重命名窗口分开控制。返回只应取消当前操作。在 `4a067b2e0` 上从画布打开设置，进入作者档案的预设管理，再点重命名。两端按一次 Esc 后整窗与初始画布完全相同，与应当恢复的管理窗口相差 588,999 个像素。窗口在预览按键阶段就执行了设置页的返回操作。

- **处理顺序**。提交 `6c5d60c2d` 中，可见的设置页已注册返回回调时，窗口不再抢先消费 Esc。设置页在所有弹窗之前注册 Compose 返回处理。下拉菜单或弹窗存在时，优先执行它们自己的取消逻辑。弹窗关闭后，下一次 Esc 才交给设置页原有的返回逻辑。保留画布和主页入口的区别、加载中的作品保护、设置尚未挂载时的退路及画廊的返回逻辑。
- **依赖**。桌面显式声明现有 Compose 1.11.1 的 `ui-backhandler`，测试直接使用已有的 Navigation Event 1.0.1。没有更换 RevoUI 版本。Compose 对 `BackHandler` 提示已弃用。当前桌面依赖将直接获取兼容导航分发器的入口标为内部 API，因此仅离屏测试使用该入口。后续升级 Compose 时再迁移到公开的导航接口。
- **测试方式**。窗口通过 AWT 键盘事件触发 Esc。离屏场景没有窗口提供的按键转换，单独发送按键未触发弹窗返回。回归测试先验证控制器放行，再用 `DirectNavigationEventInput` 发送返回，检查档案菜单、重命名草稿取消、管理弹窗、退出设置和场景销毁后的回调释放。
- **实窗**。Linux Xvfb 和 Wine64 下的 Windows x64 包，联调 RevoUI `e336c4f`。简体中文，950 × 620，专业工作区，软件渲染，关闭界面动效。两端从同一份 ORA 副本开始，每轮结束检查文件字节。检查画笔和橡皮光标、档案菜单、管理、重命名、新建预设、备份范围、开源许可、免责声明、更新日志和返回画布。备份选择器仅打开后取消。
- **画面比较**。两端首次联调的九组返回各自与参照逐像素相同。增加两项光标菜单并与构建并行时，Linux 共十一组相同，Wine64 中两项光标菜单和最终画布相同，其余八组不同。其中重命名返回的截图仍能看到半透明的旧弹窗，档案菜单的一次返回截图与打开时完全相同。Wine64 单独复测全部十一组，每次按原时点截图，再等 1,230 毫秒补拍。32 对先后截图逐像素一致，十一组返回也都与参照一致。没有确认并行运行那次差异的根因。原生 Windows 与硬件渲染仍需复核。
- **回归**。联调共享设置与压感 51 项、桌面应用 237 项通过。默认 RevoUI 0.1.2 首轮在 `DesktopCanvasChromeTest.interruptingTheSweepRestoresTheRailsWithoutAnotherEntrance` 再次出现 SIGSEGV，调用栈仍为 `DesktopWaveProgram.bind` 和 `RuntimeShaderBuilder.child`。设置专项 75 项通过，原样重跑含光效的 79 项通过。补充名称草稿修改后，默认设置专项、联调定向及 Wine64 的四项会话测试均通过。首次崩溃仍按发布版风险记录，未修改依赖来源或跳过失败测试。

### 变换菜单与未提交的草稿

主分支 `TransformPanel` 的模式、翻转、旋转下拉菜单与底栏取消、完成各有独立操作。桌面窗口先把变换按键交给编辑器，跳过了普通画布的工具菜单检查。在 `37a79d98d` 上按 Ctrl+T、Shift+右方向键，再打开翻转菜单按 Esc，Linux 和 Wine64 都撤销了整个变换，整窗与进入变换前逐像素相同。

- **按键顺序**。从 `dc53296f5` 起，编辑器在工具菜单或数值弹窗打开时将按键交还给 Compose。专业工作区的场景测试覆盖普通变换和粘贴，检查方向键、两种回车、Delete、Backspace、Esc 和 Ctrl+Z 均未改变草稿或触发提交。修复前首次断言失败于向左移动。
- **窗口对照**。在 Linux Xvfb 和 Wine64 的 Windows x64 环境中使用同一份 ORA 副本，联调 RevoUI `e336c4f`，软件渲染、简体中文、专业工作区、950 × 620、关闭动效。右移 10 个文档像素后分别展开翻转、旋转和模式菜单。旋转菜单中的左方向键和 Ctrl+Z、模式菜单中的 Enter 没有改变画面。各菜单按 Esc 后整窗均与移动后的草稿逐像素相同。关菜单后 Ctrl+Z 恢复初始变换，Esc 退出变换，两步也都与各自的参照相同。
- **提交和撤销**。重新进入变换、右移并按 Enter，窗口出现修改标记。Ctrl+Z 后修改标记消失，整窗与初始状态只差顶栏重做图标的 105 个像素，作品文件字节不变。未覆盖原生 Windows、Android 真机及 GPU。
- **回归**。联调版共享界面 71 项、桌面 344 项通过。默认 0.1.2 首轮桌面 195 项通过，共享界面 70 项通过、1 项失败。形状测试展开类型菜单后立即点击折线，实际选中贝塞尔。菜单挂载和定位分帧执行，测试改用与轴心菜单相同的等待方式，逐次检查打开和关闭，保留真实坐标点击和工具类型断言。没有改动形状选择逻辑。默认版重跑共享界面 71 项通过，单独强制重跑形状面板与变换工作区也通过，桌面结果复用，Android 调试编译通过。Wine64 在调整测试前后各通过 38 项。

### 选区历史与未闭合的多边形

主分支 `PaintingPage` 独立显示选区历史，关闭按钮只修改 `savedSelectionsPopupOpen`，辅助线面板也有独立返回分支。Android 的系统返回没有专门处理选区历史。桌面沿用 Esc 关闭该浮窗的约定，以点击关闭按钮的结果为参照。

- **复现**。在 `90cbd57b5` 的专业工作区打开多边形选区和选区历史，再落下三个顶点。按一次 Esc，Linux 和 Wine64 都清空了草稿，整窗与未落点时打开的面板相同，与应保留的草稿分别相差 219,013 和 219,009 个像素。控制器先处理了套索快捷键。贴边布局的回归测试使用工作区指针输入，修复前在检查选区历史是否已关闭时失败。
- **返回顺序**。`901b9a417` 在笔画之间优先关闭辅助线面板和选区历史，每次 Esc 只关一层。没有面板时才清空顶点。保留弹窗和输入框对键盘的优先权，按住鼠标绘制时仍可取消当前输入。场景测试覆盖辅助线和选区历史同时打开、抬键、再次按键及文档对象不变。
- **实窗**。Linux Xvfb 与 Wine64 运行的 Windows x64，联调 RevoUI `e336c4f`，简体中文、950 × 620、软件渲染、关闭界面动效。修复后第一次 Esc 与点击面板关闭按钮、直接绘制相同三个顶点的画面逐像素相同。第二次 Esc 恢复空工具。还验证了 Ctrl+Z 撤销一个顶点、重新落点、Enter 生成三角形选区和 Ctrl+D 取消选区。此时与初始工具的差异仅在撤销图标。混合套索在按住鼠标时按 Esc 再松开，回到已打开选区历史的初始画面。三个落点完成后第一次按 Esc 则留下三个顶点，第二次才清除。作品副本的字节均未改变。
- **环境限制**。Wine64 混合套索首轮在按下多边形快捷键后、切换到混合套索前发生 `EXCEPTION_ACCESS_VIOLATION`。Temurin 17.0.21.1 的 `C1 CompilerThread0` 位于 `jvm.dll+0x2a67c5`，当时编译 `VarHandleGuards.guard_LLL_Z`。默认版回归结束后用同一份脚本单独复测通过。未确定崩溃原因，仍需原生 Windows 和 GPU 验证。
- **测试**。联调与默认 0.1.2 分别通过桌面 308 项、共享界面 37 项，Wine64 另通过五项桌面会话测试。

### 普通版魔棒与油漆桶的斜向缺口

主分支 `ReverieCoreSelectionTools.cpp` 将连续选择的空隙大小限制在 0 到 32，交给 `KisFillPainter`。桌面普通版原来只标记水平和垂直的狭窄通道，会漏过错位线端，截断笔画尖端，从缺口内部取样还可能同时进入两侧。

- **实现**。提交 `5f0d4bb4a` 将普通版连通性计算提取到 `DesktopPortableFlood.cpp`，魔棒预览、提交和油漆桶共用。参照 [KisGapMap](https://github.com/LanRhyme/krita/blob/reverie-android/libs/image/floodfill/kis_gap_map.cpp) 与 [KisScanlineFill](https://github.com/LanRhyme/krita/blob/reverie-android/libs/image/floodfill/kis_scanline_fill.cpp) 在四个方向寻找错开的线端，在 64 × 64 分块上按需生成距离。空隙为零时跳过距离图。开阔区仍按行扩散，缺口内按距离限制扩散，从缺口内部取样只进入首先到达的一侧。保留原有颜色判断、抗锯齿、扩缩与羽化。相似色选择、圈涂、可选 Krita 后端和 Android 引擎没有更改。
- **窗口对照**。Linux Xvfb 和 Wine64 运行 Windows x64 原生库，联调 RevoUI `e336c4f`，软件渲染、专业工作区、简体中文、950 × 620、关闭动画。131 × 131 的 ORA 上，两段竖线的端点为 (61,58) 和 (67,70)。空行 11、横向错开 6，平方距离为 157，阈值 12 时应连通，13 时应封闭。实窗使用 13，容差 8，全部图层，扩展和羽化为 0。
- **测量**。在窗口 (265,328) 分别点击魔棒和油漆桶，横向取 [150,320) 与 [400,570)，纵向取 [130,500)。两端旧版选中左右两侧，填充时两侧各改变 62,900 个像素。新版仅右侧出现未选中斜纹，填充仅改变左侧 62,900 个像素，右侧保持白色。Ctrl+D 清除选区及 Ctrl+Z 撤销填充后，两侧均与初始画面相同。四轮 ORA 副本均未变动。
- **自动化**。在 `DesktopSelectionCoverageTest` 增加斜向线端、锥形尖端、针孔内部起点和跨分块预览与填充四例。Wine64 旧 DLL 的 18 项中仅这四项失败。新版 Linux 定向 332 项、Wine64 七组 68 项通过。提交 `400e936f2` 补齐检查脚本对现有 `ShapeRows` 嵌套回调类型的识别，135 个 JNI 签名、编译描述符、双端导出与运行库依赖检查通过。
- **参考范围**。从上游分支的距离搜索和优先队列规则搭建独立二值参考程序，种子 70155，2,280 组随机样本共 964,659 个像素，抗锯齿前连通结果相同。用 AddressSanitizer、LeakSanitizer、UBSan 复查通过。在 8192 × 2048 的单针孔样本上，空隙为 0、4、32 时单次连通计算分别约 36、118、115 毫秒，进程峰值约 34 MiB。该测量不含完整画布渲染。
- **未覆盖**。没有找到原 Android 模拟器四层工程及其四组参考蒙版，原记录中的 40 个连续选择灰度差异和羽化后的 2,232 个差异仍需用原样本复核。上述二值参考检查不能代替 Android 引擎、原生 Windows 或 GPU 验收。

### 选区与油漆桶的羽化边缘

主分支 `a7c96e794` 的 `ReverieCoreInternal.h::featherMask` 先算可见行的均值，再按列累计。桌面原先一次归一化整个矩形，在部分半阶值处相差一级。油漆桶在 `ReverieCoreRender.cpp` 走 `KisFillPainter`，可对照 [填充流程](https://github.com/LanRhyme/krita/blob/reverie-android/libs/image/kis_fill_painter.cc#L390-L411)和[选区滤镜](https://github.com/LanRhyme/krita/blob/reverie-android/libs/image/kis_selection_filters.cpp#L510-L537)。

提交 `1ab2f2f46` 用循环缓冲区按主分支顺序累计选区行均值，保留魔棒原有的边界抗锯齿。普通版油漆桶改为和圈涂共用圆形扩缩和两次八位高斯处理。半径 2 的阶跃覆盖从 `0 51 102 153 204 255` 变为 `0 39 95 160 216 255`。单点扩展 1 像素时也覆盖相邻对角。Android 引擎未改动。

在 Linux Xvfb 和 Wine64 的 Windows x64 版各对照改动前后两组工程。联调 RevoUI `e336c4f`，简体中文、专业工作区、软件渲染、关闭动画，窗口 950 × 620。选择所有图层，容差 8，扩展与空隙均为 0。

| 样本与操作 | 结果 |
|---|---|
| 31 × 22，左上角 4 × 17 深色块，羽化 4。W 取色，按住拖大容差再拖回，松开、撤销、重做、F8 存入选区历史、Ctrl+S 保存 ORA | 解出 `selections/selection_000.png` 对照主分支函数的独立计算值。两端旧版各有一处灰度不同，坐标 (4, 18) 为 43，参考为 42。新版两端各 682 个像素全部相同 |
| 131 × 131 黑白分界，羽化 8。W 选择、撤销、重做、取消，再用 G 在同一点填充并撤销 | 同平台改动前后的选区画面相同。填充时画布内 [150, 560) × [130, 500) 各有 20,338 个像素发生变化，新版两端这一区域相同。撤销后该区域与初始画面相同，四份 ORA 文件未变化 |
| 八轮窗口操作 | 每轮重做选区后整窗与首次选中相同。跨平台整窗存在文字等显示差异。对照包 `1ab2f2f46/Feather-Checks.zip` 含截图、操作记录、样本、参考灰度、差异表和校验清单 |

Linux 定向 340 项、Wine64 七组 71 项通过，双端 135 个 JNI 签名、描述符、导出和运行依赖检查通过。独立 C++ 对照使用种子 54077，600 组二值、随机灰度和全白蒙版，选区对照主分支羽化函数，圈涂对照优化前的高斯函数，每项 1,285,626 个像素均一致。AddressSanitizer、LeakSanitizer 和 UBSan 未报告错误。

Wine64 首次运行新版贴边样本时，JVM 的 `C1 CompilerThread0` 在 `jvm.dll` 发生访问冲突，单独重跑成功，原因未定位。上述样本没有覆盖原四层工程、Android 真机、原生 Windows 或 GPU，也没有验证全部 Krita 填充场景。

### 画布返回键与手势设置

主分支 `a7c96e794` 的 `PaintingPage.kt` 在变换和浮层处理完后把非画笔工具切回画笔，再读取 `BackKeyAction`。提交 `a60ef340b` 把原有枚举移至 document-core，把 `SettingsTabPage` 的三选一控件和五套文案移至 studio-ui。两端均从齿轮菜单的设置页进入手势子页，在笔模式单指平移下方调整返回键行为。

- 桌面用 Esc 对应系统返回。文本编辑、弹窗、笔画、拖动、套索、变换、全屏等优先处理。普通工具先退回画笔，按住 Esc 的重复按键不会从这一步继续退出画布。
- 默认“无行为”。“弹出菜单”复用当前布局齿轮按钮的入口。“返回”执行 `Command.Home`，沿用退出画布的保存策略。桌面本机键 `back_key_action` 接受旧键 `backKeyAction`，备份沿用后者和原始三个值，随设置与布局类别恢复。
- Linux Xvfb 和 Wine64 下的 Windows x64 均为软件渲染，专业工作区、简体中文、关闭动画、950 × 620。共享模块按 RevoUI 0.1.2 编译，窗口沿用联调运行库。W 切换到魔棒后按三次 Esc，依次回画笔、打开齿轮菜单、关闭菜单。第一次和第三次的整窗均与初始画面相同。
- 将手势页滚到底部，从“弹出菜单”选到“无行为”，按 Esc 回到设置页，再按一次关闭菜单。重新进入时仍选中“无行为”。选中“返回”后关闭应用并沿用原目录重启。两端的选中背景宽高均为 98 × 28 像素，左边界为 618、718、818。Linux 顶边为 217，Wine64 为 215。页面滚动和字体排版仍需原生 Windows 复核。
- 在重启前的独立样本和重启后的同一配置中，G 填充，按两次 Esc 依次回画笔、提示保存。第三次 Esc 取消退出后整窗与提示前相同，Ctrl+Z 后画布内 [150, 560) × [130, 500) 与原图一致，测试工程均未改写。对照包 `a60ef340b/Canvas-Back-Checks.zip` 含 56 张窗口截图、操作记录、像素对照和校验清单。
- Linux 定向测试覆盖桌面 255 项和共享界面 26 组 169 项，含三种布局里的齿轮菜单与手势页。Wine64 定向运行 103 项，含退回画笔、按住不连退、取消退出与偏好恢复。以上测试全部通过。Android 完成 `:app:compileDebugKotlin`，未验证真机系统手势、原生 Windows、硬件渲染或平台输入法。

### 长按 Esc 的连续返回

沿用主分支 `PaintingPage.kt` 一次返回只处理当前步骤的顺序。提交 `58579473a` 将防连发逻辑从 `StudioKeyboard` 的工具回退分支移到桌面按键分发入口。主窗口和它的子窗口共用 Esc 按下状态，首次按下与松开正常传递，拦截中间的重复按下。焦点转到其他窗口或丢失时复位，窗口销毁时解除监听。其他按键仍由原有快捷键逻辑处理。

在 Linux Xvfb 和 Wine64 下用相同的 Windows x64 与 Linux x64 工作区配置，对照 `4d5c0a919` 和修改后的版本。专业工作区、950 × 620、简体中文、软件渲染、关闭动画。每组共两次按下和松开。旧版每组向窗口分发了 39 至 50 次 Esc 按下，新版每组均为两次，两版均观察到两次松开。

| 实窗操作 | 旧版 | 修改后 |
|---|---|---|
| 多边形点三个顶点，按住 Esc 约 2.35 秒，松开再短按 | 两端长按就切回画笔，短按又打开菜单 | 长按取消草稿，保留选区工具栏。短按切回画笔，整窗与初始画面相同 |
| 配置“弹出菜单”，在画笔下按住 Esc 约 1.89 秒，再短按 | 两端长按结束时菜单已收起 | 长按后菜单保持打开，短按才关闭 |
| 配置“返回”，用 G 填充并按 Esc 切回画笔，再按住 Esc 约 1.92 秒，点击取消并撤销 | Linux 本次长按后保存提示已关闭。点击预定的取消位置时在画布多画一笔，撤销一次仍有修改，实窗脚本末尾断言失败。Wine64 这次保留了提示 | 两端均保留提示，点击取消后整窗与提示前相同。撤销一次后作品恢复未修改，画布内 [150, 560) × [130, 500) 与初始画面相同 |

另用 AWT 主窗口、所属对话框与独立窗口切换真实焦点，向焦点管理器分发合成按键，复核按住状态、外部松开、切回和解除监听。Linux 与 Wine64 均通过。Linux 定向 357 项、Wine64 定向 37 项、Android 调试编译、架构和国际化检查通过。对照包 `58579473a/Held-Escape-Checks.zip` 含 52 张截图、脚本输入、按键日志、差异表及原版失败记录。尚需在原生 Windows、实体键盘、输入法组合文本和其他窗口管理器上验证。

### 油漆桶的轻点与容差拖动

`9c4d509d6` 对照主分支 Android 的 `CanvasTouchViewToolGesture`。油漆桶、魔棒和相似色选择共用 12 dp 的触发距离。轻点到抬起才提交，拖动达到阈值时从按下的位置和原容差开始预览，水平每 2.5 dp 调整一档。触摸未收到越过阈值的移动事件，直接在阈值外抬起时取消。Compose 桌面端对能悬停的鼠标会在位置不同的抬起事件前补发移动，按拖动处理。无移动事件的测试使用合成触摸输入，实体触屏待验。

用 Linux Xvfb 和 Wine64 下的 Windows x64 对照 `2d863ac68` 与修改后版本。专业工作区、简体中文、关闭动画、软件渲染、950 × 620，联调运行库加载本轮修改，默认 RevoUI 0.1.2 依赖编译。打开 131 × 131 的双色 ORA，按 G，所有图层、容差 8、空隙与扩张 0、羽化 8。从 (265, 328) 向右拖动。下表为画布内 [150, 560) × [130, 500) 相对选中工具时的变化像素数，两端计数相同。

| 操作 | 修改前 | 修改后 |
|---|---:|---:|
| 按下或移动 11 像素 | 90,280 | 0 |
| 移动 12 像素 | 92,673 | 92,673 |
| 拖至容差 100 | 151,700 | 151,700 |
| Esc 取消后松开 | 0 | 0 |
| 重新轻拖 11 像素抬起 | 90,280 | 90,280 |
| 撤销后重新拖至容差 100 抬起 | 151,700 | 151,700 |
| 两次填充各自撤销后 | 0 | 0 |

两次填充提交后的取样区域在两端和两个版本间逐像素相同，四份测试工程均未改写。拖动过程的取样包含提示条，两端在 12 像素和容差 100 时分别有 373 和 756 个像素不同，均位于顶部容差提示区域。

Linux 定向测试通过桌面 343 项和共享界面 180 项，Wine64 定向测试通过 92 项。Android 调试编译通过。对照包 `9c4d509d6/Fill-Tolerance-Checks.zip` 包含 44 张实窗截图、测试工程、按键与指针步骤、差异表和校验清单。尚需 Android 真机、原生 Windows 和 GPU 验证。

### 触摸抬手与手写笔接管

主分支 Android 的 `CanvasTouchViewToolGesture.handleToolUp` 在容差拖动结束时提交 `liveToleranceCurrent`。桌面此前会把抬手坐标当作一次新移动。`2d07767e1` 保留最后一次预览值，画笔仍使用收笔坐标。鼠标在抬起前由 Compose 补发的独立移动仍会更新容差。

用 `131288ed9` 的 `DesktopTouchWindowProbe --isolated-display` 对照 `c86cbe673` 和 `f775a3b49` 的界面代码。在 Linux Xvfb 与 Wine64 的 Windows x64 窗口中，用软件渲染和联调运行库分别测 1 倍及 2 倍缩放。触摸包从测试设备经桌面触摸通道进入 ComposeWindow，画布输入回调记录实际提交参数。中心按下后向右依次移动 11、12、37 dp，再直接于中心左侧 13 dp 抬手。

| 工具 | 起始容差 | 末次预览 | 修改前提交 | 修改后提交 |
|---|---:|---:|---:|---:|
| 油漆桶 | 16 | 26 | 6 | 26 |
| 魔棒 | 24 | 34 | 未执行 | 34 |
| 相似色选择 | 34 | 44 | 未执行 | 44 |

修改前四组均在油漆桶上断言失败，记录到三次移动回调。修改后全部通过，每种工具只收到两次移动。魔棒和相似色选择沿用同一容差设置。

`f775a3b49` 对照 Android 的手写笔优先分派。允许手指绘画时，笔尖落下可接管尚在等待长按的手指或取消手指发起的填充、选色预览。合成输入覆盖手指先松、笔先松、已预览和未预览，以及双指接触时先恢复容差再取消。桌面 AWT 将部分设备映射成鼠标，仍需设备验证独立笔触点、兼容鼠标消息和掌触顺序。

Linux 定向回归通过桌面 343 项及共享界面 206 项，Wine64 定向通过 105 项。Android 调试编译、架构和国际化检查通过。对照包 `131288ed9/Touch-Release-Checks.zip` 含八次窗口日志、回归结果和校验清单。未验证原生 Windows、Android 真机、实体触摸屏、数位笔或 GPU。

### 滤镜横滑折返与长按对比

`73b934a47` 对照主分支 `CanvasTouchViewTouchDispatch`。每次移动都检查距按下位置的距离。只有超过 8 dp 才会退出对比并调参，回到起点附近时保留参数和上一次生效的位置。Android 和桌面共用这项判定、300 毫秒长按等待时间，以及按预览宽度换算横移比例的公式。宽度最小按 200 像素计算。

使用 1440 × 960 三层 ORA 的色阶图层，在专业工作区重置输入黑场，按住 (280, 244) 再沿水平方向拖动。Linux Xvfb 与 Wine64 下的 Windows x64 均用 950 × 620 窗口、软件渲染、联调运行库和默认依赖构建的共享模块。对照 `08129fa24` 与本次改动。

- 长按后向右 8 像素，仍显示原图。到 x = 470 时两版都结束对比，输入黑场显示 51。
- 返回 x = 288、280、272。旧版依次显示 2、0、0，第一步就有 341,166 个预览像素不同。新版三步均保持 51，同平台整窗与 x = 470 时相同。
- 再移动到 x = 375，修改后显示 25。回到 x = 280，松手，再长按对比后松手，均恢复到 25 的画面。两版四次 Esc 取消后整窗均与各自打开图层设置前一致，工程副本逐字节未变。
- 两版各 13 对滤镜编辑帧的预览区 [80, 860) × [92, 535) 在 Linux 与 Wine64 间逐像素相同。跨平台整窗每帧仍有 4,965 至 5,228 个像素不同，位于上下控件区域，纵坐标为 18 至 53 或 546 至 595。

Linux 桌面定向 246 项、共享界面 94 项，Wine64 定向 81 项通过。新增折返、窄窗口斜向触摸和两倍密度边界测试。Android 调试编译、架构及国际化检查通过。对照包 `73b934a47/Filter-Return-Checks.zip` 含 64 张窗口截图、原工程、操作步骤、差异表、日志与校验清单。原生 Windows、Android 真机和硬件 GPU 待验。

### Windows 不能直接用作文件名的纹理与蒙版笔尖名称

`a1b3dd42f` 修复在 Windows 上安装跨平台笔刷素材时的写入失败。原先将素材显示名直接拼入路径。使用含中文、冒号、问号、星号、竖线、尖括号、引号、百分号和表情的标签，旧版 Windows JVM 在冒号处抛出 `InvalidPathException`。现在仅对含 Windows 保留字符的新名称使用波浪号分隔并转义，显示名与内容标识保持不变。旧版下划线分隔的文件仍按原名读取，已有文件不会改名。旧客户端不识别新编码的文件。测试包含同名冲突、最长 48 个字符的保留符号、旧名称字面百分号，以及不规范转义和非法分隔符。

- 通过笔刷包使用的 `DesktopBrushAssetStore.prepare(...).install(...)` 写入两份 PNG 笔尖“阶:1”“环?2”和一份纹理“纸|纹”，在 Wine64 的 Windows JVM 中读回名称和原始字节。两端窗口使用这份库的独立副本。普通版未加载完整 Krita 工厂笔刷，本次未通过完整预设包和文件选择器导入。
- Linux Xvfb 与 Wine64 均使用软件渲染、专业工作区 950 × 620、联调运行库和本次桌面类。打开四层 720 × 480 ORA，在工作台把圆环副笔尖换成阶梯，检查纹理，落笔、撤销、重做、保存，重启并重新打开工作台。
- 两端保存的四个图层 RGBA 逐像素相同。Red 层相对输入改变 6,396 像素，Green、Blue 和 Paper 不变。画布内 [90, 642) × [160, 508) 落笔后改变 4,181 像素，撤销后与落笔前相同。重做、保存、重开和最后退出工作台后与落笔后相同。重启前后的配置中纹理和蒙版均启用，内容标识不变。同平台笔尖及纹理设置区 [165, 507) × [80, 500) 重启前后逐像素一致。
- 跨平台整窗仍有差异。更换后的副笔尖页相差 42,631 像素，纹理页相差 30,904 像素，笔尖贴图库相差 67,202 像素。贴图库 x = 349 处，前两行卡片底色起点均为 y = 183、278。第三、四行在 Linux 为 372、466，Wine64 为 368、458。需继续核对标签字高和行距。

Linux 定向回归通过桌面 274 项和共享界面 121 项，Wine64 通过 55 项，另有一项安装样本检查。Android 调试编译、架构和国际化检查通过。对照包 `a1b3dd42f/Brush-Label-Checks.zip` 含 40 张截图、原始及保存后工程、素材、配置片段、测试日志和校验清单。未验证原生 Windows、实体数位笔及 GPU。

### 纹理和笔尖贴图库的标签高度

沿用上一节的素材库和运行配置，对照主分支 `BrushStudioTips` 的 56 dp 缩略图、10 sp 名称、6 dp 卡片内边距和 8 dp 行距。短英文名称在 Wine64 的绘画页里只占 10 像素，使后续行逐行上移。共享网格在名称处预留至少 14 sp，随字号缩放，较高的字形仍可撑开。

场景测试第一版直接使用 RevoUI 默认文字样式，未能复现。改用工作区实际的 `PaintingTheme` 后，旧版 Wine64 四行中英文标签的中心纵坐标为 68.5、161、251、343.5，中间两行只隔 90 像素。新版覆盖纹理与笔尖两种网格，在正常及 1.5 倍字号下验证行距和点选返回值。

`8b67ebc67` 的 Linux Xvfb 和 Wine64 窗口均为专业工作区、950 × 620、软件渲染。沿用联调运行库，用 Gradle 默认依赖编译本次共享界面。在 x = 349 测量前四行卡片底色起点。

| 贴图库 | Linux | Wine64 |
|---|---|---|
| 修改前笔尖 | 183、278、372、466 | 183、278、368、458 |
| 修改后笔尖 | 183、278、372、466 | 183、278、372、466 |
| 修改后纹理 | 183、278、372、466 | 183、278、372、466 |

Linux 笔尖贴图库修改前后整窗相同。跨平台整窗差异由 67,202 降至 27,684 像素。修改后笔尖、纹理网格内 [247, 704) × [182, 534) 仍分别有 3,871 和 5,016 个像素不同，字形和截断位置待原生 Windows、Android 真机复核。选择阶梯笔尖，打开纹理图库再取消，两端均回到各自打开前的纹理页。再绘制、撤销、重做、保存，两个版本及两个平台保存的四层 RGBA 全部相同。

Linux 桌面定向 274 项和共享界面 122 项、Wine64 场景 12 项以及 Android 调试编译通过。对照包 `8b67ebc67/Brush-Grid-Checks.zip` 含修改前后截图、操作步骤、工程、测试结果和校验清单。

### 正式版 RevoUI 的波纹中断与页面保留

`84832f089` 只调整桌面端 0.1.2 的兼容层。旧组件在取消过渡时关闭原生管线，旧绘制节点仍有机会访问着色器。切换动效、改变密度或在一次开关画布期间首次缩放窗口时，让旧节点随动画一起退出。画布和画廊通过 Compose 的 `movableContentOf` 保留各自的组合，初次测量不打断入场。正常开关仍由 `RevoWaveReveal` 绘制，联调版使用原有回调。

- Linux 离屏场景确认加载 Maven 0.1.2。快速切到关闭动效、波纹中途缩放、保留画廊再切换动效和重复缩放，各跑 60 轮，共 180 次通过。检查顶栏和工具轨恢复，保留的画廊仅挂载一次，画布在真正关闭后再次打开才重新挂载。
- 实窗使用 Linux Xvfb 和 Wine64 下的 Windows x64 JVM，软件渲染、简体中文、贴边布局、950 × 620。点第四张卡片打开作品，再关闭。第二轮在打开时缩至 890 × 610，返回时缩至 880 × 600，分别还原。第三轮再次正常打开和关闭。两端各自的三张画布稳定帧逐像素相同，三次返回均与本端初始画廊一致。Wine64 首次试跑在光效尚未结束、关闭按钮尚未显示时点击，未能返回。延长等待后走完三轮，原失败帧和日志一并保留。
- 平台间画布差 77 像素，位于左侧滑块的 S 和 O。画廊差 10,710 像素，集中在顶栏、卡片文字和底部导航区域，两排缩略图区域相同。稳定帧比较不能推断动效时序一致。
- 默认版桌面定向 222 项、共享界面 38 项、联调版桌面 17 项及 Wine64 正式版 17 项通过。Android 调试编译、架构和 i18n 检查通过。证据包 `84832f089/Wave-Interrupt-Checks.zip` 含步骤、窗口截图、日志、像素统计和测试报告。
- 本次未复现着色器崩溃。应用层调整未更改 0.1.2 内部的着色器及快照释放逻辑，不能排除先前的 `WaveStage.capture` 崩溃。原生 Windows、Android 真机与 GPU 仍待复核。

### 画廊数量徽标与底栏位置

对照主分支 `a7c96e794` 的 `GalleryHeader`、`GalleryCard` 和 `HomeBottomBar`。作品名与底栏文字的字号、字重已一致。在 950 × 620 的简体中文画廊中，Linux Xvfb 与 Wine64 下的 Windows JVM 两排缩略图区域逐像素相同，底部导航轨道横向范围均为 [314, 578)，新建按钮均为 [588, 636)。标题字形、卡片文字和底栏背景仍有差异。

- **复现**　两端使用正式版 RevoUI 0.1.2、软件渲染和同一组七件作品。取左上角数量徽标 x = 101 的填充区，修改前 Linux 纵向覆盖 [22, 40)，Wine64 仅 [24, 39)。旧版 Wine64 场景测试实测徽标为 22 × 15，低于预期高度。
- **修复**　`320eeefd1` 保留 11 sp 半粗数字、等宽数字特性和原有边距，为数字行预留至少 14 sp 高度并居中。两端均覆盖 [22, 40)。Linux 整窗与原版一致，Wine64 仅 [94, 116) × [22, 40) 内的 94 个像素变化。单个数字的宽度仍相差 1 像素。
- **交互**　进入多选并按 Esc，打开第四件作品再关闭。两端各自的初始画廊、退出多选和返回画廊截图相同。Linux 首轮在工具轨入场结束前取帧，延长等待重测后，两端画布稳定帧都与各自原版相同。
- **验证**　共享界面 50 项、桌面应用 17 项、Wine64 顶栏与切页 5 项通过，覆盖 7 和 1234、默认和 1.5 倍字号。Android 调试编译、架构和 i18n 检查通过。对照包 `320eeefd1/Gallery-Count-Checks.zip` 保留截图、步骤、测量和回归结果。原生 Windows、Android 真机的系统字体与缩放仍待核对。

### 启动时恢复异常退出草稿

对照主分支 `a7c96e794` 的 `MainActivity`、`CrashHandler.checkCrashRecovery`、`CrashRecoveryDialog`。Android 继续根据崩溃标记查找紧急文件、自动保存文件和历史快照。桌面没有相同的崩溃标记，依靠 ORA 恢复目录的会话锁区分仍在使用和已遗留的副本。

- `b827f45b6` 把警告图标、标题、说明、备份信息卡和两项操作提取到共享的 `CrashRecoveryContent`。保留 Android 弹窗容器、文件名、配色和操作。五套语言各 8 条资源迁到 `painting-res`，逐条对照主分支一致。
- `3ee02cf88` 在未指定启动文件时，取最近的非空遗留副本。大小和时间来自扫描时的文件版本，恢复前重新校验。使用中的会话不进入备选列表。桌面槽位未保存原作名，以“自动保存草稿”代替内部编号。点击“稍后在画廊查看”或按 Esc 仅关闭提示。副本仍在，下次启动可能再次提示。桌面保留画廊菜单的“最近自动保存历史”入口，暂未像 Android 一样用较新的草稿替换原作卡片。
- **实窗**　Linux Xvfb 与 Wine64 下的 Windows JVM，RevoUI 0.1.2、软件渲染、简体中文、950 × 620。用独立会话放入已发布但未加锁的 78,748 字节 ORA，模拟遗留副本。分别点“立即恢复”，或点“稍后在画廊查看”再从画廊菜单进入历史并恢复。四次窗口标题均为“已恢复 *”，各自画布整窗与直接打开相同作品的稳定帧逐像素相同，恢复副本字节未变。Linux 另验证 Esc 返回画廊。未触发实际进程崩溃。
- **差异**　在 x = 487 取弹窗背景实色范围，Linux 为 [144, 476)，Wine64 为 [139, 481)。x = 510 的确认按钮实色范围分别为 [412, 455) 和 [416, 460)。Android 保留原有卡片圆角，桌面使用 RevoUI 的 md 圆角。需复核原生 Windows、Android 真机的字体行高及启动行为。
- **验证**　桌面 31 项、共享界面 37 项、Wine64 14 项、Android 调试编译、架构和 i18n 检查通过。覆盖空文件、会话隔离、文件替换、稍后恢复、另存失败和成功后清理。对照包 `3ee02cf88/Startup-Recovery-Checks.zip` 收录步骤、画面、ORA 样本、测量和测试日志。

### 自动保存历史的卡片与预览

对照主分支 `a7c96e794` 的 `RecentAutoSavesDialog.SnapshotCard`。原桌面历史仅为当前会话显示小图，遗留副本只显示日期。同一秒生成的两份草稿无法分辨。

- `d3b43deff` 将缩略图、标题、时间、笔数、图层数、文件大小、紧急标签和操作区合并为共享 `AutoSaveSnapshotCard`。保留 Android 的预览来源、圆角和回调。五套语言各 6 条资源与主分支逐条核对，删除按钮使用本地化无障碍说明。
- `9cb3bd12c` 在桌面使用 600 dp 上限、历史图标、空列表和 RevoUI 滚动指示器。当前画布快照可另存副本，遗留副本可恢复或经确认后删除。后台读取清单与标准预览路径，避免加载图层像素。读取前后核对文件版本。两个预览图都损坏时保留可读的清单信息。列表与删除确认使用扫描时的时间。
- **实窗**　Linux Xvfb 与 Wine64 下的 Windows x64 JVM，正式版 RevoUI 0.1.2、软件渲染、简体中文、950 × 620。两个同为 2026-01-12 10:30:12 的两层 ORA 分别有 1 笔和 2 笔。第二张 64 × 64 缩略图多一处橙色笔迹。点击第二张的删除按钮并按 Esc，列表整窗恢复原样。再恢复第二份，窗口标题为“已恢复 *”。两份文件都与样本逐字节一致。另在空历史中按 Esc 返回画廊，直接打开第二份作品，画布与恢复版本逐像素相同。
- **差异**　沿 x = 543 取卡片实色区，Linux 为 [250, 354) 和 [364, 468)，Wine64 为 [250, 357) 和 [367, 474)。间距均为 10 像素，单卡高度相差 3 像素。桌面没有原作名映射。容量菜单的后续对照见下一节。未验证原生 Windows、Android 真机与 GPU。
- **回归**　桌面 88 项、共享界面 38 项、Wine64 22 项及 Android 调试编译通过。覆盖当前画布轮换、文件被替换、损坏预览、读取图层与笔数、取消删除和恢复，架构及 i18n 检查通过。对照包 `9cb3bd12c/Snapshot-History-Checks.zip` 包含步骤、原稿、截图、测量和测试报告。

### 自动保存历史的容量菜单

以主分支 `a7c96e794` 的 `RecentAutoSavesDialog` 和 `updateAutoSaveMaxSnapshots` 为基准。历史和常规设置共用 3、5、8、12、16、24 六档，上限默认为 8 份。

- `abfe39d22` 共享容量按钮、展开指示器、按压和选中效果。Android 保留形状和更新回调。五套语言的容量、数量、统计和复数共 25 项与主分支逐项核对。
- `898524560` 将菜单接入桌面历史。缩减上限与写入快照在同一引擎队列执行。按发布顺序淘汰旧版本，每次核对会话锁和文件版本，再刷新仍打开的历史。纯当前会话显示数量、上限和占用。含其他会话遗留副本时，仅显示总数量和占用，避免将遗留副本计入当前上限。
- **实窗**　Linux Xvfb 和 Wine64 下的 Windows x64 JVM，RevoUI 0.1.2、软件渲染、简体中文、950 × 620。跳过启动恢复，进入画廊历史，将 8 改为 3，正常关窗再启动。两端偏好均保留 3。切换前后仅数字处变化，Linux 为 52 像素，Wine64 为 9 像素。两端各自重启前后的历史整窗差异均为 0 像素。两份遗留 ORA 分别与原样本逐字节相同。
- **回归**　桌面 101 项、共享界面 43 项、Wine64 24 项通过。覆盖六档选择、5 份降为最新 3 份、文件被替换后停止清理、保留笔迹及关闭弹窗后不再打开。首次测试编译引用过期快照失败，重启空闲 Gradle 进程后，独立构建及常规增量复查均通过，包括 Android 调试编译。架构和 i18n 检查通过。对照包 `898524560/Snapshot-Capacity-Checks.zip` 含截图、步骤、样本、测量和测试报告。
- **待验**　后两节记录清空操作与恢复确认的实测结果。未覆盖原生 Windows、Android 真机和 GPU。

### 自动保存历史的清空确认

对照主分支 `a7c96e794` 的 `RecentAutoSavesDialog`。历史非空才展示清空按钮。点击后保留底下的历史列表，并用 RevoUI 的危险操作确认框提示不可撤销。

- `f2740afd3` 将 Android 宽窄布局的容量和清空按钮合为共享操作区。桌面和 Android 共用确认框及警示图标，保留 Android 原来的存储回调。核对五套语言共 15 条文案和已有取消文案。
- `294fc5f65` 只处理确认时列出的文件。获取遗留会话的锁，检查扫描版本、当前快照集合和正在恢复的原稿。弹窗中途产生新快照、文件被替换或会话被另一个窗口锁定时，取消本次清空并刷新历史。删除过程中如果遇到文件系统故障，已删除的部分无法回滚，重新扫描显示剩余项并报告错误。
- **画布保护**　当前画布清空历史后，保留未保存标志及像素，并取消对已删除版本的自动保存去重。下一次计时无需继续落笔即可写回快照。回归测试读取新 ORA 的 `mergedimage.png` 核对笔迹。另测过期弹窗、版本轮换、其他窗口、未展示的后续文件和正在恢复的原稿。
- **实窗**　Linux Xvfb 与 Wine64 下的 Windows x64 JVM，RevoUI 0.1.2、简体中文、950 × 620、软件渲染。各启动三次，只使用隔离目录的两份样本。第一次展开并收起容量菜单、按 Esc 取消清空，退出后两个 ORA 均与源样本逐字节相同。第二次先点取消，再点清空记录，保持历史窗口打开且隐藏清空按钮，核实两份文件和测试会话目录均已移除。第三次启动直达画廊，再次打开历史。收起菜单、两种取消及重启前后的空历史整窗差异均为 0 像素。
- **差异与验证**　确认按钮实色区左上角均为 (543, 346)，Linux 为 90 × 43，Wine64 为 90 × 44。桌面 114 项、共享界面 43 项、Wine64 28 项及 Android 调试编译、架构和国际化检查通过。对照包 `294fc5f65/Snapshot-Clear-Checks.zip` 含步骤、样本、截图、测量和报告。恢复确认的实测见下一节。未覆盖原生 Windows、Android 真机与 GPU。

### 恢复历史快照和创建独立副本

对照主分支 `a7c96e794` 的 `RecentAutoSavesDialog.RestoreConfirmDialog` 与 `restoreAutoSaveSnapshot`。点击当前作品或遗留草稿的“恢复此版本”后，三个按钮依次为覆盖载入画布、恢复为新副本、取消。

- `3d3da2a60` 共享恢复确认框。根据当前画布是否有未保存内容选择警告或作品名。低高度窗口允许滚动。核对五套语言的 25 条迁移文案，保留 Android 回调。
- `5fedef0a4` 分开校验活动快照、历史扫描结果和正在恢复的原稿。复制遗留草稿时持有会话锁，读前读后均核对文件版本。新副本仅写到恢复目录之外的空闲 ORA 路径。最终移动不指定替换，写入途中出现的同名文件保留。
- `f70424f27` 恢复当前作品的旧快照时回退笔迹和笔数，保留其他版本、原作品路径及写入冲突检查。下次自动保存将回退结果写为最新快照。测试覆盖再次保存后重开、切换画布、旧弹窗、历史轮换、另存有冲突和已恢复副本保护。
- **桌面差异**　Android 可以按项目路径直接写回，或在固定作品目录生成新文件。桌面恢复当前画布后标记为已修改，保留磁盘原件直至明确保存。遗留草稿没有原作映射，载入后必须另存。桌面画廊引用用户文件，创建副本时弹出文件选择器并建议本地化名称。画布无修改时打开副本，有修改时保留画布并询问是否打开副本。
- **实窗**　Linux Xvfb 与 Wine64 下的 Windows x64 JVM，RevoUI 0.1.2、简体中文、950 × 620、软件渲染。选第二份两笔草稿，分别按 Esc、点取消、取消文件选择器，三次返回均与历史整窗逐像素相同。文件选择器建议“自动保存草稿 副本.ora”，测试在隔离目录另选 `Restored copy.ora`，窗口标题显示副本文件名。再次启动选择覆盖载入，标题为“已恢复 *”。两个源文件未变，新副本与所选草稿逐字节一致。两种结果与同平台 `9cb3bd12c` 直接打开相同文件的画面差异均为 0 像素。主按钮实色区 Linux 为 (277, 284) 起 396 × 43，Wine64 为 (277, 283) 起 396 × 44。
- **验证边界**　桌面 169 项、共享界面 43 项、Android 调试编译、架构和国际化检查通过。Wine64 首轮创建目录符号链接返回成功却没有生成目录项，清理时失败。复跑时先确认链接能力，31 项通过，符号链接 1 项跳过，Linux 执行了该项。实窗使用遗留草稿，当前画布有未保存笔迹的分支由会话回归覆盖。未覆盖原生 Windows、Android 真机和 GPU。对照包 `f70424f27/Snapshot-Restore-Checks.zip` 含样本、副本、步骤、截图、测量和两轮报告。

### 主副笔尖贴图库的图片顺序与生成式形状

主分支 `a7c96e794` 的 `BrushStudioPage` 将同一份 `allTipItems` 传给主笔尖和蒙版笔尖。旧版共享界面却把生成式副笔尖插在第一格，后续图片依次错开。另一处问题是生成式缩略图总绘制圆形，即使选中后使用方形。

- `c23d5495b` 在“全部”中按主笔尖库排列图片。为保留切回生成式副笔尖的功能，额外入口放在图片之后，同时在“内置”页置顶。“自定义”仅显示导入素材。Android 和桌面都把当前副笔尖形状传给共享预览。原有中性棋盘底色保留。
- **实窗**　对照修改前 `6ce58164f`，使用 950 × 620 简体中文专业工作区，RevoUI 0.1.2，Linux Xvfb 和 Wine64 的 Windows x64 JVM，软件渲染。沿用此前导入的阶梯、圆环与纸纹素材。打开双重画笔，切入内置页选方形，重进图库查看自定义，回到全部后选择阶梯，再查看纹理并返回画布。
- **测量**　两端首格预览中心的 54 × 54 区域在“全部”和“自定义”间的差异从 1,721 像素降至 0。生成式方形在 24 × 24 区域内的纯色像素从 402 增至 576，与选中后的卡片一致。场景测试对照主副笔尖库的四个图片坐标，并核对圆形和方形的中心及四角。
- **落笔与重开**　四个输出工程的各层 RGBA 逐像素一致。只有第 4 份图层图像相对输入改变 6,396 像素。画布 [90, 640) × [160, 500) 内落笔改变 4,181 像素，撤销、重做和新版重新启动后分别与对应基准相差 0 像素。纸纹、阶梯和方形设置重启后保留。
- **验证边界**　旧版位置测试失败。像素测试初版误用纯白和文字坐标，改为读取主题色并从整张卡片定位。最终共享界面 31 项、桌面 38 项、Wine64 37 项、Android 调试编译、架构和国际化检查通过。旧版 Wine64 的 X 显示服务在窗口流程完成后报告连接关闭，脚本退出码为 0。未验证原生 Windows、Android 真机、GPU 和完整 Krita 后端。对照包 `c23d5495b/Brush-Order-Checks.zip` 含测试报告、样本、截图、工程与测量数据。

### 滤镜调整结束后的第一笔和文本图层提示

对照 Android 主分支 `a7c96e794` 的 PaintingPage、LayerPanel、FilterAdjustHUD 和 AllToolsPanel。桌面使用 RevoUI 0.1.2、中文深色界面、950 × 620 内容区、关闭动画和软件渲染。Linux 在 Xvfb 下运行，Windows x64 JVM 及 DLL 在 Wine64 下运行。

- `ac8c11486`。标准布局展开图层，Ctrl+U 后按 Esc，在蓝色区域点击再保存。旧版 Linux 恢复了图层弹板，第一下只关掉面板，合成图没有变化。修复后两端都落下一笔，合成图改变 1,890 个像素。另在悬浮布局固定图层，横滑把色相调到 +66°，应用后第一笔同样生效。两条路径各自保存重开，四张图层、合成图、缩略图在两端均逐像素相同。重开与落笔后的画布取样区 [90,843) × [135,489) 差 0 像素。16 对实窗截图整窗相差 77 至 7,437 个像素，包含控件文字和图层列表，未断言整窗相同。
- 共享场景覆盖三个布局、进入调整才关闭图层弹板、保留其他固定面板和专业停靠。重置和确认之间不渲染下一帧时，旧版会提交反相 25%，修复后提交默认 100%。曲线和反向渐变映射也按重置后的控制点提交。
- `c3919722e`。在带文本元数据的四层合成样稿上滚到全部工具底部，点击灰显的滤镜库。两端显示栅格化提示，提示消失前后菜单区域 [54,286) × [98,524) 相差 0 像素，原文件逐字节不变。另用场景测试核对加选颜料层后可以进入滤镜库。五种语言的提示由 Android 和 CMP 共用。
- Linux 桌面 35 项、共享界面 47 项和 Wine64 下 57 项定向测试通过。Android 编译、架构与国际化检查通过。早期入口测试未把末行移入可见区域，改为固定其他工具，再用实窗覆盖普通列表滚动。原生 Windows、Android 真机和 GPU 显示待复核。滤镜库顶部返回路径见下节。

### 滤镜库返回图层设置与专业布局临时面板

`13879d6c5` 依据 Android `a7c96e794` 的 LayerPanel、LayerFiltersPage 和 WorkspaceWindows。RevoUI 0.1.2，中文深色界面，关闭动画，950 × 620，软件渲染。Linux 在 Xvfb 下实测，Windows x64 JVM 和 DLL 在 Wine64 下复测。

- 标准布局从全部工具滚到底部进入滤镜库。旧版 Linux 点击左上返回后直接关闭。新版单一活动目标返回图层设置，再返回图层列表。另给模糊分类绑定 F7，依次退到分类总览和图层设置。两端各自比较，两个入口的总览、详情分别整窗相同，点击面板外和按 Esc 后的画面也一致。原工程逐字节不变。
- 专业工作区用 F7 进入分类，从临时面板返回图层设置，将红层不透明度改为 50%，返回列表、Esc 关闭、撤销、重做、保存和重开。两端各自重做后与撤销前整窗相同。四张原图层不变，红层不透明度为 128/255，合成图改变 55,706 个像素。两端 ORA 的全部图层、合成图和缩略图逐像素相同。两端专业布局的 11 对截图在 [93,631) × [155,519) 均相差 0 像素，整窗仍有 9,027 至 15,403 个像素不同。单端保存与重开截图的差异还包括鼠标位置和撤销按钮状态。
- 场景覆盖三种布局、锁定停靠、多目标返回列表、旧文档请求失效和正常重开面板。修复前两个场景失败。修复后 Linux 共享界面 105 项、桌面 13 项和 Wine64 界面 51 项通过。Android 编译、架构和国际化检查通过。原生 Windows 与 Android 设备仍待复核。
- 本轮只对活动层开放详情。下一节补齐活动组中仅有一个可用子层的返回路径。

### 活动组中唯一可用的滤镜目标

`0a500d9ab`、`86be95b7d` 对照 Android `a7c96e794` 的 LayerDetailPage、PaintViewModelLayers 和 ReverieCoreLayerOps。沿用上一节环境，专业布局。按稳定标识查找子层，详情清空整张颜料层，翻转使用未套蒙版的颜料边界。原快捷键和选区擦除保留独立语义。桌面仍限制隐藏、锁定透明度和受保护的目标，这些按钮的可用范围可能比 Android 窄。

- 将绿色和蓝色子层锁定，让红层成为 Colors 组内唯一可用的颜料层。用 F7 打开模糊分类、两次返回到子层详情、清空、返回列表、Esc、撤销、重做、保存和重开。两端都显示“已清空图层内容”，保持选中 Colors，红层的 55,706 个非透明像素全部清空，其他三张图层未变。两端输出的图层、合成图和缩略图逐像素相同。
- Linux Xvfb 与 Wine64 的 12 对截图在 [93,631) × [155,519) 内差异为 0，整窗差异为 9,979 至 15,618 像素。两端各自重做后与撤销前整窗相同，重开与保存时整窗相差 105 像素，采样区域相同。
- Linux 桌面 185 项、共享界面 84 项，Wine64 下 Windows x64 JVM 及 DLL 87 项通过。覆盖蒙版、羽化选区、透明像素残留颜色、撤销、重做、失效目标和复制。两端 JNI 导出、Android 编译、架构和国际化检查通过。
- **退出异常**　最终版首次 Wine64 实窗在保存完成、自动化脚本记录窗口操作成功后退出时发生 `EXCEPTION_ACCESS_VIOLATION`。Temurin 17.0.21.1 的 AWT-Windows 线程停在 WToolkit.eventLoop，未定位根因。同脚本重跑完成重开，异常前保存的六张 PNG 和重跑结果逐像素相同。原生 Windows、Android 真机及硬件渲染仍待验证。

### 左滑图层时区分清空和删除

`d35b6c231` 依据 Android `a7c96e794` 的 LayerUiExtensions、LayerRow 和 QuickLayerWindow。普通锁定底层仍计入图层数，只有背景标记允许忽略该层。仅剩一个颜料层时左滑显示清空，选中蒙版时仍走蒙版菜单。桌面保留隐藏、锁定和锁定透明度的保护。

- 在与上一节相同的专业布局下，为椭圆选区绑定 F4，在红色笔迹中框出椭圆，左滑红层、清空、撤销、重做、保存和重开。Linux 旧版只在椭圆内擦除，保存后红层仍有 44,784 个非透明像素。新版 Linux 和 Wine64 都从 55,706 降至 0，白色背景不变，清空提示出现，椭圆选区仍在。测试使用含合成预览、图层编号连续的 ORA，首次使用简化样本触发另存为，未用来判断保存结果。
- 两端各自撤销与建立选区后、重做与清空后在 [93,631) × [155,519) 内均一致。跨端 8 对截图在该区域相同，整窗仍相差 14,259 至 16,394 像素。两端保存的四张 PNG 逐像素相同。
- 新增断言修复前两项失败。修复后 Linux 桌面 31 项和共享界面 53 项、Wine64 下 Windows x64 55 项通过。Android 编译、架构及国际化检查通过。尚未验证原生 Windows、Android 真机和 GPU。

### 删除图层、清空图层和擦除选区的快捷键

`4fd7dfd39`、`c6bde4bb1` 对照 Android `a7c96e794` 的 ShortcutCatalog、PaintViewModelShortcutActions、PaintViewModelExtendedShortcuts 和 PaintViewModelLayers。专业布局，中文，950 × 620，关闭动效，RevoUI 0.1.2，Linux Xvfb 和 Wine64 下 Windows x64 软件渲染。这里更新了前面用 Delete 擦除选区的旧行为。

- **新安装**　Delete 和 Backspace 删除当前层，选中蒙版时仅移除该蒙版。清空图层和选区擦除默认未分配键。清空覆盖整个颜料层或将蒙版重置为白色，选区形状保留。全白蒙版重复清空不再占用撤销记录。选区擦除仅针对可编辑颜料层。
- **升级**　旧桌面使用 Delete 擦除选区或清空图层。升级后保留自定义键，没有显式设置删除键时不自动绑定删除，以免误删。两端读取只为椭圆选区配置 F4 的旧设置并重启，保留 F4，删除键保持解绑，按 Delete 和 Backspace 后各自整窗不变，工程逐字节不变。键位损坏的备份会跳过快捷键并继续恢复手写笔选项。旧版空白备份与 Android 默认方案在文件格式上无法区分，显式恢复空白方案会使用新默认键。
- **实窗**　打开红、绿、蓝和背景四层工程，在红层中间圈选椭圆。临时绑定 F5 擦除、F6 清空，分别撤销，再 Delete、撤销、Backspace、保存并重开。两端的选区擦除与整层清空在 [93,631) × [155,519) 相差 27,442 个像素。清空保留红层，删除移除红层并选中绿层。两种删除键各自得到完全相同的整窗截图。两端的 11 对截图在该区域逐像素一致，整窗相差 15,062 至 16,460 个像素。三个保留图层原样保存，合成图变化 55,706 个像素，两端输出的五张 PNG 相同。
- **回归**　Linux 桌面 155 项、共享界面 88 项，Wine64 下 109 项通过，覆盖长按、输入框、蒙版焦点、排队切层、选区变更和快捷键备份。蒙版删除测试首次在异步操作结束前断言，改为等待串行队列执行完毕后通过。Android 编译、架构及国际化检查通过。原生 Windows、Android 真机及 GPU 待复核。

### 删除中间层后的当前图层

`a6c097075` 对照 Android `a7c96e794` 的 ReverieCoreLayers.cpp。沿用上一节的专业工作区与四层工程。删除活动层优先选中下方保留层，无下层时回到首行。未删除活动层时保留原标识。

- 原版 Linux 点选绿色中间层并删除，保存的 ORA 选中上方 Red。新版 Linux 和 Wine64 选中下方 Blue。撤销回到 Green，重做和重开回到 Blue。两端各自删除后与重做后整窗一致。保存与重开整窗相差 105 像素。
- 两端保留的红层、蓝层及背景均与原图层像素相同，合成图变化 55,706 个像素。两端保存的五张 PNG 完全一致。7 对截图在 [93,631) × [155,519) 内无差异，整窗相差 14,652 至 15,080 个像素。
- Linux 271 项桌面和 88 项共享界面测试、Wine64 下 Windows x64 197 项通过，包含删除整个组、跳过已删除子层、删除底层、删除非活动行、撤销及重做。Android 编译、架构和国际化检查通过。未实测原生 Windows、Android 真机和 Krita 后端。

### 有选区时翻转图层和透明度蒙版

`8c2249337`、`a2e3a1f64` 对照 Android `a7c96e794` 的 PaintViewModelExtendedShortcuts.kt、PaintViewModelLayers.kt 和 ReverieCoreLayerOps.cpp。快捷键与图层详情都按目标设备的范围确定翻转轴，选区保持原位。视图镜像和变换草稿仍各自处理。白底蒙版的范围至少包含画布，反转为黑底后按非零覆盖范围取轴，依据为 [Krita 的 calculateExactBounds](https://github.com/KDE/krita/blob/d2dc289dd16cae5493cdde6935c157ad784726e7/libs/image/kis_paint_device.cc#L1435-L1464)。桌面栅格仅覆盖画布以内。

- Linux x64 和 Wine64 下 Windows x64 都用 RevoUI 0.1.2、软件渲染、950 × 620 中文专业布局、关闭动效。分别打开偏心颜料、白底蒙版及反转蒙版，画椭圆选区，依次水平翻转、撤销、垂直翻转、撤销、重做、保存和重开。
- 在旧 Linux 快捷键下，垂直翻转后的颜料与按墨迹范围计算的预期相差 36,481 个像素。第一版反转蒙版按整张画布翻转，相差 16,680 个像素。修复后三组保存的目标图都与预期相同，背景和蒙版宿主未改变。两端保存的全部 14 张 PNG 对应像素一致，含合成图和缩略图。
- 31 对截图在 [93,631) × [155,519) 内无差异，整窗相差 14,259 至 15,657 个像素。各端两次撤销后的取样区均回到原状，重做与垂直翻转后整窗一致。重开不恢复临时选区斜纹和蒙版编辑焦点，不能据此认定保存前后整窗相同。
- Linux 桌面 187 项和共享界面 130 项、Wine64 下 Windows x64 191 项通过。Android Kotlin 编译、架构与国际化检查通过。未实测原生 Windows、Android 真机、GPU 和 Krita 后端。

### 反转蒙版重开后再次翻转

`ca9854ddb` 沿用上述环境，反转蒙版后垂直翻转，保存 ORA 并退出，重开后选中蒙版，第二次垂直翻转，再撤销、重做和保存。第一轮没有保存默认底色时，Wine64 重开后的画布取样区未变，但第二次翻转后蒙版与反转时相差 16,680 个像素。

- 新版 Linux 和 Wine64 第二次翻转后，蒙版与反转时逐像素相同，整窗也分别回到反转时的画面。两次保存都保持宿主与背景不变。两端 12 对截图的画布取样区一致，整窗相差 14,259 至 14,809 个像素。两次保存的 10 张 PNG 两端逐像素一致。
- 仅黑底写出 ORA 可选属性 `reverie:mask-default-black`。旧工程无记录时沿用白底，不能推断过去的反转操作。旧版桌面读取未知属性时可能限制原路径覆盖保存。REVP 原有的蒙版限制保持不变。
- Linux 的文档模块 332 项、桌面 231 项、共享界面 130 项以及 Wine64 下 Windows x64 210 项通过，覆盖灰度蒙版范围、扩画布、锁定、撤销及损坏属性。Android Kotlin 编译、架构和国际化检查通过。原生 Windows、Android 真机、GPU 和 Krita 后端待验。

### 剪贴到下层、继承透明度与应用蒙版

`488a230fd` 对照 Android `a7c96e794` 的 ShortcutCatalog.kt、PaintViewModelExtendedShortcuts.kt 和 ReverieCoreLayers.cpp。三项操作默认无绑定，测试时依次设为 F5、F6 和 F7。沿用上述环境和白底蒙版工程，背景锁定且不透明。

- 旧 Linux 版按 F7 后仍保留蒙版，按 F5 也没写入剪贴属性。新版 Linux 与 Wine64 在蒙版焦点应用后都移除蒙版，把被遮住的 10,356 个像素变为透明。剪贴到下层后保存，重开再启用继承透明度。第一次 ORA 只有剪贴标记，第二次只有继承标记。两次保存都没有改变背景和合成图，两端的 8 张 PNG 对应像素一致。
- 两端应用蒙版后与重做后整窗相同，继承透明度也一样。选宿主按 F7 或选蒙版按 F5 时出现「当前目标不支持此操作」，提示消失后整窗恢复，测试工程字节未变。两组共 19 对截图在 [93,631) × [155,519) 内无差异，整窗相差 14,259 至 15,222 个像素。Linux 重开流程正常退出，隔离显示服务关闭时日志有 XIO 错误。
- Linux 桌面 219 项、共享界面 132 项和 Wine64 下 Windows x64 219 项通过，覆盖持键、锁组、失效目标、选区和输入焦点。Android 编译、架构与国际化检查通过。桌面保持详情页对禁用蒙版、宿主锁、Alpha 锁和文字宿主的应用限制，Android 快捷键未见完全相同的拦截。原生 Windows、Android 真机、GPU 和 Krita 后端仍待验。

### 图层不透明度快捷键

`408491b26` 对照 Android `a7c96e794` 的 PaintViewModelExtendedShortcuts.kt、ShortcutCatalog.kt 和 ReverieCoreLayers.cpp。默认不绑键，允许重复时使用 50 毫秒间隔。每步从工作线程的图层字节值增减 10 个百分点，截断小数，限制在 0 至 255。连续按下两次也逐步使用最新字节值。Android 若在首次引擎回填前再次按键，可能暂时按浮点值累加。

- 沿用前节环境和工程，F5 增加，F6 降低。旧 Linux 按两次降低键后保存值仍是 255。新版两端初值 255，增加键不改动图层，降低两次保存值 203，重开后增加一次为 228。两次保存均保持宿主原始像素、背景和蒙版灰度不变，合成图分别有 239,106 个像素与原图不同。两端的 10 张 PNG 对应像素相同。
- 各端两次重做与各自修改后整窗一致，撤销回到前一次的画布。16 对截图在 [93,631) × [155,519) 内一致，整窗相差 14,259 至 15,299 个像素。此版本选中蒙版时拒绝调整宿主，独立调节见下节。
- Linux 桌面 234 项、共享界面 134 项和 Wine64 下 Windows x64 237 项通过，包括自动重复开关、同轮排队、选区、上下限、滑杆争用和焦点变化。Android 编译、架构和国际化检查通过。

### 独立的蒙版不透明度

`693c37105`、`edf395017` 对照 Android `a7c96e794` 的 LayerDetailPanel.kt、ReverieCoreRender.cpp、ReverieCoreLayerOps.cpp。图层详情共用 PaintingLayerOpacity 和数字输入，选中蒙版时调整蒙版节点。宿主与蒙版的锁和数值分别生效。普通透明度蒙版按灰度选区合成，改变节点不透明度不会改写灰度，也不会额外乘入宿主透明度。此行为按 [Krita 蒙版合成](https://github.com/KDE/krita/blob/d2dc289dd16cae5493cdde6935c157ad784726e7/libs/image/kis_mask.cc#L334-L355) 和 [透明度蒙版实现](https://github.com/KDE/krita/blob/d2dc289dd16cae5493cdde6935c157ad784726e7/libs/image/kis_transparency_mask.cc#L36-L52) 推断，尚未在 Android 真机或 Krita 后端核对。

- 同一测试工程先把宿主从 255 降到 229，再选蒙版按两次降低。前一版 Wine64 没有产生蒙版记录，撤销会撤回宿主修改。新版 Linux 和 Wine64 都在第一次保存时得到宿主 229、蒙版 203。重开默认选宿主，重新进入蒙版详情显示 80%，把滑杆拖到 37% 后再保存，蒙版为 95，宿主仍为 229。两次重做均恢复对应操作后的整窗，撤销滑杆后与重开详情相差 105 个像素。
- 16 对截图在 [93,631) × [155,519) 内一致，整窗相差 14,259 至 16,827 个像素。两次保存的 10 张 PNG 两端逐像素一致。原始颜料、背景、蒙版灰度始终未改，合成图与只改变宿主时相同。ORA 扩展属性 `reverie:mask-opacity` 仅保存非默认值，缺省为 255。旧版本可能限制含新属性的工程原路径覆盖保存。
- Linux 文档 332 项、桌面 276 项、共享界面 207 项和 Wine64 下 Windows x64 252 项通过。包含数字键盘取消与确认、行内拖动、过期请求、锁定、清空、移除和异常工程。Android 编译、架构、国际化与两个 Android ABI 的符号检查通过。原生 Windows、GPU 和实体笔仍待验。

### 从油漆桶导入纹理后在画笔工作台使用

`c2a481273`、`fdfaf82f1` 对照 Android `a7c96e794` 的 PatternLibrary.kt、ResourceStore.kt 和 BrushStudioTips.kt。两个入口共用画笔库的内容去重与标签，已登记的图案受删除保护。旧版 fill-patterns 中通过校验的图案首次登记时保留原件，会额外占用一份 PNG 的空间。旧文件损坏时单独跳过登记。新增支持 1、4、8 位 BI_RGB 索引 BMP，范围限于画笔素材，不涵盖 RLE 或工程图层解码。

- Linux 旧版读取 31 × 23 灰阶 Weave.bmp 失败。新版在 Linux Xvfb 和 Wine64 下的 Windows x64 实窗均以原尺寸导入，在油漆桶使用后，直接在画笔工作台选择同一自定义纹理，以正片叠底、100% 缩放、50% 强度落笔。首次保存后移走原始 BMP，重开时保留纹理和参数，再次落笔、撤销、重做并保存。
- 相对原工程，图案填充改变目标层 239,122 像素，前后两笔分别改变 12,488 和 11,678 像素。背景和蒙版始终不变。两轮 ORA 中的图层、蒙版、合成图和缩略图共 10 对 PNG 在两端逐像素一致。画布取样区 [93,631) × [155,519) 在撤销、重做、保存重开时与对应状态差异均为零。纹理列表整窗差 14,638 像素，字形和英文名称截断位置有差别。
- Linux 桌面 108 项和 Wine64 91 项无失败或跳过，覆盖双向重复导入、旧库迁移、坏调色板、蒙版笔尖替换和重载。Android 编译通过，应用单测 3,008 项含 33 项跳过。架构、国际化和空白检查通过。隔离验证包 `fdfaf82f1/Shared-Tile-Checks.zip` 回读核对 109 项。未验证原生 Windows、Android 真机、GPU 或 Krita 后端。主分支填充图层详情的独立图案选择及其工程持久化仍需接入。

### 填充图层的独立图案和画布变换

`6767b0d38`、`74ce4680f` 对照 Android `a7c96e794` 的 LayerDetailPanel.kt、PaintViewModelPatternFill.kt、ReverieCorePatternFill.cpp 和 ReverieCoreLayerOps.cpp。通过图层详情的“选择填充图案”调用共享选择器，单独保留油漆桶设置。图案层仍可改回纯色、替换图案或栅格化。ORA 将原始图块和整幅图层分别保存在 `data/pattern1.png` 和 `data/layer1.png`（以序号 1 为例），额外校验二者像素一致，拒绝覆盖图块与投影冲突的文件。单边最多 2,048 像素，每份工程的图块合计最多 16,777,216 像素。桌面 REVP 继续拒绝无法保真的填充层。

- Linux Xvfb 及 Wine64 中 Windows x64 程序通过实窗从图层详情选择 31 × 23 调色板 BMP，按 100% 应用，撤销、重做并保存。移走源图与测试素材库后重开，完整 720 × 480 图层和合成图均与直接平铺相同。选择白色后再撤销、重做并保存，归档只剩纯色图层，图块条目已移除。两轮共 9 对 PNG 在两端逐像素相同。
- 键盘镜像只改变视图，重开后恢复原画面。长按设置面板水平翻转、撤销，再长按垂直翻转，保存后目标层改变 185,524 个像素，与逐行倒序结果完全相同。两端重开后的画布区域 [93,631) × [155,519) 与各自保存前一致，图层详情整窗仍差 20,407 像素。回归另测裁剪、画布偏移、旋转、扩展小于图块的画布、锁定或隐藏父组、过期请求与无效文件。
- Linux 文档 18 项、共享界面 41 项、桌面 277 项和 Wine64 下 213 项通过。Android 编译和应用单测通过，合计 3,008 项含 33 项跳过。架构、国际化、双 ABI 符号和空白检查通过。隔离验证包 `74ce4680f/Layer-Pattern-Checks.zip` 回读核对 129 项。未验原生 Windows、Android 真机、Krita 或 GPU，保留图块周期的缩放与变换仍需在 Android 生成器后端对照。

### 滤镜写回填充层与选区组合快捷键（d03b83206、7c7bab7ad）

主分支 `ReverieCoreLayers.cpp` 创建带填充标记的绘画层，`ReverieCoreLayerOps.cpp` 会向其写回滤镜结果。桌面旧版跳过填充层后仍移除滤镜。现在像素发生变化时保留全画幅结果与上次填充色，允许重新换色或选图案。ORA 区分纯色、重复图块与已有实际像素的填充层。此批 REVP 增加纯色与像素填充层，按 Android 的 `paintlayer`、`is_fill`、`fill_color` 和 `nodeType=2` 保存。独立的重复图块在本批仍须另存 ORA。

- Linux Xvfb 与 Wine64 下 Windows x64 实窗打开 31 × 23 图案平铺的 720 × 480 工程，栅格化反相调整层、撤销、重做、保存和重开。Wine64 旧版保存的图层及合成图各有 345,600 个像素未反相。修复后两端每个像素均符合 RGB 各通道用 255 减原值的结果，纸层未变。
- 在带蒙版的画稿上用自定义键切换替换、添加、减去、交集并拖出矩形。抽取三个 30 × 40 区域验证选区范围，先合并左右两块，再减去右块、截取左块的一部分，最后替换为右块。两次切换取样后选区不变。会话测试另查取样值和文档修改标记，共享界面测试覆盖参考图层、快捷键重复、文字输入与未结束的套索。
- 两组共 14 对截图的画布区域 [93,631) × [155,519) 均一致，整窗仍有 14,407 到 15,657 像素不同。Linux 文档 341 项、共享界面 55 项、桌面 301 项以及 Wine64 下 239 项通过。Android 编译和单测通过，3,008 项含 33 项跳过。架构、国际化、双 ABI 符号与空白检查通过。隔离验证包 `7c7bab7ad/Baked-Fills-Checks.zip` 回读核对 155 项。未验原生 Windows、Android 真机、Krita 与 GPU。

### REVP 图案生成器、图案库行距和取色浮板（0e867c147、c5a9f68bd、1514a9f54）

对照主分支 `a7c96e794` 的 ReverieCoreLayerIO.cpp、ReverieCorePatternFill.cpp、ReverieCoreLayers.cpp、PatternPickerDialog.kt 及 PaintingSelectionPanels.kt。REVP 现在可在扁平图层树保存带原始重复图块的填充层。使用 `generatorlayer`、`nodeType=2`、白色 `color_argb` 和 Base64 编码的 `pattern_png`，同时写入按画布尺寸平铺的备用层。重开和覆盖前检查图块尺寸、PNG 及备用层内容。当时静态 REVP 限制整个 `layers.xml` 不超过 2 MiB，后续已将图案与结构分开计量。暂不导入仅有纯色的旧式生成器，防止转成标记绘画层后丢掉生成器语义。

- 在 Linux Xvfb 和 Wine64 的 Windows x64 程序中，从图层详情导入 31 × 23 调色板 BMP，按 100% 应用，撤销、重做、保存 REVP 后重开，再替换为白色并重复撤销、重做及保存。两端嵌入的图块与 BMP 逐像素相同，720 × 480 全幅备份和预览图均符合平铺结果。换色后写回带 `is_fill` 的绘画层，删除图块属性。自动测试另覆盖小画布重开后扩大画布恢复图块、Android RGB 样例另存、合成与真实纸层索引、损坏及超限保护。
- 图案名称沿用 Android 前 24 个字符的显示限制，按字号保留最小行高。950 × 620 专业工作区中，Linux 前三行缩略图起点为 213、330、447，Wine64 由 213、325、437 调整为相同位置。网格 [286,670) × [210,470) 内差异由 42,179 降至 3,419 个像素，整窗由 64,723 降至 25,963 个像素。图案缩放和颜色弹窗整窗仍分别相差 33,890 和 48,248 个像素，缩放预览纵向相差 1 像素。
- 取色浮板复用共享过渡，按自身高度的一半滑动，退出使用 180 ms 淡出和下滑。按键切入和切出各连续采样 45 次，统计与两个静止画面均不同的截帧。旧版 Linux 各 0 次，新版 Linux 为 13、8 次，Wine64 为 13、11 次。关闭动效时两端均为 0 次。快速切换魔棒、取色、画笔后整窗与初始画笔画面一致。场景测试另验拖动后退出期间点击不会重新打开弹窗。未建立选区时擦除及复制按键显示相应提示。
- Linux 文档 346 项、共享界面 126 项、桌面 293 项通过。Wine64 共 208 项，207 项通过，1 项因不支持目录符号链接跳过，同一恢复副本防重定向用例在 Linux 通过。Android 编译和单测通过，3,008 项含 33 项跳过。架构、国际化及空白检查通过。隔离验证包 `1514a9f54/REVP-Pattern-Picker-Checks.zip` 回读核对 695 项。未验原生 Windows、Android 真机、Krita 或 GPU，不能由合成样例推断真机文件完全兼容。

### 图案超限后另存 ORA（707970d72）

静态 REVP 已支持填充图层，五种语言的格式提示不再将填充图层列为仅支持 ORA。若保存含图案的 REVP 时工程清单超限，提示另存为 OpenRaster。其他文件、画布和图层数量错误仍沿用原提示。

Linux Xvfb 和 Wine64 的 Windows x64 程序用 720 × 480 工程，从图层详情导入 800 × 800 的高噪点 BMP，按 100% 应用、撤销、重做并按 Ctrl+S。两端均出现简体中文超限提示。按 Esc 关闭后整窗回到应用图案时的画面，按 Ctrl+Shift+S 另存为 ORA。原 REVP 的 2,259 字节逐字节不变，未遗留临时文件。两端 ORA 中的图块与原图 640,000 个像素全部一致，图层和合成图均与可见区域一致。Linux 桌面 258 项、共享界面 12 项、Wine64 下 83 项通过。Android 编译、架构、国际化与空白检查通过。隔离验证包 `707970d72/REVP-Limit-Checks.zip` 回读核对 114 项。未验原生 Windows、Android 真机及 GPU。

### 在填充层直接落笔（2b9752d0f、bef6422bb）

主分支 `ReverieCoreLayers.cpp` 创建带填充标记的颜料层，`ReverieCoreLayerIO.cpp` 保存整层像素。桌面端的纯色层首次发生像素变化时保留标记和原色。抬笔后撤销一次即可恢复原层。取消、同色落笔、旧换色请求均不应覆盖已有笔迹。重复图案生成器仍保留独立图块。

- Linux Xvfb 和 Wine64 的 Windows x64 程序使用相同的 950 × 620 专业工作区。旧界面在 720 × 480 纯色 ORA 上拖动画笔，两端整窗均无变化。新界面分别在纯色 ORA 和带填充标记的 REVP 上落笔、撤销、重做、保存，重开后换位置再做一轮。两端四组首笔各改变 24,340 个图层像素，第二笔各改变 13,517 个。两轮撤销、重做和重开前后画布取样区差异均为零，整窗仍有最近颜色和工具状态变化。两次保存的图层分别跨平台、跨格式逐像素一致，与各自合成预览一致。自动化截图在补入排队换色保护前采集，之后另用会话测试覆盖该保护。
- Linux 文档 346 项、共享界面 161 项、桌面 347 项通过，Wine64 下 237 项通过。覆盖剪切、剪贴板、组内变换、像素滤镜、图层锁及图层详情。Android 编译与单测通过，3,008 项含 33 项跳过。架构、国际化、双 ABI 的 JNI 与原生库依赖、空白检查通过。隔离验证包 `bef6422bb/Painted-Fill-Edit-Checks.zip` 回读核对 180 项。未验原生 Windows、Android 真机、GPU 或 Krita。

### 填充层换图案后继续绘画（f00d298b2）

主分支 `ReverieCorePatternFill.cpp` 在带标记的颜料层上把图案铺到画布边界，只有旧生成器保留独立图块。`ReverieCoreGenerators.cpp` 读取图层原点的实际像素作为取色初值，`ReverieCoreLayerIO.cpp` 另存原填充色。桌面端按这条分支处理，图案替换后仍可画。前文图案超限的情况仍适用于旧生成器。向普通填充层应用超出画布的图案后，工程只存画布内的像素，扩大画布不会重建画布外的图案。

Linux Xvfb 与 Wine64 的 Windows x64 窗口分别用 720 × 480 的 ORA 和 REVP，从详情导入 31 × 23 图案，应用、撤销、重做，画笔叠画后再撤销、重做、保存。重开后确认取色器显示原点的黑色，直接确认覆盖成纯黑，再撤销、重做和保存。

- 四组首轮保存相对平铺图各有 24,343 个像素变化，保留原填充色 `#EA6635`。第二轮 345,600 个像素均为黑色。两轮图层分别与合成图、另一格式和另一平台逐像素一致。撤销、重做、保存重开前后的画布取样区差异为零，整窗的详情面板和最近颜色有变化。
- Linux 文档 346 项、共享界面 162 项、桌面 350 项通过，Wine64 下 245 项通过。原生成器用例从独立图块导入，检查扩边、裁切、超限和投影冲突。Android 编译与单测通过，3,008 项含 33 项跳过。架构、国际化、双 ABI 的 JNI 与原生库依赖、空白检查通过。隔离验证包 `f00d298b2/Tiled-Paint-Fill-Checks.zip` 回读核对 198 项。未验原生 Windows、Android 真机、GPU 或 Krita。

### 填充层锁透明与画布扩边（5ddcbdb9e、590f96e50）

主分支 `ReverieCoreLayers.cpp` 的新填充层只预填文档范围，作为颜料层接受锁透明。桌面端图层栏、详情、画布菜单及快捷图层已打通，ORA、REVP 读写复用锁透明属性。旧图案生成器仍禁用。覆盖整层的换色与图案替换保留锁状态，后续落笔按新图案的透明度保护。扩边及平移露出的区域保持透明，自动化验证纯色层保存前、两种格式重开后和撤销的像素范围。

- Linux Xvfb 和 Wine64 的 Windows x64 程序分别打开半透明纯色 ORA 和三种透明度交替的 REVP。点图层栏锁透明，跨区域落笔、撤销、重做并保存，重开后再次落笔、撤销和重做，最后解锁并画第三笔。首笔没有改变任何像素的透明度，重开后锁状态正确。ORA 首笔改变 35,905 个像素。REVP 使用 105 毫秒采样间隔时，两端收到相同的鼠标移动，首笔改变半透明区域 13,049 个像素、不透明区域 10,954 个，完全透明区域保持不变。解锁后有 20,321 个像素的透明度改变。两轮保存的 REVP 图层分别逐像素一致。
- 快速拖动时 AWT 合并的移动事件不同，笔迹路径有差异。加到 270 毫秒后，Linux 有一次在第二笔开始时取到白色，没有画出第二笔，Wine64 仍正常落笔。保留这两组结果。105 毫秒复测中 Wine64 在保存成功并发出关窗事件后，`AWT-Windows` 线程的 `WToolkit.eventLoop` 出现一次访问冲突，日志未给出所属原生模块。原样复跑完成两次关窗，崩溃前保存的图层与复跑结果和 Linux 均一致。根因未定。
- Linux 文档 347 项、共享界面 180 项、桌面 435 项通过，Wine64 下 291 项通过。Android 编译与单测通过，3,008 项含 33 项跳过。架构、国际化、双 ABI 的 JNI 与原生依赖、空白检查通过。隔离验证包 `590f96e50/Fill-Alpha-Lock-Checks.zip` 回读核对 273 项。未验原生 Windows、Android 真机、GPU 或 Krita。

### 区分新建画布与打开作品的蓄力时间（9928dc939）

Android 主分支 `a7c96e794` 的 `DistortionWaveHost.kt` 在新建时等待首帧和出场模糊，不强制等满画廊的蓄力时间。画廊蓄力光心固定在卡片中心，扫屏后才逐渐向触点偏移。本地联调 RevoUI `14306ac` 新增 `withoutMinimumGathering()`，只对新建入口启用，仍按真实帧时钟等待准备工作结束。组件公开 ABI 检查、215 项桌面测试和 68 项 Android 主机测试通过。

- 联调版在 240 × 180 固定时钟场景里统一卡片和按钮几何，按 16 毫秒推进。以内容挂载至放出工具栏计，居中新建比居中打开作品少等超过 100 毫秒。边缘点击且已经蓄力 800 毫秒的画廊比即刻打开少等超过 100 毫秒。Linux 和 Wine64 的 Windows x64 JVM 各通过联调版 20 项、Maven 0.1.2 版 19 项。旧联调接口的兼容分支本轮只做源码核查。
- 两端各用两个版本，在专业布局 950 × 620 正常动效下从 ORA 按 Ctrl+N，取消，再次进入并点击创建。四组取消均逐像素恢复原作品，第二次新建页与第一次也相同。每组松手后截取 18 帧。相对新建页有超过 5% 像素的任一色道差值大于 18 的首次采样，联调版 Linux 和 Wine64 分别在 325、539 毫秒，正式版在 1,011、1,483 毫秒。软件渲染、进程负载与截图耗时均有影响，不能把采样时间当作动画时长或归因到单一改动。同一平台的两个版本最终画布一致，跨平台相差 14,262 个像素。
- 默认依赖仍为 Maven 0.1.2。它不能接续等待时钟、按触点偏移扫屏或跳过新建的最短蓄力，仍使用已有兼容逻辑。组件改动仅在本地联调分支。本轮未验原生 Windows、Android 真机与 GPU。架构、国际化和空白检查通过。隔离包 `9928dc939/Creation-Wave-Checks.zip` 回读核对 196 项，含两版依赖摘要、调用签名、截图、脚本和测试结果。同目录的 `RevoUI-creation-wave.bundle` 基于 `e336c4f`，已通过 Git 校验。

### 填充层上的透明度蒙版（fe0ff337d、68a187103）

对照 Android 主分支 `a7c96e794` 中按 `is_fill` 标记的绘画层。纯色和已绘制填充层都能在图层菜单、详情页添加独立蒙版。选中蒙版后，画笔只修改蒙版，迟到的换色、换图案操作不会改写宿主。旋转、裁剪和缩放同步变换蒙版。应用蒙版后，只有实际改变纯色像素才展开宿主。独立重复图案生成器仍不支持蒙版。带蒙版的工程通过 ORA 保存，禁止写出静态 REVP。

- Linux Xvfb 和 Windows x64 JVM、DLL（Wine64）各操作两份 720 × 480 ORA。在 950 × 620 专业布局点击添加透明度蒙版，黑色折线落笔，撤销、重做，降低蒙版不透明度，保存后重新启动，选中并应用蒙版，再撤销、重做和保存。第一次保存的宿主像素与输入完全一致，蒙版不透明度为 229，宿主仍为 255。应用后，纯色样本和带既有笔迹的样本分别有 35,917 和 39,561 个宿主像素变化，透明度逐点匹配蒙版，两轮合成图完全一致。
- 两个平台每个样本各 14 张截图，固定画布区域 `[93,631) × [155,519)` 均无差异。整窗仍有 6,786 到 14,374 个像素不同。两轮 ORA 的宿主、背景、蒙版（首轮）、合成图与缩略图逐像素相同。
- Linux 文档 348、桌面 457、共享界面 198 项通过，Wine64 339 项通过。Android 主机 2,975 项通过、33 项跳过。架构、国际化、双 ABI JNI 和动态库符号检查通过。隔离证据 `68a187103/Fill-Mask-Checks.zip` 回读核对 192 项。未验原生 Windows、Android 真机、GPU 与 Krita。

### 导入 Android 静态 REVP 透明度蒙版与取消新建（971a3a5de、6b9e84a0e、9093c1c0a）

以 Android 主分支 `a7c96e794` 的 `ReverieCoreLayerIO.cpp`、`ReverieCoreDocument.cpp` 和 `ReverieCoreIO.cpp` 为依据。静态 v1 的普通绘画层与标记填充层可各含一个直属 `transparencymask`。先按含蒙版的物理顺序核对 XML、JSON、文字与参考层，后折回宿主。支持整幅 8 位不透明灰色 RGB、RGBA 与单通道灰阶，按 Android 加载器还原扩边底色。1 × 1 的透明或纯白表示全白，纯黑表示全黑。暂不处理单像素中灰常量、带半透明边缘或彩色内容、旧式同级蒙版、同一宿主多个蒙版、非零蒙版标签及矛盾索引。工程按副本打开，带蒙版时保存到 ORA。

- 用脚本按 Android 格式构造五行 720 × 480 工程，选中第三号物理行（填充层蒙版），上方还有一层隐藏图层。Linux Xvfb 与 Windows x64 JVM、DLL（Wine64）从真实窗口打开，落笔、撤销、重做，经保存选择器另存 ORA。两端源文件字节不变，四个宿主像素不变，蒙版改变 29,656 个像素，名称、229 不透明度、黑色扩边保留。两个 ORA 中 7 张 PNG 的像素均相同。五张截图整窗差异为 15,381 至 15,842 个像素，固定画布区域 `[93,631) × [155,519)` 无差异。
- 首次并发回归有一项取消新建后首帧仍显示新建页。旧测试单独 20 次未复现。让离屏场景跟按键共用事件线程并检查弹窗已关闭，保留原有第一帧与波纹断言。调整后单独 10 次和两平台定向回归通过。两个窗口分别重开自己的 ORA 副本，三次按 Ctrl+N 再按 Esc，释放后等待 90 毫秒开始采样及稳定后，画布区域都与原图一致。该采样不能证明实际首帧时刻，也未确认生产动画存在故障。
- Linux 文档 356 项、桌面 409 项通过，Wine64 365 项通过。Android 主机 2,975 项通过、33 项跳过。架构、国际化、双 ABI JNI 和动态库符号检查通过。隔离包 `9093c1c0a/REVP-Mask-Import-Checks.zip` 回读核对 151 项，含初次失败记录。样本未由 Android 真机生成，原生 Windows、Android 真机、GPU 与 Krita 仍未实测。

### 尺寸换算、画集反馈与图层选区（f38e14811、3da92815f、c3cc96ec9）

- 对照 Android 新建页和画集操作，复用五语资源。尺寸预览标明像素或印刷单位。画集覆盖新建、移入移出、重名重试、目标失效与弹窗过期。桌面独有的移动时新建画集只提示一次。
- 图层转选区按合并模式和结果提示，Ctrl+A 保持静默。对照 `PaintViewModelSelection.kt`，填充和可绘制填充层禁用擦除选区，工作线程也检查撤销栅格化后恢复的层类型。
- Linux 运行 desktop 308、studio-ui 238 项，Android 编译和单测 2,975 通过、33 跳过。Wine64 下 Windows JVM 定向 371 项通过。包含首次失败的断言记录，Ctrl+A 清除旧提示后无新消息。国际化、架构和原生符号检查通过。
- 双端真实窗口各 10 帧，图层转选区、添加、擦除与空结果的提示均出现，Ctrl+A 无提示。相同帧的画布区域 [93,631)×[155,519) 像素一致，全窗仍有文字等差异。未改写源 ORA。证据 `c3cc96ec9/Layer-Selection-Checks.zip` 共 78 项已核对 SHA-256。画集和尺寸用 Compose 场景测试，未做 Android 真机或原生 Windows 对照。

### 大图滤镜图层预览的单像素线（bddd77a1d）

- 2048×896 ORA 上交替放置单像素红蓝线，选中反相滤镜，滚轮放大后由图层详情进入编辑。在 [78,630)×[220,460) 的第 300 屏幕行，原画布有 23 个纯青和 23 个纯黄像素，旧预览为 0 和 4，颜色增至 17 种。大画布改用分块后预览为 21 和 24，颜色保持 3 种。编辑时侧栏收起，视区缩放不同，不能用屏幕列直接对应源像素。
- 按住对比取样区逐像素反色，松手与原预览相同。应用后和预览颜色集合相同，撤销与进入编辑前的取样区一致。原生测试另验半透明蒙版、跨块模糊预览与应用逐字节一致、取色和历史不受污染。仅覆盖滤镜图层编辑，不改变小图与缩略图 API。
- 950×620 窗口内点击 (503,37)，Linux 显示 71%，Wine64 显示 69%。Linux 改点 (502,37) 同为 69% 后，9 对取样区均零差异，全窗口仍差 6,187–22,026 像素。首次 Linux 探查停在滤镜面板时窗口关闭被拦截，超时退出，正式流程应用和撤销后能关闭。
- Linux desktop 370、studio-ui 132 和 Wine64 定向 396 项通过，架构、国际化与 Android 双 ABI 检查通过。证据 `bddd77a1d/Filter-Tiles-Checks.zip` 共 138 项已核对 SHA-256。未覆盖原生 Windows、GPU、Android 真机与 Krita 后端。

### 前景色填充、滤镜关窗与主页拖放（644f792c7 至 015e869b6）

- `layer_fill_fg` 沿用主分支无默认绑定。触发时固定颜色与画笔不透明度，按选区覆盖当前平面，与填桶及更换生成器颜色独立。软选区、透明锁、隐藏目标、锁定蒙版、队列中撤选和切换目标均有回归。用 F6 转选区、F7 填充不连通的矩形与圆，双端保存的 720×480 ORA 各有 125,111 个像素转黑，透明度和底纸不变，撤销、重做与重开符合预期。
- 复查 bddd77a1d 的关窗拦截。滤镜中第一次关闭退出预览，第二次走文档关闭流程。双端修改反相强度后关闭，返回画布取样区与进入编辑前没有差异，未提交预览。普通像素滤镜和滤镜图层均覆盖渲染期间关闭。
- Android 和 CMP 共用 RevoUI 拖放遮罩与分组内容。用另一个 Swing 窗口和 Robot 拖入本地文件，复现旧接收器被 Compose 内层拦截。改挂实际面板后，双端移出取消、释放 ORA 加入画廊、KPP 弹出分组、分组中再次拖入作品被拒绝。相同位置 (80,20) 拖入时边框 RGB 173/198/255，移出恢复 17/19/23。文件选择与弹窗回调分别校验目标有效性。画布仅接受单文档，主页多件走批量校验。
- Linux 前景色批 desktop 443、studio-ui 287，后续拖放及笔尖批 41、6 均通过。Android 编译及单测 2,975 通过、33 跳过。Wine64 中文环境首轮 425 项中有 1 项将同名分组当成按钮，改为定位弹窗下方确认后复跑 445 项通过。初次 Linux 并行编译遇到旧的拖放接口引用，修复后通过。架构、国际化和双 ABI 检查通过。
- `015e869b6/Foreground-Drop-Checks.zip` 共 232 项 SHA-256 已核对。默认构建无 Krita 预设库，实测确认时显示缺库提示，未声称 KPP 导入成功。仍需含 Krita 构建、原生 Windows、系统文件管理器跨进程和 Android 真机验证。全窗文字、背景及字号仍有差异。

### 静态 SVG 蒙版笔尖和像素滤镜预览（f7be64d7a、7f8ba4f59）

- 主分支 BrushStudioPage 和 PaintViewModelBrushIO 接受 SVG 原文件。桌面笔尖库仅接收受限静态灰度 SVG，在白底绘制几何与路径后按现有 PNG 流程保存并校验散列。限 128 KiB、长边 2048、256 个元素与 512 段路径。支持 M/L/H/V/Q/C/Z、相对坐标和不透明度，不支持彩色、变换、描边、外部引用、脚本、CSS 或动态内容。纹理与独立印章的格式未改。
- 双端工作台导入三角笔尖，尝试导入不支持的蓝色圆形，失败前后选中界面全窗零差异。替换为长条笔尖、绘制、撤销、重做、保存与重启，两份 PNG 散列、重启后选中标识相同，取样区落笔到撤销变化 4,593 像素，重做恢复。两端 ORA 的两张图层图、合成图和缩略图跨端及重开后逐像素相同。面板字形与位置仍有差异。证据 `f7be64d7a/SVG-Tips-Checks.zip` 共 84 项，Linux 专项 28 项与后续双端套件含 6 个 SVG 用例。
- F6 直接反相、快捷键编辑已有调整层、普通多层滤镜现共用临时全尺寸分块。按住对比时，普通层显示原投影，滤镜图层只隐藏当前效果。用 2048×896 单像素线实测 F6，旧预览纯青 0、纯黄 4，修复后为 21、24，松手无残影。两端均设为 69% 后 8 对画布区域相同，整窗差异 6,187–13,791 像素。仍有前述滑杆位置差异。另测多选、曲线、软选区、蒙版、克隆、跨块模糊、当前帧与洋葱皮。证据 `7f8ba4f59/Pixel-Filter-Tiles-Checks.zip` 共 108 项。
- 以上归档均回读校验 SHA-256。Linux desktop 375、studio-ui 151 通过。Wine64 先后 445 和 447 项通过。Android 编译、2,975 项单测通过、33 跳过，架构、国际化及两个 ABI 符号核对通过。未验证原生 Windows、Android 真机、GPU 或 Krita 后端。

### 首次选择专业工作区与关闭自动保存（d055e14a0）

- 对照主分支 `WorkspaceSetupDialog.kt` 和 `GeneralSettingsSubPage.kt`。仅在新手引导待完成且选择专业工作区时说明会先用基础布局。关闭自动保存同步收起最近快照和说明，搜索隐藏项时定位到开关所在分组。已有恢复副本和其他恢复入口保留。
- Linux 与 Wine64 各在 950×620 窗口依次选择贴边、自由悬浮、专业工作区并完成设置，复核引导已完成和未完成两种偏好。底部说明区域仅在未完成的专业布局改变（两端分别 2136、2139 像素），最终首选项均为 STUDIO。实际关闭开关滚至底部、再打开并滚至历史入口。开启后的设置主体与改动前同平台差异均为 0 像素。旧版首次 Wine64 启动在 Skia 段落布局时发生 ntdll 访问冲突，同配置重跑通过，原因未定。
- Linux 桌面 312 项、共享界面 105 项通过，Android 编译及宿主测试 2975 项通过、33 项跳过。Windows JVM 与 DLL 在 Wine64 下 305 项通过、1 项因目录符号链接不可用跳过。截图、窗口日志、崩溃摘录和测试记录存于本机 `/workspace/scratch/kmp7319/d055e14a0/Studio-Setup-Checks.zip`，152 项 SHA-256 已复核。未在 Android 真机或原生 Windows 比对。

### 带透明度蒙版的静态 REVP 另存与覆盖（e60691ada）

- 在 9093c1c0a 的 Android 导入基础上，按主分支 `ReverieCoreIO.cpp` 的 A8 还原方式校验普通绘画、纯色和已绘制填充层的直接子蒙版。宿主、滤镜、图案与蒙版共用物理层序，XML 保留父子关系。只接受能恢复相同画布外默认值的不透明灰阶，单像素只允许黑白。无法表达的情况拒绝写入、提示另存 ORA，目标未创建或既有字节保持不变。Android 原档继续只读。桌面自产且通过清单及 PNG 校验的工程允许原位保存。
- 两端用 950×620 专业窗口打开合成的 Android 格式 REVP，画一笔、撤销重做、在保存对话框选择 REVP、重开副本、再画一笔、Ctrl+S。首轮脚本仍假定当前 ORA 过滤器接受 REVP，改为显式选择对应过滤器后重跑。原档 SHA-256 未变。隐藏的原纸层保留，另存增加兼容纸层，蒙版物理号从 3 变为 4，第二次保存仍为 4。逐层解码后仅蒙版两次分别改变 29,656、24,125 个像素。撤销、重做、保存与重开各自对照的画布区域差异均为 0。空名称在桌面保留，Android 读取时可能显示默认名称。
- Linux 文档 358、桌面 448、共享界面 89 项通过。Android 编译与宿主单测 2975 项通过、33 项跳过。窗口实测使用补充 modifiedTime 类型检查前的共享包，随后用更新包复跑文档及 Wine64 验证，Wine64 共 418 项通过、1 项目录符号链接跳过。架构、国际化、JNI 和原生符号对账通过。本机 `/workspace/scratch/kmp7319/e60691ada/REVP-Mask-Save-Checks.zip` 共 138 项校验通过。仍需在原生 Windows 与 Android 真机交叉重开。

### 选区合并、锁定透明度、笔尖方向及短横窗设置（4e7006747、d43abe04e、21946b11a）

- 参照主分支 `CanvasTouchViewToolGesture.kt`、`ReverieCoreSelectionTools.cpp` 和 `ReverieCoreLayers.cpp`。Linux、Wine64 在 950×620 专业画布分别画两个不相交的矩形，第二次按住鼠标期间触发相加。旧界面松手后只保留第二块，新版两块在预览与提交均高亮，中间仍有条纹。椭圆同样实测。透明度锁定时剪切仍禁用，复制仅将选区放入新层并进入变换，Esc 后撤销恢复原层、透明锁和两条选区边界。早期脚本的 F11 与全屏冲突，改为 F3、F4。Linux 旧版界面对照使用更新后的原生库，旧界面的命令拦截在进入引擎之前发生。
- `StylusCursorRotation` 在共享层复用。圆环刻度、大小十字、空心点与辅助对称指示按主分支 `CanvasTouchViewRender.kt` 绘制。两端默认组合光标区域相对旧版各变更 535 像素。未取得硬件侧旋值，未验证真实数位笔和 GPU。通用及布局页头与目录复用主分支摘要。在 950×540 短横窗，切换到悬浮时都有确认，Esc 保留 STUDIO，继续后写入 FLOATING。相同滚轮步数下两端需点击不同纵坐标。
- 首轮测试常量需指定 Int，且 1 倍密度刻度的末端采样在抗锯齿边缘，修正后 Linux 桌面 405、共享界面 256 项和 Wine64 461 项通过。Android 编译与宿主单测 2975 项通过、33 项跳过。本机 `/workspace/scratch/kmp7319/21946b11a/Selection-Cursor-Checks.zip` 归档 199 项校验通过。

### 真实笔尖轮廓与七种光标设置（4daf385e9）

- 对照主分支 `ReverieCoreBrush.cpp:2420`、`PreviewBudget.h` 和 `CanvasTouchViewRender.kt:940`。共享代码按原始印章覆盖图提取独立外沿和孔洞，使用最长边归一化，延迟计算并缓存。超过边长、面积、多边形或顶点预算，以及无法获得轮廓时回退单黑环。桌面书法笔按本地笔尖公式显示斜椭圆，自动笔尖按形状和长宽比显示。KPP 无可用轮廓时仍走圆环，未验证 Krita 发行包。偏好、备份和手写笔设置七种样式均有回归。
- 用桌面 PNG 导入和笔尖库写入接口准备 64×48 带孔与中心岛的笔尖，使用 132 像素直径在两端 950×620 专业窗口实际悬停、落笔、撤销、重做、保存、重开。轮廓横穿中心为六段边界，落笔为三段覆盖，画布对照区域在撤销、重做、保存和重开差异均为零。两端 ORA 的图层、合成与缩略图解码像素一致。光标包围框为 104×74，墨迹 98×70。与主分支一致，轮廓按非空区域缩放，桌面落印按整张含留白蒙版缩放，边缘有偏差。
- Linux 文档 363、桌面 424、共享界面 232 项通过。Android 编译和宿主测试 2975 项通过、33 项跳过。Wine64 下 326 项通过，架构、国际化和双 ABI 符号检查通过。本机 `/workspace/scratch/kmp7319/4daf385e9/Brush-Outline-Checks.zip` 199 项校验通过。仍需原生 Windows、Android 和数位笔复核。

### 画廊打开时的聚光交接（62c49f045）

- 以主分支画廊卡片为入口，同一卡片重试重新计时。聚光和慢加载提示共用首次绘制时间，提示在 600 ms 出现，不随动画速度伸缩。失败立即撤去聚光和提示，成功交接给画布。固定时钟覆盖 599 / 600 ms、重试、捕获和动画速度变化。
- 默认 RevoUI 0.1.2 下 Linux 通过桌面 316 项、共享界面 186 项，Wine64 通过 202 项。另用本地 RevoUI 14306ac 联调，两端各通过 19 项。950 × 620 窗口分别点作品中心和边缘，返回后与原画廊逐像素一致，同一平台两版最终画布差异为 0。中间帧不同，默认版仍用淡出衔接，按点击位置续播蓄力需联调接口。
- 本机记录 `/workspace/scratch/kmp7319/62c49f045/Wave-Handoff-Checks.zip`，186 项 SHA-256 校验通过。覆盖 Linux Xvfb 与 Wine64 软件渲染。

### 静态 GIF 蒙版笔尖和图案（a329c03fb）

- 自定义纹理及蒙版笔尖入口接收静态 GIF，包含透明色、局部调色板、偏移与交错帧。动态或损坏输入报错，保留原资源。未扩展到文档打开及独立印章导入。
- Linux 桌面 291 项、Wine64 178 项通过。两端在双重笔刷中先选 Angle，再尝试动画，提示消失后的选择器与导入动画前像素差为 0。换 Block 后落笔，撤销改变画布抽样区 5,683 像素，重做及重开后画布差为 0，重开仍选中同一笔尖。
- 用填充图层设置导入 48 × 48 的 Weave，应用后抽样区改变 194,218 像素，撤销还原。重做后在图层落笔并撤销、重做、保存。两组 ORA 的图层、合成图和缩略图在两端解码后逐像素一致。记录 `/workspace/scratch/kmp7319/a329c03fb/GIF-Assets-Checks.zip`，129 项校验通过，包内共享界面 XML 沿用上一轮。

### 新建单位、主页圆角和滤镜目标（cb005ad2c、c242727eb、db5b50777）

- 对照主分支 CreatePage.applyPreset。在 950 × 620 窗口选毫米再选 4K UHD，保留 150 DPI 和 3840 × 2160，显示 650.2 × 365.8。低内存提示会令单位按钮下移，按实际位置切到厘米选 QHD，显示 65.02 × 36.58，再用英寸选 FHD，显示 26.67 × 15。回像素、取消新建，两端各自与旧版原画布全窗差为 0。底层保留未舍入的尺寸，避免累积误差。
- 主页、画廊、新建页改用 RevoUI 连续圆角，保留胶囊与圆形控件。场景测试以半倍和 1.5 倍半径检查纸张预览和主页卡片。对照旧版，Linux 和 Wine64 的画廊分别变化 2,172 和 2,176 像素，新建表单均变化 5,005 像素。打开同一作品后两端各自与旧版画布的整窗差为 0。
- 选中含锁定图案层和唯一可调滤镜的组，用快捷键从反相切到去色。灰度输入不能区分比较开关，另用图案与图层像素一致的三色工程重测。按住比较时两端抽样区均改变 195,832 像素，松开恢复。应用、撤销、重做、再撤销后重复滤镜与重开，组仍选中，锁定与图案数据不变。独立隐藏滤镜参数同样写入，保持隐藏且画布抽样区不变。四组 ORA 内所有 PNG 跨平台解码像素一致。
- Linux 桌面 327 项、共享界面 177 项、Wine64 235 项通过，Android 编译通过、单测通过 2,975 项、跳过 33 项。两端原生库重编，架构、国际化、JNI 及动态库依赖检查通过。记录 `/workspace/scratch/kmp7319/db5b50777/Create-Filter-Checks.zip`，728 项校验通过。Wine64 使用 Windows x64 JVM 与 DLL，仍需原生 Windows 和 Android 真机对照。

### 工作台、模板、画廊与锁定层复制（47c7bc74a 至 c7c51f4a5）

- 主分支 BrushStudioPage 中的两处复制入口直接选中副本。桌面复用复制逻辑，名字冲突时编号，保留可用参数页、素材、原作者和分组。笔刷库仍可单独命名。Linux、Wine64 的带预设场景测试覆盖两个入口、连续复制和修改副本后的素材隔离。无 Krita 库的普通版不显示这些预设操作。
- 两端用不匹配的搜索词过滤模板，依次取消、选择截断 PNG、选择完整的 Proof.png。取消不新增条目，失败提示检查格式，成功提示 Proof，搜索词仍在。清除搜索后可见模板。另存 Flow 模板后，成功提示消失时与操作前全窗相同，原工程字节不变。
- 右键 Sketch5 改名，输入 a/b 和未收录但已存在的 used 均即时标红。draft 校验通过后另放入同名文件，点击确认仍提示重名，再改为 note 成功。原目录下冲突文件内容不变，新文件扩展名和画廊索引正确。按卡片和菜单两种路径进入画集，场景测试确认保留搜索，返回先清搜索再退画集。
- 可见、锁定的普通绘画层选取两块矩形，剪切无效，复制到新层后取消变换、撤销、重做、取消选择、保存重开。两端新增层各含 53,400 个非透明像素，与源层对应像素全相等，源层仍锁定且像素变化为 0，重开画布取样区差为 0。锁定祖先、背景、文字与选中蒙版不走此例外。
- Linux 桌面 415 项、共享界面 203 项，Wine64 337 项，Android 应用 2,975 项通过、33 项跳过。Wine64 首次启动画廊测试时，Temurin 17.0.21.1 的 C1 CompilerThread0 在编译 java.awt.AWTEvent 构造函数时发生访问冲突，位置为 jvm.dll+0x25fa83。相同配置单独重跑通过，原因待查。记录 `/workspace/scratch/kmp7319/c7c51f4a5/Library-Selection-Checks.zip`，615 项校验通过。

### 手写笔设置、压感试笔与全量回归（0d41d5258、cae0de4d3）

- 按主分支 StylusSettingsSubPage.kt 第 261–370 行、SettingsSearchIndex.kt 第 85–104 行移除手写笔页和搜索结果中多出的取色项。放大镜样式与取色偏移仍在画布颜色设置，对应 StudioGearView.kt 第 81–93 行。按 StylusPressureCurveEditor.kt 第 399–417 行，曲线编辑器说明为 11 sp、行高 15 sp，间隔 14 dp 接完成按钮。试笔读取外页的模拟压感设置。
- 950 × 620 窗口从主页进入手写笔页，滚到底部，进入曲线编辑器试笔，按 Esc 返回。Linux Xvfb、Wine64 改动前后主页和手写笔页首屏均无像素差异。底部分别变化 12,380、10,977 个像素，试笔前后分别变化 8,999、9,413 个像素。返回与进入编辑器前全窗差均为 0，speed_pressure=true 保持，原工程字节不变。该操作用鼠标模拟，未验证数位笔驱动。
- 首轮 Linux 桌面测试遇到磁盘空间不足，41 项受影响。将测试临时目录移到内存盘。共享界面猫语复数文案测试漏传第三个参数，补了快照数、容量和占用大小的断言。重跑时重新编译 Kotlin 测试代码以处理增量编译错误。仓库构建配置未改动。
- 使用默认版 RevoUI。Linux 桌面 1,243 项、共享界面 1,029 项、工作区 53 项、文档 363 项通过。Android 共享宿主 660 项、应用 2,975 项通过，应用另跳过 33 项。两种 Android ABI 的 JNI 和原生依赖符号检查通过。Wine64 在 c7c51f4a5 上运行桌面 1,243 项，1,238 项通过，5 项因符号链接条件跳过。此后另跑共享界面相关测试 48 项全部通过。
- 本机离线对照页 `/workspace/scratch/kmp7319/ReveriePaint-Desktop-Review.html` 包含 14 个场景、两个运行环境共 28 组实窗对照，已检查滑动分隔线、差异图和窄屏操作。对照来自桌面各次运行，Android 侧依据主分支代码，仍需同尺寸真机画面。`/workspace/scratch/kmp7319/cae0de4d3/Desktop-Regression.zip` 内 1,026 项 SHA-256 校验通过，initial 目录保留首轮失败记录。

### 静态图片导入、橡皮素材与滤镜输入（ae3c1d210、d319da7a5、420570714）

- 作品、图层、画廊和模板支持单帧 VP8、VP8L、VP8X。笔刷与作品共用 WebpReader 的容器校验和方向解析。仅查画廊尺寸时跳过压缩像素。需要解码时用同一份输入字节完成校验和解码，拒绝动画、帧尺寸冲突、额外帧和截断文件。参考图、壁纸、取色板和笔刷图标复用静态图片读取入口。TIFF 仍限桌面写入器的单页格式。
- 950 × 620 窗口打开 720 × 480 的 ORA，经文件选择器导入有损 WebP 图层，原图 260 × 180，独立透明通道，EXIF 方向 6。预览及导入结果为 180 × 260。分别在 Linux Xvfb、Wine64 中撤销、重做、保存、退出、重开。独立解包核对 Turn 层居中，46,691 个非透明像素，整块 RGBA 与源图校正方向后相同。原 Ink、Paper 层和输入文件保持不变。仅预览的早期探测停在模态窗口，完整操作复测正常退出。
- 工作台与文件入口共用 canEditRasterSurface 判断。测试模拟 Krita 可用时的内置橡皮，验证纹理与笔尖真实入库，切换工具或预设后不回写当前工具。滤镜滑轨在点按释放或开始拖动时改值，切换参数取消旧手势。尚未加载真实 Krita 引擎。
- Linux 桌面 333 项、共享界面 30 项通过。Wine64 用 Windows JVM 和 x64 DLL 运行同一批，362 项通过，DesktopReferenceStoreTest 有 1 项因符号链接不可用跳过。Wine64 的 JDK 字体路径有 JNI 检查警告。Android 编译、架构和翻译检查通过。记录 `/workspace/scratch/kmp7319/420570714/WebP-Brush-Filter-Checks.zip`，67 项校验通过。

### Krita 静态分层导入（8cff64957、4ec17fd1b）

- 对照主分支 `app/src/main/cpp/ReverieCoreIO.cpp` 的 `writeKraNodesXml` 和 `saveKra`。兼容固定的文档类型声明，禁止解析外部实体。共享读取器检查 ZIP 路径、瓦片边界、长度和默认像素，按原生 raw 或 LZF 解码 BGRA，恢复图层顺序、属性、活动层与分辨率。仅支持 v2、RGBA8、常见 sRGB 静态绘画层，ICC 仅核对描述，不进行完整色彩转换。超出画布的非默认像素、蒙版、组、矢量、动画等拒绝导入，不用预览图代替图层。
- 文件、画廊与模板共用读取器。先验证再替换文档，损坏、缺失数据及 CRC 错误均有回归。首次保存需另存 ORA 或满足条件的 REVP，后续新增 KRA 副本导出，见下文。
- [Krita 上游样本版本](https://github.com/KDE/krita/tree/d2dc289dd16cae5493cdde6935c157ad784726e7) 的 7 份工程由实际编译的 document-core 读取。`jxl-multipage.kra`、`single_layer_no_channel_flags_transp_def_pixel.kra` 与 `Texture256x2568bitsrgb.kra` 共 6 层，独立 Python 解码逐像素核对 RGBA 一致。非透明全局背景、关键帧、分组矢量与旧版 1.3 工程 4 份均明确拒绝。样本路径及 blob ID 见归档，仓库不附二进制样本。
- Linux Xvfb 和 Wine64 的 950×620 实窗直接打开三层样本，先后关闭顶部两层再恢复，Ctrl+S 另存 Flow.ora，关窗并重开。两端导出均保持 Page3、Page2、Page1 顺序、底层选中及 300 DPI，每层 RGBA 与独立解码结果相同，KRA 字节未变。Wine64 首次在 Temurin 17.0.21.1 的 C1 编译线程编译 `java.awt.EventQueue::coalesceEvent` 时出现访问异常（`jvm.dll+0x25fa86`），相同配置重跑完成。原生 Windows 稳定性仍待验证。
- Linux 文档 372 项、桌面定向 81 项与 Android 文档主机 253 项通过。Wine64 Windows JVM 与 x64 DLL 按完整类执行 92 项，含 9 项 KRA 文档测试和桌面方法筛选之外的 2 项。Android 编译、架构与国际化检查通过。隔离归档 `4ec17fd1b/KRA-Import-Checks.zip` 共 165 项已回读核对 SHA-256。

### KRA 隔离分组（a04ad5cda）

- 在上节基础上支持静态绘画层的嵌套隔离组。对照主分支 `ReverieCoreIO.cpp` 的 `writeKraNodesXml`，兼容 Android 不提供组文件名和 Krita 为组编号的两种写法。沿用 ORA 的图层树、空像素行和容量检查，深度上限为 16。组的初始折叠状态不保留。穿透组、非零组偏移、组蒙版和没有绘画层的文档暂不支持。分组文档可另存 ORA。
- 用上节三层样本构造双层嵌套组，Page1 在组外，Page2 与 Page3 在 Pages → Inner 内。保留原始瓦片。此文件是修改 XML 的测试夹具，未用 Krita 应用重新写出。Linux Xvfb 与 Wine64 实窗均打开工程、隐藏整个外组、恢复外组、隐藏 Page3、另存 ORA 并重开。两端各 6 个状态的画布区域与同平台未分组对照一致。独立检查两级隔离关系、三层 RGBA、Page3 隐藏、Page1 选中、300 DPI 与源文件字节不变。
- Linux 文档 374 项、桌面 84 项、Android 文档主机 253 项与 Wine64 95 项通过，Android 编译、架构及国际化检查通过。初次超深测试在 XML 层误报损坏，调整解析预算后第 17 层由图层树返回超限。隔离归档 `a04ad5cda/KRA-Groups-Checks.zip` 共 162 项回读核对 SHA-256。未验证原生 Windows、Android 真机和 Krita 桌面应用。

### KRA 绘画层透明度蒙版（cbd8fc2bf）

- 对照主分支 `ReverieCoreIO.cpp` 的 `writeKraMaskElements`、`writeKraTransparencyMaskData`、`loadKraMaskPixelSelection` 和 `loadKraNodesDom`。每个绘画层支持一个独立的 ALPHA8 透明度蒙版。识别 masks 容器与直接挂载两种形式，共用原始及 LZF 瓦片解码器。按主分支约定，未存储的瓦片全透光，0 为全遮挡。读取覆盖、独立偏移、名称、显隐、锁定、选中状态及源文件中存在的不透明度。主分支写出时没有单独记录的属性无法恢复。当前忽略蒙版本身的 UUID 和颜色标签。组蒙版、多重蒙版和非透明度蒙版仍不支持。
- 蒙版计入图层数和总像素预算，独立校验引用、长度、像素格式及 CRC。文件、画廊与模板均验证完整数据。覆盖隐藏后还原原图、撤销与重做、另存并重开、数据损坏时保护当前作品和模板库。Linux 文档 376 项、桌面 85 项、Android 文档主机 253 项、Wine64 98 项通过，Android 编译、架构与国际化检查通过。
- 以上游三层 KRA 为底，给 Page3 加入按主分支结构生成的蒙版，含恒定覆盖的压缩瓦片与渐变原始瓦片。该夹具由脚本构造，未在 Krita 应用或 Android 真机写出。Linux Xvfb 和 Wine64 的 950×620 实窗均直接在所选蒙版上画一笔，撤销、重做、另存 ORA 并重开。两个平台均保持三层原画 RGBA、已有蒙版区域、名称和 300 DPI，源 KRA 字节未变。新笔迹在 Linux 改变 1,965 个蒙版像素，Wine64 为 1,855 个。各自撤销后与打开时、重做后与编辑时、重开后与保存时的画布区域像素一致。未验原生 Windows 或硬件笔输入。
- 隔离归档 `cbd8fc2bf/KRA-Masks-Checks.zip` 含测试结果、操作脚本、截图与像素核对结果，共 161 项回读核对 SHA-256。

### KRA 分层副本导出与独立互通验证（6ee328f57、1410f0086）

- 对照主分支 `ReverieCoreIO.cpp` 的 `saveKra`、`writeKraNodesXml`、`writeKraMaskElements` 和 `ReverieCoreIccData.cpp`。共享模块写入图层树、作者资料、sRGB ICC、原始 BGRA 或 ALPHA8 稀疏瓦片，桌面用一个画布缓冲区依次传入各层、蒙版和合成图。齿轮面板和系统选择器共用可用性判断，编码前检查实际引擎状态。复用 PSD 的非空目标保护和文件版本检查。导出不改变当前文件及未保存标记。
- 用 Debian trixie 签名仓库提供的 Krita 5.2.9 在隔离 Xvfb 中独立读取。缺少 `.pixelselection.defaultpixel` 时，Krita 报缺失文件并把没有瓦片的区域当作黑色。显式写白后恢复预期画面。读取器同时兼容主分支不提供该文件的白底蒙版和 Krita 提供的黑白两种默认像素。三个仅改变蒙版 opacity 为 0、137 和 255 的测试副本经 Krita 渲染得到相同 PNG。为保真，导出要求蒙版本身不透明度 255 且白底。灰阶覆盖值仍可为 0 至 255。剪贴层、参考层、已保存选区、可编辑文字、填充、克隆、调整层和只有空组的工程不提供 KRA。
- 以 Krita 上游三层样本及前两节生成的分组、蒙版夹具作为输入。共享写入器生成不附预览的 KRA，Krita 分别转出 PNG、ORA 和 KRA。原始三层及分组样本的 ORA 逐层 RGBA 一致，分组保留 Pages → Inner。蒙版样本的 ORA 会应用蒙版，合成图与独立覆盖计算逐像素相同。Krita 另存的 KRA 保持独立蒙版。退出时的瓦片泄漏警告在未改动的上游样本上也出现，未确定原因。
- Linux Xvfb 与 Wine64 的 950×620 实窗均打开带蒙版的 KRA，在蒙版上画一笔，经齿轮导出独立 KRA，再重开。首次脚本点击 TIFF，修正当前面板坐标后两端完成。源文件字节不变，导出后原文档仍带未保存标记，重开画面与编辑后相同。两份副本分别由 Krita 重新渲染，与各自合成图逐像素一致。上面共五份文件经 Krita 另存 KRA 再由共享读取器读回，绘画层像素、蒙版覆盖、层级、名称和 300 DPI 一致。
- Linux 文档 381 项、共享界面 4 项、桌面 90 项、Android 文档主机 253 项与 Wine64 112 项通过。Android 编译、架构及国际化检查通过。隔离归档 `1410f0086/KRA-Export-Checks.zip` 共 199 项回读核对 SHA-256。未验证原生 Windows、Android 真机、可选 Krita 笔刷后端和所有混合模式的跨应用显示。

### BMP 与单帧 GIF 导入（`c8ab9d363`）

- 对照 Android 的 `ImageImportHelper` 和 `PaintViewModelLayers`。桌面复用笔刷素材的 BMP、单帧 GIF 读取器。打开和插入图层按文稿尺寸上限校验，保留原图分辨率，笔刷和预览单独采样。桌面仍可选择适配整张画布或按原尺寸裁切，Android 对非等尺寸图片默认限制在画布的 80%。
- `StaticImageImportTest` 覆盖 4097 像素长边、帧偏移和透明色、600 DPI 模板与 ORA 重开，以及超限、损坏和动画文件失败时保护原稿。Linux 桌面 122 项、Wine64 的 Windows JVM 和 x64 DLL 121 项通过。Linux 多跑一项会话层适配与裁切用例。Android 编译、架构及国际化检查通过。
- 在 Linux Xvfb 和 Wine64 的 950×620 窗口向 720×480 ORA 依次插入 327×219 BMP 和 221×151 透明交错 GIF。首次脚本按 BMP 预览高度点击，错过 GIF 确认按钮，文件仍是原稿。修正后两端保存的四层工程中，原两层不变，新增两层与独立解码后居中的源图逐像素相等。撤销与仅插入 BMP 后、重做与插入 GIF 后、重开与保存后的画布取样区域分别一致。隔离归档 `c8ab9d363/Static-Image-Checks.zip` 共 66 项回读核对 SHA-256。未验证原生 Windows。

### 共享图层放置与导入尺寸（`de16d4b14`）

- 把 Android `ImageImportHelper` 的放置规则和 8 项测试迁入 `document-core`，桌面实际插入、缩略图和 CMP 导入提示使用相同的尺寸计算。保留 Android 对非等尺寸图片的 80% 规则和桌面的适配或原尺寸裁切选项。缩放计算统一使用双精度，Android 临界取整与旧版单精度可能相差一个像素。预览未成功前，确认按钮保持禁用。
- Linux Xvfb 与 Wine64 的 950×620 实窗向 720×480 工程导入两张 BMP。1025×551 的纯色图片适配成 720×387，起点为 (0, 46)。1025×555 的渐变图按原尺寸插入，画布保留从 (152, 37) 开始的 720×480 像素。独立解码输出 ORA，逐层比对原有图层和期望区域，未发现差异。撤销、重做及重开后，画布取样区域与对应状态一致。Linux 取消损坏 PNG 预览后也与保存时一致。
- Wine64 默认 Java2D 设置在保存后第三次打开文件选择器时停在 `D3DSurfaceData.initOps`，当时尚未选择损坏文件。中止该次测试，保留线程记录。已保存的四张 PNG 与 Linux 逐字节一致。仅测试 JVM 加 `-Dsun.java2d.d3d=false` 后可正常选择及重开。按 Esc 后 1.05 秒和 5.55 秒的截图均残留半透明对话框，已记录该显示失败。未修改应用渲染默认值，仍需在原生 Windows 复核。
- 共享模型桌面与 Android 主机各 10 项、Linux 桌面 122 项及 Wine64 131 项通过。Android 应用单测 2967 项通过、33 项跳过，Android 编译、架构及国际化检查通过。隔离归档 `de16d4b14/Image-Placement-Checks.zip` 共 497 项回读核对 SHA-256。

### 关闭画布对话框后的刷新（`5172721bc`）

- Wine64 在上节连续三次调用文件选择器的流程中两次残留半透明画面。另开进程只重测损坏文件时未复现，仍可正常落笔，撤销后画面还原。Esc 由对话框先处理，原有的 Windows 软件渲染补绘只观察文字编辑状态。现一并观察画布对话框状态，从打开变为关闭时复用已有的有界补绘，不增加常驻计时器。
- 复测使用上节的长等待脚本、相同的 Windows JVM、x64 DLL 及软件渲染设置，仍在测试 JVM 禁用 Java2D Direct3D。依次导入、切换尺寸、撤销、重做、保存、选择损坏文件和按 Esc。1.05 秒和 5.55 秒的截图均与保存时逐字节相同。重开画布及四层工程像素也通过独立比对。
- Linux 桌面 11 项、Wine64 10 项及架构、国际化检查通过。隔离归档 `5172721bc/Dialog-Redraw-Checks.zip` 共 43 项回读核对 SHA-256。尚需原生 Windows 复核。Java2D Direct3D 初始化停滞是另一个问题，未确认在原生环境出现。

### 图层与透明度蒙版快捷键（`127a7723d`、`b249ad2eb`）

- 对照主分支 `a7c96e794` 的 `ShortcutCatalog`、`PaintViewModelShortcutActions` 和 `ReverieCoreLayerOps.cpp`。显隐和锁定按图层或所选蒙版执行，透明度锁作用于颜料层。重复添加蒙版会选中已有蒙版，反相和删除从宿主或蒙版发起都检查锁定。排队期间已切换目标的编辑会被丢弃。独显复用逐层翻帧的当前帧模式，盖印与面板共用插入位置。Android 的 `layer_add_selection_mask` 仍需独立选区蒙版节点。
- Linux Xvfb 与 Wine64 的 Windows JVM、x64 DLL 在 950×620 窗口实测独显、透明度锁、添加和反相蒙版、锁定后尝试删除、切换蒙版显隐、解锁后删除和撤销、盖印、隐藏盖印、保存并重开 ORA。两端原图层逐像素不变，白蒙版已启用，盖印及合成图与独立计算一致。旧方案将 Ctrl+H 指定给撤销时，初版解析拒绝整份配置。修复后两端按 Ctrl+H 撤销反相、F7 重做、F9 盖印，保存重开保留黑蒙版，盖印与合成图仅含纸张像素。
- 首次共享 UI 全量回归中，椭圆切到套索的首帧断言失败一次，独立复跑 30 次未复现。离屏测试将工具和轮廓放在同一快照提交，使用与邻近测试相同的调度器，保留首帧及镜像断言。两端实窗另测椭圆、三角套索、清除和撤销，检查轮廓内外着色与恢复结果。
- Linux 桌面模块 1262 项、共享 UI 桌面全量 1032 项通过。补齐旧 Ctrl+H 迁移后复跑共享 UI 桌面专项 114 项、Android 主机 358 项通过。Android 应用单测 2967 项通过、33 项跳过，编译、架构及国际化检查通过。Wine64 分批通过 176、59、207 项，覆盖范围有重叠。实窗仅测试 JVM 关闭 Java2D Direct3D，仍需原生 Windows 和硬件渲染复核。隔离归档 `b249ad2eb/Layer-Shortcut-Checks.zip` 共 984 项回读核对 SHA-256。

### 按键切换图层、调整层序与编组（`e2269650c`）

- 对照主分支 `a7c96e794` 的 `PaintViewModelShortcutActions` 和 `ShortcutCatalog`。上一层和下一层按文档索引切换，慢速连发，包含组节点。新建组按多选行编组，未多选时与快捷窗口一样新建空组，组内插入不依赖面板折叠状态。上下移动只跨同级分支，移出组只提升一级。合并组复用详情页对子层锁定、文字和外部克隆的检查。结构操作不连发。
- Linux Xvfb 与 Wine64 下用中文界面打开同一份两层 ORA，新建组和子层，画一笔，切回组下移并保存，移回后选择子层移出并保存。撤销后选组，合并保存，再撤销、保存和重开。两端各有 9000 个非空笔画像素，调整层序改变 6539 个合成像素。四个阶段的原图层与笔迹不变，结构和当前层符合预期，两端 20 份对应 PNG 逐字节相同。另在会话测试检查多选编组、选区保留和排队期间切换目标。
- 第一版测试占用了全屏键 F11，改用 F4 并显式检查解码成功。第一版实窗脚本误用新建文档的截图标记，触发文档切换断言，改名后重跑。Linux 桌面模块 1263 项、共享桌面 UI 专项 202 项、Android 主机 359 项、Wine64 的 Windows JVM 和 x64 DLL 228 项通过。Android 应用单测 2967 项通过、33 项跳过，编译、架构和国际化检查通过。仍仅测试 JVM 关闭 Java2D Direct3D，原生 Windows 和硬件输入待验。隔离归档 `e2269650c/Layer-Group-Checks.zip` 共 753 项回读核对 SHA-256。

### 局部选区蒙版与工程恢复（`377ef7372`）

- 对照主分支的 `LayerListView`、`PaintViewModelShortcutActions` 与 `ReverieCoreLayerOps`，桌面从图层菜单或自定义快捷键创建局部选区蒙版，复用共享选区历史管理。运行中按图层 ID 关联，复制分支时生成独立条目。ORA 扩展按图层源路径关联，避免外部调整层序后挂错位置。拒绝缺失或不唯一的路径。全局命名选区仍可写入静态 REVP。Android 的 `ReverieCoreLayerIO` 读取 selectionmask 时只新建节点，未像透明度蒙版一样载入栅格。暂不把独立节点当作可往返的灰度蒙版。
- Linux Xvfb 和 Wine64 实窗用可配置快捷键保存羽化椭圆，切换图层、重新载入、复制、调整层序、删除、撤销并重开。四份 ORA 的 24 份对应 PNG 逐字节一致，每张蒙版含 12,516 个部分选中像素，覆盖全部 256 级灰度。修正多选菜单后，两端再用图层菜单保存和载入，填色修改 36,349 个像素，逐点符合蒙版权重，选区外无变化。撤销后两层、合成图和选区 PNG 恢复原值。
- 首次会话测试在独占操作中等待普通编辑回调，改为等待 I/O 完成并检查错误。首次共享桌面 UI 全测发现多选菜单被单层入口挤占，移出组操作无法点击。旧版连续 3 次通过，改动版 3 次失败。多选时不再提供单层入口，停靠和悬浮面板保留真实移动操作和图层 ID 断言，带局部蒙版连续 10 轮通过。
- Linux 桌面模块 1270 项、共享桌面 UI 1036 项、文档模块 392 项通过。Android 主机 UI 360 项、文档 263 项、应用单测 2967 项通过，应用另跳过 33 项。隔离目录内离线构建 Android Debug 包并校验 APK 压缩数据通过。架构、国际化、Android 双 ABI JNI 与原生依赖检查通过。Linux 与 Windows 各 142 个桌面 JNI 方法匹配。Wine64 运行 Windows JVM 和 x64 DLL 专项 225 项通过。实窗用软件渲染，仅测试 JVM 禁用 Java2D Direct3D。原生 Windows、GPU、Android 真机待验。隔离归档 `377ef7372/Local-Selection-Checks.zip` 共 1135 项回读核对 SHA-256。

### 笔刷预设、角度与不透明度快捷键（`f2dc37191`）

- 按 Android 的 `PaintViewModelShortcutActions`、`PaintViewModelExtendedShortcuts` 和 `ShortcutCatalog` 接入 7 个操作。复用工具不透明度、面板图章选择和预设加载流程。普通版无 KPP 目录，循环内置笔刷和已导入的图章。KPP 目录顺序、用户副本和等待引擎确认的逻辑有单测，本轮未运行 Linux Krita 引擎。
- 首次自动测试发现 Photoshop 方案中的逗号和句号与默认逐帧键冲突，导致内置方案无法初始化。明确选择内置方案时只让出冲突的默认按键。手动合并方案仍校验冲突。测试涵盖默认方案、Photoshop 和 CLIP STUDIO 的逐帧及预设切换、保存重载、落笔中拦截、长按、工具隔离和光标方向。
- Linux Xvfb 和 Wine64 实窗通过自定义按键切换内置笔刷与测试图章，绘制半透明横向印迹、不透明纵向印迹和 45° 斜向印迹。横向印迹峰值为 128，斜向印迹重启前后均覆盖 130 个像素。角度归零后绘制并撤销，五个阶段各层与合成图等 20 份对应 PNG 逐字节一致。
- 另用方形蒙版测试双重画笔。左转画笔、右转橡皮，设置分别保存为 315° 和 45°。原笔迹和旋转后的笔迹分别覆盖 1369 和 1352 个像素，橡皮分别覆盖 625 和 630 个像素，四个阶段的 16 份对应 PNG 一致。
- 首轮 Wine64 临时测试包漏装当前 DLL，加载旧资源后缺少 `replaceLayersWithHosts`。窗口脚本完成时仍在启动错误页，结果作废。补入与上一轮验证一致的 DLL，核对 SHA-256，在脚本中检查工程窗口标题并独立读取归档像素。Windows JVM 和 x64 DLL 专项 200 项通过，实窗使用软件渲染，仅测试 JVM 禁用 Java2D Direct3D。原生 Windows、硬件渲染及 Android 真机待验。
- Linux 桌面模块 1270 项、共享桌面 UI 1045 项、Android 共享 UI 主机 368 项通过，Android 应用单测 2967 项通过、33 项跳过。架构和国际化检查通过。首次并发打包时临时目录缺少 `R.jar`。单测结束后改用独立的项目缓存和各模块构建目录，离线执行全部 87 个构建任务，Android Debug 打包及 APK 压缩数据校验通过。隔离归档 `f2dc37191/Brush-Shortcut-Checks.zip` 共 949 项回读核对 SHA-256。

### 画布尺寸、视图与绘图辅助快捷键（`f1d6ab4e2`）

- Android 快捷键、共用面板与桌面快捷键使用 `DrawingGuideConfig.withMode` 保留灭点、关闭 3D 透视吸附。打开对称或透视时从「速创形状」返回「空间参考线」。视图锁、像素网格、绘图辅助和参考线切换不再提前提交形状等草稿。读入旧桌面尺寸键时区分扩裁与重采样。Android 的工具和面板入口可保留两组按键。
- Linux Xvfb 与 Wine64 实窗打开同一份 720 × 480 双层 ORA，键盘调出「画布大小」，用右上锚点扩至 800 × 600。逐像素检查两层内容右移 80 像素、新增区域透明。打开「图像大小」，用最近邻等比缩至 400 × 300，按目标像素中心核对两层与合成图。撤销两次、保存并重开，画布取样恢复原状，四阶段共 16 份对应 PNG 逐字节相同。
- 启用对称并隐藏辅助线后落笔，每侧改变 2695 个像素。左右覆盖范围完全镜像，通道值最大相差 1。一次撤销恢复两侧，重做还原笔迹。切至透视并重开，灭点和辅助线保留，隐藏后恢复原画面。三阶段 12 份对应 PNG 逐字节一致。
- 首次网格测试放大到白色区域，与主分支相同的白色线条无法区分。改用中心有色的工程，在更大的视口范围确认缩放，在中心纯色区域核对网格间距。两端锁定后缩放均未改变视口。解锁并放大后开关网格，取样区均有 31880 个像素变化，重新打开后与关闭前一致。测试前后工程文件字节不变。
- Linux 桌面模块 1272 项、共享 UI 1047 项、文档 393 项、Android 主机 UI 370 项和文档 264 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包与 APK 压缩数据校验通过。架构、国际化检查通过。Wine64 运行 Windows JVM 和 x64 DLL 专项 261 项通过。实窗为软件渲染，仅测试 JVM 禁用 Java2D Direct3D。原生 Windows、GPU 和 Android 真机待验。隔离归档 `f1d6ab4e2/Canvas-Guide-Checks.zip` 共 1095 项回读核对 SHA-256。

### 图层动画的键盘预览与返回绘画（`ce032b2e4`）

- Android 和桌面共用 `AnimationPlaybackMode.nextMode()` 的循环、往返、单次切换顺序。画布上的首尾定位走工作线程，跳过固定底图和隐藏层。在预览中，首尾和前后帧只移动预览游标。模式切换和暂停沿用工作区的按键重复策略。
- Linux Xvfb 和 Wine64 实窗均使用五层 ORA。底层固定为白色，黑色层隐藏，红、绿、蓝为三帧。打开洋葱皮后从绿色定位到首帧红色和末帧蓝色，播放后暂停。逐次检查预览色块和切换模式的选中位置。暂停两次取样画面一致，单次播放停止在蓝色，关闭预览后工程文件不变。
- 首次 Wine64 测试在暂停后按首尾键仍显示绿色。接入桌面现有的软件渲染补绘，暂停、手动定位或切换暂停时的播放模式后触发。使用相同的按键、等待间隔和取样范围复测，两端都显示正确。播放中不持续触发补绘定时器。
- 在首帧红色上打开预览、跳到末帧蓝色、退出并画一笔。保存到 ORA 后，红色层有 8670 个像素改变，其他四层均未改变。撤销后所有层回到原样，重做并重开后笔迹一致。翻到下一帧会跳过隐藏层，回到首帧仍能看到该笔迹。两端各四阶段的五层像素全部一致。
- Linux 桌面模块 1273 项、共享 UI 1050 项、文档 393 项，Android 主机 UI 371 项、文档 264 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构和国际化检查通过。Wine64 的 Windows JVM 与 x64 DLL 专项通过 139 项。两端均为软件渲染，测试 JVM 禁用 Java2D Direct3D。原生 Windows、GPU 和 Android 真机待验。隔离归档 `ce032b2e4/Flipbook-Checks.zip` 共 1112 项回读核对 SHA-256。

### REVP 隔离图层组与蒙版（`01e39ba10`）

对照主分支 `a7c96e794` 的 ReverieCoreDocument、ReverieCoreIO 和 ReverieCoreLayerIO。Android 的 JSON 和 PNG 序号按组在前的树序编号。桌面图层数组按子层在前排列，直属透明度蒙版附在宿主上。读入时按 XML 记录两套顺序，先恢复文字、UUID、参考层和选中蒙版，再按桌面顺序安装。写出时图案取样使用桌面下标，PNG 使用文件序号。

- 共享文档测试覆盖 16 层分组、空组、同名组和图层、隐藏层、组内文字、蒙版、图案源、参考层、滤镜及两种背景。节点类型、编号、嵌套或深度冲突，穿透组、分格组或有偏移的组会被拒绝。桌面读写测试确认失败后当前文稿和目标文件不变。此轮尚未支持克隆层，后续支持范围见下文。
- Linux Xvfb 与 Wine64 实窗打开同一份 1440 × 960 静态 REVP，创建两层嵌套，在最深层涂画后按 Ctrl+S。图层 6 有 35208 个非透明像素，添加的蒙版为第 7 号。反转成黑色后，画布取样区有 5442 个像素变化。撤销并保存，重开后再次反转、撤销，确认当前编辑目标仍是蒙版。
- 合并内组后，原始笔迹在第 5 号图层，画面不变。撤销合并后再存，五阶段共 38 份对应 PNG 逐字节相同，包括预览和缩略图。分组和活动行按独立脚本逐行对照 JSON、XML 与 ZIP 文件名。
- 另按 Android v1 结构独立构造两个同名组、同名绘画层、半幅黑白蒙版和隐藏兄弟层。两端分别隐藏内组和外组并撤销。各取左右 200 × 200 区域检查，初始为红绿，内组隐藏时全绿，外组隐藏时全蓝。原件字节不变。这是桌面导入验证，Android 真机往返仍待验。
- Linux 桌面 1274 项、共享 UI 1050 项和文档 398 项，Android 主机 UI 371 项和文档 264 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构和国际化检查通过。Wine64 的 Windows JVM 与 x64 DLL 专项 184 项通过。实窗为软件渲染，仅测试 JVM 禁用 Java2D Direct3D。原生 Windows 和 GPU 待验。隔离归档 `01e39ba10/Revp-Group-Checks.zip` 共 1058 项回读校验 SHA-256。

### REVP 克隆图层与 Android v1 快照（`b0621e2ac`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreLayerIO.cpp`。Android v1 给 `clonelayer` 写出 PNG，读取时按独立绘画层恢复。桌面保留同样的快照，另在 JSON 中记录源行号 `desktopCloneSource`，在 XML 中记录源图路径 `desktop_clone_of`。先解析组、蒙版和纸张，再把物理行号转换为桌面图层索引。导入 Android 样本时提示关联缺失，保存桌面克隆时提示 Android 的限制。
- 共享读取器验证引用类型、路径和编号，桌面复用 ORA 的源像素校验。回归覆盖同名图层、跨组双向排列、同源多个克隆、带蒙版和参考标记的源、两种纸张、改名、无效来源与篡改任一 PNG。损坏工程不能替换文档或被覆盖。
- Linux Xvfb 与 Wine64 在 950×620 实窗中分别打开脚本构造的 360×240 工程，组内克隆先于组外同名源。向源图层落笔后，隐藏源、恢复可见、撤销、重做、保存、重启并再次隐藏源。两端源图层和克隆各改变 8,751 个像素，撤销后差异归零。五次保存快照中的 25 对 PNG 字节相同，含预览和缩略图。另用无关联字段的 Android v1 格式样本重复绘制，隐藏源后另一层仍是纯色，两端均未修改导入文件。
- Linux 桌面应用 1,276 项、共享 UI 1,050 项、文档模块 400 项通过。Android 主机测试 UI 371 项、文档 264 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构、国际化和差异检查通过。按要求暂缓 Lint。
- Wine64 使用 Windows JVM、x64 DLL 和软件渲染，专项测试 188 项通过。未验证原生 Windows、GPU 与 Android 真机互开。脚本、截图、工程和测试报告归档在本地 `b0621e2ac/Revp-Clone-Checks.zip`，共 1041 项。

### REVP 局部选区保存与重开绘制（`4eb990536`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreIO.cpp`。REVP 复用 `storedSelections` 的标识、名称和灰度 PNG，局部条目另写 `desktopHost`，使用与克隆来源相同的物理行号映射。全局条目的三个字段保持原样。Android v1 读取这些蒙版时不会恢复图层归属，保存时桌面会提示。未生成独立的 `selectionmask` 节点。
- 回归覆盖隐藏纸张与已有背景、同名图层、组内透明度蒙版、无独立 PNG 的滤镜层、克隆与局部选区共存、REVP 和 ORA 互存。误指向纸张、组、透明度蒙版或不存在的层，字段类型错误或混入 ORA 路径时，拒绝替换文档和覆盖原件。
- Linux Xvfb 与 Wine64 各用 950×620 实窗打开 720×480 工程。羽化椭圆后设为局部选区，切层、重新载入、复制并下移图层、删除副本、撤销、保存、重启后再次载入。两条记录使用不同标识，分别关联物理行 3 和 2。删除副本后原条目跟随原层回到行 2，撤销恢复两个标识。四个阶段的 28 对 PNG 字节一致。蒙版含全部 256 个灰度值，12,516 个像素为部分覆盖。
- 将同一份保存后的工程分别在两端打开，载入原层选区并横穿边缘落笔。保存重开，隐藏原层，在副本上载入局部选区并沿另一条路径落笔。两轮均验证选区外、其他图层及选区数据未变，预览与实际图层合成相同。
- 模拟压感开启时，第一笔两端均改变 8,618 个像素。第二笔 Linux 改变 7,309 个，Wine64 改变 7,368 个，两幅结果中 2,747 个像素颜色有差异，均在选区内。鼠标模拟压感依赖实际采样间隔，本轮未记录逐点时间。关闭模拟压感复测，分别改变 10,317 和 8,743 个像素，两次保存的 16 对 PNG 全部一致。
- Linux 桌面应用 1,277 项、共享 UI 1,050 项、文档模块 401 项通过。Android 主机测试 UI 371 项、文档 264 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构、国际化、相对链接和差异检查通过。按要求暂缓 Lint。
- Wine64 使用 Windows JVM、x64 DLL 和软件渲染，专项测试 209 项通过。未验证原生 Windows、GPU、实体数位笔与 Android 真机互开。脚本、截图、工程和报告归档在本地 `4eb990536/Revp-Local-Selection-Checks.zip`，共 1158 项。

### KRA 绘画层局部选区与 Krita 互开（`7077cd609`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreIO.cpp` 和 Krita 5.2.9 实际重存的文件。绘画层可同时带一个透明度蒙版与多个局部选区。`selectionmask` 的 ALPHA8 覆盖值、名称、偏移和所属图层独立解析，沿用现有选区历史，打开后不自动施加选区。导出使用黑色默认像素，透明度蒙版仍为白底。导出设置和文件选择器共用格式判断，有全局选区时拒绝 KRA 导出。
- 回归覆盖组内同名图层和选区、跨瓦片边缘、非零偏移、默认覆盖、错误编号、重复设备、空选区、损坏校验和与缺失数据。独立局部蒙版须未锁定、不透明度为 100%，并提供独立默认像素。组蒙版、矢量选区和其他不支持的节点仍会拒绝导入。KRA 导出为独立副本，使用新的蒙版 UUID。
- 在此前的 256×256 三层工程上构造带软边的选区 Ribbon，经隔离 Krita 5.2.9 重存后交给 Linux Xvfb 和 Wine64。两端用 950×620 实窗从 Page3 的选区历史载入、横穿边缘落笔、取消选择、从齿轮导出 KRA、重启后重新载入。原文件未变。独立解码确认两端均修改 3,577 个像素，其中 1,470 个在羽化区域，选区外改动为零。Page1、Page2、透明度蒙版和选区数据不变。
- 两份导出文件均经 Krita 渲染并重存。实际渲染与存档中的合成图逐像素相同。共享读取器和独立解码均确认重存后绘画、透明度与选区覆盖值一致。另加 Corner 选区，经共享写入器和 Krita 重存，两条局部选区仍属于 Page3。Krita 命令行退出报告瓦片内存警告，无局部选区的旧对照样本也出现该警告。未测 Android 真机打开 KRA 时的选区兼容性。
- Linux 桌面应用 1,279 项、共享 UI 1,050 项、文档模块 402 项通过。Android 主机测试 UI 371 项、文档 264 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构、国际化和差异检查通过，按要求暂缓 Lint。
- Wine64 使用 Windows JVM、x64 DLL 和软件渲染。首次打包测试时，旧菜单测试仍调用布尔参数的旧签名。重新编译并替换测试包后，同一批 240 项通过。未验证原生 Windows 或 GPU。工程、独立检查脚本、截图与测试报告归档在本地 `7077cd609/Kra-Local-Selection-Checks.zip`，共 1044 项。

### 停笔后自动保存与静默快照（`bebb72b2b`）

- 对照主分支 `a7c96e794` 的 `PaintViewModelAutoSaveTimer.kt`。Android 与桌面端共享 `document-core` 的 `autoSaveTrigger`，各自保留交互检查和存档路径。桌面用单调时钟记录上次保存、笔数和抬笔时间。按文档版本变化计数，区分笔画与其他编辑，切层或无变化的操作不计数。重要修改的判定与 Android 各命令显式标记的范围可能不同。
- 有未备份的修改时每秒检查。到达用户间隔并停笔 8 秒后定时保存，满 60 笔或发生重要修改时，距上次保存至少 1 分钟且停笔 15 秒即可静默保存。优先执行定时保存，沿用提示开关。写入失败保留活动计数，至少间隔 1 分钟再试。未改动恢复文件格式。大工程打包仍占用串行引擎队列。
- Linux Xvfb 与 Wine64 使用 950×620 窗口和 1440×960 工程。1 分钟间隔下，跨过到期点按住第二笔时和抬笔约 4 秒时均无快照，抬笔约 11 秒后各有一份，包含两笔。首次脚本在未保存退出确认框等待，使用隔离窗口的快捷键取消退出、保存并关闭，核对窗口日志与文件。
- 5 分钟间隔下新建图层。首轮 Linux 在约 64 秒时已有快照。Wine64 启动耗时不同，首次脚本落笔前已写入 3 层、0 笔的快照，脚本对副本数的断言失败。调整脚本，提前落笔并延长第二笔。两端均在停笔约 10 秒时没有副本，约 22 秒时出现 3 层、2 笔的快照。手动保存后自动清理。定时与提前保存两组均核对 ORA 顶层像素与随后手动保存的 REVP 对应图层一致。
- 两笔测试初次跨平台对比有 51,907 像素差异。Linux 的 AWT 日志缺少第一笔的 (420, 330) 移动事件。首次拉长间隔到 450 毫秒，超过默认取色长按阈值 380 毫秒，两端均留下 3 层、0 笔的快照。改为 120 毫秒后，双方收到相同的 9 个按下、移动与抬起事件，恢复副本的顶层像素也一致。尚未验证高负载时短间隔事件的采样稳定性。
- Linux 桌面 1,283 项、共享 UI 1,051 项、文档核心 405 项通过。Android Host 共享 UI 371 项、文档核心 267 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构和多语言检查通过。按要求暂缓 lint。
- Wine64 使用 Windows JVM、x64 DLL 和软件渲染，专项 282 项通过，目录符号链接不可用，恢复目录重定向测试跳过 1 项，该项在 Linux 通过。未在原生 Windows、GPU 或 Android 真机验证。工程、截图、脚本与报告归档在本地 `bebb72b2b/Autosave-Checks.zip`，共 1077 项。

### KRA 克隆图层与源层编辑（`4bfb77cf6`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreIO.cpp`。Android KRA 读取器将非组节点当作绘画层或蒙版，不解析克隆来源。桌面导入在读完整棵树后按 `clonefromuuid` 查找绘画层，复用 REVP 和 ORA 的克隆引用。支持跨组、同名和源层位于克隆上方的情况。导出与源层共用同一串 UUID，克隆不附带独立的像素文件。齿轮页和系统导出共用格式判断。
- 用 Krita 5.2.9 重存并独立解码同一份带透明度蒙版的样本。模式 1 的克隆与源层原始像素一致，模式 0 会受源层蒙版影响。省略模式时该版本重存丢失克隆节点，因此导入须显式声明。拒绝带偏移或子节点的克隆、名称匹配、无效来源、额外像素文件及带蒙版来源的模式 0。源层无蒙版时，模式 0 导入后以模式 1 导出，源层不透明度 107 保持不变，Krita 合成像素一致。
- Linux Xvfb 与 Wine64 用 950×620 窗口打开同一份 Krita 重存的 256×256 文件。显示并编辑带蒙版的源层，撤销、重做、隐藏源层，从齿轮导出 KRA 后重开，再次绘制、隐藏与撤销。两端首笔均改变源层 8,354 个像素，其中 2,115 个位于透明度蒙版覆盖不足 255 的区域。其他两层和蒙版未变化。只显示克隆时，合成图等于编辑后的原始像素。Krita 渲染与重存复核均通过。Krita 命令行退出时仍报告瓦片内存警告。
- 另用两个同名源层和一个组内克隆验证共享写入器。Krita 重存后克隆仍指向第 5 行而非同名的第 4 行，渲染一致。Linux 本地引擎将无蒙版样本依次转存为 REVP、ORA，再编辑源层、隐藏并导出 KRA。带白底灰阶蒙版的样本触发既有 REVP 扩边保护，拒绝后未生成文件且原画布不变，改用 ORA 重开并重复编辑。两份导出均由 Krita 渲染并逐像素核验。
- 首次专项测试重排图层后未选中源层，前景色填充被拒绝。补上选层后回归通过。Linux 桌面 1,285 项、共享 UI 1,051 项、文档核心 407 项通过。Android Host 共享 UI 371 项、文档核心 267 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构、多语言和差异检查通过，按要求暂缓 lint。
- Wine64 使用 Windows JVM、x64 DLL 和软件渲染，专项 327 项通过，目录符号链接不可用跳过 1 项。未验证原生 Windows、GPU 或 Android 真机。样本、脚本、截图和报告归档在本地 `4bfb77cf6/Kra-Clone-Checks.zip`，共 1087 项。

### REVP 保存受限时另存 ORA（`a230f2d58`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreIO.cpp`。Android v1 根据蒙版像素推断扩边底色。白底蒙版画入部分黑色后无法按原底色重建。另一个限制是内嵌图案可能超过 REVP 清单容量。这两项都需要实际编码才能确定。桌面在提示原因后提供「另存为」，复用 RevoUI 确认框、现有文件选择器、覆盖确认和文件版本检查。
- Linux Xvfb 与 Wine64 实窗分别打开 1440 × 960 的 REVP，画一笔、加白底蒙版并遮盖部分笔迹。按 Ctrl+S 后先取消提示，再取消文件选择，最后另存 ORA。两次取消后仍显示未保存，文件选择器沿用原文件名并只提供 ORA。保存后撤销、重做、退出再重开。原件逐字节不变，ORA 保留 2,724 个被完全遮盖的不透明原画像素以及 936 个中间灰阶蒙版像素。
- 首轮测试把关闭后保持忙碌当成超时，且用普通填充层模拟内嵌图案。改为等待退出回调，用导入的图案生成器验证超限。专项 109 项和 Linux 桌面 1,287 项通过。Wine64 专项 334 项通过，跳过目录符号链接测试。样本与报告归档在本地 `a230f2d58/Save-ORA-Checks.zip`，共 235 项。

### ORA 及恢复副本保留蒙版编辑目标（`ec568696a`）

- 上一轮重开 ORA 后，首笔改动了宿主的 17,677 个像素。原因是 ORA 只记录选中图层，缺少 REVP 和 KRA 已有的蒙版编辑状态。现在仅在选中蒙版时写入 `reverie:mask-selected="true"`，保留宿主的标准选中属性。缺少扩展字段的文件仍默认编辑宿主。拒绝没有蒙版、宿主未选中、布尔值非法或命名空间冲突的标记。三种格式共用活动层和蒙版的归属校验。
- 两端按同一路径另存并重启，接着在同一位置落笔并原位保存。与修复前相比，首次另存的两个图层、蒙版和合成 PNG 均逐字节相同。重开后的笔画只修改 20,727 个蒙版像素，宿主像素变化为零。恢复副本另用 JNI 验证首次填充及撤销。原填充层会话测试要求重开后手动选中蒙版，现验证可直接应用蒙版再撤销。
- 两端交换上一轮未带编辑目标的旧 ORA，分别在宿主和蒙版上各画一笔并保存。重开后点击宿主缩略图，再画一笔。两边均修改宿主 28,114 个像素，蒙版保持不变，保存时清除蒙版选中标记。
- Linux 桌面 1,288 项、共享 UI 1,051 项、文档核心 407 项通过。Android Host 共享 UI 371 项、文档核心 267 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构、多语言及差异检查通过，按要求暂缓 lint。
- Windows x64 JVM、DLL 在 Wine64 下使用软件渲染。专项 343 项通过，目录符号链接不可用跳过 1 项。文字用例中 JDK 的 FreeType 字体加载报告 JNI 检查警告。未验证原生 Windows、GPU 或 Android 真机。样本、脚本、截图及测试报告保存在本地 `ec568696a/ORA-Mask-Checks.zip`，共 1082 项。

### 扩大 REVP 可保存的图案范围（`5657d6615`）

- 对照 Android 主分支 `a7c96e794`。单个 `generatorlayer` 在 `ReverieCoreLayerIO.cpp` 中允许 24 MiB 的 Base64 文本，在 `ReverieCorePatternFill.cpp` 中还需满足 PNG 不超过 16 MiB、宽高各不超过 2,048 像素。旧桌面版将图案计入 2 MiB 的 XML 限额。现在桌面版为所有图案合计保留 24 MiB 的编码容量，单张 PNG 仍检查 Android 的尺寸和字节上限。多张大图案的工程仍可能需要另存 ORA。
- 超过 2 MiB 的图层树在建立 DOM 前用 SAX 检查元素数量，禁止 DTD，仅 `generatorlayer` 的 `pattern_png` 计入额外容量。普通属性、注释等仍占用原有的 2 MiB。未调整通用清单、中央目录和缩略图的容量。画廊读取 REVP 图层树时使用同一上限。专项测试覆盖普通属性与注释、超尺寸图块、多图案、1,280 × 1,280 图块的预览和再次保存。十层噪点图案合计超限时，确认覆盖后原文件仍逐字节相同，可以继续另存 ORA。
- Linux Xvfb 和 Wine64 实窗重复 `707970d72` 的 720 × 480 画布与 800 × 800 高噪点 BMP。第一次用的是普通填充层，只能证明 345,600 个可见像素写入成功。第二次使用原有图案生成器，导入、撤销、重做、保存 REVP、退出重开、栅格化、撤销后再保存。两端图层与预览 PNG 一致。四份存档中的 `layers.xml` 均为 2,930,695 字节，原始图块 PNG 为 2,197,486 字节。用系统 libpng 独立解码，比对原 BMP 全部 640,000 个像素，包含画布外的 294,400 个像素。
- Linux 用 512 MiB 堆和 2 × 1 画布测试 2,048 × 2,048 的随机图案。不透明图案保存为 REVP 后完整重开，XML 为 19,197,550 字节。随机透明度的图案 PNG 达到 16,790,591 字节，REVP 保护原件，另存 ORA 再重开后 4,194,304 个像素一致。
- Linux 桌面 1,288 项、共享 UI 1,051 项、文档核心 409 项通过。Android Host 共享 UI 371 项、文档核心 267 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构、多语言及差异检查通过，按要求暂缓 lint。
- Windows x64 JVM 与 DLL 在 Wine64 下使用软件渲染，专项 366 项通过，目录符号链接不可用跳过 1 项。JDK 字体加载仍有 JNI 检查警告。未实测原生 Windows、GPU、Android 真机互开。样本、脚本、截图和报告在本地 `5657d6615/REVP-Patterns-Checks.tar.xz`，共 1069 项。

### REVP 彩色和半透明蒙版导入（`e145bf1bf`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreIO.cpp` 和 `PixelAlpha.h`。读入 8 位灰阶加透明度、RGB 和 RGBA 时按原始样本求灰阶，再乘透明度，两次分别取整。KRA 写入和 REVP 读取共用 `document-core` 的 `maskCoverage`。整幅图按非透明像素的包围盒判断白底，单像素全透明仍代表全白。单像素中灰默认值、调色板、透明色键和非 8 位蒙版仍不支持。转换会丢失原通道，含桌面元数据的这类源文件也必须另存。
- Linux 专项 90 项通过，覆盖 REVP 和 ORA 副本重开、原件保护、透明孔洞、扩边及保存失败。另用独立脚本枚举 3 × 3 白色与透明的 512 种组合并生成 1,024 组随机 RGBA 蒙版，逐像素核对结果、默认值、覆盖保护和 REVP 可写性。
- Linux Xvfb 和 Wine64 实窗打开 720 × 480 的 v1 合成样本，选中蒙版，另存时切换到 REVP，落笔、撤销、重做、保存、退出重开、再落笔保存。首次预跑脚本未切换文件类型，选择器拒绝扩展名，修正脚本后两端均通过。Wine64 首次另存的 345,600 个覆盖率均符合预期。两端撤销与另存后、重做与第一笔后、重开与退出前的画布取样区分别逐像素相同。两笔分别改变 16,221 和 7,138 个蒙版像素。宿主像素和源工程字节未改变。
- Linux 桌面 1,290 项、共享 UI 桌面 1,051 项和 Android 主机 371 项、文档桌面 410 项和 Android 主机 268 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。 架构与国际化检查通过，按约定暂缓 lint。复用现有原生库。Wine64 使用 Windows JVM、x64 DLL 和软件渲染，专项 357 项通过，目录符号链接不可用跳过 1 项。未验证原生 Windows、GPU 和 Android 真机互开。样本、截图、脚本及报告在本地 `e145bf1bf/REVP-Mask-Import-Checks.zip`，共 1026 项。

### PSD 嵌套分组、像素蒙版与图层色标（`9a49f3eb4`）

- 对照 Android 主分支 `a7c96e794` 的 `ReverieCoreIO.cpp` 使用 Krita 的 PSD 图层与蒙版段。桌面共享模块在 RGB8 v1 范围内解析和写出 `lsct`、用户蒙版通道 -2、`lclr`。分组结束标记只占物理记录，活动层和内存上限按逻辑层及蒙版重新计算。图层、蒙版各有独立范围，蒙版保留黑白扩边值及启用状态。文件选择器、齿轮面板与实际写出共用能力判断。PSD 重开时选中宿主，组恢复为展开状态。
- 对能无损映射的七种色标逐项往返，棕色、独立命名或锁定的蒙版、非满值蒙版不透明度、穿透组、剪贴和未知效果仍拒绝。Krita 会在普通 PSD 中写入 sRGB ICC 和空 `Patt` 区块。PSD 与 KRA 复用有大小上限的配置描述检查，未引入原生色彩转换。非空图案列表和未知配置不在范围内。
- Linux Xvfb 与 Wine64 使用 720 × 480 测试工程，两层隔离组、三种色标，蒙版是独立偏移的 600 × 400 PackBits 通道。选中蒙版落笔，撤销、重做、导出、退出重开、反相再撤销。两端均有 16,223 个蒙版像素变化，宿主像素和源文件字节未变。导出没有清除未保存标记。与重开前相比，画布取样区没有差异。
- 用 Krita 5.2.9 分别打开两份输出，逐像素核对合成图，RGBA 四通道无差异。Krita 重存保留绘画层灰色标，两个分组的色标被清除。回读 Krita 压缩 PSD 时，原始画层、蒙版、底色和层级一致。两端实窗点击蒙版反相，取样区变化 126,850 个像素，撤销后全部恢复。没有以压平预览代替分层导入。
- 首轮专项与全套检查分别发现旧测试要求拒绝带蒙版、深层分组和任意色标的 PSD。已改为核对可支持内容的重开结果与不支持内容的原件保护。Linux 桌面 1,292 项、文档桌面 416 项及 Android 主机 268 项、共享 UI 桌面 1,051 项及 Android 主机 371 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。 架构与国际化检查通过，暂缓 lint。
- Wine64 使用 Windows JVM、x64 DLL 和软件渲染，专项 251 项通过。补充测试初次混用了旧测试样本签名，排除旧安装模块并统一重编后，含 sRGB 兼容读取的 36 项复测通过，与首轮有重叠。JDK 字体初始化仍有 JNI 检查警告。未实测原生 Windows、GPU、Android 真机或 Photoshop。归档在本地 `9a49f3eb4/PSD-Tree-Checks.zip`，共 1069 项。

### 纹理、印章与双重画笔批量导入（`bd6d583ce`）

- 对照 Android 的 `PaintViewModelBrushIO` 和 `BrushStudioTips`，沿用共用选择器、预览和导入反馈。桌面文件对话框可多选。纹理和副笔尖按内容去重，同名不同图沿用已有的名称消歧规则。独立印章按剩余名额检查整批样本。多样本 ABR 复用 `AbrSampleReader`，可在独立印章和副笔尖库使用，不把 Photoshop 的笔刷动态转换为桌面预设。
- Linux X11 及 Wine64 下的 Windows JVM 与 x64 DLL 在 950 × 620 中文工作区打开同一份 REVP。开启双重画笔，使用 64 px 画笔，副笔尖大小比例为 1，间距为 110%。通过文件选择器同时导入含矩形和圆形的 ABR、三角形 SVG，核对三份素材和第一项的选中状态。再同时选择有效图形和不支持的 SVG，原选中项、预览及素材数量保持不变。
- 回画布落笔、撤销、重做、保存并重开。首笔改变 29,786 个图层像素。撤销回到落笔前，重做与落笔后的画布采样区域一致。重开后切换到 SVG，自动化脚本在切换后误用了换文件的标题断言。沿用已保存的工程和配置再启动，确认三角笔尖仍选中，续画改变 26,168 个像素，第一笔未变。两次保存的绘画层在两个环境中均逐像素相同。
- 首次启用纹理时直接在弹出的素材库多选两张静态 GIF。再选择一张新静态图和一张动图，整批拒绝，库内仍只有原先两项，选中的纹理和参数未变。回画布实际绘画、撤销、重做并保存，绘画层改变 57,336 个像素，两个环境的保存结果逐像素相同。
- Linux 桌面 1,296 项通过，其中包含笔刷专项 134 项。共享 UI 桌面 1,051 项、Android 宿主 371 项，文档核心桌面 416 项、Android 宿主 268 项均通过，未改动的模块复用 Gradle 验证结果。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构和中英文资源检查通过。Windows 兼容层专项 216 项通过。未验证原生 Windows、实体数位笔、GPU 或 Android 真机。

### Android REVP 局部选区节点导入（`163f707df`）

- 对照 Android 的 `ReverieCoreDocument.cpp`、`ReverieCoreLayerIO.cpp` 和 `ReverieCoreIO.cpp`。KMP 读取器按 XML 父子关系绑定绘画层，交叉检查 JSON 行号、类型 13、深度、名称和像素文件名。局部选区和透明度蒙版可按任意顺序嵌套在同一绘画层下。原来选中局部选区时打开所属图层，等待用户从选区历史手动载入。
- 用 Android 保存代码对应的结构生成样例。桌面导入后要求另存，REVP 副本使用 `storedSelections` 和 `desktopHost`，ORA 使用图层路径。测试覆盖组内混排、临时变形记录、图层折叠后的编号、独立透明度蒙版、空白与损坏的选区、目标文件保护和另存后重开。没有在 Android 真机上生成样本。Android v1 重存桌面副本仍可能丢失图层关联。
- 额外核对 512 种 3 × 3 白色与透明像素排列，以及 1,024 张带固定随机种子的 RGBA 图。选区与透明度蒙版共用原始通道读取逻辑。选区保留透明边距，透明度蒙版仍按 Android 的边界规则推断画布外默认值。
- Linux X11 与 Wine64 下的 Windows JVM 和 x64 DLL 分别打开 720 × 480 的 REVP。载入 Ribbon 局部选区，横跨选区边缘落笔，取消选区、撤销和重做后另存。重启应用打开副本，重新载入选区，再画第二笔。两笔各改变 23,520 个像素，笔画中心的六段覆盖值均为 0、64、128、255、192、0。两次保存都核对了 345,600 个选区样本和独立的透明度蒙版，原件字节未变，两个环境的绘画层逐像素一致。
- Linux 桌面 1,298 项、文档核心桌面 418 项与 Android 宿主 268 项、共享 UI 桌面 1,051 项与 Android 宿主 371 项通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构和中英文资源检查通过。Wine64 专项 361 项通过，因未提供目录符号链接跳过一项恢复目录测试。未验证原生 Windows、GPU 和实体笔。

### 旧版 Android REVP 纯色生成器的改色与扩边（`7fe8c73f7`）

对照主分支 `a7c96e794` 的 ReverieCoreLayerIO.cpp、ReverieCoreGenerators.cpp 与 ReverieCorePatternFill.cpp。普通标记填充层保存画布像素，旧版纯色生成器保存颜色并在扩边时继续填满。桌面沿用原有平铺和撤销逻辑，将纯色表示为一个重复像素。共享取色器以原色打开，改色或在纯色和图案之间切换时保留生成器。重新写入 REVP 时，单像素图案统一使用 `color_argb`。带图案属性但图块损坏、颜色无效或图层备份与可见颜色冲突时拒绝导入，原工程保持不变。

- Linux 下针对性回归 177 项通过，包含半透明色、隐藏的 RGB、旧版背景、工程保护、扩边、撤销重做和跨格式另存。在独立进程用固定随机种子遍历全部 256 个透明度，执行扩边、旋转、撤销重做、两种缩放及 512 次 ORA 和 REVP 保存重开，颜色和尺寸一致。
- Linux 和 Wine64（Windows JVM 与 x64 DLL）均在独立窗口打开同一份按 Android v1 结构构造的工程。从蓝色改为橙色，撤销、重做、另存，退出重开后改成绿色再保存。各核对 10 张截图的画布区域、图层 XML、全幅 PNG 和源文件字节。软件渲染，未覆盖原生 Windows、GPU 或 Android 真机。
- Linux 桌面 1,300 项、共享界面桌面 1,051 项与 Android 宿主 371 项、共享文档桌面 420 项与 Android 宿主 268 项全部通过。Wine64 362 项通过，目录符号链接不可用跳过 1 项。首轮共享界面测试包仍引用旧版图层构造函数，更新测试包后复跑。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。架构、国际化和空白检查通过。验证归档位于本地 `scratch/kmp7319/7fe8c73f7/REVP-Solid-Generator-Checks.zip`。

### 图层复合的保存、预览和单步切换（`2b901624e`）

对照主分支 `a7c96e794` 的 LayerComps.kt、PaintViewModelLayerComps.kt、LayerCompsDialog.kt 和 ReverieCoreLayerComps.cpp。捕获、替换、自动加入新层和 JSON 编解码由 Android 与桌面共享。图层身份按 UUID 匹配。桌面在首次捕获时为缺少标识的图层分配 UUID，同步到对应的撤销和重做记录。预览使用独立投影，应用时整组显隐、混合模式和不透明度只占一步历史。复合的管理操作随工程、模板和自动恢复保存。

- 对按 Android v1 构造的双层工程，Linux 和 Wine64（Windows JVM 与交叉编译的 x64 DLL）均在独立窗口预览白色与半透明蓝色复合，记录原色并开启自动加入，切换后撤销重做。另存后重新启动，再应用原色并保存。每端核对 11 个画布区域、6 个缩略图区域、两份副本中的标识、状态及整层 PNG 和未改动的原文件。软件渲染，未覆盖原生 Windows、GPU 或 Android 真机。
- Linux 单独对 10 个同名图层执行 512 轮重排与切换，覆盖 27 种混合模式。每轮比较预览像素与实际应用结果，并还原和重做。74 项针对性回归通过。Wine64 通过 329 项，目录符号链接不可用跳过 1 项。
- Linux 桌面 1,307 项、共享界面桌面 1,055 项与 Android 宿主 371 项、共享文档桌面 425 项与 Android 宿主 268 项最终全部通过。首次共享界面全量运行中快速形状工具栏有一次未找到按钮，交替执行 20 次快速形状和 5 轮图层复合场景均通过，未调整该断言。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。Linux 与 Windows 原生库构建、Android 双 ABI 符号、架构、国际化和空白检查通过。本地验证归档为 `scratch/kmp7319/2b901624e/Layer-Comps-Checks.zip`。

### 图层复合的全尺寸导出与分页预览（`10438aad5`）

对照主分支的 `PaintViewModelLayerComps` 和 `ReverieCoreLayerComps`。桌面复用同一份复合状态生成缩略图、分页预览和全尺寸文件。独立投影不修改当前画稿和撤销栈，空间滤镜按带输出时保留边界外的采样范围。

- Linux 和 Wine64 各运行两次应用窗口。在第一轮里用键盘向前和向后翻页，导出单张、取消文件选择并导出全部。重新打开原工程，选择覆盖已有 PNG 后按 Esc 取消。工程与原图均保持不变，未留下临时文件。Wine 下截图曾与导出文件仅大小写不同，另有预览尚在加载的截图。改用独立文件名并按画面就绪取样后重测通过。
- 核对 1,500 × 1,000、600 DPI 及每个像素的透明度。两个平台的单张 PNG 和 ZIP 中的第二张图逐字节相同，编号和 CRC 校验通过。随机重排 512 轮，覆盖 27 种混合模式，将原始像素对照实际应用和撤销、重做后的画面。
- Linux 桌面 1,318 项、共享界面桌面 1,058 项与 Android 宿主 371 项、共享文档桌面 425 项与 Android 宿主 268 项均通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。 Windows x64 JVM 与 DLL 在 Wine64 下通过 337 项，跳过目录符号链接场景 1 项。兼容层未覆盖原生 Windows、GPU、Android 真机或可选 Krita 后端。
- 验证记录保存在本地 `scratch/kmp7319/10438aad5/Layer-Comp-Export-Checks.zip`。

### 图层复合中的透明度蒙版（`54e092fbc`）

对照 Android 的 `ReverieCoreLayerComps`。图层和透明度蒙版按各自的 UUID 记录显隐和样式。桌面不再因复合包含透明度蒙版就拒绝读取。局部选区独立显隐仍不支持。

- Linux 与 Wine64 的两轮窗口验证保持宿主状态完全相同，只切换黑色蒙版。预览和完整尺寸导出的两张图分别为纯白与纯蓝。手动取消文件选择、拒绝覆盖后，原工程和原图逐字节不变。512 轮重排覆盖 10 个同名宿主、10 个独立蒙版及 27 种混合模式。
- 验证增删、复制、跨历史绑定、旧匿名蒙版升级、冲突标识拒绝，以及两种工程格式的重开。首次构造非法 UUID 的测试误改了 XML 文件名属性，已改为只替换首个名称属性，修正后通过。
- Linux 桌面 1,325 项、共享界面桌面 1,058 项与 Android 宿主 371 项、共享文档桌面 428 项与 Android 宿主 268 项均通过。Android 应用单测 2967 项通过，33 项跳过。Debug 打包和 APK 压缩数据校验通过。 Windows JVM 和 DLL 在 Wine64 下通过 380 项，因无法创建目录符号链接跳过 1 项。两端 146 个 JNI 接口校验通过。上述操作没有覆盖原生 Windows 窗口、实体数位板、GPU 和可选 Krita 后端。
- 本地验证记录位于 `scratch/kmp7319/54e092fbc/Layer-Comp-Mask-Checks.zip`。

### 图层组穿透混合（`437466b54`）

- 对照主分支 `a7c96e79` 的 `LayerDetailPanel`、`ReverieCoreRender.cpp`、`ReverieCoreIO.cpp` 与 `ReverieCoreLayerIO.cpp`。图层组详情可开关穿透，支持撤销、重做和组锁保护，穿透时禁用直接合并组及对应快捷键。
- `Document::resolveNodes` 在图层树改变时解析合成目标。普通穿透组的子层直接混合到父级，隔离组提供独立底图。被剪贴的穿透组使用剪贴链内部的像素，作为基底时按组属性合入。整行绘制和空间滤镜使用同一套规则。组开关独立于图层复合保存的显隐及样式。
- REVP 核对 JSON 与 XML 的穿透标记，KRA 读写 `passthrough`，ORA 通过 `isolation` 和扩展属性保留切换前的组样式。PSD 只交换正常混合、满不透明度且无剪贴和继承透明度的穿透组。带组蒙版或分格信息的 REVP 仍不支持。
- `DesktopPassThroughTest`、`DesktopSessionTest`、`StudioPassThroughSceneTest` 和各格式测试覆盖实时笔画、隐藏祖先、剪贴链两种角色、跨瓦片模糊、盖印、图层复合预览与导出，以及四格式重开。另测旧 ORA 未指定隔离方式时按隔离组打开并保护源文件。
- Linux x64 和 Wine64 下的 Windows x64 JVM 使用软件渲染、中文专业布局和 950 × 620 内容区。用 Android 结构的 1500 × 1000 REVP 样例打开蓝色底图和穿透组中的红色正片叠底层。关闭穿透、撤销、重做、再撤销、另存 REVP、重启并再次关闭穿透。两端各核对 10 帧中央 499 × 322 像素、副本的两处穿透标记和子层混合模式，并逐字节比对原件。
- Linux Gradle 回归 6471 项，零失败，Android 应用中 33 项 ABR 相关测试跳过。首次回归发现旧测试要求拒绝未写隔离标记的 ORA 组，补充旧版兼容与未知属性值测试后复跑通过。Android Debug APK 打包和压缩数据校验、架构和多语言检查、两端各 146 个 JNI 接口检查通过。Windows JVM 回归 483 项，零失败，Wine64 不支持相关目录符号链接，跳过一项恢复目录检查。原生 Windows、GPU、可选 Krita 引擎、Android 真机及第三方应用交叉重开待验。

### 图层组透明度蒙版、带蒙版图层合并与文件交换（`1c68a35f9`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreRender.cpp`、`ReverieCoreLayerOps.cpp`、`ReverieCoreLayerIO.cpp` 和 `PaintViewModelLayers.kt`。组蒙版和子层蒙版有各自的缩略图、像素、标识、名称和锁定状态。选中组蒙版可绘画、填充、翻转、复制和剪切。启用组蒙版时，先在组内合成再应用蒙版，禁用后恢复原穿透行为。被剪贴的组同样先应用蒙版。禁止直接应用组蒙版或把带蒙版的组取消编组、合并掉。
- 普通画层向下合并时，按各自启用的蒙版和不透明度合成，保留下层身份。未启用的蒙版不影响像素，但也随合并移除。撤销一步恢复原来的两个宿主与蒙版。工具栏、图层详情和快捷键共用限制，提交时复核目标，避免异步切换蒙版焦点后误合并。
- REVP 读写将组蒙版作为独立物理行，兼容先写子层再写蒙版的 Android 工程。ORA 组的蒙版仍用独立 PNG。两种格式都校验组蒙版图像，损坏时不能安装或原位覆盖。PSD 隔离组通过文件夹记录的 -2 通道交换普通蒙版，KRA 导入同时接受 Android 与 Krita 的组蒙版布局，导出使用 Krita 的子层列表。KRA 和 PSD 都不交换带蒙版的穿透组。
- 实测 Krita 5.2.9 跳过与组内 `layers` 并列的 `masks`，导致整组遮挡消失。调整写出布局后，用桌面端分别导出含组蒙版和子层蒙版的 384 × 192 KRA、PSD。Krita 重存为 KRA 后，两份均有三层和两张蒙版。逐像素检查 Krita 的合成图及桌面重新读入的投影，各 73,728 个像素一致。只读兼容 Krita 保留的两字节 PSD 活动层索引注释，不覆盖当前 KRA 的图层选择。
- Linux 和 Wine64 下的 Windows x64 JVM 使用软件渲染。用 1500 × 1000、组蒙版位于子层之后的模拟 Android 工程验证绘制、禁用、撤销、另存和重启后继续绘制。两端各核对 10 个画面、蒙版标识、选中编号及整张子层像素，原文件字节未变。另用两层各带蒙版的工程执行 Ctrl+E、撤销、重做、另存及重开。两端各六张截图的画布取样一致。核对完整 150 万像素、移除蒙版、保留下层与底纸以及原文件字节。
- `DesktopGroupMaskTest`、`DesktopMaskedMergeTest`、`DesktopSessionTest`、`StudioGroupMaskTest`、`StudioLayerMaskSceneTest`、`GroupMaskArchiveTest` 及共享格式测试覆盖锁定、剪贴、复制、跨瓦片滤镜、图层复合、损坏输入、嵌套组和撤销。首次验证修正了旧的禁止组蒙版断言、滤镜插入位置和独占操作的等待方式。用例铺色改用当前层取样，先核对合并前的两个孔位，避免按默认全层取样把下层孔位误留在上层。Linux `desktop` 1349、`studio-ui` 1068、`document-core` 444 项全部通过。Windows JVM 528 项通过，目录符号链接 1 项跳过。Android 共享宿主 644 项通过，应用 2969 项通过、33 项 ABR 跳过。Debug APK 打包与压缩完整性、架构、五语增量、Android 原生依赖与 JNI、两端 146 个桌面 JNI 声明及导出检查通过。原生 Windows、Android 真机、GPU 和可选 Krita 后端仍待验证。

### 按图层和蒙版独显（`c8ac790f1`）

- 对照主分支 `a7c96e794` 的 `computeSoloKeep`、`compositeSoloRange` 和 `PaintingPage`。独显按图层 ID 定位，不再把当前帧当作图层独显。使用相同的画布瓦片与取色通道，普通翻帧和洋葱皮仍走帧序列。独显时暂停时间轴跳帧和图层复合，退出后恢复。
- 常规视图保留可见底纸、祖先、目标及目标的子树。临时显示隐藏目标及其祖先，组内后代沿用原显隐，保留内部剪贴与组蒙版。单独查看剪贴层会临时脱离外部基底。绘画层和克隆层可在 RevoUI 浮条上忽略目标自身的不透明度、混合和蒙版。蒙版以不透明灰度显示，停用和锁定时也可检查。调整层本身不单独投影。
- `DesktopSoloProjectionTest`、`DesktopSessionTest`、`StudioLayerSoloTest`、`StudioLayerSoloSceneTest` 验证嵌套蒙版和剪贴、独显时切换编辑目标、原像素、灰度蒙版、取色、透明度、变换与像素滤镜预览、删除目标、完整 PNG 导出、窄窗口退出和撤销历史。文字、色阶和调整层的独立对话框预览仍显示完整合成图。
- Linux 和 Wine64 的 Windows JVM 在 950 × 620 软件渲染窗口中，用绑定到 F6 的独显快捷键检查上层，点蒙版缩略图、再按 F6、绘制黑点、撤销、在独显中另存为 REVP、退出和重启打开。各核对九张截图的画布区域、活动蒙版索引、原工程字节与另存工程的五张 1500 × 1000 图像。Linux 桌面端三模块分别 1354、1075、444 项通过。Windows JVM 540 项通过，目录符号链接 1 项跳过。Android 共享宿主 648 项通过，应用 2969 项通过，33 项 ABR 跳过。Debug APK 打包与完整性、架构、五语、Android 原生依赖与 JNI、两端 147 个桌面 JNI 签名与导出检查通过。原生 Windows、Android 真机、GPU 和可选 Krita 后端仍待验证。

### 多层液化和自定义主笔尖散布（`5acd6e42b`、`af247bd34`）

- 对照主分支 `a7c96e794` 的 `PaintViewModelTools.kt`、`ReverieCoreMiscTools.cpp` 和 `BrushStudioTabs.kt`。多选液化和滤镜、变换共用分支遍历。落笔冻结标记集合和当前编辑平面，在工作线程核对目标与行顺序。可编辑的画层与蒙版共用一个逆向位移场，逐层使用原始像素并保护透明度。锁定、隐藏和不可编辑的行不参与。克隆跟随源画层。取消不改变工程，提交刷新参与层的缩略图，撤销或重做只需一步。
- Linux 和 Wine64 Windows JVM 在软件渲染的 950 × 620 窗口，对 1500 × 1000 组内的红、蓝两条竖线执行液化。首个样例蓝色底纸与其中一条同色，解包确认两层均变形，再用白底重测。两端蓝线变动范围为 [720,790) × [380,604)，红线为 [760,827) × [380,604)。两端保存的两张绘画层图像逐像素一致，原文件字节不变。撤销恢复原图，重做、保存、重开后采样区域与提交画面相同。
- 自定义主笔尖在「笔画」页使用与副笔尖相同的散布控件，各自保存强度、双轴或法线模式。画布和试画板复用原生印点路径。笔尖库的笔迹示意使用固定随机种子。保留旧库默认零散布，非默认设置写入 RPT2。GBR 不含该参数。两端窗口以 48 px 笔径、150% 间距和 60% 法线散布画横线。每边 18 个印点，中心水平间距 72 px，印点上沿 y 从 453 到 492。两端保存的图层逐像素相同。各核对八个画面、撤销、重做、另存、重开后续画和再撤销。随后复查快速形状的拖动重绘，修正每次拟合重放都推进随机序列的问题，用主副笔尖的原生测试覆盖取消重绘、接受与下一笔。
- `DesktopMultiLiquifyTest`、`StudioLiquifyTargetsTest`、`DesktopSessionTest`、`DesktopMaskScatterTest`、`DesktopStampStoreTest` 和工作台场景测试覆盖目标切换、重复目标、选区、取消、独显预览、克隆、透明度锁、试画板、镜像和库文件兼容。首次 Linux 批量运行中顶栏动效用例未在五帧内恢复，后续 Gradle 因内存压力退出。保持原断言单独重复 20 次通过，缩小构建进程堆后全套复核。首次合并散布验证时资源同步早于 Linux 链接，测试加载了旧库。比对文件定位后，显式加载新库的 27 项测试通过，重新同步后在测试开始前逐字节校验测试资源。联合验证 Linux 桌面 1364、共享界面 1083 和文档 444 项通过。Android 宿主共享模块 654、应用 2969 项通过，另跳过 33 项 ABR 测试，Debug APK 构建与压缩包校验通过。Wine64 Windows 654 项通过，另因不支持目录符号链接跳过 1 项。两端均核对 147 个 JNI 导出和运行时依赖。未覆盖 Windows 真机、Android 设备、硬件加速和可选 Krita 画笔后端。

### 图层组保存局部选区（`7d4833c11`）

- 对照主分支 `a7c96e794` 的 `LayerListView.kt`、`ReverieCoreLayerOps.cpp` 和 `ReverieCoreLayerIO.cpp`。单选组时，可通过图层菜单或快捷键保存当前选区。同名组、穿透组和子层各有自己的选区，编辑目标是透明度蒙版或祖先上锁时只能载入已有选区。禁止在调整层上新建，仍可管理旧工程已经保存的条目。复制分支生成独立的选区标识，合并组保留组本身的选区，解组保留子层的选区。
- REVP 继续按物理行号写入桌面关联，允许从 Android 组的子层和透明度蒙版之间读入局部选区，也支持克隆层和生成器的子选区。Android v1 会把桌面写出的条目读作全局选区。ORA 和恢复副本通过组内选区文件路径核对归属，不依赖名称或原层序。KRA 组内的局部选区直接写进 `layers`。全局选区、克隆层上的选区、穿透组和透明度蒙版组合仍禁止导出 KRA。
- `DesktopStoredSelectionTest`、`DesktopSessionTest`、`StoredSelectionFilesTest`、`OpenRasterSelectionHostTest`、`KraGroupSelectionTest` 及共享菜单、REVP 测试覆盖快捷键、重排、恢复副本、软边、无效关联和容量。首次两端文件测试把非白覆盖的白底蒙版用于 REVP，按既有规则拒绝写入。按格式分开使用黑底和白底样例并核对底色。使用 Krita 5.2.9 重存含两个同名嵌套组的 5 × 3 工程。两份 ORA、REVP、KRA 原件和重存版的 45 个选区覆盖值、15 个画布内透明度值全部一致，三个选区各自仍归属于原组，外层保持穿透。
- 复测 Linux 桌面 1368、共享界面 1083、文档模块 453 项通过。Android 宿主共享模块 654、应用 2969 项通过，跳过 33 项 ABR 测试，Debug APK 构建和压缩包检查通过。Wine64 Windows 运行 91 个测试类，713 项通过，目录符号链接因环境限制跳过 1 项。两端核对 147 个 JNI 导出和运行时依赖。未覆盖原生 Windows、Android 设备或 GPU。

### REVP 蒙版扩边底色（`33636b709`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreIO.cpp`。白底上画灰、黑底刷成全白和单像素中灰等情况，不能只靠 PNG 还原画布外底色。桌面只在需要时为对应蒙版物理行写入 `desktopMaskDefault` 和 `desktop_mask_default`。检查重复、类型、成对关系、有效值和实际像素，支持原位重存。彩色或半透明蒙版仍可另存 ORA。
- 保存提示可与克隆和局部选区提示同时显示。旧桌面版不能打开含扩展的文档。Android v1 能显示当前画布，扩边或重存可能改变底色，请保留原件。
- Linux 桌面 1,372、共享界面 1,084、文档 457 项通过。Wine64 下 Windows 772 项通过，1 项目录符号链接跳过。Android 宿主 3,624 项通过，跳过 33 项 ABR。覆盖保存后重开、扩边、旧版兼容、嵌套组、底纸、损坏扩展和另存保护。Debug APK 构建与 ZIP 完整性、147 组双平台 JNI、架构、多语言和 Android 符号闭包检查通过。原生 Windows、Android 真机与硬件加速路径仍待验证。

### Android 关键帧的桌面预览与导出（`2d3acefac`）

- 对照主分支 `a7c96e794` 的 `ReverieCoreIO.cpp`、`ReverieCoreAnimation.cpp` 与 `PaintViewModelAnimation.kt`。图层 PNG 是保存时间点的快照。按包含底纸、组、蒙版的物理行读取 `frame_NNN_TTTTT.png`，再映射到桌面图层，避免同名误绑。原生 Android 优先按图层名加载，同名轨道仍需要在真机复核。
- Linux 和 Wine64 Windows x64 软件窗口以双轨 480 × 270 的 24 曝光工程复测。在 950 × 620 窗口确认停在第 9 帧、跳帧返回、播放和暂停。将高度改为 540 后点往返与导出。两个 ZIP 各有 46 张 PNG，逐帧对照轨道原图，两个平台的 PNG 字节相同，来源文件不变。修正矮窗口操作栏被裁切及测试未等待撤销队列的问题。
- Linux 桌面 1,384、共享界面 1,091、文档 467 项通过。Wine64 Windows 807 项通过，跳过 1 项目录符号链接。Android 宿主 3,629 项通过，跳过 33 项 ABR。Debug APK 构建、ZIP 完整性、149 组双平台 JNI、Android 符号、翻译和架构检查通过。原生 Windows、Android 真机与 GPU 未验证。

### 多轨关键帧绘画、另存和恢复

对照 Android 主分支 `a7c96e794` 的 `PaintViewModelAnimation.kt`、`PaintViewModelAnimationCels.kt`、`ReverieCoreAnimation.cpp` 与时间轴面板。桌面实现见 `64a166edb`。

- 主页与新建页均可直接进入一条绘画轨道，撤销不会回到初始化前。静态文档可以逐层翻页，也可启用图层动画。支持按轨定位、插入、复制、移动、删除、色标、末帧时长、自动与自定区间、帧率和项目播放。跨帧编辑记录可撤销和重做，整张画布变换覆盖所有关键帧。
- Android REVP 先预览，符合可编辑条件的作品可以编辑副本。桌面动画重开时校验播放头所在帧与图层快照，项目保存与自动恢复走 REVP。静态格式不接收多轨工程保存。图像导出使用当前时间点，GIF 和 PNG 序列遵循实际曝光。预算、文件保护、未支持节点见[桌面文档](../architecture/DESKTOP.md#多轨动画与工程副本)。
- Linux 与 Wine64 Windows x64 的 950 × 620 软件窗口打开 480 × 270 双轨样例。第 10 帧插入空白帧、落笔、撤销、重做、前进后退、另存后重开。每端 11 组画布比较通过，来源文件字节未变，原有 18 个关键帧像素未变，新增一个关键帧，两个副本内 25 张 PNG 的像素一致。
- Linux 桌面 1,405、共享界面 1,102、文档 474 项通过。Wine64 846 项通过，跳过 1 项目录符号链接。Android 宿主 3,636 项通过，跳过 33 项 ABR。Debug APK 构建及完整性、157 组双平台 JNI、Android 符号、架构与国际化检查通过。原生 Windows、真机及 GPU 待验。

### 自动建帧、按轨洋葱皮、批量编辑和循环段

- `b0712fc7f` 对照主分支的 `PaintViewModelAnimationCels.kt`、`PaintViewModelAnimationWorkflow.kt`、`PaintViewModelAnimationOnionSkin.kt`。有效笔画与拆帧共用一次撤销，取消和空笔画不改动曝光。支持手动建帧、固定参考轨、按时间或关键帧计算洋葱皮。滤镜、取色、透明度预览与正常保存分别核对。
- Linux 和 Wine64 Windows x64 在同一双轨工程上分别自动建帧和手动插帧。撤销后恢复原曝光，重做和重开后笔画不变。自动与手动两次保存的 25 张 PNG 字节一致。解除固定参考后画布等同于无参考对照。Linux 3,009 项、Wine64 873 项、Android 宿主 3,642 项通过，分别跳过 0、1、33 项。
- `953581d68` 对照 `PaintViewModelAnimation.kt` 与 `AnimationCycleModel.kt`，补齐单格清空、跨轨剪贴、多选位移和复制、波纹删除和时长、曝光调整、整段循环。Android 循环段模型移入 document-core。画廊、首页、最近作品和详情使用同一帧率及帧数信息。批量导入验证隐藏帧并支持中途取消。
- 两端实窗选中第 9 帧及第 11 帧，设置共播两次，批量复制后撤销，再另存、重开。原件和 18 个关键帧不变，资源内容为 `8,10,2`。单程 27 帧，往返导出 52 帧。两端各 52 张 PNG 逐帧匹配分轨原画，跨平台字节一致。
- Linux 桌面 1,447、共享界面 1,133、文档 481 项通过。Wine64 1,035 项通过，1 项目录符号链接受限。Android 宿主 3,657 项通过，跳过 33 项 ABR。Debug APK 完整性、架构、五语种、161 项桌面 JNI 和 Android 符号检查通过。原生 Windows、真机及 GPU 仍待验证。

### 补间绘制、传色和帧转图层

- `6cfee6d02` 对照 Android 的 `ReverieCoreInbetween.cpp` 和 `FramesToLayersOps.kt`。共用帧转图层规划。可指定补间目标和比例，从相邻画面为封闭区域传色。相邻关键帧顺移与插入成组撤销。无有效端点时桌面端拒绝顺移，已占用目标不被覆盖。
- Linux 与 Wine64 窗口均在第 9、11 帧之间生成第 10 帧，分别撤销、重做补间和帧转图层后另存 REVP 并重开。18 个原关键帧逐像素不变，13 张静态图层逐帧匹配，两个工程内 38 份 PNG 字节相同。传色另用原生引擎与桌面会话用例覆盖。
- Linux 桌面 1,463、共享界面 1,143、文档 481 项通过。Windows x64 的图层组蒙版文字用例在一次 Wine64 运行中失败，同版完整复跑 1,061 项通过，1 项目录符号链接受限。Android 宿主 3,663 项通过，跳过 33 项 ABR。五语、架构、164 项桌面 JNI、Android 符号和 Debug APK 完整性检查通过。原生 Windows 和真机仍待验。

### 桌面绘画过程录制和导出（`60b1be7ea`、`c472c8d26`）

- `DesktopTimelapseRecorder` 在引擎线程读取已提交画面，由独立队列写 JPEG 和带校验的索引。录制默认关闭。编辑中的草稿有独立租约，保存后按文件版本绑定，画廊复制和改名同步处理。单份记录上限 20,000 帧、4 GiB。录制与作品分开存储，外部复制工程不携带录制。
- Windows JDK 读不到文件键时，Wine64 创建子项会改变目录创建时间，导致旧的目录判断拒绝正常更新。桌面 JNI 以卷和文件索引识别目录与文件，拒绝重解析点。另将组蒙版状态切换放入独立快照，卡片交互和回弹跟随场景测试时钟。
- Linux 桌面 1,508 项、共享界面 1,156 项、共享文档 483 项通过。Windows JDK 和 DLL 在 Wine64 下验证 1,120 项，另两项因目录符号链接不可用跳过。Android 应用 2,969 项、界面 427 项、文档 274 项通过，另跳过 33 项。双桌面构建、JNI 符号、架构、五语和 Debug APK 检查通过。该批运行清单未包含 Lint，提交说明误列了这一项。之后补跑 `:app:lintDebug`，沿用现有基线通过，报告 2,861 条警告和 27 条提示。
- Linux 与 Wine64 窗口从同一份 Android 动画工程各画四笔，保存副本后重启，各自找回四张不同的画面。独立读取 480×270 的四张 PNG、16 帧 GIF，FFmpeg 完整解码 480×256 的 H.264 MP4，12 帧/秒，包括一秒定格。仍需原生 Windows 文件系统、Android 真机和长时间录制实测。

### 摄影机与动画视频（`d4433ccc5`）

- 对照 Android 的 AnimationCameraModel 与 AnimationExportModel。增加取景框、平移、缩放、旋转、增加、更新与删除关键帧。工程副本读写 `reverie.anim.camera`，与循环区间共存。镜头只作用于播放与导出。
- Linux 和 Wine64 打开 480 × 270 的 Android 双轨工程，24 个时间点加上区间重复和往返共 52 帧。两端的无损动画 WebP 每帧与原尺寸 PNG 序列的 RGBA 字节相同，帧长 125 毫秒。FFmpeg 解码两份 H.264 视频的像素摘要相同，480 × 256，8 帧/秒，6.5 秒。原工程字节未变。编辑副本插入第 5 个镜头并再次旋转，撤销、重做、保存和重开后，界面第 10 帧缩放 1.65，旋转 6.7 度。
- Linux 3,187 项通过。Wine64 1,208 项通过、2 项目录链接条件不满足。Android 3,681 项通过、33 项跳过，Debug 包完整性、五语、架构、Android 双 ABI 与 168 项桌面 JNI 检查通过。视频暂时无声，原生 Windows 与 Android 真机待核对。

### 前后景与时间轴素材（`01d2dfe02`）

- 从带两条绘画轨的 Android 工程编辑副本，在 Linux 和 Wine64 的 950 × 620 窗口分别导入 52 帧 H.264 MP4 和 52 帧动画 WebP，检查撤销、重做、前后景、色标、额外绘画和重开。两端的 104 个导入帧逐帧一致。WebP 与原图像素相同。480 × 256 视频在 480 × 270 画布垂直居中，对照 FFmpeg 解码，逐帧平均通道绝对误差约为 0.77–1.11。原工程字节未变。
- Linux 3,237 项、Wine64 1,258 项、Android 3,694 项通过。Wine64 两项依赖符号链接，Android 跳过 33 项。173 项桌面 JNI 接口及双 ABI、架构、五语和 Debug APK 检查通过。只接收非分片单视频流 MP4，最多 300 帧。

### 分镜、辅助层与分轨删除（`76ad4b16d`）

- 主分支 `PaintViewModelLayers.removeLayer` 在动画模式下区分删除当前画面和请求删除整轨。普通绘画层、新建到组外的画层、分镜主轨、前后景、长曝光和末键都分别验证。保留 Android 的分镜字幕、帧映射、图层绑定、布局及帧率资产。字幕编解码由两端共用。
- Linux 与 Wine64 窗口从 Android 风格的 480 × 270 双轨样例导入六条中英字幕，拆句并继续编辑，删除一镜、撤销，在第三格画星星，再导出和另存。原文件字节不变。两份副本均有七个镜头且只有第三格含星星，字幕与七格像素跨端一致。对每个平台，保存与重开、前进后退的同帧画布像素差为零。四格横版和六格竖版 A4 PDF 均有两页，独立渲染并提取了中英文字。
- Linux 3,306 项通过，Wine64 共 1,329 项，其中两项符号链接前置条件不满足，零失败。Android 应用及共享测试 3,722 项通过，跳过 33 项。176 个桌面 JNI 接口、Android 双 ABI、架构、五语、Debug APK 完整性检查通过。两批共享修改合跑 Android Lint 通过，项目基线外 2,861 个警告、27 个提示。尚未验证原生 Windows、Android 真机和物理笔设备。

### 音轨、图层运动与动画视图（`44df47d21`、`a26dbfdb9`）

- Linux 与 Wine64 从同一份 Android 工程导入两段测试音频，在第 9 帧放置第二段并调低音量，保存 REVP 后重启。两端交换工程并导出同一份时间表时，WAV 逐字节相同。不同平台按同一屏幕坐标点击音量条，实际浮点值略有差异。
- 50% 导出的 MOV 均为 240 × 128、24 帧、3 秒，FFmpeg 可完整解码。两端的 44.1 kHz 立体声 PCM 各自与同一工程的 WAV 一致。核对了多轨、翻书、摄影表选中状态。扬声器和驱动延迟仍待实体设备复测。

### 画布与数位板（`346f2315b`、`4f32fe696`）

- Linux 与 Windows x64 运行时在 2 GiB 最大堆参数下新建 4608 × 4096、六层作品。五次不同压力的圆笔点分别覆盖 208、408、692、1044 和 1484 个像素。笔压值由测试给引擎。撤销和重做后保存为 REVP、ORA，交换两端的文件重新打开，含背景的逐层像素摘要一致。Linux 另以 4 GiB 堆运行 65 项容量及相关编辑测试。
- Windows 在画布设置里依次选择自动、WinTab 与 Windows Ink，正常退出再开后仍为 Windows Ink。鼠标划过原始试笔区没有留下笔迹。测试环境 Wine64 的窗口和 DPI 检查通过，缺少 `GetPointerPenInfo`。原生笔消息与触控转发使用独立合成消息测试。
- Xorg 虚拟数位笔在 1× 和 2× 下经 JNI、AWT 和 Compose 画布实测 36 笔，包含原地按下、设备重连、同位置鼠标切换及触控，均正常抬起。仅当本次主键按下对应的 XI2 设备、绝对坐标及更新后的压力都能确认时才补读。响应晚到时沿用原有处理。单独订阅从设备的按下事件会触发隐式抓取，影响并行观察者，因此使用异步查询。

### 可编辑描边与动画工程

- 从同一份带时间轴的 Android 工程开始，在 Linux 新建描边图层并绘制，改为黄色、18 像素、居中、70% 不透明度。撤销后恢复为 100%，重做后完整截图与撤销前逐字节相同。
- Windows x64 运行时在 Wine64 下打开 Linux 保存的 REVP，核对图层行、颜色、位置和不透明度。第 9 帧可见的 528 × 296 画布区域与 Linux 保存前逐像素相同。此项不检查两端系统字体或实体设备。
- 只有运动键且没有栅格键的工程以前会在计算加载进度时除零。此类文档将图层载入作为一个进度单位，已有栅格键的工程继续按键报告进度。

### Windows 数位板窗口与输入线程

- AWT 的事件分派线程和 Win32 窗口线程不同。用同一虚拟数位笔在 Wine 10 上对照测试，前者打开 WinTab 时能查询到设备却收不到压力包。把驱动、上下文和读取放到后者后，控件能收到压力。窗口只持有当前读取器与待切换的读取器。切换时用注册的窗口消息唤醒窗口线程，避免 AWT 过滤 `WM_NULL`。桌面端只传递有时效的压力样本。
- 在 Compose 1.11.1 与 Skiko 0.144.6 上，`windowHandle` 对应父窗口。选择覆盖整个内容区的唯一可见 SkiaLayer，Windows Ink 和触控监听其 `contentHandle`，WinTab 使用所属顶层窗口。不能唯一确定时沿用原句柄。三者均使用画布客户区的设备像素，Linux 不改变句柄选择。
- 在 1× 和 2× 缩放下，自动模式和 WinTab 经虚拟笔、Wine 的 Wintab32、JNI、AWT 和 Compose 画布各收到 6 个预期样本。在同一进程中切换到缺少 Windows Ink 接口的环境会保留鼠标输入，切回自动或 WinTab 并失焦重连后，笔压正常恢复。此结果不涵盖实体驱动和 Windows Ink 硬件。
- 快速轻点 13 ms，故意让 AWT 线程晚约 30 ms 处理。旧路径把同批的 0.405 与抬笔 0 一起清掉，画布收到鼠标满压。保留有时间顺序的区间后，1×、2× 下各跑 6 轮，能使用 WinTab 的 5 轮都收到 0.405。随后在相同位置按鼠标均识别为鼠标。原生 Windows Ink 驱动与实体笔仍需实测。

- 在 WinTab 合成回放中，同批收到间隔 13 ms 的按下、抬起时仍能读取原始压力。以 250 Hz 快速书写并延迟读取，12 个有效样本均能按时间匹配。同批内按下和抬起时标相同时不推断先后。覆盖 32 位时钟回绕、截短记录、旧驱动回退，以及 Windows Ink 在接触中间丢失压力字段和快速连点。真实设备仍需分别验证两种协议。

- 在隔离 Xorg 虚拟笔和 Wine64 的 WinTab 中确认驱动接受 `PK_TIME`。100%、125%、200% 的 12 个场景均通过。150% 首轮四个场景有两个未通过，部分事件超过 64 ms 才被处理，复测四个场景通过。复测与其余三档的 320 次数位笔及 16 次鼠标回调逐点匹配。另测快速折返经过相同坐标，带时间戳的两个等距点按事件时差选择，100 组折返及 1,800 组同位置双击通过。仍需真实 Windows 和多屏验证。

### 作品原件与画廊

- 从「设置 → 同步与备份 → 作品原件」选择一个已保存的 REVP，确认来源、大小和新备份路径，再选择备份并提取到空目录。Linux 和 Wine64 的两个窗口都成功，两个新文件与原来的 29,413 字节逐字节相同。
- 桌面画廊的独立索引最多记录 2,048 个作品路径。核对旧设置迁移、画集封面、索引满后打开未登记的作品、损坏保护和退出保存。退回旧版时需从磁盘重新打开迁移后的作品，原件路径没有改变。
- 在 Linux 覆盖原件、提取目录和索引指向符号链接的情况。Wine 可能报告链接创建成功却没有创建目录项，遇到这一情况仅跳过需要真实符号链接的用例。

### ABR 预设与便携版笔尖

- 对照 Android 的 `AbrParser`、`AbrPresetConverter`、`AbrSnapshotBuilder`。共享解码器读取描述符与采样数据，Android 保留自己的资源库和快照，桌面普通版将能表示的参数保存到笔尖库。Linux 可选 Krita 后端仍需单独验证。
- 合成样本来自 `DesktopAbrFixture.guiProof()`，包括一个斜椭圆和两个引用同一张图的预设。后两支设置为 0°、间距 12% 和 90°、间距 150%。分别在 Linux 与 Wine64 中解压便携包，使用包内 JRE 和库打开窗口。首页拖入、确认、新建 2048 × 2048 画布，每支点一次、拖一次。撤销最后一笔再重做，另存 REVP，正常关闭后重开工程和笔尖库。
- 两端均得到六笔，重开保留末支的选择、36 px 直径和笔尖参数。首次并行操作时 Linux 的 AWT 事件缺少第三条线的一个移动点。给拖动采样间增加 75 ms 间隔后，对照窗口收到的坐标，验证两端绘画层的 RGBA 完全一致，重做、保存与重开后的画布区域也相同。鼠标测试不能代替真实数位板或外部 ABR 套装的测试。
- Linux 桌面及 Android 宿主共 7,469 项通过，缺外部样本和可选引擎跳过 35 项。Wine64 运行 2,406 项通过，符号链接和可选引擎跳过 6 项。默认 RevoUI 依赖通过 Android 编译、Lint、Debug 打包及压缩数据检查，桌面两种原生库均核对 190 个 JNI 接口。

### 便携版 ABR 动态

- 用 `DesktopAbrFixture.ribbon()` 生成一个只按压力改变圆度的 ABR。正式画布依次输入四档压力，核对起点和终点的实际笔迹厚度。保存偏好并在新会话里重开后，通过 Compose 手写笔事件在试画板重放，逐像素核对透明度。
- 用 `DesktopAbrFixture.variation()` 检查随机翻转、压力散布、每步数量和五种抖动。对照不分包与分包、镜像与原笔迹、裁切后的选区边缘和试画板。用旧版原生库比对 128 组合成笔迹，原有笔尖的输出一致。
- 真实笔尖贴图、涂抹混合器和第三方压力曲线仍需分别核对。散布数量与笔径都很大的画笔有额外计算开销。

### 大画布与斜线预览（`214162a3f`）

- 将便携包解压到空目录，用各自的 JRE 启动，只加载包内的库。分别对横竖两种 8192 × 129 长条和三种正方形画布做右下角预览、取消、提交、撤销和重做。逐层增加到上限，确认再加一层会被拒绝，原笔迹仍然可读。拒绝单边 8193 像素的输入。
- 下表为没有蒙版和额外关键帧的新文档测得的总层数，计入底纸。两个平台在相同堆参数下结果相同。自动选择的堆大小受操作系统、物理内存和 JVM 影响。

| 最大堆参数 | 8192 × 129 或 129 × 8192 | 4096 × 4096 | 6144 × 6144 | 8192 × 8192 |
|---|---:|---:|---:|---:|
| 512 MiB | 63 | 无法新建 | 无法新建 | 无法新建 |
| 1 GiB | 127 | 5 | 无法新建 | 无法新建 |
| 2 GiB | 128 | 15 | 4 | 无法新建 |
| 4 GiB | 128 | 32 | 13 | 5 |

- 在 4096 × 4096 画布上拖动 4 像素宽的半透明直线，终点逐帧上移 5 像素。Linux 单次五帧测试中，原生重绘的单线程平均 CPU 时间从 272.5 ms 降至 7.54 ms。每帧经 JNI 读取的瓦片均值从 64 降至 30.2。计时不含事件分发、GPU 和窗口合成。另用固定种子在 160 张画布上绘制 480 笔，核对 1,409 帧局部更新与整帧重绘的结果。新旧原生库在 Windows 与 Linux 上的四份校验记录相同。

### ABR 工作台、矢量修线和重启恢复（`52ef8ec12`、`846e3d9c1`、`521a71e9e`）

- 分别导入 `Pens.abr` 与 `Ink.abr` 中名为「1」的预设，显示为 `Pens_1`、`Ink_1`。重新导入仍保留原笔刷调整过的散布。
- 在工作台打开期间读取笔尖库。将轻压大小下限从 20% 改成 45%，大小抖动设为 20%，打开随笔画转向及随机垂直翻转，再将双轴散布改为 37%，每次盖印 4 个并开启压感散布。每次写入后都核对 CRC 和笔尖蒙版。重启后读到的整个库和最后一次后台写入相同。
- 在 2048 × 2048 画布上落一个点，再画一条折线。执行撤销、重做、保存和重开。首次并行运行时 Linux 少分发一次鼠标移动。首段停留约 350 ms 的另一轮只保留了点。改成落笔 120 ms 后移动，之后每 270 ms 移动一次，核对两边输入坐标一致，工程里的 5 张 PNG 逐字节相同。该样本使用程序生成的 ABR，外部画笔包仍需单独验证。
- 在矢量图层上画交叉线，试用橡皮、调宽、连接、撤销及重做，保存再开后继续改线。Windows 和 Linux 工程各含 4 条笔迹、106 个点和 62 个局部图像块。去掉笔迹时间差后，线稿数据和 6 张 PNG 一致。
- 分别选中 3 支 ABR 预设，每支点按和拖动各一次。检查库的选中项、笔尖蒙版和参数，比较撤销、恢复、保存和重启后的内容区。两端各有 6 笔，工程里的 5 张 PNG 相同。

### 数位板输入与诊断（`4c94af880`、`4b67c5059`）

- 取消 WinTab 接触时，重置已交给 AWT 但尚未匹配的压力。自动模式只清理转发过的 WinTab 接触，保留 Windows Ink 的后续笔画。在 Wine64 下用 Win32 窗口回放检查快速折返、取消、切换和抬笔后紧接着的鼠标按下。
- 每组输入包含一笔由轻到重再减轻的线条、短触、同位置的普通鼠标点击和快速拖动。诊断报告只列出当前协议收到的正压力包和匹配事件的数量与压力范围。每一阶段都与交给 `CanvasInput` 的实际压力核对。失焦后切回原窗口继续累计，切换协议清空。
- 用 Wine64 的 Wintab32 接收独立 Xorg 虚拟数位笔输入。每档缩放下分别测自动、手动 WinTab、隐藏再聚焦、切回自动。100%、125%、150% 和 200% 下的 352 个窗口事件与画布回调对应，其中 336 个笔事件的压力都匹配，16 个普通鼠标点击均未带入上一笔压力。每组最低压力 0.12，最高 0.96。快速段每 8 ms 移动一次。这里没有测试实体 Windows Ink 笔。
- Linux 直接通过 XInput2 接收输入。100% 和 200% 缩放下，以 22 ms 为间隔回放快速拖动。按下时的即时读取也能提供压力，匹配到指针事件的次数可以超过收到的移动压力包数。
- Linux 在 200% 缩放下以 22 ms 间隔快划有两次异常。并行测试时末尾一个事件延迟 89 ms，超过 64 ms 匹配窗口，画布保留 0.90，未更新为 0.96。在单独回放的首轮快划中，一个移动点在 AWT 回调前合并，两个回调沿用了 0.18。重新聚焦后同一路径通过。随后在相同 22 ms 间隔下重跑，四组共 88 个事件均匹配，未能稳定复现。保留现有时效限制，后续需在真实 X11 与 XWayland 设备上核对输入延迟和采样时序。
- 原生 Windows 仍需将实体笔分别设置为 Windows Ink 与 WinTab，在系统缩放和多显示器切换后复测。在协议试笔区从轻到重划线，记录诊断报告里的读取器、状态和两行压力范围。如果压力始终只有一个值，附上驱动测试区的对照结果。

### 便携包启动和测试环境

- 在 Linux 与 Wine64 上分别用解压目录里的启动器打开 `墨迹 预览 01.revp`，确认标题、图层和笔迹。关闭窗口后核对原文件 SHA-256 不变。Linux 的虚拟显示器走软件渲染。
- 本次 Wine 环境默认运行 `javaw.exe` 时没有出现窗口。用同目录的控制台 Java 复查，在初始化工作区前遇到 `GetAdaptersAddresses` 错误 13。仅为隔离测试进程设置 `-Djava.net.preferIPv4Stack=true` 后，正常打开和关闭。Windows 发行包没有修改全局网络偏好。
- 合并回归中，Android 宿主和 Linux 共 7,845 项通过，35 项按条件跳过。Windows 的 388 个测试类在 Wine64 上首轮运行到 470 秒上限，期间摄影表展开后的一次断言未找到 `Wash`。保留出错类之前已完成的 2,570 项，从该类起重跑余下 158 项。按用例名去重后共 2,722 项通过，6 项因可选引擎或符号链接条件跳过。单独重复摄影表和时间轴分组测试 12 轮，48 次都通过，未稳定复现首轮问题。
- Android 完成 Debug 编译、压缩包与签名校验，Lint 按现有基线通过。两种桌面原生库各核对 199 个 JNI 签名、运行依赖和打包内容。本轮没有覆盖 Android 真机安装和桌面端硬件加速。

### 便携版笔刷、蒙版与跨端回归（2026-12-31，至 `6714dc320`）

**笔刷迁移**

- 便携版按需解码 ABR 选中的预设，主笔尖、副笔尖和图案资源一起解析。工作台可搜索、勾选导入或批量删除，按剩余名额限制选择。桌面之间用带笔尖记录的 `.revquill` 还原参数，Android 可读取包内的像素 KPP。两种绘画引擎对部分动态参数的解释仍有差异。
- 分别在 Linux、Windows 便携包和 Linux 回程中导出同一组 7 支测试笔刷。用 Android 宿主导入器逐包读取，在 4 个素材名已被其他图片占用的目录中连续导入 3 次。重置、重启后复核 21 支笔刷、36 处素材引用和 4 张原图。共享 KPP 解析器对 268 个内置预设读出的预设文本和版本与迁移前一致。

**绘画与工程**

- 两端实际启动器分别打开中文文件名的 512 × 280、360 DPI 工程。在独立虚拟显示器内用鼠标画第 8 笔，按 Ctrl+Z、Ctrl+Shift+Z 和 Ctrl+S 后退出。撤销时画布区域恢复原像素，重做、保存后保留新笔迹。两端再分别重开两份文件，4 次读回的预览、图层、蒙版、图案图块和局部选区均通过检查。Windows 验证使用 Wine64、内置 JRE 和测试进程专用的 IPv4 参数。
- 映射盘能读取文件却无法列出父目录时，原先会把 REVP 报为损坏。在 Wine 的 C 盘和映射盘各检查中文、英文路径。新增的 Linux 测试还覆盖符号链接和等长同时间替换，原件身份变化时拒绝继续。
- 7 笔样本在两端往返，3 份 PNG 哈希相同。REVP、ORA 重开后栅格化图案、应用蒙版、撤销两步并重做，逐次渲染无像素差异。忽略 ORA 扩展属性的阅读器会丢失蒙版效果。单独在副本中栅格化并应用蒙版后，按标准图层顺序合成可还原样本成图。

**容量与输入**

两端分别用内置运行时设置 1、2、4 GiB 的 JVM 最大堆，比较新建页和原生后端允许的图层数。表内的 0 指这组预算下拒绝创建。测试覆盖最后一个可分配图层、越界拒绝、蒙版占用、缩小画布、撤销和重做。4096 × 4096 的单个 RGBA 平面占用 64 MiB，整张作品的上限随预算和尺寸变化。

| 画布 | 1 GiB | 2 GiB | 4 GiB |
| --- | ---: | ---: | ---: |
| 4096 × 4096 | 5 | 15 | 32 |
| 4608 × 4096 | 4 | 13 | 28 |
| 4961 × 7016 | 0 | 5 | 14 |
| 8192 × 8192 | 0 | 0 | 5 |

- WinTab 虚拟笔回放覆盖 100%、125%、150%、200%、250%、300% 和 400% 缩放、切换协议、重新聚焦、轻点、快速拖动与抬笔后的鼠标输入。最终包的 610 个回调中，100% 缩放时有一次约 13 毫秒的快速轻点未获得压力，回退为鼠标满压。相同缩放独立复测 3 轮，264 个回调均匹配。Windows 原生输入模块在 Wine64 下另有 210 项检查，含合成的 Windows Ink 事件。仍需原生 Windows 真机与不同厂商驱动验证。
- Linux 的 XInput 2 通过虚拟笔在 100% 和 200% 缩放下验证。一次并行负载中，延迟 22 毫秒的快速拖动点沿用了 0.54，预期为 0.66，后续压力和抬笔正常。6 轮复测的 512 个回调、4 轮笔画中途人为停顿 29 毫秒的 351 个回调均未复现，仍保留为待跟踪项。

**构建与检查**

- 按每个 Gradle 测试任务最后一次执行计数，Linux 桌面与 Android 宿主合计 7,988 项通过，35 项按条件跳过。Windows 便携包在 Wine64 下执行 620 个测试类，4,057 项通过，11 项因可选 Krita 库和符号链接条件跳过。两组有重叠，不能相加作为独立用例数。
- Android Debug 编译、打包、签名和压缩包完整性检查通过。Lint 沿用现有基线，仍有已有告警。架构、多语言、Android 两个 ABI 的原生符号和 JNI 对账通过。桌面两端的 199 个 JNI 签名、描述符和导出均通过检查。未覆盖 Android 真机、实体数位板和硬件 GPU。

### 便携版工厂笔刷与跨端交换（2027-01-01，至 `bbae7f5d9`）

**数位板与资源导入**

- 移植 Rayytra 的 [#392](https://github.com/LanRhyme/ReveriePaint/pull/392)（`8e18d797c`），修复部分 WinTab 驱动对空指针写入导致的新建画布崩溃。后续 `c60adebbd` 把系统上下文、压力轴和时间戳能力都改为单次带缓冲区的查询。贡献者在 Windows 11 和 VEIKK VK1060Pro 上验证过原补丁，适配后的版本在 Wine64 用模拟驱动复核。
- ABR 的描述符解析限制递归深度和总项目数。Android 对缺失或冲突的笔尖、图案标识避免绑定错误资源，处理重复的长中文名时为序号和扩展名预留空间。在 96 MiB JVM 堆下验证了 8,192 × 8,192 的 8 位和 16 位原始及 PackBits 笔尖、原始图案，逐像素复核导出数据。

**笔刷库与试画**

- Android 和桌面通过 `document-core` 共用 KPP 参数及内嵌素材读写。便携版从同一份 268 支 KPP 中构建 165 支像素、4 支圆头马克笔和 38 支颜色涂抹预设，共用 380 份素材。内置库按需加载，不占 64 个自定义笔尖名额。
- 独立的笔迹预览、工作台试画板和画布使用对应的笔刷响应。覆盖多帧 GIH、主副笔尖、纸纹、擦除与混合模式、压感曲线、单笔防抖和快捷滑块。颜色涂抹支持拖色、取色和叠加取样，大半径取色采用有限采样。厚度贴图、颜色涂抹叠加双重笔尖，以及未转换的其他引擎仍有限制。
- 通过桌面会话逐支落笔并复核撤销和重做。比较 38 支湿画笔连续绘制与每个采样点刷新预览的结果，像素一致。给普通图片笔尖单独修改输入设置后仍保留原笔径和平方根透明度响应。

**交换与核验**

- 桌面可读写 `.revquill`，也可从 `.kpp`、`.bundle` 和 `.zip` 选择可转换的笔刷。Android 重新导出时校验预设和素材，保留未改动的桌面记录。输入设置以清单为准。对 207 支内置笔刷分别验证直接回传、重启和同名导入后的回传，比较设置和素材。这里核验的是数据往返，不能由此推断两个引擎的画面逐像素相同。
- 至 `9e32f81b2` 的便携包各运行 623 个测试类。Linux 通过 4,115 项、跳过 2 项，Windows 包在 Wine64 通过 4,106 项、跳过 11 项。后续 `bbae7f5d9` 的相关桌面和 Android 测试通过 1,326 项、跳过 2 项。两端均核对 200 个 JNI 接口。未覆盖实体手写笔及可选 Krita 运行库。

### 数位笔倾角与笔刷动态（2027-01-01）

- WinTab、Windows Ink 和 Linux XInput2 会把倾角与对应的压力包一起交给画布。Linux 原地点按时，只有设备、坐标与压力都匹配，才会补读同一次落笔的倾角。笔迹平滑、辅助线、快速形状、矢量笔迹和试画也传递倾角。鼠标或没有倾角的设备沿用普通笔刷响应。
- 便携版支持从 ABR 和 KPP 读取倾角动态，在工作台中编辑大小、圆度、透明度、流量与旋转的响应。工厂预设中 19 支使用了 25 条倾角曲线。复核 207 支笔刷和 358 个交换文件，覆盖 Android 直接回传、重启和同名导入后回传。
- 用五轴虚拟数位笔穿过便携包的系统输入、Compose 画布与原生笔刷，逐点对照压感、倾角和渲染透明度。Linux 在 100% 和 200% 缩放下复现并修复了原地点按丢失倾角的问题。Wine64 下的 WinTab 覆盖 100%、125%、150% 和 200% 缩放、协议切换与重新聚焦。快速移动可能在到达 AWT 前被合并。Windows Ink 只做了原生接口模拟测试，仍需原生 Windows 和实体设备复核。

### 运笔响应和笔刷交换（2027-01-01）

- `3a290a1ea` 的便携包分别运行 625 个测试类。Linux 通过 4,146 项、跳过 2 项，Windows 包在 Wine64 下通过 4,137 项、跳过 11 项。跳过项包括依赖可选 Krita 运行库的测试。
- `6a2a8341a` 提取了 Android 和桌面共用的速度计算。便携画布与试画板使用同一条输入路径计算笔速，并按距离、印点数、时间或每笔随机值调整笔刷参数。按实际样本间隔在绘画会话中复核三支墨线笔，快画比慢画细。仍需实体数位板复核。
- 在工厂笔刷中核对 9 支预设使用的 10 条运笔曲线。通过实际会话逐支绘制 207 支笔刷并复核撤销和重做。通过 Android 直接、恢复默认和同名导入后回传，每次核对 207 份设置和 358 个文件。对比 KPP 的曲线、强度、渐隐长度、循环周期及素材。便携版实现默认的相乘模式，其他混合方式与复杂抖动仍可能有差异。

### 笔尾擦除与运笔设置（2027-01-01）

- `6aef7feec` 在动态曲线页编辑运笔输入和循环区间。复核宽、窄面板上的输入切换、已有曲线回显和重置。
- `25dd8b337` 让主画布和试画板临时使用独立橡皮擦。复核首包迟到、压感中断、跨笔切换、长按取色设置及试画板像素。Linux 原生测试包括带和不带 XCB 开发头文件的构建。Windows 原生笔与触控测试分别通过 543 和 615 项检查。
- 在隔离 Xorg 中提供独立笔尖和笔尾，加载便携 ZIP 内的 JRE、应用和原生库。每轮依次用笔尾拖动和轻点、鼠标在同一位置点击、笔尖连续快划，确认实际落笔工具且保持工具栏选中画笔。Linux XInput2 在 100% 和 200% 缩放下完成 4 轮，WinTab 在 Wine64 下以 100%、125%、150% 和 200% 完成 16 轮。共 80 次按下和抬起，440 个输入点的压感、倾角和笔刷像素核对通过。Windows Ink 尚需真机复核。

### 绘画设置、菜单和笔杆旋转（2027-01-01）

- `7773cac43` 复核 #394。画布内从齿轮菜单依次切换四种快捷滑块，截取滑块范围比对实际渲染。切回原样式后图像一致，当前数值和预览状态不变。首页设置显示选中的选项，没有单独的滑块预览。
- `990eb8a11` 修复 #395。在 Compose 的资源副本里处理格式参数紧随的双百分号，Android 原始模板保留系统所需的转义。用两端实际资源格式化函数检查五种语言、每种六个模板。笔刷名含有连续百分号时仍原样显示。
- `28ab76122` 修复关闭动效时工具菜单在首帧仍为关闭状态的问题。修改前在 13 轮操作中漏点一次。修改后用原点击节奏连续执行 45 轮，窄屏与宽屏下的选区操作都通过。
- `68ea46469`、`5ed004cdb` 接入笔杆旋转和法线贴图编辑。检查 WinTab 与 Windows Ink 的有效位、轴单位、角度范围，以及倾角为零时的旋转、跨 ±180° 重绘、KPP 动态、笔尖光标和试画。Wine 与虚拟设备不能证明真实硬件报告了旋转轴，仍需用支持笔杆旋转的设备复核。

### 界面停顿时的短按（2027-01-01）

- 旧版 Windows 便携包在 100% 缩放时复现一次笔尾短按变成普通笔尖。驱动记录的接触持续 14 毫秒，界面收到按下事件时已过去 69 毫秒，超过原有的 64 毫秒窗口。
- 仅对能证实时间和先后顺序的按下、抬起组合延长保留时间。持续接触、取消、缺失时间戳、逆序事件和超时数据仍使用原有处理。补测时先在旧实现复现 3 项原生失败和 2 项 Kotlin 失败，修改后 Windows 原生 560 项检查和 Kotlin 43 项测试通过。
- 用新便携包的运行时和动态库在 Wine 上重放 WinTab 数据。100%、125%、150%、200% 各执行自动、指定 WinTab、重新聚焦、切回自动四组操作，分别让界面停顿 29、69、83、95 毫秒。16 组都正确识别笔尾点按、同点鼠标点击和随后笔尖笔画，实际事件延时 32–97 毫秒，352 对窗口事件和画布回调相符。Linux XInput2 在 100%、200% 下的 88 对事件也相符。Windows Ink 的延时场景由原生消息测试覆盖，尚未连接实体数位板。

### 速写笔刷（2027-01-01）

- 在便携版提取 13 支 `sketchbrush`，连同此前的笔刷共 226 支。用实际桌面会话逐支绘制，全部改变画布像素。撤销、重做、再次撤销均与对应快照逐像素一致。
- 测试笔尖蒙版、线宽、概率、偏移、连接方式、随机着色和批次拆分。超过 8,192 个输入点后检查旧点过期和新连线。另用顺序查找核对 22,428 次邻域查询，覆盖重合点、重复绕回、负坐标、边界和哈希冲突。地址、泄漏与未定义行为检查均通过。
- 分别测试 Android 导入后直接导出、重置后导出、同名冲突后导出。每次回传的 226 份桌面设置、输入和滑块配置及 379 个文件均与原件一致。核对全部 451 条启用的压感曲线、25 条倾角曲线和 10 条运笔曲线。逐支对照 13 支速写的 14 个参数。Android 侧使用导入导出代码和宿主测试，未在真机上比对笔迹。
- 当前验证覆盖可逆编辑和文件互通。速写连接使用有界历史，随机序列与 Krita 不同。大笔径、对称和高采样率下仍需在实体数位板上复核帧时与密集笔画表现。

### 排线笔刷和速写硬边线宽（2027-01-01）

- 对照 Android 内置的 8 支 `hatchingbrush` 和 Krita 的排线实现，检查画布原点、分档间距、交叉角度、压感和副色。工作台可输入小数间距，单独重置排线样式时保留颜色页的副色背景和压感配置。
- 硬边线两侧都通过像素中心时，原实现会多覆盖一个像素。对横竖排线累加一个周期的覆盖率，修复前 540 组中有 126 组偏差，改用半开区间后全部通过。速写硬边端点按线宽奇偶对齐，横竖方向、四种起点、1 到 16 px 与两种抗锯齿模式共 256 组，旧库有 30 组偏差，新库全部通过。
- 实际桌面会话中 234 支内置笔刷均能绘制。每笔绘制、撤销、重做及再次撤销后，快照均符合预期。排线还覆盖了镜像、拆分批次、跨印点衔接、交叉阈值、压感和倾角同时启用，以及错误输入不改变像素。
- 用 Android 宿主导入并分别执行直接导出、重置后导出、同名冲突后导出。每次回传的 234 份笔刷记录与输入配置、389 个文件均和原件一致。比较 462 条启用的压感曲线、25 条倾角曲线、10 条运笔曲线及每支排线的 15 项参数。实体设备的触感、斜线边缘和随机交叉分布仍需另行对照。

### Windows 界面停顿前后分批到达的笔尾点按（2027-01-01）

- 在 Wine 回放中，定时器先取走了压力为 0.405 的笔尾按下事件，界面随后停顿 96 毫秒。下一批抬笔超过 64 毫秒后被丢弃，导致画布把点按当成普通画笔。将定时器固定在按下后触发，旧版在 82 毫秒下也能复现。
- WinTab 驱动时钟、线程间队列和 Windows Ink 各自只记录上次交付的最后一个有效压力时间。下一批的首个抬笔可与它配对，空轮询保留记录。未计时的输入、取消、截断和时钟倒退都不能构成短按。
- 修复前三个原生用例失败，修复后 Windows 579 项、Linux XInput2 队列测试通过。用 Windows 便携包及外置诊断程序，在 100%、125%、150%、200% 下各模拟 82、91、96、104 毫秒停顿。16 次点按均保留笔尾和压感，随后的鼠标均无压感。350 个 AWT 事件与回调逐个匹配，其中 100% 最后一组快划到达 AWT 时合并了两个移动点。
- 另一次便携版回放中，WinTab 从采样到交付用了 9 毫秒，13 毫秒的点按又有一次未匹配。将模拟主键时间向后移 8 毫秒，复现了采样和事件相差 10 毫秒且早于抬笔的情况。只对单一 WinTab 输入、同一逻辑像素、无歧义且抬笔前的延迟主键按下允许最多 16 毫秒时差。两项 Kotlin 测试从失败转为通过。同样四档缩放和停顿下增加这份时差后，16 次点按及后续鼠标点击均匹配。还需真实 Windows 驱动验证。

- 重打包后不加诊断代码重放，Windows 16 组、351 个回调匹配，125% 的一组快划在 AWT 合并了一个移动点。Linux XInput2 的 4 组、88 个回调匹配。两端均覆盖了重新聚焦、笔尾点按、同位置鼠标和快速划线，Windows 同时覆盖自动模式及手动切换 WinTab。

### 曲线笔刷与旧预设兼容（2027-01-01）

- 移植 `Curve_curvy`、`Curve_ink`、`Curve_recurvy`、`Curve_smooth` 和 `v)_Sketching-3_Leaky`。用 Krita 的采样顺序和控制点取法绘制曲线。用独立的 de Casteljau 算法对照 8,492 条曲线、261,395 段折线，在这批样本中节点最大误差为 0.00007 像素，弦偏差约 0.25 像素。很粗的笔迹和高倍对称会限制细分次数，仍需对照实体数位笔上的效果。
- 工作台实际点击验证采样点数、曲线不透明度、平滑、主笔迹和重置，重置保留传感器强度。桌面会话用全部 239 支笔刷逐笔绘制，撤销、重做、再次撤销均逐像素匹配。另测分段和连续采样、镜像、压力响应、损坏记录与无效组合。
- 以 `curve` 为引擎名的早期 KPP 在读取时可能误用旧笔尖尺寸或被拒绝。共用的笔径读取改为先解析正式引擎名，再读取 `Curve/lineWidth`。桌面导入、存盘、重启后再导出，移除扩展记录后仍可从标准 KPP 还原。两项失败用例修复后连同其余 30 项通过。
- 桌面精确记录使用 RPT17，交换清单版本 11。Android 宿主导入后分别直接导出、重置后导出和处理同名冲突后导出，三组各 239 份记录、239 份输入配置和 395 个文件全部一致。校验 466 条压力曲线、25 条倾角曲线、10 条运笔曲线和 5 支曲线笔刷的几何参数与强度。

### 在所有组上方盖印可见图层（2027-01-01）

- 对照主分支 `768a18c4a`。桌面端两种盖印指令都在根节点顶部新建独立图层。选中位置、父组锁定和剪贴关系只影响原分支的编辑，不影响盖印。新增填充层和滤镜层仍遵守原来的插入规则。
- 图层菜单、齿轮面板和快捷键共用容量和操作状态检查。Linux 上验证嵌套组、隐藏组、锁定、剪贴、调整图层、撤销重做和图层上限，修复前失败的 5 项均通过。Android 保持原有菜单默认值和预编译库。

- 使用含曲线笔刷和盖印的安装包运行 647 个测试类。Linux 通过 4,307 项、跳过 2 项，Windows 包在 Wine 中通过 4,298 项、跳过 11 项。另用模拟笔输入检查 Windows 的自动选择和 WinTab 以及 Linux 的 XInput2，覆盖失焦、短触和橡皮擦。实体笔和原生 Windows 驱动仍需复核。

### 自由变换、参考点与数值设置（2027-01-01）

- 对照主分支 `459acc4fe`。Android 和桌面共用拖动几何、修饰键和数值设置。拖边角默认固定对边或对角，Alt 改用参考点，Shift 临时切换等比或按 15° 步进旋转。Ctrl 拖边斜切，拖角扭曲，Ctrl、Alt、Shift 同按拖角透视。
- 移动参考点本身不重算像素。保持指针静止切换组合键时，从按下瞬间的几何状态重算。取消还原原选区和内容，完成后整次操作只占一次撤销。
- 桌面同层复制按仿射四边形采样，支持镜像和斜切。透视四边形和网格仍由各自的变换路径处理，不用于同层复制。Android 沿用已有原生库。
- 覆盖缩放临界值、双侧修饰键、切换焦点、窄窗口和预览确认后的像素。235% 镜像缩到 1% 时，浮点乘法曾把结果舍入到下限外，修复后自由和等比缩放均可提交。全量 Gradle 测试通过 8,333 项，另有 33 项需要外部 ABR 文件或参数、2 项需要 Krita 引擎。单独用 3 份生成的 ABR 样本复核 Android 描述符审计，共读出 12 个预设。

- 用含自由变换的便携包运行 649 个测试类。Linux 通过 4,321 项、跳过 2 项，Windows 包在 Wine 中通过 4,312 项、跳过 11 项。两端都没有失败。此处统计不包含虚拟数位板的独立输入回放。

### 工具栏图标与图标包（2027-01-01）

- 对照主分支 `60e369eae`，将图标模型、文字处理、内置图标目录和编辑器移入共享模块。核对了 Android 的 30 个工具名、桌面另有的 4 个入口和 9 个旧形状入口。两端使用同一组 72 个内置图标。
- [工具栏图标包](../community/TOOLBAR-ICONS.md)按文件名预览。只读取已知且唯一的 PNG，跳过无法识别、重复或损坏的图片。取消、重选和读取失败都不覆盖已保存的图标。
- 桌面用单独的 ZIP 原子替换图标配置和图片。测试覆盖同时编辑不同工具、保存失败、重启恢复、透明像素及三种布局中工具栏即时重绘。Android 继续读取原有配置，保留快捷操作图标和默认回退。Android 文件选择器仍需真机验证。

### Windows 起笔停顿与合并移动事件（2027-01-02）

- 在 125% 缩放的回放里，首个按下事件晚于 64 毫秒才分派，原来的 0.390 丢失，或者取到了下一点的 0.498。200% 缩放下还遇到过按下处理完、第二点刚好过期，沿用 0.390 的情况。
- WinTab 单独接收时，按下可用同一次接触的新移动确认。已经匹配的按下或拖动可确认后续积压的左键拖动。原始事件与采样仍需逐点匹配坐标和时间。抬起、笔端切换、取消、环形队列覆盖和超时都会阻断补点。
- 画笔、橡皮和涂抹按时间顺序补入两个已确认位置之间的移动点，使用各自的压力、倾角和笔杆旋转。数位板诊断只统计画布实际接收的补点。形状预览、手势和鼠标继续使用原事件。
- 在 Wine 下用 Windows 便携包和虚拟数位笔回放，100%、125%、150%、200% 各测自动、指定 WinTab、重新聚焦和切回自动。起笔停顿 82–104 毫秒时，351 个系统事件恢复为 352 个画布采样。快划中停顿 27–60 毫秒时，328 个事件恢复为 352 个采样。逐点检查时间顺序、位置和压力，并核对笔尾、同位置鼠标、成像和撤销。真实 Windows 驱动与 Windows Ink 仍需设备复核。

### 仍需对齐的主分支流程

- 复核手写笔设置的实际字形高度，以及真实设备上长按取色和手掌接触的先后顺序。
- 核对真实设备驱动是否提供独立触点、有无鼠标重复输入，以及多显示器下坐标和焦点切换。在原生 Windows、X11 和 XWayland 上复核不同笔设备的压力读取和跨窗口切换。用实体触屏复核旧版滑动菜单中途加指、笔接管及失焦恢复。
- 在 Linux 核查窗口管理器启动时序与 AWT 负边距现象，复核冷启动内容区异常。
- 在原生 Windows 上复核新建页的预设卡片行距、多行选项说明和相同滚轮输入的落点。用 Android 真机和原生 Windows 对照普通返回、关闭全部动画及系统减弱动态效果。
- 在原生 Windows 上核对不同缩放下的关闭图标、实体键盘持键、软件与 GPU 后端的最后一帧。
- 发布版组件仍需接入联调接口。原生 Windows、Android 真机与 GPU 上复核慢读作品、卡片边缘点击、非专业布局分段入场，以及前轮 Wine64 运行时崩溃。
- 继续核对自定义字体跨设备重开、中文输入法组合文本、选区交互、复杂混排与导出，补原生 Windows、Android 真机、数位笔和硬件渲染实测。
