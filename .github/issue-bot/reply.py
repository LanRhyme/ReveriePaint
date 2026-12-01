#!/usr/bin/env python3
"""ReveriePaint issue bot.

nob-style: repository-grounded retrieval -> triage JSON -> confidence gate ->
policy/style-driven reply. Modes: shadow / guarded / full.

Env: GITHUB_TOKEN, GITHUB_REPOSITORY, ISSUE_NUMBER, EVENT_NAME, COMMENT_BODY,
     COMMENT_USER, DRY_RUN(true|gen|false), OPENCODE_API_KEY, OPENCODE_MODEL
"""
import base64, json, os, re, subprocess, urllib.request

try:
    import yaml
except ImportError:
    yaml = None
try:
    import jieba
except ImportError:
    jieba = None

API = "https://api.github.com"
REPO = os.environ.get("GITHUB_REPOSITORY", "LanRhyme/ReveriePaint")
OWNER = REPO.split("/")[0]
TOKEN = os.environ.get("GITHUB_TOKEN", "")
WS = os.environ.get("GITHUB_WORKSPACE", ".")
HERE = os.path.join(WS, ".github", "issue-bot")
SITE_DOCS = os.environ.get("SITE_DOCS", "/tmp/docs-site/docs")
REPO_DOCS = os.environ.get("REPO_DOCS", os.path.join(WS, "docs"))
DRY = os.environ.get("DRY_RUN", "false").strip().lower()
KEY = os.environ.get("OPENCODE_API_KEY", "")
ISSUE = int(os.environ.get("ISSUE_NUMBER", "0"))
EVENT = os.environ.get("EVENT_NAME", "issues")
COMMENT_BODY = os.environ.get("COMMENT_BODY", "")
COMMENT_USER = os.environ.get("COMMENT_USER", "")
DOC_BASE = "https://reveriepaint.lanrhyme.top/docs/guide/"

STOP = set("the and for with that this from have will your you are not but can could should would please thanks thank issue bug feature app device android version using also just very much more most some any all what when where which how why is are was were be been being do does did done get got use used has have had it its of to in on at by as".split())
STOP_ZH = set("的 了 是 在 我 有 和 就 不 人 都 一 一个 上 也 很 到 说 要 去 你 会 着 没有 看 好 自己 这 那 里 吗 呢 吧 啊 呀 么 什么 怎么 为什么 可以 不能 这个 那个 现在 还是 已经 但是 所以 如果 因为 然后 而且 或者 以及 一个 一些 希望 建议 增加 支持 功能 问题 出现 时候 使用 需要 感觉 应该 觉得 有点 比较 真的 就是 不是 这样 那样 一直 每次 需要 可是 我们 你们 他们 它".split())
GENERIC = set("""设置 使用 支持 功能 问题 希望 建议 增加 可以 需要 感觉 现在 已经 但是 所以 时候 出现 一直 有点 比较 真的
就是 不是 这样 那样 每次 可是 我们 你们 他们 一个 一些 应用 版本 设备 系统 手机 平板 软件 内容 里面 这里 那里
之后 之前 然后 而且 或者 以及 还有 没有 不能 不会 还是 只是 如果 因为 应该 觉得 这种 那种 什么 怎么 为什么 哪个
视频 图片 文件 时间 地方 东西 操作 点击 选择 打开 关闭 显示 看到 知道 可能 其实 一点 一下""".split())
DOMAIN = """帧率 帧 动画 播放 预览 视频 导出 导入 笔刷 画笔 压感 手写笔 笔尖 光标 选区 变换 套索 魔棒 液化
对称 辅助线 分格 图层 蒙版 滤镜 剪贴 涂层 调色板 取色 吸色 色彩 渐变 文字 快捷键 手势 撤销 重做 历史
保存 工程 备份 协同 茶绘 联机 音频 时间轴 关键帧 洋葱皮 透视 描边 填充 油漆桶 形状 网格 参考 设置 性能
卡顿 闪退 崩溃 内存 发热 耗电 触控 缩放 旋转 翻转 画布 界面 面板 按钮 菜单 工具 快捷操作 启动器 回放""".split()
ZH2EN = {
 "帧率": ["fps", "framerate"], "动画": ["anim", "animation"], "播放": ["playback", "play", "anim"],
 "预览": ["preview"], "导出": ["export"], "导入": ["import"], "图层": ["layer"], "笔刷": ["brush"],
 "画笔": ["brush"], "选区": ["selection"], "变换": ["transform", "selection"], "手势": ["gesture"],
 "快捷键": ["shortcut", "key"], "撤销": ["undo", "history"], "重做": ["redo"], "蒙版": ["mask"],
 "剪贴": ["clipping", "mask"], "滤镜": ["filter"], "液化": ["liquify"], "对称": ["symmetry"],
 "压感": ["pressure", "stylus"], "手写笔": ["stylus"], "吸色": ["picker", "color"], "取色": ["picker", "color"],
 "颜色": ["color"], "色彩": ["color"], "画布": ["canvas"], "触控": ["touch"], "缩放": ["zoom", "scale"],
 "旋转": ["rotate"], "翻转": ["flip"], "时间轴": ["timeline", "anim"], "关键帧": ["keyframe", "anim"],
 "性能": ["perf", "performance"], "卡顿": ["jank", "perf"], "闪退": ["crash", "exception"], "崩溃": ["crash"],
 "内存": ["memory", "oom"], "保存": ["save"], "工程": ["project", "document"], "备份": ["backup"],
 "同步": ["sync"], "联机": ["collab"], "音频": ["audio"], "设置": ["settings"],
}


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
    else:
        for w in re.findall(r"[A-Za-z][A-Za-z0-9_\-]{2,}", text):
            w = w.lower()
            if w not in STOP:
                out.append(w)
        cjk = re.sub(r"[^\u4e00-\u9fff]", "", text)
        out += [cjk[i:i + 2] for i in range(len(cjk) - 1)]
    return out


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


