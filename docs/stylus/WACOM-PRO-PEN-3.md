# MovinkPad Pro 14 上的 Pro Pen 3 第三侧键

[#364](https://github.com/LanRhyme/ReveriePaint/issues/364) 和
[#377](https://github.com/LanRhyme/ReveriePaint/issues/377) 分别处理了两个侧键同时和分次上报的情况。
[#400](https://github.com/LanRhyme/ReveriePaint/issues/400) 提供了另一条线索，部分固件可能直接发送
`MotionEvent.BUTTON_TERTIARY`（`0x04`）。这三种输入都已用合成事件验证，原机前台应用收到的事件序列仍待确认。

## 已核对的证据

- 附件中的设备名为 `Wacom HID 422 Pen`。第三键在内核中同时按下 `BTN_STYLUS` 和
  `BTN_STYLUS2`，约 117 ms 后同时松开。`getevent` 无法说明应用收到的设备名、键码和按钮位。
- [Android 15 的 PhoneWindowManager](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android15-release/services/core/java/com/android/server/policy/PhoneWindowManager.java#5060)
  会记录 308–311，并清除向前台应用传递这些按键的标记。在 Android 16 模拟器中注入 308 和 309，
  系统有日志，检测页只收到指针事件。厂商系统可能有差异，需同时检查 `MotionEvent`。
- [通用适配器](../../app/src/main/java/com/reverie/paint/core/stylus/GenericStylusAdapter.kt)
  按事件的 `deviceId` 查询输入设备名。
  [Wacom 判定](../../app/src/main/java/com/reverie/paint/model/WacomPenButtons.kt)
  可直接匹配名称中的 `Wacom HID 422` 或 `Wacom Pro Pen 3`。如果名称为空或 `Virtual`，
  还可通过机型名中的 `MovinkPad`、[产品型号](https://wacom.com/en-us/products/wacom-movinkpad-pro-14)
  前缀 `DTHA140` 或检测到的 Pro Pen 名称识别。匿名指针事件还须带有手写笔或橡皮擦标识。

## 合成事件回放

### 独立上报第三侧键

在 Galaxy Note5 上加载修复前后的独立 Beta，在通用适配器中模拟检测到 `Wacom HID 422 Pen`，
用 Android 的 `MotionEvent` 和 `KeyEvent` 回放并核对实际派发的命令。旧解码器把单独的 `0x04`
左移四位变成了第二侧键的 `0x40`。从第一次按键开始保留独立的 `0x04` 后，结果如下。

| 输入 | 结果 |
|---|---|
| 首次悬停 `0x04 → 0` | 修复前顺时针旋转一次（第二侧键），修复后打开快捷菜单一次（第三侧键） |
| 仅有 `actionButton = 0x04` 的按下和松开 | 只触发第三侧键一次 |
| 键码 310 与 `0x04` 交错按下和松开 | 最后一个通道松开时触发第三侧键一次 |
| `0x40 → 0` 或镜像位分次释放 `0x44 → 0x04 → 0` | 只触发第二侧键一次 |
| 其他设备首次通过鼠标通道发送 `0x04 → 0` | 仍触发第二侧键一次 |
| 第三侧键与尾键交替按下，各两次 | 各触发自己的双击动作一次，未触发单击 |
| 第三侧键与尾键分别悬空长按 | 各触发自己的长按动作一次 |
| 按住第三侧键或尾键落笔 | 分别使用配置的取色或平移工具，松开时均未触发单击 |

在「手写笔与按键 → 通用手写笔」中，第三侧键与尾键（键码 311）分别配置单击、双击、按住落笔与悬空长按。
旧设置缺少独立尾键记录时，两键沿用原来的四项绑定，修改后各自保存。倒转笔身使用的笔尾橡皮仍由工具类型识别。

### 组合上报第三侧键

在 PLZ110 上通过 Debug 包的画布和 `StylusDriver` 回放，分别模拟命中和未命中 Wacom 判定。
三个单击动作分别设为逆时针旋转、顺时针旋转和快捷菜单，按每次派发的命令计数。
每组前清空按键状态。表中的按钮位取自悬停移动事件，箭头表示连续采样。

| 输入 | 命中 Wacom | 未命中 Wacom |
|---|---|---|
| 按下 308、309，再依次松开 308、309 | 只触发第三键一次 | 依次触发第一键、第二键 |
| `0x60 → 0` 或 `0x06 → 0` | 只触发第三键一次 | 派发两次，最后一次是第二键 |
| `0x20 → 0x60 → 0x40 → 0` | 只触发第三键一次 | 依次触发第一键、第二键 |
| `0x20 → 0x40 → 0`，中间没有松开 | 只触发第三键一次 | 依次触发第一键、第二键 |
| `0x40 → 0` | 只触发第二键 | 只触发第二键 |
| `0x20 → 0 → 0x40 → 0` | 依次触发第一键、第二键 | 依次触发第一键、第二键 |

旧版每次都用新状态覆盖上一次采样。当两个按下事件各自只携带一个按钮位时，第一键会提前结算，
随后触发第二键。现在会保留显式按下的按钮，直到对应按钮松开或状态清零。同一次连续按压中出现两个
不同的侧键位时，第三键保持有效到最后一键松开。两次点击之间只要状态清零，就仍按两次独立点击处理。
分次按下、交错松开、镜像按钮位和状态重置见
[回归测试](../../app/src/test/java/com/reverie/paint/model/WacomPenButtonsTest.kt)。

## 在原机采集

1. 在仓库根目录运行 [`./tests/android/pen-buttons/build.sh`](../../tests/android/pen-buttons/build.sh)。
   需要 JDK 17、Android SDK 36、Build Tools 36.0.0 和 `zip`。
   产物为 `build/diagnostics/pen-buttons.apk`，独立包名 `com.reverie.penprobe`，每次构建使用临时测试签名。
2. 在原机打开「笔侧键检测」，笔尖悬停在记录区，依次单击第一、第二、第三侧键，间隔一秒，松开后截图。
   如有必要，清空后仅测第三键。检测页仅在内存中保留最近 48 条，省略连续相同状态的移动事件，
   不记录笔迹坐标，不申请网络或存储权限。
3. 对照机型、相对时间、设备编号和名称、`src`、`key`、`state`（buttonState）和
   `button`（actionButton）。若第三键有 `0x04` 或 `0x60`，先核对设备名和机型能否匹配，
   再检查绘画页收到的边沿顺序，尤其要区分单独的 `0x04` 和随 `0x40` 出现的镜像位。
   若第二、第三键的完整序列完全相同，仅凭这批事件无法区分两键。直接把 `0x40` 改成第三键会破坏第二键。
