// SPDX-License-Identifier: GPL-3.0-or-later

export function renderAdminHtml({ publicBaseUrl, githubRepo, canPurgeCache, canDeployPages, hasTokenConfigured }) {
  const bootstrap = JSON.stringify({
    publicBaseUrl: publicBaseUrl || '',
    githubRepo: githubRepo || 'LanRhyme/ReveriePaint',
    canPurgeCache: Boolean(canPurgeCache),
    canDeployPages: Boolean(canDeployPages),
    hasTokenConfigured: Boolean(hasTokenConfigured),
  }).replace(/</g, '\\u003c');

  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>ReveriePaint · Studio News</title>
  <style>
    :root {
      --bg: #ffffff;
      --rail: #f6f7f9;
      --field: #f3f5f8;
      --field-hover: #ebedf2;
      --active-row: #e8eef7;
      --border: rgba(20, 29, 44, 0.085);
      --border-strong: rgba(20, 29, 44, 0.16);
      --text: #161d29;
      --text-2: #4a5568;
      --sub: #6c7789;
      --accent: #3c5c8a;
      --accent-hover: #304c75;
      --accent-fg: #ffffff;
      --accent-soft: rgba(60, 92, 138, 0.11);
      --ok: #2e7d5b;
      --ok-soft: rgba(46, 125, 91, 0.11);
      --warn: #b56032;
      --warn-soft: rgba(181, 96, 50, 0.12);
      --danger: #b44343;
      --danger-soft: rgba(180, 67, 67, 0.10);
      --focus-ring: 0 0 0 3px rgba(60, 92, 138, 0.22);
      --shadow-pop: 0 12px 32px -8px rgba(15, 23, 42, 0.16);
      --sans: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Hiragino Sans GB", "Noto Sans SC", sans-serif;
      --mono: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    }
    @media (prefers-color-scheme: dark) {
      :root {
        --bg: #13161b;
        --rail: #181c22;
        --field: #1e232b;
        --field-hover: #252b35;
        --active-row: rgba(136, 166, 214, 0.14);
        --border: rgba(235, 241, 250, 0.085);
        --border-strong: rgba(235, 241, 250, 0.16);
        --text: #edf1f7;
        --text-2: #bac4d4;
        --sub: #8893a6;
        --accent: #88a6d6;
        --accent-hover: #9db7e0;
        --accent-fg: #0e141e;
        --accent-soft: rgba(136, 166, 214, 0.15);
        --ok: #68b590;
        --ok-soft: rgba(104, 181, 144, 0.15);
        --warn: #e0966c;
        --warn-soft: rgba(224, 150, 108, 0.15);
        --danger: #e07b7b;
        --danger-soft: rgba(224, 123, 123, 0.14);
        --focus-ring: 0 0 0 3px rgba(136, 166, 214, 0.25);
        --shadow-pop: 0 16px 40px -8px rgba(0, 0, 0, 0.55);
      }
    }

    * { box-sizing: border-box; }
    ::selection { background: var(--accent-soft); color: var(--text); }
    html, body { height: 100%; margin: 0; }
    body {
      font-family: var(--sans);
      background: var(--bg);
      color: var(--text);
      line-height: 1.5;
      font-size: 13.5px;
      font-variant-numeric: tabular-nums;
      -webkit-font-smoothing: antialiased;
    }
    ::-webkit-scrollbar { width: 7px; height: 7px; }
    ::-webkit-scrollbar-thumb { background: var(--border-strong); border-radius: 999px; }
    ::-webkit-scrollbar-track { background: transparent; }

    button, input, select, textarea { font: inherit; color: inherit; }
    a { color: var(--accent); text-decoration: none; text-underline-offset: 3px; }
    a:hover { text-decoration: underline; }
    .hidden { display: none !important; }
    .mono { font-family: var(--mono); font-size: 12px; }
    .muted { color: var(--sub); font-size: 12px; }

    /* Login Gate */
    .login-screen {
      min-height: 100vh;
      display: grid;
      place-items: center;
      background:
        radial-gradient(60% 50% at 50% 0%, var(--accent-soft), transparent 70%),
        var(--rail);
      padding: 24px;
    }
    .login-box {
      width: 100%;
      max-width: 380px;
      background: var(--bg);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 28px;
      box-shadow: var(--shadow-pop);
    }
    .brand-row {
      display: flex;
      align-items: center;
      gap: 11px;
      margin-bottom: 20px;
    }
    .brand-mark {
      width: 32px;
      height: 32px;
      border-radius: 9px;
      background: var(--accent);
      color: var(--accent-fg);
      display: inline-flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }
    .brand-row h1 {
      margin: 0;
      font-size: 16px;
      font-weight: 700;
      letter-spacing: -0.015em;
    }

    /* App Shell */
    .app-shell {
      display: grid;
      grid-template-rows: 54px 1fr;
      height: 100vh;
      overflow: hidden;
    }
    .header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      padding: 0 18px;
      border-bottom: 1px solid var(--border);
      background: var(--bg);
      z-index: 10;
    }
    .header-left {
      display: flex;
      align-items: center;
      gap: 12px;
      min-width: 0;
    }
    .header-title {
      font-size: 14.5px;
      font-weight: 700;
      letter-spacing: -0.015em;
      white-space: nowrap;
    }
    .header-sep {
      width: 1px;
      height: 16px;
      background: var(--border-strong);
    }
    .feed-chip {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 4px 10px;
      border-radius: 999px;
      background: var(--field);
      border: 1px solid var(--border);
      color: var(--text-2);
      font-size: 12px;
      max-width: 300px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .feed-chip:hover { background: var(--field-hover); text-decoration: none; }
    .status-dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: var(--ok);
      flex-shrink: 0;
    }
    .status-dot.dirty { background: var(--warn); }
    .status-dot.draft { background: var(--sub); }
    .status-dot.sched { background: var(--accent); }

    .header-actions {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-shrink: 0;
    }

    /* Buttons */
    .btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 6px;
      height: 32px;
      padding: 0 12px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--bg);
      color: var(--text);
      font-size: 12.5px;
      font-weight: 600;
      cursor: pointer;
      white-space: nowrap;
      transition: background 0.12s ease, border-color 0.12s ease, transform 0.08s ease;
    }
    .btn:hover { background: var(--field); border-color: var(--border-strong); }
    .btn:active { transform: translateY(0.5px); }
    .btn:focus-visible { outline: none; box-shadow: var(--focus-ring); }
    .btn.primary {
      background: var(--accent);
      border-color: var(--accent);
      color: var(--accent-fg);
    }
    .btn.primary:hover { background: var(--accent-hover); border-color: var(--accent-hover); }
    .btn.ghost {
      border-color: transparent;
      background: transparent;
      color: var(--text-2);
    }
    .btn.ghost:hover { background: var(--field); color: var(--text); }
    .btn.danger {
      color: var(--danger);
      background: var(--danger-soft);
      border-color: transparent;
    }
    .btn.danger:hover { border-color: rgba(180, 67, 67, 0.28); }
    .btn.sm { height: 28px; padding: 0 9px; font-size: 12px; border-radius: 7px; }
    .btn:disabled { opacity: 0.45; cursor: not-allowed; }

    /* 3-Pane Workspace */
    .workspace {
      display: grid;
      grid-template-columns: 296px minmax(0, 1fr) 316px;
      min-height: 0;
      overflow: hidden;
    }

    /* Left Rail */
    .left-rail {
      display: grid;
      grid-template-rows: auto 1fr auto;
      background: var(--rail);
      border-right: 1px solid var(--border);
      min-height: 0;
    }
    .rail-head {
      padding: 12px 12px 10px;
      border-bottom: 1px solid var(--border);
      display: flex;
      flex-direction: column;
      gap: 8px;
    }
    .rail-head-top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }
    .rail-head-top h2 {
      margin: 0;
      font-size: 12px;
      font-weight: 700;
      color: var(--sub);
      letter-spacing: 0.02em;
    }
    .search-input {
      width: 100%;
      height: 31px;
      padding: 0 10px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--bg);
      font-size: 12.5px;
      outline: none;
    }
    .search-input:focus { border-color: var(--accent); box-shadow: var(--focus-ring); }

    .rail-list {
      overflow-y: auto;
      padding: 8px;
      display: flex;
      flex-direction: column;
      gap: 2px;
    }
    .nav-item {
      padding: 10px 11px;
      border-radius: 9px;
      cursor: pointer;
      border: 1px solid transparent;
      transition: background 0.12s ease, border-color 0.12s ease;
    }
    .nav-item:hover { background: var(--field-hover); }
    .nav-item.active {
      background: var(--active-row);
      border-color: rgba(60, 92, 138, 0.22);
    }
    .nav-item-top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      margin-bottom: 4px;
    }
    .nav-item-status {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      font-size: 11.5px;
      color: var(--sub);
      font-weight: 600;
    }
    .nav-item-title {
      font-size: 13px;
      font-weight: 600;
      color: var(--text);
      line-height: 1.35;
      display: -webkit-box;
      -webkit-line-clamp: 1;
      -webkit-box-orient: vertical;
      overflow: hidden;
    }
    .nav-item-sub {
      margin-top: 2px;
      font-size: 11.5px;
      color: var(--sub);
      display: -webkit-box;
      -webkit-line-clamp: 1;
      -webkit-box-orient: vertical;
      overflow: hidden;
    }

    .rail-foot {
      padding: 11px 13px;
      border-top: 1px solid var(--border);
      display: flex;
      flex-direction: column;
      gap: 9px;
      background: var(--rail);
    }
    .foot-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }

    /* Center Canvas */
    .canvas {
      overflow-y: auto;
      background: var(--bg);
      padding: 22px 28px 48px;
    }
    .canvas-inner {
      max-width: 720px;
      margin: 0 auto;
    }
    .empty-canvas {
      min-height: 60vh;
      display: grid;
      place-items: center;
      text-align: center;
      color: var(--sub);
    }

    /* Tablet Card Live Preview */
    .preview-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      padding: 13px 16px;
      border-radius: 14px;
      background: var(--rail);
      border: 1px solid var(--border);
      margin-bottom: 20px;
    }
    .preview-main { min-width: 0; flex: 1; }
    .preview-top {
      display: flex;
      align-items: center;
      gap: 7px;
      margin-bottom: 5px;
    }
    .badge {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      padding: 2px 8px;
      border-radius: 999px;
      font-size: 11px;
      font-weight: 700;
      background: var(--accent-soft);
      color: var(--accent);
    }
    .badge.warn { background: var(--warn-soft); color: var(--warn); }
    .badge.ok { background: var(--ok-soft); color: var(--ok); }
    .preview-headline {
      font-size: 13.5px;
      font-weight: 700;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .preview-desc {
      font-size: 12px;
      color: var(--sub);
      display: -webkit-box;
      -webkit-line-clamp: 2;
      -webkit-box-orient: vertical;
      overflow: hidden;
    }
    .preview-thumb {
      width: 68px;
      height: 44px;
      border-radius: 8px;
      object-fit: cover;
      border: 1px solid var(--border);
      flex-shrink: 0;
    }

    /* Editorial Controls */
    .toolbar-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 10px;
      margin-bottom: 16px;
    }
    .seg {
      display: inline-flex;
      padding: 2px;
      border-radius: 8px;
      background: var(--field);
      border: 1px solid var(--border);
      gap: 2px;
    }
    .seg button {
      border: 0;
      background: transparent;
      padding: 4px 10px;
      border-radius: 6px;
      font-size: 12px;
      font-weight: 600;
      color: var(--sub);
      cursor: pointer;
    }
    .seg button.active {
      background: var(--bg);
      color: var(--text);
      box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
    }

    .title-input {
      width: 100%;
      border: 0;
      outline: none;
      background: transparent;
      font-size: 23px;
      font-weight: 750;
      letter-spacing: -0.02em;
      padding: 4px 0 8px;
      border-bottom: 1px solid var(--border);
      margin-bottom: 14px;
    }
    .title-input:focus { border-bottom-color: var(--accent); }

    .inline-tag-row {
      display: grid;
      grid-template-columns: 180px 1fr;
      gap: 12px;
      margin-bottom: 14px;
    }
    .field {
      display: flex;
      flex-direction: column;
      gap: 5px;
      margin-bottom: 12px;
    }
    .field:last-child { margin-bottom: 0; }
    label {
      font-size: 11.5px;
      font-weight: 600;
      color: var(--sub);
    }
    .input, select, textarea {
      width: 100%;
      padding: 7px 10px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--field);
      font-size: 13px;
      outline: none;
      transition: border-color 0.12s ease, background 0.12s ease;
    }
    .input:hover, select:hover, textarea:hover { background: var(--field-hover); }
    .input:focus, select:focus, textarea:focus {
      background: var(--bg);
      border-color: var(--accent);
      box-shadow: var(--focus-ring);
    }
    textarea.summary-box { min-height: 64px; resize: vertical; }
    textarea.body-box {
      min-height: 300px;
      resize: vertical;
      line-height: 1.65;
      padding: 12px 14px;
    }
    .md-preview {
      min-height: 300px;
      padding: 14px 16px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--rail);
      line-height: 1.65;
    }
    .md-preview h1, .md-preview h2, .md-preview h3 { margin: 10px 0 6px; font-size: 15px; }
    .md-preview ul { margin: 6px 0; padding-left: 20px; }
    .md-preview code {
      font-family: var(--mono);
      font-size: 12px;
      padding: 2px 5px;
      border-radius: 4px;
      background: var(--field-hover);
    }

    /* Right Inspector */
    .inspector {
      overflow-y: auto;
      border-left: 1px solid var(--border);
      background: var(--rail);
      min-height: 0;
    }
    .insp-sec {
      padding: 14px 16px;
      border-bottom: 1px solid var(--border);
    }
    .insp-sec:last-child { border-bottom: 0; }
    .insp-title {
      font-size: 11.5px;
      font-weight: 700;
      color: var(--sub);
      margin-bottom: 10px;
      display: flex;
      align-items: center;
      justify-content: space-between;
    }
    .insp-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      margin-bottom: 10px;
    }
    .insp-row:last-child { margin-bottom: 0; }

    /* Switch */
    .switch {
      display: inline-flex;
      align-items: center;
      gap: 8px;
      cursor: pointer;
      user-select: none;
      font-size: 12.5px;
      font-weight: 600;
    }
    .switch input { position: absolute; opacity: 0; width: 0; height: 0; }
    .switch-track {
      width: 34px;
      height: 19px;
      border-radius: 999px;
      background: var(--border-strong);
      position: relative;
      transition: background 0.16s ease;
      flex-shrink: 0;
    }
    .switch-track::after {
      content: "";
      position: absolute;
      top: 2.5px;
      left: 2.5px;
      width: 14px;
      height: 14px;
      border-radius: 50%;
      background: #fff;
      box-shadow: 0 1px 2px rgba(0, 0, 0, 0.25);
      transition: transform 0.16s ease;
    }
    .switch input:checked + .switch-track { background: var(--accent); }
    .switch input:checked + .switch-track::after { transform: translateX(15px); }
    .switch input:focus-visible + .switch-track { box-shadow: var(--focus-ring); }

    .cover-thumb {
      width: 100%;
      height: 112px;
      object-fit: cover;
      border-radius: 8px;
      border: 1px solid var(--border);
      margin-bottom: 8px;
      background: var(--bg);
    }
    .file-trigger { position: relative; overflow: hidden; }
    .file-trigger input[type="file"] {
      position: absolute;
      inset: 0;
      opacity: 0;
      cursor: pointer;
    }

    .toast {
      position: fixed;
      right: 20px;
      bottom: 20px;
      padding: 9px 15px;
      border-radius: 9px;
      background: var(--text);
      color: var(--bg);
      font-size: 12.5px;
      font-weight: 600;
      box-shadow: var(--shadow-pop);
      z-index: 99;
    }

    @media (max-width: 1080px) {
      .app-shell { height: auto; min-height: 100vh; overflow: visible; }
      .workspace { grid-template-columns: 1fr; overflow: visible; }
      .left-rail { border-right: 0; border-bottom: 1px solid var(--border); }
      .rail-list { max-height: 260px; }
      .inspector { border-left: 0; border-top: 1px solid var(--border); }
      .canvas { padding: 18px 16px 28px; }
      .inline-tag-row { grid-template-columns: 1fr; }
    }
  </style>
