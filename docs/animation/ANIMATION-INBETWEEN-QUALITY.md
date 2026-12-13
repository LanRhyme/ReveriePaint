# 中割质量升级: 全局相似变换 + IoU 自校验

> 日期: 2026-12-02
> 分支: feat/anim-inbetween-quality
> 状态: 已实现, 主机侧 harness 验证通过, 双 ABI 闭包已刷新

## 1. 问题

旧中割 (移植 Pencil2D `inbetween.cpp`) 用双向 chamfer 距离场的最近点位移插值:
A 的每个线像素朝 B 的最近线像素走 t 比例, B 反向走 (1−t)。最近点对应在
**旋转/缩放**下系统性指错部位 (旋转臂上的点, 最近邻是另一侧的线), 插值结果
向质心塌缩、出现双影。

## 2. 方案演进 (含一次被 harness 否决的尝试)

### 2.1 尝试一: 互近对应 + 分格 Procrustes (已否决)

用 mutual-nearest 采样点对, 按网格分格拟合相似变换, 按 RMS 残差权重与 DT 混合。
主机 harness 实测**全面回归**:

| 用例 | 旧 DT | 分格方案 |
|---|---|---|
| 旋转 40° | 0.481 | 0.455 |
| 平移 60px | 0.867 | 0.726 |
| 缩放 r40→r80 | 0.962 | 0.794 |

根因: 重叠区域内互近对应是**恒等映射** (a==b), 拟合出"置信但错误"的零运动;
同心缩放场景几乎不存在非恒等互近对, 拟合把生长运动抹平。结论: DT 派生的对应
本身不可信, 不能用来拟合变换。

### 2.2 采用方案: 图像矩全局相似变换 + IoU 自校验

1. 二值掩码的零阶/一阶/二阶矩 → 质心、主轴方向 θ=½·atan2(2μ11, μ20−μ02)、面积比缩放 s
2. Δθ 模 π 取最短旋转路径 (主轴方向二义)
3. **自校验**: 把 A 按完整变换 (Δθ, s, 质心平移)  rasterize 后与 B 求 IoU;
   IoU < 0.55 判定为非刚体/对应不可靠 → 整体回退旧 DT 路径 (行为不变)
4. 校验通过时按权重 w=clamp((IoU−0.55)/0.25, 0, 1) 用变换插值:
   - A 像素: mid = cA + t·d + R(tΔθ)·k(t)·(p−cA), k(t)=1+t(s−1)
   - B 像素: mid = cA + t·d + R((t−1)Δθ)·(k(t)/s)·(q−cB)
   两端在 t=0/1 精确回到原像素, 中间走圆弧而非弦

## 3. 验证 (主机侧 harness, Qt6 gcc_64)

`/tmp/ib_harness.cpp` 合成 5 组用例, 与 ground truth 求 alpha IoU:

| 用例 | 旧 DT | 新方案 | 结论 |
|---|---|---|---|
| 旋转 40° 粗线段 | 0.481 | **0.839** | 双影塌缩 → 单根干净 20° 线段 |
| 平移 60px | 0.867 | 0.868 | 无回归 |
| 缩放 r40→r80 | 0.962 | 0.962 | 无回归 |
| 非刚体双斑块 | 0.905 | 0.918 | 自校验回退 DT, 无回归 |
| 旋转+平移复合 | 0.108 | **0.815** | 大幅改善 |

目视对比 `/tmp/ib_old_rot_mid.png` (X 形双影) 与 `/tmp/ib_new2_rot_mid.png` (单根线段)。

harness 复现:

```sh
g++ -std=c++17 -fPIC -fno-operator-names -O2 /tmp/ib_harness.cpp \
    app/src/main/cpp/ReverieCoreInbetween.cpp -Iapp/src/main/cpp \
    $(pkg-config --cflags --libs Qt6Gui Qt6Core) -o /tmp/ib_new
QT_QPA_PLATFORM=offscreen /tmp/ib_new new
```

## 4. 边界与局限

- 多部件各自运动 (非刚体) 走旧 DT, 质量不变; 后续可做连通域配对的分部件相似变换
- 主轴方向模 π: 超过 90° 的旋转取短路径, 自校验失败时回退 DT, 不会画错
- 各向同性形状 (圆盘) 主轴不稳定, 但旋转不改变形状, 自校验仍通过, 缩放插值正确
- 真机回归待设备可用 (当晚设备锁屏 / waydroid 需 root), 以 harness + 符号门禁为准

## 5. 构建与门禁

双 ABI 增量重编 (arm64: app/.cxx/Release/*/arm64-v8a; armv7: ~/rvbuild-armv7),
`refresh-prebuilt-jni.sh` / `collect_armv7_libs.sh` strip 后刷新闭包,
`check_jni_symbols.sh` 与 `check_native_symbols.sh` 双 ABI 全绿。