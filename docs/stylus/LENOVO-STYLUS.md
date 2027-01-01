# 联想 ZUI 手写笔触觉适配说明

日期: 2026-12-26
状态: 代码、单元测试、编译与 Lint 已通过, 联想 ZUI 真机核心触觉链路已验证

## 1. 来源与合规边界

- APK 中的"笔书写反馈"由 ZUI 系统服务 `zui_pen_haptic` 完成, 应用侧只传笔型、等级、摩擦与冲击参数
- ReveriePaint 不打包反编译代码、系统框架 stub、闭源音效文件或任何其他二进制资产
- 所有系统服务调用均通过 `java.lang.reflect` 动态解析, 服务缺失、方法缺失或反射受限时静默降级

## 2. 系统服务契约

服务名: `zui_pen_haptic` (`Context.getSystemService("zui_pen_haptic")`)

反射调用的公开方法:

| 方法 | 参数 | 用途 |
|---|---|---|
| `isHapticReady()` | 无 | 查询当前手写笔/系统开关是否就绪 |
| `setHapticContinuousParams(int, int, int)` | 笔型、等级、摩擦 | 开始连续书写触觉 |
| `setHapticImpactParams(int, int, int, int)` | 冲击、等级、次数、截止时间 | 触发单次冲击触觉 |
| `stopHaptic(int)` | 延迟毫秒 (固定 0) | 停止连续触觉 |
| `setUseHaptic(boolean)` | 开关 | 登记/移除本应用的笔触觉权限 |
| `setEraserRect(List<Rect>, List<Rect>)` | 编辑区、遮罩区 | 客户端预留, 当前未调用 |

常量:

- 连续笔型: `32` 圆珠笔/中性笔, `33` 铅笔, `34` 马克笔/荧光笔, `35` 橡皮, `36` 钢笔 (联想笔),
  `42` 艺术笔, `43` 细头马克笔, `44` 书法笔, `45` 画笔
- 等级: `1..5`, 默认 `3`; 未知值回退到 `3`
- 摩擦: `0` 关闭, `1` 开启 (书写时固定开启)
- 冲击: `CLICK=1`, `BRUSH_CHANGE=4` 等; 次数 `1..10`, 截止时间 `0..300ms`
- 系统等级: `Settings.Global["pen_haptic_level"]`, 通过 `ContentObserver` 监听,
  等级变化时停止当前连续触觉, 下一笔使用新等级

## 3. 实现结构

| 文件 | 职责 |
|---|---|
| `core/stylus/ZuiPenHapticClient.kt` | 纯反射客户端, 缓存 `Method`, 校验参数, 捕获全部反射/跨进程异常 |
| `core/stylus/LenovoStylusAdapter.kt` | 探测服务、注册反馈钩子、按需解析笔型、同步设置、监听系统等级、生命周期停止 |
| `core/stylus/LenovoPenHapticType.kt` | 连续触觉笔型枚举与稳定 ID |
| `core/stylus/LenovoPenTypeMapper.kt` | 纯 Kotlin 笔刷/工具 → ZUI 笔型映射 |
| `core/stylus/StylusFeedbackManager.kt` | 增加 ZUI 落笔/抬笔、`CLICK`、`BRUSH_CHANGE` 并行钩子 |
| `ui/home/stylus/LenovoStylusConfigDialog.kt` | 联想设备配置弹窗 |
| `core/stylus/StylusDriver.kt` | 注册适配器与设置同步 |
| `core/stylus/StylusModels.kt` | 新增 `StylusBrand.LENOVO` |
| `PaintViewModel*.kt`, `BackupPreferenceKeys.kt`, `PluginHostStylus.kt` | 状态、持久化、备份键与插件快照 |

笔型映射优先级 (仅落笔时计算一次, 不在移动热路径调用; 且由适配器在确认 ZUI 服务可用、
总开关与联想开关均开启后才执行, 非 ZUI 设备或关闭反馈时不遍历预设与匹配字符串):

1. 橡皮工具、橡皮模式、橡皮组或橡皮名称 → `ERASER (35)`
2. 书法笔关键词 → `CALLIGRAPHY_PEN (44)`
3. 马克笔组/荧光笔关键词 → `CHISEL_MARKER (34)`
4. 钢笔关键词、原始预设名中的独立 `pen` 单词或 `ink_pen` → `LENOVO_PEN (36)`
5. 铅笔/速写组或关键词 → `PENCIL (33)`
6. 水彩组或关键词 → `CHISEL_MARKER (34)` (45 在当前固件无体感, 回退马克笔)
7. 墨水组或中性笔/圆珠笔关键词 → `BALL_POINT_PEN (32)`
8. 画笔/纹理/印章/混合组或厚涂/喷枪/涂抹关键词 → `CHISEL_MARKER (34)` (45 回退马克笔)
9. 特效/像素/形状组或艺术笔关键词 → `LENOVO_PEN (36)` (42 在当前固件无体感, 回退钢笔)
10. 其他未知项回退 `BALL_POINT_PEN (32)`

## 4. 触发点与门控

- 落笔: `CanvasTouchViewToolGesture` 两个笔画启动点 (正常落笔与迟到首帧) 传入生效工具;
  笔型由 `LenovoStylusAdapter` 在确认 ZUI 服务可用与门控开启后解析,
  橡皮判断同时覆盖工具、临时/物理橡皮与 `isEraserMode` / `brushEraserMode`
