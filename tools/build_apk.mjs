#!/usr/bin/env node
/**
 * Kizuna · 离线 APK 构建脚本（不需要 Android Studio / Gradle / Android SDK）
 *
 * 流程：aapt2 编译资源 -> javac 编译 Java -> d8 生成 dex -> 写入 classes.dex -> apksig 签名
 * 工具首次运行时会自动下载到 .buildtools/（共约 40MB，来自 Maven 镜像 / GitHub）
 * 注意：aapt2 不支持中文路径，因此会把构建输入临时复制到系统临时目录（纯英文路径）再编译。
 *
 * 用法：node tools/build_apk.mjs
 * 产物：dist/Kizuna-1.1.apk
 */
import { execFileSync, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..');
const TOOLS = path.join(ROOT, '.buildtools');
const WORK = path.join(os.tmpdir(), 'Kizuna-apk-build');
const DIST = path.join(ROOT, 'dist');

const VERSION_NAME = '1.1';
const OUTPUT_APK = path.join(DIST, `Kizuna-${VERSION_NAME}.apk`);
const KEYSTORE = path.join(TOOLS, 'Kizuna.keystore');
const STORE_PASS = 'Kizuna123';
const KEY_ALIAS = 'Kizuna';

const PLATFORM = process.platform === 'win32' ? 'windows' : process.platform === 'darwin' ? 'osx' : 'linux';
const AAPT2_VERSION = '8.5.2-11315950';
const TOOL_URLS = {
  androidJar: 'https://raw.githubusercontent.com/Sable/android-platforms/master/android-30/android.jar',
  aapt2: `https://maven.aliyun.com/repository/google/com/android/tools/build/aapt2/${AAPT2_VERSION}/aapt2-${AAPT2_VERSION}-${PLATFORM}.jar`,
  r8: 'https://maven.aliyun.com/repository/google/com/android/tools/r8/8.5.35/r8-8.5.35.jar',
  apksig: 'https://maven.aliyun.com/repository/google/com/android/tools/build/apksig/8.5.2/apksig-8.5.2.jar'
};

const ANDROID_JAR = path.join(TOOLS, 'android-30.jar');
const AAPT2_JAR = path.join(TOOLS, 'aapt2.jar');
const R8_JAR = path.join(TOOLS, 'r8.jar');
const APKSIG_JAR = path.join(TOOLS, 'apksig.jar');
const AAPT2_DIR = path.join(TOOLS, 'aapt2');
const AAPT2_NAME = PLATFORM === 'windows' ? 'aapt2.exe' : 'aapt2';
const AAPT2 = path.join(AAPT2_DIR, AAPT2_NAME);
const SHIZUKU_LIBS = path.join(TOOLS, 'shizuku');
const SHIZUKU_JARS = [
  path.join(SHIZUKU_LIBS, 'api-classes.jar'),
  path.join(SHIZUKU_LIBS, 'aidl-classes.jar'),
  path.join(SHIZUKU_LIBS, 'shared-classes.jar'),
  path.join(SHIZUKU_LIBS, 'provider-classes.jar'),
  path.join(SHIZUKU_LIBS, 'annotation-1.3.0.jar')
];
const ZXING_JAR = path.join(TOOLS, 'zxing-core-3.5.3.jar');

function log(msg) {
  console.log('[build] ' + msg);
}

/** 有些机器只把 java/javac 加进了 PATH，jar/keytool 需要到 JDK 的 bin 目录里找 */
const JDK_BIN = (() => {
  try {
    const res = spawnSync('java', ['-XshowSettings:properties', '-version'], { encoding: 'utf8' });
    const text = (res.stderr || '') + (res.stdout || '');
    const m = /java\.home\s*=\s*(.+)/.exec(text);
    if (m) {
      const bin = path.join(m[1].trim(), 'bin');
      if (fs.existsSync(bin)) return bin;
    }
  } catch { /* ignore */ }
  return '';
})();

function jdkTool(name) {
  const exe = name + (process.platform === 'win32' ? '.exe' : '');
  const candidate = JDK_BIN ? path.join(JDK_BIN, exe) : '';
  return candidate && fs.existsSync(candidate) ? candidate : name;
}

function run(cmd, args, opts = {}) {
  try {
    return execFileSync(cmd, args, { cwd: WORK, stdio: ['ignore', 'pipe', 'pipe'], encoding: 'utf8', ...opts }) || '';
  } catch (e) {
    const detail = (e.stderr || '') + (e.stdout || '') || e.message;
    throw new Error(`${path.basename(cmd)} 执行失败:\n${detail}`);
  }
}

async function download(url, dest) {
  const res = await fetch(url, { redirect: 'follow' });
  if (!res.ok) throw new Error(`下载失败 HTTP ${res.status}: ${url}`);
  const data = Buffer.from(await res.arrayBuffer());
  if (data.length < 1024) throw new Error(`下载内容异常: ${url}`);
  fs.writeFileSync(dest, data);
  log(`已下载 ${path.basename(dest)} (${(data.length / 1024 / 1024).toFixed(1)} MB)`);
}

async function ensureTools() {
  fs.mkdirSync(TOOLS, { recursive: true });
  fs.mkdirSync(WORK, { recursive: true });
  if (!fs.existsSync(ANDROID_JAR)) await download(TOOL_URLS.androidJar, ANDROID_JAR);
  if (!fs.existsSync(R8_JAR)) await download(TOOL_URLS.r8, R8_JAR);
  if (!fs.existsSync(APKSIG_JAR)) await download(TOOL_URLS.apksig, APKSIG_JAR);
  if (!fs.existsSync(AAPT2)) {
    if (!fs.existsSync(AAPT2_JAR)) await download(TOOL_URLS.aapt2, AAPT2_JAR);
    fs.mkdirSync(AAPT2_DIR, { recursive: true });
    run(jdkTool('jar'), ['xf', AAPT2_JAR, AAPT2_NAME], { cwd: AAPT2_DIR });
    if (PLATFORM !== 'windows') fs.chmodSync(AAPT2, 0o755);
  }
  if (!fs.existsSync(KEYSTORE)) {
    log('生成签名密钥 .buildtools/Kizuna.keystore');
    run(jdkTool('keytool'), [
      '-genkeypair', '-keystore', KEYSTORE, '-storetype', 'PKCS12',
      '-alias', KEY_ALIAS, '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
      '-storepass', STORE_PASS, '-keypass', STORE_PASS,
      '-dname', 'CN=Kizuna, OU=Kizuna, O=Kizuna, C=CN'
    ]);
  }
}

function walk(dir, suffix, out = []) {
  for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, ent.name);
    if (ent.isDirectory()) walk(full, suffix, out);
    else if (ent.name.endsWith(suffix)) out.push(full);
  }
  return out;
}

