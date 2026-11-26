/*
 * ネイティブとの境界レイヤー。
 * UI は必ずここ経由でデータを取る → PC ブラウザではモック、端末では AndroidBridge。
 * 将来ネイティブ(Compose)に移行する時も「この API 一覧 = 必要な機能一覧」になる。
 */
(function () {
  const NB = window.AndroidBridge || null;
  const IS_NATIVE = !!NB;

  // ---------------- ネイティブ → JS イベント ----------------
  const listeners = {};
  window.NativeEvents = {
    on(type, fn) { (listeners[type] ||= []).push(fn); },
    emit(type, data) { (listeners[type] || []).forEach((fn) => { try { fn(data); } catch (e) { console.error(e); } }); },
  };

  const parse = (s, fb) => { try { return s == null ? fb : JSON.parse(s); } catch { return fb; } };

  // ---------------- モック（PC ブラウザ確認用） ----------------
  // PC 確認用のピン留めショートカット
  const MOCK_APPS_EXTRA = [
    { pkg: 'org.mozilla.firefox', cls: 'sc_bW9jazE', label: 'Zenn', category: 'LINK', shortcut: true, system: false, installed: 0 },
  ];
  const MOCK_APPS = [
    ['Chrome', 'com.android.chrome', 'APP'], ['Gmail', 'com.google.android.gm', 'WORK'],
    ['YouTube', 'com.google.android.youtube', 'VIDEO'], ['マップ', 'com.google.android.apps.maps', 'MAPS'],
    ['カメラ', 'com.google.android.GoogleCamera', 'IMAGE'], ['フォト', 'com.google.android.apps.photos', 'IMAGE'],
    ['カレンダー', 'com.google.android.calendar', 'WORK'], ['ドライブ', 'com.google.android.apps.docs', 'WORK'],
    ['Discord', 'com.discord', 'SOCIAL'], ['LINE', 'jp.naver.line.android', 'SOCIAL'], ['X', 'com.twitter.android', 'SOCIAL'],
    ['Spotify', 'com.spotify.music', 'AUDIO'], ['YouTube Music', 'com.google.android.apps.youtube.music', 'AUDIO'],
    ['Claude', 'com.anthropic.claude', 'WORK'], ['Gemini', 'com.google.android.apps.bard', 'WORK'],
    ['設定', 'com.android.settings', 'APP'], ['時計', 'com.google.android.deskclock', 'APP'],
    ['電卓', 'com.google.android.calculator', 'APP'], ['ファイル', 'com.google.android.apps.nbu.files', 'APP'],
    ['Play ストア', 'com.android.vending', 'APP'], ['メッセージ', 'com.google.android.apps.messaging', 'SOCIAL'],
    ['電話', 'com.google.android.dialer', 'SOCIAL'], ['連絡帳', 'com.google.android.contacts', 'SOCIAL'],
    ['Keep メモ', 'com.google.android.keep', 'WORK'], ['翻訳', 'com.google.android.apps.translate', 'WORK'],
    ['Steam', 'com.valvesoftware.android.steam.community', 'GAME'], ['VRChat', 'com.vrchat.mobile', 'GAME'],
    ['原神', 'com.miHoYo.GenshinImpact', 'GAME'], ['Amazon', 'com.amazon.mShop.android.shopping', 'APP'],
    ['Slack', 'com.Slack', 'WORK'], ['Notion', 'notion.id', 'WORK'], ['GitHub', 'com.github.android', 'WORK'],
    ['Netflix', 'com.netflix.mediaclient', 'VIDEO'], ['Kindle', 'com.amazon.kindle', 'NEWS'],
    ['天気', 'com.google.android.apps.weather', 'APP'], ['PayPay', 'jp.ne.paypay.android.app', 'APP'],
    ['Suica', 'com.mobilesuica', 'APP'], ['Fit', 'com.google.android.apps.fitness', 'APP'],
    ['Home', 'com.google.android.apps.chromecast.app', 'APP'], ['ウォレット', 'com.google.android.apps.walletnfcrel', 'APP'],
  ].map(([label, pkg, category], i) => ({ label, pkg, cls: pkg + '.Main', category, system: i % 5 === 0, installed: Date.now() - i * 86400000 * 7 }));

  function mockIcon(app) {
    let h = 0; for (const c of app.pkg) h = (h * 31 + c.charCodeAt(0)) >>> 0;
    const hues = [160, 175, 8, 200, 0, 140];
    const hue = hues[h % hues.length];
    const dark = h % 3 === 0;
    const bg = dark ? `hsl(${hue} 15% 18%)` : `hsl(${hue} 45% ${hue === 8 || hue === 0 ? 55 : 72}%)`;
    const fg = dark ? '#bfe9db' : '#0d1716';
    const ch = [...app.label][0];
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" rx="12" fill="${bg}"/><text x="24" y="32" font-family="sans-serif" font-weight="900" font-size="22" text-anchor="middle" fill="${fg}">${ch}</text></svg>`;
    return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
  }

  const mockStart = Date.now() - 3600e3 * 52;
  let mockBattery = 76;
  const _now = Date.now();
  let mockNotifs = [
    { key: 'n1', pkg: 'com.discord', app: 'Discord', title: '#general', text: 'akira: 今日どうする？ 夜ならいけるよ', time: _now - 2 * 60e3 },
    { key: 'n2', pkg: 'com.google.android.gm', app: 'Gmail', title: 'お届け予定のお知らせ', text: 'ご注文の商品は明日到着予定です', time: _now - 15 * 60e3 },
    { key: 'n3', pkg: 'com.twitter.android', app: 'X', title: '', text: '○○さんがあなたのポストをいいねしました', time: _now - 62 * 60e3 },
    { key: 'n4', pkg: 'com.discord', app: 'Discord', title: '#dev', text: 'bot: build passed (main)', time: _now - 3 * 3600e3 },
    { key: 'n5', pkg: 'jp.naver.line.android', app: 'LINE', title: '家族', text: 'スタンプを送信しました', time: _now - 26 * 3600e3 },
  ];
  let mockRx = 0, mockTx = 0;
  function mockDevice() {
    const t = Date.now() / 1000;
    return {
      model: 'Google Pixel 10 Pro (MOCK)', device: 'mock', android: '17', sdk: 37, patch: '2026-11-05',
      cores: 8, abi: 'arm64-v8a', uptimeMs: Date.now() - mockStart,
      ram: { total: 16e9, avail: 6.1e9 + Math.sin(t / 3) * 4e8, low: false },
      storage: { total: 256e9, avail: 98.4e9 },
      battery: { level: mockBattery, charging: false, plugged: 'NONE', temp: 31.4 + Math.sin(t / 7), voltage: 4012 },
      network: { type: 'WIFI', level: 3, rssi: -58, validated: true, downKbps: 286000, upKbps: 48000, metered: false },
      traffic: { rx: 8.2e9 + t * 2e4, tx: 1.1e9 + t * 4e3 },
      screen: { w: 1280, h: 2856, dpi: 480 },
    };
  }

  const mockToast = (msg) => window.UI && UI.toast(`[MOCK] ${msg}`);

  // ---------------- 公開 API ----------------
  window.Bridge = {
    isNative: IS_NATIVE,

    getApps() {
      return IS_NATIVE ? parse(NB.getApps(), []) : MOCK_APPS.concat(MOCK_APPS_EXTRA);
    },
    iconUrl(app) {
      return IS_NATIVE
        ? `/icon/${encodeURIComponent(app.pkg)}/${encodeURIComponent(app.cls)}`
        : mockIcon(app);
    },
    launchApp(app) {
      if (IS_NATIVE) return NB.launchApp(app.pkg, app.cls);
      mockToast(`launch ${app.pkg}`); return true;
    },
    /** ピン留めショートカットを外す */
    unpinShortcut(app) {
      if (IS_NATIVE) return NB.unpinShortcut(app.pkg, app.cls);
      const i = MOCK_APPS_EXTRA.findIndex((x) => x.cls === app.cls); if (i >= 0) MOCK_APPS_EXTRA.splice(i, 1); return true;
    },
    openAppInfo(app) { IS_NATIVE ? NB.openAppInfo(app.pkg) : mockToast(`app info ${app.pkg}`); },
    uninstallApp(app) { IS_NATIVE ? NB.uninstallApp(app.pkg) : mockToast(`uninstall ${app.pkg}`); },
    openSettings(key) { IS_NATIVE ? NB.openSettings(key) : mockToast(`settings:${key}`); },
    expandNotifications() { IS_NATIVE ? NB.expandNotifications() : mockToast('notification shade'); },
    openUrl(url) { IS_NATIVE ? NB.openUrl(url) : window.open(url, '_blank'); },

    // 脱出経路
    openSafeMode() { IS_NATIVE ? NB.openSafeMode() : mockToast('SAFE MODE (native screen)'); },
    openHomeSettings() { IS_NATIVE ? NB.openHomeSettings() : mockToast('home app settings'); },
    reload() { IS_NATIVE ? NB.reload() : location.reload(); },
    /** UI 切替（ネイティブ版 Compose UI へ） */
    setUiMode(mode) { IS_NATIVE && NB.setUiMode ? NB.setUiMode(mode) : mockToast(`ui:${mode}`); },

    ready() { IS_NATIVE && NB.ready(); },
    // 時計 → OnePlus 時計（無ければ他の時計 → アラーム画面）、日付 → Google カレンダー
    openClock() {
      if (!IS_NATIVE) return mockToast('clock: com.oneplus.deskclock');
      for (const p of ['com.oneplus.deskclock', 'com.google.android.deskclock', 'com.android.deskclock']) if (NB.launchPackage(p)) return;
      NB.openAlarms();
    },
    openCalendar() {
      if (!IS_NATIVE) return mockToast('calendar: com.google.android.calendar');
      for (const p of ['com.google.android.calendar', 'com.oneplus.calendar']) if (NB.launchPackage(p)) return;
      NB.openCalendarView();
    },
    // ステータスバー/ナビバーのアイコン色と下地色をテーマに合わせる
    setTheme(name) { IS_NATIVE && NB.setTheme && NB.setTheme(name); },
    haptic(kind = 'tick') { IS_NATIVE ? NB.haptic(kind) : (navigator.vibrate && navigator.vibrate(kind === 'long' ? 30 : 6)); },
    log(m) { IS_NATIVE ? NB.log(String(m)) : console.log('[ui]', m); },

    // ---- 位置情報ランチャー ----
    /** 現在地を 1 回取得。結果は NativeEvents 'location' で届く */
    fetchLocation() {
      if (IS_NATIVE) return NB.fetchLocation();
      NativeEvents.emit('location', { state: 'locating' });
      setTimeout(() => NativeEvents.emit('location', {
        state: 'ok', lat: 35.68124 + (Math.random() - .5) * 0.0004, lng: 139.76712 + (Math.random() - .5) * 0.0004,
        acc: 18, time: Date.now(), provider: 'mock', stale: false,
      }), 900);
    },
    faviconUrl(place) {
      if (IS_NATIVE) return `/fav/${encodeURIComponent(place.id)}`;
      try { return `https://www.google.com/s2/favicons?domain=${new URL(place.url).host}&sz=128`; } catch { return ''; }
    },
    fetchFavicon(id, url) {
      if (IS_NATIVE) return NB.fetchFavicon(id, url);
      setTimeout(() => NativeEvents.emit('favicon', { id, ok: true }), 300);
    },
    deleteFavicon(id) { IS_NATIVE && NB.deleteFavicon(id); },

    getDeviceInfo() { return IS_NATIVE ? parse(NB.getDeviceInfo(), {}) : mockDevice(); },
    // ---- 通知 ----
    getNotifications() {
      if (IS_NATIVE) return parse(NB.getNotifications(), { access: false, list: [] });
      return { access: true, connected: true, list: mockNotifs };
    },
    openNotification(key) {
      if (IS_NATIVE) return NB.openNotification(key);
      const n = mockNotifs.find((x) => x.key === key); if (n) n.active = false; setTimeout(() => NativeEvents.emit('notifs', {}), 100); return true;
    },
    dismissNotification(key) {
      if (IS_NATIVE) return NB.dismissNotification(key);
      mockNotifs = mockNotifs.filter((n) => n.key !== key); setTimeout(() => NativeEvents.emit('notifs', {}), 100);
    },
    dismissAllNotifications() {
      if (IS_NATIVE) return NB.dismissAllNotifications();
      mockNotifs = []; setTimeout(() => NativeEvents.emit('notifs', {}), 100);
    },
    openNotificationAccess() { return IS_NATIVE ? NB.openNotificationAccess() : true; },
    /** 通信の種類・品質と累計通信量（速度は呼び出し側で差分から計算） */
    getNetInfo() {
      if (IS_NATIVE) return parse(NB.getNetInfo(), {});
      mockRx += Math.random() * 400e3; mockTx += Math.random() * 40e3;
      return { network: mockDevice().network, rx: mockRx, tx: mockTx, t: performance.now() };
    },

    getPref(key, fallback) {
      const raw = IS_NATIVE ? NB.getPref(key) : (() => { try { return localStorage.getItem('console.' + key); } catch { return null; } })();
      return parse(raw, fallback);
    },
    setPref(key, value) {
      const s = JSON.stringify(value);
      if (IS_NATIVE) NB.setPref(key, s);
      else try { localStorage.setItem('console.' + key, s); } catch {}
    },
  };

  // PC では端末イベントを擬似発火
  if (!IS_NATIVE) {
    setInterval(() => {
      mockBattery = Math.max(5, mockBattery - 1);
      NativeEvents.emit('battery', mockDevice().battery);
    }, 45000);
    document.addEventListener('visibilitychange', () => NativeEvents.emit('visibility', { visible: !document.hidden }));
  }
})();
