<div align="center">

# Lyrics Card

Android の Spotify 向けリアルタイム同期歌詞アプリ。標準の **MediaStyle 通知**、**コントロールセンターのメディアカード**、**ロック画面**、メーカー ROM の**「アイランド」カプセル**に歌詞を表示し、単語単位のスイープとデュエット／バックボーカル／合唱の同時表示に対応した Apple Music / Lyricify 風プレーヤーも備えています。**root 不要、Spotify の改変なし。**

[![Release](https://img.shields.io/github/v/release/absswds/Spotify_lyric?style=flat-square&logo=github)](https://github.com/absswds/Spotify_lyric/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/absswds/Spotify_lyric/android.yml?style=flat-square&logo=githubactions&label=build)](https://github.com/absswds/Spotify_lyric/actions/workflows/android.yml)
[![API](https://img.shields.io/badge/Android-API%2026%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/about/versions/oreo)
[![Spotify](https://img.shields.io/badge/Spotify-Android%20Remote-1DB954?style=flat-square&logo=spotify&logoColor=white)](https://developer.spotify.com/documentation/android)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue?style=flat-square)](LICENSE)

[English](README.md) · [简体中文](README-zh.md) · [繁體中文](README-zh-TW.md) · **日本語**

[プレビュー](#プレビュー) · [機能](#機能) · [クイックスタート](#クイックスタート) · [権限について](#権限について) · [FAQ](#faq) · [アーキテクチャ](#アーキテクチャ) · [コンプライアンス](#コンテンツソースとコンプライアンス)

</div>

---

> [!WARNING]
> **著作権について**：非公開ソース（NetEase・QQ Music・Kugou）は既定で有効ですが、オンボーディングや設定で無効にできます。個人利用に留め、**キャッシュした歌詞の共有・エクスポート・公開・商用利用は禁止**です。詳細は[コンテンツソースとコンプライアンス](#コンテンツソースとコンプライアンス)を参照（法的助言ではありません）。

> [!IMPORTANT]
> **再生操作には Spotify Premium が必要です**：[再生・スキップ・シーク操作](https://developer.spotify.com/documentation/web-api/reference/skip-users-playback-to-next-track)は Premium のみ有効です（無料プランでは[スマートシャッフル](https://support.spotify.com/us/article/shuffle-play/)と[スキップ制限](https://support.spotify.com/us/article/your-premium-benefits/)が適用されます）が、歌詞表示には影響しません。

---

## プレビュー

<p align="center">
  <img src="docs/images/player.gif" alt="Player" width="520">
</p>
<p align="center">
  <img src="docs/images/coloros-fluid-cloud.jpg" alt="ColorOS Fluid Cloud" width="420">
  <img src="docs/images/lockscreen-media-card.jpg" alt="Lock screen media card" width="260">
</p>

<p align="center">
  <sub>スクリーンショットの曲：Jonathan Coulton の <a href="https://www.jonathancoulton.com/2006/04/14/thing-a-week-29-code-monkey">Code Monkey</a>（<a href="https://creativecommons.org/licenses/by-nc/3.0/">CC BY-NC 3.0</a>）。アルバムアートと歌詞の権利は各権利者に帰属します。</sub>
</p>

> [!NOTE]
> 主に OPPO ColorOS でテストしており、ロック画面アイランド（锁屏岛）と流体雲（流体云、Fluid Cloud）で最もよく動作します。作者の手元には限られた ColorOS 端末しかないため、他メーカーの OS（MIUI/HyperOS、OriginOS、MagicOS、One UI など）で正しく動かない場合は、[Issue を作成](https://github.com/absswds/Spotify_lyric/issues)するか PR を送ってください。

---

## 機能

### システムのライブメディア領域

- **OS 横断のライブ歌詞**：現在の歌詞行を、ネイティブの MediaStyle 通知、コントロールセンターのメディアカード、ロック画面、そしてメディアセッションを読み取るメーカー ROM の「アイランド」／カプセル型ライブアクティビティに表示します。
- **最上位の自動奪回**：Spotify が自分のセッションを最上位に戻したとき（曲の切り替え、再生再開、他デバイスからの戻り、他アプリの音声再生後、Spotify の再起動後）、自動で最上位を取り戻します。

### イマーシブプレーヤーと単語単位・複数パート同期

- **単語単位スイープと浮き上がり**：実際の単語単位タイミング（TTML／YRC／QRC／KRC）がある場合は単語ごとのスイープと浮き上がり、ない場合は行全体をハイライト。
- **複数パートの同時レイアウト**：
  - **デュエットの左右分割**：2 人のボーカルを左右反対側に配置し、同じ側に密集しないようにします。
  - **バックボーカル／ハモリの対側表示**：バックボーカル（TTML の `x-bg` など）は主旋律の反対側に小さい文字で表示し、同時にハイライトします。
  - **合唱の中央配置**：合唱／全員パート（`v1000` や合唱ラベル）は中央に配置し、重なる行を同時にハイライトします。
- **Apple Music / Lyricify 風の表現**：カバーから色を抽出したメッシュグラデーション背景、距離に応じたぼかしと減光、スプリングスクロール、イントロのカウントダウンドット、曲中の間奏ドット（6 秒以上の間隔）、ぼかし付きで回転する時間表示、長いタイトル／アルバム名のマーキー表示。
- **柔軟なレイアウトと調整**：スマホ縦向き、横向き（Lyricify 風の左ブロック：カバー、タイトル、翻訳・メニューボタン、進捗、再生操作）、タブレット縦向き、分割画面に対応。カバーサイズ（全レイアウトでスライダー調整）や行間を調整でき、歌詞表示設定で「次の曲」表示をオフにできます。

### マルチソース歌詞エンジンとオフセット

| ソース | 説明 |
|--------|------|
| AMLL TTML DB | Spotify のトラック ID で完全一致。単語タイミング、デュエット、バックボーカル |
| NetEase Cloud Music | YRC 単語タイミング + 翻訳 |
| QQ Music | QRC 単語タイミング、LRC にフォールバック + 翻訳 |
| Kugou | KRC 単語タイミング |
| LRCLIB | デフォルトのソース |

- **並列検索とコンセンサス判定**：すべてのソースを並列検索し、十分な結果が揃えば早めに終了。タイトル／アーティスト／長さの一致度とソース間のタイミング一致で採点し、オンボーディングと設定で単語単位／行単位の優先を選べます。
- **品質ガードと手動ツール**：信頼度の低い一致は非表示（別アーティストの同名曲は歌詞なしより悪いため）。手動検索／修正と `.lrc` の手動インポートに対応。
- **細かいオフセット**：曲ごと・歌詞ソースごとに保存でき、設定でグローバルオフセットも指定可能です。

### キャッシュ・オフラインと Spotify Connect

- **同意ベースのキャッシュとオフラインモード**：LRCLIB、AMLL、手動歌詞はオフライン用にキャッシュし、非公式ソースはオンボーディングまたは設定で同意しない限りメモリ上のみに保持します（共有・エクスポート禁止）。App Remote に接続できないときは[通知へのアクセス](#権限について)で Spotify の MediaSession を読み取ります。
- **段階的なプレイリスト事前キャッシュ**：単語単位／行単位の優先設定に応じて 3 曲ずつ検索し（非公式ソースはキャッシュ同意時のみ）、同形式でキャッシュ済みの曲は飛ばします。バックグラウンドで実行され進捗通知が出るので、画面を離れてもかまいません。
- **他デバイスでの再生（Spotify Connect）**：Spotify Web API（`user-read-playback-state`、[追加の認可](#権限について)が 1 回必要）で他デバイスの再生を同期。**他のデバイスを追従・操作**の切り替えに対応し、サインインは自動で更新されます。
- **省電力**：一時停止中はウェイクロックを解放し、10 分間停止が続くとフォアグラウンドサービスを停止して Android に Spotify の停止も依頼します。

### 翻訳・繁体字／簡体字と Material 3

- **行ごとの翻訳**：歌詞に付属する翻訳や一致度の高い別ソースの翻訳を優先表示。それ以外の行はオンラインかつ翻訳オン時に Google 翻訳のウェブエンドポイントへ直接送信し、失敗時やオフライン時は ML Kit で端末上翻訳します（初回は言語パックをダウンロードし、モバイルデータ通信中でも行われることがあります）。
- **繁体字／簡体字変換**：中国語 UI ではオンボーディングと設定で、その場で変換するか下に併記するかを選択できます。
- **Material 3 と多言語**：ライト、ダーク、システム追従テーマと Android 12 以降のダイナミックカラーに対応。オンボーディングガイドと 4 つの UI 言語（簡体字中国語、繁体字中国語、英語、日本語）を備えます。

> [!NOTE]
> **既知の制限**：
> - **ColorOS 固有**：「Hans」が Spotify の一時停止から数秒後にアプリをフリーズさせることがあります（他デバイス追従中は除く）。フリーズ中はメディアカードのボタンに反応しませんが、アプリを開くと復帰します。
> - **Spotify Premium**：App Remote による再生操作（スキップなど）には Spotify Premium が必要です。
> - **Web API のサインイン**：Spotify は 6 か月でサインインを失効させます。アプリを開いて再度サインインしてください。PKCE に対応していない古い Spotify アプリでは、引き続き 1 時間ごとの更新が必要です。

---

## クイックスタート

### 配布 APK をダウンロード

[Releases](https://github.com/absswds/Spotify_lyric/releases) から最新の APK をダウンロードしてください。

配布 APK は作者の Spotify アプリ（開発モード）を使っており、Web API を使えるのは**許可リストの最大 5 アカウントだけ**です。ほとんどの環境では、配布 APK は Web API **なし**で動作します：

| 配布 APK で使える | Web API が必要（許可リストのアカウント、または自分でビルド） |
|---|---|
| プレーヤー、通知、メディアカード、ロック画面、カプセルの同期歌詞 | 他デバイスの再生の追従と操作（Spotify Connect） |
| スマホの Spotify による再生操作（Premium） | プレイリストの歌詞の事前キャッシュ |
| 歌詞の検索、修正、オフセット、翻訳、キャッシュ、オフラインモード | 次の曲の歌詞の先読み |

すべての機能を使うには、下の折りたたみ手順に沿って自分の Client ID でビルドしてください。

### 初回起動

1. アプリを開き、オンボーディングガイドに従って設定（[通知権限](#権限について)、[通知へのアクセス](#権限について)、繁体字／簡体字オプションなど）。
2. **Spotify に接続**をタップし、Spotify で[認可](#権限について)。
3. 任意の曲を再生すると、プレーヤー、通知、メディアカードに歌詞が表示されます。

<details>
<summary><b>ソースからビルド（全機能を利用 / 自分の Client ID を使用）</b></summary>

#### 前提条件

- **JDK 17**
- **Android SDK**（compileSdk 35、minSdk 26）
- **Spotify アプリ**がインストール済みでログイン済み
- [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) で登録したアプリの Client ID

#### Client ID の取得

1. [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) を開き、Spotify アカウントでログイン。
2. **Create App** をクリックし、以下を入力：

   | 項目 | 入力内容 |
   |------|----------|
   | **App name** | 任意（例: "Lyrics Card"） |
   | **App description** | 例: "Personal lyrics display app" |
   | **Website** | 空欄 |
   | **Redirect URIs** | `spotifylyricsproxy://callback`（完全一致。末尾のスラッシュや空白は不可） |
   | **Android packages** | `com.example.spotifylyricsproxy` |
   | **Android SHA-1 fingerprint** | APK に署名する証明書の SHA-1（`./gradlew :app:signingReport`） |
   | **Which API/SDKs** | **Android** と **Web API** にチェック（Web API は他デバイス同期とプレイリストに使用） |

3. **Save** をクリックし、ページ上部の **Client ID** をコピー。

> Spotify はパッケージ名と署名 SHA-1 を検証します。別のマシンでビルドした debug APK は鍵が異なるため、上書きインストールは `INSTALL_FAILED_UPDATE_INCOMPATIBLE` で失敗し、Spotify も接続を拒否します。公開前には release 証明書の SHA-1 も登録してください。Client ID は APK に埋め込まれるため秘密情報ではありませんが、公開リポジトリにはコミットしないでください。

#### ビルドとインストール

```bash
git clone https://github.com/absswds/Spotify_lyric.git
cd Spotify_lyric
cp local.properties.example local.properties
```

`local.properties` を編集（Windows では `sdk.dir` にスラッシュを使用）：

```properties
sdk.dir=C:/Users/YourUser/AppData/Local/Android/Sdk
spotify.client.id=YOUR_SPOTIFY_CLIENT_ID
```

ビルドとインストール：

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> `spotify.client.id` がなくてもビルドは成功しますが、`MISSING_CLIENT_ID` が埋め込まれ、App Remote と認可が何も言わずに失敗します。コマンドラインでビルドする前に Android Studio を閉じてください。

</details>

### 権限について

| 権限／認可 | 用途 | 必須か |
|------------|------|--------|
| 通知権限（Android 13 以降） | 通知、メディアカード、ロック画面、カプセルに歌詞を表示 | 必須（Android 13 以降）。ないと通知に歌詞が表示されません |
| Spotify の認可（App Remote） | Spotify に接続し、現在の曲と再生位置の取得、再生操作を行う | 必須 |
| 通知へのアクセス | オフラインモード：App Remote に接続できないとき Spotify 自身のメディアセッション（曲、アートワーク、操作）を読み取る。通知の内容は読み取りません | 任意 |
| Spotify Web API の認可（`user-read-playback-state`） | 他デバイスでの再生（Spotify Connect）を同期。初めて他デバイスで再生するときに 1 回求められ、1 時間有効のトークンは自動更新され、Spotify は 6 か月ごとに再サインインを求めます | 任意 |
| バッテリー最適化の除外 | システムにバックグラウンドで終了されにくくする。[バックグラウンドで動かし続ける](#バックグラウンドで動かし続けるメーカー製rom)を参照 | 任意（推奨） |
| Spotify の自動起動／関聯起動（システム設定） | 強制停止された Spotify を起動できるようにする。[バックグラウンドで動かし続ける](#バックグラウンドで動かし続けるメーカー製rom)を参照 | 任意、一部のメーカー ROM のみ |

### バックグラウンドで動かし続ける（メーカー製ROM）

<details>
<summary><b>クリックしてメーカー製 ROM のバックグラウンド維持手順を表示（ColorOS、MIUI/HyperOS、OriginOS、MagicOS など）</b></summary>

多くのメーカー ROM はバックグラウンドアプリを積極的に終了させます。しばらくすると歌詞が更新されなくなる場合：

1. **[バッテリー最適化を無効化](#権限について)**：設定 → バッテリー → 本アプリ → 最適化しない／バックグラウンド動作を完全に許可（名称は ROM により異なります）。
2. **[Spotify の自動起動／関聯起動（关联启动）を許可](#権限について)**：許可しないと強制停止された Spotify を起動できません。メーカーの設定画面は署名で保護されているため、アプリからはアプリ情報画面にしか移動できず、手動で有効にする必要があります。
3. **アプリをロック**：最近使ったアプリ画面で本アプリをロック。

> [!NOTE]
> **ColorOS 固有**：上記をすべて行っても、ColorOS の「Hans」が Spotify の一時停止から 5〜20 秒後にアプリをフリーズさせることがあります。`adb logcat | grep OplusHans` で確認できます。アプリを開くと解除されます。

</details>

### FAQ

<details>
<summary><b>クリックしてよくある質問と対処法を表示</b></summary>

| 症状 | 原因 | 対処 |
|------|------|------|
| ログに `MISSING_CLIENT_ID` | `local.properties` 未設定 | `spotify.client.id` を設定 |
| 認可直後に閉じる | Redirect URI の不一致 | Dashboard に `spotifylyricsproxy://callback` があるか確認 |
| Spotify が接続を拒否／`INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 署名 SHA-1 が Dashboard と不一致 | 現在の SHA-1 を登録するか、旧版をアンインストール |
| 通知に歌詞が出ない | [通知権限](#権限について)がない | システム設定で有効化 |
| しばらくすると歌詞が止まる | バックグラウンド終了（ColorOS では Hans によるフリーズも） | [バックグラウンドで動かし続ける](#バックグラウンドで動かし続けるメーカー製rom)を参照。アプリを開く |
| 他デバイス再生中に歌詞が動かない | [Web API 未認可](#権限について)、またはサインインの期限切れ | アプリを開いて再認可 |
| スキップなどの操作が効かない | Premium アカウントではない | App Remote の再生操作には Premium が必要 |
| オフラインで歌詞が出ない | [通知へのアクセス](#権限について)がない、または未キャッシュの曲 | 通知へのアクセスを許可。オフラインではキャッシュ済みの歌詞のみ |
| 「信頼度が低い」と表示され歌詞が出ない | 十分に一致する候補がない | メニューから手動検索、または `.lrc` をインポート |

</details>

---

## 更新履歴

- **2026-12**（**v2.0.1**）：複数パート歌詞のレイアウトを改善（デュエットの左右分割、バックボーカル `x-bg` の主旋律対側・小文字表示、合唱パート `v1000` と LRC グループラベルの中央配置、TTML が `v1000` で始まる際に `v1`／`v2` が同じ側に寄る不具合を修正）；歌詞表示設定に「次の曲」表示の切り替えスイッチを追加。
- **2026-12**（**v2.0.0**）：UI を Material 3 に刷新（ライト／ダーク、ダイナミックカラー）。翻訳を改善し、重なるデュエットとバックボーカルに対応。QQ Music・Kugou の検索を安定化し、プレイリストの事前キャッシュを高速化。ジャケットサイズをスライダーに変更。バックグラウンドで歌詞が止まる問題とジャケットのちらつきを修正。

<details>
<summary><b>過去のリリース（2026-07 – 2026-10）</b></summary>

- **2026-10**：初回ガイドを複数ページに分割（歌詞ソースの説明、単語単位／行単位の優先設定とデモ、キャッシュ設定）。非公式ソース（NetEase、QQ Music、Kugou）は既定で有効で、無効化も可能。キャッシュ関連画面を開く前に著作権の注意を表示。
  - 設定に単語単位／行単位の優先切替を追加。
  - 修正：モバイルデータを許可しない場合に前の曲の歌詞が残る、歌詞修正画面に候補が一つしか表示されない、ソース切替後にオフセットが残る、Spotify 認可エラー表示、Kugou の検索結果が早期キャンセルされる、複合クレジット行、単語単位歌詞の折り返し時に文字が二重表示される問題。
- **2026-10**：他デバイス再生中もメディアカードの歌詞が進むように。追従オフ時はメディアカードを譲り、再生がスマホに戻ると取り戻す。折り返し行でアポストロフィが欠ける問題を修正。
- **2026-08**：オフラインモード（通知へのアクセスで Spotify の MediaSession を読み取り）。デフォルトのソースを LRCLIB に変更。Apple Music 風プレーヤー、単語単位の歌詞、オンボーディング、メディアカードの優先度。
- **2026-07**：初期リリース。App Remote 接続、LRCLIB 歌詞、Room キャッシュ、MediaSession、フォアグラウンド通知、プレイリストの事前キャッシュ、歌詞修正。`.lrc` の手動インポート、翻訳先言語、日本語 UI。

</details>

---

## アーキテクチャ

### 技術スタック

| コンポーネント | 構成 |
|----------------|------|
| UI | Jetpack Compose + Material 3 |
| アーキテクチャ | MVVM + Repository |
| データベース | Room |
| ネットワーク | Retrofit + OkHttp + Gson |
| 非同期 | Kotlin Coroutines + Flow |
| バックグラウンド | フォアグラウンドサービス + WorkManager |
| 画像 | Coil |
| 翻訳 | オンライン時は Google 翻訳のウェブエンドポイント、ML Kit（オンデバイス翻訳と言語識別） |
| Spotify | Spotify Android SDK（App Remote + Auth）+ Web API |

<details>
<summary><b>パッケージ構成と同期パイプライン</b></summary>

```text
app/src/main/java/com/example/spotifylyricsproxy/
├── core/                設定とデータモデル
├── database/            Room データベース、DAO、エンティティ
├── lyrics/              検索、解析、照合、コンセンサス、翻訳
│   ├── amll/  kugou/  lrclib/  netease/  qqmusic/   各歌詞ソース
├── mediasession/        MediaSession とメディアボタン
├── notification/        フォアグラウンドサービスと通知
├── playback/clock/      再生位置の推定
├── spotify/
│   ├── remote/          App Remote、システム MediaSession へのフォールバック、他デバイス同期
│   ├── auth/            サインイン、トークンの保存と更新
│   └── webapi/          Web API
├── ui/                  Compose UI（プレーヤー、ナビゲーション、オンボーディング、設定、プレイリスト、キャッシュ、テーマ）
├── util/                ネットワーク状態
└── worker/              プレイリスト歌詞の事前キャッシュ
```

- **1 つのパイプライン、2 つの利用者**：`LyricsForegroundService` が歌詞の同期（クロック、`updatePosition()`、曲切り替え時の検索）を担当し、通知とメディアセッションを発行します。`PlaybackViewModel` は同じ `LyricsRepository`（取得元は `LyricsSearcher`、データベースは `LyricsCacheStore`）を UI 用に読むだけで、同期は駆動しません。
- **再生状態**：`SpotifyRemoteRepository` は 3 つの `PlaybackSource` を組み合わせます：App Remote、接続できないときのフォールバックである Spotify のシステム MediaSession、他デバイス再生中の Web API（`ConnectDeviceFollower`）。
- **歌詞フォーマット**：TTML、YRC、LRC などは同じテキストフィールドに保存され、`LrcParser` が内容から判別します。新しいフォーマットにデータベース変更は不要です。
- **メディアカードの優先度**：システムは直近に再生状態へ遷移したセッションを最上位に置きます。Spotify が曲を切り替えたり再開したりした約 1.2 秒後、`MediaSessionController` が歌詞セッションを一瞬一時停止にしてから再生に戻し、最上位に復帰させます。
- **他デバイス追従の維持とポーリング**：Spotify Connect（`GET /v1/me/player`）追従中は 5 秒ごとにポーリングし、無再生時は最大 2 分まで間隔を延長（UI がバックグラウンドにある間は停止）するとともに、オーディオフォーカスを取らない無音ストリームで ColorOS によるフリーズを防ぎます。

</details>

---

## クレジット

このプロジェクトは以下のプロジェクトを利用・参考にしています。作者の皆さんに感謝します。

| プロジェクト | 用途 | ライセンス |
|---|---|---|
| [Lyricify-Lyrics-Helper](https://github.com/WXRIW/Lyricify-Lyrics-Helper) | NetEase・QQ Music・Kugou のリクエストパラメータと QRC/KRC の復号・解析。`QrcDecrypter.kt`、`QrcConverter.kt`、`KrcDecoder.kt` はここから移植し、各ファイルに出典を記載 | Apache-2.0 |
| [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) | Spotify のトラック ID で単語タイミング付き TTML 歌詞を検索 | 投稿者自身の部分は CC0-1.0。歌詞テキストは権利者に帰属 |
| [LRCLIB](https://lrclib.net) | 既定の行同期歌詞ソース | 無料の公開 API |
| Apple Music、Lyricify | プレーヤーの見た目と動きのデザイン参考（カウントダウンの点、ぼかし、回転する時間表示など）。コードは使用していません | — |
| [Spotify Android SDK](https://developer.spotify.com/documentation/android) / [Web API](https://developer.spotify.com/documentation/web-api) | 再生状態の取得、再生操作、プレイリスト | Spotify 開発者規約 |
| [Google Translate](https://translate.google.com) ウェブエンドポイント | オンライン時の歌詞翻訳。端末から直接リクエスト（非公開エンドポイント） | Google 利用規約 |
| [Google ML Kit](https://developers.google.com/ml-kit) | 端末上の言語識別と翻訳 | ML Kit 規約 |
| AndroidX / Jetpack Compose、Room、WorkManager、OkHttp、Retrofit、Gson、Coil | UI、データベース、ネットワークなど | 各自のオープンソースライセンス（主に Apache-2.0） |

詳細は [`docs/ATTRIBUTION_AND_COMPLIANCE.md`](docs/ATTRIBUTION_AND_COMPLIANCE.md) を参照してください。

## コンテンツソースとコンプライアンス

> [!NOTE]
> プロジェクトの説明であり、**法的助言ではありません**。

本リポジトリの [Apache-2.0](LICENSE) ライセンスはコード、設定、ドキュメントのみを対象とします。歌詞（翻訳を含む）、アートワーク、メタデータは各権利者に帰属します。

| ソース | 性質 | キャッシュ方針 |
|--------|------|----------------|
| AMLL TTML DB | GitHub 上の公開コミュニティデータベース。貢献者のタイミング作業は CC0-1.0、歌詞テキストは権利者に帰属 | キャッシュする |
| LRCLIB | 公開の無料 API、キー不要 | キャッシュする |
| NetEase／QQ Music／Kugou | 文書化されていない非公開エンドポイント。アクセスできることは許諾を意味しない | ローカルキャッシュに同意しない限りセッション中のメモリのみ。プロキシ、ミラー、エクスポートは一切しない |
| Musixmatch | 不使用：全文／同期歌詞には有償の商用ライセンスが必要。無料枠は歌詞の 30% のみ | — |
| Spotify の非公開歌詞 API | 不使用 | — |

**個人的な学習・研究目的の利用**：中国の著作権法第 24 条第 1 項第 1 号は、個人的な学習、研究または鑑賞のために公表済みの著作物を利用することを認めており、多くの法域にも同様の私的使用／フェアユースの例外があります。これにより個人利用のリスクは下がりますが：

- 歌詞の再配布は**対象外**です。
- 各提供元の利用規約に**優先するものではありません**。

ビルドを配布する場合（公開 APK、ストア掲載、有償提供、サーバー機能）は、先に [Attribution, Content Sources, and Compliance](docs/ATTRIBUTION_AND_COMPLIANCE.md) を読んでください。

---

## 免責事項

**本プロジェクトは Spotify AB とは無関係で、Spotify の公式製品ではありません。**

- 本アプリは音楽を再生しません。再生はすべて Spotify アプリが行います。他デバイス追従中のみ、フリーズ防止のため聞こえない音声を再生します。
- Spotify APK を改変せず、Spotify の非公開 API も呼び出しません。
- 再生履歴を収集・送信しません。キャッシュはご自身のデバイスにのみ保存されます。歌詞検索では曲の情報が歌詞ソースに送られ、翻訳がオンのときは歌詞の行が Google 翻訳に送られます。
- 利用者は Spotify Developer Terms と各歌詞ソースの規約に従う必要があります。

---

## コントリビュート

1. このリポジトリを Fork
2. フィーチャーブランチを作成（`git checkout -b feature/amazing-feature`）
3. 変更をコミット（`git commit -m 'Add amazing feature'`）
4. ブランチをプッシュ（`git push origin feature/amazing-feature`）
5. Pull Request を作成

新しい UI 文字列は 4 言語すべての strings.xml に追加してください。新しい歌詞ソースやプロトコルの参考実装は、ライセンスとともに[コンプライアンス文書](docs/ATTRIBUTION_AND_COMPLIANCE.md)に記録してください。

---

## ライセンス

コードは [Apache License 2.0](LICENSE) で提供されます。
