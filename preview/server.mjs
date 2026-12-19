#!/usr/bin/env node
/**
 * Hikari · PC 预览服务器
 *
 * 作用：在电脑上直接运行与手机 App 完全一致的网页界面和 HTTP API，
 *      用本地文件夹模拟手机相册，方便没有手机时预览、调试和演示。
 *      手机 App 上的真实实现见 app/src/main/java/com/Yume/hikari/PhotoServer.java。
 *
 * 用法：
 *   node preview/server.mjs                     # 默认端口 8090，目录 preview/{photos,videos,audio}
 *   node preview/server.mjs --port 9000
 *   node preview/server.mjs --photos "D:/我的照片"
 *   node preview/server.mjs --videos "D:/我的视频" --audio "D:/我的音乐"
 *   node preview/server.mjs --files "D:/我的文件"
 *   node preview/server.mjs --pair-code 123456   # 固定配对码（默认随机并打印在本终端）
 * 然后浏览器打开 http://localhost:8090
 */
import http from 'node:http';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..');
const INDEX_HTML = path.join(ROOT, 'app', 'src', 'main', 'assets', 'web', 'index.html');
const PAIR_HTML = path.join(ROOT, 'app', 'src', 'main', 'assets', 'web', 'pair.html');
const I18N_JS = path.join(ROOT, 'app', 'src', 'main', 'assets', 'web', 'i18n.js');

const args = process.argv.slice(2);
function argValue(flag, fallback) {
  const i = args.indexOf(flag);
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback;
}

const PORT = Number(argValue('--port', process.env.PORT || 8090));
const PHOTOS_DIR = path.resolve(argValue('--photos', process.env.PHOTOS_DIR || path.join(__dirname, 'photos')));
const VIDEOS_DIR = path.resolve(argValue('--videos', process.env.VIDEOS_DIR || path.join(__dirname, 'videos')));
const AUDIO_DIR = path.resolve(argValue('--audio', process.env.AUDIO_DIR || path.join(__dirname, 'audio')));
const FILES_DIR = path.resolve(argValue('--files', process.env.FILES_DIR || path.join(__dirname, 'files')));
const MAX_UPLOAD = 300 * 1024 * 1024;
const PAIR_CODE_FIXED = String(argValue('--pair-code', process.env.HIKARI_PAIR_CODE || '')).trim();
const PAIR_STATE_FILE = path.resolve(argValue('--pair-state',
  process.env.HIKARI_PAIR_STATE || path.join(__dirname, '.pair-tokens.json')));
const PAIR_COOKIE_CLIENT = 'hikari_cid';
const PAIR_COOKIE_AUTH = 'hikari_pair';
const PAIR_COOKIE_MAX_AGE = 315360000;
const PAIR_CODE_TTL_MS = 5 * 60 * 1000;
const PAIR_MAX_ATTEMPTS = 5;
const PAIR_MAX_PENDING = 32;
const PREVIEW_LANG_RAW = String(argValue('--lang', process.env.KIZUNA_LANG || 'zh-CN')).replace('_', '-');
const PREVIEW_LANG = ['zh-CN', 'zh-TW', 'en', 'ja'].includes(PREVIEW_LANG_RAW) ? PREVIEW_LANG_RAW : 'zh-CN';
if (PAIR_CODE_FIXED && !/^\d{6}$/.test(PAIR_CODE_FIXED)) {
  throw new Error('--pair-code 必须是 6 位数字');
}

const IMAGE_EXTS = new Set(['.jpg', '.jpeg', '.png', '.webp', '.gif', '.bmp', '.heic', '.heif', '.avif']);
const VIDEO_EXTS = new Set(['.mp4', '.m4v', '.webm', '.mov', '.mkv', '.3gp', '.3g2', '.avi', '.ts', '.m2ts', '.flv', '.wmv']);
const AUDIO_EXTS = new Set(['.mp3', '.m4a', '.aac', '.wav', '.flac', '.ogg', '.oga', '.opus', '.wma', '.amr', '.ape']);
const DIRS = { image: PHOTOS_DIR, video: VIDEOS_DIR, audio: AUDIO_DIR };
const EXTS = { image: IMAGE_EXTS, video: VIDEO_EXTS, audio: AUDIO_EXTS };
const DEFAULT_EXT = { image: '.jpg', video: '.mp4', audio: '.mp3' };
const CLIPBOARD_MAX = 200000;
const previewClipboard = {
  text: '在手机剪贴板中复制的文字会显示在这里。',
  source: 'phone',
  readable: true,
  updatedAt: Date.now()
};
const previewClipboardHistory = [
  { text: previewClipboard.text, source: 'phone', time: previewClipboard.updatedAt }
];
function recordPreviewClipboard(text, source) {
  if (!text) return;
  const existing = previewClipboardHistory.findIndex((item) => item.text === text);
  if (existing >= 0) previewClipboardHistory.splice(existing, 1);
  previewClipboardHistory.unshift({ text, source: source || 'phone', time: Date.now() });
  if (previewClipboardHistory.length > 50) previewClipboardHistory.length = 50;
}
const previewAdb = {
  available: true, running: true, granted: false, connected: false,
  permissionRequested: false, mode: 'shizuku', uid: 0, shizukuVersion: 'v13.1.5',
  preview: true, lastError: '',
  message: '预览模式：点击「授权 Shizuku」模拟授权'
};
const previewChat = {
  device: 'Hikari Preview',
  max: 500,
  messages: [{
    id: 'welcome',
    sender: 'phone',
    text: '欢迎使用 Hikari 本机聊天！\n这里记录的内容保存在手机上，电脑刷新页面后仍然可以查看。',
    timestamp: Date.now()
  }]
};
let previewChatSeq = 0;
function previewChatSnapshot() {
  return {
    ok: true, device: previewChat.device, messages: previewChat.messages,
    total: previewChat.messages.length, max: previewChat.max
  };
}
const MIME = {
  '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp',
  '.gif': 'image/gif', '.bmp': 'image/bmp', '.heic': 'image/heic', '.heif': 'image/heif',
  '.avif': 'image/avif', '.html': 'text/html; charset=utf-8', '.svg': 'image/svg+xml',
  '.zip': 'application/zip', '.json': 'application/json; charset=utf-8',
  '.mp4': 'video/mp4', '.m4v': 'video/x-m4v', '.webm': 'video/webm', '.mov': 'video/quicktime',
  '.mkv': 'video/x-matroska', '.3gp': 'video/3gpp', '.3g2': 'video/3gpp', '.avi': 'video/x-msvideo',
  '.ts': 'video/mp2t', '.m2ts': 'video/mp2t', '.flv': 'video/x-flv', '.wmv': 'video/x-ms-wmv',
  '.mp3': 'audio/mpeg', '.m4a': 'audio/mp4', '.aac': 'audio/aac', '.wav': 'audio/wav',
  '.flac': 'audio/flac', '.ogg': 'audio/ogg', '.oga': 'audio/ogg', '.opus': 'audio/opus',
  '.wma': 'audio/x-ms-wma', '.amr': 'audio/amr', '.ape': 'audio/x-ape'
};
const FAVICON_SVG = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#5B7CFF"/><stop offset="1" stop-color="#2563EB"/></linearGradient></defs><rect width="64" height="64" rx="18" fill="url(#g)"/><path d="M20 14h7v14.5L39.5 14H48L34.2 32 48.5 50H40L27 34.5V50h-7z" fill="#fff"/></svg>';
const VIDEO_PLACEHOLDER_SVG = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 320 320"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#1b2440"/><stop offset="1" stop-color="#334a7e"/></linearGradient></defs><rect width="320" height="320" fill="url(#g)"/><circle cx="160" cy="160" r="52" fill="rgba(255,255,255,.18)"/><path d="M146 130l44 30-44 30z" fill="#fff"/></svg>';

const encodeId = (name) => Buffer.from(name, 'utf8').toString('base64url');
const decodeId = (id) => {
  try {
    const name = Buffer.from(String(id), 'base64url').toString('utf8');
    if (!name || name !== path.basename(name) || name.includes('..')) return null;
    return name;
  } catch { return null; }
};
const mimeOf = (name) => MIME[path.extname(name).toLowerCase()] || 'application/octet-stream';

await Promise.all([...Object.values(DIRS), FILES_DIR].map((dir) => fsp.mkdir(dir, { recursive: true })));
const FILES_ROOT = fs.realpathSync.native(FILES_DIR);

const kindNoun = (kind) => (kind === 'video' ? '视频' : kind === 'audio' ? '音频' : '图片');
const kindUnit = (kind) => (kind === 'video' ? '个视频' : kind === 'audio' ? '个音频' : '张图片');
function normalizeKind(raw) {
  const k = String(raw || '').trim().toLowerCase();
  if (k === 'image' || k === 'photo' || k === 'images' || k === 'photos') return 'image';
  if (k === 'video' || k === 'videos') return 'video';
  if (k === 'audio' || k === 'audios') return 'audio';
  return null;
}

function logEvent(msg) {
  const t = new Date().toTimeString().slice(0, 8);
  console.log(`[${t}] ${msg}`);
}

