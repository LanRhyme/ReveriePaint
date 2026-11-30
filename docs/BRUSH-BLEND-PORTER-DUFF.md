# 画笔混合模式的 Porter-Duff 陷阱 (issue #260)

日期: 2026-11-30 · 版本: 1.11.4 报告, 修复进入下一修订版
报告: Samsung Tab S10+ / One UI 8.5 / S Pen, 版本 v1.11.4

## 1. 现象

把**笔刷混合模式**设成 `覆盖复制 (copy)` / `目标之内 (destination-in)` / `目标之上 (destination-atop)`
后, 在已有像素上绘制时, 以落笔处为中心的**方形区域内像素被清空**, 像一把方形橡皮,
且清空强度与笔刷不透明度正相关; 撤销/重做后效果还不一致。

## 2. 根因

这三种是 Porter-Duff 合成模式, 语义上作用于**整块目标**:

```
copy            : dst = src
destination-in  : dst = dst × srcA
destination-atop: dst = dst × srcA + src × (1 − dstA)
```

而 Krita 的画笔合成是以 **dab 的矩形**为作用域的: 画笔把"笔尖形状颜色 + alpha"作为源,
在这个矩形上套用混合模式。于是矩形内**笔尖以外**的像素也被按公式改写 ——
`copy` 把它们变成透明, `destination-in` 把它们乘成 0, 于是出现方形空洞。
不透明度参与运算, 所以强度随笔刷不透明度变化; 重做时目标像素已经被上一次改写,
所以撤销/重做结果不一致。

这不是 RP 独有: 只要引擎把 Porter-Duff 模式当作"逐 dab 画笔模式"使用就会这样。
**Krita 上游同样如此** —— 它的画笔编辑器也挂同一套混合模式控件 (`KisCompositeOpOptionWidget`,
列表来自 `KoCompositeOpRegistry::getCompositeOps()` 全量注册表, 未按画笔过滤), 生效链路是
`CompositeOp` 预设属性 → `CurrentEffectiveCompositeOp` 资源 → 笔画 painter / 间接临时图层,
作用域同样是一个 dab 矩形, 因此用 `copy` 画也会清空方块。RP 这次是主动做了比上游更严格的修正。

## 3. 为什么不能"逐 dab 正确实现"

按笔刷覆盖率 `a` 做遮罩后, 三种模式分别退化为:

| 模式 | 遮罩后语义 | 结论 |
|---|---|---|
| copy | `lerp(dst, src, a)` | 与 `over`(正常) 完全等价 |
| destination-atop | `dst + a·src·(1 − dstA)` | 与 `behind`(仅在透明处上色) 等价 |
| destination-in | `dst × (1 − a + a·srcA)` = `dst` (srcA=1) | **空操作**, 没有逐 dab 语义 |

也就是说: 前两种存在等价安全模式, 第三种作为画笔模式本身没有意义 (它只在"整层/整区"上才有意义)。

## 4. 修法

画笔混合模式目录**保持不变** (镜像 Krita 全量 132 项, 便于正确显示旧预设/导入物的真实取值),
改动集中在一处边界 + 一处 UI:

1. **下发引擎前降级**: `BrushCompositeIds.forStroke()` 在唯一入口
   (`BrushApply.engine.setBrushCompositeOp` → `canonical` → `forStroke`) 做等价替换:

   | 原始 id | 下发为 | 依据 |
   |---|---|---|
   | `copy` | `normal` | 按覆盖率加权的 copy 与 over 等价 |
   | `destination-atop` | `behind` | 只在不透明区域之外上色, 与遮罩后的 atop 等价 |
   | `destination-in` | `normal` | 无逐 dab 语义, 仅保证不破坏画面 |

2. **选择器隐藏**: 画笔混合模式弹窗只展示可用项 (`BrushCompositeIds.STROKE_UNSUPPORTED` 被过滤),
   避免用户选了却与显示不符。旧预设里若带这三种 id, 属性行仍显示原名字, 但绘制已走安全模式。
3. 图层混合模式**完全不受影响**, 这三种语义在图层上完整保留 (图层是整层合成, 本就是它们的主场)。


## 4.1 目录标记 (2026-11-30 追加)

画笔混合模式目录用两种徽标把"能不能当画笔模式用"直接标在 UI 上:

| 徽标 | 条目 | 依据 |
|---|---|---|
| 笔刷专用 | behind / greater / alphadarken / marker | Krita 官方手册: Alpha Darken 是冲刷(Wash)模式的内部合成; Marker 适合堆积模式与马克笔; Greater 取更高不透明度、避免同笔内部叠深(适合平涂铺色); Behind 画在已有笔触之后 |
| 画笔不适用 | copy / destination-in / destination-atop | 整块目标的 Porter-Duff 合成, 无逐 dab 语义, 会被降级为等价安全模式 |

首组分类名从「常用与笔刷专用」改为「常用」, 避免分类名继续暗示"这些就是笔刷专用模式"。
`isBrushSpecial` / `isBrushUnsupported` 均为 RP 自有编辑性标记, Krita 里没有对应概念
(`KoCompositeOp` 只有 categoryMix/categoryMisc 分类)。旧预设带这三种模式时, 属性行会显示
「画笔不适用」并附实际降级后的行为说明。

## 5. 验证

- `BrushStrokeCompositeSafetyTest`: 三种 id 必须降级、降级后不得再出现不安全 id、常规模式原样透传,
  并用源码扫描确保 `BrushApply` 确实经过 `forStroke`。
- 既有 `BrushCompositeIdsTest` 保持全绿: 目录仍为 132 项、`canonical` 仍只做别名映射。
- 真机: 用带 `copy` 的旧预设绘制不再出现方形清空; 画笔混合模式弹窗里不再列出这三项;
  图层混合模式列表仍保留它们。
- 撤销/重做不一致随方形清空一起消失 (根因是改写范围, 不是历史栈)。

## 6. 备注

若将来确实需要"整区遮罩类"画笔 (例如用笔刷形状裁切整层), 正确做法是按**笔画范围**做一次性
遮罩合成 (先备份目标像素, 再按 stroke extent 合成), 而不是把它当作逐 dab 混合模式;
那属于独立功能, 不要复用混合模式的下拉项。
