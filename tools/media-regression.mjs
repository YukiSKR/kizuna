#!/usr/bin/env node
/**
 * 媒体分页与日期筛选回归测试（无 npm 依赖）
 * 用法：node tools/media-regression.mjs
 * 流程：生成 125 张图片 / 视频 / 音频（日期覆盖本月 1 日到月底）→ 启动临时预览服务
 *       → Edge headless 打开并配对 → 验证每页 60 项、翻页、单日筛选、区间筛选、清除筛选。
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..');
const SHOTS = path.join(ROOT, '.preview-shots');
const SERVER_PORT = 8091;
const CDP_PORT = 9334;
const PAIR_CODE = '623456';
const EDGE = process.env.EDGE_PATH || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const BASE = `http://127.0.0.1:${SERVER_PORT}`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const results = [];
function check(name, ok, detail = '') {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  ' + detail : ''}`);
}

async function waitFor(checkFn, label, timeout = 8000) {
  const start = Date.now();
  while (Date.now() - start < timeout) {
    try {
      const value = await checkFn();
      if (value) return value;
    } catch { /* retry */ }
    await sleep(100);
  }
  throw new Error('等待超时: ' + label);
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
      throw new Error('页面脚本异常: ' + JSON.stringify(r.exceptionDetails.exception?.description || r.exceptionDetails));
    }
    return r.result.value;
  }
  async screenshot(name) {
    const r = await this.send('Page.captureScreenshot', { format: 'png' });
    await fsp.writeFile(path.join(SHOTS, name), Buffer.from(r.data, 'base64'));
  }
}

const TINY_JPEG = Buffer.from(
  '/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////' +
  '2wBDAf//////////////////////////////////////////////////////////////////////////////////////wAARCAABAAEDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAf/' +
  'xAAUEAEAAAAAAAAAAAAAAAAAAAAA/9oADAMBAAIQAxAAAAEAA//EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAQUCf//EABQRAQAAAAAAAAAAAAAAAAAA' +
  'AAD/2gAIAQMBAT8Bf//EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQIBAT8Bf//EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEABj8Cf//EABQQAQAAAAAA' +
  'AAAAAAAAAAAAAAD/2gAIAQEAAT8hf//aAAwDAQACAAMAAAAQ//8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAgBAwEBPxB//8QAFBEBAAAAAAAAAAAAAAAAAAAA' +
  'AP/aAAgBAgEBPxB//8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABPxB//9k=', 'base64'
);

function pad2(n) { return String(n).padStart(2, '0'); }

async function makeMedia(dir, prefix, ext, count, mtimes) {
  for (let i = 0; i < count; i++) {
    const name = `${prefix}_${String(i + 1).padStart(3, '0')}${ext}`;
    const content = ext === '.jpg' ? TINY_JPEG : Buffer.from(`${prefix} fixture ${i + 1}\n`, 'utf8');
    const file = path.join(dir, name);
    await fsp.writeFile(file, content);
    const time = new Date(mtimes[i]);
    await fsp.utimes(file, time, time);
  }
}

async function waitForServer() {
  await waitFor(async () => {
    const res = await fetch(BASE + '/api/health');
    return res.status === 200;
  }, '预览服务启动', 8000);
}

