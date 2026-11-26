# ネイティブ版（Jetpack Compose + AGSL）移行計画

対象: NodeportLauncher（net.akakitune87.consolelauncher）の NODE テーマ UI を WebView から Compose + AGSL へ移す。
見た目・挙動の基準はタグ `design/node-v3`（d880b01）。作業ブランチは `native-compose`（`main` は触らない）。

---

## 0. 前提と方針

- 端末は OnePlus CPH2645 / Android SDK 36 のみ → **minSdk を 33 に上げる**（AGSL `RuntimeShader` は 33+）。API 分岐のフォールバックは作らない。
- **WebView 版は残す**。同じ `HomeActivity` の中で「どちらの UI を載せるか」を切り替える（設定値 `uiMode` = `web` | `native`、初期値 `web`）。
  ネイティブ版がパリティに達してから既定を `native` にし、WebView 版の削除は別途判断。
- ネイティブ版は **NODE テーマのみ**（MINT / CYBER は WebView 版にだけ残る）。
- データ層（`LauncherBridge.kt` ほか）は **WebView 版を壊さないよう原則そのまま**使い、ネイティブ側は薄いアダプタ経由で呼ぶ。

## 1. 脱出経路（全段階で維持）

| 経路 | ネイティブ UI 時の扱い |
|---|---|
| `SafeModeActivity`（素の View、WebView/Compose 非依存） | 変更なし。加えて「WebView UI で起動」「ネイティブ UI で起動」ボタンを追加（素の Button） |
| 左下の SAFE タブ長押し | `HomeActivity` の root `FrameLayout` に載る素の `TextView` のまま。Compose の上に重ねる |
| ウォッチドッグ | Compose の最初のフレーム描画後に `onUiReady()`。12 秒以内に来なければセーフモード（従来どおり） |
| クラッシュ時の自動フォールバック | ネイティブ UI 起動前に `nativeBooting=true` を `commit()`、最初のフレーム後に消す。未捕捉例外ハンドラでも印を付ける。次回起動時に印が残っていれば **自動で WebView UI に戻し**、セーフモードに理由を表示 |
| アドレスバー長押し | ネイティブ版でも同じ（タップ → 概要、長押し → セーフモード） |
| adb | `adb shell am start -n net.akakitune87.consolelauncher/.SafeModeActivity` は従来どおり。`--es ui web` 付きで HomeActivity を起動すると WebView UI に戻る |

## 2. ファイル構成

```
app/src/main/java/net/akakitune87/consolelauncher/
├─ HomeActivity.kt          ComponentActivity 化。UI ホストの選択・受信機・SAFE タブ・ウォッチドッグ・emit()
├─ LauncherBridge.kt        既存のまま（+ アイコンを Bitmap で返す関数を 1 つ追加）
├─ SafeModeActivity.kt      UI 切替ボタンを追加（素の View のまま）
├─ GeoLocator.kt / NotifService.kt / PinShortcutActivity.kt / ShareActivity.kt   既存のまま
└─ ui/                      ← ネイティブ版（新規）
    ├─ NativeHost.kt        ComposeView を作って root に載せる。emit() のイベントを Flow で受ける
    ├─ Api.kt               LauncherBridge の JSON を data class に変換する薄いアダプタ
    ├─ Prefs.kt             "console" の値を JS と同じ JSON 文字列で読み書き
    ├─ Model.kt             画面状態（ノード、アプリ、フォルダ、ドック、通知、端末情報…）
    ├─ theme/Tokens.kt      NODE の色・フォント・寸法（CSS の :root / [data-theme=node] から）
    ├─ bg/NodeBackground.kt AGSL シェーダ（bg.js の NODE 分岐）＋ fps 制御
    ├─ nav/NodeMap.kt       ノード定義（座標・親・path・scene 重み）と neighbor()
    ├─ nav/Stage.kt         ページ遷移・スワイプ判定・隣接リンク
    ├─ chrome/AddressBar.kt, Dock.kt, Links.kt, Sheet.kt, Toast.kt
    └─ screens/Overview.kt, Apps.kt, Geo.kt, Places.kt, Device.kt, Settings.kt, Folders.kt, Folder.kt
app/src/main/res/font/      同梱フォント（下記）
```

