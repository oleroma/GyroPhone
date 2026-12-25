// The companion's main window (MainWindow.cs): title bar, sidebar with the 7 pages, and the page on the right.
// Its look is in lib.css (.win and the .w* rules), its parts (Parts.cs) here.
const PC_NAV = `<div class="nav"><svg class="gl" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M3 11.5 12 4l9 7.5M5.5 9.8V20h13V9.8"/></svg>Home</div><div class="nav"><svg class="gl" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><rect x="7" y="2.5" width="10" height="19" rx="2"/><path d="M11 18.5h2"/></svg>Phones</div><div class="nav"><svg class="gl" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M7 7h10a4.5 4.5 0 0 1 4.4 5.4l-.9 4.2a2.4 2.4 0 0 1-4.2 1L14.5 15h-5l-1.8 2.6a2.4 2.4 0 0 1-4.2-1l-.9-4.2A4.5 4.5 0 0 1 7 7z"/><path d="M8 10v3M6.5 11.5h3"/><circle cx="16" cy="11.5" r=".6"/></svg>Gamepad</div><div class="nav"><svg class="gl" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="7" width="13" height="11" rx="1.5"/><path d="M7 7V4.5A1.5 1.5 0 0 1 8.5 3h11A1.5 1.5 0 0 1 21 4.5v8a1.5 1.5 0 0 1-1.5 1.5H16"/></svg>Overlays</div><div class="nav"><svg class="gl" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M2.5 9.5a14 14 0 0 1 19 0M5.5 12.8a9.5 9.5 0 0 1 13 0M8.6 16a5 5 0 0 1 6.8 0"/><circle cx="12" cy="19" r="1"/></svg>Connection</div><div class="nav"><svg class="gl" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M3 13h4l2.5-6 4 11 2.5-5H21"/></svg>Performance</div><div class="nav">${ICON.gear.replace('<svg', '<svg class="gl"')}App</div>`;
// The buttons' icons (Segoe Fluent Icons in the app).
const wg = d => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">${d}</svg>`;
const WG = {
  add: wg('<path d="M12 4v16M4 12h16"/>'),
  bin: wg('<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"/>'),
  folder: wg('<path d="M3 6h6l2 2h10v11H3z"/>'),
  star: wg('<path d="M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z"/>'),
  undo: wg('<path d="M8 4 4 8l4 4M4 8h10a5.5 5.5 0 0 1 0 11H8"/>'),
  level: wg('<path d="M5 9a7.5 7.5 0 0 1 13.5-1.5M19 3v5h-5M19 15a7.5 7.5 0 0 1-13.5 1.5M5 21v-5h5"/>'),
  save: wg('<path d="M4 4h13l3 3v13H4zM8 4v5h8V4M8 20v-6h8v6"/>'),
  clear: wg('<path d="M5 5l14 14M19 5 5 19"/>'),
};
const pc = {
  // A switch row: name and hint on the left, the switch on the right.
  tog: (t, h, on, id) => `<div class="wtog"${id ? ` id="${id}"` : ''}><div class="tx">${t}${h ? `<div class="wsub">${h}</div>` : ''}</div><i${on ? ' class="on"' : ''}></i></div>`,
  seg: (opts, on, id, chips) => `<div><div class="wseg${chips ? ' wchips' : ''}"${id ? ` id="${id}"` : ''}>${opts.map((o, i) => `<span${(Array.isArray(on) ? on.includes(i) : i === on) ? ' class="on"' : ''}>${o}</span>`).join('')}</div></div>`,
  track: f => `<div class="wsl"><b style="width:calc((100% - 22px) * ${f})"></b><em></em><u></u></div>`,
  sl: (name, f, v, id) => `<div class="wsr"${id ? ` id="${id}"` : ''}><span>${name}</span>${pc.track(f)}<span class="v">${v}</span></div>`,
  btn: (s, glyph, cls, id) => `<span class="wbtn${cls ? ' ' + cls : ''}"${id ? ` id="${id}"` : ''}>${glyph ? WG[glyph] : ''}${s}</span>`,
  tabs: (list, on) => `<div class="wtabs">${list.map(t => `<span${t === on ? ' class="on"' : ''}>${t}</span>`).join('')}</div>`,
};
const PC_TBAR = `<div class="tbar">GyroPhone Companion<span class="wc"><span>—</span><span>☐</span><span>✕</span></span></div>`;
function pcWin(stage, page, mainHtml, opts = {}) {
  const names = ['Home', 'Phones', 'Gamepad', 'Overlays', 'Connection', 'Performance', 'App'];
  const tmp = document.createElement('div'); tmp.innerHTML = PC_NAV;
  [...tmp.querySelectorAll('.nav')].forEach((n, i) => { if (names[i] === page) n.classList.add('on'); });
  return el(stage, `<div class="win"${opts.width ? ` style="width:${opts.width}px"` : ''}>${PC_TBAR}
 <div class="body"><div class="side"><div class="brand"><img src="../../../companion/src/GyroPhone.Tray/GyroPhone.ico" alt="">GyroPhone</div>${tmp.innerHTML}<div class="ver">GyroPhone Companion 0.1.859‑3fa291c</div></div>
 <div class="main">${mainHtml}</div></div></div>`);
}
