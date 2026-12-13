# INCIDENT — 1.11.4 落笔 SIGABRT：系统 MotionPredictor 原生 abort 二次踩坑（2026-11-30）

上报: 用户诊断包 `reverie_diag_20261130_122653.txt`
设备: vivo PA2473 / DPD2329，Android 15 (SDK 35)，手写笔 vivo/VIVO_PENCIL2
版本: ReveriePaint 1.11.4 (versionCode 75)，Release 包

## 1. 崩溃现场

```
Signal: SIGABRT (Abort program)  code=-1
Fault Address: 0x0000271a000078bd        ← 非真实访存地址, abort 现场特征
Crashed Thread: PID 30909, TID 30909 (主线程 m.reverie.paint)

#00 libreverie_core.so +0x49034c          ← 我方 RimE 信号处理器自身栈帧
                                             (app/src/main/cpp/ReverieCrashHandler.cpp, signalsToCatch)
#01 [vdso] __kernel_rt_sigreturn+0
#02 libc.so  abort+164
#03 libinput.so +0x956c4
#04 libinput.so _ZN7android15MotionPredictor6recordERKNS_11MotionEventE+3468
#05 libandroid_runtime.so
```

读法: `__kernel_rt_sigreturn` 是分界线 —— 它**上面**的 `#00` 是收到信号后我方 handler 的栈帧，
**下面**才是被信号打断的真实调用链。所以 `#00 libreverie_core.so` 不是元凶，真正的故障链是
`#02 abort ← #03 libinput ← #04 MotionPredictor::record ← #05 libandroid_runtime(JNI)`。

旁证: `x0 = 0`、`x19 = x20 = 0x78bd`（= 30909 = 崩溃线程 TID），`fault address` 高 32 位是
PID 残留垃圾 —— 说明这不是野指针访存，而是 `abort()` 主动终止。

崩前快照: PAINTING 页，2048×2048 / 2 图层，Active Tool: brush；
`Prediction: frontBuffer=false, stylusOEM=true`（前缓冲预测关闭）。
Breadcrumbs: `04:09:06 CREATE → PAINTING → 载入 Ink_ballpen → 崩`，即**进入画布后第一次落笔**。

## 2. 根因：AOSP `MotionPredictor::record()` 里的 `LOG_ALWAYS_FATAL`

`frameworks/native/libs/input/MotionPredictor.cpp`（Android 15）:

```cpp
void MotionPredictor::initializeObjects() {
    mModel = TfLiteMotionPredictorModel::create();
    LOG_ALWAYS_FATAL_IF(!mModel);          // ← 模型加载失败 = 直接 abort 进程
    ...
}

android::base::Result<void> MotionPredictor::record(const MotionEvent& event) {
    if (mLastEvent && mLastEvent->getDeviceId() != event.getDeviceId()) { ... 返回 Error ... }
    if (!isPredictionAvailable(event.getDeviceId(), event.getSource())) { ... 返回 {} ... }
    if (!mModel) {
        initializeObjects();                // ← 首次 record 时惰性初始化, 失败即上方 FATAL
    }
    ...
}
```

即: **只要设备 ROM 没有可用的 TFLite 预测模型，第一次 `record()` 就会 abort 整个进程**。
`LOG_ALWAYS_FATAL` 走 `__android_log_assert → abort`，这是 native 终止流程，
Kotlin/Java 侧 `try { ... } catch (Throwable) {}` **完全没有机会介入** —— 进程直接死，
没有异常可捕获，也没有任何可回退的分支。

前置检查也救不了: vivo 的 `isPredictionAvailable(deviceId, source)` 返回 **true**
（HAL 声称支持），但模型 `create()` 依然失败。换言之"探测支持"与"能否真正预测"是两件事，
App 侧无法用任何公开 API 区分。

## 3. 为什么是"二次踩坑"