async function waitForEdge() {
  return waitFor(async () => {
    const res = await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`);
    const list = await res.json();
    return list.find((t) => t.type === 'page');
  }, 'Edge 调试端口', 12000);
}

async function main() {
  await fsp.mkdir(SHOTS, { recursive: true });
  const tmp = await fsp.mkdtemp(path.join(os.tmpdir(), 'hikari-media-test-'));
  const dirs = {
    image: path.join(tmp, 'photos'),
    video: path.join(tmp, 'videos'),
    audio: path.join(tmp, 'audio'),
    files: path.join(tmp, 'files')
  };
  for (const dir of Object.values(dirs)) await fsp.mkdir(dir, { recursive: true });

  const now = new Date();
  const year = now.getFullYear();
  const month = now.getMonth();
  const monthKey = `${year}-${pad2(month + 1)}`;
  const daysInMonth = new Date(year, month + 1, 0).getDate();
  const COUNT = 125;
  const mtimes = [];
  for (let i = 0; i < COUNT; i++) {
    const day = 1 + (i % daysInMonth);
    mtimes.push(new Date(year, month, day, 12, 0, i % 60).getTime());
  }
  await makeMedia(dirs.image, 'photo', '.jpg', COUNT, mtimes);
  await makeMedia(dirs.video, 'video', '.mp4', COUNT, mtimes);
  await makeMedia(dirs.audio, 'audio', '.mp3', COUNT, mtimes);
  const dayCounts = new Array(daysInMonth + 1).fill(0);
  for (let i = 0; i < COUNT; i++) dayCounts[1 + (i % daysInMonth)]++;
  const firstDay = 1;
  const lastDay = daysInMonth;
  const firstKey = `${monthKey}-${pad2(firstDay)}`;
  const lastKey = `${monthKey}-${pad2(lastDay)}`;

  const pairState = path.join(tmp, 'pair-state.json');
  const profile = await fsp.mkdtemp(path.join(os.tmpdir(), 'hikari-media-edge-'));

  const server = spawn(process.execPath, [
    path.join(ROOT, 'preview', 'server.mjs'),
    '--port', String(SERVER_PORT),
    '--pair-code', PAIR_CODE,
    '--pair-state', pairState,
    '--photos', dirs.image, '--videos', dirs.video, '--audio', dirs.audio, '--files', dirs.files
  ], { cwd: ROOT, stdio: ['ignore', 'pipe', 'pipe'] });
  let serverLog = '';
  server.stdout.on('data', (d) => { serverLog += d.toString(); });
  server.stderr.on('data', (d) => { serverLog += d.toString(); });

  let edge = null;
  let ws = null;
  try {
    await waitForServer();
    edge = spawn(EDGE, [
      '--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run',
      '--no-default-browser-check', `--remote-debugging-port=${CDP_PORT}`,
      `--user-data-dir=${profile}`, '--window-size=1440,1000', 'about:blank'
    ], { stdio: 'ignore' });
    const target = await waitForEdge();
    ws = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve);
      ws.addEventListener('error', reject);
    });
    const cdp = new CDP(ws);
    await cdp.send('Page.enable');
    await cdp.send('Runtime.enable');
    await cdp.send('Network.enable');
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false
    });

    await cdp.send('Page.navigate', { url: BASE + '/' });
    await waitFor(async () => cdp.eval(`!!document.getElementById('pairCode')`), '配对页');
    await cdp.eval(`(() => {
      const input = document.getElementById('pairCode');
      input.value = ${JSON.stringify(PAIR_CODE)};
      input.dispatchEvent(new Event('input', { bubbles: true }));
      document.getElementById('pairBtn').click();
    })()`);
    await waitFor(async () => cdp.eval(`document.body.dataset.view === 'home'`), '配对成功后首页');
    await cdp.eval(`localStorage.setItem('hikari_guide_seen_v1', '1')`);
    await cdp.send('Page.reload');
    await waitFor(async () => cdp.eval(`document.body.dataset.view === 'home' && !!document.querySelector('.cat-card[data-kind="image"]')`), '首页重载');
    await sleep(300);

    const pagerText = () => cdp.eval(`document.getElementById('pagerInfo').innerText`);
    const tileIds = () => cdp.eval(`Array.from(document.querySelectorAll('#grid .tile')).map((el) => el.dataset.id)`);
    const waitPage = async (page, expectCount) => {
      await waitFor(async () => {
        const info = await pagerText();
        const count = await cdp.eval(`document.querySelectorAll('#grid .tile').length`);
        return info.includes('第 ' + page + ' / ') && count === expectCount;
      }, `第 ${page} 页 ${expectCount} 项`);
    };

    // ---- 图片分页 60 / 60 / 5
    await cdp.eval(`document.querySelector('.cat-card[data-kind="image"]').click()`);
    await waitPage(1, 60);
    const p1 = await cdp.eval(`({
      tiles: document.querySelectorAll('#grid .tile').length,
      info: document.getElementById('pagerInfo').innerText,
      prev: document.getElementById('prevPageBtn').disabled,
      next: document.getElementById('nextPageBtn').disabled,
      count: document.getElementById('countLine').innerText
    })`);
    const ids1 = await tileIds();
    check('图片第 1 页为 60 项，分页显示 1/3', p1.tiles === 60 && p1.info.includes('第 1 / 3 页') && p1.prev && !p1.next,
      `${p1.info}，${p1.count}`);
    await cdp.screenshot('20-media-pagination.png');

    await cdp.eval(`document.getElementById('nextPageBtn').click()`);
    await waitPage(2, 60);
    const ids2 = await tileIds();
    const disjoint = ids1.every((id) => !ids2.includes(id));
    check('下一页切到第 2 页并换成不同的 60 项', disjoint && (await cdp.eval(`!document.getElementById('prevPageBtn').disabled`)),
      `disjoint=${disjoint}`);

    await cdp.eval(`document.getElementById('nextPageBtn').click()`);
    await waitPage(3, 5);
    const p3 = await cdp.eval(`({
      tiles: document.querySelectorAll('#grid .tile').length,
      info: document.getElementById('pagerInfo').innerText,
      next: document.getElementById('nextPageBtn').disabled,
      prev: document.getElementById('prevPageBtn').disabled
    })`);
    check('最后一页为 5 项且下一页禁用', p3.tiles === 5 && p3.info.includes('第 3 / 3 页') && p3.next && !p3.prev, p3.info);

    // ---- 单日筛选：月初 1 日
    await cdp.eval(`document.getElementById('dateFilterBtn').click()`);
    await waitFor(async () => cdp.eval(`!document.getElementById('dateFilterPanel').hidden`), '日期面板');
    await cdp.eval(`document.querySelector('#dateDays button[data-date="${firstKey}"]').click()`);
    await waitFor(async () => {
      const chip = await cdp.eval(`document.getElementById('activeDateChip').innerText`);
      const count = await cdp.eval(`document.querySelectorAll('#grid .tile').length`);
      return chip.includes('日期') && chip.trim() !== '日期' && count === dayCounts[firstDay];
    }, '单日筛选结果');
    const single = await cdp.eval(`({
      chip: document.getElementById('activeDateChip').innerText,
      total: document.getElementById('countLine').innerText,
      info: document.getElementById('pagerInfo').innerText,
      tiles: document.querySelectorAll('#grid .tile').length,
      btnActive: document.getElementById('dateFilterBtn').classList.contains('is-active')
    })`);
    check(`单击 ${firstKey} 只显示当天 ${dayCounts[firstDay]} 项`,
      single.tiles === dayCounts[firstDay] && single.btnActive && single.chip.includes('日期'), `${single.chip}；${single.total}`);
    await cdp.screenshot('21-date-filter-single.png');

    // ---- 区间筛选：再点月底，形成 1 日到月底
    await cdp.eval(`document.querySelector('#dateDays button[data-date="${lastKey}"]').click()`);
    await waitFor(async () => {
      const total = await cdp.eval(`document.querySelectorAll('#grid .tile').length`);
      const info = await pagerText();
      const chip = await cdp.eval(`document.getElementById('activeDateChip').innerText`);
      return total === 60 && info.includes('第 1 / 3 页') && chip.includes('–');
    }, '区间筛选结果');
    const range = await cdp.eval(`({
      chip: document.getElementById('activeDateChip').innerText,
      total: document.getElementById('countLine').innerText,
      info: document.getElementById('pagerInfo').innerText,
      tiles: document.querySelectorAll('#grid .tile').length
    })`);
    check(`再点 ${lastKey} 显示 ${firstKey} 至 ${lastKey} 的 125 项`,
      range.tiles === 60 && range.info.includes('第 1 / 3 页') && range.chip.includes('–'), `${range.chip}；${range.total}`);
    await cdp.screenshot('22-date-filter-range.png');

    // ---- 清除筛选
    await cdp.eval(`document.getElementById('dateClearBtn').click()`);
    await waitFor(async () => {
      const hidden = await cdp.eval(`document.getElementById('activeDateChip').hidden`);
      const count = await cdp.eval(`document.querySelectorAll('#grid .tile').length`);
      return hidden && count === 60;
    }, '清除筛选');
    const cleared = await cdp.eval(`({
      chipHidden: document.getElementById('activeDateChip').hidden,
      active: document.getElementById('dateFilterBtn').classList.contains('is-active'),
      total: document.getElementById('countLine').innerText
    })`);
    check('清除筛选恢复全部 125 项', cleared.chipHidden && !cleared.active, cleared.total);

    // ---- 视频 / 音频同样每页 60 项
    for (const kind of ['video', 'audio']) {
      await cdp.eval(`document.getElementById('homeNav').click()`);
      await waitFor(async () => cdp.eval(`document.body.dataset.view === 'home'`), kind + ' 返回首页');
      await cdp.eval(`document.querySelector('.cat-card[data-kind="${kind}"]').click()`);
      await waitPage(1, 60);
      const info = await pagerText();
      const tiles = await cdp.eval(`document.querySelectorAll('#grid .tile').length`);
      check(`${kind === 'video' ? '视频' : '音频'}第 1 页为 60 项，共 3 页`,
        tiles === 60 && info.includes('第 1 / 3 页'), info);
    }

    // ---- 视频/音频日期筛选接口（复用页面登录态）
    const apiRanges = await cdp.eval(`(async () => {
      const y = ${year}, m = ${month};
      const from = new Date(y, m, ${firstDay}).getTime();
      const to = new Date(y, m, ${lastDay} + 1).getTime();
      const singleTo = new Date(y, m, ${firstDay} + 1).getTime();
      const out = {};
      for (const kind of ['video', 'audio']) {
        const all = await (await fetch('/api/media?kind=' + kind + '&limit=200&from=' + from + '&to=' + to)).json();
        const one = await (await fetch('/api/media?kind=' + kind + '&limit=200&from=' + from + '&to=' + singleTo)).json();
        out[kind] = { all: all.total, one: one.total };
      }
      return out;
    })()`);
    check(`视频日期区间筛选 125 项、单日 ${dayCounts[firstDay]} 项`,
      apiRanges.video.all === 125 && apiRanges.video.one === dayCounts[firstDay], JSON.stringify(apiRanges.video));
    check(`音频日期区间筛选 125 项、单日 ${dayCounts[firstDay]} 项`,
      apiRanges.audio.all === 125 && apiRanges.audio.one === dayCounts[firstDay], JSON.stringify(apiRanges.audio));

    ws.close();
  } catch (err) {
    console.error(err);
    console.error('预览服务日志:\n' + serverLog.slice(-4000));
    process.exitCode = 1;
  } finally {
    if (edge) edge.kill();
    server.kill();
    await sleep(400);
    try { await fsp.rm(profile, { recursive: true, force: true }); } catch { /* ignore */ }
    try { await fsp.rm(tmp, { recursive: true, force: true }); } catch { /* ignore */ }
  }

  const failed = results.filter((r) => !r.ok);
  console.log(`\n共 ${results.length} 项，通过 ${results.length - failed.length} 项，失败 ${failed.length} 项`);
  if (failed.length) process.exitCode = 1;
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
