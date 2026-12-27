# 主页画室资讯系统架构（Cloudflare D1 + Worker Admin + Pages）

> 本文档说明 ReveriePaint 主页 `STUDIO_NEWS` 卡片的远端可控资讯架构、客户端缓存/回退机制以及免绑卡 Cloudflare 部署方案

## 1. 架构目标与读写分离

为了在作者可控随时发布/编辑/置顶公告的同时，不消耗 Cloudflare Workers Free 计划每天 10 万次总请求配额（账号内已与 `telemetry`、`collab` 共享），并免去 R2 绑卡门槛，资讯系统采用**D1 管理端 + Pages 静态分发**的读写分离方案：

```
作者管理操作 ──> revp-news-admin.lanrhyme.top (CF Worker + ADMIN_TOKEN)
                      ├── 读写状态与封面图 ──> D1: reveriepaint_news (免费 5GB)
                      └── sync-pages / Direct Upload ──> Cloudflare Pages

用户端读取   ──> revp-news.lanrhyme.top/feed.json (Pages 自定义域，回退 reveriepaint-news.pages.dev/feed.json)
                      └── 纯静态资产分发：0 Worker 请求消耗、无限请求与带宽、无需绑卡
```

- 当 `feed.json` 不可达、禁用 (`enabled: false`) 或当前无适配版本/时间窗内的条目时，客户端自动无缝兜底展示本地安装包内置的 `CHANGELOG_ZH.md` / `CHANGELOG.md` 摘要，不会出现空白卡片

## 2. `feed.json` 数据契约 (`schemaVersion = 1`)

```json
{
  "schemaVersion": 1,
  "enabled": true,
  "updatedAt": "2026-12-15T12:00:00Z",
  "carouselIntervalMs": 6000,
  "items": [
    {
      "id": "market-countdown",
      "publishedAt": "2026-12-15T12:00:00Z",
      "startsAt": null,
      "endsAt": null,
      "pinned": true,
      "priority": 100,
      "tone": "accent",
      "minAppVersion": null,
      "maxAppVersion": null,
      "tag": "Market",
      "tagZh": "插件市场",
      "title": "Plugin Market & Countdown Sample",
      "titleZh": "插件市场与倒计时示例上线",
      "summary": "Install official plugins directly inside ReveriePaint",
      "summaryZh": "现已支持在应用内浏览并一键安装官方示例插件",
      "body": "## Highlights\n- One-tap install from Plugin Market",
      "bodyZh": "## 本期亮点\n- 支持在插件市场直接浏览并安装插件",
      "coverUrl": "https://revp-news.lanrhyme.top/assets/banner.png",
      "action": {
        "type": "plugin_market",
        "label": "Open Plugin Market",
        "labelZh": "前往插件市场",
        "target": "top.lanrhyme.countdown"
      }
    }
  ]
}
```

### 客户端过滤与安全约束（`StudioNewsFeedParser.kt`）

- **时间窗 (`startsAt` / `endsAt`)**：采用纯 Kotlin ISO-8601 解析器，兼容 Android API 23+，按客户端当前时间精确控制上下线
- **版本定向 (`minAppVersion` / `maxAppVersion`)**：复用 `VersionComparator`，支持只对新版本展示特性公告或只对旧版本展示升级提示
- **动作与链接校验**：仅允许 `http://` 与 `https://` URL，拒绝 `javascript:` / `file:` 等危险协议；`action.type` 支持：
  - `none`：仅阅读 Markdown 正文
  - `url`：系统浏览器打开链接
  - `plugin_market`：在主页直接打开插件市场，若填写 `target`（如 `top.lanrhyme.countdown`）则加载目录后自动弹出对应插件详情与安装确认框
  - `changelog`：打开本地版本更新日志弹窗
  - `check_update`：触发 `UpdateManager.checkForUpdates`

## 3. 客户端加载与交互流程

- **首屏秒开**：进入主页后立即展示缓存的 `feed.json`（或本地 Changelog 兜底），不阻塞 UI 渲染
- **静默节流同步**：距离上次拉取 >= 5 分钟才后台请求 `BuildConfig.NEWS_FEED_URL`；弹窗内点刷新按钮时追加时间戳参数主动穿透 CDN 拉取最新内容
- **构建配置切换**：可通过 Gradle 属性 `-PnewsFeedUrl=<url>` 指向本地联调端，或 `-PnewsFeed=false` 在纯离线/第三方构建中关闭远端资讯请求

Android 与桌面共用[资讯卡状态与刷新](../../studio-ui/src/jvmSharedMain/kotlin/com/reverie/paint/studio/home/StudioNews.kt)和[解析器](../../document-core/src/jvmSharedMain/kotlin/com/reverie/paint/model/StudioNewsFeedParser.kt)。桌面端的[缓存与图片解码](../../desktop/src/main/kotlin/com/reverie/paint/desktop/DesktopNews.kt)使用配置目录下的 `studio_news.json`。桌面自动请求只访问项目的两个 HTTPS 分发域名，拒绝重定向。资讯上限为 1 MiB，封面上限为 2 MiB。普通链接由用户点击后交给浏览器，桌面隐藏 Android 插件市场和安装更新动作。

两端均可用 `-PnewsFeed=false` 构建以停用远程画室资讯。`-PnewsFeedUrl` 自定义地址仅用于 Android。每日一言使用单独的服务与缓存。

## 4. 代码分布

- 服务端 Worker 与控制台：[news/worker/README.md](../../news/worker/README.md)
- 纯 Kotlin 模型与单测：[StudioNewsModels.kt](../../document-core/src/commonMain/kotlin/com/reverie/paint/model/StudioNewsModels.kt) · [StudioNewsModelsTest.kt](../../app/src/test/java/com/reverie/paint/model/StudioNewsModelsTest.kt)
- 缓存与拉取仓库：[StudioNewsRepository.kt](../../app/src/main/java/com/reverie/paint/core/home/StudioNewsRepository.kt)
- 主页轮播卡与详情弹窗：[StudioNewsCard.kt](../../studio-ui/src/commonMain/kotlin/com/reverie/paint/studio/home/StudioNewsCard.kt) · [StudioNewsDialog.kt](../../studio-ui/src/commonMain/kotlin/com/reverie/paint/studio/home/StudioNewsDialog.kt)
