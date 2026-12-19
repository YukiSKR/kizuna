#!/usr/bin/env node
/**
 * 网页端 UI 冒烟测试（无需安装任何 npm 依赖）
 * 依赖：本机 Microsoft Edge + 已启动的预览服务器（默认 http://localhost:8090）
 * 用法：node tools/ui-smoke.mjs [url]
 * 产出：.preview-shots/*.png 截图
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
const BASE_URL = process.argv[2] || 'http://localhost:8090';
const PAIR_CODE = process.env.HIKARI_PAIR_CODE || process.argv[3] || '123456';
const EDGE = process.env.EDGE_PATH || 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const PORT = 9333;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function waitForDevtools() {
  for (let i = 0; i < 60; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${PORT}/json/list`);
      const list = await res.json();
      const page = list.find((t) => t.type === 'page');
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
        const arr = this.listeners.get(msg.method) || [];
        arr.forEach((fn) => fn(msg.params));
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
  once(method) {
    return new Promise((resolve) => {
      const arr = this.listeners.get(method) || [];
      const fn = (p) => {
        const list = this.listeners.get(method) || [];
        this.listeners.set(method, list.filter((f) => f !== fn));
        resolve(p);
      };
      arr.push(fn);
      this.listeners.set(method, arr);
    });
  }
  async eval(expression) {
    const r = await this.send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw new Error('页面脚本异常: ' + JSON.stringify(r.exceptionDetails.exception?.description || r.exceptionDetails));
    return r.result.value;
  }
  async screenshot(name) {
    const r = await this.send('Page.captureScreenshot', { format: 'png' });
    const file = path.join(SHOTS, name);
    await fsp.writeFile(file, Buffer.from(r.data, 'base64'));
    console.log('  截图 ->', path.relative(ROOT, file));
  }
}

const results = [];
function check(name, ok, detail = '') {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  ' + detail : ''}`);
}

async function main() {
  await fsp.mkdir(SHOTS, { recursive: true });
  const profile = await fsp.mkdtemp(path.join(os.tmpdir(), 'lanphotos-edge-'));
  const child = spawn(EDGE, [
    '--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run',
    '--no-default-browser-check', `--remote-debugging-port=${PORT}`,
    `--user-data-dir=${profile}`, '--window-size=1440,1000', 'about:blank'
  ], { stdio: 'ignore' });

  try {
    const target = await waitForDevtools();
    const ws = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve);
      ws.addEventListener('error', reject);
    });
    const cdp = new CDP(ws);
    await cdp.send('Page.enable');
    await cdp.send('Runtime.enable');
    await cdp.send('DOM.enable');
    await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false });

    const load = async (url) => {
      const loaded = cdp.once('Page.loadEventFired');
      await cdp.send('Page.navigate', { url });
      await loaded;
      await sleep(1600);
    };

    // 通过接口把一份现有媒体复制成临时媒体，用于删除回归测试（不破坏固定夹具）
    const seedMedia = async (kind, name) => cdp.eval(`(async () => {
      const kind = ${JSON.stringify(kind)};
      const name = ${JSON.stringify(name)};
      const d = await (await fetch('/api/media?kind=' + encodeURIComponent(kind) + '&offset=0&limit=1')).json();
      const item = (d.items || [])[0];
      if (!item) return { ok: false, error: '没有可用媒体' };
      const blob = await (await fetch(item.downloadUrl)).blob();
      const res = await fetch('/api/media-upload?kind=' + encodeURIComponent(kind) + '&name=' + encodeURIComponent(name), {
        method: 'POST',
        headers: { 'Content-Type': blob.type || 'application/octet-stream' },
        body: blob
      });
      const j = await res.json().catch(() => ({}));
      return { ok: res.ok, name: j.name || '', error: j.error || '' };
    })()`);

    // 0. 首次访问必须先完成配对
    await load(BASE_URL + '/');
    await sleep(500);
    const pairPage = await cdp.eval(`({
      form: !!document.getElementById('pairForm'),
      path: location.pathname,
      title: (document.getElementById('pairTitle') || {}).innerText || ''
    })`);
    check('首次访问跳转到配对码页面', pairPage.form && pairPage.path === '/pair' && /允许这台电脑访问/.test(pairPage.title),
      `${pairPage.path} ${pairPage.title}`);
    await cdp.screenshot('00-pair.png');

    const fillPairCode = async (code) => {
      await cdp.eval(`(() => {
        const input = document.getElementById('pairCode');
        input.value = ${JSON.stringify(code)};
        input.dispatchEvent(new Event('input', { bubbles: true }));
        document.getElementById('pairBtn').click();
      })()`);
    };
    const wrongCode = PAIR_CODE === '000000' ? '111111' : '000000';
    await fillPairCode(wrongCode);
    await sleep(900);
    const pairError = await cdp.eval(`({
      message: (document.getElementById('pairError') || {}).innerText || '',
      path: location.pathname
    })`);
    check('错误配对码被拒绝且停留在配对页面', /错误|不正确/.test(pairError.message) && pairError.path === '/pair',
      pairError.message.replace(/\s+/g, ' '));

    const pairedLoad = cdp.once('Page.loadEventFired');
    await fillPairCode(PAIR_CODE);
    await pairedLoad;
    await sleep(1600);
    const pairedLanding = await cdp.eval(`({
      path: location.pathname,
      cards: document.querySelectorAll('.cat-card').length,
      view: document.body.dataset.view
    })`);
    check('输入正确配对码后进入媒体首页', pairedLanding.path === '/' && pairedLanding.cards === 11 && pairedLanding.view === 'home',
      `path=${pairedLanding.path} cards=${pairedLanding.cards}`);

    // 1. 首次进入的新手引导
    const guideFirst = await cdp.eval(`({
      open: !document.getElementById('guide').hidden,
      title: document.getElementById('guideTitle').innerText,
      tag: document.getElementById('guideTag').innerText,
      next: document.getElementById('guideNext').innerText
    })`);
    check('首次进入自动弹出引导界面', guideFirst.open && guideFirst.title === '欢迎使用 Kizuna', `${guideFirst.tag} ${guideFirst.title}`);
    await cdp.screenshot('00-guide.png');
    await cdp.eval(`document.getElementById('guideNext').click()`);
    await sleep(150);
    const guideStep2 = await cdp.eval(`({ title: document.getElementById('guideTitle').innerText, tag: document.getElementById('guideTag').innerText, prevHidden: document.getElementById('guidePrev').hidden })`);
    check('引导翻到第 2 步（首页板块说明）', /板块/.test(guideStep2.title) && !guideStep2.prevHidden, guideStep2.title);
    await cdp.eval(`document.getElementById('guideNext').click(); document.getElementById('guideNext').click(); document.getElementById('guideNext').click();`);
    await sleep(150);
    const guideLast = await cdp.eval(`({ title: document.getElementById('guideTitle').innerText, next: document.getElementById('guideNext').innerText })`);
    check('引导走到最后一步', guideLast.next === '开始使用', guideLast.title);
    await cdp.eval(`document.getElementById('guideNext').click()`);
    await sleep(200);
    const guideClosed = await cdp.eval(`({ hidden: document.getElementById('guide').hidden, seen: localStorage.getItem('Kizuna_guide_seen_v1') })`);
    check('点开始使用关闭引导并记住状态', guideClosed.hidden && guideClosed.seen === '1');
    await cdp.eval(`document.getElementById('guideBtn').click()`);
    await sleep(200);
    check('侧栏引导按钮可重新打开引导', await cdp.eval(`!document.getElementById('guide').hidden`));
    await cdp.eval(`document.getElementById('guideClose').click()`);
    await sleep(150);
    check('关闭按钮可关闭引导', await cdp.eval(`document.getElementById('guide').hidden`));

    const home = await cdp.eval(`({
      view: document.body.dataset.view,
      dashboardHidden: document.getElementById('dashboard').hidden,
      boardHidden: document.getElementById('boardView').hidden,
      cards: document.querySelectorAll('.cat-card[data-kind]').length,
      title: document.getElementById('deviceTitle').innerText,
      counts: ['catCountImage', 'catCountVideo', 'catCountAudio'].map(function (id) { return document.getElementById(id).innerText; }),
      sideActive: document.querySelectorAll('.side-btn.active').length
    })`);
    check('默认打开类似 plain-app 的首页', home.view === 'home' && !home.dashboardHidden && home.boardHidden && home.cards === 4, `cards=${home.cards}`);
    check('首页设备标题与分类数量已加载', /PC 预览模式/.test(home.title) && home.counts.every(function (v) { return /^\d+$/.test(v); }), `${home.title} · ${home.counts.join('/')}`);
    check('侧栏首页处于激活状态', home.sideActive === 1, `active=${home.sideActive}`);
    await cdp.screenshot('01-desktop-home.png');

    await cdp.eval(`document.querySelector('.cat-card[data-kind="image"]').click()`);
    await sleep(1000);
    const initial = await cdp.eval(`({
      view: document.body.dataset.view,
      tiles: document.querySelectorAll('.tile').length,
      loaded: document.querySelectorAll('.tile img.loaded').length,
      count: document.getElementById('countLine').innerText,
      device: document.getElementById('deviceLine').innerText,
      gridHidden: document.getElementById('grid').hidden,
      boardHidden: document.getElementById('boardView').hidden
    })`);
    check('点图片卡片进入图片板块', initial.view === 'board' && !initial.boardHidden && initial.tiles > 0, `tiles=${initial.tiles}`);
    check('缩略图全部加载完成', initial.loaded === initial.tiles && initial.tiles > 0, `${initial.loaded}/${initial.tiles}`);
    check('顶部显示设备信息', /Android|已连接手机/.test(initial.device), initial.device);
    check('数量行显示正确', /共 \d+ 张照片/.test(initial.count), initial.count);
    await cdp.screenshot('01b-image-board.png');

    // 2. 大图预览
    await cdp.eval(`document.querySelector('.tile').click()`);
    await sleep(900);
    const lb = await cdp.eval(`({
      open: !document.getElementById('lightbox').hidden,
      name: document.getElementById('lbName').innerText,
      index: document.getElementById('lbIndex').innerText,
      ready: document.getElementById('lbImg').classList.contains('ready'),
      natural: document.getElementById('lbImg').naturalWidth,
      download: document.getElementById('lbDownload').getAttribute('href'),
      meta: document.getElementById('lbMeta').innerText
    })`);
    check('点击缩略图打开大图预览', lb.open && lb.ready && lb.natural > 0, `${lb.name} ${lb.index}`);
    check('预览显示元信息与下载链接', !!lb.meta && /^\/api\/download\//.test(lb.download), lb.meta);
    await cdp.screenshot('02-lightbox.png');

    // 下一张 / 上一张
    await cdp.eval(`document.getElementById('lbNext').click()`);
    await sleep(500);
    const lb2 = await cdp.eval(`document.getElementById('lbIndex').innerText`);
    check('大图切换到下一张', lb2.startsWith('2 /'), lb2);
    await cdp.eval(`document.getElementById('lbPrev').click()`);
    await sleep(300);
    const lb3 = await cdp.eval(`document.getElementById('lbIndex').innerText`);
    check('大图切换回上一张', lb3.startsWith('1 /'), lb3);
    await cdp.eval(`document.getElementById('lbClose').click()`);
    await sleep(250);
    check('关闭预览', await cdp.eval(`document.getElementById('lightbox').hidden`));

    // 3. 单张直接下载（照片右上角 ↓ 按钮）
    await cdp.eval(`(() => {
      window.__dlNames = [];
      var orig = HTMLAnchorElement.prototype.click;
      HTMLAnchorElement.prototype.click = function () {
        if (this.hasAttribute('download')) window.__dlNames.push(this.getAttribute('download'));
        else orig.call(this);
      };
    })()`);
    const firstName = await cdp.eval(`document.querySelector('.tile figcaption .name').innerText`);
    await cdp.eval(`document.querySelector('.tile .tile-dl').click()`);
    await sleep(250);
    const singleDl = await cdp.eval(`({ names: window.__dlNames.slice(), open: !document.getElementById('lightbox').hidden })`);
    check('右上角按钮单独下载一张照片', singleDl.names.length === 1 && singleDl.names[0] === firstName && !singleDl.open, singleDl.names.join(', '));

    // 4. 点左上角小圆点自动进入多选
    await cdp.eval(`document.querySelectorAll('.tile')[0].querySelector('.tile-check').click()`);
    await sleep(200);
    const dot1 = await cdp.eval(`({
      selecting: document.body.classList.contains('selecting'),
      barVisible: !document.getElementById('selBar').hidden,
      info: document.getElementById('selInfo').innerText,
      selected: document.querySelectorAll('.tile.selected').length
    })`);
    check('点小圆点自动进入多选并选中该张', dot1.selecting && dot1.barVisible && dot1.info === '已选 1 张' && dot1.selected === 1, dot1.info);

    // 取消最后一张选中 -> 自动退出多选
    await cdp.eval(`document.querySelectorAll('.tile')[0].querySelector('.tile-check').click()`);
    await sleep(250);
    const autoExit = await cdp.eval(`({
      selecting: document.body.classList.contains('selecting'),
      barHidden: document.getElementById('selBar').hidden,
      selected: document.querySelectorAll('.tile.selected').length,
      btnLabel: document.getElementById('selectBtn').innerText.trim()
    })`);
    check('取消最后一个小圆点后自动退出多选', !autoExit.selecting && autoExit.barHidden && autoExit.selected === 0 && autoExit.btnLabel === '选择', `selecting=${autoExit.selecting}`);

    // 重新点小圆点进入多选，继续测试多选
    await cdp.eval(`document.querySelectorAll('.tile')[0].querySelector('.tile-check').click()`);
    await sleep(200);
    await cdp.eval(`document.querySelectorAll('.tile')[1].querySelector('.tile-check').click(); document.querySelectorAll('.tile')[2].click();`);
    await sleep(250);
    const sel = await cdp.eval(`({
      info: document.getElementById('selInfo').innerText,
      selected: document.querySelectorAll('.tile.selected').length,
      dlDisabled: document.getElementById('downloadSelBtn').disabled,
      dlLabel: document.getElementById('downloadSelLabel').innerText
    })`);
    check('继续选中 3 张并更新按钮', sel.info === '已选 3 张' && sel.selected === 3 && !sel.dlDisabled && sel.dlLabel === '下载所选 (3)', `${sel.info} · ${sel.dlLabel}`);
    await cdp.screenshot('03-select-mode.png');

    // 5. 多选后逐张下载（不是 ZIP）
    await cdp.eval(`window.__dlNames = []; document.getElementById('downloadSelBtn').click()`);
    await sleep(1500);
    const multiDl = await cdp.eval(`({ names: window.__dlNames.slice(), label: document.getElementById('downloadSelLabel').innerText, toast: Array.from(document.querySelectorAll('.toast')).map(function (t) { return t.innerText; }).join(' | ') })`);
    check('下载所选逐张下载 3 张原图', multiDl.names.length === 3 && multiDl.names.every(function (n) { return !/\.zip$/i.test(n); }), multiDl.names.join(', '));
    check('多选下载按钮状态恢复', multiDl.label === '下载所选 (3)', multiDl.label);

    await cdp.eval(`document.getElementById('selectAllBtn').click()`);
    await sleep(150);
    const selAll = await cdp.eval(`document.getElementById('selInfo').innerText`);
    check('全选按钮生效', selAll === `已选 ${initial.tiles} 张`, selAll);
    await cdp.eval(`document.getElementById('cancelSelBtn').click()`);
    await sleep(150);
    check('退出选择模式清空选择', await cdp.eval(`document.getElementById('selBar').hidden && document.querySelectorAll('.tile.selected').length === 0`));

    // 6. 全局搜索（覆盖文件夹、图片、视频、音频和其它文件）
    await cdp.eval(`(() => { const i = document.getElementById('searchInput'); i.value = '旅行'; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await sleep(1200);
    const search = await cdp.eval(`({
      view: document.body.dataset.view,
      hidden: document.getElementById('searchView').hidden,
      tiles: document.querySelectorAll('#searchGrid .tile').length,
      count: document.getElementById('searchCount').innerText,
      names: Array.from(document.querySelectorAll('#searchGrid .tile .name')).map(function (e) { return e.innerText; })
    })`);
    check('搜索进入全局结果页',
      search.view === 'search' && !search.hidden && search.tiles === 5 && /找到\s*5\s*项/.test(search.count),
      `${search.tiles} 项 · ${search.count}`);
    check('全局搜索同时返回文件夹 / 图片 / 视频 / 音频 / 文件',
      /文件夹/.test(search.count) && /图片/.test(search.count) && /视频/.test(search.count)
        && /音频/.test(search.count) && /文件/.test(search.count)
        && search.names.indexOf('旅行相册') >= 0 && search.names.indexOf('旅行计划.txt') >= 0,
      `${search.names.join(' / ')} · ${search.count}`);
    await cdp.screenshot('13-global-search.png');
    await cdp.eval(`(() => { const i = document.getElementById('searchInput'); i.value = ''; i.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await sleep(1400);
    const searchExit = await cdp.eval(`({ view: document.body.dataset.view, hidden: document.getElementById('searchView').hidden, tiles: document.querySelectorAll('#grid .tile').length })`);
    check('清空搜索后回到之前的图片板块', searchExit.view === 'board' && searchExit.hidden && searchExit.tiles > 0,
      `view=${searchExit.view} tiles=${searchExit.tiles}`);

    // 7. 上传（优先用 SMOKE_PHOTO 指定的图片，否则从 preview/photos 里取第一张图）
    let uploadFile = process.env.SMOKE_PHOTO || '';
    if (!uploadFile) {
      for (const dir of [path.join(ROOT, 'preview', 'photos'), path.join(ROOT, 'preview', 'test-photos')]) {
        if (!fs.existsSync(dir)) continue;
        const f = fs.readdirSync(dir).find((n) => /\.(jpe?g|png|webp|gif|bmp)$/i.test(n));
        if (f) { uploadFile = path.join(dir, f); break; }
      }
    }
    if (!uploadFile) throw new Error('没有找到测试图片，请把一张图片放进 preview/photos/ 再运行');
    const obj = await cdp.send('Runtime.evaluate', { expression: `document.getElementById('fileInput')` });
    await cdp.send('DOM.setFileInputFiles', { files: [uploadFile], objectId: obj.result.objectId });
    await sleep(1800);
    const afterUpload = await cdp.eval(`({
      tiles: document.querySelectorAll('.tile').length,
      total: document.getElementById('countLine').innerText,
      badge: document.querySelectorAll('.badge-new').length,
      toast: Array.from(document.querySelectorAll('.toast')).map(function (t) { return t.innerText; }).join(' | '),
      panel: document.getElementById('uploadPanel').hidden ? '' : document.getElementById('upFile').innerText
    })`);
    check('上传文件默认保存到 /sdcard/download/Kizuna',
      afterUpload.tiles === initial.tiles
        && /已上传 1 个文件到 \/sdcard\/download\/Kizuna/.test(afterUpload.toast),
      `${afterUpload.tiles} 个图片 · ${afterUpload.toast}`);
    check('上传图片自动归入“图片”目录', /（图片 1）/.test(afterUpload.panel), afterUpload.panel);
    await cdp.screenshot('04-after-upload.png');

    // 8. 用临时照片验证删除（不删除固定夹具）
    const tempPhoto = await seedMedia('image', 'smoke-delete.jpg');
    await sleep(350);
    await cdp.eval(`document.getElementById('refreshBtn').click()`);
    await sleep(900);
    const seededPhotoCount = await cdp.eval(`document.querySelectorAll('#grid .tile').length`);
    check('可生成临时照片用于删除回归', tempPhoto.ok && !!tempPhoto.name && seededPhotoCount === initial.tiles + 1,
      `${tempPhoto.name} · tiles=${seededPhotoCount}`);
    await cdp.eval(`Array.from(document.querySelectorAll('#grid .tile')).find(function (t) {
      return t.querySelector('.name').innerText === ${JSON.stringify(tempPhoto.name)};
    }).click()`);
    await sleep(700);
    await cdp.eval(`document.getElementById('lbDelete').click()`);
    await sleep(300);
    const confirm = await cdp.eval(`({ shown: !document.getElementById('confirmModal').hidden, title: document.getElementById('confirmTitle').innerText })`);
    check('删除前弹出确认框', confirm.shown && /删除/.test(confirm.title), confirm.title);
    await cdp.screenshot('05-confirm-delete.png');
    await cdp.eval(`document.getElementById('confirmOk').click()`);
    await sleep(1200);
    const afterDelete = await cdp.eval(`({
      tiles: document.querySelectorAll('.tile').length,
      lbOpen: !document.getElementById('lightbox').hidden,
      toast: Array.from(document.querySelectorAll('.toast')).map(t => t.innerText).join(' | ')
    })`);
    check('删除照片并刷新列表', afterDelete.tiles === initial.tiles && /已删除 1 张照片/.test(afterDelete.toast), `tiles=${afterDelete.tiles} ${afterDelete.toast}`);
    check('删除后预览切换到相邻照片', afterDelete.lbOpen, `lightbox open=${afterDelete.lbOpen}`);
    await cdp.eval(`document.getElementById('lbClose').click()`);
    await sleep(200);

    // 7. 排序
    await cdp.eval(`(() => { const s = document.getElementById('sortSelect'); s.value = 'name'; s.dispatchEvent(new Event('change', { bubbles: true })); })()`);
    await sleep(1200);
    const sorted = await cdp.eval(`Array.from(document.querySelectorAll('.tile figcaption .name')).map(e => e.innerText).slice(0, 3)`);
    check('按名称排序生效', sorted.length === 3 && sorted.join('') === sorted.slice().sort((a, b) => a.localeCompare(b, 'zh-CN')).join(''), sorted.join(' / '));

    // 9. 返回首页 -> 视频板块
    await cdp.eval(`document.getElementById('homeNav').click()`);
    await sleep(350);
    check('点首页按钮返回首页', await cdp.eval(`document.body.dataset.view === 'home' && !document.getElementById('dashboard').hidden && document.getElementById('boardView').hidden`));

    // 9b. 手机文件夹
    await cdp.eval(`document.querySelector('.cat-card[data-kind="file"]').click()`);
    await sleep(900);
    const filesRoot = await cdp.eval(`({
      view: document.body.dataset.view,
      tiles: document.querySelectorAll('#filesGrid .tile').length,
      count: document.getElementById('filesCount').innerText,
      title: document.getElementById('filesTitle').innerText,
      crumbs: Array.from(document.querySelectorAll('#fileCrumbs .crumb-btn')).map(function (e) { return e.innerText; }),
      names: Array.from(document.querySelectorAll('#filesGrid .tile .name')).map(function (e) { return e.innerText; }),
      folders: document.querySelectorAll('#filesGrid .file-tile.folder').length,
      sideRoots: document.querySelectorAll('#filesRoots .files-root').length,
      sideMeters: document.querySelectorAll('#filesRoots .files-root-meter').length,
      sideActive: document.querySelectorAll('#filesRoots .files-root.active').length,
      rows: document.querySelectorAll('#filesGrid .file-row').length,
      checks: document.querySelectorAll('#filesGrid .row-check').length
    })`);
    check('点文件卡片进入手机文件夹', filesRoot.view === 'files' && filesRoot.tiles >= 5 && /共\s*\d+\s*项/.test(filesRoot.count)
      && filesRoot.folders >= 1 && filesRoot.names.indexOf('download') >= 0,
      `${filesRoot.tiles} 项 · ${filesRoot.count}`);
    check('文件列表显示根目录面包屑与混合文件', filesRoot.crumbs.length === 1 && filesRoot.names.indexOf('旅行相册') >= 0 && filesRoot.names.indexOf('旅行计划.txt') >= 0,
      filesRoot.names.join(' / '));
    check('文件页为双栏结构并显示磁盘区容量',
      filesRoot.sideRoots === 1 && filesRoot.sideMeters === 1 && filesRoot.sideActive === 1
        && filesRoot.rows === filesRoot.tiles && filesRoot.checks === filesRoot.tiles
        && /内部存储|预览文件/.test(filesRoot.title),
      `roots=${filesRoot.sideRoots} rows=${filesRoot.rows} title=${filesRoot.title}`);
    await cdp.screenshot('14-files-board.png');

    await cdp.eval(`Array.from(document.querySelectorAll('#filesGrid .tile')).find(function (t) {
      return t.querySelector('.name').innerText === 'download';
    }).click()`);
    await sleep(700);
    await cdp.eval(`Array.from(document.querySelectorAll('#filesGrid .tile')).find(function (t) {
      return t.querySelector('.name').innerText === 'Kizuna';
    }).click()`);
    await sleep(700);
    const uploadFolders = await cdp.eval(`Array.from(document.querySelectorAll('#filesGrid .tile .name')).map(function (e) { return e.innerText; })`);
    check('上传文件位于 /sdcard/download/Kizuna 并按类型归类', uploadFolders.indexOf('图片') >= 0, uploadFolders.join(' / '));
    await cdp.eval(`document.getElementById('filesUpBtn').click()`);
    await sleep(500);
    await cdp.eval(`document.getElementById('filesUpBtn').click()`);
    await sleep(600);

    await cdp.eval(`Array.from(document.querySelectorAll('#filesGrid .tile')).find(function (t) { return t.querySelector('.name').innerText === '旅行相册'; }).click()`);
    await sleep(900);
    const filesSub = await cdp.eval(`({
      tiles: document.querySelectorAll('#filesGrid .tile').length,
      crumbs: Array.from(document.querySelectorAll('#fileCrumbs .crumb-btn')).map(function (e) { return e.innerText; }),
      names: Array.from(document.querySelectorAll('#filesGrid .tile .name')).map(function (e) { return e.innerText; }),
      canGoUp: !document.getElementById('filesUpBtn').disabled
    })`);
    check('进入子文件夹并显示路径', filesSub.tiles === 2 && filesSub.crumbs.length === 2 && filesSub.canGoUp
      && filesSub.names.indexOf('备注.txt') >= 0 && filesSub.names.indexOf('封面.jpg') >= 0, filesSub.names.join(' / '));

    await cdp.eval(`(() => {
      const i = document.getElementById('fileSearchInput');
      i.value = '封面';
      i.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await sleep(1100);
    const scopedSearch = await cdp.eval(`({
      mode: document.querySelector('#filesView .files-list-label') ? document.getElementById('filesScopeHint').innerText : '',
      count: document.getElementById('filesCount').innerText,
      names: Array.from(document.querySelectorAll('#filesGrid .tile .name')).map(function (e) { return e.innerText; }),
      rows: document.querySelectorAll('#filesGrid .file-row').length,
      tip: document.getElementById('filesSortHint').innerText
    })`);
    check('文件页搜索只查当前文件夹及其子文件夹',
      /仅当前文件夹/.test(scopedSearch.count) && scopedSearch.rows === 1
        && scopedSearch.names.length === 1 && scopedSearch.names[0] === '封面.jpg',
      `${scopedSearch.count} · ${scopedSearch.names.join(' / ')}`);
    await cdp.eval(`(() => {
      const i = document.getElementById('fileSearchInput');
      i.value = '';
      i.dispatchEvent(new Event('input', { bubbles: true }));
    })()`);
    await sleep(1500);
    const scopedCleared = await cdp.eval(`({
      rows: document.querySelectorAll('#filesGrid .file-row').length,
      crumbs: Array.from(document.querySelectorAll('#fileCrumbs .crumb-btn')).map(function (e) { return e.innerText; }),
      placeholder: document.getElementById('fileSearchInput').getAttribute('placeholder')
    })`);
    check('清空文件内搜索后回到当前文件夹',
      scopedCleared.rows === 2 && scopedCleared.crumbs.length === 2
        && /搜索此文件夹/.test(scopedCleared.placeholder),
      `${scopedCleared.rows} 项 · ${scopedCleared.crumbs.join(' / ')}`);

    await cdp.eval(`document.getElementById('filesUpBtn').click()`);
    await sleep(800);

    await cdp.eval(`document.getElementById('filesRecentBtn').click()`);
    await sleep(1000);
    const recent = await cdp.eval(`({
      mode: document.getElementById('filesScopeHint').innerText,
      active: document.getElementById('filesRecentBtn').classList.contains('active'),
      disabled: document.getElementById('fileSearchInput').disabled,
      crumbsHidden: document.getElementById('fileCrumbs').hidden,
      rows: document.querySelectorAll('#filesGrid .file-row').length,
      names: Array.from(document.querySelectorAll('#filesGrid .tile .name')).map(function (e) { return e.innerText; }),
      count: document.getElementById('filesCount').innerText
    })`);
    check('最近文件视图按修改时间显示全部文件',
      /最近/.test(recent.mode) && recent.active && recent.disabled && recent.crumbsHidden
        && recent.rows >= 6 && recent.names.indexOf('备注.txt') >= 0 && /共\s*\d+\s*项/.test(recent.count),
      `${recent.rows} 项 · ${recent.count}`);
    await cdp.screenshot('15-recent-files.png');
    await cdp.eval(`document.querySelector('#filesRoots .files-root').click()`);
    await sleep(900);

    await cdp.eval(`document.getElementById('newFolderBtn').click()`);
    await sleep(200);
    const folderModal = await cdp.eval(`({ shown: !document.getElementById('inputModal').hidden, title: document.getElementById('inputTitle').innerText })`);
    check('新建文件夹弹出输入框', folderModal.shown && /新建文件夹/.test(folderModal.title), folderModal.title);
    await cdp.eval(`(() => {
      const i = document.getElementById('inputField');
      i.value = '预览测试文件夹';
      i.dispatchEvent(new Event('input', { bubbles: true }));
      document.getElementById('inputOk').click();
    })()`);
    await sleep(1000);
    const folderCreated = await cdp.eval(`Array.from(document.querySelectorAll('#filesGrid .tile .name')).some(function (e) { return e.innerText === '预览测试文件夹'; })`);
    check('在手机文件夹中新建文件夹', folderCreated);

    await cdp.eval(`Array.from(document.querySelectorAll('#filesGrid .tile')).find(function (t) { return t.querySelector('.name').innerText === '预览测试文件夹'; }).querySelector('.tile-more').click()`);
    await sleep(250);
    check('打开文件操作菜单', await cdp.eval(`!document.getElementById('fileMenu').hidden`));
    await cdp.eval(`document.getElementById('fileMenuDelete').click()`);
    await sleep(250);
    await cdp.eval(`document.getElementById('confirmOk').click()`);
    await sleep(1000);
    const folderDeleted = await cdp.eval(`Array.from(document.querySelectorAll('#filesGrid .tile .name')).every(function (e) { return e.innerText !== '预览测试文件夹'; })`);
    check('删除文件夹并刷新列表', folderDeleted);
    await cdp.eval(`document.getElementById('filesBackBtn').click()`);
    await sleep(300);

    await cdp.eval(`document.querySelector('.cat-card[data-kind="video"]').click()`);
    await sleep(1200);
    const vid = await cdp.eval(`({
      view: document.body.dataset.view,
      tiles: document.querySelectorAll('#grid .tile').length,
      count: document.getElementById('countLine').innerText,
      play: document.querySelectorAll('#grid .tile-play').length,
      accept: document.getElementById('fileInput').getAttribute('accept'),
      uploadLabel: document.getElementById('uploadLabel').innerText,
      thumb: (function(){ var i = document.querySelector('#grid .tile img'); return i ? { src: i.getAttribute('src'), loaded: i.classList.contains('loaded') } : null; })()
    })`);
    await cdp.screenshot('07-video-board.png');
    for (let round = 0; round < 12 && !(vid.thumb && vid.thumb.loaded); round++) {
      await sleep(200);
      const thumbNow = await cdp.eval(`(function(){ var i = document.querySelector('#grid .tile img'); return i ? { src: i.getAttribute('src'), loaded: i.classList.contains('loaded') } : null; })()`);
      if (thumbNow) vid.thumb = thumbNow;
    }
    check('点视频卡片进入视频板块', vid.view === 'board' && vid.tiles > 0 && /共 \d+ 个视频/.test(vid.count), `${vid.tiles} 个 · ${vid.count}`);
    check('视频板块支持上传任意文件并显示播放角标', vid.accept === '' && vid.uploadLabel === '上传文件' && vid.play === vid.tiles, `${vid.accept || '(任意)'} · ${vid.uploadLabel}`);
    check('视频缩略图（预览模式为占位图）加载', !!vid.thumb && vid.thumb.loaded && /media-thumb\/video\//.test(vid.thumb.src), vid.thumb ? vid.thumb.src : 'no thumb');
    await cdp.eval(`document.querySelector('#grid .tile').click()`);
    await sleep(700);
    const vlb = await cdp.eval(`({
      open: !document.getElementById('lightbox').hidden,
      videoHidden: document.getElementById('lbVideo').hidden,
      imgHidden: document.getElementById('lbImg').hidden,
      src: document.getElementById('lbVideo').getAttribute('src') || '',
      download: document.getElementById('lbDownload').getAttribute('href') || '',
      name: document.getElementById('lbName').innerText
    })`);
    check('点击视频打开播放器', vlb.open && !vlb.videoHidden && vlb.imgHidden && /\/api\/media\/video\//.test(vlb.src), vlb.name);
    check('视频下载链接指向原文件', /^\/api\/media-download\/video\//.test(vlb.download), vlb.download);
    await cdp.screenshot('08-video-lightbox.png');
    await cdp.eval(`document.getElementById('lbClose').click()`);
    await sleep(200);

    const videoName = fs.readdirSync(path.join(ROOT, 'preview', 'videos')).find((n) => /\.(mp4|webm|mov|mkv)$/i.test(n));
    if (!videoName) throw new Error('没有找到测试视频，请把一段短视频放进 preview/videos/ 再运行');
    const vObj = await cdp.send('Runtime.evaluate', { expression: `document.getElementById('fileInput')` });
    await cdp.send('DOM.setFileInputFiles', { files: [path.join(ROOT, 'preview', 'videos', videoName)], objectId: vObj.result.objectId });
    await sleep(2600);
    const vAfter = await cdp.eval(`({
      tiles: document.querySelectorAll('#grid .tile').length,
      toast: Array.from(document.querySelectorAll('.toast')).map(function (t) { return t.innerText; }).join(' | '),
      panel: document.getElementById('uploadPanel').hidden ? '' : document.getElementById('upFile').innerText
    })`);
    check('上传视频自动进入默认目录不改变媒体列表',
      vAfter.tiles === vid.tiles && /已上传 1 个文件到 \/sdcard\/download\/Kizuna/.test(vAfter.toast),
      `tiles=${vAfter.tiles} · ${vAfter.toast}`);
    check('上传视频自动归入“视频”目录', /（视频 1）/.test(vAfter.panel), vAfter.panel);
    const tempVideo = await seedMedia('video', 'smoke-delete.webm');
    await sleep(350);
    await cdp.eval(`document.getElementById('refreshBtn').click()`);
    await sleep(900);
    await cdp.eval(`Array.from(document.querySelectorAll('#grid .tile')).find(function (t) {
      return t.querySelector('.name').innerText === ${JSON.stringify(tempVideo.name)};
    }).click()`);
    await sleep(600);
    await cdp.eval(`document.getElementById('lbDelete').click()`);
    await sleep(300);
    await cdp.eval(`document.getElementById('confirmOk').click()`);
    await sleep(1300);
    const vDel = await cdp.eval(`({
      tiles: document.querySelectorAll('#grid .tile').length,
      toast: Array.from(document.querySelectorAll('.toast')).map(function (t) { return t.innerText; }).join(' | '),
      lbOpen: !document.getElementById('lightbox').hidden
    })`);
    check('删除视频并刷新列表', vDel.tiles === vid.tiles && /已删除 1 个视频/.test(vDel.toast), `tiles=${vDel.tiles} · ${vDel.toast}`);
    if (vDel.lbOpen) {
      await cdp.eval(`document.getElementById('lbClose').click()`);
      await sleep(150);
    }

    // 10. 返回首页 -> 音频板块
    await cdp.eval(`document.getElementById('homeNav').click()`);
    await sleep(350);
    await cdp.eval(`document.querySelector('.cat-card[data-kind="audio"]').click()`);
    await sleep(1200);
    const aud = await cdp.eval(`({
      view: document.body.dataset.view,
      tiles: document.querySelectorAll('#grid .tile').length,
      covers: document.querySelectorAll('#grid .tile-audio-cover').length,
      count: document.getElementById('countLine').innerText,
      accept: document.getElementById('fileInput').getAttribute('accept'),
      uploadLabel: document.getElementById('uploadLabel').innerText
    })`);
    check('点音频卡片进入音频板块', aud.view === 'board' && aud.tiles > 0 && /共 \d+ 首音频/.test(aud.count), `${aud.tiles} 首 · ${aud.count}`);
    check('音频板块支持上传任意文件并显示封面', aud.accept === '' && aud.uploadLabel === '上传文件' && aud.covers === aud.tiles, `${aud.accept || '(任意)'} · ${aud.uploadLabel}`);
    await cdp.screenshot('09-audio-board.png');

    await cdp.eval(`document.querySelector('#grid .tile').click()`);
    await sleep(650);
    const alb = await cdp.eval(`({
      open: !document.getElementById('lightbox').hidden,
      cardHidden: document.getElementById('lbAudioCard').hidden,
      src: document.getElementById('lbAudio').getAttribute('src') || '',
      title: document.getElementById('lbAudioTitle').innerText,
      download: document.getElementById('lbDownload').getAttribute('href') || ''
    })`);
    check('点击音频打开播放卡片', alb.open && !alb.cardHidden && !!alb.title && /\/api\/media\/audio\//.test(alb.src), alb.title);
    check('音频下载链接指向原文件', /^\/api\/media-download\/audio\//.test(alb.download), alb.download);
    await cdp.screenshot('10-audio-lightbox.png');
    await cdp.eval(`document.getElementById('lbClose').click()`);
    await sleep(200);

    const audioName = fs.readdirSync(path.join(ROOT, 'preview', 'audio')).find((n) => /\.(mp3|m4a|wav|flac|ogg)$/i.test(n));
    if (!audioName) throw new Error('没有找到测试音频，请把一个音频文件放进 preview/audio/ 再运行');
    const aObj = await cdp.send('Runtime.evaluate', { expression: `document.getElementById('fileInput')` });
    await cdp.send('DOM.setFileInputFiles', { files: [path.join(ROOT, 'preview', 'audio', audioName)], objectId: aObj.result.objectId });
    await sleep(2600);
    const aAfter = await cdp.eval(`({
      tiles: document.querySelectorAll('#grid .tile').length,
      toast: Array.from(document.querySelectorAll('.toast')).map(function (t) { return t.innerText; }).join(' | '),
      panel: document.getElementById('uploadPanel').hidden ? '' : document.getElementById('upFile').innerText
    })`);
    check('上传音频自动进入默认目录不改变媒体列表',
      aAfter.tiles === aud.tiles && /已上传 1 个文件到 \/sdcard\/download\/Kizuna/.test(aAfter.toast),
      `tiles=${aAfter.tiles} · ${aAfter.toast}`);
    check('上传音频自动归入“音频”目录', /（音频 1）/.test(aAfter.panel), aAfter.panel);
    const tempAudio = await seedMedia('audio', 'smoke-delete.mp3');
    await sleep(350);
    await cdp.eval(`document.getElementById('refreshBtn').click()`);
    await sleep(900);
    await cdp.eval(`Array.from(document.querySelectorAll('#grid .tile')).find(function (t) {
      return t.querySelector('.name').innerText === ${JSON.stringify(tempAudio.name)};
    }).click()`);
    await sleep(600);
    await cdp.eval(`document.getElementById('lbDelete').click()`);
    await sleep(300);
    await cdp.eval(`document.getElementById('confirmOk').click()`);
    await sleep(1300);
    const aDel = await cdp.eval(`({
      tiles: document.querySelectorAll('#grid .tile').length,
      toast: Array.from(document.querySelectorAll('.toast')).map(function (t) { return t.innerText; }).join(' | '),
      lbOpen: !document.getElementById('lightbox').hidden
    })`);
    check('删除音频并刷新列表', aDel.tiles === aud.tiles && /已删除 1 首音频/.test(aDel.toast), `tiles=${aDel.tiles} · ${aDel.toast}`);
    if (aDel.lbOpen) {
      await cdp.eval(`document.getElementById('lbClose').click()`);
      await sleep(150);
    }

    // 11. 网页投屏（PC 预览模式只验证页面与状态）
    await cdp.eval(`document.getElementById('screenNav').click()`);
    await sleep(900);
    const screenView = await cdp.eval(`({
      view: document.body.dataset.view,
      visible: !document.getElementById('screenView').hidden,
      title: document.title,
      pill: document.getElementById('screenStatePill').innerText,
      placeholder: document.getElementById('screenPlaceholderTitle').innerText,
      keys: document.querySelectorAll('[data-screen-action]').length,
      controlsDisabled: Array.from(document.querySelectorAll('[data-screen-action]')).every(function (b) { return b.disabled; }) &&
        document.getElementById('screenTextInput').disabled && document.getElementById('screenTextSend').disabled,
      sideActive: document.querySelectorAll('.side-btn.active').length,
      streamSrc: document.getElementById('screenImg').getAttribute('src') || ''
    })`);
    check('侧栏可打开网页投屏页', screenView.view === 'screen' && screenView.visible && /网页投屏/.test(screenView.title) && screenView.sideActive === 1,
      `${screenView.title} · active=${screenView.sideActive}`);
    check('PC 预览模式显示未开启提示且控制全部禁用', screenView.pill === 'PC 预览' && /PC 预览模式不提供真实投屏/.test(screenView.placeholder) &&
      screenView.keys >= 5 && screenView.controlsDisabled && !screenView.streamSrc,
      `${screenView.pill} · keys=${screenView.keys}`);
    await cdp.screenshot('16-screen-view.png');
    await cdp.eval(`document.getElementById('screenBackBtn').click()`);
    await sleep(350);
    const screenBack = await cdp.eval(`({
      view: document.body.dataset.view,
      dashboard: !document.getElementById('dashboard').hidden,
      screenHidden: document.getElementById('screenView').hidden
    })`);
    check('投屏页返回首页', screenBack.view === 'home' && screenBack.dashboard && screenBack.screenHidden, screenBack.view);

    // 11b. 剪贴板共享
    await cdp.eval(`document.getElementById('clipboardToolBtn').click()`);
    await sleep(1000);
    const clip = await cdp.eval(`({
      view: document.body.dataset.view,
      visible: !document.getElementById('clipboardView').hidden,
      title: document.title,
      text: document.getElementById('clipboardEditor').value,
      pill: document.getElementById('clipboardStatePill').innerText,
      readBackDisabled: document.getElementById('clipboardReadPhoneBtn').disabled
    })`);
    check('打开剪贴板共享页并读取手机剪贴板', clip.view === 'clipboard' && clip.visible && /剪贴板共享/.test(clip.title) &&
      clip.text.length > 0 && (/手机|电脑写入/.test(clip.pill)) && !clip.readBackDisabled,
      `${clip.title} · ${clip.pill}`);
    await cdp.eval(`(() => {
      const e = document.getElementById('clipboardEditor');
      e.value = 'Hikari 剪贴板测试';
      e.dispatchEvent(new Event('input', { bubbles: true }));
      document.getElementById('clipboardSendBtn').click();
    })()`);
    await sleep(800);
    const clipSent = await cdp.eval(`(async () => {
      const d = await (await fetch('/api/clipboard')).json();
      return {
        server: d.text,
        editor: document.getElementById('clipboardEditor').value,
        toast: Array.from(document.querySelectorAll('.toast')).map(function (t) { return t.innerText; }).join(' | '),
        pill: document.getElementById('clipboardStatePill').innerText
      };
    })()`);
    check('从电脑发送剪贴板内容到手机', clipSent.server === 'Hikari 剪贴板测试' && clipSent.editor === 'Hikari 剪贴板测试' &&
      /已发送到手机剪贴板/.test(clipSent.toast) && clipSent.pill.indexOf('电脑写入') >= 0, clipSent.pill);
    const clipHistory = await cdp.eval(`({
      items: document.querySelectorAll('#clipboardHistoryList .clipboard-history-item').length,
      first: (document.querySelector('#clipboardHistoryList .clipboard-history-item') || {}).innerText || ''
    })`);
    check('剪贴板历史显示并记录最新内容', clipHistory.items > 0 && /剪贴板测试/.test(clipHistory.first),
      `历史 ${clipHistory.items} 条`);
    await cdp.screenshot('18b-clipboard-history.png');
    await cdp.eval(`(() => { window.confirm = function () { return true; }; document.getElementById('clipboardHistoryClearBtn').click(); })()`);
    await sleep(700);
    const clipHistoryCleared = await cdp.eval(`(async () => {
      const d = await (await fetch('/api/clipboard')).json();
      return {
        items: document.querySelectorAll('#clipboardHistoryList .clipboard-history-item').length,
        server: Array.isArray(d.history) ? d.history.length : -1
      };
    })()`);
    check('清空剪贴板历史', clipHistoryCleared.items === 0 && clipHistoryCleared.server === 0,
      `本地 ${clipHistoryCleared.items} 条 / 服务端 ${clipHistoryCleared.server} 条`);
    await cdp.screenshot('18-clipboard-view.png');
    await cdp.eval(`document.getElementById('clipboardBackBtn').click()`);
    await sleep(400);

    // 11c. Shizuku 终端（预览模式）
    await cdp.eval(`document.getElementById('adbToolBtn').click()`);
    await sleep(1000);
    const adb0 = await cdp.eval(`({
      view: document.body.dataset.view,
      visible: !document.getElementById('adbView').hidden,
      title: document.title,
      pill: document.getElementById('adbStatePill').innerText,
      execDisabled: document.getElementById('adbExecBtn').disabled,
      requestDisabled: document.getElementById('adbRequestBtn').disabled,
      guide: document.getElementById('adbGuideText').innerText
    })`);
    check('打开 Shizuku 终端页并显示授权状态', adb0.view === 'adb' && adb0.visible && /Shizuku/.test(adb0.title) &&
      (adb0.execDisabled
        ? (!adb0.requestDisabled && /未授权|等待授权/.test(adb0.pill))
        : (adb0.requestDisabled && /已授权/.test(adb0.pill))),
      `${adb0.title} · ${adb0.pill}`);
    if (adb0.execDisabled) {
      await cdp.eval(`document.getElementById('adbRequestBtn').click()`);
      await sleep(900);
      const adbGranted = await cdp.eval(`({
        pill: document.getElementById('adbStatePill').innerText,
        execDisabled: document.getElementById('adbExecBtn').disabled,
        requestDisabled: document.getElementById('adbRequestBtn').disabled,
        meta: document.getElementById('adbDeviceMeta').innerText
      })`);
      check('点击授权 Shizuku 后进入已授权状态', /已授权/.test(adbGranted.pill) &&
        !adbGranted.execDisabled && adbGranted.requestDisabled && /Shizuku/.test(adbGranted.meta),
        adbGranted.meta);
    }
    await cdp.eval(`(() => {
      document.getElementById('adbCommandInput').value = 'getprop ro.product.model';
      document.getElementById('adbExecBtn').click();
    })()`);
    await sleep(900);
    const adbExec = await cdp.eval(`({
      output: document.getElementById('adbOutput').innerText,
      meta: document.getElementById('adbExecMeta').innerText
    })`);
    check('Shizuku 终端命令输出显示在终端区', /Hikari Preview/.test(adbExec.output) && /getprop ro.product.model/.test(adbExec.meta),
      adbExec.meta);
    await cdp.screenshot('19-adb-view.png');
    await cdp.eval(`document.getElementById('adbBackBtn').click()`);
    await sleep(400);

    // 11d. 本机聊天
    await cdp.eval(`document.getElementById('chatToolBtn').click()`);
    await sleep(1100);
    const chat0 = await cdp.eval(`({
      view: document.body.dataset.view,
      visible: !document.getElementById('chatView').hidden,
      title: document.title,
      pill: document.getElementById('chatStatePill').innerText,
      count: document.querySelectorAll('#chatMessages .chat-msg').length,
      input: !!document.getElementById('chatInput'),
      sideActive: document.querySelectorAll('.side-btn.active').length
    })`);
    check('打开本机聊天页', chat0.view === 'chat' && chat0.visible && /本机聊天/.test(chat0.title) &&
      chat0.input && chat0.sideActive === 1, `${chat0.title} · ${chat0.pill}`);
    const chatBefore = await cdp.eval(`document.querySelectorAll('#chatMessages .chat-msg').length`);
    await cdp.eval(`(() => {
      const i = document.getElementById('chatInput');
      i.value = 'Hikari 聊天测试';
      i.dispatchEvent(new Event('input', { bubbles: true }));
      document.getElementById('chatSendBtn').click();
    })()`);
    await sleep(900);
    const chatSent = await cdp.eval(`({
      count: document.querySelectorAll('#chatMessages .chat-msg').length,
      lastText: Array.from(document.querySelectorAll('#chatMessages .chat-msg')).slice(-1).map(function (m) { return m.innerText; }).join(''),
      input: document.getElementById('chatInput').value,
      serverCount: 0
    })`);
    const chatServer = await cdp.eval(`(async () => {
      const d = await (await fetch('/api/chat/messages')).json();
      const m = d.messages[d.messages.length - 1] || {};
      return { count: d.messages.length, text: m.text || '', sender: m.sender || '' };
    })()`);
    check('聊天消息发送后显示在会话中并持久保存', chatSent.count === chatBefore + 1 &&
      /Hikari 聊天测试/.test(chatSent.lastText) && chatSent.input === '' &&
      chatServer.text === 'Hikari 聊天测试' && chatServer.sender === 'computer',
      `messages=${chatServer.count}`);
    await cdp.eval(`(async () => {
      await fetch('/api/chat/messages', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ text: '手机端同步测试', sender: 'phone' })
      });
    })()`);
    let chatSynced = null;
    for (let round = 0; round < 16; round++) {
      await sleep(300);
      chatSynced = await cdp.eval(`({
        lastText: Array.from(document.querySelectorAll('#chatMessages .chat-msg')).slice(-1).map(function (m) { return m.innerText; }).join(''),
        lastClass: (Array.from(document.querySelectorAll('#chatMessages .chat-msg')).slice(-1)[0] || {}).className || '',
        count: document.querySelectorAll('#chatMessages .chat-msg').length
      })`);
      if (/手机端同步测试/.test(chatSynced.lastText)) break;
    }
    check('手机发送的消息自动同步到电脑聊天页', /手机端同步测试/.test(chatSynced.lastText) &&
      /phone/.test(chatSynced.lastClass) && chatSynced.count === chatSent.count + 1,
      `messages=${chatSynced.count}`);

    const chatObj = await cdp.send('Runtime.evaluate', { expression: `document.getElementById('chatFileInput')` });
    await cdp.send('DOM.setFileInputFiles', { files: [uploadFile], objectId: chatObj.result.objectId });
    await sleep(1600);
    const chatAttached = await cdp.eval(`({
      hidden: document.getElementById('chatAttachment').hidden,
      name: document.getElementById('chatAttachmentName').innerText
    })`);
    check('聊天支持添加文件附件', !chatAttached.hidden && chatAttached.name.length > 0, chatAttached.name);
    await cdp.eval(`document.getElementById('chatSendBtn').click()`);
    let chatFileSent = null;
    for (let round = 0; round < 12; round++) {
      await sleep(300);
      chatFileSent = await cdp.eval(`({
        hasFile: !!document.querySelector('#chatMessages .chat-media, #chatMessages .chat-file'),
        hasPreview: (function(){
          var i = document.querySelector('#chatMessages .chat-media-thumb img');
          return !!i && i.complete && i.naturalWidth > 0;
        })(),
        fileName: ((document.querySelector('#chatMessages .chat-media-meta') || {}).textContent
          || (document.querySelector('#chatMessages .chat-msg:last-child .chat-file strong') || {}).innerText || ''),
        count: document.querySelectorAll('#chatMessages .chat-msg').length
      })`);
      if (chatFileSent.hasFile && chatFileSent.hasPreview && chatFileSent.fileName.length > 0) break;
    }
    check('聊天图片消息显示缩略预览和文件名', chatFileSent.hasFile && chatFileSent.hasPreview && chatFileSent.fileName.length > 0,
      `${chatFileSent.fileName} · messages=${chatFileSent.count}`);
    await cdp.screenshot('20-chat-view.png');

    await cdp.eval(`document.getElementById('chatClearBtn').click()`);
    await sleep(250);
    await cdp.eval(`document.getElementById('confirmOk').click()`);
    await sleep(700);
    const chatCleared = await cdp.eval(`({
      count: document.querySelectorAll('#chatMessages .chat-msg').length,
      text: document.getElementById('chatMessageCount').innerText
    })`);
    check('可清空本机聊天记录', chatCleared.count === 0, chatCleared.text);
    await cdp.eval(`document.getElementById('chatBackBtn').click()`);
    await sleep(400);

    // 11. 移动端视口
    await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
    await load(BASE_URL + '/');
    await sleep(800);
    const mobile = await cdp.eval(`({
      view: document.body.dataset.view,
      cards: document.querySelectorAll('.cat-card').length,
      overflow: document.documentElement.scrollWidth - window.innerWidth,
      navPosition: getComputedStyle(document.querySelector('.sidebar')).position
    })`);
    check('手机视口首页无横向溢出且底部导航生效', mobile.view === 'home' && mobile.cards === 11 && mobile.overflow <= 1 && mobile.navPosition === 'fixed', `overflow=${mobile.overflow}px cards=${mobile.cards}`);
    await cdp.screenshot('11-mobile-home.png');
    await cdp.eval(`document.querySelector('.cat-card[data-kind="image"]').click()`);
    await sleep(1000);
    const mobileBoard = await cdp.eval(`({
      tiles: document.querySelectorAll('#grid .tile').length,
      overflow: document.documentElement.scrollWidth - window.innerWidth
    })`);
    check('手机视口图片板块无横向溢出', mobileBoard.tiles > 0 && mobileBoard.overflow <= 1, `overflow=${mobileBoard.overflow}px tiles=${mobileBoard.tiles}`);
    await cdp.screenshot('12-mobile-board.png');
    await cdp.eval(`document.getElementById('screenNav').click()`);
    await sleep(900);
    const mobileScreen = await cdp.eval(`({
      view: document.body.dataset.view,
      visible: !document.getElementById('screenView').hidden,
      overflow: document.documentElement.scrollWidth - window.innerWidth,
      keys: document.querySelectorAll('[data-screen-action]').length
    })`);
    check('手机视口投屏页无横向溢出', mobileScreen.view === 'screen' && mobileScreen.visible && mobileScreen.overflow <= 1 && mobileScreen.keys >= 5,
      `overflow=${mobileScreen.overflow}px keys=${mobileScreen.keys}`);
    await cdp.screenshot('17-mobile-screen.png');

    ws.close();
  } finally {
    child.kill();
    await sleep(300);
    try { await fsp.rm(profile, { recursive: true, force: true }); } catch { /* ignore */ }
  }

  const failed = results.filter((r) => !r.ok);
  console.log(`\n共 ${results.length} 项，通过 ${results.length - failed.length} 项，失败 ${failed.length} 项`);
  if (failed.length) process.exit(1);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
