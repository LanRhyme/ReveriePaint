#!/usr/bin/env python3
"""自动修 bug 并发草稿 PR。

流程: 读取 issue -> 让模型给出取证文件列表 -> 读取文件 -> 让模型输出 unified diff ->
git apply 校验 -> 改动行数 <= 300 -> 分支/提交/推送 -> 草稿 PR。
Env: GITHUB_TOKEN, GITHUB_REPOSITORY, ISSUE_NUMBER, OPENCODE_API_KEY, DRY_RUN(true|false)
"""
import importlib.util, json, os, re, subprocess, sys, time, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("bot", os.path.join(HERE, "reply.py"))
bot = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bot)

API = bot.API
REPO = bot.REPO
TOKEN = bot.TOKEN
WS = bot.WS
KEY = bot.KEY
ISSUE = bot.ISSUE
DRY = os.environ.get("DRY_RUN", "false").strip().lower()
CFG = bot.load_config()
MAX_LINES = 300
MAX_FILE_BYTES = 60000


def run(cmd, cwd=WS, check=True):
    r = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, timeout=300)
    if check and r.returncode != 0:
        raise RuntimeError("cmd failed: %s\n%s\n%s" % (cmd, r.stdout[-2000:], r.stderr[-2000:]))
    return r


def issue():
    return bot.api(f"/repos/{REPO}/issues/{ISSUE}")


def gather_issue(i):
    title = i.get("title", "")
    body = i.get("body") or ""
    return title, body


def read_file(rel):
    rel = rel.strip().lstrip("/")
    if not re.fullmatch(r"app/src/main/[\w\-./]+", rel) or ".." in rel:
        return None
    path = os.path.join(WS, rel)
    if not os.path.isfile(path):
        return None
    data = open(path, "rb").read(MAX_FILE_BYTES).decode("utf-8", errors="ignore")
    return data


def list_files():
    r = subprocess.run(["git", "ls-files", "app/src/main"], cwd=WS, capture_output=True, text=True)
    files = r.stdout.splitlines()
    return files


def ask(cfg, system, user, max_tokens=2000, effort=None):
    return bot.call_model(cfg, system, user, max_tokens=max_tokens, effort=effort)


def plan_files(cfg, title, body, ctx, files_listing):
    system = """你是 ReveriePaint 的修复代理。只输出 JSON：
{"root_cause":"对 bug 根因的具体假设(要能落到函数/行为)","plan":"打算怎么改","files":["需要阅读的文件路径"],"est_loc":预计改动行数}
规则：
- 最多 6 个文件，路径必须是 app/src/main 下真实存在的文件；尽量只碰一个文件
- root_cause 必须具体，不能是「可能有问题」这种空话
- 如果读完资料仍无法定位，输出 {"root_cause":"无法定位","files":[],"est_loc":999}"""
    user = f"Issue: {title}\n\n{body[:1800]}\n\n## 检索到的相关代码\n{chr(10).join(ctx['code'])[:4000]}\n\n## 文件列表(节选)\n" + "\n".join(files_listing[:400])
    raw = ask(cfg, system, user, 700, effort="none")
    m = re.search(r"\{.*\}", raw, re.S)
    data = {"plan": "", "files": [], "est_loc": 999}
    if m:
        try:
            data.update(json.loads(m.group(0)))
        except json.JSONDecodeError:
            pass
    return data


def make_edits(cfg, title, body, plan, file_blobs, error_note=""):
    files_txt = "\n\n".join(f"### {p}\n```\n{t}\n```" for p, t in file_blobs.items())
    system = """你是 ReveriePaint 的修复代理。只输出 JSON：
{"summary":"先说根因，再说改了什么(一句话)","edits":[{"path":"app/src/main/...","old":"原文片段","new":"替换后的片段"}]}

硬性要求：
- old 必须是文件里真实存在、且只出现一次的原文片段；保留原缩进，长度不超过 40 行
- new 是替换后的内容；能少改就少改，禁止格式化整文件、禁止改无关代码
- 需要新 import/常量时，把改动一并放进对应文件的 edit
- 改动要能直接解决 root_cause；修不了就输出 {"summary":"skip","edits":[]}
- 只改 app/src/main 下的文件；只输出 JSON，不要 markdown 代码块，不要解释"""
    user = f"## Issue\n{title}\n\n{body[:1800]}\n\n## 计划\n{json.dumps(plan, ensure_ascii=False)}\n\n{files_txt}"
    if error_note:
        user += f"\n\n## 上一次编辑失败\n{error_note[:1500]}\n请修正 old 片段或更换方案后重新输出 JSON。"
    return ask(cfg, system, user, 8000, effort="low")


