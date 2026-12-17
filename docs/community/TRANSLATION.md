# 多语言与翻译贡献指南

本文档说明 ReveriePaint 的文案资源结构、翻译贡献方式、不可翻译内容与术语对照，面向翻译志愿者与日常提交文案的开发者

---

## 1. 语言清单

| 资源目录 | 语言 | 说明 |
|---|---|---|
| `app/src/main/res/values/strings.xml` | English | **源语言**，所有新增文案先写这里 |
| `app/src/main/res/values-zh-rCN/strings.xml` | 简体中文 | 与英文同步维护 |
| `app/src/main/res/values-ja/strings.xml` | 日本語 | 增量维护（发版前或按贡献） |
| `app/src/main/res/values-zh-rTW/strings.xml` | 繁體中文 (台灣) | 增量维护 |
| `app/src/main/res/values-cat/strings.xml` | 猫猫语 | 彩蛋语言，规范见 [LOCALIZATION-CAT.md](../architecture/LOCALIZATION-CAT.md) |

`app/src/debug/res/` 下另有一套仅 Debug 包使用的字符串（性能 HUD 等），不参与正式翻译

---

## 2. 贡献方式

### 2.1 Weblate（推荐译者使用）

仓库接入 Weblate 时的组件配置：

| 配置项 | 值 |
|---|---|
| 仓库 | `https://github.com/LanRhyme/ReveriePaint` |
| 分支 | `main` |
| 文件格式 | Android String Resource |
| 源语言 | English |
| 源文件 | `app/src/main/res/values/strings.xml` |
| 翻译文件 | `app/src/main/res/values-*/strings.xml`（排除 `values-cat` 或单独说明） |
| 提交方式 | 由 Weblate 创建分支并开 Pull Request，不直推 `main` |
| 源语言保护 | 开启只读，源文案由仓库维护者修改 |

翻译质量检查请保持开启：Placeholders、XML syntax、Escaped characters、Starting/ending newline。手机翻译建议对新语言可用，对猫猫语请关闭

### 2.2 GitHub Pull Request

不通过 Weblate 时可直接修改对应语言的 `strings.xml` 提 PR：

- 只改已存在 key 的译文，**不要**在 `values/strings.xml` 里新增 key（新增源文案由开发者负责）
- 允许分批提交，未翻译的 key 会回退显示英文
- PR 标题建议 `feat(i18n): 补全 <语言> 翻译` 或 `fix(i18n): 修正 <语言> 译文`

---

## 3. 什么不要翻译

`values/strings.xml` 中带 `translatable="false"` 的条目**不进入翻译列表**，各语言文件里也不再保留副本（缺省回退到英文原值）：

- 应用名：`ReveriePaint`
- 纯符号 / 占位符格式：`%s`、`%1$d × %2$d`、`180°`、`±%d°`、`%d%%`
- 文件格式 / 功能缩写：`WebP`、`MP4`、`720P`、`+%1$d`
- 符号与型号代号：品牌名与产品代号本身不翻译（`M-Pencil`、`Pencil2`、`Pro`、`NV`、`2nd Gen`）
- 专有名词 / 标识：`Capy`、`OKLCH`、`REVERIE`、`Beta`
- 插件市场路径：`ReverieNook / ReveriePaint-Plugins`

新增这类文案时，请在 `values/strings.xml` 中加上 `translatable="false"`，然后运行 `./scripts/check_i18n.sh` 确认门禁通过

### 产品名与设备型号：可翻译，但遵循官方本地化名称

手写笔、数位板、桌面软件的**整条产品名**保留为可翻译条目，不标 `translatable="false"`。原因：中文与英文的官方名称可能不同，例如：

- `OPPO Pencil / OnePlus Stylus` ↔ `OPPO Pencil / 一加智能手写笔`
- `Xiaomi Focus Pen` ↔ `小米焦点触控笔`
- `HONOR Magic-Pencil` ↔ `荣耀 Magic-Pencil`

译者约定：使用厂商的官方本地化名称；品牌名和型号代号（`M-Pencil`、`Pencil2`、`Pro`、`NV`、`2nd Gen`）保持原样；没有官方译名时保留英文原文，不要音译或意译

> 参与持久化或逻辑比较的值（如笔刷分组 `BrushGroupIds`）必须使用稳定的 ASCII ID，不得把可翻译的显示名当主键