| 时间 | 事件 |
|---|---|
| 2026-10-25 | `dcb5af0a fix: 移除触发C++底层abort的系统MotionPredictor以消除落笔闪退` —— v1.4.0 已因同一原因把 `androidx.input.motionprediction.MotionEventPredictor` 整段删除 |
| 2026-11-29 | `c54dc2ac feat(stylus): ...接入 Android 官方防误触、系统预测与电量遥测` —— 该 API 以 `AndroidXMotionPredictor` 包装形式重新接入，且**无条件**在 API 34+ 创建、在每次 DOWN/MOVE/UP 调用 `record()` |
| 2026-11-30 | 本报告: vivo PA2473 落笔即 SIGABRT |

第一次修复只删了调用点，既没留下禁令文档也没留下门禁，于是同类代码一年后被重新写回来。
本次修复把"不许再接"从口头约定变成机器门禁。

## 4. 修复内容（1.11.4 之后）

彻底移除系统刚体预测接入，保留厂商 SDK 反射预测与自研卡尔曼兜底:

- 删除 `core/stylus/AndroidXMotionPredictor.kt`（Jetpack `MotionEventPredictor` + `android.view.MotionPredictor` 双重包装）
- 删除 `app/build.gradle.kts` 的 `androidx.input:input-motionprediction:1.0.0` 依赖
- 摘除 5 处 `androidxMotionPredictor?.record(event)` 调用（`CanvasTouchViewTouchDispatch.kt` ×3、`CanvasTouchViewToolGesture.kt` ×2）及一处只剩 record 的空分支
- 摘除 `CanvasTouchView` 中预测器字段 / `onAttachedToWindow` 创建 / `onDetachedFromWindow` 置空
- 摘除预测链 `tryOemOrSystemPrediction()` 的 AndroidX 分支，现在只剩 Huawei → Xiaomi → 自研 `UniversalKalmanPredictor`
- 清理只写不读的死状态 `PaintViewModel.motionPredictorEnabled`（及其两处赋值）

保留下来的预测能力: 华为 `HwStrokeEstimate` / 小米 `MiuiStrokeEstimate` 反射预测、
自研 144Hz `UniversalKalmanPredictor`、RealInk 前缓冲直出。用户可见的
「超低延迟预测」开关（`stylusStrokePredictionEnabled`）语义不变，vivo 对话框复用同一开关，
不受本次移除影响。

## 5. 防回归

`scripts/check_architecture.sh` 新增第 4 条规则 `[4/4]`:

- 源码内禁止出现 `androidx.input.motionprediction` / `android.view.MotionPredictor` /
  `MotionEventPredictor`（注释行豁免，允许写"为什么禁用"的说明）
- `app/build.gradle.kts` 禁止再引入 `implementation("androidx.input:input-motionprediction...`）

已用负例验证: 临时放入 `import android.view.MotionPredictor` 的文件后脚本 `exit=1` 并指名违规行，
删除后恢复 `exit=0`。

代码里也留了两处显式禁令注释（`CanvasTouchView` 预测器字段区、`tryOemOrSystemPrediction` KDoc），
改动该区域的人会先看到。

## 6. 若将来确实需要系统级预测

唯一安全形态是**进程隔离**: 该 API 的失败模式是杀进程，因此不能与绘画进程共存。
真要重做，必须放到独立进程（`android:process=":prediction"`）里跑，用 AIDL/Messenger 回传预测点，
并接受该进程随时被 abort 重启；绝不能因为绘制断流而阻塞或拖慢主进程。

## 7. 验证

- `bash scripts/check_architecture.sh` → 全绿（含新增第 4 条）
- `./gradlew :app:compileDebugKotlin` → 通过
- `./gradlew :app:testDebugUnitTest` → 通过
- 真机回归要求: vivo/无预测模型机型进画布连续落笔 ≥50 笔、切换笔刷/工具、多次进出画布，
  不应再出现 SIGABRT
