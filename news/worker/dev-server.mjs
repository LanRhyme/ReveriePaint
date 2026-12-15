// SPDX-License-Identifier: GPL-3.0-or-later
//
// 本地联调服务器: 用 Node 内置 http + node:sqlite 原样运行 src/index.js
//
//   ADMIN_TOKEN=dev-admin node news/worker/dev-server.mjs
//   访问控制台: http://127.0.0.1:8789/
//   公开 feed:  http://127.0.0.1:8789/feed.json

import { createServer } from 'node:http';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';
import worker from './src/index.js';

const here = dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.PORT ?? 8789);
const dbPath = process.env.DB_PATH ?? join(here, '.dev.sqlite');

export function makeD1(database) {
  database.exec(readFileSync(join(here, 'schema.sql'), 'utf8'));
  return {
    prepare(sql) {
      const params = [];
      const stmt = {
        bind(...args) {
          params.push(...args);
          return stmt;
        },
        async first() {
          return database.prepare(sql).get(...params) ?? null;
        },
        async all() {
          return { results: database.prepare(sql).all(...params) };
        },
        async run() {
          const info = database.prepare(sql).run(...params);
          return { success: true, meta: { changes: Number(info.changes ?? 0) } };
        },
      };
      return stmt;
    },
  };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const db = new DatabaseSync(dbPath);
  const adminToken = process.env.ADMIN_TOKEN || 'dev-admin';
  const env = {
    DB: makeD1(db),
    ADMIN_TOKEN: adminToken,
    PUBLIC_BASE_URL: process.env.PUBLIC_BASE_URL || `http://127.0.0.1:${port}`,
    PAGES_PROJECT_NAME: process.env.PAGES_PROJECT_NAME || 'reveriepaint-news',
    CF_ACCOUNT_ID: process.env.CF_ACCOUNT_ID || '',
    CF_API_TOKEN: process.env.CF_API_TOKEN || '',
    GITHUB_REPO: process.env.GITHUB_REPO || 'LanRhyme/ReveriePaint',
    DEFAULT_CACHE_SECONDS: process.env.DEFAULT_CACHE_SECONDS || '300',
    CF_ZONE_ID: process.env.CF_ZONE_ID || '',
    CF_PURGE_TOKEN: process.env.CF_PURGE_TOKEN || '',
  };

  const server = createServer(async (req, res) => {
    try {
      const url = new URL(req.url || '/', `http://127.0.0.1:${port}`);
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      const bodyBuf = chunks.length > 0 ? Buffer.concat(chunks) : undefined;
      const webReq = new Request(url.toString(), {
        method: req.method,
        headers: req.headers,
        body: req.method === 'GET' || req.method === 'HEAD' ? undefined : bodyBuf,
      });
      const webRes = await worker.fetch(webReq, env);
      res.statusCode = webRes.status;
      webRes.headers.forEach((value, key) => res.setHeader(key, value));
      const arr = Buffer.from(await webRes.arrayBuffer());
      res.end(arr);
    } catch (err) {
      res.statusCode = 500;
      res.end(String(err));
    }
  });

  server.listen(port, '127.0.0.1', () => {
    console.log(`[news-dev] Admin: http://127.0.0.1:${port}/ (ADMIN_TOKEN=${adminToken})`);
    console.log(`[news-dev] Feed:  http://127.0.0.1:${port}/feed.json`);
  });
}
