/* Console Launcher — UI 本体（素の JS、ビルド不要） */
(function () {
  'use strict';
  const $ = (s, r = document) => r.querySelector(s);
  const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const pad = (n, w = 2) => String(n).padStart(w, '0');
  const keyOf = (a) => a.pkg + '/' + a.cls;
  const GB = (b) => (b / 1e9).toFixed(b >= 1e11 ? 0 : 1);

  const SCREENS = [
    { id: 'overview', en: 'OVERVIEW', jp: '概要', sub: 'STATUS · RECENT · LINKS' },
    { id: 'apps', en: 'APPS', jp: 'アプリ', sub: 'ALL INSTALLED ACTIVITIES' },
    { id: 'folders', en: 'FOLDERS', jp: 'フォルダ', sub: 'STACKED COLLECTIONS' },
    { id: 'device', en: 'DEVICE', jp: '端末', sub: 'TELEMETRY · HARDWARE' },
    { id: 'settings', en: 'SETTINGS', jp: '設定', sub: 'SYSTEM LINKS · LAUNCHER CONFIG' },
  ];

  const S = {
    screen: 'overview',
    apps: [], byKey: new Map(),
    folders: [], dock: [], recent: [],
    filter: 'ALL', query: '', openFolder: null,
    device: null, events: [],
    fx: 'mid', haptics: true, theme: 'cyber',
  };

  function applyTheme(name, { animate } = {}) {
    S.theme = name;
    document.documentElement.dataset.theme = name;
    BG.setTheme(name);
    Bridge.setTheme(name);
    if (animate) playWarp(1);
  }

  // ---------------------------------------------------------------- 永続化
  function load() {
    S.folders = Bridge.getPref('folders', null);
    S.dock = Bridge.getPref('dock', null);
    S.recent = Bridge.getPref('recent', []);
    S.fx = Bridge.getPref('fx', 'mid');
    S.haptics = Bridge.getPref('haptics', true);
    S.theme = Bridge.getPref('theme', 'cyber');
  }
  const save = (k) => Bridge.setPref(k, S[k]);

  // ---------------------------------------------------------------- イベントログ
  function logEv(type, detail = '') {
    const d = new Date();
    const t = `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
    S.events.unshift({ t, type, detail });
    S.events.length = Math.min(S.events.length, 40);
    $('#tick').textContent = `${t} ${type} ${detail}`.trim() + '   ' + S.events.slice(1, 4).map((e) => `${e.t} ${e.type}`).join('  ');
    if (document.body.classList.contains('menu-open')) renderMenuEvents();
  }

  function haptic(k) { if (S.haptics) Bridge.haptic(k); }

  function toast(msg) {
    const el = $('#toast');
    el.textContent = msg; el.classList.add('show');
    clearTimeout(toast._t); toast._t = setTimeout(() => el.classList.remove('show'), 1800);
  }

  // ---------------------------------------------------------------- 長押し
  function press(el, onTap, onLong) {
    let timer = 0, sx = 0, sy = 0, fired = false;
    el.addEventListener('pointerdown', (e) => {
      fired = false; sx = e.clientX; sy = e.clientY;
      if (onLong) timer = setTimeout(() => { fired = true; haptic('long'); onLong(e); }, 430);
    });
    const cancel = () => clearTimeout(timer);
    el.addEventListener('pointermove', (e) => { if (Math.hypot(e.clientX - sx, e.clientY - sy) > 10) cancel(); });
    el.addEventListener('pointerup', cancel);
    el.addEventListener('pointercancel', cancel);
    el.addEventListener('contextmenu', (e) => e.preventDefault());
    el.addEventListener('click', (e) => { if (fired) { e.preventDefault(); return; } onTap && onTap(e); });
  }

  // ---------------------------------------------------------------- アプリ
  function loadApps() {
    const list = Bridge.getApps();
    list.sort((a, b) => a.label.localeCompare(b.label, 'ja'));
    S.apps = list;
    S.byKey = new Map(list.map((a) => [keyOf(a), a]));
    $('#mApps').textContent = list.length;

    // 初回: ドックとフォルダを自動で用意
    if (!S.dock) {
      const want = ['chrome', 'gm', 'camera', 'maps', 'discord', 'line'];
      S.dock = [];
      for (const w of want) {
        const a = list.find((x) => x.pkg.toLowerCase().includes(w) && !S.dock.includes(keyOf(x)));
        if (a && S.dock.length < 5) S.dock.push(keyOf(a));
      }
      save('dock');
    }
    if (!S.folders) {
      const g = {};
      for (const a of list) {
        const c = a.pkg.startsWith('com.google.') ? 'GOOGLE' : a.category;
        if (c === 'APP') continue;
        (g[c] ||= []).push(keyOf(a));
      }
      S.folders = Object.entries(g).filter(([, v]) => v.length >= 2)
        .map(([name, apps], i) => ({ id: 'f' + Date.now().toString(36) + i, name, apps }));
      save('folders');
    }
    // アンインストール済みを掃除
    const alive = (k) => S.byKey.has(k);
    S.dock = S.dock.filter(alive);
    S.recent = S.recent.filter(alive);
    S.folders.forEach((f) => (f.apps = f.apps.filter(alive)));
  }

  function launch(app) {
    if (!app) return;
    haptic('confirm');
    logEv('APP_LAUNCH', app.pkg);
    S.recent = [keyOf(app), ...S.recent.filter((k) => k !== keyOf(app))].slice(0, 12);
    save('recent');
    $('#rmLast').textContent = 'LAST — ' + app.label;
    document.body.classList.add('launching');
    setTimeout(() => {
      const ok = Bridge.launchApp(app);
      if (!ok) { toast('起動できませんでした'); logEv('LAUNCH_FAIL', app.pkg); }
      setTimeout(() => document.body.classList.remove('launching'), Bridge.isNative ? 900 : 350);
    }, 160);
  }

  const icon = (a) => `<img src="${esc(Bridge.iconUrl(a))}" loading="lazy" decoding="async" alt="">`;
  const icoBtn = (a) => `<button class="ico-btn" data-k="${esc(keyOf(a))}">${icon(a)}<span>${esc(a.label)}</span></button>`;

  function bindAppButtons(root) {
    root.querySelectorAll('[data-k]').forEach((el) => {
      const a = S.byKey.get(el.dataset.k);
      press(el, () => launch(a), () => appSheet(a));
    });
  }

  // ---------------------------------------------------------------- シート
  function openSheet({ title, sub = '', img = '', body }) {
    $('#shTitle').textContent = title;
    $('#shSub').textContent = sub;
    $('#shIcon').src = img;
    const b = $('#shBody');
    b.innerHTML = '';
    body(b);
    $('#sheet').classList.remove('hidden');
  }
  function closeSheet() { $('#sheet').classList.add('hidden'); }
  function act(parent, label, sub, fn, cls = '') {
    const btn = document.createElement('button');
    btn.className = 'act ' + cls;
    btn.innerHTML = `<span>${esc(label)}</span><small>${esc(sub)}</small>`;
    btn.onclick = () => { haptic(); fn(); };
    parent.appendChild(btn);
    return btn;
  }

  function appSheet(a) {
    const k = keyOf(a);
    const inDock = S.dock.includes(k);
    openSheet({
      title: a.label, sub: a.pkg, img: Bridge.iconUrl(a),
      body: (b) => {
        act(b, '起動', 'LAUNCH', () => { closeSheet(); launch(a); });
        act(b, inDock ? 'ドックから外す' : 'ドックに追加', inDock ? 'UNDOCK' : `DOCK ${S.dock.length}/5`, () => {
          if (inDock) S.dock = S.dock.filter((x) => x !== k);
          else if (S.dock.length >= 5) { toast('ドックは5個まで'); return; }
          else S.dock.push(k);
          save('dock'); renderDock(); closeSheet(); logEv(inDock ? 'UNDOCK' : 'DOCK', a.pkg);
        });
        act(b, 'フォルダに追加 / 移動', 'STACK', () => folderPicker(a));
        act(b, 'アプリ情報', 'APP INFO', () => { closeSheet(); Bridge.openAppInfo(a); });
        act(b, 'アンインストール', 'UNINSTALL', () => { closeSheet(); Bridge.uninstallApp(a); }, 'red');
      },
    });
  }

  function folderPicker(a) {
    const k = keyOf(a);
    openSheet({
      title: 'フォルダを選択', sub: a.label, img: Bridge.iconUrl(a),
      body: (b) => {
        S.folders.forEach((f) => {
          const has = f.apps.includes(k);
          act(b, (has ? '✓ ' : '') + f.name, has ? 'REMOVE' : `${f.apps.length} APPS`, () => {
            f.apps = has ? f.apps.filter((x) => x !== k) : [...f.apps, k];
            save('folders'); closeSheet(); render(); logEv(has ? 'STACK_OUT' : 'STACK_IN', `${f.name}`);
          });
        });
        act(b, '＋ 新しいフォルダ', 'NEW', () => newFolder((f) => { f.apps.push(k); save('folders'); render(); }));
      },
    });
  }

  function newFolder(after) {
    openSheet({
      title: '新しいフォルダ', sub: 'NEW STACK',
      body: (b) => {
        const inp = document.createElement('input');
        inp.placeholder = 'フォルダ名'; inp.maxLength = 24;
        b.appendChild(inp);
        act(b, '作成', 'CREATE', () => {
          const name = inp.value.trim() || `STACK ${S.folders.length + 1}`;
          const f = { id: 'f' + Date.now().toString(36), name, apps: [] };
          S.folders.push(f); save('folders'); closeSheet(); logEv('STACK_NEW', name);
          after ? after(f) : render();
        });
        setTimeout(() => inp.focus(), 50);
      },
    });
  }

  function folderSheet(f) {
    openSheet({
      title: f.name, sub: `STACK · ${f.apps.length} APPS`,
      body: (b) => {
        act(b, '名前を変更', 'RENAME', () => {
          openSheet({
            title: '名前を変更', sub: f.name, body: (b2) => {
              const inp = document.createElement('input'); inp.value = f.name; inp.maxLength = 24; b2.appendChild(inp);
              act(b2, '保存', 'SAVE', () => { f.name = inp.value.trim() || f.name; save('folders'); closeSheet(); render(); });
              setTimeout(() => inp.focus(), 50);
            },
          });
        });
        act(b, 'フォルダを削除（アプリは消えません）', 'DELETE', () => {
          S.folders = S.folders.filter((x) => x !== f); save('folders'); closeSheet(); render(); logEv('STACK_DEL', f.name);
        }, 'red');
      },
    });
  }

  // ---------------------------------------------------------------- 画面描画
  function setTitle(i) {
    const sc = SCREENS[i];
    $('#tNum').textContent = pad(i + 1);
    $('#tTag').textContent = sc.en;
    $('#tJp').textContent = sc.jp;
    $('#tSub').textContent = `SCREEN ${pad(i + 1)} / ${pad(SCREENS.length)} — ${sc.sub}`;
    $('#pager').innerHTML = SCREENS.map((_, j) => `<i class="${j === i ? 'on' : ''}"></i>`).join('');
    const t = $('#title');
    t.classList.remove('glitch'); void t.offsetWidth; t.classList.add('glitch');
  }

  const screenIndex = (id = S.screen) => SCREENS.findIndex((s) => s.id === id);

  function go(id, { silent, dir, fromPx = 0 } = {}) {
    const i = screenIndex(id);
    if (i < 0) return;
    const prev = screenIndex();
    const changed = S.screen !== id;
    const animate = changed && !silent;
    if (dir == null) dir = i >= prev ? 1 : -1;
    if (animate) spawnGhost(dir, fromPx);
    S.screen = id;
    document.body.dataset.screen = id;
    if (animate) { haptic(); logEv('SCREEN', SCREENS[i].en); }
    setTitle(i);
    render({ warp: animate, dir });
    $('#screen').scrollTop = 0;
    renderMenuItems();
  }

  // 旧画面のスナップショットを複製して「裂けて消える」アニメを再生
  function spawnGhost(dir, fromPx) {
    const scr = $('#screen');
    const g = scr.cloneNode(true);
    g.removeAttribute('id');
    g.querySelectorAll('[id]').forEach((n) => n.removeAttribute('id'));
    g.className = 'ghost out';
    g.removeAttribute('style');
    g.style.setProperty('--dir', dir);
    g.style.setProperty('--from', fromPx + 'px');
    $('#stage').appendChild(g);
    g.scrollTop = scr.scrollTop;
    const kill = () => g.remove();
    g.addEventListener('animationend', kill, { once: true });
    setTimeout(kill, 600);
  }

  // 走査線・グリッド・アクセスログの演出
  function playWarp(dir) {
    const w = $('#warp');
    const sc = SCREENS[screenIndex()];
    const hex = () => Math.floor(Math.random() * 0xffff).toString(16).toUpperCase().padStart(4, '0');
    const pct = 40 + Math.floor(Math.random() * 60);
    $('#warpCode').textContent =
      `>> JACK-IN  ${pad(screenIndex() + 1)}:${sc.en}\n` +
      `>> ROUTE 0x${hex()}:${hex()} ⇢ ${dir > 0 ? 'NEXT' : 'PREV'}\n` +
      `>> SYNC ${'█'.repeat(Math.round(pct / 10))}${'░'.repeat(10 - Math.round(pct / 10))} ${pct}%`;
    w.style.setProperty('--dir', dir);
    w.classList.remove('on'); void w.offsetWidth; w.classList.add('on');
  }

  function render({ warp = false, dir = 1 } = {}) {
    const el = $('#screen');
    el.className = '';
    el.removeAttribute('style');
    ({ overview: rOverview, apps: rApps, folders: rFolders, device: rDevice, settings: rSettings })[S.screen](el);
    void el.offsetWidth;
    el.classList.add('stagger');
    [...el.children].forEach((c, i) => (c.style.animationDelay = `${(warp ? 120 : 0) + Math.min(i, 14) * 28}ms`));
    if (warp) {
      el.style.setProperty('--dir', dir);
      el.classList.add('warp-in');
      playWarp(dir);
    }
  }

  // ---- 01 概要
  function rOverview(el) {
    const d = S.device || {};
    const bat = d.battery || {}, ram = d.ram || {}, st = d.storage || {}, net = d.network || {};
    const ramUsed = ram.total ? 1 - ram.avail / ram.total : 0;
    const stUsed = st.total ? 1 - st.avail / st.total : 0;
    const up = d.uptimeMs || 0;
    const recent = S.recent.map((k) => S.byKey.get(k)).filter(Boolean).slice(0, 10);

    el.innerHTML = `
      <div class="tiles">
        <div class="tile panel dark" id="tBat">
          <div class="k"><span>BATTERY</span><span>${bat.charging ? '⚡ ' + esc(bat.plugged) : esc((bat.temp ?? 0).toFixed?.(1) ?? '')+'°C'}</span></div>
          <div class="v">${bat.level ?? '--'}<small>%</small></div>
          <div class="meter"><i style="width:${bat.level || 0}%"></i></div>
        </div>
        <div class="tile panel">
          <div class="k"><span>MEMORY</span><span>${GB(ram.total || 0)}G</span></div>
          <div class="v">${Math.round(ramUsed * 100)}<small>% USED</small></div>
          <div class="meter"><i class="${ramUsed > .85 ? 'warn' : ''}" style="width:${ramUsed * 100}%"></i></div>
        </div>
        <div class="tile panel">
          <div class="k"><span>STORAGE</span><span>${GB(st.avail || 0)}G FREE</span></div>
          <div class="v">${Math.round(stUsed * 100)}<small>%</small></div>
          <div class="meter"><i class="${stUsed > .9 ? 'warn' : ''}" style="width:${stUsed * 100}%"></i></div>
        </div>
        <div class="tile panel">
          <div class="k"><span>UPTIME</span><span>${esc(net.type || '')}</span></div>
          <div class="v">${Math.floor(up / 3600e3)}<small>h</small>${pad(Math.floor(up / 60e3) % 60)}<small>m</small></div>
          <div class="meter"><i style="width:${Math.min(100, up / 3600e3 / 72 * 100)}%"></i></div>
        </div>
      </div>

      <div class="sec-h">RECENT <small>最近起動</small></div>
      <div class="strip">${recent.length ? recent.map(icoBtn).join('') : '<span class="pkg" style="font-size:10px;color:var(--muted);padding:8px 0">まだ履歴がありません — APPS から起動するとここに並びます</span>'}</div>

      <div class="sec-h">LINKS <small>今後つなぐ予定</small></div>
      <div class="future"><div><b>CALENDAR</b><p>Google カレンダーの予定（端末のカレンダーから読み込み）</p></div><span class="chip line">PHASE 3</span></div>
      <div style="height:6px"></div>
      <div class="future"><div><b>NOTIFY</b><p>通知・未読数（Gmail / Discord など）</p></div><span class="chip line">PHASE 3</span></div>
      <div style="height:6px"></div>
      <div class="future"><div><b>AI LINK</b><p>AI チャット（Claude / Gemini API）</p></div><span class="chip red">PHASE 4</span></div>
    `;
    bindAppButtons(el);
  }

  // ---- 02 アプリ
  function rApps(el) {
    const cats = ['ALL', ...new Set(S.apps.map((a) => a.category))];
    el.innerHTML = `
      <div class="search"><span class="no">02</span><input id="q" type="search" placeholder="アプリを検索" value="${esc(S.query)}" autocomplete="off"><span class="count" id="qc"></span></div>
      <div class="filters">${cats.map((c) => `<button data-c="${c}" class="${c === S.filter ? 'on' : ''}">${c}</button>`).join('')}</div>
      <div class="rows" id="appRows"></div>`;
    const q = $('#q', el);
    q.addEventListener('input', () => { S.query = q.value; fillRows(); });
    el.querySelectorAll('.filters button').forEach((b) => b.onclick = () => {
      S.filter = b.dataset.c; haptic();
      el.querySelectorAll('.filters button').forEach((x) => x.classList.toggle('on', x === b));
      fillRows();
    });
    fillRows();

    function fillRows() {
      const qq = S.query.trim().toLowerCase();
      const list = S.apps.filter((a) => (S.filter === 'ALL' || a.category === S.filter) &&
        (!qq || a.label.toLowerCase().includes(qq) || a.pkg.toLowerCase().includes(qq)));
      $('#qc', el).textContent = `${list.length}/${S.apps.length}`;
      const box = $('#appRows', el);
      box.innerHTML = list.map((a, i) => `
        <button class="row" data-k="${esc(keyOf(a))}">
          <span class="lab"><b>${esc(a.category)}</b><small>${pad(i + 1, 3)} · ${a.system ? 'SYS' : 'USR'}</small></span>
          <span class="body">${icon(a)}<span class="txt"><div class="name">${esc(a.label)}</div><div class="pkg">${esc(a.pkg)}</div></span><span class="arrow">▶</span></span>
        </button>`).join('');
      bindAppButtons(box);
    }
  }

  // ---- 03 フォルダ
  function rFolders(el) {
    el.innerHTML = `
      <div class="cards" id="cards"></div>
      <div style="margin-top:12px;display:flex;gap:6px">
        <button class="btn-line" id="fNew">＋ NEW STACK</button>
      </div>
      <p style="font-size:10px;color:var(--muted);margin:10px 2px">アプリを長押し → 「フォルダに追加」で入れられます。フォルダを長押しで名前変更・削除。</p>`;
    const box = $('#cards', el);
    S.folders.forEach((f, i) => {
      const apps = f.apps.map((k) => S.byKey.get(k)).filter(Boolean);
      const open = S.openFolder === f.id;
      const wrap = document.createElement('div');
      wrap.innerHTML = `
        <button class="fcard ${open ? 'open' : ''}">
          <span class="num">${pad(i + 1)}</span>
          <span class="inner">
            <span class="meta"><span>STACK ${pad(i + 1)}</span><span>${apps.length} APPS</span>${open ? '<span class="chip red">OPEN</span>' : ''}</span>
            <div class="name">${esc(f.name)}</div>
            <span class="mini">${apps.slice(0, 7).map(icon).join('')}</span>
          </span>
        </button>
        ${open ? `<div class="fgrid">${apps.map(icoBtn).join('') || '<span style="grid-column:1/-1;font-size:10px;color:var(--muted)">空のフォルダ</span>'}</div>` : ''}`;
      press(wrap.querySelector('.fcard'), () => { haptic(); S.openFolder = open ? null : f.id; render(); }, () => folderSheet(f));
      if (open) bindAppButtons(wrap.querySelector('.fgrid'));
      box.appendChild(wrap);
    });
    $('#fNew', el).onclick = () => newFolder();
  }

  // ---- 04 端末
  function rDevice(el) {
    const d = S.device || {};
    const bat = d.battery || {}, ram = d.ram || {}, st = d.storage || {}, net = d.network || {}, tr = d.traffic || {}, sc = d.screen || {};
    const pct = (x) => Math.max(0, Math.min(100, x * 100));
    const up = d.uptimeMs || 0;
    el.innerHTML = `
      <div class="lanes panel">
        ${lane('電池', 'BATTERY', bat.level / 100, `${bat.level ?? '--'}%`, bat.level < 20 ? 'red' : 'mint')}
        ${lane('メモリ', 'RAM', 1 - ram.avail / ram.total, `${GB(ram.total - ram.avail)}G`)}
        ${lane('容量', 'STORAGE', 1 - st.avail / st.total, `${GB(st.total - st.avail)}G`)}
        ${lane('温度', 'THERMAL', ((bat.temp || 0) - 20) / 25, `${(bat.temp || 0).toFixed(1)}°`, bat.temp > 40 ? 'red' : '')}
        ${lane('回線', 'LINK', Math.min(1, (net.downKbps || 0) / 500000), `${Math.round((net.downKbps || 0) / 1000)}M`, 'mint')}
      </div>
      <div class="sec-h">HARDWARE <small>端末</small></div>
      <table class="spec">
        <tr><th>MODEL</th><td>${esc(d.model)}</td></tr>
        <tr><th>ANDROID</th><td>${esc(d.android)} (SDK ${esc(d.sdk)})</td></tr>
        <tr><th>PATCH</th><td>${esc(d.patch)}</td></tr>
        <tr><th>CPU</th><td>${esc(d.cores)} cores · ${esc(d.abi)}</td></tr>
        <tr><th>DISPLAY</th><td>${esc(sc.w)}×${esc(sc.h)} @ ${esc(sc.dpi)}dpi</td></tr>
        <tr><th>UPTIME</th><td>${Math.floor(up / 86400e3)}d ${pad(Math.floor(up / 3600e3) % 24)}:${pad(Math.floor(up / 60e3) % 60)}</td></tr>
      </table>
      <div class="sec-h">POWER / NETWORK <small>電源・通信</small></div>
      <table class="spec">
        <tr><th>CHARGE</th><td>${bat.charging ? 'CHARGING · ' + esc(bat.plugged) : 'DISCHARGING'}</td></tr>
        <tr><th>VOLTAGE</th><td>${esc(bat.voltage)} mV</td></tr>
        <tr><th>NETWORK</th><td>${esc(net.type)} ${net.metered ? '(従量)' : ''}</td></tr>
        <tr><th>BANDWIDTH</th><td>↓${Math.round((net.downKbps || 0) / 1000)} / ↑${Math.round((net.upKbps || 0) / 1000)} Mbps</td></tr>
        <tr><th>TRAFFIC</th><td>RX ${GB(tr.rx || 0)}G · TX ${GB(tr.tx || 0)}G (since boot)</td></tr>
        <tr><th>APPS</th><td>${S.apps.length} launchable</td></tr>
      </table>`;
    function lane(jp, en, v, txt, cls = '') {
      return `<div class="lane"><span class="k">${jp}<small>${en}</small></span><span class="bar"><i class="${cls}" style="width:${pct(v || 0)}%"></i></span><span class="v">${txt}</span></div>`;
    }
  }

  // ---- 05 設定
  function rSettings(el) {
    const sys = [
      ['wifi', 'WI-FI', 'Wi-Fi'], ['bluetooth', 'BT', 'Bluetooth'], ['display', 'DISPLAY', '画面・明るさ'],
      ['sound', 'SOUND', '音・バイブ'], ['notifications', 'NOTIFY', '通知'], ['battery', 'POWER', '電池'],
      ['storage', 'STORAGE', 'ストレージ'], ['apps', 'APPS', 'アプリ管理'], ['location', 'GPS', '位置情報'],
      ['security', 'SECURE', 'セキュリティ'], ['wallpaper', 'WALL', '壁紙'], ['main', 'ALL', 'すべての設定'],
    ];
    el.innerHTML = `
      <div class="sec-h">LAUNCHER <small>このランチャー</small></div>
      <div class="opt"><div><b>テーマ</b><small>見た目の切り替え</small></div>
        <div class="seg" id="thSeg">${['mint', 'cyber'].map((t) => `<button data-t="${t}" class="${S.theme === t ? 'on' : ''}">${t.toUpperCase()}</button>`).join('')}</div></div>
      <div style="height:6px"></div>
      <div class="opt"><div><b>背景エフェクト</b><small>LOW ほど電池にやさしい</small></div>
        <div class="seg" id="fxSeg">${['high', 'mid', 'low', 'off'].map((q) => `<button data-q="${q}" class="${S.fx === q ? 'on' : ''}">${q.toUpperCase()}</button>`).join('')}</div></div>
      <div style="height:6px"></div>
      <div class="opt"><div><b>触覚フィードバック</b><small>タップ時の振動</small></div>
        <div class="seg" id="hpSeg"><button data-v="1" class="${S.haptics ? 'on' : ''}">ON</button><button data-v="0" class="${!S.haptics ? 'on' : ''}">OFF</button></div></div>

      <div class="sec-h">SYSTEM <small>端末の設定を開く</small></div>
      <div class="rows" id="sysRows">${sys.map(([k, en, jp], i) => `
        <button class="row" data-s="${k}"><span class="lab"><b>${en}</b><small>${pad(i + 1)}</small></span>
        <span class="body"><span class="txt"><div class="name">${jp}</div><div class="pkg">android.settings.${k}</div></span><span class="arrow">↗</span></span></button>`).join('')}</div>

      <div class="sec-h">ESCAPE <small>脱出経路</small></div>
      <div class="rows">
        <button class="row danger" id="sEsc"><span class="lab"><b>RETURN</b><small>SAFE MODE</small></span>
          <span class="body"><span class="txt"><div class="name">普段のランチャーに戻す</div><div class="pkg">ネイティブのセーフモード画面を開く</div></span><span class="arrow">⏻</span></span></button>
        <button class="row" id="sHome"><span class="lab"><b>HOME</b><small>DEFAULT</small></span>
          <span class="body"><span class="txt"><div class="name">既定のホームアプリを変更</div><div class="pkg">android.settings.HOME_SETTINGS</div></span><span class="arrow">↗</span></span></button>
        <button class="row" id="sReload"><span class="lab"><b>RELOAD</b><small>UI</small></span>
          <span class="body"><span class="txt"><div class="name">UI を再読み込み</div><div class="pkg">${Bridge.isNative ? 'NATIVE BRIDGE CONNECTED' : 'BROWSER MOCK MODE'}</div></span><span class="arrow">↻</span></span></button>
      </div>
      <p style="font-size:10px;color:var(--muted);margin:10px 2px">画面左下の小さな「SAFE」タブを長押ししても、いつでもセーフモードに入れます（UI が固まっていても有効）。</p>`;

    el.querySelectorAll('#fxSeg button').forEach((b) => b.onclick = () => {
      S.fx = b.dataset.q; save('fx'); BG.setQuality(S.fx); haptic(); logEv('FX', S.fx.toUpperCase());
      el.querySelectorAll('#fxSeg button').forEach((x) => x.classList.toggle('on', x === b));
    });
    el.querySelectorAll('#thSeg button').forEach((b) => b.onclick = () => {
      if (b.dataset.t === S.theme) return;
      applyTheme(b.dataset.t, { animate: true }); save('theme'); haptic('confirm'); logEv('THEME', S.theme.toUpperCase());
      el.querySelectorAll('#thSeg button').forEach((x) => x.classList.toggle('on', x === b));
    });
    el.querySelectorAll('#hpSeg button').forEach((b) => b.onclick = () => {
      S.haptics = b.dataset.v === '1'; save('haptics'); haptic();
      el.querySelectorAll('#hpSeg button').forEach((x) => x.classList.toggle('on', x === b));
    });
    el.querySelectorAll('#sysRows [data-s]').forEach((b) => press(b, () => { haptic(); logEv('SETTINGS', b.dataset.s); Bridge.openSettings(b.dataset.s); }));
    $('#sEsc', el).onclick = escapeToStock;
    $('#sHome', el).onclick = () => { haptic(); Bridge.openHomeSettings(); };
    $('#sReload', el).onclick = () => Bridge.reload();
  }

  function escapeToStock() {
    haptic('long');
    logEv('ESCAPE', 'SAFE_MODE');
    closeMenu();
    Bridge.openSafeMode();
  }

  // ---------------------------------------------------------------- ドック
  function renderDock() {
    const apps = S.dock.map((k) => S.byKey.get(k)).filter(Boolean);
    const d = $('#dock');
    d.innerHTML = apps.length ? apps.map(icoBtn).join('') : '<span class="empty">長押し → 「ドックに追加」</span>';
    bindAppButtons(d);
  }

  // ---------------------------------------------------------------- ルートメニュー
  function renderMenuItems() {
    $('#rmItems').innerHTML = SCREENS.map((s, i) => `
      <li class="${S.screen === s.id ? 'on' : ''}"><button data-go="${s.id}">${s.en}<span class="jp">${s.jp}</span><span class="n">${pad(i + 1)}</span></button></li>`).join('');
    $('#rmItems').querySelectorAll('[data-go]').forEach((b) => b.onclick = () => { go(b.dataset.go); closeMenu(); });
  }
  function renderMenuEvents() {
    $('#rmEvents').innerHTML = S.events.slice(0, 14).map((e) => `<li><span>${e.t}</span>${esc(e.type)}</li>`).join('');
  }
  function renderMenuStatus() {
    const d = S.device || {};
    const bat = d.battery || {}, ram = d.ram || {}, st = d.storage || {}, net = d.network || {};
    $('#rmOnline').innerHTML = `
      <dt>NET</dt><dd>${esc(net.type || '--')}</dd>
      <dt>BAT</dt><dd>${bat.level ?? '--'}% ${bat.charging ? '⚡' : ''}</dd>
      <dt>RAM</dt><dd>${GB((ram.total || 0) - (ram.avail || 0))} / ${GB(ram.total || 0)} G</dd>
      <dt>APPS</dt><dd>${S.apps.length}</dd>
      <dt>STACKS</dt><dd>${S.folders.length}</dd>`;
    const lane = (k, v, t) => `<div class="lane"><span class="k" style="font-size:10px">${k}</span><span class="bar"><i style="width:${Math.max(0, Math.min(100, v * 100))}%"></i></span><span class="v" style="font-size:9px">${t}</span></div>`;
    $('#rmLanes').innerHTML =
      lane('電池', (bat.level || 0) / 100, (bat.level ?? '--') + '') +
      lane('記憶', ram.total ? 1 - ram.avail / ram.total : 0, ram.total ? Math.round((1 - ram.avail / ram.total) * 100) + '' : '--') +
      lane('容量', st.total ? 1 - st.avail / st.total : 0, st.total ? Math.round((1 - st.avail / st.total) * 100) + '' : '--');
  }
  function openMenu() {
    refreshDevice();
    renderMenuItems(); renderMenuEvents(); renderMenuStatus();
    document.body.classList.add('menu-open'); haptic();
  }
  function closeMenu() { document.body.classList.remove('menu-open'); }

  // ---------------------------------------------------------------- 端末情報・時計
  function refreshDevice() {
    S.device = Bridge.getDeviceInfo();
    const b = S.device.battery || {};
    $('#mBat').textContent = (b.level ?? '--') + (b.charging ? '+' : '');
  }

  const DOW = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];
  function tickClock() {
    const d = new Date();
    $('#dY').textContent = d.getFullYear();
    $('#dMD').textContent = `${pad(d.getMonth() + 1)}/${pad(d.getDate())}`;
    $('#dW').textContent = DOW[d.getDay()];
    $('#dT').textContent = `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
  }

  // ---------------------------------------------------------------- HUD 目盛り
  function buildTicks() {
    const g = $('#ticks');
    let s = '';
    for (let i = 0; i < 72; i++) {
      const a = (i / 72) * Math.PI * 2, l = i % 6 === 0 ? 26 : 10;
      const x1 = Math.cos(a) * 440, y1 = Math.sin(a) * 440, x2 = Math.cos(a) * (440 + l), y2 = Math.sin(a) * (440 + l);
      s += `<line x1="${x1.toFixed(1)}" y1="${y1.toFixed(1)}" x2="${x2.toFixed(1)}" y2="${y2.toFixed(1)}"/>`;
    }
    g.innerHTML = s;
  }

  // ---------------------------------------------------------------- ジェスチャ
  function bindGestures() {
    let sx = 0, sy = 0, st = 0, edge = false, onTop = false, blocked = false, mode = null, drag = 0;
    const scr = () => $('#screen');
    const sheetOpen = () => !$('#sheet').classList.contains('hidden');

    addEventListener('touchstart', (e) => {
      const t = e.touches[0]; sx = t.clientX; sy = t.clientY; st = Date.now();
      edge = sx < 22; onTop = !!e.target.closest('#top');
      // 横スクロールする部品の上では画面切り替えしない
      const hs = e.target.closest('.strip, .filters');
      blocked = !!e.target.closest('.seg, input, #rootMenu, #sheet') || (!!hs && hs.scrollWidth > hs.clientWidth + 2);
      mode = null; drag = 0;
    }, { passive: true });

    // 横ドラッグ中は画面が指に追従する
    addEventListener('touchmove', (e) => {
      const t = e.touches[0], dx = t.clientX - sx, dy = t.clientY - sy;
      if (mode === null && Math.hypot(dx, dy) > 10) {
        const menuOpen = document.body.classList.contains('menu-open');
        mode = Math.abs(dx) > Math.abs(dy) * 1.2 && !edge && !blocked && !menuOpen && !sheetOpen() ? 'h' : 'v';
      }
      if (mode !== 'h') return;
      e.preventDefault();
      const i = screenIndex();
      const atEnd = (i === 0 && dx > 0) || (i === SCREENS.length - 1 && dx < 0);
      drag = (atEnd ? dx * 0.22 : dx) * 0.6;
      const el = scr();
      el.classList.add('dragging');
      el.style.transform = `translateX(${drag}px) skewX(${-drag * 0.02}deg)`;
      el.style.opacity = String(1 - Math.min(0.45, Math.abs(drag) / 500));
    }, { passive: false });

    addEventListener('touchend', (e) => {
      const t = e.changedTouches[0], dx = t.clientX - sx, dy = t.clientY - sy, dt = Date.now() - st;

      if (mode === 'h') {
        const el = scr();
        el.classList.remove('dragging');
        const i = screenIndex(), next = i + (dx < 0 ? 1 : -1);
        const fling = Math.abs(dx) > 30 && Math.abs(dx) / Math.max(dt, 1) > 0.5;
        if ((Math.abs(dx) > 80 || fling) && next >= 0 && next < SCREENS.length) {
          go(SCREENS[next].id, { dir: dx < 0 ? 1 : -1, fromPx: drag });
        } else {
          el.classList.add('snap');
          el.style.transform = ''; el.style.opacity = '';
          setTimeout(() => el.classList.remove('snap'), 300);
        }
        mode = null;
        return;
      }

      if (dt > 600) return;
      const menuOpen = document.body.classList.contains('menu-open');
      if (!menuOpen && edge && dx > 60 && Math.abs(dy) < 60) openMenu();
      else if (menuOpen && dx < -60 && Math.abs(dy) < 80) closeMenu();
      else if (!menuOpen && onTop && dy > 50 && Math.abs(dx) < 50) { Bridge.expandNotifications(); logEv('SHADE', 'OPEN'); }
    }, { passive: true });
  }

  // ---------------------------------------------------------------- ネイティブイベント
  function bindNative() {
    NativeEvents.on('insets', (i) => {
      const r = document.documentElement.style;
      r.setProperty('--sat', (i.top || 0) + 'px');
      r.setProperty('--sab', (i.bottom || 0) + 'px');
    });
    NativeEvents.on('battery', (b) => {
      if (!S.device) return;
      const was = S.device.battery?.charging;
      S.device.battery = b;
      $('#mBat').textContent = b.level + (b.charging ? '+' : '');
      if (was !== undefined && was !== b.charging) logEv(b.charging ? 'POWER_IN' : 'POWER_OUT', b.plugged);
    });
    NativeEvents.on('apps', (e) => {
      logEv('PKG_' + (e.action || 'CHANGED').replace('PACKAGE_', ''), e.pkg || '');
      loadApps(); renderDock(); render();
    });
    NativeEvents.on('visibility', ({ visible }) => {
      document.body.classList.toggle('paused', !visible);
      if (visible) {
        document.body.classList.remove('launching');
        BG.start(); refreshDevice(); tickClock();
        if (S.screen === 'overview' || S.screen === 'device') render();
      } else BG.stop();
    });
    NativeEvents.on('screen', ({ on }) => { if (!on) BG.stop(); });
    NativeEvents.on('back', () => {
      if (!$('#sheet').classList.contains('hidden')) return closeSheet();
      if (document.body.classList.contains('menu-open')) return closeMenu();
      if (S.openFolder) { S.openFolder = null; return render(); }
      if (S.screen !== 'overview') return go('overview');
    });
    NativeEvents.on('home', () => {
      closeSheet(); closeMenu(); S.openFolder = null; S.query = '';
      go('overview', { silent: true });
    });
  }

  // ---------------------------------------------------------------- 起動
  function boot() {
    window.UI = { toast };
    document.body.classList.add('booting');
    load();
    buildTicks();
    BG.quality = S.fx;
    BG.theme = BG.themeTarget = S.theme === 'cyber' ? 1 : 0;
    BG.init($('#bg'));
    applyTheme(S.theme);
    bindNative();
    bindGestures();

    $('#rootBtn').onclick = openMenu;
    $('#scrim').onclick = closeMenu;
    $('#escStock').onclick = escapeToStock;
    $('#escHome').onclick = () => { haptic(); Bridge.openHomeSettings(); };
    $('#escReload').onclick = () => Bridge.reload();
    $('#sheet').addEventListener('click', (e) => { if (e.target.id === 'sheet') closeSheet(); });
    // PC 確認用: ← → で画面切り替え
    addEventListener('keydown', (e) => {
      if (e.target.closest && e.target.closest('input')) return;
      const n = screenIndex() + (e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0);
      if (n !== screenIndex() && n >= 0 && n < SCREENS.length) go(SCREENS[n].id);
    });

    loadApps();
    refreshDevice();
    tickClock();
    setInterval(() => { if (!document.body.classList.contains('paused')) tickClock(); }, 1000);
    setInterval(() => {
      if (document.body.classList.contains('paused')) return;
      refreshDevice();
      if (document.body.classList.contains('menu-open')) renderMenuStatus();
    }, 15000);

    renderDock();
    S.screen = '';
    go('overview', { silent: true });
    logEv('BOOT', Bridge.isNative ? 'NATIVE' : 'MOCK');
    logEv('APPS_LOADED', String(S.apps.length));

    requestAnimationFrame(() => document.body.classList.remove('booting'));
    Bridge.ready(); // ウォッチドッグ解除
  }

  // 起動中の例外で真っ白にならないように: 失敗したらネイティブ側の脱出画面へ
  try { boot(); }
  catch (e) {
    console.error(e);
    Bridge.log('BOOT FAILED ' + e);
    document.body.innerHTML = `<div style="padding:40px 20px;font-family:monospace;background:#fff;height:100%">
      <h2>UI BOOT FAILED</h2><pre style="white-space:pre-wrap">${esc(e.stack || e)}</pre>
      <button onclick="Bridge.openSafeMode()" style="padding:14px;background:#e2483a;color:#fff;border:0;font-weight:bold;width:100%">SAFE MODE / 普段のランチャーに戻す</button></div>`;
  }
})();
