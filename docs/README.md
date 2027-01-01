# ReveriePaint 文档中心

本目录按职责与子系统分层归档全部社区指南、插件规范、架构设计与历史事故复盘

> 面向 AI 代理与插件开发者的专用 Skill: [.agents/skills/reverie-plugin-dev/SKILL.md](../.agents/skills/reverie-plugin-dev/SKILL.md)

## 目录总览

| 目录 | 定位与主要内容 |
|---|---|
| [community/](./community/) | 面向用户与社区贡献者的公开说明（隐私政策、快捷键、EasyTier 茶绘中继节点部署） |
| [plugin/](./plugin/) | `.revplugin` 插件系统架构、包与 Manifest 规范、全量 Host API 手册、脚本/UI 指南与 Shader/WASM/资源包教程 |
| [architecture/](./architecture/) | 核心渲染管线优化、Krita 上游同步、遥测契约、回放校验、撤销覆盖与 3D 骨架标定 |
| [canvas/](./canvas/) | [笔刷署名与打包导出](./canvas/BRUSH-BUNDLES.md)、[真实混色研究](./canvas/PIGMENT-MIXING.md)、[矢量图层与线稿清理](./canvas/VECTOR-INK.md)、[参考图层](./canvas/REFERENCE-LAYER.md)、笔刷混合与湿画笔实验、图层列表与特殊图层、液化质量、填充/滤镜研究、手势与界面交互规范 |
| [animation/](./animation/) | 动画时间轴路线图、多轨道曝光、中割质量提升、洋葱皮关键帧与 SRT 分镜规范 |
| [stylus/](./stylus/) | Vivo、Xiaomi、Lenovo ZUI 手写笔适配、[Wacom Pro Pen 3 侧键](./stylus/WACOM-PRO-PEN-3.md)、笔身旋转与笔尖偏移标定 |
| [collab-sync/](./collab-sync/) | 多人协同茶绘方案、工程与手写笔设置原子备份恢复、参考图窗口 |
| [incidents/](./incidents/) | 线上崩溃、ABI 符号缺失、撤销重做 SIGABRT 与原生预测器 Abort 事后复盘 |
| [plans/](./plans/) | 历史里程碑规划、性能攻坚草案与设计规格归档（含 `superpowers/`） |

---

## 快速跳转

### 社区与用户指南
- [隐私说明 (PRIVACY)](./community/PRIVACY.md)
- [茶绘中继节点贡献指南 (中文)](./community/COLLAB-RELAY-CONTRIBUTE.md) · [English](./community/COLLAB-RELAY-CONTRIBUTE_EN.md)
- [键盘快捷键参考](./community/SHORTCUTS.md)
- [自定义工具栏图标和制作 ZIP 图标包](./community/TOOLBAR-ICONS.md)
- [单人无限画布与茶绘入房同步](./collab-sync/INFINITE-CANVAS.md)
- [WebDAV 同步目录与定期本地备份](./collab-sync/BACKUP-LOCATIONS.md)
- [多语言与翻译贡献指南 (TRANSLATION)](./community/TRANSLATION.md)

### 插件开发与架构（`docs/plugin/`）
- [插件系统总览与安全架构](./plugin/README.md)
- [包结构、Manifest 与声明式参数规范](./plugin/MANIFEST-AND-PACKAGING.md)
- [Host API 全量方法与权限手册](./plugin/HOST-API-REFERENCE.md)
- [QuickJS 脚本与交互 UI 开发指南](./plugin/SCRIPT-AND-UI-GUIDE.md)
- [Shader、WASM、资源包与调试验证指南](./plugin/SHADER-WASM-AND-ASSETS.md)
- [插件市场与分发规范](./plugin/PLUGIN-MARKET.md)
- [插件许可例外、商业边界与安全合规政策](./plugin/PLUGIN-POLICY.md)
- [插件制作自动化 Skill](../.agents/skills/reverie-plugin-dev/SKILL.md)

### 核心工程与重点事故索引
- [绘画会话的状态归属与文档切换](./architecture/VIEWMODEL-STATE.md)
- [平板专业工作区与画布停靠](./architecture/STUDIO-WORKSPACE.md)
- [桌面端使用、文件互通和构建](./architecture/DESKTOP.md)
- [Windows 与 Linux 桌面端移植计划](./plans/DESKTOP-KMP.md)
- [Android 与桌面端逐页对照](./plans/DESKTOP-COMPARISON.md)
- [Krita 上游同步机制](./architecture/KRITA-SYNC.md) · [核心库拆分规划](./plans/CORE-SPLIT.md)
- [渲染性能与双缓冲优化](./architecture/RENDER-OPTIMIZATION.md) · [遥测数据契约](./architecture/TELEMETRY.md) · [主页画室资讯架构](./architecture/HOME-NEWS.md)
- [ARM64 工程保存失败与 Android 系统 zlib](./incidents/INCIDENT-ANDROID-ZLIB.md)
- [撤销重做历史内存损坏复盘 (1.6.4)](./incidents/INCIDENT-1.6.4-HISTORY-REDO-CRASH.md)
- [预编译闭包缺失引发崩溃复盘 (1.6.2)](./incidents/INCIDENT-1.6.2-CRASHES.md)
- [MotionPredictor 原生 Abort 复盘 (1.11.4)](./incidents/INCIDENT-1.11.4-MOTIONPREDICTOR-ABORT.md)
