# 工具栏图标包

想和朋友分享画笔和橡皮擦图标，只需把两张 PNG 分别命名为 `brush.png` 和 `eraser.png`，一起压缩成 ZIP。图标包可以只放一张图。Android、Windows 和 Linux 共用下表中的 30 个基础名称。

## 只修改一个图标

在绘画页打开「全部工具」，点「自定义工具栏」，再点工具名称旁边的图标。可以输入一到两个字符或表情、选择内置图标，或从设备选择图片。点「应用」保存。要还原单个图标，在同一编辑器里点「恢复默认」。文字和表情的外观取决于设备字体。

## 导入图标包

1. 在绘画页打开「全部工具」，点「自定义工具栏」，再点「批量导入图标」。这里也能查看文件名对照表。
2. 点「选择 ZIP」，核对预览里的工具、图标和跳过的文件。默认保留原色，透明底单色图标可以打开「跟随主题单色」预览效果。
3. 点「应用」一次替换匹配成功的图标。取消导入不会修改任何图标。

工具栏的顺序和启用状态保持不变。未启用的工具也能更换图标，之后启用即可看到。未匹配的工具、插件和快捷操作里的单个动作保留原图标。

## 制作规则

- 推荐透明背景、128 × 128 像素的正方形 PNG。应用会居中裁成正方形，再缩放到 128 × 128 像素。
- 可以直接把图片放在 ZIP 根目录，也可以放在子文件夹里。文件名不区分大小写。
- 每个工具只放一张图。例如同时放入 `brush.png` 和 `dark/BRUSH.PNG`，两张都会跳过，画笔保留原图标。
- 单张 PNG 最大 4 MB，宽和高各不超过 4096 像素。无法识别、损坏或超限的图片会在预览中列出。
- ZIP 最多 256 项，含文件夹。压缩包和解压后待导入的图标总大小各不超过 32 MB。

## 工具与文件名对照表

| 工具 | PNG 文件名 |
| --- | --- |
| 画笔 | `brush.png` |
| 橡皮擦 | `eraser.png` |
| 混合涂抹 | `smudge.png` |
| 填充 | `fill.png` |
| 圈涂 | `enclose_fill.png` |
| 渐变 | `gradient.png` |
| 形状 | `shapes.png` |
| 矩形选择 | `select_rect.png` |
| 椭圆选择 | `select_ellipse.png` |
| 多边形选择 | `select_polygon.png` |
| 套索选择 | `lasso.png` |
| 连续选择 | `magicwand.png` |
| 相似色选择 | `select_similar.png` |
| 变换 | `transform.png` |
| 裁剪 | `crop.png` |
| 拾色 | `picker.png` |
| 文本 | `text.png` |
| 液化 | `liquify.png` |
| 测量 | `measure.png` |
| 抓手 | `pan.png` |
| 缩放 | `zoom.png` |
| 参考 | `reference.png` |
| 调色板 | `mixing_palette.png` |
| 快捷操作 | `shortcut.png` |
| 快捷笔刷 | `quick_brush.png` |
| 快捷颜色 | `quick_color.png` |
| OKLCH 调色 | `quick_oklch.png` |
| 快捷图层 | `quick_layer.png` |
| 绘图辅助 | `drawing_guide.png` |
| 分格 | `panel.png` |

## 桌面端附加工具

工具栏里也可以单独启用以下四项。Android 会跳过这些文件，不影响同一图标包里的其他图标。较早的桌面版本若保留了单个形状快捷入口，可在选择 ZIP 前查看它的文件名。

| 工具 | PNG 文件名 |
| --- | --- |
| 移动 | `move.png` |
| 径向渐变 | `radial_gradient.png` |
| 放大 | `zoom_in.png` |
| 缩小 | `zoom_out.png` |
