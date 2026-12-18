#!/usr/bin/env node
/**
 * 多选模式回归测试：取消最后一个小圆点后应自动退出多选。
 * 用法：node tools/selection-regression.mjs [http://localhost:8090] [配对码]
 * 预览服务器需要用 --pair-code 指定配对码（默认测试码 123456，可用 HIKARI_PAIR_CODE 覆盖）
 * 依赖：本机 Microsoft Edge（无 npm 依赖），可用 EDGE_PATH 指定浏览器路径。
 */
import { spawn } from 'node:child_process';
import fsp from 'node:fs/promises';
import path from 'node:path';
import os from 'node:os';

const BASE_URL = (process.argv[2] || 'http://localhost:8090').replace(/\/$/, '');
const PAIR_CODE = process.env.HIKARI_PAIR_CODE || process.argv[3] || '123456';
const EDGE = process.env.EDGE_PATH || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const PORT = 9444;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function responseCookie(res, name) {
  const lines = typeof res.headers.getSetCookie === 'function'
    ? res.headers.getSetCookie()
    : [res.headers.get('set-cookie') || ''];
  const prefix = new RegExp('(?:^|[;,]\\s*)' + name + '=([^;]+)');
  for (const line of lines) {
    const m = prefix.exec(line);
    if (m) return m[1];
  }
  return '';
}

async function obtainPairToken() {
  const r1 = await fetch(BASE_URL + '/', { redirect: 'manual' });
  const cid = responseCookie(r1, 'hikari_cid');
  if (!cid) throw new Error('无法获取配对会话（服务端没有设置 hikari_cid）');
  const r2 = await fetch(BASE_URL + '/api/pair', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Cookie: 'hikari_cid=' + cid },
    body: JSON.stringify({ code: PAIR_CODE })
  });
  const data = await r2.json().catch(() => ({}));
  if (!r2.ok || !data.ok) throw new Error('配对失败：' + (data.error || ('HTTP ' + r2.status)));
  const token = responseCookie(r2, 'hikari_pair');
  if (!token) throw new Error('配对成功但没有收到配对 Cookie');
  return token;
}

