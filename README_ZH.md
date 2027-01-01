<div align="center">

<img src="art/icon.svg" width="128" height="128" alt="ReveriePaint Icon" />

# ReveriePaint

[English](README.md) | [简体中文](README_ZH.md)

<p>
  <a href="https://reveriepaint.lanrhyme.top"><img src="https://img.shields.io/badge/官网-reveriepaint.lanrhyme.top-5A6E8A?style=flat-square" alt="Website"></a>
  <a href="https://reveriepaint.lanrhyme.top/docs/"><img src="https://img.shields.io/badge/文档-使用指南-7C8F9E?style=flat-square" alt="Docs"></a>
  <a href="https://github.com/LanRhyme/ReveriePaint/releases"><img src="https://img.shields.io/github/v/release/LanRhyme/ReveriePaint?color=5A6E8A&style=flat-square" alt="Release"></a>
  <a href="https://mirrorchyan.com/zh/projects?rid=ReveriePaint&os=android"><img src="https://img.shields.io/badge/Mirror%E9%85%B1-%E9%AB%98%E9%80%9F%E4%B8%8B%E8%BD%BD-5A6E8A?style=flat-square" alt="MirrorChyan"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2023%2B)-5A6E8A?style=flat-square" alt="Android Version">
  <img src="https://img.shields.io/badge/Arch-arm64--v8a-7C8F9E?style=flat-square" alt="Architecture">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-8D9E8F?style=flat-square" alt="License"></a>
  <a href="https://afdian.com/a/LanRhyme"><img src="https://img.shields.io/badge/Afdian-@LanRhyme-946ce6?style=flat-square" alt="Afdian"></a>
  <a href="https://discord.gg/yUVVJSpMW"><img src="https://img.shields.io/badge/Discord-%E5%8A%A0%E5%85%A5%E7%A4%BE%E5%8C%BA-5865F2?style=flat-square&logo=discord&logoColor=white" alt="Discord"></a>
  <a href="https://hosted.weblate.org/projects/reveriepaint/"><img src="https://hosted.weblate.org/widget/reveriepaint/app/svg-badge.svg" alt="使用 Weblate 翻译"></a>
  <img src="https://img.shields.io/badge/QQ%E7%BE%A4-729283213-12B7F5?style=flat-square" alt="QQ Group">
</p>

基于 Krita 图像内核与 Jetpack Compose 构建的 Android 原生绘画应用

</div>

---

## 官方导航