def api(path, method="GET", data=None):
    req = urllib.request.Request(API + path, method=method)
    req.add_header("Authorization", "Bearer " + TOKEN)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "reverie-issue-bot")
    body = None
    if data is not None:
        body = json.dumps(data).encode()
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, body, timeout=60) as r:
        return json.loads(r.read().decode() or "{}")


def load_config():
    cfg = {"mode": "guarded", "confidence_threshold": 0.75, "maintainers": [OWNER],
           "skip_labels": ["bot:skip"], "review_label": "ai:needs-review",
           "model": "deepseek-v4.1-flash", "base_url": "https://opencode.ai/inference/go/v1"}
    path = os.path.join(HERE, "config.yml")
    if yaml and os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            cfg.update(yaml.safe_load(f) or {})
    cfg["model"] = os.environ.get("OPENCODE_MODEL") or cfg["model"]
    cfg["base_url"] = (os.environ.get("OPENCODE_BASE_URL") or cfg["base_url"]).rstrip("/")
    return cfg


def read_text(name):
    path = os.path.join(HERE, name)
    try:
        return open(path, encoding="utf-8").read()
    except OSError:
        return ""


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
            url = url_prefix + rel[:-3].replace(os.sep, "/")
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
            scored.append((s * GENERIC_PAGES.get(page, 1.0), c))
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
    tt = salient(title)
    bt = salient(body)[:10]
    for line in open(path, encoding="utf-8", errors="ignore"):
        line = line.strip()
        m = re.match(r"^##+\s+([vV]?\d[\w.\-]*)", line)
        if m:
            version = m.group(1)
            continue
        if not (line.startswith("- **") or line.startswith("- ")):
            continue
        toks = set(tokenize(line))
        s = sum(3 for t in tt if t in toks) + sum(1 for t in bt if t in toks)
        if s >= 3:
            hits.append((s, version, line[:220]))
    hits.sort(key=lambda x: -x[0])
    return hits[:limit]


def code_context(title, limit_files=8):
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
    out = []
    for path in [p for _s, p in files[:limit_files]]:
        try:
            lines = open(path, encoding="utf-8", errors="ignore").read().splitlines()
        except OSError:
            continue
        zh_terms = [t for t in terms if re.search(r"[\u4e00-\u9fff]", t)]
        scored = []
        for i, line in enumerate(lines):
            low = line.lower()
            sc = sum(3 for t in zh_terms if t in line) + sum(1 for k in en_keys if len(k) >= 4 and k in low)
            if sc and i > 30:
                scored.append((sc, i))
        scored.sort(key=lambda x: (-x[0], x[1]))
        snippets = []
        for _sc, i in scored[:2]:
            lo, hi = max(0, i - 2), min(len(lines), i + 3)
            snippets.append("\n".join(f"{n+1:>5}| {lines[n]}" for n in range(lo, hi)))
        if snippets:
            out.append("### " + os.path.relpath(path, WS) + "\n" + "\n---\n".join(snippets))
    return out


