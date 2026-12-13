# Krita brush name translations

每个文件对应一种应用语言，schema 固定为：

```json
{
  "locale": "zh-rCN",
  "names": {
    "Airbrush_eraser": "喷枪 橡皮擦",
    "b)_Basic-2_Opacity": "b) 基本-2 不透明度"
  }
}
```

- key 是 Krita 内置预设的英文名（`paintoppresets/*.kpp` 的文件名，不含扩展名）；
- value 是官方语言包译名；没有译名的语言可以是空 `names`（如 `en.json`）。
- 运行期由 `BrushPresetTranslations` 按当前应用 Locale 加载并缓存；
  用户导入的自定义笔刷查不到 key，**保留原名**。

## 生成 / 同步

```bash
# 简体中文（默认读取 ~/Projects/krita-source/po/zh_CN/krita.po）
python3 scripts/sync_brush_names.py

# 日语
python3 scripts/sync_brush_names.py \
  --po ~/Projects/krita-source/po/ja/krita.po --locale ja \
  --out app/src/main/assets/i18n/brush_names/ja.json

# 只校验现有 JSON 是否与 po 一致（CI 可用）
python3 scripts/sync_brush_names.py --po ~/Projects/krita-source/po/zh_CN/krita.po --check
```

脚本只保留内置预设能对上的条目，不会把整份 `krita.po` 打进 APK；
已有 JSON 中 po 缺失的条目会保留，便于手工补译。