async function listMediaFiles(kind) {
  const dir = DIRS[kind];
  const allowed = EXTS[kind];
  let entries = [];
  try {
    entries = await fsp.readdir(dir, { withFileTypes: true });
  } catch { return []; }
  const files = [];
  for (const ent of entries) {
    if (!ent.isFile() || ent.name.startsWith('.')) continue;
    if (!allowed.has(path.extname(ent.name).toLowerCase())) continue;
    try {
      const st = await fsp.stat(path.join(dir, ent.name));
      files.push({ name: ent.name, size: st.size, mtime: Math.round(st.mtimeMs) });
    } catch { /* ignore */ }
  }
  return files;
}

async function listPhotoFiles() {
  return listMediaFiles('image');
}

async function listPhotos({ offset, limit, sort, from, to }) {
  let files = await listPhotoFiles();
  if (from || to) {
    files = files.filter((f) => (!from || f.mtime >= from) && (!to || f.mtime < to));
  }
  if (sort === 'date_asc') files.sort((a, b) => a.mtime - b.mtime || a.name.localeCompare(b.name));
  else if (sort === 'name') files.sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'));
  else files.sort((a, b) => b.mtime - a.mtime || a.name.localeCompare(b.name));
  const total = files.length;
  const slice = files.slice(offset, offset + limit);
  return {
    total, offset, limit,
    items: slice.map((f) => {
      const id = encodeId(f.name);
      return {
        id, name: f.name, size: f.size, dateAdded: f.mtime, dateModified: f.mtime,
        width: 0, height: 0, mime: mimeOf(f.name), bucket: path.basename(PHOTOS_DIR),
        thumbUrl: `/api/thumb/${id}?size=400`,
        url: `/api/photo/${id}`,
        downloadUrl: `/api/download/${id}`
      };
    })
  };
}

function sortMediaFiles(files, sort) {
  if (sort === 'date_asc') files.sort((a, b) => a.mtime - b.mtime || a.name.localeCompare(b.name));
  else if (sort === 'name') files.sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'));
  else files.sort((a, b) => b.mtime - a.mtime || a.name.localeCompare(b.name));
  return files;
}

function mediaItem(kind, f) {
  const id = encodeId(f.name);
  const isAudio = kind === 'audio';
  const item = {
    id, kind, key: `${kind}:${id}`, name: f.name,
    title: isAudio ? f.name.replace(/\.[^.]+$/, '') : f.name,
    artist: '', album: '', duration: 0,
    size: f.size, dateAdded: f.mtime, dateModified: f.mtime,
    width: 0, height: 0, mime: mimeOf(f.name),
    bucket: path.basename(DIRS[kind]),
    url: `/api/media/${kind}/${id}`,
    downloadUrl: `/api/media-download/${kind}/${id}`
  };
  if (!isAudio) item.thumbUrl = `/api/media-thumb/${kind}/${id}?size=480`;
  return item;
}

async function listMedia(kind, { offset, limit, sort, from, to }) {
  let files = await listMediaFiles(kind);
  if (from || to) {
    files = files.filter((f) => (!from || f.mtime >= from) && (!to || f.mtime < to));
  }
  files = sortMediaFiles(files, sort);
  const total = files.length;
  return {
    total, offset, limit,
    items: files.slice(offset, offset + limit).map((f) => mediaItem(kind, f))
  };
}

function sendJson(res, code, obj, extraHeaders = {}) {
  const body = Buffer.from(JSON.stringify(obj), 'utf8');
  res.writeHead(code, {
    ...extraHeaders,
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': body.length,
    'Cache-Control': 'no-store'
  });
  res.end(body);
}

function sendRedirect(res, location, extraHeaders = {}) {
  res.writeHead(302, {
    ...extraHeaders,
    'Location': location,
    'Content-Length': 0,
    'Cache-Control': 'no-store'
  });
  res.end();
}

function errorObj(message) { return { ok: false, error: message }; }

