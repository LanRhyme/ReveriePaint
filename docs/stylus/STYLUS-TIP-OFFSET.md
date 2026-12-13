# 笔尖落点校准 (Tip Position Calibration)

对标 CLIP STUDIO PAINT「环境设置 → 触摸位置调整」的落点补偿: 用户把笔尖对准十字轻点一次即可
自动反解偏差, 也可用方向键按 1 / 5 / 10 px 步进手动微调, 底部可一键复位。

## 1. 需求来源

用户反馈 (2026-11-30): 平板长期吸附磁吸保护壳后, 笔的坐标标定被磁场整体拉偏,
**墨迹与笔尖错开, 不显示光标就估不准落点**。这是硬件层的常量偏差, 与笔刷/压感/软件预测无关:
软件侧再怎么优化延迟, 落点本身也是错的。

## 2. 数据模型与坐标约定 (`model/StylusTipOffset.kt`)

修正量定义: `p_corrected = p_raw + offset`, 单位**屏幕 px**, 单轴上限 ±[MAX_PX] = 200。

坐标系是这里最容易做错的地方:

- 磁化/标定误差 b = p_raw − p_physical 固定在**数字化仪自身的物理坐标系**里;
- 屏幕旋转后, 同一个 b 在当前 display 坐标系中的分量会跟着转 90° 的整数倍;
- 因此 `StylusTipOffset` 一律以「设备自然方向 (display rotation 0)」存储, 应用时再
  `toDisplay(rotation)` 旋转到当前朝向; UI 读数/方向键也换算到当前朝向, 保证方向键按下去的
  方向和画面上落点移动方向一致。

`toDisplay` / `toNatural` 是互逆的 (rotation 1 时 display = (natural.y, −natural.x)),
单测覆盖 4 个 rotation 的往返与"竖屏校准完转横屏仍正确"的物理语义。若不做这层转换,
横屏校准完再切竖屏会把补偿方向拧反, 反而比不校准更偏。

## 3. 生效位置

| 入口 | 处理 |
|---|---|
| `CanvasTouchView.dispatchTouchEvent` | `event.offsetLocation(+dx, +dy)`, `finally` 里精确还原 |
| `CanvasTouchView.dispatchHoverEvent` / `dispatchGenericMotionEvent` | 同上 (悬停游标与落笔必须一致) |
| `CanvasTouchView.onDirectHover` | 面板打开时 Activity 顶层转发的悬停路径, 坐标同样 +offset |
| `ScratchpadCanvas` (笔刷工坊试画板) | `pointerInteropFilter` 内偏移事件坐标, 试画时不出现"只有试画板还偏" |

实现要点:

- **不拷贝 MotionEvent**: `MotionEvent.obtain` 会在热路径每事件分配对象, 违反 AGENTS.md §4.4;
  改用 `offsetLocation` 就地平移 + `finally` 还原 (事件对象由 framework 持有, 必须还原,
  否则 Compose/父 ViewGroup 的同级视图会看到被平移过的坐标)。
- **默认零开销**: 未校准 (`0,0`) 时只比较两个 Int, 不读 display、不解析、不偏移。
- 修正量缓存: 只有 `stylusTipOffsetX/Y` 或 `display.rotation` 变化时才重新解析
  (`StylusTipOffset` 对象仅在此时创建), 逐事件路径零分配。
- **只作用于手写笔** (`TOOL_TYPE_STYLUS` / `TOOL_TYPE_ERASER`): 磁化影响的是电磁笔 (EMR) 层的标定,
  电容层的手指触摸没有这个偏差; 若平移到手指上, 单指平移与面板点按会整体错位。
- **鼠标豁免**: 鼠标是绝对定位设备, 不存在数字化仪偏差, 不参与补偿。
- 修正后在屏幕坐标层面统一生效, 多指缩放/旋转/选区/变换/液化等所有下游逻辑自然一致。

## 4. UI (`ui/home/stylus/StylusTipCalibrationDialog.kt`)

设置 → 手写笔 → 光标与准星指示 → **笔尖落点校准** (非零时条目右侧徽章直接显示 `(+12, -4)`)。

