# NodeportLauncher

SF コンソール風の Android ホームランチャー（自分用の試作）。
画面はネイティブ（Jetpack Compose + AGSL 背景）で描き、Kotlin のデータ層（`LauncherBridge.kt` など）がアプリ一覧・起動・端末情報・脱出経路を担当します。
以前の HTML/CSS/JS（WebGL 背景）版 UI も `app/src/main/assets/www/` に残っていて、設定やセーフモードから切り替えられます（同じ保存データを共有）。

## 構成

```
app/src/main/
├─ java/net/akakitune87/consolelauncher/
│   ├─ HomeActivity.kt     ランチャー本体（UI の載せ替え、ウォッチドッグ、異常終了時の WebView 版への退避、SAFE タブ）
│   ├─ LauncherBridge.kt   データ層（アプリ一覧・起動・端末情報・保存）。WebView 版からは JS の窓口
│   ├─ SafeModeActivity.kt 脱出画面（素の View のみ。UI の選択もここ）
│   └─ ui/                 ネイティブ版 UI（Compose）
│       ├─ NativeHost.kt    入れ物（背景 SurfaceView ＋ ComposeView）
│       ├─ NodeBackground.kt AGSL 背景（bg.js の NODE を移植、低解像度・fps 上限つき）
│       ├─ NodeState.kt / GeoState.kt / Prefs.kt  状態と保存（WebView 版と同じ JSON 形式）
│       ├─ Stage.kt         ノード間の遷移・スワイプ・隣接リンク
│       ├─ Chrome.kt / Sheet.kt / Fx.kt  アドレスバー・ドック・シート・HUD・遷移演出
│       └─ Overview.kt / Apps.kt / Folders.kt / Device.kt / Geo.kt  各ノード
│   （設計と移行の経緯は docs/NATIVE_PLAN.md）
└─ assets/www/
    ├─ index.html
    ├─ css/style.css
    └─ js/
        ├─ bridge.js   ネイティブ API の抽象化。PC ではモックデータを返す
        ├─ bg.js       背景の流体シェーダ（WebGL）
        └─ app.js      画面・メニュー・操作
```

## PC で見た目を確認する

```powershell
python -m http.server 8765 --directory app/src/main/assets/www
```

ブラウザで http://localhost:8765 を開き、開発者ツールのモバイル表示（375×812 など）で確認します。データはモックです。

## スマホに入れる

1. スマホで「開発者向けオプション」→「USB デバッグ」を ON にして PC に接続
2. ビルドしてインストール

```powershell
$env:JAVA_HOME="G:\AndroidDev\Android Studio\jbr"; .\gradlew.bat installDebug
```

3. まずはアプリ一覧の「NodeportLauncher」から普通のアプリとして起動して動作確認
4. 問題なければ、ホームボタン → 「NodeportLauncher」を選択（または 設定 → アプリ → デフォルトのアプリ → ホームアプリ）

WebView のデバッグ: PC の Chrome で `chrome://inspect` を開くと、端末上の UI を DevTools で調べられます。

## GitHub から APK を入れる

- `main` に push すると GitHub Actions が APK をビルドする（Actions の実行結果 → Artifacts からダウンロード、90 日保存）
- `v1.0` のようなタグを push すると、Releases ページに APK が添付される（スマホのブラウザから直接ダウンロードできる）
- 署名は開発 PC のデバッグ鍵と同じ（Secrets `DEBUG_KEYSTORE_BASE64`）なので、PC から入れたものに上書きで更新できる

## 普段のランチャーに戻す（脱出経路）

| 方法 | 状況 |
|---|---|
| 上部のアドレスバー（node://…）を長押し | 通常時 |
| 設定画面 05 → ESCAPE | 通常時 |
| 画面左下の小さな **SAFE** タブを長押し | UI が固まっていても有効（ネイティブ View） |
| 自動でセーフモードへ | UI が 12 秒以内に起動しない / 読み込み失敗 / 描画プロセスが落ちた時 |
| 自動で WebView 版へ | ネイティブ UI が起動中・使用中に異常終了した時（次回起動で切り替え、理由をセーフモードに表示） |
| セーフモードの「WebView UI で起動」/「ネイティブ UI で起動」 | UI の切り替え（`adb shell am start -n net.akakitune87.consolelauncher/.HomeActivity --es ui web` でも可） |
| 他のランチャーのアプリ一覧の「Nodeport SAFE」 | このランチャー以外から |
| `adb shell am start -n net.akakitune87.consolelauncher/.SafeModeActivity` | PC から |
| `adb uninstall net.akakitune87.consolelauncher` | 最終手段 |

セーフモードでは「ホームアプリを変更」（恒久的に戻す）か、他のランチャーの直接起動（一時的に移動）が選べます。

## 画面配置（電脳空間マップ）

```
                    [登録地点の管理 PLACES]
                         ↑
                    [現在地 GEO]
                         ↑
[設定] ← [端末] ← [概要 DASHBOARD] → [フォルダ一覧] → [フォルダの中身]
                         ↓
                      [アプリ]
```

