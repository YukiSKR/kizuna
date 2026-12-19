# Kizuna

**手机装一个 App，电脑浏览器打开网页，同一个 Wi-Fi 下互通照片、视频、音乐和全部文件，还能看屏幕、共享剪贴板、本机聊天，以及借助 Shizuku 以 ADB 权限执行 Shell 命令。**

Kizuna 是一个轻量的局域网互通工具，思路参考开源项目 [PlainApp](https://github.com/plainhub/plain-app)：手机上运行一个局域网 HTTP 服务，电脑不需要装任何软件，用浏览器打开手机显示的地址，就能浏览手机里的照片、视频、音频和文件夹，全局搜索整个手机存储，在线查看大图、播放视频/音乐、下载原文件，以及直接新建、重命名、删除手机文件夹和上传电脑文件。Kizuna 1.0 在 Hikari 1.9 基础上完成更名（包名 `com.yume.kizuna`、全新应用图标），新增手机端「设置」页：可修改服务端口、查看扫码访问二维码和项目地址；聊天中的图片/视频显示缩略预览，其他文件按扩展名显示对应类型图标。Kizuna 1.1 重新设计了网页端字母 K 标识（浏览器 favicon 与网页侧栏），手机端底部导航调整为「聊天（左）/ 主页（中）/ 设置（右）」，并换上简约线性图标；同时修复了手机端聊天图片/视频缩略图加载和端口保存的持久化。Kizuna 1.2 将底部原「设置」升级为「服务」页：集中管理端口、访问二维码和已配对设备（重命名、在线状态、最后访问、分设备权限、远程注销）；服务页右上角齿轮进入整页设置，可切换深色主题与简体中文 / 繁體中文 / English / 日本語四种语言（手机端与网页同步切换，语言选择使用底部卡片面板）、查看系统/应用版本、查看并分享运行日志、清理本地缓存、查看项目地址。设置内切换主题或语言时不再播放进入动画。支持从其他 App 分享文本和文件到 Kizuna 本机聊天；网页端剪贴板新增历史记录，并提供可选的 HTTPS 访问地址（自签名证书，首次访问需手动信任）。此前版本已支持网页投屏与远程控制、剪贴板共享、媒体每页 60 项分页和日期筛选、Shizuku 终端、本机聊天与任意文件自动归类上传。

- 应用名：**Kizuna**　包名：`com.yume.kizuna`
- 安卓端：Java + Android 框架 API；v1.8 的 Shizuku 终端使用随项目打包的 Shizuku API/Provider 依赖（位于 `.buildtools/shizuku`），不再使用 LibADB
- 网页端：原生 HTML/CSS/JS（`index.html` + `pair.html`），随 App 内置
- 项目地址：[https://github.com/YukiSKR/kizuna](https://github.com/YukiSKR/kizuna)　作者 GitHub：[https://github.com/YukiSKR](https://github.com/YukiSKR)
- 当前版本：v1.2（**服务页与已配对设备管理 + 分设备权限/在线状态/最后访问/远程注销 + 四语言（简体/繁體/English/日本語）手机端与网页同步切换 + 深色主题/版本/可分享日志/本地缓存/项目信息整页设置 + 无重播进入动画 + 系统分享入口 + 剪贴板历史 + 可选 HTTPS 地址 + 网页字母 K 标识 + 手机端简约导航图标与导航重排 + 聊天缩略图修复 + 设置页端口/二维码/项目地址 + 聊天附件缩略预览与类型图标 + 手机端主页/聊天/服务底部导航 + 电脑手机聊天互通 + 媒体分页与日期筛选 + 手机文件夹管理 + 全局搜索 + 配对码保护 + 浏览器返回键 + 网页投屏与远程控制 + 剪贴板共享 + 本机聊天 + Shizuku 终端 + 任意文件自动归类上传**）

![网页端相册](docs/screenshot-web.png)

| 手机文件夹（仿 PlainApp） | 全局搜索全部媒体和文件 |
| --- | --- |
| ![手机文件夹](docs/screenshot-files.png) | ![全局搜索](docs/screenshot-global-search.png) |

| 最近文件 |
| --- |
| ![最近文件](docs/screenshot-files-recent.png) |

| 图片大图预览 | 手机浏览器访问 |
| --- | --- |
| ![大图预览](docs/screenshot-lightbox.png) | ![手机端](docs/screenshot-mobile.png) |

| 视频板块 | 音频板块 |
| --- | --- |
| ![视频板块](docs/screenshot-video.png) | ![音频板块](docs/screenshot-audio.png) |

| 电脑端配对页面 | 手机端弹出配对码 |
| --- | --- |
| ![配对页面](docs/screenshot-pair.png) | ![手机端配对确认](docs/screenshot-phone-pair.png) |

| 网页投屏与远程控制（电脑端） | 投屏页（手机浏览器） |
| --- | --- |
| ![网页投屏](docs/screenshot-screen.png) | ![手机端投屏](docs/screenshot-screen-mobile.png) |

| 剪贴板共享 | Shizuku 终端 |
| --- | --- |
| ![剪贴板共享](docs/screenshot-clipboard.png) | ![Shizuku 终端](docs/screenshot-adb.png) |

| 媒体日期筛选（区间） | 本机聊天 |
| --- | --- |
| ![日期筛选](docs/screenshot-date-filter.png) | ![本机聊天](docs/screenshot-chat.png) |

![手机端本机聊天与底部聊天/主页/服务导航](docs/screenshot-phone-chat.png)

| 手机端服务页（端口 / 二维码 / 已配对设备） | 已配对设备管理 |
| --- |
| ![服务页](docs/screenshot-service.png) | ![设备管理](docs/screenshot-devices.png) |

| 手机端设置页（深色主题 / 语言 / 版本 / 日志 / 项目） | 网页端剪贴板历史 |
| --- | --- |
| ![设置页](docs/screenshot-settings.png) | ![剪贴板历史](docs/screenshot-clipboard-history.png) |

![手机端语言选择面板（简体中文 / 繁體中文 / English / 日本語）](docs/screenshot-language.png)

## 三步用起来

1. 安装 `dist/Kizuna-1.2.apk`（需要 Android 8.0 及以上）。
2. 手机打开 **Kizuna**，按提示允许访问照片、视频和音频，点击「开启共享」。界面上会显示形如 `http://192.168.1.23:8088` 的地址。
3. 电脑和手机连接同一个 Wi-Fi（或电脑连手机热点），在电脑浏览器地址栏输入这个地址。首次访问会自动进入配对页，同时在手机上弹出 6 位配对码；在网页输入后即可进入媒体首页。配对码 5 分钟内有效，配对成功后当前浏览器长期有效，无需重复输入。

打开网页后：

| 想做什么 | 怎么做 |
| --- | --- |
| 首次配对 | 电脑第一次打开地址时自动跳到配对页，同时手机弹出 6 位配对码并发送通知；在网页输入后进入媒体首页。配对码 5 分钟内有效，同一浏览器最多试 5 次 |
| 长期访问 | 配对成功后浏览器保存长期令牌，关闭共享或重启 App 后仍有效；清除浏览器 Cookie、换浏览器或换电脑需要重新配对 |
| 修改端口 / 扫码访问 | 手机底部点「服务」，输入 1024–65535 的端口后点「保存并重启」。页面显示当前访问地址；下方二维码会在服务运行时随端口自动更新，手机和电脑处于同一 Wi-Fi 时可直接扫码打开 |
| 管理已配对设备 | 手机底部点「服务」，向下滑到「已配对设备」：显示所有配对过的电脑、在线/离线、最后访问时间和 IP；可自定义设备名称、点击权限胶囊开关 媒体/文件/聊天/投屏/工具 权限、远程注销某台设备（撤销其访问令牌，需要重新配对） |
| 设置 / 主题 / 语言 | 服务页右上角齿轮进入整页设置：切换深色主题或简体中文 / 繁體中文 / English / 日本語；语言选择为底部卡片面板（只显示语言名称，不显示语言代码），切换后手机端与网页端同步使用同一语言，并停留在设置页、不重播进入动画；可查看系统版本和应用版本、运行日志（分享/清空）、本地缓存（查看/清除）和项目地址 |
| 剪贴板历史 | 网页端「剪贴板共享」右侧显示最近 50 条最后一次读取/写入的纯文本（含来源手机/电脑和时间），点击历史可载入编辑框再发送；支持清空历史 |
| HTTPS 访问 | 服务开启后，电脑端首页和设置页会显示 `https://手机IP:HTTPS端口`（默认在 HTTP 端口 +1 起自动选择）。HTTP 下浏览器剪贴板 API 受限时可用 HTTPS 打开；证书为 Kizuna 自签名，首次访问需要手动信任 |
| 新手引导 | 首次打开网页自动弹出 5 步引导；之后随时点顶部 `?` 按钮可再看 |
| 浏览手机媒体 | 打开网页即是类似 PlainApp 的首页，点「图片 / 视频 / 音频」卡片进入对应板块；每页 60 项，用底部「上一页 / 下一页」翻页，不会无限加载到底 |
| 按日期筛选媒体 | 进入图片/视频/音频板块后点顶部「日期筛选」：单击某一天只看当天（例如 12.31）；先点 12.1 再点 12.31 则显示 12.1–12.31 的区间；点「清除」恢复全部。日历可切换月份，也可一键回到「今天」 |
| 管理手机文件夹 | 点首页「文件」卡片或左侧文件夹图标：左侧是「最近」、资源回收站和磁盘区容量，右侧可以直接浏览 `/storage/emulated/0` 下的所有文件夹和文件；支持进入子目录、面包屑返回、上传、新建文件夹、重命名、删除、下载和批量操作 |
| 看大图 | 点击任意照片；键盘 `←` `→` 切换，`Esc` 关闭；手机上可左右滑动 |
| 播放视频 | 视频板块显示缩略图、时长和播放角标，点击进入带控制条的播放器 |
| 播放音频 | 音频板块显示音符封面、文件名和大小，点击进入播放卡片，可拖动进度条 |
| 单张下载 | 鼠标移到文件上，点右上角的 ↓ 按钮直接下载这一个；或在预览里点「下载原图 / 下载视频 / 下载音频」 |
| 多选 | 点文件左上角的**小圆点**自动进入多选并选中该张；也可以点顶部「选择」按钮 |
| 批量下载 | 多选后点「下载所选」，每个文件单独下载为原文件（不打包成 ZIP） |
| 上传电脑文件到手机 | 在上传按钮或任意板块把文件拖进网页，可上传任意类型文件；默认按扩展名自动存到 `/sdcard/download/Kizuna/{图片,视频,音频,压缩包,安装包,文档,其他}`。在文件页进入某个文件夹后上传，则仍保存到当前文件夹 |
| 删除手机文件 | 预览里点「删除」，或批量选择后「删除所选」 |
| 搜索 / 排序 | 顶部搜索框会搜索**整个手机**的文件夹、图片、视频、音频和其他所有文件，并按类型汇总结果；在文件页搜索框里还可以只搜索当前文件夹及其子文件夹。文件列表可按名称或修改时间排序 |
| 浏览器返回 / 前进 | 鼠标侧键或浏览器「后退」会按层级返回：关闭大图/播放器 → 离开文件内搜索/最近文件 → 返回上一级文件夹 → 返回首页；「前进」可逐层恢复。修改搜索词不会产生多余的历史记录 |
| 网页查看并控制手机屏幕 | 手机首页点「开启投屏」并同意系统录屏授权；电脑网页点侧栏或首页的「网页投屏」即可实时查看。要点击/滑动/输入文字，还需在手机「无障碍」设置中开启「Kizuna 远程控制」。详见下方说明 |
| 共享剪贴板 | 电脑网页点首页或侧栏「剪贴板共享」，可以查看手机剪贴板、把网页文字发送到手机，或读取电脑剪贴板内容再发送；仅同步纯文本 |
| 本机聊天 | 电脑网页点首页或左侧的「本机聊天」，或直接在手机底部点「聊天」；两边是同一份消息记录，手机和电脑每 1.5 秒自动同步，可以发送文本和任意附件。记录保存在手机 App 内部，不会同步到云端 |
| 从其他 App 分享到 Kizuna | 在相册、文件管理器、浏览器等 App 里点「分享」，选择 Kizuna；文字或文件会保存为「我」的 Kizuna 聊天消息，并跳转到聊天页 |
| Shizuku 终端 | 手机安装并启动 Shizuku 后，在电脑网页打开「Shizuku 终端」，点击「授权 Shizuku」并允许，即可在页面里以 ADB Shell（uid 2000）权限执行命令。不再需要填写无线调试配对端口或连接端口。详见下方说明 |

> 说明：Android 11 及以上系统限制应用访问其他应用保存的文件。浏览手机全部文件夹、向任意目录上传文件、重命名/删除其他应用的文件，都需要先在 Kizuna 主界面打开「所有文件访问权限」；仅使用图片/视频/音频三个媒体板块时，不开启也能浏览、播放、下载、上传，并删除 Kizuna 自己上传的文件。

| 新手引导 | 多选模式 |
| --- | --- |
| ![新手引导](docs/screenshot-guide.png) | ![多选模式](docs/screenshot-select.png) |

### 网页投屏与远程控制（v1.6）

1. 手机开启共享服务后，在 Kizuna 首页找到「投屏」卡片，点「开启投屏」，在系统弹出的录屏授权弹窗中允许。此时手机通知栏会显示「网页投屏已开启」。
2. 只查看画面：电脑网页点左侧投影图标或首页「网页投屏」卡片，网页会显示手机实时画面。
3. 要远程操作：在手机首页点「无障碍控制：去开启」，进入系统无障碍设置，在「已下载的服务」中找到 **Kizuna 远程控制** 并开启。回到网页后状态变为「投屏中」，即可在画面上单击、按住拖动、用下方输入框发送文字，或点「返回 / 主页 / 最近 / 通知栏 / 锁屏」。
4. 电脑上的网页预览服务器处于「PC 预览模式」时，只显示页面和状态，不提供真实投屏，也不会发送控制指令。

> 投屏使用系统 `MediaProjection`，控制使用系统无障碍手势；不需要 root 或 ADB。画面为局域网内 JPEG 流（最高约 720p、目标 30 帧/秒，适合查看消息、操作 App 和演示，不用于高清录制）。标记为安全内容的界面会显示为黑屏，这是系统保护限制。录屏授权由系统掌握，重启手机或系统回收后会要求重新授权；无障碍服务也可能被系统省电策略停止，需要时重新开启即可。

### 剪贴板共享（v1.7；v1.2 新增历史与 HTTPS）

1. 电脑网页打开「剪贴板共享」。Kizuna App 在前台时会读取手机系统剪贴板并缓存到应用内部；网页会自动显示最近缓存的内容。
2. 点「从手机读取」可重新读取手机剪贴板；在文本框里修改文字后点「发送到手机」，文字会写入手机系统剪贴板，手机上的其他 App 可以直接粘贴。
3. 点「复制到电脑」或「读取电脑剪贴板」可使用浏览器剪贴板 API；浏览器出于安全限制可能要求 HTTPS/安全上下文或手动 `Ctrl+C`/`Ctrl+V`，页面会给出提示。
4. 只同步纯文本，最多 200000 个字符。Android 10 及以上限制后台读取系统剪贴板，所以当 Kizuna 不在前台时，网页读到的是上一次在前台捕获的缓存；把 Kizuna 切到前台即可刷新。
5. 右侧「历史记录」会保留最近 50 条读取/写入的纯文本（记录来源手机/电脑与时间），点击某条可载入编辑框；「清空历史」只清空历史，不会清空当前剪贴板。
6. 在普通 HTTP 页面里浏览器可能禁用剪贴板 API，此时使用服务页/设置页显示的 `https://手机IP:HTTPS端口` 打开网页；Kizuna 使用自签名证书，首次访问需在浏览器中手动信任。

### 本机聊天（v1.8 网页端 / v1.9 手机端）

1. 电脑网页点首页工具卡「本机聊天」或左侧聊天图标进入页面；手机端在底部状态栏点「聊天」。左侧是本地会话入口，右侧是类似 PlainApp「本地聊天」的消息流。
2. 电脑端在底部输入文字后按 Enter 或点「发送」，手机端在输入框输入后点「发送」；点「添加文件 / 附件」可选择任意文件作为附件，发送后会直接出现在消息流中，并可点击下载。图片和视频附件显示缩略图预览，压缩包、文档、安装包等其他文件按类型显示对应图标（如 ZIP 显示压缩包图标）。
3. 手机和电脑共用手机 App 私有目录里的聊天存储（`ChatStore.java`）：手机发送的消息由 `/api/chat/messages` 实时写入，电脑网页每 1.5 秒轮询一次，手机原生聊天页也每 1.5 秒刷新；电脑网页发送的消息也会自动出现在手机聊天页。刷新网页或切换底部导航不会丢失消息。
4. 附件保存在应用目录，手机端选择附件时会按文件类型自动归档到 `/sdcard/download/Kizuna` 的分类目录。默认保留最近 500 条消息，可点击「清空聊天」删除全部记录；消息只在当前手机本地存储，不会同步到云端。

### Shizuku 终端（v1.8）

1. 在手机上安装并启动 [Shizuku](https://shizuku.rikka.app/)，按 Shizuku 的引导完成激活（无线调试或连接电脑 ADB 均可）。Kizuna 不再自己实现无线调试配对/连接。
2. 保持 Shizuku 在后台运行，电脑网页点首页或左侧「Shizuku 终端」。
3. 首次使用点「授权 Shizuku」，在手机系统弹窗中允许 Kizuna 使用 Shizuku 权限；授权成功后页面显示「已授权」，即可在下方输入 Shell 命令并查看输出。页面还提供手机型号、Android 版本、屏幕分辨率、电池状态、第三方应用、系统应用等快捷命令。
4. 关闭 Shizuku 服务或重启手机后需要重新启动 Shizuku；如 Shizuku 服务被系统回收，需要重新打开 Shizuku 后再刷新页面。
5. 命令通过 Shizuku 以 ADB Shell（uid 2000）身份执行，不需要开启 USB 调试；部分需要 root 或设备所有者权限的命令仍可能失败。Kizuna 不再保存无线配对端口或 RSA 密钥。网页本身仍受 Kizuna 配对码保护，不要把访问地址或配对码透露给他人。

## 手机端界面

App 底部提供三个导航：**聊天（左）/ 主页（中）/ 服务（右）**，图标使用简约线性的 Lucide 图标（ISC 许可，`message-circle` / `house` / `sliders-horizontal` / `settings`）。主页展示服务状态、访问地址（可选中复制）、照片/视频/音频数量、投屏控制卡片（开启/停止投屏、开启无障碍控制）、使用步骤和最近动态（电脑打开页面、配对成功、上传、下载、删除、投屏、更新剪贴板都会实时显示）；聊天页可直接与电脑网页互发消息和附件，也支持接收其他 App 分享的文本和文件；服务页集中管理服务端口、访问二维码和已配对设备（重命名、在线状态、最后访问、分设备权限、远程注销），右上角齿轮打开整页设置（深色主题、四语言、系统/应用版本、可分享日志、本地缓存、关于项目）。App 在前台时会同步系统剪贴板缓存，Shizuku 终端仍通过网页操作。服务运行在前台 Service 中，切到后台或锁屏后网页依然可访问，通知栏会显示访问地址；投屏开启后使用独立的前台投屏通知。电脑首次访问时，App 会弹出 6 位配对码对话框，同时发送高优先级通知；配对成功后对话框自动关闭。

## 功能清单（Kizuna 1.2：设备管理 + 服务/整页设置 + 四语言同步 + 深色主题/日志/缓存 + 系统分享入口 + 剪贴板历史 + HTTPS + 此前全部功能）

- **配对保护**：电脑首次访问自动触发手机端 6 位配对码弹窗 + 高优先级通知；配对码 5 分钟有效、同一客户端最多尝试 5 次；验证成功后写入长期 HttpOnly Cookie（10 年），手机端只保存令牌的 SHA-256 哈希到 SharedPreferences；关闭共享或重启 App 后同一浏览器无需重新配对。
- **已配对设备管理**：`PairingManager` 为每个客户端保存设备 ID、浏览器/设备名称、自定义名称、首次配对时间、最后访问时间、最后 IP 和五项权限（`media` / `files` / `chat` / `screen` / `tools`）；服务页设备卡片支持自定义名称、在线/离线、最后访问、权限胶囊开关和远程注销（删除设备并撤销令牌）。`PhotoServer` 在鉴权后按 `requiredScope` 对 `/api/photos`、`/api/files`、`/api/chat`、`/api/screen`、`/api/clipboard`、`/api/adb` 等接口逐个检查权限，无权限返回 403 `permission_required`。
- **服务页与整页设置**：底部「服务」页显示端口、当前地址、二维码和「已配对设备」；右上角齿轮以整页方式打开设置：深色主题、简体中文/繁體中文/English/日本語四种语言（底部卡片选择面板，只显示语言名）、系统版本、应用版本、可分享/清空的运行日志（`AppLog`，`ACTION_SEND` 纯文本分享）、本地缓存大小与清除、项目地址与作者 GitHub 链接。设置内切换主题或语言后停留在设置页并抑制进入动画（`overridePendingTransition(0,0)`）。
- **四语言本地化**：手机端使用 `Localizer` 读取内置翻译表；网页端（`index.html` / `pair.html`）通过 `/i18n.js` 与 `data-lang` 自动翻译页面文本、按钮、提示及动态内容。语言选择保存在手机偏好设置中，`/api/info` 返回 `language`，网页加载和刷新时自动采用当前语言，手机端与网页端保持一致。
- **系统分享入口**：`MainActivity` 处理 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`，支持其他 App 分享纯文本和任意文件到 Kizuna；文本和文件保存为「我」的聊天消息并打开聊天页，附件按扩展名自动归类到 `/sdcard/download/Kizuna`。
- **剪贴板历史**：`ClipboardBridge` 在本地维护最多 50 条历史（文本、来源手机/电脑、时间），`PhotoServer` 的 `/api/clipboard` POST/GET 返回历史，`/api/clipboard/clear` 可清空；网页侧栏点击历史可载入编辑框后再发送。
- **可选 HTTPS 访问**：`PhotoServer` 在 HTTP 服务之后用内置自签名 PKCS12 证书（`assets/kizuna_https.p12`，本机地址加入 SAN）启动 `HttpsServer`，默认从 HTTP 端口 +1 起尝试 20 个端口；`/api/info` 返回 `https_port` 与 `https_url`，网页首页/设置页显示 HTTPS 打开链接。
- **一次配对，之后免验证**：同一个浏览器通过配对后，后续浏览、搜索、下载和上传都复用同一个长期 Cookie；网页不会轮询配对接口，手机端会记住已关闭的弹窗，同一客户端不会每隔几秒重复弹出配对码。换浏览器、换设备或清除浏览器站点数据后需要重新配对。
- **手机文件夹**：直接访问共享存储目录，浏览任意文件夹与子目录，显示路径面包屑；左侧栏显示最近修改的文件、资源回收站入口和磁盘容量条；支持新建文件夹、重命名、删除、上传文件到当前文件夹、下载单个文件；列表提供复选框、批量下载和批量删除。文件操作会直接作用于手机上的真实文件。
- **全局搜索**：顶部搜索框不再只过滤当前图片列表，而是搜索整个手机存储中的文件夹、图片、视频、音频和其他文件，并给出按类型的命中数量；文件页内搜索会把范围限定在当前文件夹及其子文件夹。手机端优先用 MediaStore 的文件索引快速构建完整索引（不支持时回退到目录遍历）。
- **手机 App**：一键开启/停止共享、局域网地址自动探测（优先 Wi-Fi / 热点网卡）、端口占用自动顺延（8088–8107）、复制地址、三媒体权限引导（Android 13+ 用 `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO`，14+ 支持仅选部分照片）、「所有文件访问权限」引导卡片（开启后网页可删除任意媒体，授权后卡片自动消失）、前台服务保活、动态日志
- **网页端**：类似 PlainApp 的首页（左侧导航、设备标题、图片/视频/音频/文件分类卡片与工具卡片）、新版字母 **K** favicon 与侧栏标识、首次进入的 5 步新手引导、三板块切换、响应式媒体网格、缩略图懒加载与骨架屏、搜索、排序、图片大图预览、视频播放器、音频播放卡片、文件右上角单张快速下载、点左上角小圆点自动进入多选、多选后逐张下载原文件（不打包 ZIP）、多文件上传（任意类型，带进度面板，支持拖拽，默认自动归类到 `/sdcard/download/Kizuna`）、删除确认、空状态/错误重试、Toast 提示、移动端底部导航
- **浏览器历史导航**：用 History API 维护首页、媒体板块、文件目录、最近文件、文件夹内搜索、全局搜索和灯箱预览等层级；鼠标后退键/浏览器后退按层返回，浏览器前进可恢复状态和列表，全局搜索改词只替换当前历史记录
- **媒体分页与日期筛选**：图片、视频、音频板块统一按每页 60 项展示，底部有上一页/下一页、当前页/总页数提示和总数；不会随滚动自动加载全部内容。日期筛选提供月历：单击一天只显示当天，再点另一天自动形成日期区间，支持跨月切换、回到今天和清除筛选；筛选结果仍按 60 项分页，后端使用 `from`/`to` 毫秒边界（`to` 为排他上界）在 MediaStore 查询阶段过滤
- **网页投屏与远程控制**：手机端用 `MediaProjection + ImageReader` 抓取屏幕（720p 上限、目标 30 帧/秒、JPEG 质量 36），通过已配对的局域网 HTTP 连接输出 MJPEG 流；网页端轮询状态并显示实时画面，支持鼠标单击、按住拖动（滑动）、文字输入和「返回 / 主页 / 最近 / 通知栏 / 锁屏」五个系统操作。控制功能使用 `AccessibilityService.dispatchGesture`，需用户在手机无障碍设置中手动开启；未开启时自动降级为只读观看，网页控制按钮禁用；手机端明确停止投屏后，电脑端自动回到未开启状态
- **剪贴板共享**：网页端 GET/POST `/api/clipboard`；App 前台每 1.5 秒捕获系统剪贴板，HTTP 读不到实时内容时回退到 SharedPreferences 缓存。支持把网页文字写入手机剪贴板，以及读取/复制浏览器剪贴板；单次最多 200000 字符，只同步纯文本，不传输图片或富文本
- **本机聊天**：网页端新增独立聊天页，参考 PlainApp「本地聊天」的单会话界面；支持文本、任意文件附件、消息持久化、刷新/清空和附件下载。服务端 `ChatStore.java` 将会话写入 App 私有目录，默认最多保留 500 条消息，接口为 `GET/POST /api/chat/messages` 与 `POST /api/chat/clear`，并且需要网页配对 Cookie
- **手机端本机聊天与互通（v1.2 服务页布局）**：手机 App 底部导航为「聊天 / 主页 / 服务」，聊天页原生展示同一份 `ChatStore` 消息流，支持发送文本、选择任意文件作为附件；附件会经 `FileLibrary.saveUploadAuto` 自动归档到 `/sdcard/download/Kizuna` 对应分类目录。聊天消息中的图片/视频会加载缩略图，文件不存在时显示不可用占位，其他文件按扩展名显示类型图标；缩略图失败会自动在同一消息文件名下回退查找并提示文件已不存在。手机端通过同一个 HTTP 服务读写聊天记录，电脑网页与手机原生页面各自每 1.5 秒轮询刷新，双向消息实时可见；网页端仅在消息内容变化时重绘，避免输入框/附件选择状态被打断
- **Shizuku 终端**：`AdbBridge` 改用 Shizuku API：通过 `IShizukuService.newProcess(new String[]{"sh","-c",cmd}, null, null)` 以 ADB Shell（uid 2000）执行命令，并读取 stdout/stderr、超时 20 秒、输出上限 512KB。网页提供 Shizuku 授权按钮、状态显示、快捷命令和终端输出区；不再包含 LibADB 无线调试配对/连接/RSA 密钥逻辑
- **任意文件自动归类上传**：网页上传按钮和拖拽上传接受任意类型文件；当没有指定目标文件夹时，`FileLibrary.saveUploadAuto` 根据扩展名创建并写入 `/sdcard/download/Kizuna` 下的 `图片/视频/音频/压缩包/安装包/文档/其他` 分类目录（单个文件上限 300MB）。在文件管理页进入某个文件夹后上传仍保存到当前文件夹
- **服务端**：图片/视频缩略图（系统 `loadThumbnail` + 手动采样兜底 + 内存 LRU 缓存，预览模式视频用占位图）、原文件与下载支持 HTTP `Range`（断点续传、大文件流式发送，不整文件读入内存）、上传直接写入 MediaStore（图片/视频/音频分别存到 `Pictures` / `Movies` / `Music` 下的 `Kizuna` 目录，Android 10+ 无需存储权限）、文件 API 支持目录列表、最近文件、全局/目录内搜索、缩略图、上传、新建、重命名、删除、ZIP 流式打包

## 项目结构

```
Kizuna/
├─ app/src/main/
│  ├─ AndroidManifest.xml
│  ├─ java/com/yume/kizuna/
│  │  ├─ MainActivity.java        主界面（纯代码构建 UI）
│  │  ├─ PhotoServer.java         HTTP 服务与路由（ServerSocket 实现）
│  │  ├─ PhotoStore.java          相册读写：列表、缩略图、上传、删除、ZIP
│  │  ├─ MediaLibrary.java        视频/音频读写：列表、缩略图、上传、删除、ZIP
│  │  ├─ FileLibrary.java         手机文件夹浏览、文件操作与全盘搜索索引
│  │  ├─ PairingManager.java      配对码、长期令牌、设备记录/权限与配对弹窗通知
│  │  ├─ PhotoServerService.java  前台服务（保活 + 通知）
│  │  ├─ ScreenCaptureManager.java  MediaProjection 投屏抓帧与 MJPEG 帧队列
│  │  ├─ RemoteControlService.java 无障碍手势/文字/系统按键
│  │  ├─ ClipboardBridge.java    手机剪贴板读写与前台缓存
│  │  ├─ AppLog.java             运行日志（设置页预览与分享）
│  │  ├─ ChatStore.java          本机聊天消息与附件持久化
│  │  ├─ AdbBridge.java          Shizuku 权限申请与 ADB Shell 命令执行
│  │  ├─ ServerManager.java       服务全局状态单例
│  │  └─ NetUtils.java            局域网 IP 探测
│  ├─ assets/web/index.html       网页端媒体首页（手机 App 与 PC 预览共用同一份）
│  ├─ assets/web/pair.html        配对页面
│  ├─ assets/kizuna_https.p12     自签名 HTTPS 证书（内置测试证书）
│  └─ res/                        图标、字符串、主题
├─ preview/server.mjs             PC 预览服务器（模拟手机 API 与配对流程，复用同一份网页）
├─ tools/
│  ├─ build_apk.mjs               离线 APK 构建脚本（无需 Android SDK）
│  ├─ ApkSignTool.java            apksig 签名/校验工具
│  ├─ ui-smoke.mjs                网页端自动化冒烟测试（Edge + CDP，无 npm 依赖）
│  ├─ history-regression.mjs      浏览器后退/前进层级回归测试（Edge + CDP）
│  ├─ media-regression.mjs        媒体 60 项分页与日期筛选回归测试
│  └─ gen_icons.py                从 assets/app-icon.jpg 生成各分辨率图标
├─ assets/app-icon.jpg            应用图标原图
├─ docs/                          界面截图
├─ dist/Kizuna-1.2.apk          已构建并签名的安装包
├─ build.gradle.kts 等            Android Studio / Gradle 工程配置（可选）
└─ README.md
```

## 在电脑上预览（不需要手机）

`preview/server.mjs` 实现了与手机端相同的 API、网页和配对流程，用本地文件夹模拟手机存储（图片 / 视频 / 音频 / 文件各一个目录），剪贴板、Shizuku 终端、本机聊天以及自动归类上传也提供模拟状态用于界面演示。未指定配对码时每次启动随机生成 6 位码并打印在终端：

```bash
# 指定固定配对码（方便测试），并指定任意目录
node preview/server.mjs --photos "D:/我的照片" --videos "D:/视频" --audio "D:/音乐" --files "D:/文件" --pair-code 123456
# 浏览器打开 http://localhost:8090，输入终端显示的 6 位配对码
```

网页上的所有操作（配对、浏览、搜索、播放、上传、下载、删除、新建文件夹、重命名）都会直接作用于这四个文件夹，可以完整体验交互。默认目录为 `preview/photos`、`preview/videos`、`preview/audio`、`preview/files`；已配对设备的令牌哈希持久化在 `preview/.pair-tokens.json`（已加入 `.gitignore`）。

## HTTP API

网页端与手机端之间就是这一组接口（JSON 为 UTF-8；错误返回 `{"ok":false,"error":"..."}`）。

除 `/pair`、`/api/pair`、`/favicon.ico`、`/api/health` 外，所有页面和 API 都需要有效的长期配对 Cookie：未配对访问 `/` 会 302 到 `/pair`，访问受保护 API 返回 401 `{"ok":false,"pair_required":true,...}`。浏览器第一次访问 `/` 时服务端会创建客户端标识 Cookie 并生成配对码，同一浏览器在配对码有效期内复用同一个码（手机端使用 `Kizuna_cid` / `Kizuna_pair`，预览服务器使用对应的小写 Cookie）。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/pair` | 配对页面（无需配对） |
| POST | `/api/pair` | 请求体 `{"code":"123456"}`；成功返回 `{"ok":true,"paired":true}` 并下发长期配对 Cookie（`Max-Age=315360000`、`HttpOnly`、`SameSite=Lax`）；错误递增尝试次数 |
| GET | `/` | 网页端媒体首页（需配对；未配对 302 到 `/pair`） |
| GET | `/api/info` | 设备型号、Android 版本、照片/视频/音频/文件数量、版本号、`port`、`url`、可选 `https_url`/`https_port`、当前设备名 `client_name` 与五项权限 `permissions`（需配对） |
| GET | `/api/presence` | 在线心跳；返回 `{"ok":true,"online":true,"serverTime":...}`，并刷新当前设备的最后访问时间（网页每 45 秒调用一次） |
| GET | `/api/media?kind=image&offset=0&limit=60&sort=date_desc&from=毫秒&to=毫秒` | 统一媒体列表，`kind` 可取 `image` / `video` / `audio`；`from`/`to` 可选，按添加时间过滤，`to` 为排他上界 |
| GET | `/api/media-thumb/{kind}/{id}?size=480` | 图片/视频缩略图（音频无缩略图） |
| GET | `/api/media/{kind}/{id}` | 原文件（支持 `Range`） |
| GET | `/api/media-download/{kind}/{id}` | 原文件下载（`Content-Disposition: attachment`） |
| DELETE | `/api/media/{kind}/{id}` | 删除单个媒体 |
| POST | `/api/media-upload?kind=video&name=xxx.mp4` | 请求体为文件二进制，按类型保存到手机媒体库 |
| POST | `/api/media-zip` | 请求体 `{"kind":"video","ids":[...]}`，返回 ZIP 流 |
| POST | `/api/media-delete` | 请求体 `{"kind":"video","ids":[...]}`，返回每个文件的删除结果 |
| GET | `/api/files/roots` | 共享存储根目录、剩余/总容量与全部文件访问权限状态 |
| GET | `/api/files?path=/storage/emulated/0&offset=0&limit=80&sort=name` | 列出文件夹内容，文件夹优先，返回面包屑、条目与可写状态 |
| GET | `/api/files/recent?offset=0&limit=80` | 最近修改的文件（按媒体库/文件索引汇总） |
| GET | `/api/file?path=...` | 读取任意文件（支持 `Range`，用于预览和播放） |
| GET | `/api/file-download?path=...` | 下载任意文件（`Content-Disposition: attachment`） |
| GET | `/api/file-thumb?path=...&size=400` | 文件缩略图（图片直出/视频取帧，其他类型返回 404） |
| POST | `/api/files/upload?name=xxx[&path=目录]` | 请求体为文件二进制；指定 `path` 时写入该文件夹，省略 `path` 时按扩展名自动归类到 `/sdcard/download/Kizuna/{图片,视频,音频,压缩包,安装包,文档,其他}`，响应包含 `category` 与 `uploadRoot`；单文件上限 300MB |
| POST | `/api/files/mkdir` | 请求体 `{"path":"...","name":"新文件夹"}`，在指定路径新建文件夹 |
| POST | `/api/files/rename` | 请求体 `{"path":"...","name":"新名称"}`，重命名文件或文件夹 |
| POST | `/api/files/delete` | 请求体 `{"paths":["..."]}`，删除文件或文件夹（目录递归） |
| GET | `/api/search?q=旅行&scope=...&offset=0&limit=80` | 全局搜索；`scope` 可限定到某个文件夹，返回条目、总数、索引数与按类型统计 |
| GET | `/api/photos?offset=0&limit=60&sort=date_desc&from=毫秒&to=毫秒` | 分页相册列表（`date_desc` / `date_asc` / `name`）；`from`/`to` 可选，按添加时间过滤，`to` 为排他上界 |
| GET | `/api/thumb/{id}?size=400` | JPEG 缩略图 |
| GET | `/api/photo/{id}` | 原图（支持 `Range`） |
| GET | `/api/download/{id}` | 原图下载（`Content-Disposition: attachment`） |
| DELETE | `/api/photo/{id}` | 删除单张 |
| POST | `/api/upload?name=xxx.jpg` | 请求体为图片二进制，保存到手机相册 |
| POST | `/api/zip` | 请求体 `{"ids":[...]}`，返回 ZIP 流（网页端已改为逐张下载，接口保留备用） |
| POST | `/api/delete` | 请求体 `{"ids":[...]}`，返回每张的删除结果 |
| GET | `/api/health` | 健康检查（无需配对） |
| GET | `/api/screen/status` | 投屏状态：是否运行、画面尺寸、最近帧序号、无障碍是否可用等（需配对） |
| GET | `/api/screen/stream` | 投屏画面，`multipart/x-mixed-replace` JPEG 流（需配对；未开启投屏时返回 503 JSON） |
| POST | `/api/screen/control` | 请求体 `{"type":"tap","x":0.5,"y":0.5}`；`type` 支持 `tap`、`swipe`（`x1,y1,x2,y2,duration`）、`text`（`text`）、`back`、`home`、`recents`、`notifications`、`lock`；坐标按 0–1 归一化。需要手机开启无障碍控制 |
| POST | `/api/screen/stop` | 电脑端停止手机投屏 |
| GET/HEAD | `/api/clipboard` | 读取手机剪贴板内容：返回 `text`、`length`、`source`（`phone` / `cache` / `empty`）、`readable`、`updatedAt`、`max` 与最近 50 条 `history`；手机不在前台时通常返回缓存 |
| POST | `/api/clipboard` | 请求体 `{"text":"..."}`；写入手机系统剪贴板并记录历史（最多 50 条），返回 `source:"computer"` 与 `history`；最多 200000 字符 |
| POST | `/api/clipboard/clear` | 清空剪贴板历史（不影响当前系统剪贴板内容） |
| GET | `/api/adb/status` | 返回 Shizuku 是否运行、是否已授权，以及设备型号、Android 版本、uid、Shizuku 版本和提示信息；字段包含 `available`、`running`、`granted`、`permissionRequested`、`mode` |
| POST | `/api/adb/request` | 申请 Shizuku 权限；首次调用会在手机上弹出系统授权框，授权结果可再次请求 `/api/adb/status` 查询 |
| POST | `/api/adb/exec` | 请求体 `{"command":"getprop ro.product.model"}`；通过 Shizuku 以 ADB Shell 执行并返回 `output`、`stdout`、`stderr`、`exitCode`；命令最长 4096 字符，最多返回 512KB 输出，超时 20 秒 |
| GET | `/api/chat/messages` | 读取本机聊天记录：返回 `messages`、`total`、`max`、`device`；首次读取会自动包含欢迎消息 |
| POST | `/api/chat/messages` | 请求体 `{"text":"...","attachment":{"path":"...","name":"...","size":123}}`；文本最多 4000 字符，附件须位于 `/sdcard/download/Kizuna` 下，消息最多保留 500 条 |
| POST | `/api/chat/clear` | 清空本机聊天记录，返回重置后的消息列表 |

## 重新构建 APK

```bash
node tools/build_apk.mjs
```

- 需要 JDK 17（`java`/`javac` 在 PATH 中）与 Node 18+。
- 首次运行会自动把最小工具链下载到 `.buildtools/`（约 40MB）：`android-30.jar`、`aapt2`、`r8`（d8）、`apksig`，来自 Maven 镜像 / GitHub。
- 构建流程：`aapt2 compile` → `aapt2 link`（含 assets、生成 `R.java`）→ `javac`（加入 `.buildtools/shizuku/*.jar`）→ `d8` 生成 `classes*.dex` → 追加进 APK（不重写已有条目，保持 `resources.arsc` 非压缩且 4 字节对齐）→ `apksig` 签名（V2 + V3）并校验。
- `aapt2` 不支持中文路径，脚本会自动把输入复制到英文临时目录（`%TEMP%/Kizuna-apk-build`）再编译。
- 产物：`dist/Kizuna-1.2.apk`。签名密钥在 `.buildtools/Kizuna.keystore`（别名 `hikari`，口令 `hikari123`，仅用于本项目的自签名）。Shizuku 依赖已放在 `.buildtools/shizuku/`（`api-classes.jar`、`aidl-classes.jar`、`shared-classes.jar`、`provider-classes.jar`、`annotation-1.3.0.jar`），构建前请保留该目录。

也可以把 `app/` 目录作为 Android Studio 工程打开（已附 `settings.gradle.kts`、`build.gradle.kts`、`app/build.gradle.kts`，AGP 7.4.2、compileSdk 30、minSdk 26；Shizuku 依赖从项目内 `.buildtools/shizuku` 引用），首次同步需要联网下载 Gradle 与 AGP。

## 自动化测试

网页端自带一套真实浏览器测试（使用本机 Edge 的无头模式 + DevTools 协议，不需要安装任何 npm 包）：

```bash
# 终端 1：启动预览服务器（preview/photos、videos、audio、files 各放示例文件）
node preview/server.mjs --pair-code 123456

# 终端 2：运行测试
node tools/ui-smoke.mjs http://localhost:8090 123456

# 只回归多选退出逻辑（也可直接传入手机地址）
node tools/selection-regression.mjs http://localhost:8090 123456

# 只回归浏览器后退/前进层级导航
node tools/history-regression.mjs http://localhost:8090 123456

# 只回归媒体每页 60 项与日期筛选（脚本会自行启动临时预览服务器）
node tools/media-regression.mjs
```

覆盖 85 项检查：未配对访问自动跳转配对页、错误配对码被拒绝、正确配对码后进入首页，以及首次进入的新手引导（自动弹出、翻页、关闭、重开）、首页分类卡片与设备信息、图片板块网格渲染、缩略图全部加载、数量统计、大图打开/切换/关闭、右上角单张下载、点左上角小圆点自动进入多选、多选后逐张下载（校验下载的是原图文件而不是 ZIP）、全选/退出选择、全局搜索（文件夹/图片/视频/音频/文件）与分类统计、上传到手机并验证按类型自动归入 `/sdcard/download/Kizuna`、日期筛选浮层、删除确认与列表刷新、按名称排序、视频板块与视频播放/上传/删除、音频板块与音频播放/上传/删除、文件页最近文件/容量侧栏/面包屑/新建与删除文件夹/重命名/批量选择/当前文件夹内搜索、网页投屏页在 PC 预览模式的未开启提示与禁用控制、剪贴板共享页读取/发送及历史记录显示/清空、Shizuku 终端页授权状态与命令输出、本机聊天页发送文本/添加附件/图片缩略预览/清空记录、手机发送消息自动同步到电脑聊天页、手机视口首页/图片板块/投屏页无横向溢出与底部导航，并输出 `.preview-shots/` 下的过程截图。

这些测试脚本都会从 `/api/pair` 获取令牌并写入浏览器 Cookie。`selection-regression.mjs` 另有 6 项检查：点小圆点进入多选并取消最后一项后自动退出、选择模式中取消最后一项后自动退出、全选后再取消全选自动退出。

`history-regression.mjs` 另有 20 项检查：Back 关闭图片/文件灯箱、Forward 重开灯箱、板块与首页之间来回、进入/退出子文件夹、最近文件、文件夹内搜索清除与恢复、全局搜索修改查询词不新增历史、清空搜索回到上一视图，以及从文件根目录 Back 回首页。

`media-regression.mjs` 另有 10 项检查：临时生成 125 个图片/视频/音频测试文件，验证图片第 1/2 页各 60 项、第 3 页 5 项且翻页不重复，验证上一页/下一页禁用状态；单击某一天只显示当天，再点另一天得到日期区间（全月 125 项），清空筛选恢复；并验证视频、音频同样按 60 项分页及日期区间 API。

## 电脑提示「拒绝连接 / 无法访问此页面」怎么排查

1. **看手机 App 的状态**：应显示「服务已开启，等待电脑访问」且通知栏有 Kizuna 通知。如果显示「服务未开启」或红色「启动失败：…」，再点一次「开启共享」重试。
2. **确认两台设备在同一网段**：电脑运行 `ipconfig` 看 IPv4，应与手机显示的地址前三段一致（如都是 `172.19.21.x`）。手机连 Wi-Fi 时电脑也要连同一个 Wi-Fi，不能一个 Wi-Fi 一个有线内网。
3. **电脑上的代理 / VPN 软件**（Clash、FlClash、v2ray 等）：系统代理或 TUN 模式可能把局域网请求也转发出去，导致「未发送任何数据 / 拒绝连接」。把 `172.16.0.0/12`、`192.168.0.0/16`、`10.0.0.0/8` 加入直连/绕过列表，或暂时关闭代理再试。
4. **手机开热点给电脑连**：手机打开热点后，App 会显示热点网卡地址（通常 `192.168.43.x` 或 `192.168.x.1`），用电脑连手机热点后访问该地址即可。
5. **关闭手机上的 VPN / 代理软件**：可能改变路由或拦截入站连接。
6. **路由器开了 AP 隔离或访客网络**：设备之间不能互访，换网络或用手机热点。
7. **地址格式**：浏览器里输入手机显示的 `http://` 地址和端口（例如 `http://172.19.21.123:8088`）。若使用剪贴板 API 受限而需要 HTTPS，请使用 App 显示的 `https://` 地址和 HTTPS 端口，并在首次访问时手动信任自签名证书。
8. **验证网络层**：电脑 `ping 手机IP`，能 ping 通但网页打不开再看 App 状态；直接访问 `http://手机IP:8088/api/health` 正常应返回 `{"ok":true,...}`。
9. 手机有安全/省电类软件时，把 Kizuna 加入白名单；App 运行在前台服务中，锁屏后仍可访问。

## 许可证与第三方组件

- 本项目源代码采用 **GNU Affero General Public License v3.0（AGPL-3.0）**，完整条款见根目录 [LICENSE](LICENSE)。
- 功能与界面参考 [PlainApp](https://github.com/plainhub/plain-app)（AGPL-3.0）；若复用其源码，请遵守 AGPL-3.0 的相应义务。
- 底部导航图标来自 **Lucide**（ISC），Shizuku 与 ZXing 依赖使用 **Apache-2.0**，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- `README` 中记录的 `.buildtools/Kizuna.keystore` 仅为本地自签名测试密钥，已被 `.gitignore` 排除、不会提交到 GitHub；公开分发 APK 时请保留自己的签名密钥并使用你自己的正式签名密钥。

## 更新记录

- **Kizuna 1.2**：**设备管理、服务页与设置、剪贴板历史、HTTPS**。手机端底部原「设置」升级为「服务」页，页面可下滑查看「已配对设备」：每台设备显示自定义名称、在线/离线、最后访问时间与 IP，支持权限胶囊（媒体/文件/聊天/投屏/工具）逐项开关和远程注销（撤销该设备令牌）；`PairingManager` 增加设备记录、权限、在线状态、自定义名称与令牌删除，`PhotoServer` 对媒体/文件/聊天/投屏/工具接口逐项做 403 权限拦截。服务页右上角齿轮进入整页设置：深色主题即时切换、简体中文/繁體中文/English/日本語四种语言切换（底部卡片面板、不显示语言代码、切换后不重播进入动画）、系统版本、应用版本（1.2 (3)）、运行日志（分享/清空）、本地缓存大小与清除、关于项目链接。剪贴板增加最近 50 条历史（来源与时间），网页侧栏展示并支持清空。新增自签名 HTTPS 服务（默认 HTTP 端口 +1，`/api/info` 返回 `https_url`/`https_port`），HTTP 下浏览器剪贴板 API 不可用时可用 HTTPS 地址打开。网页 UI 冒烟 85 项、媒体分页/日期 10 项、选择回归 6 项、历史回归 20 项全部通过；真机（Redmi K20 Pro / Android 11）验证安装启动、服务页、设备权限 403/恢复 200、远程注销、深色主题、二维码端口、剪贴板 API/历史、HTTPS 访问；APK `dist/Kizuna-1.2.apk`（versionCode 3 / versionName 1.2，V2+V3 签名）。Shizuku 实际命令仍需手机运行 Shizuku 才能验证。
- **Kizuna 1.1**：**网页字母 K 标识、简约导航图标与缩略图修复**。网页端 favicon 和内嵌侧栏标识重新设计为蓝紫渐变圆角方块上的白色字母 **K**，移除旧的 H 图标；手机端底部导航调整为「聊天（左）/ 主页（中）/ 设置（右）」，使用来自 Lucide 的简约线性图标（ISC 许可，`message-circle`、`house`、`settings`，矢量路径内嵌为 Android VectorDrawable）。修复手机端聊天图片/视频缩略图加载：附件路径缺失或文件丢失时，先按消息文件名在默认下载目录回退查找，再显示「预览不可用」占位；非媒体附件继续显示类型图标。端口设置改用同步 `commit()` 持久化，避免切页或进程重启后回到 8088。构建版本为 versionCode 2 / versionName 1.1，APK `dist/Kizuna-1.1.apk` 约 510KB；网页 UI 冒烟 84 项、媒体分页/日期 10 项、选择回归 6 项、历史回归 20 项全部通过；真机（Redmi K20 Pro / Android 11）验证安装、网页/原生聊天缩略图、底部导航顺序与图标、端口自定义 8126 在重启后保留并正常生成二维码。Shizuku 授权/命令执行仍需手机已安装并运行 Shizuku 才能完成端到端验证。
- **Kizuna 1.0**：**更名与全新图标**。应用名由 Hikari 改为 Kizuna，包名改为 `com.yume.kizuna`，使用新的电脑/手机互联图标；`MainActivity` 仍保留主页、聊天并新增「设置」底部导航，设置页可修改服务端口（1024–65535，保存后自动重启共享服务），显示当前访问地址与自动更新的访问二维码，并提供项目地址 `https://github.com/YukiSKR/kizuna` 和作者 GitHub 链接。聊天附件在网页端和手机原生端支持图片/视频预览缩略图，其他文件按扩展名显示压缩包、安装包、文档等类型图标。构建版本为 versionCode 1 / versionName 1.0，APK `dist/Kizuna-1.0.apk` 约 509KB；网页 UI 冒烟 84 项、媒体分页/日期 10 项、选择回归 6 项、历史回归 20 项全部通过；真机（Redmi K20 Pro / Android 11）验证安装、更名/图标、设置页端口从 8088 改为 8123 并自动重启、二维码/当前地址更新、聊天页和 Web 服务；Shizuku 授权/命令执行仍需手机已安装并运行 Shizuku 才能完成端到端验证。
- **v1.9**：**手机端新增主页 / 聊天底部导航与双向聊天**。`MainActivity` 改为主页/聊天双页切换，手机聊天页基于同一份 `ChatStore` 原生展示消息并支持发送文字和任意文件附件；手机附件经 `FileLibrary.saveUploadAuto` 自动归档到 `/sdcard/download/Kizuna` 分类目录。网页端与手机原生聊天页各自每 1.5 秒轮询 `/api/chat/messages`，手机发出的消息电脑自动显示，电脑发出的消息手机自动刷新；网页 `loadChat` 通过消息签名比较避免无变化重绘，轮询失败不弹错误 Toast。预览服务器聊天接口支持 `sender:"phone"` 模拟手机消息，`ui-smoke.mjs` 新增手机→电脑同步检查。版本升至 versionCode 11 / versionName 1.9，APK `dist/Hikari-1.9.apk` 约 329KB；真机（Redmi K20 Pro / Android 11）验证安装、启动、底部主页/聊天切换、网页→手机同步和手机原生→网页（API）同步；网页 UI 冒烟 83 项、媒体分页/日期 10 项、选择回归 6 项、历史回归 20 项全部通过。
- **v1.8**：**Shizuku 终端替换自研无线 ADB**：移除 LibADB/SPAKE2/BouncyCastle 和无线调试配对、连接、RSA 密钥逻辑；`AdbBridge` 改用 Shizuku API，通过 `IShizukuService.newProcess` 执行 Shell 命令，网页端改为 Shizuku 授权/状态/快捷命令/终端输出界面。**新增本机聊天**：参考 PlainApp「本地聊天」的单会话形态，`ChatStore.java` 持久化消息和附件，支持发送文本、添加任意文件附件、下载附件、刷新和清空，默认最多保留 500 条。**任意文件自动归类上传**：网页上传按钮/拖拽接收任意类型文件，默认写入 `/sdcard/download/Kizuna/{图片,视频,音频,压缩包,安装包,文档,其他}`，文件页内上传仍可指定当前目录。**日期筛选改为悬浮覆盖层**，覆盖内容区域并自动避让窗口边缘，不再单独占据块状区域。真机（Redmi K20 Pro / Android 11）验证：APK 安装启动、服务开启、v1.8 网页资源加载、Shizuku 状态接口、上传自动归类到 `/sdcard/download/Kizuna/文档` 与删除均正常；网页回归 UI 冒烟 82 项、媒体分页/日期 10 项、选择回归 6 项、历史回归 20 项全部通过。APK v1.8（versionCode 10 / versionName 1.8，V2+V3 签名校验通过，约 321KB）。
- **v1.7**：新增**剪贴板共享**与**局域网 ADB**：网页端可通过 `/api/clipboard` 读取手机剪贴板、把文字发送到手机或读取/写入浏览器剪贴板；`AdbBridge` 基于 LibADB / SPAKE2，让手机 App 连接本机无线调试 adbd，支持配对、连接、断开和 Shell 命令执行，网页端提供独立操作页与快捷命令。媒体板块改为每页 60 项并增加月历日期筛选（单击单日、两次点击形成区间、跨月切换、回到今天、清除），后端在 MediaStore 查询阶段用 `from`/`to` 毫秒边界过滤。APK v1.7 构建成功（versionCode 9 / versionName 1.7，V2+V3 签名校验通过，包含四种 ABI 的 `libspake2.so`）；网页 UI 冒烟 78 项、媒体分页/日期回归 10 项、选择回归 6 项、历史回归 20 项全部通过。真机安装需待手机重新连接 ADB 后完成。
- **v1.6**：新增**网页投屏与远程控制**。手机端用系统 `MediaProjection` 抓屏，`ScreenCaptureManager` 输出 JPEG，`PhotoServer` 新增 `/api/screen/status`、`/api/screen/stream`（MJPEG）与 `/api/screen/control`、`/api/screen/stop`；网页端新增侧栏/首页入口和独立投屏页面，支持观看画面、单击、拖动滑动、输入文字、返回/主页/最近/通知栏/锁屏。控制能力由 `RemoteControlService` 无障碍服务实现，未开启时自动降级为只读；PC 预览服务器提供同构的模拟状态，不提供真实画面。APK v1.6 构建成功（versionCode 8 / versionName 1.6，V2+V3 签名校验通过），网页 UI 冒烟 71 项、选择回归 6 项、浏览器历史回归 20 项全部通过。真机投屏功能需要在手机上安装 v1.6、手动允许录屏并开启无障碍服务后验证。
- **v1.5**：网页端新增浏览器历史导航。鼠标侧键（后退/前进）和浏览器后退按钮不再直接离开页面，而是按层级返回：关闭图片/视频/音频/文件预览 → 退出文件夹内搜索或最近文件 → 返回上一级文件夹 → 返回首页；前进时自动恢复列表、搜索词和灯箱状态。全局搜索修改查询词会合并到同一条历史记录中，清空搜索回到之前的板块或文件夹。新增 `tools/history-regression.mjs`，20 项浏览器历史回归检查全部通过；原有 67 项 UI 冒烟与 6 项多选回归继续通过。
- **v1.4**：文件管理页按 PlainApp 样式重构为双栏：左侧是「最近」、资源回收站入口和内部存储容量条，右侧是文件行列表，支持文件夹优先排序、面包屑导航、当前文件夹内递归搜索、最近文件、新建文件夹、重命名、删除、上传到当前文件夹、下载与批量选择/批量删除。全局搜索会覆盖整个手机存储中的文件夹、图片、视频、音频和其他文件；手机端改用 MediaStore 文件索引构建全盘搜索数据（不可用时自动回退到目录扫描），搜索不再卡顿。文件操作直接作用于手机共享存储。配对交互继续使用持久化 Cookie，并修复了同一客户端关闭配对弹窗后再次刷新的重复弹出问题；自动化测试扩展到 67 项 UI 冒烟 + 6 项选择回归。
- **v1.3**：新增「手机文件夹」与全局搜索：`FileLibrary.java` 提供根目录、文件列表、最近文件、搜索、上传、新建、重命名、删除、缩略图与 Range 读取；网页端新增文件板块与文件管理面板，顶部搜索从“过滤当前图片”改为全局搜索全部内容；左侧新增文件入口。
- **v1.2**：新增**配对码访问保护**。电脑首次打开网页会跳到 `/pair`，手机弹出 6 位配对码并发送高优先级通知；配对码 5 分钟有效，同一客户端连续输错 5 次后失效并需刷新重取。配对成功后下发长期 HttpOnly Cookie，手机端只保存令牌的 SHA-256 哈希到 SharedPreferences；停止共享、重启 App 或重启服务后同一浏览器仍可访问。预览服务器实现同款配对流程（支持 `--pair-code 123456` 固定码），网页端 54 项 UI 冒烟与 6 项选择回归全部通过；真机（Redmi K20 Pro / Android 11）已验证首次配对弹窗与通知、错误码拒绝、5 次尝试限制、正确配对后访问、App 强制停止并重启后 Cookie 仍有效。
- **v1.1**：新增**图片 / 视频 / 音频**三个媒体板块，网页端首页改为类似 PlainApp 的分类卡片布局；新增 `MediaLibrary.java` 负责视频/音频的媒体库读取、缩略图、Range 原文件、上传、删除与 ZIP；Android 13+ 同步申请 `READ_MEDIA_VIDEO`、`READ_MEDIA_AUDIO`；网页端支持视频播放器、音频播放卡片、按类型上传（图片→`Pictures/Kizuna`、视频→`Movies/Kizuna`、音频→`Music/Kizuna`）。真机（Redmi K20 Pro / Android 11，3049 张图片 / 257 个视频 / 676 个音频）验证：三媒体列表与数量、图片/视频/音频 Range 读取、视频缩略图、视频与音频上传后删除；网页端 51 项自动化检查全部通过。
- **v1.0**：首个功能「照片互通」。在真机（Redmi K20 Pro / Android 11，3045 张照片）上验证通过：首页、相册分页列表、缩略图、原图 Range、下载、ZIP 打包、上传到手机相册、删除、健康检查。期间修复了三个真机问题：
  1. 服务启动时在主线程绑定端口导致 `NetworkOnMainThreadException`（改为后台线程绑定，并显示启动失败原因）；
  2. Windows 版 aapt2 打包 assets 时路径写成反斜杠，Android `AssetManager` 找不到 `web/index.html` 导致首页空响应（构建脚本修正为 `/` 并校验）；
  3. Android 11 媒体库不允许 `sortOrder` 里带 `LIMIT/OFFSET`（`Invalid token LIMIT`），改为游标内分页。
  另外补上了请求异常日志与 500 错误响应、多网卡备用地址提示（过滤移动数据/VPN 网卡）。针对 Android 11+ 无法删除其他应用照片的问题，App 内增加「所有文件访问权限」引导卡片，真机验证：未授权时返回明确提示，授权后网页端可直接删除其他应用创建的照片（文件从磁盘与媒体库同时移除）。网页端新增首次进入的 4 步新手引导、点照片左上角小圆点自动进入多选、照片右上角 ↓ 单张下载，多选后的「下载所选」改为逐张下载原图（不再打包成 ZIP）。

## 兼容性

- Android 8.0（API 26）至 Android 15
- 权限：网络、前台服务、通知；Android 13+ 为 `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO`，Android 12 及以下为 `READ_EXTERNAL_STORAGE`；Android 9 及以下上传额外需要 `WRITE_EXTERNAL_STORAGE`；浏览/管理全部手机文件夹以及 Android 11+ 删除其他应用的文件，需要在 App 内引导开启「所有文件访问权限」（`MANAGE_EXTERNAL_STORAGE`）；网页投屏需要每次在系统弹窗中允许录屏，远程点击/滑动/输入文字还需要在系统无障碍设置中手动开启「Kizuna 远程控制」
- 配对凭据保存在浏览器 Cookie（`HttpOnly`、`SameSite=Lax`，服务端按 10 年下发，浏览器可能按自身策略限制有效期）与手机 App 的 SharedPreferences 中；清除浏览器站点数据、换浏览器/电脑或卸载 App 后需要重新配对
- 仅在同一局域网内使用；主要服务为明文 HTTP，HTTPS 使用内置自签名证书（首次访问需手动信任），不要在公共 Wi-Fi 下长期开启
- 剪贴板共享受 Android 10+ 后台剪贴板限制影响：Kizuna 不在前台时只能读取上次缓存的文本；浏览器剪贴板 API 可能要求安全上下文或用户手动粘贴
- Shizuku 终端需要在手机上安装并启动 Shizuku 并授予 Kizuna Shizuku 权限；Shizuku 服务停止或手机重启后需重新启动 Shizuku；命令以 uid 2000 的 ADB Shell 权限执行，部分需要 root 或设备所有者权限的命令仍会失败

## 后续可扩展的方向

当前版本已完成「手机端主页/聊天与双向互通」「图片 / 视频 / 音频媒体互通与分页/日期筛选」「手机文件夹管理」「全局搜索」「配对码访问保护」「网页投屏与远程控制」「剪贴板共享」「本机聊天」「Shizuku 终端」与「任意文件自动归类上传」，服务端路由（`PhotoServer.dispatch`）和网页端结构都是按模块划分的，后续可以按同样方式继续加：资源回收站、通知同步、笔记、音乐播放列表等。

## 致谢

功能形态参考开源项目 PlainApp（AGPL-3.0）；本项目为独立实现，未复用其代码与资源。
