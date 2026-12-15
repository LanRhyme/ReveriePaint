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
  <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
  <meta name="theme-color" content="#fbfaf9" media="(prefers-color-scheme: light)" />
  <meta name="theme-color" content="#13121d" media="(prefers-color-scheme: dark)" />
  <link rel="icon" href="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24'%3E%3Crect width='24' height='24' rx='6' fill='%236d5bd0'/%3E%3Cpath d='M12 4l1.8 4.4L18 10l-4.2 1.6L12 16l-1.8-4.4L6 10l4.2-1.6z' fill='%23fff'/%3E%3C/svg%3E" />
  <title>ReveriePaint · Studio News</title>
  <style>
    :root {
      --bg: #ffffff;
      --surface: #ffffff;
      --rail: #fafafa;
      --field: #ffffff;
      --field-hover: #f4f4f5;
      --active-row: #f4f4f5;
      --border: #e4e4e7;
      --border-strong: #d4d4d8;
      --text: #09090b;
      --text-2: #3f3f46;
      --sub: #71717a;
      --accent: #18181b;
      --accent-hover: #27272a;
      --accent-fg: #fafafa;
      --accent-soft: #f4f4f5;
      --ok: #16a34a;
      --ok-soft: rgba(22, 163, 74, 0.10);
      --warn: #d97706;
      --warn-soft: rgba(217, 119, 6, 0.10);
      --danger: #dc2626;
      --danger-soft: rgba(220, 38, 38, 0.08);
      --focus-ring: 0 0 0 3px rgba(24, 24, 27, 0.10);
      --shadow-soft: 0 1px 2px rgba(0, 0, 0, 0.04);
      --shadow-pop: 0 16px 40px -12px rgba(0, 0, 0, 0.18), 0 2px 6px rgba(0, 0, 0, 0.05);
      --brand: #6d5bd0;
      --sans: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", "Noto Sans SC", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", sans-serif;
      --mono: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    }
    @media (prefers-color-scheme: dark) {
      :root {
        --bg: #09090b;
        --surface: #111113;
        --rail: #0c0c0e;
        --field: #111113;
        --field-hover: #18181b;
        --active-row: #18181b;
        --border: #27272a;
        --border-strong: #3f3f46;
        --text: #fafafa;
        --text-2: #d4d4d8;
        --sub: #a1a1aa;
        --accent: #fafafa;
        --accent-hover: #e4e4e7;
        --accent-fg: #09090b;
        --accent-soft: #18181b;
        --ok: #4ade80;
        --ok-soft: rgba(74, 222, 128, 0.12);
        --warn: #fbbf24;
        --warn-soft: rgba(251, 191, 36, 0.12);
        --danger: #f87171;
        --danger-soft: rgba(248, 113, 113, 0.10);
        --focus-ring: 0 0 0 3px rgba(250, 250, 250, 0.14);
        --shadow-soft: 0 1px 2px rgba(0, 0, 0, 0.4);
        --shadow-pop: 0 22px 50px -12px rgba(0, 0, 0, 0.7);
        --brand: #a594ff;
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
      font-size: 14px;
      font-variant-numeric: tabular-nums;
      -webkit-font-smoothing: antialiased;
      -webkit-tap-highlight-color: transparent;
    }
    ::-webkit-scrollbar { width: 7px; height: 7px; }
    ::-webkit-scrollbar-thumb { background: var(--border-strong); border-radius: 999px; }
    ::-webkit-scrollbar-track { background: transparent; }

    button, input, select, textarea { font: inherit; color: inherit; }
    input, select, textarea { -webkit-appearance: none; appearance: none; }
    a { color: var(--text); text-decoration: none; text-underline-offset: 3px; }
    a:hover { text-decoration: underline; }
    .hidden { display: none !important; }
    .mono { font-family: var(--mono); font-size: 12px; }
    .muted { color: var(--sub); font-size: 12px; }
    .mobile-only { display: none !important; }
    ::placeholder { color: var(--sub); opacity: 0.6; }

    /* Login */
    .login-screen {
      min-height: 100dvh;
      display: grid;
      place-items: center;
      padding: 24px 18px;
      background:
        radial-gradient(ellipse 55% 40% at 50% 0%, rgba(109, 91, 208, 0.10), transparent 72%),
        var(--rail);
    }
    .login-box {
      width: 100%;
      max-width: 360px;
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 28px 24px 24px;
      box-shadow: 0 1px 2px rgba(0, 0, 0, 0.04), 0 18px 40px -24px rgba(0, 0, 0, 0.18);
    }
    .brand-row {
      display: flex;
      align-items: center;
      gap: 11px;
      margin-bottom: 22px;
    }
    .brand-mark {
      width: 36px;
      height: 36px;
      border-radius: 10px;
      background: var(--text);
      color: var(--bg);
      display: inline-flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }
    .brand-row h1 {
      margin: 0;
      font-size: 15.5px;
      font-weight: 600;
      letter-spacing: -0.015em;
    }
    .login-submit { width: 100%; height: 40px; margin-top: 14px; }
    #loginError { color: var(--danger); margin: 8px 0; font-size: 12.5px; }

    /* Shell */
    .app-shell {
      display: grid;
      grid-template-rows: 56px 1fr;
      height: 100vh;
      height: 100dvh;
      overflow: hidden;
      background: var(--bg);
    }
    .header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      padding: 0 18px;
      border-bottom: 1px solid var(--border);
      background: var(--surface);
      z-index: 20;
    }
    .header-left {
      display: flex;
      align-items: center;
      gap: 10px;
      min-width: 0;
    }
    .header .brand-mark { width: 28px; height: 28px; border-radius: 8px; }
    .header-title {
      font-size: 14px;
      font-weight: 600;
      letter-spacing: -0.015em;
      white-space: nowrap;
    }
    .header-sep {
      width: 1px;
      height: 16px;
      background: var(--border);
    }
    .sync-pill {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      color: var(--sub);
      font-size: 12px;
      white-space: nowrap;
    }
    .feed-chip {
      display: inline-flex;
      align-items: center;
      height: 26px;
      padding: 0 10px;
      border-radius: 999px;
      background: var(--field-hover);
      color: var(--sub);
      font-size: 12px;
      max-width: 260px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .feed-chip:hover { color: var(--text); text-decoration: none; }
    .status-dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: var(--ok);
      flex-shrink: 0;
    }
    .status-dot.dirty { background: var(--warn); }
    .status-dot.draft { background: var(--sub); }
    .status-dot.sched { background: var(--brand); }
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
      height: 34px;
      padding: 0 13px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--surface);
      color: var(--text);
      font-size: 12.5px;
      font-weight: 500;
      cursor: pointer;
      white-space: nowrap;
      transition: background 0.12s ease, border-color 0.12s ease, color 0.12s ease, transform 0.08s ease;
    }
    .btn:hover { background: var(--field-hover); }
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
      color: var(--sub);
    }
    .btn.ghost:hover { background: var(--field-hover); color: var(--text); }
    .btn.danger {
      color: var(--danger);
      background: transparent;
      border-color: var(--border);
    }
    .btn.danger:hover { background: var(--danger-soft); border-color: var(--danger); }
    .btn.danger-solid { background: var(--danger); border-color: var(--danger); color: #ffffff; }
    .btn.danger-solid:hover { background: var(--danger); border-color: var(--danger); opacity: 0.88; }
    .btn.sm { height: 30px; padding: 0 10px; font-size: 12px; border-radius: 7px; }
    .btn.icon-btn { width: 36px; padding: 0; }
    .btn:disabled { opacity: 0.45; cursor: not-allowed; }
    .btn svg { width: 15px; height: 15px; flex-shrink: 0; }

    /* Mobile action sheet */
    .menu-backdrop {
      position: fixed;
      inset: 0;
      z-index: 55;
      background: rgba(0, 0, 0, 0.35);
      -webkit-backdrop-filter: blur(2px);
      backdrop-filter: blur(2px);
    }
    .menu {
      position: fixed;
      left: 10px;
      right: 10px;
      bottom: calc(10px + env(safe-area-inset-bottom));
      z-index: 56;
      display: flex;
      flex-direction: column;
      gap: 2px;
      padding: 8px;
      border-radius: 18px;
      background: var(--surface);
      border: 1px solid var(--border);
      box-shadow: var(--shadow-pop);
    }
    .menu-title {
      padding: 6px 12px 4px;
      font-size: 11.5px;
      font-weight: 600;
      color: var(--sub);
    }
    .menu-item {
      display: flex;
      align-items: center;
      gap: 12px;
      height: 48px;
      padding: 0 12px;
      border: 0;
      border-radius: 12px;
      background: transparent;
      color: var(--text);
      font-size: 14px;
      font-weight: 500;
      text-align: left;
      cursor: pointer;
      text-decoration: none;
    }
    .menu-item svg { width: 18px; height: 18px; color: var(--sub); flex-shrink: 0; }
    .menu-item:hover, .menu-item:active { background: var(--field-hover); text-decoration: none; }
    .menu-item.danger { color: var(--danger); }
    .menu-item.danger svg { color: var(--danger); }

    /* Workspace */
    .workspace {
      display: grid;
      grid-template-columns: 292px minmax(0, 1fr) 312px;
      min-height: 0;
      overflow: hidden;
    }

    /* Left rail */
    .left-rail {
      display: grid;
      grid-template-rows: auto 1fr auto;
      background: var(--rail);
      border-right: 1px solid var(--border);
      min-height: 0;
    }
    .rail-head {
      padding: 14px 12px 10px;
      border-bottom: 1px solid var(--border);
      display: flex;
      flex-direction: column;
      gap: 10px;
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
      font-weight: 600;
      color: var(--sub);
      letter-spacing: 0.01em;
    }
    .search-wrap { position: relative; }
    .search-icon {
      position: absolute;
      left: 10px;
      top: 50%;
      width: 14px;
      height: 14px;
      transform: translateY(-50%);
      color: var(--sub);
      pointer-events: none;
    }
    .search-input {
      width: 100%;
      height: 34px;
      padding: 0 10px 0 31px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--field);
      font-size: 12.5px;
      outline: none;
    }
    .search-input:focus { border-color: var(--border-strong); box-shadow: var(--focus-ring); }

    .rail-list {
      overflow-y: auto;
      padding: 8px;
      display: flex;
      flex-direction: column;
      gap: 2px;
    }
    .nav-item {
      padding: 10px 10px;
      border-radius: 8px;
      cursor: pointer;
      border: 1px solid transparent;
      transition: background 0.12s ease;
    }
    .nav-item:hover { background: var(--field-hover); }
    .nav-item.active {
      background: var(--active-row);
      border-color: var(--border);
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
      font-size: 11px;
      color: var(--sub);
      font-weight: 500;
    }
    .nav-item-title {
      font-size: 13px;
      font-weight: 500;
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
      padding: 12px 13px;
      border-top: 1px solid var(--border);
      display: flex;
      flex-direction: column;
      gap: 10px;
      background: var(--rail);
    }
    .foot-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }

    /* Canvas */
    .canvas {
      overflow-y: auto;
      background: var(--bg);
      padding: 26px 30px 56px;
    }
    .canvas-inner { max-width: 740px; margin: 0 auto; }
    .empty-canvas {
      min-height: 60vh;
      display: grid;
      place-items: center;
      text-align: center;
      color: var(--sub);
    }
    .preview-kicker {
      font-size: 11px;
      font-weight: 500;
      color: var(--sub);
      margin-bottom: 7px;
      letter-spacing: 0.01em;
    }
    .preview-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      padding: 14px 15px;
      border-radius: 12px;
      background: var(--surface);
      border: 1px solid var(--border);
      box-shadow: var(--shadow-soft);
      margin-bottom: 20px;
    }
    .preview-main { min-width: 0; flex: 1; }
    .preview-top {
      display: flex;
      align-items: center;
      gap: 7px;
      margin-bottom: 5px;
      min-width: 0;
    }
    .badge {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      padding: 2px 8px;
      border-radius: 999px;
      font-size: 11px;
      font-weight: 500;
      background: var(--field-hover);
      color: var(--text-2);
      flex-shrink: 0;
    }
    .badge.warn { background: var(--warn-soft); color: var(--warn); }
    .badge.ok { background: var(--ok-soft); color: var(--ok); }
    .preview-headline {
      font-size: 13px;
      font-weight: 600;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      min-width: 0;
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
      width: 64px;
      height: 42px;
      border-radius: 7px;
      object-fit: cover;
      border: 1px solid var(--border);
      flex-shrink: 0;
    }

    /* Editor controls */
    .toolbar-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 10px;
      margin-bottom: 18px;
    }
    .seg {
      display: inline-flex;
      padding: 3px;
      border-radius: 9px;
      background: var(--field-hover);
      gap: 2px;
    }
    .seg button {
      border: 0;
      background: transparent;
      padding: 5px 11px;
      border-radius: 6px;
      font-size: 12px;
      font-weight: 500;
      color: var(--sub);
      cursor: pointer;
      white-space: nowrap;
    }
    .seg button.active {
      background: var(--surface);
      color: var(--text);
      box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08), 0 0 0 1px var(--border);
    }
    .title-input {
      width: 100%;
      border: 0;
      outline: none;
      background: transparent;
      font-size: 25px;
      font-weight: 650;
      letter-spacing: -0.02em;
      padding: 4px 0 10px;
      border-bottom: 1px solid var(--border);
      margin-bottom: 16px;
      transition: border-color 0.12s ease;
    }
    .title-input:focus { border-bottom-color: var(--text); }
    .inline-tag-row {
      display: grid;
      grid-template-columns: 160px 1fr;
      gap: 14px;
      margin-bottom: 14px;
    }
    .field {
      display: flex;
      flex-direction: column;
      gap: 6px;
      margin-bottom: 14px;
    }
    .field:last-child { margin-bottom: 0; }
    label {
      font-size: 12px;
      font-weight: 500;
      color: var(--sub);
    }
    .input, select, textarea {
      width: 100%;
      padding: 8px 10px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--field);
      font-size: 13px;
      outline: none;
      transition: border-color 0.12s ease, box-shadow 0.12s ease, background 0.12s ease;
    }
    .input:hover, select:hover, textarea:hover { background: var(--field-hover); }
    .input:focus, select:focus, textarea:focus {
      background: var(--field);
      border-color: var(--border-strong);
      box-shadow: var(--focus-ring);
    }
    textarea.summary-box { min-height: 68px; resize: vertical; }
    textarea.body-box {
      min-height: 320px;
      resize: vertical;
      line-height: 1.65;
      padding: 12px 14px;
    }
    .md-preview {
      min-height: 320px;
      padding: 14px 16px;
      border-radius: 8px;
      border: 1px solid var(--border);
      background: var(--surface);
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

    /* Inspector */
    .inspector {
      overflow-y: auto;
      border-left: 1px solid var(--border);
      background: var(--rail);
      min-height: 0;
    }
    .insp-sec {
      padding: 16px 18px;
      border-bottom: 1px solid var(--border);
    }
    .insp-sec:last-child { border-bottom: 0; }
    .insp-title {
      font-size: 12px;
      font-weight: 600;
      color: var(--sub);
      margin-bottom: 12px;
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
      font-weight: 500;
      min-height: 28px;
    }
    .switch input { position: absolute; opacity: 0; width: 0; height: 0; }
    .switch-track {
      width: 36px;
      height: 20px;
      border-radius: 999px;
      background: var(--border-strong);
      position: relative;
      transition: background 0.16s ease;
      flex-shrink: 0;
    }
    .switch-track::after {
      content: "";
      position: absolute;
      top: 2px;
      left: 2px;
      width: 16px;
      height: 16px;
      border-radius: 50%;
      background: var(--bg);
      box-shadow: 0 1px 2px rgba(0, 0, 0, 0.25);
      transition: transform 0.16s ease;
    }
    .switch input:checked + .switch-track { background: var(--accent); }
    .switch input:checked + .switch-track::after { transform: translateX(16px); }
    .switch input:focus-visible + .switch-track { box-shadow: var(--focus-ring); }

    .cover-thumb {
      width: 100%;
      height: 116px;
      object-fit: cover;
      border-radius: 8px;
      border: 1px solid var(--border);
      margin-bottom: 10px;
      background: var(--surface);
    }
    .file-trigger { position: relative; overflow: hidden; }
    .file-trigger input[type="file"] { position: absolute; inset: 0; opacity: 0; cursor: pointer; }

    .toast {
      position: fixed;
      right: 22px;
      bottom: 22px;
      padding: 10px 15px;
      border-radius: 10px;
      background: var(--text);
      color: var(--bg);
      font-size: 12.5px;
      font-weight: 500;
      box-shadow: var(--shadow-pop);
      z-index: 99;
    }
    .dialog {
      position: fixed;
      left: 50%;
      top: 50%;
      z-index: 60;
      width: min(92vw, 350px);
      transform: translate(-50%, -50%);
      padding: 20px;
      border-radius: 16px;
      background: var(--surface);
      border: 1px solid var(--border);
      box-shadow: var(--shadow-pop);
    }
    .dialog-title { font-size: 15px; font-weight: 600; margin-bottom: 6px; }
    .dialog-message { font-size: 13px; color: var(--sub); line-height: 1.55; margin-bottom: 18px; }
    .dialog-actions { display: flex; justify-content: flex-end; gap: 8px; }

    /* Mobile nav */
    .mobile-nav { display: none; }

    @media (max-width: 1180px) and (min-width: 961px) {
      .workspace { grid-template-columns: 240px minmax(0, 1fr) 280px; }
      .canvas { padding: 22px 22px 48px; }
      .header { padding: 0 14px; }
      .feed-chip { max-width: 180px; }
    }

    @media (max-width: 960px) {
      .desktop-only { display: none !important; }
      .mobile-only { display: inline-flex !important; }

      body { font-size: 15px; }
      .app-shell { grid-template-rows: 52px 1fr; }
      .header { padding: 0 14px; gap: 10px; }
      .header-left { gap: 9px; }
      .header-title { font-size: 14.5px; }
      .header-sep, .feed-chip { display: none; }
      .sync-pill { font-size: 11.5px; }
      .header-actions { gap: 6px; }
      .btn { height: 38px; padding: 0 13px; font-size: 13px; border-radius: 9px; }
      .btn.icon-btn { width: 38px; height: 38px; }
      .btn.sm { height: 34px; font-size: 12.5px; padding: 0 11px; }

      .workspace {
        display: block;
        overflow-y: auto;
        overflow-x: hidden;
        -webkit-overflow-scrolling: touch;
        padding-bottom: calc(62px + env(safe-area-inset-bottom));
      }
      .left-rail, .canvas, .inspector {
        display: none;
        height: auto;
        min-height: 0;
        overflow: visible;
        border: 0;
      }
      body[data-tab="list"] .left-rail { display: grid; grid-template-rows: auto 1fr auto; background: var(--bg); }
      body[data-tab="edit"] .canvas { display: block; }
      body[data-tab="insp"] .inspector { display: block; background: var(--bg); }

      .rail-head { padding: 18px 16px 12px; border-bottom: 0; }
      .rail-head-top h2 { font-size: 19px; color: var(--text); font-weight: 600; letter-spacing: -0.02em; }
      .search-input { height: 42px; font-size: 15px; border-radius: 10px; background: var(--field-hover); border-color: transparent; }
      .search-input:focus { background: var(--field); border-color: var(--border-strong); }
      .rail-list { overflow: visible; padding: 4px 12px 12px; gap: 4px; max-height: none; }
      .nav-item { padding: 12px 12px; border-radius: 10px; }
      .nav-item.active { background: var(--field-hover); border-color: transparent; }
      .nav-item-title { font-size: 14.5px; }
      .nav-item-sub { font-size: 12.5px; }
      .rail-foot { padding: 14px 16px; background: var(--bg); border-top: 1px solid var(--border); }

      .canvas { background: var(--bg); padding: 12px 14px 28px; }
      .canvas-inner { max-width: none; }
      .preview-bar { padding: 12px 13px; border-radius: 12px; margin-bottom: 16px; gap: 10px; }
      .preview-thumb { width: 56px; height: 40px; }
      .toolbar-row { flex-direction: column; align-items: stretch; gap: 8px; margin-bottom: 14px; }
      .seg { width: 100%; display: flex; }
      .seg button { flex: 1; padding: 8px 8px; font-size: 13px; min-height: 36px; }
      .title-input { font-size: 24px; padding: 4px 0 10px; margin-bottom: 14px; }
      .inline-tag-row { grid-template-columns: 1fr; gap: 0; margin-bottom: 0; }
      .inline-tag-row .field:first-child { margin-bottom: 12px; }
      .input, select, textarea { font-size: 16px; padding: 10px 12px; border-radius: 10px; }
      label { font-size: 12.5px; }
      textarea.summary-box { min-height: 76px; }
      textarea.body-box, .md-preview { min-height: 240px; padding: 12px 13px; border-radius: 10px; }

      .inspector { padding: 4px 0 18px; }
      .insp-sec {
        margin: 10px 12px;
        padding: 16px;
        border: 1px solid var(--border);
        border-radius: 14px;
        background: var(--surface);
      }
      .insp-sec:last-child { margin-bottom: 10px; }
      .insp-title { font-size: 12.5px; margin-bottom: 12px; }
      .switch { font-size: 14px; gap: 9px; min-height: 36px; }
      .switch-track { width: 40px; height: 24px; }
      .switch-track::after { width: 20px; height: 20px; }
      .switch input:checked + .switch-track::after { transform: translateX(16px); }
      .cover-thumb { height: 126px; }
      .file-trigger { height: 38px !important; }

      .mobile-nav {
        display: grid;
        grid-template-columns: repeat(3, 1fr);
        position: fixed;
        left: 0;
        right: 0;
        bottom: 0;
        z-index: 40;
        gap: 4px;
        background: var(--surface);
        border-top: 1px solid var(--border);
        padding: 5px 10px calc(5px + env(safe-area-inset-bottom));
        box-shadow: 0 -8px 24px -20px rgba(0, 0, 0, 0.4);
      }
      .mobile-tab {
        display: inline-flex;
        flex-direction: column;
        align-items: center;
        justify-content: center;
        gap: 3px;
        height: 48px;
        border: 0;
        border-radius: 10px;
        background: transparent;
        color: var(--sub);
        font-size: 11px;
        font-weight: 500;
        cursor: pointer;
      }
      .mobile-tab svg { width: 20px; height: 20px; }
      .mobile-tab.active { color: var(--text); font-weight: 600; }

      .toast {
        left: 14px;
        right: 14px;
        bottom: calc(70px + env(safe-area-inset-bottom));
        text-align: center;
        padding: 11px 14px;
        font-size: 13px;
      }
      .login-box { padding: 24px 20px 20px; border-radius: 16px; }
      .login-submit { height: 44px; font-size: 15px; }
    }
    @media (max-width: 360px) {
      .header { padding: 0 11px; }
      .header-title { display: none; }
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
      <p id="loginError" class="muted hidden"></p>
      <button type="submit" class="btn primary login-submit">进入控制台</button>
    </form>
  </div>

  <div id="appView" class="app-shell hidden">
    <header class="header">
      <div class="header-left">
        <span class="brand-mark">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2">
            <path d="M12 3l2.1 5.1L19.5 10l-5.4 1.9L12 17l-2.1-5.1L4.5 10l5.4-1.9L12 3z" stroke-linejoin="round"/>
          </svg>
        </span>
        <span class="header-title">Studio News</span>
        <span class="header-sep"></span>
        <span id="syncPill" class="sync-pill">
          <span id="syncDot" class="status-dot"></span>
          <span id="syncLabel">已同步</span>
        </span>
        <a id="feedLink" href="#" target="_blank" rel="noopener" class="feed-chip mono">feed.json</a>
      </div>
      <div class="header-actions">
        <button id="importGhBtn" type="button" class="btn desktop-only">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/></svg>
          导入 Release
        </button>
        <button id="purgeBtn" type="button" class="btn desktop-only hidden">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12a9 9 0 0 0-15.5-6.3L3 8"/><path d="M3 3v5h5"/><path d="M3 12a9 9 0 0 0 15.5 6.3L21 16"/><path d="M21 21v-5h-5"/></svg>
          刷新缓存
        </button>
        <button id="publishBtn" type="button" class="btn primary">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="20 6 9 17 4 12"/></svg>
          <span id="publishLabel">保存变更</span>
        </button>
        <button id="logoutBtn" type="button" class="btn ghost desktop-only">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/><polyline points="16 17 21 12 16 7"/><line x1="21" y1="12" x2="9" y2="12"/></svg>
          退出
        </button>
        <button id="moreBtn" type="button" class="btn icon-btn mobile-only" aria-label="更多操作" aria-haspopup="menu" aria-expanded="false">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <circle cx="5" cy="12" r="1.8"/><circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/>
          </svg>
        </button>
      </div>
    </header>

    <div id="menuBackdrop" class="menu-backdrop hidden"></div>
    <div id="moreMenu" class="menu hidden" role="menu" aria-label="更多操作">
      <div class="menu-title">更多操作</div>
      <button id="mImportGhBtn" type="button" class="menu-item" role="menuitem">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/></svg>
        导入 GitHub Release
      </button>
      <button id="mPurgeBtn" type="button" class="menu-item hidden" role="menuitem">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12a9 9 0 0 0-15.5-6.3L3 8"/><path d="M3 3v5h5"/><path d="M3 12a9 9 0 0 0 15.5 6.3L21 16"/><path d="M21 21v-5h-5"/></svg>
        刷新缓存
      </button>
      <a id="mFeedLink" href="#" target="_blank" rel="noopener" class="menu-item" role="menuitem">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"/><polyline points="15 3 21 3 21 9"/><line x1="10" y1="14" x2="21" y2="3"/></svg>
        打开 feed.json
      </a>
      <button id="mLogoutBtn" type="button" class="menu-item danger" role="menuitem">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/><polyline points="16 17 21 12 16 7"/><line x1="21" y1="12" x2="9" y2="12"/></svg>
        退出登录
      </button>
    </div>

    <div class="workspace">
      <!-- Left Rail -->
      <aside class="left-rail">
        <div class="rail-head">
          <div class="rail-head-top">
            <h2>全部条目 · <span id="itemCount">0</span></h2>
            <button id="newItemBtn" type="button" class="btn primary sm">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg>
              新建
            </button>
          </div>
          <div class="search-wrap">
            <svg class="search-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="11" cy="11" r="8"/><line x1="21" y1="21" x2="16.65" y2="16.65"/></svg>
            <input id="searchInput" class="search-input" type="search" placeholder="筛选标题或标签..." />
          </div>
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
          <div class="preview-kicker">主页卡片预览</div>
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
            <input id="fTitleZh" class="title-input" type="text" maxlength="160" placeholder="输入中文标题..." />
            <div class="inline-tag-row">
              <div class="field">
                <label for="fTagZh">中文徽章</label>
                <input id="fTagZh" class="input" type="text" maxlength="32" placeholder="插件市场 / 公告" />
              </div>
              <div class="field">
                <label for="fSummaryZh">卡片两行摘要</label>
                <textarea id="fSummaryZh" class="summary-box" maxlength="400" placeholder="主页卡片展示的简要描述..."></textarea>
              </div>
            </div>
            <div class="field">
              <label for="fBodyZh">详情正文（Markdown）</label>
              <textarea id="fBodyZh" class="body-box" maxlength="20000" placeholder="## 本期亮点&#10;- 条目说明"></textarea>
              <div id="fBodyZhPreview" class="md-preview hidden"></div>
            </div>
          </div>

          <div id="langEnFields" class="hidden">
            <input id="fTitle" class="title-input" type="text" maxlength="160" placeholder="Enter English headline..." />
            <div class="inline-tag-row">
              <div class="field">
                <label for="fTag">Badge</label>
                <input id="fTag" class="input" type="text" maxlength="32" placeholder="Market / Notice" />
              </div>
              <div class="field">
                <label for="fSummary">Card Summary</label>
                <textarea id="fSummary" class="summary-box" maxlength="400" placeholder="Concise summary for home card..."></textarea>
              </div>
            </div>
            <div class="field">
              <label for="fBody">Article Body (Markdown)</label>
              <textarea id="fBody" class="body-box" maxlength="20000" placeholder="## Highlights&#10;- Key detail"></textarea>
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
            <input id="fCoverUrl" class="input mono" type="text" maxlength="512" placeholder="https://revp-news.lanrhyme.top/assets/..." />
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
          <div class="field" id="fActionTargetField">
            <label for="fActionTarget">目标 (URL 或插件 ID)</label>
            <input id="fActionTarget" class="input mono" type="text" maxlength="512" placeholder="top.lanrhyme.countdown" />
          </div>
          <div class="field" id="fActionLabelZhField">
            <label for="fActionLabelZh">中文按钮文案</label>
            <input id="fActionLabelZh" class="input" type="text" maxlength="48" placeholder="前往查看" />
          </div>
          <div class="field" id="fActionLabelField">
            <label for="fActionLabel">英文按钮文案</label>
            <input id="fActionLabel" class="input" type="text" maxlength="48" placeholder="Open" />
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
              <input id="fMinVer" class="input mono" type="text" maxlength="32" placeholder="1.13.0" />
            </div>
            <div class="field" style="flex: 1; margin-bottom: 0;">
              <label for="fMaxVer">最高版本</label>
              <input id="fMaxVer" class="input mono" type="text" maxlength="32" placeholder="不限" />
            </div>
          </div>
          <div class="field">
            <label for="fId">条目 ID</label>
            <input id="fId" class="input mono" type="text" maxlength="80" />
          </div>
          <div class="field">
            <label for="fPublishedAt">发布时间 (ISO UTC)</label>
            <input id="fPublishedAt" class="input mono" type="text" />
          </div>
        </div>

        <div class="insp-sec" style="display: flex; gap: 8px;">
          <button id="dupItemBtn" type="button" class="btn sm" style="flex: 1;">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect width="14" height="14" x="8" y="8" rx="2"/><path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"/></svg>
            复制副本
          </button>
          <button id="delItemBtn" type="button" class="btn sm danger" style="flex: 1;">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 6h18"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6"/><path d="M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/></svg>
            删除条目
          </button>
        </div>
      </aside>
    </div>

    <nav id="mobileNav" class="mobile-nav" aria-label="工作区导航">
      <button type="button" class="mobile-tab active" data-tab="list">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="8" y1="6" x2="21" y2="6"/><line x1="8" y1="12" x2="21" y2="12"/><line x1="8" y1="18" x2="21" y2="18"/><line x1="3" y1="6" x2="3.01" y2="6"/><line x1="3" y1="12" x2="3.01" y2="12"/><line x1="3" y1="18" x2="3.01" y2="18"/></svg>
        <span>条目</span>
      </button>
      <button type="button" class="mobile-tab" data-tab="edit">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/></svg>
        <span>内容</span>
      </button>
      <button type="button" class="mobile-tab" data-tab="insp">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="21" y1="4" x2="14" y2="4"/><line x1="10" y1="4" x2="3" y2="4"/><line x1="21" y1="12" x2="12" y2="12"/><line x1="8" y1="12" x2="3" y2="12"/><line x1="21" y1="20" x2="16" y2="20"/><line x1="12" y1="20" x2="3" y2="20"/><line x1="14" y1="2" x2="14" y2="6"/><line x1="8" y1="10" x2="8" y2="14"/><line x1="16" y1="18" x2="16" y2="22"/></svg>
        <span>设置</span>
      </button>
    </nav>
  </div>

  <div id="confirmBackdrop" class="menu-backdrop hidden"></div>
  <div id="confirmDialog" class="dialog hidden" role="dialog" aria-modal="true" aria-labelledby="confirmTitle">
    <div id="confirmTitle" class="dialog-title">确认</div>
    <div id="confirmMessage" class="dialog-message"></div>
    <div class="dialog-actions">
      <button id="confirmCancelBtn" type="button" class="btn">取消</button>
      <button id="confirmOkBtn" type="button" class="btn primary">确定</button>
    </div>
  </div>

  <div id="toast" class="toast hidden" role="status" aria-live="polite"></div>

  <script>
    const BOOT = ${bootstrap};
    const $ = (id) => document.getElementById(id);

    let state = { schemaVersion: 1, enabled: true, carouselIntervalMs: 6000, updatedAt: '', items: [] };
    let selectedIdx = -1;
    let dirty = false;
    let editLang = 'zh';
    let mdMode = 'write';
    let filterText = '';
    let baselineSnapshot = '';
    let baselineItems = new Map();
    let confirmResolve = null;
    let importingRelease = false;
    let uploadingCover = false;
    const MOBILE_TABS = ['list', 'edit', 'insp'];

    const isMobileView = () => window.matchMedia('(max-width: 960px)').matches;

    function currentTabFromHash() {
      const tab = location.hash.replace(/^#/, '');
      return MOBILE_TABS.includes(tab) ? tab : 'list';
    }

    function setMobileTab(tab, opts = {}) {
      const changed = document.body.dataset.tab !== tab;
      document.body.dataset.tab = tab;
      document.querySelectorAll('.mobile-tab').forEach((btn) => {
        const active = btn.dataset.tab === tab;
        btn.classList.toggle('active', active);
        btn.setAttribute('aria-pressed', active ? 'true' : 'false');
      });
      if (changed) {
        const workspace = document.querySelector('.workspace');
        if (workspace) workspace.scrollTop = 0;
      }
      if (opts.push && changed && isMobileView()) {
        try {
          history.pushState({ tab }, '', '#' + tab);
        } catch (_) {}
      }
    }

    function setMoreMenu(open) {
      const menu = $('moreMenu');
      if (!menu) return;
      menu.classList.toggle('hidden', !open);
      $('menuBackdrop')?.classList.toggle('hidden', !open);
      $('moreBtn')?.setAttribute('aria-expanded', open ? 'true' : 'false');
    }

    function askConfirm({ title, message, okText = '确定', danger = false }) {
      return new Promise((resolve) => {
        confirmResolve = resolve;
        $('confirmTitle').textContent = title;
        $('confirmMessage').textContent = message;
        $('confirmOkBtn').textContent = okText;
        $('confirmOkBtn').className = 'btn ' + (danger ? 'danger-solid' : 'primary');
        $('confirmBackdrop').classList.remove('hidden');
        $('confirmDialog').classList.remove('hidden');
        $('confirmOkBtn').focus();
      });
    }

    function closeConfirm(result) {
      if (!confirmResolve) return;
      const resolve = confirmResolve;
      confirmResolve = null;
      $('confirmBackdrop').classList.add('hidden');
      $('confirmDialog').classList.add('hidden');
      resolve(result);
    }

    function showToast(msg) {
      const el = $('toast');
      el.textContent = msg;
      el.classList.remove('hidden');
      clearTimeout(showToast._t);
      showToast._t = setTimeout(() => el.classList.add('hidden'), 3200);
    }

    function setDirty(flag) {
      dirty = flag;
      $('syncDot').className = dirty ? 'status-dot dirty' : 'status-dot';
      $('syncLabel').textContent = dirty ? '未保存' : '已同步';
    }

    function stableStringify(value) {
      if (Array.isArray(value)) return '[' + value.map(stableStringify).join(',') + ']';
      if (value && typeof value === 'object') {
        return '{' + Object.keys(value).sort().map((key) => JSON.stringify(key) + ':' + stableStringify(value[key])).join(',') + '}';
      }
      return JSON.stringify(value);
    }

    function snapshotState() {
      return stableStringify({
        enabled: state.enabled !== false,
        carouselIntervalMs: state.carouselIntervalMs,
        items: state.items,
      });
    }

    function markSaved() {
      baselineSnapshot = snapshotState();
      baselineItems = new Map(state.items.map((item) => [item.id, stableStringify(item)]));
      setDirty(false);
    }

    function refreshDirty() {
      setDirty(snapshotState() !== baselineSnapshot);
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
      if (confirmResolve) closeConfirm(false);
      setMoreMenu(false);
      setDirty(false);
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
      $('mFeedLink').href = base + '/feed.json';
      $('purgeBtn').classList.toggle('hidden', !BOOT.canPurgeCache);
      $('mPurgeBtn').classList.toggle('hidden', !BOOT.canPurgeCache);
      $('publishLabel').textContent = BOOT.canDeployPages ? '保存并发布' : '保存变更';
      setMobileTab(isMobileView() ? currentTabFromHash() : 'list');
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
        const savedItem = baselineItems.get(item.id);
        const changedItem = !baselineItems.has(item.id) || savedItem !== stableStringify(item);
        stText.textContent = st.label + (item.pinned ? ' · 置顶' : '') + (changedItem ? ' · 已修改' : '');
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

    function selectItem(idx, opts = {}) {
      selectedIdx = idx;
      renderList();
      renderEditor();
      if (isMobileView()) setMobileTab('edit', { push: opts.pushTab !== false });
    }

    function updateActionFields() {
      const type = $('fActionType').value;
      const needsTarget = type === 'url' || type === 'plugin_market';
      $('fActionTargetField').classList.toggle('hidden', !needsTarget);
      $('fActionTarget').placeholder = type === 'url' ? 'https://example.com/…' : 'top.lanrhyme.countdown';
      const hasAction = type !== 'none';
      $('fActionLabelZhField').classList.toggle('hidden', !hasAction);
      $('fActionLabelField').classList.toggle('hidden', !hasAction);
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
      updateActionFields();
      updateCoverPreview();
      updateLangAndMdMode();
    }

    function syncFormToItem() {
      const item = state.items[selectedIdx];
      if (!item) return;
      item.published = $('fPublished').checked;
      item.pinned = $('fPinned').checked;
      item.priority = Number($('fPriority').value || 0);
      item.id = $('fId').value.trim();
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
      updateActionFields();
      refreshDirty();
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
      editLang = 'zh';
      refreshDirty();
      selectItem(0);
      setTimeout(() => {
        const el = $('fTitleZh');
        if (el) el.focus();
      }, 60);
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
      refreshDirty();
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
      refreshDirty();
    });
    $('carouselMs').addEventListener('input', () => {
      state.carouselIntervalMs = Number($('carouselMs').value || 6000);
      refreshDirty();
    });
    $('carouselMs').addEventListener('change', () => {
      const value = Number($('carouselMs').value);
      if (!Number.isFinite(value)) return;
      const clamped = Math.max(2500, Math.min(30000, Math.round(value)));
      if (clamped !== value) {
        state.carouselIntervalMs = clamped;
        $('carouselMs').value = clamped;
        refreshDirty();
        showToast('轮播间隔需在 2500–30000 毫秒之间，已自动调整');
      }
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
      refreshDirty();
      selectItem(selectedIdx + 1);
    };

    $('delItemBtn').onclick = async () => {
      if (selectedIdx < 0) return;
      const item = state.items[selectedIdx];
      const name = item?.titleZh || item?.title || item?.id || '这条资讯';
      const ok = await askConfirm({
        title: '删除条目',
        message: '确定删除「' + name + '」吗？保存变更后才会正式生效。',
        okText: '删除',
        danger: true,
      });
      if (!ok) return;
      state.items.splice(selectedIdx, 1);
      selectedIdx = state.items.length ? Math.min(selectedIdx, state.items.length - 1) : -1;
      refreshDirty();
      renderList();
      renderEditor();
      if (isMobileView()) setMobileTab('list', { push: true });
    };

    $('clearCoverBtn').onclick = () => {
      $('fCoverUrl').value = '';
      updateCoverPreview();
      syncFormToItem();
    };

    $('coverFile').onchange = async (e) => {
      const file = e.target.files?.[0];
      if (!file) return;
      uploadingCover = true;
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
        uploadingCover = false;
        e.target.value = '';
      }
    };

    async function importFromGitHub() {
      if (importingRelease) return;
      importingRelease = true;
      try {
        showToast('正在拉取最新 GitHub Release...');
        const data = await api('/api/import-github', { method: 'POST' });
        if (data.item) {
          state.items.unshift(data.item);
          refreshDirty();
          selectItem(0);
          showToast('已生成版本草稿');
        } else {
          showToast('没有可导入的 Release 条目');
        }
      } catch (err) {
        showToast(err.message || '导入失败');
      } finally {
        importingRelease = false;
      }
    }

    async function purgeCache() {
      try {
        const res = await api('/api/purge', { method: 'POST' });
        showToast(res.purge?.ok ? 'CDN 缓存已刷新' : ('未刷新: ' + (res.purge?.reason || '失败')));
      } catch (err) {
        showToast(err.message || '刷新失败');
      }
    }

    async function logoutAdmin() {
      if (dirty) {
        const ok = await askConfirm({
          title: '退出登录',
          message: '有未保存的更改，退出后这些修改会丢失。',
          okText: '退出',
          danger: true,
        });
        if (!ok) return;
      }
      try {
        await fetch('/api/logout', { method: 'POST', credentials: 'same-origin' });
        showLogin();
      } catch (_) {
        showToast('退出失败，请检查网络后重试');
      }
    }

    function bindAction(desktopId, mobileId, handler) {
      $(desktopId).onclick = handler;
      const mobileBtn = $(mobileId);
      if (mobileBtn) mobileBtn.onclick = () => { setMoreMenu(false); handler(); };
    }

    bindAction('importGhBtn', 'mImportGhBtn', importFromGitHub);
    bindAction('purgeBtn', 'mPurgeBtn', purgeCache);
    bindAction('logoutBtn', 'mLogoutBtn', logoutAdmin);

    function validateState() {
      const interval = Number(state.carouselIntervalMs);
      if (!Number.isFinite(interval) || interval < 2500 || interval > 30000) {
        return { tab: 'list', fieldId: 'carouselMs', message: '轮播间隔需在 2500–30000 毫秒之间' };
      }
      const seen = new Set();
      for (let i = 0; i < state.items.length; i += 1) {
        const item = state.items[i];
        const id = String(item.id || '').trim();
        if (!id) return { index: i, tab: 'insp', fieldId: 'fId', message: '有条目缺少 ID，请补上条目 ID' };
        if (!/^[a-z0-9._-]+$/.test(id)) return { index: i, tab: 'insp', fieldId: 'fId', message: '条目 ID「' + id + '」只能包含小写字母、数字、点、下划线和短横线' };
        if (seen.has(id)) return { index: i, tab: 'insp', fieldId: 'fId', message: '条目 ID 重复：' + id };
        seen.add(id);
        if (!String(item.titleZh || '').trim() && !String(item.title || '').trim()) {
          return { index: i, tab: 'edit', fieldId: 'fTitleZh', editLang: 'zh', message: '有条目缺少标题（中文和英文至少填一个）' };
        }
        if (item.startsAt && item.endsAt && Date.parse(item.endsAt) <= Date.parse(item.startsAt)) {
          return { index: i, tab: 'insp', fieldId: 'fEndsAt', message: '自动过期时间需要晚于生效开始时间' };
        }
        if (item.action?.type === 'url' && !item.action.target) {
          return { index: i, tab: 'insp', fieldId: 'fActionTarget', message: '“打开网页链接”动作需要填写目标 URL' };
        }
      }
      return null;
    }

    function jumpToIssue(issue) {
      if (typeof issue.index === 'number') {
        if (issue.editLang) editLang = issue.editLang;
        selectItem(issue.index, { pushTab: false });
        if ((issue.tab === 'insp' || issue.tab === 'list') && isMobileView()) {
          setMobileTab(issue.tab, { push: false });
        }
      } else if (issue.tab && isMobileView()) {
        setMobileTab(issue.tab, { push: false });
      }
      const field = issue.fieldId ? $(issue.fieldId) : null;
      if (field) {
        field.focus({ preventScroll: true });
        field.scrollIntoView({ block: 'center', behavior: 'smooth' });
      }
      showToast(issue.message);
    }

    $('publishBtn').onclick = async () => {
      if (uploadingCover) {
        showToast('封面图还在上传，请稍候再保存');
        return;
      }
      const issue = validateState();
      if (issue) {
        jumpToIssue(issue);
        return;
      }
      const currentId = selectedIdx >= 0 ? state.items[selectedIdx]?.id : null;
      const btn = $('publishBtn');
      const label = $('publishLabel');
      btn.disabled = true;
      label.textContent = '保存中…';
      try {
        const res = await api('/api/state', {
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(state),
        });
        state = res.state;
        const nextIdx = currentId ? state.items.findIndex((item) => item.id === currentId) : -1;
        selectedIdx = nextIdx >= 0 ? nextIdx : (state.items.length ? 0 : -1);
        markSaved();
        renderList();
        renderEditor();
        const synced = Boolean(res.pagesDeploy?.ok);
        showToast('已保存，' + res.publishedCount + ' 条生效' + (synced ? '，已同步公网静态端' : '；公网静态端尚未同步'));
      } catch (err) {
        showToast(err.message || '保存失败');
      } finally {
        btn.disabled = false;
        label.textContent = BOOT.canDeployPages ? '保存并发布' : '保存变更';
      }
    };

    $('moreBtn').onclick = (e) => {
      e.stopPropagation();
      setMoreMenu($('moreMenu').classList.contains('hidden'));
    };

    document.addEventListener('click', (e) => {
      if (!e.target.closest('#moreMenu') && !e.target.closest('#moreBtn')) setMoreMenu(false);
    });

    $('mobileNav').addEventListener('click', (e) => {
      const btn = e.target.closest('.mobile-tab');
      if (btn) setMobileTab(btn.dataset.tab, { push: true });
    });

    $('confirmOkBtn').onclick = () => closeConfirm(true);
    $('confirmCancelBtn').onclick = () => closeConfirm(false);
    $('confirmBackdrop').onclick = () => closeConfirm(false);

    $('toast').addEventListener('click', () => $('toast').classList.add('hidden'));

    window.addEventListener('popstate', () => {
      if (!isMobileView()) return;
      if (confirmResolve) closeConfirm(false);
      setMoreMenu(false);
      setMobileTab(currentTabFromHash(), { push: false });
    });

    window.addEventListener('beforeunload', (e) => {
      if (!dirty) return;
      e.preventDefault();
      e.returnValue = '';
    });

    document.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') {
        if (confirmResolve) {
          closeConfirm(false);
          return;
        }
        setMoreMenu(false);
        return;
      }
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 's') {
        if ($('appView').classList.contains('hidden') || confirmResolve) return;
        e.preventDefault();
        $('publishBtn').click();
      }
    });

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
      markSaved();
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
