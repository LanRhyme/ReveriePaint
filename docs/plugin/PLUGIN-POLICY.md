# ReveriePaint 插件许可与合规政策

本文档规定 ReveriePaint `.revplugin` 插件的开源许可例外条款、商业化边界、纯创意资源包规则、安全合规红线及未来官方分发与插件市场准入要求

## 1 许可政策与例外条款

ReveriePaint 主程序源码遵循 **GNU General Public License v3.0 or later**（[LICENSE](../../LICENSE)），并附带 **ReveriePaint Plugin Exception v1.0**（[LICENSE-PLUGIN-EXCEPTION](../../LICENSE-PLUGIN-EXCEPTION)）

### 1.1 非商业代码插件与组织内部插件

- 通过 ReveriePaint 官方公开且沙盒化的插件接口（`manifest.json`、QuickJS `host.invoke` Host API、沙盒 WebView `window.reverie` 桥、声明式 `params.json` / `models.json` / 控件树 DSL、GLES2 `filter_shader` 契约、`pixel_wasm` wasm3 ABI）编写的独立可执行插件，不受 GPLv3 传染限制
- 仅用于非商业用途的独立插件可自由采用任意开源协议（如 MIT、Apache-2.0 等）或闭源私有许可
- 企业或组织内部自行开发并仅限内部使用、不进行公开商业分发的私有工具插件不受商业授权限制

### 1.2 商业化代码插件政策

- 任何针对包含可执行代码或逻辑的插件（`script_js`、`filter_shader`、`pixel_wasm`、WebView HTML 模块等）进行商业闭源分发、付费销售、付费订阅或其他商业化营利行为，均需事先通过 [官方仓库](https://github.com/LanRhyme/ReveriePaint) 或 [项目官网](https://reveriepaint.lanrhyme.top) 取得 ReveriePaint 版权方的书面授权或独立商业许可
- 本例外条款不限制 GNU GPLv3 本身已授予的权利（例如在完整遵守 GPL-3.0-or-later 条款的前提下公开源码并分发插件）
- ReveriePaint 版权方出具的书面授权或商业许可仅涵盖 ReveriePaint 自身拥有版权的代码与插件接口，不构成亦不能替代 Krita 等第三方 GPL/LGPL 组件版权方的授权，商业闭源插件开发者须自行独立评估与第三方许可证相关的合规风险

### 1.3 纯创意资源包（`resource_pack`）

- 仅包含非可执行创意数据（如笔刷预设、色板、渐变、图案，不含任何脚本、着色器或 WASM 等可执行代码）的 `resource_pack` 属于独立创意作品与数据资产，不构成与主程序组合的衍生软件作品
- 纯创意资源包不受 GPLv3 传染约束，也不受第 1.2 节商业许可条款限制，作者与画师可自由选择许可方式并自主分发或售卖

### 1.4 核心代码与第三方依赖边界

- 任何对 ReveriePaint 主程序源码、JNI 桥接层或 `ReverieCore` 原生引擎的修改及衍生作品，仍严格受 `GPL-3.0-or-later` 约束，本例外条款不赋予将主程序或引擎内部组件提取至闭源作品的权利
- 插件仅运行于宿主提供的沙盒解释器与受控接口内，不直接链接 Krita 等底层原生库
- ReveriePaint 所使用或随附的第三方开源组件（如 Krita、Qt、EasyTier 等）各自继续受其原始许可证约束，本例外条款仅适用于 ReveriePaint 自身拥有版权的代码与插件接口

## 2 安全、隐私与开发合规规范

- **权限最小化**：`manifest.json` 必须如实声明所需 `permissions`，严禁申请实际未使用的高危或敏感权限
- **网络与隐私透明**：涉及 `net.*`、`file.*` 或用户数据读取/导出的插件必须在说明文档中明确告知用途，严禁静默采集或上传用户画作、文件路径与隐私信息
- **沙盒与存储隔离**：严格遵守宿主 `store.*`、`workspace.*` 与 `bus.*` 隔离模型，禁止绕过安全校验、路径守卫或试图探测、提取宿主及引擎内部组件
- **禁止恶意行为**：严禁包含挖矿、恶意后门、破坏用户工程与画作、绕过用户授权或干扰宿主热路径与稳定性的代码

## 3 官方分发与插件市场准入要求

官方插件市场索引仓库为 [ReverieNook/ReveriePaint-Plugins](https://github.com/ReverieNook/ReveriePaint-Plugins)（详见 [PLUGIN-MARKET.md](./PLUGIN-MARKET.md)），拟收录或上架的插件需满足以下条件：

1. **开源准入**: 代码插件（`script_js`、`filter_shader`、`pixel_wasm`）源码完全公开，采用自由/开源许可证（如 GPL-3.0、MIT、Apache-2.0 等），并在 `market.json` 中提供 `repository` 与 `license`
2. **审查准入**: 闭源或商业化代码插件须经过官方安全、隐私与许可合规审查，取得书面授权并由维护者在 `market.json` 标记 `reviewed: true`
3. **纯创意资源包**: `resource_pack` 仅含笔刷、色板、渐变、图案等非可执行数据，不限开源协议且 `market.json` 可省略 `repository`
4. **元信息、命名与双语文档规范**:
   - `manifest.json` 的 `name` 尽量使用英文或中英混合（PR CI 强制要求包含至少一个英文字母 `[A-Za-z]`），中文名称与简介建议通过 `i18n/zh-CN.json` 或 `market.json` 的 `nameI18n["zh-CN"]` / `descriptionI18n["zh-CN"]` 提供
   - 必须将 README 拆分为英文 `README.md` 与中文 `README.zh-CN.md`（或在 `market.json` 同时提供 `readmeUrl` 与 `readmeI18n["zh-CN"]`）
   - `manifest.json` 与 `market.json` 需如实填写 `license`、`author`、`permissions` 与 `downloadUrl`
