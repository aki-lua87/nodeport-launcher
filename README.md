# Console Launcher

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

3. まずはアプリ一覧の「Console」から普通のアプリとして起動して動作確認
4. 問題なければ、ホームボタン → 「Console」を選択（または 設定 → アプリ → デフォルトのアプリ → ホームアプリ）

WebView のデバッグ: PC の Chrome で `chrome://inspect` を開くと、端末上の UI を DevTools で調べられます。

## 普段のランチャーに戻す（脱出経路）

| 方法 | 状況 |
|---|---|
| ルートメニュー（左上 CONSOLE）最下部の赤い **RETURN TO STOCK LAUNCHER** | 通常時 |
| 設定画面 05 → ESCAPE | 通常時 |
| 画面左下の小さな **SAFE** タブを長押し | UI が固まっていても有効（ネイティブ View） |
| 自動でセーフモードへ | UI が 12 秒以内に起動しない / 読み込み失敗 / 描画プロセスが落ちた時 |
| 他のランチャーのアプリ一覧の「Console SAFE」 | Console 以外から |
| `adb shell am start -n net.akakitune87.consolelauncher/.SafeModeActivity` | PC から |
| `adb uninstall net.akakitune87.consolelauncher` | 最終手段 |

セーフモードでは「ホームアプリを変更」（恒久的に戻す）か、他のランチャーの直接起動（一時的に移動）が選べます。

## 画面配置（電脳空間マップ）

```
[設定 -2,+2]
          ↖
          [端末 -1,+1]            [フォルダ一覧 +1,+1] ↗ [フォルダの中身 +2,+2]
                     ↖           ↗
                       [概要 0,0]
                           ↓
                       [アプリ 0,-1]
```

- 地図を引っ張るようにスワイプして移動します（指を右下へ動かすと、左上のノードへ移動）
- 画面の端にある ↖ ↗ ↓ のリンクをタップしても移動できます
- 戻るキーで一つ親のノードへ戻ります
- PC での確認時はキーボードで移動できます: 矢印キー / Q=↖ E=↗ Z=↙ C=↘

## 操作

- 左上 CONSOLE タップ / 画面左端から右へスワイプ → ルートメニュー
- 時計の時刻タップ → 時計アプリ（OnePlus 時計） / 日付タップ → Google カレンダー
- ドックのアプリを長押し →「ドックを並べ替え」→ ドラッグで入れ替え → DONE
- 上部を下にスワイプ → 通知シェード
- アプリ長押し → ドック追加・フォルダ追加・アプリ情報・アンインストール
- フォルダ長押し → 名前変更・削除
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

1. ✅ 殻・WebView・アプリ一覧/起動・端末情報・ルートメニュー・脱出経路
2. 背景/パネルの 3D 演出の強化
3. カレンダー（CalendarContract）・通知（NotificationListenerService）
4. AI チャット（Claude / Gemini API）
5. Google サービス（OAuth: Gmail / Tasks / Drive）

## 将来ネイティブ（Compose + AGSL）に移す場合

- `bridge.js` の `Bridge` API 一覧がそのまま「ネイティブ版で必要な機能一覧」になります
- `LauncherBridge.kt` のデータ取得部分（アプリ一覧・端末情報など）はそのまま流用可能
- `bg.js` の GLSL はほぼそのまま AGSL（RuntimeShader）に移植可能
- CSS の色・フォント・寸法（`:root` の変数）がデザイントークンになります
