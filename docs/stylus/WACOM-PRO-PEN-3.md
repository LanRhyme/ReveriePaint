# Android 上的 Wacom Pro Pen 3 第三侧键

[反馈 #377](https://github.com/LanRhyme/ReveriePaint/issues/377) 涉及 MovinkPad Pro 14。
在这台设备上，第三侧键在内核层同时按下 `BTN_STYLUS` 和 `BTN_STYLUS2`。
Android 可能将两个按钮拆成多次事件送给应用，导致第三键误触发两个单键动作。

## 识别设备

[通用手写笔适配器](../../app/src/main/java/com/reverie/paint/core/stylus/GenericStylusAdapter.kt)
按事件的设备编号识别 `Wacom HID 422` 和 `Wacom Pro Pen 3`。
当设备名为空或 `Virtual` 时，才结合 MovinkPad、DTHA140 机型和已识别的笔设备判断。
匿名指针事件还需要手写笔或橡皮擦标识。其他手写笔和鼠标保留原有映射。

## 验证连续按压

将第一键、第二键、第三键分别设为逆时针旋转、顺时针旋转、快捷菜单。
每组测试前松开所有按键，核对每个动作的执行次数。

| 指针按钮状态或按键顺序 | 已识别的 Pro Pen 3 |
|---|---|
| 先后按下 308、309，再依次松开 | 第三键一次 |
| `0x60 → 0` 或 `0x06 → 0` | 第三键一次 |
| `0x20 → 0x60 → 0x40 → 0` | 第三键一次 |
| `0x20 → 0x40 → 0` | 第三键一次 |
| `0x40 → 0` | 第二键一次 |
| `0x20 → 0 → 0x40 → 0` | 第一键、第二键各一次 |

[状态机](../../app/src/main/java/com/reverie/paint/model/WacomPenButtons.kt)
保留显式按下的按钮，直到对应按钮松开或状态清零。落笔预判只读取当前状态。
[单元测试](../../app/src/test/java/com/reverie/paint/model/WacomPenButtonsTest.kt)
覆盖分次按下、交错松开、镜像按钮位、独立单击和重置。

原机前台应用收到的事件顺序仍待确认。复测可参考
[主分支记录和检测工具](https://github.com/LanRhyme/ReveriePaint/blob/77eab7e39623494b72059c47bb1317f76f4ae3e3/docs/stylus/WACOM-PRO-PEN-3.md)。
桌面端的 WinTab 和 Windows Ink 使用各自的输入协议。
