// SPDX-License-Identifier: GPL-3.0-or-later

export const STATE_KEY = '_admin/state.json';
export const FEED_KEY = 'feed.json';
export const ASSETS_PREFIX = 'assets/';
export const MAX_IMAGE_BYTES = 2 * 1024 * 1024;
export const ALLOWED_IMAGE_EXTS = {
  'image/png': 'png',
  'image/jpeg': 'jpg',
  'image/jpg': 'jpg',
  'image/webp': 'webp',
  'image/gif': 'gif',
};

const VALID_TONES = new Set(['default', 'accent', 'warning']);
const VALID_ACTION_TYPES = new Set([
  'none',
  'url',
  'plugin_market',
  'changelog',
  'check_update',
]);

export function defaultState(nowIso = new Date().toISOString()) {
  return {
    schemaVersion: 1,
    enabled: true,
    carouselIntervalMs: 6000,
    updatedAt: nowIso,
    items: [],
  };
}

function cleanText(val, maxLen = 4000) {
  if (typeof val !== 'string') return '';
  return val.trim().slice(0, maxLen);
}

function cleanOptionalText(val, maxLen = 200) {
  const s = cleanText(val, maxLen);
  return s ? s : null;
}

function cleanIsoOrNull(val) {
  if (typeof val !== 'string') return null;
  const trimmed = val.trim();
  if (!trimmed) return null;
  const ts = Date.parse(trimmed);
  if (!Number.isFinite(ts)) return null;
  return new Date(ts).toISOString();
}

function cleanId(val, fallbackPrefix = 'news') {
  const raw = cleanText(val, 80)
    .toLowerCase()
    .replace(/[^a-z0-9._-]+/g, '-')
    .replace(/^-+|-+$/g, '');
  if (raw) return raw;
  return `${fallbackPrefix}-${Date.now().toString(36)}`;
}

export function normalizeItem(raw, nowIso = new Date().toISOString()) {
  const src = raw && typeof raw === 'object' ? raw : {};
  const tone = VALID_TONES.has(src.tone) ? src.tone : 'default';
  const rawAction = src.action && typeof src.action === 'object' ? src.action : {};
  const actionType = VALID_ACTION_TYPES.has(rawAction.type) ? rawAction.type : 'none';
  const priorityNum = Number(src.priority);

  return {
    id: cleanId(src.id),
    published: Boolean(src.published),
    pinned: Boolean(src.pinned),
    priority: Number.isFinite(priorityNum) ? Math.max(-9999, Math.min(9999, Math.round(priorityNum))) : 0,
    tone,
    publishedAt: cleanIsoOrNull(src.publishedAt) || nowIso,
    startsAt: cleanIsoOrNull(src.startsAt),
    endsAt: cleanIsoOrNull(src.endsAt),
    minAppVersion: cleanOptionalText(src.minAppVersion, 32),
    maxAppVersion: cleanOptionalText(src.maxAppVersion, 32),
    tag: cleanText(src.tag, 32) || 'NEWS',
    tagZh: cleanText(src.tagZh, 32) || '资讯',
    title: cleanText(src.title, 160),
    titleZh: cleanText(src.titleZh, 160),
    summary: cleanText(src.summary, 400),
    summaryZh: cleanText(src.summaryZh, 400),
    body: cleanText(src.body, 20000),
    bodyZh: cleanText(src.bodyZh, 20000),
    coverUrl: cleanOptionalText(src.coverUrl, 512),
    action: {
      type: actionType,
      label: cleanText(rawAction.label, 48),
      labelZh: cleanText(rawAction.labelZh, 48),
      target: cleanOptionalText(rawAction.target, 512),
    },
  };
}