弹窗内两块 (自动校准只接受手写笔触点: 手指是面接触, 会让反解漂移):

1. **点按校准板**: 3×3 网格 + 中心靶心。笔尖对准靶心轻点一次, `offset = target − tap`;
   板上的标记点绘制在 `lastTap + offset` 处 (即"修正后墨迹落点"), 会自动吸到靶心。
2. **手动微调**: 四个方向键 × 1/5/10 px 步进 + 读数 + 复位。
3. **测试面板** (宽屏与校准板左右并排, 窄屏上下堆叠): 用当前修正量当场试画。圆环画在
   `上报点 + 修正量` 处, 校准正确时圆心正好压在笔尖上 (笔尖遮住圆心, 外圈可判读);
   修正量非零时另有一个小点标出"系统上报点", 两点连线就是当前补偿掉的位移。

点按校准读的是**未补偿**的上报坐标 (弹窗是独立 Compose 窗口, 不走画布那套偏移),
因此每次点按都是绝对测量, 重复点按即反复精修。

## 5. 测试与验证

- `app/src/test/java/com/reverie/paint/model/StylusTipOffsetTest.kt`: 反解符号、NaN 兜底、
  上下限收敛、步进、4 个 rotation 的旋转语义与往返互逆、格式化。
- 机械验证: `compileDebugKotlin` / `testDebugUnitTest` / `lintDebug` / `check_architecture.sh`。
- 真机回归要点: 校准后连续落笔应贴合笔尖; 横竖屏来回切换后仍贴合; 关掉偏移 (复位) 后
  恢复原状; 鼠标/数位板输入不受影响。

## 6. 测试面板的两个性能/手势陷阱 (勿回退)

1. **绘制绝不能逐事件走 Compose 指针管线。** 手写笔在 120~240Hz 下, 若每个 MotionEvent 都经过
   Compose 的命中测试 + snapshot 写入 + 绘制失效, 主线程会被事件逐步吃满。面板本体因此是原生
   `TipTestPadView` (与主画布同源): 直接吃 `MotionEvent` → 墨迹用 `android.graphics.Canvas`
   逐段光栅化进 Bitmap (单段 O(1), 与已画墨迹量无关) → 只 `invalidate()` 自己。
   Compose 侧仅用 `AndroidView` 摆放, 不做任何逐事件状态写入。
2. **笔画手势必须对父级加锁。** 弹窗内容在 `Column(verticalScroll)` 里, 笔一竖划就会被滚动容器
   判定成滚动并给子 View 发 `ACTION_CANCEL` —— 现象是"线画到一半断开"(不是变慢, 是断)。
   现在 `TipTestPadView` 在 DOWN/MOVE 期间 `requestDisallowInterceptTouchEvent(true)`,
   同时回调宿主 `enabled = !padDrawing` 临时关掉弹窗滚动, 抬起/取消后恢复 (画完仍可正常滚动)。

3. **只认"轻点", 不认"划动"取点。** 校准板与测试面板长得像, 用户会顺手在校准板上划一笔;
   若把 `ACTION_DOWN` 当取点, 一划就会用划动起点覆盖已调好的值。现在取点放在 `ACTION_UP`,
   且位移超过 20dp 的视为划动、不改写校准值。

## 7. 已知局限

- 只做**整屏统一平移**, 不处理旋转/缩放类畸变 (磁化导致的误差几乎都是常量平移)。
- 只作用于本 App 内部的画布与试画板; Compose 侧的普通控件 (工具栏/面板) 与系统指针不参与补偿 ——
  本来也不需要像素级精度, 但参考窗口吸色这类"精确点选"仍会带着原始偏差。
- 记住是"设备 + 这一支笔"的偏差: 同一台机器换一支笔、或换机恢复备份后要重新校准
  (校准值已纳入本地备份的"手写笔/快捷键"分类, 同机恢复会保留)。
- 外接数位板 (USB/蓝牙) 走的是驱动自己的绝对映射, 若用户同时配置了本校准,
  该映射也会被平移; 默认 0 时无任何影响。
