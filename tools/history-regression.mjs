#!/usr/bin/env node
/**
 * 浏览器 Back / Forward 回归测试。
 * 用法：node tools/history-regression.mjs [http://localhost:8090] [配对码]
 * 预览服务器需要用 --pair-code 指定配对码（默认 123456，可用 HIKARI_PAIR_CODE 覆盖）
 * 依赖：本机 Microsoft Edge（无 npm 依赖），可用 EDGE_PATH 指定浏览器路径。
 */
import { spawn } from 'node:child_process';
import fsp from 'node:fs/promises';
import path from 'node:path';
import os from 'node:os';

const BASE_URL = (process.argv[2] || 'http://localhost:8090').replace(/\/$/, '');
const PAIR_CODE = process.env.HIKARI_PAIR_CODE || process.argv[3] || '123456';
const EDGE = process.env.EDGE_PATH || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const PORT = 9555;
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
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(msg.error.message));
        else resolve(msg.result);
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

let passed = 0;
let failed = 0;
async function check(label, fn) {
  try {
    const detail = await fn();
    passed++;
    console.log(`PASS  ${label}${detail ? '  ' + detail : ''}`);
  } catch (err) {
    failed++;
    console.log(`FAIL  ${label}  ${err.message}`);
  }
}

const snapshotExpr = `(() => ({
  view: document.body.dataset.view || '',
  lightbox: !document.getElementById('lightbox').hidden,
  lbName: (document.getElementById('lbName').innerText || '').trim(),
  filesTitle: (document.getElementById('filesTitle').innerText || '').trim(),
  filesCount: (document.getElementById('filesCount').innerText || '').trim(),
  fileSearchValue: document.getElementById('fileSearchInput').value,
  searchValue: document.getElementById('searchInput').value,
  fileRows: document.querySelectorAll('#filesGrid .file-row').length,
  searchTiles: document.querySelectorAll('#searchGrid .tile').length,
  historyView: history.state && history.state.Kizuna === 1 ? history.state.view : 'none'
}))()`;

