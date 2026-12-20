# 放大画布 + 大笔刷 卡顿：测量与结论

## 怎么量（不用截图）

`scripts/perf-draw.py`：debug 接收器把标尺（PerfTrace）打开、设定缩放档与笔刷直径，
用 adb 注入滑动笔画，再把当代读数从 logcat 取回（`RP-PERFBENCH`）。

```bash
python3 scripts/perf-draw.py --serial <serial> --zooms 0,8,11 --brush 400
```

同时看三处日志：
- `ReveriePerf: win ...` —— 圆环缓冲的 draw p95 / 重传 MB/帧 / 脏比（每 ~1s 窗口）
- `ReveriePerf: TilePerf: ... composite/tiles/present` —— 渲染线程三段耗时
- `ReveriePerf: StrokePerf: ... queueWait/krita/render` —— 笔画入队与渲染延迟

## 读数（OPPO Pad，1200×900 画布，400px 笔刷）

| zoom | frame p95（修前） | frame p95（修后） |
|---|---|---|
| 1.0x | 58.3ms | 57.4ms |
| 4.3x | 208.5ms | **74.9ms** |
| 7.4x | 274.5ms | **82.7ms** |

`draw p95` 全程 0.2~0.5ms（UI 线程不忙），`composite`/`tiles` 各 1~2ms —— 卡的是
**前缓冲"真墨"这一路**：`TilePerf` 里 `present` 33ms(1x) → 92ms(4.3x)。

## 结论

1. 放大后每帧脏区在**屏幕**上的覆盖面积按 zoom² 增长，前缓冲要烤/贴的面积同步增长。
2. 已加保护：单帧屏幕面积超过 `FrontBufferFeatureFlags.maxInkAreaPx`
   （默认 1.2M 像素，`debug.reverie.fb_max_ink_kpx` 可调）就不走前缓冲，交给主画布
   按瓦片贴 —— 顺滑优先于最后一点延迟。上式即保护后的读数。
3. 剩下 75~83ms 的去向已定位到 `presentTileFrame` 进入 `presentPending` 之前：
   `tileTail pub=55~57ms present≈0 notify≈0`，且 `isIdleForInk()` 本身不阻塞，
   所以嫌疑集中在 `reclaimQueuedInkRegions` / `claimSlot` 对 `submitLock` 的等待 ——
   GL 线程在画大包时持锁，渲染线程只能等。下一步是把这段锁等待改成"忙就这一帧放弃"，
   或在持锁期间不做整包提交。

## 更正（#175 合并后）

上面这张表里的"修后"数字**不能算面积守卫的功劳**：守卫当初拿**文档**包围盒面积去比阈值
（`dirtyRects` 是位图坐标，`bmpRectToScreenBounds` 之后才是屏幕矩形），1200×900 画布上
文档包围盒最大 1.08M < 默认 1.2M，**守卫从未触发**。#175 把它改成按屏幕面积比较，
现在才会真正生效；阈值定多少仍要用 `scripts/perf-draw.py` 重新标定。

复测（main，白天温度，400px 笔刷）：zoom 1x `frame p95 16.8ms`、4.3x `8.7ms`，
期间没有任何 `inkSkip` 日志 —— 即"高倍率并不必然更慢"，之前的 275ms 是特定构建/热状态下的读数。

## 多图层连续起笔（2026-12-20）

在 OPPO OPD2413 上固定画布为 1200×900，用 24 px 的 Basic-2_Opacity 在同一块
512×512 区域连续画短线。先在同一层追加 300 笔，再分两次增加不透明度为 42% 的铺色层，
每次都在最上方绘制。每组先预热 5 笔。两轮测试调换新旧版本的运行顺序，
两个 Debug 包除签名外只有 `libreverie_core.so` 的内容不同，基线为 `43f5b4a1`。

下表为每笔首次调用 `beginRenderTiles` 的中位耗时（毫秒），只包含引擎投影准备，
不含笔刷计算、纹理上传和上屏时间。

| 场景 | 每轮采样 | 第一轮修前 | 第一轮修后 | 第二轮修前 | 第二轮修后 |
|---|---:|---:|---:|---:|---:|
| 新画布 | 40 | 0.485 | 0.020 | 0.491 | 0.032 |
| 追加 300 笔 | 40 | 0.489 | 0.024 | 0.485 | 0.035 |
| 下方 8 个铺色层 | 32 | 2.085 | 0.017 | 4.696 | 0.034 |
| 下方 24 个铺色层 | 32 | 9.257 | 0.042 | 7.223 | 0.054 |

单纯增加笔数未见这个阶段持续变慢。原来每次抬笔都会清掉笔迹相交区域的底图缓存，
导致下一笔重复合成所有下层。现在同一目标层连续绘制时，若下层范围不变且不在协同模式，
抬笔只标记笔迹需要重绘。首次进入新区域、切层或修改底图后仍需重新合成。

复测时先启动独立的 Debug 测试包并停在主页。下列命令按默认包名编写，若构建时
设置了应用 ID 后缀，需将后缀加到 `pkg`。接收器会新建测试画布，完成后报告末尾应有
`pixels pass` 和 `done`。像素检查覆盖连续运笔、切层、撤销重做、显隐和剪贴蒙版，
将增量结果与强制整幅重绘逐像素比较。

```bash
pkg=com.reverie.paint
out=/data/user/0/$pkg/files/verify/strokes-$(date +%s)
adb shell am broadcast -n "$pkg/com.reverie.paint.perf.ReplayVerifyReceiver" \
    -a com.reverie.paint.DEBUG_REPLAY_VERIFY --receiver-include-background \
    --es path x --es out "$out" --es newcanvas 1 --es strokeperf 1
# 广播返回后测试仍在后台执行，稍后读取报告
adb shell run-as "$pkg" cat "$out/strokes.txt"
```