WebView 版のファイル（`assets/www/`）はそのまま。

## 3. データ層の流用

- `LauncherBridge` の `@JavascriptInterface` 関数はただの Kotlin 関数でもあるので、ネイティブ版から直接呼ぶ（`getApps()`, `launchApp()`, `getDeviceInfo()`, `getNetInfo()`, `getNotifications()`, `openNotification()`, `openSettings()`, `fetchLocation()` …）。
  JSON 文字列 → data class の変換は `ui/Api.kt` に閉じ込める。パリティ後に WebView を消す段階で JSON を外す。
- 追加するのは `iconBitmap(pkg, cls): Bitmap?`（既存の PNG 生成部分を分けるだけ。WebView 側の挙動は不変）と、`emit()` からネイティブ側へイベントを流す口（`HomeActivity` に listener を 1 つ足す）だけ。
- `bridge.js` の JS 側ロジック（時計 → OnePlus 時計の順に試す、カレンダーの順、距離計算、レーダー配置、フォルダ初期生成…）は Kotlin に書き直す。

## 4. 保存値（SharedPreferences "console"）の互換

JS は `JSON.stringify` した文字列で保存しているので、ネイティブ版も**同じ JSON 表現**で読み書きする（`"mid"` は引用符付き、`true`、`500`、配列・オブジェクト）。どちらの UI に切り替えても同じ設定・フォルダ・ドックが見える。

| キー | 形 | 備考 |
|---|---|---|
| `folders` | `[{id,name,apps:[key]}]` | key = `pkg/cls`。null の時は初回生成（JS と同じ規則） |
| `dock` | `[key]`（最大 5） | |
| `recent` | `[key]`（最大 12） | 起動時に更新だけ続ける |
| `places` | `[{id,kind,lat,lng,acc,uses,lastUsed,created,memo,key,pkg,label,url,title}]` | |
| `geoRadius` | 数値（0 = ∞） | |
| `fx` | `"high"/"mid"/"low"/"off"` | AGSL の解像度・fps に反映 |
| `haptics` | `true/false` | |
| `theme2`, `title` | 文字列 | ネイティブ版は読むだけ（NODE 固定） |
| `notifHistory` | ネイティブ管理（NotifService） | 変更なし |
| `nativeTheme` | 素の文字列 | 変更なし |
| `uiMode`（新規） | 素の文字列 `web`/`native` | ネイティブ専用。JS からは見えない |
| `nativeBooting`（新規） | boolean | クラッシュ検出用 |

## 5. 画面（ノードマップをそのまま）

```
                 [PLACES 0,-2]
                      ↑
                 [GEO 0,-1]
                      ↑
[CONFIG -2,0] ← [DEVICE -1,0] ← [OVERVIEW 0,0] → [STACKS 1,0] → [STACK 2,0]
                      ↓
                 [APPS 0,1]
```

| ノード | 内容 | 主な部品 |
|---|---|---|
| OVERVIEW | 中央の時計（タップ → OnePlus 時計）、四隅のリング（電池 / 日付→カレンダー / 通知数 / 通信種別・↓↑速度・品質→Wi-Fi 設定）、下段の通知履歴（タップで開く・長押しで消す・CLEAR） | `Canvas`（ハブの線・リング・破線）＋ Text、`LazyColumn` |
| APPS | 検索、カテゴリ絞り込み（LINK 含む）、行リスト、長押しシート | `BasicTextField`, `LazyRow`, `LazyColumn` |
| GEO | レーダー（同心円のみ・回転なし）、RESCAN、半径、＋登録、SUGGEST | `radarPoints()` を Kotlin へ移植、`Layout` |
| PLACES | 検索・並べ替え・行リスト・編集シート | |
| DEVICE | リングゲージ 6 個＋スペック表 | |
| CONFIG | 背景エフェクト / 触覚 / **UI 切替（WebView ⇄ ネイティブ）** / システム設定リンク / ESCAPE | |
| STACKS | バブル（2 列・偶数段ずらし）、＋NEW、長押しシート（名前変更・並べ替え・削除） | |
| STACK | 軌道（6 + 10）＋ MORE グリッド、中央長押しで編集、アプリ長押し → フォルダから削除 | |