export function sortItems(items) {
  return [...items].sort((a, b) => {
    if (Boolean(a.pinned) !== Boolean(b.pinned)) return a.pinned ? -1 : 1;
    const pa = Number(a.priority || 0);
    const pb = Number(b.priority || 0);
    if (pa !== pb) return pb - pa;
    const ta = Date.parse(a.publishedAt || '') || 0;
    const tb = Date.parse(b.publishedAt || '') || 0;
    return tb - ta;
  });
}

export function normalizeState(raw, nowIso = new Date().toISOString()) {
  const src = raw && typeof raw === 'object' ? raw : {};
  const intervalRaw = Number(src.carouselIntervalMs);
  const carouselIntervalMs = Number.isFinite(intervalRaw)
    ? Math.max(2500, Math.min(30000, Math.round(intervalRaw)))
    : 6000;
  const seenIds = new Set();
  const rawItems = Array.isArray(src.items) ? src.items : [];
  const items = [];
  for (const entry of rawItems) {
    const item = normalizeItem(entry, nowIso);
    if (!item.title && !item.titleZh) continue;
    let uniqueId = item.id;
    let suffix = 2;
    while (seenIds.has(uniqueId)) {
      uniqueId = `${item.id}-${suffix++}`;
    }
    seenIds.add(uniqueId);
    items.push({ ...item, id: uniqueId });
  }
  return {
    schemaVersion: 1,
    enabled: src.enabled !== false,
    carouselIntervalMs,
    updatedAt: nowIso,
    items: sortItems(items),
  };
}

/**
 * 编译面向公开 R2 CDN 的 feed.json。
 * - 草稿 (published !== true) 不会进入 feed.json，避免未发布内容泄露
 * - 未开始/已定时条目保留 startsAt/endsAt，客户端按当前时间精确生效与退场
 */
export function compilePublicFeed(state, nowIso = new Date().toISOString()) {
  const normalized = normalizeState(state, nowIso);
  const publicItems = normalized.items
    .filter((item) => item.published)
    .map((item) => ({
      id: item.id,
      publishedAt: item.publishedAt,
      startsAt: item.startsAt,
      endsAt: item.endsAt,
      pinned: item.pinned,
      priority: item.priority,
      tone: item.tone,
      minAppVersion: item.minAppVersion,
      maxAppVersion: item.maxAppVersion,
      tag: item.tag,
      tagZh: item.tagZh,
      title: item.title,
      titleZh: item.titleZh,
      summary: item.summary,
      summaryZh: item.summaryZh,
      body: item.body,
      bodyZh: item.bodyZh,
      coverUrl: item.coverUrl,
      action: item.action,
    }));

  return {
    schemaVersion: 1,
    enabled: normalized.enabled,
    updatedAt: normalized.updatedAt,
    carouselIntervalMs: normalized.carouselIntervalMs,
    items: publicItems,
  };
}

function extractLanguageSection(markdown, targetLang) {
  if (!markdown) return '';
  const enHeader = /^##\s+(?:English|EN)\s*$/im;
  const zhHeader = /^##\s+(?:简体中文|中文|Chinese|ZH)\s*$/im;
  const enMatch = enHeader.exec(markdown);
  const zhMatch = zhHeader.exec(markdown);
  if (!enMatch && !zhMatch) return markdown.trim();

  const markers = [];
  if (enMatch) markers.push({ lang: 'en', index: enMatch.index, end: enMatch.index + enMatch[0].length });
  if (zhMatch) markers.push({ lang: 'zh', index: zhMatch.index, end: zhMatch.index + zhMatch[0].length });
  markers.sort((a, b) => a.index - b.index);

  const chosenIdx = markers.findIndex((m) => m.lang === targetLang);
  if (chosenIdx < 0) return markdown.trim();
  const start = markers[chosenIdx].end;
  const end = chosenIdx + 1 < markers.length ? markers[chosenIdx + 1].index : markdown.length;
  return markdown.slice(start, end).trim();
}

