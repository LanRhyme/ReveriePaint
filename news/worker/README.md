# ReveriePaint 主页资讯服务端（Cloudflare Worker + D1 + Pages）

面向 ReveriePaint 主页画室资讯卡片（`STUDIO_NEWS`）的零绑卡读写分离服务端，参考 [docs/architecture/HOME-NEWS.md](../../docs/architecture/HOME-NEWS.md)

## 架构概览（免绑卡 · 无限静态分发）

- **公开读取**：Client 读取 Cloudflare Pages 自定义域名 `https://revp-news.lanrhyme.top/feed.json`（回退 `https://reveriepaint-news.pages.dev/feed.json`），纯静态资产分发不计入 Worker `10万/天` 请求配额，无限流量，无需开通 R2 绑卡
- **管理写入**：作者访问 Worker 管理后台 `https://revp-news-admin.lanrhyme.top`，通过 `ADMIN_TOKEN` 登录后编辑双语公告、定时上下线、版本过滤、封面图与快捷动作；数据保存在 D1（`reveriepaint_news`），若配置了 `CF_API_TOKEN` 则保存时直接调用 Cloudflare Pages Direct Upload 同步静态产物，也可执行 `npm run sync-pages` 本地一键推送

## 本地联调与单测

```bash
# 运行服务端单元测试 (含 BLAKE3、D1 读写与发布过滤)
node --test news/worker/test/worker.test.mjs

# 启动本地模拟环境 (http://127.0.0.1:8789)
ADMIN_TOKEN=dev-admin node news/worker/dev-server.mjs

# Android 客户端联调本地 feed
./gradlew assembleDebug -PnewsFeedUrl=http://10.0.2.2:8789/feed.json
```

本地 SQLite 模拟库位于 `news/worker/.dev.sqlite`（已加入 `.gitignore`）

## Cloudflare 部署步骤

1. 初始化 D1 表结构并创建 Pages 项目：

```bash
cd news/worker
npx wrangler d1 execute reveriepaint_news --file=./schema.sql --remote
npx wrangler pages project create reveriepaint-news --production-branch=main --force
```

2. 配置密钥并部署管理端 Worker：

```bash
npx wrangler secret put ADMIN_TOKEN        # 管理后台登录与 API 鉴权口令
# 推荐：配置仅含 Account -> Cloudflare Pages: Edit 的 API Token 后，管理台点保存即可自动发布到 Pages
npx wrangler secret put CF_API_TOKEN
npx wrangler deploy -c wrangler.toml          # 部署管理端 (revp-news-admin.lanrhyme.top)
ADMIN_TOKEN=<口令> npm run sync-pages            # 导出并部署静态包至 Cloudflare Pages (revp-news.lanrhyme.top & pages.dev)
```

3. 在 Cloudflare Pages 项目 `reveriepaint-news` 绑定的自定义域中添加 `revp-news.lanrhyme.top`，并在 DNS 中添加指向 `reveriepaint-news.pages.dev` 的 CNAME 记录

配置完成后，管理台点击「保存并发布」会写入 D1 并自动上传到 Pages，主域与 `pages.dev` 同时生效；`npm run sync-pages` 仍可作为离线兜底

## 接口清单

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/api/health` | 公开 | 存活与配置探针（不泄露密钥） |
| `GET` | `/` | 公开页面 | 管理后台 SPA（未登录展示口令登录页） |
| `POST` | `/api/login` | 口令校验 | 校验 `ADMIN_TOKEN` 并签发 7 天 `HttpOnly` Cookie |
| `POST` | `/api/logout` | 公开 | 清除会话 Cookie |
| `GET` | `/api/state` | 管理员 | 读取完整状态（含草稿） |
| `PUT` | `/api/state` | 管理员 | 写入 D1；若已配 `CF_API_TOKEN` 则自动 Direct Upload 至 Pages |
| `GET` | `/api/bundle` | 管理员 | 导出 `feed.json` 与图片资产供 `sync-pages.mjs` 离线部署 |
| `POST` | `/api/upload` | 管理员 | 上传封面图至 D1 `news_assets`（PNG/JPG/WEBP/GIF <= 2MB） |
| `POST` | `/api/import-github` | 管理员 | 拉取最新 GitHub Release 并拆分为双语草稿模板 |
| `POST` | `/api/purge` | 管理员 | 手动刷新自定义域 CDN 缓存 |
| `GET` | `/feed.json` / `/assets/*` | 公开 | 本地联调与后台实时预览入口 |