共通: アドレスバー（`node://path` ＋ `[x,y]`）、隣接ノードのラベル（上下は横書き、左右は縁に縦書き）、ドック（概要のみ・並べ替え）、アクションシート、トースト、通知シェード（上端を下スワイプ）。

## 6. 遷移とジェスチャ

- 状態: `current`、`dragOffset`（px）、遷移中は `from`/`to`/`progress`。
- 描画: 遷移・ドラッグ中だけ「現在ページ」と「隣のページ」を同時に合成し、隣は `±(幅+28px)`（縦は `高さ+28px`）離して並べる。`graphicsLayer { translationX/Y }` だけで動かす（拡大・フェードなし）。
- 方向決定: 12px 動いた時点で大きい方の軸に固定（JS と同じ）。指と逆方向の隣ノードが無ければ何もしない。
- 縦方向: そのページのスクロールが端にある時だけ。`NestedScrollConnection` で、ジェスチャ開始時に端にいてスクロールしない量をパンに回す。開始時に端でなければそのジェスチャはスクロール専用。
- 横方向: 横にスクロールできる部品（絞り込みチップ等）の上で始まった時は奪わない。
- 指への追従は 0.85 倍。離した時、距離 > 90px か フリック（30px 以上かつ 0.5px/ms 超）で遷移、それ以外は 280ms で戻る。
- 遷移時間 `380 − min(140, 引いた距離×0.6)` ms、イージング `cubic-bezier(.22,.8,.24,1)`。ドラッグ位置から連続して流れる。
- 遷移と同時に背景シェーダのカメラ（`uCam`）とシーン重み（`uScene`）を補間（JS の `ease 0.09/0.07` 相当をフレーム時間で換算）。
- アドレスバー: 共通部分まで 1 文字ずつ消して新しいパスを打つ（16ms/文字）。打っている間だけキャレット＋発光。
- 戻る: シート → ドック編集 → 親ノード。ホームボタン（onNewIntent）→ 概要へ。
- フォルダ → 別フォルダ（同じ座標）は短いクロスフェード（JS と同じ）。
- 遷移時の `#warp`（ビーム・グリッド・ルートログ）は最後の仕上げ段階で再現するか確認（現行でも一瞬表示されている）。

## 7. AGSL 背景（bg.js の NODE 分岐）

- 移植対象: `hash/noise/fbm`、ドメインワープの流体、遠近の六角ネット（パルス・点灯ノード）、遠景の円形ノード層（`nodeLayer`）、画面ごとのレイヤー（rain / radar の同心円 / grid / orbit）、ビネット＋走査線、中央の発熱色（`uHeat`）。MINT / CYBER 分岐は移植しない。
- GLSL → AGSL の差分: `gl_FragCoord` → `main(float2 fragCoord)` の引数、`vec` → `float2/3/4`（エイリアス可）、`mod` → AGSL の `mod`、配列リテラルはループ展開、`uRes` は y 反転に注意（GL は下原点）。
- 実行: `RuntimeShader` を `ShaderBrush` で全画面 `drawRect`。uniform は描画フェーズだけで読み、再コンポーズを起こさない。
- 電池対策（現行と同等以上）:
  - fps 上限: HIGH 60 / MID 30 / LOW 15 / OFF 静止 1 枚。操作が 10 秒ない時は半分。
  - `onStop`・画面 OFF・ネイティブ UI 非表示で完全停止（`withFrameNanos` ループを止める）。
  - 解像度: まず等倍で描いて `dumpsys gfxinfo` で GPU 時間を測る。重ければ `HardwareBufferRenderer`（API 34）で 1/2〜1/3 解像度に描いて拡大表示する方式へ切り替える（WebGL 版の 0.5 倍と同等）。
