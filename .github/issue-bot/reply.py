#!/usr/bin/env python3
"""ReveriePaint issue bot.

Pipeline: fetch issue -> skip checks -> BM25 over user docs (Website-ReveriePaint)
+ internal docs (ReveriePaint/docs) + CHANGELOG + code grep -> DeepSeek reply.

Env:
  GITHUB_TOKEN, GITHUB_REPOSITORY, ISSUE_NUMBER
  OPENCODE_API_KEY, OPENCODE_BASE_URL (default https://opencode.ai/zen/go/v1), OPENCODE_MODEL
  SITE_DOCS (default /tmp/docs-site/docs), REPO_DOCS (default $GITHUB_WORKSPACE/docs)
  DRY_RUN=true -> print prompt only
"""
import json, os, re, subprocess, sys, urllib.request

try:
    import jieba
except ImportError:  # pragma: no cover
    jieba = None

API = "https://api.github.com"
REPO = os.environ.get("GITHUB_REPOSITORY", "LanRhyme/ReveriePaint")
OWNER = REPO.split("/")[0]
TOKEN = os.environ.get("GITHUB_TOKEN", "")
WS = os.environ.get("GITHUB_WORKSPACE", ".")
SITE_DOCS = os.environ.get("SITE_DOCS", "/tmp/docs-site/docs")
REPO_DOCS = os.environ.get("REPO_DOCS", os.path.join(WS, "docs"))
DRY = os.environ.get("DRY_RUN", "false").strip().lower()
MODEL = os.environ.get("OPENCODE_MODEL", "deepseek-v4.1-flash")
BASE = os.environ.get("OPENCODE_BASE_URL", "https://opencode.ai/inference/go/v1").rstrip("/")
KEY = os.environ.get("OPENCODE_API_KEY", "")
ISSUE = int(os.environ.get("ISSUE_NUMBER", "0"))
DOC_BASE = "https://reveriepaint.lanrhyme.top/docs/guide/"

STOP = set("""the and for with that this from have will your you are not but can could should would please thanks thank
issue bug feature app device android version using also just very much more most some any all what when where which
how why is are was were be been being do does did done get got use used has have had it its of to in on at by as""".split())
STOP_ZH = set("的 了 是 在 我 有 和 就 不 人 都 一 一个 上 也 很 到 说 要 去 你 会 着 没有 看 好 自己 这 那 里 吗 呢 吧 啊 呀 么 什么 怎么 为什么 可以 不能 这个 那个 现在 还是 已经 但是 所以 如果 因为 然后 而且 或者 以及 一个 一些 希望 建议 增加 支持 功能 问题 出现 时候 使用 需要 感觉 应该 觉得 有点 比较 真的 就是 不是 这样 那样 一直 每次 需要 可是 我们 你们 他们 它".split())


GENERIC = set("""设置 使用 支持 功能 问题 希望 建议 增加 可以 需要 感觉 现在 已经 但是 所以 时候 出现 一直 有点 比较 真的
就是 不是 这样 那样 每次 可是 我们 你们 他们 一个 一些 应用 版本 设备 系统 手机 平板 软件 内容 里面 这里 那里
之后 之前 然后 而且 或者 以及 还有 没有 不能 不会 还是 只是 如果 因为 应该 觉得 这种 那种 什么 怎么 为什么 哪个
视频 图片 文件 时间 地方 东西 感觉 操作 点击 选择 打开 关闭 显示 看到 知道 可能 其实 一点 一下""".split())

ZH2EN = {
 "帧率": ["fps", "framerate"], "动画": ["anim", "animation"], "播放": ["playback", "play", "anim"],
 "预览": ["preview"], "导出": ["export"], "导入": ["import"], "图层": ["layer"], "笔刷": ["brush"],
 "画笔": ["brush"], "选区": ["selection"], "变换": ["transform", "selection"], "手势": ["gesture"],
 "快捷键": ["shortcut", "key"], "撤销": ["undo", "history"], "重做": ["redo"], "蒙版": ["mask"],
 "剪贴": ["clipping", "mask"], "滤镜": ["filter"], "液化": ["liquify"], "对称": ["symmetry"],
 "压感": ["pressure", "stylus"], "手写笔": ["stylus"], "吸色": ["picker", "color"], "取色": ["picker", "color"],
 "颜色": ["color"], "色彩": ["color"], "画布": ["canvas"], "触控": ["touch"], "手势": ["gesture"],
 "缩放": ["zoom", "scale"], "旋转": ["rotate"], "翻转": ["flip"], "时间轴": ["timeline", "anim"],
 "关键帧": ["keyframe", "anim"], "变焦": ["zoom"], "性能": ["perf", "performance"], "卡顿": ["jank", "perf"],
 "闪退": ["crash", "exception"], "崩溃": ["crash"], "内存": ["memory", "oom"], "保存": ["save"],
 "工程": ["project", "document"], "备份": ["backup"], "同步": ["sync"], "联机": ["collab"],
 "音频": ["audio"], "首选项": ["preference", "settings"], "设置": ["settings"],
}