- 抬笔与取消: 复用既有 `setWritingHapticsEnabled(false)` 全部调用点 (抬笔、取消、长按取色、
  历史操作、多指接管、收起/销毁视图、工具设置同步), 保证连续触觉成对停止
- 工具/笔刷切换: 实际工具变化与用户切笔时触发 `BRUSH_CHANGE`; 初始化加载、同一工具重复点击、
  工具切换内部重复选笔不重复触发
- 动作确认: `triggerActionConfirmation()` 时并行触发 ZUI `CLICK`, 不影响既有马达/OPPO 反馈
- 门控: `stylusHapticsEnabled` (总开关) 与 `lenovoZuiHapticsEnabled` (联想专属开关, 键
  `lenovo_zui_haptics_enabled`) 同时开启; 连续触觉与冲击触觉调用前检查 `isHapticReady()`
- 应用开关变化通过 `syncSettings()` 调用 `setUseHaptic(true/false)` 并停止当前触觉
- 音乐/音效: 继续使用现有开源 `PaperSoundEngine` 程序化纸面音效

## 5. 降级与限制

- 非 ZUI 设备、非联想设备或旧 ROM 中 `getSystemService("zui_pen_haptic")` 返回 `null`,
  适配器不挂接任何钩子, 现有 OPPO OCS、vivo 书写振动、通用马达与纸面音效保持不变
- 方法缺失、跨进程异常、隐藏 API 限制均被 `try/catch` 吞掉并返回失败, 不崩溃
- 需要兼容的联想手写笔且系统服务 `isHapticReady()` 为真; 蓝牙断开或系统触觉关闭时静默不触发
- 连接状态优先读取 ZUI 全局设置 `lenovo_pen_status`。0 表示已断开，1 至 4 表示已连接。
  读不到设置或遇到未知值时才检查触觉服务和输入设备。
- 检查输入设备时完整匹配 `SOURCE_STYLUS` 或 `SOURCE_BLUETOOTH_STYLUS`，
  Android 10 起还要求是外接设备。这样可排除蓝牙断开后仍注册的内置 `NVTCapacitivePen`。
- `setUseHaptic(true)` 可能受系统 `pen_haptic_packages` 白名单策略影响, 需真机确认
- `targetSdk 33` 下反射系统隐藏服务类可能受隐藏 API 限制, 需真机确认
- 尚未接入: 悬停触觉、`setEraserRect` 区域遮罩、系统内置信件音效与 ZUI 专有笔型细项

## 6. 验证记录

- 纯 JVM 单测: `LenovoPenTypeMapperTest` (33 项), `ZuiPenHapticClientTest` (7 项, 假服务反射、非公开实现与异常降级),
  `LenovoStylusAdapterTest` (4 项, 输入源完整掩码与联想鼠标/触摸屏误判防护)
- `./scripts/check_i18n.sh`: 非 UI CJK 字面量、中英字符串键与占位符、新增持久化键命名检查通过
- 更新 `StylusModelsTest` 品牌数量与 `LocalBackupStylusTest` 备份键覆盖
- `./gradlew :app:compileDebugKotlin`: 通过
- `./gradlew :app:testDebugUnitTest`: 通过 (全量 3127 项, 33 跳过, 0 失败; 新增 `LenovoPenTypeMapperTest` 33 项、`ZuiPenHapticClientTest` 7 项、`LenovoStylusAdapterTest` 4 项)
- `./gradlew :app:lintDebug`: 通过, 新增文件与文案无 Lint 报告项
- 联想 TB378FC (Android 17 / API 37) 真机:
  - 系统存在 `zui_pen_haptic` 服务, `pen_haptic_level=3`, `pen_haptic_feedback=1`, `lenovo_pen_status=4`
  - 应用开启联想开关后, `pen_haptic_packages` 自动追加 `com.reverie.paint`, 反射 `setUseHaptic(true)` 生效, 无隐藏 API 拒绝日志
  - 注入事件验证落笔/抬笔: `setHapticContinuousParams(id=32/33/34/35/36/42/45)` 后写入手写笔并正常 `stopHaptic`; 切笔触发 `setHapticImpactParams` (`BRUSH_CHANGE=4`)
  - 用户实测马克笔 (`34`)、铅笔 2B (`33`)、`d) 勾线笔-4 钢笔 粗糙` (`36`) 手感良好
  - 原始预设名 `d)_Ink-4_Pen_Rough` 不含本地化「钢笔」时曾误映射为 `32`, 已补充独立 `pen` 单词匹配并确认实测日志为 `id=36`
  - 水彩/绘画 (`45`) 与特效 (`42`) 服务端返回成功并写入手写笔, 但当前固件该笔型无体感反馈; ZUI Notes 反编译中仅 `32/33/34/35/36` 有调用点, `42/45` 仅有枚举定义
  - 已回退: 水彩/画笔/纹理/印章/混合 (`45` 语义) 映射到已确认手感的马克笔 `34`; 特效/像素/形状 (`42` 语义) 映射到已确认手感的钢笔 `36`; 枚举保留系统契约 ID, 但映射器不再输出 `42/45`
- 待完成: 其他内置笔刷的手感评估