- **项目官网**: [reveriepaint.lanrhyme.top](https://reveriepaint.lanrhyme.top)
- **使用文档**: [reveriepaint.lanrhyme.top/docs/](https://reveriepaint.lanrhyme.top/docs/)

---

## 项目架构

ReveriePaint 采用混合架构设计:

```
Kotlin / Jetpack Compose UI (现代化触控交互与界面)
       │ JNI
C++ ReverieCore (文档状态与渲染管线)
       │ C++
Krita Core Engine (KisImage / KisPainter / KisPaintOp)
```

- **界面层**: Jetpack Compose 构建, 针对平板触控与手势深度定制, 支持 Material You 动态色彩与自定义主题
- **核心层**: C++ 原生引擎, 封装 Krita 笔刷与图像合成流水线, 文档操作与投影合成均在渲染后台异步执行

Android 构建使用系统 zlib 读写工程。预编译目录中请勿放入 libz.so，刷新原生库后请运行 `./scripts/check_native_symbols.sh`。

### Windows 和 Linux 桌面预览版

x64 桌面应用使用 Kotlin Multiplatform、Compose Multiplatform 和 RevoUI。Android 与桌面在 `:workspace-core` 共用视口变换和停靠布局，在 `:document-core` 共用工程元数据、印刷尺寸换算、绘画计时、笔刷分类、笔画滤波、OKLCH 颜色和快捷键逻辑，在 `:studio-ui` 共用主页、画廊、设置和新建页的布局与控件，以及工作区、工具栏、颜色、图层、笔刷库和笔刷编辑器控件。桌面默认进入主页。新建或打开作品后默认使用专业工作区，可从设置切换到贴边或自由悬浮。桌面普通版使用独立的 C++17 光栅后端，Linux x64 的 Krita 版与 Android 共用 Krita 的 RGB8 像素图层和笔刷引擎。

准备 JDK 17、CMake 3.22 以上、Ninja 和支持 C++17 的编译器。在仓库根目录运行下列命令。Windows 建议使用 LLVM-MinGW，并将 `./gradlew` 替换为 `.\gradlew.bat`。

```bash
./gradlew :desktop:run
./gradlew :workspace-core:desktopTest :document-core:desktopTest :studio-ui:desktopTest :desktop:test
./gradlew :desktop:distZip
```

可选的 `ReveriePaint-linux-x64-krita.zip` 携带 Krita 运行库、绘画插件、KPP 和 MyPaint 笔刷预设。请先[构建所需的 Krita 目标](docs/architecture/DESKTOP.md#linux-x64-的-krita-文档与笔刷)，准备匹配的 Qt 6、KF6、Eigen、Imath、Boost 开发文件和 libmypaint、Python 3、binutils、patchelf。目标机仍需安装兼容的 Qt、KDE 等系统库。

```bash
./gradlew -PdesktopKritaBuild=../krita-source/build-desktop :desktop:test :desktop:distZip
```

- **绘画和压感**　支持分层绘画、选区、变换（`Ctrl+T`）、颜色调整（`Ctrl+M`）、辅助线和液化。Windows 可在「手写笔与按键」设置中切换 Windows Ink、WinTab 并试笔。Linux 在 X11 下通过 XInput 2 接收压力。新建画布时会按尺寸和本机内存预算计算图层上限。
- **笔刷**　便携版自带 Android 的像素笔刷、马克笔和颜色涂抹笔刷，可为每支笔刷设置压感曲线、防抖和快捷滑块，支持搜索、收藏、复制和整组导出，不占用 64 个自定义笔尖名额。可导入 ABR 采样笔与计算圆笔，也可从 Android 的 `.revquill`、Krita 笔刷包或自带素材的 KPP 转换支持的笔刷。支持搜索、勾选导入与批量移除。导出 `.revquill` 会保留桌面参数并附带 Android 可用的预设。其他笔刷引擎与复杂动态的[支持范围见桌面说明](docs/architecture/DESKTOP.md#在便携版与-android-之间交换笔刷)。
- **工程**　兼容的 `.revp` 和 OpenRaster 文件可保留可编辑图层、组、蒙版与图案填充。动画轨道和关键帧请保存为 `.revp`。可导出分层 RGB8 PSD 副本、GIF、PNG 序列或 MP4 视频。不同编辑器对扩展字段和笔刷引擎的支持有差异，跨端编辑时建议保留原件。

详见[桌面端使用与构建](docs/architecture/DESKTOP.md)，包括格式限制、内置 JRE 的便携包、Linux 应用菜单入口与交叉编译方法。无限画布仍需使用 Android 版。

### 使用 RevoUI 构建

应用默认从 Maven Central 引入 [RevoUI](https://github.com/ReverieNook/RevoUI) 0.1.3，版本固定在 `app/build.gradle.kts` 和 `studio-ui/build.gradle.kts`，无需另行克隆组件库。两种构建方式共用同一套数字键盘、连续圆角和工具栏提示。

```bash
./gradlew :app:assembleDebug                            # Maven Central 发布版
./gradlew -PrevoUiPath=../RevoUI :app:assembleDebug     # 本地源码联调
```

`revoUiPath` 指向 RevoUI 仓库根目录，支持绝对路径和相对本仓库根目录的路径，移除该参数即可切回发布版

桌面端的画布光效默认使用 RevoUI 0.1.3 的 `RevoWaveReveal`，从画廊卡片中心展开。
若本地 RevoUI 另有 `RevoWaveLaunch`，则可从松手位置继续加载时的蓄力动画，并在波纹扫过时显示绘画控件。
联调时检查配置日志中的 `RevoUI source build: wave launch API = true`。

```sh
./gradlew -PrevoUiPath=../RevoUI :desktop:installDist :desktop:test
```

---

## 核心能力

- **Krita 原生笔刷系统**: 复用 Krita 核心画笔管线, 内置 240+ 预设, 支持笔刷工坊实时微调动态与压感响应曲线
  - 单支笔刷和笔刷组都可以导出为 `.revquill`，保留独立防抖和快捷滑块预设，也可选择 Krita 导出 `.bundle`
- **图层与混合体系**: 支持图层组嵌套、滤镜图层、剪贴蒙版、Alpha 锁定与 25 种图层混合模式
- **手写笔与手势交互**: 低延迟压感适配、悬浮光标预览、双指捏合缩放旋转及双指点击撤销手势
- **事件流回放与安全保存**: 二进制轻量笔迹录制, 支持倍速延时回放与后台定时自动保存机制
- **多人茶绘联机**: 基于 EasyTier 的实时协同绘画, 支持房间加密隔离、P2P 直连打洞与受限网络自动中继
- **插件扩展系统**: 支持 `.revplugin` 扩展包, 可扩展着色器/WASM 滤镜、脚本工具/宏/悬浮面板及笔刷色板资源包

更多功能细节与开发文档可参阅 [官方使用指南](https://reveriepaint.lanrhyme.top/docs/)、[文档中心](docs/README.md)、[插件系统文档](docs/plugin/README.md)（含配套插件制作 Skill [.agents/skills/reverie-plugin-dev/SKILL.md](.agents/skills/reverie-plugin-dev/SKILL.md)）、[AGENTS.md](AGENTS.md) 与 [CONTRIBUTING.md](CONTRIBUTING.md)

---

## 插件系统

ReveriePaint 支持通过 `.revplugin` 扩展包按需扩展创作能力, 面向日常绘画用户的核心体验如下:

- **可扩展内容**: 自定义 GLES Shader 与 WASM 滤镜、QuickJS 脚本工具与自动化宏、悬浮快捷面板, 以及笔刷/色板/渐变/图案资源包
- **安装与管理**: 在设置中进入「插件管理」从文件导入 `.revplugin` 安装包（或直接用 ReveriePaint 打开插件文件）, 支持随时启用、停用、查看权限与卸载
- **安全与权限**: 脚本与滤镜运行在独立沙盒中, 涉及画布、图层、文件或网络等能力需经明确授权后方可使用
- **插件许可**: 附带 [ReveriePaint Plugin Exception](LICENSE-PLUGIN-EXCEPTION)，非商业独立插件与纯创意资源包不受 GPLv3 传染限制，商业闭源代码插件需事先获得书面授权，详见 [插件许可与合规政策](docs/plugin/PLUGIN-POLICY.md)

想了解更多使用说明或自行制作插件, 可参阅 [官方使用指南](https://reveriepaint.lanrhyme.top/docs/) 与 [插件系统文档](docs/plugin/README.md)

---

## 翻译

ReveriePaint 使用 [Weblate](https://hosted.weblate.org/projects/reveriepaint/) 进行社区本地化

日语、繁体中文、西班牙语、巴西葡萄牙语、俄语等语言的翻译都在 Weblate 上维护，参与翻译不需要懂 Git。翻译规范与新语言申请见 [翻译指南](docs/community/TRANSLATION.md) 和 [Weblate 项目页](https://hosted.weblate.org/projects/reveriepaint/app/)

---

## 下载与使用

### 运行环境

| 平台 | 选择安装包与启动 |
| --- | --- |
| Android 6.0 及以上（API 23+） | 根据设备选择 APK。64 位 ARM 使用 `arm64-v8a`，32 位 ARM 使用提供 `armeabi-v7a` 包的版本。推荐使用支持主动压感笔的平板。 |
| Windows x64 | 完整解压文件名以 `windows-x64-portable.zip` 结尾的便携包，运行 `ReveriePaint.exe`。 |
| Linux x64 | 完整解压文件名以 `linux-x64-portable.zip` 结尾的便携包，在解压目录运行 `./ReveriePaint`。需要 X11 或 XWayland。 |

### 安装渠道
- [GitHub Releases](https://github.com/LanRhyme/ReveriePaint/releases) 提供 Android APK 和桌面预览版。两种桌面便携包都内置 Java 运行时。
- [Mirror酱](https://mirrorchyan.com/zh/projects?rid=ReveriePaint&os=android) 提供 Android 正式版镜像。

### 崩溃报告与隐私
官方构建默认开启崩溃报告自动上报，用于定位闪退，上报内容只有崩溃堆栈、设备型号、系统版本与当前页面/工具标签，
**不含任何画作内容、文件名、账号凭据，也不含广告标识或位置信息**，可在「设置 → 隐私与诊断」随时关闭，关闭会同时清除本地安装标识

完整字段清单与保留期见 [docs/community/PRIVACY.md](docs/community/PRIVACY.md)，若你自行编译，可用 `-Ptelemetry=false`
（或不注入 `TELEMETRY_ENDPOINT`）得到完全不联网上报的构建

---

## 贡献者

感谢所有为 ReveriePaint 提交代码、修复问题与改进设计的贡献者:

<a href="https://github.com/LanRhyme/ReveriePaint/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=LanRhyme/ReveriePaint" alt="Contributors" />
</a>

欢迎查阅 [CONTRIBUTING.md](CONTRIBUTING.md) 了解如何参与项目开发与代码规范

---

## 社区中继节点

ReveriePaint 多人茶绘基于 EasyTier 实现 P2P 联机, 当双方处于受限 NAT 网络无法直连时, 将自动通过中继节点转发加密数据包

欢迎拥有闲置服务器的开发者参考 [docs/community/COLLAB-RELAY-CONTRIBUTE.md](docs/community/COLLAB-RELAY-CONTRIBUTE.md) 部署节点, 并通过 [中继节点贡献 Issue 模板](https://github.com/LanRhyme/ReveriePaint/issues/new?template=relay_node_zh.yml) 提交接入, 信令服务支持热更新, 无需客户端发版即可生效

---

## 赞助与支持

本项目由独立开发者与社区爱好者维护, 如果 ReveriePaint 对你的创作有所帮助, 欢迎通过爱发电支持我们持续迭代:

- **爱发电**: [afdian.com/a/LanRhyme](https://afdian.com/a/LanRhyme)

---

## 开源许可与致谢

- **应用源码**: [GPL-3.0-or-later](LICENSE) 附带 [ReveriePaint Plugin Exception v1.0](LICENSE-PLUGIN-EXCEPTION)
- **图像内核**: [Krita](https://invent.kde.org/graphics/krita) (GPL-3.0)
- **图标资源**: [Tabler Icons](https://tabler.io/icons) (MIT)

---

## 交流与反馈

- **官方网站**: [reveriepaint.lanrhyme.top](https://reveriepaint.lanrhyme.top)
- **使用文档**: [reveriepaint.lanrhyme.top/docs/](https://reveriepaint.lanrhyme.top/docs/)
- **Discord 社区**: [discord.gg/yUVVJSpMW](https://discord.gg/yUVVJSpMW)
- **QQ 交流群**: 729283213
- **问题反馈与建议**: 提交至 [GitHub Issues](https://github.com/LanRhyme/ReveriePaint/issues)