DOMAIN = """帧率 帧 动画 播放 预览 视频 导出 导入 笔刷 画笔 压感 手写笔 笔尖 光标 选区 变换 套索 魔棒 液化
对称 辅助线 分格 图层 蒙版 滤镜 剪贴 涂层 调色板 取色 吸色 色彩 渐变 文字 快捷键 手势 撤销 重做 历史
保存 工程 备份 协同 茶绘 联机 音频 时间轴 关键帧 洋葱皮 透视 描边 填充 油漆桶 形状 网格 参考 设置 性能
卡顿 闪退 崩溃 内存 发热 耗电 触控 缩放 旋转 翻转 画布 界面 面板 按钮 菜单 工具 快捷操作 启动器 回放""".split()


def salient(text):
    out = []
    for d in DOMAIN:
        if d in (text or "") and d not in out:
            out.append(d)
    for t in tokenize(text):
        if t in GENERIC or len(t) < 2:
            continue
        if t not in out:
            out.append(t)
    return out


def tokenize(text):
    text = text or ""
    out = []
    if jieba is not None:
        for w in jieba.cut(text):
            w = w.strip().lower()
            if not w or w in STOP or w in STOP_ZH:
                continue
            if re.fullmatch(r"[a-z0-9][a-z0-9_\-]{2,}", w) or re.fullmatch(r"[\u4e00-\u9fff]{2,}", w):
                out.append(w)
    else:  # fallback: latin words + CJK bigrams
        for w in re.findall(r"[A-Za-z][A-Za-z0-9_\-]{2,}", text):
            w = w.lower()
            if w not in STOP:
                out.append(w)
        cjk = re.sub(r"[^\u4e00-\u9fff]", "", text)
        out += [cjk[i:i + 2] for i in range(len(cjk) - 1)]
    return out


def api(path, method="GET", data=None):
    req = urllib.request.Request(API + path, method=method)
    req.add_header("Authorization", "Bearer " + TOKEN)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "reverie-issue-bot")
    body = None
    if data is not None:
        body = json.dumps(data).encode()
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, body, timeout=40) as r:
        return json.loads(r.read().decode() or "{}")


def read_chunks(root, url_prefix):
    chunks = []
    if not os.path.isdir(root):
        return chunks
    for dirpath, _dirs, files in os.walk(root):
        for fn in files:
            if not fn.endswith(".md"):
                continue
            path = os.path.join(dirpath, fn)
            try:
                text = open(path, encoding="utf-8", errors="ignore").read()
            except OSError:
                continue
            rel = os.path.relpath(path, root)
            page = rel[:-3]
            url = url_prefix + page.replace(os.sep, "/")
            head, buf = "", []
            for line in text.splitlines():
                if line.startswith("#"):
                    if buf and "".join(buf).strip():
                        chunks.append({"src": url, "head": head, "text": "\n".join(buf).strip()})
                    head, buf = line.lstrip("#").strip(), []
                elif line.strip():
                    buf.append(line.strip())
                elif buf:
                    buf.append("")
            if buf and "".join(buf).strip():
                chunks.append({"src": url, "head": head, "text": "\n".join(buf).strip()})
    return [c for c in chunks if len(c["text"]) >= 30]


def rank(chunks, query, top_k, per_page=1):
    """BM25 over chunks; query is list of tokens (already weighted by repetition)."""
    import math
    docs = [tokenize(c["head"] + " " + c["text"]) for c in chunks]
    n = len(docs)
    if not n:
        return []
    df = {}
    for toks in docs:
        for t in set(toks):
            df[t] = df.get(t, 0) + 1
    avgdl = sum(len(d) for d in docs) / n
    q = {}
    for t in query:
        q[t] = q.get(t, 0) + 1
    k1, b = 1.2, 0.75
    GENERIC_PAGES = {"install": 0.45, "community": 0.45, "contributing": 0.45, "faq": 0.6}
    scored = []
    for toks, c in zip(docs, chunks):
        tf = {}
        for t in toks:
            tf[t] = tf.get(t, 0) + 1
        s = 0.0
        for t, qw in q.items():
            if t not in tf:
                continue
            idf = math.log(1 + (n - df.get(t, 0) + 0.5) / (df.get(t, 0) + 0.5))
            s += qw * idf * (tf[t] * (k1 + 1)) / (tf[t] + k1 * (1 - b + b * len(toks) / (avgdl or 1)))
        if s > 0:
            page = c["src"].rstrip("/").split("/")[-1]
            s *= GENERIC_PAGES.get(page, 1.0)
            scored.append((s, c))
    scored.sort(key=lambda x: -x[0])
    out, per = [], {}
    for s, c in scored:
        if per.get(c["src"], 0) >= per_page:
            continue
        per[c["src"]] = per.get(c["src"], 0) + 1
        out.append((round(s, 1), c))
        if len(out) >= top_k:
            break
    return out