/** 递归复制目录（不用 fs.cpSync，避免部分 Node 版本在中文路径下的兼容问题） */
function copyDir(src, dst) {
  fs.mkdirSync(dst, { recursive: true });
  for (const ent of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, ent.name);
    const d = path.join(dst, ent.name);
    if (ent.isDirectory()) copyDir(s, d);
    else fs.copyFileSync(s, d);
  }
}

// ------------------------------------------------------------------ ZIP 追加（写入 classes.dex）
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

function appendZipEntry(srcPath, entryName, data, dstPath) {
  const buf = fs.readFileSync(srcPath);
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('APK 不是合法的 ZIP 文件');
  const totalEntries = buf.readUInt16LE(eocd + 10);
  const cdSize = buf.readUInt32LE(eocd + 12);
  const cdOffset = buf.readUInt32LE(eocd + 16);
  const oldCd = buf.subarray(cdOffset, cdOffset + cdSize);

  const nameBuf = Buffer.from(entryName, 'utf8');
  const compressed = zlib.deflateRawSync(data, { level: 9 });
  const crc = crc32(data);
  const localOffset = buf.length;

  const local = Buffer.alloc(30);
  local.writeUInt32LE(0x04034b50, 0);
  local.writeUInt16LE(20, 4);
  local.writeUInt16LE(0x0800, 6); // UTF-8
  local.writeUInt16LE(8, 8);      // deflate
  local.writeUInt16LE(0, 10);
  local.writeUInt16LE(0, 12);
  local.writeUInt32LE(crc, 14);
  local.writeUInt32LE(compressed.length, 18);
  local.writeUInt32LE(data.length, 22);
  local.writeUInt16LE(nameBuf.length, 26);
  local.writeUInt16LE(0, 28);

  const central = Buffer.alloc(46);
  central.writeUInt32LE(0x02014b50, 0);
  central.writeUInt16LE(20, 4);
  central.writeUInt16LE(20, 6);
  central.writeUInt16LE(0x0800, 8);
  central.writeUInt16LE(8, 10);
  central.writeUInt16LE(0, 12);
  central.writeUInt16LE(0, 14);
  central.writeUInt32LE(crc, 16);
  central.writeUInt32LE(compressed.length, 20);
  central.writeUInt32LE(data.length, 24);
  central.writeUInt16LE(nameBuf.length, 28);
  central.writeUInt32LE(localOffset, 42);

  const newCdOffset = localOffset + local.length + nameBuf.length + compressed.length;
  const newCdSize = oldCd.length + central.length + nameBuf.length;
  const newEocd = Buffer.alloc(22);
  newEocd.writeUInt32LE(0x06054b50, 0);
  newEocd.writeUInt16LE(totalEntries + 1, 8);
  newEocd.writeUInt16LE(totalEntries + 1, 10);
  newEocd.writeUInt32LE(newCdSize, 12);
  newEocd.writeUInt32LE(newCdOffset, 16);

  fs.writeFileSync(dstPath, Buffer.concat([buf, local, nameBuf, compressed, oldCd, central, nameBuf, newEocd]));
}

