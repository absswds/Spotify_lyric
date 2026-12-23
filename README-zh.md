<div align="center">

# Lyrics Card

专为 Android 上的 Spotify 打造的实时歌词应用：将同步歌词放进系统原生 **MediaStyle 通知**、**控制中心媒体卡片**、**锁屏**及厂商**“灵动岛”胶囊**，并附带支持逐字扫光与对唱、和声、合唱同步排版的 Apple Music / Lyricify 风格播放器。**无需 Root，不修改 Spotify。**

[![Release](https://img.shields.io/github/v/release/absswds/Spotify_lyric?style=flat-square&logo=github)](https://github.com/absswds/Spotify_lyric/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/absswds/Spotify_lyric/android.yml?style=flat-square&logo=githubactions&label=build)](https://github.com/absswds/Spotify_lyric/actions/workflows/android.yml)
[![API](https://img.shields.io/badge/Android-API%2026%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/about/versions/oreo)
[![Spotify](https://img.shields.io/badge/Spotify-Android%20Remote-1DB954?style=flat-square&logo=spotify&logoColor=white)](https://developer.spotify.com/documentation/android)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue?style=flat-square)](LICENSE)

[English](README.md) · **简体中文** · [繁體中文](README-zh-TW.md) · [日本語](README-ja.md)

[效果预览](#效果预览) · [功能特性](#功能特性) · [快速开始](#快速开始) · [权限说明](#权限说明) · [常见问题](#常见问题) · [架构](#架构) · [内容来源与合规](#内容来源与合规)

</div>

---

> [!WARNING]
> **版权提醒**：网易云、QQ 音乐、酷狗为非公开接口（默认开启，可在引导页或设置中关闭，仅保留 LRCLIB 和 AMLL），仅供个人听歌欣赏；**禁止分享、导出、公开发布或商用缓存的歌词**。详见[内容来源与合规](#内容来源与合规)（非法律意见）。

> [!IMPORTANT]
> **播放控制需要 Spotify Premium**：[播放 / 切歌 / 进度控制](https://developer.spotify.com/documentation/web-api/reference/skip-users-playback-to-next-track)仅对 Premium 有效（免费账号在手机上始终为[智能随机播放](https://support.spotify.com/us/article/shuffle-play/)且[跳歌受限](https://support.spotify.com/us/article/your-premium-benefits/)），但歌词显示不受影响。

---

## 效果预览

<p align="center">
  <img src="docs/images/player.gif" alt="Player" width="520">
</p>
<p align="center">
  <img src="docs/images/coloros-fluid-cloud.jpg" alt="ColorOS Fluid Cloud" width="420">
  <img src="docs/images/lockscreen-media-card.jpg" alt="Lock screen media card" width="260">
</p>

<p align="center">
  <sub>截图中的歌曲：Jonathan Coulton 的 <a href="https://www.jonathancoulton.com/2006/04/14/thing-a-week-29-code-monkey">Code Monkey</a>，以 <a href="https://creativecommons.org/licenses/by-nc/3.0/">CC BY-NC 3.0</a> 授权；专辑封面和歌词归其权利人所有。</sub>
</p>

> [!NOTE]
> 主要在 OPPO ColorOS 上测试，锁屏岛和流体云效果最好。作者手上只有一台 ColorOS 手机，没法测试更多系统——如果你在其他厂商系统（MIUI/HyperOS、OriginOS、MagicOS、One UI 等）上遇到异常，欢迎[提 Issue](https://github.com/absswds/Spotify_lyric/issues) 或发 PR。

---

## 功能特性

### 系统实时媒体区域

- **全局实时歌词卡片**：将当前歌词行显示在原生 MediaStyle 通知、控制中心媒体卡片、锁屏，以及厂商系统中读取媒体会话的“岛” / 胶囊式实时活动里。
- **自动夺回卡片首位**：当 Spotify 重新抢占媒体卡片首位时（切歌、恢复播放、从其他设备切回、其他应用播放音频之后或 Spotify 重启之后），自动把首位夺回给歌词会话。

### 沉浸式播放器与逐字多声部同步

- **逐字扫光与上浮**：有真实逐字时间轴（TTML / YRC / QRC / KRC）时逐字扫光并上浮；否则整行高亮。
- **多声部同步排版**：
  - **双人对唱分列**：两位歌手各自稳定分列左右两侧，不会挤在同一边显示。
  - **和声 / 伴奏分侧同步**：标注为伴奏或和声的歌词（如 TTML `x-bg`）以小号字显示在对应主唱的对侧，并与主唱行同步高亮。
  - **合唱居中**：合唱 / 齐唱段落（如 `v1000` 或合唱标签）自动居中显示；时间重叠的歌词行同时高亮。
- **Apple Music / Lyricify 风格动效**：封面取色网格渐变背景、距离模糊与变暗、弹簧滚动、前奏倒计时圆点、曲中间奏圆点（间隔 ≥ 6 秒）、滚动模糊的时间数字、长标题/专辑名走马灯。
- **多布局与自定义**：支持手机竖屏、横屏（类 Lyricify 左侧区块：封面、标题、翻译与菜单按钮、进度条、播放控制）、平板竖屏与分屏；支持无级滑块调节封面大小（全布局生效）、调整歌词行距，并可在歌词显示设置中关闭“下一首”提示。

### 多源歌词引擎与时间偏移

| 来源 | 说明 |
|------|------|
| AMLL TTML DB | 按 Spotify 曲目 ID 精确匹配；逐字时间轴、对唱、和声 |
| 网易云音乐 | YRC 逐字时间轴 + 翻译 |
| QQ 音乐 | QRC 逐字时间轴，退回 LRC + 翻译 |
| 酷狗音乐 | KRC 逐字时间轴 |
| LRCLIB | 默认来源 |

- **并行共识搜索**：所有来源并行搜索，结果足够好时提前结束；按标题 / 歌手 / 时长打分并在来源间交叉比对时间轴，可在引导页和设置中优先逐字或逐行歌词。
- **低置信度过滤与手动工具**：低置信度匹配不显示（同名不同歌手的歌词比没有歌词更糟）；支持手动搜索 / 纠错及手动导入 `.lrc` 文件。
- **精细时间偏移**：按歌曲、按歌词来源分别保存偏移，设置中另有全局偏移。

### 离线缓存与 Spotify Connect

- **分级缓存与离线模式**：LRCLIB、AMLL 和手动歌词会缓存供离线使用；非官方来源默认仅在内存中显示，经你在引导页或设置中同意后才缓存到本机（禁止分享或导出）。App Remote 连不上时，通过[通知使用权](#权限说明)读取 Spotify 的 MediaSession 进入离线模式。
- **分段式歌单预缓存**：按逐字 / 逐行偏好同时处理 3 首（仅在同意缓存非官方来源时才包含网易云、QQ 音乐、酷狗），已缓存的曲目直接跳过。在后台运行并显示进度通知，可以离开页面。
- **其他设备播放（Spotify Connect）**：通过 Spotify Web API（`user-read-playback-state`，需[额外授权](#权限说明)一次）同步其他设备的播放进度；支持在设置中关闭**跟随并控制其他设备**（自动让出并在切回手机时夺回媒体卡片），登录会自动续期。
- **省电机制**：暂停时释放唤醒锁，暂停 10 分钟后停止前台服务并请求 Android 停止 Spotify。

### 翻译、繁简转换与 Material 3

- **逐行翻译**：优先使用歌词自带或另一个高匹配来源时间轴对齐的翻译；其余歌词在联网且开启翻译时由手机直连 Google 翻译网页接口，失败或离线时使用 ML Kit 设备端翻译（首次使用会下载语言包，移动数据下也可能下载）。
- **中文繁简转换**：中文界面下可在引导页和设置中选择原地转换歌词，或在下方显示转换后的文字。
- **Material 3 与多语言**：支持浅色、深色、跟随系统三种主题及 Android 12+ 动态取色，提供首次使用引导与 4 种界面语言（简体中文、繁体中文、英语、日语）。

> [!NOTE]
> **已知限制**：
> - **ColorOS 专有**：其 “Hans” 可能在 Spotify 暂停几秒后冻结本应用（跟随其他设备时不会），冻结期间无法响应媒体卡片按钮，打开应用即可恢复。
> - **Spotify Premium**：通过 App Remote 控制播放（切歌等）需要 Spotify Premium。
> - **Web API 登录**：Spotify 会在 6 个月后让登录失效，打开应用重新登录即可。如果手机上的 Spotify 版本太旧、不支持 PKCE，仍需每小时续期一次。

---

## 快速开始

### 下载预构建 APK

前往 [Releases](https://github.com/absswds/Spotify_lyric/releases) 页面下载最新 APK。

Releases 中的 APK 使用作者的 Spotify 应用，处于 Spotify 开发模式（**最多只有 5 个白名单账号**能用 Web API）。因此对绝大多数人来说，直接下载的 APK **无法使用** Web API：

| 下载的 APK 可用 | 需要 Web API（白名单账号，或自己构建） |
|---|---|
| 播放器、通知、媒体卡片、锁屏和胶囊里的同步歌词 | 跟随并控制其他设备上的播放（Spotify Connect） |
| 通过手机上的 Spotify 控制播放（需 Premium） | 歌单歌词预缓存 |
| 歌词搜索、校正、偏移、翻译、缓存、离线模式 | 提前获取下一首的歌词 |

想要全部功能，请使用自己的 Client ID 从源码构建（见下方折叠区）；自己的 Spotify 应用给自己账号使用没有此限制。

### 首次使用

1. 打开应用，跟随引导页完成设置（[通知权限](#权限说明)、[通知使用权](#权限说明)、繁简选项等）。
2. 点击**连接 Spotify**，在 Spotify 中[授权](#权限说明)。
3. 播放任意歌曲，歌词会出现在播放器、通知和媒体卡片中。

<details>
<summary><b>从源码构建（解锁全部功能 / 使用自己的 Client ID）</b></summary>

#### 前置要求

- **JDK 17**
- **Android SDK**（compileSdk 35，minSdk 26）
- 已安装并登录 **Spotify App**
- 在 [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) 注册的应用 Client ID

#### 获取 Client ID

1. 打开 [Spotify Developer Dashboard](https://developer.spotify.com/dashboard)，用 Spotify 账号登录。
2. 点击 **Create App**，按下表填写：

   | 字段 | 填写内容 |
   |------|----------|
   | **App name** | 任意，例如 "Lyrics Card" |
   | **App description** | 例如 "Personal lyrics display app" |
   | **Website** | 留空 |
   | **Redirect URIs** | `spotifylyricsproxy://callback`（必须完全一致，末尾不能有斜杠或空格） |
   | **Android packages** | `com.example.spotifylyricsproxy` |
   | **Android SHA-1 fingerprint** | 用于签名 APK 的证书 SHA-1（`./gradlew :app:signingReport`） |
   | **Which API/SDKs** | 勾选 **Android** 和 **Web API**（其他设备同步和歌单读取用到 Web API） |

3. 点击 **Save**，复制页面顶部的 **Client ID**。

> Spotify 会校验包名和签名 SHA-1。在另一台机器上构建的 debug APK 签名不同：覆盖安装会报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，Spotify 也会拒绝连接。准备发布时还需登记 release 证书的 SHA-1。Client ID 会嵌入 APK，不算密钥，但不要提交到公开仓库。

#### 构建与安装

```bash
git clone https://github.com/absswds/Spotify_lyric.git
cd Spotify_lyric
cp local.properties.example local.properties
```

编辑 `local.properties`（Windows 上 `sdk.dir` 用正斜杠）：

```properties
sdk.dir=C:/Users/YourUser/AppData/Local/Android/Sdk
spotify.client.id=你的_SPOTIFY_CLIENT_ID
```

构建并安装：

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> 未填 `spotify.client.id` 时构建仍会成功，但会写入 `MISSING_CLIENT_ID`，App Remote 和授权会静默失败。命令行构建前请关闭 Android Studio。

</details>

### 权限说明

| 权限 / 授权 | 用途 | 是否必需 |
|-------------|------|----------|
| 通知权限（Android 13+） | 在通知、媒体卡片、锁屏和胶囊中显示歌词 | 必需（Android 13+），否则通知栏不显示歌词 |
| Spotify 授权（App Remote） | 连接 Spotify，读取当前曲目和播放进度、控制播放 | 必需 |
| 通知使用权 | 离线模式：App Remote 连不上时读取 Spotify 自身的媒体会话（曲目、封面、播放控制），不读取通知内容 | 可选 |
| Spotify Web API 授权（`user-read-playback-state`） | 在其他设备上播放（Spotify Connect）时同步进度；第一次在其他设备播放时请求一次，每小时的令牌自动续期，Spotify 每 6 个月要求重新登录一次 | 可选 |
| 忽略电池优化 | 减少系统在后台清理本应用，见[保持后台运行](#保持后台运行厂商系统) | 可选（推荐） |
| Spotify 自启动 / 关联启动（系统设置） | 让被强行停止的 Spotify 能被唤醒，见[保持后台运行](#保持后台运行厂商系统) | 可选，仅部分厂商系统 |

### 保持后台运行（厂商系统）

<details>
<summary><b>点击展开厂商系统后台保活设置（ColorOS、MIUI/HyperOS、OriginOS、MagicOS 等）</b></summary>

不少厂商系统会积极清理后台。若歌词过一会儿停止更新：

1. **[关闭电池优化](#权限说明)**：设置 → 电池 → 找到本应用 → 不优化 / 完全允许后台行为（各系统叫法不同）。
2. **[允许 Spotify 自启动 / 关联启动](#权限说明)**：否则被强行停止的 Spotify 无法被唤醒。厂商设置页受签名保护，应用只能跳转到应用详情页，需要你手动开启。
3. **锁定后台**：在最近任务中锁定本应用卡片。

> [!NOTE]
> **ColorOS 专有**：即使做了以上设置，ColorOS 的 "Hans" 仍可能在 Spotify 暂停后 5 到 20 秒冻结本应用。可用 `adb logcat | grep OplusHans` 确认；打开应用即可解冻。

</details>

### 常见问题

<details>
<summary><b>点击展开常见问题与排查方法</b></summary>

| 现象 | 原因 | 解决 |
|------|------|------|
| 日志出现 `MISSING_CLIENT_ID` | 未配置 `local.properties` | 填写 `spotify.client.id` |
| 授权后立刻关闭 | Redirect URI 不一致 | 确认 Dashboard 中为 `spotifylyricsproxy://callback` |
| Spotify 拒绝连接 / `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 签名 SHA-1 与 Dashboard 不符 | 登记当前签名的 SHA-1，或卸载旧版后安装 |
| 通知栏无歌词 | 未授予[通知权限](#权限说明) | 在系统设置中开启 |
| 歌词过一会儿停止更新 | 系统杀后台（ColorOS 上也可能是 Hans 冻结） | 见[保持后台运行](#保持后台运行厂商系统)；打开应用恢复 |
| 在其他设备播放时歌词不动 | 未授予 [Web API 授权](#权限说明)，或登录过期 | 打开应用重新授权 |
| 切歌等控制无效 | 非 Premium 账号 | App Remote 播放控制需要 Premium |
| 离线时没有歌词 | 未授予[通知使用权](#权限说明)，或该歌曲未被缓存 | 开启通知使用权；离线只能显示已缓存的歌词 |
| 显示"低置信度"，没有歌词 | 所有候选都不够匹配 | 在菜单中手动搜索或导入 `.lrc` |

</details>

---

## 更新日志

- **2026-12**（**v2.0.1**）：优化多声部歌词排版（双人对唱分列左右、伴唱/和声 `x-bg` 以小号字显示在对应主唱对侧、合唱/齐唱 `v1000` 及 LRC 合唱标签居中，并修复 TTML 以 `v1000` 开头时导致 `v1`/`v2` 挤在同一侧的问题）；歌词显示设置新增“下一首”提示开关。
- **2026-12**（**v2.0.0**）：界面改为 Material 3，支持浅色/深色和动态取色；翻译改进，支持重叠对唱和和声；QQ 音乐、酷狗搜索更稳，歌单预缓存更快；封面大小改为滑块；修复后台歌词停住和封面闪烁。

<details>
<summary><b>更早版本记录（2026-07 – 2026-10）</b></summary>

- **2026-10**：引导页拆成多页，加入非官方来源说明、逐字 / 逐行偏好与演示动画、缓存选择；默认开启非官方来源（可关闭），缓存相关页面打开前再次提示版权。
  - 设置中可选择优先逐字或逐行歌词，并加入演示动画。
  - 修复：未授权移动数据时卡在上一首；歌词修正页只显示一个来源；偏移在换来源后残留；Spotify 授权错误提示；酷狗结果被过早取消；复合署名行；逐字折行重影。
- **2026-10**：其他设备播放时媒体卡片歌词持续走动；关闭跟随时让出媒体卡片，切回手机时夺回；修复折行时撇号被切开。
- **2026-09**：歌词来源共识打分与并行早停、新增 QQ 音乐 QRC 与酷狗 KRC 逐字来源、Lyricify 风格播放器打磨、繁简转换方式可选、按来源保存偏移、Web API 同步其他设备、媒体卡片夺回首位与省电修复、非官方来源经同意后才缓存。
- **2026-08**：离线模式（通过通知使用权读取 Spotify 的 MediaSession）；默认来源改为 LRCLIB；Apple Music 风格播放器、逐字歌词、引导页、媒体卡片优先级。
- **2026-07**：项目初始化。App Remote 连接、LRCLIB 歌词、Room 缓存、MediaSession、前台通知、歌单预缓存、歌词纠错；手动 `.lrc` 导入、翻译目标语言、日语界面。

</details>

---

## 架构

### 技术栈

| 组件 | 选型 |
|------|------|
| UI | Jetpack Compose + Material 3 |
| 架构 | MVVM + Repository |
| 数据库 | Room |
| 网络 | Retrofit + OkHttp + Gson |
| 异步 | Kotlin Coroutines + Flow |
| 后台 | 前台服务 + WorkManager |
| 图片 | Coil |
| 翻译 | 联网时用 Google 翻译网页接口；ML Kit（设备端翻译与语言识别） |
| Spotify | Spotify Android SDK（App Remote + Auth）+ Web API |

<details>
<summary><b>目录结构与核心同步管线</b></summary>

```text
app/src/main/java/com/example/spotifylyricsproxy/
├── core/                设置与数据模型
├── database/            Room 数据库、DAO、实体
├── lyrics/              搜索、解析、匹配、共识、翻译
│   ├── amll/  kugou/  lrclib/  netease/  qqmusic/   各歌词来源
├── mediasession/        MediaSession 与媒体按钮
├── notification/        前台服务与通知
├── playback/clock/      播放进度估算
├── spotify/
│   ├── remote/          App Remote、系统 MediaSession 兜底、其他设备同步
│   ├── auth/            登录、令牌保存与续期
│   └── webapi/          Web API
├── ui/                  Compose 界面（播放器、导航、引导、设置、歌单、缓存、主题）
├── util/                网络状态
└── worker/              歌单歌词预缓存
```

- **一条管线，两个使用方**：`LyricsForegroundService` 负责歌词同步（时钟、`updatePosition()`、切歌时搜索）并发布通知和媒体会话；`PlaybackViewModel` 读取同一个 `LyricsRepository`（歌词源在 `LyricsSearcher`，数据库在 `LyricsCacheStore`）用于界面显示，不驱动同步。
- **播放状态**：`SpotifyRemoteRepository` 组合三个 `PlaybackSource`：App Remote、连不上时兜底的 Spotify 系统 MediaSession、其他设备播放时的 Web API（`ConnectDeviceFollower`）。
- **歌词格式**：TTML、YRC、LRC 等都存放在同一个文本字段中，由 `LrcParser` 按内容识别，因此新增格式不需要改数据库。
- **媒体卡片优先级**：系统会把最近“转入播放”的会话排到最前。Spotify 切歌或恢复时，`MediaSessionController` 在约 1.2 秒后把歌词会话短暂切为暂停再切回播放，从而重新排到最前。
- **其他设备保活与轮询**：跟随 Spotify Connect（`GET /v1/me/player`）时每 5 秒轮询，空闲时最长退避至 2 分钟（界面在后台时停止轮询），并保持一路无音频焦点的听不见的音频流，避免 ColorOS 在手机无声时冻结应用。

</details>

---

## 致谢与引用的项目

本项目用到或参考了以下项目，感谢它们的作者：

| 项目 | 用在哪里 | 许可证 |
|------|----------|--------|
| [Lyricify-Lyrics-Helper](https://github.com/WXRIW/Lyricify-Lyrics-Helper) | 网易云、QQ 音乐、酷狗的接口参数，以及 QRC/KRC 的解密和解析：`QrcDecrypter.kt`、`QrcConverter.kt`、`KrcDecoder.kt` 由它移植而来，文件头注明了出处 | Apache-2.0 |
| [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) | 按 Spotify 曲目 ID 查询逐字 TTML 歌词 | 贡献者自己的部分为 CC0-1.0；歌词文本归原权利人 |
| [LRCLIB](https://lrclib.net) | 默认的逐行同步歌词来源 | 公开免费 API |
| Apple Music、Lyricify | 播放器的视觉和动效设计参考（倒计时圆点、模糊、滚动时间等），未使用其代码 | — |
| [Spotify Android SDK](https://developer.spotify.com/documentation/android) / [Web API](https://developer.spotify.com/documentation/web-api) | 读取播放状态、控制播放、读取歌单 | Spotify 开发者条款 |
| [Google Translate](https://translate.google.com) 网页接口 | 联网时翻译歌词，由手机直接请求（非公开接口） | Google 服务条款 |
| [Google ML Kit](https://developers.google.com/ml-kit) | 本地语言识别与翻译 | ML Kit 条款 |
| AndroidX / Jetpack Compose、Room、WorkManager、OkHttp、Retrofit、Gson、Coil | 界面、数据库、网络等 | 各自的开源许可证（多为 Apache-2.0） |

更完整的说明见 [`docs/ATTRIBUTION_AND_COMPLIANCE.md`](docs/ATTRIBUTION_AND_COMPLIANCE.md).

## 内容来源与合规

> [!NOTE]
> 以下为项目说明，**不构成法律意见**。

本仓库的 [Apache-2.0](LICENSE) 许可证只覆盖代码、配置和文档。歌词（包括翻译）、封面和元数据仍归各自的权利人所有。

| 来源 | 性质 | 缓存策略 |
|------|------|----------|
| AMLL TTML DB | GitHub 上公开的社区数据库；贡献者的时间轴工作以 CC0-1.0 发布，歌词文本仍归权利人 | 缓存 |
| LRCLIB | 公开免费 API，无需密钥 | 缓存 |
| 网易云音乐 / QQ 音乐 / 酷狗 | 未公开文档的非公开接口；能访问不等于获得授权 | 仅在本次运行内存中，除非你同意本地缓存；绝不代理、镜像或导出 |
| Musixmatch | 未使用：完整 / 同步歌词需要付费商业许可，免费档只提供 30% 歌词 | — |
| Spotify 私有歌词接口 | 未使用 | — |

**个人学习与研究用途**：中国《著作权法》第二十四条第一款第（一）项允许“为个人学习、研究或者欣赏，使用他人已经发表的作品”，许多法域也有类似的私人使用 / 合理使用例外。这降低了个人使用的风险，但：

- **不**涵盖再分发歌词；
- **不**能取代各服务商的服务条款。

任何分发构建（公开 APK、上架、收费、服务端功能）的人，请先阅读 [Attribution, Content Sources, and Compliance](docs/ATTRIBUTION_AND_COMPLIANCE.md)。

---

## 免责声明

**本项目与 Spotify AB 无关，不是 Spotify 官方产品。**

- 本应用不播放音乐，所有播放由 Spotify App 完成；仅在跟随其他设备时播放听不见的声音，用于避免被冻结。
- 不修改 Spotify APK，不调用 Spotify 私有接口。
- 不收集或上传用户的播放历史；缓存只保存在你自己的设备上。搜索歌词时会把曲目信息发给歌词来源；开启翻译时，歌词行会发给 Google 翻译。
- 使用者需遵守 Spotify Developer Terms 及各歌词来源的条款。

---

## 贡献

1. Fork 本仓库
2. 创建特性分支（`git checkout -b feature/amazing-feature`）
3. 提交更改（`git commit -m 'Add amazing feature'`）
4. 推送分支（`git push origin feature/amazing-feature`）
5. 创建 Pull Request

新增界面文字需同时加入 4 种语言的 strings.xml；新增歌词来源或协议参考需在[合规文档](docs/ATTRIBUTION_AND_COMPLIANCE.md)中登记许可证。

---

## 许可证

代码采用 [Apache License 2.0](LICENSE)。