function readBody(req, maxBytes) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (c) => {
      total += c.length;
      if (total > maxBytes) { reject(new Error('内容过大')); req.destroy(); return; }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

function contentDisposition(attachment, name) {
  const ascii = name.replace(/[^\x20-\x7E]/g, '_').replace(/"/g, '_');
  return `${attachment ? 'attachment' : 'inline'}; filename="${ascii}"; filename*=UTF-8''${encodeURIComponent(name)}`;
}

async function serveMediaFile(req, res, kind, name, attachment) {
  const filePath = path.join(DIRS[kind], name);
  let st;
  try { st = await fsp.stat(filePath); } catch { return sendJson(res, 404, errorObj(kindNoun(kind) + '不存在')); }
  if (!st.isFile()) return sendJson(res, 404, errorObj(kindNoun(kind) + '不存在'));

  const total = st.size;
  const mime = mimeOf(name);
  const headers = {
    'Content-Type': mime,
    'Accept-Ranges': 'bytes',
    'Cache-Control': 'private, max-age=300',
    'Content-Disposition': contentDisposition(attachment, name)
  };

  const rangeHeader = req.headers.range;
  if (rangeHeader) {
    const m = /^bytes=(\d*)-(\d*)$/.exec(String(rangeHeader).trim());
    let start = null, end = null;
    if (m) {
      if (m[1] === '' && m[2] !== '') {
        const suffix = Number(m[2]);
        if (suffix > 0) { start = Math.max(0, total - suffix); end = total - 1; }
      } else if (m[1] !== '') {
        start = Number(m[1]);
        end = m[2] === '' ? total - 1 : Math.min(Number(m[2]), total - 1);
      }
    }
    if (start === null || !Number.isFinite(start) || start < 0 || start >= total || end < start) {
      res.writeHead(416, { 'Content-Range': `bytes */${total}`, 'Content-Type': 'application/json' });
      return res.end(JSON.stringify(errorObj('Range 无效')));
    }
    headers['Content-Range'] = `bytes ${start}-${end}/${total}`;
    headers['Content-Length'] = end - start + 1;
    res.writeHead(206, headers);
    if (req.method === 'HEAD') return res.end();
    fs.createReadStream(filePath, { start, end }).pipe(res);
  } else {
    headers['Content-Length'] = total;
    res.writeHead(200, headers);
    if (req.method === 'HEAD') return res.end();
    fs.createReadStream(filePath).pipe(res);
  }
  if (attachment) logEvent(`电脑下载了 ${name}`);
}

async function servePhotoFile(req, res, name, attachment) {
  return serveMediaFile(req, res, 'image', name, attachment);
}

// ----------------------------- 手机文件夹（本地预览版） -----------------------------
const FILE_INDEX_TTL_MS = 30000;
const MAX_FILE_INDEX_ENTRIES = 40000;
const MAX_FILE_INDEX_MS = 5000;
const FILES_ROOT_NAME = '预览文件';
let fileIndexCache = null;
let fileIndexCacheAt = 0;
let fileIndexCachePartial = false;
let fileIndexEpoch = 0;
let fileIndexPromise = null;

function fileKindOf(name) {
  const ext = path.extname(String(name || '')).toLowerCase();
  if (IMAGE_EXTS.has(ext)) return 'image';
  if (VIDEO_EXTS.has(ext)) return 'video';
  if (AUDIO_EXTS.has(ext)) return 'audio';
  return 'file';
}

function fileError(message, status = 400) {
  const err = new Error(message);
  err.status = status;
  return err;
}

function isInsideFilesRoot(candidate) {
  const rel = path.relative(FILES_ROOT, path.resolve(candidate));
  return rel === '' || (!path.isAbsolute(rel) && rel !== '..' && !rel.startsWith('..' + path.sep));
}

function resolveFilesPath(raw) {
  const value = raw == null || String(raw).trim() === '' ? FILES_ROOT : String(raw).trim();
  if (value.indexOf('\0') >= 0) throw fileError('路径无效');
  const resolved = path.resolve(value);
  if (!isInsideFilesRoot(resolved)) throw fileError('只能访问预览文件目录内的文件', 403);
  return resolved;
}

function invalidateFileIndex() {
  fileIndexEpoch++;
  fileIndexCache = null;
  fileIndexCacheAt = 0;
  fileIndexCachePartial = false;
}

function fileEntryFromMeta(meta) {
  const isDir = !!meta.isDir;
  const kind = isDir ? 'folder' : fileKindOf(meta.name);
  const item = {
    id: meta.abs,
    key: 'file:' + meta.abs,
    kind,
    name: meta.name,
    path: meta.abs,
    isDir,
    size: isDir ? 0 : meta.size,
    dateAdded: Math.round(meta.mtime),
    dateModified: Math.round(meta.mtime),
    title: meta.name,
    artist: '',
    album: '',
    duration: 0,
    mime: isDir ? '' : mimeOf(meta.name),
    bucket: path.basename(path.dirname(meta.abs))
  };
  if (isDir) {
    item.childCount = meta.childCount || 0;
  } else {
    const encoded = encodeURIComponent(meta.abs);
    item.url = '/api/file?path=' + encoded;
    item.downloadUrl = '/api/file-download?path=' + encoded;
    if (kind === 'image') item.thumbUrl = '/api/file-thumb?path=' + encoded + '&size=400';
  }
  return item;
}

async function entryForPath(absPath, stats) {
  const st = stats || await fsp.stat(absPath);
  const isDir = st.isDirectory();
  let childCount = null;
  if (isDir) {
    try { childCount = (await fsp.readdir(absPath)).length; } catch { childCount = 0; }
  }
  return fileEntryFromMeta({
    abs: absPath,
    name: absPath === FILES_ROOT ? FILES_ROOT_NAME : path.basename(absPath),
    isDir,
    size: st.size,
    mtime: st.mtimeMs,
    childCount
  });
}

function fileCrumbs(dir) {
  const crumbs = [{ name: FILES_ROOT_NAME, path: FILES_ROOT }];
  const relative = path.relative(FILES_ROOT, dir);
  if (!relative) return crumbs;
  let current = FILES_ROOT;
  for (const part of relative.split(path.sep)) {
    if (!part) continue;
    current = path.join(current, part);
    crumbs.push({ name: part, path: current });
  }
  return crumbs;
}

async function listPreviewFiles(rawPath, offset, limit, sort, showHidden) {
  const dir = resolveFilesPath(rawPath);
  let st;
  try { st = await fsp.stat(dir); } catch { throw fileError('文件夹不存在', 404); }
  if (!st.isDirectory()) throw fileError('这不是文件夹', 400);
  let rawEntries;
  try { rawEntries = await fsp.readdir(dir, { withFileTypes: true }); }
  catch (e) { throw fileError('无法读取此文件夹：' + e.message, 403); }
  const items = [];
  for (const ent of rawEntries) {
    if (!showHidden && ent.name.startsWith('.')) continue;
    if (ent.isSymbolicLink()) continue;
    if (!ent.isFile() && !ent.isDirectory()) continue;
    const abs = path.join(dir, ent.name);
    let childStat;
    try { childStat = await fsp.stat(abs); } catch { continue; }
    const isDir = childStat.isDirectory();
    let childCount = null;
    if (isDir) {
      try { childCount = (await fsp.readdir(abs)).length; } catch { childCount = 0; }
    }
    items.push({
      abs, name: ent.name, isDir, size: childStat.size,
      mtime: childStat.mtimeMs, childCount
    });
  }
  const sortValue = sort || 'date_desc';
  const nameCompare = (a, b) => a.name.toLowerCase().localeCompare(b.name.toLowerCase())
    || a.abs.localeCompare(b.abs);
  items.sort((a, b) => {
    if (a.isDir !== b.isDir) return a.isDir ? -1 : 1;
    if (sortValue === 'name') return nameCompare(a, b);
    if (sortValue === 'date_asc') return a.mtime - b.mtime || nameCompare(a, b);
    return b.mtime - a.mtime || nameCompare(a, b);
  });
  const safeOffset = Math.max(0, Number(offset) || 0);
  const safeLimit = Math.max(1, Math.min(Number(limit) || 200, 1000));
  const start = Math.min(safeOffset, items.length);
  const end = Math.min(items.length, start + safeLimit);
  let canWrite = true;
  try { await fsp.access(dir, fs.constants.W_OK); } catch { canWrite = false; }
  return {
    path: dir,
    parent: dir === FILES_ROOT ? null : path.dirname(dir),
    crumbs: fileCrumbs(dir),
    total: items.length,
    offset: safeOffset,
    limit: safeLimit,
    items: items.slice(start, end).map(fileEntryFromMeta),
    allFiles: true,
    canWrite
  };
}

function sanitizeFileName(raw) {
  if (raw == null) return '';
  const name = String(raw).trim();
  let result = '';
  let lastReplaced = false;
  for (let i = 0; i < name.length; i++) {
    const ch = name[i];
    const code = name.charCodeAt(i);
    const invalid = code < 32 || '/\\:*?"<>|'.includes(ch);
    if (invalid) {
      if (!lastReplaced) { result += '_'; lastReplaced = true; }
    } else {
      result += ch;
      lastReplaced = false;
    }
  }
  result = result.trim();
  while (result.endsWith('.')) result = result.slice(0, -1);
  if (result === '.' || result === '..') return '';
  if (result.length > 180) {
    const dot = result.lastIndexOf('.');
    const ext = dot > 0 ? result.slice(dot + 1).toLowerCase() : '';
    result = ext && ext.length + 1 < 180
      ? result.slice(0, 180 - ext.length - 1) + '.' + ext
      : result.slice(0, 180);
  }
  return result;
}

function uniqueFileName(dir, name) {
  if (!fs.existsSync(path.join(dir, name))) return name;
  const dot = name.lastIndexOf('.');
  const base = dot > 0 ? name.slice(0, dot) : name;
  const ext = dot > 0 ? name.slice(dot) : '';
  for (let i = 1; i < 10000; i++) {
    const candidate = `${base} (${i})${ext}`;
    if (!fs.existsSync(path.join(dir, candidate))) return candidate;
  }
  return `${base} (${Date.now()})${ext}`;
}

async function buildFileIndex() {
  const started = Date.now();
  const entries = [];
  let partial = false;
  const queue = [FILES_ROOT];
  while (queue.length) {
    if (entries.length >= MAX_FILE_INDEX_ENTRIES || Date.now() - started > MAX_FILE_INDEX_MS) {
      partial = true;
      break;
    }
    const dir = queue.shift();
    let children;
    try { children = await fsp.readdir(dir, { withFileTypes: true }); }
    catch { partial = true; continue; }
    for (const ent of children) {
      if (entries.length >= MAX_FILE_INDEX_ENTRIES || Date.now() - started > MAX_FILE_INDEX_MS) {
        partial = true;
        break;
      }
      if (ent.name.startsWith('.') || ent.isSymbolicLink()) continue;
      if (!ent.isFile() && !ent.isDirectory()) continue;
      const abs = path.join(dir, ent.name);
      const normalized = abs.replace(/\\/g, '/');
      if (normalized.endsWith('/Android/data') || normalized.endsWith('/Android/obb')) continue;
      let st;
      try { st = await fsp.stat(abs); } catch { partial = true; continue; }
      const isDir = st.isDirectory();
      let childCount = null;
      if (isDir) {
        try { childCount = (await fsp.readdir(abs)).length; } catch { childCount = 0; partial = true; }
      }
      entries.push({ abs, name: ent.name, isDir, size: st.size, mtime: st.mtimeMs, childCount });
      if (isDir) queue.push(abs);
    }
  }
  return { entries, partial };
}

async function getFileIndex() {
  const now = Date.now();
  if (fileIndexCache && now - fileIndexCacheAt < FILE_INDEX_TTL_MS) {
    return { entries: fileIndexCache, partial: fileIndexCachePartial };
  }
  if (!fileIndexPromise) {
    const epoch = fileIndexEpoch;
    fileIndexPromise = (async () => {
      const built = await buildFileIndex();
      if (epoch === fileIndexEpoch) {
        fileIndexCache = built.entries;
        fileIndexCacheAt = Date.now();
        fileIndexCachePartial = built.partial;
      }
      return built;
    })().finally(() => { fileIndexPromise = null; });
  }
  return fileIndexPromise;
}

async function countNonMediaFiles() {
  const index = await getFileIndex();
  let count = 0;
  for (const item of index.entries) {
    if (!item.isDir && fileKindOf(item.name) === 'file') count++;
  }
  return count;
}

async function searchFiles(rawQuery, offset, limit, rawScope) {
  const query = rawQuery == null ? '' : String(rawQuery).trim();
  const safeOffset = Math.max(0, Number(offset) || 0);
  const safeLimit = Math.max(1, Math.min(Number(limit) || 80, 200));
  let scopeDir = '';
  if (rawScope != null && String(rawScope).trim() !== '') {
    scopeDir = resolveFilesPath(rawScope);
    let st;
    try { st = await fsp.stat(scopeDir); } catch { throw fileError('文件夹不存在', 404); }
    if (!st.isDirectory()) throw fileError('这不是文件夹', 400);
  }
  const result = {
    query, offset: safeOffset, limit: safeLimit, items: [],
    scope: scopeDir,
    allFiles: true,
    kindCounts: { folder: 0, image: 0, video: 0, audio: 0, file: 0 },
    total: 0, indexed: 0, partial: false
  };
  if (!query) return result;
  const index = await getFileIndex();
  const needle = query.toLowerCase();
  const scopePrefix = scopeDir ? scopeDir + path.sep : '';
  const matches = index.entries.filter((item) => {
    if (scopePrefix && !item.abs.startsWith(scopePrefix)) return false;
    return item.name.toLowerCase().includes(needle);
  });
  for (const item of matches) {
    const kind = item.isDir ? 'folder' : fileKindOf(item.name);
    result.kindCounts[kind]++;
  }
  matches.sort((a, b) => a.name.toLowerCase().localeCompare(b.name.toLowerCase())
    || a.abs.localeCompare(b.abs));
  const start = Math.min(safeOffset, matches.length);
  const end = Math.min(matches.length, start + safeLimit);
  result.items = matches.slice(start, end).map(fileEntryFromMeta);
  result.total = matches.length;
  result.indexed = index.entries.length;
  result.partial = !!index.partial;
  return result;
}

async function recentPreviewFiles(offset, limit) {
  const index = await getFileIndex();
  const safeOffset = Math.max(0, Number(offset) || 0);
  const safeLimit = Math.max(1, Math.min(Number(limit) || 80, 200));
  const files = index.entries.filter((item) => !item.isDir).sort((a, b) =>
    b.mtime - a.mtime || a.name.toLowerCase().localeCompare(b.name.toLowerCase())
  );
  const start = Math.min(safeOffset, files.length);
  const end = Math.min(files.length, start + safeLimit);
  return {
    items: files.slice(start, end).map(fileEntryFromMeta),
    total: files.length,
    offset: safeOffset,
    limit: safeLimit,
    indexed: index.entries.length,
    partial: !!index.partial,
    allFiles: true
  };
}

async function serveAbsoluteFile(req, res, filePath, attachment) {
  let st;
  try { st = await fsp.stat(filePath); } catch { return sendJson(res, 404, errorObj('文件不存在')); }
  if (!st.isFile()) return sendJson(res, 400, errorObj('不能下载文件夹'));
  const name = path.basename(filePath);
  const total = st.size;
  const headers = {
    'Content-Type': mimeOf(name),
    'Accept-Ranges': 'bytes',
    'Cache-Control': 'private, max-age=300',
    'Content-Disposition': contentDisposition(attachment, name)
  };
  const rangeHeader = req.headers.range;
  if (rangeHeader) {
    const m = /^bytes=(\d*)-(\d*)$/.exec(String(rangeHeader).trim());
    let start = null, end = null;
    if (m) {
      if (m[1] === '' && m[2] !== '') {
        const suffix = Number(m[2]);
        if (suffix > 0) { start = Math.max(0, total - suffix); end = total - 1; }
      } else if (m[1] !== '') {
        start = Number(m[1]);
        end = m[2] === '' ? total - 1 : Math.min(Number(m[2]), total - 1);
      }
    }
    if (start === null || !Number.isFinite(start) || start < 0 || start >= total || end < start) {
      res.writeHead(416, { 'Content-Range': `bytes */${total}`, 'Content-Type': 'application/json' });
      return res.end(JSON.stringify(errorObj('Range 无效')));
    }
    headers['Content-Range'] = `bytes ${start}-${end}/${total}`;
    headers['Content-Length'] = end - start + 1;
    res.writeHead(206, headers);
    if (req.method === 'HEAD') return res.end();
    fs.createReadStream(filePath, { start, end }).pipe(res);
  } else {
    headers['Content-Length'] = total;
    res.writeHead(200, headers);
    if (req.method === 'HEAD') return res.end();
    fs.createReadStream(filePath).pipe(res);
  }
  if (attachment) logEvent(`电脑下载了 ${name}`);
}

async function serveFileThumb(req, res, rawPath) {
  const abs = resolveFilesPath(rawPath);
  let st;
  try { st = await fsp.stat(abs); } catch { throw fileError('文件不存在', 404); }
  if (!st.isFile()) throw fileError('文件不存在', 404);
  const name = path.basename(abs);
  const kind = fileKindOf(name);
  if (kind === 'video') {
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300" viewBox="0 0 400 300">
      <rect width="400" height="300" fill="#0b1220"/>
      <circle cx="200" cy="150" r="44" fill="rgba(255,255,255,.18)"/>
      <path d="M188 126 L220 150 L188 174 Z" fill="#fff"/>
      <text x="200" y="232" fill="#b8c4da" font-size="16" text-anchor="middle" font-family="sans-serif">视频预览</text>
      <text x="200" y="256" fill="#7a869a" font-size="12" text-anchor="middle" font-family="sans-serif">点击查看</text>
    </svg>`;
    const buf = Buffer.from(svg);
    res.writeHead(200, {
      'Content-Type': 'image/svg+xml; charset=utf-8',
      'Content-Length': buf.length,
      'Cache-Control': 'no-store'
    });
    res.end(req.method === 'HEAD' ? undefined : buf);
    return;
  }
  if (kind !== 'image') throw fileError('仅支持图片或视频缩略图');
  let data;
  try { data = await fsp.readFile(abs); } catch { throw fileError('无法读取图片', 404); }
  res.writeHead(200, {
    'Content-Type': mimeOf(name),
    'Content-Length': data.length,
    'Cache-Control': 'private, max-age=600'
  });
  res.end(req.method === 'HEAD' ? undefined : data);
}

// ----------------------------- ZIP（store 模式，无需第三方库） -----------------------------
const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = (c & 1) ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
    table[n] = c >>> 0;
  }
  return table;
})();

function crc32(buf) {
  let c = 0xFFFFFFFF;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xFF] ^ (c >>> 8);
  return (c ^ 0xFFFFFFFF) >>> 0;
}

function buildZip(entries) {
  const localParts = [];
  const centralParts = [];
  let offset = 0;
  for (const { name, data } of entries) {
    const nameBuf = Buffer.from(name, 'utf8');
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6); // UTF-8 文件名
    local.writeUInt16LE(0, 8);      // store
    local.writeUInt16LE(0, 10);
    local.writeUInt16LE(0, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(data.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    local.writeUInt16LE(0, 28);
    localParts.push(local, nameBuf, data);

    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0x0800, 8);
    central.writeUInt16LE(0, 10);
    central.writeUInt16LE(0, 12);
    central.writeUInt16LE(0, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(data.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    central.writeUInt32LE(0, 38);
    central.writeUInt32LE(offset, 42);
    centralParts.push(central, nameBuf);
    offset += local.length + nameBuf.length + data.length;
  }
  const centralBuf = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20);
  return Buffer.concat([...localParts, centralBuf, eocd]);
}

async function uniqueNameIn(dir, base) {
  const dot = base.lastIndexOf('.');
  const stem = dot > 0 ? base.slice(0, dot) : base;
  const ext = dot > 0 ? base.slice(dot) : '';
  let candidate = base;
  for (let i = 1; i < 10000; i++) {
    try {
      await fsp.access(path.join(dir, candidate));
      candidate = `${stem}_${i}${ext}`;
    } catch { return candidate; }
  }
  return `${stem}_${Date.now()}${ext}`;
}

function uploadCategoryOf(name) {
  const ext = path.extname(String(name || '')).slice(1).toLowerCase();
  if (/^(jpg|jpeg|png|webp|gif|bmp|heic|heif|avif|svg|tif|tiff)$/.test(ext)) return '图片';
  if (/^(mp4|m4v|webm|mov|mkv|3gp|3g2|avi|ts|m2ts|flv|wmv)$/.test(ext)) return '视频';
  if (/^(mp3|m4a|aac|wav|flac|ogg|oga|opus|wma|amr|ape)$/.test(ext)) return '音频';
  if (/^(zip|rar|7z|tar|gz|bz2|xz|iso)$/.test(ext)) return '压缩包';
  if (/^(apk|apks|xapk|aab|exe|msi|dmg|deb|rpm)$/.test(ext)) return '安装包';
  if (/^(pdf|doc|docx|xls|xlsx|ppt|pptx|txt|md|rtf|csv|odt|ods|odp|epub|mobi|json|xml|html|htm|css|js|java|kt|py|c|cpp|h)$/.test(ext)) return '文档';
  return '其他';
}

async function uniqueName(base) {
  return uniqueNameIn(PHOTOS_DIR, base);
}

function sanitizeMediaName(raw, kind) {
  const ext = DEFAULT_EXT[kind];
  let name = String(raw || '').split(/[\\/]/).pop() || '';
  name = name.replace(/[<>:"|?*\x00-\x1f\x7f]/g, '_').trim();
  if (!name || name === '.' || name === '..') name = `${kind}_${Date.now()}${ext}`;
  if (name.lastIndexOf('.') <= 0) name += ext;
  return name.slice(-120);
}

function sanitizeName(raw) {
  let name = String(raw || '').split(/[\\/]/).pop() || '';
  name = name.replace(/[<>:"|?*\x00-\x1f\x7f]/g, '_').trim();
  if (!name || name === '.' || name === '..') name = `photo_${Date.now()}.jpg`;
  if (name.lastIndexOf('.') <= 0) name += '.jpg';
  return name.slice(-120);
}

// ----------------------------- 电脑配对 -----------------------------
const pendingPairs = new Map();
const pairedTokens = new Set();

const sha256Hex = (text) => crypto.createHash('sha256').update(text).digest('hex');

function newClientId() {
  return crypto.randomBytes(16).toString('hex');
}

function parseCookies(req) {
  const out = {};
  const raw = String(req.headers.cookie || '');
  for (const part of raw.split(';')) {
    const i = part.indexOf('=');
    if (i <= 0) continue;
    const key = part.slice(0, i).trim();
    if (!key || Object.prototype.hasOwnProperty.call(out, key)) continue;
    out[key] = part.slice(i + 1).trim();
  }
  return out;
}

function pairCookieHeader(name, value) {
  return `${name}=${value}; Max-Age=${PAIR_COOKIE_MAX_AGE}; Path=/; HttpOnly; SameSite=Lax`;
}

function resolvePairClient(req) {
  let cid = parseCookies(req)[PAIR_COOKIE_CLIENT];
  if (!/^[0-9a-f]{32}$/.test(cid || '')) {
    cid = newClientId();
    return { cid, setCookie: pairCookieHeader(PAIR_COOKIE_CLIENT, cid) };
  }
  return { cid, setCookie: '' };
}

function isPairedRequest(req) {
  const token = parseCookies(req)[PAIR_COOKIE_AUTH];
  if (!token || token.length < 20) return false;
  return pairedTokens.has(sha256Hex(token));
}

function cleanupPairs() {
  const now = Date.now();
  for (const [cid, pair] of pendingPairs) {
    if (pair.expiresAt <= now) pendingPairs.delete(cid);
  }
  if (pendingPairs.size > PAIR_MAX_PENDING) {
    for (const cid of pendingPairs.keys()) {
      if (pendingPairs.size <= PAIR_MAX_PENDING) break;
      pendingPairs.delete(cid);
    }
  }
}

function ensurePendingPair(cid, remoteIp) {
  cleanupPairs();
  const existing = pendingPairs.get(cid);
  if (existing && existing.expiresAt > Date.now()) return existing;
  const code = PAIR_CODE_FIXED || String(crypto.randomInt(0, 1000000)).padStart(6, '0');
  const ip = String(remoteIp || '').replace(/^::ffff:/, '');
  const pair = { code, ip, createdAt: Date.now(), expiresAt: Date.now() + PAIR_CODE_TTL_MS, attempts: 0 };
  pendingPairs.set(cid, pair);
  logEvent(`电脑请求配对（${ip || '局域网'}），配对码：${code}（5 分钟内有效）`);
  return pair;
}

function verifyPair(cid, rawCode) {
  cleanupPairs();
  const pair = pendingPairs.get(cid);
  if (!pair) {
    return { ok: false, error: '配对码已过期，请刷新配对页面获取新的配对码', needRefresh: true, attemptsRemaining: 0 };
  }
  const code = rawCode === undefined || rawCode === null ? '' : String(rawCode).trim();
  if (!/^\d{6}$/.test(code)) {
    return {
      ok: false, error: '请输入 6 位数字配对码',
      needRefresh: false, attemptsRemaining: PAIR_MAX_ATTEMPTS - pair.attempts
    };
  }
  const expected = Buffer.from(pair.code, 'utf8');
  const actual = Buffer.from(code, 'utf8');
  if (expected.length !== actual.length || !crypto.timingSafeEqual(expected, actual)) {
    pair.attempts += 1;
    if (pair.attempts >= PAIR_MAX_ATTEMPTS) {
      pendingPairs.delete(cid);
      return {
        ok: false, error: '尝试次数过多，请刷新配对页面获取新的配对码',
        needRefresh: true, attemptsRemaining: 0
      };
    }
    const left = PAIR_MAX_ATTEMPTS - pair.attempts;
    return { ok: false, error: '配对码错误', needRefresh: false, attemptsRemaining: left };
  }
  pendingPairs.delete(cid);
  const token = crypto.randomBytes(32).toString('base64url');
  pairedTokens.add(sha256Hex(token));
  while (pairedTokens.size > 200) {
    const oldest = pairedTokens.values().next().value;
    pairedTokens.delete(oldest);
  }
  savePairedTokens();
  return { ok: true, token };
}

async function savePairedTokens() {
  try {
    await fsp.writeFile(PAIR_STATE_FILE, JSON.stringify([...pairedTokens]), { mode: 0o600 });
  } catch (e) {
    console.warn(`无法保存配对状态：${e.message}`);
  }
}

async function handleRequest(req, res) {
  const url = new URL(req.url, 'http://localhost');
  const pathname = decodeURIComponent(url.pathname);
  const method = req.method || 'GET';
  const q = url.searchParams;
  const isGet = method === 'GET' || method === 'HEAD';
  const paired = isPairedRequest(req);

  if (pathname === '/favicon.ico') {
    const buf = Buffer.from(FAVICON_SVG);
    res.writeHead(200, { 'Content-Type': 'image/svg+xml', 'Content-Length': buf.length });
    return res.end(buf);
  }
  if (pathname === '/api/health') return sendJson(res, 200, { ok: true, port: PORT });
  if (pathname === '/i18n.js') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    let buf;
    try {
      buf = await fsp.readFile(I18N_JS);
    } catch {
      return sendJson(res, 404, errorObj('i18n asset not found'));
    }
    res.writeHead(200, {
      'Content-Type': 'application/javascript; charset=utf-8',
      'Content-Length': buf.length,
      'Cache-Control': 'no-store'
    });
    return res.end(method === 'HEAD' ? undefined : buf);
  }

  if (pathname === '/pair' || pathname === '/pair.html') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    if (paired) return sendRedirect(res, '/');
    const client = resolvePairClient(req);
    ensurePendingPair(client.cid, req.socket.remoteAddress);
    const html = (await fsp.readFile(PAIR_HTML, 'utf8')).replace('__KIZUNA_LANG__', PREVIEW_LANG);
    const htmlBuf = Buffer.from(html, 'utf8');
    const headers = {
      'Content-Type': 'text/html; charset=utf-8',
      'Content-Length': htmlBuf.length,
      'Cache-Control': 'no-store',
      'X-Frame-Options': 'DENY'
    };
    if (client.setCookie) headers['Set-Cookie'] = client.setCookie;
    res.writeHead(200, headers);
    return res.end(method === 'HEAD' ? undefined : htmlBuf);
  }

  if (pathname === '/api/pair') {
    if (method !== 'POST') {
      req.resume();
      return sendJson(res, 405, errorObj('不支持的请求方法'));
    }
    const cid = parseCookies(req)[PAIR_COOKIE_CLIENT];
    if (!/^[0-9a-f]{32}$/.test(cid || '')) {
      req.resume();
      return sendJson(res, 401, {
        ok: false, error: '请刷新配对页面后重试', need_refresh: true, attemptsRemaining: 0
      });
    }
    let body;
    try {
      body = JSON.parse((await readBody(req, 4096)).toString('utf8') || '{}');
    } catch {
      return sendJson(res, 400, errorObj('请求格式错误'));
    }
    const result = verifyPair(cid, body && body.code);
    if (!result.ok) {
      return sendJson(res, 401, {
        ok: false, error: result.error, attemptsRemaining: result.attemptsRemaining,
        need_refresh: !!result.needRefresh
      });
    }
    const ip = String(req.socket.remoteAddress || '').replace(/^::ffff:/, '');
    logEvent(`电脑配对成功（${ip || '局域网'}）`);
    return sendJson(res, 200, { ok: true, paired: true }, {
      'Set-Cookie': pairCookieHeader(PAIR_COOKIE_AUTH, result.token)
    });
  }

  if (pathname === '/' || pathname === '/index.html') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    if (!paired) {
      const client = resolvePairClient(req);
      ensurePendingPair(client.cid, req.socket.remoteAddress);
      return sendRedirect(res, '/pair', client.setCookie ? { 'Set-Cookie': client.setCookie } : {});
    }
    const html = (await fsp.readFile(INDEX_HTML, 'utf8')).replace('__KIZUNA_LANG__', PREVIEW_LANG);
    const htmlBuf = Buffer.from(html, 'utf8');
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Content-Length': htmlBuf.length, 'Cache-Control': 'no-store' });
    return res.end(method === 'HEAD' ? undefined : htmlBuf);
  }

  if (!paired) {
    return sendJson(res, 401, {
      ok: false, error: '需要配对码才能访问', pair_required: true, pair_url: '/pair'
    });
  }

  if (pathname === '/api/info') {
    const photos = await listPhotoFiles();
    const videos = await listMediaFiles('video');
    const audios = await listMediaFiles('audio');
    const files = await countNonMediaFiles();
    return sendJson(res, 200, {
    app: 'Kizuna', version: '1.2（PC 预览模式）',
      device: `PC 预览模式 · ${os.hostname()}`,
      brand: '', android: '',
      photos: photos.length, videos: videos.length, audios: audios.length, files, port: PORT,
      url: `http://localhost:${PORT}`,
      https_url: '',
      language: PREVIEW_LANG
    });
  }

  // ---- 网页投屏与远程控制：PC 预览模式不提供真实屏幕流，仅返回手机端同构的状态
  if (pathname === '/api/screen/status') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    return sendJson(res, 200, {
      ok: true, running: false, available: false,
      accessibilityEnabled: false, accessibilityReady: false,
      width: 0, height: 0, deviceWidth: 0, deviceHeight: 0,
      seq: 0, lastFrameAtMs: 0, streamUrl: '/api/screen/stream',
      preview: true,
      message: 'PC 预览模式不提供真实投屏，请在手机上开启网页投屏'
    });
  }

  if (pathname === '/api/screen/stream') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    return sendJson(res, 503, {
      ok: false, error: '投屏未开启，请在手机上开启网页投屏并授权录屏',
      screen_required: true, screen_running: false, preview: true
    });
  }

  if (pathname === '/api/screen/control') {
    req.resume();
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    return sendJson(res, 501, {
      ok: false, error: 'PC 预览模式不支持远程控制，请在手机上配对后使用',
      accessibility_required: true, preview: true
    });
  }

  if (pathname === '/api/screen/stop') {
    req.resume();
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    return sendJson(res, 200, { ok: true, preview: true });
  }

  // ---- 图片 / 视频 / 音频 统一接口
  if (pathname === '/api/media') {
    if (method !== 'GET' && method !== 'HEAD') return sendJson(res, 405, errorObj('不支持的请求方法'));
    const kind = normalizeKind(q.get('kind'));
    if (!kind) return sendJson(res, 400, errorObj('kind 参数无效，可选 image / video / audio'));
    const offset = Math.max(0, Number(q.get('offset')) || 0);
    const limit = Math.min(200, Math.max(1, Number(q.get('limit')) || 60));
    const sort = q.get('sort') || 'date_desc';
    const from = Math.max(0, Number(q.get('from')) || 0);
    const to = Math.max(0, Number(q.get('to')) || 0);
    return sendJson(res, 200, await listMedia(kind, { offset, limit, sort, from, to }));
  }

  if (pathname.startsWith('/api/media-thumb/')) {
    const rest = pathname.slice('/api/media-thumb/'.length);
    const slash = rest.indexOf('/');
    const kind = normalizeKind(rest.slice(0, slash));
    const name = decodeId(rest.slice(slash + 1));
    if (!kind || slash <= 0 || !name) return sendJson(res, 400, errorObj('媒体 ID 无效'));
    if (kind === 'audio') return sendJson(res, 404, errorObj('该媒体没有缩略图'));
    if (kind === 'video') {
      const buf = Buffer.from(VIDEO_PLACEHOLDER_SVG);
      res.writeHead(200, {
        'Content-Type': 'image/svg+xml', 'Content-Length': buf.length,
        'Cache-Control': 'private, max-age=600'
      });
      return res.end(buf);
    }
    try {
      const data = await fsp.readFile(path.join(DIRS.image, name));
      res.writeHead(200, {
        'Content-Type': mimeOf(name), 'Content-Length': data.length,
        'Cache-Control': 'private, max-age=600'
      });
      return res.end(data);
    } catch {
      return sendJson(res, 404, errorObj('无法生成缩略图'));
    }
  }

  if (pathname.startsWith('/api/media/') || pathname.startsWith('/api/media-download/')) {
    const attachment = pathname.startsWith('/api/media-download/');
    const rest = attachment
      ? pathname.slice('/api/media-download/'.length)
      : pathname.slice('/api/media/'.length);
    const slash = rest.indexOf('/');
    const kind = normalizeKind(rest.slice(0, slash));
    const name = decodeId(rest.slice(slash + 1));
    if (!kind || slash <= 0 || !name) return sendJson(res, 400, errorObj('媒体 ID 无效'));
    if (method === 'DELETE') {
      try {
        await fsp.unlink(path.join(DIRS[kind], name));
        logEvent(`电脑删除了 1 个${kindNoun(kind)}`);
        return sendJson(res, 200, { ok: true, kind, id: rest.slice(slash + 1) });
      } catch {
        return sendJson(res, 200, {
          ok: false, kind, id: rest.slice(slash + 1), message: `${kindNoun(kind)}不存在或已被删除`
        });
      }
    }
    return serveMediaFile(req, res, kind, name, attachment);
  }

  if (pathname === '/api/media-upload') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    const kind = normalizeKind(q.get('kind'));
    if (!kind) { req.resume(); return sendJson(res, 400, errorObj('kind 参数无效，可选 image / video / audio')); }
    const declared = Number(req.headers['content-length'] || 0);
    if (declared > MAX_UPLOAD) {
      req.resume();
      return sendJson(res, 413, errorObj('文件过大，单个文件最大 300MB'));
    }
    let name = sanitizeMediaName(
      q.get('name') || req.headers['x-file-name'] || `${kind}_${Date.now()}${DEFAULT_EXT[kind]}`, kind);
    const mime = String(req.headers['content-type'] || '').toLowerCase();
    const ext = path.extname(name).toLowerCase();
    if (!mime.startsWith(kind + '/') && !EXTS[kind].has(ext)) {
      req.resume();
      const hints = kind === 'video' ? 'mp4 / webm / mov / mkv 等'
        : kind === 'audio' ? 'mp3 / m4a / wav / flac / ogg 等'
          : 'jpg / png / webp / gif / heic 等';
      return sendJson(res, 400, errorObj(`仅支持上传${kindNoun(kind)}文件（${hints}）`));
    }
    if (!EXTS[kind].has(ext)) name += DEFAULT_EXT[kind];
    try {
      const data = await readBody(req, MAX_UPLOAD);
      if (!data.length) return sendJson(res, 400, errorObj('文件内容为空'));
      const finalName = await uniqueNameIn(DIRS[kind], name);
      await fsp.writeFile(path.join(DIRS[kind], finalName), data);
      logEvent(`电脑上传了 ${finalName}`);
      const id = encodeId(finalName);
      return sendJson(res, 200, {
        id, kind, key: `${kind}:${id}`, name: finalName,
        size: data.length, mime: mimeOf(finalName)
      });
    } catch (e) {
      return sendJson(res, 400, errorObj(e.message || '上传失败'));
    }
  }

  if (pathname === '/api/media-zip') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8'));
      const kind = normalizeKind(body.kind);
      if (!kind) return sendJson(res, 400, errorObj('kind 参数无效'));
      const ids = Array.isArray(body.ids) ? body.ids : [];
      const entries = [];
      const used = new Set();
      for (const id of ids) {
        const name = decodeId(id);
        if (!name) continue;
        try {
          const data = await fsp.readFile(path.join(DIRS[kind], name));
          let entry = name;
          if (used.has(entry)) entry = `${id}_${name}`;
          used.add(entry);
          entries.push({ name: entry, data });
        } catch { /* skip */ }
      }
      if (!entries.length) return sendJson(res, 400, errorObj(`请选择要下载的${kindNoun(kind)}`));
      const zip = buildZip(entries);
      res.writeHead(200, {
        'Content-Type': 'application/zip',
        'Content-Length': zip.length,
        'Content-Disposition': contentDisposition(true, `Hikari_${entries.length}${kindUnit(kind)}.zip`)
      });
      res.end(zip);
      logEvent(`电脑打包下载了 ${entries.length} 个${kindNoun(kind)}`);
      return;
    } catch (e) {
      return sendJson(res, 400, errorObj('打包失败：' + e.message));
    }
  }

  if (pathname === '/api/media-delete') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8'));
      const kind = normalizeKind(body.kind);
      if (!kind) return sendJson(res, 400, errorObj('kind 参数无效'));
      const ids = Array.isArray(body.ids) ? body.ids : [];
      const results = [];
      let deleted = 0;
      let firstMessage = '';
      for (const id of ids) {
        const name = decodeId(id);
        if (!name) {
          results.push({ ok: false, kind, id, message: `${kindNoun(kind)}不存在或已被删除` });
          continue;
        }
        try {
          await fsp.unlink(path.join(DIRS[kind], name));
          deleted++;
          results.push({ ok: true, kind, id });
        } catch {
          if (!firstMessage) firstMessage = `${kindNoun(kind)}不存在或已被删除`;
          results.push({ ok: false, kind, id, message: `${kindNoun(kind)}不存在或已被删除` });
        }
      }
      if (deleted > 0) logEvent(`电脑删除了 ${deleted} 个${kindNoun(kind)}`);
      return sendJson(res, 200, {
        ok: true, deleted, failed: ids.length - deleted,
        message: firstMessage, results
      });
    } catch {
      return sendJson(res, 400, errorObj('请求格式错误'));
    }
  }

  // ---- 手机文件夹（直连文件系统，仅限本地预览目录）
  if (pathname === '/api/files/roots') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    let totalBytes = 0;
    let freeBytes = 0;
    try {
      const st = fs.statfsSync(FILES_ROOT);
      totalBytes = Number(st.blocks) * Number(st.bsize);
      freeBytes = Number(st.bavail) * Number(st.bsize);
    } catch { /* 忽略容量读取失败 */ }
    return sendJson(res, 200, {
      roots: [{
        name: FILES_ROOT_NAME, path: FILES_ROOT,
        internal: true, available: true, writable: true,
        totalBytes, freeBytes, usedBytes: Math.max(0, totalBytes - freeBytes)
      }],
      root: FILES_ROOT,
      allFiles: true
    });
  }

  if (pathname === '/api/files/recent') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      return sendJson(res, 200, await recentPreviewFiles(q.get('offset'), q.get('limit')));
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '读取最近文件失败'));
    }
  }

  if (pathname === '/api/files') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const showHidden = q.get('showHidden') === '1' || q.get('showHidden') === 'true';
      const data = await listPreviewFiles(
        q.get('path'),
        q.get('offset'), q.get('limit'),
        q.get('sort') || 'date_desc',
        showHidden
      );
      return sendJson(res, 200, data);
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '读取文件夹失败'));
    }
  }

  if (pathname === '/api/files/upload') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const declared = Number(req.headers['content-length'] || 0);
      if (declared > MAX_UPLOAD) {
        req.resume();
        return sendJson(res, 413, errorObj('文件过大，上限 300 MB'));
      }
      let name = sanitizeFileName(q.get('name') || req.headers['x-file-name'] || 'uploaded_file');
      if (!name) name = 'uploaded_file';
      const rawDir = q.get('path');
      const auto = !rawDir || !String(rawDir).trim();
      const category = uploadCategoryOf(name);
      let dir;
      if (auto) {
      dir = path.join(FILES_ROOT, 'download', 'Kizuna', category);
        await fsp.mkdir(dir, { recursive: true });
      } else {
        dir = resolveFilesPath(rawDir);
        let dirStat;
        try { dirStat = await fsp.stat(dir); } catch { throw fileError('目标文件夹不存在', 404); }
        if (!dirStat.isDirectory()) throw fileError('目标文件夹不存在', 404);
      }
      const data = await readBody(req, MAX_UPLOAD);
      if (!data.length) return sendJson(res, 400, errorObj('文件内容为空'));
      const finalName = uniqueFileName(dir, name);
      const target = path.join(dir, finalName);
      await fsp.writeFile(target, data);
      invalidateFileIndex();
      const entry = await entryForPath(target);
      logEvent(`电脑上传了文件 ${finalName}`);
      return sendJson(res, 200, {
        ...entry, ok: true,
      ...(auto ? { category, uploadRoot: '/sdcard/download/Kizuna' } : {})
      });
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '上传失败'));
    }
  }

  if (pathname === '/api/files/mkdir') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8') || '{}');
      const parent = resolveFilesPath(body.path);
      let parentStat;
      try { parentStat = await fsp.stat(parent); } catch { throw fileError('目标文件夹不存在', 404); }
      if (!parentStat.isDirectory()) throw fileError('目标文件夹不存在', 404);
      const name = sanitizeFileName(body.name);
      if (!name) return sendJson(res, 400, errorObj('文件夹名称无效'));
      const target = path.join(parent, name);
      if (fs.existsSync(target)) return sendJson(res, 400, errorObj('同名文件或文件夹已存在'));
      await fsp.mkdir(target);
      invalidateFileIndex();
      const entry = await entryForPath(target);
      logEvent(`电脑新建了文件夹 ${name}`);
      return sendJson(res, 200, entry);
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '新建文件夹失败'));
    }
  }

  if (pathname === '/api/files/rename') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8') || '{}');
      const source = resolveFilesPath(body.path);
      if (source === FILES_ROOT) return sendJson(res, 400, errorObj('根目录不能重命名'));
      let sourceStat;
      try { sourceStat = await fsp.stat(source); } catch { throw fileError('文件或文件夹不存在', 404); }
      const name = sanitizeFileName(body.name);
      if (!name) return sendJson(res, 400, errorObj('名称无效'));
      if (name === path.basename(source)) return sendJson(res, 200, await entryForPath(source, sourceStat));
      const target = path.join(path.dirname(source), name);
      if (fs.existsSync(target)) return sendJson(res, 400, errorObj('同名文件或文件夹已存在'));
      await fsp.rename(source, target);
      invalidateFileIndex();
      const entry = await entryForPath(target);
      logEvent(`电脑重命名了 ${path.basename(source)} → ${name}`);
      return sendJson(res, 200, entry);
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '重命名失败'));
    }
  }

  if (pathname === '/api/files/delete') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8') || '{}');
      const paths = Array.isArray(body.paths) ? body.paths : [];
      if (!paths.length) return sendJson(res, 400, errorObj('请选择要删除的文件或文件夹'));
      const results = [];
      let deleted = 0;
      for (const raw of paths) {
        try {
          const abs = resolveFilesPath(raw);
          if (abs === FILES_ROOT) throw fileError('根目录不能删除');
          let st;
          try { st = await fsp.lstat(abs); } catch { throw fileError('文件或文件夹不存在', 404); }
          if (!st.isFile() && !st.isDirectory() && !st.isSymbolicLink()) {
            throw fileError('文件或文件夹不存在', 404);
          }
          await fsp.rm(abs, { recursive: true, force: false });
          deleted++;
          results.push({ path: raw, ok: true });
        } catch (e) {
          results.push({ path: raw, ok: false, message: e.message || '删除失败' });
        }
      }
      if (deleted > 0) invalidateFileIndex();
      if (deleted > 0) logEvent(`电脑删除了 ${deleted} 个文件或文件夹`);
      return sendJson(res, 200, {
        ok: deleted === paths.length,
        deleted, failed: paths.length - deleted,
        message: deleted === paths.length ? '' : `有 ${paths.length - deleted} 项删除失败`,
        results
      });
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '删除失败'));
    }
  }

  if (pathname === '/api/file' || pathname === '/api/file-download') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const attachment = pathname === '/api/file-download';
      const abs = resolveFilesPath(q.get('path'));
      return await serveAbsoluteFile(req, res, abs, attachment);
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '读取文件失败'));
    }
  }

  if (pathname === '/api/file-thumb') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      return await serveFileThumb(req, res, q.get('path'));
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '读取图片失败'));
    }
  }

  if (pathname === '/api/search') {
    if (!isGet) return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const data = await searchFiles(q.get('q'), q.get('offset'), q.get('limit'), q.get('scope'));
      return sendJson(res, 200, data);
    } catch (e) {
      return sendJson(res, e.status || 400, errorObj(e.message || '搜索失败'));
    }
  }

  if (pathname === '/api/photos') {
    const offset = Math.max(0, Number(q.get('offset')) || 0);
    const limit = Math.min(200, Math.max(1, Number(q.get('limit')) || 60));
    const sort = q.get('sort') || 'date_desc';
    const from = Math.max(0, Number(q.get('from')) || 0);
    const to = Math.max(0, Number(q.get('to')) || 0);
    return sendJson(res, 200, await listPhotos({ offset, limit, sort, from, to }));
  }

  if (pathname.startsWith('/api/thumb/')) {
    const name = decodeId(pathname.slice('/api/thumb/'.length));
    if (!name) return sendJson(res, 400, errorObj('照片 ID 无效'));
    const filePath = path.join(PHOTOS_DIR, name);
    try {
      const data = await fsp.readFile(filePath);
      res.writeHead(200, { 'Content-Type': mimeOf(name), 'Content-Length': data.length, 'Cache-Control': 'private, max-age=600' });
      return res.end(data);
    } catch {
      return sendJson(res, 404, errorObj('无法生成缩略图'));
    }
  }

  if (pathname.startsWith('/api/photo/') || pathname.startsWith('/api/download/')) {
    const attachment = pathname.startsWith('/api/download/');
    const rest = attachment ? pathname.slice('/api/download/'.length) : pathname.slice('/api/photo/'.length);
    const name = decodeId(rest);
    if (!name) return sendJson(res, 400, errorObj('照片 ID 无效'));
    if (method === 'DELETE') {
      try {
        await fsp.unlink(path.join(PHOTOS_DIR, name));
        logEvent('电脑删除了 1 张照片');
        return sendJson(res, 200, { ok: true, id: rest });
      } catch (e) {
        return sendJson(res, 200, { ok: false, id: rest, message: '照片不存在或已被删除' });
      }
    }
    return servePhotoFile(req, res, name, attachment);
  }

  if (pathname === '/api/upload') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    const declared = Number(req.headers['content-length'] || 0);
    if (declared > MAX_UPLOAD) { req.resume(); return sendJson(res, 413, errorObj('文件过大，单张图片最大 300MB')); }
    const name = sanitizeName(q.get('name') || req.headers['x-file-name'] || `upload_${Date.now()}.jpg`);
    const mime = String(req.headers['content-type'] || '');
    if (!mime.startsWith('image/') && !IMAGE_EXTS.has(path.extname(name).toLowerCase())) {
      req.resume();
      return sendJson(res, 400, errorObj('仅支持上传图片文件（jpg / png / webp / gif / heic 等）'));
    }
    try {
      const data = await readBody(req, MAX_UPLOAD);
      if (!data.length) return sendJson(res, 400, errorObj('文件内容为空'));
      const finalName = await uniqueName(name);
      await fsp.writeFile(path.join(PHOTOS_DIR, finalName), data);
      logEvent(`电脑上传了 ${finalName}`);
      return sendJson(res, 200, { id: encodeId(finalName), name: finalName, size: data.length, mime: mimeOf(finalName) });
    } catch (e) {
      return sendJson(res, 400, errorObj(e.message || '上传失败'));
    }
  }

  if (pathname === '/api/zip') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8'));
      const ids = Array.isArray(body.ids) ? body.ids : [];
      const entries = [];
      const used = new Set();
      for (const id of ids) {
        const name = decodeId(id);
        if (!name) continue;
        try {
          const data = await fsp.readFile(path.join(PHOTOS_DIR, name));
          let entry = name;
          if (used.has(entry)) entry = `${id}_${name}`;
          used.add(entry);
          entries.push({ name: entry, data });
        } catch { /* skip */ }
      }
      if (!entries.length) return sendJson(res, 400, errorObj('请选择要下载的照片'));
      const zip = buildZip(entries);
      res.writeHead(200, {
        'Content-Type': 'application/zip',
        'Content-Length': zip.length,
        'Content-Disposition': contentDisposition(true, `Hikari_${entries.length}张照片.zip`)
      });
      res.end(zip);
      logEvent(`电脑打包下载了 ${entries.length} 张照片`);
      return;
    } catch (e) {
      return sendJson(res, 400, errorObj('打包失败：' + e.message));
    }
  }

  if (pathname === '/api/delete') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const body = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8'));
      const ids = Array.isArray(body.ids) ? body.ids : [];
      const results = [];
      let deleted = 0;
      let firstMessage = '';
      for (const id of ids) {
        const name = decodeId(id);
        if (!name) { results.push({ ok: false, id, message: '照片不存在或已被删除' }); continue; }
        try {
          await fsp.unlink(path.join(PHOTOS_DIR, name));
          deleted++;
          results.push({ ok: true, id });
        } catch {
          if (!firstMessage) firstMessage = '照片不存在或已被删除';
          results.push({ ok: false, id, message: '照片不存在或已被删除' });
        }
      }
      if (deleted > 0) logEvent(`电脑删除了 ${deleted} 张照片`);
      return sendJson(res, 200, {
        ok: true, deleted, failed: ids.length - deleted,
        message: firstMessage, results
      });
    } catch (e) {
      return sendJson(res, 400, errorObj('请求格式错误'));
    }
  }

  if (pathname === '/api/clipboard' || pathname === '/api/clipboard/clear') {
    if (method === 'GET' || method === 'HEAD') {
      if (pathname === '/api/clipboard/clear') return sendJson(res, 405, errorObj('不支持的请求方法'));
      return sendJson(res, 200, {
        ok: true, text: previewClipboard.text, length: previewClipboard.text.length,
        source: previewClipboard.source, readable: previewClipboard.readable,
        updatedAt: previewClipboard.updatedAt, max: CLIPBOARD_MAX,
        history: previewClipboardHistory
      });
    }
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    try {
      const payload = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8') || '{}');
      if (pathname === '/api/clipboard/clear' || payload.action === 'clear') {
        previewClipboardHistory.length = 0;
        logEvent('清空了剪贴板历史（预览）');
        return sendJson(res, 200, { ok: true, history: [] });
      }
      if (typeof payload.text !== 'string') return sendJson(res, 400, errorObj('请求体需要包含 text 字段'));
      if (payload.text.length > CLIPBOARD_MAX) {
        return sendJson(res, 400, errorObj(`剪贴板内容过长（最多 ${CLIPBOARD_MAX} 个字符）`));
      }
      previewClipboard.text = payload.text;
      previewClipboard.source = 'computer';
      previewClipboard.readable = true;
      previewClipboard.updatedAt = Date.now();
      recordPreviewClipboard(payload.text, 'computer');
      logEvent('电脑更新了手机剪贴板（预览）');
      return sendJson(res, 200, {
        ok: true, text: previewClipboard.text, length: previewClipboard.text.length,
        source: 'computer', updatedAt: previewClipboard.updatedAt,
        history: previewClipboardHistory
      });
    } catch (e) {
      return sendJson(res, 400, errorObj('请求格式错误'));
    }
  }

  if (pathname === '/api/adb/status') {
    if (method !== 'GET' && method !== 'HEAD') return sendJson(res, 405, errorObj('不支持的请求方法'));
    return sendJson(res, 200, { ok: true, ...previewAdb });
  }

  if (pathname.startsWith('/api/adb/')) {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    let payload = {};
    try {
      payload = JSON.parse((await readBody(req, 64 * 1024)).toString('utf8') || '{}');
    } catch {
      return sendJson(res, 400, errorObj('请求体不是有效的 JSON'));
    }
    if (pathname === '/api/adb/request') {
      previewAdb.running = true;
      previewAdb.granted = true;
      previewAdb.connected = true;
      previewAdb.permissionRequested = false;
      previewAdb.uid = 2000;
      previewAdb.message = 'Shizuku 已授权（预览模式）';
      previewAdb.lastError = '';
      logEvent('电脑申请了 Shizuku 权限（预览）');
      return sendJson(res, 200, { ok: true, ...previewAdb, requested: true });
    }
    if (pathname === '/api/adb/disconnect') {
      previewAdb.message = 'Shizuku 权限由系统管理，无需断开连接';
      return sendJson(res, 200, { ok: true, ...previewAdb });
    }
    if (pathname === '/api/adb/pair' || pathname === '/api/adb/connect') {
      return sendJson(res, 410, errorObj('ADB 已改用 Shizuku，无需配对或连接'));
    }
    if (pathname === '/api/adb/exec') {
      const command = String(payload.command == null ? '' : payload.command).trim();
      if (!command) return sendJson(res, 400, errorObj('命令不能为空'));
      if (previewAdb.granted !== true) {
        return sendJson(res, 400, errorObj('Shizuku 尚未授权，请先点击「授权 Shizuku」'));
      }
      if (command.length > 4096) return sendJson(res, 400, errorObj('命令过长（最多 4096 个字符）'));
      let output;
      if (command === 'getprop ro.product.model') output = 'Hikari Preview';
      else if (command === 'wm size') output = 'Physical size: 1080x2340';
      else if (command === 'pm list packages -3') {
        output = 'package:com.Yume.hikari\npackage:com.example.hikari.preview';
      } else if (command === 'dumpsys battery') {
        output = 'Current Battery Service state:\n  AC powered: false\n  level: 86\n  status: 2';
      } else if (command === 'getprop ro.build.version.release') output = '11';
      else output = `[preview] ${command}`;
      logEvent('电脑通过 Shizuku 执行了 ADB 命令（预览）');
      return sendJson(res, 200, {
        ok: true, output: output + '\n', command, connected: true,
        granted: true, mode: 'shizuku', preview: true
      });
    }
    return sendJson(res, 404, errorObj('接口不存在：' + pathname));
  }

  if (pathname === '/api/chat/messages') {
    if (method === 'GET' || method === 'HEAD') {
      return sendJson(res, 200, previewChatSnapshot());
    }
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    let payload;
    try {
      payload = JSON.parse((await readBody(req, 2 * 1024 * 1024)).toString('utf8') || '{}');
    } catch {
      return sendJson(res, 400, errorObj('请求体不是有效的 JSON'));
    }
    const text = typeof payload.text === 'string' ? payload.text.trim() : '';
    if (text.length > 4000) {
      return sendJson(res, 400, errorObj('消息过长（最多 4000 个字符）'));
    }
    let attachment = null;
    if (payload.attachment && typeof payload.attachment === 'object') {
      const rawPath = String(payload.attachment.path || '');
      if (!rawPath) return sendJson(res, 400, errorObj('附件路径不能为空'));
      try {
        const abs = resolveFilesPath(rawPath);
        const root = path.join(FILES_ROOT, 'download', 'Kizuna');
        const rel = path.relative(root, abs);
        if (rel === '' || rel.startsWith('..') || path.isAbsolute(rel)) {
          return sendJson(res, 400, errorObj('聊天附件只能来自 /sdcard/download/Kizuna'));
        }
        const st = await fsp.stat(abs);
        if (!st.isFile()) return sendJson(res, 400, errorObj('附件不存在'));
        const name = path.basename(abs);
        const encoded = encodeURIComponent(abs);
        attachment = {
          name, size: st.size, path: abs, category: uploadCategoryOf(name),
          url: '/api/file?path=' + encoded, thumbUrl: '/api/file-thumb?path=' + encoded
        };
      } catch (e) {
        return sendJson(res, 400, errorObj(e.message || '附件路径无效'));
      }
    }
    if (!text && !attachment) return sendJson(res, 400, errorObj('消息内容不能为空'));
    const fromPhone = payload.sender === 'phone';
    const message = {
      id: Date.now().toString(36) + '-' + previewChatSeq++,
      sender: fromPhone ? 'phone' : 'computer', text, timestamp: Date.now()
    };
    if (attachment) message.attachment = attachment;
    previewChat.messages.push(message);
    previewChat.messages = previewChat.messages.slice(-previewChat.max);
    logEvent(fromPhone
      ? '手机发送了一条聊天消息（预览）'
      : '电脑发送了一条聊天消息（预览）');
    return sendJson(res, 200, { ...previewChatSnapshot(), message });
  }

  if (pathname === '/api/chat/clear') {
    if (method !== 'POST') return sendJson(res, 405, errorObj('不支持的请求方法'));
    previewChat.messages = [];
    logEvent('电脑清空了本机聊天（预览）');
    return sendJson(res, 200, previewChatSnapshot());
  }

  sendJson(res, 404, errorObj('接口不存在：' + pathname));
}

