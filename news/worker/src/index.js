// SPDX-License-Identifier: GPL-3.0-or-later

import { renderAdminHtml } from './adminHtml.js';
import {
  ALLOWED_IMAGE_EXTS,
  ASSETS_PREFIX,
  FEED_KEY,
  MAX_IMAGE_BYTES,
  compilePublicFeed,
  constantTimeEqual,
  defaultState,
  normalizeState,
  parseGitHubRelease,
  purgeCdnCache,
  signSessionToken,
  verifySessionToken,
} from './newsCore.js';
import { deployToPagesDirect } from './pagesDeploy.js';

const SESSION_COOKIE = 'revp_news_session';
const SESSION_TTL_SEC = 7 * 24 * 3600;

function jsonResponse(data, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'no-store',
      ...extraHeaders,
    },
  });
}

function parseCookies(cookieHeader) {
  const map = {};
  if (!cookieHeader) return map;
  for (const part of cookieHeader.split(';')) {
    const idx = part.indexOf('=');
    if (idx <= 0) continue;
    const key = part.slice(0, idx).trim();
    const val = part.slice(idx + 1).trim();
    if (key) map[key] = decodeURIComponent(val);
  }
  return map;
}

function getSessionSecret(env) {
  if (env?.SESSION_SECRET && String(env.SESSION_SECRET).trim()) {
    return String(env.SESSION_SECRET).trim();
  }
  const adminToken = String(env?.ADMIN_TOKEN || '').trim();
  return adminToken ? `revp-news-session::${adminToken}` : '';
}

async function isAuthenticated(request, env) {
  const adminToken = String(env?.ADMIN_TOKEN || '').trim();
  if (!adminToken) return false;

  const headerToken = request.headers.get('X-Admin-Token') || '';
  if (headerToken && constantTimeEqual(headerToken, adminToken)) return true;

  const auth = request.headers.get('Authorization') || '';
  if (auth.startsWith('Bearer ')) {
    const bearer = auth.slice(7).trim();
    if (bearer && constantTimeEqual(bearer, adminToken)) return true;
  }

  const cookies = parseCookies(request.headers.get('Cookie'));
  const sessionCookie = cookies[SESSION_COOKIE];
  if (!sessionCookie) return false;
  return verifySessionToken(getSessionSecret(env), sessionCookie);
}

async function readAdminState(db) {
  const row = await db.prepare('SELECT json, updated_at FROM admin_state WHERE id = 1').first();
  if (!row?.json) return defaultState();
  try {
    const parsed = JSON.parse(row.json);
    return normalizeState(parsed, row.updated_at || parsed?.updatedAt || new Date().toISOString());
  } catch {
    return defaultState();
  }
}

async function saveAdminState(db, state) {
  const json = JSON.stringify(state);
  await db
    .prepare(
      'INSERT INTO admin_state (id, json, updated_at) VALUES (1, ?, ?) ON CONFLICT(id) DO UPDATE SET json = excluded.json, updated_at = excluded.updated_at',
    )
    .bind(json, state.updatedAt)
    .run();
}

async function listAssets(db) {
  const res = await db
    .prepare('SELECT key, content_type, data_base64 FROM news_assets ORDER BY created_at DESC')
    .all();
  return Array.isArray(res?.results) ? res.results : [];
}

function arrayBufferToBase64(buf) {
  const bytes = new Uint8Array(buf);
  let bin = '';
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    bin += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
  }
  return btoa(bin);
}

function base64ToUint8Array(b64) {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) {
    out[i] = bin.charCodeAt(i);
  }
  return out;
}

function buildCookieHeader(token, isHttps, maxAge) {
  const attrs = [
    `${SESSION_COOKIE}=${encodeURIComponent(token)}`,
    'Path=/',
    'HttpOnly',
    'SameSite=Lax',
    `Max-Age=${maxAge}`,
  ];
  if (isHttps) attrs.push('Secure');
  return attrs.join('; ');
}

function publicFeedUrl(request, env) {
  const base = String(env?.PUBLIC_BASE_URL || '').trim().replace(/\/+$/, '');
  if (base) return `${base}/${FEED_KEY}`;
  return `${new URL(request.url).origin}/${FEED_KEY}`;
}