function summarizeMarkdown(md) {
  if (!md) return '';
  const bullets = md
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line.startsWith('- ') || line.startsWith('* '))
    .map((line) =>
      line
        .slice(2)
        .replace(/\*\*([^*]+)\*\*/g, '$1')
        .replace(/`([^`]+)`/g, '$1')
        .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
        .trim(),
    )
    .filter(Boolean)
    .slice(0, 3);
  if (bullets.length > 0) return bullets.join(' · ').slice(0, 260);
  return md
    .replace(/#+\s*/g, '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 220);
}

export function parseGitHubRelease(releaseJson, nowIso = new Date().toISOString()) {
  const tagName = cleanText(releaseJson?.tag_name || releaseJson?.name || 'v1.0.0', 64);
  const htmlUrl = cleanOptionalText(releaseJson?.html_url, 512);
  const rawBody = typeof releaseJson?.body === 'string' ? releaseJson.body : '';
  const enBody = extractLanguageSection(rawBody, 'en');
  const zhBody = extractLanguageSection(rawBody, 'zh');

  return normalizeItem(
    {
      id: `release-${tagName}`,
      published: false,
      pinned: true,
      priority: 90,
      tone: 'accent',
      publishedAt: cleanIsoOrNull(releaseJson?.published_at) || nowIso,
      tag: 'Release',
      tagZh: '版本更新',
      title: `ReveriePaint ${tagName} Released`,
      titleZh: `ReveriePaint ${tagName} 发布`,
      summary: summarizeMarkdown(enBody),
      summaryZh: summarizeMarkdown(zhBody),
      body: enBody,
      bodyZh: zhBody,
      action: htmlUrl
        ? {
            type: 'url',
            label: 'View Release',
            labelZh: '查看发布页',
            target: htmlUrl,
          }
        : { type: 'changelog', label: 'Changelog', labelZh: '更新日志', target: null },
    },
    nowIso,
  );
}

export function constantTimeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  const enc = new TextEncoder();
  const ba = enc.encode(a);
  const bb = enc.encode(b);
  if (ba.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ba.length; i++) {
    diff |= ba[i] ^ bb[i];
  }
  return diff === 0;
}

async function importHmacKey(secret) {
  const enc = new TextEncoder();
  return crypto.subtle.importKey(
    'raw',
    enc.encode(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign'],
  );
}

function toBase64Url(bytes) {
  let bin = '';
  for (let i = 0; i < bytes.length; i++) {
    bin += String.fromCharCode(bytes[i]);
  }
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export async function signSessionToken(secret, expEpochSec) {
  const payload = `${expEpochSec}`;
  const key = await importHmacKey(secret);
  const sig = await crypto.subtle.sign('HMAC', key, new TextEncoder().encode(payload));
  return `${payload}.${toBase64Url(new Uint8Array(sig))}`;
}

export async function verifySessionToken(secret, token, nowSec = Math.floor(Date.now() / 1000)) {
  if (typeof token !== 'string' || !secret) return false;
  const parts = token.split('.');
  if (parts.length !== 2) return false;
  const exp = Number(parts[0]);
  if (!Number.isFinite(exp) || exp <= nowSec) return false;
  const expected = await signSessionToken(secret, exp);
  return constantTimeEqual(token, expected);
}

export async function purgeCdnCache(env, urls) {
  const zoneId = cleanText(env?.CF_ZONE_ID, 128);
  const purgeToken = cleanText(env?.CF_PURGE_TOKEN, 256);
  if (!zoneId || !purgeToken || !Array.isArray(urls) || urls.length === 0) {
    return { attempted: false, ok: false, reason: 'not_configured' };
  }
  try {
    const resp = await fetch(`https://api.cloudflare.com/client/v4/zones/${zoneId}/purge_cache`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${purgeToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ files: urls }),
    });
    const data = await resp.json().catch(() => ({}));
    return { attempted: true, ok: Boolean(resp.ok && data?.success), status: resp.status };
  } catch (err) {
    return { attempted: true, ok: false, reason: String(err) };
  }
}