try {
  const saved = JSON.parse(await fsp.readFile(PAIR_STATE_FILE, 'utf8'));
  if (Array.isArray(saved)) {
    for (const item of saved) {
      if (typeof item === 'string' && /^[0-9a-f]{64}$/.test(item)) pairedTokens.add(item);
    }
  }
} catch { /* 还没有配对记录 */ }

const server = http.createServer((req, res) => {
  handleRequest(req, res).catch((err) => {
    console.error(err);
    if (!res.headersSent) sendJson(res, 500, errorObj('服务器内部错误：' + err.message));
    else res.end();
  });
});

server.listen(PORT, '0.0.0.0', () => {
  console.log('Hikari · PC 预览服务器已启动');
  console.log(`  网页地址: http://localhost:${PORT}`);
  console.log(`  照片目录: ${PHOTOS_DIR}`);
  console.log(`  视频目录: ${VIDEOS_DIR}`);
  console.log(`  音频目录: ${AUDIO_DIR}`);
  console.log(`  文件目录: ${FILES_ROOT}`);
  console.log(PAIR_CODE_FIXED
    ? `  配对码（固定）: ${PAIR_CODE_FIXED}`
    : '  配对码: 首次访问时随机生成并打印在本终端');
  console.log('  配对状态会保存，重启后已配对的浏览器仍然有效');
  console.log('  按 Ctrl+C 停止');
});