async function waitForPage() {
  for (let i = 0; i < 80; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${PORT}/json/list`);
      const page = (await res.json()).find((t) => t.type === 'page');
      if (page) return page;
    } catch { /* retry */ }
    await sleep(250);
  }
  throw new Error('无法连接 Edge 调试端口');
}

class CDP {
  constructor(ws) {
    this.ws = ws;
    this.id = 0;
    this.pending = new Map();
    this.listeners = new Map();
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(msg.error.message));
        else resolve(msg.result);
      } else if (msg.method) {
        (this.listeners.get(msg.method) || []).forEach((fn) => fn(msg.params));
      }
    });
  }
  send(method, params = {}) {
    const id = ++this.id;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }
  async eval(expression) {
    const r = await this.send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) {
      throw new Error('页面脚本异常: ' + (r.exceptionDetails.exception?.description || JSON.stringify(r.exceptionDetails)));
    }
    return r.result.value;
  }
}

function assert(condition, label, detail) {
  if (!condition) throw new Error(`FAIL ${label} :: ${JSON.stringify(detail)}`);
  console.log(`PASS ${label}`);
}

function snapshot() {
  return `(() => {
    const grid = document.getElementById('grid');
    const bar = document.getElementById('selBar');
    return {
      selecting: document.body.classList.contains('selecting'),
      barHidden: bar.hidden,
      selectedTiles: grid.querySelectorAll('.tile.selected').length,
      checkedDots: grid.querySelectorAll('.tile-check[aria-checked="true"]').length,
      button: document.getElementById('selectBtn').innerText.trim(),
      info: document.getElementById('selInfo').innerText
    };
  })()`;
}

async function main() {
  const profile = await fsp.mkdtemp(path.join(os.tmpdir(), 'hikari-select-'));
  const child = spawn(EDGE, [
    '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
    '--no-proxy-server', `--remote-debugging-port=${PORT}`,
    `--user-data-dir=${profile}`, '--window-size=1440,1000', 'about:blank'
  ], { stdio: 'ignore' });
  let ws;
  try {
    const target = await waitForPage();
    ws = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve);
      ws.addEventListener('error', reject);
    });
    const cdp = new CDP(ws);
    await cdp.send('Page.enable');
    await cdp.send('Runtime.enable');
    await cdp.send('Network.enable');
    const pairToken = await obtainPairToken();
    const cookieResult = await cdp.send('Network.setCookie', {
      name: 'hikari_pair', value: pairToken, url: BASE_URL + '/', path: '/', httpOnly: true, sameSite: 'Lax'
    });
    if (cookieResult && cookieResult.success === false) throw new Error('无法写入配对 Cookie');
    await cdp.send('Page.navigate', { url: BASE_URL + '/?selection-regression=1' });

    let ready = false;
    for (let i = 0; i < 80; i++) {
      try {
        if (await cdp.eval(`!!document.querySelector('.cat-card[data-kind="image"]') && document.body.dataset.view === 'home'`)) {
          ready = true;
          break;
        }
      } catch { /* page still navigating */ }
      await sleep(250);
    }
    if (!ready) throw new Error('页面没有加载出配对后的媒体首页');
    await sleep(700);
    await cdp.eval(`(() => { const g = document.getElementById('guide'); if (g && !g.hidden) document.getElementById('guideClose').click(); })()`);
    await sleep(150);
    await cdp.eval(`document.querySelector('.cat-card[data-kind="image"]').click()`);
    let tilesReady = false;
    for (let i = 0; i < 40; i++) {
      try {
        if (await cdp.eval(`document.querySelectorAll('.tile').length > 0`)) {
          tilesReady = true;
          break;
        }
      } catch { /* page still updating */ }
      await sleep(250);
    }
    if (!tilesReady) throw new Error('图片板块没有加载出照片');

    // 场景 1：直接从普通浏览状态点小圆点进入多选，再点同一个小圆点取消最后一项。
    await cdp.eval(`document.querySelector('.tile-check').click()`);
    await sleep(120);
    let s = await cdp.eval(snapshot());
    assert(s.selecting && !s.barHidden && s.selectedTiles === 1 && s.checkedDots === 1,
      '点小圆点自动进入多选并选中 1 张', s);

    await cdp.eval(`document.querySelector('.tile-check').click()`);
    await sleep(120);
    s = await cdp.eval(snapshot());
    assert(!s.selecting && s.barHidden && s.selectedTiles === 0 && s.checkedDots === 0 && s.button === '选择',
      '取消最后一个小圆点后自动退出多选', s);

    // 场景 2：先点顶部「选择」，再勾选、取消最后一项。
    await cdp.eval(`document.getElementById('selectBtn').click()`);
    await sleep(100);
    await cdp.eval(`document.querySelector('.tile-check').click()`);
    await sleep(100);
    s = await cdp.eval(snapshot());
    assert(s.selecting && s.selectedTiles === 1, '选择模式中勾选一张', s);
    await cdp.eval(`document.querySelector('.tile-check').click()`);
    await sleep(120);
    s = await cdp.eval(snapshot());
    assert(!s.selecting && s.barHidden && s.selectedTiles === 0 && s.checkedDots === 0,
      '选择模式中取消最后一项后自动退出', s);

    // 场景 3：全选后再点「取消全选」，也不应停留在 0 项的选择模式。
    await cdp.eval(`document.getElementById('selectBtn').click()`);
    await sleep(100);
    await cdp.eval(`document.getElementById('selectAllBtn').click()`);
    await sleep(100);
    s = await cdp.eval(snapshot());
    assert(s.selecting && s.selectedTiles > 0 && s.info.startsWith('已选 '), '全选所有可见照片', s);
    await cdp.eval(`document.getElementById('selectAllBtn').click()`);
    await sleep(120);
    s = await cdp.eval(snapshot());
    assert(!s.selecting && s.barHidden && s.selectedTiles === 0 && s.checkedDots === 0,
      '取消全选后自动退出多选', s);

    console.log('ALL PASS');
  } finally {
    try { ws?.close(); } catch { /* ignore */ }
    try { child.kill(); } catch { /* ignore */ }
    await sleep(300);
    await fsp.rm(profile, { recursive: true, force: true }).catch(() => {});
  }
}

main().catch((e) => {
  console.error(e.message);
  process.exitCode = 1;
});