async function main() {
  const profile = await fsp.mkdtemp(path.join(os.tmpdir(), 'hikari-history-'));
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
    await cdp.send('Page.navigate', { url: BASE_URL + '/?history-regression=1' });

    const waitFor = async (expr, label, timeout = 8000) => {
      const end = Date.now() + timeout;
      while (Date.now() < end) {
        try {
          if (await cdp.eval(expr)) return;
        } catch { /* page still navigating */ }
        await sleep(120);
      }
      throw new Error('等待超时：' + label);
    };
    const snap = () => cdp.eval(snapshotExpr);
    const assertState = async (label, cond) => {
      const s = await snap();
      if (!cond(s)) throw new Error('状态不符 ' + JSON.stringify(s));
      return `${s.view}${s.lightbox ? ' · 灯箱 ' + s.lbName : ''}${s.view === 'files' ? ' · ' + s.filesTitle : ''}`;
    };

    await waitFor(`!!document.querySelector('.cat-card[data-kind="image"]') && document.body.dataset.view === 'home'`, '首页加载');
    await sleep(700);
    await cdp.eval(`(() => { const g = document.getElementById('guide'); if (g && !g.hidden) document.getElementById('guideClose').click(); })()`);
    await waitFor(`history.state && history.state.Kizuna === 1 && history.state.view === 'home'`, '初始历史记录');
    console.log('PASS  页面加载后写入首页历史记录');
    passed++;

    // 场景 1：图片列表 → 灯箱，用 Back/Forward 开关灯箱。
    await cdp.eval(`document.querySelector('.cat-card[data-kind="image"]').click()`);
    await waitFor(`document.body.dataset.view === 'board' && document.querySelectorAll('#grid .tile').length > 0 && history.state.view === 'board'`, '图片板块');
    await cdp.eval(`document.querySelector('#grid .tile').click()`);
    await waitFor(`!document.getElementById('lightbox').hidden && history.state.lightboxId != null`, '打开图片灯箱');
    const firstPhoto = (await snap()).lbName;
    await cdp.eval(`history.back()`);
    await waitFor(`document.getElementById('lightbox').hidden && document.body.dataset.view === 'board'`, 'Back 关闭灯箱');
    await check('Back 关闭图片灯箱并回到图片板块', () => assertState('', s => !s.lightbox && s.view === 'board'));
    await cdp.eval(`history.forward()`);
    await waitFor(`!document.getElementById('lightbox').hidden && history.state.lightboxId != null`, 'Forward 重开灯箱');
    await check('Forward 重新打开同一张图片', async () => {
      const s = await snap();
      if (!s.lightbox || s.lbName !== firstPhoto) throw new Error('状态不符 ' + JSON.stringify(s));
      return s.lbName;
    });
    await cdp.eval(`document.getElementById('lbClose').click()`);
    await waitFor(`document.getElementById('lightbox').hidden && document.body.dataset.view === 'board'`, '关闭按钮返回');
    await check('灯箱关闭按钮走浏览器 Back，回到图片板块', () => assertState('', s => !s.lightbox && s.view === 'board'));

    await cdp.eval(`history.back()`);
    await waitFor(`document.body.dataset.view === 'home' && history.state.view === 'home'`, 'Back 从板块回首页');
    await check('Back 从图片板块回首页', () => assertState('', s => s.view === 'home' && !s.lightbox));
    await cdp.eval(`history.forward()`);
    await waitFor(`document.body.dataset.view === 'board' && document.querySelectorAll('#grid .tile').length > 0 && history.state.view === 'board'`, 'Forward 重新进入图片板块');
    await check('Forward 重新进入图片板块', () => assertState('', s => s.view === 'board' && !s.lightbox));

    // 回到首页，准备文件场景。
    await cdp.eval(`document.getElementById('homeNav').click()`);
    await waitFor(`document.body.dataset.view === 'home' && history.state.view === 'home'`, '返回首页');

    // 场景 2：文件根目录 → 子目录 → 图片文件灯箱，Back/Forward 逐层恢复。
    await cdp.eval(`document.getElementById('filesNav').click()`);
    await waitFor(`document.body.dataset.view === 'files' && document.getElementById('filesTitle').innerText.trim() === '预览文件' && document.querySelectorAll('#filesGrid .file-row').length > 0`, '文件根目录');
    await cdp.eval(`(() => { const row = [...document.querySelectorAll('#filesGrid .file-row')].find(el => el.querySelector('.name') && el.querySelector('.name').innerText === '旅行相册'); if (!row) throw new Error('没有 旅行相册'); row.click(); })()`);
    await waitFor(`document.body.dataset.view === 'files' && document.getElementById('filesTitle').innerText.trim() === '旅行相册' && document.querySelectorAll('#filesGrid .file-row').length > 0`, '进入子文件夹');
    await cdp.eval(`(() => { const row = [...document.querySelectorAll('#filesGrid .file-row')].find(el => el.querySelector('.name') && el.querySelector('.name').innerText === '封面.jpg'); if (!row) throw new Error('没有 封面.jpg'); row.click(); })()`);
    await waitFor(`!document.getElementById('lightbox').hidden && document.getElementById('lbName').innerText.trim() === '封面.jpg' && history.state.lightboxId != null`, '从文件打开图片灯箱');
    await cdp.eval(`history.back()`);
    await waitFor(`document.getElementById('lightbox').hidden && document.getElementById('filesTitle').innerText.trim() === '旅行相册'`, 'Back 关闭文件灯箱');
    await check('Back 关闭文件灯箱，仍停留在子文件夹', () => assertState('', s => !s.lightbox && s.view === 'files' && s.filesTitle === '旅行相册'));
    await cdp.eval(`history.back()`);
    await waitFor(`document.body.dataset.view === 'files' && document.getElementById('filesTitle').innerText.trim() === '预览文件'`, 'Back 回到根目录');
    await check('Back 从子文件夹回到根目录', () => assertState('', s => s.view === 'files' && s.filesTitle === '预览文件' && !s.lightbox));
    await cdp.eval(`history.forward()`);
    await waitFor(`document.body.dataset.view === 'files' && document.getElementById('filesTitle').innerText.trim() === '旅行相册' && document.getElementById('lightbox').hidden`, 'Forward 重进子文件夹');
    await check('Forward 重新进入子文件夹', () => assertState('', s => s.view === 'files' && s.filesTitle === '旅行相册' && !s.lightbox));
    await cdp.eval(`history.forward()`);
    await waitFor(`!document.getElementById('lightbox').hidden && document.getElementById('lbName').innerText.trim() === '封面.jpg'`, 'Forward 重开文件灯箱');
    await check('Forward 在子文件夹中重新打开图片', async () => {
      const s = await snap();
      if (!s.lightbox || s.lbName !== '封面.jpg') throw new Error('状态不符 ' + JSON.stringify(s));
      return s.lbName;
    });
    await cdp.eval(`history.back()`);
    await waitFor(`document.getElementById('lightbox').hidden && document.getElementById('filesTitle').innerText.trim() === '旅行相册'`, '返回子文件夹');
    await cdp.eval(`history.back()`);
    await waitFor(`document.body.dataset.view === 'files' && document.getElementById('filesTitle').innerText.trim() === '预览文件'`, '返回根目录');

    // 场景 3：文件页「最近文件」与 Back/Forward。
    await cdp.eval(`document.getElementById('filesRecentBtn').click()`);
    await waitFor(`document.body.dataset.view === 'files' && document.getElementById('filesTitle').innerText.trim() === '最近文件' && document.querySelectorAll('#filesGrid .file-row').length > 0`, '最近文件');
    await check('「最近文件」写入独立历史记录', () => assertState('', s => s.view === 'files' && s.filesTitle === '最近文件' && s.historyView === 'files'));
    await cdp.eval(`history.back()`);
    await waitFor(`document.getElementById('filesTitle').innerText.trim() === '预览文件'`, 'Back 离开最近文件');
    await cdp.eval(`history.forward()`);
    await waitFor(`document.getElementById('filesTitle').innerText.trim() === '最近文件' && document.querySelectorAll('#filesGrid .file-row').length > 0`, 'Forward 恢复最近文件');
    await check('Forward 恢复最近文件列表', () => assertState('', s => s.view === 'files' && s.filesTitle === '最近文件'));
    await cdp.eval(`history.back()`);
    await waitFor(`document.getElementById('filesTitle').innerText.trim() === '预览文件'`, '回到根目录');

    // 场景 4：文件内搜索（只查当前文件夹）用 Back 退出、Forward 恢复。
    await cdp.eval(`(() => { const i = document.getElementById('fileSearchInput'); i.value = '封面'; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await waitFor(`document.getElementById('filesCount').innerText.includes('找到 1 项') && document.querySelectorAll('#filesGrid .file-row').length === 1`, '文件夹内搜索');
    await cdp.eval(`history.back()`);
    await waitFor(`document.getElementById('filesTitle').innerText.trim() === '预览文件' && document.getElementById('fileSearchInput').value === ''`, 'Back 清空文件搜索');
    await check('Back 退出文件夹内搜索并恢复目录', () => assertState('', s => s.view === 'files' && s.filesTitle === '预览文件' && s.fileSearchValue === ''));
    await cdp.eval(`history.forward()`);
    await waitFor(`document.getElementById('fileSearchInput').value === '封面' && document.querySelectorAll('#filesGrid .file-row').length === 1 && document.querySelector('#filesGrid .file-row .name').innerText === '封面.jpg'`, 'Forward 恢复文件搜索');
    await check('Forward 恢复文件夹内搜索和结果', () => assertState('', s => s.view === 'files' && s.fileSearchValue === '封面'));
    await cdp.eval(`(() => { const i = document.getElementById('fileSearchInput'); i.value = ''; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await waitFor(`document.getElementById('filesTitle').innerText.trim() === '预览文件' && document.querySelectorAll('#filesGrid .file-row').length > 1`, '清空搜索返回目录');
    await check('清空文件夹搜索框回到目录', () => assertState('', s => s.view === 'files' && s.filesTitle === '预览文件' && s.fileSearchValue === ''));

    await cdp.eval(`history.back()`);
    await waitFor(`document.body.dataset.view === 'home' && history.state.view === 'home'`, 'Back 从文件根目录回首页');
    await check('Back 从文件根目录回首页', () => assertState('', s => s.view === 'home'));
    await cdp.eval(`history.forward()`);
    await waitFor(`document.body.dataset.view === 'files' && document.getElementById('filesTitle').innerText.trim() === '预览文件' && document.querySelectorAll('#filesGrid .file-row').length > 1`, 'Forward 返回文件根目录');
    await check('Forward 返回文件根目录', () => assertState('', s => s.view === 'files' && s.filesTitle === '预览文件'));

    // 场景 5：全局搜索（全部媒体与文件），修改查询不新增历史，Back 回上一视图。
    await cdp.eval(`document.getElementById('homeNav').click()`);
    await waitFor(`document.body.dataset.view === 'home' && history.state.view === 'home'`, '回到首页');
    await cdp.eval(`(() => { const i = document.getElementById('searchInput'); i.value = '旅行'; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await waitFor(`document.body.dataset.view === 'search' && document.querySelectorAll('#searchGrid .tile').length === 5`, '全局搜索 旅行');
    await cdp.eval(`(() => { const i = document.getElementById('searchInput'); i.value = '封面'; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await waitFor(`document.body.dataset.view === 'search' && document.getElementById('searchInput').value === '封面' && [...document.querySelectorAll('#searchGrid .tile .name')].some(n => n.innerText === '封面.jpg') && ![...document.querySelectorAll('#searchGrid .tile .name')].some(n => n.innerText === '旅行计划.txt')`, '全局搜索 封面');
    await cdp.eval(`history.back()`);
    await waitFor(`document.body.dataset.view === 'home'`, 'Back 退出全局搜索');
    await check('全局搜索修改查询不新增历史，Back 直接回首页', () => assertState('', s => s.view === 'home' && !s.lightbox));
    await cdp.eval(`history.forward()`);
    await waitFor(`document.body.dataset.view === 'search' && document.getElementById('searchInput').value === '封面' && document.querySelectorAll('#searchGrid .tile').length > 0`, 'Forward 恢复全局搜索');
    await check('Forward 恢复全局搜索及其查询词', async () => {
      const s = await snap();
      if (s.view !== 'search' || s.searchValue !== '封面' || s.searchTiles < 1) throw new Error('状态不符 ' + JSON.stringify(s));
      return `查询「${s.searchValue}」 ${s.searchTiles} 项`;
    });
    await cdp.eval(`(() => { const i = document.getElementById('searchInput'); i.value = ''; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await waitFor(`document.body.dataset.view === 'home'`, '清空全局搜索');
    await check('清空全局搜索回到上一视图', () => assertState('', s => s.view === 'home'));

    console.log(`\n共 ${passed + failed} 项，通过 ${passed} 项，失败 ${failed} 项`);
    if (failed) process.exitCode = 1;
  } finally {
    try { if (ws) ws.close(); } catch { /* ignore */ }
    child.kill();
    await sleep(300);
    await fsp.rm(profile, { recursive: true, force: true }).catch(() => {});
  }
}

main().catch((err) => {
  console.error(err.stack || err.message || err);
  process.exitCode = 1;
});