/**
 * Windows 版 aapt2 用 -A 打包 assets 时，会把目录内的相对路径写成反斜杠
 * （例如 assets\web\index.html），而 Android 的 AssetManager 按正斜杠查找，
 * 会报 FileNotFoundException。这里把 ZIP 条目名里的 \ 原地改成 /（字节数不变，不影响任何偏移）。
 */
function fixEntryNameBackslashes(apkPath) {
  const buf = fs.readFileSync(apkPath);
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('aapt2 产物不是合法 ZIP');
  const cdOffset = buf.readUInt32LE(eocd + 16);
  const cdSize = buf.readUInt32LE(eocd + 12);
  let pos = cdOffset;
  const end = cdOffset + cdSize;
  let fixed = 0;
  while (pos + 46 <= end && buf.readUInt32LE(pos) === 0x02014b50) {
    const nlen = buf.readUInt16LE(pos + 28);
    const elen = buf.readUInt16LE(pos + 30);
    const clen = buf.readUInt16LE(pos + 32);
    const localOffset = buf.readUInt32LE(pos + 42);
    const nameStart = pos + 46;
    const localNameStart = localOffset + 30;
    for (let i = 0; i < nlen; i++) {
      if (buf[nameStart + i] === 0x5c) {
        buf[nameStart + i] = 0x2f;
        buf[localNameStart + i] = 0x2f;
        fixed++;
      }
    }
    pos += 46 + nlen + elen + clen;
  }
  if (fixed > 0) {
    fs.writeFileSync(apkPath, buf);
    log(`修正 ${fixed} 处 assets 路径反斜杠`);
  }
}

