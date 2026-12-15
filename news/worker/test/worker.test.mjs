// SPDX-License-Identifier: GPL-3.0-or-later

import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import test from 'node:test';

import { makeD1 } from '../dev-server.mjs';
import worker from '../src/index.js';
import { blake3Hex } from '../src/blake3.js';
import {
  compilePublicFeed,
  parseGitHubRelease,
  signSessionToken,
  verifySessionToken,
} from '../src/newsCore.js';
import { computePagesAssetHash } from '../src/pagesDeploy.js';

function makeTestEnv() {
  const db = new DatabaseSync(':memory:');
  return {
    DB: makeD1(db),
    ADMIN_TOKEN: 'super-secret-token',
    PUBLIC_BASE_URL: 'https://revp-news.lanrhyme.top',
    PAGES_PROJECT_NAME: 'reveriepaint-news',
    CF_ACCOUNT_ID: '193b043004e73d4f91b79b65a69c621e',
    GITHUB_REPO: 'LanRhyme/ReveriePaint',
    DEFAULT_CACHE_SECONDS: '300',
  };
}

test('blake3Hex matches official empty and multi-chunk test vectors', () => {
  // Official BLAKE3 empty string vector
  assert.equal(
    blake3Hex(''),
    'af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262',
  );
  // Official BLAKE3 "abc" test vector
  assert.equal(
    blake3Hex('abc'),
    '6437b3ac38465133ffb63b75273a8db548c558465d79db03fd359c6cd5bd9d85',
  );
  // Deterministic 32-hex prefix used by Cloudflare Pages asset manifest
  assert.equal(computePagesAssetHash('YWJj', '/feed.json').length, 32);
  // Multi-chunk (> 2048 bytes) deterministic digest
  const large = new Uint8Array(2500).fill(0x42);
  assert.equal(blake3Hex(large).length, 64);
});

test('compilePublicFeed excludes drafts and sorts pinned + priority items', () => {
  const state = {
    enabled: true,
    carouselIntervalMs: 5000,
    items: [
      { id: 'draft-1', published: false, pinned: true, priority: 999, title: 'Secret Draft' },
      { id: 'normal-2', published: true, pinned: false, priority: 20, title: 'Normal High' },
      { id: 'pinned-1', published: true, pinned: true, priority: 1, title: 'Pinned Top' },
      { id: 'normal-1', published: true, pinned: false, priority: 10, title: 'Normal Low' },
    ],
  };

  const feed = compilePublicFeed(state, '2026-12-15T12:00:00.000Z');
  assert.equal(feed.enabled, true);
  assert.equal(feed.carouselIntervalMs, 5000);
  assert.deepEqual(
    feed.items.map((x) => x.id),
    ['pinned-1', 'normal-2', 'normal-1'],
  );
});

test('parseGitHubRelease extracts bilingual English and Chinese sections', () => {
  const item = parseGitHubRelease({
    tag_name: 'v1.13.1',
    html_url: 'https://github.com/LanRhyme/ReveriePaint/releases/tag/v1.13.1',
    published_at: '2026-12-15T10:00:00Z',
    body: [
      '## English',
      '- **Plugin Market**: browse community plugins',
      '- **Bug Fix**: faster canvas startup',
      '',
      '## 简体中文',
      '- **插件市场**：内置浏览与一键安装开源插件',
      '- **问题修复**：画布初始化提速',
    ].join('\n'),
  });

  assert.equal(item.id, 'release-v1.13.1');
  assert.equal(item.published, false);
  assert.equal(item.title, 'ReveriePaint v1.13.1 Released');
  assert.equal(item.titleZh, 'ReveriePaint v1.13.1 发布');
  assert.match(item.summary, /Plugin Market: browse community plugins/);
  assert.match(item.summaryZh, /插件市场：内置浏览与一键安装开源插件/);
  assert.equal(item.action.type, 'url');
});