def fmt_docs(hits):
    return "\n\n".join(f"[{s}] {c['src']} · {c['head']}\n{c['text'][:420]}" for s, c in hits) or "(无)"


def call_model(cfg, system, user, max_tokens=900, effort=None):
    payload = {
        "model": cfg["model"],
        "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
        "temperature": 0,
        "max_tokens": max_tokens,
    }
    if effort:
        payload["reasoning_effort"] = effort
    req = urllib.request.Request(
        cfg["base_url"] + "/chat/completions", method="POST",
        data=json.dumps(payload).encode(),
    )
    req.add_header("Authorization", "Bearer " + KEY)
    req.add_header("Content-Type", "application/json")
    req.add_header("User-Agent", "ReveriePaint-IssueBot/1.0")
    req.add_header("x-opencode-session", "reverie-issue-%s" % ISSUE)
    with urllib.request.urlopen(req, timeout=120) as r:
        payload = json.loads(r.read().decode())
    choice = payload["choices"][0]
    msg = choice.get("message", {})
    finish = choice.get("finish_reason")
    content = (msg.get("content") or "").strip()
    if not content and finish == "length" and max_tokens < 12000:
        print("retry: finish_reason=length, raising max_tokens")
        return call_model(cfg, system, user, max_tokens=12000)
    print("model finish=%s len=%s" % (finish, len(content)))
    return content


def add_label(name):
    try:
        api(f"/repos/{REPO}/labels", method="POST", data={"name": name, "color": "ededed",
            "description": "issue bot"})
    except Exception:
        pass
    try:
        api(f"/repos/{REPO}/issues/{ISSUE}/labels", method="POST", data={"labels": [name]})
    except Exception:
        pass


def post_comment(body):
    api(f"/repos/{REPO}/issues/{ISSUE}/comments", method="POST",
        data={"body": body + "\n\n<!-- issue-bot -->"})
    print("posted")


def has_bot_comment(comments):
    return any("<!-- issue-bot -->" in (c.get("body") or "") for c in comments)


def maintainer_replied(comments, cfg):
    names = set(cfg.get("maintainers") or [])
    return any(c.get("user", {}).get("login") in names for c in comments)


def gather(title, body):
    title_toks = tokenize(title)
    body_toks = tokenize(body)
    query = title_toks * 3 + body_toks
    site = read_chunks(os.path.join(SITE_DOCS, "guide"), DOC_BASE)
    site += read_chunks(os.path.join(SITE_DOCS, "reference"), DOC_BASE)
    repo_docs = read_chunks(REPO_DOCS, "docs/")
    return {
        "docs": rank(site, query, 4),
        "repo_docs": rank(repo_docs, query, 3),
        "changelog": changelog_hits(title, body),
        "code": code_context(title),
    }


def evidence_block(ctx):
    ch = "\n".join(f"[{s}] {v}: {l}" for s, v, l in ctx["changelog"]) or "(无)"
    return f"""## 用户文档
{fmt_docs(ctx['docs'])}

## 内部文档
{fmt_docs(ctx['repo_docs'])}

## CHANGELOG
{ch}

## 相关代码片段
{chr(10).join(ctx['code']) or '(无)'}
"""


