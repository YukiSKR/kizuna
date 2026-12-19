import fs from 'node:fs/promises';
import path from 'node:path';

// Build the offline translation tables shipped in the app.
// Chinese UI fragments are translated through the public MyMemory API.
// Results are cached so reruns resume instead of re-requesting everything.
const ROOT = path.resolve(import.meta.dirname, '..');
const SOURCES = [
  'app/src/main/assets/web/index.html',
  'app/src/main/assets/web/pair.html',
  'app/src/main/java/com/yume/kizuna/PhotoServer.java',
  'app/src/main/java/com/yume/kizuna/PairingManager.java',
  'app/src/main/java/com/yume/kizuna/MainActivity.java'
];
const LANGS = ['en', 'ja', 'zh-TW'];
const CJK_RUN = /[\u3000-\u303f\u3400-\u4dbf\u4e00-\u9fff\uff00-\uffef]+/g;
const CACHE_FILE = path.join(ROOT, '.preview-shots', 'i18n-cache.json');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const TW_DICT_DIR = path.join(ROOT, '.preview-shots', 'opencc');

// OpenCC conversion dictionaries (ISC licensed) are used for zh-TW so that
// Traditional Chinese does not depend on a remote translation service.
const twMap = new Map();
let twMaxKey = 0;
async function loadTwDictionary(file, onlySingleChar) {
  try {
    const lines = (await fs.readFile(path.join(TW_DICT_DIR, file), 'utf8')).split(/\r?\n/);
    for (const line of lines) {
      if (!line || line.startsWith('#') || !line.includes('\t')) continue;
      const parts = line.split('\t');
      const key = parts[0].trim();
      const value = (parts[1] || '').trim().split(/\s+/)[0];
      if (!key || !value || (onlySingleChar && key.length !== 1)) continue;
      twMap.set(key, value);
      if (key.length > twMaxKey) twMaxKey = key.length;
    }
  } catch {
    // The remote translation fallback still works when dictionaries are absent.
  }
}
await loadTwDictionary('STCharacters.txt', true);
await loadTwDictionary('STPhrases.txt', false);

function toTraditional(text) {
  if (!twMap.size) return '';
  let out = '';
  for (let i = 0; i < text.length;) {
    let hit = '';
    const max = Math.min(twMaxKey, text.length - i);
    for (let len = max; len >= 1; len--) {
      const key = text.substr(i, len);
      if (twMap.has(key)) { hit = key; break; }
    }
    if (hit) {
      out += twMap.get(hit);
      i += hit.length;
    } else {
      out += text[i++];
    }
  }
  return out;
}

function stripComments(file, text) {
  if (file.endsWith('.html')) {
    return text.replace(/<!--[\s\S]*?-->/g, '').replace(/<style[\s\S]*?<\/style>/gi, '');
  }
  return text
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/[^\n]*/g, '$1');
}

function collectRuns(text) {
  const set = new Set();
  for (const m of text.matchAll(CJK_RUN)) {
    if (/[\u3400-\u4dbf\u4e00-\u9fff]/.test(m[0]) && m[0].trim().length) {
      set.add(m[0]);
    }
  }
  return set;
}

function decodeEntities(s) {
  return s.replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'")
    .replace(/&lt;/g, '<').replace(/&gt;/g, '>');
}

let cache = {};
try {
  cache = JSON.parse(await fs.readFile(CACHE_FILE, 'utf8'));
} catch {
  cache = {};
}

async function translateOne(text, target) {
  const url = 'https://api.mymemory.translated.net/get?q=' +
    encodeURIComponent(text) + '&langpair=' + encodeURIComponent('zh-CN|' + target);
  let wait = 600;
  for (let attempt = 0; attempt < 4; attempt++) {
    try {
      const res = await fetch(url, {
        headers: { 'User-Agent': 'Mozilla/5.0' },
        signal: AbortSignal.timeout(15000)
      });
      if (!res.ok) throw new Error('HTTP ' + res.status);
      const data = await res.json();
      const out = data && data.responseData && data.responseData.translatedText;
      if (typeof out === 'string' && out.trim() && !/MYMEMORY WARNING/i.test(out)) {
        return decodeEntities(out.trim());
      }
      throw new Error('empty translation');
    } catch (e) {
      if (attempt === 3) return '';
      await sleep(wait);
      wait *= 2;
    }
  }
  return '';
}