- 上下左右のスワイプで移動（地図を引っ張る向き: 指を下へ → 上の GEO へ）
- 画面の縁にある DEVICE / STACKS などの文字をタップしても移動できます
- 戻るキーで一つ親のノードへ
- PC 確認時は矢印キーで移動

## 位置情報ランチャー（↑ GEO）

旧 LocationLauncher（ろけらん）の機能を移植したもの。

- 場所にアプリ / URL を紐づけ、その近くにいる時にレーダーへ表示（タップで起動、長押しで編集）
- 全地点の登録は GEO のさらに上の PLACES（管理ページ）で検索・並べ替え・編集・削除
- 位置情報は GEO に入った時・RESCAN・登録時にだけ 1 回取得（常時監視・バックグラウンド取得なし）
- 登録方法: GEO の「＋ 登録」/ アプリ長押し →「現在地に登録」/ 他アプリの共有 →「現在地に登録」
- 検索半径 100m / 500m / 1km / ∞、登録の長押しでメモ編集・地図で確認・削除
- URL の favicon は Google の favicon サービスから 1 回だけ取得して端末に保存

## 通知（概要の下段）

- 概要の下半分に、届いた通知を新しい順に最新 20 件まで表示（それ以上は古いものから消える。再生中などの常駐通知は出さない）
- 一覧はランチャー側の履歴なので、開いたり通知シェードで消したりしても残る（シェードから消えたものは薄く表示）
- タップ → 通知を開く / 長押し → 一覧から消す（シェードに残っていればそれも消す）/ CLEAR → 全部消す
- 初回は「通知へのアクセス」で NodeportLauncher を ON にする（一覧または左下の枠をタップすると設定が開く）
- 内容は端末内で読むだけで、外部には送らない

## ピン留めショートカット（ブラウザの「ホーム画面に追加」など）

- ブラウザなどで「ホーム画面に追加」「ショートカットを追加」すると APPS 一覧に LINK として並ぶ（カテゴリ LINK で絞り込み可）
- 普通のアプリと同じく、ドック・フォルダに入れられる
- 長押し →「ショートカットを削除」でピン留めを外す（元のアプリは消えない）
- Chrome で「インストール」した PWA は普通のアプリとして一覧に出る
- 読み取れるのは NodeportLauncher が既定のホームアプリになっている時だけ（Android の制限）

## 操作

- 上部のアドレスバー タップ → 概要へ / 長押し → セーフモード
- 概要の中央: 時刻（タップ → OnePlus 時計）
- 概要の四隅: 左上 電池（→ 電池設定）/ 右上 日付（→ Google カレンダー）/ 左下 通知の件数 / 右下 通信の種類・速度・電波品質（→ Wi-Fi 設定）
- ドックのアプリを長押し →「ドックを並べ替え」→ ドラッグで入れ替え → DONE
- 上部を下にスワイプ → 通知シェード
- アプリ長押し → ドック追加・フォルダ追加・アプリ情報・アンインストール
- フォルダ長押し → 名前変更・フォルダの並べ替え（≡ をドラッグ）・削除
- フォルダ内のアプリ長押し → フォルダから削除（「フォルダに追加」はアプリ一覧側の長押しだけ）
- 戻る → シート/メニュー/フォルダを閉じる → 概要へ

## デザインの切り戻し（Git タグ）

節目のデザインごとに `design/...` タグを打っています。

```powershell
git tag -l "design/*"
```

```powershell
git switch -c try-mint design/mint-v1
```

上のように、タグからブランチを切ると、その時点の状態でビルドできます（`main` に戻るには `git switch main`）。
テーマ（MINT / CYBER）はアプリ内の 設定 → テーマ でも切り替えられます。

## ロードマップ

1. ✅ 殻・WebView・アプリ一覧/起動・端末情報・脱出経路
2. ✅ 電脳空間マップ（上下左右ノード）・NODE テーマ・遷移演出・フォルダ/ドック並べ替え
2.5 ✅ 位置情報ランチャー（↑ GEO / PLACES）
2.9 ✅ UI の細部調整
2.95 ✅ ネイティブ版 UI（Compose + AGSL）へ移行（WebView 版は切り替え用に残す）
3. カレンダー（CalendarContract）・✅ 通知（NotificationListenerService）
4. AI チャット（Claude / Gemini API）
5. Google サービス（OAuth: Gmail / Tasks / Drive）

## ネイティブ版について

- 見た目・挙動の基準は WebView 版の NODE テーマ（タグ `design/node-v3`）。ネイティブ版は NODE テーマ固定（MINT / CYBER は WebView 版のみ）
- 設定 → UI の WEB / NATIVE で切り替え。保存データ（フォルダ・ドック・登録地点・背景エフェクトなど）は共通
- フォントは OFL の Oxanium / Chakra Petch / JetBrains Mono を同梱（`res/font/`）。和文は端末の Noto CJK
- 背景は MID で物理解像度の 1/3・30fps（10 秒操作が無ければ半分）、非表示・画面 OFF で停止

## ライセンス

MIT License（[LICENSE](LICENSE)）
