#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
//
// 从已部署的 Worker (/api/bundle) 拉取 feed.json 与 assets/* 到本地临时目录,
// 并调用已登录的 wrangler pages deploy 推送至 Cloudflare Pages (无需 CF_API_TOKEN)。
//
// 用法:
//   ADMIN_TOKEN=<你的口令> node news/worker/sync-pages.mjs

import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..', '..');
const adminBase = (process.env.ADMIN_URL || 'https://revp-news-admin.lanrhyme.top').replace(/\/+$/, '');
const adminToken = (process.env.ADMIN_TOKEN || '').trim();
const projectName = (process.env.PAGES_PROJECT_NAME || 'reveriepaint-news').trim();
const outDir = join(here, '.dist-pages');

if (!adminToken) {
  console.error('Missing ADMIN_TOKEN env var');
  process.exit(1);
}

const wranglerCandidates = [
  join(here, 'node_modules/.bin/wrangler'),
  join(repoRoot, 'collab/worker/node_modules/.bin/wrangler'),
  join(repoRoot, 'telemetry/worker/node_modules/.bin/wrangler'),
];
const wranglerBin = wranglerCandidates.find((p) => existsSync(p)) || 'wrangler';

const resp = await fetch(`${adminBase}/api/bundle`, {
  headers: { 'X-Admin-Token': adminToken },
});
if (!resp.ok) {
  console.error(`Failed to fetch bundle from ${adminBase}/api/bundle: HTTP ${resp.status}`);
  process.exit(1);
}
const data = await resp.json();
if (!data?.ok || !data?.feed) {
  console.error('Invalid bundle payload');
  process.exit(1);
}

rmSync(outDir, { recursive: true, force: true });
mkdirSync(outDir, { recursive: true });

writeFileSync(join(outDir, 'feed.json'), JSON.stringify(data.feed), 'utf8');
const cacheSec = Math.max(30, Number(data.cacheSeconds || 300) || 300);
writeFileSync(
  join(outDir, '_headers'),
  [
    '/feed.json',
    '  Access-Control-Allow-Origin: *',
    `  Cache-Control: public, max-age=60, s-maxage=${cacheSec}, stale-while-revalidate=600`,
    '/assets/*',
    '  Access-Control-Allow-Origin: *',
    '  Cache-Control: public, max-age=31536000, immutable',
    '',
  ].join('\n'),
  'utf8',
);

for (const asset of data.assets || []) {
  const rel = String(asset.key || '').replace(/^\/+/, '');
  if (!rel || rel.includes('..')) continue;
  const target = join(outDir, rel);
  mkdirSync(dirname(target), { recursive: true });
  writeFileSync(target, Buffer.from(asset.data_base64, 'base64'));
}

execFileSync(
  wranglerBin,
  ['deploy', '-c', 'wrangler.cdn.toml'],
  { stdio: 'inherit', cwd: here },
);

execFileSync(
  wranglerBin,
  ['pages', 'deploy', '.', '--project-name', projectName, '--branch', 'main', '--commit-dirty=true'],
  { stdio: 'inherit', cwd: outDir },
);