</head>
<body>
  <div id="loginView" class="login-screen hidden">
    <form id="loginForm" class="login-box">
      <div class="brand-row">
        <span class="brand-mark">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2">
            <path d="M12 3l2.1 5.1L19.5 10l-5.4 1.9L12 17l-2.1-5.1L4.5 10l5.4-1.9L12 3z" stroke-linejoin="round"/>
          </svg>
        </span>
        <div>
          <h1>ReveriePaint · Studio News</h1>
          <div class="muted">画室资讯分发控制台</div>
        </div>
      </div>
      <div id="noTokenNotice" class="badge warn hidden" style="margin-bottom: 12px;">
        尚未配置 ADMIN_TOKEN secret
      </div>
      <div class="field">
        <label for="tokenInput">管理口令 (ADMIN_TOKEN)</label>
        <input id="tokenInput" class="input mono" type="password" autocomplete="current-password" placeholder="输入管理口令登录" required />
      </div>
      <p id="loginError" class="muted hidden" style="color: var(--danger); margin: 8px 0;"></p>
      <button type="submit" class="btn primary" style="width: 100%; height: 36px; margin-top: 10px;">进入控制台</button>
    </form>
  </div>

  <div id="appView" class="app-shell hidden">
    <header class="header">
      <div class="header-left">
        <span class="brand-mark" style="width: 26px; height: 26px; border-radius: 7px;">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2">
            <path d="M12 3l2.1 5.1L19.5 10l-5.4 1.9L12 17l-2.1-5.1L4.5 10l5.4-1.9L12 3z" stroke-linejoin="round"/>
          </svg>
        </span>
        <span class="header-title">Studio News</span>
        <span class="header-sep"></span>
        <span id="syncPill" class="muted" style="display: inline-flex; align-items: center; gap: 6px;">
          <span id="syncDot" class="status-dot"></span>
          <span id="syncLabel">已同步</span>
        </span>
        <a id="feedLink" href="#" target="_blank" rel="noopener" class="feed-chip mono">feed.json</a>
      </div>
      <div class="header-actions">
        <button id="importGhBtn" type="button" class="btn">导入 Release</button>
        <button id="purgeBtn" type="button" class="btn hidden">刷新缓存</button>
        <button id="publishBtn" type="button" class="btn primary">保存变更</button>
        <button id="logoutBtn" type="button" class="btn ghost">退出</button>
      </div>
    </header>

    <div class="workspace">
      <!-- Left Rail -->
      <aside class="left-rail">
        <div class="rail-head">
          <div class="rail-head-top">
            <h2>全部条目 · <span id="itemCount">0</span></h2>
            <button id="newItemBtn" type="button" class="btn primary sm">+ 新建</button>
          </div>
          <input id="searchInput" class="search-input" type="search" placeholder="筛选标题或标签..." />
        </div>
        <div id="itemList" class="rail-list"></div>
        <div class="rail-foot">
          <div class="foot-row">
            <label class="switch">
              <input id="globalEnabled" type="checkbox" />
              <span class="switch-track"></span>
              <span>启用远端资讯</span>
            </label>
            <span id="updatedAtText" class="muted"></span>
          </div>
          <div class="foot-row">
            <label for="carouselMs" class="muted">轮播间隔 (ms)</label>
            <input id="carouselMs" class="input mono" type="number" min="2500" max="30000" step="500" style="width: 92px; height: 28px; text-align: center;" />
          </div>
        </div>
      </aside>

      <!-- Center Canvas -->
      <main class="canvas">
        <div id="emptyEditor" class="empty-canvas">
          <div>
            <p style="margin: 0 0 10px; font-weight: 600;">未选择资讯条目</p>
            <button id="emptyNewBtn" type="button" class="btn primary">创建第一条资讯</button>
          </div>
        </div>

        <form id="editorForm" class="canvas-inner hidden">
          <div class="preview-bar">
            <div class="preview-main">
              <div class="preview-top">
                <span id="pvTag" class="badge">资讯</span>
                <span id="pvPin" class="muted hidden">置顶</span>
                <span id="pvTitle" class="preview-headline">标题预览</span>
              </div>
              <div id="pvSummary" class="preview-desc">摘要预览</div>
            </div>
            <div id="pvThumbSlot" class="hidden"></div>
          </div>

          <div class="toolbar-row">
            <div class="seg" id="langSeg">
              <button type="button" data-lang="zh" class="active">简体中文</button>
              <button type="button" data-lang="en">English</button>
            </div>
            <div class="seg" id="mdModeSeg">
              <button type="button" data-mode="write" class="active">编辑正文</button>
              <button type="button" data-mode="preview">Markdown 预览</button>
            </div>
          </div>

          <div id="langZhFields">
            <input id="fTitleZh" class="title-input" type="text" placeholder="输入中文标题..." />
            <div class="inline-tag-row">
              <div class="field">
                <label for="fTagZh">中文徽章</label>
                <input id="fTagZh" class="input" type="text" placeholder="插件市场 / 公告" />
              </div>
              <div class="field">
                <label for="fSummaryZh">卡片两行摘要</label>
                <textarea id="fSummaryZh" class="summary-box" placeholder="主页卡片展示的简要描述..."></textarea>
              </div>
            </div>
            <div class="field">
              <label for="fBodyZh">详情正文（Markdown）</label>
              <textarea id="fBodyZh" class="body-box" placeholder="## 本期亮点&#10;- 条目说明"></textarea>
              <div id="fBodyZhPreview" class="md-preview hidden"></div>
            </div>
          </div>

          <div id="langEnFields" class="hidden">
            <input id="fTitle" class="title-input" type="text" placeholder="Enter English headline..." />
            <div class="inline-tag-row">
              <div class="field">
                <label for="fTag">Badge</label>
                <input id="fTag" class="input" type="text" placeholder="Market / Notice" />
              </div>
              <div class="field">
                <label for="fSummary">Card Summary</label>
                <textarea id="fSummary" class="summary-box" placeholder="Concise summary for home card..."></textarea>
              </div>
            </div>
            <div class="field">
              <label for="fBody">Article Body (Markdown)</label>
              <textarea id="fBody" class="body-box" placeholder="## Highlights&#10;- Key detail"></textarea>
              <div id="fBodyPreview" class="md-preview hidden"></div>
            </div>
          </div>
        </form>
      </main>

      <!-- Right Inspector -->
      <aside id="inspectorPanel" class="inspector hidden">
        <div class="insp-sec">
          <div class="insp-title">发布状态</div>
          <div class="insp-row">
            <label class="switch">
              <input id="fPublished" type="checkbox" />
              <span class="switch-track"></span>
              <span>公开发布</span>
            </label>
            <label class="switch">
              <input id="fPinned" type="checkbox" />
              <span class="switch-track"></span>
              <span>置顶</span>
            </label>
          </div>
          <div class="insp-row">
            <label for="fPriority">排序权重</label>
            <input id="fPriority" class="input mono" type="number" style="width: 88px; text-align: center;" />
          </div>
          <div class="field" style="margin-top: 10px;">
            <label>徽章强调样式</label>
            <div class="seg" id="toneSeg" style="width: 100%; display: grid; grid-template-columns: repeat(3, 1fr);">
              <button type="button" data-tone="default">标准</button>
              <button type="button" data-tone="accent">主题色</button>
              <button type="button" data-tone="warning">提醒</button>
            </div>
          </div>
        </div>

        <div class="insp-sec">
          <div class="insp-title">
            <span>封面图</span>
            <button id="clearCoverBtn" type="button" class="btn sm ghost">清除</button>
          </div>
          <div id="coverPreviewSlot" class="hidden"></div>
          <div class="field">
            <input id="fCoverUrl" class="input mono" type="text" placeholder="https://revp-news.lanrhyme.top/assets/..." />
          </div>
          <label class="btn sm file-trigger" style="width: 100%;">
            <span>上传封面图到 D1</span>
            <input id="coverFile" type="file" accept="image/png,image/jpeg,image/webp,image/gif" />
          </label>
        </div>

        <div class="insp-sec">
          <div class="insp-title">跳转动作</div>
          <div class="field">
            <label for="fActionType">动作类型</label>
            <select id="fActionType">
              <option value="none">仅阅读正文</option>
              <option value="plugin_market">打开插件市场（可直达指定插件）</option>
              <option value="url">打开网页链接</option>
              <option value="changelog">查看本地更新日志</option>
              <option value="check_update">检查应用更新</option>
            </select>
          </div>
          <div class="field">
            <label for="fActionTarget">目标 (URL 或插件 ID)</label>
            <input id="fActionTarget" class="input mono" type="text" placeholder="top.lanrhyme.countdown" />
          </div>
          <div class="field">
            <label for="fActionLabelZh">中文按钮文案</label>
            <input id="fActionLabelZh" class="input" type="text" placeholder="前往查看" />
          </div>
          <div class="field">
            <label for="fActionLabel">英文按钮文案</label>
            <input id="fActionLabel" class="input" type="text" placeholder="Open" />
          </div>
        </div>

        <div class="insp-sec">
          <div class="insp-title">定时与版本范围</div>
          <div class="field">
            <label for="fStartsAt">生效开始（本地时间）</label>
            <input id="fStartsAt" class="input" type="datetime-local" />
          </div>
          <div class="field">
            <label for="fEndsAt">自动过期（本地时间）</label>
            <input id="fEndsAt" class="input" type="datetime-local" />
          </div>
          <div class="insp-row" style="gap: 8px; margin-bottom: 10px;">
            <div class="field" style="flex: 1; margin-bottom: 0;">
              <label for="fMinVer">最低版本</label>
              <input id="fMinVer" class="input mono" type="text" placeholder="1.13.0" />
            </div>
            <div class="field" style="flex: 1; margin-bottom: 0;">
              <label for="fMaxVer">最高版本</label>
              <input id="fMaxVer" class="input mono" type="text" placeholder="不限" />
            </div>
          </div>
          <div class="field">
            <label for="fId">条目 ID</label>
            <input id="fId" class="input mono" type="text" />
          </div>
          <div class="field">
            <label for="fPublishedAt">发布时间 (ISO UTC)</label>
            <input id="fPublishedAt" class="input mono" type="text" />
          </div>
        </div>

        <div class="insp-sec" style="display: flex; gap: 8px;">
          <button id="dupItemBtn" type="button" class="btn sm" style="flex: 1;">复制副本</button>
          <button id="delItemBtn" type="button" class="btn sm danger" style="flex: 1;">删除条目</button>
        </div>
      </aside>
    </div>
  </div>

  <div id="toast" class="toast hidden"></div>

  <script>
    const BOOT = ${bootstrap};
    const $ = (id) => document.getElementById(id);

    let state = { schemaVersion: 1, enabled: true, carouselIntervalMs: 6000, updatedAt: '', items: [] };
    let selectedIdx = -1;
    let dirty = false;
    let editLang = 'zh';
    let mdMode = 'write';
    let filterText = '';

    function showToast(msg) {
      const el = $('toast');
      el.textContent = msg;
      el.classList.remove('hidden');
      clearTimeout(showToast._t);
      showToast._t = setTimeout(() => el.classList.add('hidden'), 2800);
    }

    function setDirty(flag) {
      dirty = flag;
      $('syncDot').className = dirty ? 'status-dot dirty' : 'status-dot';
      $('syncLabel').textContent = dirty ? '未保存' : '已同步';
    }

    function isoToLocalInput(iso) {
      if (!iso) return '';
      const d = new Date(iso);
      if (Number.isNaN(d.getTime())) return '';
      const pad = (n) => String(n).padStart(2, '0');
      return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()) + 'T' + pad(d.getHours()) + ':' + pad(d.getMinutes());
    }

    function localInputToIso(val) {
      if (!val) return null;
      const d = new Date(val);
      if (Number.isNaN(d.getTime())) return null;
      return d.toISOString();
    }

    function escapeHtml(s) {
      return String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
    }

    function formatInline(s) {
      return s
        .replace(/\\*\\*([^*]+)\\*\\*/g, '<strong>$1</strong>')
        .replace(/\`([^\`]+)\`/g, '<code>$1</code>');
    }

    function renderSimpleMarkdown(md) {
      const lines = String(md || '').split('\\n');
      const out = [];
      let inList = false;
      for (const raw of lines) {
        const line = escapeHtml(raw);
        if (/^###\\s+/.test(line)) {
          if (inList) { out.push('</ul>'); inList = false; }
          out.push('<h3>' + formatInline(line.replace(/^###\\s+/, '')) + '</h3>');
        } else if (/^##\\s+/.test(line)) {
          if (inList) { out.push('</ul>'); inList = false; }
          out.push('<h2>' + formatInline(line.replace(/^##\\s+/, '')) + '</h2>');
        } else if (/^#\\s+/.test(line)) {
          if (inList) { out.push('</ul>'); inList = false; }
          out.push('<h1>' + formatInline(line.replace(/^#\\s+/, '')) + '</h1>');
        } else if (/^[-*]\\s+/.test(line)) {
          if (!inList) { out.push('<ul>'); inList = true; }
          out.push('<li>' + formatInline(line.replace(/^[-*]\\s+/, '')) + '</li>');
        } else if (line.trim() === '') {
          if (inList) { out.push('</ul>'); inList = false; }
        } else {
          if (inList) { out.push('</ul>'); inList = false; }
          out.push('<p style="margin:6px 0;">' + formatInline(line) + '</p>');
        }
      }
      if (inList) out.push('</ul>');
      return out.join('') || '<span class="muted">（暂无正文内容）</span>';
    }

    function itemStatus(item) {
      if (!item.published) return { label: '草稿', dot: 'status-dot draft' };
      const now = Date.now();
      if (item.startsAt && Date.parse(item.startsAt) > now) return { label: '定时未开始', dot: 'status-dot sched' };
      if (item.endsAt && Date.parse(item.endsAt) <= now) return { label: '已过期', dot: 'status-dot dirty' };
      return { label: '已生效', dot: 'status-dot' };
    }

    async function api(path, opts = {}) {
      const res = await fetch(path, {
        credentials: 'same-origin',
        ...opts,
        headers: { ...(opts.headers || {}) },
      });
      if (res.status === 401) {
        showLogin();
        throw new Error('登录已过期');
      }
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        throw new Error(data.error || ('请求失败: ' + res.status));
      }
      return data;
    }

    function showLogin(errMsg) {
      $('loginView').classList.remove('hidden');
      $('appView').classList.add('hidden');
      $('noTokenNotice').classList.toggle('hidden', BOOT.hasTokenConfigured);
      if (errMsg) {
        $('loginError').textContent = errMsg;
        $('loginError').classList.remove('hidden');
      } else {
        $('loginError').classList.add('hidden');
      }
    }

    function showApp() {
      $('loginView').classList.add('hidden');
      $('appView').classList.remove('hidden');
      const base = (BOOT.publicBaseUrl || location.origin).replace(/\\/+$/, '');
      $('feedLink').href = base + '/feed.json';
      $('feedLink').textContent = base.replace(/^https?:\\/\\//, '') + '/feed.json';
      $('purgeBtn').classList.toggle('hidden', !BOOT.canPurgeCache);
      $('publishBtn').textContent = BOOT.canDeployPages ? '保存并发布' : '保存变更';
    }

    function updateToneSeg(tone) {
      $('toneSeg').querySelectorAll('button').forEach((btn) => {
        btn.classList.toggle('active', btn.dataset.tone === tone);
      });
    }

    function updateLangAndMdMode() {
      $('langSeg').querySelectorAll('button').forEach((btn) => {
        btn.classList.toggle('active', btn.dataset.lang === editLang);
      });
      $('mdModeSeg').querySelectorAll('button').forEach((btn) => {
        btn.classList.toggle('active', btn.dataset.mode === mdMode);
      });
      $('langZhFields').classList.toggle('hidden', editLang !== 'zh');
      $('langEnFields').classList.toggle('hidden', editLang !== 'en');

      const isPreview = mdMode === 'preview';
      $('fBodyZh').classList.toggle('hidden', isPreview);
      $('fBodyZhPreview').classList.toggle('hidden', !isPreview);
      $('fBody').classList.toggle('hidden', isPreview);
      $('fBodyPreview').classList.toggle('hidden', !isPreview);
      if (isPreview) {
        $('fBodyZhPreview').innerHTML = renderSimpleMarkdown($('fBodyZh').value);
        $('fBodyPreview').innerHTML = renderSimpleMarkdown($('fBody').value);
      }
      updateCardPreview();
    }

    function updateCardPreview() {
      const item = state.items[selectedIdx];
      if (!item) return;
      const isZh = editLang === 'zh';
      const tag = (isZh ? (item.tagZh || item.tag) : (item.tag || item.tagZh)) || '资讯';
      const title = (isZh ? (item.titleZh || item.title) : (item.title || item.titleZh)) || item.id || '标题预览';
      const sum = (isZh ? (item.summaryZh || item.summary) : (item.summary || item.summaryZh)) || '摘要预览';
      $('pvTag').className = item.tone === 'warning' ? 'badge warn' : 'badge';
      $('pvTag').textContent = tag;
      $('pvPin').classList.toggle('hidden', !item.pinned);
      $('pvTitle').textContent = title;
      $('pvSummary').textContent = sum;
      const url = (item.coverUrl || '').trim();
      const thumbSlot = $('pvThumbSlot');
      thumbSlot.innerHTML = '';
      thumbSlot.classList.toggle('hidden', !url);
      if (url) {
        const img = document.createElement('img');
        img.className = 'preview-thumb';
        img.alt = '';
        img.src = url;
        thumbSlot.appendChild(img);
      }
    }

    function renderList() {
      $('globalEnabled').checked = state.enabled !== false;
      $('carouselMs').value = state.carouselIntervalMs || 6000;
      $('updatedAtText').textContent = state.updatedAt ? new Date(state.updatedAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : '';
      $('itemCount').textContent = String(state.items.length);

      const q = filterText.trim().toLowerCase();
      const list = $('itemList');
      list.innerHTML = '';
      let visibleCount = 0;

      state.items.forEach((item, idx) => {
        if (q) {
          const hay = [item.id, item.title, item.titleZh, item.tag, item.tagZh].join(' ').toLowerCase();
          if (!hay.includes(q)) return;
        }
        visibleCount++;
        const row = document.createElement('div');
        row.className = 'nav-item' + (idx === selectedIdx ? ' active' : '');
        row.onclick = () => selectItem(idx);

        const top = document.createElement('div');
        top.className = 'nav-item-top';

        const stWrap = document.createElement('span');
        stWrap.className = 'nav-item-status';
        const st = itemStatus(item);
        const dot = document.createElement('span');
        dot.className = st.dot;
        stWrap.appendChild(dot);
        const stText = document.createElement('span');
        stText.textContent = st.label + (item.pinned ? ' · 置顶' : '');
        stWrap.appendChild(stText);
        top.appendChild(stWrap);

        const meta = document.createElement('span');
        meta.className = 'muted mono';
        meta.textContent = (item.tagZh || item.tag || '') + ' P' + (item.priority || 0);
        top.appendChild(meta);

        row.appendChild(top);

        const title = document.createElement('div');
        title.className = 'nav-item-title';
        title.textContent = item.titleZh || item.title || item.id;
        row.appendChild(title);

        const sub = document.createElement('div');
        sub.className = 'nav-item-sub';
        sub.textContent = item.summaryZh || item.summary || '（无摘要）';
        row.appendChild(sub);

        list.appendChild(row);
      });

      if (visibleCount === 0) {
        const empty = document.createElement('div');
        empty.className = 'muted';
        empty.style.padding = '16px 8px';
        empty.textContent = state.items.length === 0 ? '暂无条目' : '没有匹配的资讯';
        list.appendChild(empty);
      }
    }

    function updateCoverPreview() {
      const url = $('fCoverUrl').value.trim();
      const slot = $('coverPreviewSlot');
      slot.innerHTML = '';
      slot.classList.toggle('hidden', !url);
      if (url) {
        const img = document.createElement('img');
        img.className = 'cover-thumb';
        img.alt = 'cover preview';
        img.src = url;
        slot.appendChild(img);
      }
      updateCardPreview();
    }

    function selectItem(idx) {
      selectedIdx = idx;
      renderList();
      renderEditor();
    }

    function renderEditor() {
      const item = state.items[selectedIdx];
      if (!item) {
        $('emptyEditor').classList.remove('hidden');
        $('editorForm').classList.add('hidden');
        $('inspectorPanel').classList.add('hidden');
        return;
      }
      $('emptyEditor').classList.add('hidden');
      $('editorForm').classList.remove('hidden');
      $('inspectorPanel').classList.remove('hidden');

      $('fPublished').checked = Boolean(item.published);
      $('fPinned').checked = Boolean(item.pinned);
      $('fPriority').value = item.priority ?? 0;
      $('fId').value = item.id || '';
      updateToneSeg(item.tone || 'default');
      $('fPublishedAt').value = item.publishedAt || '';
      $('fTagZh').value = item.tagZh || '';
      $('fTag').value = item.tag || '';
      $('fTitleZh').value = item.titleZh || '';
      $('fTitle').value = item.title || '';
      $('fSummaryZh').value = item.summaryZh || '';
      $('fSummary').value = item.summary || '';
      $('fBodyZh').value = item.bodyZh || '';
      $('fBody').value = item.body || '';
      $('fStartsAt').value = isoToLocalInput(item.startsAt);
      $('fEndsAt').value = isoToLocalInput(item.endsAt);
      $('fMinVer').value = item.minAppVersion || '';
      $('fMaxVer').value = item.maxAppVersion || '';
      $('fCoverUrl').value = item.coverUrl || '';
      const act = item.action || {};
      $('fActionType').value = act.type || 'none';
      $('fActionTarget').value = act.target || '';
      $('fActionLabelZh').value = act.labelZh || '';
      $('fActionLabel').value = act.label || '';
      updateCoverPreview();
      updateLangAndMdMode();
    }

    function syncFormToItem() {
      const item = state.items[selectedIdx];
      if (!item) return;
      item.published = $('fPublished').checked;
      item.pinned = $('fPinned').checked;
      item.priority = Number($('fPriority').value || 0);
      item.id = $('fId').value.trim() || item.id;
      item.publishedAt = $('fPublishedAt').value.trim() || new Date().toISOString();
      item.tagZh = $('fTagZh').value;
      item.tag = $('fTag').value;
      item.titleZh = $('fTitleZh').value;
      item.title = $('fTitle').value;
      item.summaryZh = $('fSummaryZh').value;
      item.summary = $('fSummary').value;
      item.bodyZh = $('fBodyZh').value;
      item.body = $('fBody').value;
      item.startsAt = localInputToIso($('fStartsAt').value);
      item.endsAt = localInputToIso($('fEndsAt').value);
      item.minAppVersion = $('fMinVer').value.trim() || null;
      item.maxAppVersion = $('fMaxVer').value.trim() || null;
      item.coverUrl = $('fCoverUrl').value.trim() || null;
      item.action = {
        type: $('fActionType').value,
        target: $('fActionTarget').value.trim() || null,
        labelZh: $('fActionLabelZh').value.trim(),
        label: $('fActionLabel').value.trim(),
      };
      setDirty(true);
      updateCardPreview();
      renderList();
    }

    function createNewItem() {
      const now = new Date().toISOString();
      state.items.unshift({
        id: 'notice-' + Date.now().toString(36),
        published: false,
        pinned: false,
        priority: 10,
        tone: 'default',
        publishedAt: now,
        startsAt: null,
        endsAt: null,
        minAppVersion: null,
        maxAppVersion: null,
        tag: 'Notice',
        tagZh: '公告',
        title: 'Studio Update',
        titleZh: '画室新动态',
        summary: '',
        summaryZh: '',
        body: '',
        bodyZh: '',
        coverUrl: null,
        action: { type: 'none', label: '', labelZh: '', target: null },
      });
      setDirty(true);
      selectItem(0);
    }

    $('searchInput').addEventListener('input', (e) => {
      filterText = e.target.value;
      renderList();
    });

    $('toneSeg').onclick = (e) => {
      const btn = e.target.closest('button[data-tone]');
      const item = state.items[selectedIdx];
      if (!btn || !item) return;
      item.tone = btn.dataset.tone;
      updateToneSeg(item.tone);
      setDirty(true);
      updateCardPreview();
    };

    $('langSeg').onclick = (e) => {
      const btn = e.target.closest('button[data-lang]');
      if (!btn) return;
      editLang = btn.dataset.lang;
      updateLangAndMdMode();
    };

    $('mdModeSeg').onclick = (e) => {
      const btn = e.target.closest('button[data-mode]');
      if (!btn) return;
      mdMode = btn.dataset.mode;
      updateLangAndMdMode();
    };

    $('editorForm').addEventListener('input', syncFormToItem);
    $('editorForm').addEventListener('change', syncFormToItem);
    $('inspectorPanel').addEventListener('input', syncFormToItem);
    $('inspectorPanel').addEventListener('change', syncFormToItem);
    $('fCoverUrl').addEventListener('input', updateCoverPreview);

    $('globalEnabled').addEventListener('change', () => {
      state.enabled = $('globalEnabled').checked;
      setDirty(true);
    });
    $('carouselMs').addEventListener('input', () => {
      state.carouselIntervalMs = Number($('carouselMs').value || 6000);
      setDirty(true);
    });

    $('newItemBtn').onclick = createNewItem;
    $('emptyNewBtn').onclick = createNewItem;

    $('dupItemBtn').onclick = () => {
      const item = state.items[selectedIdx];
      if (!item) return;
      const copy = JSON.parse(JSON.stringify(item));
      copy.id = item.id + '-copy-' + Date.now().toString(36).slice(-4);
      copy.published = false;
      state.items.splice(selectedIdx + 1, 0, copy);
      setDirty(true);
      selectItem(selectedIdx + 1);
    };

    $('delItemBtn').onclick = () => {
      if (selectedIdx < 0) return;
      state.items.splice(selectedIdx, 1);
      selectedIdx = state.items.length ? Math.min(selectedIdx, state.items.length - 1) : -1;
      setDirty(true);
      renderList();
      renderEditor();
    };

    $('clearCoverBtn').onclick = () => {
      $('fCoverUrl').value = '';
      updateCoverPreview();
      syncFormToItem();
    };

    $('coverFile').onchange = async (e) => {
      const file = e.target.files?.[0];
      if (!file) return;
      try {
        showToast('正在上传封面...');
        const fd = new FormData();
        fd.append('file', file);
        const res = await api('/api/upload', { method: 'POST', body: fd });
        $('fCoverUrl').value = res.url;
        updateCoverPreview();
        syncFormToItem();
        showToast('图片已保存至 D1');
      } catch (err) {
        showToast(err.message || '上传失败');
      } finally {
        e.target.value = '';
      }
    };

    $('importGhBtn').onclick = async () => {
      try {
        showToast('正在拉取最新 GitHub Release...');
        const data = await api('/api/import-github', { method: 'POST' });
        if (data.item) {
          state.items.unshift(data.item);
          setDirty(true);
          selectItem(0);
          showToast('已生成版本草稿');
        }
      } catch (err) {
        showToast(err.message || '导入失败');
      }
    };

    $('publishBtn').onclick = async () => {
      const btn = $('publishBtn');
      btn.disabled = true;
      try {
        const res = await api('/api/state', {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(state),
        });
        state = res.state;
        if (selectedIdx >= state.items.length) selectedIdx = state.items.length ? 0 : -1;
        setDirty(false);
        renderList();
        renderEditor();
        const extra = res.pagesDeploy?.ok
          ? ' · 已同步静态端'
          : ' · 已保存至 D1（可执行 npm run sync-pages 同步到静态域名）';
        showToast('已保存 ' + res.publishedCount + ' 条生效资讯' + extra);
      } catch (err) {
        showToast(err.message || '保存失败');
      } finally {
        btn.disabled = false;
      }
    };

    $('purgeBtn').onclick = async () => {
      try {
        const res = await api('/api/purge', { method: 'POST' });
        showToast(res.purge?.ok ? 'CDN 缓存已刷新' : ('未刷新: ' + (res.purge?.reason || '失败')));
      } catch (err) {
        showToast(err.message || '刷新失败');
      }
    };

    $('logoutBtn').onclick = async () => {
      await fetch('/api/logout', { method: 'POST', credentials: 'same-origin' });
      showLogin();
    };

    $('loginForm').onsubmit = async (e) => {
      e.preventDefault();
      try {
        await api('/api/login', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ token: $('tokenInput').value }),
        });
        $('tokenInput').value = '';
        await loadState();
      } catch (err) {
        showLogin(err.message || '口令错误');
      }
    };

    async function loadState() {
      const data = await api('/api/state');
      state = data.state;
      selectedIdx = state.items.length > 0 ? 0 : -1;
      setDirty(false);
      showApp();
      renderList();
      renderEditor();
    }

    (async () => {
      try {
        await loadState();
      } catch (_) {
        showLogin();
      }
    })();
  </script>
</body>
</html>`;
}