def changelog_hits(title, body, limit=6):
    path = os.path.join(WS, "CHANGELOG_ZH.md")
    if not os.path.exists(path):
        return []
    version, hits = "", []
    ttoks = salient(title)
    btoks = salient(body)[:10]
    for line in open(path, encoding="utf-8", errors="ignore"):
        line = line.strip()
        m = re.match(r"^##+\s+([vV]?\d[\w.\-]*)", line)
        if m:
            version = m.group(1)
            continue
        if not (line.startswith("- **") or line.startswith("- ")):
            continue
        toks = set(tokenize(line))
        s = 0
        for t in ttoks:
            if t in toks:
                s += 3
        for t in btoks:
            if t in toks:
                s += 1
        if s >= 3:
            hits.append((s, version, line[:220]))
    hits.sort(key=lambda x: -x[0])
    return hits[:limit]


def code_context(title, body, limit_files=8):
    """Pick files by EN filename keys mapped from the issue's domain terms, then pull
    the lines around matching identifiers/keywords so the model sees real code."""
    root = os.path.join(WS, "app", "src", "main")
    if not os.path.isdir(root):
        return []
    terms = salient(title)
    en_keys = set()
    for t in terms:
        for e in ZH2EN.get(t, []):
            en_keys.add(e.lower())
        if re.fullmatch(r"[a-z0-9_\-]{3,}", t):
            en_keys.add(t.lower())
    if not en_keys:
        return []
    files = []
    for dirpath, _dirs, names in os.walk(root):
        for fn in names:
            if not fn.endswith((".kt", ".java", ".cpp", ".h")):
                continue
            base = fn.lower()
            score = sum(1 for k in en_keys if k in base)
            if score:
                files.append((score, os.path.join(dirpath, fn)))
    files.sort(key=lambda x: (-x[0], 0 if x[1].endswith(".kt") else 1, x[1]))
    picked = [p for _s, p in files[:limit_files]]
    out = []
    for path in picked:
        try:
            lines = open(path, encoding="utf-8", errors="ignore").read().splitlines()
        except OSError:
            continue
        zh_terms = [t for t in terms if re.search(r"[\u4e00-\u9fff]", t)]
        scored = []
        for i, line in enumerate(lines):
            low = line.lower()
            sc = 0
            for t in zh_terms:
                if t in line:
                    sc += 3
            for k in en_keys:
                if len(k) >= 4 and k in low:
                    sc += 1
            if sc and i > 30:
                scored.append((sc, i))
        scored.sort(key=lambda x: (-x[0], x[1]))
        hits = [i for _sc, i in scored[:2]]
        snippets = []
        for i in hits:
            lo, hi = max(0, i - 2), min(len(lines), i + 3)
            snippets.append("\n".join(f"{n+1:>5}| {lines[n]}" for n in range(lo, hi)))
        if not snippets:
            continue
        out.append("### " + os.path.relpath(path, WS) + "\n" + "\n---\n".join(snippets))
    return out


def is_chinese(text):
    return len(re.findall(r"[\u4e00-\u9fff]", text or "")) >= 4


def fmt_docs(hits):
    out = []
    for s, c in hits:
        out.append(f"[{s}] {c['src']} · {c['head']}\n{c['text'][:420]}")
    return "\n\n".join(out) or "(无)"