function publicAssetUrl(request, env, key) {
  const base = String(env?.PUBLIC_BASE_URL || '').trim().replace(/\/+$/, '');
  if (base) return `${base}/${key}`;
  return `${new URL(request.url).origin}/${key}`;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method.toUpperCase();
    const isRead = method === 'GET' || method === 'HEAD';
    const isHttps = url.protocol === 'https:';
    const db = env?.DB;
    const hasPagesDeployToken = Boolean(
      String(env?.CF_API_TOKEN || '').trim() &&
        String(env?.CF_ACCOUNT_ID || '').trim() &&
        String(env?.PAGES_PROJECT_NAME || '').trim(),
    );

    if (isRead && path === '/api/health') {
      return jsonResponse({
        ok: true,
        hasDatabase: Boolean(db),
        hasAdminToken: Boolean(String(env?.ADMIN_TOKEN || '').trim()),
        canDeployPages: hasPagesDeployToken,
        canPurgeCache: Boolean(String(env?.CF_ZONE_ID || '').trim() && String(env?.CF_PURGE_TOKEN || '').trim()),
        publicBaseUrl: String(env?.PUBLIC_BASE_URL || '').trim(),
        pagesProject: String(env?.PAGES_PROJECT_NAME || '').trim(),
      });
    }

    // 公开只读预览入口 (本地 dev-server 联调 / 控制台预览；正式客户端读 Pages 自定义域)
    if (isRead && path === `/${FEED_KEY}`) {
      if (!db) return jsonResponse({ error: 'D1 DB not bound' }, 500);
      const state = await readAdminState(db);
      const feed = compilePublicFeed(state, state.updatedAt);
      const cacheSec = Math.max(30, Number(env?.DEFAULT_CACHE_SECONDS || 300) || 300);
      return new Response(JSON.stringify(feed), {
        status: 200,
        headers: {
          'Content-Type': 'application/json; charset=utf-8',
          'Cache-Control': `public, max-age=60, s-maxage=${cacheSec}, stale-while-revalidate=600`,
          'Access-Control-Allow-Origin': '*',
        },
      });
    }

    if (isRead && path.startsWith(`/${ASSETS_PREFIX}`)) {
      if (!db) return new Response('Not configured', { status: 500 });
      const key = path.slice(1);
      if (key.includes('..')) return new Response('Bad Request', { status: 400 });
      const row = await db
        .prepare('SELECT content_type, data_base64 FROM news_assets WHERE key = ?')
        .bind(key)
        .first();
      if (!row) return new Response('Not Found', { status: 404 });
      return new Response(base64ToUint8Array(row.data_base64), {
        status: 200,
        headers: {
          'Content-Type': row.content_type || 'application/octet-stream',
          'Cache-Control': 'public, max-age=31536000, immutable',
          'Access-Control-Allow-Origin': '*',
        },
      });
    }

    if (isRead && (path === '/' || path === '/admin')) {
      const html = renderAdminHtml({
        publicBaseUrl: String(env?.PUBLIC_BASE_URL || '').trim(),
        githubRepo: String(env?.GITHUB_REPO || 'LanRhyme/ReveriePaint').trim(),
        canPurgeCache: Boolean(String(env?.CF_ZONE_ID || '').trim() && String(env?.CF_PURGE_TOKEN || '').trim()),
        canDeployPages: hasPagesDeployToken,
        hasTokenConfigured: Boolean(String(env?.ADMIN_TOKEN || '').trim()),
      });
      return new Response(html, {
        status: 200,
        headers: {
          'Content-Type': 'text/html; charset=utf-8',
          'Cache-Control': 'no-store',
          'X-Frame-Options': 'DENY',
          'Referrer-Policy': 'same-origin',
        },
      });
    }

    if (method === 'POST' && path === '/api/login') {
      const adminToken = String(env?.ADMIN_TOKEN || '').trim();
      if (!adminToken) return jsonResponse({ error: 'ADMIN_TOKEN not configured' }, 500);
      const body = await request.json().catch(() => ({}));
      const token = String(body?.token || '');
      if (!constantTimeEqual(token, adminToken)) {
        return jsonResponse({ error: '口令错误' }, 401);
      }
      const exp = Math.floor(Date.now() / 1000) + SESSION_TTL_SEC;
      const session = await signSessionToken(getSessionSecret(env), exp);
      return jsonResponse(
        { ok: true },
        200,
        { 'Set-Cookie': buildCookieHeader(session, isHttps, SESSION_TTL_SEC) },
      );
    }

    if (method === 'POST' && path === '/api/logout') {
      return jsonResponse(
        { ok: true },
        200,
        { 'Set-Cookie': buildCookieHeader('', isHttps, 0) },
      );
    }

    if (!(await isAuthenticated(request, env))) {
      return jsonResponse({ error: 'Unauthorized' }, 401);
    }
    if (!db) {
      return jsonResponse({ error: 'D1 DB 未绑定' }, 500);
    }

    if (method === 'GET' && path === '/api/state') {
      const state = await readAdminState(db);
      return jsonResponse({
        ok: true,
        state,
        publicFeedUrl: publicFeedUrl(request, env),
      });
    }

    if (method === 'PUT' && path === '/api/state') {
      const raw = await request.json().catch(() => null);
      if (!raw || typeof raw !== 'object') {
        return jsonResponse({ error: 'Invalid JSON payload' }, 400);
      }
      const nowIso = new Date().toISOString();
      const state = normalizeState(raw, nowIso);
      const feed = compilePublicFeed(state, nowIso);

      await saveAdminState(db, state);
      const assets = await listAssets(db);
      const pagesDeploy = await deployToPagesDirect(env, JSON.stringify(feed), assets);
      const purge = await purgeCdnCache(env, [publicFeedUrl(request, env)]);

      return jsonResponse({
        ok: true,
        state,
        publishedCount: feed.items.length,
        pagesDeploy,
        purge,
      });
    }

    if (method === 'GET' && path === '/api/bundle') {
      const state = await readAdminState(db);
      const feed = compilePublicFeed(state, state.updatedAt);
      const assets = await listAssets(db);
      return jsonResponse({
        ok: true,
        feed,
        assets,
        cacheSeconds: Math.max(30, Number(env?.DEFAULT_CACHE_SECONDS || 300) || 300),
      });
    }

    if (method === 'POST' && path === '/api/upload') {
      const formData = await request.formData().catch(() => null);
      const file = formData?.get('file');
      if (!file || typeof file.arrayBuffer !== 'function') {
        return jsonResponse({ error: '缺少上传文件 file' }, 400);
      }
      const ext = ALLOWED_IMAGE_EXTS[(file.type || '').toLowerCase()];
      if (!ext) {
        return jsonResponse({ error: '仅支持 PNG / JPG / WEBP / GIF 图片' }, 400);
      }
      const bytes = await file.arrayBuffer();
      if (bytes.byteLength === 0 || bytes.byteLength > MAX_IMAGE_BYTES) {
        return jsonResponse({ error: '图片大小需在 1B ~ 2MB 之间' }, 400);
      }
      const rand = crypto.randomUUID().slice(0, 8);
      const key = `${ASSETS_PREFIX}${Date.now().toString(36)}-${rand}.${ext}`;
      const b64 = arrayBufferToBase64(bytes);
      await db
        .prepare(
          'INSERT INTO news_assets (key, content_type, data_base64, size_bytes, created_at) VALUES (?, ?, ?, ?, ?)',
        )
        .bind(key, file.type.toLowerCase(), b64, bytes.byteLength, new Date().toISOString())
        .run();

      return jsonResponse({
        ok: true,
        key,
        url: publicAssetUrl(request, env, key),
      });
    }

    if (method === 'POST' && path === '/api/import-github') {
      const repo = String(env?.GITHUB_REPO || 'LanRhyme/ReveriePaint').trim();
      const resp = await fetch(`https://api.github.com/repos/${repo}/releases/latest`, {
        headers: {
          Accept: 'application/vnd.github+json',
          'User-Agent': 'ReveriePaint-News-Admin',
        },
      });
      if (!resp.ok) {
        return jsonResponse({ error: `GitHub API 返回 ${resp.status}` }, 502);
      }
      const release = await resp.json();
      const item = parseGitHubRelease(release);
      return jsonResponse({ ok: true, item });
    }

    if (method === 'POST' && path === '/api/purge') {
      const purge = await purgeCdnCache(env, [publicFeedUrl(request, env)]);
      return jsonResponse({ ok: true, purge });
    }

    return jsonResponse({ error: 'Not Found' }, 404);
  },
};