def triage(cfg, title, body, ctx):
    system = """你是 ReveriePaint 的 issue 分诊器。只输出 JSON，不要解释。
JSON 结构：
{"kind":"bug|feature|question","can_answer":true/false,"confidence":0.0-1.0,
 "has_code_evidence":true/false,"evidence":["支撑结论的原文片段(最多3条,来自给定资料)"],
 "est_loc":预计修复改动行数(整数,不能修就填999),"missing_info":["..."],
 "diagnosis":"一句话原因或结论"}

置信度标准（必须严格套用）：
- 0.90~1.00：能指出具体代码文件+方法/行，或 CHANGELOG 明确写了「已修复」
- 0.75~0.89：文档/CHANGELOG 有直接对应的功能说明或入口
- 0.55~0.74：只有间接相关依据，需要推断
- <0.55：凭经验猜测
can_answer 只有 confidence>=0.6 且 evidence 非空时才为 true。
has_code_evidence 只有资料里出现具体文件/方法名时才为 true。
bug 类若不能指出具体代码位置，has_code_evidence=false，est_loc=999。
missing_info 最多 2 条真正关键的信息（版本/机型/日志/复现步骤/期望行为）。"""
    user = f"标题：{title}\n\n正文：{body[:2000]}\n\n{evidence_block(ctx)}"
    raw = call_model(cfg, system, user, max_tokens=800, effort="none")
    m = re.search(r"\{.*\}", raw, re.S)
    if not m:
        raw = call_model(cfg, system, "只输出 JSON，不要任何解释。\n\n" + user, max_tokens=1200, effort="none")
        m = re.search(r"\{.*\}", raw, re.S)
    data = {}
    if m:
        try:
            data = json.loads(m.group(0))
        except json.JSONDecodeError:
            data = {}
    data.setdefault("kind", "question")
    data.setdefault("can_answer", False)
    data.setdefault("confidence", 0.0)
    data.setdefault("has_code_evidence", False)
    data.setdefault("missing_info", [])
    data.setdefault("diagnosis", "")
    data.setdefault("est_loc", 999)
    return data


def allowed_sources(ctx):
    urls = {c["src"] for _s, c in ctx["docs"]} | {c["src"] for _s, c in ctx["repo_docs"]}
    files = set()
    for block in ctx["code"]:
        first = block.splitlines()[0].replace("### ", "").strip()
        files.add(os.path.basename(first))
    for s, _v, line in ctx["changelog"]:
        files.update(re.findall(r"[\w\-]+\.(?:kt|java|cpp|h|md)", line))
    return urls, files


def verify_reply(cfg, reply, ctx, lang):
    """轻量校验：长度、引用越界；不合格就让模型重写一次。"""
    text = reply.strip()
    urls, files = allowed_sources(ctx)
    problems = []
    cjk = len(re.findall(r"[\u4e00-\u9fff]", text))
    if lang == "中文" and cjk > 220:
        problems.append("太长：压缩到 2~3 句、120 字以内")
    for m in re.findall(r"https?://[^\s)）]+", text):
        if "reveriepaint.lanrhyme.top/docs" in m and m.rstrip(".,，。)") not in urls:
            problems.append("引用了未命中的文档链接：%s（删掉或换成命中的）" % m)
    for name in re.findall(r"[A-Za-z0-9_\-]+\.(?:kt|java|cpp|h)", text):
        if name not in files:
            problems.append("提到了资料里没有的文件：%s（删掉或换成资料里的）" % name)
    for bad in ("理论上", "大概", "可能吧"):
        if bad in text:
            problems.append("不要用「%s」这种模糊措辞" % bad)
    if not problems:
        return text
    fix_prompt = "上一版回复有问题：" + "；".join(problems[:3]) + "。请重写，保持事实与结构不变，只修正这些问题。只输出评论正文。"
    return call_model(cfg, "你是严格的编辑，只输出修正后的评论正文。", "上一版：\n" + text + "\n\n" + fix_prompt, max_tokens=1200, effort="none")


def compose(cfg, title, body, ctx, tri):
    policy = read_text("policy.md")
    style = read_text("response-style.md")
    lang = "中文" if len(re.findall(r"[\u4e00-\u9fff]", title + body)) >= 4 else "英文"
    system = policy + "\n\n" + style + f"""

补充硬性规则：
- issue 是{lang}，就用{lang}回复。
- 只写资料里有的东西：提到的功能名、设置项、文件、版本必须能在「用户文档/内部文档/CHANGELOG/代码片段」里找到原文依据；找不到就不要提。
- 提到用户文档时附带链接：https://reveriepaint.lanrhyme.top/docs/guide/<页面>（只能用命中的页面）。
- bug 且有代码证据时，必须说清「哪里导致 → 怎么改」；不要用「理论上/可能/大概」下结论。
- 功能请求已实现就直说入口，没实现就说「记下了」，都不承诺排期。
- 不要复述 issue 内容，不要写「我查了文档」这类过程描述，不要客套结尾。
- 只输出评论正文。"""
    user = f"""标题：{title}
正文：{body[:2000]}

分诊结论：{json.dumps(tri, ensure_ascii=False)}

{evidence_block(ctx)}"""
    reply = call_model(cfg, system, user, max_tokens=1400, effort="none")
    return verify_reply(cfg, reply, ctx, lang)


