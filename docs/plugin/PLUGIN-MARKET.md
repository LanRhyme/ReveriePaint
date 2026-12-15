# ReveriePaint 插件市场与分发规范

ReveriePaint 内置插件市场对接官方纯索引仓库 [ReverieNook/ReveriePaint-Plugins](https://github.com/ReverieNook/ReveriePaint-Plugins)，支持在应用内浏览、检索、查看权限与 README 文档、一键下载安装 `.revplugin` 以及检测已安装插件更新

---

## 1. 整体架构（纯索引模式）

```text
ReverieNook/ReveriePaint-Plugins (GitHub Pages)
  ├─ index.json                      # 由 CI 从 plugin/*/manifest.json + market.json 自动汇总
  └─ plugin/<plugin-id>/
       ├─ manifest.json              # 与 .revplugin 包内原样一致的清单
       ├─ market.json                # downloadUrl / repository / 可选 i18n 与预览图扩展字段
       ├─ icon.png / preview.png     # 可选图标与 640x360 预览封面
       ├─ i18n/<locale>.json         # 可选本地化名称/简介/README 映射
       └─ README.md / README.zh-CN.md

开发者独立插件仓库 (例如 ReverieNook/reverie-plugin-countdown)
  └─ GitHub Release 附件 (<plugin-id>.revplugin)  <── market.json 的 downloadUrl 指向此处
```

- **默认官方索引地址**: `https://reverienook.github.io/ReveriePaint-Plugins/index.json`
- **自定义源支持**: 在应用内「插件管理 → 插件市场」右上角点击源配置图标，可切换为自定义或镜像 `index.json` 地址（支持 `http://` 与 `https://`），随时可一键重置为官方源

---

## 2. 客户端交互与安全安装流程

1. **入口与更新检测**: 在「插件管理」点击 **「插件市场」** 打开独立市场弹窗；打开插件管理页时也会自动拉取目录，为可升级的已安装插件显示更新徽标
2. **本地化与兼容性过滤**: 市场优先按当前应用语言（`nameI18n` / `descriptionI18n` / `readmeI18n`）展示并将有本地化说明的条目排在前面；同时依据 `minAppVersion`、`maxAppVersion`、`apiVersion` 与权限表校验兼容性，不兼容插件禁用安装按钮并提示原因
3. **两段式安装确认**: 点击安装或更新前先弹出确认框，展示作者、许可证、下载地址、`permissions`（高危权限高亮标出）以及远端 `README` 文档
4. **限额下载与真实包权限复核**: 使用 `OkHttp` 带实时进度条和取消按钮下载 `.revplugin`（受 `PluginPackageLimits` 总大小上限保护），随后交由 `PluginRepository.installFromFile` 执行 Zip Slip、压缩炸弹与清单校验；若压缩包内真实声明的权限超出安装前弹窗所展示范围，宿主仍会强制弹出二次权限确认弹窗

---

## 3. 提交插件到官方市场

1. 在你自己的仓库（推荐遵循 [reverie-plugin-dev](../../.agents/skills/reverie-plugin-dev/SKILL.md) 的独立仓库规范）构建并测试 `.revplugin` 打包产物，发布到 GitHub Release
2. Fork [ReverieNook/ReveriePaint-Plugins](https://github.com/ReverieNook/ReveriePaint-Plugins)，参考 `template/` 在 `plugin/<插件ID>/` 下新增目录：
   - `manifest.json`：与 `.revplugin` 包内保持一致；`name` 尽量使用英文或中英混合（CI 强制校验须含至少一个英文字母 `[A-Za-z]`），`description` 必填（建议英文，中文译文放入 `i18n/zh-CN.json` 或 `market.json`）
   - `market.json`：填写 `downloadUrl`（直链）、`repository`（代码插件必填）、`license` 等字段
   - **必须拆分双语 README**：分别提供英文 `README.md` 与中文 `README.zh-CN.md`（或在 `market.json` 同时提供 `readmeUrl` 与 `readmeI18n["zh-CN"]`）
   - 可选附上 `icon.png`（透明底单色模板图标会自动跟随主题色）、`preview.png`、`i18n/zh-CN.json`
3. 本地运行 `bun scripts/validate_plugins.ts` 校验通过后提交 PR，合并后 CI 会自动重建 `index.json` 并部署 GitHub Pages

---

## 4. 官方示例插件

- **绘画倒计时 (`top.lanrhyme.countdown`)**: 由原内置倒计时悬浮窗拆分独立而来，作者 `LanRhyme`，仓库位于 [ReverieNook/reverie-plugin-countdown](https://github.com/ReverieNook/reverie-plugin-countdown)
- 该插件以零权限（`permissions: []`）运行，结合沙盒 WebView 面板、`store.*` 持久化、`panel.setStatus` 折叠胶囊进度环与 `jobs.after` 后台到期轻提示，可作为开发轻量工具面板插件的参考模板