/** 检查最终 APK 的条目名：不能含反斜杠，且必须存在 assets/web/index.html */
function verifyApkEntryNames(apkPath) {
  const buf = fs.readFileSync(apkPath);
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('APK 不是合法 ZIP');
  const cdOffset = buf.readUInt32LE(eocd + 16);
  const cdSize = buf.readUInt32LE(eocd + 12);
  let pos = cdOffset;
  const end = cdOffset + cdSize;
  const names = [];
  while (pos + 46 <= end && buf.readUInt32LE(pos) === 0x02014b50) {
    const nlen = buf.readUInt16LE(pos + 28);
    const elen = buf.readUInt16LE(pos + 30);
    const clen = buf.readUInt16LE(pos + 32);
    const name = buf.subarray(pos + 46, pos + 46 + nlen).toString('utf8');
    if (name.includes('\\')) throw new Error('APK 条目名仍包含反斜杠: ' + name);
    names.push(name);
    pos += 46 + nlen + elen + clen;
  }
  if (!names.includes('assets/web/index.html')) {
    throw new Error('APK 缺少 assets/web/index.html，实际条目: ' + names.join(', '));
  }
}

// ------------------------------------------------------------------ 主流程
async function main() {
  log('检查构建工具…');
  await ensureTools();

  log('准备英文路径的临时构建目录…');
  fs.rmSync(WORK, { recursive: true, force: true });
  fs.mkdirSync(WORK, { recursive: true });
  copyDir(path.join(ROOT, 'app', 'src', 'main', 'res'), path.join(WORK, 'res'));
  copyDir(path.join(ROOT, 'app', 'src', 'main', 'assets'), path.join(WORK, 'assets'));
  copyDir(path.join(ROOT, 'app', 'src', 'main', 'java'), path.join(WORK, 'java'));
  fs.copyFileSync(path.join(ROOT, 'app', 'src', 'main', 'AndroidManifest.xml'), path.join(WORK, 'AndroidManifest.xml'));
  fs.copyFileSync(path.join(ROOT, 'tools', 'ApkSignTool.java'), path.join(WORK, 'ApkSignTool.java'));
  fs.copyFileSync(AAPT2, path.join(WORK, AAPT2_NAME));
  fs.copyFileSync(ANDROID_JAR, path.join(WORK, 'android-30.jar'));
  fs.copyFileSync(R8_JAR, path.join(WORK, 'r8.jar'));
  fs.copyFileSync(APKSIG_JAR, path.join(WORK, 'apksig.jar'));
  fs.copyFileSync(KEYSTORE, path.join(WORK, 'Kizuna.keystore'));
  for (const jar of [...SHIZUKU_JARS, ZXING_JAR]) {
    if (!fs.existsSync(jar)) throw new Error('缺少构建依赖: ' + path.basename(jar));
    fs.copyFileSync(jar, path.join(WORK, path.basename(jar)));
  }
  const aapt2 = path.join(WORK, AAPT2_NAME);

  fs.mkdirSync(path.join(WORK, 'gen'), { recursive: true });
  fs.mkdirSync(path.join(WORK, 'classes'), { recursive: true });
  fs.mkdirSync(path.join(WORK, 'dex'), { recursive: true });
  fs.mkdirSync(DIST, { recursive: true });

  // 1. aapt2 编译资源
  log('1/6 aapt2 编译资源');
  run(aapt2, ['compile', '--dir', 'res', '-o', 'res.zip']);

  // 2. aapt2 链接资源 + 打包 assets，生成 R.java
  log('2/6 aapt2 链接资源并生成 R.java');
  run(aapt2, [
    'link',
    '-o', 'base.apk',
    '-I', 'android-30.jar',
    '--manifest', 'AndroidManifest.xml',
    '-A', 'assets',
    '--java', 'gen',
    '--min-sdk-version', '26',
    '--target-sdk-version', '30',
    'res.zip'
  ]);
  fixEntryNameBackslashes(path.join(WORK, 'base.apk'));

  // 3. javac 编译
  log('3/6 javac 编译 Java 源码');
  const sources = [
    ...walk(path.join(WORK, 'java'), '.java'),
    ...walk(path.join(WORK, 'gen'), '.java')
  ].map((s) => path.relative(WORK, s).replace(/\\/g, '/'));
  fs.writeFileSync(path.join(WORK, 'sources.txt'), sources.map((s) => '"' + s + '"').join('\n'), 'utf8');
  run(jdkTool('javac'), [
    '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-Xlint:-options',
    '-bootclasspath', 'android-30.jar',
    '-cp', ['android-30.jar', ...SHIZUKU_JARS.map((j) => path.basename(j)), path.basename(ZXING_JAR)].join(path.delimiter),
    '-d', 'classes', '@sources.txt'
  ]);
  run(jdkTool('jar'), ['cf', 'classes.jar', '-C', 'classes', '.']);

  // 4. d8 生成 dex
  log('4/6 d8 生成 classes.dex');
  run(jdkTool('java'), [
    '-Xmx1g', '-cp', 'r8.jar', 'com.android.tools.r8.D8',
    '--release', '--min-api', '26', '--lib', 'android-30.jar',
    '--output', 'dex', 'classes.jar', ...SHIZUKU_JARS.map((j) => path.basename(j)), path.basename(ZXING_JAR)
  ]);

  // 5. 把 classes.dex 追加进 APK（不重写已有条目，保留 resources.arsc 的存储方式与对齐）
  log('5/6 写入 classes.dex');
  const dexFiles = fs.readdirSync(path.join(WORK, 'dex'))
    .filter((n) => /^classes\d*\.dex$/.test(n))
    .sort((a, b) => {
      const na = a === 'classes.dex' ? 1 : Number(a.match(/\d+/)[0]) + 1;
      const nb = b === 'classes.dex' ? 1 : Number(b.match(/\d+/)[0]) + 1;
      return na - nb;
    });
  if (dexFiles.length === 0) throw new Error('d8 没有生成 classes*.dex');
  let pendingApk = path.join(WORK, 'base.apk');
  for (const dex of dexFiles) {
    const nextApk = path.join(WORK, dex === dexFiles[dexFiles.length - 1]
      ? 'unsigned.apk' : 'step-' + dex);
    appendZipEntry(pendingApk, dex, fs.readFileSync(path.join(WORK, 'dex', dex)), nextApk);
    pendingApk = nextApk;
  }
  if (pendingApk !== path.join(WORK, 'unsigned.apk')) {
    fs.copyFileSync(pendingApk, path.join(WORK, 'unsigned.apk'));
  }

  // 6. 签名并校验
  log('6/6 签名并校验 APK');
  fs.mkdirSync(path.join(WORK, 'tools'), { recursive: true });
  run(jdkTool('javac'), ['-encoding', 'UTF-8', '-cp', 'apksig.jar', '-d', 'tools', 'ApkSignTool.java']);
  const cp = ['apksig.jar', 'tools'].join(path.delimiter);
  if (fs.existsSync(OUTPUT_APK)) fs.rmSync(OUTPUT_APK);
  run(jdkTool('java'), ['-cp', cp, 'ApkSignTool', 'sign',
    'unsigned.apk', OUTPUT_APK, 'Kizuna.keystore', STORE_PASS, KEY_ALIAS, STORE_PASS]);
  const verifyOut = run(jdkTool('java'), ['-cp', cp, 'ApkSignTool', 'verify', OUTPUT_APK]);
  console.log(verifyOut.trim());

  const badging = run(aapt2, ['dump', 'badging', OUTPUT_APK]);
  const pkgLine = badging.split('\n').find((l) => l.startsWith('package:')) || '';
  const appLine = badging.split('\n').find((l) => l.startsWith('application-label')) || '';
  console.log('[build] ' + pkgLine.trim());
  console.log('[build] ' + appLine.trim());

  verifyApkEntryNames(OUTPUT_APK);

  const size = fs.statSync(OUTPUT_APK).size;
  log(`构建完成 -> ${path.relative(ROOT, OUTPUT_APK)} (${(size / 1024).toFixed(1)} KB)`);
}

main().catch((err) => {
  console.error('[build] 失败：' + err.message);
  process.exit(1);
});