def main():
    issue = api(f"/repos/{REPO}/issues/{ISSUE}")
    title, body = issue.get("title", ""), issue.get("body") or ""
    labels = [l["name"] for l in issue.get("labels", [])]
    author = issue.get("user", {}).get("login", "")

    if author == OWNER:
        print("skip: opened by maintainer")
        return
    if {"bot:skip", "skip"} & set(labels):
        print("skip: label")
        return
    existing = api(f"/repos/{REPO}/issues/{ISSUE}/comments?per_page=100")
    for c in existing:
        if c.get("user", {}).get("login") == OWNER:
            print("skip: maintainer already replied")
            return
        if "<!-- issue-bot -->" in (c.get("body") or ""):
            print("skip: bot already replied")
            return

    text = title + "\n" + body
    title_toks = tokenize(title)
    body_toks = tokenize(body)
    query = title_toks * 3 + body_toks  # title-weighted

    site = read_chunks(os.path.join(SITE_DOCS, "guide"), DOC_BASE)
    site += read_chunks(os.path.join(SITE_DOCS, "reference"), DOC_BASE)
    repo_docs = read_chunks(REPO_DOCS, "docs/")
    doc_hits = rank(site, query, 4)
    repo_hits = rank(repo_docs, query, 3)
    ch_hits = changelog_hits(title, body)
    code = code_context(title, body)

    is_bug = bool(re.search(r"\[bug\]|缺陷|闪退|崩溃|报错|异常|crash|error|不生效|没反应|失效", text, re.I))
    lang = "中文" if is_chinese(text) else "英文"

    system = f"""你是 ReveriePaint（Android 绘画应用：Kotlin/Compose + C++ 引擎 + Krita 内核，GPL-3.0）维护者的助手，替维护者在 issue 里回复。

规则：
- 语言：issue 是{lang}就回{lang}。
- 语气：短、直接，像维护者本人；不要寒暄、不要客套、不要分点罗列（最多一个短列表），中文最多带一个「喵」。
- 只能依据下面资料：用户文档、内部文档、CHANGELOG、代码检索。
- 功能请求：已有功能能解决就直接指路（功能名+入口+文档链接）；CHANGELOG 显示已实现/已修复就说明版本。
- {'Bug：先看「相关代码片段」里有没有直接证据。证据够就下结论：用 2~3 句说清「现象 → 机制（引用具体文件/方法/那一行）→ 会怎么改」，并直接说明修复方向（例如按绝对时间排帧），不要反问别人帮忙验证；证据不足时才问 1~2 个关键信息（版本/机型/日志/复现步骤），不要空泛地要信息。' if is_bug else '如果不是 bug：给结论或追问关键信息。'}
- 禁止使用「理论上」「可能是」「大概」来搪塞有代码证据的结论；证据够就直说。
- 不要复述 issue 内容，不要描述检索过程，不要写「我查了文档」这类话。
- 不确定就说不确定；绝不编造功能名、设置项、版本号、排期。
- 长度：中文 2~3 句、80~140 字；英文 2~3 句。不要标题、不要 emoji、不要代码块，只输出评论正文。
- 风格参考（学结构和语气，不要照抄内容）：
  「预览的步进是「渲染完当前帧再等一个帧间隔」（animationStep 末尾才 postDelayed），渲染耗时被叠进间隔里了，所以实际帧率≈1/(渲染时间+1/fps)，看着只有一半；导出走独立编码管线，不受影响。这个回头按绝对时间排帧改掉就好喵」"""

    user = f"""## Issue #{ISSUE}：{title}
作者：{author}
标签：{labels}
类型：{'bug' if is_bug else '非 bug'}

{body[:2200]}

## 用户文档检索
{fmt_docs(doc_hits)}

## 内部文档检索
{fmt_docs(repo_hits)}

## CHANGELOG
{chr(10).join(f'[{s}] {v}: {l}' for s, v, l in ch_hits) or '(无)'}

## 相关代码片段
{chr(10).join(code) or '(无)'}
"""

    if DRY == "true":
        print("=== PROMPT (dry run) ===")
        print(user)
        return
    if not KEY:
        print("skip: no OPENCODE_API_KEY")
        return

    session = "reverie-issue-%s-%s" % (ISSUE, abs(hash(REPO)) % 100000)
    req = urllib.request.Request(
        BASE + "/chat/completions", method="POST",
        data=json.dumps({
            "model": MODEL,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
            "temperature": 0,
            "max_tokens": 1500,
        }).encode(),
    )
    req.add_header("Authorization", "Bearer " + KEY)
    req.add_header("Content-Type", "application/json")
    req.add_header("User-Agent", "ReveriePaint-IssueBot/1.0")
    req.add_header("x-opencode-session", session)
    with urllib.request.urlopen(req, timeout=120) as r:
        payload = json.loads(r.read().decode())
    msg = payload["choices"][0]["message"]
    reply = (msg.get("content") or "").strip()
    if not reply and msg.get("reasoning_content"):
        reply = msg["reasoning_content"].strip()
    print("=== REPLY ===")
    print(reply)
    if DRY == "gen":
        print("(gen only, not posted)")
        return
    api(f"/repos/{REPO}/issues/{ISSUE}/comments", method="POST",
        data={"body": reply + "\n\n<!-- issue-bot -->"})
    print("posted")


if __name__ == "__main__":
    main()
