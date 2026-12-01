# Issue Reply Bot

自动给新 issue 写回复：先查用户文档（Website-ReveriePaint）、仓库内部文档、CHANGELOG，再按关键词挑相关代码文件读片段，最后让模型用维护者的口吻写一条短回复。

## 怎么开

1. 仓库 Settings → Secrets and variables → Actions 里加 secret `OPENCODE_API_KEY`（OpenCode Go 的 key）。
2. 可选变量：
   - `OPENCODE_BASE_URL`（默认 `https://opencode.ai/zen/go/v1`）
   - `OPENCODE_MODEL`（默认 `deepseek-v4.1-flash`）
3. 手动测试：Actions → Issue Reply Bot → Run workflow，填 issue 编号，`dry_run` 打勾只打印不发送。

## 行为

- 只在 issue 打开时触发一次
- 跳过：维护者自己开的 issue、带 `bot:skip` 标签、维护者已经回复过的、机器人已经回复过的
- 评论以 `github-actions[bot]` 身份发出，末尾带 `<!-- issue-bot -->` 标记
- 回复风格：短、直接、指路已有功能或文档；bug 尽量从代码里找可疑原因，找不到就只问关键信息

## 关掉

删除或禁用 `.github/workflows/issue-bot.yml` 即可。