def handle_issue(opened):
    cfg = load_config()
    issue = api(f"/repos/{REPO}/issues/{ISSUE}")
    title, body = issue.get("title", ""), issue.get("body") or ""
    labels = [l["name"] for l in issue.get("labels", [])]
    author = issue.get("user", {}).get("login", "")
    comments = api(f"/repos/{REPO}/issues/{ISSUE}/comments?per_page=100")

    if author in (cfg.get("maintainers") or []):
        print("skip: opened by maintainer")
        return
    if set(cfg.get("skip_labels") or []) & set(labels):
        print("skip: label")
        return
    ctx = gather(title, body)
    tri = triage(cfg, title, body, ctx)
    print("TRIAGE", json.dumps(tri, ensure_ascii=False))

    if DRY == "true":
        print("dry-run prompt only; triage above")
        return

    if opened and (has_bot_comment(comments) or maintainer_replied(comments, cfg)):
        print("skip: already answered")
        return

    mode = cfg.get("mode", "guarded")
    confident = tri.get("can_answer") and float(tri.get("confidence") or 0) >= float(
        cfg.get("confidence_threshold", 0.75))
    if tri.get("kind") == "bug" and not tri.get("has_code_evidence"):
        confident = False

    # 自动 PR 判定: bug + 高置信 + 改动可控
    want_fix = (DRY == "false" and tri.get("kind") == "bug" and float(tri.get("confidence") or 0) >= 0.9
                and int(tri.get("est_loc") or 999) <= 300 and tri.get("has_code_evidence"))
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as f:
            f.write("fix=%s\n" % ("true" if want_fix else "false"))
    print("fix_trigger=%s est_loc=%s" % (want_fix, tri.get("est_loc")))

    if mode == "shadow" or not confident:
        if DRY == "false":
            add_label(cfg.get("review_label", "ai:needs-review"))
        print("mode=%s confident=%s -> escalate (no public reply)" % (mode, confident))
        if DRY == "gen" and not confident:
            print("(would escalate; no draft generated)")
        return

    reply = compose(cfg, title, body, ctx, tri)
    print("=== REPLY ===")
    print(reply)
    if DRY in ("gen", "true"):
        print("(not posted)")
        return
    post_comment(reply)


def handle_command(cmd):
    cfg = load_config()
    issue = api(f"/repos/{REPO}/issues/{ISSUE}")
    title, body = issue.get("title", ""), issue.get("body") or ""
    user = COMMENT_USER
    allowed = user in (cfg.get("maintainers") or [])
    if not allowed:
        try:
            perm = api(f"/repos/{REPO}/collaborators/{user}/permission").get("permission")
        except Exception:
            perm = None
        allowed = perm in ("admin", "write", "maintain")
    if not allowed:
        print("skip: command by non-maintainer", user)
        return

    if cmd == "ignore":
        add_label("bot:skip")
        print("ignored issue")
        return

    ctx = gather(title, body)
    tri = triage(cfg, title, body, ctx)
    reply = compose(cfg, title, body, ctx, tri)
    print("=== REPLY ===")
    print(reply)
    if DRY != "false":
        print("(not posted)")
        return
    post_comment(("%s\n\n---\n<sub>AI 草稿，维护者确认后使用</sub>" % reply) if cmd == "draft" else reply)


def main():
    if not ISSUE:
        print("skip: no issue number")
        return
    opened = EVENT == "issues"
    if EVENT == "issue_comment":
        body = COMMENT_BODY.strip()
        for cmd in ("ai-post", "ai-draft", "ai-ignore"):
            if body.startswith("/" + cmd):
                handle_command(cmd.replace("ai-", ""))
                return
        print("skip: not a bot command")
        return
    handle_issue(opened)


if __name__ == "__main__":
    main()