- 背面の HUD（回転リング SVG、NODE では不透明度 .2・概要では非表示）は仕上げ段階で `Canvas` に。

## 8. フォント

CSS が Google Fonts から読んでいるものを **OFL の TTF として `res/font/` に同梱**（初回ネット不要・レイアウトが安定）。

| 役割 | フォント | 使う所 |
|---|---|---|
| `--f-big` | Oxanium 500/700/800 | 時計・数値・大見出し |
| `--f-cond` | Chakra Petch 500/700, Italic 600/700 | セクション見出し・リンク・バブル名 |
| `--f-mono` | JetBrains Mono 400/700 | アドレスバー・ラベル類 |
| `--f-jp` | 端末の Noto Sans CJK（同梱しない） | 本文 |
| `--f-jp-title` | Shippori Mincho B1 600/800 | ページ見出し（h1）。重ければ使用文字だけサブセット化 |

取得元は Google Fonts 公式リポジトリ（github.com/google/fonts の `ofl/` 以下、OFL ライセンス）。マイルストーン 1 では Oxanium・Chakra Petch・JetBrains Mono の 3 種（計 1MB 程度）だけ入れる。

## 9. 依存ライブラリ（追加分）

- `org.jetbrains.kotlin.plugin.compose`（AGP 9 の内蔵 Kotlin 2.2.10 に合わせる）
- `androidx.compose:compose-bom` → `ui`, `foundation`, `animation`（Material は使わない。見た目は全部自前）
- `androidx.activity:activity-compose`（`ComponentActivity` と `setContent` 相当）

## 10. 段階

| # | 内容 | 完了条件 |
|---|---|---|
| **M1** | minSdk 33・Compose 導入・`uiMode` 切替（WebView 版の設定 05 と SafeMode に切替ボタン）・クラッシュ時自動フォールバック・AGSL 背景・殻（アドレスバー / 隣接リンク / 遷移とスワイプ / ドック表示と起動）・**OVERVIEW 完成**。他ノードは「未移植 — WebView UI へ戻す」ボタン付きの仮ページ（遷移の確認用） | 実機でネイティブ UI が起動し、概要が現行と同等に動く。SAFE タブ・アドレスバー長押し・SafeMode からの WebView 復帰が効く |
| M2 | APPS ＋アクションシート基盤（起動・ドック・フォルダ追加・アプリ情報・アンインストール・LINK 解除）＋ドック並べ替え | |
| M3 | STACKS / STACK（軌道）＋フォルダのシート（新規・名前変更・並べ替え・削除・フォルダから削除） | |
| M4 | DEVICE / CONFIG（fx・触覚・UI 切替・システム設定・ESCAPE） | |
| M5 | GEO / PLACES ＋共有からの URL 登録・favicon | |
| M6 | 仕上げ: HUD 層・遷移の warp 演出・部品の細部、`design/node-v3` との並べ比べ、電池（`dumpsys batterystats` / `gfxinfo`）比較 → 既定を `native` に | パリティ |

各マイルストーンごとに実機でスクリーンショット確認（スマホを使っていない時だけ）してコミット。

## 11. 確認していただきたい点

1. minSdk を 33 に上げる（フォールバック無し）でよいか。
2. フォント 3〜4 種を github.com/google/fonts から取得して同梱してよいか（OFL）。
3. ネイティブ版は NODE テーマ固定でよいか（MINT / CYBER は WebView 版だけ）。
