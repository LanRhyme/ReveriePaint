# Issue Reply Bot

参考 [nob](https://github.com/hetpatel-11/nob) 的思路：仓库内放策略/风格文件，检索代码与文档，先分诊再决定是否回复，拿不准就不公开发言。

## 文件

- `config.yml`：模式、置信度门槛、维护者名单、标签
- `policy.md`：什么时候能回答、什么时候不要回答
- `response-style.md`：语气、长度、格式
- `reply.py`：检索 + 分诊 + 生成

## 模式（`config.yml` 的 `mode`）

- `shadow`：永不自动发评论，只打 `ai:needs-review`
- `guarded`（默认）：置信度达标且有代码/文档证据才自动回复，否则打标签
- `full`：总是自动回复

## 维护者命令（在 issue 里评论）

- `/ai-draft`：生成并发送带“AI 草稿”标注的回复
- `/ai-post`：生成并发送正式回复
- `/ai-ignore`：打 `bot:skip` 标签，之后不再自动处理

## 部署

1. 仓库 secret：`OPENCODE_API_KEY`（OpenCode Go）
2. 可选变量：`OPENCODE_BASE_URL`、`OPENCODE_MODEL`（默认 `deepseek-v4.1-flash`）
3. 手动调试：Actions → Issue Reply Bot → Run workflow，`mode=prompt` 只打印提示词，`gen` 生成不发，`post` 发送
