# ReveriePaint P2P 茶绘信令端

基于 Cloudflare Workers + SQLite Durable Objects (WebSocket Hibernation API), 仅负责房间码匹配, 入房校验与 WebRTC SDP/ICE 交换, 不转发任何画布像素或笔画流量

设计文档见 [COLLAB-PAINTING-PLAN.md](../../docs/collab-sync/COLLAB-PAINTING-PLAN.md)

## 部署

```bash
cd collab/worker
npx wrangler deploy
```

配置中已绑定自定义域名 `reverieteapaint.lanrhyme.top`, 首次部署将自动在对应 Cloudflare Zone 下创建 proxied DNS 记录与 TLS 证书

## 本地联调

```bash
cd collab/worker
npx wrangler dev
curl -s http://127.0.0.1:8787/c/v1/health
```

## 测试

端到端用例会自行拉起本地 `wrangler dev`，用真实 WebSocket 覆盖建房、入房、审批、投票移出、信令转发、房主迁移、大厅目录和过期清理

```bash
cd collab/worker
npm test
```

- Node >= 20 (依赖内置 `fetch` 与 `WebSocket`)
- 首次运行会用 `npx` 拉取 `wrangler`, 无本地 node_modules 也可跑
- 本地测试用 `ROOM_TTL_MS`、`GHOST_PEER_TTL_MS` 和 `KICK_VOTE_MS` 将等待时间压到数秒，线上投票默认持续 60 秒

## 接口清单

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/c/v1/health` | 存活与版本探针, 返回 `disabled` 与 `turnConfigured` 状态 |
| `GET` | `/c/v1/ice` | 下发当前可用的 STUN / 可选 TURN 服务器列表 |
| `GET` | `/c/v1/rooms` | 查询当前在线的公开茶绘房间列表 |
| `POST` | `/c/v1/rooms` | 创建房间, 分配 6 位防混淆房间码并签发 `hostToken` (`isPublic` 为真时 `title` 必填) |
| `GET` | `/c/v1/rooms/:code/info` | 查询房间状态, 密码/审批门禁与画布信息 |
| `GET` | `/c/v1/rooms/:code/ws` | WebSocket 信令连接 (`peerId`, `role=host\|peer`, `token`, `name`, `pw`) |

## 无限画布兼容性

- 建房请求中的 `canvasMeta.infiniteCanvas` 为可选布尔值。缺省或为 `false` 时，普通房间沿用原有入房规则。
- 支持无限画布的客户端在 `/info` 和 `/ws` 查询参数中都发送 `infiniteCanvas=1`，包括房主和断线重连的成员。
- 标记为无限画布的房间对未声明支持的客户端返回 HTTP 409 和 `infinite_canvas_requires_update`。请求不会进入审批队列、占用名额或替换已有连接。密码和审批规则保持不变。

## 成员移出与投票

复用房间信令 WebSocket。支持投票的 Worker 在 `welcome`（已准入）和 `admitted` 中下发 `kickVoting`、当前成员可见的 `kickVote` 和已移出的 `removedPeerIds`，用于补齐掉线期间的状态。

| 请求 | 处理方式 |
|---|---|
| `start_kick_vote` + `targetPeerId` | 至少 3 人在线，目标为另一名在线成员。每人每 10 分钟只能成功发起一次。每间房同时只能有一场投票 |
| `cast_kick_vote` + `voteId` + 布尔值 `approve` | 按发起时的在线名单记票，发起者自动赞成，目标无投票权。服务端拒绝重复、迟到和错场的票 |
| `kick` + `targetPeerId` | 房主直接移出在线或已掉线的成员，客户端等到 `peer_left` 确认后才移除本地成员及连接 |

投票持续 60 秒，投票状态和发起记录保存在房间的 Durable Object 中。与房间过期共用一个 alarm，重连和离线事件不会推迟结算。开始时发送 `kick_vote_started`，仅包含目标、投票 ID、剩余毫秒和接收者能否投票。期间不广播票数或名单。管理操作暂停，画布同步照常进行。

赞成票多于反对票且至少达到初始人数的一半（向上取整）才通过。未通过时发送 `kick_vote_failed`。通过时沿用 `kicked` 和 `peer_left`，后者附带 `voteId` 和 `targetName`。禁入按本房间的 `peerId` 记录，不因退出、断线或房主变更失效。

## 房间生命周期与容错

- 房间 TTL 默认 24 小时, 有活跃连接时随信令活动顺延, 上限 7 天 (`ROOM_TTL_MS` 可调)
- 全员离线超过 `IDLE_TTL_MS` (默认 30 分钟) 或到达 TTL 上限时, 房间关闭并回收存储, 客户端收到 `4004 expired`
- 待审批成员撤回或断线后，服务端向房主发送 `join_cancelled` 和申请人的 `peerId`
- 新客户端在 WebSocket 握手时携带 `canvasReady=0` 或 `canvasReady=1`，在已准入的 `welcome` 或 `admitted` 中收到同名布尔值后，仅在同步状态变化时发送 `canvas_ready` 和布尔值 `ready`。就绪状态只对当前连接有效，旧客户端可省略
- 房主退房或被移出时，按入房时间和 `peerId` 的顺序选择在线成员，跳过明确报告未同步的成员。手动交接同样要求目标未处于加载中。若只剩离线成员，服务端暂存第一顺位成员，待其重连并具备画布后补发 `hostToken`
- 房主断线时发送 `host_offline`，离线期间入房的成员也会收到通知。离线满 5 秒后，首位符合条件的成员可用 `claim_host` 接管。满 7 秒仍无人认领时，房间复用现有 alarm 优先交给已确认同步的成员。只有旧客户端的房间仍沿用主动认领。房主及时回归会取消接管，`host_online` 附带其成员信息
- 房主进程被杀或本地 `hostToken` 丢失时, 断线 `HOST_RECLAIM_WINDOW_MS` (默认 60 秒) 内可凭 `peerId` 重新认领并换发新 token, 窗口外仍必须携带正确 token
- 异常掉线未发 `leave` 的成员超过 `GHOST_PEER_TTL_MS` (默认 10 分钟) 后惰性清理, 释放昵称与虚拟 IP 占位
- 公开房间大厅按展示字段变化写入, 相同状态下每 5 分钟最多刷新一次, 避免每个信令都触发一次目录写库

## 可选 TURN 注入

未绑卡时默认仅下发免费公共 STUN 列表, 如后续自建 `coturn` 或开启 Cloudflare TURN, 可通过变量或 Secret 热注入而无需改客户端:

```bash
npx wrangler secret put TURN_SHARED_SECRET
npx wrangler deploy --var TURN_URLS:"turn:turn.lanrhyme.top:3478?transport=udp"
```

## 自建与社区 EasyTier 中继节点

如需部署专属或社区贡献的 EasyTier 中继节点并通过 `RELAY_PEERS` 热下发给全部客户端, 请参阅 [docs/community/COLLAB-RELAY-CONTRIBUTE.md](../../docs/community/COLLAB-RELAY-CONTRIBUTE.md)