def parse_edits(text):
    m = re.search(r"\{.*\}", text, re.S)
    if not m:
        return None, "no json"
    try:
        data = json.loads(m.group(0))
    except json.JSONDecodeError as e:
        return None, "bad json: %s" % e
    edits = data.get("edits")
    if not isinstance(edits, list) or not edits:
        return None, "no edits"
    for e in edits:
        old = e.get("old") or ""
        new = e.get("new") or ""
        if not old:
            return None, "empty old"
        if old.count("\n") > 40 or new.count("\n") > 40:
            return None, "snippet too long (max 40 lines)"
    return edits, data.get("summary", "")


def apply_edits(edits):
    applied = 0
    for e in edits:
        rel = str(e.get("path", "")).strip()
        old = e.get("old") or ""
        new = e.get("new") or ""
        if not re.fullmatch(r"app/src/main/[\w\-./]+", rel) or ".." in rel:
            return False, "bad path: %s" % rel
        path = os.path.join(WS, rel)
        if not os.path.isfile(path):
            return False, "file missing: %s" % rel
        text = open(path, encoding="utf-8", errors="ignore").read()
        cnt = text.count(old)
        if cnt != 1:
            return False, "old snippet matched %d times in %s" % (cnt, rel)
        text = text.replace(old, new)
        open(path, "w", encoding="utf-8").write(text)
        applied += 1
    return True, "applied %d edits" % applied


def main():
    if not ISSUE:
        print("no issue")
        return
    i = issue()
    title, body = gather_issue(i)
    labels = [l["name"] for l in i.get("labels", [])]
    if set(CFG.get("skip_labels") or []) & set(labels):
        print("skip: label")
        return
    if i.get("user", {}).get("login") in (CFG.get("maintainers") or []):
        print("skip: maintainer issue")
        return

    # 已有分支/PR 就跳过
    branch = "ai/fix-%s" % ISSUE
    r = subprocess.run(["git", "ls-remote", "--heads", "origin", branch], cwd=WS, capture_output=True, text=True)
    if branch in r.stdout:
        print("skip: branch exists", branch)
        return

    ctx = bot.gather(title, body)
    files_listing = list_files()
    plan = plan_files(CFG, title, body, ctx, files_listing)
    print("PLAN", json.dumps(plan, ensure_ascii=False)[:500])

    blobs = {}
    for rel in (plan.get("files") or [])[:6]:
        text = read_file(str(rel))
        if text is not None and len(text) < MAX_FILE_BYTES:
            blobs[rel] = text
    if not blobs:
        print("skip: no readable files")
        return

    error = ""
    applied = False
    for attempt in range(2):
        run(["git", "checkout", "--", "."], check=False)
        raw = make_edits(CFG, title, body, plan, blobs, error)
        edits, summary = parse_edits(raw)
        if edits is None:
            error = summary
            print("parse failed:", summary)
            continue
        ok, msg = apply_edits(edits)
        print("apply:", ok, msg)
        if ok:
            applied = True
            break
        error = msg
    if not applied:
        print("skip: edits could not be applied")
        return

    num = run(["git", "diff", "--numstat"]).stdout.strip().splitlines()
    changed = sum(int(a) + int(b) for a, b, _p in (line.split("\t") for line in num) if a.isdigit() and b.isdigit())
    print("changed_lines=", changed)
    if DRY == "true":
        print("=== SUMMARY ===", summary)
        print(run(["git", "diff"]).stdout[:4000])
        return
    # 超过预算也照常提交，只是保持草稿等维护者审查
    is_draft = changed > MAX_LINES

    run(["git", "config", "user.name", "reverie-bot"])
    run(["git", "config", "user.email", "reverie-bot@users.noreply.github.com"])
    run(["git", "checkout", "-b", branch])
    run(["git", "add", "-A"])
    run(["git", "commit", "-m", "fix: auto patch for #%s" % ISSUE])
    run(["git", "-c", "http.extraheader=Authorization: Bearer %s" % TOKEN,
         "push", "origin", "HEAD:refs/heads/%s" % branch])
    body = "自动生成的修复，关联 #%s。\n\n计划：%s\n改动行数：%s\n\n**需人工审核，CI 必须通过。**" % (
        ISSUE, plan.get("plan", ""), changed)
    if is_draft:
        body += "\n\n改动超过 300 行预算，保持草稿，等维护者确认后再转正式审查。"
    pr = bot.api(f"/repos/{REPO}/pulls", method="POST", data={
        "title": "fix: %s (AI)" % title[:80],
        "head": branch, "base": "main", "draft": is_draft,
        "body": body,
    })
    print("PR", pr.get("html_url"))
    bot.post_comment("已根据 triage 自动提交草稿 PR：%s（AI 生成，需人工审核）" % pr.get("html_url"))


if __name__ == "__main__":
    main()