---

## 4. 文案约束

- **占位符**：`%s`、`%d`、`%1$s`、`%2$d`、`%%` 的数量、类型必须与英文一致；带位置编号的参数可以调整语序，但编号必须指向同一参数
- **转义**：`\n`、`\'`、`\"`、`&amp;` 必须保留，标签 `<b>` 等不得删除
- **标点**：沿用各语言现有风格；省略号统一使用 `…`，不用 `...`
- **中文语气**：简体中文尽量少用句号（见 `AGENTS.md` §6）
- **猫猫语**：必须遵守 [LOCALIZATION-CAT.md](../architecture/LOCALIZATION-CAT.md) 的口吻、颜文字与白名单规范
- **不要对齐空格**：不要在译文前后补空格做对齐，除非原文本身依赖首尾空格拼接（例如 `*_prefix` / `*_suffix` 类键）
- **不能删信息**：错误提示中的原因、参数含义必须保留

---

## 5. 术语对照表

| English | 简体中文 | 日本語 | 繁體中文 |
|---|---|---|---|
| Canvas | 画布 | キャンバス | 畫布 |
| Layer | 图层 | レイヤー | 圖層 |
| Layer Group | 图层组 | レイヤーグループ | 圖層群組 |
| Mask | 蒙版 | マスク | 蒙版 |
| Brush | 画笔 / 笔刷 | ブラシ | 筆刷 |
| Brush Preset | 笔刷预设 | ブラシプリセット | 筆刷預設 |
| Opacity | 不透明度 | 不透明度 | 不透明度 |
| Flow | 流量 | 流量 | 流量 |
| Spacing | 间距 | 描点間隔 | 間距 |
| Scatter | 散布 | 描点の散らばり | 散佈 |
| Pressure | 压感 | 筆圧 | 壓感 |
| Dynamics | 动态 | ダイナミクス | 動態 |
| Symmetry | 对称 | 多重対称 | 對稱 |
| Guide Lines | 辅助线 | ガイドライン | 輔助線 |
| QuickShape | 速创形状 | クイックシェイプ | 速創形狀 |
| Puppet Warp | 操控变形 | パペットワープ | 操控變形 |
| Liquify | 液化 | ゆがみ | 液化 |
| X-sheet | 摄影表 | Xシート | 攝影表 |
| Onion Skin | 洋葱皮 | オニオンスキン | 洋蔥皮 |
| Timelapse | 延时摄影 | タイムラプス | 延時攝影 |
| Selection | 选区 | 選択範囲 | 選取範圍 |
| Undo / Redo | 撤销 / 重做 | 元に戻す / やり直し | 撤銷 / 重做 |

术语口径以现有 `strings.xml` 为准；同一术语在不同面板中应保持同一种译法

---

## 6. 开发者：新增或修改文案的流程

1. 在 `values/strings.xml` 写英文源文案（先写英文，或中文完成后当次提交补齐英文）
2. 同步更新 `values-zh-rCN/strings.xml`
3. 运行门禁：

```bash
./scripts/check_i18n.sh
```

该门禁检查：

- 非 `ui/` 的 Kotlin 代码不得出现新的中文硬编码字面量（白名单见 `scripts/i18n_cjk_whitelist.txt`）
- `values/` 与 `values-zh-rCN/` 的 key 集合一致、占位符一致（`translatable="false"` 的条目除外）
- 新增的持久化 key 必须使用 `snake_case`

4. 日 / 繁 / 猫（及后续语言）可以在大版本发版前补齐，或由 Weblate 的翻译 PR 带入

> 常见坑：如果源字符串在 Weblate 上线后被修改，对应语言已有的译文会被平台标记为「需要编辑」。所以英文源文案尽量一次写准

---

## 7. 复数（`<plurals>`）现状

- 65 条单计数英文文案已迁移为 `<plurals>`（`one` / `other`），其余语言提供 `other`
- Kotlin 侧调用改为 `pluralStringResource` / `Resources.getQuantityString` / `showPluralToast`
- 多计数文案（如 `%1$d strokes / %2$d layers`）以及通过模板/资源 id 间接拼接的文案仍是普通 `<string>`：Android 的 `<plurals>` 只能按一个 quantity 选形，无法同时处理两个计数，暂时保持现状
- 新写数量型文案时优先使用 `<plurals>` 并配上 `one` / `other`
