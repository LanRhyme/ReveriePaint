// SPDX-License-Identifier: GPL-3.0-or-later
// Pure JavaScript BLAKE3-256 implementation (zero dependencies, Cloudflare Workers compatible).

const IV = new Uint32Array([
  0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
  0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
]);

const MSG_PERM = [2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8];
const CHUNK_START = 1;
const CHUNK_END = 2;
const PARENT = 4;
const ROOT = 8;

function rotr(x, n) {
  return (x >>> n) | (x << (32 - n));
}

function g(state, a, b, c, d, mx, my) {
  state[a] = (state[a] + state[b] + mx) >>> 0;
  state[d] = rotr(state[d] ^ state[a], 16);
  state[c] = (state[c] + state[d]) >>> 0;
  state[b] = rotr(state[b] ^ state[c], 12);
  state[a] = (state[a] + state[b] + my) >>> 0;
  state[d] = rotr(state[d] ^ state[a], 8);
  state[c] = (state[c] + state[d]) >>> 0;
  state[b] = rotr(state[b] ^ state[c], 7);
}

function round(state, m) {
  g(state, 0, 4, 8, 12, m[0], m[1]);
  g(state, 1, 5, 9, 13, m[2], m[3]);
  g(state, 2, 6, 10, 14, m[4], m[5]);
  g(state, 3, 7, 11, 15, m[6], m[7]);
  g(state, 0, 5, 10, 15, m[8], m[9]);
  g(state, 1, 6, 11, 12, m[10], m[11]);
  g(state, 2, 7, 8, 13, m[12], m[13]);
  g(state, 3, 4, 9, 14, m[14], m[15]);
}

function compress(cv, blockWords, counterLow, counterHigh, blockLen, flags) {
  const m = new Uint32Array(blockWords);
  const state = new Uint32Array([
    cv[0], cv[1], cv[2], cv[3],
    cv[4], cv[5], cv[6], cv[7],
    IV[0], IV[1], IV[2], IV[3],
    counterLow >>> 0,
    counterHigh >>> 0,
    blockLen >>> 0,
    flags >>> 0,
  ]);

  const tmp = new Uint32Array(16);
  for (let r = 0; r < 7; r++) {
    round(state, m);
    if (r < 6) {
      for (let i = 0; i < 16; i++) tmp[i] = m[MSG_PERM[i]];
      m.set(tmp);
    }
  }

  for (let i = 0; i < 8; i++) {
    state[i] ^= state[i + 8];
    state[i + 8] ^= cv[i];
  }
  return state;
}

function readBlockWords(bytes, offset, len) {
  const padded = new Uint8Array(64);
  padded.set(bytes.subarray(offset, offset + len));
  const words = new Uint32Array(16);
  const view = new DataView(padded.buffer);
  for (let i = 0; i < 16; i++) {
    words[i] = view.getUint32(i * 4, true);
  }
  return words;
}

function compressChunk(chunkBytes, chunkIndex, isSingleRoot) {
  let cv = new Uint32Array(IV);
  const totalLen = chunkBytes.length;
  const blockCount = Math.max(1, Math.ceil(totalLen / 64));
  const counterLow = chunkIndex >>> 0;
  const counterHigh = Math.floor(chunkIndex / 0x100000000) >>> 0;

  for (let b = 0; b < blockCount; b++) {
    const start = b * 64;
    const len = Math.min(64, totalLen - start);
    const words = readBlockWords(chunkBytes, start, len);
    let flags = 0;
    if (b === 0) flags |= CHUNK_START;
    if (b === blockCount - 1) flags |= CHUNK_END;
    if (b === blockCount - 1 && isSingleRoot) flags |= ROOT;
    const out = compress(cv, words, counterLow, counterHigh, len, flags);
    if (b === blockCount - 1 && isSingleRoot) {
      return out.subarray(0, 8);
    }
    cv = new Uint32Array(out.subarray(0, 8));
  }
  return cv;
}

function compressParent(leftCv, rightCv, isRoot) {
  const words = new Uint32Array(16);
  words.set(leftCv, 0);
  words.set(rightCv, 8);
  const flags = PARENT | (isRoot ? ROOT : 0);
  return new Uint32Array(compress(IV, words, 0, 0, 64, flags).subarray(0, 8));
}

export function blake3Hex(input) {
  const bytes =
    typeof input === 'string'
      ? new TextEncoder().encode(input)
      : input instanceof Uint8Array
        ? input
        : new Uint8Array(input);

  if (bytes.length <= 1024) {
    const root = compressChunk(bytes, 0, true);
    return wordsToHex(root);
  }

  const stack = [];
  const chunkCount = Math.ceil(bytes.length / 1024);
  for (let idx = 0; idx < chunkCount; idx++) {
    const chunk = bytes.subarray(idx * 1024, Math.min(bytes.length, (idx + 1) * 1024));
    let cv = compressChunk(chunk, idx, false);
    let totalChunks = idx + 1;
    while ((totalChunks & 1) === 0 && idx < chunkCount - 1) {
      const left = stack.pop();
      cv = compressParent(left, cv, false);
      totalChunks >>>= 1;
    }
    stack.push(cv);
  }

  let acc = stack.pop();
  while (stack.length > 0) {
    const left = stack.pop();
    acc = compressParent(left, acc, stack.length === 0);
  }
  return wordsToHex(acc);
}

function wordsToHex(words) {
  const out = new Uint8Array(32);
  const view = new DataView(out.buffer);
  for (let i = 0; i < 8; i++) {
    view.setUint32(i * 4, words[i], true);
  }
  let hex = '';
  for (let i = 0; i < out.length; i++) {
    hex += out[i].toString(16).padStart(2, '0');
  }
  return hex;
}