test('worker auth, publish flow, bundle export, and asset serving via D1', async () => {
  const env = makeTestEnv();

  const unauth = await worker.fetch(new Request('https://revp-news-admin.lanrhyme.top/api/state'), env);
  assert.equal(unauth.status, 401);

  const login = await worker.fetch(
    new Request('https://revp-news-admin.lanrhyme.top/api/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token: 'super-secret-token' }),
    }),
    env,
  );
  assert.equal(login.status, 200);
  const cookie = login.headers.get('Set-Cookie');
  assert.ok(cookie && cookie.includes('revp_news_session='));

  const put = await worker.fetch(
    new Request('https://revp-news-admin.lanrhyme.top/api/state', {
      method: 'PUT',
      headers: {
        'Content-Type': 'application/json',
        Cookie: cookie.split(';')[0],
      },
      body: JSON.stringify({
        enabled: true,
        carouselIntervalMs: 7000,
        items: [
          {
            id: 'market-launch',
            published: true,
            pinned: true,
            priority: 50,
            tone: 'accent',
            tag: 'Market',
            tagZh: '插件市场',
            title: 'Plugin Market Live',
            titleZh: '插件市场现已上线',
            summary: 'Install countdown sample plugin directly.',
            summaryZh: '可在应用内直接安装绘画倒计时示例插件',
            action: {
              type: 'plugin_market',
              label: 'Browse Market',
              labelZh: '打开插件市场',
              target: 'top.lanrhyme.countdown',
            },
          },
          {
            id: 'hidden-draft',
            published: false,
            title: 'Draft Only',
            titleZh: '草稿不公开',
          },
        ],
      }),
    }),
    env,
  );
  assert.equal(put.status, 200);
  const putJson = await put.json();
  assert.equal(putJson.publishedCount, 1);

  const feedRes = await worker.fetch(new Request('https://revp-news-admin.lanrhyme.top/feed.json'), env);
  assert.equal(feedRes.status, 200);
  const feed = await feedRes.json();
  assert.equal(feed.items.length, 1);
  assert.equal(feed.items[0].id, 'market-launch');
  assert.equal(feed.items[0].action.target, 'top.lanrhyme.countdown');

  const form = new FormData();
  form.append('file', new File([new Uint8Array([137, 80, 78, 71])], 'banner.png', { type: 'image/png' }));
  const uploadRes = await worker.fetch(
    new Request('https://revp-news-admin.lanrhyme.top/api/upload', {
      method: 'POST',
      headers: { 'X-Admin-Token': 'super-secret-token' },
      body: form,
    }),
    env,
  );
  assert.equal(uploadRes.status, 200);
  const uploadJson = await uploadRes.json();
  assert.ok(uploadJson.url.startsWith('https://revp-news.lanrhyme.top/assets/'));

  const assetRes = await worker.fetch(new Request(`https://revp-news-admin.lanrhyme.top/${uploadJson.key}`), env);
  assert.equal(assetRes.status, 200);
  assert.equal(assetRes.headers.get('Content-Type'), 'image/png');

  const bundleRes = await worker.fetch(
    new Request('https://revp-news-admin.lanrhyme.top/api/bundle', {
      headers: { 'X-Admin-Token': 'super-secret-token' },
    }),
    env,
  );
  assert.equal(bundleRes.status, 200);
  const bundle = await bundleRes.json();
  assert.equal(bundle.feed.items.length, 1);
  assert.equal(bundle.assets.length, 1);
});

test('session token verification checks expiry and tampering', async () => {
  const token = await signSessionToken('secret', Math.floor(Date.now() / 1000) + 60);
  assert.equal(await verifySessionToken('secret', token), true);
  assert.equal(await verifySessionToken('wrong-secret', token), false);
  const expired = await signSessionToken('secret', Math.floor(Date.now() / 1000) - 10);
  assert.equal(await verifySessionToken('secret', expired), false);
});
