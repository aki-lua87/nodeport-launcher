# NodeportLauncher

SF コンソール風の Android ホームランチャー（自分用の試作）。
画面は `app/src/main/assets/www/` の HTML/CSS/JS（WebGL 背景）で描き、Kotlin 側はデータ取得・アプリ起動・脱出経路を担当します。

## 構成

```
app/src/main/
├─ java/net/akakitune87/consolelauncher/
│   ├─ HomeActivity.kt     ランチャー本体（WebView、ウォッチドッグ、SAFE タブ）
│   ├─ LauncherBridge.kt   JS ↔ ネイティブの窓口（アプリ一覧・起動・端末情報・保存）
│   └─ SafeModeActivity.kt 脱出画面（WebView 非使用のネイティブ UI）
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

## 普段のランチャーに戻す（脱出経路）

| 方法 | 状況 |
|---|---|
| 上部のアドレスバー（node://…）を長押し | 通常時 |
| 設定画面 05 → ESCAPE | 通常時 |
| 画面左下の小さな **SAFE** タブを長押し | UI が固まっていても有効（ネイティブ View） |
| 自動でセーフモードへ | UI が 12 秒以内に起動しない / 読み込み失敗 / 描画プロセスが落ちた時 |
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
2.9 UI の細部調整（いまここ）
3. カレンダー（CalendarContract）・✅ 通知（NotificationListenerService）
4. AI チャット（Claude / Gemini API）
5. Google サービス（OAuth: Gmail / Tasks / Drive）

## 将来ネイティブ（Compose + AGSL）に移す場合

- `bridge.js` の `Bridge` API 一覧がそのまま「ネイティブ版で必要な機能一覧」になります
- `LauncherBridge.kt` のデータ取得部分（アプリ一覧・端末情報など）はそのまま流用可能
- `bg.js` の GLSL はほぼそのまま AGSL（RuntimeShader）に移植可能
- CSS の色・フォント・寸法（`:root` の変数）がデザイントークンになります

## ライセンス

MIT License（[LICENSE](LICENSE)）