async function main() {
  const all = new Set();
  for (const file of SOURCES) {
    const text = stripComments(file, await fs.readFile(path.join(ROOT, file), 'utf8'));
    for (const run of collectRuns(text)) all.add(run);
  }
  // Prefer the longest UI fragments first so the cache warms useful entries early.
  const runs = [...all].sort((a, b) => b.length - a.length || a.localeCompare(b));
  console.log('unique runs', runs.length, 'chars', runs.reduce((n, s) => n + s.length, 0));

  const maps = {};
  for (const lang of LANGS) maps[lang] = {};
  const tasks = [];
  for (const lang of LANGS) for (const key of runs) tasks.push({ lang, key });
  let next = 0;
  let done = 0;
  async function worker() {
    while (true) {
      const i = next++;
      if (i >= tasks.length) return;
      const { lang, key } = tasks[i];
      const cacheKey = lang + '\u0000' + key;
      let val = cache[cacheKey];
      if (lang === 'zh-TW' && twMap.size) {
        val = toTraditional(key);
        cache[cacheKey] = val;
      } else if (typeof val !== 'string') {
        val = await translateOne(key, lang);
        cache[cacheKey] = val;
      }
      if (val) maps[lang][key] = val;
      done++;
      if (done % 25 === 0 || done === tasks.length) {
        await fs.writeFile(CACHE_FILE, JSON.stringify(cache), 'utf8');
        console.log(done + '/' + tasks.length);
      }
      await sleep(30);
    }
  }
  // MyMemory is high-latency; a wider pool cuts the remaining zh-TW run substantially.
  const workers = Math.max(1, Number(process.env.KIZUNA_I18N_WORKERS || 20));
  await Promise.all(Array.from({ length: workers }, () => worker()));
  await fs.writeFile(CACHE_FILE, JSON.stringify(cache), 'utf8');

  // Short UI labels must stay concise and consistent; machine translation gives
  // poor results for isolated words (e.g. "设置" -> "settings.ini").
  const OVERRIDES = {
    en: {
      '设置': 'Settings', '服务': 'Services', '聊天': 'Chat', '主页': 'Home',
      '图片': 'Photos', '视频': 'Videos', '音频': 'Audio', '文件': 'Files',
      '剪贴板共享': 'Clipboard sharing', '网页投屏': 'Screen mirroring',
      '本机聊天': 'Local chat', 'Shizuku 终端': 'Shizuku terminal',
      '上传文件': 'Upload files', '使用引导': 'Guide', '刷新数据': 'Refresh',
      '局域网直连': 'Direct LAN connection', '内容': 'Content', '工具': 'Tools',
      '选择': 'Choose', '搜索': 'Search', '下一页': 'Next', '上一页': 'Previous',
      '已配对设备': 'Paired devices', '扫码打开': 'Scan to open', '项目地址': 'Project URL',
      '运行日志': 'Operation log', '本地缓存': 'Local cache',
      '外观与语言': 'Appearance & language', '深色主题': 'Dark theme', '语言': 'Language',
      '切换': 'Change', '选择语言': 'Choose language', '系统版本': 'System version',
      '应用版本': 'App version', '关于项目': 'About', '从手机读取': 'Read from phone',
      '发送到手机': 'Send to phone', '复制到电脑': 'Copy to computer',
      '读取电脑剪贴板': 'Read computer clipboard', '清空': 'Clear', '历史记录': 'History',
      '清空历史': 'Clear history', '添加文件': 'Add file', '发送': 'Send',
      '清空聊天': 'Clear chat', '本机': 'This device', '手机': 'Phone', '电脑': 'Computer',
      '上传到手机': 'Upload to phone', '文件管理': 'File manager', '最近': 'Recent',
      '资源回收站': 'Trash', '磁盘区': 'Storage', '当前文件夹': 'Current folder',
      '按名称排序': 'Sort by name', '新建文件夹': 'New folder', '刷新': 'Refresh',
      '全选': 'Select all', '取消': 'Cancel', '确定': 'OK', '关闭': 'Close',
      '重命名': 'Rename', '删除': 'Delete', '下载': 'Download', '分享': 'Share',
      '请先开启共享服务': 'Please start sharing first',
      '输入消息，发给电脑…': 'Type a message to your computer…',
      '请输入 1024-65535 之间的端口号': 'Enter a port between 1024 and 65535',
      '端口号必须在 1024-65535 之间': 'Port must be between 1024 and 65535',
      '端口已保存，正在重启服务…': 'Port saved, restarting the service…',
      'HTTPS 地址：': 'HTTPS address: ', '正在刷新聊天记录…': 'Refreshing chat history…',
      '无法打开文件选择器：': 'Unable to open file picker: ',
      '发送附件失败：': 'Failed to send attachment: ', '跳过': 'Skip',
      '正在停止…': 'Stopping…',
      '请在「已下载的服务」中找到 Kizuna 远程控制并开启': 'Enable "Kizuna Remote Control" in "Downloaded services"',
      '正在开启…': 'Starting…',
      '在电脑浏览器地址栏输入上面的地址（同一 Wi-Fi 下）': 'Open the address above in your computer browser (same Wi-Fi)',
      '开启后，确保电脑与手机连接同一个 Wi-Fi（或手机热点）': 'After starting, make sure the phone and computer are on the same Wi-Fi (or phone hotspot)',
      '暂无动态。\\n电脑打开网页后，这里会显示上传、下载、删除等记录。': 'No activity yet.\\nUploads, downloads, deletions and other actions will appear here after a computer opens the page.'
    },
    ja: {
      '设置': '設定', '服务': 'サービス', '聊天': 'チャット', '主页': 'ホーム',
      '图片': '画像', '视频': '動画', '音频': '音声', '文件': 'ファイル',
      '剪贴板共享': 'クリップボード共有', '网页投屏': '画面ミラーリング',
      '本机聊天': 'ローカルチャット', 'Shizuku 终端': 'Shizuku ターミナル',
      '上传文件': 'ファイルをアップロード', '使用引导': '使い方ガイド', '刷新数据': 'データを更新',
      '局域网直连': 'LAN 直接接続', '内容': '内容', '工具': 'ツール', '选择': '選択',
      '搜索': '検索', '下一页': '次へ', '上一页': '前へ', '已配对设备': 'ペアリング済みデバイス',
      '扫码打开': 'スキャンして開く', '项目地址': 'プロジェクト URL', '运行日志': '動作ログ',
      '本地缓存': 'ローカルキャッシュ', '外观与语言': '外観と言語', '深色主题': 'ダークテーマ',
      '语言': '言語', '切换': '変更', '选择语言': '言語を選択', '系统版本': 'システムバージョン',
      '应用版本': 'アプリバージョン', '关于项目': 'プロジェクトについて', '从手机读取': 'スマートフォンから読み取る',
      '发送到手机': 'スマートフォンに送信', '复制到电脑': 'パソコンにコピー',
      '读取电脑剪贴板': 'パソコンのクリップボードを読み取る', '清空': 'クリア', '历史记录': '履歴',
      '清空历史': '履歴を削除', '添加文件': 'ファイルを追加', '发送': '送信',
      '清空聊天': 'チャットをクリア', '本机': 'この端末', '手机': 'スマートフォン', '电脑': 'パソコン',
      '上传到手机': 'スマートフォンにアップロード', '文件管理': 'ファイル管理', '最近': '最近',
      '资源回收站': 'ごみ箱', '磁盘区': 'ストレージ', '当前文件夹': '現在のフォルダー',
      '按名称排序': '名前順', '新建文件夹': '新しいフォルダー', '刷新': '更新',
      '全选': 'すべて選択', '取消': 'キャンセル', '确定': 'OK', '关闭': '閉じる',
      '重命名': '名前を変更', '删除': '削除', '下载': 'ダウンロード', '分享': '共有',
      '输入消息，发给电脑…': 'パソコンに送るメッセージを入力…',
      '请输入 1024-65535 之间的端口号': '1024～65535 のポート番号を入力してください',
      '端口号必须在 1024-65535 之间': 'ポート番号は 1024～65535 の範囲で指定してください',
      '端口已保存，正在重启服务…': 'ポートを保存しました。サービスを再起動しています…',
      'HTTPS 地址：': 'HTTPS アドレス：', '正在刷新聊天记录…': 'チャット履歴を更新中…',
      '无法打开文件选择器：': 'ファイル選択画面を開けません：',
      '发送附件失败：': '添付ファイルの送信に失敗しました：', '跳过': 'スキップ',
      '正在停止…': '停止中…',
      '请在「已下载的服务」中找到 Kizuna 远程控制并开启': '「ダウンロード済みのサービス」で Kizuna リモートコントロールを見つけて有効にしてください',
      '正在开启…': '起動中…',
      '在电脑浏览器地址栏输入上面的地址（同一 Wi-Fi 下）': '同じ Wi-Fi 内のパソコンのブラウザで上記のアドレスを開いてください',
      '开启后，确保电脑与手机连接同一个 Wi-Fi（或手机热点）': '開始後、スマートフォンとパソコンが同じ Wi-Fi（またはスマートフォンのホットスポット）に接続していることを確認してください',
      '暂无动态。\\n电脑打开网页后，这里会显示上传、下载、删除等记录。': 'まだ動きはありません。\\nパソコンで Web ページを開くと、アップロードやダウンロード、削除などの履歴がここに表示されます。'
    },
    'zh-TW': {
      '设置': '設定', '服务': '服務', '聊天': '聊天', '主页': '主頁',
      '图片': '圖片', '视频': '影片', '音频': '音訊', '文件': '檔案',
      '剪贴板共享': '剪貼簿共享', '网页投屏': '網頁投影', '本机聊天': '本機聊天',
      'Shizuku 终端': 'Shizuku 終端', '上传文件': '上傳檔案', '使用引导': '使用導覽',
      '刷新数据': '重新整理', '局域网直连': '區網直連', '内容': '內容', '工具': '工具',
      '选择': '選擇', '搜索': '搜尋', '下一页': '下一頁', '上一页': '上一頁',
      '已配对设备': '已配對裝置', '扫码打开': '掃碼開啟', '项目地址': '專案網址',
      '运行日志': '執行日誌', '本地缓存': '本機快取', '外观与语言': '外觀與語言',
      '深色主题': '深色主題', '语言': '語言', '切换': '切換', '选择语言': '選擇語言',
      '系统版本': '系統版本', '应用版本': '應用程式版本', '关于项目': '關於專案',
      '从手机读取': '從手機讀取', '发送到手机': '傳送到手機', '复制到电脑': '複製到電腦',
      '读取电脑剪贴板': '讀取電腦剪貼簿', '清空': '清除', '历史记录': '歷史記錄',
      '清空历史': '清除歷史', '添加文件': '新增檔案', '发送': '傳送', '清空聊天': '清除聊天',
      '本机': '本機', '手机': '手機', '电脑': '電腦', '上传到手机': '上傳到手機',
      '文件管理': '檔案管理', '最近': '最近', '资源回收站': '資源回收桶', '磁盘区': '儲存空間',
      '当前文件夹': '目前資料夾', '按名称排序': '依名稱排序', '新建文件夹': '新增資料夾',
      '刷新': '重新整理', '全选': '全選', '取消': '取消', '确定': '確定', '关闭': '關閉',
      '重命名': '重新命名', '删除': '刪除', '下载': '下載', '分享': '分享'
    }
  };
  const EXTRA = {
    en: {
      '媒体': 'Media', '投屏': 'Cast',
      '服务已开启，等待电脑访问': 'Sharing is on, waiting for a computer',
      '服务未开启': 'Sharing is off',
      '在电脑浏览器打开这个地址': 'Open this address in a computer browser',
      '开启共享': 'Start sharing', '停止共享': 'Stop sharing', '复制地址': 'Copy address',
      '网页投屏与远程控制': 'Screen mirroring & remote control',
      '开启投屏后，电脑网页可以查看手机屏幕；开启无障碍控制后，还可以在网页上点击、滑动、返回和输入文字。':
        'After starting, view the phone screen in the computer browser. With accessibility control enabled, you can tap, swipe, go back and type text on the web page.',
      '投屏未开启': 'Screen mirroring is off', '开启投屏': 'Start mirroring',
      '停止投屏': 'Stop mirroring', '无障碍控制：去开启': 'Accessibility: enable',
      '首次开启投屏时系统会弹出录屏授权；无障碍服务需要在系统设置中手动开启。两者都只在本机运行，通过配对后的局域网连接使用。':
        'The system asks for screen capture permission the first time. Accessibility must be enabled manually in system settings. Both run only on this phone and are used over the paired LAN connection.',
      '使用步骤': 'How to use',
      '手机和电脑连接同一个 Wi-Fi（或电脑连接手机热点）': 'Connect the phone and computer to the same Wi-Fi (or connect the computer to the phone hotspot)',
      '点击上方「开启共享」，允许访问图片、视频和音频': 'Tap "Start sharing" above and allow access to photos, videos and audio',
      '在电脑浏览器输入主界面显示的 http 地址。首次打开时手机会弹出 6 位配对码，在电脑上输入即可，配对成功后长期有效。':
        'Open the HTTP address shown here in a computer browser. The first visit shows a 6-digit pairing code on the phone; enter it on the computer to pair permanently.',
      '配对成功后，即可浏览、播放、下载手机媒体，也可以把电脑文件上传到手机':
        'Once paired, browse, play and download phone media, or upload computer files to the phone.',
      '可选：在本页开启投屏并授权录屏，再开启无障碍控制；之后就能在电脑网页上查看屏幕并远程点击、滑动和输入文字':
        'Optional: start mirroring and allow screen capture on this page, then enable accessibility. You can then view and remotely tap, swipe and type on the phone from the web page.',
      '最近动态': 'Recent activity', '暂无动态。': 'No activity yet.',
      '手机媒体': 'Phone media', '服务端口': 'Service port', '手机型号': 'Phone model',
      '共享服务与已配对设备': 'Sharing service & paired devices',
      '保存后会自动重启共享服务，默认端口为 8088。': 'Saving restarts the sharing service. Default port: 8088.',
      '保存并重启': 'Save & restart',
      '手机和电脑连接同一个 Wi-Fi 后，扫描下方二维码即可访问。': 'Connect the phone and computer to the same Wi-Fi, then scan the QR code below.',
      '开启共享后自动生成二维码': 'The QR code appears after sharing starts',
      '查看、命名并管理所有配对过的电脑；撤销后该设备需要重新配对。': 'View, rename and manage all paired computers. Revoking a device requires it to pair again.',
      '最后访问': 'Last seen', '远程注销': 'Revoke', '在线': 'Online', '离线': 'Offline',
      '服务未开启：保存端口后回到主页点击开启共享': 'Sharing is off: save the port, return to Home and start sharing',
      '手机和电脑连接同一个 Wi-Fi 后，扫描下方二维码即可访问。': 'Connect the phone and computer to the same Wi-Fi, then scan the QR code below.'
    },
    ja: {
      '媒体': 'メディア', '投屏': 'キャスト',
      '服务已开启，等待电脑访问': '共有中・パソコンからのアクセスを待っています',
      '服务未开启': '共有はオフです',
      '在电脑浏览器打开这个地址': 'パソコンのブラウザでこのアドレスを開いてください',
      '开启共享': '共有を開始', '停止共享': '共有を停止', '复制地址': 'アドレスをコピー',
      '网页投屏与远程控制': '画面共有とリモート操作',
      '开启投屏后，电脑网页可以查看手机屏幕；开启无障碍控制后，还可以在网页上点击、滑动、返回和输入文字。':
        '開始すると、パソコンのブラウザでスマートフォンの画面を表示できます。ユーザー補助を有効にすると、Web ページ上でタップ、スワイプ、戻る操作、文字入力もできます。',
      '投屏未开启': '画面共有はオフです', '开启投屏': '画面共有を開始',
      '停止投屏': '画面共有を停止', '无障碍控制：去开启': 'ユーザー補助：有効にする',
      '首次开启投屏时系统会弹出录屏授权；无障碍服务需要在系统设置中手动开启。两者都只在本机运行，通过配对后的局域网连接使用。':
        '初回は画面キャプチャの許可を求められます。ユーザー補助はシステム設定で手動で有効にしてください。どちらもこの端末内だけで動作し、ペアリング済みの LAN 接続で使用します。',
      '使用步骤': '使用方法',
      '手机和电脑连接同一个 Wi-Fi（或电脑连接手机热点）': 'スマートフォンとパソコンを同じ Wi-Fi（またはパソコンをスマートフォンのホットスポット）に接続してください',
      '点击上方「开启共享」，允许访问图片、视频和音频': '上の「共有を開始」をタップし、写真・動画・音声へのアクセスを許可してください',
      '在电脑浏览器输入主界面显示的 http 地址。首次打开时手机会弹出 6 位配对码，在电脑上输入即可，配对成功后长期有效。':
        'ここに表示された HTTP アドレスをパソコンのブラウザで開きます。初回はスマートフォンに 6 桁のペアリングコードが表示されるので、パソコンで入力します。ペアリングは継続して有効です。',
      '配对成功后，即可浏览、播放、下载手机媒体，也可以把电脑文件上传到手机':
        'ペアリング後は、スマートフォンのメディアを閲覧・再生・ダウンロードでき、パソコンのファイルもアップロードできます。',
      '可选：在本页开启投屏并授权录屏，再开启无障碍控制；之后就能在电脑网页上查看屏幕并远程点击、滑动和输入文字':
        '任意：このページで画面共有を開始して録画を許可し、ユーザー補助を有効にすると、Web ページから画面を確認してタップ、スワイプ、文字入力ができます。',
      '最近动态': '最近のアクティビティ', '暂无动态。': 'まだ動きはありません。',
      '手机媒体': 'スマホのメディア', '服务端口': 'サービスポート', '手机型号': 'スマホの機種',
      '共享服务与已配对设备': '共有サービスとペアリング済みデバイス',
      '保存后会自动重启共享服务，默认端口为 8088。': '保存すると共有サービスが自動的に再起動します。既定のポートは 8088 です。',
      '保存并重启': '保存して再起動',
      '手机和电脑连接同一个 Wi-Fi 后，扫描下方二维码即可访问。': 'スマートフォンとパソコンを同じ Wi-Fi に接続し、下の QR コードをスキャンしてください。',
      '开启共享后自动生成二维码': '共有を開始すると QR コードが自動生成されます',
      '查看、命名并管理所有配对过的电脑；撤销后该设备需要重新配对。': 'ペアリング済みのパソコンを表示・名前変更・管理できます。取り消したデバイスは再ペアリングが必要です。',
      '最后访问': '最終アクセス', '远程注销': 'リモート削除', '在线': 'オンライン', '离线': 'オフライン',
      '服务未开启：保存端口后回到主页点击开启共享': '共有はオフです：ポートを保存し、ホームに戻って共有を開始してください'
    },
    'zh-TW': {
      '媒体': '媒體', '投屏': '投影',
      '服务已开启，等待电脑访问': '共享已開啟，等待電腦存取',
      '服务未开启': '共享未開啟',
      '在电脑浏览器打开这个地址': '在電腦瀏覽器開啟這個網址',
      '开启共享': '開啟共享', '停止共享': '停止共享', '复制地址': '複製網址',
      '网页投屏与远程控制': '網頁投影與遠端控制',
      '开启投屏后，电脑网页可以查看手机屏幕；开启无障碍控制后，还可以在网页上点击、滑动、返回和输入文字。':
        '開啟投屏後，電腦網頁可以查看手機螢幕；開啟無障礙控制後，還可以在網頁上點擊、滑動、返回和輸入文字。',
      '投屏未开启': '投屏未開啟', '开启投屏': '開啟投屏',
      '停止投屏': '停止投屏', '无障碍控制：去开启': '無障礙控制：前往開啟',
      '首次开启投屏时系统会弹出录屏授权；无障碍服务需要在系统设置中手动开启。两者都只在本机运行，通过配对后的局域网连接使用。':
        '首次開啟投屏時系統會跳出錄螢幕授權；無障礙服務需要在系統設定中手動開啟。兩者都只在本機執行，透過配對後的區網連線使用。',
      '使用步骤': '使用步驟',
      '手机和电脑连接同一个 Wi-Fi（或电脑连接手机热点）': '手機和電腦連線同一個 Wi-Fi（或電腦連線手機熱點）',
      '点击上方「开启共享」，允许访问图片、视频和音频': '點擊上方「開啟共享」，允許存取圖片、影片和音訊',
      '在电脑浏览器输入主界面显示的 http 地址。首次打开时手机会弹出 6 位配对码，在电脑上输入即可，配对成功后长期有效。':
        '在電腦瀏覽器輸入主畫面顯示的 HTTP 網址。首次開啟時手機會跳出 6 位配對碼，在電腦上輸入即可，配對成功後長期有效。',
      '配对成功后，即可浏览、播放、下载手机媒体，也可以把电脑文件上传到手机':
        '配對成功後，即可瀏覽、播放、下載手機媒體，也可以把電腦檔案上傳到手機。',
      '可选：在本页开启投屏并授权录屏，再开启无障碍控制；之后就能在电脑网页上查看屏幕并远程点击、滑动和输入文字':
        '選用：在本頁開啟投屏並授權錄螢幕，再開啟無障礙控制；之後就能在電腦網頁上查看螢幕並遠端點擊、滑動和輸入文字。',
      '最近动态': '最近動態', '暂无动态。': '暫無動態。',
      '手机媒体': '手機媒體', '服务端口': '服務連接埠', '手机型号': '手機型號',
      '共享服务与已配对设备': '共享服務與已配對裝置',
      '保存后会自动重启共享服务，默认端口为 8088。': '儲存後會自動重新啟動共享服務，預設連接埠為 8088。',
      '保存并重启': '儲存並重新啟動',
      '手机和电脑连接同一个 Wi-Fi 后，扫描下方二维码即可访问。': '手機和電腦連線同一個 Wi-Fi 後，掃描下方二維碼即可存取。',
      '开启共享后自动生成二维码': '開啟共享後自動產生二維碼',
      '查看、命名并管理所有配对过的电脑；撤销后该设备需要重新配对。': '檢視、命名並管理所有配對過的電腦；撤銷後該裝置需要重新配對。',
      '最后访问': '最後存取', '远程注销': '遠端註銷', '在线': '線上', '离线': '離線',
      '服务未开启：保存端口后回到主页点击开启共享': '共享未開啟：儲存連接埠後回到主頁點擊開啟共享'
    }
  };
  for (const lang of LANGS) Object.assign(OVERRIDES[lang], EXTRA[lang] || {});
  for (const lang of LANGS) Object.assign(maps[lang], OVERRIDES[lang] || {});

  const js = `window.KizunaI18n = (function () {
  'use strict';
  var MAPS = ${JSON.stringify(maps)};
  var LANG = 'zh-CN';
  var pattern = null;
  var map = null;
  function normalize(v) {
    v = String(v || '').replace('_', '-');
    if (v === 'zh' || v === 'zh-Hans' || v === 'zh-Hans-CN') return 'zh-CN';
    if (v === 'zh-Hant' || v === 'zh-Hant-TW' || v === 'zh-Hant-HK') return 'zh-TW';
    if (v === 'zh-TW' || v === 'zh-CN' || v === 'en' || v === 'ja') return v;
    if (v.indexOf('en-') === 0) return 'en';
    if (v.indexOf('ja-') === 0) return 'ja';
    return 'zh-CN';
  }
  function build(lang) {
    LANG = normalize(lang);
    map = MAPS[LANG] || null;
    if (!map) { pattern = null; return; }
    var keys = Object.keys(map).filter(function (k) { return map[k] && map[k] !== k; });
    keys.sort(function (a, b) { return b.length - a.length; });
    if (!keys.length) { pattern = null; return; }
    function esc(s) { return s.replace(/[.*+?^\${}()|[\\]\\\\]/g, '\\\\$&'); }
    pattern = new RegExp(keys.map(esc).join('|'), 'g');
  }
  function translate(text) {
    if (!map || !pattern || !text || !/[\\u3400-\\u9fff]/.test(text)) return text;
    if (LANG === 'ja' && /[\\u3040-\\u30ff]/.test(text)) return text;
    return text.replace(pattern, function (m) { return map[m] || m; });
  }
  function translateElement(el) {
    if (!el) return;
    if (el.nodeType === 3) {
      var v = translate(el.nodeValue);
      if (v !== el.nodeValue) el.nodeValue = v;
      return;
    }
    if (el.nodeType !== 1) return;
    if (el.tagName === 'SCRIPT' || el.tagName === 'STYLE') return;
    if (el.attributes) {
      for (var i = 0; i < el.attributes.length; i++) {
        var a = el.attributes[i];
        if (a.name === 'placeholder' || a.name === 'title' || a.name === 'aria-label' || a.name === 'alt') {
          var nv = translate(a.value);
          if (nv !== a.value) a.value = nv;
        }
      }
      if (el.tagName === 'INPUT' && el.value && el.type !== 'password' &&
          (el.type === 'button' || el.type === 'submit' || el.type === 'reset')) {
        var tv = translate(el.value);
        if (tv !== el.value) el.value = tv;
      }
    }
    for (var c = el.firstChild; c; c = c.nextSibling) translateElement(c);
  }
  var observer = null;
  function apply() {
    if (!map) return;
    translateElement(document.body);
    if (document.title) document.title = translate(document.title);
    if (observer) {
      observer.disconnect();
      observer.observe(document.body, { childList: true, subtree: true, characterData: true });
    }
  }
  function init() {
    var qp = new URLSearchParams(location.search).get('lang');
    var fromAttr = document.documentElement.getAttribute('data-lang');
    var raw = qp || fromAttr || 'zh-CN';
    if (raw.indexOf('__') === 0) raw = 'zh-CN';
    build(raw);
    document.documentElement.lang = LANG;
    if (!map) return;
    apply();
    observer = new MutationObserver(function (mutations) {
      for (var i = 0; i < mutations.length; i++) {
        var m = mutations[i];
        if (m.type === 'characterData') translateElement(m.target);
        else for (var j = 0; j < m.addedNodes.length; j++) translateElement(m.addedNodes[j]);
      }
    });
    observer.observe(document.body, { childList: true, subtree: true, characterData: true });
  }
  return {
    init: init,
    apply: apply,
    translate: translate,
    getLang: function () { return LANG; },
    setLang: function (lang) { build(lang); document.documentElement.lang = LANG; apply(); }
  };
})();
if (document.readyState === 'loading') window.addEventListener('DOMContentLoaded', window.KizunaI18n.init);
else window.KizunaI18n.init();
`;
  await fs.writeFile(path.join(ROOT, 'app/src/main/assets/web/i18n.js'), js);
  await fs.mkdir(path.join(ROOT, 'app/src/main/assets/i18n'), { recursive: true });
  await fs.writeFile(path.join(ROOT, 'app/src/main/assets/i18n/native.json'),
    JSON.stringify(maps, null, 2));
  console.log('written i18n assets');
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
