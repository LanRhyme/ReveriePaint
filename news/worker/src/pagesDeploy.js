// SPDX-License-Identifier: GPL-3.0-or-later
// Direct Upload static bundle (feed.json + assets/* + _headers) to Cloudflare Pages.

import { blake3Hex } from './blake3.js';

const CF_API = 'https://api.cloudflare.com/client/v4';

function utf8ToBase64(str) {
  const bytes = new TextEncoder().encode(str);
  let bin = '';
  for (let i = 0; i < bytes.length; i++) {
    bin += String.fromCharCode(bytes[i]);
  }
  return btoa(bin);
}

/**
 * 与 Wrangler hashFile 保持一致:
 * blake3(base64Contents + extensionWithoutDot).slice(0, 32)
 */
export function computePagesAssetHash(base64Contents, path) {
  const lastSlash = path.lastIndexOf('/');
  const filename = lastSlash >= 0 ? path.slice(lastSlash + 1) : path;
  const dot = filename.lastIndexOf('.');
  const ext = dot > 0 ? filename.slice(dot + 1) : '';
  return blake3Hex(`${base64Contents}${ext}`).slice(0, 32);
}

export function buildStaticBundleFiles(feedJsonString, assetsRows, cacheSeconds = 300) {
  const safeCacheSec = Math.max(30, Number(cacheSeconds) || 300);
  const headersContent = [
    '/feed.json',
    '  Access-Control-Allow-Origin: *',
    `  Cache-Control: public, max-age=60, s-maxage=${safeCacheSec}, stale-while-revalidate=600`,
    '/assets/*',
    '  Access-Control-Allow-Origin: *',
    '  Cache-Control: public, max-age=31536000, immutable',
    '',
  ].join('\n');

  const files = [
    {
      path: '/feed.json',
      contentType: 'application/json; charset=utf-8',
      base64: utf8ToBase64(feedJsonString),
    },
    {
      path: '/_headers',
      contentType: 'text/plain; charset=utf-8',
      base64: utf8ToBase64(headersContent),
    },
  ];

  for (const row of assetsRows || []) {
    const cleanKey = String(row.key || '').replace(/^\/+/, '');
    if (!cleanKey) continue;
    files.push({
      path: `/${cleanKey}`,
      contentType: row.content_type || 'application/octet-stream',
      base64: row.data_base64,
    });
  }

  return files.map((f) => ({
    ...f,
    hash: computePagesAssetHash(f.base64, f.path),
  }));
}

async function cfApiJson(url, opts) {
  const resp = await fetch(url, opts);
  const json = await resp.json().catch(() => ({}));
  if (!resp.ok || json?.success === false) {
    const msg = json?.errors?.[0]?.message || `Cloudflare API HTTP ${resp.status}`;
    throw new Error(msg);
  }
  return json.result;
}

export async function deployToPagesDirect(env, feedJsonString, assetsRows) {
  const apiToken = String(env?.CF_API_TOKEN || '').trim();
  const accountId = String(env?.CF_ACCOUNT_ID || '').trim();
  const projectName = String(env?.PAGES_PROJECT_NAME || 'reveriepaint-news').trim();
  if (!apiToken || !accountId || !projectName) {
    return { attempted: false, ok: false, reason: 'cf_api_token_not_configured' };
  }

  try {
    const prepared = buildStaticBundleFiles(
      feedJsonString,
      assetsRows,
      env?.DEFAULT_CACHE_SECONDS,
    );

    const tokenRes = await cfApiJson(
      `${CF_API}/accounts/${accountId}/pages/projects/${projectName}/upload-token`,
      { headers: { Authorization: `Bearer ${apiToken}` } },
    );
    const jwt = tokenRes?.jwt;
    if (!jwt) throw new Error('Missing Pages upload JWT');

    const hashes = prepared.map((f) => f.hash);
    const missing = await cfApiJson(`${CF_API}/pages/assets/check-missing`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${jwt}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ hashes }),
    });

    const missingSet = new Set(Array.isArray(missing) ? missing : []);
    const toUpload = prepared.filter((f) => missingSet.has(f.hash));
    if (toUpload.length > 0) {
      const uploadBody = toUpload.map((f) => ({
        key: f.hash,
        value: f.base64,
        metadata: { contentType: f.contentType },
        base64: true,
      }));
      await cfApiJson(`${CF_API}/pages/assets/upload`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${jwt}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify(uploadBody),
      });
    }

    await cfApiJson(`${CF_API}/pages/assets/upsert-hashes`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${jwt}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ hashes }),
    });

    const manifest = {};
    for (const f of prepared) {
      if (f.path === '/_headers') continue;
      manifest[f.path] = f.hash;
    }

    const headersFile = prepared.find((f) => f.path === '/_headers');
    const form = new FormData();
    form.append('manifest', JSON.stringify(manifest));
    if (headersFile) {
      const hdrBytes = Uint8Array.from(atob(headersFile.base64), (c) => c.charCodeAt(0));
      form.append('_headers', new Blob([hdrBytes], { type: 'text/plain' }), '_headers');
    }

    const deployment = await cfApiJson(
      `${CF_API}/accounts/${accountId}/pages/projects/${projectName}/deployments`,
      {
        method: 'POST',
        headers: { Authorization: `Bearer ${apiToken}` },
        body: form,
      },
    );

    return {
      attempted: true,
      ok: true,
      url: deployment?.url || `https://${projectName}.pages.dev`,
      id: deployment?.id || null,
    };
  } catch (err) {
    return {
      attempted: true,
      ok: false,
      reason: String(err?.message || err),
    };
  }
}
